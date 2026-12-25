#!/usr/bin/env bash
# Checks that an APK is signed with the release key: not a debug key, and the same key as the latest
# published release. Phones refuse an update signed with any other key.
#   scripts/check-cert.sh APK [TAG]     TAG is the release being made, left out of the comparison
set -euo pipefail
apk=$1 tag=${2:-}
sdk=${ANDROID_HOME:-$(sed -n 's/^sdk.dir=//p' "$(dirname "$0")/../local.properties" 2>/dev/null || true)}
apksigner=$(ls -d "$sdk"/build-tools/*/apksigner | sort -V | tail -1)
certs() { "$apksigner" verify --print-certs "$1"; }
sha() { sed -n 's/.*certificate SHA-256 digest: //p' <<<"$1" | head -1; }

out=$(certs "$apk")
new=$(sha "$out")
[ -n "$new" ] || { echo "error: could not read the certificate of $apk" >&2; exit 1; }
if [[ "$out" == *"CN=Android Debug"* ]]; then
  echo "error: $apk is signed with a debug key" >&2
  exit 1
fi
prev=$(gh release list --exclude-drafts --limit 20 --json tagName --jq '.[].tagName' | { grep -vx "$tag" || true; } | head -1)
if [ -n "$prev" ]; then
  dir=$(mktemp -d)
  trap 'rm -rf "$dir"' EXIT
  gh release download "$prev" --pattern '*.apk' --dir "$dir"
  old=$(sha "$(certs "$(ls "$dir"/*.apk | head -1)")")
  [ "$new" = "$old" ] || { echo "error: signed with $new, but $prev was signed with $old" >&2; exit 1; }
fi
echo "signing certificate SHA-256 $new${prev:+ (same as $prev)}"
