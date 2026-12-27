package main

import (
	"crypto/rand"
	"encoding/json"
	"errors"
	"io/fs"
	"os"
	"slices"
	"strings"
	"sync"
	"time"
)

type device struct {
	ID       string    `json:"id"`
	Name     string    `json:"name"`
	KeyHash  string    `json:"keyHash"`
	PairedAt time.Time `json:"pairedAt"`
}

type deviceBook struct {
	mu      sync.RWMutex
	path    string
	devices []device
}

func loadDevices(path string) (*deviceBook, error) {
	book := &deviceBook{path: path, devices: []device{}}
	encoded, err := os.ReadFile(path)
	if errors.Is(err, fs.ErrNotExist) {
		return book, nil
	}
	if err != nil {
		return nil, err
	}
	return book, json.Unmarshal(encoded, &book.devices)
}

func (b *deviceBook) save(devices []device) error {
	encoded, err := json.MarshalIndent(devices, "", "  ")
	if err != nil {
		return err
	}
	if err := writeFileAtomically(b.path, encoded); err != nil {
		return err
	}
	b.devices = devices
	return nil
}

func (b *deviceBook) all() []device {
	b.mu.RLock()
	defer b.mu.RUnlock()
	return slices.Clone(b.devices)
}

func (b *deviceBook) isPaired(keyHash string) bool {
	b.mu.RLock()
	defer b.mu.RUnlock()
	return slices.ContainsFunc(b.devices, func(d device) bool { return d.KeyHash == keyHash })
}

func (b *deviceBook) add(name, keyHash string, at time.Time) error {
	b.mu.Lock()
	defer b.mu.Unlock()
	others := slices.DeleteFunc(slices.Clone(b.devices), func(d device) bool { return d.KeyHash == keyHash })
	id := strings.ToLower(rand.Text()[:8])
	return b.save(append(others, device{ID: id, Name: name, KeyHash: keyHash, PairedAt: at}))
}

func (b *deviceBook) remove(id string) (bool, error) {
	b.mu.Lock()
	defer b.mu.Unlock()
	rest := slices.DeleteFunc(slices.Clone(b.devices), func(d device) bool { return d.ID == id })
	if len(rest) == len(b.devices) {
		return false, nil
	}
	return true, b.save(rest)
}
