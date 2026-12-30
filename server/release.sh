#!/bin/sh
# Builds the server for every system into the folder given: release.sh OUT VERSION
set -eu
out=$1
version=$2
mkdir -p "$out"
for target in linux-amd64 linux-arm64 darwin-amd64 darwin-arm64 windows-amd64; do
	system=${target%-*}
	ending=
	[ "$system" = windows ] && ending=.exe
	GOOS=$system GOARCH=${target#*-} CGO_ENABLED=0 \
		go build -buildvcs=false -trimpath -ldflags="-s -w -X main.version=$version" -o "$out/larder-$target$ending" .
done
{
	for module in golang.org/x/sys rsc.io/qr; do
		printf '%s\n\n' "$module"
		cat "$(go list -m -f '{{.Dir}}' "$module")/LICENSE"
		printf '\n'
	done
	printf 'The Go standard library\n\n'
	cat "$(go env GOROOT)/LICENSE"
} > "$out/THIRD-PARTY-LICENCES.txt"
cd "$out"
sha256sum -- * > SHA256SUMS
