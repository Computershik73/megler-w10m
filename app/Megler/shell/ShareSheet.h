// Windows' share sheet, whoever asks for it: an app (player/SystemHost.cpp), or the Log page with its ZIP. The view has one DataRequested, and every
// handler of it is called: with one each, what an app shared after a log had been sent went out with the log.
#pragma once

#include <winrt/Windows.ApplicationModel.DataTransfer.h>

#include <functional>

namespace megler::app::shareSheet {

/// Whether Windows has it here: an Xbox's says it has not (DataTransferManager.IsSupported, of 1803); a phone's 1703, which has Share but not
/// that question, has.
inline bool there() {
    static const bool has = [] {
        try {
            using winrt::Windows::ApplicationModel::DataTransfer::DataTransferManager;
            return !winrt::Windows::Foundation::Metadata::ApiInformation::IsMethodPresent(L"Windows.ApplicationModel.DataTransfer.DataTransferManager", L"IsSupported") ||
                   DataTransferManager::IsSupported();
        } catch (...) {
            return false;
        }
    }();
    return has;
}

/// The sheet shown, `fill` putting in what is shared once Windows asks for it. On the UI thread; throws what Windows throws.
inline void show(std::function<void(winrt::Windows::ApplicationModel::DataTransfer::DataRequest const&)> fill) {
    using namespace winrt::Windows::ApplicationModel::DataTransfer;
    static std::function<void(DataRequest const&)> wanted;
    static bool hooked = false;
    wanted = std::move(fill);
    const auto manager = DataTransferManager::GetForCurrentView();
    if (!hooked) {
        manager.DataRequested([](auto&&, DataRequestedEventArgs const& e) {
            if (wanted) wanted(e.Request());
        });
        hooked = true;
    }
    DataTransferManager::ShowShareUI();
}

} // namespace megler::app::shareSheet
