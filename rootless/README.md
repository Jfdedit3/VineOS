# VineOS Rootless

This experimental Android-in-Android edition builds the open-source Wayondroid engine at a fixed upstream commit. It uses tawcroot and binderd instead of full-machine QEMU. The APK installs alongside legacy VineOS to avoid replacing or corrupting old VM data. The original source and GPL-3.0 license remain available at https://github.com/yoro1836/wayondroid/tree/99f64b19a62500f03ee3b82175fe06ebcf54299c. Downstream changes are reproducible in configure.py and the workflow.

First target: ARM64 Android 13 Waydroid VANILLA, imported from official OTA images and packed in the ROM job. Software rendering first; upstream gfxstream is experimental and needs a separate native build. No claim of support for Android 5/7/9, x86 guests, Windows, Ubuntu, 32-bit apps, or confirmed boot on the S22+. The user-space runtime is not an independent hardware VM security boundary. APK and ROM builds run independently. The ROM feed is checked at CI runtime, so publication may fail if the upstream feed changes. Existing QEMU app data is not migrated or deleted.

# Rootless release publishing

APK compilation and publication are separate jobs, so a failed publication can be retried without rebuilding. The existing 0.1.6 artifact can be republished by the recovery workflow, which retrieves the exact signed APK from run 46468839722.

GitHub may reject release creation when the tag targets a commit whose workflow files differ from the default branch. The built-in token cannot receive Workflows write permission. Either create the exact tag/release manually using an authorized account or supply a repository-scoped VINEOS_RELEASE_TOKEN with Contents and Workflows write access (a fine-grained token). Never change the release tag to point to unrelated source merely to make publication succeed. Do not share token values in chat.

## Alternative integrated engines: feasibility

The requested feature is an alternative backend within the same APK, with Wayondroid remaining the default. External app launchers are not an implementation of this feature and have been removed.

- Twoyi (https://github.com/twoyi/twoyi): genuine Android-on-Android implementation, but upstream is discontinued, ROM source is incomplete, and its Rust renderer hardcodes /data/data/io.twoyi/rootfs and log.txt. The native loader is distributed as a prebuilt binary rather than buildable source in this repository. A port needs a relocatable loader, scoped process cleanup, separate guest storage, and modern Android compatibility tests. Do not copy its global orphan-kill command into VineOS.
- RootlessAndroid15VM (https://github.com/Fiki-io/RootlessAndroid15VM): its virtual Binder handler currently consumes write buffers without delivering transactions, so the claimed Android boot cannot be assumed. No independent boot test is available here.
- ReDroid/Anbox: Linux container implementations require host kernel facilities/privileges not available to the current unprivileged Android app. Their images may be porting candidates, not a drop-in alternate execution engine.

No new runtime is enabled in 0.1.23. Existing instances, signatures, and working Waydroid display configuration are preserved. A native backend must independently implement or supply process lifecycle, guest Binder, filesystem, display, input and logging before it is offered as bootable.

## Engine selection screen (0.1.26)

Instances → New Instance → select a ROM → New Instance: the Virtualization engine section is above Instance name. Waydroid / Wayondroid is the only selectable integrated engine. Twoyi, ReDroid and Anbox are explicitly disabled porting candidates, not working backends. No external APKs are launched. The previous deletion fixes are retained.


## Unified APK (0.1.29)

There is one rootless workflow and one installable APK, VineOS-0.1.29.apk (versionCode 31). The build packages both Waydroid (default) and Ananbox / PRoot (experimental) and verifies all four required native libraries in the final APK. The old separate Ananbox workflow and update channels are removed. Settings → Updates checks only unified releases and unified Actions artifacts, verifies APK signatures and version, and supports ZIP import if Releases is unavailable. The intermediate native library artifact is not an installable APK. Release publication is conditional on the owner confirming Ananbox redistribution rights (repository variable VINEOS_ANANBOX_RELEASE_APPROVED=true); the prior GitHub token permission issue may also require the documented VINEOS_RELEASE_TOKEN. Actions downloads may require sign-in. Existing guests are not migrated or deleted. Device compatibility for Ananbox is still unverified.
