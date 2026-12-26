#include "pch.h"

#include "shell/Clipboard.h"

#include "shell/ShellLog.h"
#include <winrt/Windows.ApplicationModel.DataTransfer.h>
#include <chrono>
#include <cstdio>

namespace megler::app::clipboard {
namespace {

unsigned g_put = 0; // UI thread: goes up with each text
constexpr int kWaits[] = {0, 20, 40, 80, 160, 320, 640}; // ms before each time Flush is asked for

winrt::fire_and_forget leaveToWindows(winrt::Windows::UI::Core::CoreDispatcher dispatcher, unsigned put) {
    using winrt::Windows::ApplicationModel::DataTransfer::Clipboard;
    unsigned refused = 0;
    int asked = 0;
    try {
        for (const int wait : kWaits) {
            if (wait) {
                co_await winrt::resume_after(std::chrono::milliseconds(wait));
                co_await winrt::resume_foreground(dispatcher);
                if (put != g_put) co_return;
            }
            ++asked;
            try {
                Clipboard::Flush();
                if (refused) {
                    char line[120];
                    std::snprintf(line, sizeof(line), "clipboard: Windows has the text now, asked %d times (0x%08X the time before)", asked, refused);
                    shellLog::write(line);
                }
                co_return;
            } catch (const winrt::hresult_error& e) {
                refused = unsigned(e.code());
            }
        }
        char line[140];
        std::snprintf(line, sizeof(line), "clipboard: Windows keeps the text only while Megler runs (Flush refused %d times, 0x%08X)", asked, refused);
        shellLog::write(line);
    } catch (const winrt::hresult_error&) {
        // The window is going away, and its thread with it.
    }
}

} // namespace

void put(const std::wstring& text) {
    using namespace winrt::Windows::ApplicationModel::DataTransfer;
    DataPackage data;
    data.SetText(text);
    Clipboard::SetContent(data);
    leaveToWindows(winrt::Windows::UI::Core::CoreWindow::GetForCurrentThread().Dispatcher(), ++g_put);
}

} // namespace megler::app::clipboard
