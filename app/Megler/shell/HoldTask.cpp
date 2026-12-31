#include "pch.h"

#include "shell/HoldTask.h"

#include "shell/Platform.h"
#include "shell/ShellLog.h"
#include "shell/Strings.h"

#include <winrt/Windows.System.Threading.h>

#include <condition_variable>
#include <mutex>

namespace megler::app::holdTask {
namespace {

using namespace winrt::Windows::ApplicationModel::Background;

constexpr const wchar_t* taskName = L"megler.hold";

std::mutex gMutex; // guards everything below; never held across a call to Windows
std::condition_variable gBegan;
ApplicationTrigger gTrigger{nullptr};
BackgroundTaskDeferral gDeferral{nullptr}; // the task runs
std::function<void(std::function<void()>)> gSettle;
bool gPreparing = false;
bool gWanted = false;    // begin, and no end since
bool gAsked = false;     // asked for since, and not begun yet
bool gSuspended = false; // Windows suspended the app while the task ran: no Suspending comes as it ends

/// The task's deferral, if it runs, and whether the app's files are to be settled before it is let go of.
BackgroundTaskDeferral taken(bool cancelled, bool& settle) {
    std::lock_guard<std::mutex> lock(gMutex);
    gWanted = gAsked = false;
    settle = cancelled || gSuspended;
    gSuspended = false;
    return std::exchange(gDeferral, nullptr);
}

void finish(const std::string& why, bool cancelled) {
    bool settle = false;
    const BackgroundTaskDeferral task = taken(cancelled, settle);
    gBegan.notify_all();
    if (!task) return;
    shellLog::writeNow("background: the task that kept the app running ends: " + why);
    if (settle && gSettle) gSettle([task] { task.Complete(); });
    else task.Complete();
}

void registerTask() {
    try {
        const auto access = BackgroundExecutionManager::RequestAccessAsync().get();
        // (One of an earlier process: its trigger went with that.)
        for (auto const& [id, task] : BackgroundTaskRegistration::AllTasks())
            if (task.Name() == taskName) task.Unregister(false);
        const ApplicationTrigger trigger;
        BackgroundTaskBuilder b;
        b.Name(taskName);
        b.SetTrigger(trigger);
        b.Register();
        {
            std::lock_guard<std::mutex> lock(gMutex);
            gTrigger = trigger;
        }
        shellLog::write(format("background: the task that keeps the app running as it leaves the screen is registered (background access %d)", int(access)));
    } catch (const winrt::hresult_error& e) {
        shellLog::write(format("background: no task to keep the app running as it leaves the screen (0x%08X)", unsigned(e.code().value)));
    }
}

} // namespace

void prepare(std::function<void(std::function<void()>)> settle) {
    if (!platform::isMobile()) return;
    {
        std::lock_guard<std::mutex> lock(gMutex);
        if (gPreparing) return;
        gPreparing = true;
        gSettle = std::move(settle);
    }
    // (Not beside the app's start.)
    winrt::Windows::System::Threading::ThreadPoolTimer::CreateTimer([](auto&&) { registerTask(); }, std::chrono::seconds(2));
}

void begin() {
    ApplicationTrigger trigger{nullptr};
    {
        std::lock_guard<std::mutex> lock(gMutex);
        if (!gTrigger || gDeferral) return;
        trigger = gTrigger;
        gWanted = gAsked = true;
        gSuspended = false;
    }
    [](ApplicationTrigger trigger) -> winrt::fire_and_forget {
        co_await winrt::resume_background();
        std::string refused;
        try {
            const auto r = co_await trigger.RequestAsync();
            if (r != ApplicationTriggerResult::Allowed && r != ApplicationTriggerResult::CurrentlyRunning)
                refused = format("ApplicationTriggerResult %d", int(r));
        } catch (const winrt::hresult_error& e) {
            refused = format("0x%08X", unsigned(e.code().value));
        }
        if (refused.empty()) co_return;
        shellLog::write("background: Windows does not begin the task that keeps the app running (" + refused + ")");
        {
            std::lock_guard<std::mutex> lock(gMutex);
            gAsked = false;
        }
        gBegan.notify_all();
    }(trigger);
}

void end(const char* why) { finish(why, false); }

bool runsOn() {
    std::unique_lock<std::mutex> lock(gMutex);
    gBegan.wait_for(lock, std::chrono::milliseconds(300), [] { return gDeferral || !gAsked; });
    if (!gDeferral) return false;
    // (An app being closed is suspended for it: Windows takes the session back beside that, some milliseconds before or after,
    // and the task ends. It is suspended as ever then, its files put in order: let go on, Windows would end it at once.)
    gBegan.wait_for(lock, std::chrono::milliseconds(300), [] { return !gDeferral; });
    if (!gDeferral) return false;
    gSuspended = true;
    return true;
}

bool known() {
    std::lock_guard<std::mutex> lock(gMutex);
    return bool(gTrigger);
}

bool activated(IBackgroundTaskInstance const& task) {
    if (task.Task().Name() != taskName) return false;
    task.Canceled([](auto&&, BackgroundTaskCancellationReason reason) {
        finish(format("Windows cancels it (BackgroundTaskCancellationReason %d)", int(reason)), true);
    });
    const BackgroundTaskDeferral deferral = task.GetDeferral();
    bool wanted;
    {
        std::lock_guard<std::mutex> lock(gMutex);
        wanted = gWanted && !gDeferral;
        gAsked = false;
        if (wanted) gDeferral = deferral;
    }
    gBegan.notify_all();
    if (wanted) shellLog::writeNow("background: a task keeps the app running out of sight");
    else deferral.Complete();
    return true;
}

} // namespace megler::app::holdTask
