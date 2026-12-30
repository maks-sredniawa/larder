# Larder

Private cloud storage on your own computer: a small server that shares one folder, and an Android app
that reaches it from anywhere once you pair the two with a QR code.

Your files go to your computer and nowhere else. No account, no ads, no company server in between.

## Status

In development. The [server](server/README.md) and the app work together: pair, browse, upload, download,
view photos, play videos and back up new photos. Not yet: delete and rename. It is in closed testing on Play.

## Set it up

[Step by step](https://maksforge.com/larder/setup), for Linux, macOS and Windows.

## Contributing

Larder is source-available, not open source: read it, verify it, file issues. Pull requests are not
accepted — see [LICENSE](LICENSE).

## Build

```bash
./gradlew assembleDebug          # build
./gradlew installDebug           # build + install on the connected phone
./gradlew test                   # JVM unit tests
./gradlew connectedAndroidTest   # instrumented tests — needs a device
./gradlew spotlessApply          # format (the CI gate is spotlessCheck)
python3 scripts/project.py       # what the toolchain thinks this app is called
```

Commit subjects are [Conventional Commits](https://www.conventionalcommits.org); release-please
derives the version and `CHANGELOG.md` from them. See [docs/RELEASING.md](docs/RELEASING.md).
