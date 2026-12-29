package main

import (
	"cmp"
	"crypto/rand"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"log"
	"os"
	"path"
	"path/filepath"
	"slices"
	"strings"
	"sync"
	"syscall"
	"time"
)

const (
	reservedPrefix = ".larder-"
	markerFile     = ".larder-root"
	incomingDir    = ".larder-incoming"
	lockName       = ".larder-lock"
)

var (
	errBadPath     = errors.New("this path is not allowed")
	errNotAFile    = errors.New("this is not a file")
	errNotFolder   = errors.New("this is not a folder")
	errDiskFull    = errors.New("the server is out of space")
	errShort       = errors.New("the upload stopped before the end")
	errFolderInUse = errors.New("another Larder server is already sharing this folder")
	errDataDir     = errors.New("the data folder is inside the shared folder, so phones could read the server's key: " +
		"choose another one with --data")
)

type entry struct {
	Name     string `json:"name"`
	Folder   bool   `json:"folder"`
	Size     int64  `json:"size"`
	Modified int64  `json:"modified"`
}

type store struct {
	root     *os.Root
	lock     *os.File
	dir      string
	keepFree int64
	mu       sync.Mutex
	pending  int64
	running  map[string]*runningUpload
}

func checkDataDir(dir, dataDir string) error {
	shared, err := os.Stat(dir)
	if err != nil {
		return err
	}
	folder, err := filepath.Abs(dataDir)
	if err != nil {
		return err
	}
	if folder, err = filepath.EvalSymlinks(folder); err != nil {
		return err
	}
	for {
		info, err := os.Stat(folder)
		if err != nil {
			return err
		}
		if os.SameFile(shared, info) {
			return errDataDir
		}
		parent := filepath.Dir(folder)
		if parent == folder {
			return nil
		}
		folder = parent
	}
}

func openStore(dir, dataDir string, keepFree int64) (*store, error) {
	dir, err := filepath.Abs(dir)
	if err != nil {
		return nil, err
	}
	root, err := os.OpenRoot(dir)
	if err != nil {
		return nil, err
	}
	s := &store{root: root, dir: dir, keepFree: keepFree, running: map[string]*runningUpload{}}
	if err = s.checkMarker(filepath.Join(dataDir, "folders.json")); err == nil {
		err = s.takeLock()
	}
	if err == nil {
		err = s.prepareIncoming()
	}
	if err != nil {
		s.Close()
		return nil, err
	}
	return s, nil
}

func (s *store) checkMarker(knownPath string) error {
	known := map[string]string{}
	encoded, err := os.ReadFile(knownPath)
	if err == nil {
		err = json.Unmarshal(encoded, &known)
	}
	if err != nil && !errors.Is(err, fs.ErrNotExist) {
		return err
	}
	marker, err := s.root.ReadFile(markerFile)
	if err != nil && !errors.Is(err, fs.ErrNotExist) {
		return err
	}
	if expected, used := known[s.dir]; used {
		if string(marker) == expected {
			return nil
		}
		return fmt.Errorf("%s is not the folder it was last time: is its drive mounted? "+
			"If you replaced it on purpose, delete %s", s.dir, knownPath)
	}
	if len(marker) == 0 {
		marker = []byte(rand.Text())
		if err := s.root.WriteFile(markerFile, marker, 0o600); err != nil {
			return err
		}
	}
	known[s.dir] = string(marker)
	if encoded, err = json.MarshalIndent(known, "", "  "); err != nil {
		return err
	}
	return writeFileAtomically(knownPath, encoded)
}

func (s *store) prepareIncoming() error {
	if err := s.root.Mkdir(incomingDir, 0o700); err != nil && !errors.Is(err, fs.ErrExist) {
		return err
	}
	return s.tidyIncoming(time.Now())
}

func (s *store) takeLock() (err error) {
	if s.lock, err = s.root.OpenFile(lockName, os.O_RDWR|os.O_CREATE, 0o600); err != nil {
		return err
	}
	if err = lockFile(s.lock); err != nil && !errors.Is(err, errFolderInUse) {
		log.Printf("this drive cannot lock files, so make sure only one server shares it: %v", err)
		return nil
	}
	return err
}

func (s *store) Close() error {
	s.endUploads()
	if s.lock != nil {
		s.lock.Close()
	}
	return s.root.Close()
}

func (s *store) space() (free, total int64, err error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	free, total, err = diskSpace(s.dir)
	return max(0, free-s.keepFree-s.pending), total, err
}

func cleanFolderPath(raw string) (string, error) { return cleanPath(strings.TrimSuffix(raw, "/")) }

func cleanPath(raw string) (string, error) {
	if raw == "" {
		return ".", nil
	}
	if _, err := filepath.Localize(raw); err != nil {
		return "", errBadPath
	}
	for part := range strings.SplitSeq(raw, "/") {
		if strings.HasPrefix(strings.ToLower(part), reservedPrefix) {
			return "", errBadPath
		}
	}
	return raw, nil
}

func describe(info fs.FileInfo) entry {
	e := entry{Name: info.Name(), Folder: info.IsDir(), Modified: info.ModTime().UnixMilli()}
	if !e.Folder {
		e.Size = info.Size()
	}
	return e
}

func (s *store) list(raw string) ([]entry, error) {
	name, err := cleanFolderPath(raw)
	if err != nil {
		return nil, err
	}
	info, err := s.root.Stat(name)
	if err != nil {
		return nil, err
	}
	if !info.IsDir() {
		return nil, errNotFolder
	}
	folder, err := s.root.Open(name)
	if err != nil {
		return nil, err
	}
	defer folder.Close()
	names, err := folder.Readdirnames(-1)
	if err != nil {
		return nil, err
	}
	entries := []entry{}
	for _, child := range names {
		if strings.HasPrefix(strings.ToLower(child), reservedPrefix) {
			continue
		}
		info, err := s.root.Stat(path.Join(name, child))
		if err != nil || !(info.IsDir() || info.Mode().IsRegular()) {
			continue
		}
		e := describe(info)
		e.Name = child
		entries = append(entries, e)
	}
	slices.SortFunc(entries, func(a, b entry) int {
		if a.Folder != b.Folder {
			if a.Folder {
				return -1
			}
			return 1
		}
		return cmp.Or(cmp.Compare(strings.ToLower(a.Name), strings.ToLower(b.Name)), cmp.Compare(a.Name, b.Name))
	})
	return entries, nil
}

func (s *store) open(raw string) (*os.File, fs.FileInfo, error) {
	name, err := cleanPath(raw)
	if err != nil {
		return nil, nil, err
	}
	info, err := s.root.Stat(name)
	if err != nil {
		return nil, nil, err
	}
	if !info.Mode().IsRegular() {
		return nil, nil, errNotAFile
	}
	file, err := s.root.Open(name)
	return file, info, err
}

// Linux answers EINVAL to a name that an NTFS or exFAT drive cannot store.
func refusedName(err error) error {
	if errors.Is(err, syscall.EINVAL) {
		return errBadPath
	}
	return err
}

func (s *store) makeFolder(raw string) error {
	name, err := cleanFolderPath(raw)
	if err != nil {
		return err
	}
	return refusedName(s.root.Mkdir(name, 0o755))
}

type reservation struct {
	store *store
	left  int64
}

func (s *store) reserve(size int64) (*reservation, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	free, _, err := diskSpace(s.dir)
	if err != nil {
		return nil, err
	}
	if size > free-s.keepFree-s.pending {
		return nil, errDiskFull
	}
	s.pending += size
	return &reservation{s, size}, nil
}

func (r *reservation) Write(p []byte) (int, error) {
	r.shrink(int64(len(p)))
	return len(p), nil
}

func (r *reservation) release() { r.shrink(r.left) }

func (r *reservation) shrink(size int64) {
	r.store.mu.Lock()
	defer r.store.mu.Unlock()
	r.left -= size
	r.store.pending -= size
}

func (s *store) save(raw string, size int64, modified time.Time, body io.Reader) (entry, error) {
	return s.saveUpload(raw, size, modified, body, upload{key: rand.Text(), stop: func() {}}, false)
}

// saveUpload takes the last size bytes of a file. When the phone is cut off and may resume, what came is kept.
func (s *store) saveUpload(
	raw string, size int64, modified time.Time, body io.Reader, try upload, mayResume bool,
) (entry, error) {
	name, err := cleanPath(raw)
	if err != nil || name == "." {
		return entry{}, errBadPath
	}
	if err := s.checkFree(name); err != nil {
		return entry{}, err
	}
	defer s.claim(try.key, try.stop)()
	if try.from == 0 {
		s.removePartial(try.key)
	}
	space, err := s.reserve(size)
	if err != nil {
		return entry{}, err
	}
	defer space.release()

	incoming := partialPath(try.key)
	file, digest, err := s.openPartial(try.key, try.from)
	if err != nil {
		return entry{}, err
	}
	keep := false
	defer func() {
		if !keep {
			s.removePartial(try.key)
		}
	}()
	source := &bodyReader{source: body}
	written, err := io.Copy(io.MultiWriter(file, space, digest), io.LimitReader(source, size))
	if err == nil && written != size {
		err = errShort
	}
	stored := errors.Join(file.Sync(), file.Close())
	if err != nil {
		cut := source.err != nil || errors.Is(err, errShort)
		if mayResume && cut && stored == nil && !errors.Is(err, errNotPaired) {
			keep = s.writeRecord(try.key, try.from+written, digest) == nil
		}
		return entry{}, err
	}
	if stored != nil {
		return entry{}, stored
	}
	if !modified.IsZero() {
		if err := s.root.Chtimes(incoming, modified, modified); err != nil {
			return entry{}, err
		}
	}

	s.mu.Lock()
	defer s.mu.Unlock()
	if err := s.checkFree(name); err != nil {
		return entry{}, err
	}
	if err := s.root.Rename(incoming, name); err != nil {
		return entry{}, refusedName(err)
	}
	info, err := s.root.Stat(name)
	if err != nil {
		return entry{}, err
	}
	return describe(info), nil
}

func (s *store) checkFree(name string) error {
	folder, err := s.root.Stat(path.Dir(name))
	if err != nil {
		return err
	}
	if !folder.IsDir() {
		return errNotFolder
	}
	_, err = s.root.Lstat(name)
	if err == nil {
		return fs.ErrExist
	}
	if errors.Is(err, fs.ErrNotExist) {
		return nil
	}
	return err
}
