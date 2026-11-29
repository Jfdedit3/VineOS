#!/usr/bin/env python3
"""Rootless external QEMU experiment for the pinned LineageOS ARM64 VM."""
import argparse
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import sys
import zipfile

URL = "https://github.com/jqssun/android-lineage-qemu/releases/download/v2026.11.29/UTM-VM-lineage-24.0-20261129-jqssun-virtio_arm64only.zip"
SHA256 = "a3f70a6fb2b354fe15a18daeaaeae55617d0436c5e4a1e40b710adf51fcc2480"
SIZE = 1122574226
FILES = ("vda.qcow2", "vdb.qcow2", "efi_vars.fd")


def digest(path):
    h = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def verified(path):
    return path.is_file() and path.stat().st_size == SIZE and digest(path) == SHA256


def prepare(args, directory):
    if all((directory / name).is_file() for name in FILES):
        return
    archive = args.archive or directory / "lineage-arm64.zip"
    if not args.archive and (not archive.exists() or archive.stat().st_size < SIZE):
        subprocess.run(["curl", "--fail", "--location", "--retry", "3", "--continue-at", "-",
                        "--output", str(archive), URL], check=True)
    if not verified(archive):
        raise SystemExit("Archive size/SHA-256 mismatch. Delete the corrupt archive and retry.")
    with zipfile.ZipFile(archive) as z:
        entries = {}
        for name in FILES:
            matches = [i for i in z.infolist()
                       if i.filename.endswith("/Data/" + name) and not i.is_dir()]
            if len(matches) != 1:
                raise SystemExit("Missing or ambiguous archive entry: " + name)
            entries[name] = matches[0]
        needed = sum(i.file_size for i in entries.values())
        if shutil.disk_usage(directory).free < needed:
            raise SystemExit("Insufficient storage to extract the VM disks")
        for name, info in entries.items():
            dest = directory / name
            if dest.exists():
                raise SystemExit("Partial extraction: use a new --directory (existing disks were not overwritten)")
            part = directory / (name + ".part")
            with z.open(info) as src, part.open("wb") as out:
                shutil.copyfileobj(src, out, 1024 * 1024)
            if part.stat().st_size != info.file_size:
                raise SystemExit("Incomplete disk: " + name)
            part.rename(dest)


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--archive", type=Path, help="Existing verified UTM ZIP exported from VineOS")
    p.add_argument("--directory", type=Path, default=Path.home() / "vineos-lineage24")
    p.add_argument("--ram", type=int, default=2048)
    p.add_argument("--cores", type=int, default=2)
    p.add_argument("--display", choices=["vnc", "sdl"], default="vnc")
    p.add_argument("--prepare-only", action="store_true")
    args = p.parse_args()
    if not 1024 <= args.ram <= 4096 or not 1 <= args.cores <= 8:
        p.error("RAM must be 1024–4096 MiB and cores 1–8")
    directory = args.directory.expanduser().resolve()
    directory.mkdir(parents=True, exist_ok=True)
    prepare(args, directory)
    if args.prepare_only:
        print("Verified archive and extracted VM disks:", directory)
        return
    qemu = shutil.which("qemu-system-aarch64")
    if not qemu:
        raise SystemExit("Install qemu-system-aarch64-headless or the Termux X11 QEMU package")
    prefix = Path(os.environ.get("PREFIX", "/usr"))
    firmware = prefix / "share/qemu/edk2-aarch64-code.fd"
    if not firmware.exists():
        firmware = Path("/usr/share/AAVMF/AAVMF_CODE.fd")
    if not firmware.is_file():
        raise SystemExit("ARM64 UEFI firmware is missing")
    os.chdir(directory)
    efi_path = directory / "efi_vars.fd"
    with efi_path.open("rb") as efi:
        header = efi.read(32)
    if header[:4] == b"QFI\xfb":
        efi_format = "qcow2"
        virtual_size = int.from_bytes(header[24:32], "big")
    else:
        efi_format = "raw"
        virtual_size = efi_path.stat().st_size
    if virtual_size != 64 * 1024 * 1024:
        raise SystemExit(f"Invalid EFI {efi_format} virtual size: {virtual_size}")
    command = [qemu, "-machine", "virt", "-cpu", "max,pauth-impdef=on",
               "-accel", "tcg,thread=multi", "-m", str(args.ram), "-smp", str(args.cores),
               "-drive", f"if=pflash,unit=0,file={firmware},format=raw,readonly=on",
               "-drive", f"if=pflash,unit=1,file=efi_vars.fd,format={efi_format}",
               "-device", "virtio-blk-pci,drive=vda,bootindex=0",
               "-drive", "file=vda.qcow2,if=none,id=vda,format=qcow2",
               "-device", "virtio-blk-pci,drive=vdb,bootindex=1",
               "-drive", "file=vdb.qcow2,if=none,id=vdb,format=qcow2",
               "-device", "virtio-gpu-pci", "-device", "qemu-xhci,id=usb-bus",
               "-device", "usb-tablet,bus=usb-bus.0", "-device", "usb-kbd,bus=usb-bus.0",
               "-device", "usb-mouse,bus=usb-bus.0", "-device", "virtio-serial",
               "-device", "virtio-rng-pci", "-device", "virtio-net-pci,netdev=net0",
               "-netdev", "user,id=net0", "-monitor", "none",
               "-serial", "file:serial.log"]
    if args.display == "sdl":
        command += ["-display", "sdl,gl=off"]
    else:
        command += ["-display", "none", "-vnc", "127.0.0.1:3"]
        print("VNC: 127.0.0.1:5903 (local only; no authentication, avoid sensitive data)", flush=True)
    print("Starting software-emulated ARM64 guest. Serial log:", directory / "serial.log", flush=True)
    subprocess.run(command, check=True)


if __name__ == "__main__":
    main()
