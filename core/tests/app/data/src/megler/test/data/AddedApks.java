package megler.test.data;

import android.content.Context;
import android.content.res.AssetManager;
import android.content.res.Resources;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * APKs an app adds to its resources, and AssetManagers of its own making (the step added-apks), as plugins, skins and mended resources come into an app that is there: small APKs, each with a
 * table of resources made here, put into a new AssetManager, into the app's own, and in the place of the one an implementation of Resources has. What each must do is Android 14's.
 */
final class AddedApks {
    private AddedApks() {}

    // ---- a table of resources: a package with its types, each with entries of one value, for any device

    /* Entries by name: a String is a text (a file's path too), an Integer a colour. */
    static final class Type {
        final int id;
        final String name;
        final LinkedHashMap<String, Object> entries = new LinkedHashMap<>();
        Type(int id, String name) { this.id = id; this.name = name; }
        Type with(String entry, Object value) { entries.put(entry, value); return this; }
    }
    private static byte[] pool(java.util.List<String> strings) {
        final ByteBuffer b = ByteBuffer.allocate(1 << 14).order(ByteOrder.LITTLE_ENDIAN);
        final int start = 28 + 4 * strings.size();
        b.position(start);
        final int[] at = new int[strings.size()];
        for (int i = 0; i < at.length; i++) {
            at[i] = b.position() - start;
            b.putShort((short) strings.get(i).length());
            for (char c : strings.get(i).toCharArray()) b.putChar(c);
            b.putShort((short) 0);
        }
        while ((b.position() & 3) != 0) b.put((byte) 0);
        final int size = b.position();
        b.position(0);
        b.putShort((short) 1).putShort((short) 28).putInt(size).putInt(at.length).putInt(0).putInt(0).putInt(start).putInt(0);
        for (int o : at) b.putInt(o);
        return java.util.Arrays.copyOf(b.array(), size);
    }
    static byte[] table(int id, String name, Type... types) {
        final java.util.ArrayList<String> values = new java.util.ArrayList<>(), names = new java.util.ArrayList<>(), keys = new java.util.ArrayList<>();
        int last = 0;
        for (Type t : types) last = Math.max(last, t.id);
        for (int i = 1; i <= last; i++) names.add("?" + i);
        final ByteBuffer chunks = ByteBuffer.allocate(1 << 14).order(ByteOrder.LITTLE_ENDIAN);
        for (Type t : types) {
            names.set(t.id - 1, t.name);
            final int n = t.entries.size(), config = 64;
            chunks.putShort((short) 0x202).putShort((short) 16).putInt(16 + 4 * n).put((byte) t.id).put((byte) 0).putShort((short) 0).putInt(n);
            for (int i = 0; i < n; i++) chunks.putInt(0);
            chunks.putShort((short) 0x201).putShort((short) (20 + config)).putInt(20 + config + 4 * n + 16 * n).put((byte) t.id).put((byte) 0).putShort((short) 0).putInt(n).putInt(20 + config + 4 * n);
            chunks.putInt(config);
            for (int i = 4; i < config; i++) chunks.put((byte) 0);
            for (int i = 0; i < n; i++) chunks.putInt(16 * i);
            for (Map.Entry<String, Object> e : t.entries.entrySet()) {
                keys.add(e.getKey());
                chunks.putShort((short) 8).putShort((short) 0).putInt(keys.size() - 1).putShort((short) 8).put((byte) 0);
                if (e.getValue() instanceof String) {
                    values.add((String) e.getValue());
                    chunks.put((byte) 3).putInt(values.size() - 1);
                } else {
                    chunks.put((byte) 0x1c).putInt((Integer) e.getValue());
                }
            }
        }
        final byte[] v = pool(values), n = pool(names), k = pool(keys);
        final int pack = 288 + n.length + k.length + chunks.position();
        final ByteBuffer b = ByteBuffer.allocate(12 + v.length + pack).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) 2).putShort((short) 12).putInt(b.capacity()).putInt(1).put(v);
        b.putShort((short) 0x200).putShort((short) 288).putInt(pack).putInt(id);
        for (int i = 0; i < 128; i++) b.putChar(i < name.length() ? name.charAt(i) : 0);
        b.putInt(288).putInt(last).putInt(288 + n.length).putInt(keys.size()).putInt(0).put(n).put(k).put(chunks.array(), 0, chunks.position());
        return b.array();
    }
    static File apk(File at, byte[] table, String... files) throws Exception {
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(at))) {
            z.putNextEntry(new ZipEntry("resources.arsc"));
            z.write(table);
            z.closeEntry();
            for (int i = 0; i < files.length; i += 2) {
                z.putNextEntry(new ZipEntry(files[i]));
                z.write(files[i + 1].getBytes("UTF-8"));
                z.closeEntry();
            }
        }
        return at;
    }

    // ---- what is asked

    private static int add(AssetManager am, String path) throws Exception { return (Integer) AssetManager.class.getMethod("addAssetPath", String.class).invoke(am, path); }
    private static String read(InputStream in) throws Exception {
        final ByteArrayOutputStream all = new ByteArrayOutputStream();
        for (int b; (b = in.read()) >= 0; ) all.write(b);
        in.close();
        return all.toString("UTF-8");
    }
    private static Object field(Object of, Class<?> c, String name) throws Exception {
        final Field f = c.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(of);
    }

    /** What is not as it should be; nothing where all is. */
    static String check(Context c) throws Exception {
        final StringBuilder wrong = new StringBuilder();
        final Resources app = c.getResources();
        final String house = app.getString(R.string.house);
        final File dir = c.getDir("added", 0);

        // A skin: its own package under the app's id, in an AssetManager of its own.
        final File skin = apk(new File(dir, "skin.apk"), table(0x7f, "megler.test.skin", new Type(1, "color").with("accent", 0xff112233), new Type(2, "string").with("title", "Skin")), "assets/skin.txt", "of the skin");
        final AssetManager own = AssetManager.class.getDeclaredConstructor().newInstance();
        final int cookie = add(own, skin.getPath());
        final Resources skins = new Resources(own, app.getDisplayMetrics(), app.getConfiguration());
        final int accent = skins.getIdentifier("accent", "color", "megler.test.skin");
        if (cookie != 2 || add(own, skin.getPath()) != 2) wrong.append("the skin's cookie ").append(cookie).append("; ");
        if (accent != 0x7f010000 || skins.getColor(accent) != 0xff112233) wrong.append("the skin's colour ").append(Integer.toHexString(accent)).append("; ");
        if (!"Skin".equals(skins.getString(skins.getIdentifier("title", "string", "megler.test.skin")))) wrong.append("the skin's text; ");
        if (!"megler.test.skin:color/accent".equals(skins.getResourceName(accent))) wrong.append("the skin's name ").append(skins.getResourceName(accent)).append("; ");
        if (skins.getIdentifier("house", "string", c.getPackageName()) != 0) wrong.append("the app's name found in the skin; ");
        try { final String of = skins.getString(R.string.house); wrong.append("the app's text in the skin: ").append(of).append("; "); } catch (Resources.NotFoundException e) { /* as it should be */ }
        if (!app.getString(android.R.string.ok).equals(skins.getString(android.R.string.ok))) wrong.append("the platform's text; ");
        if (!"of the skin".equals(read(own.open("skin.txt")))) wrong.append("the skin's asset; ");
        if (!java.util.Arrays.asList(own.list("")).contains("skin.txt")) wrong.append("the skin's list of assets; ");
        try { app.getAssets().open("skin.txt"); wrong.append("the skin's asset in the app; "); } catch (java.io.IOException e) { /* as it should be */ }
        final Object[] apks = (Object[]) AssetManager.class.getMethod("getApkAssets").invoke(own);
        if (apks.length != 2 || !skin.getPath().equals(apks[1].getClass().getMethod("getAssetPath").invoke(apks[1]))) wrong.append("the skin's APKs ").append(java.util.Arrays.toString(apks)).append("; ");

        // A plugin with a package id of its own, added to the app's: found by that id beside the app's, with its files.
        final File plugin = apk(new File(dir, "plugin.apk"), table(0x66, "megler.test.plugin", new Type(1, "string").with("title", "Plugin"), new Type(2, "raw").with("note", "res/raw/note.txt")), "res/raw/note.txt", "of the plugin");
        final AssetManager apps = app.getAssets();
        final int third = add(apps, plugin.getPath());
        if (third < 3 || add(apps, plugin.getPath()) != third) wrong.append("the plugin's cookie ").append(third).append("; ");
        if (!"Plugin".equals(app.getString(0x66010000))) wrong.append("the plugin's text; ");
        if (app.getIdentifier("title", "string", "megler.test.plugin") != 0x66010000) wrong.append("the plugin's name; ");
        if (!"of the plugin".equals(read(app.openRawResource(0x66020000)))) wrong.append("the plugin's file; ");
        final android.util.TypedValue v = new android.util.TypedValue();
        app.getValue(0x66020000, v, true);
        if (v.assetCookie != third || !"of the plugin".equals(read((InputStream) AssetManager.class.getMethod("openNonAsset", int.class, String.class).invoke(apps, v.assetCookie, v.string.toString())))) wrong.append("the plugin's file by its cookie ").append(v.assetCookie).append("; ");

        // More of the app's own package: what the app has not is found in it, what it has stays the app's.
        final int[] of = { (R.string.house >> 16) & 255, R.string.house & 0xffff };
        final Type strings = new Type(of[0], "string");
        for (int i = 0; i <= of[1]; i++) strings.with(i == of[1] ? "house" : "n" + i, "another " + i);
        final File more = apk(new File(dir, "more.apk"), table(0x7f, c.getPackageName(), strings, new Type(0x7e, "string").with("fetched", "Fetched")), "assets/more.txt", "of the rest");
        final int fourth = add(apps, more.getPath());
        if (!"Fetched".equals(app.getString(0x7f7e0000))) wrong.append("the added text; ");
        if (app.getIdentifier("fetched", "string", c.getPackageName()) != 0x7f7e0000) wrong.append("the added text's name; ");
        if (!house.equals(app.getString(R.string.house))) wrong.append("the app's own text ").append(app.getString(R.string.house)).append("; ");
        if (!"of the rest".equals(read(apps.open("more.txt")))) wrong.append("the added asset; ");
        if (fourth != third + 1) wrong.append("the added APK's cookie ").append(fourth).append("; ");

        // The process's implementations by what they are made of, as what adds an APK to all of them goes through them.
        final Class<?> manager = Class.forName("android.app.ResourcesManager");
        final Map<?, ?> made = (Map<?, ?>) field(manager.getMethod("getInstance").invoke(null), manager, "mResourceImpls");
        boolean there = false;
        for (Map.Entry<?, ?> e : made.entrySet()) {
            final Object impl = ((java.lang.ref.WeakReference<?>) e.getValue()).get();
            there |= c.getPackageCodePath().equals(field(e.getKey(), e.getKey().getClass(), "mResDir")) && impl == Resources.class.getMethod("getImpl").invoke(app);
        }
        if (!there) wrong.append("the app's implementation is not among ").append(made.size()).append("; ");

        // Another AssetManager in the place of the one there was, as Tinker mends resources.
        final Resources mended = new Resources(apps, app.getDisplayMetrics(), app.getConfiguration());
        final Object impl = Resources.class.getMethod("getImpl").invoke(mended);
        final Field assets = impl.getClass().getDeclaredField("mAssets");
        assets.setAccessible(true);
        assets.set(impl, own);
        mended.updateConfiguration(mended.getConfiguration(), mended.getDisplayMetrics());
        if (mended.getAssets() != own || mended.getColor(accent) != 0xff112233) wrong.append("the mended resources; ");
        return wrong.toString();
    }
}
