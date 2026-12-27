package main

import (
	"errors"
	"os"

	"golang.org/x/sys/windows"
)

// What this system answers to a name it cannot store.
const errNameRefused = windows.ERROR_INVALID_NAME

func lockFile(file *os.File) error {
	const flags = windows.LOCKFILE_EXCLUSIVE_LOCK | windows.LOCKFILE_FAIL_IMMEDIATELY
	err := windows.LockFileEx(windows.Handle(file.Fd()), flags, 0, 1, 0, new(windows.Overlapped))
	if errors.Is(err, windows.ERROR_LOCK_VIOLATION) {
		return errFolderInUse
	}
	return err
}
