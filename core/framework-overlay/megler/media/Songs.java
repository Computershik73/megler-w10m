// Added by the overlay: what a sound file says of itself, for the media index (megler.MediaProvider), which asks it of every song there is: its words and
// its length, out of its first and last kilobytes. The picture it carries is passed over -- it is most of what stands before the sound -- and nothing of
// the sound is read.
package megler.media;

import android.media.MediaFormat;
import java.io.IOException;

public final class Songs {
    private Songs() {}
    public static final class Song {
        public Tags tags = new Tags();
        /** 0 for what is not known: milliseconds, bits a second, samples a second, bits in one. */
        public long duration;
        public int bitrate, rate, bits;
    }
    /** Never throws: a file that is not what its name says has what could be read of it. */
    public static Song read(java.io.File file) {
        final Song s = new Song();
        try (Bytes in = Bytes.of(file.getPath())) {
            in.words = true;
            try {
                final Container c = Container.open(in);
                s.tags = c.tags;
                s.duration = Math.max(0, c.durationUs / 1000);
                for (Container.Track t : c.tracks) {
                    if (!t.audio()) continue;
                    s.duration = Math.max(s.duration, t.format.getLong(MediaFormat.KEY_DURATION, 0) / 1000);
                    s.bitrate = t.format.getInteger(MediaFormat.KEY_BIT_RATE, 0);
                    s.rate = t.format.getInteger(MediaFormat.KEY_SAMPLE_RATE, 0);
                    s.bits = t.format.getInteger("bits-per-sample", 0);
                    break;
                }
                if (s.bitrate == 0 && s.duration > 0 && in.size() > 0) s.bitrate = (int) Math.min(Integer.MAX_VALUE, in.size() * 8000 / s.duration);
            } catch (IOException | RuntimeException e) {
                /* (Sound of a kind that is not known here, or none: its tags, if it has any.) */
                Id3.read(in, 0, s.tags);
                Id3.last(in, s.tags);
            }
        } catch (IOException | RuntimeException e) { /* (what was read stands) */ }
        return s;
    }
}
