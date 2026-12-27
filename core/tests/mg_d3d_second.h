/*
 * A second Direct3D 11 device of this PC's, for the tests: with a texture that the shell's device shares, as ANGLE's device has
 * one for a decoded picture (megler_codec_host.copy_picture). NULL where there is no Direct3D.
 */
#ifndef MG_D3D_SECOND_H
#define MG_D3D_SECOND_H

#include "../src/mg_base.h"

typedef struct mg_d3d_second mg_d3d_second;
mg_d3d_second *mg_d3d_second_open(int width, int height);
void *mg_d3d_second_handle(mg_d3d_second *s);
/* The middle pixel of what the texture has now, as 0xAARRGGBB, read on this device with its keyed mutex held; 0 where it could not be. */
u32 mg_d3d_second_middle(mg_d3d_second *s);
void mg_d3d_second_close(mg_d3d_second *s);

#endif
