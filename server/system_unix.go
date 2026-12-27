//go:build linux || darwin

package main

import (
	"errors"
	"os"
	"syscall"
)

// What this system answers to a name it cannot store.
const errNameRefused = syscall.ENAMETOOLONG

func lockFile(file *os.File) error {
	err := syscall.Flock(int(file.Fd()), syscall.LOCK_EX|syscall.LOCK_NB)
	if errors.Is(err, syscall.EWOULDBLOCK) {
		return errFolderInUse
	}
	return err
}
