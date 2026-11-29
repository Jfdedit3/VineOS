# VineOS ROM catalog

The app reads manifest.json from this directory. It contains an upstream
LineageOS ARM64 full-machine archive for the experimental external QEMU
backend. The pinned size and SHA-256 come from the upstream release.
See ../docs/ANDROID_QEMU.md for the launch procedure.

The entry has backend "qemu-termux": download and export it, then launch
using Termux. It is not a bootable VROM for the container engine.
Do not publish a standard Android system.img as a complete container rootfs.
Container VROM packaging instructions remain in ../docs/BUILDING.md.
