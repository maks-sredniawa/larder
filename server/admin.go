package main

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"time"
)

func adminSocket(dataDir string) string { return filepath.Join(dataDir, "admin.sock") }

func listenAdmin(dataDir string) (net.Listener, error) {
	path := adminSocket(dataDir)
	if running, err := net.Dial("unix", path); err == nil {
		running.Close()
		return nil, errors.New("a server is already running with this data folder")
	}
	if err := os.Remove(path); err != nil && !errors.Is(err, fs.ErrNotExist) {
		return nil, err
	}
	listener, err := net.Listen("unix", path)
	if err != nil {
		return nil, err
	}
	if err := os.Chmod(path, 0o600); err != nil {
		listener.Close()
		return nil, err
	}
	return listener, nil
}

func adminHandler(pairing *pairingDesk, devices *deviceBook) http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("POST /pairing", func(w http.ResponseWriter, r *http.Request) {
		reply(w, http.StatusCreated, pairing.open())
	})
	mux.HandleFunc("GET /pairing/{id}", func(w http.ResponseWriter, r *http.Request) {
		reply(w, http.StatusOK, pairing.status(r.PathValue("id")))
	})
	mux.HandleFunc("POST /pairing/{id}", func(w http.ResponseWriter, r *http.Request) {
		var decision pairingDecision
		if err := json.NewDecoder(r.Body).Decode(&decision); err != nil {
			reply(w, http.StatusBadRequest, apiError{"bad-request", err.Error()})
			return
		}
		if err := pairing.decide(r.PathValue("id"), decision.Approve); err != nil {
			reply(w, http.StatusConflict, apiError{"pairing", err.Error()})
			return
		}
		w.WriteHeader(http.StatusNoContent)
	})
	mux.HandleFunc("GET /devices", func(w http.ResponseWriter, r *http.Request) {
		reply(w, http.StatusOK, devices.all())
	})
	mux.HandleFunc("DELETE /devices/{id}", func(w http.ResponseWriter, r *http.Request) {
		found, err := devices.remove(r.PathValue("id"))
		if err != nil {
			reply(w, http.StatusInternalServerError, apiError{"failed", err.Error()})
			return
		}
		if !found {
			reply(w, http.StatusNotFound, apiError{"not-found", "no paired phone has this ID"})
			return
		}
		w.WriteHeader(http.StatusNoContent)
	})
	return mux
}

type adminCaller struct{ http http.Client }

func adminClient(dataDir string) *adminCaller {
	dial := func(ctx context.Context, _, _ string) (net.Conn, error) {
		connection, err := new(net.Dialer).DialContext(ctx, "unix", adminSocket(dataDir))
		if err != nil {
			return nil, fmt.Errorf("the server is not running (start it with \"larder serve\"): %w", err)
		}
		return connection, nil
	}
	return &adminCaller{http.Client{Transport: &http.Transport{DialContext: dial}, Timeout: 10 * time.Second}}
}

func (c *adminCaller) call(method, path string, body, answer any) error {
	encoded, err := json.Marshal(body)
	if err != nil {
		return err
	}
	request, err := http.NewRequest(method, "http://larder"+path, bytes.NewReader(encoded))
	if err != nil {
		return err
	}
	response, err := c.http.Do(request)
	if err != nil {
		return err
	}
	defer response.Body.Close()
	content, err := io.ReadAll(response.Body)
	if err != nil {
		return err
	}
	if response.StatusCode >= 400 {
		var problem apiError
		if json.Unmarshal(content, &problem) == nil && problem.Message != "" {
			return errors.New(problem.Message)
		}
		return errors.New(response.Status)
	}
	if answer == nil {
		return nil
	}
	return json.Unmarshal(content, answer)
}
