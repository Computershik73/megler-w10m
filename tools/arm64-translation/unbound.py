#!/usr/bin/env python3
"""The names an ARM64 core asks of its host that the translator does not bind.

    python tools/arm64-translation/unbound.py build/desktop-arm64/app/megler-core.so [llvm-nm]

Static coverage only. Recognizes binding calls, grouped names, math macros and
ELF data slots. An explicit unsupported result still counts as a handled import.
"""
import glob
import os
import re
import subprocess
import sys


def main():
    if len(sys.argv) not in (2, 3):
        sys.exit(__doc__)
    here = os.path.dirname(os.path.abspath(__file__))
    nm = sys.argv[2] if len(sys.argv) == 3 else r"C:\Program Files\LLVM\bin\llvm-nm.exe"
    out = subprocess.run([nm, "-D", "--undefined-only", sys.argv[1]], capture_output=True, text=True, check=True).stdout
    asked = sorted({line.split()[-1].split("@")[0] for line in out.splitlines() if line.strip()})
    if not asked:
        sys.exit("no undefined names in " + sys.argv[1])
    handled = bound_names(here)
    missing = [name for name in asked if name not in handled]
    for name in missing:
        print(name)
    print("%d imports, %d handled in source, %d missing" % (len(asked), len(asked) - len(missing), len(missing)), file=sys.stderr)
    return 1 if missing else 0


def bound_names(here):
    text = ""
    for path in glob.glob(os.path.join(here, "*.cpp")) + glob.glob(os.path.join(here, "*.h")):
        if os.path.basename(path) in ("probe.cpp", "media_probe_host.cpp"):
            continue
        with open(path, encoding="utf-8") as f:
            text += "\n" + f.read()
    text = re.sub(r"//[^\n]*|/\*.*?\*/", "", text, flags=re.S)
    quoted = set(re.findall(r'\b(?:bind\w*|extra_math)\("(\w+)"', text))
    quoted.update(re.findall(r'extra_math\("\w+",\s*"(\w+)"', text))
    quoted.update(re.findall(r'\{"(\w+)",\s*Class::', text))
    for names in re.findall(r'for\s*\([^:()]+:\s*\{([^}]+)\}\s*\)\s*\{?\s*imports\.bind\w*\(', text):
        quoted.update(re.findall(r'"(\w+)"', names))
    quoted.update(re.findall(r'name == "(stdout|stderr)"', text))
    math_list = os.path.join(here, "../../core/src/host/win32/mg_crt_math.inc")
    with open(math_list, encoding="utf-8") as entries:
        math_text = entries.read()
    for name in re.findall(r"^MEGLER_MATH_(?:UNARY|BINARY|TERNARY)\((\w+)\)$", math_text, re.M):
        quoted |= {name, name + "f"}
    return quoted


if __name__ == "__main__":
    sys.exit(main())
