package android.content.res;

import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;

/** Resolved attribute values, by index into the attribute array asked for. */
public class TypedArray implements AutoCloseable {
    private final Resources mRes;
    private final Resources.Theme mTheme;
    private final TypedValue[] mValues;
    private int[] mIndices = new int[4];
    private int mIndexCount;
    XmlBlock.Parser mXml;
    private boolean mRecycled;

    TypedArray(Resources r, Resources.Theme t, int n) { mRes = r; mTheme = t; mValues = new TypedValue[n]; }
    void set(int i, TypedValue v) {
        TypedValue c = new TypedValue();
        c.setTo(v);
        c.resourceId = v.resourceId;
        c.changingConfigurations = v.changingConfigurations;
        c.sourceResourceId = v.sourceResourceId;
        if (mValues[i] == null) { if (mIndexCount == mIndices.length) mIndices = java.util.Arrays.copyOf(mIndices, mIndexCount * 2); mIndices[mIndexCount++] = i; }
        mValues[i] = c;
    }
    public int length() { return mValues.length; }
    public int getIndexCount() { return mIndexCount; }
    /**
     * The index of the at-th attribute that has a value. As Android's, whose table has a place for every attribute asked
     * for: past the last that has a value and within those asked for it answers 0 rather than failing (Avito's image view
     * reads one place past its count, and ended at its start on the exception).
     */
    public int getIndex(int at) {
        if (at >= 0 && at < mIndexCount) return mIndices[at];
        if (at >= 0 && at < mValues.length) return 0;
        throw new ArrayIndexOutOfBoundsException("length=" + (mValues.length + 1) + "; index=" + (at + 1));
    }
    public Resources getResources() { return mRes; }
    /** What the styles and resources its values came of differ by, of a configuration (Configuration.NATIVE_CONFIG_*; Resources.obtainStyledAttributes). */
    int meglerFlags;
    public int getChangingConfigurations() { return android.content.pm.ActivityInfo.activityInfoConfigNativeToJava(meglerFlags); }
    public void recycle() { mRecycled = true; }
    public void close() { recycle(); }
    public String getPositionDescription() { return mXml != null ? mXml.getPositionDescription() : "<internal>"; }
    private TypedValue v(int i) { return i >= 0 && i < mValues.length ? mValues[i] : null; }
    public boolean hasValue(int i) { TypedValue t = v(i); return t != null && t.type != TypedValue.TYPE_NULL; }
    public boolean hasValueOrEmpty(int i) { return v(i) != null; }
    public TypedValue peekValue(int i) { TypedValue t = v(i); return t != null && t.type != TypedValue.TYPE_NULL ? t : null; }
    public boolean getValue(int i, TypedValue out) { TypedValue t = v(i); if (t == null) return false; out.setTo(t); out.resourceId = t.resourceId; return true; }
    public int getType(int i) { TypedValue t = v(i); return t == null ? TypedValue.TYPE_NULL : t.type; }
    private static boolean isInt(TypedValue t) { return t.type >= TypedValue.TYPE_FIRST_INT && t.type <= TypedValue.TYPE_LAST_INT; }

    public CharSequence getText(int i) {
        TypedValue t = v(i);
        if (t == null || t.type == TypedValue.TYPE_NULL) return null;
        if (t.type == TypedValue.TYPE_STRING) return t.string;
        /* (A reference to what is no text, a style say: "@" and its number, as Android says.) */
        if (t.type == TypedValue.TYPE_REFERENCE && t.resourceId != 0) { try { return mRes.getText(t.resourceId); } catch (Resources.NotFoundException e) { return t.coerceToString(); } }
        return t.coerceToString();
    }
    public String getString(int i) { CharSequence s = getText(i); return s == null ? null : s.toString(); }
    public String getNonResourceString(int i) { TypedValue t = v(i); return t != null && t.type == TypedValue.TYPE_STRING && t.resourceId == 0 ? String.valueOf(t.string) : null; }
    public String getNonConfigurationString(int i, int allowed) { return getString(i); }
    public CharSequence[] getTextArray(int i) { TypedValue t = v(i); if (t == null || t.resourceId == 0) return null; try { return mRes.getTextArray(t.resourceId); } catch (Resources.NotFoundException e) { return null; } }
    public boolean getBoolean(int i, boolean def) {
        TypedValue t = v(i);
        if (t == null || t.type == TypedValue.TYPE_NULL) return def;
        if (isInt(t)) return t.data != 0;
        if (t.type == TypedValue.TYPE_REFERENCE && ref(t) != 0) { try { return mRes.getBoolean(ref(t)); } catch (Resources.NotFoundException e) { return def; } }
        if (t.type == TypedValue.TYPE_STRING) return Boolean.parseBoolean(String.valueOf(t.string));
        return def;
    }
    public int getInt(int i, int def) {
        TypedValue t = v(i);
        if (t == null || t.type == TypedValue.TYPE_NULL) return def;
        if (isInt(t)) return t.data;
        if (t.type == TypedValue.TYPE_REFERENCE && ref(t) != 0) { try { return mRes.getInteger(ref(t)); } catch (Resources.NotFoundException e) { return def; } }
        if (t.type == TypedValue.TYPE_FLOAT) return (int) t.getFloat();
        if (t.type == TypedValue.TYPE_STRING) { try { return Integer.decode(String.valueOf(t.string)); } catch (NumberFormatException e) { return def; } }
        return def;
    }
    public int getInteger(int i, int def) { return getInt(i, def); }
    public float getFloat(int i, float def) {
        TypedValue t = v(i);
        if (t == null || t.type == TypedValue.TYPE_NULL) return def;
        if (t.type == TypedValue.TYPE_FLOAT) return t.getFloat();
        if (isInt(t)) return t.data;
        if (t.type == TypedValue.TYPE_DIMENSION) return TypedValue.complexToFloat(t.data);
        if (t.type == TypedValue.TYPE_STRING) { try { return Float.parseFloat(String.valueOf(t.string)); } catch (NumberFormatException e) { return def; } }
        return def;
    }
    /*
     * An attribute the theme did not give is kept as such (TYPE_ATTRIBUTE, Resources.Theme.obtainStyledAttributes): it has an
     * index and a value, as on Android, and the getters answer their default for it, where Android's throw "Failed to resolve
     * attribute". (Before such values were kept, they were not there at all, and an app read the defaults so.)
     */
    public int getColor(int i, int def) {
        TypedValue t = v(i);
        if (t == null || t.type == TypedValue.TYPE_NULL || t.type == TypedValue.TYPE_ATTRIBUTE) return def;
        if (isInt(t)) return t.data;
        if (t.type == TypedValue.TYPE_STRING) { ColorStateList c = mRes.loadColorStateList(t, t.resourceId, mTheme); return c.getDefaultColor(); }
        if (t.type == TypedValue.TYPE_REFERENCE) { int id = ref(t); if (id == 0) return def; try { return mRes.getColor(id, mTheme); } catch (Resources.NotFoundException e) { return def; } }
        throw new UnsupportedOperationException("Can't convert value at index " + i + " to color: type=0x" + Integer.toHexString(t.type));
    }
    public ColorStateList getColorStateList(int i) {
        TypedValue t = v(i);
        if (t == null || t.type == TypedValue.TYPE_NULL) return null;
        if (isInt(t)) return ColorStateList.valueOf(t.data);
        if (t.type == TypedValue.TYPE_STRING) return mRes.loadColorStateList(t, t.resourceId, mTheme);
        if (t.type == TypedValue.TYPE_REFERENCE && ref(t) != 0) { try { return mRes.getColorStateList(ref(t), mTheme); } catch (Resources.NotFoundException e) { return null; } }
        return null;
    }
    /** The resource an unresolved reference names (its own id, or where it points). */
    private static int ref(TypedValue t) { return t.data != 0 ? t.data : t.resourceId; }
    public float getDimension(int i, float def) {
        TypedValue t = v(i);
        if (t == null || t.type == TypedValue.TYPE_NULL || t.type == TypedValue.TYPE_ATTRIBUTE) return def;
        if (t.type == TypedValue.TYPE_DIMENSION) return TypedValue.complexToDimension(t.data, mRes.getDisplayMetrics());
        if (isInt(t)) return t.data;
        if (t.type == TypedValue.TYPE_REFERENCE && ref(t) != 0) { try { return mRes.getDimension(ref(t)); } catch (Resources.NotFoundException e) { return def; } }
        throw new UnsupportedOperationException("Can't convert value at index " + i + " to dimension: type=0x" + Integer.toHexString(t.type));
    }
    public int getDimensionPixelOffset(int i, int def) {
        TypedValue t = v(i);
        if (t == null || t.type == TypedValue.TYPE_NULL || t.type == TypedValue.TYPE_ATTRIBUTE) return def;
        if (t.type == TypedValue.TYPE_DIMENSION) return TypedValue.complexToDimensionPixelOffset(t.data, mRes.getDisplayMetrics());
        if (isInt(t)) return t.data;
        if (t.type == TypedValue.TYPE_REFERENCE && ref(t) != 0) { try { return mRes.getDimensionPixelOffset(ref(t)); } catch (Resources.NotFoundException e) { return def; } }
        throw new UnsupportedOperationException("Can't convert value at index " + i + " to dimension: type=0x" + Integer.toHexString(t.type));
    }
    public int getDimensionPixelSize(int i, int def) {
        TypedValue t = v(i);
        if (t == null || t.type == TypedValue.TYPE_NULL || t.type == TypedValue.TYPE_ATTRIBUTE) return def;
        if (t.type == TypedValue.TYPE_DIMENSION) return TypedValue.complexToDimensionPixelSize(t.data, mRes.getDisplayMetrics());
        if (isInt(t)) return t.data;
        if (t.type == TypedValue.TYPE_REFERENCE && ref(t) != 0) { try { return mRes.getDimensionPixelSize(ref(t)); } catch (Resources.NotFoundException e) { return def; } }
        throw new UnsupportedOperationException("Can't convert value at index " + i + " to dimension: type=0x" + Integer.toHexString(t.type));
    }
    public int getLayoutDimension(int i, String name) {
        TypedValue t = v(i);
        if (t != null) {
            if (isInt(t)) return t.data;
            if (t.type == TypedValue.TYPE_DIMENSION) return TypedValue.complexToDimensionPixelSize(t.data, mRes.getDisplayMetrics());
        }
        throw new UnsupportedOperationException(getPositionDescription() + ": You must supply a " + name + " attribute.");
    }
    public int getLayoutDimension(int i, int def) {
        TypedValue t = v(i);
        if (t == null || t.type == TypedValue.TYPE_NULL) return def;
        if (isInt(t)) return t.data;
        if (t.type == TypedValue.TYPE_DIMENSION) return TypedValue.complexToDimensionPixelSize(t.data, mRes.getDisplayMetrics());
        return def;
    }
    public float getFraction(int i, int base, int pbase, float def) {
        TypedValue t = v(i);
        if (t == null || t.type != TypedValue.TYPE_FRACTION) return def;
        return TypedValue.complexToFraction(t.data, base, pbase);
    }
    public int getResourceId(int i, int def) {
        TypedValue t = v(i);
        if (t == null) return def;
        if (t.resourceId != 0) return t.resourceId;
        if (t.type == TypedValue.TYPE_REFERENCE && t.data != 0) return t.data;
        return def;
    }
    /** The layout or the style the value was written in. */
    public int getSourceResourceId(int i, int def) { TypedValue t = v(i); return t != null && t.sourceResourceId != 0 ? t.sourceResourceId : def; }
    public int getThemeAttributeId(int i, int def) { TypedValue t = v(i); return t != null && t.type == TypedValue.TYPE_ATTRIBUTE ? t.data : def; }
    public Drawable getDrawable(int i) { return getDrawableForDensity(i, mXml != null ? mXml.meglerDensity : 0); }
    public Drawable getDrawableForDensity(int i, int density) {
        TypedValue t = v(i);
        if (t == null || t.type == TypedValue.TYPE_NULL || t.type == TypedValue.TYPE_ATTRIBUTE) return null;
        if (density > 0 && t.resourceId != 0) {
            TypedValue r = new TypedValue();
            mRes.getValueForDensity(t.resourceId, density, r, true);
            return mRes.loadDrawable(r, t.resourceId, density, mTheme);
        }
        if (t.type == TypedValue.TYPE_REFERENCE && t.resourceId != 0) {
            TypedValue r = new TypedValue();
            if (mRes.meglerValue(t.resourceId, r, true) && r.type != TypedValue.TYPE_NULL) return mRes.loadDrawable(r, t.resourceId, mTheme);
            return null;
        }
        return mRes.loadDrawable(t, t.resourceId, mTheme);
    }
    public Typeface getFont(int i) {
        TypedValue t = v(i);
        if (t == null || t.type == TypedValue.TYPE_NULL) return null;
        if (t.resourceId != 0) { try { return mRes.getFont(t.resourceId); } catch (Exception e) { return null; } }
        /* (A family's name is no font of the app's: null, as Android says, and the one who asked makes a typeface of the name. A text view whose own android:typeface
           stands against its appearance's family took the family.) */
        return null;
    }
    @Override public String toString() { return "TypedArray" + java.util.Arrays.toString(mValues); }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    public int[] extractThemeAttrs() { return null; }
    public int[] extractThemeAttrs(int[] p0) { return null; }
    // ---- end of generated members
}
