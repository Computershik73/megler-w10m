#ifndef MEGLER_ARM64_RUNTIME_H
#define MEGLER_ARM64_RUNTIME_H

#include <stddef.h>
#include <stdint.h>
#include <wchar.h>

#ifdef __cplusplus
extern "C" {
#endif

/* Also bump on incompatible megler_run_config changes in the translated core.
 * ABI 15 includes the volume and clipboard callbacks, 16 the hand-over of an installer session's folder
 * (megler_system_host.install_folder), 17 the drawing of a part of a picture and of a layer with a paint
 * (megler_gfx_host.image_decode_part, save_layer_paint) and a paint's colour matrix (megler_gfx_paint.filter_matrix),
 * 18 the characters no font has (megler_gfx_host.text_missing), 19 the notifications (megler_notification_host),
 * 20 a decoded picture copied for another Direct3D device (megler_codec_host.copy_picture), 21 the phone's vibration
 * (megler_system_host.vibrate), 22 where the apps' compiled code and what the loader found of their libraries is
 * kept (megler_run_config.code_dir, ld_records_dir), 23 the encoders of pictures (megler_codec_host.encode_limits to
 * encode_bits), 24 an app's own pictures shown as a decoder's (megler_codec_host.put_planes; none in a translated app),
 * 25 the mouse pointer's shape (megler_system_host.pointer), whether an app may hear its Wi-Fi's name
 * (megler_wifi_host.connection's `located`) and the output's rest while nothing plays (megler_audio_host.rest). */
#define MEGLER_ARM64_LAUNCH_ABI 25

/* Export the launch entry point under its ABI so stale runtime DLLs are rejected before launch. */
#define MEGLER_ARM64_EXECUTE_FOR_ABI_(abi) megler_arm64_execute_v##abi
#define MEGLER_ARM64_EXECUTE_FOR_ABI(abi) MEGLER_ARM64_EXECUTE_FOR_ABI_(abi)
#define MEGLER_ARM64_EXECUTE MEGLER_ARM64_EXECUTE_FOR_ABI(MEGLER_ARM64_LAUNCH_ABI)
#define MEGLER_ARM64_STRINGIFY_(name) #name
#define MEGLER_ARM64_STRINGIFY(name) MEGLER_ARM64_STRINGIFY_(name)
#define MEGLER_ARM64_EXECUTE_NAME MEGLER_ARM64_STRINGIFY(MEGLER_ARM64_EXECUTE)
#define MEGLER_ARM64_HOST_EXECUTE_FOR_ABI_(abi) megler_arm64_execute_host_v##abi
#define MEGLER_ARM64_HOST_EXECUTE_FOR_ABI(abi) MEGLER_ARM64_HOST_EXECUTE_FOR_ABI_(abi)
#define MEGLER_ARM64_HOST_EXECUTE MEGLER_ARM64_HOST_EXECUTE_FOR_ABI(MEGLER_ARM64_LAUNCH_ABI)
#define MEGLER_ARM64_HOST_EXECUTE_NAME MEGLER_ARM64_STRINGIFY(MEGLER_ARM64_HOST_EXECUTE)

/* Internal calls from the translated Linux core to the process scheduler. */
enum megler_arm64_process_operation {
    MEGLER_PROCESS_FORK, MEGLER_PROCESS_PID, MEGLER_PROCESS_PPID, MEGLER_PROCESS_WAIT, MEGLER_PROCESS_EXIT,
    MEGLER_PROCESS_CHILD_TID, MEGLER_PROCESS_TRACEME
};
typedef int64_t (*megler_arm64_process_fn)(uint64_t operation, uint64_t a, uint64_t b, uint64_t c);

enum megler_arm64_event_type {
    MEGLER_ARM64_STOP = 1,
    MEGLER_ARM64_TOUCH,
    MEGLER_ARM64_KEY,
    MEGLER_ARM64_PAUSE,
    MEGLER_ARM64_FOCUS,
    MEGLER_ARM64_SURFACE,
    MEGLER_ARM64_TEXT_COMMIT,
    MEGLER_ARM64_TEXT_KEY,
    MEGLER_ARM64_KEYBOARD_CLOSED,
    MEGLER_ARM64_KEYBOARD_HEIGHT,
    MEGLER_ARM64_INSETS,
    MEGLER_ARM64_GAMEPAD
};

typedef struct megler_arm64_event {
    uint32_t type;
    /* TOUCH: phase, pointer ID and x/y. KEY: Android keycode and down.
       PAUSE and FOCUS: boolean. SURFACE: width, height, DPI and rotation.
       TEXT_KEY: edit command. KEYBOARD_HEIGHT: pixels. INSETS: left, top, right, bottom. */
    /* GAMEPAD: buttons in args[0], followed by the six float bit patterns in args[1..6]. */
    int32_t args[8];
    float x, y;
    const char *text; /* TEXT_COMMIT: UTF-8, borrowed until the next poll. */
} megler_arm64_event;

struct megler_gfx_host;
struct megler_window_host;
struct megler_codec_host;
struct megler_media_host;
struct megler_network;

typedef struct megler_arm64_launch {
    uint32_t size;
    uint32_t abi;
    const wchar_t *core_path;
    const wchar_t *apk_path;
    const wchar_t *data_directory;
    int32_t width;
    int32_t height;
    int32_t density_dpi;
    int32_t rotation;
    uint32_t timeout_ms; /* Zero allows the app to run until stopped. */
    void (*log)(void *user, const char *utf8);
    void *user;
    /* Resolution is synchronous and the returned EGL/GL entry points remain valid throughout execution. */
    void *(*graphics_symbol)(void *user, const char *library, const char *name);
    /* Receives a top-down BGRA8 frame. The bytes are borrowed until the callback returns. */
    void (*present_pixels)(void *user, const uint8_t *bgra, int32_t width, int32_t height, int32_t stride);
    /* Called when megler_run returns successfully. poll_event takes one queued event, or returns zero. */
    void (*started)(void *user);
    int (*poll_event)(void *user, megler_arm64_event *event);
    /* Optional output. Open and route run on the launcher thread.
       Write runs on a separate host thread and receives borrowed stereo PCM16. */
    int (*audio_open)(void *user, int32_t rate);
    void (*audio_write)(void *user, const int16_t *samples, int32_t frames);
    void (*audio_route)(void *user, int32_t route);
    const wchar_t *splits_directory;
    const wchar_t *android_root; /* Optional, staged for arm64-v8a. */
    void (*keyboard_show)(void *user, int32_t kind, int32_t flags, int32_t enter);
    void (*keyboard_hide)(void *user);
    const struct megler_gfx_host *java_graphics; /* Borrowed during execute. */
    int32_t gamepad_connected;
    void (*gamepad_requested)(void *user);
    const struct megler_window_host *native_window; /* Optional native GLES target, borrowed during execute. */
    const struct megler_codec_host *codec; /* Optional MediaCodec host, borrowed during execute. */
    const struct megler_media_host *media; /* Optional media file reader, borrowed during execute. */
    const struct megler_network *network; /* Optional initial Windows network profile, copied by execute. */
} megler_arm64_launch;

/*
 * Synchronous experimental launcher. Call it on a working thread.
 * Returns 1 after the guest exits and writes its exit status. Returns 0 on
 * a launch or translation error and writes a UTF-8 diagnostic if requested.
 */
typedef int (*megler_arm64_execute_fn)(const megler_arm64_launch *launch, int32_t *exit_status,
                                      char *error, size_t error_capacity);

#ifdef MEGLER_ARM64_EXPORTS
__declspec(dllexport)
#endif
int MEGLER_ARM64_EXECUTE(const megler_arm64_launch *launch, int32_t *exit_status,
                         char *error, size_t error_capacity);

/* Optional companion entry point. The resolver is borrowed for this synchronous
 * call. Only the translator selects names, never translated code. */
typedef void *(*megler_arm64_host_resolver)(const char *name);
typedef int (*megler_arm64_host_execute_fn)(const megler_arm64_launch *, int32_t *, char *, size_t,
                                            megler_arm64_host_resolver);
#ifdef MEGLER_ARM64_EXPORTS
__declspec(dllexport)
#endif
int MEGLER_ARM64_HOST_EXECUTE(const megler_arm64_launch *launch, int32_t *exit_status,
                              char *error, size_t error_capacity, megler_arm64_host_resolver resolve);

#ifdef __cplusplus
}
#endif

#endif
