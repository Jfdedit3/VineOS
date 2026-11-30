#!/usr/bin/env bash
set -euo pipefail
umask 077
if [[ -z "${VINEOS_DEBUG_KEYSTORE:-}" ]]; then
  echo "::error::Missing VINEOS_DEBUG_KEYSTORE. Configure the permanent signing key before building installable APKs."
  exit 1
fi
mkdir -p "$HOME/.android"
tmp="$(mktemp "$HOME/.android/vineos-key.XXXXXX")"
trap 'rm -f "$tmp"' EXIT
printf '%s' "$VINEOS_DEBUG_KEYSTORE" | base64 -d > "$tmp"
keytool -list -keystore "$tmp" -storepass android -alias androiddebugkey >/dev/null
mv "$tmp" "$HOME/.android/debug.keystore"
chmod 600 "$HOME/.android/debug.keystore"
echo "Permanent debug signing key restored."
