#!/usr/bin/env bash
# Sign the Android release APK with the user's external keystore.
# Secrets are read from files; nothing is printed or written to the repo.
set -euo pipefail

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
ANDROID_DIR="$ROOT"
MODULE_YAML="$ROOT/androidApp/module.yaml"

DEFAULT_KEYSTORE="$ROOT/keystore/dshmobile-release.keystore"
DEFAULT_PASS_FILE="$ROOT/keystore/keystore.pass"
KEYSTORE="${DSH_MOBILE_KEYSTORE:-$DEFAULT_KEYSTORE}"
PASS_FILE="${DSH_MOBILE_KEYSTORE_PASS_FILE:-$DEFAULT_PASS_FILE}"
ALIAS="${DSH_MOBILE_KEY_ALIAS:-dshmobile}"

[[ -f "$KEYSTORE" ]] || { echo "keystore not found: $KEYSTORE" >&2; exit 1; }
[[ -f "$PASS_FILE" ]] || { echo "keystore password file not found: $PASS_FILE" >&2; exit 1; }

if [[ -f "$ROOT/local.properties" ]]; then
  SDK_DIR=$(sed -n 's/^sdk\.dir=//p' "$ROOT/local.properties" | head -1 | sed 's/\\:/:/g')
else
  SDK_DIR="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
fi
if [[ -z "${SDK_DIR:-}" || ! -d "$SDK_DIR" ]]; then
  echo "Android SDK not found; set ANDROID_HOME or android/local.properties" >&2
  exit 1
fi

APKSIGNER=$(find "$SDK_DIR/build-tools" -maxdepth 2 -name apksigner -type f | sort -V | tail -1)
AAPT2=$(find "$SDK_DIR/build-tools" -maxdepth 2 -name aapt2 -type f | sort -V | tail -1)
if [[ -z "$APKSIGNER" || -z "$AAPT2" ]]; then
  echo "apksigner/aapt2 not found under $SDK_DIR/build-tools" >&2
  exit 1
fi

VERSION=$(sed -n 's/^[[:space:]]*versionName:[[:space:]]*"\{0,1\}\([^"]*\)"\{0,1\}[[:space:]]*$/\1/p' "$MODULE_YAML" | head -1)
if [[ -z "$VERSION" ]]; then
  echo "could not read versionName from $MODULE_YAML" >&2
  exit 1
fi

APK=$(find "$ANDROID_DIR/build/tasks" -name 'gradle-project-release-unsigned.apk' -type f -printf '%T@ %p\n' 2>/dev/null | sort -n | tail -1 | cut -d' ' -f2-)
if [[ -z "$APK" || ! -f "$APK" ]]; then
  echo "unsigned release APK not found; run: (cd android && ./kotlin build -v release)" >&2
  exit 1
fi

OUT_DIR="${DSH_MOBILE_OUTPUT_DIR:-$ROOT/dist}"
mkdir -p "$OUT_DIR"
OUT="$OUT_DIR/DSHMobile-${VERSION}-release.apk"
rm -f "$OUT" "$OUT.idsig" "$OUT.sha256"

set +x
"$APKSIGNER" sign \
  --ks "$KEYSTORE" \
  --ks-pass "file:$PASS_FILE" \
  --ks-key-alias "$ALIAS" \
  --out "$OUT" \
  "$APK"

"$APKSIGNER" verify --verbose --print-certs "$OUT"
"$AAPT2" dump badging "$OUT" | grep -E "^(package|sdkVersion|targetSdkVersion|application-label|uses-permission)" | head -20
sha256sum "$OUT" | tee "$OUT.sha256"
echo "signed: $OUT"
