#!/bin/sh
set -eu
: "${BLOOD_TEST_SERIAL:?Set BLOOD_TEST_SERIAL to the test device}"
apk=$1
package=$2
expected=$3
device() { adb -s "$BLOOD_TEST_SERIAL" "$@"; }
device install -r -t --user 0 "$apk"
device shell am start -S -W --user 0 -n "$package/.MainActivity"
android layout --device="$BLOOD_TEST_SERIAL" --flat | python3 -c '
import json,sys
package, expected = sys.argv[1:]
# Android CLI can report installation of its layout helper before the JSON.
lines = list(sys.stdin)
start = next((i for i, line in enumerate(lines) if line.lstrip().startswith(("[{", "[]", "[\n"))), None)
if start is None:
    raise SystemExit("Android CLI returned no layout. Check the device connection.")
windows, _ = json.JSONDecoder().raw_decode("".join(lines[start:]).lstrip())
texts = [node.get("text", "") for window in windows
         if window.get("package") == package for node in window["content"]]
if not any(expected in text for text in texts):
    raise SystemExit(f"{package} did not display {expected!r}. Check the screen is unlocked and inspect Logcat.")
print(f"{package} displayed {expected!r}")
' "$package" "$expected"
