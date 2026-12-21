#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Fails unless an APK carries the certificate this project ships with.

A build signed with a key made up for the run installs over nothing: Android compares the
certificate, and a different one is a different app. So the certificate is declared once
(SIGNING_CERT_SHA256) and every APK is checked against it before it is published.

    scripts/check-apk-signature.py --apk out/Pixdroid-abc1234.apk --expect AB:CD:...
"""

import argparse
import os
import re
import shutil
import subprocess
import sys
import zipfile


def normalize(fingerprint):
    """The SHA-256 of a certificate as XX:XX:..., whatever the caller wrote."""
    hexdigits = re.sub(r"[^0-9A-Fa-f]", "", fingerprint or "")
    if len(hexdigits) != 64:
        return None
    return ":".join(hexdigits[i:i + 2].upper() for i in range(0, 64, 2))


def matches(actual, expected):
    a, e = normalize(actual), normalize(expected)
    return a is not None and a == e


def parse_apksigner(output):
    """The signer's digest from `apksigner verify --print-certs`.

    apksigner prints it as bare hex; some builds print it with colons. Both are the same digest.
    """
    found = re.search(r"certificate SHA-256 digest:\s*([0-9a-fA-F:]+)", output)
    if not found:
        raise RuntimeError("apksigner printed no SHA-256 digest")
    return found.group(1)


def from_apksigner(apk, apksigner):
    out = subprocess.run([apksigner, "verify", "--print-certs", apk],
                         stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    if out.returncode != 0:
        raise RuntimeError(out.stdout.strip()[:400])
    return parse_apksigner(out.stdout)


def from_meta_inf(apk):
    """The v1 certificate, for a host without apksigner."""
    with zipfile.ZipFile(apk) as z:
        blocks = [n for n in z.namelist()
                  if n.startswith("META-INF/") and n.endswith((".RSA", ".DSA", ".EC"))]
        if not blocks:
            raise RuntimeError("no META-INF certificate: the APK is not signed (v1)")
        block = blocks[0]
        with z.open(block) as f:
            der = f.read()
    out = subprocess.run(["openssl", "pkcs7", "-inform", "DER", "-print_certs"],
                         input=der, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
    cert = subprocess.run(["openssl", "x509", "-noout", "-fingerprint", "-sha256"],
                          input=out.stdout, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
    found = re.search(rb"=([0-9A-Fa-f:]+)", cert.stdout)
    if not found:
        raise RuntimeError("openssl could not read the certificate in " + block)
    return found.group(1).decode()


def certificate(apk, apksigner=None):
    if apksigner is None:
        apksigner = shutil.which("apksigner")
    if apksigner and os.path.exists(apksigner):
        return from_apksigner(apk, apksigner)
    return from_meta_inf(apk)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--apk", required=True)
    parser.add_argument("--expect", required=True, help="the certificate's SHA-256, XX:XX:...")
    parser.add_argument("--apksigner", default=None)
    args = parser.parse_args(argv)

    expected = normalize(args.expect)
    if expected is None:
        print("check-apk-signature: --expect is not a SHA-256", file=sys.stderr)
        return 2
    try:
        actual = normalize(certificate(args.apk, args.apksigner))
    except (RuntimeError, OSError, zipfile.BadZipFile) as e:
        print("check-apk-signature: " + str(e), file=sys.stderr)
        return 2
    if actual != expected:
        print("check-apk-signature: signed with another key", file=sys.stderr)
        print("  expected " + expected, file=sys.stderr)
        print("  found    " + (actual or "an unreadable certificate"), file=sys.stderr)
        return 1
    print("check-apk-signature: " + actual)
    return 0


if __name__ == "__main__":
    sys.exit(main())
