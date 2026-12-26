#!/usr/bin/env python3
"""The names an ARM64 core asks of its host that the translator does not bind.

    python tools/arm64-translation/unbound.py build/desktop-arm64/app/megler-core.so [llvm-nm]

The translator stops at a call of such a name ("Unbound ARM64 import ..."), so after the core has gained host functions
this says which are to be bound in core_bridge.cpp and its neighbours before the DLL is built again. A name is taken as
bound where the translator's sources have it in quotes, as they give every one of them, in a loop's list too, or in one
of their macros for the C library's mathematics. (tools/build-desktop.sh arm64 core builds the core.)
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
    text = ""
    for path in glob.glob(os.path.join(here, "*.cpp")) + glob.glob(os.path.join(here, "*.h")):
        with open(path, encoding="utf-8") as f:
            text += f.read()
    quoted = set(re.findall(r'"([A-Za-z_][A-Za-z0-9_]*)"', text))
    for name in re.findall(r"\bMEGLER_MATH_[A-Z]+\((\w+)\);", text):
        quoted |= {name, name + "f"}
    missing = [name for name in asked if name not in quoted]
    for name in missing:
        print(name)
    print("%d names asked, %d bound, %d not" % (len(asked), len(asked) - len(missing), len(missing)), file=sys.stderr)
    return 1 if missing else 0


if __name__ == "__main__":
    sys.exit(main())
