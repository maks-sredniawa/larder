package main

import (
	"bytes"
	"io/fs"
	"log"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestTheLogNamesWhatTheServerMayNotTouch(t *testing.T) {
	var written bytes.Buffer
	before := log.Writer()
	log.SetOutput(&written)
	defer log.SetOutput(before)
	fail(httptest.NewRecorder(), &fs.PathError{Op: "mkdir", Path: "Photos/2026", Err: fs.ErrPermission})
	fail(httptest.NewRecorder(), fs.ErrNotExist)
	if lines := strings.Count(written.String(), "\n"); lines != 1 || !strings.Contains(written.String(), "Photos/2026") {
		t.Fatalf("%q", written.String())
	}
}
