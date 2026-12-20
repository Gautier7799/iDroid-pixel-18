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

OUT=${1:-pixdroid-signing.jks}
ALIAS=${ALIAS:-pixdroid}
REPO=${REPO:-Gautier7799/iDroid-pixel-18}

if [ -e "$OUT" ]; then
  echo "$OUT is already here: nothing was made, and nothing was overwritten." >&2
  exit 1
fi

# PKCS12 has one password for the store and the key; keytool ignores -keypass for it.
# Written here so the two secrets below can never disagree.
if git rev-parse --git-dir >/dev/null 2>&1 &&
   [ -z "$(git check-ignore "$OUT" 2>/dev/null)" ]; then
  echo "$OUT would be tracked by git in this directory: run this somewhere else." >&2
  exit 1
fi

keytool -genkeypair -keystore "$OUT" -alias "$ALIAS" -keyalg RSA -keysize 4096 \
  -validity 10000 -storetype PKCS12 -dname "CN=Pixdroid, O=Pixdroid"
chmod 600 "$OUT"

echo
echo "The certificate this project now ships with:"
keytool -list -v -keystore "$OUT" -alias "$ALIAS" | sed -n 's/.*SHA256: //p'

echo
echo "Back up $OUT and its password, in two places, off this machine."
echo "Then, once:"
echo "  base64 < $OUT | tr -d '\\n' | gh secret set ANDROID_KEYSTORE --repo $REPO"
echo "  gh secret set ANDROID_KEYSTORE_PASSWORD --repo $REPO"
echo "  gh secret set ANDROID_KEY_PASSWORD --repo $REPO      # the same password"
echo "  gh secret set ANDROID_KEY_ALIAS --repo $REPO --body $ALIAS"
echo "  gh variable set SIGNING_CERT_SHA256 --repo $REPO --body '<the SHA256 above>'"
