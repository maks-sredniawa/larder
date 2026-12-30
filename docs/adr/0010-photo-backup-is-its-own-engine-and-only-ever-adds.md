# Photo backup is its own engine, and only ever adds

## Context

Photo backup uploads thousands of files nobody picked one by one, over days, mostly while the app is closed. The
transfer queue is a JSON list that is rewritten at every change and drawn row by row, and it was made for files the
user picked and wants to see.

## Decision

- **A runner of its own** (`backup/PhotoBackup`), which works out what is missing each time instead of keeping a queue:
  what the chosen albums hold, minus what is already uploaded. It uploads through the same `ServerApi.upload`, so
  resuming and never replacing a file (ADR-0009) are the same code.
- **What is uploaded is a text file per server**, a line per photo (name, size, time changed), only ever added to. It
  is what keeps a photo that was moved or deleted on the computer from coming back. It is named by the server's key, so
  pairing again keeps it. Removing the server from the phone deletes it, which is also how to start over on a new drive.
- **The computer's folder is the second opinion.** Before an upload the phone looks for the photo under its name, and
  under "(2)" and so on. The same size and time mean it is there already. A lost list, or a new install, therefore
  copies nothing twice that is still where it was put.
- **Originals.** Photos are read with `setRequireOriginal`, and videos without Android's conversion. Without
  `ACCESS_MEDIA_LOCATION` nothing is uploaded, rather than photos that silently lost their place.
- **Transfers the user started go first.** The backup waits between two photos while any is running.
- **Three things start a pass**: a new photo (a content trigger), six hours after a pass was last asked for, and opening the app. So does every
  start of the process, because WorkManager can lose the trigger that caused it. The pass itself
  waits for Wi-Fi unless the user allowed mobile data. A foreground service is used only while Android allows one,
  which means once the app has been opened.

## Alternatives

- **Rows in the transfer queue.** Thousands of rows rewritten after each photo, and a list where the user's own upload
  cannot be found.
- **A high-water mark** ("everything up to number N"). One unreadable photo would either block all that follow or be
  forgotten, and a newly ticked album lies below the mark.
- **Asking the server alone.** A photo sorted into another folder on the computer would be uploaded again.
- **Room.** A table for one set of strings. The file is read once per process and appended to.

## Consequences

- Deleting a photo on the phone does nothing on the computer, and the other way round.
- An edited photo counts as new and is uploaded beside the first one.
- After a new install, or removing the server and pairing it again, photos that were moved or deleted on the computer are uploaded again.
- In the background Android gives a pass some ten minutes, and makes one it had to cut wait ever longer. So a pass ends
  by itself after nine and asks for the next. A cut upload carries on in it.
