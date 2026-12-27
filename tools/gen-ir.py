#!/usr/bin/env python3
"""Writes core/framework/src/com/android/internal/R.java: the platform's resource ids, the internal ones too, as the platform's
resource table that Megler ships has them (framework-res.apk of Android 9, which tools/dvm-android-root.sh puts in the
Android root and Resources reads as the core's APK 1); and core/framework/src/megler/IR.java, a short name of it.

    python tools/gen-ir.py [framework-res.apk [folder of Android 9's boot DEX files]]

It has the platform's name because apps ask for it by that: com.android.internal.R$dimen's status_bar_height, read by
reflection, is the height an app leaves for the status bar on every Android there was. And the platform's own classes, which the
overlay takes from AOSP, are written against it.

The numbers must be that table's: an internal resource's number differs from one Android release to the next, and a
number from another release names another resource there or none (megler.IR was once made from a newer release's
framework-res: DecorView's title frame, TabActivity's tab_content and Html's unknown_image named nothing, and
android:id/search_src_text was another resource's number).

Each type of the table is a nested class, each resource an int named as the resource with every character Java does
not take in a name ('.', '-') as '_'; the first of two that come to one name keeps it. A resource whose name is a Java
keyword (id/default) is left out. The table's private attributes (^attr-private) are among the attributes, as the platform's
class has them. R.styleable is android.R's, whose arrays hold the private attributes already (tools/compat/styleables.py), and
the index constants of those, out of the platform's framework.dex.
The table is read with aapt2 ("dump resources") from the SDK's build-tools 29.0.3 (MEGLER_ANDROID_SDK, else the user's
Documents folder), as tools/dvm-android-root.sh cuts it.
"""
import os
import re
import subprocess
import sys

KEYWORDS = set("""abstract assert boolean break byte case catch char class const continue default do double else enum extends
final finally float for goto if implements import instanceof int interface long native new package private protected public
return short static strictfp super switch synchronized this throw throws transient try void volatile while true false null
_""".split())

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "core", "framework", "src", "com", "android", "internal", "R.java")
SHORT = os.path.join(ROOT, "core", "framework", "src", "megler", "IR.java")
sys.path.insert(0, os.path.join(ROOT, "tools", "compat"))


def aapt2():
    sdk = os.environ.get("MEGLER_ANDROID_SDK") or os.path.join(os.environ.get("USERPROFILE", os.path.expanduser("~")), "Documents")
    for name in ("aapt2.exe", "aapt2"):
        p = os.path.join(sdk, "build-tools", "29.0.3", name)
        if os.path.isfile(p):
            return p
    sys.exit("no aapt2 in %s/build-tools/29.0.3 (MEGLER_ANDROID_SDK)" % sdk)


def private_indices(boot):
    """The constants of com.android.internal.R.styleable that android.R.styleable has not."""
    import styleables
    found = []
    for name in ("Landroid/R$styleable;", "Lcom/android/internal/R$styleable;"):
        styleables.TARGET = name
        found.append(styleables.platform(boot)[1])
    (public_arrays, public), (arrays, constants) = found
    if arrays != public_arrays:
        sys.exit("com.android.internal.R.styleable's arrays are not android.R.styleable's in %s" % boot)
    return {name: value for name, value in constants.items() if public.get(name) != value}


def write(path, lines):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        f.write("\n".join(lines) + "\n")


def main():
    apk = sys.argv[1] if len(sys.argv) > 1 else os.path.join(ROOT, "build", "android9", "system", "framework", "framework-res.apk")
    if not os.path.isfile(apk):
        sys.exit("no %s (tools/android9-unpack.sh puts it there)" % apk)
    boot = sys.argv[2] if len(sys.argv) > 2 else os.path.join(ROOT, "build", "android9", "boot")
    dump = subprocess.run([aapt2(), "dump", "resources", apk], capture_output=True, text=True, encoding="utf-8", errors="replace", check=True).stdout
    types = {}
    for m in re.finditer(r"^\s+resource 0x([0-9a-f]{8}) ([\w^-]+)/(\S+)", dump, re.M):
        value, kind, name = int(m.group(1), 16), m.group(2), m.group(3)
        if value >> 24 != 0x01:
            continue
        if kind == "^attr-private":
            kind = "attr"
        elif kind.startswith("^"):
            continue
        field = re.sub(r"[^A-Za-z0-9_]", "_", name)
        if field in KEYWORDS or field[0].isdigit():
            continue
        entries = types.setdefault(kind, {})
        if field not in entries:
            entries[field] = value
    if not types.get("id") or not types.get("style"):
        sys.exit("aapt2 said no ids or styles of %s" % apk)
    lines = ["// Generated by tools/gen-ir.py from the platform's resource table Megler ships (Android 9's framework-res.apk);",
             "// do not edit.", "package com.android.internal;", "", "public final class R {", "    public R() {}"]
    for kind in sorted(types):
        lines.append("    public static class %s {" % kind)
        for field, value in sorted(types[kind].items(), key=lambda kv: kv[1]):
            lines.append("        public static final int %s = 0x%08x;" % (field, value))
        lines.append("    }")
    lines.append("    /** android.R's arrays and index constants, and those of the attributes that are not public. */")
    lines.append("    public static class styleable extends android.R.styleable {")
    for field, value in sorted(private_indices(boot).items()):
        lines.append("        public static final int %s = %d;" % (field, value))
    lines.append("    }")
    lines.append("}")
    write(OUT, lines)
    write(SHORT, ["// Generated by tools/gen-ir.py; do not edit.", "package megler;", "",
                  "/** The short name of com.android.internal.R, the platform's resources with those that are not public. */", "public final class IR {"]
          + ["    public static class %s extends com.android.internal.R.%s {}" % (kind, kind) for kind in sorted(types)] + ["}"])
    print("%s: %d types, %d resources" % (os.path.relpath(OUT, ROOT), len(types), sum(len(v) for v in types.values())))


if __name__ == "__main__":
    main()
