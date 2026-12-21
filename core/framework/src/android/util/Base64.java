package android.util;
public class Base64 {
    public static final int DEFAULT = 0, NO_PADDING = 1, NO_WRAP = 2, CRLF = 4, URL_SAFE = 8, NO_CLOSE = 16;
    public static byte[] decode(String s, int flags) { return decode(s.getBytes(java.nio.charset.StandardCharsets.US_ASCII), flags); }
    public static byte[] decode(byte[] in, int flags) { return decode(in, 0, in.length, flags); }
    /*
     * Decoded as Android's decoder decodes: its one alphabet by the flags (URL_SAFE: '-' and '_', else '+' and '/'), every
     * byte not of it nor '=' skipped wherever it is -- line ends, spaces, quotes, the other alphabet's two --, padding
     * optional and taken only where a group may end, and "bad base-64" for a lone character in the last group, a '=' where
     * none can be or anything but skipped bytes after the padding. This one took both alphabets' characters, skipped
     * whitespace alone and was java.util.Base64's otherwise: a string with another byte in it was refused where Android
     * decodes it (HeyTap Health's start ended on "bad base-64" in a static initialiser, report #275).
     */
    public static byte[] decode(byte[] in, int off, int len, int flags) {
        final boolean web = (flags & URL_SAFE) != 0;
        byte[] out = new byte[len * 3 / 4 + 3];
        int op = 0, state = 0, value = 0;
        for (int i = off; i < off + len; i++) {
            int c = in[i] & 0xff, d;
            if (c >= 'A' && c <= 'Z') d = c - 'A';
            else if (c >= 'a' && c <= 'z') d = c - 'a' + 26;
            else if (c >= '0' && c <= '9') d = c - '0' + 52;
            else if (c == (web ? '-' : '+')) d = 62;
            else if (c == (web ? '_' : '/')) d = 63;
            else if (c == '=') d = -2;
            else continue;                                 /* skipped, as Android's SKIP */
            switch (state) {
                case 0:
                    if (d < 0) throw new IllegalArgumentException("bad base-64");
                    value = d;
                    state = 1;
                    break;
                case 1:
                    if (d < 0) throw new IllegalArgumentException("bad base-64");
                    value = (value << 6) | d;
                    state = 2;
                    break;
                case 2:
                    if (d >= 0) {
                        value = (value << 6) | d;
                        state = 3;
                    } else {
                        out[op++] = (byte) (value >> 4);
                        state = 4;                         /* one '=' seen of the two this group needs */
                    }
                    break;
                case 3:
                    if (d >= 0) {
                        value = (value << 6) | d;
                        out[op++] = (byte) (value >> 16);
                        out[op++] = (byte) (value >> 8);
                        out[op++] = (byte) value;
                        state = 0;
                    } else {
                        out[op++] = (byte) (value >> 10);
                        out[op++] = (byte) (value >> 2);
                        state = 5;
                    }
                    break;
                case 4:
                    if (d != -2) throw new IllegalArgumentException("bad base-64");
                    state = 5;
                    break;
                default:
                    throw new IllegalArgumentException("bad base-64");    /* data or '=' after the padding */
            }
        }
        switch (state) {
            case 1: case 4: throw new IllegalArgumentException("bad base-64");
            case 2: out[op++] = (byte) (value >> 4); break;
            case 3: out[op++] = (byte) (value >> 10); out[op++] = (byte) (value >> 2); break;
            default: break;
        }
        return op == out.length ? out : java.util.Arrays.copyOf(out, op);
    }
    public static String encodeToString(byte[] in, int flags) { return new String(encode(in, flags), java.nio.charset.StandardCharsets.US_ASCII); }
    public static String encodeToString(byte[] in, int off, int len, int flags) { return new String(encode(in, off, len, flags), java.nio.charset.StandardCharsets.US_ASCII); }
    public static byte[] encode(byte[] in, int flags) { return encode(in, 0, in.length, flags); }
    public static byte[] encode(byte[] in, int off, int len, int flags) {
        byte[] src = java.util.Arrays.copyOfRange(in, off, off + len);
        java.util.Base64.Encoder e = (flags & URL_SAFE) != 0 ? java.util.Base64.getUrlEncoder() : java.util.Base64.getEncoder();
        if ((flags & NO_PADDING) != 0) e = e.withoutPadding();
        String s = e.encodeToString(src);
        if ((flags & NO_WRAP) == 0) {
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < s.length(); i += 76) { b.append(s, i, Math.min(s.length(), i + 76)); b.append((flags & CRLF) != 0 ? "\r\n" : "\n"); }
            s = b.toString();
        }
        return s.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    }
}
