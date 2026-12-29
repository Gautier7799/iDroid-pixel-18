#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Fails unless an APK can install over the one the phone already has.

Android refuses an APK for three reasons that have nothing to do with the app working: the
versionCode is not greater than the installed one, the APK carries no library for the phone's
ABI, or its minSdkVersion is above the phone's Android version. The message a person sees for
all three is the same - "you can't install this app on your device" - so the three are checked
here, before the APK is published, and the run says which one it was.

    scripts/check-apk-upgrade.py --apk out/Pixdroid-abc1234.apk \
        --over 1620 --expect-code 1625 --abi arm64-v8a --device-sdk 37
"""

import argparse
import struct
import sys
import zipfile

TYPE_STRING = 0x03
TYPE_INT_DEC = 0x10
TYPE_INT_HEX = 0x11

RES_XML_TYPE = 0x0003
RES_STRING_POOL_TYPE = 0x0001
RES_XML_START_ELEMENT_TYPE = 0x0102
NO_ENTRY = 0xFFFFFFFF


def _strings(pool):
    count, _, flags, strings_start, _ = struct.unpack_from("<IIIII", pool, 8)
    offsets_at = 28
    data = strings_start
    utf8 = bool(flags & 0x100)
    out = []
    for i in range(count):
        at = struct.unpack_from("<I", pool, offsets_at + 4 * i)[0]
        pos = data + at
        if utf8:
            pos += 2 if pool[pos] & 0x80 else 1  # utf-16 length, skipped
            size = pool[pos]
            pos += 2 if size & 0x80 else 1
            out.append(pool[pos:pos + size].decode("utf-8", "replace"))
        else:
            size = struct.unpack_from("<H", pool, pos)[0]
            pos += 2
            out.append(pool[pos:pos + 2 * size].decode("utf-16-le", "replace"))
    return out


def parse_manifest(data):
    """package, versionCode, minSdkVersion and targetSdkVersion from a binary AndroidManifest."""
    tag, head, total = struct.unpack_from("<HHI", data, 0)
    if tag != RES_XML_TYPE:
        raise ValueError("not a binary AndroidManifest.xml")
    pos = head
    strings = []
    found = {"package": "", "versionCode": 0, "minSdkVersion": 0, "targetSdkVersion": 0}
    while pos + 8 <= total:
        ctype, chead, csize = struct.unpack_from("<HHI", data, pos)
        if csize < 8:
            break
        if ctype == RES_STRING_POOL_TYPE:
            strings = _strings(data[pos:pos + csize])
        elif ctype == RES_XML_START_ELEMENT_TYPE:
            element = strings[struct.unpack_from("<I", data, pos + chead + 4)[0]]
            attributes_at = struct.unpack_from("<H", data, pos + chead + 8)[0]
            attribute_size = struct.unpack_from("<H", data, pos + chead + 10)[0]
            count = struct.unpack_from("<H", data, pos + chead + 12)[0]
            base = pos + chead + attributes_at
            for i in range(count):
                at = base + i * attribute_size + 4
                name_at, raw_at = struct.unpack_from("<II", data, at)
                _, _, kind, value = struct.unpack_from("<HBBI", data, at + 8)
                name = strings[name_at]
                if raw_at != NO_ENTRY:
                    text = strings[raw_at]
                elif kind in (TYPE_INT_DEC, TYPE_INT_HEX):
                    text = str(value)
                elif kind == TYPE_STRING and value < len(strings):
                    text = strings[value]
                else:
                    continue
                if name == "package" and element == "manifest":
                    found["package"] = text
                elif name == "versionCode" and element == "manifest":
                    found["versionCode"] = int(text)
                elif name in ("minSdkVersion", "targetSdkVersion") and element == "uses-sdk":
                    found[name] = int(text)
        pos += csize
    return found


def native_abis(apk):
    with zipfile.ZipFile(apk) as z:
        return sorted({name.split("/")[1] for name in z.namelist()
                       if name.startswith("lib/") and name.count("/") >= 2})


def verdict(manifest, abis, over, expect_code, abi, device_sdk):
    """The reasons this APK cannot install over what the phone has, empty when it can."""
    reasons = []
    if expect_code is not None and manifest["versionCode"] != expect_code:
        reasons.append(f"versionCode {manifest['versionCode']} is not the commit count "
                       f"{expect_code}: this APK is not the tree it says it is")
    if over is not None and manifest["versionCode"] <= over:
        reasons.append(f"versionCode {manifest['versionCode']} does not go over {over} already "
                       f"published: Android refuses a downgrade")
    if abi not in abis:
        reasons.append(f"no library for {abi}: the APK carries {', '.join(abis) or 'none'}")
    if manifest["minSdkVersion"] > device_sdk:
        reasons.append(f"minSdkVersion {manifest['minSdkVersion']} is above Android {device_sdk}")
    if not manifest["package"]:
        reasons.append("the manifest names no package")
    return reasons


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", required=True)
    parser.add_argument("--over", type=int, help="the highest versionCode already published")
    parser.add_argument("--expect-code", type=int, help="the versionCode the commit count gives")
    parser.add_argument("--abi", default="arm64-v8a")
    parser.add_argument("--device-sdk", type=int, default=37)
    args = parser.parse_args(argv)

    with zipfile.ZipFile(args.apk) as z:
        manifest = parse_manifest(z.read("AndroidManifest.xml"))
    abis = native_abis(args.apk)
    reasons = verdict(manifest, abis, args.over, args.expect_code, args.abi, args.device_sdk)
    print(f"{args.apk}: {manifest['package']} versionCode {manifest['versionCode']} "
          f"minSdk {manifest['minSdkVersion']} targetSdk {manifest['targetSdkVersion']} "
          f"abis {', '.join(abis)}")
    for reason in reasons:
        print(f"cannot install: {reason}", file=sys.stderr)
    return 1 if reasons else 0


if __name__ == "__main__":
    sys.exit(main())
