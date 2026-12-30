# Phase 2 — Sharing in, and photos that back themselves up

Sequence lives in [`PLAN.md`](PLAN.md); the live worklist lives in [`DOD.md`](DOD.md). This file covers the phase's last
part, photo backup: [ADR-0010](adr/0010-photo-backup-is-its-own-engine-and-only-ever-adds.md) says why it works the way
it does, and the words are in [`CONTEXT.md`](../CONTEXT.md).

**What closing this phase means.** Today the user sends a file when they think of it. After it, a photo taken with
Larder closed is on the computer a few minutes later, byte for byte, with the place it was taken.

## 0. What this phase inherits

- Uploads that resume and never replace a file (ADR-0009). The backup calls the same `ServerApi.upload`.
- WorkManager with a `dataSync` foreground service, which Android 12 and newer allow only once the app is open.
- The pickers' missing location (ADR-0002), which is why this part needs the photo library at all.

## What is in, and what is deliberately not

**In:** one server, the camera's album and any others the user ticks, photos and videos, old and new, Wi-Fi only unless
mobile data is allowed.

**Not in, and each with a reason rather than a phase:**

- **Freeing space on the phone.** Larder keeps one copy. Deleting the other would make it the only one.
- **Several servers at once, a start date, photos without videos.** Nobody asked, and each is a state to explain.
- **A list of what could not be read.** The count is there. The list waits for a case where it would have helped.
- **A reminder after days without a finished backup.** A computer that is off is an ordinary week for some. The screen
  shows the date instead.

## The asks (`PLAN.md` rule 4)

| Ask | When | What a no costs, and where it says so |
| --- | --- | --- |
| Photo library and media location, one question | the backup switch is turned on | the backup stays off; after the last ask a banner leads to Android's settings |
| The same, taken away later | on every return to the app, and in each pass | a banner on the backup screen, "!" on Transfers, a notification |
| Only selected photos (Android 14+) | as above | what was picked is backed up; a banner says new photos are missed |
| Notifications | right after the first grant, through the one existing ask | a banner says the backup cannot tell when it stops |
| Autostart (Xiaomi) | never asked, it cannot be read | a permanent row that says what it can cost and opens the setting |

## Where it shows

Settings has the row and its state. The Files tab offers it once per install. Transfers shows one row while the backup
moves, waits or has stopped. The backup's own screen has the rest.

## Tests

- `PhotoBackupTest`: a taken name is never replaced, a photo moved on the computer does not return, a lost list copies
  nothing twice, a cut upload goes first and under the same id, nothing leaves the phone while it is off.
- `BackupStateTest`: which of several true states the screen shows, with those that need the user first.
- `TestTidyingLeavesARunningUploadAlone` on the server: tidying up skips an upload that is running.

## Documents this phase amends

ADR-0002, ADR-0003 and ADR-0010; `CONTEXT.md`; the privacy policy; [`play-app-content.md`](play-app-content.md) with the
photo and video permissions declaration; the listing's notes; `scripts/aab-permissions.py`.

## Known gaps, deliberately

- In the background Android gives a pass about ten minutes at a time, so a first backup of many gigabytes takes days
  unless Larder is left open. The screen says so.
- A server out of reach is tried again after 30 minutes, then an hour and so on, up to Android's limit of five hours, or
  at once when Larder is opened.
- An edited photo is uploaded as a second file, since nothing here may replace the first.
- Vendor phones that stop background work are read on the owner's Xiaomi, not on an emulator.

## Readings

| # | Reading | Command | Result |
| --- | --- | --- | --- |
| R1 | Do originals arrive whole, place included? | `sha256sum` of 14 files with GPS, pushed to `DCIM/Camera` and read back from the server's folder | **all 14 equal**, Android 17 emulator *(2026-12-30)* |
| R2 | Does a new photo go up with the app closed? | `am kill`, push a photo, wait for it on the server | **after 37 s**, Android 17 emulator *(2026-12-30)* |
| R3 | Does it recover from a server that was away? | server stopped, photo pushed, `dumpsys jobscheduler`, server started, app opened | **retry set for 30 min, uploaded 3 s after opening** *(2026-12-30)* |
| R4 | The same as R2 on HyperOS, with and without autostart | owner's phone | *(open: the phone is not connected)* |
