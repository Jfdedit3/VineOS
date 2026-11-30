"""Create a Wayondroid VROM from official OTA records, never an arbitrary device ROM."""
import hashlib
import json
from pathlib import Path
import shutil
import tempfile
import urllib.request
import zipfile

OUT = Path("rootless/output")
OUT.mkdir(parents=True, exist_ok=True)
BASE = "https://ota.waydro.id"
FEEDS = {
    "system.img": BASE + "/system/lineage/waydroid_arm64_only/VANILLA.json",
    "vendor.img": BASE + "/vendor/waydroid_arm64_only/MAINLINE.json",
}
def sha256(path):
    with path.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()

with tempfile.TemporaryDirectory() as tmp:
    work = Path(tmp)
    records = {}
    images = {}
    for name, feed in FEEDS.items():
        with urllib.request.urlopen(feed, timeout=60) as response:
            records[name] = entry = json.load(response)["response"][0]
        expected = entry["id"]
        if len(expected) != 64 or any(c not in "0123456789abcdefABCDEF" for c in expected):
            raise ValueError("OTA record lacks a SHA-256")
        if not entry["url"].startswith("https://"):
            raise ValueError("Non-HTTPS OTA source")
        archive = work / (name + ".zip")
        with urllib.request.urlopen(entry["url"], timeout=180) as response, archive.open("wb") as target:
            shutil.copyfileobj(response, target, 1024 * 1024)
        if sha256(archive).lower() != expected.lower():
            raise ValueError("Official OTA SHA-256 mismatch: " + name)
        with zipfile.ZipFile(archive) as z:
            matches = [i for i in z.infolist() if Path(i.filename).name == name and not i.is_dir()]
            if len(matches) != 1:
                raise ValueError("Unexpected OTA image contents")
            images[name] = work / name
            with z.open(matches[0]) as source, images[name].open("wb") as target:
                shutil.copyfileobj(source, target, 1024 * 1024)
        archive.unlink()
    image_hashes = {name: sha256(path) for name, path in images.items()}
    manifest = {
        "kind": "waydroid",
        "displayName": "Android 13 - LineageOS 20 (ARM64)",
        "androidVersion": "13",
        "apiLevel": 33,
        "description": "Waydroid VANILLA and MAINLINE, rootless container. No Google apps.",
        "supportedAbis": ["arm64-v8a"],
        "sha256": image_hashes,
    }
    version = hashlib.sha256(json.dumps(image_hashes, sort_keys=True).encode()).hexdigest()[:12]
    filename = f"waydroid-android13-{version}.vrom"
    vrom = OUT / filename
    with zipfile.ZipFile(vrom, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=3, allowZip64=True) as z:
        z.writestr("manifest.json", json.dumps(manifest))
        for name, path in images.items():
            z.write(path, name)
    if vrom.stat().st_size >= 2 * 1024**3:
        raise ValueError("ROM exceeds GitHub release asset size limit")
    catalog = {"version": 1, "roms": [{
        "id": f"waydroid13-{version}",
        "displayName": manifest["displayName"],
        "androidVersion": "13",
        "apiLevel": 33,
        "description": manifest["description"],
        "downloadUrl": "https://github.com/Jfdedit3/VineOS/releases/download/rootless-roms/" + filename,
        "sha256": sha256(vrom),
        "sizeBytes": vrom.stat().st_size,
        "supportedAbis": ["arm64-v8a"],
        "has32BitSupport": False,
        "releaseDate": "",
    }]}
    (OUT / "manifest.json").write_text(json.dumps(catalog, indent=2))
    (OUT / "source.json").write_text(json.dumps({
        "engine": "https://github.com/yoro1836/wayondroid/tree/99f64b19a62500f03ee3b82175fe06ebcf54299c",
        "engineLicense": "GPL-3.0",
        "guestSources": ["https://github.com/waydroid", "https://github.com/LineageOS"],
        "ota": records,
    }, indent=2))
