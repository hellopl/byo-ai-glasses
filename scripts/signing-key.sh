#!/usr/bin/env bash
# A permanent APK signing key for builds in your own fork: without it every update means
# uninstalling the old app first. Needs keytool (JDK) and gh (sign in: gh auth login).
# Run from the fork's folder: ./scripts/signing-key.sh
set -euo pipefail
command -v keytool >/dev/null || { echo "No keytool: install JDK 17"; exit 1; }
command -v gh >/dev/null || { echo "No gh: https://cli.github.com"; exit 1; }
out="${1:-$HOME/byo-ai-glasses-signing.p12}"
[ ! -e "$out" ] || { echo "$out already exists, not overwriting it"; exit 1; }
export SIGNING_PASS
SIGNING_PASS=$(LC_ALL=C tr -dc 'A-Za-z0-9' </dev/urandom | head -c 32 || true)
keytool -genkeypair -storetype PKCS12 -keystore "$out" -storepass:env SIGNING_PASS \
  -alias tupovision -keyalg RSA -keysize 3072 -validity 10000 -dname "CN=BYO AI Glasses"
chmod 600 "$out"
base64 < "$out" | tr -d '\n' | gh secret set SIGNING_KEYSTORE_B64
printf '%s' "$SIGNING_PASS" | gh secret set SIGNING_KEYSTORE_PASSWORD
printf '%s\n' "$SIGNING_PASS" > "$out.password"; chmod 600 "$out.password"
echo "Done. Keep the key $out and the password $out.password somewhere safe, never in git."
