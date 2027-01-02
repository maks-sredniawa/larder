# Phase 4 — Other apps can open a file from the computer

Sequence lives in [`PLAN.md`](PLAN.md); the live worklist lives in [`DOD.md`](DOD.md). This file covers one part of phase 4,
Larder in Android's own file picker. It relies on ADR-0008, ADR-0009 and ADR-0011, and owes an ADR of its own.

**What closing this part means.** Today a file on the computer has to be downloaded in Larder before another app can use it.
After it, the user attaches a file in their mail app, finds Larder in the picker's side menu, and picks the file there.

## What is in, and what is deliberately not

**In:** each paired server as a place in the picker, its folders, and opening a file to read it, also from the middle. The demo
too, so that a reviewer and a tester without a server can see it. A switch in Settings.

**Not in:**

- **Saving into Larder from another app.** Android tells the other app that the file is saved before the server has it, so a
  failed upload would be a silent loss. Sharing to Larder does the same job with a queue that the user can see.
- **Handing a whole folder to an app.** One tap would open everything in it, for good.
- **Deleting, renaming and replacing.** ADR-0009.
- **Small pictures of photos.** The server makes none, so each would cost the whole photo.
- **Search and recent files.** The server has neither.

## What another app can see

| | |
| --- | --- |
| Before the user picks anything | nothing: only Android's own picker may ask Larder for a list |
| After picking a file | that one file, to read, and its path in the shared folder, which is part of the address Android gives the app |
| For how long | until the phone restarts, or for good if the app asks Android to remember it |
| Who ends it earlier | the switch, removing the server, or revoking the phone at the server |

The switch is **on** from the start, since nothing leaves without the user picking it, and a feature nobody finds helps nobody.
Off, Larder is gone from the picker, and every open asked for through it is refused, including files picked before.

## Checkpoints

| | Checkpoint | Merges | Depends on |
| --- | --- | --- | --- |
| **A** | **The gate**: do real apps open a file that arrives over the network while they read it? | no | — |
| **B** | Servers, folders and files in the picker, the switch, the privacy policy and the texts | `feat:` | A |

## 1. The gate

A provider that only reads, built on `StorageManager.openProxyFileDescriptor` (Android 8 and newer), which answers each read
from `OpenServer.open`. With Larder swiped away: attach a 20 MB file in a mail app, open a PDF, and play a video with a jump to
the middle, on Android 8 and 16.

1. All three work → build B on it.
2. Reading stalls, or the app gives up → Larder fetches the whole file into its cache first and hands that over, up to a size
   limit, and deletes it afterwards. The privacy policy's "keeps no copy" then needs a new sentence.

**Both, as it turned out.** Streaming passed on Android 8 and for video on 16, and failed on 16 for a PDF and for a file sent from
Chrome. So films and recordings stream, and the rest is copied first (ADR-0012).

Also to be read there, because Android's documentation leaves it open: whether leaving out `FLAG_SUPPORTS_IS_CHILD` really keeps
Larder out of the folder picker, and which apps show the photo picker instead, where Larder cannot appear.

## Rules

- **The picker never waits for the network to draw the list of places.** Servers come from the book on the phone, and a folder
  says that it is loading until the server answers.
- **A server out of reach says so** in the picker, in the same words as the app from Android 10 on, and with the picker's own
  error page before.
- **No other app learns an address or a key.** A document's id holds the server's id in the book and the path.
- **The switch and the server are checked at every open**, not only when the list is drawn.

## Tests

- A document's id turned into a path and back, with `..`, slashes, empty parts and a server that is gone. A mistake here opens the
  wrong file.
- Off, or after the server is removed, nothing is listed and nothing opens.

## Documents this part amends

An ADR, the privacy policy (a file the user picks goes to the app they picked it for), Data safety in
[`play-app-content.md`](play-app-content.md) (Play exempts what the user starts and expects, so the answer should stay *No data
shared*), the setup guide, the listing, and the release notes.

## Known gaps, deliberately

- Apps that use Android's photo picker do not show Larder there. Only providers that phone makers choose appear in it.
- There is no question before a large file on mobile data, since the picker has no place for one.
- Videos and recordings show no date in the picker.
- Nothing shows that a file is being copied, and backing out does not stop it. A notification with a stop button could do both.

## Readings

| # | Reading | Command | Result |
| --- | --- | --- | --- |
| 1 | Streaming everything, Android 16, emulator | a 25 MB PDF in Drive's viewer; a 20 MB file sent from Chrome | **fails**: network blocked about 10 s after the PDF opened, 452 MB fetched; Chrome says `ERR_UPLOAD_FILE_CHANGED` |
| 2 | Copying first, Android 16, emulator | the same PDF, at full speed and 1.5 MB/s, with Larder ended in between | **passes**: first and last page draw, 25.6 MB fetched; about 20 s with nothing to show at 1.5 MB/s |
| 3 | Sending from Chrome, Android 16, emulator | 20 MB, empty, odd names, no date, a video, and 120 MB (streamed) | **passes**: every SHA-256 matches, 21.0 MB fetched for 20 MB |
| 4 | Two 47 MB videos in Photos with four jumps, Android 16, emulator | index at the start and at the end, full speed and 1.5 MB/s | **passes**: 74 to 82 MB fetched, 193 MB before the growing parts |
| 5 | Folder access and saving, Android 8 and 16, emulators | `OPEN_DOCUMENT_TREE`, `CREATE_DOCUMENT` | **Larder is not offered** |
| 6 | Images only, Android 16, emulator | `GET_CONTENT` with `image/*` | Android's photo picker opens, without Larder |
| 7 | Nothing left behind, Android 16, emulator | `cache/` after a send, during a copy, after `kill -9` in mid-copy | **no file** |
| 8 | Copying first, Android 8, emulator, 1.5 MB/s | a 9.6 MB PDF and a 3.4 MB photo | **passes**: first page after 7 to 8 s (15 to 21 s streamed), 9.64 MB fetched (55 to 114 MB streamed); pages still draw with Larder ended |
| 9 | Video in Photos, Android 8, emulator, 1.5 MB/s | a 47 MB video with jumps | **passes**: starts after 2.8 s, jumps within 2 s, 9.2 MB fetched in 32 s |
| 10 | Sending from Chrome, Android 8, emulator | 20 MB, empty, odd names, a video | **passes**: every SHA-256 matches |
| 11 | Server refuses or stays silent, Android 8 and 16, emulators | opening a folder | refused: said within 2 s; silent: "Still waiting" after 4 to 10 s, unreachable after 10 to 32 s. On 8 the waiting line then stays above the error page |
| 12 | Backing out while a file is copied, Android 8 and 16, emulators | PDF viewer, Chrome | **the copy carries on to its end** (ADR-0012, consequences) |
