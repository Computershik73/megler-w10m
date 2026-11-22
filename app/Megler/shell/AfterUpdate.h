// Update All by itself, once for each new Megler: whether and when (ui/AfterUpdate.h acts on it; tested by
// core/tests/mg_shell_windows.cpp).
//
// An app's package carries the Megler that made it, so an update of Megler -- from GitHub, from a package put in
// Pictures\Megler, through the Device Portal -- leaves every app's package as it was, outdated in the Library until Update
// All makes it again with the new Megler. The owner saw the apps not updated during the tests until they pressed it
// themselves (2026-11-22). Now Megler starts it at the first start of a new version that finds apps to update, as the
// Library's button does, its progress shown there: once for that version (written down as begun, then done), and again at
// the next start when Megler was closed in the middle of it.
//
// Not while the battery is under 20% and the phone is not charging, as Megler's own update waits then (shell/OwnUpdate.h:
// a phone that runs flat while Windows replaces packages can be left with packages that do not start): the Library says
// so, and it starts once the phone is charging or charged. Not while an app runs in Megler itself, nor while other
// installs go on, nor before Windows has listed the apps' packages and the library has read every APK -- until then which
// apps are outdated is not known.
#pragma once

#include "shell/OwnUpdate.h"
#include "shell/Strings.h"

#include <string>

namespace megler::app::afterUpdate {

/// What is written down of a version's Update All: nothing, begun (and not seen to its end: Megler was closed in the middle
/// of it), or done.
enum class Record { none, begun, done };

/// The record's file as it reads for `version` ("0.1.0.769 begun", "0.1.0.769 done"): another version's is nothing.
inline Record read(const std::string& text, const std::string& version) {
    if (version.empty()) return Record::none;
    const std::string begun = version + " begun", done = version + " done";
    if (text.compare(0, done.size(), done) == 0) return Record::done;
    if (text.compare(0, begun.size(), begun) == 0) return Record::begun;
    return Record::none;
}

/// And what is written: one line, the last state of the last version's.
inline std::string write(const std::string& version, Record record) {
    return version + (record == Record::done ? " done" : " begun") + "\r\n";
}

struct Facts {
    bool singleApp = false;      // an app's own package: it has no apps to update
    Record record = Record::none; // what is written down for this Megler's version
    bool ready = false;          // Windows has listed the apps' packages, and the library has read every APK
    unsigned outdated = 0;       // the library's apps to update (separateApps::outdatedIds)
    bool working = false;        // installs going on, Update All's or any other's
    bool started = false;        // this run started it
    bool seenWorking = false;    // ... and its installs have been seen going on since
    bool appRunning = false;     // an Android app runs in Megler itself: starting or running
    bool placePutOff = false;    // where Megler's apps are kept was asked and put off: an install would ask it again
    int batteryPercent = -1;     // as Windows says it; less than 0 where it does not (a PC)
    bool discharging = false;    // the phone not charging
};

enum class Step {
    none,  // nothing to do now (or ever, for this version)
    wait,  // to do, and waiting for the battery or an app: `why` says so in the Library
    start, // Update All now, and begun written down
    done   // done for this version: written down, not started again
};

struct Decision {
    Step step = Step::none;
    std::string why;
};

inline Decision decide(const Facts& f) {
    if (f.singleApp || f.record == Record::done || !f.ready) return {};
    // Started by this run: done once its installs have been and gone, whatever each came to (an install refused is the
    // Library's to say, not a reason to start again).
    if (f.started) return f.working || !f.seenWorking ? Decision{} : Decision{Step::done, {}};
    // Nothing to update with this version -- none outdated, or all updated already by hand -- is done for it too.
    if (f.outdated == 0) return {Step::done, {}};
    if (f.working || f.placePutOff) return {};
    const std::string apps = f.outdated == 1 ? std::string("An app on the phone is") : format("%u of the apps on the phone are", f.outdated);
    if (ownUpdate::waitsForPower(f.batteryPercent, f.discharging))
        return {Step::wait, apps + format(" to be updated with this Megler. Update All starts by itself once the phone is charging, or charged "
                                          "past %d%% (it is at %d%%): a phone that runs flat while Windows replaces the apps' packages can "
                                          "be left with apps that do not start.",
                                          ownUpdate::minimumChargePercent, f.batteryPercent)};
    if (f.appRunning) return {Step::wait, apps + " to be updated with this Megler. Update All starts by itself once the app running in Megler is closed."};
    return {Step::start, {}};
}

} // namespace megler::app::afterUpdate
