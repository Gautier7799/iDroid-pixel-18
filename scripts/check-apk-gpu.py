#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later

"""Checks a built APK for the GPU path's parts, and says whether it can draw on the GPU.

The app needs both ends of the GPU path in one package (app/src/.../Gpu.java): the host's three
programs as native libraries, and iOS's Metal bundle among the assets, which the app installs
into the root at every boot. The two are built by different tools - scripts/build-gpu.sh host,
lib and driver on Linux; bundle with the iOS SDK - so a package can carry one and lack the
other, and a build that only greps its log for warnings does not see which.

    scripts/check-apk-gpu.py --apk out/Pixdroid-ab12cd34.apk --expect gpu

--expect gpu  the package must be complete: a package that would draw on the CPU fails here.
--expect cpu  a package without the GPU path is expected (a runner without Xcode): the host's
              parts may be there, the bundle may not, but an inconsistent set always fails.

Exit: 0 the package is what was expected; 1 it is not; 2 the arguments are wrong.
"""

import argparse
import sys
import zipfile

LIBS = "lib/arm64-v8a/"
HOST = ("libgpuhost.so", "libreims_vgpu.so", "libreims_vgpu_compile.so")
BUNDLE = "assets/gpu/reims-graphics.bundle/"
BUNDLE_PROGRAM = BUNDLE + "reims-graphics"
DRIVER = LIBS + "libidroid_vulkan.so"


def classify(names):
    """What the package carries: a dict of booleans, and the list of inconsistencies."""
    have = set(names)
    host = [p for p in HOST if LIBS + p in have]
    bundle_files = [n for n in have if n.startswith(BUNDLE)]
    bundle = BUNDLE_PROGRAM in have
    broken_bundle = bool(bundle_files) and not bundle
    driver = DRIVER in have

    problems = []
    if host and len(host) != len(HOST):
        missing = [p for p in HOST if p not in host]
        problems.append("the GPU host is half there: " + ", ".join(missing) + " missing")
    if bundle and not host:
        problems.append("the Metal bundle is there but no GPU host: nothing can start it")
    if broken_bundle:
        problems.append("the Metal bundle has no program in it (" + BUNDLE_PROGRAM + ")")
    if driver and not host:
        problems.append("the Vulkan adapter is there but no GPU host to take it")

    if len(host) == len(HOST) and bundle:
        state = "complete"
    elif len(host) == len(HOST):
        state = "host-only"
    elif host:
        state = "partial-host"
    elif bundle:
        state = "bundle-only"
    else:
        state = "none"
    return {"state": state, "host": host, "bundle": bundle, "driver": driver,
            "bundle_files": len(bundle_files), "problems": problems}


def judge(result, expect):
    """Whether the package is what the build asked for, and why not."""
    state = result["state"]
    if result["problems"]:
        return False, "; ".join(result["problems"])
    if expect == "gpu":
        if state == "complete":
            return True, "complete: the GPU host, its library and helper, the Vulkan adapter and iOS's Metal bundle"
        if state == "none":
            return False, "no GPU path at all, and this build asked for one"
        return False, "no Metal bundle for iOS, so the app would draw on the CPU"
    if state == "complete":
        return True, "complete (a CPU build that carries the whole GPU path all the same)"
    if state == "host-only":
        return True, "the host's parts, no Metal bundle: the app draws on the CPU, as this build expects"
    return True, "no GPU path: the app draws on the CPU, as this build expects"


def report(path, result, expect):
    print("apk: " + path)
    print("  host programs : " + (", ".join(result["host"]) if result["host"] else "none"))
    print("  metal bundle  : " + ("yes, %d files" % result["bundle_files"] if result["bundle"] else "no"))
    print("  vulkan adapter: " + ("yes" if result["driver"] else "no"))
    ok, why = judge(result, expect)
    print("  state         : " + result["state"])
    print("gpu: " + ("ok" if ok else "FAILED") + " (" + why + ")")
    return ok


def main(argv=None):
    parser = argparse.ArgumentParser(description="Check an APK for the GPU path's parts.")
    parser.add_argument("--apk", required=True, help="the package to read")
    parser.add_argument("--expect", choices=("gpu", "cpu"), default="gpu",
                        help="gpu: the package must be complete; cpu: no GPU path is expected")
    args = parser.parse_args(argv)
    try:
        with zipfile.ZipFile(args.apk) as apk:
            result = classify(apk.namelist())
    except (OSError, zipfile.BadZipFile) as e:
        print("gpu: FAILED (cannot read " + args.apk + ": " + str(e) + ")")
        return 1
    return 0 if report(args.apk, result, args.expect) else 1


if __name__ == "__main__":
    sys.exit(main())
