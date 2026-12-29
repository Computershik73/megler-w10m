"""Build only the Release x64 ARM64 translator DLL with a cached Dynarmic SDK."""
import argparse
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile


ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "tools/arm64-translation"
OUT = ROOT / "build/arm64-probe/Release"
DLL = "megler-arm64-runtime.dll"


def toolchain():
    vswhere = Path(os.environ["ProgramFiles(x86)"]) / "Microsoft Visual Studio/Installer/vswhere.exe"
    vs = subprocess.check_output([
        vswhere, "-latest", "-products", "*", "-requires", "Microsoft.VisualStudio.Component.VC.Tools.x86.x64",
        "-property", "installationPath", "-utf8"
    ], encoding="utf-8-sig").strip()
    if not vs:
        sys.exit("Install Visual Studio with MSVC x64 and the Windows SDK.")
    setup = Path(vs) / "VC/Auxiliary/Build"
    output = subprocess.check_output(
        [os.environ["COMSPEC"], "/d", "/u", "/c", "call vcvars64.bat >nul && set"],
        cwd=setup, encoding="utf-16-le")
    env = dict(line.split("=", 1) for line in output.splitlines() if "=" in line and not line.startswith("="))
    tools = Path(env["VCToolsInstallDir"]) / "bin/Hostx64/x64"
    print("MSVC:", tools, flush=True)
    return tools, env


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="check prerequisites without compiling")
    parser.add_argument("--sdk", type=Path, default=os.environ.get("MEGLER_ARM64_SDK") or
                        Path(os.environ["LOCALAPPDATA"]) / "Megler/arm64-sdk/x64-release")
    parser.add_argument("--core", type=Path, help="ARM64 ELF to audit instead of the staged Xbox core")
    args = parser.parse_args()
    sdk = args.sdk.resolve()
    print("Dynarmic SDK:", sdk, flush=True)
    libs = [sdk / "lib" / (name + ".lib") for name in ("dynarmic", "fmt", "mcl", "Zydis", "Zycore")]
    sources = [(SRC / line.strip()).resolve() for line in
               (SRC / "core-sources.txt").read_text().splitlines() if line.strip()]
    runtime = SRC / "runtime_api.cpp"
    tools, env = toolchain()
    cl, link, dumpbin = (tools / name for name in ("cl.exe", "link.exe", "dumpbin.exe"))
    for path in [cl, link, dumpbin, sdk / "include/dynarmic/interface/A64/a64.h", runtime, *libs, *sources]:
        if not path.is_file():
            sys.exit(f"Missing {path}. See tools/arm64-translation/README.md.")
    core = args.core or ROOT / "build/appx-xbox-x64/stage/megler-core-arm64.so"
    if args.core or core.exists():
        nm = shutil.which("llvm-nm") or Path(os.environ["ProgramFiles"]) / "LLVM/bin/llvm-nm.exe"
        subprocess.run([sys.executable, SRC / "unbound.py", core, nm], check=True)
    else:
        print("No staged Xbox core. Skipping import audit.")
    abi = re.search(r"#define\s+MEGLER_ARM64_LAUNCH_ABI\s+(\d+)",
                    (ROOT / "core/include/megler_arm64_runtime.h").read_text()).group(1)
    symbol = "megler_arm64_execute_v" + abi
    print("Output:", OUT / DLL, flush=True)
    if args.check:
        return
    OUT.mkdir(parents=True, exist_ok=True)
    includes = [ROOT / "core/src", ROOT / "core/include", ROOT / "core/third_party/zlib", sdk / "include"]
    flags = [cl, "/nologo", "/c", "/O2", "/MT", "/DNDEBUG", "/DWIN32", "/D_WINDOWS",
             "/DWINAPI_FAMILY=WINAPI_FAMILY_APP", *("/I" + str(p) for p in includes)]
    with tempfile.TemporaryDirectory(dir=OUT.parent, prefix="dll-") as folder:
        def run(cmd):
            subprocess.run(cmd, cwd=folder, env=env, check=True)

        run(flags + [s for s in sources if s.suffix == ".c"])
        cpp = flags + ["/MP", "/EHsc", "/std:c++20"]
        run(cpp + [s for s in sources if s.suffix == ".cpp"])
        run(cpp + ["/DMEGLER_ARM64_EXPORTS", runtime])
        objects = [s.stem + ".obj" for s in sources + [runtime]]
        run([link, "/nologo", "/DLL", "/MACHINE:X64", "/OUT:" + DLL, *objects, *libs,
             "WindowsApp.lib", "bcrypt.lib", "ws2_32.lib", "iphlpapi.lib", "kernel32.lib",
             "user32.lib", "gdi32.lib", "winspool.lib", "shell32.lib", "ole32.lib",
             "oleaut32.lib", "uuid.lib", "comdlg32.lib", "advapi32.lib"])
        dll = Path(folder) / DLL
        exports = subprocess.check_output([dumpbin, "/exports", dll], env=env)
        for required in (symbol, "megler_arm64_execute_host_v" + abi):
            if required.encode() not in exports.split():
                sys.exit("Missing DLL export " + required)
        dll.replace(OUT / DLL)
    print("Built", DLL, "with", symbol)


if __name__ == "__main__":
    try:
        main()
    except (OSError, subprocess.CalledProcessError) as error:
        sys.exit(str(error))
