package main

import (
	"bytes"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/tls"
	"encoding/json"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"sync"
	"testing"
	"time"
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
	status, body := p.do("PUT", "/v1/files/Za%C5%BC%C3%B3%C5%82%C4%87%20%231/a%3Fb.txt",
		strings.NewReader("hello larder"), "Larder-Modified", "1714564800000")
	if status != 201 {
		t.Fatal(status, body)
	}

	info, err := os.Stat(filepath.Join(b.files, "Zażółć #1", "a?b.txt"))
	must(t, err)
	if !info.ModTime().Equal(taken) {
		t.Fatalf("modified %v", info.ModTime())
	}
	var listing struct{ Entries []entry }
	must(t, json.Unmarshal([]byte(p.expect(200, "GET", "/v1/folders/Za%C5%BC%C3%B3%C5%82%C4%87%20%231", "")), &listing))
	if len(listing.Entries) != 1 || listing.Entries[0] != (entry{"a?b.txt", false, 12, taken.UnixMilli()}) {
		t.Fatalf("%+v", listing)
	}
	if status, body = p.do("GET", "/v1/files/Za%C5%BC%C3%B3%C5%82%C4%87%20%231/a%3Fb.txt", nil, "Range", "bytes=6-"); status != 206 || body != "larder" {
		t.Fatal(status, body)
	}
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
	config := p.client.Transport.(*http.Transport).TLSClientConfig.Clone()
	config.NextProtos = []string{"http/1.1"}
	connection, err := tls.Dial("tcp", strings.TrimPrefix(b.url, "https://"), config)
	must(t, err)
	_, err = io.WriteString(connection, "PUT /v1/files/cut.bin HTTP/1.1\r\nHost: larder\r\nContent-Length: 1000\r\n\r\npartial")
	must(t, err)
	must(t, connection.CloseWrite())
	io.Copy(io.Discard, connection)
	connection.Close()

	p.expect(404, "GET", "/v1/files/cut.bin", "")
	for range 50 {
		if left, _ := os.ReadDir(filepath.Join(b.files, incomingDir)); len(left) == 0 {
			return
		}
		time.Sleep(20 * time.Millisecond)
	}
	t.Fatal("the partial upload was kept")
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
	_, err = terminalQR(link.String())
	must(t, err)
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
