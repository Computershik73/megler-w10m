// Overlay of core/framework/src/android/content/res/ResTable.java (tools/build-framework.sh).
// It differs in how a resource is found by its name (identifier and indexNames, and the map they keep), and it can say the
// sizes its configurations are made for (meglerSizeBuckets, for a change of the screen's size: megler.Screen); the rest is
// the original's, unchanged.
//
// Why. The original answers the first Resources.getIdentifier of a package by indexing the whole package: every entry of
// every configuration of every type, each put into one map twice, as "type/name" and with its dots turned to underscores.
// An entry's name does not depend on the configuration, but a platform's table has a configuration for every language
// and density: Android 9's framework-res.apk has 161,000 entries in configurations for some 13,000 resources. So the first
// lookup by name in "android" -- AlertDialog.build asks for the id of "alertTitle" -- ran 706 million bytecode instructions
// and made 141 MB of strings: fourteen seconds on a phone before an app's first dialog appeared, thirty under qemu
// (docs/JAVA.md, "What an AlertDialog cost", has the profile).
// Here the names are indexed for one type at a time, when a name of that type is first asked for, and each entry is read
// once, in the first configuration that has it. The answers are the same.
//
// And a table may be read from a buffer over the file where it lies in its APK (ResTable(ByteBuffer, dynamicId);
// megler.Native.mapApkFile), never copied into the heap: Spotify's resources.arsc is 49.8 MB, a fifth of its heap on a Lumia
// 650 when it was read into a byte[].
//
// And a table that is a shared library's (ResTable(data, dynamicId); Android's WebView APK, added to the app's resources by
// AssetManager.addAssetPathAsSharedLibrary): its package has id 0 in the file, a dynamic package, and is given dynamicId here,
// and the ids in its values, its bags' keys and parents that name package 0 -- its own resources, as such a table refers to
// them -- are given that package id when they are read (dynamic), as Android's DynamicRefTable does. The original read the
// package under id 0 and left those ids as they were.
//
// And in which API level an app's resource is chosen for (find): its layouts, menus and XML documents for the level the app
// is told (Config.REPORTED_SDK, Build.VERSION.SDK_INT's 34), whose structure its code reads; its other resources for the
// platform resources' level, as android/content/res/Resources.java says why, and from up to the reported level where that
// level has none, or where its colour or style there names Android 12's system colours (Material You's dynamic colours).
//
// And tables of several APKs one after another (meglerJoined), as an AssetManager has them whose app added more APKs to it
// (AssetManager.addAssetPath): asked for an entry, the one that suits the device best of what any of them has for the id, the
// first of two alike, as Android's AssetManager2 takes it from the packages of one id; for a name, the first's that has it.
package android.content.res;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;

/**
 * A compiled resource table (resources.arsc): its packages, each type's configurations, and the entries looked up by id for the
 * device's configuration, as AssetManager's native ResTable does. Read straight from the bytes; nothing is decoded until asked for.
 */
public final class ResTable {
    static final int RES_STRING_POOL = 0x0001, RES_TABLE = 0x0002, RES_TABLE_PACKAGE = 0x0200, RES_TABLE_TYPE = 0x0201, RES_TABLE_TYPE_SPEC = 0x0202,
        RES_TABLE_LIBRARY = 0x0203;
    public static final int TYPE_NULL = 0, TYPE_REFERENCE = 1, TYPE_ATTRIBUTE = 2, TYPE_STRING = 3, TYPE_FLOAT = 4, TYPE_DIMENSION = 5, TYPE_FRACTION = 6,
        TYPE_DYNAMIC_REFERENCE = 7, TYPE_DYNAMIC_ATTRIBUTE = 8, TYPE_INT_DEC = 0x10, TYPE_INT_HEX = 0x11, TYPE_INT_BOOLEAN = 0x12;

    /** A string pool: offsets, decoded on demand. */
    public static final class StringPool {
        final ByteBuffer b;
        final int count, stringsStart, base, end;
        final boolean utf8;
        final String[] cache;
        StringPool(ByteBuffer b, int off) {
            this.b = b; base = off;
            int hsz = b.getShort(off + 2) & 0xffff;
            count = b.getInt(off + 8);
            int flags = b.getInt(off + 16);
            stringsStart = off + b.getInt(off + 20);
            final int size = b.getInt(off + 4);
            end = size > 0 && size <= b.limit() - off ? off + size : b.limit();
            utf8 = (flags & 0x100) != 0;
            cache = new String[count];
            this.hsz = hsz;
        }
        private final int hsz;
        public int size() { return count; }
        public String get(int i) {
            if (i < 0 || i >= count) return null;
            String s = cache[i];
            if (s != null) return s;
            final int at = b.getInt(base + hsz + 4 * i);
            // (Megler: an entry that points past the end has no string, as on Android: files made so against those who would read them.)
            if (at < 0 || at >= end - stringsStart - 1) return bad(i, at);
            int p = stringsStart + at;
            // (Megler: of a file read whole, as every compiled XML is, straight from its array.)
            if (b.hasArray()) return cache[i] = read(b.array(), b.arrayOffset() + p);
            if (utf8) {
                int n = b.get(p) & 255; p += (n & 0x80) != 0 ? 2 : 1;
                n = b.get(p) & 255;
                if ((n & 0x80) != 0) { n = ((n & 0x7f) << 8) | (b.get(p + 1) & 255); p += 2; } else p++;
                byte[] d = new byte[n];
                for (int k = 0; k < n; k++) d[k] = b.get(p + k);
                s = new String(d, java.nio.charset.StandardCharsets.UTF_8);
            } else {
                int n = b.getShort(p) & 0xffff; p += 2;
                if ((n & 0x8000) != 0) { n = ((n & 0x7fff) << 16) | (b.getShort(p) & 0xffff); p += 2; }
                char[] c = new char[n];
                for (int k = 0; k < n; k++) c[k] = b.getChar(p + 2 * k);
                s = new String(c);
            }
            cache[i] = s;
            return s;
        }
        private static int sBad;
        private String bad(int i, int at) {
            if (sBad++ < 4) android.util.Log.w("ResourceType", "Bad string block: string #" + i + " entry is at " + at + ", past end at " + (end - stringsStart));
            return null;
        }
        private String read(byte[] d, int p) {
            if (utf8) {
                p += d[p] < 0 ? 2 : 1;   // (how many UTF-16 units it is)
                int n = d[p++];
                if (n < 0) n = (n & 0x7f) << 8 | (d[p++] & 255);
                return new String(d, p, n, java.nio.charset.StandardCharsets.UTF_8);
            }
            int n = (d[p] & 255) | (d[p + 1] & 255) << 8;
            p += 2;
            if ((n & 0x8000) != 0) { n = (n & 0x7fff) << 16 | (d[p] & 255) | (d[p + 1] & 255) << 8; p += 2; }
            char[] c = new char[n];
            for (int k = 0; k < n; k++, p += 2) c[k] = (char) ((d[p] & 255) | d[p + 1] << 8);
            return new String(c);
        }
    }

    /** One configuration of one type: where its entries are. */
    static final class TypeChunk {
        int off, entryCount, entriesStart, indexStart;
        StringPool keys;                    /* the key names of the package chunk this came in (a table may split one package over several) */
        ResTable src;                       /* the table whose bytes and value strings it is in (a split APK's, merged into the base's) */
        boolean sparse, offset16;
        final int[] cfg = new int[Config.N];
        int density;
    }
    static final class Type {
        int id;
        String name;
        int specFlagsOff = -1, specCount;
        ResTable specSrc;
        ArrayList<Type> merged;             /* the same type of the splits merged in, each with its own flags of the entries (specFlags) */
        final ArrayList<TypeChunk> configs = new ArrayList<>();
        HashMap<String, Integer> names;     /* Megler: entry name -> id for this type alone, made on first use (see the top of the file) */
        int newestSdk = -1;                 /* Megler: the newest API level of its configurations, found on first use (find); -1 not yet */
        Suiting suiting, before;            /* Megler: those of its configurations that suit a device, for the last two asked for (suiting) */
    }
    /** Which of a type's configurations suit a device, in the table's order. */
    private static final class Suiting {
        final Config cfg;
        final int count;                    /* how many the type had: a split may bring more */
        final TypeChunk[] all;
        Suiting(Config cfg, int count, TypeChunk[] all) { this.cfg = cfg; this.count = count; this.all = all; }
    }
    public static final class Package {
        public int id;
        public String name;
        StringPool typeStrings, keyStrings;
        final Type[] types = new Type[256];
        // Megler: the names are indexed type by type now (Type.names); the original's one map for the package is gone.
        final HashMap<Integer, Integer> dynamic = new HashMap<>();
    }

    final ByteBuffer b;
    public final StringPool strings;
    public final ArrayList<Package> packages = new ArrayList<>();
    final Package[] byId = new Package[256];
    /** Megler: the tables this one is made of (meglerJoined), which it only asks; null for an APK's own. */
    private final ResTable[] of;
    /** Megler: the core's number of the APK the table was added with (AssetManager.addAssetPath), in which the files it names are; -1 for the app's, the platform's and another package's. */
    int meglerApk = -1;

    /** Megler: these tables as one (see the top of the file); none of them is changed. */
    static ResTable meglerJoined(java.util.List<ResTable> tables) {
        return tables.size() == 1 ? tables.get(0) : new ResTable(tables.toArray(new ResTable[0]));
    }
    private ResTable(ResTable[] of) {
        this.of = of;
        b = null;
        strings = null;
        dynamicId = 0;
        // (Of two tables with a package of one id, the first's is named: they are the same package's, as a rule.)
        for (ResTable t : of) for (Package p : t.packages) {
            if (byId[p.id & 255] == null) { byId[p.id & 255] = p; packages.add(p); }
        }
    }
    /** Of the joined tables the first that has anything for this id, else the first with its package; null where none has. */
    private ResTable having(int id) {
        ResTable named = null;
        for (ResTable t : of) {
            Package p = t.byId[(id >>> 24) & 255];
            Type y = p != null ? p.types[(id >>> 16) & 255] : null;
            if (p != null && named == null) named = t;
            if (y != null) for (int i = 0, n = y.configs.size(); i < n; i++) if (entryOffset(y.configs.get(i), id & 0xffff) >= 0) return t;
        }
        return named;
    }

    public ResTable(byte[] data) { this(data, 0); }
    /** Megler: the package id a shared library's package (id 0 in the file) is given; 0 for any other table. */
    final int dynamicId;
    /** A shared library's table: its package, id 0 in the file, is given dynamicId (see the top of the file). */
    public ResTable(byte[] data, int dynamicId) { this(ByteBuffer.wrap(data), dynamicId); }
    /** Megler: a table read where its bytes are, a buffer over the APK's file (megler.Native.mapApkFile) as well as an array. */
    public ResTable(ByteBuffer data, int dynamicId) {
        of = null;
        this.dynamicId = dynamicId;
        b = data.order(ByteOrder.LITTLE_ENDIAN);
        int size = b.getInt(4), off = b.getShort(2) & 0xffff;
        StringPool sp = null;
        while (off + 8 <= size) {
            int t = b.getShort(off) & 0xffff, s = b.getInt(off + 4);
            if (t == RES_STRING_POOL) sp = new StringPool(b, off);
            else if (t == RES_TABLE_PACKAGE) readPackage(off, s);
            if (s <= 0) break;
            off += s;
        }
        strings = sp;
    }

    private void readPackage(int off, int size) {
        int pid = b.getInt(off + 8);
        if (pid == 0 && dynamicId != 0) pid = dynamicId;
        // a table can carry one package in several chunks (the platform's does): they are one package, each chunk with its own name pools
        Package p = byId[pid & 255];
        boolean fresh = p == null;
        if (fresh) {
            p = new Package();
            p.id = pid;
            StringBuilder n = new StringBuilder();
            for (int i = 0; i < 128; i++) { char c = b.getChar(off + 12 + 2 * i); if (c == 0) break; n.append(c); }
            p.name = n.toString();
        }
        int hsz = b.getShort(off + 2) & 0xffff;
        StringPool typeStrings = new StringPool(b, off + b.getInt(off + 268)), keyStrings = new StringPool(b, off + b.getInt(off + 276));
        if (fresh) { p.typeStrings = typeStrings; p.keyStrings = keyStrings; }
        int c = off + hsz, end = off + size;
        while (c + 8 <= end) {
            int t = b.getShort(c) & 0xffff, ch = b.getShort(c + 2) & 0xffff, cs = b.getInt(c + 4);
            if (t == RES_TABLE_TYPE_SPEC) {
                int tid = b.get(c + 8) & 255;
                Type ty = type(p, tid, typeStrings);
                if (ty.specFlagsOff < 0 || b.getInt(c + 12) > ty.specCount) { ty.specCount = b.getInt(c + 12); ty.specFlagsOff = c + ch; ty.specSrc = this; }
            } else if (t == RES_TABLE_TYPE) {
                int tid = b.get(c + 8) & 255, flags = b.get(c + 9) & 255;
                Type ty = type(p, tid, typeStrings);
                TypeChunk tc = new TypeChunk();
                tc.off = c;
                tc.src = this;
                tc.keys = keyStrings;
                tc.entryCount = b.getInt(c + 12);
                tc.entriesStart = c + b.getInt(c + 16);
                tc.indexStart = c + ch;
                tc.sparse = (flags & 1) != 0;
                tc.offset16 = (flags & 2) != 0;
                Config.read(b, c + 20, tc.cfg);
                tc.density = tc.cfg[Config.DENSITY];
                ty.configs.add(tc);
            } else if (t == RES_TABLE_LIBRARY) {
                int count = b.getInt(c + 8);
                for (int i = 0; i < count; i++) {
                    int e = c + ch + i * 260;
                    p.dynamic.put(b.getInt(e), b.getInt(e));
                }
            }
            if (cs <= 0) break;
            c += cs;
        }
        if (fresh) { packages.add(p); byId[p.id & 255] = p; }
    }
    /** A split APK's table (a Play install's config.xxhdpi, config.en...): its configurations join the same packages and types
     *  here, each still reading its own bytes and strings. */
    public void merge(ResTable o) {
        mLocales = null;
        for (Package op : o.packages) {
            Package p = byId[op.id & 255];
            if (p == null) { packages.add(op); byId[op.id & 255] = op; continue; }
            for (int i = 0; i < 256; i++) {
                Type ot = op.types[i];
                if (ot == null) continue;
                Type t = p.types[i];
                if (t == null) { p.types[i] = ot; continue; }
                t.configs.addAll(ot.configs);
                if (ot.specFlagsOff >= 0) { if (t.merged == null) t.merged = new ArrayList<>(); t.merged.add(ot); }
                t.names = null;
                t.newestSdk = -1;
            }
        }
    }

    private Type type(Package p, int tid, StringPool typeStrings) {
        Type t = p.types[tid];
        if (t == null) { t = p.types[tid] = new Type(); t.id = tid; t.name = typeStrings.get(tid - 1); }
        return t;
    }

    /** The offset of entry e in a type chunk, or -1 when this configuration does not have it. */
    int entryOffset(TypeChunk tc, int e) {
        ByteBuffer b = tc.src.b;
        if (tc.sparse) {
            int lo = 0, hi = tc.entryCount - 1;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1, k = b.getShort(tc.indexStart + 4 * mid) & 0xffff;
                if (k == e) return tc.entriesStart + (b.getShort(tc.indexStart + 4 * mid + 2) & 0xffff) * 4;
                if (k < e) lo = mid + 1; else hi = mid - 1;
            }
            return -1;
        }
        if (e >= tc.entryCount) return -1;
        if (tc.offset16) { int o = b.getShort(tc.indexStart + 2 * e) & 0xffff; return o == 0xffff ? -1 : tc.entriesStart + o * 4; }
        int o = b.getInt(tc.indexStart + 4 * e);
        return o == -1 ? -1 : tc.entriesStart + o;
    }

    /** A looked-up entry: where it is and in which configuration. */
    public static final class Entry {
        public int off, flags, key, density, typeChunk, specFlags;
        ResTable src;
        int[] cfg;   /* the configuration it is in */
        public boolean complex() { return (flags & 1) != 0; }
    }

    /** Megler debugging: what the table has for an id's package and type. */
    public String meglerDescribe(int id) {
        if (of != null) {
            StringBuilder each = new StringBuilder();
            for (ResTable t : of) each.append(each.length() == 0 ? "" : "; ").append(t.meglerDescribe(id));
            return each.toString();
        }
        Package p = byId[(id >>> 24) & 255];
        if (p == null) return "no package " + (id >>> 24) + " (" + packages.size() + " packages)";
        Type t = p.types[(id >>> 16) & 255];
        if (t == null) return "package " + p.name + " has no type " + ((id >>> 16) & 255);
        StringBuilder b = new StringBuilder("type " + t.name + ", " + t.configs.size() + " configs:");
        for (TypeChunk tc : t.configs) b.append(' ').append(tc.sparse ? "S" : "").append(tc.offset16 ? "16" : "").append('[').append(tc.entryCount).append(']').append(entryOffset(tc, id & 0xffff) >= 0 ? "has" : "-");
        return b.toString();
    }
    /**
     * The types of an app's resources whose structure its code reads -- a layout's views, which it finds by id, a menu's items,
     * an XML document's elements (a preference screen's keys) -- and which are therefore chosen for the API level the app is
     * told (Config.REPORTED_SDK), as Android chooses every resource (find).
     */
    private static final java.util.Set<String> REPORTED_TYPES = new java.util.HashSet<>(java.util.Arrays.asList("layout", "menu", "xml"));

    /** The entry for id best matching the device configuration, or null. */
    public Entry find(int id, Config cfg) {
        if (of != null) {
            Entry best = null;
            int flags = 0;
            for (ResTable t : of) {
                Entry e = t.find(id, cfg);
                if (e == null) continue;
                flags |= e.specFlags;
                if (best == null || cfg.isBetter(e.cfg, best.cfg)) best = e;
            }
            if (best != null) best.specFlags = flags;
            return best;
        }
        Package p = byId[(id >>> 24) & 255];
        if (p == null) return null;
        Type t = p.types[(id >>> 16) & 255];
        if (t == null) return null;
        int e = id & 0xffff;
        boolean older = (id >>> 24) != 1 && cfg.d[Config.SDK] < Config.REPORTED_SDK;
        /*
         * An app's layout, menu or XML document is chosen for the API level its code is told, 34, where its other resources are
         * chosen for the platform resources' (the head of Resources): the code that inflates a layout finds the views of the
         * layout that level chooses on Android, and nothing tells it that another was chosen. Android's Settings library
         * (Google Play services 26's Location accuracy screen) has its main switch bar in layout, layout-v31 and layout-v33:
         * only -v31 and -v33 wrap the title and the switch in a frame (id/frame), and MainSwitchBar, seeing SDK_INT 31 or more,
         * sets that frame enabled and activated -- chosen at 28, the layout had none, and the screen ended on a
         * NullPointerException in MainSwitchBar.setEnabled. Such a layout names the platform's attributes, styles and ids
         * by the numbers they have kept since they were made public; of those in the layouts, menus and XML of API 29 to 34
         * that Google Play services, Maps, Files, Niagara and Device Info carry, not one was missing from Android 9's public
         * resources.
         */
        TypeChunk best = pick(t, e, older && REPORTED_TYPES.contains(t.name) ? cfg.reported() : cfg);
        if (older && (best == null || "style".equals(t.name) && emptyBag(best, e))) {
            /*
             * A resource of the app's that it has only for API levels above the platform resources' (font-v29, values-v31
             * alone), or a style it has there and leaves empty for the older levels (no parent, no items): the app sees
             * SDK_INT 34 and asks for it, and Android 9's choice has none, so the newest that suits the levels the app was told
             * of is taken. What such a resource names of Android 12's system colours is those colours
             * (android.content.res.Resources, meglerValue and meglerBag), not what Android 9 has under their numbers. Where
             * a resource has a choice of Android 9's level with something in it, that one is still taken (the head of
             * Resources). Apple Music's toolbar text asks for its SF Pro font, which it has in font-v29 alone, and ended at
             * its start on "Resource ID #0x7f090009". Niagara Launcher applies its style MaterialYou to its theme once
             * SDK_INT is 31 or more, which has its 65 colours (accent1_0400, of which colorPrimary is made, and the rest) in
             * values-v31 and is empty in values, and ended at its start without them: "The style on this component requires
             * your app theme to be Theme.AppCompat (or a descendant)". It was done for fonts, styles and colours alone; a
             * layout of the reported level names dimensions and drawables of its own level too (the Settings library's main
             * switch bar: its margins, its height and its frame's background are in values-v31 and drawable-v31 alone), and
             * every type is taken so now, where nothing of Android 9's level was found at all.
             */
            TypeChunk newer = pick(t, e, cfg.reported());
            if (newer != null && (best == null || !emptyBag(newer, e))) best = newer;
        } else if (older && ("style".equals(t.name) || "color".equals(t.name)) && newestSdk(t) > cfg.d[Config.SDK]) {
            /*
             * And a colour or a style of the app's whose choice at the reported level names Android 12's system colours
             * (values-v31's @android:color/system_accent1_600 and its like): that one, as Android 12 and later take it. Those
             * colours are Megler's (megler.SystemColors, given for the app's references to them: android.content.res.Resources),
             * and the choice of Android 9's level is the app's stand-in for a phone without them. Compose's Material 3 reads
             * its dynamic colour schemes' palettes from its style mc3_palette, whose 65 colours are system_neutral1_0 and the
             * rest in values-v31 and @android:color/black every one in values: chosen at 28, every colour of
             * dynamicDarkColorScheme was black, and Legado's first screen (io.legato.kazusa 3.26.31, GitHub issue #60) was
             * black text on a black background, its logo alone to be seen. Material Components' DynamicColors overlays, empty
             * at 28 but for their parent (the baseline's colours), name the system colours through colours of their own.
             */
            TypeChunk newer = pick(t, e, cfg.reported());
            if (newer != null && newer != best && newer.cfg[Config.SDK] > cfg.d[Config.SDK] && namesSystemColors(newer, e, p, cfg, 0)) best = newer;
        }
        if (best == null) return null;
        int bestOff = entryOffset(best, e);
        Entry r = new Entry();
        r.off = bestOff;
        r.src = best.src;
        ByteBuffer eb = best.src.b;
        int sz = eb.getShort(bestOff) & 0xffff;
        r.flags = eb.getShort(bestOff + 2) & 0xffff;
        r.key = (r.flags & 8) != 0 ? sz : eb.getInt(bestOff + 4);
        r.density = best.density;
        r.cfg = best.cfg;
        r.specFlags = specFlags(t, e);
        if (t.merged != null) for (int i = 0, n = t.merged.size(); i < n; i++) r.specFlags |= specFlags(t.merged.get(i), e);
        return r;
    }
    /** What entry e of a type differs by, of a configuration (Configuration.NATIVE_CONFIG_*), as the table says. */
    private static int specFlags(Type t, int e) { return t.specFlagsOff >= 0 && e < t.specCount ? t.specSrc.b.getInt(t.specFlagsOff + 4 * e) : 0; }
    /** The languages any of its resources are for, as language tags, found once (AssetManager.getLocales). */
    java.util.Set<String> meglerLocales() {
        java.util.Set<String> all = mLocales;
        if (all == null) mLocales = all = locales();
        return all;
    }
    private volatile java.util.Set<String> mLocales;
    private java.util.Set<String> locales() {
        final java.util.TreeSet<String> out = new java.util.TreeSet<>();
        if (of != null) { for (ResTable t : of) out.addAll(t.meglerLocales()); return out; }
        int language = -1, region = -1;
        for (Package p : packages) for (Type t : p.types) {
            if (t == null) continue;
            for (int i = 0, n = t.configs.size(); i < n; i++) {
                final int[] c = t.configs.get(i).cfg;
                // (Most of a language's come one after another.)
                if (c[Config.LANG] == language && c[Config.COUNTRY] == region && c[Config.SCRIPT] == 0 && c[Config.VARIANT] == 0 && c[Config.NUMBERS] == 0) continue;
                final String tag = Config.tag(c);
                if (tag == null) continue;
                out.add(tag);
                if (c[Config.SCRIPT] != 0 || c[Config.VARIANT] != 0 || c[Config.NUMBERS] != 0) continue;
                language = c[Config.LANG];
                region = c[Config.COUNTRY];
            }
        }
        return out;
    }
    /** The configuration of type t that has entry e and suits cfg best, or null. */
    private TypeChunk pick(Type t, int e, Config cfg) {
        TypeChunk best = null;
        for (TypeChunk tc : suiting(t, cfg)) {
            if (entryOffset(tc, e) < 0) continue;
            if (best == null || cfg.isBetter(tc.cfg, best.cfg)) best = tc;
        }
        return best;
    }
    /**
     * The configurations of a type that suit `cfg`, found once for it and kept, as Android's AssetManager2 has them (filtered_configs): an app's strings are in as many as a hundred, for each language and
     * region, of which two or three suit the phone, and each text an app reads looked at all of them. Kept for two device configurations: find asks for the device's and for the same at the level the
     * app is told. (Neither ever changes: another device's is another Config. Two threads may both find them, and each finds the same.)
     */
    private static TypeChunk[] suiting(Type t, Config cfg) {
        final int n = t.configs.size();
        final Suiting last = t.suiting;
        if (last != null && last.cfg == cfg && last.count == n) return last.all;
        final Suiting older = t.before;
        if (older != null && older.cfg == cfg && older.count == n) return older.all;
        final ArrayList<TypeChunk> l = new ArrayList<>();
        for (int i = 0; i < n; i++) if (cfg.matches(t.configs.get(i).cfg)) l.add(t.configs.get(i));
        final Suiting made = new Suiting(cfg, n, l.toArray(new TypeChunk[0]));
        t.before = last;
        t.suiting = made;
        return made.all;
    }
    /** The newest API level any configuration of type t is for (Type.newestSdk), found once. */
    private static int newestSdk(Type t) {
        int n = t.newestSdk;
        if (n < 0) {
            n = 0;
            for (int i = 0, c = t.configs.size(); i < c; i++) n = Math.max(n, t.configs.get(i).cfg[Config.SDK]);
            t.newestSdk = n;
        }
        return n;
    }
    /**
     * Whether entry e of tc names one of Android 12's system colours: its value or an item of its bag, or a colour of package p
     * whose choice at the reported level does, a few deep. Material Components' ThemeOverlay.Material3.DynamicColors.Dark names
     * its own m3_sys_color_dynamic_dark_primary, which names m3_ref_palette_dynamic_primary80, which is system_accent1_200.
     */
    private boolean namesSystemColors(TypeChunk tc, int e, Package p, Config cfg, int depth) {
        int o = entryOffset(tc, e);
        ByteBuffer b = tc.src.b;
        int sz = b.getShort(o) & 0xffff, flags = b.getShort(o + 2) & 0xffff;
        if ((flags & 1) == 0) {
            int type = (flags & 8) != 0 ? (flags >>> 8) & 0xff : b.get(o + sz + 3) & 255, data = b.getInt((flags & 8) != 0 ? o + 4 : o + sz + 4);
            return type == TYPE_REFERENCE && namesSystemColor(data, p, cfg, depth);
        }
        for (int i = 0, n = b.getInt(o + 12); i < n; i++) {
            int m = o + sz + 12 * i;
            if ((b.get(m + 7) & 255) == TYPE_REFERENCE && namesSystemColor(b.getInt(m + 8), p, cfg, depth)) return true;
        }
        return false;
    }
    /** Whether a reference is to a system colour, or to a colour of package p whose choice above Android 9's level names one. */
    private boolean namesSystemColor(int id, Package p, Config cfg, int depth) {
        if (megler.SystemColors.has(id)) return true;
        if (depth >= 3 || (id >>> 24) != (p.id & 255)) return false;
        Type t = p.types[(id >>> 16) & 255];
        if (t == null || !"color".equals(t.name) || newestSdk(t) <= cfg.d[Config.SDK]) return false;
        TypeChunk c = pick(t, id & 0xffff, cfg.reported());
        return c != null && c.cfg[Config.SDK] > cfg.d[Config.SDK] && namesSystemColors(c, id & 0xffff, p, cfg, depth + 1);
    }
    /** Whether entry e of tc is a bag with nothing in it: no parent and no items. */
    private boolean emptyBag(TypeChunk tc, int e) {
        int o = entryOffset(tc, e);
        ByteBuffer b = tc.src.b;
        return (b.getShort(o + 2) & 1) != 0 && b.getInt(o + 8) == 0 && b.getInt(o + 12) == 0;
    }

    /** A simple entry's value into v (type, data, string); false for a bag. */
    public boolean value(Entry en, android.util.TypedValue v) {
        if (en.complex()) return false;
        ByteBuffer b = en.src.b; StringPool strings = en.src.strings;
        if ((en.flags & 8) != 0) {   /* compact: type in the high byte of flags, data where the key would be */
            v.type = (en.flags >>> 8) & 0xff;
            v.data = b.getInt(en.off + 4);
        } else {
            int sz = b.getShort(en.off) & 0xffff;
            int vo = en.off + sz;
            v.type = b.get(vo + 3) & 255;
            v.data = b.getInt(vo + 4);
        }
        v.string = v.type == TYPE_STRING ? strings.get(v.data) : null;
        v.density = en.density;
        if (v.type == TYPE_DYNAMIC_REFERENCE) v.type = TYPE_REFERENCE;
        if (v.type == TYPE_DYNAMIC_ATTRIBUTE) v.type = TYPE_ATTRIBUTE;
        if (v.type == TYPE_REFERENCE || v.type == TYPE_ATTRIBUTE) v.data = en.src.dynamic(v.data);
        return true;
    }
    /** Megler: an id read from a shared library's table that names package 0, its own, with the package id it was given. */
    int dynamic(int id) { return dynamicId != 0 && id != 0 && (id >>> 24) == 0 ? id | (dynamicId << 24) : id; }

    /** A bag's parent and its items (attr id -> value), parents' items first, then its own. */
    public int bagParent(Entry en) { return en.complex() ? en.src.dynamic(en.src.b.getInt(en.off + 8)) : 0; }
    public int bagCount(Entry en) { return en.complex() ? en.src.b.getInt(en.off + 12) : 0; }
    /** The i-th item: its name (attr id) and value into v. */
    public int bagItem(Entry en, int i, android.util.TypedValue v) {
        ByteBuffer b = en.src.b; StringPool strings = en.src.strings;
        int sz = b.getShort(en.off) & 0xffff;
        int m = en.off + sz + 12 * i;
        int name = en.src.dynamic(b.getInt(m));
        v.type = b.get(m + 4 + 3) & 255;
        v.data = b.getInt(m + 8);
        if (v.type == TYPE_DYNAMIC_REFERENCE) v.type = TYPE_REFERENCE;
        if (v.type == TYPE_DYNAMIC_ATTRIBUTE) v.type = TYPE_ATTRIBUTE;
        if (v.type == TYPE_REFERENCE || v.type == TYPE_ATTRIBUTE) v.data = en.src.dynamic(v.data);
        v.string = v.type == TYPE_STRING ? strings.get(v.data) : null;
        v.density = en.density;
        return name;
    }

    /**
     * Megler: the sizes this table's configurations are made for, for Android's SizeConfigurationBuckets (Resources.meglerSizeBuckets):
     * { widths dp, heights dp, smallest widths dp, { 1 if any names a screen layout size, 1 if any names its length } }.
     */
    public int[][] meglerSizeBuckets() {
        java.util.TreeSet<Integer> w = new java.util.TreeSet<>(), h = new java.util.TreeSet<>(), sw = new java.util.TreeSet<>();
        boolean size = false, lng = false;
        if (of != null) for (ResTable each : of) {
            int[][] s = each.meglerSizeBuckets();
            for (int v : s[0]) w.add(v);
            for (int v : s[1]) h.add(v);
            for (int v : s[2]) sw.add(v);
            size |= s[3][0] != 0;
            lng |= s[3][1] != 0;
        } else for (Package p : packages) {
            for (Type t : p.types) {
                if (t == null) continue;
                for (TypeChunk tc : t.configs) {
                    if (tc.cfg[Config.WIDTH_DP] != 0) w.add(tc.cfg[Config.WIDTH_DP]);
                    if (tc.cfg[Config.HEIGHT_DP] != 0) h.add(tc.cfg[Config.HEIGHT_DP]);
                    if (tc.cfg[Config.SMALLEST_W] != 0) sw.add(tc.cfg[Config.SMALLEST_W]);
                    size |= (tc.cfg[Config.LAYOUT] & 0xf) != 0;
                    lng |= (tc.cfg[Config.LAYOUT] & 0x30) != 0;
                }
            }
        }
        return new int[][] { ints(w), ints(h), ints(sw), { size ? 1 : 0, lng ? 1 : 0 } };
    }
    private static int[] ints(java.util.Set<Integer> s) { int[] r = new int[s.size()]; int i = 0; for (int v : s) r[i++] = v; return r; }

    public Package pkg(int id) {
        ResTable t = of != null ? having(id) : null;
        return (t != null ? t : this).byId[(id >>> 24) & 255];
    }
    public String typeName(int id) { Package p = pkg(id); if (p == null) return null; Type t = p.types[(id >>> 16) & 255]; return t == null ? null : t.name; }
    public String keyName(int id, Config cfg) {
        if (of != null) {
            ResTable t = having(id);
            return t != null ? t.keyName(id, cfg) : null;
        }
        Package p = pkg(id);
        if (p == null) return null;
        Type t = p.types[(id >>> 16) & 255];
        if (t == null) return null;
        for (TypeChunk tc : t.configs) {
            int o = entryOffset(tc, id & 0xffff);
            if (o < 0) continue;
            ByteBuffer b = tc.src.b;
            int fl = b.getShort(o + 2) & 0xffff;
            int key = (fl & 8) != 0 ? (b.getShort(o) & 0xffff) : b.getInt(o + 4);
            return tc.keys.get(key);
        }
        return null;
    }
    /** The id of the resource of that type and name, or 0. Megler: rewritten, see the top of the file. */
    public int identifier(String pkgName, String type, String name) {
        if (type == null || name == null) return 0;
        if (of != null) {
            for (ResTable t : of) {
                int id = t.identifier(pkgName, type, name);
                if (id != 0) return id;
            }
            return 0;
        }
        for (Package p : packages) {
            if (pkgName != null && !pkgName.equals(p.name) && !(p.id == 0x7f && pkgName.length() > 0 && !"android".equals(pkgName))) continue;
            for (Type t : p.types) {
                if (t == null || !type.equals(t.name)) continue;
                if (t.names == null) indexNames(p, t);
                Integer id = t.names.get(name.replace('.', '_'));
                if (id == null) id = t.names.get(name);
                if (id != null) return id;
            }
        }
        return 0;
    }
    /** The names of one type's entries. An entry's name is the same in every configuration, so each entry is read once, in the first configuration that has it. */
    private void indexNames(Package p, Type t) {
        HashMap<String, Integer> m = new HashMap<>();
        int max = 0;
        for (TypeChunk tc : t.configs) {
            // (a sparse chunk lists the entries it has by number, in rising order: the last is the highest)
            int top = tc.sparse ? (tc.entryCount > 0 ? (tc.src.b.getShort(tc.indexStart + 4 * (tc.entryCount - 1)) & 0xffff) + 1 : 0) : tc.entryCount;
            if (top > max) max = top;
        }
        boolean[] seen = new boolean[max];
        int left = max;
        for (TypeChunk tc : t.configs) {
            if (left == 0) break;
            ByteBuffer b = tc.src.b;
            int n = tc.entryCount;
            for (int i = 0; i < n; i++) {
                int e, o;
                if (tc.sparse) {
                    e = b.getShort(tc.indexStart + 4 * i) & 0xffff;
                    if (e >= max || seen[e]) continue;
                    o = tc.entriesStart + (b.getShort(tc.indexStart + 4 * i + 2) & 0xffff) * 4;
                } else {
                    if (seen[i]) continue;
                    e = i; o = entryOffset(tc, i); if (o < 0) continue;
                }
                seen[e] = true; left--;
                int fl = b.getShort(o + 2) & 0xffff;
                int key = (fl & 8) != 0 ? (b.getShort(o) & 0xffff) : b.getInt(o + 4);
                String k = tc.keys.get(key);
                Integer id = (p.id << 24) | (t.id << 16) | e;
                m.put(k, id);
                if (k.indexOf('.') >= 0) m.put(k.replace('.', '_'), id);
            }
        }
        t.names = m;
    }

    /**
     * The configuration a resource is for, or the device's: Android's ResTable_config, field by field, with what suits a device (matches) and which of two that do suits it better (isBetter)
     * as Android 14's ResourceTypes.cpp has them. A language's resources of another region than the device's suit it where the script is the same -- Brazil's Portuguese on a phone set to
     * Portugal's, where an app has no other --, and the region nearest in the languages' tree is taken: Latin America's Spanish for Mexico before Spain's (LocaleTables, relation). Up to
     * 0.1.0.1046 a region had to be the device's own, a language of three letters was its first two (Filipino was Finnish), a script was not looked at, and what a configuration says of the
     * screen beyond its size and density was not either.
     */
    public static final class Config {
        static final int MCC = 0, MNC = 1, LANG = 2, COUNTRY = 3, ORIENTATION = 4, TOUCH = 5, DENSITY = 6, KEYBOARD = 7, NAV = 8, INPUT = 9,
            SCREEN_W = 10, SCREEN_H = 11, SDK = 12, LAYOUT = 13, UIMODE = 14, SMALLEST_W = 15, WIDTH_DP = 16, HEIGHT_DP = 17, LAYOUT2 = 18, COLOR = 19,
            /* four letters as one number, 0 where the table names none; the one its language is written in where it names none (likely), UNASKED until that is asked */
            SCRIPT = 20, LIKELY_SCRIPT = 21, VARIANT = 22, VARIANT2 = 23, NUMBERS = 24, NUMBERS2 = 25, GENDER = 26, MINOR = 27, N = 28;
        private static final int UNASKED = -1;
        final int[] d = new int[N];
        static void read(ByteBuffer b, int o, int[] c) {
            int size = b.getInt(o);
            java.util.Arrays.fill(c, 0);
            c[LIKELY_SCRIPT] = UNASKED;
            if (size >= 8) { c[MCC] = b.getShort(o + 4) & 0xffff; c[MNC] = b.getShort(o + 6) & 0xffff; }
            if (size >= 12) { c[LANG] = b.getShort(o + 8) & 0xffff; c[COUNTRY] = b.getShort(o + 10) & 0xffff; }
            if (size >= 16) { c[ORIENTATION] = b.get(o + 12) & 255; c[TOUCH] = b.get(o + 13) & 255; c[DENSITY] = b.getShort(o + 14) & 0xffff; }
            if (size >= 20) { c[KEYBOARD] = b.get(o + 16) & 255; c[NAV] = b.get(o + 17) & 255; c[INPUT] = b.get(o + 18) & 255; c[GENDER] = b.get(o + 19) & 3; }
            if (size >= 24) { c[SCREEN_W] = b.getShort(o + 20) & 0xffff; c[SCREEN_H] = b.getShort(o + 22) & 0xffff; }
            if (size >= 28) { c[SDK] = b.getShort(o + 24) & 0xffff; c[MINOR] = b.getShort(o + 26) & 0xffff; }
            if (size >= 32) { c[LAYOUT] = b.get(o + 28) & 255; c[UIMODE] = b.get(o + 29) & 255; c[SMALLEST_W] = b.getShort(o + 30) & 0xffff; }
            if (size >= 36) { c[WIDTH_DP] = b.getShort(o + 32) & 0xffff; c[HEIGHT_DP] = b.getShort(o + 34) & 0xffff; }
            if (size >= 48) { c[SCRIPT] = letters(b, o + 36); c[VARIANT] = letters(b, o + 40); c[VARIANT2] = letters(b, o + 44); }
            if (size >= 52) { c[LAYOUT2] = b.get(o + 48) & 255; c[COLOR] = b.get(o + 49) & 255; }
            if (size >= 61) { c[NUMBERS] = letters(b, o + 53); c[NUMBERS2] = letters(b, o + 57); }
        }
        private static int letters(ByteBuffer b, int o) { return (b.get(o) & 255) << 24 | (b.get(o + 1) & 255) << 16 | (b.get(o + 2) & 255) << 8 | b.get(o + 3) & 255; }
        private static int letters(String s, int from) {
            int v = 0;
            for (int i = 0; i < 4; i++) v = v << 8 | (from + i < s.length() ? s.charAt(from + i) & 255 : 0);
            return v;
        }
        /** The device's, as Android's ResourcesImpl gives its configuration and metrics to its AssetManager, for the resources of API level `sdk`. */
        public Config(Configuration c, android.util.DisplayMetrics m, int sdk) {
            final java.util.Locale l = c.getLocales().get(0);
            if (l != null) {
                d[LANG] = pack(l.getLanguage(), 'a');
                d[COUNTRY] = pack(l.getCountry(), '0');
                d[SCRIPT] = l.getScript().length() == 4 ? letters(l.getScript(), 0) : likely(d[LANG], d[COUNTRY]);
                final String variant = l.getVariant().toLowerCase(java.util.Locale.ROOT), numbers = l.getUnicodeLocaleType("nu");
                if (variant.length() <= 8) { d[VARIANT] = letters(variant, 0); d[VARIANT2] = letters(variant, 4); }
                if (numbers != null && numbers.length() <= 8) { d[NUMBERS] = letters(numbers, 0); d[NUMBERS2] = letters(numbers, 4); }
            }
            d[MCC] = c.mcc;
            d[MNC] = c.mnc == Configuration.MNC_ZERO ? 0xffff : c.mnc;
            d[ORIENTATION] = c.orientation;
            d[TOUCH] = c.touchscreen;
            d[DENSITY] = c.densityDpi;
            d[KEYBOARD] = c.keyboard;
            d[NAV] = c.navigation;
            d[INPUT] = c.keyboardHidden == Configuration.KEYBOARDHIDDEN_NO && c.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_YES ? 3 /* its keys on the screen: keyssoft */ : c.keyboardHidden;
            d[SCREEN_W] = Math.max(m.widthPixels, m.heightPixels);
            d[SCREEN_H] = Math.min(m.widthPixels, m.heightPixels);
            d[SDK] = sdk;
            d[LAYOUT] = c.screenLayout & 255;
            d[LAYOUT2] = (c.screenLayout & Configuration.SCREENLAYOUT_ROUND_MASK) >> Configuration.SCREENLAYOUT_ROUND_SHIFT;
            d[UIMODE] = c.uiMode & 255;
            d[COLOR] = c.colorMode & 255;
            d[SMALLEST_W] = c.smallestScreenWidthDp;
            d[WIDTH_DP] = c.screenWidthDp;
            d[HEIGHT_DP] = c.screenHeightDp;
            d[GENDER] = c.getGrammaticalGender();
        }
        /** A language or a region as a table packs it into two bytes, the first the lower: its two letters, or three letters (digits) of five bits each. */
        static int pack(String s, char base) {
            if (s == null || s.length() < 2) return 0;
            if (s.length() == 2) return s.charAt(0) & 255 | (s.charAt(1) & 255) << 8;
            final int first = s.charAt(0) - base & 0x7f, second = s.charAt(1) - base & 0x7f, third = s.charAt(2) - base & 0x7f;
            return (0x80 | third << 2 | second >> 3) & 255 | (second << 5 | first) << 8 & 0xff00;
        }
        /** The two bytes unpacked again; empty for none. */
        static String unpack(int v, char base) {
            if (v == 0) return "";
            if ((v & 0x80) == 0) return "" + (char) (v & 255) + (char) (v >> 8);
            final int a = v & 255, b = v >> 8;
            return "" + (char) (base + (b & 0x1f)) + (char) (base + (((b & 0xe0) >> 5) + ((a & 3) << 3))) + (char) (base + ((a & 0x7c) >> 2));
        }
        /** The locale of a table's configuration as a language tag ("zh-Hant-TW"; ResTable_config::getBcp47Locale); null where it is for any. */
        static String tag(int[] c) {
            if (c[LANG] == 0 && c[COUNTRY] == 0) return null;
            final StringBuilder b = new StringBuilder(c[LANG] == TAGALOG ? "fil" : unpack(c[LANG], 'a'));
            if (c[SCRIPT] != 0) four(b, "-", c[SCRIPT]);
            if (c[COUNTRY] != 0) b.append(b.length() > 0 ? "-" : "").append(unpack(c[COUNTRY], '0'));
            if (c[VARIANT] != 0) four(four(b, "-", c[VARIANT]), "", c[VARIANT2]);
            if (c[NUMBERS] != 0) four(four(b, "-u-nu-", c[NUMBERS]), "", c[NUMBERS2]);
            return b.toString();
        }
        private static StringBuilder four(StringBuilder b, String before, int letters) {
            b.append(before);
            for (int k = 24; k >= 0; k -= 8) if ((letters >>> k & 255) != 0) b.append((char) (letters >>> k & 255));
            return b;
        }
        /**
         * The API level Build.VERSION.SDK_INT says: an app's layouts, menus and XML documents are chosen for it, and its other
         * resources up to it where none suits Android 9's (find).
         */
        static final int REPORTED_SDK = 34;
        private Config() {}
        private Config with(int field, int value) { Config c = new Config(); System.arraycopy(d, 0, c.d, 0, N); c.d[field] = value; return c; }
        /** This configuration at another API level. */
        Config withSdk(int sdk) { return with(SDK, sdk); }
        /** This configuration of another density (Resources.getValueForDensity); the last asked for is kept. */
        private Config dense;
        Config withDensity(int density) {
            if (density == 0 || density == d[DENSITY]) return this;
            Config r = dense;
            if (r == null || r.d[DENSITY] != density) dense = r = with(DENSITY, density);
            return r;
        }
        /** This configuration at the reported API level, made once (find asks for it at every lookup of a layout). */
        private Config reported;
        Config reported() {
            Config r = reported;
            if (r == null) reported = r = d[SDK] >= REPORTED_SDK ? this : withSdk(REPORTED_SDK);
            return r;
        }
        public int density() { return d[DENSITY]; }
        /** Whether the night resources are chosen (uiMode's night bits: night). */
        public boolean night() { return (d[UIMODE] & 0x30) == 0x20; }
        /** What differs from `o`, in the flags a table has for each entry (Configuration.NATIVE_CONFIG_*; ResTable_config::diff). */
        int diff(Config o) {
            final int[] a = d, b = o.d;
            int f = 0;
            if (a[MCC] != b[MCC]) f |= Configuration.NATIVE_CONFIG_MCC;
            if (a[MNC] != b[MNC]) f |= Configuration.NATIVE_CONFIG_MNC;
            if (a[LANG] != b[LANG] || a[COUNTRY] != b[COUNTRY] || a[SCRIPT] != b[SCRIPT] || a[VARIANT] != b[VARIANT] || a[VARIANT2] != b[VARIANT2] || a[NUMBERS] != b[NUMBERS]
                || a[NUMBERS2] != b[NUMBERS2]) f |= Configuration.NATIVE_CONFIG_LOCALE;
            if (a[ORIENTATION] != b[ORIENTATION]) f |= Configuration.NATIVE_CONFIG_ORIENTATION;
            if (a[DENSITY] != b[DENSITY]) f |= Configuration.NATIVE_CONFIG_DENSITY;
            if (a[TOUCH] != b[TOUCH]) f |= Configuration.NATIVE_CONFIG_TOUCHSCREEN;
            if (((a[INPUT] ^ b[INPUT]) & 0xf) != 0) f |= Configuration.NATIVE_CONFIG_KEYBOARD_HIDDEN;
            if (a[KEYBOARD] != b[KEYBOARD]) f |= Configuration.NATIVE_CONFIG_KEYBOARD;
            if (a[NAV] != b[NAV]) f |= Configuration.NATIVE_CONFIG_NAVIGATION;
            if (a[SCREEN_W] != b[SCREEN_W] || a[SCREEN_H] != b[SCREEN_H] || a[WIDTH_DP] != b[WIDTH_DP] || a[HEIGHT_DP] != b[HEIGHT_DP]) f |= Configuration.NATIVE_CONFIG_SCREEN_SIZE;
            if (a[SDK] != b[SDK] || a[MINOR] != b[MINOR]) f |= Configuration.NATIVE_CONFIG_VERSION;
            if (((a[LAYOUT] ^ b[LAYOUT]) & 0xc0) != 0) f |= Configuration.NATIVE_CONFIG_LAYOUTDIR;
            if (((a[LAYOUT] ^ b[LAYOUT]) & 0x3f) != 0) f |= Configuration.NATIVE_CONFIG_SCREEN_LAYOUT;
            if (((a[LAYOUT2] ^ b[LAYOUT2]) & 3) != 0) f |= 0x8000 /* CONFIG_SCREEN_ROUND */;
            if (a[COLOR] != b[COLOR]) f |= Configuration.NATIVE_CONFIG_COLOR_MODE;
            if (a[UIMODE] != b[UIMODE]) f |= Configuration.NATIVE_CONFIG_UI_MODE;
            if (a[SMALLEST_W] != b[SMALLEST_W]) f |= Configuration.NATIVE_CONFIG_SMALLEST_SCREEN_SIZE;
            if (a[GENDER] != b[GENDER]) f |= Configuration.NATIVE_CONFIG_GRAMMATICAL_GENDER;
            return f;
        }

        // ---- languages: what LocaleData.cpp does with its tables
        private static final int FILIPINO = 0x05AD, TAGALOG = 't' | 'l' << 8, ENGLISH = 'e' | 'n' << 8, US = 'U' | 'S' << 8, LATIN = 0x4C61746E;
        private static final int EN = 0x656E0000, EN_001 = 0x656E8400, ES_US = 0x65735553, ES_MX = 0x65734D58, ES_419 = 0x6573A424;
        private static boolean sameLanguage(int a, int b) { return a == b || a == TAGALOG && b == FILIPINO || a == FILIPINO && b == TAGALOG; }
        /** A language and a region as LocaleTables has them. */
        private static int locale(int language, int region) { return (language & 255) << 24 | (language >> 8) << 16 | (region & 255) << 8 | region >> 8; }
        /** The script a language is written in in a region; 0 where that is not known. */
        private static int likely(int language, int region) {
            if (language == 0) return 0;
            final int key = locale(language, region);
            int i = java.util.Arrays.binarySearch(LocaleTables.LIKELY, key);
            if (i < 0 && region != 0) i = java.util.Arrays.binarySearch(LocaleTables.LIKELY, key & 0xffff0000);
            return i < 0 ? 0 : LocaleTables.SCRIPTS[LocaleTables.LIKELY_SCRIPT[i]];
        }
        private static int scriptOf(int[] c) {
            if (c[SCRIPT] != 0) return c[SCRIPT];
            if (c[LIKELY_SCRIPT] == UNASKED) c[LIKELY_SCRIPT] = likely(c[LANG], c[COUNTRY]);
            return c[LIKELY_SCRIPT];
        }
        /** The locale one above in the languages' tree, 0 at its top. */
        private static int parent(int locale, int script) {
            if ((locale & 0xffff) == 0) return 0;
            for (int k = 0; k < LocaleTables.PARENT_SCRIPTS.length; k++) {
                if (LocaleTables.PARENT_SCRIPTS[k] != script) continue;
                final int[] of = LocaleTables.PARENTS[k];
                for (int lo = 0, hi = of.length / 2 - 1; lo <= hi; ) {
                    final int mid = lo + hi >>> 1;
                    if (of[2 * mid] == locale) return of[2 * mid + 1];
                    if (of[2 * mid] < locale) lo = mid + 1; else hi = mid - 1;
                }
                break;
            }
            return locale & 0xffff0000;
        }
        /** How many steps up from `locale` the first of the list is, and which (steps << 8 | its place); -1 where none of it is above. */
        private static int above(int locale, int script, int[] list, int n) {
            int steps = 0;
            do {
                for (int k = 0; k < n; k++) if (list[k] == locale) return steps << 8 | k;
                locale = parent(locale, script);
                steps++;
            } while (locale != 0);
            return -1;
        }
        private static boolean nearUsEnglish(int region) { final int at = above(locale(ENGLISH, region), LATIN, new int[] { EN, EN_001 }, 2); return at >= 0 && (at & 255) == 0; }
        private static boolean representative(int locale, int script) { return java.util.Arrays.binarySearch(LocaleTables.REPRESENTATIVE, (long) locale << 32 | script & 0xffffffffL) >= 0; }
        /** Which of two regions of the device's language is nearer to the device's: above 0 the left, below 0 the right (localeDataCompareRegions). */
        private int relation(int leftRegion, int rightRegion) {
            if (leftRegion == rightRegion) return 0;
            int left = locale(d[LANG], leftRegion), right = locale(d[LANG], rightRegion);
            final int asked = locale(d[LANG], d[COUNTRY]), script = d[SCRIPT];
            // (Spanish of the United States or of Mexico stands for all of Latin America's where that is not there.)
            final boolean l = left == ES_US || left == ES_MX, r = right == ES_US || right == ES_MX;
            if (l && !r && right != ES_419) left = ES_419;
            else if (r && !l && left != ES_419) right = ES_419;
            final int[] up = new int[8];
            int n = 0;
            for (int at = asked; at != 0 && n < up.length; at = parent(at, script)) {
                up[n++] = at;
                if (at == left) return 1;
                if (at == right) return -1;
            }
            final int dl = distance(left, script, up, n), dr = distance(right, script, up, n);
            if (dl != dr) return dr - dl;
            final boolean pl = representative(left, script), pr = representative(right, script);
            if (pl != pr) return pl ? 1 : -1;
            return Integer.compareUnsigned(right, left);
        }
        private static int distance(int locale, int script, int[] up, int n) { final int at = above(locale, script, up, n); return at < 0 ? 255 : (at >> 8) + (at & 255); }

        /** Whether a resource configuration can be used on this device at all (ResTable_config::match). */
        boolean matches(int[] c) {
            final int[] d = this.d;
            if (c[LANG] != 0 || c[COUNTRY] != 0) {
                if (c[LANG] != d[LANG] && !sameLanguage(c[LANG], d[LANG])) return false;
                // The region need not be the device's where both scripts are known, and must be one.
                final int script = d[SCRIPT] != 0 ? scriptOf(c) : 0;
                if (script == 0 ? c[COUNTRY] != 0 && c[COUNTRY] != d[COUNTRY] : script != d[SCRIPT]) return false;
            }
            if (c[MCC] != 0 && c[MCC] != d[MCC] || c[MNC] != 0 && c[MNC] != d[MNC]) return false;
            if (c[GENDER] != 0 && c[GENDER] != d[GENDER]) return false;
            final int l = c[LAYOUT];
            if (l != 0) {
                if ((l & 0xc0) != 0 && (l & 0xc0) != (d[LAYOUT] & 0xc0)) return false;
                if ((l & 0xf) > (d[LAYOUT] & 0xf)) return false;
                if ((l & 0x30) != 0 && (l & 0x30) != (d[LAYOUT] & 0x30)) return false;
            }
            final int u = c[UIMODE];
            if (u != 0) {
                if ((u & 0xf) != 0 && (u & 0xf) != (d[UIMODE] & 0xf)) return false;
                if ((u & 0x30) != 0 && (u & 0x30) != (d[UIMODE] & 0x30)) return false;
            }
            if (c[SMALLEST_W] != 0 && c[SMALLEST_W] > d[SMALLEST_W]) return false;
            if ((c[LAYOUT2] & 3) != 0 && (c[LAYOUT2] & 3) != (d[LAYOUT2] & 3)) return false;
            if (c[COLOR] != 0) {
                if ((c[COLOR] & 0xc) != 0 && (c[COLOR] & 0xc) != (d[COLOR] & 0xc)) return false;
                if ((c[COLOR] & 3) != 0 && (c[COLOR] & 3) != (d[COLOR] & 3)) return false;
            }
            if (c[WIDTH_DP] > d[WIDTH_DP] || c[HEIGHT_DP] > d[HEIGHT_DP]) return false;
            if (c[ORIENTATION] != 0 && c[ORIENTATION] != d[ORIENTATION]) return false;
            if (c[TOUCH] != 0 && c[TOUCH] != d[TOUCH]) return false;
            final int keys = c[INPUT] & 3;
            if (keys != 0 && keys != (d[INPUT] & 3) && !(keys == 1 && (d[INPUT] & 3) == 3)) return false;   /* (keysexposed for keyssoft, as before there was that) */
            if ((c[INPUT] & 0xc) != 0 && (c[INPUT] & 0xc) != (d[INPUT] & 0xc)) return false;
            if (c[KEYBOARD] != 0 && c[KEYBOARD] != d[KEYBOARD]) return false;
            if (c[NAV] != 0 && c[NAV] != d[NAV]) return false;
            if (c[SCREEN_W] > d[SCREEN_W] || c[SCREEN_H] > d[SCREEN_H]) return false;
            return c[SDK] <= d[SDK] && (c[MINOR] == 0 || c[MINOR] == d[MINOR]);
        }
        /** Whether the language of a suits the device better than that of b (ResTable_config::isLocaleBetterThan). */
        private boolean betterLocale(int[] a, int[] b) {
            if (d[LANG] == 0 && d[COUNTRY] == 0 || a[LANG] == 0 && a[COUNTRY] == 0 && b[LANG] == 0 && b[COUNTRY] == 0) return false;
            if (!sameLanguage(a[LANG], b[LANG])) {
                // One has the language, and the other none. For the English of the United States and what is near it, the one with none is that English, as most apps have it.
                if (d[LANG] == ENGLISH) {
                    if (d[COUNTRY] == US) return a[LANG] != 0 ? a[COUNTRY] == 0 || a[COUNTRY] == US : !(b[COUNTRY] == 0 || b[COUNTRY] == US);
                    if (nearUsEnglish(d[COUNTRY])) return a[LANG] != 0 ? nearUsEnglish(a[COUNTRY]) : !nearUsEnglish(b[COUNTRY]);
                }
                return a[LANG] != 0;
            }
            final int r = relation(a[COUNTRY], b[COUNTRY]);
            if (r != 0) return r > 0;
            boolean mine = a[VARIANT] == d[VARIANT] && a[VARIANT2] == d[VARIANT2], other = b[VARIANT] == d[VARIANT] && b[VARIANT2] == d[VARIANT2];
            if (mine != other) return mine;
            mine = a[NUMBERS] == d[NUMBERS] && a[NUMBERS2] == d[NUMBERS2];
            other = b[NUMBERS] == d[NUMBERS] && b[NUMBERS2] == d[NUMBERS2];
            if (mine != other) return mine;
            return a[LANG] == d[LANG] && b[LANG] != d[LANG];
        }
        /** Whether configuration a suits the device better than b, which both suit it (ResTable_config::isBetterThan). */
        boolean isBetter(int[] a, int[] b) {
            final int[] d = this.d;
            if (a[MCC] != b[MCC] && d[MCC] != 0) return a[MCC] != 0;
            if (a[MNC] != b[MNC] && d[MNC] != 0) return a[MNC] != 0;
            if (a[LANG] != b[LANG] || a[COUNTRY] != b[COUNTRY] || a[VARIANT] != b[VARIANT] || a[VARIANT2] != b[VARIANT2] || a[NUMBERS] != b[NUMBERS]) {
                if (betterLocale(a, b)) return true;
                // (Android goes on to the rest here, its tables having the ones for any language first.)
                if (betterLocale(b, a)) return false;
            }
            if (a[GENDER] != b[GENDER] && d[GENDER] != 0) return a[GENDER] != 0;
            final int layouts = a[LAYOUT] ^ b[LAYOUT];
            if ((layouts & 0xc0) != 0 && (d[LAYOUT] & 0xc0) != 0) return (a[LAYOUT] & 0xc0) > (b[LAYOUT] & 0xc0);
            if (a[SMALLEST_W] != b[SMALLEST_W]) return a[SMALLEST_W] > b[SMALLEST_W];
            if (a[WIDTH_DP] != b[WIDTH_DP] || a[HEIGHT_DP] != b[HEIGHT_DP]) {
                int mine = 0, other = 0;
                if (d[WIDTH_DP] != 0) { mine += d[WIDTH_DP] - a[WIDTH_DP]; other += d[WIDTH_DP] - b[WIDTH_DP]; }
                if (d[HEIGHT_DP] != 0) { mine += d[HEIGHT_DP] - a[HEIGHT_DP]; other += d[HEIGHT_DP] - b[HEIGHT_DP]; }
                if (mine != other) return mine < other;
            }
            if ((layouts & 0xf) != 0 && (d[LAYOUT] & 0xf) != 0) {
                int mine = a[LAYOUT] & 0xf, other = b[LAYOUT] & 0xf;
                // (None is the normal size, where the device's is that at least.)
                if ((d[LAYOUT] & 0xf) >= 2) { if (mine == 0) mine = 2; if (other == 0) other = 2; }
                return mine == other ? (a[LAYOUT] & 0xf) != 0 : mine > other;
            }
            if ((layouts & 0x30) != 0 && (d[LAYOUT] & 0x30) != 0) return (a[LAYOUT] & 0x30) != 0;
            if (((a[LAYOUT2] ^ b[LAYOUT2]) & 3) != 0 && (d[LAYOUT2] & 3) != 0) return (a[LAYOUT2] & 3) != 0;
            if (((a[COLOR] ^ b[COLOR]) & 3) != 0 && (d[COLOR] & 3) != 0) return (a[COLOR] & 3) != 0;
            if (((a[COLOR] ^ b[COLOR]) & 0xc) != 0 && (d[COLOR] & 0xc) != 0) return (a[COLOR] & 0xc) != 0;
            if (a[ORIENTATION] != b[ORIENTATION] && d[ORIENTATION] != 0) return a[ORIENTATION] != 0;
            if (((a[UIMODE] ^ b[UIMODE]) & 0xf) != 0 && (d[UIMODE] & 0xf) != 0) return (a[UIMODE] & 0xf) != 0;
            if (((a[UIMODE] ^ b[UIMODE]) & 0x30) != 0 && (d[UIMODE] & 0x30) != 0) return (a[UIMODE] & 0x30) != 0;
            if (a[DENSITY] != b[DENSITY]) return betterDensity(a[DENSITY], b[DENSITY]);
            if (a[TOUCH] != b[TOUCH] && d[TOUCH] != 0) return a[TOUCH] != 0;
            final int keys = a[INPUT] & 3, otherKeys = b[INPUT] & 3, want = d[INPUT] & 3;
            if (keys != otherKeys && want != 0) {
                if (keys == 0) return false;
                if (otherKeys == 0 || want == keys) return true;
                if (want == otherKeys) return false;
            }
            if (((a[INPUT] ^ b[INPUT]) & 0xc) != 0 && (d[INPUT] & 0xc) != 0) { if ((a[INPUT] & 0xc) == 0) return false; if ((b[INPUT] & 0xc) == 0) return true; }
            if (a[KEYBOARD] != b[KEYBOARD] && d[KEYBOARD] != 0) return a[KEYBOARD] != 0;
            if (a[NAV] != b[NAV] && d[NAV] != 0) return a[NAV] != 0;
            if (a[SCREEN_W] != b[SCREEN_W] || a[SCREEN_H] != b[SCREEN_H]) {
                int mine = 0, other = 0;
                if (d[SCREEN_W] != 0) { mine += d[SCREEN_W] - a[SCREEN_W]; other += d[SCREEN_W] - b[SCREEN_W]; }
                if (d[SCREEN_H] != 0) { mine += d[SCREEN_H] - a[SCREEN_H]; other += d[SCREEN_H] - b[SCREEN_H]; }
                if (mine != other) return mine < other;
            }
            if (a[SDK] != b[SDK] && d[SDK] != 0) return a[SDK] > b[SDK];
            return a[MINOR] != b[MINOR] && d[MINOR] != 0 && a[MINOR] != 0;
        }
        /** For density: the one for any first, then the device's own; of two larger the smaller, else the larger, as scaling down is better than up. */
        private boolean betterDensity(int a, int b) {
            final int want = d[DENSITY] == 0 || d[DENSITY] == 0xfffe ? 160 : d[DENSITY];
            int h = a == 0 ? 160 : a, l = b == 0 ? 160 : b;
            if (h == 0xfffe) return true;
            if (l == 0xfffe) return false;
            boolean bigger = true;
            if (l > h) { int t = h; h = l; l = t; bigger = false; }
            if (h == want) return bigger;
            return l >= want ? !bigger : bigger;
        }
    }
}
