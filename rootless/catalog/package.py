"""Pack one pinned official Waydroid system/vendor pair into a VROM."""
import argparse
import hashlib
import json
from pathlib import Path
import shutil
import subprocess
import tempfile
import zipfile

BASE = Path(__file__).parent
config = json.loads((BASE / "sources.json").read_text())
parser = argparse.ArgumentParser()
parser.add_argument("key")
args = parser.parse_args()
spec = next(s for s in config["roms"] if s["key"] == args.key)
out = BASE / "output" / spec["key"]
out.mkdir(parents=True, exist_ok=True)

def sha(path):
    with path.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()

with tempfile.TemporaryDirectory() as tmp:
    work = Path(tmp)
    images = {}
    for kind in ("system", "vendor"):
        record = spec[kind]
        archive = work / (kind + ".zip")
        # Use the same verified official Waydroid archive as the OTA entry.
        url = record["url"]
        if not url.startswith("https://sourceforge.net/projects/waydroid/files/images/"):
            raise ValueError("Unexpected OTA source")
        direct = url.replace("https://sourceforge.net/projects/waydroid/files/", "https://downloads.sourceforge.net/project/waydroid/").removesuffix("/download")
        subprocess.run(["curl", "--fail", "--location", "--retry", "4", "--connect-timeout", "30",
                        "--proto", "=https", "--proto-redir", "=https", "-o", str(archive), direct], check=True)
        if archive.stat().st_size != record["size"] or sha(archive) != record["id"]:
            raise ValueError("Official archive checksum/size mismatch: " + kind)
        name = kind + ".img"
        with zipfile.ZipFile(archive) as z:
            entries = [e for e in z.infolist() if Path(e.filename).name == name and not e.is_dir()]
            if len(entries) != 1:
                raise ValueError("Unexpected image payload")
            path = work / name
            with z.open(entries[0]) as src, path.open("wb") as dst:
                shutil.copyfileobj(src, dst, 1024 * 1024)
        images[name] = path
        archive.unlink()
    flavor = "Google apps" if spec["flavor"] == "GAPPS" else "Vanilla"
    name = f"Android {spec['version']} - {flavor}"
    if "archive" in spec["key"]:
        name += " (2026-04 archive)"
    if spec["experimental"]:
        name += " [Experimental]"
    desc = "Official Waydroid image; ARM64."
    if spec["version"] == "11":
        desc += " Legacy mixed-ABI Android 11: rootless boot unvalidated; 32-bit apps not supported."
    elif spec["experimental"]:
        desc += " Archived release; rootless boot unvalidated."
    else:
        desc += " Upstream rootless GAPPS profile; boot on this device not validated."
    hashes = {name: sha(path) for name, path in images.items()}
    manifest = {"kind": "waydroid", "displayName": name, "androidVersion": spec["version"],
                "apiLevel": spec["api"], "description": desc, "supportedAbis": ["arm64-v8a"], "sha256": hashes}
    filename = f"waydroid-{spec['key']}-{spec['system']['id'][:12]}.vrom"
    vrom = out / filename
    with zipfile.ZipFile(vrom, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=3, allowZip64=True) as z:
        z.writestr("manifest.json", json.dumps(manifest))
        for name, path in images.items():
            z.write(path, name)
    if vrom.stat().st_size >= 2 * 1024**3:
        raise ValueError("ROM too large for GitHub release")
    entry = {"id": "rootless-" + spec["key"] + "-" + spec["system"]["id"][:12],
             "displayName": manifest["displayName"], "androidVersion": spec["version"],
             "apiLevel": spec["api"], "description": desc,
             "downloadUrl": "https://github.com/Jfdedit3/VineOS/releases/download/rootless-roms/" + filename,
             "sha256": sha(vrom), "sizeBytes": vrom.stat().st_size,
             "supportedAbis": ["arm64-v8a"], "has32BitSupport": False,
             "releaseDate": spec["date"][:4] + "-" + spec["date"][4:6] + "-" + spec["date"][6:]}
    (out / "entry.json").write_text(json.dumps(entry, indent=2))
    print("Packed", filename, vrom.stat().st_size, entry["sha256"])
