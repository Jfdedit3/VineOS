"""Pack one pinned official Waydroid system/vendor pair into a VROM."""
import argparse
import hashlib
import json
import os
import re
import time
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
name = spec.get("displayName", name)
desc = spec.get("description", desc)
filename = f"waydroid-{spec['key']}-{spec['system']['id'][:12]}.vrom"
display_name = name

def write_entry(digest, size):
    entry = {"id": "rootless-" + spec["key"] + "-" + spec["system"]["id"][:12],
             "displayName": display_name, "androidVersion": spec["version"],
             "apiLevel": spec["api"], "description": desc,
             "downloadUrl": "https://github.com/Jfdedit3/VineOS/releases/download/rootless-roms/" + filename,
             "sha256": digest, "sizeBytes": size,
             "supportedAbis": ["arm64-v8a"], "has32BitSupport": False,
             "releaseDate": spec["date"][:4] + "-" + spec["date"][4:6] + "-" + spec["date"][6:]}
    (out / "entry.json").write_text(json.dumps(entry, indent=2))
    print("Catalog entry", filename, size, digest)

# Previous successful jobs verified the official OTA archives before publishing.
# Reuse only the exact pinned asset with a GitHub-provided SHA-256 and size.
if os.environ.get("GH_TOKEN"):
    release = json.loads(subprocess.check_output(
        ["gh", "api", "repos/Jfdedit3/VineOS/releases/tags/rootless-roms"], text=True))
    for asset in release["assets"]:
        digest = asset.get("digest") or ""
        if (asset["name"] == filename and asset.get("state") == "uploaded"
                and re.fullmatch(r"sha256:[0-9a-f]{64}", digest)
                and 0 < asset["size"] < 2 * 1024**3):
            write_entry(digest.split(":")[1], asset["size"])
            print("Reusing verified published asset")
            raise SystemExit(0)

def fetch_archive(record, archive, direct):
    for attempt in range(1, 7):
        if archive.exists() and archive.stat().st_size == record["size"]:
            if sha(archive) == record["id"]:
                return
            archive.unlink()
        if archive.exists() and archive.stat().st_size > record["size"]:
            archive.unlink()
        offset = archive.stat().st_size if archive.exists() else 0
        print(f"Download attempt {attempt}/6; resume at {offset} bytes", flush=True)
        result = subprocess.run(
            ["curl", "--fail", "--location", "--connect-timeout", "25",
             "--max-time", "300", "--speed-time", "40", "--speed-limit", "1024",
             "--proto", "=https", "--proto-redir", "=https",
             "--continue-at", "-", "-o", str(archive), direct], check=False)
        if archive.exists() and archive.stat().st_size == record["size"]:
            if sha(archive) == record["id"]:
                return
            archive.unlink()
        elif result.returncode in (33, 36, 22) and offset:
            # Mirror rejected a range request; restart instead of appending wrong data.
            archive.unlink(missing_ok=True)
        if attempt < 6:
            time.sleep(min(2 ** attempt, 20))
    raise RuntimeError("Unable to download complete verified archive: " + record["filename"])

with tempfile.TemporaryDirectory() as tmp:
    work = Path(tmp)
    images = {}
    for kind in ("system", "vendor"):
        record = spec[kind]
        archive = work / (kind + ".zip")
        # Use the same verified official Waydroid archive as the OTA entry.
        url = record["url"]
        project = spec.get("sourceProject", "waydroid")
        if project not in ("waydroid", "waydroid-atv"):
            raise ValueError("Unknown source project")
        prefix = f"https://sourceforge.net/projects/{project}/files/"
        if not url.startswith(prefix + "images/"):
            raise ValueError("Unexpected OTA source")
        direct = url.replace(prefix, f"https://downloads.sourceforge.net/project/{project}/", 1).removesuffix("/download")
        fetch_archive(record, archive, direct)
        name = kind + ".img"
        with zipfile.ZipFile(archive) as z:
            entries = [e for e in z.infolist() if Path(e.filename).name == name and not e.is_dir()]
            if len(entries) != 1:
                raise ValueError("Unexpected image payload")
            path = work / name
            with z.open(entries[0]) as src, path.open("wb") as dst:
                shutil.copyfileobj(src, dst, 1024 * 1024)
        if spec.get("sourceProject") == "waydroid-atv":
            with path.open("rb") as image:
                image.seek(1080)
                if image.read(2) != b"\x53\xef":
                    raise ValueError("Community image is not raw ext4: " + name)
        images[name] = path
        archive.unlink()
    hashes = {name: sha(path) for name, path in images.items()}
    manifest = {"kind": "waydroid", "displayName": display_name, "androidVersion": spec["version"],
                "apiLevel": spec["api"], "description": desc, "supportedAbis": ["arm64-v8a"], "sha256": hashes}
    vrom = out / filename
    with zipfile.ZipFile(vrom, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=3, allowZip64=True) as z:
        z.writestr("manifest.json", json.dumps(manifest))
        for name, path in images.items():
            z.write(path, name)
    if vrom.stat().st_size >= 2 * 1024**3:
        raise ValueError("ROM too large for GitHub release")
    write_entry(sha(vrom), vrom.stat().st_size)
