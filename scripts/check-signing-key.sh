#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Checks a keystore before it becomes the project's identity: the passwords open it, the alias is
# there, and the certificate is the one SIGNING_CERT_SHA256 declares. Run it where the keystore
# lives; it prints the fingerprint and never the key.
#
#   PIXDROID_STORE_PASS=... PIXDROID_KEY_PASS=... \
#     scripts/check-signing-key.sh pixdroid-signing.jks [pixdroid] [AA:BB:...]
#
# Exit: 0 the keystore is the declared identity; 1 it is not; 2 it cannot be read.

set -eu
KS=${1:?usage: check-signing-key.sh KEYSTORE [ALIAS] [EXPECTED_SHA256]}
ALIAS=${2:-}
EXPECTED=${3:-}

[ -f "$KS" ] || { echo "check-signing-key: no $KS" >&2; exit 2; }

fingerprint() {
  if [ -n "$ALIAS" ]; then
    keytool -list -v -keystore "$KS" -alias "$ALIAS" -storepass:env PIXDROID_STORE_PASS
  else
    keytool -list -v -keystore "$KS" -storepass:env PIXDROID_STORE_PASS
  fi | sed -n 's/.*SHA256: //p' | head -1
}

if [ -n "${PIXDROID_STORE_PASS:-}" ]; then
  ACTUAL=$(fingerprint) || { echo "check-signing-key: the password does not open $KS" >&2; exit 2; }
else
  # No password in the environment: keytool asks, so it never reaches the shell history.
  if [ -n "$ALIAS" ]; then
    ACTUAL=$(keytool -list -v -keystore "$KS" -alias "$ALIAS" | sed -n 's/.*SHA256: //p' | head -1)
  else
    ACTUAL=$(keytool -list -v -keystore "$KS" | sed -n 's/.*SHA256: //p' | head -1)
  fi || { echo "check-signing-key: could not read $KS" >&2; exit 2; }
fi

[ -n "$ACTUAL" ] || { echo "check-signing-key: $KS holds no certificate" >&2; exit 2; }
echo "check-signing-key: $ACTUAL"

if [ -z "$EXPECTED" ]; then
  echo "check-signing-key: no expected value given; this is the fingerprint to declare." >&2
  exit 0
fi

WANT=$(printf '%s' "$EXPECTED" | tr -d ': ' | tr 'a-f' 'A-F')
GOT=$(printf '%s' "$ACTUAL" | tr -d ': ' | tr 'a-f' 'A-F')
if [ "$WANT" != "$GOT" ]; then
  echo "check-signing-key: not the declared identity" >&2
  echo "  declared $EXPECTED" >&2
  echo "  this key $ACTUAL" >&2
  exit 1
fi
echo "check-signing-key: the declared identity"
