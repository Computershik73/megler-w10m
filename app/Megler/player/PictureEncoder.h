// Pictures encoded, for a Java app's MediaCodec and MediaRecorder: the encode_ functions of megler_codec_host
// (core/include/megler.h) over Media Foundation's encoder transforms.
//
// Windows has two kinds of them. Microsoft's own H.264 encoder works in software and at once, a picture in and its unit out; a
// graphics chip's works beside the program and says by events when it takes a picture and when it has a unit
// (MF_TRANSFORM_ASYNC). Both are used, the chip's first; one that cannot be set up is passed over for the next.
// Every call to one is made on a thread of its own (CodecWorker.h).
#pragma once

#include "megler.h"

namespace megler::app {

class PictureEncoder {
public:
    /// The encoder's functions put into the host the core is given.
    static void add(megler_codec_host& host);
};

} // namespace megler::app
