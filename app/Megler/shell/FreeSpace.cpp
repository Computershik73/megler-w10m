#include "pch.h"

#include "shell/FreeSpace.h"

#include "shell/Files.h"
#include "shell/OwnUpdate.h"
#include "shell/PackageVersions.h"
#include "shell/ShellLog.h"
#include "shell/Strings.h"

#include <algorithm>
#include <set>

namespace megler::app::freeSpace {

namespace {

bool sameName(const std::string& a, const std::string& b) { return _stricmp(a.c_str(), b.c_str()) == 0; }

/// A name Android gives a package: letters, digits, '.' and '_', with a dot in it. Nothing else in the folders is an app's.
bool packageName(const std::string& s) {
    if (s.empty() || s.front() == '.' || s.back() == '.' || s.find('.') == std::string::npos) return false;
    return std::all_of(s.begin(), s.end(), [](char c) { return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '.' || c == '_'; });
}

bool folderThere(const std::wstring& path) {
    const DWORD a = GetFileAttributesW(path.c_str());
    return a != INVALID_FILE_ATTRIBUTES && (a & FILE_ATTRIBUTE_DIRECTORY);
}

/// Whether the app `package` is there, or may be about to be.
class Apps {
public:
    Apps(const Places& places, const Phone& phone) : phone_(phone) {
        for (const auto& i : phone.installed) identities_.push_back(i.identity);
        for (const auto& name : files::list(places.local + L"\\packages", L"*.appx"))
            identities_.push_back(narrow(name.substr(0, name.size() - 5)));
    }
    /// Whether anything can be said to be gone at all.
    bool known() const { return phone_.listed && !phone_.busy && phone_.identityOf; }
    bool gone(const std::string& package) const {
        if (!known() || !packageName(package)) return false;
        // (Google Play services and Google Services Framework run in every app: their files are no app's that is gone.)
        if (sameName(package, "com.google.android.gms") || sameName(package, "com.google.android.gsf")) return false;
        for (const auto& p : phone_.library)
            if (sameName(p, package)) return false;
        const std::string identity = phone_.identityOf(package);
        if (identity.empty()) return false;
        for (const auto& i : identities_)
            if (sameName(i, identity)) return false;
        return true;
    }

private:
    const Phone& phone_;
    std::vector<std::string> identities_;
};

void addFile(Thing& thing, const std::wstring& path) {
    if (!files::exists(path) || folderThere(path)) return;
    thing.paths.push_back(path);
    thing.bytes += files::size(path);
}

void addFolder(Thing& thing, const std::wstring& path) {
    if (!folderThere(path)) return;
    thing.paths.push_back(path);
    thing.bytes += files::treeSize(path);
}

/// The logs of the runs before the last, and what a crash or a hung GPU left.
void addLogs(Thing& thing, const std::wstring& folder) {
    for (const wchar_t* name : {L"megler.prev.log", L"megler.prev2.log", L"hang.prev.txt", L"fdkmt-steps.prev.txt", L"kmt-trace.bin", L"profile.txt",
                                L"profile-stacks.txt"})
        addFile(thing, folder + L"\\" + name);
    for (const wchar_t* pattern : {L"fdkmt_hang_*.bin", L"fdkmt-submit-*.bin", L"memory-*.dex", L"*.log.part"})
        for (const auto& name : files::list(folder, pattern)) addFile(thing, folder + L"\\" + name);
}

bool removePath(const std::wstring& path) { return folderThere(path) ? files::removeTree(path) : files::remove(path); }

const char* nameOf(Kind kind) { return kind == Kind::logs ? "old logs" : kind == Kind::leftovers ? "files of apps not installed" : "data left by an app not installed"; }

} // namespace

bool chosenAtFirst(Kind kind) { return kind == Kind::logs || kind == Kind::leftovers; }

std::vector<Thing> look(const Places& places, const Phone& phone) {
    std::vector<Thing> out;
    const Apps apps(places, phone);

    Thing logs;
    logs.kind = Kind::logs;
    if (!places.local.empty()) addLogs(logs, places.local);
    if (!places.shared.empty())
        for (const auto& name : files::listFolders(places.shared + L"\\logs", L"*")) addLogs(logs, places.shared + L"\\logs\\" + name);
    if (!logs.paths.empty()) out.push_back(std::move(logs));

    if (places.shared.empty() || !apps.known()) return out;

    Thing left;
    left.kind = Kind::leftovers;
    const auto plan = sharedApks::plan(sharedApks::look(places.shared, places.local + L"\\packages", phone.read), phone.installed, phone.now);
    for (const auto& v : plan.verdicts) {
        if (v.keep) continue;
        const size_t before = left.paths.size();
        addFolder(left, places.shared + L"\\apks\\" + v.identity + L"\\" + v.token);
        left.apks += unsigned(left.paths.size() - before);
    }
    for (const auto& name : files::listFolders(places.shared + L"\\phone-apps", L"*"))
        if (apps.gone(narrow(name))) addFolder(left, places.shared + L"\\phone-apps\\" + name);
    for (const auto& name : files::list(places.shared + L"\\phone-apps", L"*.png"))  // (their icons)
        if (apps.gone(narrow(name.substr(0, name.size() - 4)))) addFile(left, places.shared + L"\\phone-apps\\" + name);
    // <shared>\aot\<package>.result, .wanted, .suspended, .framework (not framework-<id>.facts, verified-<...>.vdex, which are
    // no one app's: core/src/artvm/mg_aot.h); the asks of an app's next start; what it takes, by its own record.
    for (const auto& name : files::list(places.shared + L"\\aot", L"*")) {
        const size_t dot = name.find_last_of(L'.');
        if (dot != std::wstring::npos && apps.gone(narrow(name.substr(0, dot)))) addFile(left, places.shared + L"\\aot\\" + name);
    }
    for (const wchar_t* folder : {L"clear-cache", L"clear-data"})
        for (const auto& name : files::list(places.shared + L"\\" + folder, L"*"))
            if (apps.gone(narrow(name))) addFile(left, places.shared + L"\\" + folder + L"\\" + name);
    // (The private files of a ZIP that wait for the start of an app that is gone: megler_data_zip_install.)
    for (const auto& name : files::listFolders(places.shared + L"\\put-data", L"*"))
        if (apps.gone(narrow(name))) addFolder(left, places.shared + L"\\put-data\\" + name);
    std::vector<Thing> data;
    for (const auto& name : files::listFolders(places.shared + L"\\apps", L"*")) {
        const std::string package = narrow(name);
        if (!apps.gone(package)) continue;
        const std::wstring folder = places.shared + L"\\apps\\" + name;
        addFile(left, folder + L"\\storage.txt");
        Thing its;
        its.kind = Kind::leftData;
        its.package = package;
        addFolder(its, folder + L"\\sdcard");
        addFile(its, folder + L"\\settings.ini");
        // (The empty folders each app is given are nothing to choose.)
        if (its.bytes) data.push_back(std::move(its));
    }
    if (!left.paths.empty()) out.push_back(std::move(left));
    std::sort(data.begin(), data.end(), [](const Thing& a, const Thing& b) { return a.bytes > b.bytes; });
    for (auto& d : data) out.push_back(std::move(d));
    return out;
}

Removed remove(const std::vector<Thing>& chosen, const Places& places, const Phone& phone) {
    Removed done;
    const std::vector<Thing> now = look(places, phone);
    for (const Thing& thing : chosen) {
        std::set<std::wstring> still;
        for (const Thing& t : now)
            if (t.kind == thing.kind && t.package == thing.package) still.insert(t.paths.begin(), t.paths.end());
        uint64_t bytes = 0;
        unsigned went = 0, failed = 0, kept = 0;
        for (const auto& path : thing.paths) {
            if (!still.count(path)) {
                kept++;
                continue;
            }
            const bool folder = folderThere(path);
            const uint64_t before = folder ? files::treeSize(path) : files::size(path);
            // (An APK an app has open stays, and with it the rest of its folder, made.txt among it: shell/SharedApks.cpp, apply.)
            const std::wstring apk = path + L"\\app.apk";
            const bool open = folder && files::exists(apk) && !files::remove(apk) && files::exists(apk);
            if (!open && removePath(path)) {
                went++;
                bytes += before;
            } else {
                failed++;
                const uint64_t after = folder ? files::treeSize(path) : files::size(path);
                bytes += before > after ? before - after : 0;
            }
        }
        shellLog::write(std::string("free space: ") + nameOf(thing.kind) + (thing.package.empty() ? "" : " (" + thing.package + ")") +
                        format(": %u removed, %s", went, formattedByteCount(bytes).c_str()) + (failed ? format("; %u could not be", failed) : std::string()) +
                        (kept ? format("; %u kept: in use now, or gone since", kept) : std::string()));
        done.bytes += bytes;
        done.files += went;
        done.failed += failed;
    }
    return done;
}

bool oldPackage(const std::string& name, const std::string& version) {
    if (version.empty()) return false;
    for (const char* processor : {"ARM", "ARM64", "x64", "x86", "RT_ARM"}) {
        const std::string its = ownUpdate::versionInName(name, processor);
        if (!its.empty()) return !packageVersions::older(version, its);
    }
    return false;
}

} // namespace megler::app::freeSpace
