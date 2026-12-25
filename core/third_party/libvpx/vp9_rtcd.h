/* The functions of libvpx that have more than one form, as this processor has them: tools/libvpx-import.py made both. */
#include "vpx_config.h"
#if HAVE_NEON
#include "rtcd/vp9_rtcd_neon.h"
#else
#include "rtcd/vp9_rtcd_c.h"
#endif
