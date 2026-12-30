// What Windows' graphics make for the player -- a texture, a bitmap on the graphics processor -- asked for again where they had no memory for it and Megler keeps addresses in reserve: a stretch of
// those is given back first. A 32-bit process is short of addresses long before it is short of memory, and Direct3D says the same of both (0x8007000E): a film's pictures of 2560x1726 were read back
// into memory for it in Chrome, 96 MB of addresses still held in reserve (0.1.0.1045, HP Elite x3). What OpenGL asks for has the same in ANGLE (angle/0016-room-asked-for.patch).
#pragma once

#include <megler.h>
#include <windows.h>

namespace megler::app {

/// `make`'s answer, asked again while it is E_OUTOFMEMORY and there is a reserve to give, three times at the most.
template <typename Make>
HRESULT withRoom(Make&& make) {
    HRESULT hr = make();
    for (int again = 0; hr == E_OUTOFMEMORY && again < 3 && megler_spare_addresses(); ++again) hr = make();
    return hr;
}

} // namespace megler::app
