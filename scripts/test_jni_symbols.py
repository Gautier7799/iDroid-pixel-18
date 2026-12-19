# SPDX-License-Identifier: GPL-3.0-or-later

"""Every native method in the app has to have a symbol the loader can find.

A rename of the app's package renames every JNI symbol with it, and the failure
only shows on a device as UnsatisfiedLinkError. This walks app/src for native
declarations and checks app/jni exports Java_<package>_<class>_<method> for each.
"""

import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
APP_SRC = ROOT / "app" / "src"
JNI = ROOT / "app" / "jni"

PACKAGE = re.compile(r"^\s*package\s+([\w.]+)\s*;", re.M)
CLASS = re.compile(r"\b(?:final\s+|abstract\s+)?(?:class|interface)\s+(\w+)")
NATIVE = re.compile(r"\bnative\s+[\w.$\[\]<>]+\s+(\w+)\s*\(")
COMMENT = re.compile(r"/\*.*?\*/|//[^\n]*", re.S)
EXPORTED = re.compile(r"\bJava_(\w+)")


def java_natives():
    """(symbol, file) for every native method declared in app/src."""
    found = []
    for path in sorted(APP_SRC.rglob("*.java")):
        text = path.read_text(encoding="utf-8")
        text = COMMENT.sub("", text)
        package = PACKAGE.search(text)
        if not package:
            continue
        for match in NATIVE.finditer(text):
            class_name = enclosing_class(text, match.start())
            if class_name is None:
                continue
            symbol = "Java_%s_%s_%s" % (package.group(1).replace(".", "_"), class_name, match.group(1))
            found.append((symbol, path))
    return found


def enclosing_class(text, offset):
    name = None
    for match in CLASS.finditer(text, 0, offset):
        name = match.group(1)
    return name


def exported_symbols():
    names = set()
    for pattern in ("*.c", "*.cpp", "*.cc"):
        for path in JNI.rglob(pattern):
            names.update(EXPORTED.findall(path.read_text(encoding="utf-8", errors="replace")))
    return names


class JniSymbolsTest(unittest.TestCase):
    def test_every_native_method_is_exported(self):
        natives = java_natives()
        self.assertTrue(natives, "no native methods found under app/src")
        exported = exported_symbols()
        missing = ["%s (%s)" % (symbol, path.relative_to(ROOT)) for symbol, path in natives
                   if symbol[len("Java_"):] not in exported]
        self.assertEqual(missing, [], "native methods without a JNI symbol in app/jni: " + ", ".join(missing))

    def test_display_link_symbols_use_the_app_package(self):
        text = (JNI / "display.c").read_text(encoding="utf-8")
        self.assertIn("Java_dev_gautier7799_pixdroid_DisplayLink_setSurface", text)
        self.assertNotIn("Java_dev_idroid_panel_", text)


if __name__ == "__main__":
    unittest.main()
