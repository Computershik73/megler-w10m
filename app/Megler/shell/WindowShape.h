// A PC's window's two shapes: a new window's (App.cpp, sizeNewWindow) and a turned one's (ui/PlayerScreen.cpp, turnWindow).
#pragma once

#include <algorithm>

namespace megler::app::windowShape {

inline winrt::Windows::Foundation::Size portrait() {
    return {500, 760};
}

/// 1280 x 720 DIPs, less on a screen that cannot hold it.
inline winrt::Windows::Foundation::Size landscape() {
    const auto screen = winrt::Windows::Graphics::Display::DisplayInformation::GetForCurrentView();
    const double scale = screen.RawPixelsPerViewPixel();
    const double fit = std::min({1.0, 0.9 * screen.ScreenWidthInRawPixels() / scale / 1280, 0.85 * screen.ScreenHeightInRawPixels() / scale / 720});
    return {float(1280 * fit), float(720 * fit)};
}

} // namespace megler::app::windowShape
