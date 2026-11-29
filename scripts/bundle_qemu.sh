#!/usr/bin/env bash
set -euo pipefail
root="$(pwd)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
mkdir -p "$work"/{lists/partial,archives/partial,keys,tree}
touch "$work/status"
# Use only the official signed Termux repository; never execute its packages on the runner.
for key in 2096779623 agnostic-apollo grimler kcubeterm landfillbaby mradityaalok termux-autobuilds thunder-coding; do
  curl -fsSL --retry 3 "https://raw.githubusercontent.com/termux/termux-packages/master/packages/termux-keyring/$key.gpg" -o "$work/keys/$key.gpg"
done
cat "$work"/keys/*.gpg > "$work/keyring.gpg"
echo "deb [arch=aarch64 signed-by=$work/keyring.gpg] https://packages.termux.dev/apt/termux-main stable main" > "$work/sources.list"
options=(-o "APT::Architecture=aarch64" -o "APT::Architectures::=aarch64" -o "Dir::Etc::sourcelist=$work/sources.list" -o "Dir::Etc::sourceparts=-" -o "Dir::State::lists=$work/lists" -o "Dir::State::status=$work/status" -o "Dir::Cache::archives=$work/archives" -o "Debug::NoLocking=true" -o "APT::Sandbox::User=$(id -un)")
apt-get "${options[@]}" update
apt-get "${options[@]}" -y --download-only --no-install-recommends install qemu-system-aarch64-headless qemu-common
for deb in "$work"/archives/*.deb; do dpkg-deb -x "$deb" "$work/tree"; done
prefix="$work/tree/data/data/com.termux/files/usr"
lib="$root/app/src/main/jniLibs/arm64-v8a"
assets="$root/app/src/main/assets/qemu"
mkdir -p "$lib" "$assets"
test -f "$prefix/bin/qemu-system-aarch64"
cp "$prefix/bin/qemu-system-aarch64" "$lib/libqemu_system_aarch64.so"
# Recursively bundle only ELF libraries referenced by QEMU, not shells or package managers.
python3 - "$prefix" "$lib" <<'PY'
import pathlib, re, shutil, subprocess, sys
prefix, dest = map(pathlib.Path, sys.argv[1:])
system = {"libc.so", "libm.so", "libdl.so", "liblog.so", "libandroid.so", "libz.so", "libpthread.so"}
queue = [dest / "libqemu_system_aarch64.so"]
seen = set()
while queue:
    file = queue.pop()
    output = subprocess.check_output(["readelf", "-d", str(file)], text=True)
    for name in re.findall(r"\(NEEDED\).*?\[(.*?)\]", output):
        if name in seen or name in system:
            continue
        seen.add(name)
        src = prefix / "lib" / name
        if not src.is_file() or not name.startswith("lib") or not name.endswith(".so"):
            raise SystemExit("Unpackaged Android library: " + name)
        shutil.copyfile(src, dest / name)
        queue.append(dest / name)
PY
test -d "$prefix/share/qemu"
cp -RL "$prefix/share/qemu/." "$assets/"
find "$assets" -name edk2-aarch64-code.fd | grep -q .
readelf -l "$lib/libqemu_system_aarch64.so" | grep -q /system/bin/linker64
du -sh "$lib" "$assets"
# Keep license notices and precise dependency versions for the experimental package.
for deb in "$work"/archives/*.deb; do dpkg-deb -f "$deb" Package Version; done > "$assets/package-versions.txt"
