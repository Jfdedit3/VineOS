#!/usr/bin/env bash
set -euo pipefail
pkg=com.hexadecinull.vineos.debug
out="${1:-vineos-backup.tar}"
test ! -e "$out" || { echo "Backup destination already exists"; exit 1; }
adb shell am force-stop "$pkg"
adb exec-out run-as "$pkg" tar -cf - files databases > "$out.part"
tar -tf "$out.part" >/dev/null
mv "$out.part" "$out"
echo "Backup created: $out. Store it securely; it contains private guest data."
