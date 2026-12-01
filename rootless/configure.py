"""Apply a small reproducible downstream configuration to pinned Wayondroid."""
from pathlib import Path
import sys

root = Path(sys.argv[1])
def replace(path, old, new):
    p = root / path
    text = p.read_text()
    if old not in text:
        raise SystemExit(f"Upstream changed: {path}: {old}")
    p.write_text(text.replace(old, new, 1))

replace("app/build.gradle.kts", 'applicationId = "com.hexadecinull.vineos"', 'applicationId = "com.hexadecinull.vineos.rootless"')
replace("app/build.gradle.kts", 'versionName = "0.1.0-alpha"', 'versionName = "0.1.29-rootless"')
replace("app/build.gradle.kts", 'abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")', 'abiFilters += listOf("arm64-v8a")')
replace("app/src/main/res/values/strings.xml", '<string name="app_name">Wayondroid</string>', '<string name="app_name">VineOS Rootless</string>')
replace("app/src/main/java/com/hexadecinull/vineos/data/repository/ROMRepository.kt", "https://vineos.hexadecinull.dpdns.org/roms/manifest.json", "https://github.com/Jfdedit3/VineOS/releases/download/rootless-roms/manifest.json")

# Keep the package and signing key stable so this upgrades the working APK.
replace("app/build.gradle.kts", "versionCode = 1", "versionCode = 31")
manager = "app/src/main/java/com/hexadecinull/vineos/domain/VineVMManager.kt"
server = "app/src/main/cpp/helper/rootless_server.cpp"
detail = "app/src/main/java/com/hexadecinull/vineos/ui/screens/InstanceDetailScreen.kt"

# Experimental Android 11 mixed-ABI images: select the existing upstream
# 64-bit-only preparation path, leaving Android 13 exactly as before.
replace(manager, '            "qemu32=', '            "force_64bit=${if (instance.romId.startsWith("rootless-a11-")) 1 else 0}",\n            "qemu32=')
replace(server, '        else if (k == "graphics") cfg.gpu = v == "gfxstream";',
        '        else if (k == "graphics") cfg.gpu = v == "gfxstream";\n        else if (k == "force_64bit" && v == "1") cfg.host_has_32bit = false;')

# The helper retains diagnostics for failed instances. Read them even if the
# instance is no longer active; also read bounded local tails if it has stopped.
replace(manager, "if (engine.isReady && isActive(instanceId)) {\n            val reply = engine.request(\"diag\", instanceId)",
        "if (engine.isReady && (isActive(instanceId) || isRootless(instanceId))) {\n            val reply = engine.request(\"diag\", instanceId)")
replace(manager, "        return errorLine + deviceReport()\n    }",
        """        return errorLine + deviceReport() + kotlinx.coroutines.withContext(Dispatchers.IO) {
            if (!isRootless(instanceId)) return@withContext ""
            val work = File(provisioner.instanceDir(instanceId), "rootless")
            buildString {
                appendLine()
                appendLine("Saved rootless logs (last 16 KiB per file):")
                for (relative in listOf(
                    "logs/prepare.log",
                    "logs/init.log",
                    "logs/binderd.log",
                    "logs/vine_wl.log",
                    "logs/vine_pulse.log",
                    "logs/vine_kumquat.log",
                    "rootfs/dev/kmsg",
                )) {
                    val file = File(work, relative)
                    if (!file.isFile || !file.canonicalPath.startsWith(work.canonicalPath + "/")) continue
                    val tail = runCatching {
                        java.io.RandomAccessFile(file, "r").use { input ->
                            val count = input.length().coerceAtMost(16384L).toInt()
                            input.seek(input.length() - count)
                            val bytes = ByteArray(count)
                            input.readFully(bytes)
                            String(bytes, Charsets.UTF_8)
                        }
                    }.getOrDefault("(unavailable)")
                    appendLine("--- $relative")
                    appendLine(tail)
                }
            }
        }
    }""")
# Even when helper diag succeeds, include the guest kernel log file tail.
replace(manager, "if (reply.ok) return errorLine + reply.payload\n        }\n        return errorLine + deviceReport()",
        "if (reply.ok && !isRootless(instanceId)) return errorLine + reply.payload\n        }\n        return errorLine + deviceReport()")
replace(detail, "import androidx.compose.ui.platform.LocalContext",
        "import androidx.compose.ui.platform.LocalClipboardManager\nimport androidx.compose.ui.platform.LocalContext\nimport androidx.compose.ui.text.AnnotatedString")
replace(detail, "    val uiState by vm.uiState.collectAsStateWithLifecycle()",
        "    val clipboard = LocalClipboardManager.current\n    val uiState by vm.uiState.collectAsStateWithLifecycle()")
replace(detail, "            if (showDiagnostics) {\n                Surface(",
        """            if (showDiagnostics) {
                Row {
                    TextButton(onClick = vm::refreshDiagnostics) { Text("Refresh logs") }
                    TextButton(onClick = { clipboard.setText(AnnotatedString(uiState.diagnostics)) }) {
                        Text("Copy logs")
                    }
                }
                Surface(""")

# Legacy versions are visible as porting candidates, never offered as bootable
# VROMs until an engine adapter actually exists.
roms_screen = "app/src/main/java/com/hexadecinull/vineos/ui/screens/ROMsScreen.kt"
replace(roms_screen, "import androidx.compose.ui.Modifier",
        "import androidx.compose.ui.Modifier\nimport androidx.compose.ui.platform.LocalUriHandler")
replace(roms_screen, '    val hostAbis = remember { Build.SUPPORTED_ABIS.toList() }',
        '    val uriHandler = LocalUriHandler.current\n    val hostAbis = remember { Build.SUPPORTED_ABIS.toList() }')
replace(roms_screen, """        if (roms.isEmpty()) {
            ROMsEmptyState(modifier = Modifier.fillMaxSize().padding(innerPadding))
            return@Scaffold
        }

""", "")
replace(roms_screen, """            items(roms, key = { it.id }) { rom ->""", """            if (roms.isEmpty()) {
                item { Text("No downloadable ROMs. Check your internet connection.") }
            }
            items(roms, key = { it.id }) { rom ->""")
replace(roms_screen, """                    onClick = { onROMDetail(rom) },
                )
            }
        }
    }
}""", """                    onClick = { onROMDetail(rom) },
                )
            }
            item {
                Text("Legacy Android — porting required", style = MaterialTheme.typography.titleSmall)
                Text(
                    "These source images cannot yet boot in VineOS. No ROM download or instance creation is enabled.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            items(listOf("9.0" to "ReDroid", "8.1" to "ReDroid", "7.1.2" to "Anbox")) { (version, source) ->
                ElevatedCard {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text("Android $version", style = MaterialTheme.typography.titleMedium)
                        Text("$source · ARM64 · Not yet supported")
                        TextButton(onClick = {
                            uriHandler.openUri(
                                if (source == "ReDroid") "https://github.com/remote-android/redroid-doc"
                                else "https://github.com/anbox/anbox/blob/master/docs/build-android.md"
                            )
                        }) { Text("Upstream project") }
                    }
                }
            }
        }
    }
}""")

# Restore the built-in Rootless-only updater from downstream source files.
import shutil

overlay = Path(__file__).parent / "overlay"
shutil.copytree(overlay, root, dirs_exist_ok=True)
replace("app/src/main/java/com/hexadecinull/vineos/ui/screens/SettingsScreen.kt",
        '            SettingsSection(title = "Appearance") {',
        '            MaintenanceSettings()\n            SettingsSection(title = "Appearance") {')
replace("app/src/main/AndroidManifest.xml",
        '    <uses-permission android:name="android.permission.INTERNET" />',
        '    <uses-permission android:name="android.permission.INTERNET" />\n    <uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" />')
replace("app/src/main/AndroidManifest.xml", "    </application>", """        <provider
            android:name="androidx.core.content.FileProvider"
            android:authorities="${applicationId}.updates"
            android:exported="false"
            android:grantUriPermissions="true">
            <meta-data android:name="android.support.FILE_PROVIDER_PATHS" android:resource="@xml/update_paths" />
        </provider>
    </application>""")

# Keep the first init messages as well as the tail, since fatal reboot
# recursion can otherwise overwrite the useful part of the diagnostic report.
replace(manager, 'appendLine("Saved rootless logs (last 16 KiB per file):")',
        'appendLine("Saved rootless logs (first 32 KiB of kmsg and last 16 KiB per file):")')
replace(manager, '                            val count = input.length().coerceAtMost(16384L).toInt()',
        """                            val first = if (relative == "rootfs/dev/kmsg" && input.length() > 16384L) {
                                val head = ByteArray(input.length().coerceAtMost(32768L).toInt())
                                input.readFully(head)
                                String(head, Charsets.UTF_8) + "\\n--- tail ---\\n"
                            } else ""
                            val count = input.length().coerceAtMost(16384L).toInt()""")
replace(manager, '                            String(bytes, Charsets.UTF_8)',
        '                            first + String(bytes, Charsets.UTF_8)')

# Android 11 also loads unqualified ABI properties and partition default.prop
# files. Repair guest ABI advertisement, not the cryptographic self-tests.
prep = "app/src/main/cpp/rootless/rootless_prep.cpp"
replace(prep, """        // ro.<partition>.product.cpu.abilist[32], partition in [a-z]*
        size_t p = 3;
        while (key.rfind("ro.", 0) == 0 && p < key.size() && key[p] >= 'a' && key[p] <= 'z') ++p;
        const std::string rest = key.rfind("ro.", 0) == 0 ? key.substr(p) : "";
        if (rest == ".product.cpu.abilist") line = key + "=arm64-v8a";
        else if (rest == ".product.cpu.abilist32") line = key + "=";
        else if (key == "ro.zygote") line = "ro.zygote=zygote64";""",
        """        // Both ro.product.cpu.* and ro.<partition>.product.cpu.* are used.
        const size_t cpu = key.find(".product.cpu.");
        const std::string rest = key.rfind("ro.", 0) == 0 && cpu != std::string::npos
                                 ? key.substr(cpu) : "";
        if (rest == ".product.cpu.abilist" || rest == ".product.cpu.abilist64" ||
            rest == ".product.cpu.abi") line = key + "=arm64-v8a";
        else if (rest == ".product.cpu.abilist32" || rest == ".product.cpu.abi2") line = key + "=";
        else if (key == "ro.zygote") line = "ro.zygote=zygote64";""")
replace(prep, """    const bool own_audio_hal = !o.host_has_32bit && is_regular_file(hal_service) &&
                               is_elf32(R + "/vendor/bin/hw/android.hardware.audio.service");
    if (!o.host_has_32bit) {
        for (const char* f : {"/system/build.prop", "/vendor/build.prop", "/vendor/odm/etc/build.prop"}) {
            const auto text = read_file(R + f);
            if (!text) continue;
            const std::string edited = props_64bit_only(*text);
            if (edited != *text && !write_mode(R + f, edited, 0644, error)) return false;
        }""",
        """    // The ARM64-only tawcroot loader cannot run this ELF32 program even
    // when the physical phone advertises AArch32. Detect mixed legacy images
    // directly as well as respecting the caller's requested ABI mode.
    const bool legacy_mixed = is_elf32(R + "/system/bin/boringssl_self_test32") ||
                              is_elf32(R + "/system/bin/app_process32");
    const bool guest_64_only = !o.host_has_32bit || legacy_mixed;
    const bool own_audio_hal = guest_64_only && is_regular_file(hal_service) &&
                               is_elf32(R + "/vendor/bin/hw/android.hardware.audio.service");
    if (guest_64_only) {
        fprintf(stderr, "Guest ABI policy: arm64-v8a only (legacy mixed image: %s)\\n", legacy_mixed ? "yes" : "no");
        for (const char* f : {
                 "/system/etc/prop.default", "/prop.default", "/default.prop",
                 "/system/build.prop", "/system/system_ext/build.prop", "/system_ext/build.prop",
                 "/vendor/default.prop", "/vendor/build.prop", "/vendor/odm/etc/build.prop",
                 "/vendor/odm/default.prop", "/vendor/odm/build.prop",
                 "/odm/etc/build.prop", "/odm/default.prop", "/odm/build.prop",
                 "/system/product/build.prop", "/product/build.prop", "/factory/factory.prop"}) {
            // Do not follow a guest absolute symlink into the host. The
            // physical system/product and system/system_ext paths are above.
            const std::string path = R + f;
            struct stat st{};
            if (lstat(path.c_str(), &st) != 0 || !S_ISREG(st.st_mode)) continue;
            const auto text = read_file(path);
            if (!text) continue;
            std::string edited = props_64bit_only(*text);
            if (legacy_mixed && strcmp(f, "/system/build.prop") == 0) {
                // Older releases may not declare the global keys in this file.
                // All other loaded property files are normalized as well.
                if (!edited.empty() && edited.back() != '\\n') edited += '\\n';
                const std::pair<const char*, const char*> required[] = {
                    {"ro.product.cpu.abilist", "arm64-v8a"},
                    {"ro.product.cpu.abilist64", "arm64-v8a"},
                    {"ro.product.cpu.abilist32", ""},
                    {"ro.zygote", "zygote64"},
                };
                for (const auto& [key, value] : required) {
                    const std::string prefix = std::string(key) + "=";
                    if (edited.rfind(prefix, 0) != 0 && edited.find("\\n" + prefix) == std::string::npos)
                        edited += prefix + value + "\\n";
                }
            }
            if (edited != *text) {
                if (!write_mode(path, edited, 0644, error)) return false;
                fprintf(stderr, "Normalized guest ABI properties: %s\\n", f);
            }
        }""")

# Extend upstream native integration fixture with the old global properties.
native_test = "app/src/main/cpp/tests/native/test_rootless.py"
replace(native_test, '        "ro.system.product.cpu.abilist=arm64-v8a,armeabi-v7a,armeabi\\n"',
        '        "ro.product.cpu.abilist=arm64-v8a,armeabi-v7a,armeabi\\n"\n        "ro.product.cpu.abilist32=armeabi-v7a,armeabi\\n"\n        "ro.system.product.cpu.abilist=arm64-v8a,armeabi-v7a,armeabi\\n"')
replace(native_test, '    check("ro.system.product.cpu.abilist=arm64-v8a\\n" in prop',
        '    check("ro.product.cpu.abilist=arm64-v8a\\n" in prop and "ro.product.cpu.abilist32=\\n" in prop, "global ABI props: " + prop)\n    check("ro.system.product.cpu.abilist=arm64-v8a\\n" in prop')

# Fixed landscape output: configure a genuinely landscape guest at boot.
display_models = "app/src/main/java/com/hexadecinull/vineos/data/models/DisplaySettings.kt"
planner = "app/src/main/java/com/hexadecinull/vineos/domain/DisplayPlanner.kt"
display_screen = "app/src/main/java/com/hexadecinull/vineos/ui/screens/VMDisplayScreen.kt"
display_test = "app/src/test/java/com/hexadecinull/vineos/domain/DisplayPlannerTest.kt"
replace(display_models,
        '    KEEP_ASPECT("Keep 9:16 shape", "The guest keeps a classic 9:16 shape, with black bars when your phone is taller."),',
        '    KEEP_ASPECT("Keep 9:16 shape", "The guest keeps a classic 9:16 shape, with black bars when your phone is taller."),\n'
        '    LANDSCAPE("Landscape gaming (16:9)", "Creates a wide guest display and rotates the phone screen. Stop and restart the instance to apply."),')
replace(planner, 'if (fit == ScreenFit.KEEP_ASPECT) {',
        'if (fit == ScreenFit.KEEP_ASPECT || fit == ScreenFit.LANDSCAPE) {')
replace(planner, '        return DisplayPlan(w, h, dpi)',
        '        return if (fit == ScreenFit.LANDSCAPE) DisplayPlan(h, w, dpi) else DisplayPlan(w, h, dpi)')
replace(display_screen, '    ImmersiveEffect(lockPortrait = screenFit == ScreenFit.FILL)',
        """    val orientation = when (screenFit) {
        ScreenFit.FILL -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        ScreenFit.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        ScreenFit.KEEP_ASPECT -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }
    ImmersiveEffect(orientation = orientation)""")
replace(display_screen, 'else 9f / 16f',
        'else if (screenFit == ScreenFit.LANDSCAPE) 16f / 9f else 9f / 16f')
replace(display_screen,
        'modifier = if (screenFit == ScreenFit.KEEP_ASPECT) Modifier.aspectRatio(guestAspect) else Modifier.fillMaxSize(),',
        'modifier = if (screenFit != ScreenFit.FILL) Modifier.aspectRatio(guestAspect) else Modifier.fillMaxSize(),')
replace(display_screen, 'private fun ImmersiveEffect(lockPortrait: Boolean) {',
        'private fun ImmersiveEffect(orientation: Int) {')
replace(display_screen, '    DisposableEffect(lockPortrait) {', '    DisposableEffect(orientation) {')
replace(display_screen, '        if (lockPortrait) activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT',
        '        activity?.requestedOrientation = orientation')
replace(display_test, '    private fun ratio(p: DisplayPlan) = p.width.toDouble() / p.height',
        """    private fun ratio(p: DisplayPlan) = p.width.toDouble() / p.height

    @Test
    fun landscapeGamingUsesRealWideGuest() {
        for ((w, h) in listOf(1080 to 2400, 2400 to 1080)) {
            val plan = DisplayPlanner.plan(w, h, ScreenFit.LANDSCAPE, GuestResolution.BALANCED)
            assertThat(plan.width).isEqualTo(1280)
            assertThat(plan.height).isEqualTo(720)
            assertThat(ratio(plan)).isWithin(0.01).of(16.0 / 9.0)
        }
    }""")

display_vm = "app/src/main/java/com/hexadecinull/vineos/ui/viewmodel/VMDisplayViewModel.kt"
replace(display_vm, "        instance = null\n        hasFrame = false",
        "        instance = null\n        guestWidth = 0\n        guestHeight = 0\n        hasFrame = false")
settings_screen = "app/src/main/java/com/hexadecinull/vineos/ui/screens/SettingsScreen.kt"
replace(settings_screen, "Screen fit and resolution apply the next time an instance starts.",
        "For games, select Landscape gaming, stop the instance completely, then start it again. Display size changes apply at the next start.")

# Virtual reboot never invokes the host reboot syscall. Only the guest init
# can end its own session. The keeper reaps the remaining guest descendants.
sysnr = "tawcroot/include/sysnr.h"
control = "tawcroot/src/syscalls_control.c"
instance_cpp = "app/src/main/cpp/rootless/rootless_instance.cpp"
replace(sysnr, "# define TAWC_SYS_exit_group     94",
        "# define TAWC_SYS_exit_group     94\n# define TAWC_SYS_reboot         142")
replace(sysnr, "# define TAWC_SYS_exit_group    231",
        "# define TAWC_SYS_exit_group    231\n# define TAWC_SYS_reboot         169")
replace(control, "void tawcroot_control_register(void)\n{", """/* Guest-only power operations. Never call the real reboot syscall.
 * Exit statuses 80/81 are reserved for clean guest poweroff/restart;
 * 82 denotes a special or fatal restart target (not a normal stop). */
static long handle_guest_reboot(const tawcroot_syscall_args *args, ucontext_t *uc)
{
    (void)uc;
    if (!(tawcroot_namespace.session & TAWC_NS_INIT_SESSION) ||
        tawcroot_namespace.init_pid <= 0 ||
        tawc_getpid() != tawcroot_namespace.init_pid)
        return TAWC_EPERM;
    const uint32_t magic1 = (uint32_t)args->a, magic2 = (uint32_t)args->b;
    if (magic1 != 0xfee1deadU ||
        (magic2 != 672274793U && magic2 != 85072278U &&
         magic2 != 369367448U && magic2 != 537993216U))
        return TAWC_EINVAL;
    const uint32_t cmd = (uint32_t)args->c;
    int status;
    switch (cmd) {
    case 0x4321fedcU: /* POWER_OFF */
    case 0xcdef0123U: /* HALT */
        status = 80;
        break;
    case 0x01234567U: /* RESTART */
        status = 81;
        break;
    case 0xa1b2c3d4U: { /* RESTART2 */
        char reason[128];
        unsigned n = 0;
        for (; n < sizeof reason; ++n) {
            if (tawc_copy_from_guest(&reason[n], 1,
                    (const void *)((uintptr_t)args->d + n)) < 0)
                return TAWC_EFAULT;
            if (!reason[n]) break;
        }
        if (n == sizeof reason) return TAWC_EINVAL;
        /* Do not hide a fatal boot restart or claim that recovery/bootloader
         * are implemented. The original guest kmsg retains the reason. */
        const char* normal[] = {"", "userrequested", "reboot", "shell"};
        status = 82;
        for (unsigned i = 0; i < sizeof normal / sizeof normal[0]; ++i) {
            unsigned j = 0;
            while (reason[j] && reason[j] == normal[i][j]) ++j;
            if (reason[j] == normal[i][j]) { status = 81; break; }
        }
        break;
    }
    default:
        return TAWC_EINVAL;
    }
    tawc_io_str("vine: guest-only power request; exit status ");
    tawc_io_dec(status);
    tawc_io_str("\\n");
    tawc_exit_group(status);
    return TAWC_EIO;
}

void tawcroot_control_register(void)
{
    tawcroot_dispatch_install(TAWC_SYS_reboot, handle_guest_reboot);""")
replace(instance_cpp, """        keeper_pid_ = -1;
        return fail("Android stopped (init exited with " + std::to_string(code) + ")");""",
        """        keeper_pid_ = -1;
        if ((code == 80 || code == 81) &&
            (booted_ || path_exists(layout_.run + "/boot_completed"))) {
            // The guest finished its power sequence. The keeper has reaped
            // the guest tree, and stop() tears down the remaining servers.
            // A restart is a safe stop for now: the user can launch again.
            stop();
            return;
        }
        if (code == 82) return fail("Guest requested a special or fatal reboot; see guest logs");
        return fail("Android stopped (init exited with " + std::to_string(code) + ")");""")

# Regression: a clean guest exit after boot is STOPPED; boot failures and
# the already existing init-crash test still produce ERROR.
replace(native_test, '  echo 1 > "$run/boot_completed"\n  exec sleep 1000',
        '  echo 1 > "$run/boot_completed"\n  if [ -e "$run/../init-poweroff" ]; then sleep 1; exit 80; fi\n  exec sleep 1000')
replace(native_test, '    print("[64-bit audio HAL kept]")',
        """    print("[guest poweroff is a normal stop]")
    open(os.path.join(W, "init-poweroff"), "w").write("")
    ok, text = h.call("start", name, inst)
    check(ok, "poweroff test start: " + text)
    check(h.wait_state(name, "stopped") is not None, "guest poweroff becomes stopped")
    os.unlink(os.path.join(W, "init-poweroff"))

    print("[64-bit audio HAL kept]")""")

# Local image import, independent of GitHub catalog.
rom_repo = "app/src/main/java/com/hexadecinull/vineos/data/repository/ROMRepository.kt"
rom_vm = "app/src/main/java/com/hexadecinull/vineos/ui/viewmodel/ROMsViewModel.kt"
main_activity = "app/src/main/java/com/hexadecinull/vineos/MainActivity.kt"
replace(rom_repo, "    private fun readVromManifest(vromFile: File): VromManifestEntry {", """    suspend fun importImages(system: Uri, vendor: Uri?, name: String, version: String, api: Int,
                             progress: (String) -> Unit): Result<ROMImage> = withContext(Dispatchers.IO) {
        val id = "local-" + UUID.randomUUID().toString()
        val part = File(romsDir, "$id.vrom.part")
        val dest = File(romsDir, "$id.vrom")
        try {
            require(name.isNotBlank() && name.length <= 80 && system != vendor)
            val resolvedVendor = vendor ?: AutomaticVendor.resolve(context, httpClient, system, version, api, progress)
            LocalImageImporter.pack(context, system, resolvedVendor, name, version, api, part, progress)
            val hash = hashFile(part)
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            check(part.renameTo(dest)) { "Could not save ROM" }
            val rom = ROMImage(id = id, displayName = name, androidVersion = version,
                apiLevel = api, description = "Imported ARM64 images — experimental",
                downloadUrl = "", sha256 = hash, sizeBytes = dest.length(),
                supportedAbis = listOf("arm64-v8a"), has32BitSupport = false,
                releaseDate = "", isLocal = true, localPath = dest.absolutePath,
                isDownloaded = true, downloadState = ROMDownloadState.READY)
            val entries = _localRoms.value + rom
            val atomic = android.util.AtomicFile(localRomsFile)
            val stream = atomic.startWrite()
            try {
                stream.write(json.encodeToString(entries).toByteArray(Charsets.UTF_8))
                atomic.finishWrite(stream)
            } catch (e: Exception) {
                atomic.failWrite(stream)
                throw e
            }
            _localRoms.value = entries
            Result.success(rom)
        } catch (e: Exception) {
            part.delete()
            dest.delete()
            if (e is kotlinx.coroutines.CancellationException) throw e
            Result.failure(e)
        }
    }

    private fun readVromManifest(vromFile: File): VromManifestEntry {""")
replace(rom_repo, "import kotlinx.coroutines.Dispatchers", "import kotlinx.coroutines.ensureActive\nimport kotlinx.coroutines.Dispatchers")
replace(rom_vm, "    // No grace period", """    private val _imageImportProgress = MutableStateFlow<String?>(null)
    val imageImportProgress: StateFlow<String?> = _imageImportProgress.asStateFlow()
    private var imageImportJob: kotlinx.coroutines.Job? = null

    fun importImages(system: Uri, vendor: Uri?, name: String, version: String, api: Int) {
        if (imageImportJob?.isActive == true) return
        _imageImportProgress.value = "Preparing import"
        imageImportJob = viewModelScope.launch {
            try {
                romRepo.importImages(system, vendor, name, version, api) {
                    _imageImportProgress.value = it
                }.onFailure { _importError.value = it.message ?: "Image import failed" }
            } finally {
                _imageImportProgress.value = null
            }
        }
    }

    fun cancelImageImport() {
        imageImportJob?.cancel()
    }

    // No grace period""")
replace(roms_screen, "    onImportRom: (Uri) -> Unit,",
        "    onImportRom: (Uri) -> Unit,\n    onImportImages: (Uri, Uri?, String, String, Int) -> Unit,\n    imageImportProgress: String?,\n    onCancelImageImport: () -> Unit,")
replace(roms_screen, "    LaunchedEffect(importError) {", """    var showImageImport by remember { mutableStateOf(false) }
    if (showImageImport) LocalImageImportDialog(onDismiss = { showImageImport = false }, onImport = onImportImages)

    LaunchedEffect(importError) {""")
replace(roms_screen, "                actions = {\n                    IconButton(onClick = { pickRomLauncher.launch(arrayOf(\"*/*\")) }) {",
        "                actions = {\n                    TextButton(enabled = imageImportProgress == null, onClick = { showImageImport = true }) { Text(\"Import images\") }\n                    IconButton(enabled = imageImportProgress == null, onClick = { pickRomLauncher.launch(arrayOf(\"*/*\")) }) {")
replace(roms_screen, "            if (roms.isEmpty()) {",
        """            if (imageImportProgress != null) {
                item {
                    ElevatedCard {
                        Column(Modifier.fillMaxWidth().padding(16.dp)) {
                            Text(imageImportProgress)
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            TextButton(onClick = onCancelImageImport) { Text("Cancel import") }
                        }
                    }
                }
            }
            if (roms.isEmpty()) {""")
replace(main_activity, "                val importError by vm.importError.collectAsStateWithLifecycle()",
        "                val importError by vm.importError.collectAsStateWithLifecycle()\n                val imageImportProgress by vm.imageImportProgress.collectAsStateWithLifecycle()")
replace(main_activity, "                    onImportRom = vm::importLocalRom,",
        "                    onImportRom = vm::importLocalRom,\n                    onImportImages = vm::importImages,\n                    imageImportProgress = imageImportProgress,\n                    onCancelImageImport = vm::cancelImageImport,")

# Android Q second-stage init constructs std::string arguments directly from
# getenv("INIT_STARTED_AT") and getenv("INIT_SELINUX_TOOK"). Unlike newer
# init implementations it cannot tolerate missing first-stage timing variables.
# Supply timing metadata only; this does not change host or guest SELinux.
replace(instance_cpp, """    const auto env = guest_env();

    int report[2];""",
        """    auto env = guest_env();
    auto ensure_env = [&env](const std::string& key, const std::string& value) {
        const std::string prefix = key + "=";
        auto found = std::find_if(env.begin(), env.end(), [&](const std::string& entry) {
            return entry.rfind(prefix, 0) == 0;
        });
        if (found == env.end()) env.push_back(prefix + value);
        else if (found->size() == prefix.size()) *found = prefix + value;
    };
    ensure_env("INIT_STARTED_AT", std::to_string(monotonic_ms()));
    // No first-stage SELinux loading is performed by this container.
    ensure_env("INIT_SELINUX_TOOK", "0");

    int report[2];""")
replace(native_test, '  echo "init PATH=$guest_path" >> "$run/../init-env.txt"',
        '  echo "init PATH=$guest_path" >> "$run/../init-env.txt"\n  echo "INIT_STARTED_AT=$INIT_STARTED_AT INIT_SELINUX_TOOK=$INIT_SELINUX_TOOK" >> "$run/../init-env.txt"\n  [ -n "$INIT_STARTED_AT" ] && [ -n "$INIT_SELINUX_TOOK" ] || exit 4')
replace(native_test, '    check("/system/bin" in read(os.path.join(W, "init-env.txt")), "init gets the guest PATH")',
        '    check("/system/bin" in read(os.path.join(W, "init-env.txt")), "init gets the guest PATH")\n    check("INIT_SELINUX_TOOK=0" in read(os.path.join(W, "init-env.txt")), "legacy init receives first-stage timing metadata")')

# Android Q imports /init.zygote*.rc rather than /system/etc/init/hw/...
# Normalize both layouts, and only remove the incompatible secondary zygote.
replace(prep, """        const std::string z = R + "/system/etc/init/hw";
        if (!is_regular_file(z + "/init.zygote64.rc")) {
            const auto z6432 = read_file(z + "/init.zygote64_32.rc");
            if (!z6432) return fail(error, "the image has neither init.zygote64.rc nor init.zygote64_32.rc");
            if (!write_mode(z + "/init.zygote64.rc", zygote64_rc(*z6432), 0644, error)) return false;
        }""", """        const std::string modern = R + "/system/etc/init/hw";
        bool found_zygote = false;
        for (const std::string& z : {R, modern}) {
            const auto mixed = read_file(z + "/init.zygote64_32.rc");
            const auto only = read_file(z + "/init.zygote64.rc");
            if (!mixed && !only) continue;
            const std::string single = only ? *only : zygote64_rc(*mixed);
            if (single.find("service zygote /system/bin/app_process64") == std::string::npos)
                return fail(error, "no ARM64 primary zygote in " + z);
            if (!only && !write_mode(z + "/init.zygote64.rc", single, 0644, error)) return false;
            // Keep the legacy import name functional even when a vendor
            // property or hardcoded init.rc selects the mixed configuration.
            if (mixed && *mixed != single &&
                !write_mode(z + "/init.zygote64_32.rc", single, 0644, error)) return false;
            found_zygote = true;
            fprintf(stderr, "Prepared ARM64 primary zygote: %s\\n", z.c_str());
        }
        if (!found_zygote) return fail(error, "the image has no supported ARM64 zygote rc");""")
# Q vendor images can still use the pre-Treble-directory manifest location.
replace(prep, 'std::vector<std::string> manifests = {vintf + "/manifest.xml"};',
        'std::vector<std::string> manifests = {vintf + "/manifest.xml", R + "/vendor/manifest.xml"};')
# Q does not understand the task_profiles service option. Only omit this
# option from our generated service, not from the source ROM's other files.
replace(prep, """    if (!mkdirs_or_fail(product_init, error) || !write_mode(product_init + "/vine-rootless.rc", rootless_rc(own_audio_hal, o.gpu, o.ram_mb), 0644, error)) return false;""",
        """    std::string generated_rc = rootless_rc(own_audio_hal, o.gpu, o.ram_mb);
    const auto system_props = read_file(R + "/system/build.prop").value_or("");
    if (system_props.find("ro.build.version.sdk=29\\n") != std::string::npos ||
        system_props.find("ro.system.build.version.sdk=29\\n") != std::string::npos) {
        const std::string option = "    task_profiles ServiceCapacityLow\\n";
        const size_t at = generated_rc.find(option);
        if (at != std::string::npos) generated_rc.erase(at, option.size());
    }
    if (!mkdirs_or_fail(product_init, error) || !write_mode(product_init + "/vine-rootless.rc", generated_rc, 0644, error)) return false;""")
# Save guest crash-buffer output before the user stops a stalled boot.
# Keep this bounded and never send the logs outside the application.
replace(instance_cpp, '    const std::string log_path = layout_.logs + "/prepare.log";',
        '    unlink((layout_.logs + "/boot-logcat.log").c_str());\n    const std::string log_path = layout_.logs + "/prepare.log";')
replace(instance_cpp, 'void Instance::stop() {\n    teardown();',
        """void Instance::stop() {
    if (phase_ == Phase::Booting) {
        const auto r = exec({"logcat", "-b", "crash", "-d", "-t", "100", "-v", "brief"}, 2000);
        const size_t from = r.output.size() > 16384 ? r.output.size() - 16384 : 0;
        write_file(layout_.logs + "/boot-logcat.log", r.output.substr(from));
    }
    teardown();""")
replace(instance_cpp, '            fail("Android did not finish booting in " + std::to_string(cfg_.boot_timeout_s) + " s");',
        """            const auto r = exec({"logcat", "-b", "crash", "-d", "-t", "100", "-v", "brief"}, 2000);
            const size_t from = r.output.size() > 16384 ? r.output.size() - 16384 : 0;
            write_file(layout_.logs + "/boot-logcat.log", r.output.substr(from));
            fail("Android did not finish booting in " + std::to_string(cfg_.boot_timeout_s) + " s");""")
replace(manager, '                    "logs/init.log",',
        '                    "logs/init.log",\n                    "logs/boot-logcat.log",')

# Host-side fixture for the actual Android Q root-level rc layout.
replace(native_test, 'def build_images(top, inst, audio_hal_class=1):',
        'def build_images(top, inst, audio_hal_class=1, legacy_layout=False):')
replace(native_test, '    make_image(sysd, os.path.join(inst, "system.img"), 16)',
        """    if legacy_layout:
        os.rename(os.path.join(sysd, "system/etc/init/hw/init.zygote64_32.rc"),
                  os.path.join(sysd, "init.zygote64_32.rc"))
        with open(os.path.join(sysd, "system/bin/app_process32"), "wb") as f:
            f.write(elf(1))
        with open(os.path.join(sysd, "system/build.prop"), "a") as f:
            f.write("ro.build.version.sdk=29\\n")
    make_image(sysd, os.path.join(inst, "system.img"), 16)""")
replace(native_test, '    print("[quit]")', """    print("[Android Q root-level zygote layout]")
    nameq = "abcdef01-2345-6789-abcd-ef0123456789"
    instq = os.path.join(base, nameq)
    os.makedirs(instq)
    build_images(top, instq, audio_hal_class=2, legacy_layout=True)
    ok, msg = h.call("start", nameq, instq)
    check(ok and h.wait_state(nameq, "running") is not None, "legacy preparation: " + msg)
    rq = os.path.join(instq, "rootless/rootfs")
    check("service zygote /system/bin/app_process64" in read(os.path.join(rq, "init.zygote64.rc")),
          "legacy primary zygote exists")
    check("zygote_secondary" not in read(os.path.join(rq, "init.zygote64_32.rc")),
          "legacy mixed rc cannot restart secondary")
    check("task_profiles" not in read(os.path.join(rq, "system/product/etc/init/vine-rootless.rc")),
          "Q-compatible generated rc")
    check(not os.path.exists(os.path.join(rq, "system/etc/init/mediaserver.rc")),
          "unsupported 32-bit media service removed")
    h.call("stop", nameq)

    print("[quit]")""")

# Android Q does not ship the same EGL/Vulkan stack as LineageOS 20.
# Select only drivers actually present in the extracted image.
replace(prep, '    const std::string& R = l.rootfs;\n\n    // Flattened APEXes',
        """    const std::string& R = l.rootfs;
    const auto q_props = read_file(R + "/system/build.prop").value_or("") + "\\n";
    const bool android_q = q_props.find("ro.build.version.sdk=29\\n") != std::string::npos ||
                           q_props.find("ro.system.build.version.sdk=29\\n") != std::string::npos;

    // Flattened APEXes""")
replace(prep, '    if (!write_mode(R + "/vendor/waydroid.prop", waydroid_prop(o.dpi, o.gpu), 0644, error)) return false;',
        """    std::string guest_props = waydroid_prop(o.dpi, o.gpu);
    if (android_q && !o.gpu) {
        auto erase_prop = [&guest_props](const std::string& key) {
            const size_t at = guest_props.find(key + "=");
            if (at == std::string::npos) return;
            const size_t end = guest_props.find('\\n', at);
            guest_props.erase(at, end == std::string::npos ? std::string::npos : end - at + 1);
        };
        erase_prop("ro.hardware.egl");
        erase_prop("ro.hardware.vulkan");
        erase_prop("ro.opengles.version");
        std::string egl;
        for (const char* name : {"mesa", "angle", "swiftshader", "android"}) {
            for (const char* dir : {"/vendor/lib64/egl/", "/system/lib64/egl/"}) {
                const std::string prefix = R + dir;
                if (is_regular_file(prefix + "libGLES_" + name + ".so") ||
                    (is_regular_file(prefix + "libEGL_" + name + ".so") &&
                     is_regular_file(prefix + "libGLESv2_" + name + ".so"))) {
                    egl = name;
                    break;
                }
            }
            if (!egl.empty()) break;
        }
        if (!egl.empty()) guest_props += "ro.hardware.egl=" + egl + "\\n";
        // Do not advertise Vulkan or a specific GLES version without a
        // corresponding guest implementation. Preserve the ROM defaults.
        if (is_regular_file(R + "/vendor/lib64/hw/vulkan.lvp.so"))
            guest_props += "ro.hardware.vulkan=lvp\\n";
        fprintf(stderr, "Android Q EGL selection: %s\\n", egl.empty() ? "ROM default" : egl.c_str());
    }
    if (!write_mode(R + "/vendor/waydroid.prop", guest_props, 0644, error)) return false;""")
# Q's legacy audio service is named differently. Use the existing ARM64
# passthrough wrapper only when both guest 64-bit implementations exist.
replace(prep, """    const bool own_audio_hal = guest_64_only && is_regular_file(hal_service) &&
                               is_elf32(R + "/vendor/bin/hw/android.hardware.audio.service");""",
        """    const bool q_audio = android_q && guest_64_only &&
        is_elf32(R + "/vendor/bin/hw/android.hardware.audio@2.0-service") &&
        is_regular_file(R + "/vendor/lib64/hw/android.hardware.audio@4.0-impl.so") &&
        is_regular_file(R + "/vendor/lib64/hw/android.hardware.audio.effect@4.0-impl.so");
    const bool own_audio_hal = guest_64_only && is_regular_file(hal_service) &&
        (is_elf32(R + "/vendor/bin/hw/android.hardware.audio.service") || q_audio);
    if (android_q) fprintf(stderr, "Android Q audio: %s\\n", own_audio_hal ? "64-bit passthrough candidate" : "no verified replacement");""")
# Keep the original rc removal path for Q: do not preserve a 32-bit
# executable, and retain audio manifest entries if providing a replacement.
replace(prep, 'bool drop_32bit_services(const std::string& R, const std::string& keep, std::string* error) {',
        'bool drop_32bit_services(const std::string& R, const std::string& keep, std::string* error, bool q_audio = false) {')
replace(prep, '                else rc_hals.push_back(hal);',
        '                else if (!(q_audio && hal == "android.hardware.audio")) rc_hals.push_back(hal);')
replace(prep, '        if (!drop_32bit_services(R, own_audio_hal ? "android.hardware.audio.service" : "", error)) return false;',
        '        if (!drop_32bit_services(R, own_audio_hal ? "android.hardware.audio.service" : "", error, q_audio && own_audio_hal)) return false;')
replace(prep, '    if (!mkdirs_or_fail(product_init, error) || !write_mode(product_init + "/vine-rootless.rc", generated_rc, 0644, error)) return false;',
        """    if (android_q && own_audio_hal) {
        generated_rc = with_service_option(generated_rc, "vendor.audio-hal",
            "interface android.hardware.audio@4.0::IDevicesFactory default");
        generated_rc = with_service_option(generated_rc, "vendor.audio-hal",
            "interface android.hardware.audio.effect@4.0::IEffectsFactory default");
        // Earlier builds may have removed the declaration for this HAL.
        // Do not fabricate its manifest: registration is tested by the guest.
    }
    // Start bounded local log capture when logd is available, even if the
    // guest never reaches boot_completed. Never mark a crash as success.
    generated_rc += "\\nservice vine_bootlog /system/bin/logcat -b main -b system -b crash -v threadtime -f /run/user/1000/guest-boot.log -r 256 -n 2\\n"
                    "    class core\\n"
                    "    user root\\n"
                    "    group root log readproc\\n"
                    "    disabled\\n"
                    "    oneshot\\n"
                    "\\non property:init.svc.logd=running\\n"
                    "    start vine_bootlog\\n";
    if (!mkdirs_or_fail(product_init, error) || !write_mode(product_init + "/vine-rootless.rc", generated_rc, 0644, error)) return false;""")
replace(prep, '    return mkdirs_or_fail(l.run + "/pulse", error);',
        """    if (android_q) {
        for (const char* dir : {"/dev/socket/pdx/system/vr/display", "/product_services"}) {
            if (!mkdirs_or_fail(R + dir, error)) return false;
        }
    }
    return mkdirs_or_fail(l.run + "/pulse", error);""")
# The runtime log directory is bound into the guest as /run/user/1000.
# Remove old guest logs at the start of each boot, not the user's data.
replace(instance_cpp, '    unlink((layout_.logs + "/boot-logcat.log").c_str());',
        """    unlink((layout_.logs + "/boot-logcat.log").c_str());
    for (const char* name : {"guest-boot.log", "guest-boot.log.1", "guest-boot.log.2"})
        unlink((layout_.run + "/" + name).c_str());""")
replace(instance_cpp, 'write_file(layout_.logs + "/boot-logcat.log", r.output.substr(from));',
        'write_file(layout_.logs + "/boot-logcat.log", "exit=" + std::to_string(r.exit_code) + " timeout=" + std::to_string(r.timed_out) + " " + r.error + "\\n" + r.output.substr(from));')
# Both timeout and explicit stop capture the command result, not an empty file.
replace(instance_cpp, 'write_file(layout_.logs + "/boot-logcat.log", r.output.substr(from));',
        'write_file(layout_.logs + "/boot-logcat.log", "exit=" + std::to_string(r.exit_code) + " timeout=" + std::to_string(r.timed_out) + " " + r.error + "\\n" + r.output.substr(from));')
replace(manager, '                    "logs/boot-logcat.log",',
        '                    "logs/boot-logcat.log",\n                    "run/guest-boot.log.2",\n                    "run/guest-boot.log.1",\n                    "run/guest-boot.log",')
# Exercise the legacy EGL selection with a synthetic Mesa installation.
replace(native_test, '    make_image(vend, os.path.join(inst, "vendor.img"), 8)',
        """    if legacy_layout:
        os.makedirs(os.path.join(vend, "lib64/egl"), exist_ok=True)
        open(os.path.join(vend, "lib64/egl/libGLES_mesa.so"), "wb").write(elf(2))
    make_image(vend, os.path.join(inst, "vendor.img"), 8)""")
replace(native_test, '    h.call("stop", nameq)',
        """    qprop = read(os.path.join(rq, "vendor/waydroid.prop"))
    check("ro.hardware.egl=mesa" in qprop and "ro.hardware.vulkan=lvp" not in qprop,
          "Q selects available Mesa driver rather than absent ANGLE/lavapipe")
    check("service vine_bootlog" in read(os.path.join(rq, "system/product/etc/init/vine-rootless.rc")),
          "early guest boot log service")
    h.call("stop", nameq)""")

# Android Q's apexd performs real (here emulated) bind mounts of flattened
# APEX directories, first versioned then canonical. The convenience symlink
# used for newer images causes guest_target() to resolve the mount destination
# to /system/apex instead of /apex. Both Bionic namespace checks and Zygote's
# FD allowlist then reject the resulting canonical path. Keep the bootstrap
# runtime/tzdata links intact, but give apexd real mountpoints for its late
# packages. Never weaken the FD allowlist or linker namespace policy.
replace(prep, """            const std::string link = R + "/apex/" + n;
            if (lstat(link.c_str(), &st) != 0 && symlink(("/system/apex/" + n).c_str(), link.c_str()) != 0) {""",
        """            const std::string link = R + "/apex/" + n;
            if (android_q && (n == "com.android.conscrypt" ||
                              n == "com.android.media" ||
                              n == "com.android.media.swcodec" ||
                              n == "com.android.resolv")) {
                const std::string expected = "/system/apex/" + n;
                if (lstat(link.c_str(), &st) == 0 && S_ISLNK(st.st_mode)) {
                    char target[512];
                    const ssize_t len = readlink(link.c_str(), target, sizeof target);
                    if (len >= 0 && std::string(target, static_cast<size_t>(len)) == expected) {
                        if (unlink(link.c_str()) != 0) {
                            closedir(d);
                            return fail_errno(error, "replace stale APEX alias " + link);
                        }
                    }
                }
                if (lstat(link.c_str(), &st) != 0) {
                    if (mkdir(link.c_str(), 0755) != 0) {
                        closedir(d);
                        return fail_errno(error, "create APEX mountpoint " + link);
                    }
                }
                if (lstat(link.c_str(), &st) != 0 || !S_ISDIR(st.st_mode)) {
                    closedir(d);
                    return fail(error, "Unexpected legacy APEX mountpoint: " + link);
                }
                fprintf(stderr, "Android Q APEX mountpoint: /apex/%s\\n", n.c_str());
                continue;
            }
            if (lstat(link.c_str(), &st) != 0 && symlink(("/system/apex/" + n).c_str(), link.c_str()) != 0) {""")
# Q scans /product/apex even on products that ship no APEX modules there.
replace(prep, 'for (const char* dir : {"/dev/socket/pdx/system/vr/display", "/product_services"})',
        'for (const char* dir : {"/dev/socket/pdx/system/vr/display", "/product_services", "/system/product/apex"})')
# Q does not have the newer context_hub Android group.
replace(prep, '    if (android_q && own_audio_hal) {\n        generated_rc = with_service_option',
        """    if (android_q && own_audio_hal) {
        const size_t group = generated_rc.find(" wakelock context_hub\\n");
        if (group != std::string::npos)
            generated_rc.replace(group, strlen(" wakelock context_hub\\n"), " wakelock\\n");
        generated_rc = with_service_option""")
# Record failures from the guest itself. A definite repeated system_server
# abort is not a slow first boot. Do not shorten normal dexopt startup.
instance_header = "app/src/main/cpp/rootless/rootless_instance.h"
replace(instance_header, '    int64_t phase_since_ms_ = 0;',
        '    int64_t phase_since_ms_ = 0;\n    int64_t next_crash_check_ms_ = 0;')
replace(instance_cpp, '    booted_ = false;\n    unlink((layout_.logs + "/boot-logcat.log").c_str());',
        '    booted_ = false;\n    next_crash_check_ms_ = 0;\n    unlink((layout_.logs + "/boot-logcat.log").c_str());')
replace(instance_cpp, '        } else if (monotonic_ms() - phase_since_ms_ > (int64_t)cfg_.boot_timeout_s * 1000) {',
        """        } else if (monotonic_ms() - phase_since_ms_ > (int64_t)cfg_.boot_timeout_s * 1000) {""")
# Check just after the normal timeout handling, guarded against teardown.
replace(instance_cpp, """            fail("Android did not finish booting in " + std::to_string(cfg_.boot_timeout_s) + " s");
        }
    }
}""",
        """            fail("Android did not finish booting in " + std::to_string(cfg_.boot_timeout_s) + " s");
        } else if (monotonic_ms() - phase_since_ms_ > 60000 &&
                   monotonic_ms() >= next_crash_check_ms_) {
            next_crash_check_ms_ = monotonic_ms() + 10000;
            const auto props = read_file(layout_.rootfs + "/system/build.prop").value_or("") + "\\n";
            if (props.find("ro.build.version.sdk=29\\n") != std::string::npos ||
                props.find("ro.system.build.version.sdk=29\\n") != std::string::npos) {
                unsigned crashes = 0;
                for (const char* name : {"guest-boot.log.2", "guest-boot.log.1", "guest-boot.log"}) {
                    const auto log = tail_file(layout_.run + "/" + name, 20000, 262144);
                    for (const auto& line : split_lines(log)) {
                        if (line.find("Abort message:") != std::string::npos &&
                            line.find("(system_server) Not whitelisted") != std::string::npos)
                            ++crashes;
                    }
                }
                if (crashes >= 3)
                    return fail("Android 10 boot failed: repeated Zygote APEX path abort; see guest logs");
            }
        }
    }
}""")
# A previous installation can already contain the generated symlink.
# Test that migration, not merely a fresh rootfs.
replace(native_test, '    if legacy_layout:\n        os.rename(os.path.join(sysd, "system/etc/init/hw/init.zygote64_32.rc"),',
        """    if legacy_layout:
        os.makedirs(os.path.join(sysd, "system/apex/com.android.conscrypt"), exist_ok=True)
        os.symlink("/system/apex/com.android.conscrypt", os.path.join(sysd, "apex/com.android.conscrypt"))
        os.rename(os.path.join(sysd, "system/etc/init/hw/init.zygote64_32.rc"),""")
replace(native_test, '    qprop = read(os.path.join(rq, "vendor/waydroid.prop"))',
        """    qapex = os.path.join(rq, "apex/com.android.conscrypt")
    check(os.path.isdir(qapex) and not os.path.islink(qapex), "Q stale APEX symlink migrated to bind mountpoint")
    qprop = read(os.path.join(rq, "vendor/waydroid.prop"))""")

# Read bounded local logs without sending repeated engine RPCs.
replace(manager, "    // What this phone offers the engine, plus the state of the root helper",
        """    suspend fun readBootConsole(instanceId: String, source: BootLogSource): String =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            BootConsoleReader.read(File(provisioner.instanceDir(instanceId), "rootless"), source)
        }

    // What this phone offers the engine, plus the state of the root helper""")
display_vm = "app/src/main/java/com/hexadecinull/vineos/ui/viewmodel/VMDisplayViewModel.kt"
replace(display_vm, "import com.hexadecinull.vineos.domain.VineVMManager",
        "import com.hexadecinull.vineos.domain.VineVMManager\nimport com.hexadecinull.vineos.domain.BootLogSource")
replace(display_vm, "    fun stopInstance() {",
        """    suspend fun readBootConsole(id: String, source: BootLogSource): String =
        vmManager.readBootConsole(id, source)

    fun stopInstance() {""")
replace(display_screen, "import androidx.compose.material3.Text\n",
        "import androidx.compose.material3.Text\nimport androidx.compose.material3.TextButton\n")
replace(display_screen, "    var controlsVisible by remember { mutableStateOf(false) }",
        """    var consoleOverride by remember(instanceId) { mutableStateOf<Boolean?>(null) }
    val showConsole = consoleOverride ?: (vm.status == VMStatus.BOOTING || !vm.hasFrame || !vm.isActive)
    var controlsVisible by remember { mutableStateOf(false) }""")
replace(display_screen, "    BackHandler(enabled = vm.isActive) { vm.pressBack() }",
        """    BackHandler(enabled = vm.isActive && !showConsole) { vm.pressBack() }
    BackHandler(enabled = showConsole) {
        if (vm.hasFrame && vm.isActive) consoleOverride = false else onBack()
    }""")
replace(display_screen, "        StatusOverlay(\n            visible = !vm.hasFrame || !vm.isActive,",
        "        StatusOverlay(\n            visible = !showConsole && (!vm.hasFrame || !vm.isActive),")
replace(display_screen, """            onClose = onBack,
        )
    }
}""", """            onClose = onBack,
        )
        if (showConsole) {
            BootConsole(instanceId, vm,
                onHide = { consoleOverride = false },
                onLeave = onBack)
        } else if (controlsVisible || !vm.hasFrame || !vm.isActive) {
            TextButton(
                onClick = { consoleOverride = true },
                modifier = Modifier.align(Alignment.TopEnd)
                    .windowInsetsPadding(WindowInsets.displayCutout)
                    .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(8.dp)),
            ) { Text("Console", color = Color.White) }
        }
    }
}""")

# Android Q's HIDL transport may be separate from libhidlbase. Resolve the
# same ABI from both libraries, and expose exact failures in guest logcat.
hal_cpp = "app/src/main/cpp/rootless/hal_service.cpp"
replace(hal_cpp, "#include <cstddef>", "#include <android/log.h>\n#include <cstddef>")
replace("app/src/main/cpp/CMakeLists.txt",
        "target_link_libraries(vine_hal_service PRIVATE dl)",
        "target_link_libraries(vine_hal_service PRIVATE dl log)")
replace(hal_cpp, """    void* hidl = dlopen("libhidlbase.so", RTLD_NOW);
    auto reg = hidl ? reinterpret_cast<RegisterFn>(dlsym(hidl, kRegister)) : nullptr;
    auto configure = hidl ? reinterpret_cast<ConfigureFn>(dlsym(hidl, kConfigure)) : nullptr;
    auto join = hidl ? reinterpret_cast<JoinFn>(dlsym(hidl, kJoin)) : nullptr;
    if (!reg || !configure || !join) {
        fprintf(stderr, "vine_hal_service: libhidlbase: %s\\n", dlerror());
        return 1;
    }""",
        """    void* hidl = dlopen("libhidlbase.so", RTLD_NOW);
    if (!hidl) {
        const char* e = dlerror();
        __android_log_print(ANDROID_LOG_ERROR, "VineAudioHAL", "libhidlbase: %s", e ? e : "unknown");
    }
    void* transport = nullptr;
    auto resolve = [&](const char* symbol) -> void* {
        void* result = hidl ? dlsym(hidl, symbol) : nullptr;
        if (result) return result;
        if (!transport) transport = dlopen("libhidltransport.so", RTLD_NOW);
        if (transport) result = dlsym(transport, symbol);
        if (!result) {
            const char* e = dlerror();
            __android_log_print(ANDROID_LOG_ERROR, "VineAudioHAL", "Missing HIDL symbol %s: %s", symbol, e ? e : "unknown");
        }
        return result;
    };
    auto reg = reinterpret_cast<RegisterFn>(resolve(kRegister));
    auto configure = reinterpret_cast<ConfigureFn>(resolve(kConfigure));
    auto join = reinterpret_cast<JoinFn>(resolve(kJoin));
    if (!reg || !configure || !join) return 1;
    __android_log_print(ANDROID_LOG_INFO, "VineAudioHAL", "HIDL symbols resolved; legacy transport=%d", transport != nullptr);""")
replace(hal_cpp, """        if (reg(iface, iface, "default") == 0) {
            ++registered;
        } else {
            fprintf(stderr, "vine_hal_service: cannot register %s\\n", argv[i]);
        }""",
        """        __android_log_print(ANDROID_LOG_INFO, "VineAudioHAL", "Registering %s/default", argv[i]);
        const int status = reg(iface, iface, "default");
        if (status == 0) {
            ++registered;
            __android_log_print(ANDROID_LOG_INFO, "VineAudioHAL", "Registered %s/default", argv[i]);
        } else {
            __android_log_print(ANDROID_LOG_ERROR, "VineAudioHAL", "Registration failed %s/default status=%d", argv[i], status);
        }""")
# Recover the two actual audio declarations on older cached rootfs trees.
# The implementations were checked by q_audio before any declaration is
# restored. No host configuration or guest userdata is modified.
replace(prep, 'bool drop_vendor_hals(const std::string& R, const std::vector<std::string>& hals, std::string* error);',
        """bool drop_vendor_hals(const std::string& R, const std::vector<std::string>& hals, std::string* error);

bool restore_q_audio_manifest(const std::string& R, std::string* error) {
    const std::string base = R + "/vendor/etc/vintf";
    std::vector<std::string> files = {base + "/manifest.xml", R + "/vendor/manifest.xml"};
    if (DIR* d = opendir((base + "/manifest").c_str())) {
        while (dirent* e = readdir(d))
            if (e->d_name[0] != '.') files.push_back(base + "/manifest/" + e->d_name);
        closedir(d);
    }
    std::string all;
    std::string target;
    for (const auto& file : files) {
        const auto xml = read_file(file);
        if (!xml) continue;
        all += *xml;
        if (target.empty() && xml->find("</manifest>") != std::string::npos) target = file;
    }
    if (target.empty()) {
        fprintf(stderr, "Android Q audio: no vendor manifest found\\n");
        return true;
    }
    auto xml = read_file(target).value_or("");
    for (const auto& pair : {std::pair<const char*, const char*>{"android.hardware.audio", "IDevicesFactory"},
                             std::pair<const char*, const char*>{"android.hardware.audio.effect", "IEffectsFactory"}}) {
        const std::string name = pair.first;
        if (all.find("<name>" + name + "</name>") != std::string::npos) continue;
        const size_t at = xml.rfind("</manifest>");
        if (at == std::string::npos) return fail(error, "Invalid vendor audio manifest");
        const std::string entry = "    <hal format=\\"hidl\\">\\n"
            "        <name>" + name + "</name>\\n"
            "        <transport>hwbinder</transport>\\n"
            "        <version>4.0</version>\\n"
            "        <interface><name>" + pair.second + "</name><instance>default</instance></interface>\\n"
            "    </hal>\\n";
        xml.insert(at, entry);
        fprintf(stderr, "Android Q audio: restored %s@4.0 declaration\\n", pair.first);
    }
    return write_mode(target, xml, 0644, error);
}""")
replace(prep, '        if (!drop_32bit_services(R, own_audio_hal ? "android.hardware.audio.service" : "", error, q_audio && own_audio_hal)) return false;',
        """        if (!drop_32bit_services(R, own_audio_hal ? "android.hardware.audio.service" : "", error, q_audio && own_audio_hal)) return false;
        if (q_audio && own_audio_hal && !restore_q_audio_manifest(R, error)) return false;""")
# The legacy HAL's repeated failure must not cause endless audioserver
# restarts while the framework is already waiting for the interface.
replace(prep, '        const size_t group = generated_rc.find(" wakelock context_hub\\n");',
        """        const size_t restart = generated_rc.find("    onrestart restart audioserver\\n");
        if (restart != std::string::npos)
            generated_rc.erase(restart, strlen("    onrestart restart audioserver\\n"));
        const size_t group = generated_rc.find(" wakelock context_hub\\n");""")

# Android Q exports the lower-level HIDL API used by its generated
# interfaces, even on builds without the newer generic helper.
# See AOSP android10-release system/libhidl/transport/ServiceManagement.cpp.
# sp<IBase> is a single pointer, returned indirectly on AArch64 because
# its destructor is nontrivial. Retain at most the two audio objects
# for the lifetime of the dedicated service process.
replace(hal_cpp, "#include <android/log.h>", """#include <android/log.h>
#include <cstdarg>
#include <cstring>
#include <fcntl.h>
#include <sys/stat.h>
#include <unistd.h>""")
replace(hal_cpp, "using JoinFn = void (*)();", """using JoinFn = void (*)();
struct QServiceRef {
    void* ptr;
    ~QServiceRef() {} // retain guest-owned references until process exit
};
static_assert(sizeof(QServiceRef) == sizeof(void*));
using QGetFn = QServiceRef (*)(const std::string&, const std::string&, bool, bool);
using QRegisterFn = int (*)(const QServiceRef&, const std::string&);
const char* const kQGet =
    "_ZN7android8hardware7details21getRawServiceInternalERKNSt3__112basic_stringIcNS2_11char_traitsIcEENS2_9allocatorIcEEEESA_bb";
const char* const kQRegister =
    "_ZN7android8hardware7details25registerAsServiceInternalERKNS_2spINS_4hidl4base4V1_05IBaseEEERKNSt3__112basic_stringIcNSA_11char_traitsIcEENSA_9allocatorIcEEEE";

// Keep a bounded, separate log: rotating guest logcat may lose the
// actual HAL failure among thousands of repeating wait messages.
void qlog(int priority, const char* fmt, ...) {
    char line[768];
    va_list args;
    va_start(args, fmt);
    vsnprintf(line, sizeof(line), fmt, args);
    va_end(args);
    __android_log_print(priority, "VineAudioHAL", "%s", line);
    const int fd = open("/run/user/1000/audio-hal.log",
                        O_WRONLY | O_APPEND | O_CREAT | O_CLOEXEC | O_NOFOLLOW, 0600);
    if (fd >= 0) {
        struct stat st{};
        if (fstat(fd, &st) == 0 && S_ISREG(st.st_mode) && st.st_size < 131072) {
            dprintf(fd, "%s\\n", line);
        }
        close(fd);
    }
}""")
replace(hal_cpp, "    signal(SIGPIPE, SIG_IGN);", """    const bool q = strcmp(argv[1], "--android-q") == 0;
    const int first = q ? 2 : 1;
    if (argc <= first) return 2;
    if (q) qlog(ANDROID_LOG_INFO, "Android Q audio bridge 0.1.15 starting");
    signal(SIGPIPE, SIG_IGN);""")
replace(hal_cpp, '    if (!reg || !configure || !join) return 1;',
        """    QGetFn qget = nullptr;
    QRegisterFn qreg = nullptr;
    if (q) {
        qget = reinterpret_cast<QGetFn>(resolve(kQGet));
        qreg = reinterpret_cast<QRegisterFn>(resolve(kQRegister));
        qlog(ANDROID_LOG_INFO, "generic=%d Q get=%d Q register=%d configure=%d join=%d",
            reg != nullptr, qget != nullptr, qreg != nullptr, configure != nullptr, join != nullptr);
    }
    if (!configure || !join || (!reg && !(qget && qreg))) {
        if (q) qlog(ANDROID_LOG_ERROR, "Required HIDL API unavailable");
        return 1;
    }""")
replace(hal_cpp, "    for (int i = 1; i < argc; ++i) {", "    for (int i = first; i < argc; ++i) {")
replace(hal_cpp, '        const int status = reg(iface, iface, "default");',
        """        int status = -1;
        if (q && qget && qreg) {
            // Only the two fixed, locally supplied audio implementations.
            if (iface != "android.hardware.audio@4.0::IDevicesFactory" &&
                iface != "android.hardware.audio.effect@4.0::IEffectsFactory") return 2;
            qlog(ANDROID_LOG_INFO, "Loading Q passthrough %s", iface.c_str());
            const QServiceRef service = qget(iface, "default", false, true);
            if (service.ptr) status = qreg(service, "default");
            else qlog(ANDROID_LOG_ERROR, "No local implementation: %s", iface.c_str());
        } else if (reg) {
            status = reg(iface, iface, "default");
        }
        if (q) qlog(status == 0 ? ANDROID_LOG_INFO : ANDROID_LOG_ERROR,
                    "%s/default registration status=%d", iface.c_str(), status);""")
replace(hal_cpp, "    if (registered == 0) return 1;",
        """    if (q) qlog(ANDROID_LOG_INFO, "Registered %d of %d audio interfaces", registered, argc - first);
    if (registered == 0) return 1;""")
replace(prep, '    if (android_q && own_audio_hal) {\\n        const size_t restart'.replace("\\n", "\n"),
        """    if (android_q && own_audio_hal) {
        const std::string audio_exec = "/vendor/bin/hw/vine_hal_service ";
        const size_t audio_at = generated_rc.find(audio_exec);
        if (audio_at != std::string::npos)
            generated_rc.insert(audio_at + audio_exec.size(), "--android-q ");
        generated_rc = with_service_option(generated_rc, "vendor.audio-hal", "stdio_to_kmsg");
        const size_t restart""")
replace(instance_cpp, '    for (const char* name : {"guest-boot.log", "guest-boot.log.1", "guest-boot.log.2"})',
        '    for (const char* name : {"guest-boot.log", "guest-boot.log.1", "guest-boot.log.2", "audio-hal.log"})')
replace(manager, '                    "run/guest-boot.log.2",',
        '                    "run/audio-hal.log",\n                    "run/guest-boot.log.2",')


# Q reached Java BOOT_COMPLETED handlers, but its camera binder service
# is absent. Capture the binary ABI, init service state, and independent
# boot marker without pretending to provide a camera or touching host /acct.
replace(prep, '    if (!mkdirs_or_fail(product_init, error) || !write_mode(product_init + "/vine-rootless.rc", generated_rc, 0644, error)) return false;',
        """    if (android_q) {
        const auto camera = read_file_prefix(R + "/system/bin/cameraserver", 5);
        const char* abi = "missing or invalid ELF";
        if (camera && camera->size() == 5 && camera->compare(0, 4, "\\x7f" "ELF") == 0) {
            abi = (*camera)[4] == 1 ? "ELF32" : ((*camera)[4] == 2 ? "ELF64" : "unknown ELF class");
        }
        const bool camera_rc = is_regular_file(R + "/system/etc/init/cameraserver.rc");
        const std::string camera_diag = std::string("cameraserver ABI: ") + abi +
            "\\nstandard cameraserver.rc present after preparation: " + (camera_rc ? "yes" : "no") + "\\n";
        // Optional diagnostics must never prevent an otherwise viable boot.
        if (!write_file(l.run + "/camera-abi.log", camera_diag))
            fprintf(stderr, "Android Q camera ABI diagnostics unavailable\\n");
        fprintf(stderr, "%s", camera_diag.c_str());
        generated_rc += "\\nservice vine_cameralog /system/bin/logcat -b main -b system -b crash -v threadtime -f /run/user/1000/camera-boot.log -r 128 -n 1 CameraService:V CameraProviderManager:V cameraserver:V CameraBase:W AndroidRuntime:E linker:E DEBUG:E init:W *:S\\n"
                        "    class core\\n"
                        "    user root\\n"
                        "    group root log readproc\\n"
                        "    disabled\\n"
                        "    oneshot\\n"
                        "\\non property:init.svc.logd=running\\n"
                        "    start vine_cameralog\\n"
                        "\\non property:sys.boot_completed=1\\n"
                        "    write /run/user/1000/boot-status.log sys.boot_completed=1\\n"
                        "\\non property:init.svc.cameraserver=running\\n"
                        "    write /run/user/1000/camera-state.log running\\n"
                        "\\non property:init.svc.cameraserver=stopped\\n"
                        "    write /run/user/1000/camera-state.log stopped\\n"
                        "\\non property:init.svc.cameraserver=restarting\\n"
                        "    write /run/user/1000/camera-state.log restarting\\n";
    }
    if (!mkdirs_or_fail(product_init, error) || !write_mode(product_init + "/vine-rootless.rc", generated_rc, 0644, error)) return false;""")
replace(instance_cpp, '    for (const char* name : {"guest-boot.log", "guest-boot.log.1", "guest-boot.log.2", "audio-hal.log"})',
        '    for (const char* name : {"guest-boot.log", "guest-boot.log.1", "guest-boot.log.2", "audio-hal.log", "camera-abi.log", "camera-state.log", "camera-boot.log", "camera-boot.log.1", "boot-status.log"})')
replace(manager, '                    "run/audio-hal.log",',
        '                    "run/audio-hal.log",\n                    "run/camera-abi.log",\n                    "run/camera-state.log",\n                    "run/camera-boot.log",\n                    "run/camera-boot.log.1",\n                    "run/boot-status.log",')
replace(native_test, '    check("service vine_bootlog" in read(os.path.join(rq, "system/product/etc/init/vine-rootless.rc")),',
        """    qrc = read(os.path.join(rq, "system/product/etc/init/vine-rootless.rc"))
    check("service vine_cameralog" in qrc and
          "on property:sys.boot_completed=1\\n    write /run/user/1000/boot-status.log sys.boot_completed=1" in qrc,
          "Q camera diagnostics and actual boot property trigger")
    check("service vine_bootlog" in read(os.path.join(rq, "system/product/etc/init/vine-rootless.rc")),""")


# Q's cameraserver is ELF32 and removed on the forced ARM64 path.
# Report the actual capabilities via Android's SystemConfig, without
# inventing a binder service, removing apps, or changing host policy.
replace(prep, '        const bool camera_rc = is_regular_file(R + "/system/etc/init/cameraserver.rc");',
        """        const bool camera_rc = is_regular_file(R + "/system/etc/init/cameraserver.rc");
        const std::string no_camera = R + "/system/etc/permissions/vine-rootless-no-camera.xml";
        if (!camera_rc && is_elf32(R + "/system/bin/cameraserver")) {
            std::string xml = "<?xml version=\\"1.0\\" encoding=\\"utf-8\\"?>\\n<permissions>\\n";
            for (const char* feature : {"android.hardware.camera", "android.hardware.camera.any",
                "android.hardware.camera.front", "android.hardware.camera.external",
                "android.hardware.camera.autofocus", "android.hardware.camera.flash",
                "android.hardware.camera.level.full", "android.hardware.camera.capability.manual_sensor",
                "android.hardware.camera.capability.manual_post_processing",
                "android.hardware.camera.capability.raw", "android.hardware.camera.ar"}) {
                xml += std::string("    <unavailable-feature name=\\"") + feature + "\\" />\\n";
            }
            xml += "</permissions>\\n";
            if (!mkdirs(R + "/system/etc/permissions") || !write_mode(no_camera, xml, 0644, error)) {
                fprintf(stderr, "Android Q: unable to declare unavailable camera features\\n");
                if (error) error->clear();
            } else {
                fprintf(stderr, "Android Q: unavailable camera features declared (ELF32 server)\\n");
            }
        } else if (unlink(no_camera.c_str()) != 0 && errno != ENOENT) {
            fprintf(stderr, "Android Q: unable to remove previous camera feature override\\n");
        }""")
replace(native_test, '        with open(os.path.join(sysd, "system/bin/app_process32"), "wb") as f:',
        """        with open(os.path.join(sysd, "system/bin/cameraserver"), "wb") as f:
            f.write(elf(1))
        with open(os.path.join(sysd, "system/etc/init/cameraserver.rc"), "w") as f:
            f.write("service cameraserver /system/bin/cameraserver\\n    class main\\n")
        with open(os.path.join(sysd, "system/bin/app_process32"), "wb") as f:""")
replace(native_test, '    qrc = read(os.path.join(rq, "system/product/etc/init/vine-rootless.rc"))',
        """    camera_features = read(os.path.join(rq, "system/etc/permissions/vine-rootless-no-camera.xml"))
    check('<unavailable-feature name="android.hardware.camera.any" />' in camera_features,
          "Q absent camera is not advertised")
    check(not os.path.exists(os.path.join(rq, "system/etc/init/cameraserver.rc")),
          "Q ELF32 camera service not launched")
    qrc = read(os.path.join(rq, "system/product/etc/init/vine-rootless.rc"))""")


# The July 2022 Waydroid HWC defaults waydroid.active_apps to "none",
# closes all windows and returns without presenting a frame. Unlike
# newer HWC it does not open the full UI from background_start=false.
# Source: waydroid/android_hardware_waydroid@8a278c1 hwcomposer.cpp.
replace(prep, '        const auto camera = read_file_prefix(R + "/system/bin/cameraserver", 5);',
        """        generated_rc += "\\non boot\\n"
                        "    setprop persist.waydroid.multi_windows false\\n"
                        "    setprop waydroid.active_apps Waydroid\\n"
                        "\\non property:sys.boot_completed=1\\n"
                        "    setprop waydroid.active_apps Waydroid\\n";
        const auto camera = read_file_prefix(R + "/system/bin/cameraserver", 5);""")
replace(prep, '    if (android_q && !o.gpu) {',
        """    if (android_q) {
        guest_props += "waydroid.active_apps=Waydroid\\n"
                       "persist.waydroid.multi_windows=false\\n"
                       "waydroid.xdg_runtime_dir=/run/user/1000\\n"
                       "waydroid.wayland_display=wayland-0\\n";
    }
    if (android_q && !o.gpu) {""")
# Retain the first actual Wayland frame in the host engine logs.
wl_server = "app/src/main/cpp/display/wayland/wl_server.cpp"
replace(wl_server, '    void count_frame() { server_->frames_++; }',
        """    void count_frame() {
        if (server_->frames_++ == 0) server_->log("Wayland first frame received");
    }""")
# Distinguish a booted guest waiting for pixels from a boot in progress.
replace(display_screen, '                    else -> "Starting ${name.ifBlank { "instance" }}…"',
        '''                    status == VMStatus.RUNNING -> "Android started — waiting for guest display"
                    else -> "Starting ${name.ifBlank { "instance" }}…"''')
replace(native_test, '    qrc = read(os.path.join(rq, "system/product/etc/init/vine-rootless.rc"))',
        """    qrc = read(os.path.join(rq, "system/product/etc/init/vine-rootless.rc"))
    check("setprop waydroid.active_apps Waydroid" in qrc,
          "Q legacy HWC full-screen activation")
    check("waydroid.active_apps=Waydroid" in qprop,
          "Q full-screen activation also set in vendor properties")""")


# Q's mixed init.waydroid.rc overrides multiple vendor services. The
# all-ELF32-file filter cannot drop it, because its HWC is 64-bit.
# Remove only the two confirmed incompatible service stanzas, leaving
# the working composer and all triggers intact. Source: Waydroid Q
# vendor/waydroid/rootdir/etc/init.waydroid.rc.
replace(prep, '        generated_rc = with_service_option(generated_rc, "vendor.audio-hal", "stdio_to_kmsg");',
        '        // Android Q init does not support stdio_to_kmsg; dedicated audio log is retained.')
replace(prep, '        const auto camera = read_file_prefix(R + "/system/bin/cameraserver", 5);',
        """        const std::string legacy_rc = R + "/system/etc/init/init.waydroid.rc";
        if (const auto original = read_file(legacy_rc)) {
            std::string edited = *original;
            auto remove_service = [&edited](const std::string& name, const std::string& binary) {
                const std::string header = "service " + name + " " + binary;
                size_t start = edited.compare(0, header.size(), header) == 0 ? 0 : edited.find("\\n" + header);
                if (start == std::string::npos) return;
                if (start) ++start;
                size_t end = edited.find('\\n', start);
                if (end == std::string::npos) { edited.erase(start); return; }
                ++end;
                while (end < edited.size()) {
                    if (edited[end] != ' ' && edited[end] != '\\t' && edited[end] != '\\n' && edited[end] != '#') break;
                    const size_t nl = edited.find('\\n', end);
                    end = nl == std::string::npos ? edited.size() : nl + 1;
                }
                edited.erase(start, end - start);
            };
            if (own_audio_hal && is_elf32(R + "/vendor/bin/hw/android.hardware.audio@2.0-service"))
                remove_service("vendor.audio-hal-2-0", "/vendor/bin/hw/android.hardware.audio@2.0-service");
            if (is_elf32(R + "/vendor/bin/hw/android.hardware.camera.provider@2.4-service"))
                remove_service("vendor.camera-provider-2-4", "/vendor/bin/hw/android.hardware.camera.provider@2.4-service");
            if (edited != *original) {
                if (write_mode(legacy_rc, edited, 0644, error))
                    fprintf(stderr, "Android Q: removed incompatible legacy HAL stanzas; HWC retained\\n");
                else {
                    fprintf(stderr, "Android Q: legacy HAL cleanup unavailable\\n");
                    if (error) error->clear();
                }
            }
        }
        const auto camera = read_file_prefix(R + "/system/bin/cameraserver", 5);""")
# Exercise a mixed rc rather than deleting the working composer file.
replace(native_test, '        with open(os.path.join(sysd, "system/bin/cameraserver"), "wb") as f:',
        """        with open(os.path.join(sysd, "system/etc/init/init.waydroid.rc"), "w") as f:
            f.write("on boot\\n    setprop test.example 1\\n\\n"
                    "service vendor.audio-hal-2-0 /vendor/bin/hw/android.hardware.audio@2.0-service\\n    class hal\\n\\n"
                    "service vendor.hwcomposer-2-1 /vendor/bin/hw/android.hardware.graphics.composer@2.1-service\\n    class hal\\n\\n"
                    "service vendor.camera-provider-2-4 /vendor/bin/hw/android.hardware.camera.provider@2.4-service\\n    class hal\\n\\n"
                    "on property:sys.boot_completed=1\\n    setprop test.example 2\\n")
        with open(os.path.join(sysd, "system/bin/cameraserver"), "wb") as f:""")
replace(native_test, '        os.makedirs(os.path.join(vend, "lib64/egl"), exist_ok=True)',
        """        os.makedirs(os.path.join(vend, "bin/hw"), exist_ok=True)
        for binary in ("android.hardware.audio@2.0-service", "android.hardware.camera.provider@2.4-service"):
            with open(os.path.join(vend, "bin/hw", binary), "wb") as f:
                f.write(elf(1))
        os.makedirs(os.path.join(vend, "lib64/egl"), exist_ok=True)""")
replace(native_test, '    check("setprop waydroid.active_apps Waydroid" in qrc,',
        """    mixed_rc = read(os.path.join(rq, "system/etc/init/init.waydroid.rc"))
    check("service vendor.hwcomposer-2-1" in mixed_rc and
          "on property:sys.boot_completed=1" in mixed_rc and
          "service vendor.camera-provider-2-4" not in mixed_rc,
          "Q mixed rc preserves working HWC and triggers, removes incompatible camera provider")
    check("stdio_to_kmsg" not in qrc, "Q compatible init syntax")
    check("setprop waydroid.active_apps Waydroid" in qrc,""")


# Deletion must not walk a guest filesystem on the Compose main thread,
# follow guest symlinks, or navigate away before the result is known.
replace(manager, "import kotlinx.coroutines.launch\n", "import kotlinx.coroutines.launch\nimport kotlinx.coroutines.async\n")
replace(manager, "        if (isActive(instance.id)) return@withLock",
        "        if (instanceRepo.getById(instance.id) == null || isActive(instance.id)) return@withLock")
replace(manager, """    // Stops the guest, then removes its files. Files made by the root helper need the helper to delete them.
    suspend fun deleteInstanceFiles(instance: VMInstance) {
        halt(instance.id, force = true)
        val dir = File(instance.storagePath)
        if (dir.exists()) dir.deleteRecursively()
        if (dir.exists() && connectFor(instance.id) == null) helperFor(instance.id).request("rmtree", dir.path, timeoutMs = 120_000)
        shortcutStore.forgetInstance(instance.id)
        statusFlows.remove(instance.id)
        errorFlows.remove(instance.id)
    }""",
        """    // Owned by the manager's IO scope, not the screen's lifecycle.
    // The native helper checks active guests and unlinks symlinks without
    // descending into them. Never use File.deleteRecursively on a guest rootfs.
    suspend fun deleteInstance(instance: VMInstance): Unit = scope.async<Unit> {
        startLocks.getOrPut(instance.id) { Mutex() }.withLock {
            if (instanceRepo.getById(instance.id) == null) return@withLock
            val base = provisioner.instancesDir.canonicalFile
            val dir = File(instance.storagePath).absoluteFile
            val expected = File(base, instance.id)
            if (expected.parentFile != base || dir.canonicalFile != expected ||
                java.nio.file.Files.isSymbolicLink(dir.toPath())) {
                throw IOException("Refusing to delete an unexpected instance path")
            }
            pendingLaunch.remove(instance.id)
            val engine = helperFor(instance.id)
            val up = engine.connect()
            if (up is HelperState.Failed) throw IOException(up.reason)
            val stopped = engine.request("kill", instance.id, timeoutMs = 30_000)
            if (!stopped.ok) throw IOException(stopped.payload.ifBlank { "Could not stop the instance" })
            setStatus(instance.id, VMStatus.STOPPED)
            val marker = deletionMarker(instance.id)
            if (!marker.parentFile.isDirectory && !marker.parentFile.mkdirs())
                throw IOException("Could not record pending deletion")
            marker.writeText("deletion pending")
            val removed = engine.request("rmtree", dir.path, timeoutMs = 180_000)
            if (!removed.ok || java.nio.file.Files.exists(dir.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                throw IOException(removed.payload.ifBlank { "Instance storage could not be fully removed. Retry deletion." })
            }
            runCatching { shortcutStore.forgetInstance(instance.id) }
            instanceRepo.delete(instance)
            marker.delete()
            statusFlows.remove(instance.id)
            errorFlows.remove(instance.id)
            Unit
        }
    }.await()""")

home_vm = "app/src/main/java/com/hexadecinull/vineos/ui/viewmodel/HomeViewModel.kt"
detail_vm = "app/src/main/java/com/hexadecinull/vineos/ui/viewmodel/InstanceDetailViewModel.kt"
replace(home_vm, "    private val errorFlow = MutableStateFlow<String?>(null)",
        """    private val errorFlow = MutableStateFlow<String?>(null)
    private val deletingFlow = MutableStateFlow<String?>(null)
    val deleting: StateFlow<String?> = deletingFlow""")
replace(home_vm, """    fun deleteInstance(instance: VMInstance) {
        viewModelScope.launch {
            if (instance.status != VMStatus.STOPPED) {
                vmManager.killInstance(instance.id)
            }
            vmManager.deleteInstanceFiles(instance)
            instanceRepo.delete(instance)
        }
    }""",
        """    fun deleteInstance(instance: VMInstance) {
        if (deletingFlow.value != null) return
        deletingFlow.value = instance.name
        errorFlow.value = null
        viewModelScope.launch {
            try {
                vmManager.deleteInstance(instance)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                errorFlow.value = e.message ?: "Instance deletion failed"
            } finally {
                deletingFlow.value = null
            }
        }
    }""")
replace(detail_vm, '    private val diagnosticsFlow = MutableStateFlow("")',
        """    private val diagnosticsFlow = MutableStateFlow("")
    data class DeleteState(val busy: Boolean = false, val done: Boolean = false, val error: String? = null)
    private val deletionFlow = MutableStateFlow(DeleteState())
    val deletion: StateFlow<DeleteState> = deletionFlow.asStateFlow()
    fun clearDeleteError() { deletionFlow.update { it.copy(error = null) } }""")
replace(detail_vm, """    fun delete(instance: VMInstance) {
        viewModelScope.launch {
            if (instance.status != VMStatus.STOPPED) vmManager.killInstance(instance.id)
            vmManager.deleteInstanceFiles(instance)
            instanceRepo.delete(instance)
        }
    }""",
        """    fun delete(instance: VMInstance) {
        if (deletionFlow.value.busy || deletionFlow.value.done) return
        deletionFlow.value = DeleteState(busy = true)
        viewModelScope.launch {
            try {
                vmManager.deleteInstance(instance)
                deletionFlow.value = DeleteState(done = true)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                deletionFlow.value = DeleteState(error = e.message ?: "Instance deletion failed")
            }
        }
    }""")
replace(detail, "    val snapshots by vm.snapshots.collectAsStateWithLifecycle()",
        """    val snapshots by vm.snapshots.collectAsStateWithLifecycle()
    val deletion by vm.deletion.collectAsStateWithLifecycle()
    androidx.activity.compose.BackHandler(enabled = deletion.busy) {}
    LaunchedEffect(deletion.done) { if (deletion.done) onDeleted() }""")
replace(detail, "                    onDeleted()\n", "")
replace(detail, "    val dialogInstance = uiState.instance",
        """    if (deletion.busy) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Deleting instance…") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text("Stopping the guest and removing its files. Large ROMs may take a while.")
            } },
            confirmButton = {},
        )
    }
    deletion.error?.let { message ->
        AlertDialog(
            onDismissRequest = vm::clearDeleteError,
            title = { Text("Deletion failed") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = vm::clearDeleteError) { Text("OK") } },
        )
    }
    val dialogInstance = uiState.instance""")

replace(main_activity, "                HomeScreen(\n                    instances = uiState.instances,",
        """                val deleting by vm.deleting.collectAsStateWithLifecycle()
                var deleteTarget by androidx.compose.runtime.remember {
                    mutableStateOf<com.hexadecinull.vineos.data.models.VMInstance?>(null)
                }
                androidx.activity.compose.BackHandler(enabled = deleting != null) {}
                deleteTarget?.let { target ->
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = { deleteTarget = null },
                        title = { Text("Delete ${target.name}?") },
                        text = { Text("This permanently removes the selected instance and its storage.") },
                        confirmButton = {
                            androidx.compose.material3.TextButton(onClick = {
                                deleteTarget = null
                                vm.deleteInstance(target)
                            }) { Text("Delete") }
                        },
                        dismissButton = {
                            androidx.compose.material3.TextButton(onClick = { deleteTarget = null }) { Text("Cancel") }
                        },
                    )
                }
                deleting?.let { name ->
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = {},
                        title = { Text("Deleting $name…") },
                        text = { androidx.compose.material3.LinearProgressIndicator() },
                        confirmButton = {},
                    )
                }
                uiState.error?.let { message ->
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = vm::clearError,
                        title = { Text("Deletion failed") },
                        text = { Text(message) },
                        confirmButton = { androidx.compose.material3.TextButton(onClick = vm::clearError) { Text("OK") } },
                    )
                }
                HomeScreen(
                    instances = uiState.instances,""")
replace(main_activity, "                    onDeleteInstance = vm::deleteInstance,",
        "                    onDeleteInstance = { deleteTarget = it },")

# The view models delegate exactly one operation; the manager owns stop,
# safe native removal and the DB transaction. A failed operation is surfaced.
home_test = "app/src/test/java/com/hexadecinull/vineos/domain/HomeViewModelTest.kt"
detail_test = "app/src/test/java/com/hexadecinull/vineos/ui/viewmodel/InstanceDetailViewModelTest.kt"
replace(home_test, '        coVerify { instanceRepo.delete(instance) }',
        '        coVerify { vmManager.deleteInstance(instance) }\n        coVerify(exactly = 0) { instanceRepo.delete(instance) }')
replace(home_test, '        coVerify { vmManager.killInstance("del-run-id") }\n        coVerify { instanceRepo.delete(instance) }',
        '        coVerify(exactly = 0) { vmManager.killInstance(any()) }\n        coVerify { vmManager.deleteInstance(instance) }')
replace(detail_test, '        coVerify { instanceRepo.delete(instance) }',
        '        coVerify { vmManager.deleteInstance(instance) }\n        assertThat(viewModel.deletion.value.done).isTrue()')
replace(detail_test, '        coVerify { vmManager.killInstance("del-running-id") }\n        coVerify { instanceRepo.delete(instance) }',
        '        coVerify(exactly = 0) { vmManager.killInstance(any()) }\n        coVerify { vmManager.deleteInstance(instance) }')
replace(detail_test, '    @Test\n    fun \x60refreshDiagnostics surfaces vmManager diagnostics text\x60()',
        """    @Test
    fun \x60deletion failure remains visible and does not navigate away\x60() = runTest(testDispatcher) {
        val instance = buildInstance("del-fail")
        coEvery { vmManager.deleteInstance(instance) } throws java.io.IOException("storage busy")
        viewModel.delete(instance)
        assertThat(viewModel.deletion.value.error).isEqualTo("storage busy")
        assertThat(viewModel.deletion.value.done).isFalse()
        assertThat(viewModel.deletion.value.busy).isFalse()
    }

    @Test
    fun \x60refreshDiagnostics surfaces vmManager diagnostics text\x60()""")

# Rootless deletion only: repair app-owned directory modes and retain precise errors.
replace("app/src/main/cpp/helper/rootless_server.cpp", "#include <cstdlib>\n", "#include <cstdlib>\n#include <cerrno>\n#include <cstring>\n#include <dirent.h>\n#include <fcntl.h>\n")
replace("app/src/main/cpp/helper/rootless_server.cpp", "void RootlessServer::cmd_rmtree(const std::string& id, const std::vector<std::string>& args) {", "// Only used for confirmed, stopped rootless instances. Guest modes can\n// include 000 or read-only directories even though all are app-owned.\n// Traverse by directory descriptors, never through a guest symlink.\nstatic bool delete_guest_entry(int parent, const std::string& name, dev_t device,\n                               const std::string& relative, std::string& error) {\n    auto fail = [&](const char* operation, int code) {\n        if (error.empty()) error = relative + \": \" + operation + \": \" + strerror(code);\n        return false;\n    };\n    struct stat st{};\n    if (fstatat(parent, name.c_str(), &st, AT_SYMLINK_NOFOLLOW) != 0)\n        return errno == ENOENT ? true : fail(\"stat\", errno);\n    if (!S_ISDIR(st.st_mode)) {\n        if (unlinkat(parent, name.c_str(), 0) == 0 || errno == ENOENT) return true;\n        return fail(\"unlink\", errno);\n    }\n    if (st.st_dev != device) return fail(\"refusing to cross a filesystem\", EXDEV);\n    int pin = openat(parent, name.c_str(), O_PATH | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC);\n    if (pin < 0) return fail(\"open directory\", errno);\n    struct stat pinned{};\n    if (fstat(pin, &pinned) != 0 || pinned.st_dev != device ||\n        pinned.st_ino != st.st_ino) {\n        close(pin);\n        return fail(\"directory changed\", EBUSY);\n    }\n    if ((pinned.st_mode & S_IRWXU) != S_IRWXU && pinned.st_uid == geteuid()) {\n        // chmod the pinned directory, not the original path, so a symlink\n        // substitution cannot cause permissions to change elsewhere.\n        const std::string fdpath = \"/proc/self/fd/\" + std::to_string(pin);\n        if (chmod(fdpath.c_str(), (pinned.st_mode & 0777) | S_IRWXU) != 0) {\n            const int code = errno;\n            close(pin);\n            return fail(\"restore owner directory permissions\", code);\n        }\n    }\n    int fd = openat(pin, \".\", O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC);\n    if (fd < 0) {\n        const int code = errno;\n        close(pin);\n        return fail(\"read directory\", code);\n    }\n    DIR* stream = fdopendir(fd);\n    if (!stream) {\n        const int code = errno;\n        close(fd);\n        close(pin);\n        return fail(\"fdopendir\", code);\n    }\n    bool ok = true;\n    for (;;) {\n        errno = 0;\n        dirent* item = readdir(stream);\n        if (!item) {\n            if (errno) ok = fail(\"readdir\", errno);\n            break;\n        }\n        const std::string child = item->d_name;\n        if (child == \".\" || child == \"..\") continue;\n        if (!delete_guest_entry(dirfd(stream), child, device, relative + \"/\" + child, error))\n            ok = false;\n    }\n    closedir(stream);\n    // Verify that the entry still denotes the directory we traversed.\n    struct stat final_st{};\n    if (ok && (fstatat(parent, name.c_str(), &final_st, AT_SYMLINK_NOFOLLOW) != 0 ||\n               final_st.st_ino != pinned.st_ino || final_st.st_dev != pinned.st_dev))\n        ok = fail(\"directory changed\", EBUSY);\n    if (ok && unlinkat(parent, name.c_str(), AT_REMOVEDIR) != 0 && errno != ENOENT)\n        ok = fail(\"rmdir\", errno);\n    close(pin);\n    return ok;\n}\n\nvoid RootlessServer::cmd_rmtree(const std::string& id, const std::vector<std::string>& args) {")
replace("app/src/main/cpp/helper/rootless_server.cpp", "    if (args.empty() || !path_allowed(args[0])) return reply(id, false, \"path is outside the instances directory\");\n    for (auto it = instances_.begin(); it != instances_.end();) {", "    if (args.empty() || !path_allowed(args[0])) return reply(id, false, \"path is outside the instances directory\");\n    std::string base = options_.base_dir;\n    while (base.size() > 1 && base.back() == '/') base.pop_back();\n    const std::string prefix = base + \"/\";\n    if (args[0].compare(0, prefix.size(), prefix) != 0 ||\n        !valid_name(args[0].substr(prefix.size()), 64))\n        return reply(id, false, \"only a direct instance directory may be deleted\");\n    const std::string name = args[0].substr(prefix.size());\n    for (auto it = instances_.begin(); it != instances_.end();) {")
replace("app/src/main/cpp/helper/rootless_server.cpp", "    struct stat st{};\n    if (lstat(args[0].c_str(), &st) == 0 && S_ISLNK(st.st_mode)) return reply(id, false, \"refusing to delete a symlink\");\n    const bool ok = remove_recursive(args[0]);\n    reply(id, ok, ok ? \"\" : \"could not delete everything\");", "    const int base_fd = open(base.c_str(), O_RDONLY | O_DIRECTORY | O_CLOEXEC);\n    if (base_fd < 0) return reply(id, false, std::string(\"open instances directory: \") + strerror(errno));\n    struct stat root{}, target{};\n    if (fstat(base_fd, &root) != 0) {\n        const std::string error = strerror(errno);\n        close(base_fd);\n        return reply(id, false, \"stat instances directory: \" + error);\n    }\n    if (fstatat(base_fd, name.c_str(), &target, AT_SYMLINK_NOFOLLOW) != 0) {\n        const int code = errno;\n        close(base_fd);\n        return reply(id, code == ENOENT, code == ENOENT ? \"\" : strerror(code));\n    }\n    if (!S_ISDIR(target.st_mode)) {\n        close(base_fd);\n        return reply(id, false, \"refusing to delete a non-directory instance\");\n    }\n    std::string error;\n    const bool ok = delete_guest_entry(base_fd, name, root.st_dev, name, error);\n    close(base_fd);\n    reply(id, ok, ok ? \"\" : error);")
replace("app/src/main/cpp/tests/native/test_rootless.py", "    print(\"[quit]\")", "    print(\"[safe deletion]\")\n    delete_name = \"delete-test\"\n    delete_path = os.path.join(base, delete_name)\n    locked = os.path.join(delete_path, \"rootfs\", \"locked\")\n    os.makedirs(locked)\n    with open(os.path.join(locked, \"payload\"), \"w\") as f:\n        f.write(\"delete me\")\n    outside = os.path.join(top, \"keep-outside\")\n    os.makedirs(outside)\n    with open(os.path.join(outside, \"keep\"), \"w\") as f:\n        f.write(\"keep\")\n    os.symlink(outside, os.path.join(locked, \"external-link\"))\n    os.chmod(locked, 0)\n    os.chmod(os.path.join(delete_path, \"rootfs\"), 0o500)\n    ok, msg = h.call(\"rmtree\", delete_path)\n    check(ok and not os.path.lexists(delete_path), \"locked directories removed: \" + msg)\n    check(read(os.path.join(outside, \"keep\")) == \"keep\", \"outside symlink target preserved\")\n    check(os.path.isdir(inst), \"other instance preserved\")\n    ok, msg = h.call(\"rmtree\", os.path.join(base, \"..\"))\n    check(not ok, \"parent directory deletion refused\")\n    ok, msg = h.call(\"rmtree\", delete_path)\n    check(ok, \"repeated deletion is harmless: \" + msg)\n\n    print(\"[quit]\")")

# Expose the actual supported engine on the creation screen; no fake backends.
replace("app/src/main/java/com/hexadecinull/vineos/ui/screens/CreateInstanceScreen.kt", "            OutlinedTextField(\n                value = name,", "            VirtualizationEngineSection()\n\n            OutlinedTextField(\n                value = name,")
replace("app/src/main/java/com/hexadecinull/vineos/ui/screens/CreateInstanceScreen.kt", "@Composable\nprivate fun SliderSetting(", "// Only list the existing integrated engine as selectable. These porting\n// candidates are not installed runtimes and must not create invalid instances.\n@Composable\nprivate fun VirtualizationEngineSection() {\n    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {\n        Text(\"Virtualization engine\", style = MaterialTheme.typography.titleMedium)\n        OutlinedCard(modifier = Modifier.fillMaxWidth()) {\n            Column(Modifier.padding(12.dp)) {\n                Row(verticalAlignment = Alignment.CenterVertically) {\n                    RadioButton(selected = true, onClick = null)\n                    Spacer(Modifier.width(10.dp))\n                    Column(Modifier.weight(1f)) {\n                        Text(\"Waydroid / Wayondroid\", fontWeight = FontWeight.Bold)\n                        Text(\"Default · Integrated · Rootless\",\n                            style = MaterialTheme.typography.bodySmall)\n                    }\n                }\n                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))\n                Text(\"Alternative engines — not integrated\",\n                    style = MaterialTheme.typography.labelLarge)\n                for ((name, reason) in listOf(\n                    \"Twoyi\" to \"Native loader port required\",\n                    \"ReDroid\" to \"Rootless runtime port required\",\n                    \"Anbox\" to \"Rootless runtime port required\",\n                )) {\n                    Row(verticalAlignment = Alignment.CenterVertically) {\n                        RadioButton(selected = false, onClick = null, enabled = false)\n                        Spacer(Modifier.width(10.dp))\n                        Column(Modifier.weight(1f)) {\n                            Text(name, color = MaterialTheme.colorScheme.onSurfaceVariant)\n                            Text(reason, style = MaterialTheme.typography.bodySmall,\n                                color = MaterialTheme.colorScheme.onSurfaceVariant)\n                        }\n                    }\n                }\n                Text(\"Only Waydroid can create an instance in this build. No external apps are required or launched.\",\n                    style = MaterialTheme.typography.bodySmall)\n            }\n        }\n    }\n}\n\n@Composable\nprivate fun SliderSetting(")

# A partially deleted instance is never bootable. Keep recovery non-destructive.
replace("app/src/main/java/com/hexadecinull/vineos/domain/VineVMManager.kt", "    fun startInstance(instance: VMInstance) {", "    private fun deletionMarker(id: String): File =\n        File(File(context.filesDir, \"pending-instance-deletions\"), id)\n\n    fun startInstance(instance: VMInstance) {")
replace("app/src/main/java/com/hexadecinull/vineos/domain/VineVMManager.kt", "        if (instanceRepo.getById(instance.id) == null || isActive(instance.id)) return@withLock\n        errorFlows[instance.id]?.value = null", "        if (instanceRepo.getById(instance.id) == null || isActive(instance.id)) return@withLock\n        if (deletionMarker(instance.id).exists()) {\n            return@withLock fail(instance.id, \"Instance deletion is incomplete. Retry Delete instance or create a new instance from the original ROM.\")\n        }\n        val system = File(instance.storagePath, \"system.img\")\n        if (!system.isFile || system.length() == 0L) {\n            return@withLock fail(instance.id, \"Instance system.img is missing or empty. Open instance details and choose Create new from ROM. Remaining files have been left untouched.\")\n        }\n        errorFlows[instance.id]?.value = null")
replace("app/src/main/java/com/hexadecinull/vineos/ui/screens/InstanceDetailScreen.kt", "    onDeleted: () -> Unit,\n    modifier: Modifier = Modifier,", "    onDeleted: () -> Unit,\n    onRecreateFromRom: (String) -> Unit = {},\n    modifier: Modifier = Modifier,")
replace("app/src/main/java/com/hexadecinull/vineos/ui/screens/InstanceDetailScreen.kt", "            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {\n                if (instance.status == VMStatus.STOPPED || instance.status == VMStatus.ERROR) {", "            val pendingDeletion = java.io.File(\n                java.io.File(LocalContext.current.filesDir, \"pending-instance-deletions\"), instance.id\n            ).exists()\n            val systemFile = java.io.File(instance.storagePath, \"system.img\")\n            val missingSystem = !systemFile.isFile || systemFile.length() == 0L\n            val damaged = pendingDeletion || missingSystem\n            if (damaged) {\n                OutlinedCard(modifier = Modifier.fillMaxWidth()) {\n                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {\n                        Text(\"Instance needs recovery\", color = MaterialTheme.colorScheme.error,\n                            style = MaterialTheme.typography.titleMedium)\n                        Text(if (pendingDeletion) \"Deletion was incomplete.\" else \"The system.img file is missing or empty.\")\n                        Text(\"Create a separate instance from the original ROM. Remaining files of this instance will not be overwritten. Apps and settings are not automatically recovered.\")\n                        Button(onClick = { onRecreateFromRom(instance.romId) },\n                            enabled = !deletion.busy) { Text(\"Create new from ROM\") }\n                    }\n                }\n            }\n\n            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {\n                if (instance.status == VMStatus.STOPPED || instance.status == VMStatus.ERROR) {")
replace("app/src/main/java/com/hexadecinull/vineos/ui/screens/InstanceDetailScreen.kt", "                            onLaunch(instance.id)\n                        },\n                        modifier = Modifier.weight(1f),", "                            onLaunch(instance.id)\n                        },\n                        enabled = !damaged && !deletion.busy,\n                        modifier = Modifier.weight(1f),")
replace("app/src/main/java/com/hexadecinull/vineos/ui/screens/InstanceDetailScreen.kt", "                    enabled = instance.status == VMStatus.STOPPED,\n                    colors = ButtonDefaults.outlinedButtonColors", "                    enabled = (instance.status == VMStatus.STOPPED || instance.status == VMStatus.ERROR) && !deletion.busy,\n                    colors = ButtonDefaults.outlinedButtonColors")
replace("app/src/main/java/com/hexadecinull/vineos/MainActivity.kt", "                    onDeleted = { navController.popBackStack() },\n                    modifier = Modifier.fillMaxSize(),", "                    onDeleted = { navController.popBackStack() },\n                    onRecreateFromRom = { navController.navigate(Screen.ROMDetail.createRoute(it)) },\n                    modifier = Modifier.fillMaxSize(),")
