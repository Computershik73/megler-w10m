/*
 * Compatibility profiles: what Megler tells an app of its own accord where the app is known to do worse with what every app
 * is told (docs/ANDROID.md, "Profiles"). Each is one package's, under a condition of the phone's, and says once in the log
 * what it gives and why. The user's own profile is over it: props.txt, the flags sdk-<N> and string-swap-<old>=<new> win
 * where they say otherwise. The flag no-compat-profile keeps every one off.
 *
 * TikTok Lite (com.zhiliaoapp.musically.go; 48.2.2 as the BlackBerry 10 port found in its classes.dex and call traces):
 *   - its player decodes with MediaCodec only on a model its assets/player/hwdec.json lists (646 of them, Build.MODEL in
 *     lower case: X.3Rn.LCI); Megler's Pixel is not one;
 *   - in its "mini lite" feed every play is forced to software (X.2Mb.LFF) unless the model is on a second list as well
 *     (X.1PB.L, 74 of them) and Build.VERSION.SDK_INT is 31 or 32: three models are on both, the Redmi Note 7S one;
 *   - every request says "x-tt-lite-enable-h265: 1" (a constant of CommonParamsInterceptorTTNet), and for a listed model
 *     its server then sends H.265.
 * A phone whose graphics processor decodes H.265 (an HP Elite x3's Adreno 530) plays TikTok's H.265 and H.264 through
 * Megler's MediaCodec on it, and is left as it is. One that does not (a Lumia 650's Adreno 304) would decode H.265 in
 * software, TikTok's own player's or Media Foundation's: there the app is told of a Redmi Note 7S on API 31 and the
 * header goes under a name its server does not know, and the videos come as H.264, which Megler's MediaCodec decodes on
 * the graphics processor (DXVA). Its first start after the model changed is slow for some minutes: the app registers the
 * device anew. Its native code is told API 28 all the same under ART (mg_java.c, native_level).
 *
 * An app built with Flutter (libflutter.so of its ABI), where ANGLE draws at Direct3D feature level 9_x (a Lumia 640's,
 * 650's or 930's Adreno 3xx: mg_egl_angle_level_ahead), is told API 28, Android 9, the Android of Megler's runtime itself.
 * Flutter's engine (flutter_main.cc, SelectedRenderingAPI, since 2025) draws with Impeller from API 29 up -- Vulkan, else
 * OpenGL ES -- and with Skia below it, the API level being Java's Build.VERSION.SDK_INT. Impeller's OpenGL ES 2 shaders ask
 * more than OpenGL ES 2's minimum, which is all a pixel shader of 9_x has (ps_4_0_level_9_3: 32 constants, no loops or
 * indexing but by constants): its gradients hold their colours in arrays of 256 (vec4 colors[256]) indexed by a loop whose
 * bound is a uniform, its blurs, morphology filters and downsampling likewise -- 11 of its pipelines, which ANGLE refuses
 * there ("'for' : Invalid init declaration", "Index expression can only contain const or loop symbols", "FRAGMENT shader
 * uniforms count exceeds MAX_FRAGMENT_UNIFORM_VECTORS(28)"), and the app drew nothing of them: Чтения
 * (com.alekoleg.reading), AO3 reader and Privat24 black or half drawn (reports #229 #232 #254 #230, #178). Skia writes
 * its shaders for the context it finds, within OpenGL ES 2's minimum where that is all there is (WebGL 1's rules: gradients
 * of few stops unrolled, of more from a texture), and draws there -- told of ANGLE by its own name, as mg_gpuname.c has it
 * for the engine. So is an app whose minSdkVersion is above 28 (Lichess's bundle as Google Play gives it to a phone of
 * Android 10 and later: 29): its Java alone, which the engine's choice is made by; its native code is told the
 * framework's level then (mg_java_native_level), as native code built for a minimum may check it. (To 0.1.0.980 such an
 * app kept Impeller, and its cards and sheets stood on black.) Below API 29 Flutter also gives a video or a camera a
 * SurfaceTexture, which Megler has, not an ImageReader of hardware buffers, which it has not. Not under the user's flag
 * sdk-<N>.
 */
#include "../dvm/mg_dvm.h"
#include "../mg_core.h"
#include "../ndk/mg_egl.h"
#include "../run/mg_run.h"
#include "mg_java.h"

#include <stdio.h>
#include <string.h>

enum {
    NEEDS_NO_GPU_H265 = 1, /* the phone decodes no H.265 on its graphics processor (mg_mcodec_gpu_decodes says 0) */
};

typedef struct {
    const char *package, *name;
    int needs;
    int sdk;                   /* Build.VERSION.SDK_INT, or 0 */
    const char *const *props;  /* "name=value" system properties, the Build fields among them; NULL-ended */
    const char *const *swaps;  /* "old=new" string constants of its code (mg_dvm_string_swap_add), four at most; NULL-ended */
    const char *const *swaps_unmetered; /* those in their place where what the network brings is not paid for by the amount; NULL: the same */
    bool no_h265;              /* and MediaCodecList names no decoder of H.265 */
    const char *gives;         /* what it is told, for the log */
    const char *because;       /* why, for the log */
} compat_profile;

/* (The BlackBerry 10 port's props.txt for it, line for line.) */
static const char *const k_tiktok_lite_props[] = {
    "ro.product.model=Redmi Note 7S",
    "ro.product.brand=xiaomi",
    "ro.product.name=lavender",
    "ro.product.device=lavender",
    "ro.product.board=sdm660",
    "ro.product.manufacturer=Xiaomi",
    "ro.hardware=qcom",
    "ro.board.platform=sdm660",
    "ro.build.fingerprint=xiaomi/lavender/lavender:9/PQ3A.190801.002/1:user/release-keys",
    NULL,
};

/*
 * (The same length, a header name its server ignores.) That header is the small app's its base is, which runs until Google
 * Play has brought the rest: "df_edit_filter", 40 MB of code, TikTok Lite itself. That one does not send it, its videos come
 * as H.265 with H.264 beside, and its server says to it, of the model below, that both are to be decoded by the phone. Where
 * the phone has no decoder of H.265 of its own, the one MediaCodec gives is a program as the app's own is, and the app holds
 * it for a chip's: it waits for its first picture for seconds as it starts, gives it up, and begins again with its own
 * (BlackBerry Leap: 9 samples taken, no picture shown). So none is said to be there (no_h265), which is so, and the app
 * decodes H.265 itself from the first video on: 25 to 30 frames a second there, of 576x1024.
 *
 * The other two are settings its server gives it (its experiments, which change from day to day), the names of which its code asks for: "force_first_video_soft_decode", 1 on that
 * Leap since the evening of 2026-12-30, and "cold_start_force_soft_decode_num", 4 there: the first video after a start, and the first four, not to go to the phone's decoder. A forced video is played from its H.264 file by the FFmpeg the app brings (built for size, two to four threads): both of the Leap's cores, and 3 to 9 frames a
 * second for as long as that video is looked at, five starts of five. Under names nobody set, both are what the app's code has by default, not forced: 18 to 30 a second in the first video of
 * two starts of three, 29 in the video after it, at the same 42 degrees.
 */
static const char *const k_tiktok_lite_swaps[] = {
    "x-tt-lite-enable-h265=x-tt-lite-enable-h26x",
    "force_first_video_soft_decode=force_first_video_soft_decodx",
    "cold_start_force_soft_decode_num=cold_start_force_soft_decode_nux",
    NULL
};

/*
 * And H.264 alone, for the phone's decoder. The server's answer (JSON) has of each video a file of H.264, "play_addr", and beside it "play_addr_bytevc1", one of H.265, and "bit_rate", the
 * sizes to choose from, most of them H.265 or all; the app takes H.265 wherever it is told of some (no setting of its keeps it from that). Not told of the two -- it finds a field by its
 * name -- it has H.264 left, and the phone's decoder plays it.
 *
 * The files of H.264 are larger: of seventeen videos' 1.6 times the largest one of H.265 as high, 3.9 times the smallest (the medians; 1.2 million bits a second on average). So not where that
 * costs money: over a phone's own network its videos come as they did.
 * The header of the small app has no place among the four; that app finds the two fields by the same names.
 */
static const char *const k_tiktok_lite_swaps_unmetered[] = {
    "play_addr_bytevc1=play_addr_bytevcx",
    "bit_rate=bit_ratx",
    "force_first_video_soft_decode=force_first_video_soft_decodx",
    "cold_start_force_soft_decode_num=cold_start_force_soft_decode_nux",
    NULL
};

static const compat_profile k_profiles[] = {
    { "com.zhiliaoapp.musically.go", "TikTok Lite", NEEDS_NO_GPU_H265, 31, k_tiktok_lite_props, k_tiktok_lite_swaps, k_tiktok_lite_swaps_unmetered, true,
      "of a Redmi Note 7S (xiaomi lavender) on API 31, its server's settings that force its first videos into software under other names, "
      "no decoder of H.265 in MediaCodecList",
      "this phone decodes no H.265 on its graphics processor, and H.264 there" },
};

/* (Any app's: by what it is built with, not by its package.) */
static const compat_profile k_flutter_9_x = {
    NULL, "Flutter", 0, 28, NULL, NULL, NULL, false, "of API 28, Android 9 (Megler's runtime's own), where Flutter's engine draws with Skia",
    "ANGLE draws at Direct3D feature level 9_x here, whose shaders hold none of Impeller's gradients, blurs and filters"
};

static const compat_profile *g_applied;

void mg_java_compat_decide(const char *package, bool flutter, int min_sdk)
{
    const compat_profile *p = NULL;
    size_t i;
    g_applied = NULL;
    for (i = 0; i < MG_COUNT(k_profiles) && !p; i++)
        if (package && !strcmp(package, k_profiles[i].package)) p = &k_profiles[i];
    if (!p && flutter) {
        const int level = mg_egl_angle_level_ahead();
        if (level && level < 0xa000) p = &k_flutter_9_x;
    }
    if (!p) return;
    if (mg_flag("no-compat-profile")) {
        mg_info("compat: %s's compatibility profile is off (the flag no-compat-profile): it is told what every app is", p->name);
        return;
    }
    if (p->needs == NEEDS_NO_GPU_H265) {
        int gpu = mg_mcodec_gpu_decodes(MEGLER_CODEC_H265);
        if (gpu != 0) {
            mg_info("compat: %s keeps what every app is told: %s", p->name,
                    gpu > 0 ? "this phone decodes H.265 on its graphics processor" : "the shell cannot say whether this phone decodes H.265 on its graphics processor");
            return;
        }
    }
    g_applied = p;
    mg_info("compat: %s gets the profile %s, because %s (the flag no-compat-profile keeps it off)", p->name, p->gives, p->because);
    if (p->sdk && p->sdk < min_sdk)
        mg_info("compat: the app's minSdkVersion is %d: API %d is told to its Java alone, its native code what every app's is", min_sdk, p->sdk);
    if (p->swaps) {
        const char *const *swaps = p->swaps;
        char why[160];
        mg_network net;
        mg_network_read(&net);
        if (p->swaps_unmetered && !net.metered) {
            swaps = p->swaps_unmetered;
            mg_info("compat: its videos are to come as H.264 alone, larger files that the phone's own decoder plays: this network is not paid for by the amount");
        } else if (p->swaps_unmetered) {
            mg_info("compat: its videos come as its server sends them, of H.265 for the most part, which are smaller: this network is paid for by the amount");
        }
        snprintf(why, sizeof(why), "%s's compatibility profile", p->name);
        for (i = 0; swaps[i]; i++) mg_dvm_string_swap_add(swaps[i], why);
    }
}

const char *mg_java_compat_name(void) { return g_applied ? g_applied->name : NULL; }

bool mg_java_compat_no_h265(void) { return g_applied && g_applied->no_h265; }

int mg_java_compat_sdk(void) { return g_applied ? g_applied->sdk : 0; }

int mg_java_native_level(int java, int framework, int min_sdk, bool art)
{
    if (java < min_sdk && java < framework) return framework;
    if (art && java > 28 && min_sdk <= 28) return 28;
    return java;
}

void mg_java_compat_props_each(void (*fn)(const char *name, const char *value, void *user), void *user)
{
    size_t i;
    if (!g_applied || !g_applied->props) return;
    for (i = 0; g_applied->props[i]; i++) {
        char name[96];
        const char *eq = strchr(g_applied->props[i], '=');
        size_t n = eq ? (size_t)(eq - g_applied->props[i]) : 0;
        if (!n || n >= sizeof(name)) continue;
        memcpy(name, g_applied->props[i], n);
        name[n] = 0;
        mg_info("props: %s=%s (%s's compatibility profile)", name, eq + 1, g_applied->name);
        fn(name, eq + 1, user);
    }
}
