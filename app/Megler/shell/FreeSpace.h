// What Megler can take away to make room (the page Free Up Space: ui/FreeSpaceScreen.cpp, which Android's Settings opens
// from Storage's "Free up space"; docs/PER-APP-PACKAGES.md): what is found, what is chosen to begin with, and the deletion.
//
// Kinds, and what is chosen at first:
//
//   logs        yes   the logs of runs before the last and what crashes left, Megler's own and, in the shared folder, every
//                     package's copies of them (<shared>\logs). The log of the last run stays: a problem report needs it.
//   leftovers   yes   files of apps that are not installed, none of which holds anything of the user's: the folders of APKs
//                     nothing reads any more (shell/SharedApks.h decides, and it alone), and what Megler wrote down of the
//                     app (its description, its compile's outcome, its sizes, an ask to clear it).
//   leftData    no    what an app that is not installed any more left in the shared storage: its Android/data and
//                     Android/obb, its settings in Megler. An app installed again finds it there: a game's saves may be in it.
//   cache       no    an installed app's cache, which the app itself clears (the page's; not looked for here).
//   packages    no    Megler's own packages in Pictures\Megler that are installed already: the user put them there
//                     (oldPackage says which; the page, through Windows.Storage).
//
// An app counts as there when its package is installed, waits for Windows's installer (LocalState\packages), or its APK is in
// Megler's library; Google Play services' always. Without a list of the installed packages -- Windows did not give one -- or
// while one is being installed, nothing of any app's is offered or removed: what is not known to be gone stays.
//
// A deletion looks again first, with the list as it is then: only what is still found is removed, so that an app installed
// while the page was open keeps everything.
#pragma once

#include "shell/SharedApks.h"

#include <cstdint>
#include <functional>
#include <string>
#include <vector>

namespace megler::app::freeSpace {

enum class Kind { logs, leftovers, leftData };

struct Places {
    std::wstring shared;  // the shared folder; empty where Windows gives none
    std::wstring local;   // Megler's own LocalState
};

/// What is installed, as it is now.
struct Phone {
    bool listed = false;  // Windows gave the list
    bool busy = false;    // a package is being made, installed or uninstalled
    std::vector<sharedApks::Installed> installed;
    std::vector<std::string> library;                           // the Android packages the library has an entry of
    std::vector<std::wstring> read;                             // the folders the library's entries read (sharedApks::look)
    std::function<std::string(const std::string&)> identityOf;  // an Android package's Windows identity ("" for none)
    uint64_t now = 0;                                           // a FILETIME's 100 ns
};

struct Thing {
    Kind kind = Kind::logs;
    std::string package;              // whose it is: leftData's app; empty for the others, which are one thing each
    uint64_t bytes = 0;
    std::vector<std::wstring> paths;  // files and folders
    unsigned apks = 0;                // leftovers: how many of them are folders of APKs
};

/// Whether a thing of that kind is chosen when the page opens.
bool chosenAtFirst(Kind kind);

/// What can go: at most one thing of logs and one of leftovers, and one of leftData for each app that left any; none that
/// is empty. Off the UI thread.
std::vector<Thing> look(const Places& places, const Phone& phone);

struct Removed {
    uint64_t bytes = 0;
    unsigned files = 0, failed = 0;  // files and folders of the things' that went, and that did not
};
/// `chosen` removed, each path of it only if look still finds it in the same kind and for the same app with `phone` as it is
/// now. Said in the log. Off the UI thread.
Removed remove(const std::vector<Thing>& chosen, const Places& places, const Phone& phone);

/// Whether a file in Pictures\Megler is a package of Megler's own that is installed already: "Megler_<version>_<processor>.appx"
/// (or .msix, a browser's " (1)" allowed) of this version or an older one.
bool oldPackage(const std::string& name, const std::string& version);

} // namespace megler::app::freeSpace
