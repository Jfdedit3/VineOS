"""Publish verified, already uploaded ROMs without waiting for missing variants."""
import json
from pathlib import Path
import re
import subprocess
import tempfile

base = Path(__file__).parent
specs = json.loads((base / "sources.json").read_text())["roms"]
with tempfile.TemporaryDirectory() as tmp:
    subprocess.run(["gh", "release", "download", "rootless-roms", "--pattern", "manifest.json", "--dir", tmp], check=True)
    old = json.loads((Path(tmp) / "manifest.json").read_text())
    release = json.loads(subprocess.check_output(
        ["gh", "api", "repos/Jfdedit3/VineOS/releases/tags/rootless-roms"], text=True))
    assets = {a["name"]: a for a in release["assets"] if a.get("state") == "uploaded"}
    entries = list(old["roms"])
    known_ids = {r["id"] for r in entries}
    for spec in specs:
        filename = f"waydroid-{spec['key']}-{spec['system']['id'][:12]}.vrom"
        asset = assets.get(filename)
        if not asset or not re.fullmatch(r"sha256:[0-9a-f]{64}", asset.get("digest") or ""):
            print("Not yet available:", spec["key"])
            continue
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
        rom_id = "rootless-" + spec["key"] + "-" + spec["system"]["id"][:12]
        if rom_id in known_ids:
            continue
        if not 0 < asset["size"] < 2 * 1024**3:
            continue
        name = spec.get("displayName", name)
        desc = spec.get("description", desc)
        entries.append({
            "id": rom_id,
            "displayName": name, "androidVersion": spec["version"], "apiLevel": spec["api"],
            "description": desc, "downloadUrl": asset["browser_download_url"],
            "sha256": asset["digest"].split(":")[1], "sizeBytes": asset["size"],
            "supportedAbis": ["arm64-v8a"], "has32BitSupport": False,
            "releaseDate": spec["date"][:4] + "-" + spec["date"][4:6] + "-" + spec["date"][6:]
        })
    # Never shrink the catalog or overwrite a complete one.
    if len(entries) <= len(old["roms"]):
        print("Catalog already contains at least as many ROMs; no update needed")
    else:
        dest = Path(tmp) / "manifest.json"
        dest.write_text(json.dumps({"version": 1, "roms": entries}, indent=2) + "\n")
        subprocess.run(["gh", "release", "upload", "rootless-roms", str(dest), "--clobber"], check=True)
        print(f"Published {len(entries)} available ROMs")
