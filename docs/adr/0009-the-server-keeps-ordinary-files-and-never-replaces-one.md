# The server keeps ordinary files, and an upload never replaces one

## Context

The files are the owner's only reason to run Larder. They must stay readable if Larder goes away, and
no fault in the app may destroy one.

## Decision

- The shared folder holds the files under their own names, with no database beside them. The names
  Larder needs for itself start with `.larder-` and are hidden from phones.
- An upload is written to `.larder-incoming`, synced, and moved into place only when complete. If the
  name is taken the server answers `409 exists`.
- There is no delete, rename or replace in the first version.
- Paths are opened through Go's `os.Root`, so neither `..` nor a symlink leads out of the folder.
- The folder is marked on first use. If the marker is missing later, the server refuses to start: a
  drive that is not mounted leaves an empty folder, and uploads would fill the system disk.
- One server shares a folder at a time, held by a lock on `.larder-lock`: two would clear each other's
  unfinished uploads.
- An upload that would leave less than `--keep-free` GiB (5 by default) is refused.

## Alternatives

- **End-to-end encryption.** The server is the owner's own machine, and encrypted files could not be
  opened there without Larder. Disk encryption covers a stolen drive.
- **Two-way sync.** Conflicts and spread deletions are how sync tools lose data. Not before the simple
  version has proved itself.
- **WebDAV.** Many clients exist, but its overwrite and delete semantics are what this refuses.

## Consequences

- Larder is one copy, not a backup. The owner still needs a second copy of anything that matters.
- An upload that finds the server out of reach waits and tries again by itself: when Larder is opened, when the
  server answers, and from time to time in the background. One that has begun stops and asks, because starting
  again from zero costs data. For the same reason one that Android cuts off in the background is not tried there again,
  and carries on when Larder is opened.
- An interrupted upload starts again from zero. When the address dies under it, the app first looks whether the
  file arrived, then sends it again through an address that answers. Resuming comes with automatic photo backup, where
  large videos make it matter.
- A program on the server that creates the same name in the instant between the check and the move
  can still be overwritten; two phones cannot do that to each other.
- On Android 8 and 9 a download that replaces a file is copied over it in place, since the system's file picker offers
  no atomic swap. If the app dies during that copy, a partial file keeps the real name until the app is next opened.
  The old file waits outside the cache and goes back then.
