package android.view;
import android.graphics.Insets;
import android.graphics.Path;
import android.graphics.Rect;
import java.util.ArrayList;
import java.util.List;
/**
 * The part of a screen that shows nothing, as Android's: how far its safe area lies from each edge, and the cutouts
 * themselves, one an edge at most. A window here has one only where the shell says so (megler.ViewRoot.cutout); an app may
 * make its own (AndroidX's DisplayCutoutCompat does), and nothing of one is null but its path.
 */
public final class DisplayCutout {
    private final Rect mSafe;
    private final Rect[] mBounds = new Rect[BOUNDS_POSITION_LENGTH];
    private final Insets mWaterfall;
    private final Path mPath;
    public DisplayCutout(Rect safeInsets, List<Rect> boundingRects) { this(safeInsets, extractBoundsFromList(safeInsets, boundingRects), Insets.NONE, null); }
    public DisplayCutout(Insets safe, Rect l, Rect t, Rect r, Rect b) { this(safe.toRect(), new Rect[] { l, t, r, b }, Insets.NONE, null); }
    public DisplayCutout(Insets safe, Rect l, Rect t, Rect r, Rect b, Insets waterfall) { this(safe.toRect(), new Rect[] { l, t, r, b }, waterfall, null); }
    private DisplayCutout(Rect safe, Rect[] bounds, Insets waterfall, Path path) {
        mSafe = copy(safe);
        for (int i = 0; i < bounds.length; i++) mBounds[i] = copy(bounds[i]);
        mWaterfall = waterfall == null ? Insets.NONE : waterfall;
        mPath = path;
    }
    private static Rect copy(Rect r) { return r == null ? new Rect() : new Rect(r); }
    public int getSafeInsetTop() { return mSafe.top; } public int getSafeInsetBottom() { return mSafe.bottom; }
    public int getSafeInsetLeft() { return mSafe.left; } public int getSafeInsetRight() { return mSafe.right; }
    public Rect getSafeInsets() { return new Rect(mSafe); }
    public Insets getWaterfallInsets() { return mWaterfall; }
    public List<Rect> getBoundingRects() {
        List<Rect> rects = new ArrayList<>();
        for (Rect r : mBounds) if (!r.isEmpty()) rects.add(new Rect(r));
        return rects;
    }
    public Rect[] getBoundingRectsAll() { return new Rect[] { getBoundingRectLeft(), getBoundingRectTop(), getBoundingRectRight(), getBoundingRectBottom() }; }
    public Rect getBoundingRectLeft() { return new Rect(mBounds[BOUNDS_POSITION_LEFT]); }
    public Rect getBoundingRectTop() { return new Rect(mBounds[BOUNDS_POSITION_TOP]); }
    public Rect getBoundingRectRight() { return new Rect(mBounds[BOUNDS_POSITION_RIGHT]); }
    public Rect getBoundingRectBottom() { return new Rect(mBounds[BOUNDS_POSITION_BOTTOM]); }
    public Path getCutoutPath() { return mPath; }
    public boolean isEmpty() { return mSafe.left == 0 && mSafe.top == 0 && mSafe.right == 0 && mSafe.bottom == 0; }
    public boolean isBoundsEmpty() { for (Rect r : mBounds) if (!r.isEmpty()) return false; return true; }
    /** The cutouts by their edges: with an inset at the top or the bottom they are one of those, else of the sides. */
    public static Rect[] extractBoundsFromList(Rect safe, List<Rect> rects) {
        Rect[] bounds = new Rect[BOUNDS_POSITION_LENGTH];
        for (int i = 0; i < bounds.length; i++) bounds[i] = new Rect();
        if (safe == null || rects == null) return bounds;
        boolean upright = safe.top > 0 || safe.bottom > 0;
        for (Rect r : rects) bounds[upright ? r.top == 0 ? BOUNDS_POSITION_TOP : BOUNDS_POSITION_BOTTOM : r.left == 0 ? BOUNDS_POSITION_LEFT : BOUNDS_POSITION_RIGHT] = r;
        return bounds;
    }
    /** As a view that lies this far inside the window has it: the insets that much smaller, none below nothing, the cutouts moved. */
    public DisplayCutout inset(int left, int top, int right, int bottom) {
        if (left == 0 && top == 0 && right == 0 && bottom == 0 || isBoundsEmpty() && mWaterfall.equals(Insets.NONE)) return this;
        Rect safe = less(mSafe, left, top, right, bottom);
        if (left == 0 && top == 0 && safe.equals(mSafe)) return this;
        Rect[] bounds = getBoundingRectsAll();
        for (Rect r : bounds) if (!r.isEmpty()) r.offset(-left, -top);
        return new DisplayCutout(safe, bounds, Insets.of(less(mWaterfall.toRect(), left, top, right, bottom)), mPath);
    }
    private static Rect less(Rect r, int left, int top, int right, int bottom) {
        return new Rect(left > 0 || r.left > 0 ? Math.max(0, r.left - left) : r.left, top > 0 || r.top > 0 ? Math.max(0, r.top - top) : r.top,
                        right > 0 || r.right > 0 ? Math.max(0, r.right - right) : r.right, bottom > 0 || r.bottom > 0 ? Math.max(0, r.bottom - bottom) : r.bottom);
    }
    public DisplayCutout replaceSafeInsets(Rect safe) { return new DisplayCutout(safe, mBounds, mWaterfall, mPath); }
    public static DisplayCutout fromBounds(Rect[] bounds) { return new DisplayCutout(new Rect(), bounds, Insets.NONE, null); }
    public static DisplayCutout fromBoundingRect(int left, int top, int right, int bottom, int position) {
        Rect[] bounds = new Rect[BOUNDS_POSITION_LENGTH];
        bounds[position] = new Rect(left, top, right, bottom);
        return fromBounds(bounds);
    }
    @Override public boolean equals(Object o) {
        if (o == this) return true;
        if (!(o instanceof DisplayCutout)) return false;
        DisplayCutout c = (DisplayCutout) o;
        return mSafe.equals(c.mSafe) && java.util.Arrays.equals(mBounds, c.mBounds) && mWaterfall.equals(c.mWaterfall) && mPath == c.mPath;
    }
    @Override public int hashCode() { return (mSafe.hashCode() * 48271 + java.util.Arrays.hashCode(mBounds)) * 48271 + mWaterfall.hashCode(); }
    @Override public String toString() {
        return "DisplayCutout{insets=" + mSafe + " waterfall=" + mWaterfall + " boundingRect={Bounds=" + java.util.Arrays.toString(mBounds) + "}}";
    }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    public static final int BOUNDS_POSITION_BOTTOM = 3;
    public static final int BOUNDS_POSITION_LEFT = 0;
    public static final int BOUNDS_POSITION_LENGTH = 4;
    public static final int BOUNDS_POSITION_RIGHT = 2;
    public static final int BOUNDS_POSITION_TOP = 1;
    public static final java.lang.String EMULATION_OVERLAY_CATEGORY = "com.android.internal.display_cutout_emulation";
    public static android.view.DisplayCutout NO_CUTOUT = new android.view.DisplayCutout(new android.graphics.Rect(), null);
    public static android.graphics.Rect computeSafeInsets(int p0, int p1, android.view.DisplayCutout p2) { return null; }
    public static android.view.DisplayCutout constructDisplayCutout(android.graphics.Rect[] p0, android.graphics.Insets p1, android.view.DisplayCutout.CutoutPathParserInfo p2) { return null; }
    public static android.view.DisplayCutout fromResourcesRectApproximation(android.content.res.Resources p0, java.lang.String p1, int p2, int p3, int p4, int p5) { return null; }
    public static android.view.DisplayCutout fromSpec(java.lang.String p0, int p1, int p2, float p3, android.graphics.Insets p4, int[] p5) { return null; }
    public static boolean getFillBuiltInDisplayCutout(android.content.res.Resources p0, java.lang.String p1) { return false; }
    public static boolean getMaskBuiltInDisplayCutout(android.content.res.Resources p0, java.lang.String p1) { return false; }
    public void dumpDebug(android.util.proto.ProtoOutputStream p0, long p1) {}
    public android.view.DisplayCutout.CutoutPathParserInfo getCutoutPathParserInfo() { return null; }
    public android.view.DisplayCutout getRotated(int p0, int p1, int p2, int p3) { return this; }
    // ---- end of generated members
    public static final class Builder {
        private Insets mSafe = Insets.NONE, mWaterfall = Insets.NONE;
        private final Rect[] mBounds = new Rect[BOUNDS_POSITION_LENGTH];
        private Path mPath;
        public Builder() {}
        public DisplayCutout build() { return new DisplayCutout(mSafe.toRect(), mBounds, mWaterfall, mPath); }
        public Builder setSafeInsets(Insets safe) { mSafe = safe; return this; }
        public Builder setWaterfallInsets(Insets waterfall) { mWaterfall = waterfall; return this; }
        public Builder setBoundingRectLeft(Rect r) { mBounds[BOUNDS_POSITION_LEFT] = r; return this; }
        public Builder setBoundingRectTop(Rect r) { mBounds[BOUNDS_POSITION_TOP] = r; return this; }
        public Builder setBoundingRectRight(Rect r) { mBounds[BOUNDS_POSITION_RIGHT] = r; return this; }
        public Builder setBoundingRectBottom(Rect r) { mBounds[BOUNDS_POSITION_BOTTOM] = r; return this; }
        public Builder setCutoutPath(Path path) { mPath = path; return this; }
    }
    /** One in a parcel: 0 for none, else its insets and its cutouts (Android's also has what its path was read from). */
    public static final class ParcelableWrapper implements android.os.Parcelable {
        private DisplayCutout mInner;
        public ParcelableWrapper() { this(NO_CUTOUT); }
        public ParcelableWrapper(DisplayCutout cutout) { mInner = cutout; }
        public DisplayCutout get() { return mInner; }
        public void set(ParcelableWrapper wrapper) { mInner = wrapper.get(); }
        public void set(DisplayCutout cutout) { mInner = cutout; }
        public void scale(float by) {
            Rect safe = scaled(mInner.mSafe, by);
            Rect[] bounds = new Rect[BOUNDS_POSITION_LENGTH];
            for (int i = 0; i < bounds.length; i++) bounds[i] = scaled(mInner.mBounds[i], by);
            mInner = new DisplayCutout(safe, bounds, Insets.of(scaled(mInner.mWaterfall.toRect(), by)), null);
        }
        private static Rect scaled(Rect r, float by) { return new Rect((int) (r.left * by + 0.5f), (int) (r.top * by + 0.5f), (int) (r.right * by + 0.5f), (int) (r.bottom * by + 0.5f)); }
        public int describeContents() { return 0; }
        public void writeToParcel(android.os.Parcel out, int flags) { writeCutoutToParcel(mInner, out, flags); }
        public void readFromParcel(android.os.Parcel in) { mInner = readCutoutFromParcel(in); }
        public static void writeCutoutToParcel(DisplayCutout cutout, android.os.Parcel out, int flags) {
            out.writeInt(cutout == null ? -1 : 1);
            if (cutout == null) return;
            cutout.mSafe.writeToParcel(out, flags);
            for (Rect r : cutout.mBounds) r.writeToParcel(out, flags);
            cutout.mWaterfall.writeToParcel(out, flags);
        }
        public static DisplayCutout readCutoutFromParcel(android.os.Parcel in) {
            if (in.readInt() != 1) return null;
            Rect safe = Rect.CREATOR.createFromParcel(in);
            Rect[] bounds = new Rect[BOUNDS_POSITION_LENGTH];
            for (int i = 0; i < bounds.length; i++) bounds[i] = Rect.CREATOR.createFromParcel(in);
            return new DisplayCutout(safe, bounds, Insets.CREATOR.createFromParcel(in), null);
        }
        public static final android.os.Parcelable.Creator<ParcelableWrapper> CREATOR = new android.os.Parcelable.Creator<ParcelableWrapper>() {
            public ParcelableWrapper createFromParcel(android.os.Parcel in) { return new ParcelableWrapper(readCutoutFromParcel(in)); }
            public ParcelableWrapper[] newArray(int n) { return new ParcelableWrapper[n]; }
        };
        @Override public int hashCode() { return mInner == null ? 0 : mInner.hashCode(); }
        @Override public boolean equals(Object o) { return o instanceof ParcelableWrapper && java.util.Objects.equals(mInner, ((ParcelableWrapper) o).mInner); }
        @Override public String toString() { return String.valueOf(mInner); }
    }
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public static class CutoutPathParserInfo {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public CutoutPathParserInfo(int p0, int p1, int p2, int p3, float p4, java.lang.String p5, int p6, float p7, float p8) {}
        public CutoutPathParserInfo(android.view.DisplayCutout.CutoutPathParserInfo p0) {}
        public java.lang.String getCutoutSpec() { return (java.lang.String) meglerProps.get("CutoutSpec"); }
        public float getDensity() { return (meglerProps.get("Density") instanceof Float ? (Float) meglerProps.get("Density") : 0f); }
        public int getDisplayHeight() { return (meglerProps.get("DisplayHeight") instanceof Integer ? (Integer) meglerProps.get("DisplayHeight") : 0); }
        public int getDisplayWidth() { return (meglerProps.get("DisplayWidth") instanceof Integer ? (Integer) meglerProps.get("DisplayWidth") : 0); }
        public int getPhysicalDisplayHeight() { return (meglerProps.get("PhysicalDisplayHeight") instanceof Integer ? (Integer) meglerProps.get("PhysicalDisplayHeight") : 0); }
        public int getPhysicalDisplayWidth() { return (meglerProps.get("PhysicalDisplayWidth") instanceof Integer ? (Integer) meglerProps.get("PhysicalDisplayWidth") : 0); }
        public float getPhysicalPixelDisplaySizeRatio() { return (meglerProps.get("PhysicalPixelDisplaySizeRatio") instanceof Float ? (Float) meglerProps.get("PhysicalPixelDisplaySizeRatio") : 0f); }
        public int getRotation() { return (meglerProps.get("Rotation") instanceof Integer ? (Integer) meglerProps.get("Rotation") : 0); }
        public float getScale() { return (meglerProps.get("Scale") instanceof Float ? (Float) meglerProps.get("Scale") : 0f); }
        CutoutPathParserInfo() { this((android.view.DisplayCutout.CutoutPathParserInfo) null); }
    }
    // ---- end of generated nested classes
}
