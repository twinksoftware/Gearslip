#!/usr/bin/env bash
# Fails if the offline flavor's APK asks for INTERNET or the installer permissions.
# Usage: scripts/check-offline.sh path/to/Gearslip-offline-release.apk   (needs aapt2 on PATH)
set -euo pipefail
apk="${1:?usage: check-offline.sh <offline apk>}"
perms="$(aapt2 dump permissions "$apk")"
bad=0
for p in android.permission.INTERNET android.permission.REQUEST_INSTALL_PACKAGES android.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION; do
  if grep -q "$p" <<<"$perms"; then echo "FAIL: $apk declares $p"; bad=1; fi
done
[ "$bad" = 0 ] && echo "ok: $apk has no network or installer permission"
exit "$bad"
