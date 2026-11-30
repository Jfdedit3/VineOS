# Permanent APK signing and data migration

CI runners previously generated unrelated Android debug keystores. Android cannot
update an installed package with a different signer, even if the version code
increases. All installable debug APK workflows now require the same private key
stored in the repository secret VINEOS_DEBUG_KEYSTORE. Never commit that key
or replace it casually. Keep a secure backup of it.

## One-time setup (Termux or a shell with Java, GitHub CLI and base64)

```sh
umask 077
mkdir -p "$HOME/.vineos-signing"
KEY="$HOME/.vineos-signing/debug.keystore"
if [ ! -f "$KEY" ]; then
  keytool -genkeypair -storetype JKS -keystore "$KEY" -storepass android -keypass android -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=VineOS Debug"
fi
gh auth login
base64 -w0 "$KEY" | gh secret set VINEOS_DEBUG_KEYSTORE --repo Jfdedit3/VineOS
```

Run CI manually after the secret is installed. Never generate another key just
to fix an update. Local debug builds should also use this key if distributed.

## Migrate once from the old signing key

Old APKs cannot be converted into an in-place update without their original
private key. Before uninstalling, stop every VM. Export the downloaded LineageOS
ZIP to Downloads using the ROM detail screen. The updated ROM importer accepts
an exact catalog ZIP verified against its SHA-256 and size. Refresh the catalog
first. This avoids downloading the ROM again, but does not restore guest data.

For full instance and ROM data, use ADB and the existing debuggable package.
See scripts/backup-vineos.sh and scripts/restore-vineos.sh. Verify the backup
before uninstalling. After installing the new APK, restore before opening it.
Do not use these scripts for an unrelated package or untrusted archive.
