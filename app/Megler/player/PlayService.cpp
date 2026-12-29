#include "pch.h"

#include "player/PlayService.h"

#include "megler.h"

#include "library/Library.h"
#include "player/Session.h"
#include "player/SystemHost.h"
#include "shell/AppPackage.h"
#include "shell/ExtendedExecution.h"
#include "shell/Files.h"
#include "shell/LogMirror.h"
#include "shell/Platform.h"
#include "shell/Relaunch.h"
#include "shell/ShellLog.h"
#include "shell/Startup.h"
#include "shell/Strings.h"

#include <winrt/Windows.ApplicationModel.AppService.h>
#include <winrt/Windows.ApplicationModel.Background.h>

#include <chrono>
#include <cstring>
#include <map>

using namespace winrt;
using namespace winrt::Windows::ApplicationModel::AppService;
using namespace winrt::Windows::ApplicationModel::Background;
using winrt::Windows::Foundation::Collections::ValueSet;

namespace megler::app::playService {

namespace {

using Clock = std::chrono::steady_clock;

long long msSince(Clock::time_point t) {
    return std::chrono::duration_cast<std::chrono::milliseconds>(Clock::now() - t).count();
}

std::string seconds(long long ms) { return format("%.1f s", double(ms) / 1000.0); }

/// The files a compile out of sight and those who wait for it say things by, in <shared>\aot\<package>.<what>: "result", how it
/// went (compiledHere, compileAhead); "progress", how far it is, in hundredths, while it goes on; "opened", that the app's
/// user wants the app (waitForHeadlessEnd); "suspended", that what cut it off was not its own process's end, which the next
/// compile counts (artvm/mg_artvm.c, compile_app); "wanted", that it is to be made (ui/SeparateApps.cpp, compileWanted).
std::wstring aotFile(const std::string& package, const wchar_t* what) {
    return appPackage::sharedFolder() + L"\\aot\\" + widen(package) + L"." + what;
}
/// The result of a compile left for the app's user: its file's first line, beside MEGLER_COMPILED's numbers.
constexpr int AOT_OPENED = 100;
/// What a package whose app runs answers to aotRequest.
constexpr const char* AOT_RUNS = "the app runs here: its code is compiled when it does not";

/// The requests a package of Megler's may be started for: megler.PlayLicensing's and megler.PlaySplits' words and an app's
/// package (what megler.AppRunner.startRequested takes up without an activity).
bool requestKnown(const std::string& r) {
    if (r == aotRequest || r == storageRequest) return true;
    // A channel's: its file's name in the services' folder, made of a package's characters and "~" (megler.Ipc).
    if (isIpcRequest(r)) {
        const size_t n = strlen(ipcRequest);
        if (r.size() == n || r.size() > 240) return false;
        for (size_t i = n; i < r.size(); i++) {
            const char c = r[i];
            if (!(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '_' || c == '.' || c == '~' || c == '-')) return false;
        }
        return true;
    }
    if (r.size() > 180) return false;
    for (const char* marker : {"megler.PlayLicensing.", "megler.PlaySplits."}) {
        const size_t n = strlen(marker);
        if (r.compare(0, n, marker) != 0 || r.size() == n) continue;
        for (size_t i = n; i < r.size(); i++) {
            const char c = r[i];
            if (!(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '_' || c == '.')) return false;
        }
        return true;
    }
    return false;
}

// ---- the asking side

struct Outgoing {
    std::string package, request;
    /// Why the package did not take the request, as it said itself (its answer's "why"); guarded by gOutMutex.
    std::string refused;
    AppServiceConnection connection{nullptr};
    std::atomic<int> state{MEGLER_BACKGROUND_OPENING};
    std::atomic<bool> ended{false};
    Clock::time_point started = Clock::now();
    /// The time Megler ran since: TAKEN_WAIT_MS counts that alone (a start Megler was suspended in the middle of is not one
    /// that never answered).
    extendedExecution::Stopwatch watch;
};

std::mutex gOutMutex;
std::map<std::string, std::shared_ptr<Outgoing>> gOut;

std::string keyOf(const std::string& package, const std::string& request) { return package + "\n" + request; }

void failedOut(const std::shared_ptr<Outgoing>& o, const std::string& why) {
    if (o->ended.load()) return;
    o->state = MEGLER_BACKGROUND_FAILED;
    shellLog::write("play service: " + o->package + " started in the background for " + o->request + " is not to be had, after " +
                    seconds(msSince(o->started)) + ": " + why);
}

fire_and_forget openOut(std::shared_ptr<Outgoing> o, std::wstring family) {
    co_await winrt::resume_background();
    // (Its process compiles the app's code just now, and the app does not run there: left for this request, as for its user.)
    if (o->request != aotRequest && o->request != storageRequest) leaveCompileOf(o->package);
    try {
        AppServiceConnection c;
        c.AppServiceName(serviceName);
        c.PackageFamilyName(family);
        c.ServiceClosed([o](AppServiceConnection const&, AppServiceClosedEventArgs const& e) {
            if (o->ended.load()) return;
            failedOut(o, format("the connection was closed by the other side (AppServiceClosedStatus %d)", int(e.Status())));
        });
        {
            std::lock_guard<std::mutex> lock(gOutMutex);
            o->connection = c;
        }
        const AppServiceConnectionStatus status = co_await c.OpenAsync();
        if (status != AppServiceConnectionStatus::Success) {
            const char* said = status == AppServiceConnectionStatus::AppNotInstalled        ? "its package is not installed"
                               : status == AppServiceConnectionStatus::AppUnavailable       ? "its package is unavailable (being updated, or not registered)"
                               : status == AppServiceConnectionStatus::AppServiceUnavailable ? "its package has no app service megler.play (made by an older Megler)"
                               : status == AppServiceConnectionStatus::NotAuthorized        ? "Windows did not allow it"
                               : status == AppServiceConnectionStatus::DisabledByPolicy     ? "a policy of the device's forbids it"
                                                                                             : "Windows refused the connection";
            failedOut(o, format("OpenAsync answered %d: ", int(status)) + said);
            co_return;
        }
        if (o->ended.load()) {
            c.Close();
            co_return;
        }
        shellLog::write("play service: the connection to " + o->package + " is open, after " + seconds(msSince(o->started)) + "; it is asked for " + o->request);
        ValueSet message;
        message.Insert(L"request", box_value(widen(o->request)));
        const AppServiceResponse response = co_await c.SendMessageAsync(message);
        if (response.Status() != AppServiceResponseStatus::Success) {
            failedOut(o, format("its answer did not come (AppServiceResponseStatus %d)", int(response.Status())));
            co_return;
        }
        const ValueSet answer = response.Message();
        const bool taken = answer && answer.HasKey(L"taken") && unbox_value_or<bool>(answer.Lookup(L"taken"), false);
        if (!taken) {
            const std::string why = answer && answer.HasKey(L"why") ? narrow(unbox_value_or<hstring>(answer.Lookup(L"why"), L"")) : std::string("no reason given");
            {
                std::lock_guard<std::mutex> lock(gOutMutex);
                o->refused = why;
            }
            failedOut(o, "it did not take the request: " + why);
            co_return;
        }
        if (!o->ended.load()) {
            o->state = MEGLER_BACKGROUND_OPEN;
            shellLog::write("play service: " + o->package + " took " + o->request + " in the background, " + seconds(msSince(o->started)) + " after the start");
        }
    } catch (const hresult_error& e) {
        failedOut(o, format("the connection failed (0x%08X: ", unsigned(e.code().value)) + narrow(e.message()) + ")");
    } catch (...) {
        failedOut(o, "the connection failed");
    }
}

/// The request asked again over a connection that is open (or opening): the package's app is handed it again -- a new
/// request of megler.PlaySplits' in the same app's folder. An answer that does not come is the connection's to say -- but for
/// a channel's, whose calls have waited long when it is asked again (megler.Ipc.keep): it is another connection's to open then.
fire_and_forget askAgainOut(std::shared_ptr<Outgoing> o) {
    co_await winrt::resume_background();
    for (int i = 0; i < 200 && o->state.load() == MEGLER_BACKGROUND_OPENING; i++) co_await std::chrono::milliseconds(50);
    AppServiceConnection c{nullptr};
    {
        std::lock_guard<std::mutex> lock(gOutMutex);
        c = o->connection;
    }
    if (!c || o->state.load() != MEGLER_BACKGROUND_OPEN) co_return;
    try {
        ValueSet message;
        message.Insert(L"request", box_value(widen(o->request)));
        const AppServiceResponse response = co_await c.SendMessageAsync(message);
        const bool heard = response.Status() == AppServiceResponseStatus::Success;
        shellLog::write("play service: " + o->package + " asked again for " + o->request + ": " +
                        (heard ? "handed over" : format("no answer (AppServiceResponseStatus %d)", int(response.Status()))));
        if (!heard && isIpcRequest(o->request)) failedOut(o, "it did not answer when it was asked again");
    } catch (...) {
        shellLog::write("play service: " + o->package + " could not be asked again for " + o->request);
    }
}

int startOut(const std::string& package, const std::string& request) {
    if (!requestKnown(request)) {
        shellLog::write("play service: " + package + " is not started in the background for " + request + ": no request of a kind known");
        return 0;
    }
    const std::wstring family = systemHost::appFamilyName(package);
    if (family.empty()) {
        shellLog::write("play service: " + package + " has no package of Megler's name: not started in the background");
        return 0;
    }
    std::shared_ptr<Outgoing> o;
    AppServiceConnection failed{nullptr};
    {
        std::lock_guard<std::mutex> lock(gOutMutex);
        auto it = gOut.find(keyOf(package, request));
        if (it != gOut.end() && it->second->state.load() > 0) {
            askAgainOut(it->second);
            return 1;
        }
        // (One that failed may be open still, unanswered: closed for the new one.)
        if (it != gOut.end()) {
            it->second->ended = true;
            failed = it->second->connection;
        }
        o = std::make_shared<Outgoing>();
        o->package = package;
        o->request = request;
        gOut[keyOf(package, request)] = o;
    }
    shellLog::write("play service: " + package + " is started in the background for " + request + " (" + narrow(family) + ", app service " +
                    narrow(serviceName) + ")");
    try {
        if (failed) failed.Close();
    } catch (...) {
    }
    openOut(o, family);
    return 1;
}

void endOut(const std::string& package, const std::string& request) {
    std::shared_ptr<Outgoing> o;
    AppServiceConnection c{nullptr};
    {
        std::lock_guard<std::mutex> lock(gOutMutex);
        auto it = gOut.find(keyOf(package, request));
        if (it == gOut.end()) return;
        o = it->second;
        gOut.erase(it);
        o->ended = true;
        c = o->connection;
    }
    const int was = o->state.exchange(MEGLER_BACKGROUND_NONE);
    shellLog::write("play service: " + package + " in the background for " + request + " is let go of, " + seconds(msSince(o->started)) + " after its start" +
                    (was == MEGLER_BACKGROUND_FAILED ? " (it had failed)" : ""));
    if (!c) return;
    try {
        c.Close();
    } catch (...) {
    }
}

int stateOut(const std::string& package, const std::string& request) {
    std::lock_guard<std::mutex> lock(gOutMutex);
    auto it = gOut.find(keyOf(package, request));
    if (it == gOut.end()) return MEGLER_BACKGROUND_NONE;
    const auto& o = it->second;
    // (A start no answer came to in so long is not to be had: Windows keeps an OpenAsync waiting for a process it cannot start.)
    if (o->state.load() == MEGLER_BACKGROUND_OPENING && o->watch.awakeMs() > TAKEN_WAIT_MS)
        failedOut(o, "it did not take the request in " + seconds(TAKEN_WAIT_MS) + " of Megler's running");
    return o->state.load();
}

/// Why the package did not take the request; empty where it did, or said nothing.
std::string refusedOut(const std::string& package, const std::string& request) {
    std::lock_guard<std::mutex> lock(gOutMutex);
    auto it = gOut.find(keyOf(package, request));
    return it == gOut.end() ? std::string() : it->second->refused;
}

// ---- the package asked

struct Incoming {
    int id = 0;
    BackgroundTaskDeferral deferral{nullptr};
    AppServiceConnection connection{nullptr};
    std::string caller, request;
    std::atomic<bool> requested{false}, done{false};
    Clock::time_point activated = Clock::now();
};

std::mutex gInMutex;
std::map<int, std::shared_ptr<Incoming>> gIn;
int gNextIn = 1;
/// The app was started here for a request (headless), and the user opened this package meanwhile (relaunch).
std::atomic<bool> gHeadless{false}, gRelaunch{false}, gEnding{false};
/// Each time the last connection goes, a number: the end waits LINGER_MS for none to come in its place.
std::atomic<int> gGeneration{0};
constexpr int LINGER_MS = 3000;
/// A process that took a channel's request (megler.Ipc: Google Play services' own, serving apps' processes) is kept this long
/// after its last connection went -- Windows suspends it meanwhile, and wakes it for the next app that asks -- so that the
/// next app's start does not wait for their process's cold start (some ten seconds on the HP Elite x3).
constexpr int IPC_LINGER_MS = 10 * 60000;
constexpr int WOKEN_WAIT_MS = 5000;
std::atomic<bool> gServedIpc{false};
Clock::time_point gHeadlessAt;
std::function<void()> gCoreStarter;
std::once_flag gCoreOnce;
std::mutex gStartMutex;
/// The compile of the app's code this process was started for (aotRequest): that it was, while it goes on, when it began, and
/// when the app's user opened the app meanwhile, in ms from then (-1: not).
std::atomic<bool> gCompileOnly{false}, gCompiling{false};
Clock::time_point gCompileBegan;
std::atomic<long long> gOpenedAt{-1};

/// This process, started for requests alone, let go of: the app stopped, its databases and files settled, the log written out,
/// and the process ended (Windows would only suspend it).
void endProcess(const std::string& why) {
    if (gEnding.exchange(true)) return;
    std::thread([why] {
        shellLog::write("play service: this process was started for another app's requests and ends now (" + why + "), " +
                        seconds(msSince(gHeadlessAt)) + " after the app started here; memory: " + platform::memorySummary());
        // (One that only compiled its app's code has no app to stop and no database: only the files dex2oat wrote.)
        const bool app = !gCompileOnly.load();
        // (Ended in the middle of the compile by anything but the ten minutes it may take -- Megler was closed or updated, and its
        // connection went with it --: said for the next one, which counts a compile its own process's end cut off.)
        if (gCompiling.load()) {
            const std::string package = appPackage::single().package;
            if (msSince(gCompileBegan) < LONGEST_MS - 60000) {
                files::write(aotFile(package, L"suspended"), "cut off as its process was ended (" + why + ")\r\n");
                megler_compile_left();
            }
            files::remove(aotFile(package, L"progress"));
        }
        if (app && (session::snapshot().state == session::State::running || session::snapshot().state == session::State::starting)) {
            session::stop();
            for (int i = 0; i < 60 && (session::snapshot().state == session::State::running || session::snapshot().state == session::State::starting); i++)
                std::this_thread::sleep_for(std::chrono::milliseconds(50));
        }
        if (app && !megler_settle_databases(2000)) shellLog::write("play service: a database was still locked as the process ended");
        megler_settle_files();
        if (gRelaunch.load()) {
            const std::string why = systemHost::startAgain(appPackage::single().package);
            shellLog::write(why.empty() ? std::string("play service: the app is started again, shown, as its user asked")
                                        : "play service: the app could not be started again, shown: " + why);
        }
        shellLog::write("play service: the process ends");
        shellLog::flush();
        logMirror::now();
        try {
            winrt::Windows::ApplicationModel::Core::CoreApplication::Exit();
        } catch (...) {
        }
        std::this_thread::sleep_for(std::chrono::milliseconds(2000));
        TerminateProcess(GetCurrentProcess(), 0);
    }).detach();
}

void finishIn(const std::shared_ptr<Incoming>& in, const std::string& why) {
    if (in->done.exchange(true)) return;
    bool last;
    {
        std::lock_guard<std::mutex> lock(gInMutex);
        gIn.erase(in->id);
        last = gIn.empty();
    }
    shellLog::write(format("play service: connection %d from %s", in->id, in->caller.c_str()) + (in->request.empty() ? "" : " (" + in->request + ")") +
                    " is over after " + seconds(msSince(in->activated)) + ": " + why + "; memory: " + platform::memorySummary());
    try {
        in->deferral.Complete();
    } catch (...) {
    }
    if (!last || !gHeadless.load()) return;
    const int generation = ++gGeneration;
    // (Kept longer where it serves channels -- but not when its user asked to have it shown: that start waits for this end.)
    const int linger = gServedIpc.load() && !gRelaunch.load() ? IPC_LINGER_MS : LINGER_MS;
    if (linger != LINGER_MS) shellLog::write(format("play service: no connection is left; this process serves channels and is kept %d min for the next", linger / 60000));
    std::thread([generation, linger] {
        std::this_thread::sleep_for(std::chrono::milliseconds(linger));
        // (Windows suspends this process while it lingers, and lets it go on for the next app that asks: the time may have run
        // out long ago then, and the connection that woke it is taken up only now.)
        if (linger != LINGER_MS) std::this_thread::sleep_for(std::chrono::milliseconds(WOKEN_WAIT_MS));
        bool none;
        {
            std::lock_guard<std::mutex> lock(gInMutex);
            none = gIn.empty();
        }
        if (none && gGeneration.load() == generation) endProcess(format("no connection is left, %.1f s after the last went", linger / 1000.0));
    }).detach();
}

/// BackgroundTaskCancellationReason's name: why Windows ended a connection's task -- a compile's among them, whose asking
/// Megler went out of sight (ExecutionTimeExceeded, SystemPolicy, ResourceRevocation are Windows's limits on a background
/// task; extendedBackgroundTaskTime, Package.appxmanifest, is to lift the first).
const char* cancellationName(BackgroundTaskCancellationReason reason) {
    switch (int(reason)) {
    case 0: return "Abort";
    case 1: return "Terminating";
    case 2: return "LoggingOff";
    case 3: return "ServicingUpdate";
    case 4: return "IdleTask";
    case 5: return "Uninstall";
    case 6: return "ConditionLoss";
    case 7: return "SystemPolicy";
    case 8: return "QuietHoursEntered";
    case 9: return "ExecutionTimeExceeded";
    case 10: return "ResourceRevocation";
    case 11: return "EnergySaver";
    default: return "a reason not known here";
    }
}

/// How much is left of the compile here, by how far it is and how long that took; a lot while nothing can be said.
long long compileLeftMs() {
    const int permille = megler_compile_progress();
    return permille > 20 ? msSince(gCompileBegan) * (1000 - permille) / permille : 3600000;
}

/// The compile here is left: the app's user opened the app, and it starts now. Said for the Megler that waits for the compile
/// and for the next one, and the process ends at once -- of the app nothing runs here, and what dex2oat has written so far is
/// taken away by the app's start (artvm/mg_artvm.c, compile_app). `again`: it was opened here, and is started again from here;
/// else who asked starts it.
void leaveCompile(bool again) {
    if (gEnding.exchange(true)) return; // (The compile was over just now: its own end starts the app again.)
    const std::string package = appPackage::single().package;
    files::write(aotFile(package, L"suspended"), "cut off by the app's user, who opened the app\r\n");
    megler_compile_left();
    files::write(aotFile(package, L"wanted"), "left when the app's user opened the app\r\n");
    files::write(aotFile(package, L"result"), format("%d\nthe app's user opened it, %d%% of the compile done\n", AOT_OPENED, std::max(0, megler_compile_progress()) / 10));
    files::remove(aotFile(package, L"progress"));
    shellLog::write(format("play service: the app's user opened it while its code was compiled here, %d%% done after ", std::max(0, megler_compile_progress()) / 10) +
                    seconds(msSince(gCompileBegan)) + ": the compile is left, and the app starts now");
    if (again) {
        const std::string why = systemHost::startAgain(package);
        shellLog::write(why.empty() ? std::string("play service: the app is started again, shown") : "play service: the app could not be started again, shown: " + why);
    }
    shellLog::flush();
    logMirror::now();
    try {
        winrt::Windows::ApplicationModel::Core::CoreApplication::Exit();
    } catch (...) {
    }
    std::this_thread::sleep_for(std::chrono::milliseconds(500));
    TerminateProcess(GetCurrentProcess(), 0);
}

/// While the app's code is compiled here: how far it is written for who waits, and its user's wish for the app looked for.
void watchCompile(const std::string& package) {
    std::thread([package] {
        const std::wstring progress = aotFile(package, L"progress"), opened = aotFile(package, L"opened");
        int written = -1;
        for (; gCompiling.load() && !gEnding.load(); std::this_thread::sleep_for(std::chrono::milliseconds(200))) {
            const int now = std::max(0, megler_compile_progress()) / 10;
            if (now > written && files::write(progress, std::to_string(now))) written = now;
            // (Asked by the package that starts this one in front: "opened" is taken once.)
            const bool asked = files::exists(opened);
            if (asked) files::remove(opened);
            if (asked && gOpenedAt.load() < 0) {
                if (compileLeftMs() > NEARLY_COMPILED_MS) return leaveCompile(false);
                gOpenedAt = msSince(gCompileBegan);
            }
            const long long at = gOpenedAt.load();
            if (at >= 0 && msSince(gCompileBegan) - at > 2 * NEARLY_COMPILED_MS) return leaveCompile(gRelaunch.load());
        }
    }).detach();
}

/// megler_compile_ahead_only's answer, on the core's thread: written where the asking Megler reads it, and this process ended.
void MEGLER_CB compiledHere(void*, int result, const char* said) {
    const std::string package = appPackage::isSingleApp() ? appPackage::single().package : std::string();
    gCompiling = false;
    if (gEnding.load()) return; // (Left for its user a moment ago: leaveCompile has said so.)
    const std::string line = format("%d\n", result) + (said ? said : "") + "\n";
    if (!package.empty()) {
        files::makeDirectories(appPackage::sharedFolder() + L"\\aot");
        files::remove(aotFile(package, L"progress"));
        if (!files::write(aotFile(package, L"result"), line))
            shellLog::write(format("play service: how the compile went could not be written (error %lu)", GetLastError()));
    }
    shellLog::write(format("play service: the app's code compiled ahead of time here (%d): ", result) + (said ? said : ""));
    endProcess("the app's code was compiled ahead of time, which was all it was started for");
}

/// This process, started for requests alone: marked so, with the file that says, to a package that starts this one in front,
/// that it still runs (waitForHeadlessEnd), held until it ends.
void markHeadless(const std::string& package) {
    static bool held = false;
    gHeadlessAt = Clock::now();
    gHeadless = true;
    startup::withoutWindow();
    if (held) return;
    held = relaunch::hold(appPackage::sharedFolder(), package + ".background");
    if (!held) shellLog::write(format("play service: the file that says this process runs could not be held (error %lu)", GetLastError()));
}

void makeCore() {
    std::call_once(gCoreOnce, [] {
        const Clock::time_point t = Clock::now();
        if (gCoreStarter) gCoreStarter();
        shellLog::write("play service: the core and the library made without a window, in " + seconds(msSince(t)));
    });
}

/// The app started here, with no window and no activity, for `request`: its first. Empty when it started; else why not.
/// For aotRequest, the core only compiles the app's code ahead of time and ends (megler_compile_ahead_only).
std::string startHeadless(const std::string& request) {
    if (!appPackage::isSingleApp()) return "Megler's own package serves no request so";
    makeCore();
    if (!appPackage::singleAppProblem().empty()) return "the app cannot run here: " + appPackage::singleAppProblem();
    std::optional<ApkEntry> entry;
    for (int i = 0; i < 100; i++) {
        entry = Library::instance().find(appPackage::singleAppId());
        if (entry && entry->analysed) break;
        std::this_thread::sleep_for(std::chrono::milliseconds(100));
    }
    if (!entry || !entry->analysed) return "the library has not read the app";
    if (!entry->report.ready()) return "the app is not ready to run";
    appPackage::takeHandover();
    if (request == aotRequest) {
        megler_compile_ahead_only(compiledHere, nullptr);
        files::makeDirectories(appPackage::sharedFolder() + L"\\aot");
        files::remove(aotFile(entry->report.package, L"opened"));
        gCompileBegan = Clock::now();
        gCompileOnly = true;
        gCompiling = true;
    } else {
        megler_start_activity((std::string(MEGLER_BACKGROUND_PREFIX) + request).c_str());
    }
    markHeadless(entry->report.package);
    // (no sound output, no extended execution, none of the phone's devices: player/Session.h)
    session::setHeadless(true);
    // (A surface nobody sees: the app starts no activity, and draws nothing; its size is a phone's.)
    if (!session::start(*entry, winrt::Windows::UI::Xaml::Controls::SwapChainPanel{nullptr}, 720, 1280, 320, 0, /*gamepadConnected=*/false)) {
        gHeadless = false;
        gCompiling = gCompileOnly = false;
        return "an app has run in this process already";
    }
    if (request == aotRequest) watchCompile(entry->report.package);
    shellLog::write("play service: " + entry->report.package + " started here with no window for " + request + "; memory: " + platform::memorySummary());
    return std::string();
}

/// storageRequest, with `running` the app's code running here. Empty when it was seen to.
std::string settleHere(bool running) {
    const std::string package = appPackage::single().package;
    if (package.empty()) return "this package has no app";
    makeCore();
    // (A process with a window goes on when this is over; one started for it ends once its connections have.)
    if (!running && !startup::isShown() && !gHeadless.load()) markHeadless(package);
    std::string apk;
    if (const std::optional<ApkEntry> entry = Library::instance().find(appPackage::singleAppId())) apk = narrow(entry->path);
    const Clock::time_point t = Clock::now();
    const bool settled = megler_settle_storage(package.c_str(), apk.empty() ? nullptr : apk.c_str());
    shellLog::write("play service: the storage of " + package + " seen to" + (running ? " while it runs" : "") + ", in " + seconds(msSince(t)) +
                    (settled ? "" : ": what was asked to be cleared is not all gone"));
    // Its data goes with the app stopped, as Android stops one: the process ends, and the next one it is asked of clears it.
    if (!settled && running && megler_clear_data_asked(package.c_str())) {
        if (!gHeadless.load()) gHeadlessAt = Clock::now();
        endProcess("the app's data is to be cleared, which takes a process it does not run in");
    }
    return std::string();
}

/// A request: handed to the app that runs here, or the app started for it. Empty when it is taken; else why not.
std::string takeRequest(const std::string& request) {
    if (!requestKnown(request)) return "no request of a kind known: " + request;
    if (isIpcRequest(request)) gServedIpc = true;
    std::unique_lock<std::mutex> lock(gStartMutex);
    if (gEnding.load()) return "this process is ending";
    const session::State state = session::snapshot().state;
    if (request == storageRequest) {
        const bool running = state == session::State::running || state == session::State::starting;
        // (An app that runs has its other requests taken meanwhile; none is started here while its files go.)
        if (running) lock.unlock();
        return settleHere(running);
    }
    if (request == aotRequest && gCompiling.load()) return std::string(); // (Asked again: under way, and said in the same files.)
    if (request == aotRequest && (state == session::State::running || state == session::State::starting))
        return AOT_RUNS;
    if (state == session::State::running || state == session::State::starting) {
        megler_start_activity((std::string(MEGLER_BACKGROUND_PREFIX) + request).c_str());
        shellLog::write(std::string("play service: ") + request + " handed to the app that runs here" + (gHeadless.load() ? " (with no window)" : ""));
        return std::string();
    }
    if (session::spent()) return "the app's run in this process has ended";
    return startHeadless(request);
}

fire_and_forget answer(std::shared_ptr<Incoming> in, AppServiceRequestReceivedEventArgs args) {
    auto deferral = args.GetDeferral();
    std::string request;
    try {
        ValueSet m = args.Request().Message();
        if (m && m.HasKey(L"request")) request = narrow(unbox_value_or<hstring>(m.Lookup(L"request"), L""));
    } catch (...) {
    }
    in->request = request;
    in->requested = true;
    shellLog::write(format("play service: connection %d from %s asks for %s, %.1f s after the activation", in->id, in->caller.c_str(), request.c_str(),
                           double(msSince(in->activated)) / 1000.0));
    co_await winrt::resume_background();
    // Answered at once, before the app is started here (its core, its library and its start take seconds, which the asking
    // side does not wait for on the connection): a start that fails after this ends the connection, which the asking side
    // hears (ServiceClosed).
    std::string why;
    if (!requestKnown(request)) why = "no request of a kind known: " + request;
    else if (gEnding.load()) why = "this process is ending";
    else if (!appPackage::isSingleApp()) why = "Megler's own package serves no request so";
    else if (request == aotRequest && !gCompileOnly.load() && (session::snapshot().state == session::State::running || session::snapshot().state == session::State::starting)) why = AOT_RUNS;
    else if (request != storageRequest && session::spent() && session::snapshot().state != session::State::running && session::snapshot().state != session::State::starting) why = "the app's run in this process has ended";
    ValueSet r;
    r.Insert(L"taken", box_value(why.empty()));
    if (!why.empty()) r.Insert(L"why", box_value(widen(why)));
    try {
        co_await args.Request().SendResponseAsync(r);
    } catch (...) {
    }
    deferral.Complete();
    if (!why.empty()) {
        finishIn(in, "the request was not taken: " + why);
        co_return;
    }
    try {
        why = takeRequest(request);
    } catch (...) {
        why = "it failed as it was taken";
    }
    if (!why.empty()) finishIn(in, "the request could not be taken: " + why);
}

} // namespace

int backgroundApp(const std::string& package, const std::string& request, int what) {
    if (what == MEGLER_BACKGROUND_START) return startOut(package, request);
    if (what == MEGLER_BACKGROUND_STATE) return stateOut(package, request);
    endOut(package, request);
    return 0;
}

void waitForHeadlessEnd(const std::string& package, bool opened) {
    const std::wstring shared = appPackage::sharedFolder();
    if (shared.empty() || relaunch::holdFile(shared, package + ".background").empty()) return;
    const Clock::time_point t = Clock::now();
    if (relaunch::waitForEnd(shared, package + ".background", 0)) return;
    // (A compile, by the file it says how far it is in: not left for the asking Megler's own next try of it.)
    if (opened && files::exists(aotFile(package, L"progress"))) files::write(aotFile(package, L"opened"), "1");
    const bool ended = relaunch::waitForEnd(shared, package + ".background", HEADLESS_END_WAIT_MS);
    const long long ms = msSince(t);
    if (ms > 100 || !ended)
        shellLog::write("play service: " + package + " runs with no window for a request; its start in front waited " + seconds(ms) +
                        (ended ? " for that process to end" : ", and it still runs: started all the same"));
}

void leaveCompileOf(const std::string& package) {
    // (Its progress is there while it goes on, or was left there by a process that Windows ended, which holds no file.)
    if (!package.empty() && files::exists(aotFile(package, L"progress"))) waitForHeadlessEnd(package);
}

void setCoreStarter(std::function<void()> start) { gCoreStarter = std::move(start); }

std::string compileAhead(const std::string& package, bool* cutOff, const std::function<void(int)>& progress) {
    if (cutOff) *cutOff = false;
    const std::wstring result = aotFile(package, L"result"), progressFile = aotFile(package, L"progress");
    const Clock::time_point t = Clock::now();
    std::string got, why;
    /*
     * A compile Megler was suspended in the middle of, or whose extended execution session Windows took back, or that went
     * on while Megler was out of sight -- where Windows keeps an app service's task for an asking app that is not in front
     * for so long -- is cut off, not failed: Subway Surfers' was "let go of, 777.8 s after its start (it had failed)" as the
     * owner minimized Megler during Update All (0.1.0.947, suspended for 13 minutes). Started again at once, up to
     * AOT_TRIES in all, where Megler is shown now; else said so (`cutOff`), for a later try (ui/SeparateApps.cpp). Its ten
     * minutes count the time Megler ran alone.
     */
    for (int attempt = 1;; attempt++) {
        files::remove(result);
        files::remove(progressFile);
        why.clear();
        // (The process of the try before, where it still ends, has its end waited for: a start meanwhile would find it ending.)
        if (attempt > 1) waitForHeadlessEnd(package, false);
        const extendedExecution::Stopwatch watch;
        if (!startOut(package, aotRequest)) return "its package could not be started out of sight";
        int failedFor = 0, told = -1;
        bool hidden = !extendedExecution::visible();
        for (;;) {
            std::this_thread::sleep_for(std::chrono::milliseconds(500));
            if (files::read(result, got) && !got.empty()) break;
            got.clear();
            std::string percent;
            if (progress && files::read(progressFile, percent) && !percent.empty() && atoi(percent.c_str()) != told) progress(told = atoi(percent.c_str()));
            // (Its app runs, or its user opened it before it took the request: when it does not run any more.)
            if (refusedOut(package, aotRequest) == AOT_RUNS) {
                endOut(package, aotRequest);
                if (cutOff) *cutOff = true;
                return "the app runs now";
            }
            hidden = hidden || !extendedExecution::visible();
            const int state = stateOut(package, aotRequest);
            // (Closed by the other side as its process ends: its result is written first, and read on the next turns.)
            if (state == MEGLER_BACKGROUND_FAILED || state == MEGLER_BACKGROUND_NONE) {
                if (++failedFor >= 6) {
                    why = "its process ended without saying how the compile went";
                    break;
                }
            }
            if (watch.awakeMs() > LONGEST_MS) {
                why = "it was not over in " + seconds(LONGEST_MS) + " of Megler's running";
                break;
            }
        }
        endOut(package, aotRequest);
        files::remove(progressFile);
        if (why.empty()) break;
        const bool interrupted = watch.interrupted();
        if (!interrupted && !hidden) break;
        // Said for the app's next compile (artvm/mg_artvm.c, compile_app): the cut it finds in its stamp was Megler's, not
        // its process's own end -- Windows ending it, over its memory -- which it counts, and compiles light after two.
        files::makeDirectories(appPackage::sharedFolder() + L"\\aot");
        if (!files::write(aotFile(package, L"suspended"), "cut off by Megler's suspension or its going out of sight\r\n"))
            shellLog::write(format("play service: %s.suspended could not be written (error %lu)", package.c_str(), GetLastError()));
        const std::string how = std::string(interrupted ? "Megler was suspended or its extended execution session taken back" : "Megler was out of sight") +
                                " during it (" + extendedExecution::duration(watch.totalMs()) + ", " + extendedExecution::duration(watch.awakeMs()) +
                                " of them running)";
        if (attempt < AOT_TRIES && extendedExecution::visible()) {
            shellLog::write("play service: " + package + "'s compile was cut off: " + why + "; " + how + ": started again, try " + std::to_string(attempt + 1) +
                            " of " + std::to_string(AOT_TRIES));
            continue;
        }
        shellLog::write("play service: " + package + "'s compile was cut off: " + why + "; " + how + ": " +
                        (attempt < AOT_TRIES ? "Megler is out of sight now, and it is tried again once Megler is shown" : "tried " + std::to_string(attempt) + " times"));
        if (cutOff) *cutOff = true;
        break;
    }
    if (!why.empty()) {
        shellLog::write("play service: " + package + "'s code was not compiled ahead of time: " + why + ", after " + seconds(msSince(t)));
        return why;
    }
    const size_t nl = got.find('\n');
    const int code = atoi(got.c_str());
    std::string said = nl == std::string::npos ? std::string() : got.substr(nl + 1);
    while (!said.empty() && (said.back() == '\n' || said.back() == '\r')) said.pop_back();
    if (code == AOT_OPENED) {
        shellLog::write("play service: " + package + "'s compile ahead of time was left after " + seconds(msSince(t)) + ": " + said);
        if (cutOff) *cutOff = true;
        return said;
    }
    shellLog::write(format("play service: %s's code compiled ahead of time out of sight (%d) in ", package.c_str(), code) + seconds(msSince(t)) + ": " + said);
    return code == MEGLER_COMPILED || code == MEGLER_COMPILED_ALREADY || code == MEGLER_COMPILE_NONE ? std::string() : said;
}

bool settleStorage(const std::string& package) {
    const auto measuredAt = [&package] {
        megler_storage_use use;
        return megler_storage_used(package.c_str(), nullptr, &use) ? use.measured_ms : 0;
    };
    const extendedExecution::Stopwatch watch;
    const int64_t before = measuredAt();
    if (!startOut(package, storageRequest)) return false;
    // (The ask goes as the cache does, and the app is measured right after.)
    while ((megler_clear_cache_asked(package.c_str()) || measuredAt() == before) && watch.awakeMs() < SETTLE_WAIT_MS) {
        const int state = stateOut(package, storageRequest);
        if (state == MEGLER_BACKGROUND_FAILED || state == MEGLER_BACKGROUND_NONE) break;
        std::this_thread::sleep_for(std::chrono::milliseconds(200));
    }
    endOut(package, storageRequest);
    return !megler_clear_cache_asked(package.c_str());
}

bool headless() { return gHeadless.load(); }
bool compiling() { return gCompiling.load(); }

void launchedWhileHeadless() {
    gRelaunch = true;
    try {
        systemHost::attach(systemHost::Hooks{}); // (Windows is asked from this window's thread to start the app again.)
    } catch (...) {
    }
    if (gCompiling.load()) {
        const long long left = compileLeftMs();
        if (left > NEARLY_COMPILED_MS) {
            // (Off the UI thread, which startAgain asks to open Megler.)
            std::thread([] { leaveCompile(true); }).detach();
            return;
        }
        gOpenedAt = msSince(gCompileBegan);
        shellLog::write("play service: the user opens the app, whose compile here has some " + seconds(left) + " left: it is started again, shown, once that is over");
        return;
    }
    shellLog::write("play service: the user opens the app, which runs here with no window for another app's request: it is started again, shown, "
                    "once that is over");
    bool none;
    {
        std::lock_guard<std::mutex> lock(gInMutex);
        none = gIn.empty();
    }
    if (none) endProcess("the user opened the app");
}

bool backgroundActivated(IBackgroundTaskInstance const& task) {
    AppServiceTriggerDetails details = task.TriggerDetails().try_as<AppServiceTriggerDetails>();
    if (!details) return false;
    if (std::wstring(details.Name()) != serviceName) {
        shellLog::write("play service: a connection to an app service of another name, " + narrow(std::wstring(details.Name())) + ": refused");
        return true;
    }
    auto in = std::make_shared<Incoming>();
    try {
        in->caller = narrow(std::wstring(details.CallerPackageFamilyName()));
    } catch (...) {
    }
    // Only Megler's own packages, which are one publisher's (the family name ends with its id).
    const std::wstring publisher = std::wstring(winrt::Windows::ApplicationModel::Package::Current().Id().PublisherId());
    const std::wstring caller = widen(in->caller);
    if (caller.size() <= publisher.size() + 1 || caller.compare(caller.size() - publisher.size(), publisher.size(), publisher) != 0 ||
        caller[caller.size() - publisher.size() - 1] != L'_') {
        shellLog::write("play service: a connection from " + in->caller + ", a package of another publisher's: refused");
        return true;
    }
    in->deferral = task.GetDeferral();
    in->connection = details.AppServiceConnection();
    {
        std::lock_guard<std::mutex> lock(gInMutex);
        in->id = gNextIn++;
        gIn[in->id] = in;
        ++gGeneration;
    }
    shellLog::write(format("play service: connection %d from %s, activated in the background (the app here %s); memory: ", in->id, in->caller.c_str(),
                           gHeadless.load() ? "runs with no window" : session::snapshot().state == session::State::running ? "runs" : "does not run yet") +
                    platform::memorySummary());
    task.Canceled([in](IBackgroundTaskInstance const&, BackgroundTaskCancellationReason reason) {
        finishIn(in, format("Windows canceled the task (BackgroundTaskCancellationReason %d, ", int(reason)) + cancellationName(reason) + ")");
    });
    in->connection.ServiceClosed([in](AppServiceConnection const&, AppServiceClosedEventArgs const& e) {
        finishIn(in, format("the asking app closed the connection (AppServiceClosedStatus %d)", int(e.Status())));
    });
    in->connection.RequestReceived([in](AppServiceConnection const&, AppServiceRequestReceivedEventArgs const& args) { answer(in, args); });
    std::weak_ptr<Incoming> weak = in;
    std::thread([weak] {
        // (A channel's connection is kept as long as the asking app keeps it: its process's channel lives that long, megler.Ipc.)
        for (int waited = 0;; waited += 500) {
            std::this_thread::sleep_for(std::chrono::milliseconds(500));
            auto in = weak.lock();
            if (!in || in->done.load()) return;
            const bool requested = in->requested.load();
            if (!requested && waited + 500 >= REQUEST_WAIT_MS) {
                finishIn(in, "no request came in " + seconds(REQUEST_WAIT_MS));
                return;
            }
            if (waited + 500 >= LONGEST_MS && !(requested && isIpcRequest(in->request))) {
                finishIn(in, "it was open " + seconds(LONGEST_MS) + ", the longest a connection is kept");
                return;
            }
        }
    }).detach();
    return true;
}

} // namespace megler::app::playService
