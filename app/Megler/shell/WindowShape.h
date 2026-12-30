// A PC's window's two shapes.
#pragma once

#include <algorithm>

namespace megler::app::windowShape {

/// 80 DIPs are left for the title bar and the taskbar.
inline winrt::Windows::Foundation::Size fitted(winrt::Windows::Foundation::Size size) {
    const auto screen = winrt::Windows::Graphics::Display::DisplayInformation::GetForCurrentView();
    const double scale = screen.RawPixelsPerViewPixel();
    return {std::min(size.Width, float(screen.ScreenWidthInRawPixels() / scale)),
            std::min(size.Height, float(screen.ScreenHeightInRawPixels() / scale - 80))};
}

inline winrt::Windows::Foundation::Size portrait() {
    return fitted({500, 760});
}

inline winrt::Windows::Foundation::Size landscape() {
    const auto screen = winrt::Windows::Graphics::Display::DisplayInformation::GetForCurrentView();
    const double scale = screen.RawPixelsPerViewPixel();
    const double fit = std::min({1.0, 0.9 * screen.ScreenWidthInRawPixels() / scale / 1280, 0.85 * screen.ScreenHeightInRawPixels() / scale / 720});
    return {float(1280 * fit), float(720 * fit)};
}

} // namespace megler::app::windowShape
