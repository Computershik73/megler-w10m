// Megler: the original's (core/framework/src) with the user's captions in it, as Android's own has them. Whether captions are
// on, their language, their size and their style are the phone's settings (Settings.Secure, accessibility_captioning_*): Android's
// own Settings writes them (Accessibility, Captions), every app reads them, and a listener is told as they change. The original
// answered off, the usual size and white on black, whatever was set, and called no listener: the captions of YouTube, larger here
// than its user wanted, could not be made smaller (megler-bb10's issue 8).
package android.view.accessibility;

import android.content.ContentResolver;
import android.content.Context;
import android.database.ContentObserver;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings.Secure;
import android.text.TextUtils;
import java.util.ArrayList;
import java.util.Locale;

public class CaptioningManager {
    /** The settings a listener is told of: Android's own list. */
    private static final String[] KEYS = {
        Secure.ACCESSIBILITY_CAPTIONING_ENABLED, Secure.ACCESSIBILITY_CAPTIONING_FOREGROUND_COLOR, Secure.ACCESSIBILITY_CAPTIONING_BACKGROUND_COLOR,
        Secure.ACCESSIBILITY_CAPTIONING_WINDOW_COLOR, Secure.ACCESSIBILITY_CAPTIONING_EDGE_TYPE, Secure.ACCESSIBILITY_CAPTIONING_EDGE_COLOR,
        Secure.ACCESSIBILITY_CAPTIONING_TYPEFACE, Secure.ACCESSIBILITY_CAPTIONING_FONT_SCALE, Secure.ACCESSIBILITY_CAPTIONING_LOCALE,
        Secure.ACCESSIBILITY_CAPTIONING_PRESET,
    };
    private final ArrayList<CaptioningChangeListener> mListeners = new ArrayList<>();
    private final ContentResolver mResolver;
    private ContentObserver mObserver;
    private Handler mHandler;
    private boolean mAudioCaptioning, mAudioCaptioningUi;

    public CaptioningManager(Context c) { mResolver = c != null ? c.getContentResolver() : null; }
    CaptioningManager() { this(megler.ContextImpl.app()); }

    public boolean isEnabled() { return Secure.getInt(mResolver, Secure.ACCESSIBILITY_CAPTIONING_ENABLED, 0) == 1; }
    public String getRawLocale() { return Secure.getString(mResolver, Secure.ACCESSIBILITY_CAPTIONING_LOCALE); }
    public Locale getLocale() {
        final String raw = getRawLocale();
        if (TextUtils.isEmpty(raw)) return null;
        final String[] p = raw.split("_");
        switch (p.length) {
            case 3: return new Locale(p[0], p[1], p[2]);
            case 2: return new Locale(p[0], p[1]);
            case 1: return new Locale(p[0]);
            default: return null;
        }
    }
    public float getFontScale() { return Secure.getFloat(mResolver, Secure.ACCESSIBILITY_CAPTIONING_FONT_SCALE, 1f); }
    public int getRawUserStyle() { return Secure.getInt(mResolver, Secure.ACCESSIBILITY_CAPTIONING_PRESET, 0); }
    public CaptionStyle getUserStyle() {
        final int preset = getRawUserStyle();
        if (preset == CaptionStyle.PRESET_CUSTOM) return CaptionStyle.getCustomStyle(mResolver);
        return preset >= 0 && preset < CaptionStyle.PRESETS.length ? CaptionStyle.PRESETS[preset] : CaptionStyle.DEFAULT;
    }

    public void addCaptioningChangeListener(CaptioningChangeListener l) {
        if (l == null) return;
        synchronized (mListeners) {
            if (mListeners.isEmpty()) {
                if (mObserver == null) {
                    mHandler = new Handler(Looper.getMainLooper());
                    mObserver = new ContentObserver(mHandler) {
                        @Override public void onChange(boolean self, Uri uri) { changed(uri); }
                    };
                }
                for (String key : KEYS) mResolver.registerContentObserver(Secure.getUriFor(key), false, mObserver);
            }
            mListeners.add(l);
        }
    }
    public void removeCaptioningChangeListener(CaptioningChangeListener l) {
        synchronized (mListeners) {
            if (mListeners.remove(l) && mListeners.isEmpty()) mResolver.unregisterContentObserver(mObserver);
        }
    }
    private CaptioningChangeListener[] listeners() {
        synchronized (mListeners) { return mListeners.toArray(new CaptioningChangeListener[0]); }
    }
    private void changed(Uri uri) {
        final String name = uri != null ? uri.getLastPathSegment() : null;
        if (Secure.ACCESSIBILITY_CAPTIONING_ENABLED.equals(name)) {
            final boolean on = isEnabled();
            for (CaptioningChangeListener l : listeners()) l.onEnabledChanged(on);
        } else if (Secure.ACCESSIBILITY_CAPTIONING_LOCALE.equals(name)) {
            final Locale locale = getLocale();
            for (CaptioningChangeListener l : listeners()) l.onLocaleChanged(locale);
        } else if (Secure.ACCESSIBILITY_CAPTIONING_FONT_SCALE.equals(name)) {
            final float scale = getFontScale();
            for (CaptioningChangeListener l : listeners()) l.onFontScaleChanged(scale);
        } else {
            // (Several of a style's settings change one after the other: told once, as Android does.)
            mHandler.removeCallbacks(mStyleChanged);
            mHandler.post(mStyleChanged);
        }
    }
    private final Runnable mStyleChanged = new Runnable() {
        @Override public void run() {
            final CaptionStyle style = getUserStyle();
            for (CaptioningChangeListener l : listeners()) l.onUserStyleChanged(style);
        }
    };

    public boolean isCallCaptioningEnabled() { return false; }
    public boolean isSystemAudioCaptioningEnabled() { return mAudioCaptioning; }
    public boolean isSystemAudioCaptioningUiEnabled() { return mAudioCaptioningUi; }
    public void setSystemAudioCaptioningEnabled(boolean v) { mAudioCaptioning = v; }
    public void setSystemAudioCaptioningUiEnabled(boolean v) { mAudioCaptioningUi = v; }

    public static final class CaptionStyle {
        public static final int COLOR_UNSPECIFIED = 0x00FFFFFF;
        private static final int COLOR_NONE_OPAQUE = 0x000000FF;
        public static final int EDGE_TYPE_UNSPECIFIED = -1, EDGE_TYPE_NONE = 0, EDGE_TYPE_OUTLINE = 1, EDGE_TYPE_DROP_SHADOW = 2, EDGE_TYPE_RAISED = 3, EDGE_TYPE_DEPRESSED = 4;
        public static final int PRESET_CUSTOM = -1;
        private static final int WHITE = 0xFFFFFFFF, BLACK = 0xFF000000, YELLOW = 0xFFFFFF00, BLUE = 0xFF0000FF;
        private static final CaptionStyle WHITE_ON_BLACK = new CaptionStyle(WHITE, BLACK, EDGE_TYPE_NONE, BLACK, COLOR_NONE_OPAQUE, null);
        private static final CaptionStyle BLACK_ON_WHITE = new CaptionStyle(BLACK, WHITE, EDGE_TYPE_NONE, BLACK, COLOR_NONE_OPAQUE, null);
        private static final CaptionStyle YELLOW_ON_BLACK = new CaptionStyle(YELLOW, BLACK, EDGE_TYPE_NONE, BLACK, COLOR_NONE_OPAQUE, null);
        private static final CaptionStyle YELLOW_ON_BLUE = new CaptionStyle(YELLOW, BLUE, EDGE_TYPE_NONE, BLACK, COLOR_NONE_OPAQUE, null);
        private static final CaptionStyle UNSPECIFIED = new CaptionStyle(COLOR_UNSPECIFIED, COLOR_UNSPECIFIED, EDGE_TYPE_UNSPECIFIED, COLOR_UNSPECIFIED, COLOR_UNSPECIFIED, null);
        public static final CaptionStyle DEFAULT = WHITE_ON_BLACK;
        public static final CaptionStyle[] PRESETS = { WHITE_ON_BLACK, BLACK_ON_WHITE, YELLOW_ON_BLACK, YELLOW_ON_BLUE, UNSPECIFIED };
        public final int foregroundColor, backgroundColor, edgeType, edgeColor, windowColor;
        public final String mRawTypeface;
        private final boolean mHasForeground, mHasBackground, mHasEdgeType, mHasEdge, mHasWindow;
        private Typeface mTypeface;
        private CaptionStyle(int fg, int bg, int et, int ec, int wc, String tf) {
            mHasForeground = hasColor(fg);
            mHasBackground = hasColor(bg);
            mHasEdgeType = et != EDGE_TYPE_UNSPECIFIED;
            mHasEdge = hasColor(ec);
            mHasWindow = hasColor(wc);
            // (A colour that is not said is a usable one all the same, for an app that does not ask whether it is.)
            foregroundColor = mHasForeground ? fg : WHITE;
            backgroundColor = mHasBackground ? bg : BLACK;
            edgeType = mHasEdgeType ? et : EDGE_TYPE_NONE;
            edgeColor = mHasEdge ? ec : BLACK;
            windowColor = mHasWindow ? wc : COLOR_NONE_OPAQUE;
            mRawTypeface = tf;
        }
        protected CaptionStyle() { this(WHITE, BLACK, EDGE_TYPE_NONE, BLACK, COLOR_NONE_OPAQUE, null); }
        public static CaptionStyle getCustomStyle(ContentResolver cr) {
            final CaptionStyle d = WHITE_ON_BLACK;
            final String face = Secure.getString(cr, Secure.ACCESSIBILITY_CAPTIONING_TYPEFACE);
            return new CaptionStyle(Secure.getInt(cr, Secure.ACCESSIBILITY_CAPTIONING_FOREGROUND_COLOR, d.foregroundColor),
                Secure.getInt(cr, Secure.ACCESSIBILITY_CAPTIONING_BACKGROUND_COLOR, d.backgroundColor), Secure.getInt(cr, Secure.ACCESSIBILITY_CAPTIONING_EDGE_TYPE, d.edgeType),
                Secure.getInt(cr, Secure.ACCESSIBILITY_CAPTIONING_EDGE_COLOR, d.edgeColor), Secure.getInt(cr, Secure.ACCESSIBILITY_CAPTIONING_WINDOW_COLOR, d.windowColor),
                face != null ? face : d.mRawTypeface);
        }
        public static boolean hasColor(int c) { return (c >>> 24) != 0 || (c & 0xFFFF00) == 0; }
        public CaptionStyle applyStyle(CaptionStyle o) {
            return new CaptionStyle(o.hasForegroundColor() ? o.foregroundColor : foregroundColor, o.hasBackgroundColor() ? o.backgroundColor : backgroundColor,
                o.hasEdgeType() ? o.edgeType : edgeType, o.hasEdgeColor() ? o.edgeColor : edgeColor, o.hasWindowColor() ? o.windowColor : windowColor,
                o.mRawTypeface != null ? o.mRawTypeface : mRawTypeface);
        }
        public Typeface getTypeface() {
            if (mTypeface == null && !TextUtils.isEmpty(mRawTypeface)) mTypeface = Typeface.create(mRawTypeface, Typeface.NORMAL);
            return mTypeface;
        }
        public boolean hasBackgroundColor() { return mHasBackground; }
        public boolean hasEdgeColor() { return mHasEdge; }
        public boolean hasEdgeType() { return mHasEdgeType; }
        public boolean hasForegroundColor() { return mHasForeground; }
        public boolean hasWindowColor() { return mHasWindow; }
    }
    public static abstract class CaptioningChangeListener {
        public CaptioningChangeListener() {}
        public void onEnabledChanged(boolean e) {}
        public void onFontScaleChanged(float s) {}
        public void onLocaleChanged(Locale l) {}
        public void onSystemAudioCaptioningChanged(boolean e) {}
        public void onSystemAudioCaptioningUiChanged(boolean e) {}
        public void onUserStyleChanged(CaptionStyle s) {}
    }
    public interface SystemAudioCaptioningAccessing {
        boolean isSystemAudioCaptioningUiEnabled(int u);
        void setSystemAudioCaptioningEnabled(boolean e, int u);
        void setSystemAudioCaptioningUiEnabled(boolean e, int u);
    }
}
