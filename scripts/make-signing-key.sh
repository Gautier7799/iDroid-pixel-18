#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Makes the project's signing key once, on the machine that keeps the backup. Every APK after it
# installs over the one before, because Android compares this certificate and nothing else.
#
#   scripts/make-signing-key.sh            # writes pixdroid-signing.jks here
#
# It runs on the machine that keeps the backup: Termux (pkg install openjdk-17 gh) or a desktop.
# keytool asks for the password, so it never reaches the shell history.
#
# Then, once, in the repository:
#   base64 < pixdroid-signing.jks | tr -d '\n' | gh secret set ANDROID_KEYSTORE
#   gh secret set ANDROID_KEYSTORE_PASSWORD      # paste the password when asked
#   gh secret set ANDROID_KEY_PASSWORD           # the same password: PKCS12 keeps one
#   gh secret set ANDROID_KEY_ALIAS --body pixdroid
#   gh variable set SIGNING_CERT_SHA256 --body "<the SHA256 this prints>"
#
# The keystore and its password are the app's identity: lose them and no future build installs
# over the last one. Keep two copies off this machine, never in the repository.

set -e

KEY_DIR=${PIXDROID_KEY_DIR:-$HOME/.pixdroid-key}
OUT=${1:-$KEY_DIR/pixdroid-signing.jks}
ALIAS=${ALIAS:-pixdroid}
REPO=${REPO:-Gautier7799/iDroid-pixel-18}
PASS_FILE=${PIXDROID_STORE_PASS_FILE:-}

if [ -e "$OUT" ]; then
  echo "$OUT is already here: nothing was made, and nothing was overwritten." >&2
  exit 1
fi

# The identity lives in one place of its own, readable only by its owner.
case "$OUT" in
  "$KEY_DIR"/*)
    mkdir -p "$KEY_DIR"
    chmod 700 "$KEY_DIR"
    ;;
esac

# The identity is never a file a repository could commit. Only a keystore inside this work tree
# is asked about: one in $HOME is not this repository's business.
if root=$(git rev-parse --show-toplevel 2>/dev/null); then
  out_abs="$OUT"
  case "$OUT" in
    /*) ;;
    *) out_abs="$(cd "$(dirname "$OUT")" 2>/dev/null && pwd -P)/$(basename "$OUT")" ;;
  esac
  case "$out_abs" in
    "$root"/*)
      if [ -z "$(git check-ignore "$out_abs" 2>/dev/null)" ]; then
        echo "$OUT would be tracked by git in this directory: run this somewhere else." >&2
        exit 1
      fi
      ;;
  esac
fi

# A password file keeps the password off the command line, out of the shell history and out of
# this script's output; without one, keytool asks, and it never reaches either.
if [ -n "$PASS_FILE" ]; then
  [ -f "$PASS_FILE" ] || { echo "no password file at $PASS_FILE" >&2; exit 1; }
  keytool -genkeypair -keystore "$OUT" -alias "$ALIAS" -keyalg RSA -keysize 4096 \
    -validity 10000 -storetype PKCS12 -dname "CN=Pixdroid, O=Pixdroid" \
    -storepass:file "$PASS_FILE" -keypass:file "$PASS_FILE"
else
  keytool -genkeypair -keystore "$OUT" -alias "$ALIAS" -keyalg RSA -keysize 4096 \
    -validity 10000 -storetype PKCS12 -dname "CN=Pixdroid, O=Pixdroid"
fi
chmod 600 "$OUT"

echo
echo "The certificate this project now ships with:"
# The same password source as the key itself: reading the certificate asks for it too.
if [ -n "$PASS_FILE" ]; then
  keytool -list -v -keystore "$OUT" -alias "$ALIAS" -storepass:file "$PASS_FILE" \
    | sed -n 's/.*SHA256: //p'
else
  keytool -list -v -keystore "$OUT" -alias "$ALIAS" | sed -n 's/.*SHA256: //p'
fi

echo
echo "Back up $OUT and its password, in two places, off this machine."
echo "Then, once:"
echo "  base64 < $OUT | tr -d '\\n' | gh secret set ANDROID_KEYSTORE --repo $REPO"
echo "  gh secret set ANDROID_KEYSTORE_PASSWORD --repo $REPO   # from $PASS_FILE, if you used one"
echo "  gh secret set ANDROID_KEY_PASSWORD --repo $REPO      # the same password"
echo "  gh secret set ANDROID_KEY_ALIAS --repo $REPO --body $ALIAS"
echo "  gh variable set SIGNING_CERT_SHA256 --repo $REPO --body '<the SHA256 above>'"
