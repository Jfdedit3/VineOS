# Private Binder guest port (not yet a bootable ROM)

Android 16 API 36 rejects the legacy host ActivityManager metadata on the tested phone. The original Ananbox guest uses a modified Android 7.1.1 Binder implementation: `ProcessState` requests a context-manager object using HostBinder and the guest servicemanager publishes through the host's Android broadcast interface. Both dependencies must be removed, not bypassed.

`prepare_guest.py` is a source transformation for Ananbox/platform_frameworks_native@11a019367623fa831bc6aba3d601a7a845bc01a5, with exact-match guards. It changes the default context lookup to handle 0, restores local BINDER_SET_CONTEXT_MGR registration, removes the caller-provided UID/PID parcel header and matching reader, removes HostBinder sources from the guest build and restores the target-pointer check for the service manager. It does not change host permissions or Android's hidden API policy.

Source validation: `python3 prepare_guest.py /path/to/frameworks/native --check`. The pinned upstream AOSP manifest is Ananbox/platform_manifests branch anbox (Android 7.1.1_r13). The patch applies to source only, not the existing 7z. The guest must be rebuilt as a whole; replacing a few libraries in the old ROM without ABI and framework checks is not supported.

Outstanding work: connect an independently private guest Binder device to Ananbox's PRoot runtime (or port its renderer/ROM to a private userspace runtime), validate ARM64-only system services and init, rebuild and verify a ROM, and run Binder IPC and GUI tests on the device. Do not bind the host /dev/binder into this guest. Until those steps pass the existing Ananbox option is still experimental and cannot boot on the tested Android 16 device. The guest is not a robust security boundary. Existing Waydroid functionality is unaffected.

The source transformation is not a claim that the replacement ROM is compiled or bootable.

## Guest image build (development only)

`build_guest.sh` is a checked-in build recipe for a complete Linux AOSP build environment with JDK 8 and an Ananbox Android 7.1.1 source checkout. It checks and applies the native source transformation, builds the full `anbox_arm64-userdebug` target, checks ARM64 ELF headers and legacy bridge symbols in the two core binaries, and records the image hashes. It deliberately does not package or publish a VineOS ROM. The private runtime and the graphical boot path are not yet integrated. Upstream manifest examined: `4c79a252deb9afb2353f67c3ec1eaf1c37941288` (branch anbox); vendor tree examined: `b6b4e2695e86bef682e6e1c4ab09d739c1bf75c6`. These two inspected revisions are informational; a fully pinned repo manifest and a compatible build environment are still necessary for a reproducible full build.

Usage: `bash build_guest.sh /path/to/ananbox-aosp /path/to/output`. The output directory must be outside the source tree. Use a disposable clean source checkout; the script modifies its frameworks/native files. This recipe has not been executed against a full AOSP checkout. A successful build alone would not demonstrate that the guest boots.
