package android.content;

import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcel;
import java.util.ArrayList;
import java.util.Objects;

/**
 * The clipboard, with Android 14's manager of it. On Android the clip lies in a service of the system, one for everybody. Here it lies in two
 * places: the whole of what this app put there last, with its styles, HTML, links and intents, in this class, for every context of the app; and its
 * text on Windows' clipboard, where other programs find it, the other Android apps among them. As long as Windows' clipboard has that text, the
 * whole clip is what is there; once another program has put a text of its own there, that is; and once it was emptied, nothing is.
 *
 * As on Android a clip comes out as it comes out of a parcel: a copy each time, whose styles are those that can be sent; what is done to the clip
 * afterwards by the one who put it there, or by one who was given it, changes nothing here. A clip that is a link to a picture or a file is put there
 * without anybody opening it (the app may be the one that serves it), and Windows' clipboard is empty then: it has no text. The listeners are told
 * on the main thread, later, of the app's own changes: of another program's Android tells only the app in front, and by the time this one is in front
 * again it has happened. What tells those is the clip's time (ClipDescription.getTimestamp: Chromium asks for it whenever its window is given the
 * focus, and pastes what it read before when it is no later): another program's text is as old as this class has first seen it, and of an unknown
 * age, 0, when it was there before the app first looked.
 */
public class ClipboardManager extends android.text.ClipboardManager {
    public static final String DEVICE_CONFIG_SHOW_ACCESS_NOTIFICATIONS = "show_access_notifications";
    public static final boolean DEVICE_CONFIG_DEFAULT_SHOW_ACCESS_NOTIFICATIONS = true;
    public static final String DEVICE_CONFIG_ALLOW_VIRTUALDEVICE_SILOS = "allow_virtualdevice_silos";
    public static final boolean DEVICE_CONFIG_DEFAULT_ALLOW_VIRTUALDEVICE_SILOS = true;

    public interface OnPrimaryClipChangedListener { void onPrimaryClipChanged(); }

    private static final Object sLock = new Object();
    /* What the app put there last (null: nothing, or it was taken away again), the text Windows was given of it, and in whose name. */
    private static ClipData sClip;
    private static String sGiven = "", sSource;
    /* Another program's text found there, and since when it has been known (0: it was there before the app first looked). */
    private static String sOther;
    private static long sOtherSince;
    private static boolean sLooked;
    /* The managers with somebody to tell. */
    private static final ArrayList<ClipboardManager> sHeard = new ArrayList<>();

    private final Context mContext;
    private final Handler mHandler;
    private final ArrayList<OnPrimaryClipChangedListener> mPrimaryClipChangedListeners = new ArrayList<>();

    public ClipboardManager(Context context, Handler handler) {
        mContext = context;
        mHandler = handler != null ? handler : new Handler(Looper.getMainLooper());
    }

    public void setPrimaryClip(ClipData clip) {
        Objects.requireNonNull(clip);
        clip.prepareToLeaveProcess(true);
        put(clip, mContext == null ? null : mContext.getOpPackageName());
    }

    public void setPrimaryClipAsPackage(ClipData clip, String sourcePackage) {
        Objects.requireNonNull(clip);
        Objects.requireNonNull(sourcePackage);
        clip.prepareToLeaveProcess(true);
        put(clip, sourcePackage);
    }

    public void clearPrimaryClip() { put(null, null); }

    private static void put(ClipData clip, String source) {
        final ClipData kept = clip == null ? null : sent(clip);
        final String text = kept == null ? "" : text(kept);
        if (kept != null && kept.getDescription() != null) kept.getDescription().setTimestamp(System.currentTimeMillis());
        synchronized (sLock) {
            sClip = kept;
            sGiven = text;
            sSource = source;
            sOther = null;
            sLooked = true;
            megler.Native.setClipboard(text);
        }
        final ClipboardManager[] all;
        synchronized (sHeard) { all = sHeard.toArray(new ClipboardManager[0]); }
        for (ClipboardManager m : all) m.mHandler.post(m::reportPrimaryClipChanged);
    }

    public ClipData getPrimaryClip() {
        final String now = megler.Native.getClipboard();
        final ClipData mine;
        synchronized (sLock) {
            final boolean first = !sLooked;
            sLooked = true;
            if (now == null || now.isEmpty()) {
                sOther = null;
                if (!sGiven.isEmpty()) return null;
            } else if (sClip == null || !same(now, sGiven)) {
                if (!now.equals(sOther)) {
                    sOther = now;
                    sOtherSince = first ? 0 : System.currentTimeMillis();
                }
                final ClipData other = ClipData.newPlainText("", now);
                other.getDescription().setTimestamp(sOtherSince);
                return other;
            }
            mine = sClip;
        }
        return mine == null ? null : sent(mine);
    }

    public ClipDescription getPrimaryClipDescription() {
        final ClipData clip = getPrimaryClip();
        return clip == null ? null : clip.getDescription();
    }

    public boolean hasPrimaryClip() { return getPrimaryClip() != null; }

    public void addPrimaryClipChangedListener(OnPrimaryClipChangedListener what) {
        synchronized (mPrimaryClipChangedListeners) {
            if (mPrimaryClipChangedListeners.isEmpty()) synchronized (sHeard) { sHeard.add(this); }
            mPrimaryClipChangedListeners.add(what);
        }
    }

    public void removePrimaryClipChangedListener(OnPrimaryClipChangedListener what) {
        synchronized (mPrimaryClipChangedListeners) {
            mPrimaryClipChangedListeners.remove(what);
            if (mPrimaryClipChangedListeners.isEmpty()) synchronized (sHeard) { sHeard.remove(this); }
        }
    }

    void reportPrimaryClipChanged() {
        final OnPrimaryClipChangedListener[] all;
        synchronized (mPrimaryClipChangedListeners) { all = mPrimaryClipChangedListeners.toArray(new OnPrimaryClipChangedListener[0]); }
        for (OnPrimaryClipChangedListener l : all) l.onPrimaryClipChanged();
    }

    @Override @Deprecated public CharSequence getText() {
        final ClipData clip = getPrimaryClip();
        return clip != null && clip.getItemCount() > 0 ? clip.getItemAt(0).coerceToText(mContext) : null;
    }
    @Override @Deprecated public void setText(CharSequence text) { setPrimaryClip(ClipData.newPlainText(null, text)); }
    /* (Of the first thing in the clip, and only if it is a text, as Android's service answers: a link is none.) */
    @Override @Deprecated public boolean hasText() {
        final ClipData clip = getPrimaryClip();
        final CharSequence text = clip == null || clip.getItemCount() == 0 ? null : clip.getItemAt(0).getText();
        return text != null && text.length() > 0;
    }

    public String getPrimaryClipSource() { synchronized (sLock) { return sSource; } }
    public boolean areClipboardAccessNotificationsEnabled() { return false; }
    public void setClipboardAccessNotificationsEnabled(boolean enable) {}

    private static ClipData sent(ClipData clip) {
        final Parcel p = Parcel.obtain();
        try {
            clip.writeToParcel(p, 0);
            p.setDataPosition(0);
            return ClipData.CREATOR.createFromParcel(p);
        } finally { p.recycle(); }
    }

    /* What other programs may paste of a clip: a line for each thing in it, as a text field pastes it (ClipData.Item.coerceToText), but nothing is opened. */
    private static String text(ClipData clip) {
        final StringBuilder all = new StringBuilder();
        for (int i = 0; i < clip.getItemCount(); i++) {
            final ClipData.Item item = clip.getItemAt(i);
            final Uri uri = item.getUri();
            final String scheme = uri == null ? null : uri.getScheme();
            final String text = item.getText() != null ? item.getText().toString()
                    : uri != null ? (ContentResolver.SCHEME_CONTENT.equals(scheme) || ContentResolver.SCHEME_FILE.equals(scheme)
                            || ContentResolver.SCHEME_ANDROID_RESOURCE.equals(scheme) ? "" : uri.toString())
                    : item.getIntent() != null ? item.getIntent().toUri(Intent.URI_INTENT_SCHEME) : "";
            if (text.isEmpty()) continue;
            if (all.length() > 0) all.append('\n');
            all.append(text);
        }
        return all.toString();
    }

    /* Windows' programs end a line with two characters, and some make it so of a text that had one. */
    private static boolean same(String a, String b) {
        return a.equals(b) || a.indexOf('\r') >= 0 && a.replace("\r\n", "\n").equals(b.replace("\r\n", "\n"));
    }
}
