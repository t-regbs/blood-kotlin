#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
if [ "$(uname -sm)" != "Darwin arm64" ]; then
    echo 'The bundled setup currently supports Apple Silicon macOS only.' >&2
    exit 1
fi
case ${1:-} in
    "") root=.tools/blood ;;
    --user) root="${GRADLE_USER_HOME:-$HOME/.gradle}/blood/0.0.19" ;;
    *) echo "Usage: $0 [--user]" >&2; exit 2 ;;
esac
destination="$root/bin"
if [ -x "$destination/blood" ]; then
    "$destination/blood" --version | grep '^blood 0\.0\.19 '
    exit
fi
mkdir -p "$root"
work=$(mktemp -d "$root/download.XXXXXXXX")
trap 'rm -rf "$work"' EXIT
trap 'exit 1' HUP INT TERM
url=https://github.com/anomalyco/blood/releases/download/v0.0.19/blood-0.0.19-macos-arm64.tar.gz
archive="$work/blood.tar.gz"
if [ -f .tools/blood.tar.gz ]; then
    archive=.tools/blood.tar.gz
else
    curl --fail --location --retry 3 "$url" -o "$archive"
fi
echo "7cbb55dae59d7224e2d1fb1c6a204a4d360105c258f7a8a0e463637ced922128  $archive" | shasum -a 256 -c -
mkdir "$work/bin"
tar -xzf "$archive" -C "$work/bin"
"$work/bin/blood" --version | grep '^blood 0\.0\.19 '
if [ -e "$destination" ]; then
    echo "Unexpected partial installation at $destination. Move it aside before retrying." >&2
    exit 1
fi
mv "$work/bin" "$destination"
