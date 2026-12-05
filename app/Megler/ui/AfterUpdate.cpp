#include "pch.h"

#include "ui/AfterUpdate.h"

#include "library/Library.h"
#include "player/Session.h"
#include "shell/AfterUpdate.h"
#include "shell/AppPackage.h"
#include "shell/Files.h"
#include "shell/Platform.h"
#include "shell/ShellLog.h"
#include "shell/Strings.h"
#include "shell/Text.h"
#include "ui/AppShell.h"
#include "ui/SeparateApps.h"

#include <winrt/Windows.System.Power.h>

namespace megler::app::ui::afterUpdate {

namespace {

using megler::app::afterUpdate::Decision;
using megler::app::afterUpdate::Facts;
using megler::app::afterUpdate::Record;
using megler::app::afterUpdate::Step;

bool gRead = false, gFinished = false, gStarted = false, gSeenWorking = false;
Record gRecord = Record::none;
std::string gWaiting, gSaid;
ULONGLONG gLast = 0;

/// LocalState\update-all.txt: the last version's record, one line.
std::wstring recordFile() { return platform::localStateDirectory() + L"\\update-all.txt"; }

void record(const std::string& version, Record r) {
    gRecord = r;
    if (!files::write(recordFile(), megler::app::afterUpdate::write(version, r)))
        shellLog::write("update all: its record could not be written (LocalState\\update-all.txt)");
}

/// Every APK of the library read (an entry not analysed yet may be an app to update).
bool libraryRead() {
    for (const ApkEntry& e : Library::instance().entries())
        if (!e.analysed) return false;
    return true;
}

} // namespace

std::string waiting() { return gWaiting; }

void tick(AppShell& shell) {
    if (gFinished) return;
    if (appPackage::isSingleApp()) {
        gFinished = true;
        return;
    }
    const ULONGLONG now = GetTickCount64();
    if (now - gLast < 1000) return;
    gLast = now;
    const std::string version = platform::packageVersion();
    if (!gRead) {
        gRead = true;
        std::string text;
        files::read(recordFile(), text);
        gRecord = megler::app::afterUpdate::read(text, version);
        if (gRecord == Record::done) {
            gFinished = true;
            return;
        }
        if (gRecord == Record::begun) shellLog::write("update all: Megler " + version + "'s Update All was begun and not ended: it goes on");
    }
    Facts f;
    f.record = gRecord;
    f.ready = separateApps::list() == separateApps::List::ready && separateApps::listProblem().empty() && libraryRead();
    if (f.ready) f.outdated = unsigned(separateApps::outdatedIds().size());
    f.working = !separateApps::working().empty();
    if (gStarted && f.working) gSeenWorking = true;
    f.started = gStarted;
    f.seenWorking = gSeenWorking;
    const session::State state = session::snapshot().state;
    f.appRunning = state == session::State::starting || state == session::State::running;
    f.placePutOff = separateApps::placePutOff();
    // (The flag test-low-battery says 10% on battery, as for Megler's own update: shell/AppPackage.cpp.)
    if (files::exists(platform::localStateDirectory() + L"\\flags\\test-low-battery")) {
        f.batteryPercent = 10;
        f.discharging = true;
    } else {
        try {
            using namespace winrt::Windows::System::Power;
            f.batteryPercent = PowerManager::RemainingChargePercent();
            f.discharging = PowerManager::BatteryStatus() == BatteryStatus::Discharging;
        } catch (const winrt::hresult_error&) {
        }
    }
    const Decision d = megler::app::afterUpdate::decide(f);
    gWaiting = d.step == Step::wait ? d.why : std::string();
    if (d.step == Step::wait && d.why != gSaid) {
        gSaid = d.why;
        shellLog::write("update all: waits: " + i18n::english([&] { return megler::app::afterUpdate::decide(f).why; }));
    }
    if (d.step == Step::start) {
        record(version, Record::begun);
        gStarted = true;
        shellLog::write(format("update all: Megler %s finds %u apps made by another Megler: Update All, by itself", version.c_str(), f.outdated));
        separateApps::updateAll(shell);
    } else if (d.step == Step::done) {
        record(version, Record::done);
        gFinished = true;
        gWaiting.clear();
        shellLog::write(gStarted ? "update all: Megler " + version + "'s Update All has ended"
                                 : "update all: no app to update with Megler " + version);
    }
}

} // namespace megler::app::ui::afterUpdate
