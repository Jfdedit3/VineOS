"""Keep the original ROM entry byte-for-byte in meaning, add up to five verified variants."""
import json
from pathlib import Path

old = json.loads(Path("rootless/catalog/previous/manifest.json").read_text())
original = next(r for r in old["roms"] if r["id"] == "waydroid13-f086c879c44e")
entries = [json.loads(p.read_text()) for p in sorted(Path("rootless/catalog/entries").rglob("entry.json"))]
if len(entries) != 5 or len({e["id"] for e in entries}) != 5:
    raise SystemExit("Expected five distinct verified ROM entries; existing manifest left unchanged")
out = {"version": 1, "roms": [original] + entries}
Path("rootless/catalog/manifest.json").write_text(json.dumps(out, indent=2) + "\n")
