#!/usr/bin/env bash
# Puts the APK of a GitHub Actions run on this server; the app then offers it as an update.
#   ./scripts/deploy-apk.sh [run-id]      without an id: the last successful run of the Android APK workflow
set -euo pipefail
cd "$(dirname "$0")/.."
id=${1:-$(gh run list -w android.yml -s success -L1 --json databaseId -q '.[0].databaseId')}
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
gh run download "$id" -n byo-ai-glasses-apk -D "$tmp"
offset=$(gh variable get VERSION_OFFSET 2>/dev/null || echo 0)
version=0.1.$(($(gh run view "$id" --json number -q .number) + offset))
mkdir -p build
info=build/byo-ai-glasses.json
old=$(sed -nE 's/.*"version": *"([^"]+)".*/\1/p' "$info" 2>/dev/null || true)
[ -n "$old" ] && [ "$old" != "$version" ] && [ -f build/byo-ai-glasses.apk ] && cp -n build/byo-ai-glasses.apk "build/byo-ai-glasses-$old.apk"
# The APK first, the version after it: the app must never be offered a version that is not there yet.
mv "$tmp/app-debug.apk" build/byo-ai-glasses.apk
echo "{\"version\":\"$version\"}" > "$info.new" && mv "$info.new" "$info"
echo "✓ $version is on the server (${old:-nothing} before)"
