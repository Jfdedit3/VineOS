# Jfdedit3/VineOS fork status

This fork is experimental. Building the APK and booting an isolated Android guest
are separate milestones. Do not describe an installed APK as a working emulator.

Implemented source changes in 0.2.0-alpha:
- Ten-contact input forwarding (device testing pending).
- Unique instance directories and extraction of a complete rootfs.img from VROM.
- Resumable, verified ROM downloads.
- GitHub release checking, temporary APK download, package/signature/version
  checks and explicit Android installer confirmation.
- Diagnostic ZIP with host features, app UID namespace probe and app logs.
- 30/60/120 FPS host framebuffer pacing (not guest/game FPS).
- Offline root disk export into VROM and import as a new instance; no memory or
  separate userdata snapshot.

Remaining engineering:
1. Rootless backend: use a supported full-system VM or suitable public AVF APIs
   where actually available. Do not assume Shizuku has CAP_SYS_ADMIN. Do not
   disable SELinux, root the host, or grant broad device-node permissions.
2. Guest ROMs: build a matching guest kernel, init, Binder isolation, vendor HALs,
   input, storage and display for the chosen backend; validate a first boot
   before adding Android 9–15 images.
3. Graphics: host Vulkan feature detection is not passthrough. A guest graphics
   transport such as gfxstream needs a matching guest renderer/HAL, a compatible
   host implementation and actual Xclipse 920 device testing.
4. Shared files and clipboard: implement an explicit, authenticated guest agent
   over a supported VM channel, scoped storage and user-initiated transfers.
   Do not expose the host Android clipboard or filesystem wholesale.
5. Google Play: use an authorized distribution or user-provided compatible
   package; do not redistribute proprietary Google system images.
6. Runtime testing: verify device capabilities, isolated boot, actual guest
   framebuffer and multitouch, then benchmark rendering and gaming.

The existing container implementation is privileged and does not provide a
verified safe or rootless guest. Treat it as a prototype. In particular the
existing host Binder bind mount is not proof of guest service isolation.
