# Other apps get the one file the user picks, and only to read

## Context

To attach a file from the computer to an email, the user had to download it in Larder first. Android has a place for this, its file
picker, which any app can add a *documents provider* to.

## Decision

- **Every paired server, or the demo, is a place in the picker** (`picker/FilesProvider`). Only Android's own picker may ask for
  a list (`MANAGE_DOCUMENTS`). The other app gets the picked file, and its path in the shared folder with it. It gets no server
  address, no key, and no access to a folder.
- **Read only, one file at a time.** No saving, no deleting, and no folder handed over.
- **On from the start**, with a switch in Settings. Nothing leaves without a pick, and few would find a switch that starts off.
  *Restore default settings* leaves it alone, so it cannot open what the user closed.
- **The switch and the server are checked at every call.** An app may keep its access to a picked file for good, so leaving the
  list is not enough: the file must stop opening as well. A copy that an app has open already stays open, and a streamed file
  ends at its next part.
- **An ordinary file is copied whole before the other app gets it** (`picker/Copies`), up to 100 MB. Read over the network
  instead, a PDF went blank on Android 16 about ten seconds after it opened: once the other app lets go of the provider, Android
  cuts a background app off the network and freezes it. A real file needs neither.
- **The copy has no name.** It is unlinked before its first byte, so it cannot be left behind, whatever ends the app. Larder holds
  it for ten minutes, since Chrome and others open a picked file more than once.
- **A phone short of space streams instead.** The list and the opening ask the same question, so the dates below still agree.
- **The copy carries the date that the file is listed with.** Chrome refuses to send a file whose two dates differ.
- **Video, sound and larger files are read over the network**, through `openProxyFileDescriptor`, and listed without a date, as
  that descriptor cannot carry one. Players keep the provider, so Android leaves Larder alone while they play. A jump asks the server for 256 KB and each part that follows on is twice as long, with 8 MB kept in memory. Asking for
  the rest of the file at every jump made a PDF viewer pull 114 MB out of a 9.6 MB file.
- **A document's id is the server's id in the book and the path.** An opaque one would hide the folder names, but Larder would have
  to keep a list of every file ever picked. Pairing again gives a new id, so old access ends with it.

## Alternatives

- **Reading everything over the network.** Nothing to wait for and nothing stored, and it passed on Android 8, but not on 16.
- **Fetching films whole too.** The player would wait for gigabytes, and the phone may not have the room.
- **Keeping Larder awake with a job or a service while a file is lent.** Android limits both for an app in the background.
- **Saving into Larder from other apps.** Android tells the app that its file is saved before the server has it, so a failed upload
  would be lost in silence. Sharing to Larder does it with a queue the user can see.
- **Off until asked for.** Safer on paper, but the user's pick is the consent, each time.

## Consequences

- The other app waits with nothing to show until an ordinary file is there. Backing out does not stop the copy, since apps do not
  tell Larder about it; the limit keeps what that can waste small.
- A streamed file needs Larder's process. If Android ends it, that read fails and the file has to be opened again. A very large
  document in an app that lets go of the provider fails the same way.
- Apps that use Android's photo picker do not show Larder: only providers chosen by the phone's maker appear there.
- The picker has no place to warn about mobile data.
- On Android 8 and 9 an unreachable server shows the picker's own error page, not Larder's words: there the picker scrolls
  Larder's message out of sight.
