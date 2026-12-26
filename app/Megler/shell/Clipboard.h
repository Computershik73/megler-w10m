// Text put on Windows' clipboard so that it stays there once Megler has closed.
#pragma once

#include <string>

namespace megler::app::clipboard {

/// UI thread. `text` on the clipboard, as SetContent puts it there -- it throws as that does -- and then left to Windows
/// itself (Flush): until that is done the text is in this process alone, and gone with it.
///
/// Flush is asked for again where it is refused, for 1.3 seconds: a program that hears of each change of the clipboard (its
/// history, Phone Link) has it open for some tens of milliseconds just then, and only one at a time may (issue #137, every
/// copy on one PC). Another text put here meanwhile has a Flush of its own.
void put(const std::wstring& text);

} // namespace megler::app::clipboard
