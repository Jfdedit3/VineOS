# VineOS ROM catalog

The app fetches this directory's manifest.json from the Jfdedit3/VineOS main branch.
It is deliberately empty until a compatible bootable image exists. Do not publish
a standard Android system.img or a placeholder archive as a working VineOS ROM.

To publish a compatible complete rootfs.img in a VROM:
1. Validate the guest backend and an isolated first boot on a real device.
2. Use the pack_vrom.py script to package the verified filesystem and metadata.
3. Upload the VROM to a GitHub release (assets must fit GitHub limits).
4. Run scripts/generate_manifest.py on the published archives with the actual
   GitHub release download base URL, and commit the resulting roms/manifest.json.

The current privileged container backend does not support rootless Android boot.
