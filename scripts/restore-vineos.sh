#!/usr/bin/env bash
set -euo pipefail
pkg=com.hexadecinull.vineos.debug
in="${1:-vineos-backup.tar}"
test -s "$in"
tar -tf "$in" >/dev/null
adb shell am force-stop "$pkg"
adb shell -T run-as "$pkg" tar -xf - < "$in"
echo "Restored. Open VineOS and check the instances and ROMs."
