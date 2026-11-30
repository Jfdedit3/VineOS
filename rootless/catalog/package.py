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

def verified(record, archive):
    return archive.is_file() and archive.stat().st_size == record["size"] and sha(archive) == record["id"]

cache = BASE / ".rom-cache" / spec["key"]
cache.mkdir(parents=True, exist_ok=True)

def fetch_archive(kind):
    record = spec[kind]
    archive = cache / (kind + ".zip")
    if verified(record, archive):
        print(f"{kind}: reusing SHA-256 verified cache", flush=True)
        return archive
    archive.unlink(missing_ok=True)
    part = cache / (kind + ".part")
    control = cache / (kind + ".part.aria2")
    project = spec.get("sourceProject", "waydroid")
    if project not in ("waydroid", "waydroid-atv"):
        raise ValueError("Unknown source project")
    prefix = f"https://sourceforge.net/projects/{project}/files/"
    url = record["url"]
    if not url.startswith(prefix + "images/") or not url.endswith("/download"):
        raise ValueError("Unexpected OTA source")
    relative = url[len(prefix):-len("/download")]
    direct = f"https://downloads.sourceforge.net/project/{project}/{relative}"
    mirrors = [f"https://{host}.dl.sourceforge.net/project/{project}/{relative}"
               for host in ("netix", "pilotfiber", "phoenixnap", "master")]
    for attempt, seconds in enumerate((480, 360), 1):
        print(f"{kind}: parallel mirror download {attempt}/2", flush=True)
        try:
            subprocess.run(
                ["aria2c", "--no-conf", "--check-certificate=true",
                 "--continue=true", "--allow-overwrite=true",
                 "--auto-file-renaming=false", "--file-allocation=none",
                 "--max-connection-per-server=4", "--split=8",
                 "--min-split-size=8M", "--connect-timeout=15",
                 "--timeout=30", "--lowest-speed-limit=16K",
                 "--max-tries=3", "--retry-wait=2",
                 "--summary-interval=20", "--download-result=hide",
                 "--checksum=sha-256=" + record["id"],
                 "--dir=" + str(cache), "--out=" + part.name,
                 *([direct] + mirrors if attempt == 1 else mirrors[::-1] + [direct])],
                check=False, timeout=seconds)
        except subprocess.TimeoutExpired:
            print(f"{kind}: mirror attempt timed out", flush=True)
        if verified(record, part):
            part.replace(archive)
            control.unlink(missing_ok=True)
            print(f"{kind}: archive verified ({record['size']} bytes)", flush=True)
            return archive
        # A partial aria2 file can be sparse; only resume with its own control
        # file. Never pass it to curl or cache it as a complete archive.
        if not control.exists():
            part.unlink(missing_ok=True)
    part.unlink(missing_ok=True)
    control.unlink(missing_ok=True)
    raise RuntimeError("Unable to download complete verified archive: " + record["filename"])

from concurrent.futures import ThreadPoolExecutor
with ThreadPoolExecutor(max_workers=2) as pool:
    downloads = {kind: pool.submit(fetch_archive, kind) for kind in ("system", "vendor")}
    archives = {kind: future.result() for kind, future in downloads.items()}

with tempfile.TemporaryDirectory() as tmp:
    work = Path(tmp)
    images = {}
    for kind in ("system", "vendor"):
        archive = archives[kind]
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
