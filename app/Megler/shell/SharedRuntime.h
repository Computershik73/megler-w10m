#pragma once

#if defined(MEGLER_XBOX) && defined(_M_X64)
#include "shell/SharedDrivers.h"

namespace megler::app::sharedRuntime {

// Fixed order in the signed app package. Only translated apps need the last two.
enum Part { nativeCore, translator, translatedCore };
inline constexpr const wchar_t* names[] = {
    L"megler-core.so", L"megler-arm64-runtime.dll", L"megler-core-arm64.so"
};
inline constexpr char record[] = "XboxRuntime-v1.txt";

inline bool excluded(const std::wstring& name) {
    for (const auto* part : names)
        if (!_wcsicmp(name.c_str(), part)) return true;
    return !_wcsicmp(name.c_str(), widen(record).c_str());
}

inline bool publish(const std::wstring& install, const std::wstring& shared, bool arm64, std::string& hashes) {
    for (int i = 0; i < (arm64 ? 3 : 1); ++i)
        if (!sharedDrivers::publishFile(install, shared, names[i], hashes)) return false;
    return true;
}

inline const std::string& manifest() {
    static const std::string value = [] {
        std::string text;
        if (platform::isXbox() && appPackage::isSingleApp() &&
            files::read(platform::installDirectory() + L"\\" + widen(record), text) &&
            (text.size() == 64 || text.size() == 192) &&
            text.find_first_not_of("0123456789abcdef") == std::string::npos) return text;
        return std::string{};
    }();
    return value;
}

inline std::wstring pathFor(Part part) {
    const auto& hashes = manifest();
    const auto shared = appPackage::sharedFolder();
    if (shared.empty() || hashes.size() < 64u * (part + 1)) return {};
    return sharedDrivers::directory(shared, hashes.substr(part * 64, 64)) + L"\\" + names[part];
}

inline bool available(Part part) {
    const auto path = pathFor(part);
    return !path.empty() && files::exists(path);
}

// Keep the file open without write/delete sharing across verification and
// consumption. Both ELF loaders reopen the file by path for reading.
struct Verified {
    std::wstring path;
    winrt::file_handle pin;

    bool prepare(Part part) {
        path = pathFor(part);
        if (!path.empty()) {
            pin = winrt::file_handle{CreateFile2(path.c_str(), GENERIC_READ, FILE_SHARE_READ, OPEN_EXISTING, nullptr)};
            if (pin && sharedDrivers::matches(path, manifest().substr(part * 64, 64))) {
                shellLog::write("shared-runtime: verified " + narrow(path));
                return true;
            }
        }
        shellLog::writeNow("shared-runtime: missing or invalid " + narrow(names[part]) + ". Update this app in Megler.");
        return false;
    }
};

// The caller owns the reference, exactly as for LoadPackagedLibrary.
inline HMODULE loadTranslator() {
    Verified file;
    if (!file.prepare(translator)) {
        SetLastError(ERROR_INVALID_DATA);
        return nullptr;
    }
    using Probe = sharedDriverProbe::Probe;
    const auto load = sharedDrivers::libraryLoader();
    if (!load) return nullptr;
    HMODULE module = load(file.path.c_str(), nullptr, 0);
    if (module && _wcsicmp(Probe::location(module).c_str(), file.path.c_str())) {
        FreeLibrary(module);
        SetLastError(ERROR_INVALID_DATA);
        return nullptr;
    }
    return module;
}

} // namespace megler::app::sharedRuntime
#endif
