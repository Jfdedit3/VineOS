#!/usr/bin/env bash
# Build the modified guest system only, from a complete, dedicated AOSP checkout.
# This is NOT a ready-to-install VineOS ROM. Private runtime integration is pending.
set -euo pipefail

HERE="$(cd -- "$(dirname -- "$0")" && pwd)"
if [[ $# != 2 ]]; then
    echo "Usage: bash $0 /path/to/ananbox-aosp /path/to/output" >&2
    exit 2
fi
SRC="$(realpath "$1")"
mkdir -p "$2"
OUT="$(realpath "$2")"
case "$OUT/" in "$SRC/"*) echo "Output must be outside the AOSP checkout" >&2; exit 2;; esac
NATIVE="$SRC/frameworks/native"
test -f "$SRC/build/envsetup.sh"
test -f "$SRC/vendor/anbox/products/anbox_arm64.mk"
test -d "$SRC/.repo"
command -v python3 >/dev/null
command -v readelf >/dev/null
if ! java -version 2>&1 | grep -q 'version "1\.8\.'; then
    echo "Android 7.1.1 requires a compatible JDK 8 build environment." >&2
    exit 2
fi
test -z "$(git -C "$NATIVE" status --porcelain)" || {
    echo "frameworks/native must be a clean pinned checkout; use a separate source tree." >&2
    exit 2
}
python3 "$HERE/prepare_guest.py" "$NATIVE" --check
python3 "$HERE/prepare_guest.py" "$NATIVE"
git -C "$NATIVE" diff --check
git -C "$NATIVE" diff > "$OUT/private-binder.patch"
(
    cd "$SRC"
    # Historical AOSP shell scripts do not support nounset reliably.
    set +u
    source build/envsetup.sh
    lunch anbox_arm64-userdebug
    set -u
    PRODUCT_OUT="$(get_build_var PRODUCT_OUT)"
    case "$PRODUCT_OUT" in /*) ;; *) PRODUCT_OUT="$SRC/$PRODUCT_OUT";; esac
    JOBS="${VINE_GUEST_JOBS:-4}"
    [[ "$JOBS" =~ ^[1-9][0-9]*$ ]] || exit 2
    # Full system build, not a mix of old ROM binaries and rebuilt libraries.
    make -j"$JOBS" droid
    for target in system/lib64/libbinder.so system/bin/servicemanager; do
        file="$PRODUCT_OUT/$target"
        test -s "$file"
        readelf -h "$file" > "$OUT/$(basename "$file").elf.txt"
        grep -q 'AArch64' "$OUT/$(basename "$file").elf.txt"
        readelf -Ws "$file" > "$OUT/$(basename "$file").symbols.txt"
        if grep -Eq 'HostBinder|publishSVM' "$OUT/$(basename "$file").symbols.txt"; then
            echo "Unexpected legacy host bridge symbol in $target" >&2
            exit 1
        fi
    done
    test -s "$PRODUCT_OUT/system.img"
    cp "$PRODUCT_OUT/system.img" "$OUT/system.img"
    if [[ -s "$PRODUCT_OUT/ramdisk.img" ]]; then
        cp "$PRODUCT_OUT/ramdisk.img" "$OUT/ramdisk.img"
    fi
    cd "$OUT"
    sha256sum ./*.img > SHA256SUMS
)
echo "Guest images compiled; NOT boot-validated and NOT suitable for the existing Ananbox launcher."
echo "Do not connect this guest to the host /dev/binder. A private guest Binder transport is required."
