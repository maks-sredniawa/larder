package main

import (
	"bytes"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/tls"
	"encoding/json"
	"errors"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"regexp"
	"runtime"
	"slices"
	"strings"
	"sync"
	"testing"
	"time"

	"rsc.io/qr"
)

type bench struct {
	t       *testing.T
	url     string
	files   string
	desk    *pairingDesk
	devices *deviceBook
	clock   time.Time
}

func newBench(t *testing.T) *bench {
	t.Helper()
	data, files := t.TempDir(), t.TempDir()
	identity, err := loadIdentity(data)
	must(t, err)
	devices, err := loadDevices(filepath.Join(data, "devices.json"))
	must(t, err)
	store, err := openStore(files, data, 0)
	must(t, err)
	b := &bench{t: t, files: files, devices: devices, clock: time.Now()}
	b.desk = &pairingDesk{devices: devices, now: func() time.Time { return b.clock }, invite: invitation{
		Name: "Home PC", KeyHash: identity.keyHash, Addresses: func() []string { return []string{"100.64.0.1:8790"} },
	}}
	server := httptest.NewUnstartedServer(phoneHandler("Home PC", devices, b.desk, store))
	server.TLS = identity.tlsConfig()
	server.StartTLS()
	t.Cleanup(func() { server.Close(); store.Close() })
	b.url = server.URL
	return b
}

func must(t *testing.T, err error) {
	t.Helper()
	if err != nil {
		t.Fatal(err)
	}
}

type phone struct {
	bench   *bench
	client  *http.Client
	keyHash string
}

func (b *bench) newPhone() *phone {
	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	must(b.t, err)
	der, err := selfSign(key, "phone")
	must(b.t, err)
	p := &phone{bench: b}
	p.client = &http.Client{Transport: &http.Transport{TLSClientConfig: &tls.Config{
		InsecureSkipVerify: true,
		Certificates:       []tls.Certificate{{Certificate: [][]byte{der}, PrivateKey: key}},
	}}}
	b.t.Cleanup(p.client.CloseIdleConnections)
	return p
}

func (b *bench) pairedPhone() *phone {
	p := b.newPhone()
	offer := b.desk.open()
	if status, body := p.claim(codeIn(b.t, offer.URI)); status != http.StatusAccepted {
		b.t.Fatalf("claim: %d %s", status, body)
	}
	must(b.t, b.desk.decide(offer.ID, true))
	return p
}

func codeIn(t *testing.T, uri string) string {
	t.Helper()
	parsed, err := url.Parse(uri)
	must(t, err)
	return parsed.Query().Get("c")
}

func (p *phone) dial() *tls.Conn {
	p.bench.t.Helper()
	config := p.client.Transport.(*http.Transport).TLSClientConfig.Clone()
	config.NextProtos = []string{"http/1.1"}
	connection, err := tls.Dial("tcp", strings.TrimPrefix(p.bench.url, "https://"), config)
	must(p.bench.t, err)
	return connection
}

func (b *bench) waitForIncoming(count int) {
	b.t.Helper()
	var left []os.DirEntry
	for range 100 {
		if left, _ = os.ReadDir(filepath.Join(b.files, incomingDir)); len(left) == count {
			return
		}
		time.Sleep(20 * time.Millisecond)
	}
	b.t.Fatalf("%d partial uploads, want %d", len(left), count)
}

func (p *phone) do(method, path string, body io.Reader, headers ...string) (int, string) {
	p.bench.t.Helper()
	request, err := http.NewRequest(method, p.bench.url+path, body)
	must(p.bench.t, err)
	for i := 0; i < len(headers); i += 2 {
		request.Header.Set(headers[i], headers[i+1])
	}
	response, err := p.client.Do(request)
	must(p.bench.t, err)
	defer response.Body.Close()
	content, err := io.ReadAll(response.Body)
	must(p.bench.t, err)
	return response.StatusCode, string(content)
}

func (p *phone) claim(code string) (int, string) {
	body, _ := json.Marshal(claimRequest{Code: code, Name: "Pixel"})
	return p.do("POST", "/v1/pair", bytes.NewReader(body))
}

func (p *phone) expect(status int, method, path, body string) string {
	p.bench.t.Helper()
	got, content := p.do(method, path, strings.NewReader(body))
	if got != status {
		p.bench.t.Fatalf("%s %s: got %d, want %d: %s", method, path, got, status, content)
	}
	return content
}

func TestAnUnpairedPhoneReachesNothing(t *testing.T) {
	b := newBench(t)
	must(t, os.WriteFile(filepath.Join(b.files, "secret.txt"), []byte("x"), 0o600))
	stranger := b.newPhone()
	stranger.expect(401, "GET", "/v1/server", "")
	stranger.expect(401, "GET", "/v1/folders/", "")
	stranger.expect(401, "GET", "/v1/files/secret.txt", "")
	stranger.expect(401, "PUT", "/v1/files/new.txt", "x")
	stranger.expect(401, "POST", "/v1/folders/new", "")
}

func TestAConnectionWithoutACertificateIsRefused(t *testing.T) {
	b := newBench(t)
	client := &http.Client{Transport: &http.Transport{TLSClientConfig: &tls.Config{InsecureSkipVerify: true}}}
	if response, err := client.Get(b.url + "/v1/pair"); err == nil {
		response.Body.Close()
		t.Fatalf("got %d, want a refused handshake", response.StatusCode)
	}
}

func TestPairingNeedsTheOwnersApproval(t *testing.T) {
	b := newBench(t)
	p := b.newPhone()
	offer := b.desk.open()
	_, claimed := p.claim(codeIn(t, offer.URI))
	p.expect(401, "GET", "/v1/server", "")

	status := b.desk.status(offer.ID)
	if status.State != pairingClaimed || status.DeviceName != "Pixel" || !strings.Contains(claimed, status.Number) {
		t.Fatalf("owner sees %+v, phone sees %s", status, claimed)
	}
	if state := p.expect(200, "GET", "/v1/pair", ""); !strings.Contains(state, "waiting") {
		t.Fatal(state)
	}
	must(t, b.desk.decide(offer.ID, true))
	if state := p.expect(200, "GET", "/v1/pair", ""); !strings.Contains(state, "paired") {
		t.Fatal(state)
	}
	p.expect(200, "GET", "/v1/server", "")
}

func TestARefusedPhoneStaysOut(t *testing.T) {
	b := newBench(t)
	p := b.newPhone()
	offer := b.desk.open()
	p.claim(codeIn(t, offer.URI))
	must(t, b.desk.decide(offer.ID, false))
	p.expect(401, "GET", "/v1/server", "")
	if status, _ := p.claim(codeIn(t, offer.URI)); status != 403 {
		t.Fatalf("the refused code still works: %d", status)
	}
}

func TestACodeServesOnePhoneOnce(t *testing.T) {
	b := newBench(t)
	first, second := b.newPhone(), b.newPhone()
	offer := b.desk.open()
	code := codeIn(t, offer.URI)
	first.claim(code)
	if status, _ := second.claim(code); status != 403 {
		t.Fatalf("a second phone used the code: %d", status)
	}
	if status, _ := first.claim(code); status != 202 {
		t.Fatalf("the first phone could not retry: %d", status)
	}
	must(t, b.desk.decide(offer.ID, true))
	if status, _ := second.claim(code); status != 403 {
		t.Fatalf("the code outlived its pairing: %d", status)
	}
}

func TestACodeExpires(t *testing.T) {
	b := newBench(t)
	offer := b.desk.open()
	b.clock = b.clock.Add(pairingWindow)
	if status, _ := b.newPhone().claim(codeIn(t, offer.URI)); status != 403 {
		t.Fatalf("got %d", status)
	}
	if err := b.desk.decide(offer.ID, true); err == nil {
		t.Fatal("an expired pairing was approved")
	}
}

func TestAPhoneThatGoesBackWithdrawsItsRequest(t *testing.T) {
	b := newBench(t)
	p := b.newPhone()
	offer := b.desk.open()
	p.claim(codeIn(t, offer.URI))
	b.newPhone().expect(204, "DELETE", "/v1/pair", "")
	if state := b.desk.status(offer.ID).State; state != pairingClaimed {
		t.Fatal("another phone withdrew it:", state)
	}
	p.expect(204, "DELETE", "/v1/pair", "")
	if state := b.desk.status(offer.ID).State; state != pairingWithdrawn {
		t.Fatal(state)
	}
	if err := b.desk.decide(offer.ID, true); err == nil {
		t.Fatal("a phone that went away was let in")
	}
}

func TestANewerPairingSaysItReplacedTheOlder(t *testing.T) {
	b := newBench(t)
	old := b.desk.open()
	b.desk.open()
	if state := b.desk.status(old.ID).State; state != pairingReplaced {
		t.Fatal(state)
	}
}

func TestAnOldApprovalCannotLetInANewerPhone(t *testing.T) {
	b := newBench(t)
	old := b.desk.open()
	newer := b.desk.open()
	b.newPhone().claim(codeIn(t, newer.URI))
	if err := b.desk.decide(old.ID, true); err == nil {
		t.Fatal("the replaced pairing approved the newer phone")
	}
}

func TestARevokedPhoneIsCutOffOnItsOpenConnection(t *testing.T) {
	b := newBench(t)
	p, other := b.pairedPhone(), b.pairedPhone()
	p.expect(200, "GET", "/v1/server", "")
	found, err := b.devices.remove(b.devices.all()[0].ID)
	must(t, err)
	if !found {
		t.Fatal("device not found")
	}
	p.expect(401, "GET", "/v1/server", "")
	other.expect(200, "GET", "/v1/server", "")
}

func TestRevokingStopsAnUploadInProgress(t *testing.T) {
	b := newBench(t)
	p := b.pairedPhone()
	body, sender := io.Pipe()
	request, err := http.NewRequest("PUT", b.url+"/v1/files/late.bin", body)
	must(t, err)
	request.ContentLength = 2
	status := make(chan int, 1)
	go func() {
		response, err := p.client.Do(request)
		if err != nil {
			status <- 0
			return
		}
		response.Body.Close()
		status <- response.StatusCode
	}()
	_, err = io.WriteString(sender, "a")
	must(t, err)
	b.waitForIncoming(1)

	_, err = b.devices.remove(b.devices.all()[0].ID)
	must(t, err)
	io.WriteString(sender, "b")
	if got := <-status; got != 401 {
		t.Fatalf("got %d", got)
	}
	if _, err := os.Stat(filepath.Join(b.files, "late.bin")); err == nil {
		t.Fatal("the revoked phone's upload was kept")
	}
}

func TestRevokingStopsADownloadInProgress(t *testing.T) {
	b := newBench(t)
	p := b.pairedPhone()
	const size = 64 << 20
	must(t, os.WriteFile(filepath.Join(b.files, "big.bin"), nil, 0o600))
	must(t, os.Truncate(filepath.Join(b.files, "big.bin"), size))
	response, err := p.client.Get(b.url + "/v1/files/big.bin")
	must(t, err)
	defer response.Body.Close()
	if response.StatusCode != 200 || response.ContentLength != size {
		t.Fatal(response.StatusCode, response.ContentLength)
	}
	_, err = b.devices.remove(b.devices.all()[0].ID)
	must(t, err)
	if got, err := io.Copy(io.Discard, response.Body); err == nil || got >= size {
		t.Fatalf("the revoked phone received %d of %d bytes: %v", got, size, err)
	}
}

func TestAnUnpairedPhoneCannotHoldAConnectionOpen(t *testing.T) {
	usual := unpairedReadLimit
	t.Cleanup(func() { unpairedReadLimit = usual })
	unpairedReadLimit = 100 * time.Millisecond
	b := newBench(t)
	for _, line := range []string{"POST /v1/pair", "GET /v1/pair", "PUT /v1/files/a.bin"} {
		connection := b.newPhone().dial()
		_, err := io.WriteString(connection, line+" HTTP/1.1\r\nHost: larder\r\nContent-Length: 1000\r\n\r\n")
		must(t, err)
		must(t, connection.SetReadDeadline(time.Now().Add(3*time.Second)))
		if _, err := io.Copy(io.Discard, connection); errors.Is(err, os.ErrDeadlineExceeded) {
			t.Errorf("%s was still held open", line)
		}
		connection.Close()
	}
}

func TestPairedPhonesSurviveARestart(t *testing.T) {
	path := filepath.Join(t.TempDir(), "devices.json")
	book, err := loadDevices(path)
	must(t, err)
	must(t, book.add("Pixel", "key", time.Now()))
	again, err := loadDevices(path)
	must(t, err)
	if !again.isPaired("key") {
		t.Fatal("the phone was forgotten")
	}
}

func TestTheServerKeySurvivesARestart(t *testing.T) {
	dir := t.TempDir()
	first, err := loadIdentity(dir)
	must(t, err)
	second, err := loadIdentity(dir)
	must(t, err)
	if first.keyHash != second.keyHash {
		t.Fatal("the pinned key changed")
	}
}

func TestUploadBrowseDownload(t *testing.T) {
	b := newBench(t)
	p := b.pairedPhone()
	p.expect(201, "POST", "/v1/folders/Za%C5%BC%C3%B3%C5%82%C4%87%20%231", "")
	taken := time.Date(2024, 5, 1, 12, 0, 0, 0, time.UTC)
	status, body := p.do("PUT", "/v1/files/Za%C5%BC%C3%B3%C5%82%C4%87%20%231/a%23b.txt",
		strings.NewReader("hello larder"), "Larder-Modified", "1714564800000")
	if status != 201 {
		t.Fatal(status, body)
	}

	info, err := os.Stat(filepath.Join(b.files, "Zażółć #1", "a#b.txt"))
	must(t, err)
	if !info.ModTime().Equal(taken) {
		t.Fatalf("modified %v", info.ModTime())
	}
	var listing struct{ Entries []entry }
	must(t, json.Unmarshal([]byte(p.expect(200, "GET", "/v1/folders/Za%C5%BC%C3%B3%C5%82%C4%87%20%231", "")), &listing))
	if len(listing.Entries) != 1 || listing.Entries[0] != (entry{"a#b.txt", false, 12, taken.UnixMilli()}) {
		t.Fatalf("%+v", listing)
	}
	if status, body = p.do("GET", "/v1/files/Za%C5%BC%C3%B3%C5%82%C4%87%20%231/a%23b.txt", nil, "Range", "bytes=6-"); status != 206 || body != "larder" {
		t.Fatal(status, body)
	}
}

func TestANameTheSystemCannotStoreIsRefused(t *testing.T) {
	p := newBench(t).pairedPhone()
	names := []string{strings.Repeat("x", 300)}
	if runtime.GOOS == "windows" {
		names = append(names, "a%3Fb.txt", "a%3Ab.txt", "NUL", "x%5C..%5C.larder-root")
	}
	for _, name := range names {
		p.expect(400, "PUT", "/v1/files/"+name, "x")
	}
}

func TestAFolderPathMayEndWithASlash(t *testing.T) {
	b := newBench(t)
	p := b.pairedPhone()
	p.expect(201, "POST", "/v1/folders/photos/", "")
	p.expect(200, "GET", "/v1/folders/photos/", "")
	p.expect(400, "PUT", "/v1/files/photos/", "x")
}

func TestAnUploadNeverReplacesAFile(t *testing.T) {
	b := newBench(t)
	p := b.pairedPhone()
	p.expect(201, "PUT", "/v1/files/a.txt", "first")
	p.expect(409, "PUT", "/v1/files/a.txt", "second")
	if got := p.expect(200, "GET", "/v1/files/a.txt", ""); got != "first" {
		t.Fatal(got)
	}
}

func TestOnlyOneOfTwoRacingUploadsWins(t *testing.T) {
	b := newBench(t)
	p := b.pairedPhone()
	var wait sync.WaitGroup
	statuses := make([]int, 8)
	for i := range statuses {
		wait.Go(func() {
			request, _ := http.NewRequest("PUT", b.url+"/v1/files/race.txt", strings.NewReader("x"))
			if response, err := p.client.Do(request); err == nil {
				response.Body.Close()
				statuses[i] = response.StatusCode
			}
		})
	}
	wait.Wait()
	slices.Sort(statuses)
	if statuses[0] != 201 || statuses[1] != 409 || statuses[7] != 409 {
		t.Fatal(statuses)
	}
}

func TestACutUploadLeavesNothingBehind(t *testing.T) {
	b := newBench(t)
	p := b.pairedPhone()
	connection := p.dial()
	_, err := io.WriteString(connection, "PUT /v1/files/cut.bin HTTP/1.1\r\nHost: larder\r\nContent-Length: 1000\r\n\r\npartial")
	must(t, err)
	must(t, connection.CloseWrite())
	io.Copy(io.Discard, connection)
	connection.Close()

	p.expect(404, "GET", "/v1/files/cut.bin", "")
	b.waitForIncoming(0)
}

func TestPathsStayInsideTheFolder(t *testing.T) {
	b := newBench(t)
	p := b.pairedPhone()
	outside := filepath.Join(t.TempDir(), "outside.txt")
	must(t, os.WriteFile(outside, []byte("private"), 0o600))
	must(t, os.Symlink(outside, filepath.Join(b.files, "link.txt")))
	must(t, os.Symlink(filepath.Dir(outside), filepath.Join(b.files, "linked")))

	for _, path := range []string{
		"%2e%2e/outside.txt", "..%2foutside.txt", "a%2f..%2f..%2foutside.txt", "%2fetc%2fpasswd",
		"link.txt", "linked/outside.txt", ".larder-root", ".LARDER-root", "a%00b",
	} {
		if status, body := p.do("GET", "/v1/files/"+path, nil); status < 400 {
			t.Errorf("GET %s: %d %s", path, status, body)
		}
		if status, _ := p.do("PUT", "/v1/files/"+path, strings.NewReader("x")); status < 400 {
			t.Errorf("PUT %s: %d", path, status)
		}
	}
	p.expect(403, "GET", "/v1/files/link.txt", "")
	p.expect(403, "GET", "/v1/folders/linked", "")
	p.expect(403, "POST", "/v1/folders/linked/new", "")
	p.expect(403, "PUT", "/v1/files/linked/planted.txt", "x")
	p.do("PUT", "/v1/files/linked/planted.txt", strings.NewReader("x"))
	if _, err := os.Stat(filepath.Join(filepath.Dir(outside), "planted.txt")); err == nil {
		t.Error("an upload escaped through a symlink")
	}
	if listing := p.expect(200, "GET", "/v1/folders/", ""); strings.Contains(listing, "link") || strings.Contains(listing, "larder") {
		t.Error(listing)
	}
}

func TestAnUploadThatWouldFillTheDiskIsRefused(t *testing.T) {
	store, err := openStore(t.TempDir(), t.TempDir(), 1<<60)
	must(t, err)
	defer store.Close()
	if _, err := store.save("a", 1, time.Time{}, strings.NewReader("x")); err != errDiskFull {
		t.Fatal(err)
	}
}

func TestAnUnmountedDriveIsNoticed(t *testing.T) {
	data, files := t.TempDir(), filepath.Join(t.TempDir(), "drive")
	must(t, os.Mkdir(files, 0o755))
	store, err := openStore(files, data, 0)
	must(t, err)
	store.Close()
	if store, err = openStore(files, data, 0); err != nil {
		t.Fatal("a normal restart was refused:", err)
	}
	store.Close()
	must(t, os.RemoveAll(files))
	must(t, os.Mkdir(files, 0o755))
	if _, err := openStore(files, data, 0); err == nil {
		t.Fatal("the empty mount point was accepted")
	}
	if left, err := os.ReadDir(files); err != nil || len(left) != 0 {
		t.Fatal("the refused folder was touched:", left, err)
	}
}

func TestTheDataFolderCannotBeShared(t *testing.T) {
	files, outside := t.TempDir(), t.TempDir()
	inside := filepath.Join(files, ".config", "larder")
	must(t, os.MkdirAll(inside, 0o700))
	dataLink, filesLink := filepath.Join(outside, "data-link"), filepath.Join(outside, "files-link")
	must(t, os.Symlink(inside, dataLink))
	must(t, os.Symlink(files, filesLink))

	const portThatCannotOpen = "--port=-1"
	for _, c := range []struct {
		files, data string
		refused     bool
	}{
		{files, files, true},
		{files, inside, true},
		{files, filepath.Join(files, "new"), true},
		{files, dataLink, true},
		{filesLink, inside, true},
		{files, filepath.Join(outside, "data"), false},
		{inside, filepath.Join(files, "beside"), false},
	} {
		err := serve([]string{"--files", c.files, "--data", c.data, portThatCannotOpen})
		if errors.Is(err, errDataDir) != c.refused {
			t.Errorf("--files %s --data %s: %v", c.files, c.data, err)
		}
		if _, err := os.Stat(filepath.Join(c.data, "server-key.pem")); c.refused && err == nil {
			t.Errorf("a key was written to %s", c.data)
		}
	}
}

func TestARefusedSecondStartLeavesUploadsAlone(t *testing.T) {
	// macOS allows a socket's path 104 bytes, and t.TempDir() uses most of them.
	data, err := os.MkdirTemp("", "larder")
	must(t, err)
	t.Cleanup(func() { os.RemoveAll(data) })
	files := t.TempDir()
	admin, err := listenAdmin(data)
	must(t, err)
	defer admin.Close()
	store, err := openStore(files, data, 0)
	must(t, err)
	defer store.Close()

	body, sender := io.Pipe()
	saved := make(chan error, 1)
	go func() {
		_, err := store.save("a.txt", 2, time.Time{}, body)
		saved <- err
	}()
	_, err = io.WriteString(sender, "a")
	must(t, err)
	if err := serve([]string{"--files", files, "--data", data, "--port=0"}); err == nil {
		t.Fatal("a second server started")
	}
	_, err = io.WriteString(sender, "b")
	must(t, err)
	must(t, <-saved)
}

func TestOneFolderHasOneServer(t *testing.T) {
	files := t.TempDir()
	first, err := openStore(files, t.TempDir(), 0)
	must(t, err)
	if _, err := openStore(files, t.TempDir(), 0); err != errFolderInUse {
		t.Fatal(err)
	}
	first.Close()
	second, err := openStore(files, t.TempDir(), 0)
	must(t, err)
	second.Close()
}

func TestStoppingDoesNotWaitForAStuckTransfer(t *testing.T) {
	entered := make(chan struct{})
	server := httptest.NewServer(http.HandlerFunc(func(_ http.ResponseWriter, r *http.Request) {
		close(entered)
		<-r.Context().Done()
	}))
	defer server.Close()
	go http.Get(server.URL)
	<-entered
	must(t, finish(server.Config, 50*time.Millisecond))
}

func TestUploadsTogetherKeepTheReserve(t *testing.T) {
	files := t.TempDir()
	free, _, err := diskSpace(files)
	must(t, err)
	store, err := openStore(files, t.TempDir(), free/2)
	must(t, err)
	defer store.Close()
	size := free / 3

	body, sender := io.Pipe()
	first := make(chan error, 1)
	go func() {
		_, err := store.save("first", size, time.Time{}, body)
		first <- err
	}()
	_, err = io.WriteString(sender, "x")
	must(t, err)
	if left, _, err := store.space(); err != nil || left > free/4 {
		t.Fatalf("%d of %d bytes are still offered: %v", left, free, err)
	}
	if _, err := store.save("second", size, time.Time{}, strings.NewReader("")); err != errDiskFull {
		t.Fatal("while the first is running:", err)
	}
	sender.Close()
	if err := <-first; err != errShort {
		t.Fatal(err)
	}
	if _, err := store.save("second", size, time.Time{}, strings.NewReader("")); err != errShort {
		t.Fatal("after the first ended:", err)
	}
	if store.pending != 0 {
		t.Fatal(store.pending)
	}
}

func TestThePairingLinkCarriesWhatThePhoneNeeds(t *testing.T) {
	b := newBench(t)
	link, err := url.Parse(b.desk.open().URI)
	must(t, err)
	query := link.Query()
	if link.Scheme != "larder" || query.Get("n") != "Home PC" || query.Get("k") != b.desk.invite.KeyHash ||
		query.Get("a") != "100.64.0.1:8790" || len(query.Get("c")) < 26 {
		t.Fatal(link)
	}
}

func TestTheTerminalCodeLeavesNoStripesBetweenLines(t *testing.T) {
	const link = "larder://pair?c=ABCDEFGH"
	printed, err := terminalQR(link)
	must(t, err)
	code, err := qr.Encode(link, qr.L)
	must(t, err)
	cell := regexp.MustCompile("\x1b\\[\\d+;(40|107)m([ ▄])")
	for row, line := range strings.Split(strings.TrimSpace(printed), "\n") {
		cells := cell.FindAllStringSubmatch(line, -1)
		if len(cells) != code.Size+2*quietZone {
			t.Fatalf("line %d has %d cells that set their own colour, want %d", row, len(cells), code.Size+2*quietZone)
		}
		for column, found := range cells {
			x, y := column-quietZone, 2*row-quietZone
			upper := found[1] == "40"
			lower := upper != (found[2] == "▄")
			if upper != code.Black(x, y) || lower != code.Black(x, y+1) {
				t.Fatalf("%q at %d, %d", found[0], x, y)
			}
		}
	}
}

func TestTailscaleComesFirstAndContainersAreLeftOut(t *testing.T) {
	var found []net.Addr
	for _, address := range []string{"127.0.0.1/8", "192.168.1.5/24", "172.17.0.1/16", "100.101.1.2/32", "fe80::1/64"} {
		ip, network, err := net.ParseCIDR(address)
		must(t, err)
		found = append(found, &net.IPNet{IP: ip, Mask: network.Mask})
	}
	if got := detectedAddresses(found, 8790); !slices.Equal(got, []string{"100.101.1.2:8790", "192.168.1.5:8790"}) {
		t.Fatal(got)
	}
}
