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

**In:** one server, the camera's album and any others the user ticks, photos and videos, old and new or only new, Wi-Fi only unless
mobile data is allowed.

**Not in, and each with a reason rather than a phase:**

- **Freeing space on the phone.** Larder keeps one copy. Deleting the other would make it the only one.
- **Several servers at once, a start date to pick, photos without videos.** Nobody asked, and each is a state to explain.
  Leaving out what is already on the phone was asked for after the door, and is in (ADR-0010).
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
| Unrestricted battery use | never asked: Play restricts the question | a row that says what it can cost and opens Android's page for it, gone once it is allowed |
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
- A server out of reach is tried again after 30 minutes, then an hour and so on, up to Android's limit of five hours. A start
  of the app's process, a new photo, a return of the network or opening Larder tries at once.
- The bar counts photos, not bytes, so one long video at the end stands at 96% for a while.
- An edited photo is uploaded as a second file, since nothing here may replace the first.
- On a phone where Larder is rarely opened, Android can hold a new photo until the next day (R4, R5). The screen says so.
- Vendor phones that stop background work are read on the owner's Xiaomi, not on an emulator.

## Readings

| # | Reading | Command | Result |
| --- | --- | --- | --- |
| R1 | Do originals arrive whole, place included? | `sha256sum` of 14 files with GPS, pushed to `DCIM/Camera` and read back from the server's folder | **all 14 equal**, Android 17 emulator *(2026-12-30)* |
| R2 | Does a new photo go up when Android has ended the app? | swiped away, `am kill`, `kill -9`, three each, `pidof` empty, then a photo | **9 of 9 in 10 to 11 s**, Android 12L emulator; before the pass at every process start it was **0 of 7**, because WorkManager dropped the trigger that woke the app *(2026-12-30)* |
| R3 | Does a long background upload carry on past Android's limit? | 150 MB at 208 kB/s, no foreground service | **ended itself at 9:00, next pass 32 ms later, from the kept part, hash equal**, Android 12L emulator *(2026-12-30)* |
| R4 | The same as R2 on HyperOS, with and without autostart | swiped away on the owner's phone (Android 16, HyperOS 3), `pidof` empty, then a photo | **Without autostart: uploaded by itself after 7 min 35 s.** With autostart: noticed after 33 min, then held for Wi-Fi, and by Android's limit of 3 background runs in 24 hours for rarely opened apps (`qc_max_session_count_rare`) until the app was opened. Exempt from battery optimisation the app leaves that group at once (bucket 40 or 10 to 5) *(2027-01-02)* |
| R5 | What does unrestricted battery use change? | app closed, standby bucket `rare`, photos one at a time, arrival read from the server's folder | Restricted: 2 in 10 s each, then 2 held (`WITHIN_QUOTA` unsatisfied). **Unrestricted: the held ones within 15 s, later 3 of 3 in 10 to 11 s.** Once, after `am kill` and while held passes started, Android lost the watch for new photos, and opening the app brought it back. Android 16 emulator *(2027-01-02)* |
| R6 | Can the watch for new photos get lost? | 25 rounds each with and without the repair: app closed in five ways, photos held and released, `dumpsys jobscheduler` after each | **Without: lost in 8 of 25**, each time when a held pass and the watch started in the same new process, until the app was opened. **With: 0 of 25**, though the same fault came up 13 times. All 167 photos arrived once. Android 16 emulator, the fault forced, so this says nothing about how often it happens *(2027-01-02)* |
