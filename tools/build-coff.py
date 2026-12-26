"""Incremental clang-cl builds for build-desktop.sh's Windows host objects."""
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import time
from functools import lru_cache


@lru_cache(maxsize=None)
def cached_stamp(path):
    return stamp(path)


def stamp(path):
    info = os.stat(path)
    return [info.st_size, info.st_mtime_ns]


def dependencies(depfile):
    # -MT obj gives a fixed target even on a drive-letter path. Clang uses
    # Make escaping for spaces and #, but Windows backslashes elsewhere.
    data = depfile.read_text(encoding="utf-8").replace("\\\n", " ")
    if not data.startswith("obj:"):
        raise ValueError("invalid clang dependency file")
    paths = re.findall(r"(?:\\ |[^\s])+", data[4:])
    if not paths:
        raise ValueError("empty clang dependency file")
    return {os.path.abspath(p.replace("\\ ", " ").replace("\\#", "#").replace("$$", "$")) for p in paths}


def current(obj, state, command):
    try:
        saved = json.loads(state.read_bytes())
        return (saved["command"] == command and saved["object"] == stamp(obj)
                and isinstance(saved["headers"], dict) and all(cached_stamp(p) == value for p, value in saved["headers"].items()))
    except (OSError, ValueError, KeyError, TypeError, AttributeError):
        return False


def main():
    compiler, directory, clean, edge, *args = sys.argv[1:]
    split = args.index("--")
    flags, sources = args[:split], args[split + 1:]
    out = Path(directory)
    environment = [os.environ.get(k) for k in ("INCLUDE", "CL", "_CL_", "CPATH", "C_INCLUDE_PATH")]
    names = []
    built = 0
    with tempfile.TemporaryDirectory(dir=out) as temp:
        work = Path(temp)
        for source in sources:
            src = Path(source).resolve()
            options = flags
            stem = src.parent.name + "_" + src.stem
            # Only this translation unit uses the Xbox identity switch.
            if edge == "1" and source == "core/src/appx/mg_appx_manifest.c":
                options = flags + ["/DMEGLER_XBOX_EDGE_IDENTITY=1"]
                stem += "_edge"
            obj = out / (stem + ".obj")
            state = obj.with_suffix(".deps.json")
            if obj.name in names:
                raise ValueError("duplicate COFF output: " + obj.name)
            names.append(obj.name)
            # desktop-stubs.py regenerates core_glue.c even when it is identical.
            command = [compiler, cached_stamp(compiler), environment, options, str(src),
                       hashlib.sha256(src.read_bytes()).hexdigest()]
            if clean != "1" and current(obj, state, command):
                continue
            depfile = work / (stem + ".d")
            tmp = work / obj.name
            started = time.time_ns()
            subprocess.run([compiler, *options, "/clang:-MD", "/clang:-MT", "/clang:obj",
                            "/clang:-MF", "/clang:" + str(depfile), "/Fo" + str(tmp), str(src)], check=True)
            headers = {p: cached_stamp(p) for p in dependencies(depfile) if Path(p) != src}
            # Don't cache a build whose inputs changed during compilation.
            stable = all(value[1] < started for value in headers.values()) and src.stat().st_mtime_ns < started
            tmp.replace(obj)
            metadata = {"command": command, "object": stamp(obj), "headers": headers if stable else None}
            pending = work / state.name
            pending.write_text(json.dumps(metadata), encoding="utf-8")
            pending.replace(state)
            built += 1
        # Only link the selected variant and sources still in the build.
        manifest = work / manifest_name(edge)
        manifest.write_bytes("".join(n + "\n" for n in names).encode())
        manifest.replace(out / manifest.name)
    print(f"COFF: {built} compiled, {len(names) - built} reused")


def manifest_name(edge):
    return "objects-edge.list" if edge == "1" else "objects.list"


if __name__ == "__main__":
    main()
