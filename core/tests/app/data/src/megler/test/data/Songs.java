package megler.test.data;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.Uri;
import android.provider.MediaStore;
import android.provider.MediaStore.Audio;
import android.util.Size;
import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

/** What a music player reads of MediaStore: songs by their tags, albums, artists, genres, covers and playlists. The songs are made here, a few frames each. */
final class Songs {
    private static final String FOLDER = "Music/Megler songs/";
    private final ContentResolver cr;
    private final StringBuilder bad = new StringBuilder();
    private final ArrayList<Uri> made = new ArrayList<>();
    private Songs(Context c) { cr = c.getContentResolver(); }

    static String all(Context c) {
        Songs s = new Songs(c);
        try {
            s.tags();
            s.lists();
            s.playlists();
            s.rules();
        } catch (Exception e) {
            android.util.Log.w("DataTest", "songs", e);
            s.bad.append(e).append("; ");
        } finally {
            for (Uri u : s.made) c.getContentResolver().delete(u, null, null);
        }
        return s.bad.toString();
    }

    // ---- files
    private static void num(ByteArrayOutputStream o, long n, int bytes, boolean low) { for (int i = 0; i < bytes; i++) o.write((int) (n >> 8 * (low ? i : bytes - 1 - i))); }
    private static void put(ByteArrayOutputStream o, byte[] b) { o.write(b, 0, b.length); }
    private static byte[] ascii(String s) { return s.getBytes(StandardCharsets.ISO_8859_1); }
    private static void frame(ByteArrayOutputStream o, String id, byte[] what) { put(o, ascii(id)); num(o, what.length, 4, false); num(o, 0, 2, false); put(o, what); }
    private static byte[] text(String s) throws Exception { ByteArrayOutputStream o = new ByteArrayOutputStream(); o.write(1); put(o, s.getBytes("UTF-16")); return o.toByteArray(); }
    /* An MP3 of ten frames, silence, with the tags given, and a red picture where it is wanted. */
    private static byte[] mp3(boolean picture, String... tags) throws Exception {
        ByteArrayOutputStream in = new ByteArrayOutputStream(), o = new ByteArrayOutputStream();
        if (picture) {
            Bitmap b = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888);
            b.eraseColor(Color.RED);
            ByteArrayOutputStream p = new ByteArrayOutputStream();
            p.write(0);
            put(p, ascii("image/png\0"));
            p.write(3);
            p.write(0);
            b.compress(Bitmap.CompressFormat.PNG, 100, p);
            frame(in, "APIC", p.toByteArray());
        }
        for (int i = 0; i + 1 < tags.length; i += 2) frame(in, tags[i], text(tags[i + 1]));
        if (in.size() > 0) {
            put(o, ascii("ID3\3\0\0"));
            for (int k = 21; k >= 0; k -= 7) o.write(in.size() >> k & 0x7F);
            put(o, in.toByteArray());
        }
        for (int i = 0; i < 10; i++) { num(o, 0xFFFB9000L, 4, false); put(o, new byte[413]); }
        return o.toByteArray();
    }
    private static byte[] flac(String... comments) {
        ByteArrayOutputStream o = new ByteArrayOutputStream(), c = new ByteArrayOutputStream();
        put(o, ascii("fLaC"));
        num(o, 34, 4, false);
        num(o, 4096, 2, false);
        num(o, 4096, 2, false);
        num(o, 0, 6, false);
        num(o, 44100L << 44 | 1L << 41 | 15L << 36 | 441000, 8, false);   // 44.1 kHz, two channels, 16 bits, ten seconds
        put(o, new byte[16]);
        num(c, 0, 4, true);
        num(c, comments.length, 4, true);
        for (String s : comments) { byte[] b = s.getBytes(StandardCharsets.UTF_8); num(c, b.length, 4, true); put(c, b); }
        num(o, 0x84000000L | c.size(), 4, false);
        put(o, c.toByteArray());
        return o.toByteArray();
    }
    private static final int[] HEAD = { 0x30, 0x26, 0xB2, 0x75, 0x8E, 0x66, 0xCF, 0x11, 0xA6, 0xD9, 0, 0xAA, 0, 0x62, 0xCE, 0x6C }, SAID = { 0x33, 0x26, 0xB2, 0x75, 0x8E, 0x66, 0xCF, 0x11, 0xA6, 0xD9, 0, 0xAA, 0, 0x62, 0xCE, 0x6C },
        MORE = { 0x40, 0xA4, 0xD0, 0xD2, 0x07, 0xE3, 0xD2, 0x11, 0x97, 0xF0, 0, 0xA0, 0xC9, 0x5E, 0xA8, 0x50 }, FILE = { 0xA1, 0xDC, 0xAB, 0x8C, 0x47, 0xA9, 0xCF, 0x11, 0x8E, 0xE4, 0, 0xC0, 0x0C, 0x20, 0x53, 0x65 };
    private static void object(ByteArrayOutputStream o, int[] name, byte[] what) { for (int b : name) o.write(b); num(o, 24 + what.length, 8, true); put(o, what); }
    private static byte[] wide(String s) { return (s + "\0").getBytes(StandardCharsets.UTF_16LE); }
    private static byte[] wma(String title, String artist, String album, int track) {
        ByteArrayOutputStream said = new ByteArrayOutputStream(), more = new ByteArrayOutputStream(), file = new ByteArrayOutputStream(), all = new ByteArrayOutputStream(), o = new ByteArrayOutputStream();
        num(said, wide(title).length, 2, true);
        num(said, wide(artist).length, 2, true);
        num(said, 0, 6, true);
        put(said, wide(title));
        put(said, wide(artist));
        num(more, 2, 2, true);
        num(more, wide("WM/AlbumTitle").length, 2, true);
        put(more, wide("WM/AlbumTitle"));
        num(more, 0, 2, true);
        num(more, wide(album).length, 2, true);
        put(more, wide(album));
        num(more, wide("WM/TrackNumber").length, 2, true);
        put(more, wide("WM/TrackNumber"));
        num(more, 3, 2, true);
        num(more, 4, 2, true);
        num(more, track, 4, true);
        put(file, new byte[40]);
        num(file, 65000 * 10000L, 8, true);   // 65 s, five of them read ahead
        num(file, 0, 8, true);
        num(file, 5000, 8, true);
        put(file, new byte[16]);
        object(all, SAID, said.toByteArray());
        object(all, MORE, more.toByteArray());
        object(all, FILE, file.toByteArray());
        for (int b : HEAD) o.write(b);
        num(o, 30 + all.size(), 8, true);
        num(o, 3, 4, true);
        num(o, 0x0201, 2, true);
        put(o, all.toByteArray());
        return o.toByteArray();
    }

    private Uri save(String name, String mime, byte[] b) throws Exception {
        ContentValues v = new ContentValues();
        v.put("_display_name", name);
        v.put("mime_type", mime);
        v.put("relative_path", FOLDER);
        v.put("is_pending", 1);
        Uri u = cr.insert(Audio.Media.EXTERNAL_CONTENT_URI, v);
        made.add(u);
        try (OutputStream o = cr.openOutputStream(u)) { o.write(b); }
        v.clear();
        v.put("is_pending", 0);
        cr.update(u, v, null, null);
        return u;
    }

    // ---- questions
    private String ask(Uri u, String columns, String where, String sort) {
        StringBuilder b = new StringBuilder();
        String[] c = columns.split(" ");
        try (Cursor q = cr.query(u, c, where, null, sort)) {
            while (q.moveToNext()) {
                if (b.length() > 0) b.append(" / ");
                for (int i = 0; i < c.length; i++) b.append(i == 0 ? "" : "|").append(q.getString(i));
            }
        }
        return b.toString();
    }
    private String said(Uri u, int... keys) throws Exception {
        android.media.MediaMetadataRetriever r = new android.media.MediaMetadataRetriever();
        StringBuilder b = new StringBuilder();
        try (android.os.ParcelFileDescriptor f = cr.openFileDescriptor(u, "r")) {
            r.setDataSource(f.getFileDescriptor());
            for (int k : keys) b.append(b.length() == 0 ? "" : "|").append(r.extractMetadata(k));
        }
        r.release();
        return b.toString();
    }
    private boolean picture(Uri u) throws Exception {
        android.media.MediaMetadataRetriever r = new android.media.MediaMetadataRetriever();
        try (android.os.ParcelFileDescriptor f = cr.openFileDescriptor(u, "r")) {
            r.setDataSource(f.getFileDescriptor());
            byte[] b = r.getEmbeddedPicture();
            return b != null && BitmapFactory.decodeByteArray(b, 0, b.length) != null;
        }
    }
    private long number(Uri u, String column, String where) { return Long.parseLong(ask(u, column, where, null)); }
    private void is(String what, String expected, String got) { Animations.is(bad, what, expected, got); }

    private final Uri[] song = new Uri[5];
    private static final String HERE = "relative_path = '" + FOLDER + "'";

    private void tags() throws Exception {
        song[0] = save("a.mp3", "audio/mpeg", mp3(true, "TIT2", "Вторая песня", "TPE1", "The Testers", "TPE2", "Testers", "TALB", "First Album", "TRCK", "2/9", "TPOS", "1/2", "TCON", "(17)", "TYER", "2003"));
        song[1] = save("b.mp3", "audio/mpeg", mp3(false, "TIT2", "An Opening", "TPE1", "testers", "TPE2", "Testers", "TALB", "First Album", "TRCK", "1/9", "TPOS", "1/2", "TCON", "Rock", "TYER", "2003"));
        song[2] = save("c.flac", "audio/flac", flac("TITLE=Flac song", "ARTIST=Someone Else", "ALBUM=Second", "GENRE=Jazz", "DATE=1999-05-01", "TRACKNUMBER=7"));
        song[3] = save("d.wma", "audio/x-ms-wma", wma("From Windows", "Testers", "Third", 4));
        song[4] = save("untagged song.mp3", "audio/mpeg", mp3(false));
        is("the songs, in the order of their titles' keys",
            "From Windows|Testers|Third|4|null|null / Flac song|Someone Else|Second|7|1999|Jazz / An Opening|testers|First Album|1001|2003|Rock / "
            + "untagged song|<unknown>|Megler songs|null|null|null / Вторая песня|The Testers|First Album|1002|2003|Rock",
            order(ask(Audio.Media.EXTERNAL_CONTENT_URI, "title artist album track year genre", HERE, Audio.Media.DEFAULT_SORT_ORDER)));
        is("how long they are, and at what rate", "260|128000 / 260|128000 / 10000 / 60000 / 260",
            ask(song[0], "duration bitrate", null, null) + " / " + ask(song[1], "duration bitrate", null, null) + " / " + ask(song[2], "duration", null, null) + " / " + ask(song[3], "duration", null, null)
            + " / " + ask(song[4], "duration", null, null));
        is("the same of the files themselves", "Вторая песня|true / From Windows|60000|Third|4|null", said(song[0], android.media.MediaMetadataRetriever.METADATA_KEY_TITLE) + "|" + picture(song[0]) + " / "
            + said(song[3], android.media.MediaMetadataRetriever.METADATA_KEY_TITLE, android.media.MediaMetadataRetriever.METADATA_KEY_DURATION, android.media.MediaMetadataRetriever.METADATA_KEY_ALBUM,
                   android.media.MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER, android.media.MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO));
        is("a key", "true true true 01 true", Audio.keyFor("The Testers").equals(Audio.keyFor("testers")) + " " + Audio.keyFor("Élan").equals(Audio.keyFor("elan")) + " " + Audio.keyFor("").isEmpty() + " "
            + Audio.keyFor(MediaStore.UNKNOWN_STRING) + " " + (Audio.keyFor("abc").compareTo(Audio.keyFor("abd")) < 0));
        is("a search", "An Opening / Вторая песня", ask(Uri.parse(Audio.Media.EXTERNAL_CONTENT_URI + "?filter=first+testers"), "title", HERE, "track"));
        is("one that finds nothing", "", ask(Uri.parse(Audio.Media.EXTERNAL_CONTENT_URI + "?filter=first+else"), "title", HERE, "track"));
    }
    /* (The order of the letters is ICU's: what is asked is that the keys are there and sort what they are said to.) */
    private String order(String got) {
        String[] l = got.split(" / ");
        String[] keys = new String[l.length];
        for (int i = 0; i < l.length; i++) keys[i] = Audio.keyFor(l[i].substring(0, l[i].indexOf('|')));
        for (int i = 1; i < l.length; i++) if (keys[i - 1].compareTo(keys[i]) > 0) return "not in their order: " + got;
        java.util.Arrays.sort(l);
        String[] e = ("From Windows|Testers|Third|4|null|null / Flac song|Someone Else|Second|7|1999|Jazz / An Opening|testers|First Album|1001|2003|Rock / untagged song|<unknown>|Megler songs|null|null|null / "
            + "Вторая песня|The Testers|First Album|1002|2003|Rock").split(" / ");
        String said = String.join(" / ", e);
        java.util.Arrays.sort(e);
        return java.util.Arrays.equals(e, l) ? said : got;
    }

    private void lists() throws Exception {
        long album = number(song[0], "album_id", null), artist = number(song[0], "artist_id", null), genre = number(song[0], "genre_id", null), bare = number(song[2], "album_id", null);
        is("two songs of an album, and one artist however he is written", "true true", (album == number(song[1], "album_id", null)) + " " + (artist == number(song[1], "artist_id", null)));
        is("the album", "First Album|2|2003|2003", ask(Audio.Albums.EXTERNAL_CONTENT_URI, "album numsongs minyear maxyear", "_id = " + album, null));
        is("the artist", "3|2", ask(Audio.Artists.EXTERNAL_CONTENT_URI, "number_of_tracks number_of_albums", "_id = " + artist, null));
        is("the artist's albums", "First Album|2|2 / Third|1|1", ask(Audio.Artists.Albums.getContentUri("external", artist), "album numsongs numsongs_by_artist", null, "album"));
        is("the genre", "Rock", ask(ContentUris.withAppendedId(Audio.Genres.EXTERNAL_CONTENT_URI, genre), "name", null, null));
        is("the genre's songs", "An Opening|true / Вторая песня|true", ask(Audio.Genres.Members.getContentUri("external", genre), "title audio_id", null, "track").replaceAll("\\|\\d+", "|true"));
        is("a song's genre", "Jazz", ask(Audio.Genres.getContentUriForAudioId("external", (int) ContentUris.parseId(song[2])), "name", null, null));

        Uri covers = Uri.parse("content://media/external/audio/albumart");
        is("the album's cover", "40x40 red", cover(ContentUris.withAppendedId(covers, album)));
        is("the cover of a song without a picture, by its album's", "40x40 red", cover(Uri.parse(song[0] + "/albumart")));
        is("no cover", "none", cover(ContentUris.withAppendedId(covers, bare)));
        Bitmap b = cr.loadThumbnail(song[0], new Size(20, 20), null), a = cr.loadThumbnail(ContentUris.withAppendedId(Audio.Albums.EXTERNAL_CONTENT_URI, album), new Size(20, 20), null);
        is("their thumbnails", "true true", (b.getWidth() <= 40 && red(b)) + " " + (a.getWidth() <= 40 && red(a)));
        // A picture beside the songs is the cover of those that carry none (it is not indexed here: it is a file of Pictures').
        ContentValues given = new ContentValues();
        given.put("album_id", bare);
        given.put("_data", android.os.Environment.getExternalStorageDirectory() + "/no-such-cover.jpg");
        cr.insert(covers, given);
        is("a cover given that is not there", "none", cover(ContentUris.withAppendedId(covers, bare)));
        cr.delete(ContentUris.withAppendedId(covers, bare), null, null);
    }
    private static boolean red(Bitmap b) { int c = b.getPixel(b.getWidth() / 2, b.getHeight() / 2); return Color.red(c) > 200 && Color.green(c) < 60 && Color.blue(c) < 60; }
    private String cover(Uri u) throws Exception {
        try (InputStream in = cr.openInputStream(u)) {
            Bitmap b = BitmapFactory.decodeStream(in);
            return b == null ? "no picture" : b.getWidth() + "x" + b.getHeight() + (red(b) ? " red" : " of another colour");
        } catch (FileNotFoundException e) {
            return "none";
        }
    }

    private void playlists() throws Exception {
        ContentValues v = new ContentValues();
        v.put("name", "Megler list");
        Uri list = cr.insert(Audio.Playlists.EXTERNAL_CONTENT_URI, v);
        made.add(list);
        long id = ContentUris.parseId(list);
        Uri members = Audio.Playlists.Members.getContentUri("external", id);
        ContentValues[] in = new ContentValues[3];
        for (int i = 0; i < 3; i++) {
            in[i] = new ContentValues();
            in[i].put("audio_id", ContentUris.parseId(song[i]));
            in[i].put("play_order", i + 1);
        }
        is("three added", "3", cr.bulkInsert(members, in) + "");
        v.clear();
        v.put("audio_id", ContentUris.parseId(song[3]));
        Uri last = cr.insert(members, v);
        is("a fourth", "From Windows|4", ask(last, "title play_order", null, null));
        String order = "title play_order";
        is("the list", "Вторая песня|1 / An Opening|2 / Flac song|3 / From Windows|4", ask(members, order, null, "play_order"));
        is("one moved to the end", "true An Opening|1 / Flac song|2 / From Windows|3 / Вторая песня|4", Audio.Playlists.Members.moveItem(cr, id, 0, 3) + " " + ask(members, order, null, "play_order"));
        is("one taken out", "1 An Opening|1 / From Windows|2 / Вторая песня|3", cr.delete(members, "audio_id = " + ContentUris.parseId(song[2]), null) + " " + ask(members, order, null, null));
        try (InputStream s = cr.openInputStream(list)) {
            is("its file", "#EXTM3U\nMegler songs/b.mp3\nMegler songs/d.wma\nMegler songs/a.mp3\n", new String(Addresses.bytes(s), "UTF-8"));
        }
        v.clear();
        v.put("name", "Another name");
        is("another name", "1 Another name|/storage/emulated/0/Music/Another name.m3u", cr.update(list, v, null, null) + " " + ask(list, "name _data", null, null));
        // One another app wrote: M3U with Windows' line ends, and a song that is not there.
        try (OutputStream o = cr.openOutputStream(list)) { o.write("#EXTM3U\r\n#EXTINF:1,x\r\nMegler songs\\c.flac\r\nnowhere.mp3\r\nC:\\Music\\b.mp3\r\n".getBytes("UTF-8")); }
        is("a list read out of its file", "Flac song|1 / An Opening|3", ask(members, order, null, "play_order"));
        cr.delete(song[2], null, null);
        is("a song that is gone", "An Opening|3", ask(members, order, null, "play_order"));
        is("the list deleted", "1  ", cr.delete(list, null, null) + " " + ask(list, "name", null, null) + " " + ask(members, order, null, null));
    }

    private void rules() throws Exception {
        ContentValues v = new ContentValues();
        v.put("_display_name", "pending.mp3");
        v.put("mime_type", "audio/mpeg");
        v.put("relative_path", FOLDER);
        v.put("is_pending", 1);
        Uri u = cr.insert(Audio.Media.EXTERNAL_CONTENT_URI, v);
        made.add(u);
        String mine = "_id = " + ContentUris.parseId(u);
        is("a pending one is in no list, and found by its own address", " pending.mp3 pending.mp3", ask(Audio.Media.EXTERNAL_CONTENT_URI, "_display_name", mine, null) + " " + ask(u, "_display_name", null, null) + " "
            + ask(MediaStore.setIncludePending(Audio.Media.EXTERNAL_CONTENT_URI), "_display_name", mine, null));
        v.clear();
        v.put("_size", 0);
        is("a size no app may set", "0", cr.update(song[1], v, null, null) + "");
        for (String place : new String[] { "Random", "Music/../DCIM", "Pictures" }) {
            v.clear();
            v.put("relative_path", place);
            try {
                int n = cr.update(song[1], v, null, null);
                bad.append("a song moved to ").append(place).append(": ").append(n).append("; ");
            } catch (IllegalArgumentException e) { /* (as it should) */ }
        }
        v.clear();
        v.put("_display_name", "no picture.png");
        is("a name of another kind keeps its own", "1 no picture.png.mp3", cr.update(song[1], v, null, null) + " " + ask(song[1], "_display_name", null, null));
    }
}
