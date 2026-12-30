package main

import (
	"cmp"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"log"
	"net/http"
	"strconv"
	"sync"
	"syscall"
	"time"
)

const stalledAfter = time.Minute

var unpairedReadLimit = 10 * time.Second

var errNotPaired = errors.New("this phone is not paired with this server")

type claimRequest struct {
	Code string `json:"code"`
	Name string `json:"name"`
}

type apiError struct {
	Error   string `json:"error"`
	Message string `json:"message"`
}

func phoneHandler(name string, devices *deviceBook, pairing *pairingDesk, files *store) http.Handler {
	paired := http.NewServeMux()
	paired.HandleFunc("GET /v1/server", func(w http.ResponseWriter, r *http.Request) {
		free, total, err := files.space()
		if err != nil {
			fail(w, err)
			return
		}
		reply(w, http.StatusOK, map[string]any{"name": name, "freeBytes": free, "totalBytes": total})
	})
	paired.HandleFunc("GET /v1/folders/{path...}", func(w http.ResponseWriter, r *http.Request) {
		entries, err := files.list(r.PathValue("path"))
		if err != nil {
			fail(w, err)
			return
		}
		reply(w, http.StatusOK, map[string]any{"entries": entries})
	})
	paired.HandleFunc("POST /v1/folders/{path...}", func(w http.ResponseWriter, r *http.Request) {
		if err := files.makeFolder(r.PathValue("path")); err != nil {
			fail(w, err)
			return
		}
		w.WriteHeader(http.StatusCreated)
	})
	paired.HandleFunc("GET /v1/files/{path...}", func(w http.ResponseWriter, r *http.Request) {
		file, info, err := files.open(r.PathValue("path"))
		if err != nil {
			fail(w, err)
			return
		}
		defer file.Close()
		w.Header().Set("ETag", fmt.Sprintf(`"%x-%x"`, info.ModTime().UnixNano(), info.Size()))
		content := struct {
			io.Reader
			io.Seeker
		}{&pairedReader{file, devices, callerKey(r)}, file}
		http.ServeContent(w, r, info.Name(), info.ModTime(), content)
	})
	paired.HandleFunc("PUT /v1/files/{path...}", func(w http.ResponseWriter, r *http.Request) {
		if r.ContentLength < 0 {
			reply(w, http.StatusLengthRequired, apiError{"length-required", "the upload must say its size"})
			return
		}
		var modified time.Time
		if raw := r.Header.Get("Larder-Modified"); raw != "" {
			millis, err := strconv.ParseInt(raw, 10, 64)
			if err != nil {
				reply(w, http.StatusBadRequest, apiError{"bad-request", "Larder-Modified must be milliseconds"})
				return
			}
			modified = time.UnixMilli(millis)
		}
		guard := &stallGuard{body: r.Body, control: http.NewResponseController(w)}
		body := &pairedReader{guard, devices, callerKey(r)}
		var saved entry
		var err error
		if id := r.Header.Get("Larder-Upload"); id == "" {
			saved, err = files.save(r.PathValue("path"), r.ContentLength, modified, body)
		} else {
			from, problem := strconv.ParseInt(cmp.Or(r.Header.Get("Larder-From"), "0"), 10, 64)
			if problem != nil || from < 0 {
				reply(w, http.StatusBadRequest, apiError{"bad-request", "Larder-From must be a number of bytes"})
				return
			}
			if from == 0 {
				if err := files.tidyIncoming(time.Now()); err != nil {
					log.Print(err)
				}
			}
			try := upload{uploadKey(callerKey(r), id), from, guard.stop}
			saved, err = files.saveUpload(r.PathValue("path"), r.ContentLength, modified, body, try, true)
		}
		if err != nil {
			fail(w, err)
			return
		}
		reply(w, http.StatusCreated, saved)
	})
	paired.HandleFunc("GET /v1/uploads/{id}", func(w http.ResponseWriter, r *http.Request) {
		record, err := files.received(uploadKey(callerKey(r), r.PathValue("id")))
		if err != nil {
			fail(w, err)
			return
		}
		reply(w, http.StatusOK, map[string]any{"received": record.Received, "sha256": record.Digest})
	})
	paired.HandleFunc("DELETE /v1/uploads/{id}", func(w http.ResponseWriter, r *http.Request) {
		files.forget(uploadKey(callerKey(r), r.PathValue("id")))
		w.WriteHeader(http.StatusNoContent)
	})

	all := http.NewServeMux()
	all.HandleFunc("POST /v1/pair", func(w http.ResponseWriter, r *http.Request) {
		var request claimRequest
		if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 4096)).Decode(&request); err != nil {
			reply(w, http.StatusBadRequest, apiError{"bad-request", "the pairing request could not be read"})
			return
		}
		number, err := pairing.claim(request.Code, request.Name, callerKey(r))
		if err != nil {
			reply(w, http.StatusForbidden, apiError{"bad-code", err.Error()})
			return
		}
		reply(w, http.StatusAccepted, map[string]string{"number": number})
	})
	all.HandleFunc("GET /v1/pair", func(w http.ResponseWriter, r *http.Request) {
		state := "none"
		switch key := callerKey(r); {
		case devices.isPaired(key):
			state = "paired"
		case pairing.isWaiting(key):
			state = "waiting"
		}
		reply(w, http.StatusOK, map[string]string{"state": state})
	})
	all.HandleFunc("DELETE /v1/pair", func(w http.ResponseWriter, r *http.Request) {
		pairing.withdraw(callerKey(r))
		w.WriteHeader(http.StatusNoContent)
	})
	all.HandleFunc("/", func(w http.ResponseWriter, r *http.Request) {
		if !devices.isPaired(callerKey(r)) {
			fail(w, errNotPaired)
			return
		}
		paired.ServeHTTP(w, r)
	})
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("X-Content-Type-Options", "nosniff")
		if !devices.isPaired(callerKey(r)) {
			if err := http.NewResponseController(w).SetReadDeadline(time.Now().Add(unpairedReadLimit)); err != nil {
				fail(w, err)
				return
			}
		}
		all.ServeHTTP(w, r)
	})
}

func callerKey(r *http.Request) string {
	return hashKey(r.TLS.PeerCertificates[0])
}

type stallGuard struct {
	body    io.Reader
	control *http.ResponseController
	mu      sync.Mutex
	stopped bool
}

func (g *stallGuard) Read(p []byte) (int, error) {
	if err := g.wait(); err != nil {
		return 0, err
	}
	n, err := g.body.Read(p)
	if err != nil && g.isStopped() {
		err = errReplaced
	}
	return n, err
}

func (g *stallGuard) wait() error {
	g.mu.Lock()
	defer g.mu.Unlock()
	if g.stopped {
		return errReplaced
	}
	return g.control.SetReadDeadline(time.Now().Add(stalledAfter))
}

func (g *stallGuard) isStopped() bool {
	g.mu.Lock()
	defer g.mu.Unlock()
	return g.stopped
}

func (g *stallGuard) stop() {
	g.mu.Lock()
	defer g.mu.Unlock()
	g.stopped = true
	g.control.SetReadDeadline(time.Now())
}

type pairedReader struct {
	source  io.Reader
	devices *deviceBook
	keyHash string
}

func (p *pairedReader) Read(buffer []byte) (int, error) {
	n, err := p.source.Read(buffer)
	if !p.devices.isPaired(p.keyHash) {
		return 0, errNotPaired
	}
	return n, err
}

func reply(w http.ResponseWriter, status int, body any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	json.NewEncoder(w).Encode(body)
}

// os.Root does not export the error it gives for a symlink that points outside.
func leavesFolder(err error) bool {
	var problem *fs.PathError
	return errors.As(err, &problem) && problem.Err.Error() == "path escapes from parent"
}

func fail(w http.ResponseWriter, err error) {
	answers := []struct {
		cause  error
		status int
		code   string
		text   string
	}{
		{errNotPaired, http.StatusUnauthorized, "not-paired", errNotPaired.Error()},
		{errBadPath, http.StatusBadRequest, "bad-path", errBadPath.Error()},
		{errNameRefused, http.StatusBadRequest, "bad-path", errBadPath.Error()},
		{errNotAFile, http.StatusConflict, "not-a-file", errNotAFile.Error()},
		{errNotFolder, http.StatusConflict, "not-a-folder", errNotFolder.Error()},
		{errDiskFull, http.StatusInsufficientStorage, "disk-full", errDiskFull.Error()},
		{syscall.ENOSPC, http.StatusInsufficientStorage, "disk-full", errDiskFull.Error()},
		{errShort, http.StatusBadRequest, "short-upload", errShort.Error()},
		{errReplaced, http.StatusConflict, "replaced", errReplaced.Error()},
		{errCannotResume, http.StatusConflict, "cannot-resume", errCannotResume.Error()},
		{io.ErrUnexpectedEOF, http.StatusBadRequest, "short-upload", errShort.Error()},
		{fs.ErrExist, http.StatusConflict, "exists", "something with this name is already there"},
		{fs.ErrNotExist, http.StatusNotFound, "not-found", "this is no longer there"},
		{fs.ErrPermission, http.StatusForbidden, "no-access", "the server may not touch this"},
	}
	for _, answer := range answers {
		if errors.Is(err, answer.cause) {
			if answer.cause == fs.ErrPermission {
				log.Print(err)
			}
			reply(w, answer.status, apiError{answer.code, answer.text})
			return
		}
	}
	if leavesFolder(err) {
		reply(w, http.StatusForbidden, apiError{"no-access", "this leads out of the shared folder"})
		return
	}
	log.Print(err)
	reply(w, http.StatusInternalServerError, apiError{"failed", "the server could not do this"})
}
