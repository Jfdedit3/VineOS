# Embedded ARM64 QEMU (experimental)

Version 0.3.0-alpha adds QEMU system emulation via Android-native Bionic
binaries from the signed Termux package repository, bundled at build time
(no Termux installation needed). It uses TCG, not KVM. The guest's display
is rendered by a minimal local RFB client via a private filesystem UNIX
socket; there is no VNC TCP listener. The original UTM disks are extracted
per instance. Use ROMs > LineageOS > Create Instance, then launch from Home.
Storage size is fixed by the original disks for now. Touch is single pointer
and display capped at 30 FPS. Guest boot, keyboard mapping, graphics and
device compatibility are not validated. No Xclipse GPU passthrough.

QEMU and its dependencies are from Termux, not recompiled by VineOS.
Source/package recipes: https://github.com/termux/termux-packages
QEMU upstream: https://www.qemu.org/
