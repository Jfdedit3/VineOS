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
replace("app/build.gradle.kts", 'versionName = "0.1.0-alpha"', 'versionName = "0.1.0-rootless"')
replace("app/build.gradle.kts", 'abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")', 'abiFilters += listOf("arm64-v8a")')
replace("app/src/main/res/values/strings.xml", '<string name="app_name">Wayondroid</string>', '<string name="app_name">VineOS Rootless</string>')
replace("app/src/main/java/com/hexadecinull/vineos/data/repository/ROMRepository.kt", "https://vineos.hexadecinull.dpdns.org/roms/manifest.json", "https://github.com/Jfdedit3/VineOS/releases/download/rootless-roms/manifest.json")
