// Update All by itself at the first start of a new Megler that finds apps made by another (shell/AfterUpdate.h decides): the
// Library's own Update All, its progress in the Library, once for each version and resumed at the next start if Megler was
// closed in the middle of it; waiting, and saying why in the Library, while the battery is low and the phone not charging
// or an app runs in Megler.
#pragma once

#include <string>

namespace megler::app::ui {
class AppShell;
}

namespace megler::app::ui::afterUpdate {

/// Megler, at every poll (UI thread): looks about once a second until it is done for this version.
void tick(AppShell& shell);
/// What the Library says while it waits; empty when it does not.
std::string waiting();

} // namespace megler::app::ui::afterUpdate
