#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later

"""Proves which commit and which run a Metal bundle came from, and that the package carries it.

The bundle is built on a Mac and packed on Linux, so nothing in the package says where it came
from unless it is written down: a build that takes "the newest bundle" takes one from whatever
commit happened to leave one, and a package that looks whole can draw the guest of another tree.

    scripts/gpu-bundle-provenance.py make --bundle DIR --head-sha SHA --out FILE
    scripts/gpu-bundle-provenance.py verify --bundle DIR --provenance FILE --head-sha SHA
    scripts/gpu-bundle-provenance.py verify-apk --apk FILE --provenance FILE

make         writes what the bundle is (its program's SHA-256, size, wire version, the files
             beside it) and where it was made (the commit, the run, its attempt, the Xcode and
             the iOS SDK), from GITHUB_* when they are set.
verify       the bundle in hand is that one: its program hashes to the recorded SHA-256, its
             required files are there, and the commit is the one being built.
verify-apk   the program inside the package hashes to the same SHA-256: the package carries
             this bundle and no other.

Each prints one line, "GPU BUNDLE MATCH: PASS" or "GPU BUNDLE MATCH: FAIL (...)", and exits 0
or 1. The arguments being wrong exits 2.
"""

import argparse
import hashlib
import json
import os
import sys
import zipfile

PROGRAM = "reims-graphics"
REQUIRED = (PROGRAM, "Info.plist")
WIRE = "wire-version-"
IN_APK = "assets/gpu/reims-graphics.bundle/"


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def wire_version(bundle):
    """The wire version the bundle's empty marker file names, or None."""
    for name in sorted(os.listdir(bundle)):
        if name.startswith(WIRE):
            return name[len(WIRE):]
    return None


def make(bundle, head_sha, out, env=None):
    """What the bundle is and where it was made, as the dict written to out."""
    env = os.environ if env is None else env
    missing = [n for n in REQUIRED if not os.path.isfile(os.path.join(bundle, n))]
    wire = wire_version(bundle) if os.path.isdir(bundle) else None
    if wire is None:
        missing.append(WIRE + "*")
    if missing:
        return None, "the bundle lacks " + ", ".join(missing)
    program = os.path.join(bundle, PROGRAM)
    return {
        "head_sha": head_sha,
        "run_id": env.get("GITHUB_RUN_ID", ""),
        "run_attempt": env.get("GITHUB_RUN_ATTEMPT", ""),
        "workflow": env.get("GITHUB_WORKFLOW", ""),
        "repository": env.get("GITHUB_REPOSITORY", ""),
        "bundle": {
            "program": PROGRAM,
            "sha256": sha256_file(program),
            "size": os.path.getsize(program),
            "wire_version": wire,
            "files": sorted(os.listdir(bundle)),
        },
        "toolchain": {
            "xcode": env.get("XCODE_VERSION", ""),
            "ios_sdk": env.get("IOS_SDK", ""),
        },
        "sources_lock_sha256": env.get("SOURCES_LOCK_SHA256", ""),
    }, None


def check_bundle(bundle, provenance, head_sha):
    """Why the bundle is not the one the provenance names; empty when it is."""
    problems = []
    if provenance.get("head_sha") != head_sha:
        problems.append("it was built from " + str(provenance.get("head_sha")) +
                        ", not from " + head_sha)
    for name in REQUIRED:
        if not os.path.isfile(os.path.join(bundle, name)):
            problems.append("it lacks " + name)
    wire = wire_version(bundle) if os.path.isdir(bundle) else None
    if wire is None:
        problems.append("it lacks " + WIRE + "*")
    elif provenance.get("bundle", {}).get("wire_version") not in (None, "", wire):
        problems.append("its wire version " + str(wire) + " is not the recorded " +
                        str(provenance["bundle"]["wire_version"]))
    program = os.path.join(bundle, PROGRAM)
    if os.path.isfile(program):
        want = provenance.get("bundle", {}).get("sha256", "")
        got = sha256_file(program)
        if not want:
            problems.append("the provenance records no SHA-256")
        elif got != want:
            problems.append("its " + PROGRAM + " hashes to " + got + ", not " + want)
    return problems


def check_apk(apk, provenance):
    """Why the package does not carry the program the provenance names; empty when it does."""
    want = provenance.get("bundle", {}).get("sha256", "")
    if not want:
        return ["the provenance records no SHA-256"]
    try:
        with zipfile.ZipFile(apk) as z:
            names = [n for n in z.namelist() if n == IN_APK + PROGRAM]
            if not names:
                return ["the package has no " + IN_APK + PROGRAM]
            got = hashlib.sha256(z.read(names[0])).hexdigest()
    except (OSError, zipfile.BadZipFile) as e:
        return ["cannot read " + apk + ": " + str(e)]
    if got != want:
        return ["the program in the package hashes to " + got + ", not " + want]
    return []


def say(problems, what):
    if problems:
        print("GPU BUNDLE MATCH: FAIL (" + "; ".join(problems) + ")")
        return 1
    print("GPU BUNDLE MATCH: PASS (" + what + ")")
    return 0


def read(path):
    with open(path, encoding="utf-8") as f:
        return json.load(f)


def main(argv=None):
    parser = argparse.ArgumentParser(description="Prove where a Metal bundle came from.")
    sub = parser.add_subparsers(dest="command", required=True)

    p = sub.add_parser("make", help="record what the bundle is and where it was made")
    p.add_argument("--bundle", required=True)
    p.add_argument("--head-sha", required=True)
    p.add_argument("--out", required=True)

    p = sub.add_parser("verify", help="the bundle in hand is the one recorded")
    p.add_argument("--bundle", required=True)
    p.add_argument("--provenance", required=True)
    p.add_argument("--head-sha", required=True)

    p = sub.add_parser("verify-apk", help="the package carries that bundle")
    p.add_argument("--apk", required=True)
    p.add_argument("--provenance", required=True)

    args = parser.parse_args(argv)

    if args.command == "make":
        record, why = make(args.bundle, args.head_sha, args.out)
        if record is None:
            print("GPU BUNDLE MATCH: FAIL (" + why + ")")
            return 1
        with open(args.out, "w", encoding="utf-8") as f:
            json.dump(record, f, indent=2, sort_keys=True)
            f.write("\n")
        print("GPU BUNDLE MATCH: PASS (" + record["bundle"]["sha256"] + " from " +
              args.head_sha + ", " + str(record["bundle"]["size"]) + " bytes, wire " +
              str(record["bundle"]["wire_version"]) + ")")
        return 0

    try:
        provenance = read(args.provenance)
    except (OSError, ValueError) as e:
        print("GPU BUNDLE MATCH: FAIL (cannot read " + args.provenance + ": " + str(e) + ")")
        return 1

    if args.command == "verify":
        return say(check_bundle(args.bundle, provenance, args.head_sha),
                   args.head_sha + ", " + str(provenance["bundle"]["sha256"]))
    return say(check_apk(args.apk, provenance),
               "the package carries " + str(provenance["bundle"]["sha256"]) + " from " +
               str(provenance.get("head_sha")))


if __name__ == "__main__":
    sys.exit(main())
