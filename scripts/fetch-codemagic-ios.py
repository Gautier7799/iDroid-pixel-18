#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Bring ios.tar from a Codemagic build of one commit into build/ios, or refuse.

Codemagic builds the Mac's parts when GitHub's macOS image has no runner to give (see
codemagic.yaml). The archive it uploads is only useful to the APK job if it is the archive of the
commit being built and it arrived whole, so nothing here trusts the build list alone:

  * only a build whose commit is the commit asked for is considered;
  * the archive's own SHA-256, published beside it, must match what arrived;
  * every part build-apk.sh copies must be inside it;
  * an archive already in place and whole is never replaced - a good archive is not lost to a
    second, failed download.

Exit codes: 0 an archive is in place (downloaded now or already there), 1 nothing could be
installed. With --builds-json it reads a saved API answer instead of asking, which is how
tests/host/test_fetch_codemagic_ios.py holds it to that.
"""
import argparse
import hashlib
import io
import json
import os
import sys
import tarfile
import tempfile
import time
import urllib.request

# What Pack puts in ios.tar and what build-apk.sh copies out of it.
PARTS = ("camera", "guest-airplay", "guest-audio", "guest-audio-mac", "guest-gamepad",
         "guest-installer", "guest-dns", "guest-location", "guest-telephony", "guest-cellular")
TAR = "ios.tar"


def sha256_of(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for block in iter(lambda: f.read(1 << 20), b""):
            h.update(block)
    return h.hexdigest()


def missing_parts(path, parts=PARTS):
    """The parts the archive does not carry, in PARTS order."""
    try:
        with tarfile.open(path) as tar:
            names = tar.getnames()
    except (tarfile.TarError, OSError) as e:
        return ["an archive that cannot be read: %s" % e]
    tops = {n.split("/", 1)[0] for n in names}
    return [p for p in parts if p not in tops]


def whole(path, parts=PARTS):
    if not os.path.exists(path):
        return False
    return not missing_parts(path, parts)


def commit_of(build):
    """The commit a build was made from, whichever way the API spells it."""
    for key in ("commit", "sha", "head_commit"):
        value = build.get(key)
        if isinstance(value, dict):
            value = value.get("sha") or value.get("hash")
        if value:
            return str(value).strip()
    return ""


def artifact_of(build, name):
    for a in build.get("artifacts") or []:
        if a.get("name") in (name, "build/" + name) or str(a.get("path", "")).endswith("/" + name):
            return a
    return None


def pick_build(builds, commit):
    """The newest finished build of this commit that carries an ios.tar, or None."""
    candidates = []
    for build in builds.get("builds") or builds.get("applications", [{}])[0].get("builds") or []:
        if commit_of(build) != commit:
            continue
        if build.get("status") not in (None, "finished", "success", "succeeded"):
            continue
        if artifact_of(build, TAR) is None:
            continue
        candidates.append(build)
    if not candidates:
        return None
    candidates.sort(key=lambda b: str(b.get("finishedAt") or b.get("startedAt") or b.get("_id") or ""),
                    reverse=True)
    return candidates[0]


def download(url, token=None):
    request = urllib.request.Request(url)
    if token:
        request.add_header("x-auth-token", token)
    with urllib.request.urlopen(request, timeout=300) as response:
        return response.read()


def install(data, expected_sha, out_dir, parts=PARTS):
    """Verify an archive in bytes and put it at out_dir/ios.tar. Returns (ok, why)."""
    os.makedirs(out_dir, exist_ok=True)
    target = os.path.join(out_dir, TAR)
    with tempfile.NamedTemporaryFile(dir=out_dir, delete=False) as tmp:
        tmp.write(data)
        tmp_path = tmp.name
    try:
        got = sha256_of(tmp_path)
        if expected_sha and got != expected_sha.strip().lower():
            return False, "sha256 %s is not the %s published beside it" % (got, expected_sha.strip())
        missing = missing_parts(tmp_path, parts)
        if missing:
            return False, "the archive carries no %s" % ", ".join(missing)
        os.replace(tmp_path, target)
        return True, "%s %s" % (target, got)
    finally:
        if os.path.exists(tmp_path):
            os.unlink(tmp_path)


def fetch_once(args):
    """One look at Codemagic. 0 installed, 1 nothing to install (yet), 2 refused."""
    target = os.path.join(args.out, TAR)
    if whole(target):
        print("fetch-codemagic-ios: %s is already whole, and is kept" % target)
        return 0

    try:
        if args.builds_json:
            with open(args.builds_json) as f:
                builds = json.load(f)
        else:
            if not args.token or not args.app_id:
                print("fetch-codemagic-ios: no CODEMAGIC_API_TOKEN/CODEMAGIC_APP_ID, nothing to ask")
                return 1
            url = "%s/builds?appId=%s" % (args.api.rstrip("/"), args.app_id)
            builds = json.loads(download(url, args.token))
    except (OSError, ValueError) as e:
        print("fetch-codemagic-ios: no build list: %s" % e)
        return 1

    build = pick_build(builds, args.commit)
    if build is None:
        print("fetch-codemagic-ios: no finished Codemagic build of %s carries %s" % (args.commit, TAR))
        return 1
    print("fetch-codemagic-ios: build %s of %s" % (build.get("_id") or build.get("id"), args.commit))

    tar_artifact = artifact_of(build, TAR)
    sha_artifact = artifact_of(build, TAR + ".sha256")
    commit_artifact = artifact_of(build, TAR + ".commit")
    try:
        data = download(tar_artifact["url"], args.token) if not args.builds_json else _local(tar_artifact)
        expected = ""
        if sha_artifact:
            raw = download(sha_artifact["url"], args.token) if not args.builds_json else _local(sha_artifact)
            expected = raw.decode().split()[0] if raw.strip() else ""
        # The build writes the commit it packed beside the archive; when it is there it has to be
        # this commit, so an archive moved from another build cannot pass as this one.
        if commit_artifact:
            raw = download(commit_artifact["url"], args.token) if not args.builds_json else _local(commit_artifact)
            packed = raw.decode().strip()
            if packed and packed != args.commit:
                print("fetch-codemagic-ios: refused: the archive was packed from %s, not %s"
                      % (packed, args.commit))
                return 2
    except (OSError, KeyError) as e:
        print("fetch-codemagic-ios: the archive did not come: %s" % e)
        return 1

    ok, why = install(data, expected, args.out)
    print("fetch-codemagic-ios: %s %s" % ("installed" if ok else "refused:", why))
    return 0 if ok else 2


def wait_for(fetch, wait, interval, clock=time.monotonic, sleep=time.sleep):
    """Look again while there is nothing yet, until the wait is spent. 0 installed, 1 not."""
    deadline = clock() + max(0, wait)
    while True:
        result = fetch()
        if result == 0:
            return 0
        if result == 2 or clock() >= deadline:
            return 1
        sleep(interval)


def main(argv=None):
    ap = argparse.ArgumentParser()
    ap.add_argument("--commit", required=True, help="the commit the archive must be of")
    ap.add_argument("--out", default="build/ios")
    ap.add_argument("--api", default="https://api.codemagic.io")
    ap.add_argument("--app-id", default=os.environ.get("CODEMAGIC_APP_ID", ""))
    ap.add_argument("--token", default=os.environ.get("CODEMAGIC_API_TOKEN", ""))
    ap.add_argument("--builds-json", help="a saved /builds answer, instead of asking")
    # The push that starts this job also starts the Codemagic build of the same commit, and a
    # Mac takes half an hour: a job that looked once would always find nothing.
    ap.add_argument("--wait", type=int, default=0, help="seconds to keep looking for the build")
    ap.add_argument("--interval", type=int, default=120, help="seconds between looks")
    args = ap.parse_args(argv)

    if args.builds_json:
        return 0 if fetch_once(args) == 0 else 1
    def look():
        result = fetch_once(args)
        if result == 1:
            print("fetch-codemagic-ios: no build of %s yet" % args.commit)
        return result
    return wait_for(look, args.wait, args.interval)


def _local(artifact):
    """A test's artifact: a path in place of a URL."""
    with open(artifact["url"], "rb") as f:
        return f.read()


if __name__ == "__main__":
    sys.exit(main())
