#!/usr/bin/env bash
set -euo pipefail
root="$(pwd)"
variant="${1:-headless}"
case "$variant" in
  headless|graphics|x86) ;;
  *) exit 2 ;;
esac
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
if [[ "$variant" == graphics ]]; then
  echo "deb [arch=aarch64 signed-by=$work/keyring.gpg] https://packages.termux.dev/apt/termux-x11 x11 main" >> "$work/sources.list"
fi
options=(-o "APT::Architecture=aarch64" -o "APT::Architectures::=aarch64" -o "Dir::Etc::sourcelist=$work/sources.list" -o "Dir::Etc::sourceparts=-" -o "Dir::State::lists=$work/lists" -o "Dir::State::status=$work/status" -o "Dir::Cache::archives=$work/archives" -o "Debug::NoLocking=true" -o "APT::Sandbox::User=$(id -un)")
apt-get "${options[@]}" update
package=qemu-system-aarch64-headless
binary=libqemu_system_aarch64.so
namespace=libvine_qemu_
executable=qemu-system-aarch64
if [[ "$variant" == graphics ]]; then
  package=qemu-system-aarch64
  binary=libqemu_graphics_aarch64.so
  namespace=libvine_qgfx_
fi
if [[ "$variant" == x86 ]]; then
  package=qemu-system-x86-64-headless
  binary=libqemu_system_x86_64.so
  executable=qemu-system-x86_64
  namespace=libvine_qx86_
fi
apt-get "${options[@]}" -y --download-only --no-install-recommends install "$package" qemu-common
for deb in "$work"/archives/*.deb; do dpkg-deb -x "$deb" "$work/tree"; done
prefix="$work/tree/data/data/com.termux/files/usr"
lib="$work/output/lib"
assets="$work/output/assets"
mkdir -p "$lib" "$assets"
test -f "$prefix/bin/$executable"
cp "$prefix/bin/$executable" "$lib/$binary"
# APK native library filenames must end in .so. Rewrite versioned SONAMEs
# and all corresponding DT_NEEDED entries, rather than silently dropping them.
if ! command -v patchelf >/dev/null; then
  sudo apt-get update -qq
  sudo apt-get install -y patchelf
fi
python3 - "$prefix" "$lib" "$binary" "$namespace" <<'PY'
import pathlib, re, shutil, subprocess, sys
prefix, dest = map(pathlib.Path, sys.argv[1:3])
binary, namespace = sys.argv[3:5]
system = {"libc.so", "libm.so", "libdl.so", "liblog.so", "libandroid.so", "libpthread.so"}
queue = [dest / binary]
mapped = {}
owners = {}
def run(*args):
    subprocess.run(args, check=True)
def source(name):
    src = prefix / "lib" / pathlib.PurePosixPath(name).name
    if src.is_symlink() and str(src.readlink()).startswith("/data/data/com.termux/files/usr/"):
        src = prefix / str(src.readlink()).removeprefix("/data/data/com.termux/files/usr/")
    return src
while queue:
    file = queue.pop()
    output = subprocess.check_output(["readelf", "-d", str(file)], text=True)
    for name in re.findall(r"\(NEEDED\).*?\[(.*?)\]", output):
        if name in system:
            continue
        if name not in mapped:
            src = source(name)
            if not src.is_file():
                if name in {"libz.so", "libEGL.so", "libGLESv2.so", "libGLESv1_CM.so", "libvulkan.so", "libnativewindow.so", "libjnigraphics.so", "libaaudio.so", "libOpenSLES.so"}:
                    continue
                raise SystemExit("Missing Android library: " + name)
            base = pathlib.PurePosixPath(name).name
            if not re.fullmatch(r"lib[A-Za-z0-9_.+-]+", base):
                raise SystemExit("Invalid library name: " + name)
            # Use private names to avoid collisions with VineOS's own C++ runtime.
            apk_name = namespace + base[3:] + ("" if base.endswith(".so") else ".so")
            if apk_name in owners and owners[apk_name] != name:
                raise SystemExit("Library filename collision: " + name)
            owners[apk_name] = name
            mapped[name] = apk_name
            target = dest / apk_name
            shutil.copyfile(src, target)
            run("patchelf", "--page-size", "16384", "--set-soname", apk_name, str(target))
            queue.append(target)
        run("patchelf", "--page-size", "16384", "--replace-needed", name, mapped[name], str(file))
    run("patchelf", "--page-size", "16384", "--set-rpath", "$ORIGIN", str(file))
# Confirm every dependency resolves to an APK library or an Android system library.
for file in [dest / binary, *(dest / n for n in mapped.values())]:
    output = subprocess.check_output(["readelf", "-d", str(file)], text=True)
    for name in re.findall(r"\(NEEDED\).*?\[(.*?)\]", output):
        if name not in system | {"libz.so", "libEGL.so", "libGLESv2.so", "libGLESv1_CM.so", "libvulkan.so", "libnativewindow.so", "libjnigraphics.so", "libaaudio.so", "libOpenSLES.so"} and not (dest / name).is_file():
            raise SystemExit(f"{file.name}: unresolved {name}")
print("Bundled", len(mapped), "Android ELF dependencies")
PY
test -d "$prefix/share/qemu"
cp -RL "$prefix/share/qemu/." "$assets/"
if [[ "$variant" == x86 ]]; then
  find "$assets" -name bios-256k.bin | grep -q .
else
  find "$assets" -name edk2-aarch64-code.fd | grep -q .
fi
readelf -l "$lib/$binary" | grep -q /system/bin/linker64
du -sh "$lib" "$assets"
# Keep license notices and precise dependency versions for the experimental package.
for deb in "$work"/archives/*.deb; do dpkg-deb -f "$deb" Package Version; done > "$assets/package-versions.txt"

# Install only a complete variant, leaving the headless engine intact.
mkdir -p "$root/app/src/main/jniLibs/arm64-v8a" "$root/app/src/main/assets/qemu"
cp -a "$lib/." "$root/app/src/main/jniLibs/arm64-v8a/"
if [[ "$variant" == headless ]]; then
  cp -a "$assets/." "$root/app/src/main/assets/qemu/"
elif [[ "$variant" == x86 ]]; then
  mkdir -p "$root/app/src/main/assets/qemu-x86"
  cp -a "$assets/." "$root/app/src/main/assets/qemu-x86/"
else
  cp "$assets/package-versions.txt" "$root/app/src/main/assets/qemu/graphics-package-versions.txt"
fi
