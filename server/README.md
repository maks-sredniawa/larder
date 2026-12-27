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

`larder devices` lists paired phones and `larder revoke ID` cuts one off. `larder serve -h` lists the
options. The server listens on port 8790 and keeps its key and the paired phones in `~/.config/larder`
on Linux (`--data` changes that).

## Build and test

Needs Go 1.26, or Docker:

```bash
docker run --rm -v "$PWD:/src" -w /src -e CGO_ENABLED=0 golang:1.26 go build -buildvcs=false -o larder .
```

```bash
docker run --rm -v "$PWD:/src" -w /src golang:1.26 go test -race ./...
```

## The phone's API

HTTPS with a client certificate. Errors are `{"error": code, "message": text}`.

| Request | Does |
| --- | --- |
| `POST /v1/pair` `{"code", "name"}` | asks to pair; answers `{"number"}` to compare |
| `GET /v1/pair` | `{"state"}`: `none`, `waiting` or `paired` |
| `GET /v1/server` | `{"name", "freeBytes", "totalBytes"}` |
| `GET /v1/folders/PATH` | `{"entries": [{"name", "folder", "size", "modified"}]}`, times in ms |
| `POST /v1/folders/PATH` | makes a folder |
| `GET /v1/files/PATH` | downloads; ranges work |
| `PUT /v1/files/PATH` | uploads; needs `Content-Length`, takes `Larder-Modified` in ms |
