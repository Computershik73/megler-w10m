// The APKs Megler's package brings -- in its bitgapps folder Google Play services, Google Play Store, Google Services
// Framework and microG's Google Play services, in platform-apps Android's own Settings -- and Megler's copies of them: for the
// apps' own packages (<shared>\apks\<identity>\<token>\app.apk) and for the services apps host (<shared>\services). Each copy
// is compared byte for byte with the package's and mended where it differs. The library has no copy of them: it lists them
// where the package has them (docs/PER-APP-PACKAGES.md, "The Google APKs Megler brings").
#pragma once

#include "shell/Files.h"

#include <cstdint>
#include <functional>
#include <string>
#include <vector>

namespace megler::app {
struct ApkEntry;
}

namespace megler::app::bundledApks {

/// A copy of one of the package's APKs that Megler makes after its window is shown (Library::load plans them, start
/// makes them): Google Services Framework's and microG's Google Play services', for the apps, in <shared>\services. A first
/// start's are a hundred megabytes, and Windows ends an app whose window it has not been shown in time, with no word to the
/// app: a Lumia 630's Megler 0.1.0.671 made them (and the library's then, 462 MB in all) on its UI thread before its window
/// was shown, was ended at every start, and began them again at the next.
struct Task {
    std::wstring source, target;
    std::string what; // in words: "microG's Google Play services"
};

/// What Megler has to copy of its package's APKs now, given the shared folder `shared`: names and sizes, nothing read --
/// Library::load's, on the UI thread before the window is shown.
std::vector<Task> plan(const std::wstring& shared);

/// The package's APK that the library's entry `id` is (bitgapps-Phonesky.apk: bitgapps\Phonesky.apk; platform-AndroidSettings.apk),
/// by its path in the package's folder; empty when it is none of them, or this package has it not.
std::wstring packagedFile(const std::string& id);

/// The library's entry `id` (packagedFile) made the package's APK where it is: `library`\<id>.at says so ("package=<path in
/// Megler's own folder>"), and what the library had of that id -- a copy of its own, an installed package's marker -- goes. The
/// report and icon the library has of it are left when `sameApk`, else they go too. False when the package has it not, or the
/// marker could not be written.
bool listPackaged(const std::wstring& library, const std::string& id, bool sameApk = false);

/// The library's entries of the package's APKs as they are to be at a start, nothing copied: Google Play services and Google
/// Play Store offered once (`library`\bitgapps.added); a copy an earlier Megler made there of either, or of Android's
/// Settings, let go of for the package's own; an entry of an app whose package Windows took away the package's again.
/// `installedGone` says of the text of an entry's .installed marker whether the APK it names is gone. The last 64 KB of two
/// files at most are read: Library::load's, before the window is shown.
void settleLibrary(const std::wstring& library, const std::function<bool(const std::string& marker)>& installedGone);

/// The copy being made, for the library's card: what, which of how many (start's; 0 for another's), and how far.
struct Progress {
    bool active = false;
    std::string what;
    int index = 0, count = 0;
    files::Stage stage = files::Stage::copying;
    uint64_t done = 0, total = 0;
};
Progress progress();
/// Whether start()'s copies are being made.
bool copying();

/// `tasks` made in turn on a thread of their own at background priority, each with copy() (said in the log before it
/// begins, with its times after); `done` told of each on that thread, with whether it was made. Then checkLater().
void start(std::vector<Task> tasks, std::function<void(const Task& task, bool copied)> done);

/// The package's Google APK that `path` is a copy of, damaged or not (or is itself), else empty: one of its size whose last
/// 64 KB, the ZIP's central directory (every entry's name, size and CRC), differ from the copy's in 64 bytes at most. Another
/// APK's directory differs in thousands.
std::wstring originalOf(const std::wstring& path);

/// The package's APK of Google's app that `entry` is -- Google Play services (Google's own, not microG's) or Google Play
/// Store -- when it is to take the place of the entry's APK in the app's next package: of a later version, or of the same
/// release (Google's version codes of one release differ in their last three digits, which name the variant) with more of
/// this processor's libraries, the variant of this processor where the entry's is another's. An earlier Megler installed
/// the app from its own package's APK, or the user from another; a later Megler's then never reached it, as Update All
/// makes the next package from the APK the app has (a phone's package carried the arm64-v8a variant of Google Play
/// services, 26.41.30, whose armeabi-v7a code is 8 of its 40 libraries). An older one is not put over a newer, as Android
/// keeps an update of a system app over an older system image. `path` empty: none; `report` its megler_apk_report JSON,
/// `why` in words. Reads the package's APK when it differs from the entry's (seconds, for Google Play services on a phone):
/// off the UI thread.
struct Replacement {
    std::wstring path;
    std::string report;
    std::string why;
};
Replacement replacementFor(const ApkEntry& entry);

/// The package's APK `source` (bitgapps\...) copied to `target`, through `target`.part, byte for byte (files::copyWhole),
/// what had to be written again said in the log; false, and no .part left, when it could not be. Not where the disk has
/// not the room for it. Said in the log before it begins (written out at once: Windows may end the app meanwhile), every
/// 10 s while it goes, and with its times when it ends; `what` names it there (else the file's name). Off the UI thread.
bool copy(const std::wstring& source, const std::wstring& target, const std::string& what = std::string());

/// Megler's copies compared with the package's APKs and mended (files::mend), on a thread of their own at background
/// priority: once for each build of Megler (LocalState\bundled-apks-checked.txt), and at every start with the flag
/// check-bundled-apks, which also has the log say each file's SHA-1 (as Google Play Store says its own) and SHA-256, and
/// each byte of a copy that differed. Copies copy() made whole in this run are left out (but with that flag). In an
/// app's own package, which has no bitgapps, that flag has the log say the size, SHA-1 and SHA-256 of the app's own APK as
/// that app reads it.
void checkLater();

}  // namespace megler::app::bundledApks
