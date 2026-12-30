// An Android app's notifications as Windows' toasts: megler_notification_host (core/include/megler.h). The core decides which of the
// app's are for the user to see, and how (the framework's megler.Notifications); here each becomes a toast of the package the app
// runs in -- an app's own package has its name and icon at the toast's head, one that Megler plays has its name under the text --,
// and what the user does with it goes back (megler_notification_answer).
//
//   show    a toast with the app's words, its two pictures (written beside the app's other files: LocalState\notifications), its
//           buttons, a field for a reply where one takes words. The same key again takes the earlier one's place. A quiet one shows no
//           banner and waits in the action centre; a call or an alarm stays until it is answered.
//   hide    taken out of the action centre, and off the screen.
//   pressed The toast itself, or a button that opens a page: Windows brings the app's window to the front (App.cpp, OnActivated),
//           and the app starts the page. Any other button and a reply work without it (OnBackgroundActivated: a task of the package's in
//           the app's own process). Put away with a finger while it is a banner: told too; out of the action centre: not told.
//
// The app has to run for the buttons and the reply. A toast its process left behind starts the app, which opens the page the
// notification was for (megler_start_activity, MEGLER_NOTIFICATION_PREFIX): the framework keeps that intent in a file.
//
// Whether toasts are shown at all is the user's (Windows' settings, Notifications & actions, by package). What a notification says is
// in no line of the log.
#pragma once

#include "megler.h"

#include <winrt/Windows.ApplicationModel.Activation.h>
#include <winrt/Windows.ApplicationModel.Background.h>

#include <string>

namespace megler::app::notificationHost {

/// Asks Windows whether the app's notifications are shown, for the app's first question (player/AskedAhead.h). On a thread of
/// the multithreaded apartment.
void prepare();
/// Forgets any answer asked ahead (App.cpp, when the window is no longer visible or in front).
void forgetAhead();
/// The callbacks for megler_run_config.notifications.
megler_notification_host callbacks();

/// UI thread: Windows opened or brought back the app for a toast of its. The Android package that posted it; what was pressed
/// goes to the app when it runs here.
std::string activated(winrt::Windows::ApplicationModel::Activation::IActivatedEventArgs const& args);

/// A background task of the package's: true when it was a toast's button, which is told to the app.
bool backgroundActivated(winrt::Windows::ApplicationModel::Background::IBackgroundTaskInstance const& task);

} // namespace megler::app::notificationHost
