package main

import (
	"cmp"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/binary"
	"errors"
	"fmt"
	"net/url"
	"strings"
	"sync"
	"time"
	"unicode"
)

const pairingWindow = 5 * time.Minute

const (
	pairingOpen      = "open"
	pairingClaimed   = "claimed"
	pairingExpired   = "expired"
	pairingReplaced  = "replaced"
	pairingWithdrawn = "withdrawn"
)

var (
	errBadCode    = errors.New("this code is wrong, used or expired")
	errNoPairing  = errors.New("this pairing is over")
	errNotClaimed = errors.New("no phone has used this code yet")
)

type invitation struct {
	Name      string
	KeyHash   string
	Addresses func() []string
}

type pairingOffer struct {
	ID        string    `json:"id"`
	URI       string    `json:"uri"`
	ExpiresAt time.Time `json:"expiresAt"`
}

type pairingStatus struct {
	State      string `json:"state"`
	DeviceName string `json:"deviceName,omitempty"`
	Number     string `json:"number,omitempty"`
}

type pairingDecision struct {
	Approve bool `json:"approve"`
}

type pairingAttempt struct {
	id, code            string
	expiresAt           time.Time
	keyHash, deviceName string
}

type pairingDesk struct {
	mu      sync.Mutex
	devices *deviceBook
	now     func() time.Time
	invite  invitation
	current *pairingAttempt
	ended   map[string]string
}

func (p *pairingDesk) live() *pairingAttempt {
	if p.current != nil && !p.now().Before(p.current.expiresAt) {
		p.current = nil
	}
	return p.current
}

func (p *pairingDesk) end(how string) {
	if p.ended == nil {
		p.ended = map[string]string{}
	}
	p.ended[p.current.id] = how
	p.current = nil
}

func (p *pairingDesk) open() pairingOffer {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.live() != nil {
		p.end(pairingReplaced)
	}
	p.current = &pairingAttempt{id: rand.Text(), code: rand.Text(), expiresAt: p.now().Add(pairingWindow)}
	query := url.Values{
		"v": {"1"}, "n": {p.invite.Name}, "k": {p.invite.KeyHash},
		"c": {p.current.code}, "a": p.invite.Addresses(),
	}
	return pairingOffer{ID: p.current.id, URI: "larder://pair?" + query.Encode(), ExpiresAt: p.current.expiresAt}
}

func (p *pairingDesk) claim(code, deviceName, keyHash string) (string, error) {
	p.mu.Lock()
	defer p.mu.Unlock()
	attempt := p.live()
	if attempt == nil || subtle.ConstantTimeCompare([]byte(code), []byte(attempt.code)) != 1 {
		return "", errBadCode
	}
	if attempt.keyHash != "" && attempt.keyHash != keyHash {
		return "", errBadCode
	}
	if attempt.keyHash == "" {
		attempt.keyHash, attempt.deviceName = keyHash, printableName(deviceName)
		attempt.expiresAt = p.now().Add(pairingWindow)
	}
	return checkNumber(keyHash), nil
}

func (p *pairingDesk) status(id string) pairingStatus {
	p.mu.Lock()
	defer p.mu.Unlock()
	attempt := p.live()
	switch {
	case attempt == nil || attempt.id != id:
		return pairingStatus{State: cmp.Or(p.ended[id], pairingExpired)}
	case attempt.keyHash == "":
		return pairingStatus{State: pairingOpen}
	}
	return pairingStatus{State: pairingClaimed, DeviceName: attempt.deviceName, Number: checkNumber(attempt.keyHash)}
}

func (p *pairingDesk) decide(id string, approve bool) error {
	p.mu.Lock()
	defer p.mu.Unlock()
	attempt := p.live()
	if attempt == nil || attempt.id != id {
		return errNoPairing
	}
	if attempt.keyHash == "" {
		return errNotClaimed
	}
	if approve {
		if err := p.devices.add(attempt.deviceName, attempt.keyHash, p.now()); err != nil {
			return err
		}
	}
	p.current = nil
	return nil
}

func (p *pairingDesk) withdraw(keyHash string) {
	p.mu.Lock()
	defer p.mu.Unlock()
	if attempt := p.live(); attempt != nil && attempt.keyHash == keyHash {
		p.end(pairingWithdrawn)
	}
}

func (p *pairingDesk) isWaiting(keyHash string) bool {
	p.mu.Lock()
	defer p.mu.Unlock()
	attempt := p.live()
	return attempt != nil && attempt.keyHash == keyHash
}

func checkNumber(keyHash string) string {
	sum := sha256.Sum256([]byte("larder-check:" + keyHash))
	number := binary.BigEndian.Uint32(sum[:4]) % 1_000_000
	return fmt.Sprintf("%03d %03d", number/1000, number%1000)
}

func printableName(name string) string {
	clean := strings.TrimSpace(strings.Map(func(r rune) rune {
		if unicode.IsPrint(r) {
			return r
		}
		return -1
	}, name))
	if runes := []rune(clean); len(runes) > 60 {
		clean = string(runes[:60])
	}
	if clean == "" {
		return "Unnamed phone"
	}
	return clean
}
