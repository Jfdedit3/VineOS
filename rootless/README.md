# VineOS Rootless

This experimental Android-in-Android edition builds the open-source Wayondroid engine at a fixed upstream commit. It uses tawcroot and binderd instead of full-machine QEMU. The APK installs alongside legacy VineOS to avoid replacing or corrupting old VM data. The original source and GPL-3.0 license remain available at https://github.com/yoro1836/wayondroid/tree/99f64b19a62500f03ee3b82175fe06ebcf54299c. Downstream changes are reproducible in configure.py and the workflow.

First target: ARM64 Android 13 Waydroid VANILLA, imported from official OTA images and packed in the ROM job. Software rendering first; upstream gfxstream is experimental and needs a separate native build. No claim of support for Android 5/7/9, x86 guests, Windows, Ubuntu, 32-bit apps, or confirmed boot on the S22+. The user-space runtime is not an independent hardware VM security boundary. APK and ROM builds run independently. The ROM feed is checked at CI runtime, so publication may fail if the upstream feed changes. Existing QEMU app data is not migrated or deleted.

# Rootless release publishing

APK compilation and publication are separate jobs, so a failed publication can be retried without rebuilding. The existing 0.1.6 artifact can be republished by the recovery workflow, which retrieves the exact signed APK from run 46468839722.

GitHub may reject release creation when the tag targets a commit whose workflow files differ from the default branch. The built-in token cannot receive Workflows write permission. Either create the exact tag/release manually using an authorized account or supply a repository-scoped VINEOS_RELEASE_TOKEN with Contents and Workflows write access (a fine-grained token). Never change the release tag to point to unrelated source merely to make publication succeed. Do not share token values in chat.

## Alternative runtime lab (0.1.22)

Settings → Virtualization engines keeps Wayondroid as the default integrated backend. Twoyi, VMOS and Virtual Master can be opened as separately installed applications, or downloaded from their official source. This is a comparison lab, not a native backend selector. Each alternative has its own ROM and data; no VineOS data is migrated. Twoyi upstream is discontinued and its ROM is not fully published in source form. VMOS and Virtual Master are proprietary. No external binaries are bundled, no automatic installs, and no broad package visibility permissions are requested.

A true alternate integrated engine requires a separate lifecycle, guest image format, graphics and input transport, diagnostics and compatibility testing. Anbox/ReDroid rely on Linux container facilities unavailable to an ordinary Android app and are not directly interchangeable.
