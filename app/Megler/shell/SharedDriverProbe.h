#pragma once

#if defined(_M_X64) || defined(_M_ARM)
#include "shell/AppPackage.h"
#include "shell/Files.h"
#include "shell/Platform.h"
#include "shell/ShellLog.h"
#include "shell/Strings.h"
#include <cstring>
#include <vector>

extern "C" __declspec(dllimport) HMODULE WINAPI GetModuleHandleW(LPCWSTR);
extern "C" __declspec(dllimport) DWORD WINAPI GetModuleFileNameW(HMODULE, LPWSTR, DWORD);

namespace megler::app::sharedDriverProbe {

struct File {
    HANDLE h;
    explicit File(const std::wstring& path)
        : h(CreateFile2(path.c_str(), GENERIC_READ, FILE_SHARE_READ, OPEN_EXISTING, nullptr)) {}
    ~File() { if (h != INVALID_HANDLE_VALUE) CloseHandle(h); }
    File(const File&) = delete;
};

// Never load an arbitrary DLL supplied through the publisher folder. Keep the
// verified copy open without write/delete sharing until the loader returns.
inline bool identical(HANDLE source, HANDLE copy) {
    std::vector<char> a(65536), b(65536);
    for (;;) {
        DWORD n = 0, m = 0;
        if (!ReadFile(source, a.data(), DWORD(a.size()), &n, nullptr) ||
            !ReadFile(copy, b.data(), DWORD(b.size()), &m, nullptr)) return false;
        if (n != m || std::memcmp(a.data(), b.data(), n)) {
            SetLastError(ERROR_INVALID_DATA);
            return false;
        }
        if (!n) return true;
    }
}

struct Driver {
    const wchar_t* name;
    const char* symbol;
};

struct Probe {
    std::wstring report, install, folder;
    std::string lines;

    void log(const std::string& line) {
        lines += line + "\r\n";
        shellLog::writeNow("shared-drivers: " + line);
        if (!files::write(report, lines))
            shellLog::write("shared-drivers: report write failed, see megler.log");
    }

    static std::wstring location(HMODULE module) {
        std::wstring path(32768, L'\0');
        const DWORD n = GetModuleFileNameW(module, path.data(), DWORD(path.size()));
        if (!n || n >= path.size()) return {};
        path.resize(n);
        if (path.compare(0, 4, L"\\\\?\\") == 0) path.erase(0, 4);
        return path;
    }

    using Load = HMODULE(WINAPI*)(LPCWSTR, HANDLE, DWORD);
    bool test(const Driver& driver, Load load, HMODULE& module) {
        const std::wstring source = install + L"\\" + driver.name;
        const std::wstring dest = folder + L"\\" + driver.name;
        const auto name = narrow(driver.name);
        const auto fail = [&](const char* step, DWORD code) {
            log(name + " FAIL " + step + " Win32=" + std::to_string(code));
            return false;
        };
        if (auto prior = GetModuleHandleW(driver.name)) {
            log(name + " INCONCLUSIVE already loaded: " + narrow(location(prior)));
            return false;
        }
        if (!files::copy(source, dest)) return fail("copy from package", GetLastError());
        File original(source);
        if (original.h == INVALID_HANDLE_VALUE) return fail("open original", GetLastError());
        File copy(dest);
        if (copy.h == INVALID_HANDLE_VALUE) return fail("open shared copy", GetLastError());
        if (!identical(original.h, copy.h)) return fail("verify shared copy", GetLastError());
        log(name + " verified, loading " + narrow(dest));
        // Absolute path for this DLL. Do not add the writable directory to
        // the dependency search path. Load the known dependencies first.
        module = load(dest.c_str(), nullptr, 0);
        if (!module) return fail("LoadLibraryExW", GetLastError());
        const auto actual = location(module);
        if (actual.empty()) return fail("GetModuleFileNameW", GetLastError());
        if (_wcsicmp(actual.c_str(), dest.c_str())) {
            log(name + " INCONCLUSIVE loaded elsewhere: " + narrow(actual));
            return false;
        }
        if (driver.symbol && !GetProcAddress(module, driver.symbol))
            return fail(driver.symbol, GetLastError());
        log(name + " PASS " + narrow(actual));
        return true;
    }

    template<size_t N>
    void family(const char* name, const Driver (&drivers)[N], Load load) {
        struct Modules {
            HMODULE handles[N]{};
            ~Modules() {
                for (size_t i = N; i; --i)
                    if (handles[i - 1]) FreeLibrary(handles[i - 1]);
            }
        };
        bool ok = true;
        {
            Modules modules;
            for (size_t i = 0; i < N; ++i)
                if (!test(drivers[i], load, modules.handles[i])) ok = false;
        }
        log(std::string(name) + (ok ? " PASS" : " NOT CONFIRMED"));
        for (const auto& driver : drivers) {
            const auto path = folder + L"\\" + driver.name;
            if (files::exists(path) && !files::remove(path))
                log("Cleanup failed: " + narrow(path));
        }
    }
};

inline void run() noexcept {
    try {
        const auto local = platform::localStateDirectory();
        const auto flag = local + L"\\flags\\shared-drivers-probe.txt";
        if (local.empty() || !files::exists(flag)) return;
        // Consume before entering any driver so a crash cannot cause a boot loop.
        if (!files::remove(flag)) {
            shellLog::writeNow("shared-drivers: could not consume flag, skipping");
            return;
        }
        Probe probe{local + L"\\shared-drivers-probe.txt", platform::installDirectory(), {}, {}};
        probe.log("Starting publisher DLL probe from " + narrow(probe.install));
        const auto shared = appPackage::sharedFolder();
        if (shared.empty() || probe.install.empty()) return probe.log("Missing publisher or package folder");
        auto kernel = GetModuleHandleW(L"kernelbase.dll");
        if (!kernel) kernel = GetModuleHandleW(L"kernel32.dll");
        const auto load = kernel ? reinterpret_cast<Probe::Load>(reinterpret_cast<void*>(
            GetProcAddress(kernel, "LoadLibraryExW"))) : nullptr;
        if (!load) return probe.log("LoadLibraryExW unavailable");
        const auto id = winrt::Windows::Foundation::GuidHelper::CreateNewGuid();
        probe.folder = shared + L"\\driver-probe-" + std::wstring(winrt::to_hstring(id));
        if (!CreateDirectoryW(probe.folder.c_str(), nullptr)) {
            const DWORD code = GetLastError();
            return probe.log("Cannot create shared directory Win32=" + std::to_string(code));
        }
        const Driver angle[] = {{L"libGLESv2.dll", "glGetString"}, {L"libEGL.dll", "eglGetDisplay"}};
        const Driver mesa[] = {{L"libgallium_wgl.dll", nullptr}, {L"libGLESv2_mesa.dll", "glGetString"},
                               {L"libEGL_mesa.dll", "eglGetDisplay"}};
        if (files::exists(probe.install + L"\\libGLESv2.dll")) probe.family("ANGLE", angle, load);
        else probe.log("ANGLE absent from package");
        if (files::exists(probe.install + L"\\libgallium_wgl.dll")) probe.family("Mesa", mesa, load);
        else probe.log("Mesa absent from package");
        if (!RemoveDirectoryW(probe.folder.c_str()))
            probe.log("Could not remove probe folder: " + narrow(probe.folder));
        probe.log("Finished. Load and export checks only. Restart before playing.");
    } catch (...) {
        shellLog::writeNow("shared-drivers: probe interrupted by exception");
    }
}

} // namespace megler::app::sharedDriverProbe
#endif
