// Added by the overlay: what a media file says of itself, by MediaMetadataRetriever's numbers, and the picture it carries.
package megler.media;

import java.util.TreeMap;

public final class Tags {
    /** MediaMetadataRetriever's keys. */
    public static final int CD_TRACK = 0, ALBUM = 1, ARTIST = 2, AUTHOR = 3, COMPOSER = 4, DATE = 5, GENRE = 6, TITLE = 7, YEAR = 8, WRITER = 11, ALBUM_ARTIST = 13, DISC = 14, COMPILATION = 15, LOCATION = 23, CAPTURE_RATE = 25;
    private final TreeMap<Integer, String> mAll = new TreeMap<>();
    public byte[] picture;
    private boolean mFront;
    public String get(int key) { return mAll.get(key); }
    /** The first that says it is right. */
    public void put(int key, String value) {
        if (value == null) return;
        final int end = value.indexOf(0);
        value = (end >= 0 ? value.substring(0, end) : value).trim();
        if (!value.isEmpty() && !mAll.containsKey(key)) mAll.put(key, value);
    }
    /** A picture, a front cover (type 3) before any other. */
    public void picture(byte[] p, int type) {
        if (p == null || p.length == 0 || picture != null && (mFront || type != 3)) return;
        picture = p;
        mFront = type == 3;
    }
    /** What this one lacks taken from another. */
    public void lack(Tags o) {
        for (java.util.Map.Entry<Integer, String> e : o.mAll.entrySet()) put(e.getKey(), e.getValue());
        if (picture == null) picture = o.picture;
    }

    private static final String[] GENRES = ("Blues,Classic Rock,Country,Dance,Disco,Funk,Grunge,Hip-Hop,Jazz,Metal,New Age,Oldies,Other,Pop,R&B,Rap,Reggae,Rock,Techno,Industrial,Alternative,Ska,Death Metal,Pranks,"
        + "Soundtrack,Euro-Techno,Ambient,Trip-Hop,Vocal,Jazz+Funk,Fusion,Trance,Classical,Instrumental,Acid,House,Game,Sound Clip,Gospel,Noise,AlternRock,Bass,Soul,Punk,Space,Meditative,Instrumental Pop,"
        + "Instrumental Rock,Ethnic,Gothic,Darkwave,Techno-Industrial,Electronic,Pop-Folk,Eurodance,Dream,Southern Rock,Comedy,Cult,Gangsta,Top 40,Christian Rap,Pop/Funk,Jungle,Native American,Cabaret,New Wave,"
        + "Psychadelic,Rave,Showtunes,Trailer,Lo-Fi,Tribal,Acid Punk,Acid Jazz,Polka,Retro,Musical,Rock & Roll,Hard Rock").split(",");
    /** A genre by its number, or null. */
    public static String genre(int n) { return n >= 0 && n < GENRES.length ? GENRES[n] : null; }
    /** A Vorbis comment (Ogg's and FLAC's): "NAME=value". */
    public void comment(String all) {
        final int at = all.indexOf('=');
        if (at <= 0) return;
        final String value = all.substring(at + 1);
        switch (all.substring(0, at).toUpperCase(java.util.Locale.ROOT)) {
        case "TITLE": put(TITLE, value); break;
        case "ARTIST": put(ARTIST, value); break;
        case "ALBUM": put(ALBUM, value); break;
        case "ALBUMARTIST": case "ALBUM ARTIST": put(ALBUM_ARTIST, value); break;
        case "COMPOSER": put(COMPOSER, value); break;
        case "LYRICIST": put(WRITER, value); break;
        case "GENRE": put(GENRE, value); break;
        case "DATE": put(DATE, value); put(YEAR, value.length() > 4 ? value.substring(0, 4) : value); break;
        case "YEAR": put(YEAR, value); break;
        case "TRACKNUMBER": put(CD_TRACK, value); break;
        case "DISCNUMBER": put(DISC, value); break;
        case "COMPILATION": put(COMPILATION, value); break;
        case "METADATA_BLOCK_PICTURE": try { Flac.picture(Bytes.of(android.util.Base64.decode(value, 0)), 0, this); } catch (java.io.IOException | IllegalArgumentException e) {} break;
        case "COVERART": try { picture(android.util.Base64.decode(value, 0), 0); } catch (IllegalArgumentException e) {} break;
        }
    }
    /** All of them, as the block of a FLAC file or a packet of an Ogg one has them, from a place on. */
    public void comments(Bytes in, long at, long end) throws java.io.IOException {
        at += 4 + in.le32(at);
        long n = in.le32(at);
        at += 4;
        while (n-- > 0 && at + 4 <= end) {
            final long size = in.le32(at);
            at += 4;
            if (size > end - at) return;
            /* (So long a one is a picture, written in letters.) */
            if (in.words && size > 8192) { at += size; continue; }
            comment(new String(in.take(at, size), java.nio.charset.StandardCharsets.UTF_8));
            at += size;
        }
    }
}
