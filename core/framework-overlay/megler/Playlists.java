// Megler: new in the overlay. A playlist's file, for the media provider (megler.MediaProvider): Android keeps a playlist's songs in the file itself, an M3U
// of paths from its own folder, and its provider reads the songs back out of it; so does this. Read are M3U, PLS and Windows' own WPL and ZPL (the
// playlists Windows Media Player and Groove Music keep in the music folder); written are M3U, PLS and WPL.
package megler;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;

final class Playlists {
    private Playlists() {}
    private static String kind(File f) { return f.getName().substring(f.getName().lastIndexOf('.') + 1).toLowerCase(Locale.ROOT); }
    static boolean writable(File f) { return !kind(f).equals("zpl"); }

    /** What it names, in its order, as it is written there with its slashes turned: paths from its folder, or whole ones. */
    static ArrayList<String> read(File f) throws IOException {
        final ByteArrayOutputStream all = new ByteArrayOutputStream();
        try (FileInputStream in = new FileInputStream(f)) {
            final byte[] b = new byte[16384];
            for (int n; (n = in.read(b)) > 0 && all.size() < 8 << 20; ) all.write(b, 0, n);
        }
        String text = new String(all.toByteArray(), StandardCharsets.UTF_8);
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        final ArrayList<String> l = new ArrayList<>();
        switch (kind(f)) {
        case "wpl": case "zpl":
            for (int at = 0; (at = text.indexOf("<media ", at)) >= 0; at++) {
                final int src = text.indexOf("src=\"", at), end = src < 0 ? -1 : text.indexOf('"', src + 5);
                if (end > 0 && src < text.indexOf('>', at)) add(l, text.substring(src + 5, end).replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&"));
            }
            break;
        case "pls":
            for (String line : text.split("[\\r\\n]+")) if (line.regionMatches(true, 0, "File", 0, 4) && line.indexOf('=') > 4) add(l, line.substring(line.indexOf('=') + 1));
            break;
        default:
            for (String line : text.split("[\\r\\n]+")) if (!line.startsWith("#")) add(l, line);
        }
        return l;
    }
    private static void add(ArrayList<String> l, String path) { path = path.trim().replace('\\', '/'); if (!path.isEmpty()) l.add(path); }

    static void write(File f, ArrayList<String> songs) throws IOException {
        final StringBuilder b = new StringBuilder();
        switch (kind(f)) {
        case "wpl":
            b.append("<?wpl version=\"1.0\"?>\r\n<smil>\r\n<head><title></title></head>\r\n<body>\r\n<seq>\r\n");
            for (String s : songs) b.append("<media src=\"").append(s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")).append("\"/>\r\n");
            b.append("</seq>\r\n</body>\r\n</smil>\r\n");
            break;
        case "pls":
            b.append("[playlist]\n");
            for (int i = 0; i < songs.size(); i++) b.append("File").append(i + 1).append('=').append(songs.get(i)).append('\n');
            b.append("NumberOfEntries=").append(songs.size()).append("\nVersion=2\n");
            break;
        default:
            b.append("#EXTM3U\n");
            for (String s : songs) b.append(s).append('\n');
        }
        try (FileOutputStream out = new FileOutputStream(f)) { out.write(b.toString().getBytes(StandardCharsets.UTF_8)); }
    }

    /** A song's path from a playlist's folder. */
    static String from(File folder, String path) {
        final String[] a = folder.getPath().split("/"), b = path.split("/");
        int same = 0;
        while (same < a.length && same < b.length - 1 && a[same].equalsIgnoreCase(b[same])) same++;
        final StringBuilder s = new StringBuilder();
        for (int i = same; i < a.length; i++) s.append("../");
        for (int i = same; i < b.length; i++) s.append(i > same ? "/" : "").append(b[i]);
        return s.toString();
    }
}
