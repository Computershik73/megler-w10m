// A background task of the app's own process that keeps it running as it leaves the screen, on a phone (Windows 10 Mobile).
//
// An app with an extended execution session (shell/ExtendedExecution.h) is to run on out of sight. Windows' foreground manager
// asks whether it may as it pauses the app, some 0.3 s after its window is hidden -- and at times does not ask, with nothing
// before it otherwise (its own log, the HP Elite x3, 10.0.15254: "FM_IsApplicationStateBackgroundEligibile" is there or is not),
// and suspends the app in that moment, session and all. A session for saving data got in Suspending kept such an app running,
// but held off the closing too: an app the user closed in the task view stayed for the ten minutes of that session, and could
// not be opened meanwhile, with nothing said to it (no Consolidated, no Closed, no CloseRequested).
//
// A task that has begun by then is what the manager finds: it is asked for as the window is hidden and has begun 0.2 s later.
// The session stays the clock and the word: Windows takes it back at the task view's cross as at the end of its ten minutes, and
// the task ends with it (end); Windows suspends the app then as ever, and ends it where it was closed.
#pragma once

#include <winrt/Windows.ApplicationModel.Background.h>

#include <functional>

namespace megler::app::holdTask {

/// The app is on the screen for the first time: the task is registered a little later, off the UI thread. `settle` is called
/// where the process may be stopped with no Suspending to come (a task Windows cancelled, or one that ended after Windows had
/// suspended the app under it): it puts the app's files in order and calls its argument when it is done. Any thread.
void prepare(std::function<void(std::function<void()>)> settle);

/// The window is hidden and the app is to run on: the task is asked for.
void begin();

/// The app is to run on no longer, or is shown again: the task ends, or does not begin.
void end(const char* why);

/// App.cpp, as Windows suspends the app: whether the task keeps it running, the suspension being let go on. Waits up to 0.3 s
/// for a task asked for just now, and as long for the word that the app is being closed: not on the UI thread.
bool runsOn();
/// Whether there is such a task on this Windows.
bool known();

/// App::OnBackgroundActivated: this task. False for any other.
bool activated(winrt::Windows::ApplicationModel::Background::IBackgroundTaskInstance const& task);

} // namespace megler::app::holdTask
