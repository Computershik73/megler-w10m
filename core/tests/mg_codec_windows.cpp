// The test program's way to the shell's decoders: megler_codec_host as
// app/Megler/player/CodecHost.cpp implements it over Media Foundation's
// decoder transforms, for mg_tests --codec-windows (mg_tests_main.c), which
// runs the codec's tests over real decoders (mg_codec_tests.c) with it.
//
// What that shows: the host's own work -- the decoders found and made, the
// input and output types set, samples in, pictures and sound out, a change of
// size followed, a flush, a drain -- with Windows' own decoders, and that the
// core's codec hands them what they take. What it cannot show: this is a PC's
// Windows, whose decoders are not a phone's (whether the phone has an H.265
// decoder, and how fast its H.264 one is, is found out there).
//
// Only tools/build-tests.sh win builds this file, with CodecHost.cpp itself
// and the shell's Strings.cpp beside it; the shell's log is stood in for by
// mg_storage_windows.cpp, which is built with them.
#include "pch.h"

#include "player/CodecHost.h"
#include "player/MediaHost.h"
#include "shell/Strings.h"

#include <cstdio>

extern "C" {

/// The shell's decoders.
const megler_codec_host* mg_codec_windows_host(void) {
    static megler_codec_host host;
    host = megler::app::CodecHost::shared().callbacks();
    return &host;
}

/// P010 rather than NV12 from decoders that offer both (CodecHost::preferTenBits).
void mg_codec_windows_ten_bits(int prefer) { megler::app::CodecHost::shared().preferTenBits(prefer != 0); }

/// A decoder's call that does not return in time is given up on (CodecHost::checkCallLimit): 1 when it is.
int mg_codec_windows_call_limit(void) { return megler::app::CodecHost::checkCallLimit() ? 1 : 0; }

/// How much of a picture whose decoder said no size is shown, the app having configured a size (CodecHost::shownSize).
void mg_codec_windows_shown_size(int asked_width, int asked_height, int width, int height, int* shown_width, int* shown_height) {
    megler::app::CodecHost::shownSize(asked_width, asked_height, width, height, shown_width, shown_height);
}

/// The shell's reader of whole files (MediaHost), which a Java app's MediaPlayer and SoundPool hand MP3 and M4A files to.
const megler_media_host* mg_media_windows_host(void) {
    static megler_media_host host;
    host = megler::app::MediaHost::shared().callbacks();
    return &host;
}

/// The limits a picture decoder is said to have (CodecHost::decideLimits) for classes of device that this PC is not: a
/// Lumia 650's Adreno 304 at feature level 9_3, an Elite x3's Adreno 530, a PC's, none known; and this PC's own, H.264's and
/// H.265's as the host says them. What went wrong goes into `out`, a line each; the number of failures is returned and
/// the checks made are added to *checks.
int mg_codec_windows_limits_check(char* out, size_t size, int* checks) {
    struct Case {
        const char* adapter;
        int level;
        bool known, profile;
        int probedW, probedH, w, h, rate;
        bool hardware;
    };
    static const Case cases[] = {
        {"Qualcomm Adreno 304", 0x9300, true, true, 4096, 2304, 1920, 1088, 30, true},   // DXVA takes anything: the class says 1080p30
        {"Qualcomm Adreno 304", 0x9300, true, true, 1280, 720, 1280, 720, 60, true},     // DXVA takes 720p: as fast as the class's rate lets it
        {"Qualcomm Adreno 304", 0x9300, true, false, 0, 0, 1280, 720, 30, false},        // no DXVA decoder: software on four Cortex-A7s
        {"Qualcomm(R) Adreno(TM) 530 GPU", 0xb100, true, true, 4096, 2304, 3840, 2160, 30, true},
        {"Qualcomm Adreno 530", 0xb100, true, true, 1920, 1088, 1920, 1088, 60, true},
        {"Qualcomm Adreno 530", 0xb100, true, true, 0, 0, 3840, 2160, 30, true},         // DXVA says no size: the class says
        {"Qualcomm Adreno 405", 0x9300, true, true, 3840, 2160, 1920, 1088, 60, true},
        {"NVIDIA GeForce RTX 3060", 0xc100, true, true, 4096, 2304, 4096, 2304, 60, true},
        {"Intel(R) HD Graphics 4000", 0xb000, true, false, 0, 0, 1920, 1088, 60, false},
        {"", 0, false, false, 0, 0, 1920, 1088, 30, false},
    };
    std::string said;
    int failed = 0;
    for (const Case& c : cases) {
        std::string why;
        const megler_codec_limits l = megler::app::CodecHost::decideLimits(c.adapter, c.level, c.known, c.profile, c.probedW, c.probedH, &why);
        (*checks)++;
        if (l.max_width != c.w || l.max_height != c.h || l.max_rate != c.rate || l.hardware != c.hardware) {
            failed++;
            said += megler::app::format("FAIL: %s, level %x, DXVA %dx%d: %dx%d at %d%s, not %dx%d at %d (%s)\n", c.adapter, unsigned(c.level), c.probedW, c.probedH,
                                         l.max_width, l.max_height, l.max_rate, l.hardware ? "" : " in software", c.w, c.h, c.rate, why.c_str());
        }
    }
    const megler_codec_host host = megler::app::CodecHost::shared().callbacks();
    for (int kind : {MEGLER_CODEC_H264, MEGLER_CODEC_H265}) {
        megler_codec_limits l = {};
        (*checks)++;
        const bool ok = host.limits && host.limits(host.user, kind, &l);
        if (!ok || l.max_width < 1280 || l.max_height < 720 || l.max_width < l.max_height || l.max_rate < 30 || l.max_rate > 60) {
            failed++;
            said += megler::app::format("FAIL: this PC's %s limits: %dx%d at %d\n", kind == MEGLER_CODEC_H264 ? "H.264" : "H.265", l.max_width, l.max_height, l.max_rate);
        } else {
            said += megler::app::format("this PC's %s decoder: up to %dx%d at %d%s\n", kind == MEGLER_CODEC_H264 ? "H.264" : "H.265", l.max_width, l.max_height,
                                         l.max_rate, l.hardware ? " (DXVA)" : " (in software)");
        }
    }
    snprintf(out, size, "%s", said.c_str());
    return failed;
}

/// Which decoder Windows has for each kind, in a line.
void mg_codec_windows_summary(char* out, size_t size) { snprintf(out, size, "%s", megler::app::CodecHost::shared().summary().c_str()); }

} // extern "C"
