// The application: entry point, lifecycle and the window.
//
// A code-only C++/WinRT XAML app, as gecko-w10m's and podium-w10m's shells
// are: no markup compiler, so the Application implements
// IXamlMetadataProvider itself (the framework asks for it) and builds the
// window content in code.
//
// The lifecycle is a phone's, and it is what a running Android app is told
// of (player/Session.h): leaving the app (the window no longer visible) or
// the phone suspending it pauses the app, coming back resumes it, and the
// window losing or gaining activation is its input focus.
#include "pch.h"

#include "megler.h"

#include "auto/AutoRun.h"
#include "library/Library.h"
#include "player/AudioHost.h"
#include "player/GfxHost.h"
#include "player/MediaControls.h"
#include "player/NotificationHost.h"
#include "player/NetworkState.h"
#include "player/PermissionHost.h"
#include "player/PhoneEvents.h"
#include "player/PhoneState.h"
#include "player/NfcHost.h"
#include "player/PlayService.h"
#include "player/Session.h"
#include "player/SystemHost.h"
#include "shell/AppPackage.h"
#include "shell/CardProbe.h"
#include "shell/ExtendedExecution.h"
#include "shell/HoldTask.h"
#include "shell/Files.h"
#include "shell/LogMirror.h"
#include "shell/PicturesDiag.h"
#include "shell/Platform.h"
#include "shell/WindowShape.h"
#include "shell/Report.h"
#include "shell/Settings.h"
#include "shell/ShellLog.h"
#include "shell/Startup.h"
#include "shell/Strings.h"
#include "shell/Text.h"
#include "ui/AppShell.h"
#include "ui/Theme.h"

#include <winrt/Windows.ApplicationModel.Background.h>

#include <chrono>
#include <exception>
#include <system_error>
#include <thread>

using namespace winrt;
using namespace winrt::Windows::ApplicationModel;
using namespace winrt::Windows::ApplicationModel::Activation;
using namespace winrt::Windows::ApplicationModel::Core;
using namespace winrt::Windows::UI::Xaml;

namespace megler::app {

namespace {

/// The core is up: the start's watch may ask it where the UI thread stands (megler_thread_where).
std::atomic<bool> gCoreUp{false};

/// What an exception says of itself, for the log.
std::string describe(std::exception_ptr exception) {
    try {
        if (exception) std::rethrow_exception(exception);
    } catch (const hresult_error& e) {
        return format("WinRT error 0x%08X: ", unsigned(e.code())) + narrow(e.message());
    } catch (const std::exception& e) {
        return e.what();
    } catch (...) {
        return "an exception of another kind";
    }
    return "no exception";
}

/// std::terminate on the UI thread -- an exception out of a noexcept function or a fire_and_forget coroutine -- said, with
/// the exception and the start's step, before abort() ends the process (whose own word the core says: "host: abort()").
[[noreturn]] void onTerminate() {
    shellLog::writeNow("FATAL: std::terminate on the UI thread (" + describe(std::current_exception()) + "), the start's step: " +
                       startup::current());
    abort();
}

/// What plays a running app's sound and what the system media controls show, said as Windows moves the app: whether Windows
/// suspends an app whose player plays, and with which controls, is then in the log (an HP Elite x3's Spotify, 894: suspended
/// five seconds after the screen was locked, its player playing).
void soundSaid(const char* when) {
    const auto audio = session::audio();
    if (!audio) return;
    shellLog::write(std::string("audio: ") + when + ": " + audio->describe() + "; the media controls: " + mediaControls::describe());
}

} // namespace

struct App : ApplicationT<App, Markup::IXamlMetadataProvider> {
    std::shared_ptr<ui::AppShell> shell_;
    /// Suspending was heard, and nothing since that says that the process runs again (goesOn).
    std::atomic<bool> suspended_{false};
    winrt::Windows::UI::Core::CoreDispatcher dispatcher_{nullptr}; // the window's
    bool contentMade_ = false;
    /// The core and the library, made once: by the window's content, or without a window for another app's request
    /// (player/PlayService.h), whichever comes first.
    std::once_flag coreMade_;
    std::string startFailure_;
    winrt::Windows::System::Display::DisplayRequest autoRunDisplayRequest_{nullptr};

    App() {
        // The log first, before anything that could throw.
        try {
            shellLog::initialize(platform::localStateDirectory());
        } catch (...) {
        }
        shellLog::write("Megler for Windows 10 Mobile " + platform::packageVersion() + " (" + platform::architecture() + ", " +
                        platform::deviceFamily() + " " + platform::osVersion() + ")" +
                        (platform::ownPackageVersion() != platform::packageVersion() ? ", its package " + platform::ownPackageVersion() : std::string()));
        // (Each thread has its own terminate handler: this is the UI thread's. Any thread's abort() the core says.)
        std::set_terminate(&onTerminate);
        // The start watched until the window is shown (shell/Startup.h): where the UI thread stands, once the core can say.
        startup::launched([](unsigned thread) -> std::string {
            if (!gCoreUp.load()) return std::string();
            char where[3000];
            return megler_thread_where(thread, where, sizeof(where)) ? std::string(where) : std::string("it could not be stopped to look");
        });
        // The logs' copies in the shared folder, where Save All Logs finds every package's: the runs before, which the log has
        // just put aside, and this run's as it goes (shell/LogMirror.h).
        logMirror::start();
        // Compatibility reports that wait to go (shell/Report.h): tried a little after the start, and whenever due.
        report::startSender();
        // A package started out of sight for another app's request makes the core without a window (player/PlayService.h).
        playService::setCoreStarter([this] { ensureCore(); });

        UnhandledException([](auto&&, UnhandledExceptionEventArgs const& e) {
            /*
             * An Xbox refuses a file of Megler's package that another of its partitions has mapped (ERROR_CROSS_PARTITION_VIOLATION,
             * "An invalid cross-partition private file/section access was attempted"): what XAML failed to load with it is
             * missing, nothing else is wrong, and Megler goes on rather than end (0.1.0.681, a font while a package was made).
             */
            if (e.Exception() == HRESULT_FROM_WIN32(1661 /* ERROR_CROSS_PARTITION_VIOLATION */)) {
                e.Handled(true);
                shellLog::write("ui: a XAML exception taken and gone on from: " + narrow(e.Message()));
                return;
            }
            shellLog::write("FATAL: unhandled XAML exception: " + narrow(e.Message()));
        });
        try {
            CoreApplication::UnhandledErrorDetected([](auto&&, UnhandledErrorDetectedEventArgs const& e) {
                try {
                    e.UnhandledError().Propagate();
                } catch (const hresult_error& error) {
                    shellLog::write("FATAL: unhandled WinRT error: " + narrow(error.message()));
                } catch (...) {
                    shellLog::write("FATAL: unhandled WinRT error, no detail");
                }
            });
        } catch (const hresult_error&) {
        }

        Suspending([this](auto&&, SuspendingEventArgs const& e) { suspending(e.SuspendingOperation()); });
        Resuming([this](auto&&, auto&&) {
            shellLog::write("app: resuming");
            goesOn();
            appPackage::probeDeployment("resumed");
            if (shell_) shell_->resuming();
            // A call takes the screen, and may have come and gone while Megler was suspended under it.
            phoneEvents::check();
            // And the network may have come or gone meanwhile, with no NetworkStatusChanged to a suspended app: said again if so.
            networkState::tell();
        });
        try {
            CoreApplication::Exiting([](auto&&, auto&&) {
                shellLog::write("app: exiting");
                shellLog::flush();
                logMirror::now();
            });
        } catch (const hresult_error&) {
        }
        /*
         * The app's place in the background, and the memory Windows allows it there, said: Spotify's music stopped when the
         * phone's screen went off, as a rule, and when it was minimized, now and then (a Lumia 650, 652), and nothing in the
         * log said whether Windows suspended it for its memory, as it does with an app over its background limit.
         *
         * The app's sound host is told too: an app that is silent there has its sound output let go of, which Windows takes
         * for an app playing and does not suspend (player/AudioHost.h: Twitter, Telegram and Facebook Lite ran on in the
         * background for hours, 695 and 696).
         */
        try {
            EnteredBackground([](auto&&, auto&&) {
                shellLog::write("app: in the background; memory: " + platform::memorySummary());
                soundSaid("as the app goes to the background");
                GfxHost::shared().trimForMemory(true);
                session::setBackground(true);
            });
            LeavingBackground([this](auto&&, auto&&) {
                shellLog::write("app: leaving the background; memory: " + platform::memorySummary());
                // (Settled as its task ended, and shown again before Windows stopped it: no Resuming comes.)
                if (suspended_) goesOn();
                if (winrt::Windows::System::MemoryManager::AppMemoryUsageLevel() < winrt::Windows::System::AppMemoryUsageLevel::High)
                    GfxHost::shared().restoreForForeground();
                session::setBackground(false);
            });
            winrt::Windows::System::MemoryManager::AppMemoryUsageLimitChanging(
                [](auto&&, winrt::Windows::System::AppMemoryUsageLimitChangingEventArgs const& e) {
                    shellLog::write("memory: Windows changes the app's limit from " + formattedByteCount(e.OldLimit()) + " to " +
                                    formattedByteCount(e.NewLimit()) + "; " + platform::memorySummary());
                });
            // And each step of the app's use up toward its limit, as Windows counts it: an app over it is ended without a word,
            // and the log's last lines then say how near it was.
            winrt::Windows::System::MemoryManager::AppMemoryUsageIncreased([](auto&&, auto&&) {
                using winrt::Windows::System::AppMemoryUsageLevel;
                const AppMemoryUsageLevel level = winrt::Windows::System::MemoryManager::AppMemoryUsageLevel();
                const char* said = level == AppMemoryUsageLevel::Low      ? "low"
                                   : level == AppMemoryUsageLevel::Medium ? "medium"
                                   : level == AppMemoryUsageLevel::High   ? "high"
                                                                          : "over its limit";
                shellLog::writeNow(std::string("memory: Windows counts the app's use as ") + said + " now: " + platform::memorySummary());
                if (level >= AppMemoryUsageLevel::High) GfxHost::shared().trimForMemory(false);
            });
        } catch (const hresult_error& e) {
            shellLog::write("app: the background's events are not there: " + narrow(e.message()));
        }
    }

    /// Windows suspends the app: at once, or, where Megler is to be kept running and Windows gives it more time yet
    /// (shell/ExtendedExecution.h, holdOffSuspension), once that is over. The UI thread.
    winrt::fire_and_forget suspending(SuspendingOperation operation) {
        shellLog::write("app: suspending");
        using extendedExecution::Kind;
        if (extendedExecution::held() == Kind::none || extendedExecution::visible() ||
            files::exists(platform::localStateDirectory() + L"\\flags\\no-suspend-extension")) {
            suspendNow(leftOf(operation));
            co_return;
        }
        const auto deferral = operation.GetDeferral();
        winrt::apartment_context ui;
        // A task of the app's own keeps it running (shell/HoldTask.h): Windows is let go on at once, and can close the app.
        co_await winrt::resume_background();
        const bool runsOn = holdTask::runsOn();
        co_await ui;
        if (runsOn) {
            shellLog::writeNow("app: suspended, and kept running by its task");
            deferral.Complete();
            co_return;
        }
        // (Not begun in time: an app is suspended then, as a suspension held off holds its closing off too. Megler's own work,
        // an install or a compile, is worth that.)
        if (holdTask::known() && !extendedExecution::wants(extendedExecution::Holder::work) && !extendedExecution::wants(extendedExecution::Holder::checks)) {
            if (extendedExecution::visible()) shellLog::write("app: shown again before it was suspended");
            else suspendNow(leftOf(operation));
            deferral.Complete();
            co_return;
        }
        const auto goesOn = std::make_shared<winrt::handle>(CreateEventW(nullptr, TRUE, FALSE, nullptr));
        extendedExecution::holdOffSuspension([goesOn] { SetEvent(goesOn->get()); });
        co_await winrt::resume_on_signal(goesOn->get());
        co_await ui;
        // (Shown again meanwhile, it is not suspended at all.)
        if (extendedExecution::visible()) shellLog::write("app: shown again before it was suspended");
        else suspendNow(std::max(leftOf(operation), 4000LL)); // (Held off, the time it named is over: a session taken back leaves an app some seconds too.)
        deferral.Complete();
    }

    /// How long Windows gives the app to be suspended in, ms.
    static long long leftOf(SuspendingOperation const& operation) {
        try {
            return std::chrono::duration_cast<std::chrono::milliseconds>(operation.Deadline() - winrt::clock::now()).count();
        } catch (const hresult_error&) {
            return 5000;
        }
    }

    /// The app's files put in order where Windows stops the process with no Suspending (shell/HoldTask.h), and `done` after it. Any thread.
    winrt::fire_and_forget settleHidden(std::function<void()> done) {
        try {
            co_await winrt::resume_foreground(dispatcher_);
            if (!suspended_ && !extendedExecution::visible()) suspendNow(4000);
        } catch (const hresult_error& e) {
            shellLog::write("app: not settled before it stops: " + narrow(e.message()));
        }
        done();
    }

    void suspendNow(long long leftMs) {
        suspended_ = true;
        // (From now until it resumes Megler's waits do not count the time: shell/ExtendedExecution.h, Stopwatch.)
        extendedExecution::setSuspended(true);
        soundSaid("as the app is suspended");
        session::setSuspended(true);
        if (shell_) shell_->suspending();
        // Windows freezes the app as it is: a database lock it held would keep the other apps' Play services waiting
        // until it came back (YouTube, suspended 16 s after its start with one, had every other app told "database is
        // locked" for three hours: a user's Lumia 950, 696). From here until the app resumes none of its threads begins
        // to read or write a database, and those in the middle of it are waited for. Windows says when this handler is
        // to be done (some five seconds from now on a phone), and may end an app that is not: the databases get what is
        // left of that once three seconds are kept for the rest of the handler (the files' second and the logs), no
        // less than the second they had before and no more than two, and half of it where Windows gives under two.
        long long databasesMs = leftMs - 3000;
        if (databasesMs > 2000) databasesMs = 2000;
        if (databasesMs < 1000) databasesMs = leftMs >= 2000 ? 1000 : leftMs / 2;
        if (databasesMs < 0) databasesMs = 0;
        shellLog::write(format("app: Windows gives %lld ms to suspend in, %d of them for the databases' locks", leftMs, int(databasesMs)));
        if (!megler_settle_databases(int(databasesMs))) shellLog::write("app: suspended with a database still locked");
        // And what the app wrote into its files' shared mappings, to the files: Windows may end it while it is suspended.
        if (platform::isXbox()) shellLog::write("app: settling shared files for suspension");
        megler_settle_files();
        if (platform::isXbox()) shellLog::write("app: trimming graphics for suspension");
        session::trimGraphicsForSuspend();
        shellLog::flush();
        // (And the log's copy in the shared folder, for Save All Logs: Windows may end the app while it is suspended.)
        logMirror::now();
        // (And the log where a diagnosis over USB asked for it: shell/PicturesDiag.h.)
        picturesDiag::exportNow();
    }

    /// Windows lets the process it had suspended run again: what Suspending above held back goes on. Any thread.
    void goesOn() {
        suspended_ = false;
        // (First of all: the app's threads that waited to read a database since it was suspended go on.)
        megler_resume_databases();
        extendedExecution::setSuspended(false);
        session::setSuspended(false);
    }

    /// What Windows says of how the app had ended, in megler.h's words (megler_run_config.ended_unseen).
    static int howEnded(ApplicationExecutionState before) {
        return before == ApplicationExecutionState::Terminated     ? MEGLER_ENDED_UNSEEN
               : before == ApplicationExecutionState::ClosedByUser ? MEGLER_ENDED_BY_USER
                                                                   : MEGLER_ENDED_OTHERWISE;
    }

    void OnLaunched(LaunchActivatedEventArgs const& args) {
        shellLog::write("app: launched (previous state " + std::to_string(int(args.PreviousExecutionState())) + ")");
        session::endedBefore(howEnded(args.PreviousExecutionState()));
        // The UI thread above normal: an app's threads at nice 0 run at normal (bionic/mg_bionic.c, mg_app_threads_give_way),
        // and the touches, keys and the window's events this thread takes go before them, as Android's input goes before an
        // app's threads.
        if (!SetThreadPriority(GetCurrentThread(), THREAD_PRIORITY_ABOVE_NORMAL))
            shellLog::write("app: the UI thread could not be set above normal (error " + std::to_string(GetLastError()) + ")");
        if (busyInBackground()) return;
        appPackage::probeDeployment("launched");
        // A diagnosis asked for over USB: its flags in place before an app runs, the log copied out (shell/PicturesDiag.h).
        startStep("looking for a diagnosis asked for over USB", [] { picturesDiag::start(); });
        // The flag probe-card: what a memory card lets Megler and the apps do, links to it included (shell/CardProbe.h).
        cardProbe::start();
        copySystemDlls();
        ensureContent();
        activate();
        /*
         * Restarted by Windows for an app that ended to be started again (megler_restart_asked; player/SystemHost.h, startAgain):
         * an app's own package opens its app as at any start; Megler's own is told which app of its library it ran.
         */
        const std::wstring arguments = std::wstring(args.Arguments());
        if (arguments.rfind(L"megler-restart", 0) == 0) shellLog::write("app: restarted by Windows for the app that ended to be started again");
        if (arguments.rfind(L"megler-restart:", 0) == 0 && shell_ && !appPackage::isSingleApp())
            shell_->openLink(winrt::Windows::Foundation::Uri(appPackage::linkScheme() + L":run?package=" + arguments.substr(15)));
        // A newer Megler copied to the phone's Pictures\Megler: installed by Windows's deployment engine.
        appPackage::installCopiedUpdate();
    }

    /// A megler: link (Package.appxmanifest, the protocol), by which a package of Megler's asks another: an APK an app's own
    /// package hands over to install, an app a launcher starts.
    void OnActivated(IActivatedEventArgs const& args) {
        shellLog::write(format("app: activated (kind %d, previous state %d)", int(args.Kind()), int(args.PreviousExecutionState())));
        session::endedBefore(howEnded(args.PreviousExecutionState()));
        if (busyInBackground()) return;
        appPackage::probeDeployment("activated");
        ensureContent();
        activate();
        if (args.Kind() == ActivationKind::Protocol && shell_) shell_->openLink(args.as<ProtocolActivatedEventArgs>().Uri());
        // A toast of an app's, or a button on it that opens a page (player/NotificationHost.h): the app is told; one Megler plays and
        // that does not run is started, as its own package just was.
        if (args.Kind() == ActivationKind::ToastNotification) {
            const std::string package = notificationHost::activated(args);
            if (shell_ && !package.empty() && !appPackage::isSingleApp() && package != systemHost::runningPackage())
                shell_->openLink(winrt::Windows::Foundation::Uri(appPackage::linkScheme() + L":run?package=" + widen(package)));
        }
    }

    /// A background task of the package's, run in this process (Windows 10 1607's single-process model): an Android app's
    /// card emulation, a reader's APDUs (player/NfcHost.h, docs/NFC.md). No window is made for it.
    /// And another package of Megler's that starts this one out of sight for a request of its app's (player/PlayService.h): the
    /// Play Store for an app's licence check.
    void OnBackgroundActivated(winrt::Windows::ApplicationModel::Activation::BackgroundActivatedEventArgs const& args) {
        // A process that was suspended runs again for the task: Google Play services' own, with no window, which an app that is
        // in front again asks for (megler.Ipc.keep). Whether Windows says Resuming to it too the log tells; its threads must not
        // go on waiting for a database until its user opens it.
        if (suspended_) {
            shellLog::write("app: runs again, for a background task");
            goesOn();
            networkState::tell();
        }
        if (holdTask::activated(args.TaskInstance())) return;
        if (playService::backgroundActivated(args.TaskInstance())) return;
        if (notificationHost::backgroundActivated(args.TaskInstance())) return;
        if (!NfcHost::backgroundActivated(args.TaskInstance())) shellLog::write("app: a background task of no kind known here");
    }

    /// Opened by its user while its app runs here with no window for another app's request (player/PlayService.h): a line says
    /// so, and the app is started again, shown, once that is over (its run here has no screen to give); at once where the app's
    /// code is compiled here, which is left for later. True then.
    bool busyInBackground() {
        if (!playService::headless()) return false;
        try {
            using namespace winrt::Windows::UI::Xaml::Controls;
            TextBlock text;
            text.Text(hs(i18n::t(playService::compiling() ? "app.compiledInBackground" : "app.busyInBackground")));
            text.TextWrapping(TextWrapping::Wrap);
            text.Margin(ThicknessHelper::FromUniformLength(24));
            text.VerticalAlignment(VerticalAlignment::Center);
            Window::Current().Content(text);
            Window::Current().Activate();
        } catch (...) {
            shellLog::writeNow("app: the window could not say the app is busy: " + describe(std::current_exception()));
        }
        playService::launchedWhileHeadless();
        return true;
    }

    /// An APK (or a bundle) opened in Megler from the phone's file manager or another app (Package.appxmanifest, the
    /// file type association): installed once the user says yes, as one picked in the Library.
    void OnFileActivated(FileActivatedEventArgs const& args) {
        shellLog::write(format("app: opened with %u file(s)", unsigned(args.Files().Size())));
        ensureContent();
        activate();
        for (auto const& item : args.Files()) {
            if (auto file = item.try_as<winrt::Windows::Storage::StorageFile>()) {
                if (shell_) shell_->installApkFile(file);
                break;
            }
        }
    }

    /// Once, and again after the setting changes. Windows does not resize a window before it is shown.
    static void sizeNewWindow() {
        if (platform::isMobile() || platform::isXbox()) return;
        const bool wide = settings::get(settings::windowShape, "") != "portrait";
        const winrt::hstring shape = wide ? L"landscape" : L"portrait";
        // Not settings.ini: an app's package reads Megler's there too.
        auto kept = winrt::Windows::Storage::ApplicationData::Current().LocalSettings().Values();
        const auto last = kept.TryLookup(L"windowSized");
        // (No text: a Megler before the setting, which made windows portrait.)
        if (last && winrt::unbox_value_or<winrt::hstring>(last, L"portrait") == shape) return;
        const auto size = wide ? windowShape::landscape() : windowShape::portrait();
        const bool sized = winrt::Windows::UI::ViewManagement::ApplicationView::GetForCurrentView().TryResizeView(size);
        shellLog::write(format("app: the window is given its shape, %.0fx%.0f DIPs: %s", double(size.Width), double(size.Height),
                               sized ? "done" : "Windows would not"));
        if (sized) kept.Insert(L"windowSized", winrt::box_value(shape));
    }

    /// The window shown: Windows takes the splash screen away at the first frame after this. Then what the start leaves
    /// for after it: the copies of the package's Google APKs, on a thread of their own (Library::afterStart).
    void activate() {
        // (Activated again later -- a megler: link, a file opened in Megler -- it is no step of the start.)
        if (startup::isShown()) {
            Window::Current().Activate();
            return;
        }
        startStep("showing the window", [] { Window::Current().Activate(); });
        startStep("sizing a new window", [] { sizeNewWindow(); });
        startup::shown();
        try {
            Library::instance().afterStart();
        } catch (...) {
            shellLog::writeNow("FATAL: the copies of the package's APKs could not be begun: " + describe(std::current_exception()));
        }
    }

    /// One step of the start, said before it begins (shell/Startup.h). What it throws is said as FATAL with the step, and
    /// the start goes on: a library that cannot be read, a theme that cannot be had, leave a window that says so, not none.
    template <typename Step>
    bool startStep(const char* what, Step&& run) {
        startup::step(what);
        try {
            run();
            return true;
        } catch (...) {
            const std::string why = describe(std::current_exception());
            shellLog::writeNow(std::string("FATAL: the start's step \"") + what + "\" failed: " + why);
            if (startFailure_.empty()) startFailure_ = std::string(what) + ": " + why;
        }
        return false;
    }

    /// What is shown when the screens could not be made: why, where the log is.
    void showStartFailure() {
        try {
            using namespace winrt::Windows::UI::Xaml::Controls;
            TextBlock text;
            text.Text(hs(i18n::t("app.startFailed", {{"why", startFailure_}})));
            text.TextWrapping(TextWrapping::Wrap);
            text.Margin(ThicknessHelper::FromUniformLength(24));
            text.VerticalAlignment(VerticalAlignment::Center);
            Window::Current().Content(text);
        } catch (...) {
            shellLog::writeNow("FATAL: not even the page that says why could be shown: " + describe(std::current_exception()));
        }
    }

    // The flag copy-system-dlls: system files of the phone's copied into
    // LocalState, to be read on the PC with a disassembler -- what an
    // address of theirs in a crash report is, which no public symbols say
    // for the phone's build, or why Windows does what it does. Which ones
    // the flag file's text says, by their names in System32; with none,
    // ntdll.dll and KERNELBASE.dll.
    static void copySystemDlls() {
        const std::wstring local = platform::localStateDirectory();
        std::string named;
        if (!files::read(local + L"\\flags\\copy-system-dlls", named)) return;
        std::vector<std::string> names(1);
        for (const char c : named) {
            // (A name alone, no path.)
            if (std::isalnum(static_cast<unsigned char>(c)) || c == '.' || c == '_' || c == '-') names.back() += c;
            else if (!names.back().empty()) names.emplace_back();
        }
        if (names.back().empty()) names.pop_back();
        if (names.empty()) names = {"ntdll.dll", "KERNELBASE.dll"};
        for (const std::string& name : names) {
            const bool ok = files::copy(L"C:\\Windows\\System32\\" + widen(name), local + L"\\" + widen(name));
            shellLog::write("flags: copy-system-dlls: " + name + (ok ? " copied" : " could not be copied"));
        }
    }

    /// The settings, Megler's language, the core and the library: what the screens and a run need, and a run without a window
    /// too (player/PlayService.h). Once.
    void ensureCore() {
        std::call_once(coreMade_, [this] { makeCore(); });
    }

    static void askAhead() {
        try {
            std::thread([] {
                try {
                    winrt::init_apartment(winrt::apartment_type::multi_threaded);
                } catch (...) {
                }
                notificationHost::prepare();
                permissionHost::prepare();
            }).detach();
        } catch (const std::system_error&) {
        }
    }

    void makeCore() {
        // The folder of the flag files (core: mg_flag; ui/UiShots.h): the Device Portal puts files into a folder, but makes none.
        files::makeDirectories(platform::localStateDirectory() + L"\\flags");
        startStep("reading the settings", [] { settings::load(platform::localStateDirectory(), appPackage::sharedFolder(), appPackage::single().package); });
        // Megler's own language, as Settings choose it (shell/Text.h): before any screen is made.
        i18n::choose(settings::get(settings::uiLanguage, ""));
        shellLog::write("ui: Megler's texts in " + i18n::language() + " (Windows' languages: " + [] {
            std::string all;
            for (const std::string& tag : i18n::windowsLanguages()) all += (all.empty() ? "" : ", ") + tag;
            return all.empty() ? std::string("none said") : all;
        }() + (settings::get(settings::uiLanguage, "").empty() ? ")" : "; Settings: " + settings::get(settings::uiLanguage, "") + ")"));
        // The core, before any screen asks it anything. Its answer -- can
        // Android code run here -- is in the log and on the screens.
        startStep("starting the core", [] { platform::initializeCore(); });
        gCoreUp = true;
        // (Apps' names are read in the phone's language.)
        startStep("telling the core the phone's language", [] { phoneState::tellLocale(); });
        // An app's own package starts its app in a moment, which wants to know what the phone is.
        if (appPackage::isSingleApp()) {
            phoneState::prepare();
            // And its app asks in a moment what Windows is slow to say (player/AskedAhead.h).
            askAhead();
        }
        startStep("reading the library", [] { Library::instance().load(); });
    }

    void ensureContent() {
        if (contentMade_) return;
        contentMade_ = true;
        ensureCore();

        startStep("setting the window's bounds", [] {
            using winrt::Windows::UI::ViewManagement::ApplicationView;
            using winrt::Windows::UI::ViewManagement::ApplicationViewBoundsMode;
            auto view = ApplicationView::GetForCurrentView();
            // Content stays out from under the status bar and the navigation bar
            // (the player takes the whole display back: ui/AppShell.cpp).
            view.SetDesiredBoundsMode(ApplicationViewBoundsMode::UseVisible);
            if (!platform::isMobile() && (!platform::isXbox() || platform::asXbox())) {
                // (An Xbox shows an app on the whole television, at 960 by 540 of its pixels, whatever it asks; a PC's Megler
                // under the flag as-xbox opens its window so.)
                using winrt::Windows::UI::ViewManagement::ApplicationViewWindowingMode;
                if (platform::asXbox()) {
                    const winrt::Windows::Foundation::Size size(960, 540);
                    view.PreferredLaunchViewSize(size);
                    view.PreferredLaunchWindowingMode(ApplicationViewWindowingMode::PreferredLaunchViewSize);
                    view.TryResizeView(size);
                } else {
                    view.PreferredLaunchWindowingMode(ApplicationViewWindowingMode::Auto);
                }
            }
        });

        startStep("loading the screens' styles", [] { ui::installStyles(); });
        const bool made = startStep("making the screens", [this] {
            auto shell = std::make_shared<ui::AppShell>();
            Window::Current().Content(shell->root());
            shell_ = std::move(shell);
        });
        if (!made) {
            shell_.reset();
            showStartFailure();
        }
        Window window = Window::Current();
        dispatcher_ = window.Dispatcher();
        holdTask::prepare([this](std::function<void()> done) { settleHidden(std::move(done)); });

        // What a running app hears of the window (player/Session.h).
        window.VisibilityChanged([](auto&&, winrt::Windows::UI::Core::VisibilityChangedEventArgs const& e) {
            static bool wasHidden = false;
            shellLog::write(e.Visible() ? "app: visible" : "app: no longer visible");
            // While hidden, the user may change Windows' notification or location settings: drop the answer asked ahead and
            // ask again in the background once the app is in front again (before Permissions.forget() triggers a main-thread call).
            if (!e.Visible()) {
                wasHidden = true;
                notificationHost::forgetAhead();
                permissionHost::forgetAhead();
            } else if (wasHidden) {
                wasHidden = false;
                askAhead();
            }
            // (Shown again: an extended execution session Windows took back is asked for again, for whoever still wants one.)
            extendedExecution::setVisible(e.Visible());
            session::setVisible(e.Visible());
        });
        window.Activated([](auto&&, winrt::Windows::UI::Core::WindowActivatedEventArgs const& e) {
            const bool focused = e.WindowActivationState() != winrt::Windows::UI::Core::CoreWindowActivationState::Deactivated;
            shellLog::write(format("app: window activation state %d", int(e.WindowActivationState())));
            // (Another window is in front of it, still in sight: Windows' own question, a phone's action center with its switch of the location,
            // Windows' Settings beside it on a PC. What was asked ahead may be otherwise after it.)
            if (!focused) {
                notificationHost::forgetAhead();
                permissionHost::forgetAhead();
            }
            session::setFocused(focused);
        });
        window.SizeChanged([](auto&&, winrt::Windows::UI::Core::WindowSizeChangedEventArgs const& e) {
            shellLog::write(format("app: window size %.0fx%.0f", double(e.Size().Width), double(e.Size().Height)));
        });
        startAutoRun();
        if (shell_) startStep("opening the app", [this] { shell_->openAtOnce(); });
    }

    /// A build made with tools/build-appx.sh --auto runs its checks now,
    /// unattended (auto/AutoRun.h); any other build does nothing.
    void startAutoRun() {
        const std::string description = "Megler " + platform::packageVersion() + " (" + platform::architecture() + ", " +
                                        platform::deviceFamily() + " " + platform::osVersion() + ")";
        if (!autorun::start(description)) return;
        // Nobody touches the phone meanwhile: keep its screen on, or it locks
        // and suspends the app mid-run.
        try {
            autoRunDisplayRequest_ = winrt::Windows::System::Display::DisplayRequest();
            autoRunDisplayRequest_.RequestActive();
        } catch (const hresult_error& e) {
            shellLog::write("auto run: DisplayRequest failed: " + narrow(e.message()));
        }
        // And if the app is left anyway (a phone suspends an app the moment
        // it isn't in front -- that froze podium-w10m's first on-device run
        // three tests in), ask to keep running in the background.
        requestExtendedExecution();
    }

    void requestExtendedExecution() {
        // (The process's one session, which Megler's own work and a Java app's Keeps Running may want too: shell/ExtendedExecution.h.)
        extendedExecution::want(extendedExecution::Holder::checks, "the auto run's checks", [](bool resumed) {
            shellLog::write(std::string("auto run: background execution revoked (") + (resumed ? "resumed" : "system policy") + ")");
        });
    }

    // IXamlMetadataProvider: no custom XAML types.
    Markup::IXamlType GetXamlType(Interop::TypeName const&) { return nullptr; }
    Markup::IXamlType GetXamlType(hstring const&) { return nullptr; }
    com_array<Markup::XmlnsDefinition> GetXmlnsDefinitions() { return {}; }
};

} // namespace megler::app

int __stdcall wWinMain(HINSTANCE, HINSTANCE, PWSTR, int) {
    megler::app::shellLog::bootMark("wWinMain reached");
    // What the shell makes and finds no room for is tried again in the addresses the core keeps in reserve, as what the app and
    // the core make is; with none left it throws, as ever. Thrown on a thread of the app's, through the core's C, it is the
    // process's end.
    std::set_new_handler([] {
        if (!megler_spare_addresses()) throw std::bad_alloc();
    });
    // The entry thread must be MTA; Application::Start makes the ASTA UI
    // thread itself (an STA entry thread makes CoreApplication throw
    // RPC_E_WRONG_THREAD).
    winrt::init_apartment(winrt::apartment_type::multi_threaded);
    Application::Start([](auto&&) {
        megler::app::shellLog::bootMark("XAML started");
        winrt::make<megler::app::App>();
    });
    return 0;
}
