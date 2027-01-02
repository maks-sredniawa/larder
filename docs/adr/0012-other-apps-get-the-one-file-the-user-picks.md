# Other apps get the one file the user picks, and only to read

## Context

To attach a file from the computer to an email, the user had to download it in Larder first. Android has a place for this, its file
picker, which any app can add a *documents provider* to.

## Decision

- **Every paired server, or the demo, is a place in the picker** (`picker/FilesProvider`). Only Android's own picker may ask for
  a list (`MANAGE_DOCUMENTS`). The other app gets the picked file and nothing else, no address, key or folder.
- **Read only, one file at a time.** No saving, no deleting, and no folder handed over.
- **On from the start**, with a switch in Settings. Nothing leaves without a pick, and few would find a switch that starts off.
  *Restore default settings* leaves it alone, so it cannot open what the user closed.
- **The switch and the server are checked at every call.** An app may keep its access to a picked file for good, so leaving the
  list is not enough: the file must stop opening as well.
- **The file is read over the network while the other app reads it**, through `openProxyFileDescriptor`. Nothing is stored on the
  phone. A jump asks the server for 256 KB and each part that follows on is twice as long, with 8 MB kept in memory. Asking for
  the rest of the file at every jump made a PDF viewer pull 114 MB out of a 9.6 MB file.
- **A document's id is the server's id in the book and the path.** Pairing again gives a new id, so old access ends with it.

## Alternatives

- **Fetching the whole file first.** Simple for the other app, but it waits with nothing to show, needs room for a film, and leaves
  a copy behind.
- **Saving into Larder from other apps.** Android tells the app that its file is saved before the server has it, so a failed upload
  would be lost in silence. Sharing to Larder does it with a queue the user can see.
- **Off until asked for.** Safer on paper, but the user's pick is the consent, each time.

## Consequences

- Larder's process has to live while another app reads. If Android ends it, that read fails and the file has to be opened again.
- Apps that use Android's photo picker do not show Larder: only providers chosen by the phone's maker appear there.
- The picker has no place to warn about mobile data.
- A large picture or PDF is slow over a slow connection, because the other app decides how it reads.
