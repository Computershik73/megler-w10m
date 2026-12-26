/*
 * libmediandk's AMediaExtractor, AMediaCodec and AMediaMuxer in a Java app (mg_java_nmedia.c): the framework's own MediaExtractor,
 * MediaCodec and MediaMuxer. ndk/mg_media.c's functions of these names are these where a Java machine runs; formats, and an app's own reader of
 * a file, are its (g_format, g_data_source), given here as they are.
 */
#ifndef MG_JAVA_NMEDIA_H
#define MG_JAVA_NMEDIA_H

#include "../bionic/mg_bionic.h"

#ifdef __cplusplus
extern "C" {
#endif

struct mg_nwindow;

/* AMediaCodecBufferInfo */
typedef struct mg_ncodec_info {
    i32 offset, size;
    i64 time_us;
    u32 flags;
} mg_ncodec_info;

/* AMediaCodecOnAsyncNotifyCallback: the app's functions, passed by value. */
typedef struct mg_ncodec_told {
    mg_addr input;                     /* void (AMediaCodec *, void *userdata, int32_t index) */
    mg_addr output;                    /* void (AMediaCodec *, void *userdata, int32_t index, AMediaCodecBufferInfo *) */
    mg_addr format;                    /* void (AMediaCodec *, void *userdata, AMediaFormat *): the app's to delete */
    mg_addr error;                     /* void (AMediaCodec *, void *userdata, media_status_t, int32_t action, const char *detail) */
} mg_ncodec_told;

/* `how`: 0 a decoder for the type, 1 the codec of the name, 2 an encoder for the type; NULL where there is none. */
void *mg_ncodec_new(const char *what, int how);
int mg_ncodec_delete(void *c);
int mg_ncodec_configure(void *c, const void *format, struct mg_nwindow *window, u32 flags);
int mg_ncodec_start(void *c);
int mg_ncodec_stop(void *c);
int mg_ncodec_flush(void *c);
gssize mg_ncodec_dequeue_input(void *c, i64 timeout_us);
u8 *mg_ncodec_input(void *c, size_t index, size_t *size);
int mg_ncodec_queue_input(void *c, size_t index, i64 offset, size_t size, u64 time_us, u32 flags);
gssize mg_ncodec_dequeue_output(void *c, mg_ncodec_info *info, i64 timeout_us);
u8 *mg_ncodec_output(void *c, size_t index, size_t *size);
int mg_ncodec_release_output(void *c, size_t index, bool render);
int mg_ncodec_release_output_at(void *c, size_t index, i64 time_ns);
/* `which`: 0 of the outputs, 1 of the input, 2 of the output `index`. The caller's to delete. */
void *mg_ncodec_format(void *c, int which, size_t index);
int mg_ncodec_set_window(void *c, struct mg_nwindow *window);
int mg_ncodec_name(void *c, char **name);
int mg_ncodec_tell(void *c, mg_ncodec_told told, void *userdata);

void *mg_nextractor_new(void);
int mg_nextractor_delete(void *x);
int mg_nextractor_open_fd(void *x, int fd, i64 offset, i64 length);
int mg_nextractor_open(void *x, const char *location);
int mg_nextractor_open_source(void *x, void *source);
size_t mg_nextractor_tracks(void *x);
void *mg_nextractor_track_format(void *x, size_t index);
void *mg_nextractor_file_format(void *x);
int mg_nextractor_select(void *x, size_t index, bool on);
gssize mg_nextractor_read(void *x, u8 *buffer, size_t capacity);
bool mg_nextractor_advance(void *x);
int mg_nextractor_seek(void *x, i64 time_us, int mode);
/* Of the sample that is next: 0 its track, 1 its time, 2 its flags, 3 its size; -1 with none. */
i64 mg_nextractor_sample(void *x, int what);

/* AMediaMuxer: the framework's MediaMuxer. NULL, and errors, where no Java machine runs. */
void *mg_nmuxer_new(int fd, int format);
int mg_nmuxer_delete(void *m);
int mg_nmuxer_place(void *m, gfloat latitude, gfloat longitude);
int mg_nmuxer_turned(void *m, int degrees);
gssize mg_nmuxer_track(void *m, const void *format);
gssize mg_nmuxer_tracks(void *m);
void *mg_nmuxer_format(void *m, size_t index);
int mg_nmuxer_start(void *m);
int mg_nmuxer_stop(void *m);
int mg_nmuxer_write(void *m, size_t track, const u8 *data, const mg_ncodec_info *info);

#ifdef __cplusplus
}
#endif

#endif
