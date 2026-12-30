package android.graphics;

/** Flags of every paint a canvas draws with taken away and added (Canvas.setDrawFilter). */
public class PaintFlagsDrawFilter extends DrawFilter {
    private final int mClear, mSet;
    public PaintFlagsDrawFilter(int clearBits, int setBits) { mClear = packetFlags(clearBits); mSet = packetFlags(setBits); }

    /* Of the flags those the core draws by. */
    private static int packetFlags(int bits) {
        return ((bits & Paint.ANTI_ALIAS_FLAG) != 0 ? Paint.PF_AA : 0) | ((bits & Paint.FILTER_BITMAP_FLAG) != 0 ? Paint.PF_FILTER : 0)
                | ((bits & Paint.FAKE_BOLD_TEXT_FLAG) != 0 ? Paint.PF_FAKEBOLD : 0) | ((bits & Paint.UNDERLINE_TEXT_FLAG) != 0 ? Paint.PF_UNDERLINE : 0)
                | ((bits & Paint.STRIKE_THRU_TEXT_FLAG) != 0 ? Paint.PF_STRIKE : 0);
    }
    /** A paint's packet with this filter over it: itself where nothing is another. */
    int[] meglerOver(int[] packet) {
        final int flags = packet[Paint.P_FLAGS] & ~mClear | mSet;
        if (flags == packet[Paint.P_FLAGS]) return packet;
        final int[] p = packet.clone();
        p[Paint.P_FLAGS] = flags;
        return p;
    }
}
