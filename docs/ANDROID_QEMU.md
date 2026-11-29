# Experimental rootless Android ARM64 boot

The ROM catalogue includes an actual upstream LineageOS 24 (Android 17) ARM64
UTM archive, pinned to jqssun/android-lineage-qemu release v2026.11.29.
The app can download and verify it and export the original ZIP. It cannot
launch it in the privileged container engine. This experiment uses Termux
QEMU TCG (software emulation), not host KVM or GPU passthrough.

## Termux

```sh
pkg update
pkg install python curl qemu-system-aarch64-headless
curl -fL https://raw.githubusercontent.com/Jfdedit3/VineOS/main/scripts/launch_android_qemu.py -o launch_android_qemu.py
python launch_android_qemu.py
```

For an already downloaded ZIP exported to Downloads, grant storage access
with `termux-setup-storage` and use:

```sh
python launch_android_qemu.py --archive ~/storage/downloads/lineage-arm64.zip
```

Connect a VNC client to 127.0.0.1:5903 on the same device, or use
`--display sdl` with a working Termux:X11 setup and graphical QEMU package.
The local VNC port has no authentication; do not expose it to the network or
use sensitive accounts in this experimental VM. Stop QEMU with Ctrl+C only
after guest shutdown where possible. Disk files persist in the private Termux
directory. Allow several GB of free storage.

Upstream instructions: https://github.com/jqssun/android-lineage-qemu#development
The ZIP is sourced from upstream, not built by this fork.

This launcher is experimental. No successful Android boot on the Galaxy
S22+ has been observed yet; guest graphics and actual frame rate are unverified.
Do not confuse the rootless external QEMU experiment with native VineOS support.
