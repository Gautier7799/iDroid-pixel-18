# SPDX-License-Identifier: GPL-3.0-or-later
"""Every native method has its JNI symbol, under the package the class is in.

A library loads whether or not it holds a symbol, so a package rename or a method added on one
side only leaves the other side calling nothing: the app then dies on its first native call
with UnsatisfiedLinkError. This reads both sides and compares them.
"""

import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
JNI = ROOT / "app" / "jni"
SRC = ROOT / "app" / "src"

DECLARATION = re.compile(
    r"^[ \t]*(?:(?:public|private|protected|static|final|synchronized|strictfp)[ \t]+)*"
    r"native[ \t]+[\w.$<>\[\], ?]+?[ \t]+(\w+)[ \t]*\(",
    re.M,
)
SYMBOL = re.compile(r"\bJava_(\w+)")


def mangle(name):
    """The JNI name of a class, as the C side spells it."""
    out = []
    for c in name:
        if c == ".":
            out.append("_")
        elif c == "_":
            out.append("_1")
        elif c == "$":
            out.append("_00024")
        else:
            out.append(c)
    return "".join(out)


def java_files():
    return sorted(SRC.rglob("*.java"))


def package_of(text):
    found = re.search(r"^\s*package\s+([\w.]+)\s*;", text, re.M)
    return found.group(1) if found else ""


def declared_natives():
    """{symbol: (file, method)} for every native method the Java side declares."""
    found = {}
    for path in java_files():
        text = path.read_text(encoding="utf-8", errors="replace")
        if "native" not in text:
            continue
        package = package_of(text)
        cls = path.stem
        for method in DECLARATION.findall(text):
            symbol = "Java_%s_%s" % (mangle("%s.%s" % (package, cls) if package else cls), method)
            found[symbol] = (path, method)
    return found


def exported_symbols():
    """{symbol: file} for every JNI symbol the C side defines."""
    found = {}
    for path in sorted(JNI.glob("*.c")):
        text = path.read_text(encoding="utf-8", errors="replace")
        for symbol in SYMBOL.findall(text):
            found["Java_" + symbol] = path
    return found


class JniSymbolTest(unittest.TestCase):
    def test_every_native_method_has_its_symbol(self):
        exported = exported_symbols()
        missing = {
            symbol: where
            for symbol, where in declared_natives().items()
            if symbol not in exported
        }
        self.assertEqual(
            missing,
            {},
            "native methods with no JNI symbol: %s"
            % ", ".join("%s (%s)" % (s, w[0].relative_to(ROOT)) for s, w in missing.items()),
        )

    def test_every_symbol_belongs_to_a_native_method(self):
        declared = declared_natives()
        stray = {s: p for s, p in exported_symbols().items() if s not in declared}
        self.assertEqual(
            stray,
            {},
            "JNI symbols no native method declares: %s"
            % ", ".join("%s (%s)" % (s, p.relative_to(ROOT)) for s, p in stray.items()),
        )


if __name__ == "__main__":
    unittest.main()
