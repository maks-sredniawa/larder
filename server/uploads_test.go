package main

import (
	"bytes"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

const putHead = "PUT /v1/files/%s HTTP/1.1\r\nHost: larder\r\nContent-Length: %d\r\nLarder-Upload: %s\r\nLarder-From: %d\r\n\r\n%s"

func (p *phone) cutUpload(name, id string, from, size int, sent string) {
	p.bench.t.Helper()
	connection := p.dial()
	_, err := fmt.Fprintf(connection, putHead, name, size, id, from, sent)
	must(p.bench.t, err)
	must(p.bench.t, connection.CloseWrite())
	io.Copy(io.Discard, connection)
	connection.Close()
}

func (p *phone) expectReceived(id, content string) {
	p.bench.t.Helper()
	var answer struct {
		Received int64
		Sha256   string
	}
	must(p.bench.t, json.Unmarshal([]byte(p.expect(200, "GET", "/v1/uploads/"+id, "")), &answer))
	sum := sha256.Sum256([]byte(content))
	if answer.Received != int64(len(content)) || answer.Sha256 != hex.EncodeToString(sum[:]) {
		p.bench.t.Fatalf("%+v, want %q", answer, content)
	}
}

func (p *phone) resume(name, id string, from int, rest string) (int, string) {
	p.bench.t.Helper()
	return p.do("PUT", "/v1/files/"+name, strings.NewReader(rest), "Larder-Upload", id, "Larder-From", fmt.Sprint(from))
}

func TestACutUploadCarriesOn(t *testing.T) {
	b := newBench(t)
	p := b.pairedPhone()
	p.cutUpload("a.txt", "one", 0, 12, "hello ")
	p.expect(404, "GET", "/v1/files/a.txt", "")
	p.expectReceived("one", "hello ")
	p.cutUpload("a.txt", "one", 6, 6, "lar")
	p.expectReceived("one", "hello lar")
	if status, body := p.resume("a.txt", "one", 6, "larder"); status != 409 || !strings.Contains(body, "cannot-resume") {
		t.Fatal(status, body)
	}
	p.expectReceived("one", "hello lar")
	if status, body := p.resume("a.txt", "one", 9, "der"); status != 201 {
		t.Fatal(status, body)
	}
	if got := p.expect(200, "GET", "/v1/files/a.txt", ""); got != "hello larder" {
		t.Fatal(got)
	}
	p.expect(404, "GET", "/v1/uploads/one", "")
	b.waitForIncoming(0)
}

func TestAWholeUploadThatWasNotFiledNeedsNoMoreBytes(t *testing.T) {
	p := newBench(t).pairedPhone()
	p.cutUpload("a.txt", "one", 0, 6, "hello")
	if status, body := p.resume("a.txt", "one", 5, ""); status != 201 {
		t.Fatal(status, body)
	}
	if got := p.expect(200, "GET", "/v1/files/a.txt", ""); got != "hello" {
		t.Fatal(got)
	}
}

func TestAnUploadCanStartOverAndBeForgotten(t *testing.T) {
	b := newBench(t)
	p := b.pairedPhone()
	p.cutUpload("a.txt", "one", 0, 100, "old")
	if status, body := p.resume("a.txt", "one", 0, "new content"); status != 201 {
		t.Fatal(status, body)
	}
	if got := p.expect(200, "GET", "/v1/files/a.txt", ""); got != "new content" {
		t.Fatal(got)
	}
	p.cutUpload("b.txt", "two", 0, 100, "old")
	p.expect(204, "DELETE", "/v1/uploads/two", "")
	p.expect(404, "GET", "/v1/uploads/two", "")
	b.waitForIncoming(0)
}

func TestAPhoneReachesOnlyItsOwnUploads(t *testing.T) {
	b := newBench(t)
	p, other := b.pairedPhone(), b.pairedPhone()
	p.cutUpload("a.txt", "one", 0, 100, "mine")
	other.expect(404, "GET", "/v1/uploads/one", "")
	other.expect(204, "DELETE", "/v1/uploads/one", "")
	p.expectReceived("one", "mine")
	b.newPhone().expect(401, "GET", "/v1/uploads/one", "")
}

func TestAResumedUploadNeverReplacesAFile(t *testing.T) {
	p := newBench(t).pairedPhone()
	p.cutUpload("a.txt", "one", 0, 6, "sec")
	p.expect(201, "PUT", "/v1/files/a.txt", "first")
	if status, body := p.resume("a.txt", "one", 3, "ond"); status != 409 || !strings.Contains(body, "exists") {
		t.Fatal(status, body)
	}
	if status, body := p.resume("a (2).txt", "one", 3, "ond"); status != 201 {
		t.Fatal(status, body)
	}
	if got := p.expect(200, "GET", "/v1/files/a.txt", ""); got != "first" {
		t.Fatal(got)
	}
}

func TestAskingAboutAnUploadEndsTheConnectionItWasOn(t *testing.T) {
	b := newBench(t)
	p := b.pairedPhone()
	stuck := p.dial()
	defer stuck.Close()
	_, err := fmt.Fprintf(stuck, putHead, "a.txt", 11, "one", 0, "hello")
	must(t, err)
	b.waitForIncoming(1)
	for deadline := time.Now().Add(5 * time.Second); ; time.Sleep(10 * time.Millisecond) {
		partial, _ := os.ReadFile(filepath.Join(b.files, partialPath(uploadKey(b.devices.all()[0].KeyHash, "one"))))
		if string(partial) == "hello" {
			break
		}
		if time.Now().After(deadline) {
			t.Fatalf("%q arrived", partial)
		}
	}
	asked := time.Now()
	p.expectReceived("one", "hello")
	if took := time.Since(asked); took > 5*time.Second {
		t.Fatal(took)
	}
	if status, body := p.resume("a.txt", "one", 5, " world"); status != 201 {
		t.Fatal(status, body)
	}
}

func TestRevokingAPhoneKeepsNothingOfItsUpload(t *testing.T) {
	b := newBench(t)
	p := b.pairedPhone()
	connection := p.dial()
	defer connection.Close()
	_, err := fmt.Fprintf(connection, putHead, "a.txt", 10, "one", 0, "hello")
	must(t, err)
	b.waitForIncoming(1)
	_, err = b.devices.remove(b.devices.all()[0].ID)
	must(t, err)
	_, err = io.WriteString(connection, "x")
	must(t, err)
	b.waitForIncoming(0)
}

func TestARestartKeepsCutUploadsForAWeek(t *testing.T) {
	data, files := t.TempDir(), t.TempDir()
	first, err := openStore(files, data, 0)
	must(t, err)
	for _, key := range []string{"fresh", "old"} {
		try := upload{key: key, stop: func() {}}
		if _, err := first.saveUpload("a.txt", 9, time.Time{}, strings.NewReader("hello"), try, true); err != errShort {
			t.Fatal(err)
		}
	}
	before := time.Now().Add(-keepPartial - time.Hour)
	must(t, first.root.Chtimes(partialPath("old"), before, before))
	must(t, first.root.WriteFile(partialPath("crashed"), []byte("he"), 0o600))
	extra, err := first.root.OpenFile(partialPath("fresh"), os.O_WRONLY|os.O_APPEND, 0)
	must(t, err)
	_, err = extra.WriteString("bytes a crash left unrecorded")
	must(t, err)
	must(t, extra.Close())
	must(t, first.Close())

	second, err := openStore(files, data, 0)
	must(t, err)
	defer second.Close()
	for _, key := range []string{"old", "crashed"} {
		if _, err := second.received(key); err == nil {
			t.Fatal(key, "was kept")
		}
	}
	try := upload{key: "fresh", from: 5, stop: func() {}}
	_, err = second.saveUpload("a.txt", 4, time.Time{}, strings.NewReader(" you"), try, true)
	must(t, err)
	if got, _ := os.ReadFile(filepath.Join(files, "a.txt")); string(got) != "hello you" {
		t.Fatalf("%q", got)
	}
	if left, _ := os.ReadDir(filepath.Join(files, incomingDir)); len(left) != 0 {
		t.Fatal(left)
	}
}

func TestABadResumePointIsRefused(t *testing.T) {
	p := newBench(t).pairedPhone()
	for _, from := range []string{"-1", "x"} {
		status, _ := p.do("PUT", "/v1/files/a", bytes.NewReader(nil), "Larder-Upload", "one", "Larder-From", from)
		if status != http.StatusBadRequest {
			t.Fatal(from, status)
		}
	}
	if status, _ := p.resume("a", "never", 3, "x"); status != 409 {
		t.Fatal(status)
	}
}

func TestStoppingTheServerKeepsWhatCame(t *testing.T) {
	data, files := t.TempDir(), t.TempDir()
	first, err := openStore(files, data, 0)
	must(t, err)
	body, sender := io.Pipe()
	try := upload{key: "cut", stop: func() { sender.CloseWithError(errReplaced) }}
	saved := make(chan error, 1)
	go func() {
		_, err := first.saveUpload("a.txt", 9, time.Time{}, body, try, true)
		saved <- err
	}()
	_, err = io.WriteString(sender, "hello")
	must(t, err)
	must(t, first.Close())
	if err := <-saved; err != errReplaced {
		t.Fatal(err)
	}
	second, err := openStore(files, data, 0)
	must(t, err)
	defer second.Close()
	if record, err := second.received("cut"); err != nil || record.Received != 5 {
		t.Fatal(record, err)
	}
}

func TestARunningServerDropsAnOldUpload(t *testing.T) {
	store, err := openStore(t.TempDir(), t.TempDir(), 0)
	must(t, err)
	defer store.Close()
	for _, key := range []string{"fresh", "old"} {
		try := upload{key: key, stop: func() {}}
		if _, err := store.saveUpload("a.txt", 9, time.Time{}, strings.NewReader("hello"), try, true); err != errShort {
			t.Fatal(err)
		}
	}
	before := time.Now().Add(-keepPartial - time.Hour)
	must(t, store.root.Chtimes(partialPath("old"), before, before))
	stop := store.tidyEvery(10 * time.Millisecond)
	for deadline := time.Now().Add(5 * time.Second); ; time.Sleep(10 * time.Millisecond) {
		if _, err := store.root.Stat(partialPath("old")); err != nil {
			break
		}
		if time.Now().After(deadline) {
			t.Fatal("the old upload is still there")
		}
	}
	stop()
	if _, err := store.received("fresh"); err != nil {
		t.Fatal(err)
	}
}

func TestTidyingLeavesARunningUploadAlone(t *testing.T) {
	store, err := openStore(t.TempDir(), t.TempDir(), 0)
	must(t, err)
	defer store.Close()
	slow, phone := io.Pipe()
	saved := make(chan error, 1)
	go func() {
		_, err := store.saveUpload("a.txt", 11, time.Time{}, slow, upload{key: "running", stop: func() {}}, true)
		saved <- err
	}()
	_, err = io.WriteString(phone, "hello")
	must(t, err)
	must(t, store.tidyIncoming(time.Now().Add(2*keepPartial)))
	_, err = io.WriteString(phone, " world")
	must(t, err)
	must(t, phone.Close())
	must(t, <-saved)
	if content, err := store.root.ReadFile("a.txt"); err != nil || string(content) != "hello world" {
		t.Fatalf("%q, %v", content, err)
	}
}

func TestStartingOverFreesTheOldPartBeforeAskingForSpace(t *testing.T) {
	store, err := openStore(t.TempDir(), t.TempDir(), 0)
	must(t, err)
	defer store.Close()
	try := upload{key: "one", stop: func() {}}
	if _, err := store.saveUpload("a.txt", 9, time.Time{}, strings.NewReader("hello"), try, true); err != errShort {
		t.Fatal(err)
	}
	store.keepFree = 1 << 60
	if _, err := store.saveUpload("a.txt", 9, time.Time{}, strings.NewReader("hello you"), try, true); err != errDiskFull {
		t.Fatal(err)
	}
	if _, err := store.root.Stat(partialPath("one")); err == nil {
		t.Fatal("the old part still takes up space")
	}
}
