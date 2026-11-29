#!/usr/bin/env python3
"""Package a prebuilt complete rootfs; this does not build or boot Android."""
import argparse
import json
import zipfile
from pathlib import Path

def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--rootfs", type=Path, required=True)
    p.add_argument("--output", type=Path, required=True)
    p.add_argument("--android-version", required=True)
    p.add_argument("--api", type=int, required=True)
    p.add_argument("--abi", choices=["arm64-v8a", "armeabi-v7a", "x86_64", "x86"], default="arm64-v8a")
    args = p.parse_args()
    if args.output.suffix != ".vrom" or args.output.exists():
        p.error("Output must be a new .vrom file")
    with args.rootfs.open("rb") as src:
        header = src.read(1082)
    if not (header[:4] == b"hsqs" or header[1080:1082] == b"\x53\xef"):
        p.error("Expected a raw ext4 or squashfs root filesystem (not an Android sparse system partition)")
    metadata = {
        "displayName": f"Android {args.android_version} ({args.abi})",
        "androidVersion": args.android_version,
        "apiLevel": args.api,
        "supportedAbis": [args.abi],
        "has32BitSupport": args.abi in ("armeabi-v7a", "x86"),
        "description": "Externally prepared complete root filesystem; boot compatibility requires validation",
    }
    with zipfile.ZipFile(args.output, "x", compression=zipfile.ZIP_STORED, allowZip64=True) as z:
        z.writestr("manifest.json", json.dumps(metadata))
        z.write(args.rootfs, "rootfs.img")
    print(args.output)

if __name__ == "__main__":
    main()
