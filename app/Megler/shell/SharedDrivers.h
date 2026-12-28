#pragma once

#if defined(_M_ARM) || (defined(MEGLER_XBOX) && defined(_M_X64))
#include "shell/SharedDriverProbe.h"
#include "shell/HttpRange.h"
#include <mutex>

extern "C" void mg_win32_driver_loader(int (*open)(const wchar_t*, HMODULE*));

namespace megler::app::sharedDrivers {

// The signed package stores one lowercase SHA-256 per file in this fixed order.
// ARM32 can also ship Mesa alone. Never accept a path
// or a DLL name from the writable publisher cache.
inline constexpr const wchar_t* names[] = {
    L"libGLESv2.dll", L"libEGL.dll", L"libgallium_wgl.dll", L"libGLESv2_mesa.dll", L"libEGL_mesa.dll"
};
#if defined(_M_ARM)
inline constexpr char record[] = "ArmDrivers-v1.txt";
inline constexpr wchar_t cache[] = L"\\drivers\\arm\\";
#else
inline constexpr char record[] = "XboxDrivers-v1.txt";
inline constexpr wchar_t cache[] = L"\\drivers\\x64\\";
#endif

inline int indexOf(const wchar_t* name) {
    for (int i = 0; i < 5; ++i)
        if (!_wcsicmp(name, names[i])) return i;
    return -1;
}

inline std::wstring directory(const std::wstring& shared, const std::string& digest) {
    return shared + cache + widen(digest);
}

inline bool matches(const std::wstring& path, const std::string& digest) {
    return files::size(path) && httpRange::sha256OfFile(path) == digest;
}

inline bool publishFile(const std::wstring& install, const std::wstring& shared, const wchar_t* name, std::string& hashes) {
    if (shared.empty()) return false;
    const auto source = install + L"\\" + name;
    const auto digest = httpRange::sha256OfFile(source);
    if (digest.size() != 64 || !files::size(source)) return false;
    const auto folder = directory(shared, digest);
    const auto path = folder + L"\\" + name;
    if (!matches(path, digest)) {
        if (!files::makeDirectories(folder)) return false;
        const auto id = winrt::Windows::Foundation::GuidHelper::CreateNewGuid();
        const auto temp = folder + L"\\" + std::wstring(winrt::to_hstring(id)) + L".part";
        // Publish only a complete file. Another packager can win the race.
        if (!files::copy(source, temp) || !matches(temp, digest) || !files::move(temp, path))
            files::remove(temp);
        if (!matches(path, digest)) return false;
        shellLog::write("shared-files: published " + narrow(path));
    }
    hashes += digest;
    return true;
}

inline bool publish(const std::wstring& install, const std::wstring& shared, bool mesa, std::string& hashes) {
    int first = 0;
#if defined(_M_ARM)
    if (!files::exists(install + L"\\libGLESv2.dll") && !files::exists(install + L"\\libEGL.dll")) {
        if (!mesa) return false;
        first = 2;
    }
#endif
    for (int i = first; i < (mesa ? 5 : 2); ++i)
        if (!publishFile(install, shared, names[i], hashes)) return false;
    return true;
}

inline const std::string& manifest() {
    static const std::string value = [] {
        std::string text;
#if !defined(_M_ARM)
        if (!platform::isXbox()) return text;
#endif
        if (appPackage::isSingleApp() &&
            files::read(platform::installDirectory() + L"\\" + widen(record), text) &&
            (text.size() == 128 || text.size() == 320
#if defined(_M_ARM)
             || text.size() == 192
#endif
            ) &&
            text.find_first_not_of("0123456789abcdef") == std::string::npos) return text;
        return std::string{};
    }();
    return value;
}

inline std::string digestFor(int i) {
    const auto& hashes = manifest();
    // A three-hash record contains only Gallium and the two Mesa front ends.
    if (hashes.size() == 192) i -= 2;
    if (i < 0 || hashes.size() < size_t(i + 1) * 64) return {};
    return hashes.substr(i * 64, 64);
}

inline std::wstring pathFor(int i) {
    const auto digest = digestFor(i);
    if (digest.empty()) return {};
    const auto shared = appPackage::sharedFolder();
    if (shared.empty()) return {};
    return directory(shared, digest) + L"\\" + names[i];
}

inline bool available(const wchar_t* name) {
    const int i = indexOf(name);
    if (i < 0 || manifest().empty()) return false;
    const auto path = pathFor(i);
    return !path.empty() && files::exists(path);
}

inline sharedDriverProbe::Probe::Load libraryLoader() {
    using Probe = sharedDriverProbe::Probe;
    auto kernel = GetModuleHandleW(L"kernelbase.dll");
    if (!kernel) kernel = GetModuleHandleW(L"kernel32.dll");
    return kernel ? reinterpret_cast<Probe::Load>(reinterpret_cast<void*>(GetProcAddress(kernel, "LoadLibraryExW"))) : nullptr;
}

inline HMODULE verifiedLoad(int i, const std::wstring& path, const std::string& digest, sharedDriverProbe::Probe::Load load) {
    using Probe = sharedDriverProbe::Probe;
    sharedDriverProbe::File pinned(path);
    if (pinned.h == INVALID_HANDLE_VALUE || !matches(path, digest)) {
        shellLog::write("shared-drivers: missing or invalid " + narrow(path) + ". Update the app in Megler.");
        SetLastError(ERROR_INVALID_DATA);
        return nullptr;
    }
    auto module = load(path.c_str(), nullptr, 0);
    if (!module) {
        const DWORD error = GetLastError();
        shellLog::write("shared-drivers: load failed " + narrow(path) + " Win32=" + std::to_string(error));
        SetLastError(error);
        return nullptr;
    }
    if (_wcsicmp(Probe::location(module).c_str(), path.c_str()) ||
        (i != 2 && !GetProcAddress(module, i == 0 || i == 3 ? "glGetString" : "eglGetDisplay"))) {
        FreeLibrary(module);
        SetLastError(ERROR_INVALID_DATA);
        return nullptr;
    }
    return module;
}

#if defined(_M_ARM)
// Try the exact published files before omitting them from a phone package.
// Keep dependencies loaded until the entire family has passed, then release
// in reverse order. Do not mix new DLLs with an active renderer.
inline bool canShare(const std::wstring& shared, const std::string& hashes) {
    static std::mutex guard;
    static std::string tested[2];
    const std::lock_guard<std::mutex> lock(guard);
    const auto load = libraryLoader();
    if (!load) return false;
    const int first = hashes.size() == 192 ? 2 : 0;
    const int end = hashes.size() == 128 ? 2 : 5;
    for (int start = first; start < end; start = start == 0 ? 2 : 5) {
        const int count = start == 0 ? 2 : 3;
        auto& passed = tested[start == 0 ? 0 : 1];
        const auto family = hashes.substr((start - first) * 64, count * 64);
        if (family == passed) continue;
        struct Modules {
            HMODULE handles[3]{};
            ~Modules() {
                for (int j = 2; j >= 0; --j)
                    if (handles[j]) FreeLibrary(handles[j]);
            }
        } modules;
        for (int j = 0; j < count; ++j) {
            const int i = start + j;
            if (GetModuleHandleW(names[i])) {
                shellLog::write("shared-drivers: already loaded, retry packaging after restart: " + narrow(names[i]));
                return false;
            }
            const auto digest = family.substr(j * 64, 64);
            const auto path = directory(shared, digest) + L"\\" + names[i];
            modules.handles[j] = verifiedLoad(i, path, digest, load);
            if (!modules.handles[j]) return false;
        }
        passed = family;
        shellLog::write(start == 0 ? "shared-drivers: ARM32 ANGLE preflight passed" : "shared-drivers: ARM32 Mesa preflight passed");
    }
    return true;
}
#endif

// Keep a single process-lifetime reference. All shared handles are borrowed.
// The writable dependency directory stays out of DLL search.
inline HMODULE acquire(int wanted) {
    static std::mutex mutex;
    static HMODULE held[5]{};
    const std::lock_guard<std::mutex> lock(mutex);
    const auto load = libraryLoader();
    if (!load) return nullptr;
    for (int i = wanted < 2 ? 0 : 2; i <= wanted; ++i) {
        if (held[i]) continue;
        const auto path = pathFor(i);
        if (path.empty()) return nullptr;
        held[i] = verifiedLoad(i, path, digestFor(i), load);
        if (!held[i]) return nullptr;
        shellLog::write("shared-drivers: loaded " + narrow(path));
    }
    return held[wanted];
}

inline int openDriver(const wchar_t* name, HMODULE* out) noexcept {
    const int i = indexOf(name);
    if (i < 0) return 0;
    *out = nullptr;
    try {
        if (manifest().empty()) return 0;
        *out = acquire(i);
    } catch (...) {
        SetLastError(ERROR_GEN_FAILURE);
    }
    return 1;
}

inline HMODULE open(const wchar_t* name, bool* borrowed = nullptr) {
    HMODULE module = nullptr;
    if (!openDriver(name, &module)) return LoadPackagedLibrary(name, 0);
    if (borrowed) *borrowed = true;
    return module;
}

} // namespace megler::app::sharedDrivers
#else
namespace megler::app::sharedDrivers {
inline bool available(const wchar_t*) { return false; }
inline HMODULE open(const wchar_t* name, bool* = nullptr) { return LoadPackagedLibrary(name, 0); }
} // namespace megler::app::sharedDrivers
#endif
