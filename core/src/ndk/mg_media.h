/* libmediandk.so's formats, decoders and media files, and the SurfaceTexture a game's film is drawn to. See mg_media.c. */
#ifndef MG_MEDIA_H
#define MG_MEDIA_H

#include "../bionic/mg_bionic.h"

#ifdef __cplusplus
extern "C" {
#endif

/* libmediandk.so's functions and data, for the linker. */
const mg_sym *mg_media_table(void);
/* The Java half (SurfaceTexture, a Surface made of one); after a driver's own table. */
void mg_media_install(void);
/* For the tests: the decoder to use instead of the running app's shell's (NULL: that one again). */
struct megler_media_host;
void mg_media_set_host(const struct megler_media_host *host);
/*
 * For the Java app's side (drivers/mg_java_nmedia.c): an AMediaFormat as bytes, and one of them -- for each key its kind (1 an
 * int, 2 a long, 3 a float, 4 a string, 5 bytes), its name's length in two bytes, its name, and its value, a string's and bytes'
 * after their length in four; numbers the lowest byte first --; one no one took let go of; and an app's own reader of a file
 * (AMediaDataSource) read, and its size.
 */
u8 *mg_media_format_pack(const void *format, size_t *size);
void *mg_media_format_unpack(const void *bytes, size_t size);
void mg_media_format_free(void *format);
i64 mg_media_source_read(void *source, i64 at, void *buffer, size_t size);
i64 mg_media_source_size(void *source);

#ifdef __cplusplus
}
#endif

#endif
