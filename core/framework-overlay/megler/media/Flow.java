// Added by the overlay: a film that is read on from where it is, its pictures and its sound mixed as they come: what is read for one track is kept
// for the other until it is asked for. A transport stream (Ts) and an HTTP live stream (Hls) are read so.
package megler.media;

import android.media.MediaFormat;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;

abstract class Flow {
    /** One track of it. */
    final class Lane extends Container.Track {
        private final ArrayDeque<Container.Sample> mRead = new ArrayDeque<>();
        /** Nothing was given out since the flow was put where it is: another track's seek has done for this one's what there is to do. */
        private boolean mFresh = true;
        void add(Container.Sample s) { mRead.add(s); }
        /** The least time of those that wait; and all of them so much sooner. */
        long firstUs() { long least = Long.MAX_VALUE; for (Container.Sample s : mRead) least = Math.min(least, s.timeUs); return least; }
        void sooner(long us) { for (Container.Sample s : mRead) s.timeUs -= us; }

        @Override public Container.Sample next() throws IOException {
            while (mRead.isEmpty()) if (!more()) return null;
            mFresh = false;
            final Container.Sample s = mRead.poll();
            /* (Of a track nobody takes from, no more than some seconds are kept: a film's pictures while there is no surface.) */
            for (Lane l : lanes) if (l != this) while (!l.mRead.isEmpty() && l.mRead.peek().timeUs < s.timeUs - 5000000) { l.mRead.poll(); l.mFresh = false; }
            return s;
        }
        @Override public void seek(long timeUs, int mode) throws IOException {
            /* (Another track was sought and this one goes with it, as a film's sound with its pictures: what is read from there on is for both.) */
            if (mFresh && mSoughtBy != null && mSoughtBy != this && timeUs >= placedUs() - 1000000 && timeUs <= mSoughtUs + 500000) { begins(timeUs, mode); return; }
            mSoughtBy = this;
            mSoughtUs = timeUs;
            for (long back = 0;; back = back == 0 ? 2000000 : back * 3) {
                final long from = Math.max(0, timeUs - back);
                if (!mFresh || back != 0 || !near(from)) place(from);
                if (begins(timeUs, mode) || first()) return;
            }
        }
        /** What comes before the sample to begin with is left out: the last to begin with that is not after the time, or the first after it. False: it is further back. */
        private boolean begins(long timeUs, int mode) throws IOException {
            final ArrayDeque<Container.Sample> kept = new ArrayDeque<>();
            boolean found = false;
            long at = 0;
            for (;;) {
                if (mRead.isEmpty()) { if (more()) continue; break; }
                final Container.Sample s = mRead.peek();
                if (s.sync && !(found && s.timeUs > timeUs)) {
                    if (!found && s.timeUs > timeUs + 100000 && mode != 1 && !first()) return false;
                    if (mode != 1 || s.timeUs >= timeUs) { kept.clear(); found = true; at = s.timeUs; }
                }
                /* (Pictures come in the order they are decoded in: one that is seen later may stand before some that are seen sooner. The nearest is asked for: is the next as near?) */
                if (found && s.timeUs > timeUs + (mode == 2 ? Math.max(0, timeUs - at) : video() ? 500000 : 0) && s.timeUs != at) break;
                if (found && mode == 2 && s.sync && s.timeUs > timeUs) { kept.clear(); break; }
                mRead.poll();
                if (found) kept.add(s);
            }
            while (!kept.isEmpty()) mRead.addFirst(kept.pollLast());
            return found || mode == 1;
        }
    }

    private Lane mSoughtBy;
    private long mSoughtUs;
    final ArrayList<Lane> lanes = new ArrayList<>();
    final Lane lane(MediaFormat f) {
        final Lane l = new Lane();
        for (String k : f.getKeys()) copy(f, l.format, k);
        lanes.add(l);
        return l;
    }
    private static void copy(MediaFormat from, MediaFormat to, String k) {
        switch (from.getValueTypeForKey(k)) {
        case MediaFormat.TYPE_INTEGER: to.setInteger(k, from.getInteger(k)); break;
        case MediaFormat.TYPE_LONG: to.setLong(k, from.getLong(k)); break;
        case MediaFormat.TYPE_FLOAT: to.setFloat(k, from.getFloat(k)); break;
        case MediaFormat.TYPE_STRING: to.setString(k, from.getString(k)); break;
        case MediaFormat.TYPE_BYTE_BUFFER: to.setByteBuffer(k, from.getByteBuffer(k)); break;
        default: break;
        }
    }
    /** Something more read, for whichever track; false at the end. */
    abstract boolean more() throws IOException;
    /** From about a time on, or a little before it: nothing is kept of what was read (clear). A stream without another place goes on where it is. */
    abstract void place(long timeUs) throws IOException;
    final void clear() { for (Lane l : lanes) { l.mRead.clear(); l.mFresh = true; } }
    /** From when on it is read now, and whether there is nothing before that. */
    abstract long placedUs();
    abstract boolean first();
    /** Whether a time is reached by reading on from there as soon as by going to it. */
    boolean near(long timeUs) { return timeUs >= placedUs() && timeUs - placedUs() < 2000000; }
}
