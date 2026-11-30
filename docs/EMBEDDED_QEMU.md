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

## 0.3.6-alpha: acceleration and Ubuntu

VineOS attempts KVM only when its app UID can read and write /dev/kvm; QEMU must still successfully initialize it. Otherwise it uses TCG. An optional separate QEMU graphics binary is packaged from the signed Termux X11 repository. When available, the launcher tries Venus, VirGL and finally 2D. EGL/driver and guest compatibility remain unverified, and a successful process launch does not prove physical GPU acceleration. Android Vulkan feature detection is informational only. The stable 2D engine is always packaged. Startup failures are retained in Logs. This is not GPU passthrough; no root or Termux app is required.

Ubuntu 26.04.1 Desktop ARM64 uses the official ISO with SHA-256 from Canonical. Download from ROMs, create an instance with 32–64 GiB sparse virtual storage and preferably 4 GiB guest RAM. Start it and select Try or Install Ubuntu in the guest. The installer ISO stays attached read-only; UEFI prefers the installed disk once bootable. The ISO size is learned from the HTTP response rather than guessing an exact byte count. The ISO can be hard-linked in private storage; deleting the catalog entry does not remove an instance's installer. Guest boot and installation have not been validated on a phone. Quick Boot is not included yet.

## 0.3.8-alpha: slow Android boot

The display starts at 5 FPS (tap the FPS button for 15 or 30). TCG translation cache is 256 MiB. The GBM graphics engine is attempted only with an accessible DRM render node; Android native EGL requires a different port and is not included. For LineageOS 24 on slow TCG, select Settings > Low performance optimizations > Enable in the guest boot menu; disable boot animation and choose a low resolution. The upstream init script increases framework timeouts and reduces resource usage. Select Serial console function > Logcat for framework errors. These settings are user-selected, not forced on the guest. No changes are made to ROM files or host security policy.

## Expanded ROM catalog (0.3.9-alpha)

Archived LineageOS 22.2 (Android 15) and 23.0 (Android 16) use upstream UTM archives with pinned SHA-256. Ubuntu 24.04.5 Desktop/Server and 22.04.5 Server use Canonical's ISO checksums. Windows 11 ARM64 is offered as a local ISO import with an official Microsoft download page, not redistributed. The import checks the optical image signature and filename (not the actual CPU architecture); the Windows VM profile uses RAM framebuffer, NVMe storage and USB installation media. 64 GiB sparse disk; 4 GiB RAM. No TPM/Secure Boot integration, Windows installation/boot not validated, and licensing requirements apply. Older Windows ARM64 installer files may be imported if legitimately obtained and named with ARM64. No activation bypass is provided.

## Legacy Android ISO support (0.4.0-alpha)

Android-x86 5.1.1 rc1, 7.1.2 r5 and 9.0 r2 use upstream archived installer ISOs and pinned SHA-256 from SourceForge. They are x86/x86_64 guests, not ARM64 builds. CI bundles an additional Android-native x86_64 QEMU executable and SeaBIOS assets, in a distinct namespace. The PC machine uses TCG, two vCPUs maximum, standard VGA, IDE disk and CD, and no virtual network interface. Install to the virtual disk or try live mode. Older Android builds are unsupported and should not be used for sensitive accounts. No claim of faster boot or device validation is made.

## 0.4.1-alpha: display bandwidth

RFB now requests incremental pixel rectangles, with a full refresh after two seconds without a response. Input is sent independently of framebuffer updates. The x86 TCG cache is 256 MiB. Logs include the ROM, elapsed time and received framebuffer counters; an empty serial stream is explicitly distinguished from a successful guest boot. These changes do not accelerate guest graphics or prove successful boot.
