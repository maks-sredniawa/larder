# Larder server

One program that shares one folder with the phones you pair. Why it works this way:
[pairing](../docs/adr/0008-a-phone-is-paired-by-qr-and-known-by-its-own-key.md),
[files](../docs/adr/0009-the-server-keeps-ordinary-files-and-never-replaces-one.md).

```bash
larder serve --files /path/to/folder
```

```bash
larder pair
```

`larder devices` lists paired phones, `larder revoke ID` cuts one off and `larder version` says which version this is. `larder serve -h` lists the
options. The server listens on port 8790 and keeps its key and the paired phones in `~/.config/larder`
on Linux (`--data` changes that). That folder must not be the shared folder or inside it.

## Build and test

Needs Go 1.26, or Docker:

```bash
docker run --rm -v "$PWD:/src" -w /src -e CGO_ENABLED=0 golang:1.26 go build -buildvcs=false -o larder .
```

```bash
docker run --rm -v "$PWD:/src" -w /src golang:1.26 go test -race ./...
```

## The phone's API

HTTPS with a client certificate.

| Request | Success | Does |
| --- | --- | --- |
| `POST /v1/pair` `{"code", "name"}` | `202` | asks to pair; answers `{"number"}` to compare |
| `GET /v1/pair` | `200` | `{"state"}`: `none`, `waiting` or `paired` |
| `DELETE /v1/pair` | `204` | takes back a request that is still waiting |
| `GET /v1/server` | `200` | `{"name", "freeBytes", "totalBytes"}` |
| `GET /v1/folders/PATH` | `200` | `{"entries": [{"name", "folder", "size", "modified"}]}`, times in ms |
| `POST /v1/folders/PATH` | `201` | makes a folder; the answer has no body |
| `GET /v1/files/PATH` | `200`, `206` for a range | downloads |
| `PUT /v1/files/PATH` | `201` | uploads; needs `Content-Length`, takes `Larder-Modified` in ms; answers the new file's entry |
| `GET /v1/uploads/ID` | `200` | `{"received", "sha256"}`: how many bytes the server kept of a cut upload, and their hash |
| `DELETE /v1/uploads/ID` | `204` | deletes what was kept |

An upload that carries `Larder-Upload: ID`, any name the phone picks, can be resumed after it is cut: the phone asks
what was kept and sends the rest with the same ID and `Larder-From: RECEIVED`, where `Content-Length` counts only the
rest. Without `Larder-From`, or with 0, it starts over. Asking ends an earlier connection that still holds the upload.
A phone reaches only its own uploads, and the server deletes what nobody carried on for a week.

Errors are `{"error": code, "message": text}`:

| Status | Code | Means |
| --- | --- | --- |
| `400` | `bad-request` | the pairing request, `Larder-Modified` or `Larder-From` could not be read |
| `400` | `bad-path` | the path is not allowed |
| `400` | `short-upload` | the upload stopped before the end |
| `401` | `not-paired` | this phone is not paired, or was revoked, even during an upload |
| `403` | `bad-code` | the pairing code is wrong, used or expired |
| `403` | `no-access` | the server may not touch this file or folder, or it leads out of the shared folder |
| `404` | `not-found` | the file or folder is not there, or nothing was kept of this upload |
| `409` | `exists` | the name is taken |
| `409` | `cannot-resume` | the server kept another number of bytes than `Larder-From` |
| `409` | `replaced` | the phone asked about this upload on another connection |
| `409` | `not-a-file`, `not-a-folder` | the path is the other kind |
| `411` | `length-required` | the upload has no `Content-Length` |
| `500` | `failed` | anything else; the server's log says what |
| `507` | `disk-full` | the upload would leave less than `--keep-free` |

A download cut by revoking ends before its `Content-Length`. A range outside the file gets a plain-text
`416`.
