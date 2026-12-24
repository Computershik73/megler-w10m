#include "pch.h"

#include "shell/BundledApks.h"

#include "megler.h"
#include "library/Library.h"
#include "shell/AppPackage.h"
#include "shell/Files.h"
#include "shell/Platform.h"
#include "shell/ShellLog.h"
#include "shell/Strings.h"

#include <bcrypt.h>

#include <algorithm>

namespace megler::app::bundledApks {

namespace {

constexpr uint32_t kEnd = 65536;
constexpr uint32_t kPage = 4096;

std::mutex gProgressMutex;
Progress gProgress;
std::atomic<bool> gCopying{false};

/// The copies copy() made whole in this run, which the check (check) need not read again.
std::mutex gMadeMutex;
std::vector<std::wstring> gMade;

std::wstring lowered(std::wstring path) {
    for (wchar_t& c : path) c = wchar_t(towlower(c));
    return path;
}

void madeWhole(const std::wstring& path) {
    std::lock_guard<std::mutex> lock(gMadeMutex);
    gMade.push_back(lowered(path));
}

bool madeThisRun(const std::wstring& path) {
    const std::wstring wanted = lowered(path);
    std::lock_guard<std::mutex> lock(gMadeMutex);
    return std::find(gMade.begin(), gMade.end(), wanted) != gMade.end();
}

/// The bytes free on the disk of the folder `path` is in; UINT64_MAX when Windows does not say.
uint64_t freeFor(const std::wstring& path) {
    ULARGE_INTEGER room = {};
    const size_t slash = path.find_last_of(L'\\');
    return slash != std::wstring::npos && GetDiskFreeSpaceExW(path.substr(0, slash).c_str(), &room, nullptr, nullptr) ? room.QuadPart : UINT64_MAX;
}

std::string seconds(ULONGLONG ms) { return format("%.1f s", double(ms) / 1000.0); }

bool endsWith(const std::wstring& s, const wchar_t* tail) {
    const size_t n = wcslen(tail);
    return s.size() >= n && _wcsicmp(s.c_str() + s.size() - n, tail) == 0;
}

/// The package's APKs the library lists: its id of each, and where the package has it.
const struct {
    const char* id;
    const wchar_t* file;
    bool offered; // once, at a first start; Android's Settings are listed where they are installed (ui/AndroidSettings.cpp)
} kListed[] = {
    {"bitgapps-PrebuiltGmsCore.apk", L"bitgapps\\PrebuiltGmsCore.apk", true},
    {"bitgapps-Phonesky.apk", L"bitgapps\\Phonesky.apk", true},
    {"platform-AndroidSettings.apk", L"platform-apps\\AndroidSettings.apk", false},
};

/// The package's Google APKs, bitgapps\*.apk.
std::vector<std::wstring> originals() {
    const std::wstring folder = platform::installDirectory() + L"\\bitgapps";
    std::vector<std::wstring> out;
    for (const auto& name : files::list(folder, L"*.apk"))
        if (endsWith(name, L".apk")) out.push_back(folder + L"\\" + name);
    return out;
}

/// How many of the last 64 KB of two files of one size differ, as the disk holds them; -1 when they are not of one size or
/// cannot be read.
int differingAtEnd(const std::wstring& a, const std::wstring& b) {
    files::DiskFile x(a), y(b);
    if (!x.isOpen() || !y.isOpen() || x.size() != y.size() || x.size() == 0) return -1;
    // (From a page's start: the disk is read in whole sectors.)
    const uint64_t size = x.size(), from = size > kEnd ? (size - kEnd) & ~uint64_t(kPage - 1) : 0;
    const uint32_t n = uint32_t(size - from);
    std::vector<char> p(n), q(n);
    if (!x.read(from, p.data(), n) || !y.read(from, q.data(), n)) return -1;
    int differ = 0;
    for (uint32_t i = n > kEnd ? n - kEnd : 0; i < n; i++) differ += p[i] != q[i];
    return differ;
}

std::wstring originalAmong(const std::vector<std::wstring>& originals, const std::wstring& path) {
    const uint64_t size = files::size(path);
    if (!size) return {};
    for (const auto& original : originals) {
        if (files::size(original) != size) continue;
        const int differ = differingAtEnd(original, path);
        if (differ >= 0 && differ <= 64) return original;
    }
    return {};
}

/// A path as the log says it: the shared folder as "shared", LocalState as "LocalState", the package's folder as "package".
std::string shown(const std::wstring& path, const std::wstring& shared) {
    const std::pair<std::wstring, const char*> roots[] = {
        {shared, "shared"}, {platform::localStateDirectory(), "LocalState"}, {platform::installDirectory(), "package"}};
    for (const auto& [root, name] : roots)
        if (!root.empty() && path.size() > root.size() && _wcsnicmp(path.c_str(), root.c_str(), root.size()) == 0 && path[root.size()] == L'\\')
            return name + narrow(path.substr(root.size()));
    return narrow(path);
}

std::string base64url(const unsigned char* p, size_t n) {
    static const char digits[] = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
    std::string out;
    for (size_t i = 0; i < n; i += 3) {
        const uint32_t v = uint32_t(p[i]) << 16 | (i + 1 < n ? uint32_t(p[i + 1]) << 8 : 0) | (i + 2 < n ? uint32_t(p[i + 2]) : 0);
        out += digits[v >> 18 & 63];
        out += digits[v >> 12 & 63];
        if (i + 1 < n) out += digits[v >> 6 & 63];
        if (i + 2 < n) out += digits[v & 63];
    }
    return out;
}

std::string hex(const unsigned char* p, size_t n) {
    std::string out;
    for (size_t i = 0; i < n; i++) out += format("%02x", unsigned(p[i]));
    return out;
}

/// A file's SHA-1 as Google Play Store gives its own APK's (URL-safe Base64, unpadded: "SU: Cannot patch ..., bad base file
/// hash, expect ... actual ..."), and its SHA-256 in hex, of its bytes as the disk holds them; "?" for what could not be had.
std::pair<std::string, std::string> digestsOf(const std::wstring& path) {
    files::DiskFile file(path);
    BCRYPT_ALG_HANDLE algorithms[2] = {};
    BCRYPT_HASH_HANDLE hashes[2] = {};
    const wchar_t* const names[2] = {BCRYPT_SHA1_ALGORITHM, BCRYPT_SHA256_ALGORITHM};
    bool ok = file.isOpen();
    for (int i = 0; i < 2 && ok; i++)
        ok = BCRYPT_SUCCESS(BCryptOpenAlgorithmProvider(&algorithms[i], names[i], nullptr, 0)) &&
             BCRYPT_SUCCESS(BCryptCreateHash(algorithms[i], &hashes[i], nullptr, 0, nullptr, 0, 0));
    std::vector<char> buffer(files::DiskFile::chunk);
    for (uint64_t at = 0; ok && at < file.size(); at += files::DiskFile::chunk) {
        const uint32_t n = uint32_t(std::min<uint64_t>(files::DiskFile::chunk, file.size() - at));
        ok = file.read(at, buffer.data(), n);
        for (int i = 0; i < 2 && ok; i++) ok = BCRYPT_SUCCESS(BCryptHashData(hashes[i], reinterpret_cast<PUCHAR>(buffer.data()), n, 0));
    }
    unsigned char sha1[20] = {}, sha256[32] = {};
    ok = ok && BCRYPT_SUCCESS(BCryptFinishHash(hashes[0], sha1, sizeof(sha1), 0)) && BCRYPT_SUCCESS(BCryptFinishHash(hashes[1], sha256, sizeof(sha256), 0));
    for (int i = 0; i < 2; i++) {
        if (hashes[i]) BCryptDestroyHash(hashes[i]);
        if (algorithms[i]) BCryptCloseAlgorithmProvider(algorithms[i], 0);
    }
    if (!ok) return {"?", "?"};
    return {base64url(sha1, sizeof(sha1)), hex(sha256, sizeof(sha256))};
}

void sayDigests(const char* what, const std::wstring& path, const std::wstring& shared) {
    const auto [sha1, sha256] = digestsOf(path);
    shellLog::write(format("bundled apks: %s %s, %llu bytes: SHA-1 %s, SHA-256 %s", what, shown(path, shared).c_str(),
                           (unsigned long long)files::size(path), sha1.c_str(), sha256.c_str()));
}

/// Where `copy`, as the disk holds it, differs from `original`, said in the log under `label`: its first 16 differing bytes
/// one by one (where, the package's byte, the copy's, the bits that differ), then how many bytes and bits in all, how many of
/// those bytes are zeros in the copy, in how many pages of 4 KB, and whether each chunk that differed read alike three times
/// (a copy that reads otherwise each time is a reading's fault, not the file's). The copy's pages that differ go to `pages`
/// (each an 8-byte offset, then the page), 256 at most, for a PC to look at. The number of bytes that differ; -1 when either
/// file could not be read.
int64_t describe(const std::wstring& original, const std::wstring& copy, const std::string& label, const std::wstring& pages,
                 const std::wstring& shared) {
    files::DiskFile a(original), b(copy);
    if (!a.isOpen() || !b.isOpen() || a.size() != b.size()) return -1;
    const uint32_t chunk = files::DiskFile::chunk;
    std::vector<char> x(chunk), y(chunk), z(chunk);
    uint64_t bytes = 0, bits = 0, zeros = 0, pagesDiffering = 0, chunks = 0, unsteady = 0;
    std::string kept;
    unsigned said = 0, saved = 0;
    for (uint64_t at = 0; at < a.size(); at += chunk) {
        const uint32_t n = uint32_t(std::min<uint64_t>(chunk, a.size() - at));
        if (!a.read(at, x.data(), n) || !b.read(at, y.data(), n)) {
            shellLog::write(format("bundled apks: %s could not be read at %llu", label.c_str(), (unsigned long long)at));
            return -1;
        }
        if (!memcmp(x.data(), y.data(), n)) continue;
        chunks++;
        for (int again = 0; again < 2; again++) {
            if (!b.read(at, z.data(), n) || memcmp(y.data(), z.data(), n)) {
                unsteady++;
                break;
            }
        }
        for (uint32_t page = 0; page < n; page += kPage) {
            const uint32_t m = std::min(kPage, n - page);
            if (!memcmp(x.data() + page, y.data() + page, m)) continue;
            pagesDiffering++;
            if (saved < 256) {
                const uint64_t where = at + page;
                kept.append(reinterpret_cast<const char*>(&where), sizeof(where));
                kept.append(y.data() + page, m);
                kept.append(kPage - m, '\0');
                saved++;
            }
            for (uint32_t i = page; i < page + m; i++) {
                const unsigned diff = uint8_t(x[i] ^ y[i]);
                if (!diff) continue;
                bytes++;
                for (unsigned v = diff; v; v &= v - 1) bits++;
                zeros += y[i] == 0;
                if (said++ < 16)
                    shellLog::write(format("bundled apks: %s at %llu (0x%llx): %02x in the package's, %02x in the copy (bits %02x)", label.c_str(),
                                           (unsigned long long)(at + i), (unsigned long long)(at + i), unsigned(uint8_t(x[i])),
                                           unsigned(uint8_t(y[i])), diff));
            }
        }
    }
    if (bytes) {
        const bool written = files::write(pages, kept);
        const std::string steady = unsteady ? format("%llu of those chunks read otherwise when read again", (unsigned long long)unsteady)
                                            : std::string("each of those chunks read alike three times");
        shellLog::write(format("bundled apks: %s: %llu bytes differ (%llu bits; %llu of those bytes zeros in the copy) in %llu pages of 4 KB, "
                               "%llu chunks of 1 MB; %s, from the %s; the copy's pages that differ: %s",
                               label.c_str(), (unsigned long long)bytes, (unsigned long long)bits, (unsigned long long)zeros,
                               (unsigned long long)pagesDiffering, (unsigned long long)chunks, steady.c_str(),
                               b.uncached() ? "disk" : "cache (the disk could not be read past it)",
                               written ? shown(pages, shared).c_str() : "not written"));
    }
    return int64_t(bytes);
}

/// Where Megler keeps APKs: the library's copies, the apps' own (each folder of <shared>\apks\<identity>), and the services'.
std::vector<std::wstring> copiesIn(const std::wstring& library, const std::wstring& shared) {
    std::vector<std::wstring> out;
    const auto apks = [&out](const std::wstring& folder) {
        for (const auto& name : files::list(folder, L"*.apk"))
            if (endsWith(name, L".apk")) out.push_back(folder + L"\\" + name);
    };
    apks(library);
    if (shared.empty()) return out;
    for (const auto& identity : files::listFolders(shared + L"\\apks", L"*")) {
        for (const auto& token : files::listFolders(shared + L"\\apks\\" + identity, L"*")) {
            // (One being made, keepInShared's, is not one yet.)
            if (endsWith(token, L".part")) continue;
            const std::wstring apk = shared + L"\\apks\\" + identity + L"\\" + token + L"\\app.apk";
            if (files::exists(apk)) out.push_back(apk);
        }
    }
    for (const auto& folder : files::listFolders(shared + L"\\services", L"*")) apks(shared + L"\\services\\" + folder);
    return out;
}

/// The flag test-copies: how this phone copies a file. The package's largest Google APK is copied three times as Megler made
/// every copy before (files::copy and files::flush alone) to LocalState\test-copies.apk, and each copy compared with it as
/// the disk holds it (describe), then removed. A Lumia 650 got copies of Google Play services wrong twice, a bit each time
/// (625, 632), and Google Play Store's once.
void testCopies(const std::vector<std::wstring>& bundle, const std::wstring& shared) {
    std::wstring largest;
    for (const auto& original : bundle)
        if (largest.empty() || files::size(original) > files::size(largest)) largest = original;
    const std::wstring local = platform::localStateDirectory(), copy = local + L"\\test-copies.apk";
    ULARGE_INTEGER room = {};
    if (largest.empty() || !GetDiskFreeSpaceExW(local.c_str(), &room, nullptr, nullptr) || room.QuadPart < files::size(largest) + (300ull << 20)) {
        shellLog::write("bundled apks: test-copies: no room for a copy of " + (largest.empty() ? std::string("an APK") : shown(largest, shared)) + " (" +
                        formattedByteCount(room.QuadPart) + " free)");
        return;
    }
    files::makeDirectory(local + L"\\bundled-apks");
    unsigned wrong = 0, made = 0;
    for (int i = 1; i <= 3; i++) {
        const ULONGLONG began = GetTickCount64();
        if (!files::copy(largest, copy) || !files::flush(copy)) {
            shellLog::write(format("bundled apks: test-copies: copy %d of %s could not be made (error %lu)", i, shown(largest, shared).c_str(), GetLastError()));
            break;
        }
        const ULONGLONG copied = GetTickCount64();
        const int64_t differ = describe(largest, copy, format("test copy %d", i), local + L"\\bundled-apks\\test-" + widen(std::to_string(i)) + L".pages", shared);
        shellLog::write(format("bundled apks: test-copies: copy %d of %s made in %.1f s and compared in %.1f s: %s", i, shown(largest, shared).c_str(),
                               double(copied - began) / 1000.0, double(GetTickCount64() - copied) / 1000.0,
                               differ < 0 ? "could not be read" : differ ? "differs" : "the same byte for byte"));
        made++;
        wrong += differ != 0;
    }
    files::remove(copy);
    shellLog::write(format("bundled apks: test-copies: %u of %u copies differ", wrong, made));
}

void check(const std::wstring& library, const std::wstring& shared, bool asked, const std::string& version) {
    // (Its reads and writes after everything else's: an app starting, Update All.)
    SetThreadPriority(GetCurrentThread(), THREAD_MODE_BACKGROUND_BEGIN);
    const ULONGLONG began = GetTickCount64();
    const std::wstring local = platform::localStateDirectory();
    const std::vector<std::wstring> bundle = originals();
    if (asked) {
        shellLog::write("bundled apks: the flag check-bundled-apks: each file's digests, and each byte of a copy that differs");
        for (const auto& original : bundle) sayDigests("the package's", original, shared);
        files::makeDirectory(local + L"\\bundled-apks");
    }
    unsigned compared = 0, mendedCopies = 0, index = 0, fresh = 0;
    bool whole = true;
    // (A file of two names -- the services' copy of an app's APK in the shared folder, files::link -- is read once.)
    std::vector<std::string> seen;
    for (const auto& copy : copiesIn(library, shared)) {
        const std::string file = files::identity(copy);
        if (!file.empty() && std::find(seen.begin(), seen.end(), file) != seen.end()) continue;
        if (!file.empty()) seen.push_back(file);
        // (One copy() made at this start was compared with the package's as it was made: a first start's are all such.)
        if (!asked && madeThisRun(copy)) {
            fresh++;
            continue;
        }
        const std::wstring original = originalAmong(bundle, copy);
        if (original.empty()) continue;
        compared++;
        const std::string label = shown(copy, shared), of = shown(original, shared);
        if (asked) {
            const int64_t differ = describe(original, copy, label, local + L"\\bundled-apks\\" + widen(std::to_string(++index)) + L".pages", shared);
            if (differ == 0) shellLog::write("bundled apks: " + label + " is " + of + " byte for byte");
            if (differ > 0) sayDigests("before it is mended,", copy, shared);
        }
        uint64_t mended = 0;
        std::vector<uint64_t> chunks;
        if (!files::mend(original, copy, mended, &chunks)) {
            const DWORD error = GetLastError();
            // (One removed meanwhile -- an app's older folder, a service's older copy -- is no failure.)
            if (!files::exists(copy)) continue;
            whole = false;
            shellLog::write(format("bundled apks: %s could not be compared with %s, or not made like it (error %lu)", label.c_str(), of.c_str(), error));
            continue;
        }
        if (!mended) continue;
        mendedCopies++;
        std::string where;
        for (size_t i = 0; i < chunks.size() && i < 8; i++) where += format("%s%.1f MB", i ? ", " : "", double(chunks[i]) / 1048576.0);
        if (chunks.size() > 8) where += ", ...";
        shellLog::write(format("bundled apks: %s differed from %s: %s of it written again from there (the chunks at %s)", label.c_str(),
                               of.c_str(), formattedByteCount(mended).c_str(), where.c_str()));
        if (asked) sayDigests("mended,", copy, shared);
    }
    shellLog::write(format("bundled apks: %u copies of the package's %u Google APKs compared with them in %.1f s: %s%s", compared,
                           unsigned(bundle.size()), double(GetTickCount64() - began) / 1000.0,
                           mendedCopies ? format("%u mended", mendedCopies).c_str() : "each as the package's",
                           fresh ? format(" (%u made at this start, and compared then, left out)", fresh).c_str() : ""));
    // (Not once for the build while a copy that differs could not be mended: again at the next start.)
    if (whole) files::write(local + L"\\bundled-apks-checked.txt", version);
    if (files::exists(local + L"\\flags\\test-copies")) testCopies(bundle, shared);
    SetThreadPriority(GetCurrentThread(), THREAD_MODE_BACKGROUND_END);
}

}  // namespace

std::wstring originalOf(const std::wstring& path) {
    // (The package's own, as the library lists it: nothing to read.)
    const std::wstring own = platform::installDirectory() + L"\\bitgapps\\";
    if (path.size() > own.size() && _wcsnicmp(path.c_str(), own.c_str(), own.size()) == 0) return path;
    return originalAmong(originals(), path);
}

std::wstring packagedFile(const std::string& id) {
    for (const auto& listed : kListed) {
        if (id != listed.id) continue;
        const std::wstring path = platform::installDirectory() + L"\\" + listed.file;
        return files::exists(path) ? path : std::wstring();
    }
    return {};
}

bool listPackaged(const std::wstring& library, const std::string& id, bool sameApk) {
    const std::wstring path = packagedFile(id), own = library + L"\\" + widen(id);
    if (path.empty()) return false;
    // (Written before anything goes: a library that has neither has lost the entry.)
    const std::string marker = "package=" + narrow(path.substr(platform::installDirectory().size() + 1)) + "\r\n";
    if (!files::write(own + L".at.part", marker) || !files::move(own + L".at.part", own + L".at")) {
        const DWORD error = GetLastError();
        files::remove(own + L".at.part");
        shellLog::write(format("library: %s could not be listed from Megler's package (error %lu)", id.c_str(), error));
        return false;
    }
    files::remove(own);
    files::remove(own + L".installed");
    if (!sameApk) {
        files::remove(own + L".json");
        files::remove(own + L".icon");
    }
    return true;
}

void settleLibrary(const std::wstring& library, const std::function<bool(const std::string& marker)>& installedGone) {
    const std::wstring stamp = library + L"\\bitgapps.added";
    // Google Play services and Google Play Store are offered in the library once. Removing one of these entries must not
    // silently put it back on the next launch, or replace an APK the user already installed.
    bool offered = !packagedFile(kListed[0].id).empty() && !files::exists(stamp);
    if (offered) {
        std::string names;
        for (const auto& listed : kListed) {
            const std::wstring own = library + L"\\" + widen(listed.id);
            if (!listed.offered || packagedFile(listed.id).empty() || files::exists(own) || files::exists(own + L".installed") || files::exists(own + L".at")) continue;
            if (listPackaged(library, listed.id)) names += (names.empty() ? "" : ", ") + std::string(listed.id);
            else offered = false;
        }
        if (offered) {
            files::write(stamp, "offered");
            shellLog::write("library: offered locally bundled BiTGApps APKs" + (names.empty() ? std::string() : ": " + names + ", read in Megler's package, not copied"));
        }
    }
    for (const auto& listed : kListed) {
        const std::wstring own = library + L"\\" + widen(listed.id), path = packagedFile(listed.id);
        if (path.empty()) continue;
        std::string marker;
        if (files::read(own + L".installed", marker)) {
            // An older update could leave an .installed marker pointing at a package that Windows removed during
            // replacement: the package's APK again; otherwise Update tries to pack app.apk from the vanished package.
            if (installedGone(marker) && listPackaged(library, listed.id))
                shellLog::write("library: recovered " + std::string(listed.id) + " from this Megler's package");
            continue;
        }
        if (!files::exists(own)) continue;
        /*
         * The copy an earlier Megler made here (up to 0.1.0.971): the package's own does as well, and the phone has 355 MB
         * more. One that is not the package's -- a copy that never finished, whose report was "Not a ZIP archive (no end
         * record)" and which could not be installed from the library, or an earlier build's APK -- was copied again until then.
         */
        const uint64_t size = files::size(own);
        const bool same = files::sameEnd(own, path, 65536);
        if (listPackaged(library, listed.id, same))
            shellLog::write("library: " + std::string(listed.id) + " is read in Megler's package from now on: Megler's copy, " + formattedByteCount(size) +
                            (same ? ", removed" : ", another build's or one that never finished, removed"));
    }
}

std::vector<Task> plan(const std::wstring& shared) {
    std::vector<Task> tasks;
    const std::wstring bitgapps = platform::installDirectory() + L"\\bitgapps";
    // GSF has no launcher activity, so it is a shared service APK rather than a Windows app.
    // Publish it once for every client APPX of this publisher to mount from the same path.
    const std::wstring gsfSource = bitgapps + L"\\GoogleServicesFramework.apk", gsfTarget = shared + L"\\services\\gsf\\GoogleServicesFramework.apk";
    if (!shared.empty() && files::exists(gsfSource) && !files::exists(gsfTarget))
        tasks.push_back({gsfSource, gsfTarget, "Google Services Framework"});
    // microG's Google Play services, when the package brings them: published for apps set to them (shell/Settings.h,
    // googleServices) beside Google's own; again when this build's differs in size from the one published.
    const std::wstring microgSource = bitgapps + L"\\MicroGGmsCore.apk", microgTarget = shared + L"\\services\\microg\\GmsCore.apk";
    if (!shared.empty() && files::exists(microgSource) && (!files::exists(microgTarget) || files::size(microgTarget) != files::size(microgSource)))
        tasks.push_back({microgSource, microgTarget, "microG's Google Play services"});
    return tasks;
}

Replacement replacementFor(const ApkEntry& entry) {
    const ApkReport& had = entry.report;
    const wchar_t* name = had.package == "com.google.android.gms" && !had.microg ? L"PrebuiltGmsCore.apk"
                          : had.package == "com.android.vending"               ? L"Phonesky.apk"
                                                                                : nullptr;
    if (!name || !had.valid || !had.ok) return {};
    const std::wstring path = platform::installDirectory() + L"\\bitgapps\\" + name;
    // (An entry that is a copy of it -- the library's, an app's in the shared folder -- is the package's APK already: nothing
    // is read.)
    if (!files::exists(path) || originalAmong({path}, entry.path) == path) return {};
    std::string json;
    if (char* report = megler_apk_report(narrow(path).c_str())) {
        json = report;
        megler_free(report);
    }
    const ApkReport ours = ApkReport::parse(json);
    if (!ours.valid || !ours.ok || ours.package != had.package || ours.microg) return {};
    const std::string versions = format("%lld where it had %lld", (long long)ours.versionCode, (long long)had.versionCode);
    if (ours.versionCode > had.versionCode)
        return {path, json, "Megler's package brings a later version (" + versions + ")"};
    if (ours.versionCode / 1000 == had.versionCode / 1000 && !ours.abi.empty() && ours.libraries.size() > had.libraries.size())
        return {path, json,
                format("Megler's package brings the variant of %s of the same release (%s; %u libraries of %s where it had %u)", ours.abi.c_str(),
                       versions.c_str(), unsigned(ours.libraries.size()), ours.abi.c_str(), unsigned(had.libraries.size()))};
    return {};
}

bool copy(const std::wstring& source, const std::wstring& target, const std::string& what) {
    const std::wstring shared = appPackage::sharedFolder();
    const std::string name = what.empty() ? narrow(source.substr(source.find_last_of(L'\\') + 1)) : what;
    const uint64_t size = files::size(source), room = freeFor(target);
    // (The copy, and room besides for what else is written there meanwhile: a phone whose disk is full is a phone in trouble.)
    if (room != UINT64_MAX && room < size + (32ull << 20)) {
        shellLog::write(format("bundled apks: %s is not copied to %s: it takes %s, and the disk has %s free", name.c_str(),
                               shown(target, shared).c_str(), formattedByteCount(size).c_str(), formattedByteCount(room).c_str()));
        SetLastError(ERROR_DISK_FULL);
        return false;
    }
    shellLog::writeNow(format("bundled apks: copying %s, %s (%s), to %s, where the disk has %s free", name.c_str(), shown(source, shared).c_str(),
                              formattedByteCount(size).c_str(), shown(target, shared).c_str(),
                              room == UINT64_MAX ? "an unknown amount" : formattedByteCount(room).c_str()));
    {
        std::lock_guard<std::mutex> lock(gProgressMutex);
        gProgress.active = true;
        gProgress.what = name;
        gProgress.stage = files::Stage::copying;
        gProgress.done = 0;
        gProgress.total = size;
    }
    // When each stage began (copying, putting it on the disk, comparing), and the last line said of how far it is.
    const ULONGLONG began = GetTickCount64();
    ULONGLONG at[3] = {began, 0, 0}, said = began;
    const files::Progress told = [&](files::Stage stage, uint64_t done, uint64_t total) {
        const ULONGLONG now = GetTickCount64();
        if (!at[int(stage)]) at[int(stage)] = now;
        {
            std::lock_guard<std::mutex> lock(gProgressMutex);
            gProgress.stage = stage;
            gProgress.done = done;
            gProgress.total = total;
        }
        if (now - said < 10000) return;
        said = now;
        shellLog::write(format("bundled apks: %s: %s of %s %s, %s after it began", name.c_str(), formattedByteCount(done).c_str(),
                               formattedByteCount(total).c_str(),
                               stage == files::Stage::copying ? "copied" : stage == files::Stage::flushing ? "put on the disk" : "compared",
                               seconds(now - began).c_str()));
    };
    uint64_t mended = 0;
    const bool copied = files::copyWhole(source, target + L".part", mended, told) && files::move(target + L".part", target);
    const DWORD error = copied ? 0 : GetLastError();
    if (!copied) files::remove(target + L".part");
    {
        std::lock_guard<std::mutex> lock(gProgressMutex);
        gProgress.active = false;
    }
    const ULONGLONG ended = GetTickCount64();
    if (copied) {
        madeWhole(target);
        const ULONGLONG flushing = at[1] ? at[1] : ended, comparing = at[2] ? at[2] : ended;
        // (How fast, where it took long enough to tell.)
        const double copySeconds = double(flushing - began) / 1000.0;
        const std::string rate = copySeconds >= 0.1 ? format(" (%.1f MB/s)", double(size) / 1048576.0 / copySeconds) : std::string();
        shellLog::write(format("bundled apks: %s copied to %s in %s: %s to copy%s, %s to put on the disk, %s to compare", name.c_str(),
                               shown(target, shared).c_str(), seconds(ended - began).c_str(), seconds(flushing - began).c_str(), rate.c_str(),
                               seconds(comparing - flushing).c_str(), seconds(ended - comparing).c_str()));
    } else {
        shellLog::write(format("bundled apks: %s could not be copied to %s (error %lu), %s after it began", name.c_str(), shown(target, shared).c_str(),
                               error, seconds(ended - began).c_str()));
    }
    if (mended)
        shellLog::write(format("bundled apks: %s of the copy of %s differed from it after the copy, and was written again",
                               formattedByteCount(mended).c_str(), shown(source, shared).c_str()));
    SetLastError(error);
    return copied;
}

Progress progress() {
    std::lock_guard<std::mutex> lock(gProgressMutex);
    return gProgress;
}

bool copying() { return gCopying.load(); }

void start(std::vector<Task> tasks, std::function<void(const Task& task, bool copied)> done) {
    if (tasks.empty()) {
        checkLater();
        return;
    }
    gCopying = true;
    std::string list;
    uint64_t bytes = 0;
    for (const Task& task : tasks) {
        list += (list.empty() ? "" : ", ") + task.what;
        bytes += files::size(task.source);
    }
    shellLog::write(format("bundled apks: %u copies to make after the start, %s in all, on a thread of their own: %s", unsigned(tasks.size()),
                           formattedByteCount(bytes).c_str(), list.c_str()));
    std::thread([tasks = std::move(tasks), done = std::move(done)] {
        // (Its reads and writes after everything else's: the window coming up, an app starting.)
        SetThreadPriority(GetCurrentThread(), THREAD_MODE_BACKGROUND_BEGIN);
        const ULONGLONG began = GetTickCount64();
        unsigned made = 0;
        for (size_t i = 0; i < tasks.size(); i++) {
            const Task& task = tasks[i];
            {
                std::lock_guard<std::mutex> lock(gProgressMutex);
                gProgress.index = int(i) + 1;
                gProgress.count = int(tasks.size());
            }
            bool copied = false;
            const size_t slash = task.target.find_last_of(L'\\');
            if (slash != std::wstring::npos && !files::makeDirectories(task.target.substr(0, slash)))
                shellLog::write(format("bundled apks: the folder for %s could not be made (error %lu)", task.what.c_str(), GetLastError()));
            else
                copied = copy(task.source, task.target, task.what);
            made += copied;
            try {
                if (done) done(task, copied);
            } catch (const std::exception& e) {
                shellLog::write("bundled apks: what follows the copy of " + task.what + " failed: " + e.what());
            } catch (const winrt::hresult_error& e) {
                shellLog::write("bundled apks: what follows the copy of " + task.what + " failed: " + narrow(e.message()));
            } catch (...) {
                shellLog::write("bundled apks: what follows the copy of " + task.what + " failed");
            }
        }
        {
            std::lock_guard<std::mutex> lock(gProgressMutex);
            gProgress = Progress();
        }
        shellLog::write(format("bundled apks: %u of %u copies made in %s", made, unsigned(tasks.size()), seconds(GetTickCount64() - began).c_str()));
        gCopying = false;
        SetThreadPriority(GetCurrentThread(), THREAD_MODE_BACKGROUND_END);
        checkLater();
    }).detach();
}

void checkLater() {
    const std::wstring local = platform::localStateDirectory(), shared = appPackage::sharedFolder();
    const bool asked = files::exists(local + L"\\flags\\check-bundled-apks");
    if (appPackage::isSingleApp()) {
        // (None where Windows gave the package no shared folder.)
        if (!asked || appPackage::single().apkFolder.empty()) return;
        // What this app reads as its own APK (Google Play Store hashes its own base.apk before it patches itself).
        const std::wstring apk = appPackage::single().apkFolder + L"\\app.apk";
        std::thread([apk, shared] { sayDigests("this app's APK,", apk, shared); }).detach();
        return;
    }
    const std::string version = platform::packageVersion();
    std::string checked;
    if (!asked && !files::exists(local + L"\\flags\\test-copies") && files::read(local + L"\\bundled-apks-checked.txt", checked) &&
        checked == version)
        return;
    if (!files::exists(platform::installDirectory() + L"\\bitgapps")) return;
    std::thread([library = local + L"\\apks", shared, asked, version] { check(library, shared, asked, version); }).detach();
}

}  // namespace megler::app::bundledApks
