package main

import (
	"crypto/sha256"
	"encoding"
	"encoding/hex"
	"encoding/json"
	"errors"
	"hash"
	"io"
	"io/fs"
	"log"
	"maps"
	"os"
	"path"
	"slices"
	"strings"
	"time"
)

const (
	keepPartial   = 7 * 24 * time.Hour
	recordWithin  = 5 * time.Second
	partialEnding = ".part"
	recordEnding  = ".json"
)

var (
	errCannotResume = errors.New("the server does not have that much of this upload")
	errReplaced     = errors.New("the phone asked about this upload on another connection")
)

// upload is one try at sending a file. Only one with a key can be carried on after it was cut.
type upload struct {
	key  string
	from int64
	stop func()
}

type runningUpload struct {
	stop func()
	done chan struct{}
}

// partialRecord describes the first Received bytes of a cut upload. State carries the hash on from there.
type partialRecord struct {
	Received int64  `json:"received"`
	Digest   string `json:"sha256"`
	State    []byte `json:"state"`
}

func uploadKey(phoneKeyHash, id string) string {
	sum := sha256.Sum256([]byte(phoneKeyHash + "\n" + id))
	return hex.EncodeToString(sum[:])
}

func partialPath(key string) string { return path.Join(incomingDir, key+partialEnding) }
func recordPath(key string) string  { return path.Join(incomingDir, key+recordEnding) }

// claim ends an earlier try at the same upload first: the phone gave up a connection the server may still wait on.
func (s *store) claim(key string, stop func()) (release func()) {
	mine := &runningUpload{stop, make(chan struct{})}
	for {
		s.mu.Lock()
		earlier := s.running[key]
		if earlier == nil {
			s.running[key] = mine
			s.mu.Unlock()
			return func() {
				s.mu.Lock()
				defer s.mu.Unlock()
				delete(s.running, key)
				close(mine.done)
			}
		}
		earlier.stop()
		s.mu.Unlock()
		<-earlier.done
	}
}

// endUploads lets the uploads that a stopping server cuts record what they have.
func (s *store) endUploads() {
	s.mu.Lock()
	ending := slices.Collect(maps.Values(s.running))
	for _, upload := range ending {
		upload.stop()
	}
	s.mu.Unlock()
	late := time.After(recordWithin)
	for _, upload := range ending {
		select {
		case <-upload.done:
		case <-late:
			return
		}
	}
}

func (s *store) received(key string) (partialRecord, error) {
	defer s.claim(key, func() {})()
	return s.readRecord(key)
}

func (s *store) forget(key string) {
	defer s.claim(key, func() {})()
	s.removePartial(key)
}

func (s *store) removePartial(key string) {
	s.root.Remove(recordPath(key))
	s.root.Remove(partialPath(key))
}

func (s *store) readRecord(key string) (partialRecord, error) {
	var record partialRecord
	encoded, err := s.root.ReadFile(recordPath(key))
	if err != nil {
		return record, err
	}
	info, err := s.root.Stat(partialPath(key))
	if err != nil {
		return record, err
	}
	if json.Unmarshal(encoded, &record) != nil || info.Size() < record.Received {
		return partialRecord{}, fs.ErrNotExist
	}
	return record, nil
}

func (s *store) writeRecord(key string, received int64, digest hash.Hash) error {
	state, err := digest.(encoding.BinaryMarshaler).MarshalBinary()
	if err != nil {
		return err
	}
	encoded, err := json.Marshal(partialRecord{received, hex.EncodeToString(digest.Sum(nil)), state})
	if err != nil {
		return err
	}
	half := path.Join(incomingDir, key+".half")
	if err := s.root.WriteFile(half, encoded, 0o600); err != nil {
		return err
	}
	return s.root.Rename(half, recordPath(key))
}

func (s *store) openPartial(key string, from int64) (*os.File, hash.Hash, error) {
	digest := sha256.New()
	if from == 0 {
		s.removePartial(key)
		file, err := s.root.OpenFile(partialPath(key), os.O_WRONLY|os.O_CREATE|os.O_EXCL, 0o644)
		return file, digest, err
	}
	record, err := s.readRecord(key)
	if err != nil || record.Received != from {
		return nil, nil, errCannotResume
	}
	if err := digest.(encoding.BinaryUnmarshaler).UnmarshalBinary(record.State); err != nil {
		return nil, nil, errCannotResume
	}
	file, err := s.root.OpenFile(partialPath(key), os.O_WRONLY, 0)
	if err != nil {
		return nil, nil, err
	}
	err = file.Truncate(from)
	if err == nil {
		_, err = file.Seek(from, io.SeekStart)
	}
	if err != nil {
		file.Close()
		return nil, nil, err
	}
	return file, digest, nil
}

// tidyIncoming removes what no phone can carry on. What a stopped server left without a record is among it.
func (s *store) tidyIncoming(now time.Time) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	folder, err := s.root.Open(incomingDir)
	if err != nil {
		return err
	}
	names, err := folder.Readdirnames(-1)
	folder.Close()
	if err != nil {
		return err
	}
	for _, name := range names {
		key, _, _ := strings.Cut(name, ".")
		if s.running[key] != nil {
			continue
		}
		if info, err := s.root.Stat(partialPath(key)); err == nil && now.Sub(info.ModTime()) < keepPartial {
			if _, err := s.readRecord(key); err == nil {
				continue
			}
		}
		if err := s.root.RemoveAll(path.Join(incomingDir, name)); err != nil {
			return err
		}
	}
	return nil
}

func (s *store) tidyEvery(pause time.Duration) (stop func()) {
	ticker := time.NewTicker(pause)
	stopping, stopped := make(chan struct{}), make(chan struct{})
	go func() {
		defer close(stopped)
		for {
			select {
			case <-stopping:
				return
			case now := <-ticker.C:
				if err := s.tidyIncoming(now); err != nil {
					log.Print(err)
				}
			}
		}
	}()
	return func() {
		ticker.Stop()
		close(stopping)
		<-stopped
	}
}

// bodyReader remembers whether the phone's side failed, since io.Copy gives one error for both sides.
type bodyReader struct {
	source io.Reader
	err    error
}

func (b *bodyReader) Read(p []byte) (int, error) {
	n, err := b.source.Read(p)
	if err != nil && err != io.EOF {
		b.err = err
	}
	return n, err
}
