package android.app;

import android.graphics.drawable.Icon;
import android.os.Bundle;

/**
 * A notification: what its builder was given, kept as Android's keeps it, and read back the same way. Nothing shows it here
 * (NotificationManager logs its text), but apps read their own: Instagram's notification manager asks each one its channel as
 * it posts it, and with a null there ("INVOKE_RETURN must not be null", report 332) its work on every message that came
 * broke off. Where Android's throws for what an app left out, this does not: an app that got by here still does.
 */
public class Notification implements android.os.Parcelable {
    public static final int DEFAULT_ALL = -1, DEFAULT_SOUND = 1, DEFAULT_VIBRATE = 2, DEFAULT_LIGHTS = 4, FLAG_SHOW_LIGHTS = 1, FLAG_ONGOING_EVENT = 2, FLAG_INSISTENT = 4,
        FLAG_ONLY_ALERT_ONCE = 8, FLAG_AUTO_CANCEL = 16, FLAG_NO_CLEAR = 32, FLAG_FOREGROUND_SERVICE = 64, FLAG_HIGH_PRIORITY = 128, FLAG_LOCAL_ONLY = 256, FLAG_GROUP_SUMMARY = 512,
        PRIORITY_DEFAULT = 0, PRIORITY_LOW = -1, PRIORITY_MIN = -2, PRIORITY_HIGH = 1, PRIORITY_MAX = 2, VISIBILITY_PUBLIC = 1, VISIBILITY_PRIVATE = 0, VISIBILITY_SECRET = -1,
        BADGE_ICON_NONE = 0, BADGE_ICON_SMALL = 1, BADGE_ICON_LARGE = 2, GROUP_ALERT_ALL = 0, GROUP_ALERT_SUMMARY = 1, GROUP_ALERT_CHILDREN = 2,
        FOREGROUND_SERVICE_DEFAULT = 0, FOREGROUND_SERVICE_IMMEDIATE = 1, FOREGROUND_SERVICE_DEFERRED = 2, COLOR_DEFAULT = 0, STREAM_DEFAULT = -1;
    public static final String CATEGORY_CALL = "call", CATEGORY_MESSAGE = "msg", CATEGORY_EMAIL = "email", CATEGORY_EVENT = "event", CATEGORY_PROMO = "promo", CATEGORY_ALARM = "alarm",
        CATEGORY_PROGRESS = "progress", CATEGORY_SOCIAL = "social", CATEGORY_ERROR = "err", CATEGORY_TRANSPORT = "transport", CATEGORY_SYSTEM = "sys", CATEGORY_SERVICE = "service",
        CATEGORY_RECOMMENDATION = "recommendation", CATEGORY_STATUS = "status", CATEGORY_REMINDER = "reminder", CATEGORY_NAVIGATION = "navigation",
        EXTRA_TITLE = "android.title", EXTRA_TEXT = "android.text", EXTRA_SUB_TEXT = "android.subText", EXTRA_BIG_TEXT = "android.bigText", EXTRA_PROGRESS = "android.progress",
        EXTRA_PROGRESS_MAX = "android.progressMax", EXTRA_NOTIFICATION_ID = "android.intent.extra.NOTIFICATION_ID", EXTRA_CHANNEL_ID = "android.intent.extra.CHANNEL_ID",
        INTENT_CATEGORY_NOTIFICATION_PREFERENCES = "android.intent.category.NOTIFICATION_PREFERENCES";
    public int icon, iconLevel, number, flags, defaults, priority, visibility, color, audioStreamType = STREAM_DEFAULT, ledARGB, ledOnMS, ledOffMS;
    public long when;
    public CharSequence tickerText;
    public PendingIntent contentIntent, deleteIntent, fullScreenIntent;
    public Bundle extras = new Bundle();
    public String category;
    public Action[] actions;
    public android.net.Uri sound;
    public long[] vibrate;
    public android.media.AudioAttributes audioAttributes = AUDIO_ATTRIBUTES_DEFAULT;
    public android.graphics.Bitmap largeIcon;
    public android.widget.RemoteViews contentView, bigContentView, headsUpContentView;
    public Notification publicVersion;
    private String mChannelId, mGroupKey, mSortKey, mShortcutId;
    private Icon mSmallIcon, mLargeIcon;
    private CharSequence mSettingsText;
    private long mTimeout;
    private android.content.LocusId mLocusId;
    private BubbleMetadata mBubbleMetadata;
    private int mBadgeIcon, mGroupAlertBehavior, mFgsDeferBehavior;
    private boolean mAllowSystemGeneratedContextualActions = true;
    public Notification() { when = creationTime = System.currentTimeMillis(); }
    public Notification(int icon, CharSequence ticker, long when) { this(); this.icon = icon; tickerText = ticker; this.when = when; }
    public Notification(android.content.Context c, int icon, CharSequence ticker, long when, CharSequence title, CharSequence text, android.content.Intent intent) {
        this();
        new Builder(c).setWhen(when).setSmallIcon(icon).setTicker(ticker).setContentTitle(title).setContentText(text)
            .setContentIntent(PendingIntent.getActivity(c, 0, intent, PendingIntent.FLAG_MUTABLE)).buildInto(this);
    }
    /** What an app of before Android 6 sets on a notification it made itself: what it has already stays. */
    @Deprecated public void setLatestEventInfo(android.content.Context context, CharSequence contentTitle, CharSequence contentText, PendingIntent contentIntent) {
        Builder b = new Builder(context, this);
        if (contentTitle != null) b.setContentTitle(contentTitle);
        if (contentText != null) b.setContentText(contentText);
        b.setContentIntent(contentIntent).build();
    }
    public String meglerText() { if (extras == null) return tickerText != null ? tickerText.toString() : ""; CharSequence t = extras.getCharSequence(EXTRA_TITLE), x = extras.getCharSequence(EXTRA_TEXT); return (t != null ? t : "") + (x != null ? ": " + x : ""); }
    public String getChannelId() { return mChannelId; }
    public String getGroup() { return mGroupKey; }
    public String getSortKey() { return mSortKey; }
    public Icon getSmallIcon() { return mSmallIcon; }
    public void setSmallIcon(Icon i) { mSmallIcon = i; }
    public Icon getLargeIcon() { return mLargeIcon; }
    public CharSequence getSettingsText() { return mSettingsText; }
    public long getTimeoutAfter() { return mTimeout; }
    public long getTimeout() { return mTimeout; }
    public int getBadgeIconType() { return mBadgeIcon; }
    public String getShortcutId() { return mShortcutId; }
    public int getGroupAlertBehavior() { return mGroupAlertBehavior; }
    public boolean getAllowSystemGeneratedContextualActions() { return mAllowSystemGeneratedContextualActions; }
    public BubbleMetadata getBubbleMetadata() { return mBubbleMetadata; }
    public void setBubbleMetadata(BubbleMetadata d) { mBubbleMetadata = d; }
    public android.content.LocusId getLocusId() { return mLocusId; }
    public long getWhen() { return when; }
    private boolean flag(int f) { return (flags & f) != 0; }
    private boolean extra(String key) { return extras != null && extras.getBoolean(key); }
    public boolean isGroupSummary() { return mGroupKey != null && flag(FLAG_GROUP_SUMMARY); }
    public boolean isGroupChild() { return mGroupKey != null && !flag(FLAG_GROUP_SUMMARY); }
    /** Whether its sound is the group's: a summary's where the messages of the group alert, a message's where the summary does. */
    public boolean suppressAlertingDueToGrouping() {
        return isGroupSummary() && mGroupAlertBehavior == GROUP_ALERT_CHILDREN || isGroupChild() && mGroupAlertBehavior == GROUP_ALERT_SUMMARY;
    }
    public boolean isForegroundService() { return flag(FLAG_FOREGROUND_SERVICE); }
    public boolean isUserInitiatedJob() { return flag(FLAG_USER_INITIATED_JOB); }
    public boolean isFgsOrUij() { return isForegroundService() || isUserInitiatedJob(); }
    public boolean isOngoingEvent() { return flag(FLAG_ONGOING_EVENT); }
    public boolean isBubbleNotification() { return flag(FLAG_BUBBLE); }
    public boolean hasColorizedPermission() { return flag(FLAG_CAN_COLORIZE); }
    public boolean isColorized() { return extra(EXTRA_COLORIZED) && (hasColorizedPermission() || isFgsOrUij()); }
    public boolean showsTime() { return when != 0 && extra(EXTRA_SHOW_WHEN); }
    public boolean showsChronometer() { return when != 0 && extra(EXTRA_SHOW_CHRONOMETER); }
    public boolean containsCustomViews() { return contentView != null || bigContentView != null || headsUpContentView != null; }
    public Boolean isCustomNotification() { return containsCustomViews(); }
    public boolean hasTitle() { return extras != null && (!android.text.TextUtils.isEmpty(extras.getCharSequence(EXTRA_TITLE)) || !android.text.TextUtils.isEmpty(extras.getCharSequence(EXTRA_TITLE_BIG))); }
    /** The platform's style it was built in, null for none and for an app's own. */
    public Class getNotificationStyle() { return extras == null ? null : getNotificationStyleClass(extras.getString(EXTRA_TEMPLATE)); }
    public boolean isStyle(Class p0) { Class k = getNotificationStyle(); return k != null && k.equals(p0); }
    public boolean isMediaNotification() {
        return (isStyle(MediaStyle.class) || isStyle(DecoratedMediaCustomViewStyle.class)) && extras.getParcelable(EXTRA_MEDIA_SESSION, android.media.session.MediaSession.Token.class) != null;
    }
    public boolean hasImage() {
        if (isStyle(MessagingStyle.class))
            for (MessagingStyle.Message m : MessagingStyle.Message.read(extras.getParcelableArray(EXTRA_MESSAGES)))
                if (m.getDataUri() != null && m.getDataMimeType() != null && m.getDataMimeType().startsWith("image/")) return true;
        return mLargeIcon != null || largeIcon != null || extras != null && extras.containsKey(EXTRA_BACKGROUND_IMAGE_URI);
    }
    public boolean isForegroundDisplayForceDeferred() { return mFgsDeferBehavior == FOREGROUND_SERVICE_DEFERRED; }
    /** Whether a foreground service's is shown at once, not ten seconds later: asked for, or by what it is. */
    public boolean shouldShowForegroundImmediately() {
        if (mFgsDeferBehavior != FOREGROUND_SERVICE_DEFAULT) return mFgsDeferBehavior == FOREGROUND_SERVICE_IMMEDIATE;
        return isMediaNotification() || CATEGORY_CALL.equals(category) || CATEGORY_NAVIGATION.equals(category) || actions != null && actions.length > 0;
    }
    public java.util.List getContextualActions() {
        java.util.ArrayList<Action> some = new java.util.ArrayList<>();
        if (actions != null) for (Action a : actions) if (a.isContextual()) some.add(a);
        return some;
    }
    /** The first button that takes an answer, with what it asks for (free text, where that is wanted). */
    public android.util.Pair findRemoteInputActionPair(boolean freeform) {
        if (actions != null) for (Action a : actions) {
            RemoteInput found = null;
            if (a.getRemoteInputs() != null) for (RemoteInput r : a.getRemoteInputs()) if (r.getAllowFreeFormInput() || !freeform) found = r;
            if (found != null) return android.util.Pair.create(found, a);
        }
        return null;
    }
    static Class getNotificationStyleClass0(String name) {
        if (name != null)
            for (Class k : new Class[] { BigTextStyle.class, BigPictureStyle.class, InboxStyle.class, MediaStyle.class, DecoratedCustomViewStyle.class, DecoratedMediaCustomViewStyle.class, MessagingStyle.class, CallStyle.class })
                if (name.equals(k.getName())) return k;
        return null;
    }
    public static Class getNotificationStyleClass(String p0) { return getNotificationStyleClass0(p0); }
    /* As long as Android lets a text of a notification be. */
    private static final int MAX_TEXT = 1024;
    public static CharSequence safeCharSequence(CharSequence t) {
        if (t != null && t.length() > MAX_TEXT) t = t.subSequence(0, MAX_TEXT);
        return t instanceof android.os.Parcelable ? t.toString() : t;
    }
    public static String safeString(String t) { return t != null && t.length() > MAX_TEXT ? t.substring(0, MAX_TEXT) : t; }
    public static String safeCharSequenceToString(CharSequence t) { return t == null ? "" : safeString(t.toString()); }
    private static String names(int bits, String[] of) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < of.length; i++) if ((bits & 1 << i) != 0) { if (b.length() > 0) b.append('|'); b.append(of[i]); bits &= ~(1 << i); }
        if (bits != 0) { if (b.length() > 0) b.append('|'); b.append("0x").append(Integer.toHexString(bits)); }
        return b.length() == 0 ? "0" : b.toString();
    }
    public static String defaultsToString(int d) { return d == DEFAULT_ALL ? "ALL" : names(d, new String[] { "SOUND", "VIBRATE", "LIGHTS" }); }
    public static String flagsToString(int f) {
        return names(f, new String[] { "SHOW_LIGHTS", "ONGOING_EVENT", "INSISTENT", "ONLY_ALERT_ONCE", "AUTO_CANCEL", "NO_CLEAR", "FOREGROUND_SERVICE", "HIGH_PRIORITY", "LOCAL_ONLY", "GROUP_SUMMARY",
            "AUTOGROUP_SUMMARY", "CAN_COLORIZE", "BUBBLE", "NO_DISMISS", "FSI_REQUESTED_BUT_DENIED", "USER_INITIATED_JOB" });
    }
    public static String priorityToString(int p) { return p < PRIORITY_MIN || p > PRIORITY_MAX ? "UNKNOWN(" + p + ")" : new String[] { "MIN", "LOW", "DEFAULT", "HIGH", "MAX" }[p - PRIORITY_MIN]; }
    public static String visibilityToString(int v) { return v == VISIBILITY_PRIVATE ? "PRIVATE" : v == VISIBILITY_PUBLIC ? "PUBLIC" : v == VISIBILITY_SECRET ? "SECRET" : "UNKNOWN(" + v + ")"; }
    @Override public String toString() {
        StringBuilder b = new StringBuilder("Notification(channel=").append(mChannelId).append(" shortcut=").append(mShortcutId).append(" contentView=");
        if (contentView != null) b.append(contentView.getPackage()).append("/0x").append(Integer.toHexString(contentView.getLayoutId())); else b.append("null");
        b.append(" vibrate=").append((defaults & DEFAULT_VIBRATE) != 0 ? "default" : vibrate != null ? java.util.Arrays.toString(vibrate).replace(" ", "") : "null");
        b.append(" sound=").append((defaults & DEFAULT_SOUND) != 0 ? "default" : String.valueOf(sound));
        if (tickerText != null) b.append(" tick");
        b.append(" defaults=").append(defaultsToString(defaults)).append(" flags=").append(flagsToString(flags)).append(String.format(java.util.Locale.ROOT, " color=0x%08x", color));
        if (category != null) b.append(" category=").append(category);
        if (mGroupKey != null) b.append(" groupKey=").append(mGroupKey);
        if (mSortKey != null) b.append(" sortKey=").append(mSortKey);
        if (actions != null) b.append(" actions=").append(actions.length);
        b.append(" vis=").append(visibilityToString(visibility));
        if (publicVersion != null) b.append(" publicVersion=").append(publicVersion);
        if (mLocusId != null) b.append(" locusId=").append(mLocusId);
        return b.append(')').toString();
    }
    public int describeContents() { return 0; }
    public static class Action implements android.os.Parcelable {
        public interface Extender { android.app.Notification.Action.Builder extend(android.app.Notification.Action.Builder b); }
        private static final String EXTRA_DATA_ONLY_INPUTS = "android.extra.DATA_ONLY_INPUTS";
        public int icon; public CharSequence title; public PendingIntent actionIntent;
        private Icon mIcon; private Bundle mExtras; private RemoteInput[] mRemoteInputs;
        private boolean mAllowGeneratedReplies = true, mIsContextual, mAuthenticationRequired; private int mSemanticAction;
        public Action(int icon, CharSequence title, PendingIntent intent) { this(Icon.createWithResource("", icon), title, intent, new Bundle()); }
        private Action(Icon icon, CharSequence title, PendingIntent intent, Bundle extras) {
            mIcon = icon; this.title = title; actionIntent = intent; mExtras = extras;
            if (icon != null && icon.getType() == Icon.TYPE_RESOURCE) this.icon = icon.getResId();
        }
        public Bundle getExtras() { return mExtras; }
        public Icon getIcon() { if (mIcon == null && icon != 0) mIcon = Icon.createWithResource("", icon); return mIcon; }
        /** What it asks for in text; what asks for data alone (a picture) is in getDataOnlyRemoteInputs. */
        public RemoteInput[] getRemoteInputs() { return mRemoteInputs; }
        public RemoteInput[] getDataOnlyRemoteInputs() {
            android.os.Parcelable[] a = mExtras.getParcelableArray(EXTRA_DATA_ONLY_INPUTS);
            return a == null || a instanceof RemoteInput[] ? (RemoteInput[]) a : java.util.Arrays.copyOf(a, a.length, RemoteInput[].class);
        }
        public boolean getAllowGeneratedReplies() { return mAllowGeneratedReplies; }
        public int getSemanticAction() { return mSemanticAction; }
        public boolean isContextual() { return mIsContextual; }
        public boolean isAuthenticationRequired() { return mAuthenticationRequired; }
        public int describeContents() { return 0; }
        @Override public Action clone() {
            Action a = new Action(getIcon(), title, actionIntent, new Bundle(mExtras));
            a.icon = icon; a.mRemoteInputs = mRemoteInputs; a.mAllowGeneratedReplies = mAllowGeneratedReplies; a.mSemanticAction = mSemanticAction;
            a.mIsContextual = mIsContextual; a.mAuthenticationRequired = mAuthenticationRequired;
            return a;
        }
        public static final class Builder {
            private final Icon mIcon; private final CharSequence mTitle; private final PendingIntent mIntent; private final Bundle mExtras;
            private final java.util.ArrayList<RemoteInput> mRemoteInputs = new java.util.ArrayList<>();
            private boolean mAllowGeneratedReplies = true, mIsContextual, mAuthenticationRequired; private int mSemanticAction;
            public Builder(int icon, CharSequence title, PendingIntent intent) { this(Icon.createWithResource("", icon), title, intent); }
            public Builder(Icon icon, CharSequence title, PendingIntent intent) { this(icon, title, intent, new Bundle()); }
            public Builder(Action a) {
                this(a.getIcon(), a.title, a.actionIntent, new Bundle(a.mExtras));
                if (a.mRemoteInputs != null) java.util.Collections.addAll(mRemoteInputs, a.mRemoteInputs);
                mAllowGeneratedReplies = a.mAllowGeneratedReplies; mSemanticAction = a.mSemanticAction; mAuthenticationRequired = a.mAuthenticationRequired;
            }
            private Builder(Icon icon, CharSequence title, PendingIntent intent, Bundle extras) { mIcon = icon; mTitle = title; mIntent = intent; mExtras = extras; }
            public Builder addExtras(Bundle b) { if (b != null) mExtras.putAll(b); return this; }
            public Bundle getExtras() { return mExtras; }
            public Builder addRemoteInput(RemoteInput r) { mRemoteInputs.add(r); return this; }
            public Builder setAllowGeneratedReplies(boolean b) { mAllowGeneratedReplies = b; return this; }
            public Builder setSemanticAction(int a) { mSemanticAction = a; return this; }
            public Builder setContextual(boolean c) { mIsContextual = c; return this; }
            public Builder setAuthenticationRequired(boolean b) { mAuthenticationRequired = b; return this; }
            public Builder extend(Action.Extender e) { if (e != null) e.extend(this); return this; }
            public Action build() {
                Action a = new Action(mIcon, mTitle, mIntent, mExtras);
                java.util.LinkedHashSet<RemoteInput> data = new java.util.LinkedHashSet<>();
                java.util.ArrayList<RemoteInput> text = new java.util.ArrayList<>();
                if (a.getDataOnlyRemoteInputs() != null) java.util.Collections.addAll(data, a.getDataOnlyRemoteInputs());
                for (RemoteInput r : mRemoteInputs) if (r.isDataOnly()) data.add(r); else text.add(r);
                if (!data.isEmpty()) mExtras.putParcelableArray(EXTRA_DATA_ONLY_INPUTS, data.toArray(new RemoteInput[0]));
                if (!text.isEmpty()) a.mRemoteInputs = text.toArray(new RemoteInput[0]);
                a.mAllowGeneratedReplies = mAllowGeneratedReplies; a.mSemanticAction = mSemanticAction; a.mIsContextual = mIsContextual; a.mAuthenticationRequired = mAuthenticationRequired;
                return a;
            }
        }
        /** What a watch is told of a button, in its extras. */
        public static final class WearableExtender implements Extender {
            private int mFlags = 1;
            private CharSequence mInProgressLabel, mConfirmLabel, mCancelLabel;
            public WearableExtender() {}
            public WearableExtender(Action action) {
                Bundle b = action.getExtras().getBundle(EXTRA_WEARABLE);
                if (b == null) return;
                mFlags = b.getInt("flags", 1);
                mInProgressLabel = b.getCharSequence("inProgressLabel"); mConfirmLabel = b.getCharSequence("confirmLabel"); mCancelLabel = b.getCharSequence("cancelLabel");
            }
            @Override public Builder extend(Builder builder) {
                Bundle b = new Bundle();
                if (mFlags != 1) b.putInt("flags", mFlags);
                if (mInProgressLabel != null) b.putCharSequence("inProgressLabel", mInProgressLabel);
                if (mConfirmLabel != null) b.putCharSequence("confirmLabel", mConfirmLabel);
                if (mCancelLabel != null) b.putCharSequence("cancelLabel", mCancelLabel);
                builder.getExtras().putBundle(EXTRA_WEARABLE, b);
                return builder;
            }
            @Override public WearableExtender clone() {
                WearableExtender w = new WearableExtender();
                w.mFlags = mFlags; w.mInProgressLabel = mInProgressLabel; w.mConfirmLabel = mConfirmLabel; w.mCancelLabel = mCancelLabel;
                return w;
            }
            private WearableExtender set(int f, boolean on) { mFlags = on ? mFlags | f : mFlags & ~f; return this; }
            public WearableExtender setAvailableOffline(boolean b) { return set(1, b); }
            public boolean isAvailableOffline() { return (mFlags & 1) != 0; }
            public WearableExtender setHintLaunchesActivity(boolean b) { return set(2, b); }
            public boolean getHintLaunchesActivity() { return (mFlags & 2) != 0; }
            public WearableExtender setHintDisplayActionInline(boolean b) { return set(4, b); }
            public boolean getHintDisplayActionInline() { return (mFlags & 4) != 0; }
            @Deprecated public WearableExtender setInProgressLabel(CharSequence l) { mInProgressLabel = l; return this; }
            @Deprecated public CharSequence getInProgressLabel() { return mInProgressLabel; }
            @Deprecated public WearableExtender setConfirmLabel(CharSequence l) { mConfirmLabel = l; return this; }
            @Deprecated public CharSequence getConfirmLabel() { return mConfirmLabel; }
            @Deprecated public WearableExtender setCancelLabel(CharSequence l) { mCancelLabel = l; return this; }
            @Deprecated public CharSequence getCancelLabel() { return mCancelLabel; }
        }
        // ---- generated by tools/compat/fillmembers.py (Action): the platform's members this class does not write (signatures only)
        public static final android.os.Parcelable.Creator CREATOR = megler.Parcels.kept(android.app.Notification.Action.class);
        public void writeToParcel(android.os.Parcel p0, int p1) { megler.Parcels.write(p0, this); }
        public static final java.lang.String EXTRA_IS_ANIMATED = "android.extra.IS_ANIMATED";
        public static final int SEMANTIC_ACTION_ARCHIVE = 5;
        public static final int SEMANTIC_ACTION_CALL = 10;
        public static final int SEMANTIC_ACTION_CONVERSATION_IS_PHISHING = 12;
        public static final int SEMANTIC_ACTION_DELETE = 4;
        public static final int SEMANTIC_ACTION_MARK_AS_READ = 2;
        public static final int SEMANTIC_ACTION_MARK_AS_UNREAD = 3;
        public static final int SEMANTIC_ACTION_MARK_CONVERSATION_AS_PRIORITY = 11;
        public static final int SEMANTIC_ACTION_MUTE = 6;
        public static final int SEMANTIC_ACTION_NONE = 0;
        public static final int SEMANTIC_ACTION_REPLY = 1;
        public static final int SEMANTIC_ACTION_THUMBS_DOWN = 9;
        public static final int SEMANTIC_ACTION_THUMBS_UP = 8;
        public static final int SEMANTIC_ACTION_UNMUTE = 7;
        // ---- end of generated members (Action)
    }
    /** A conversation's bubble: what opens in it, or the shortcut it is of. */
    public static final class BubbleMetadata implements android.os.Parcelable {
        private PendingIntent mPendingIntent, mDeleteIntent; private Icon mIcon; private int mDesiredHeight, mDesiredHeightResId, mFlags; private String mShortcutId;
        private boolean flag(int f) { return (mFlags & f) != 0; }
        private void set(int f, boolean on) { mFlags = on ? mFlags | f : mFlags & ~f; }
        public static final class Builder {
            private final BubbleMetadata b = new BubbleMetadata();
            @Deprecated public Builder() {}
            public Builder(PendingIntent p, Icon i) { b.mPendingIntent = p; b.mIcon = i; }
            public Builder(String s) { b.mShortcutId = s; }
            public Builder setIntent(PendingIntent p) { b.mPendingIntent = p; return this; }
            public Builder setIcon(Icon i) { b.mIcon = i; return this; }
            public Builder setDeleteIntent(PendingIntent p) { b.mDeleteIntent = p; return this; }
            public Builder setDesiredHeight(int h) { b.mDesiredHeight = Math.max(h, 0); b.mDesiredHeightResId = 0; return this; }
            public Builder setDesiredHeightResId(int r) { b.mDesiredHeightResId = r; b.mDesiredHeight = 0; return this; }
            public Builder setFlag(int f, boolean on) { b.set(f, on); return this; }
            public Builder setAutoExpandBubble(boolean on) { return setFlag(FLAG_AUTO_EXPAND_BUBBLE, on); }
            public Builder setSuppressNotification(boolean on) { return setFlag(FLAG_SUPPRESS_NOTIFICATION, on); }
            public Builder setSuppressableBubble(boolean on) { return setFlag(FLAG_SUPPRESSABLE_BUBBLE, on); }
            public BubbleMetadata build() {
                BubbleMetadata c = new BubbleMetadata();
                c.mPendingIntent = b.mPendingIntent; c.mDeleteIntent = b.mDeleteIntent; c.mIcon = b.mIcon; c.mDesiredHeight = b.mDesiredHeight;
                c.mDesiredHeightResId = b.mDesiredHeightResId; c.mFlags = b.mFlags; c.mShortcutId = b.mShortcutId;
                return c;
            }
        }
        public String getShortcutId() { return mShortcutId; }
        public PendingIntent getIntent() { return mPendingIntent; }
        public PendingIntent getDeleteIntent() { return mDeleteIntent; }
        public Icon getIcon() { return mIcon; }
        public int getDesiredHeight() { return mDesiredHeight; }
        public int getDesiredHeightResId() { return mDesiredHeightResId; }
        public boolean getAutoExpandBubble() { return flag(FLAG_AUTO_EXPAND_BUBBLE); }
        public boolean isNotificationSuppressed() { return flag(FLAG_SUPPRESS_NOTIFICATION); }
        public boolean isBubbleSuppressable() { return flag(FLAG_SUPPRESSABLE_BUBBLE); }
        public boolean isBubbleSuppressed() { return flag(FLAG_SUPPRESS_BUBBLE); }
        public void setSuppressBubble(boolean on) { set(FLAG_SUPPRESS_BUBBLE, on); }
        public int getFlags() { return mFlags; }
        public void setFlags(int f) { mFlags = f; }
        // ---- generated by tools/compat/fillmembers.py (BubbleMetadata): the platform's members this class does not write (signatures only)
        public static final android.os.Parcelable.Creator CREATOR = megler.Parcels.kept(android.app.Notification.BubbleMetadata.class);
        public static final int FLAG_AUTO_EXPAND_BUBBLE = 1;
        public static final int FLAG_SUPPRESSABLE_BUBBLE = 4;
        public static final int FLAG_SUPPRESS_BUBBLE = 8;
        public static final int FLAG_SUPPRESS_NOTIFICATION = 2;
        public int describeContents() { return 0; }
        public void writeToParcel(android.os.Parcel p0, int p1) { megler.Parcels.write(p0, this); }
        // ---- end of generated members (BubbleMetadata)
    }
    private static final String EXTRA_WEARABLE = "android.wearable.EXTENSIONS", EXTRA_CAR = "android.car.EXTENSIONS", EXTRA_TV = "android.tv.EXTENSIONS";
    /**
     * What a notification looks like when it is opened out. It writes what it holds into the notification's extras as that is
     * built (addExtras), with its class's name, and one made anew reads it back (restoreFromExtras): so a builder of a
     * notification there is has its style again.
     */
    public abstract static class Style {
        protected android.app.Notification.Builder mBuilder;
        protected java.lang.CharSequence mSummaryText;
        protected boolean mSummaryTextSet;
        private CharSequence mBigContentTitle;
        public void setBuilder(Builder b) {
            if (mBuilder == b) return;
            mBuilder = b;
            if (b != null) b.setStyle(this);
        }
        protected void checkBuilder() { if (mBuilder == null) throw new IllegalArgumentException("Style requires a valid Builder object"); }
        public Notification build() { checkBuilder(); return mBuilder.build(); }
        public android.app.Notification buildStyled(android.app.Notification p0) { addExtras(p0.extras); return p0; }
        public void addExtras(Bundle e) {
            if (mSummaryTextSet) e.putCharSequence(EXTRA_SUMMARY_TEXT, mSummaryText);
            if (mBigContentTitle != null) e.putCharSequence(EXTRA_TITLE_BIG, mBigContentTitle);
            e.putString(EXTRA_TEMPLATE, getClass().getName());
        }
        protected void restoreFromExtras(Bundle e) {
            if (e.containsKey(EXTRA_SUMMARY_TEXT)) internalSetSummaryText(e.getCharSequence(EXTRA_SUMMARY_TEXT));
            if (e.containsKey(EXTRA_TITLE_BIG)) internalSetBigContentTitle(e.getCharSequence(EXTRA_TITLE_BIG));
        }
        protected void internalSetBigContentTitle(java.lang.CharSequence p0) { mBigContentTitle = p0; }
        protected void internalSetSummaryText(java.lang.CharSequence p0) { mSummaryText = p0; mSummaryTextSet = true; }
        protected android.widget.RemoteViews getStandardView(int p0) { checkBuilder(); return mBuilder.template(); }
        public boolean hasSummaryInHeader() { return true; }
        public boolean displayCustomViewInline() { return false; }
        public void purgeResources() {}
        public void reduceImageSizes(android.content.Context c) {}
        public void validate(android.content.Context c) {}
        // ---- generated by tools/compat/fillmembers.py (Style): the platform's members this class does not write (signatures only)
        public java.lang.CharSequence getHeadsUpStatusBarText() { return null; }
        public android.widget.RemoteViews makeCompactHeadsUpContentView() { return null; }
        // ---- end of generated members (Style)
    }
    public static class BigTextStyle extends Style {
        private CharSequence mBigText;
        public BigTextStyle() {}
        @Deprecated public BigTextStyle(Builder b) { setBuilder(b); }
        public BigTextStyle bigText(CharSequence t) { mBigText = safeCharSequence(t); return this; }
        public BigTextStyle setBigContentTitle(CharSequence t) { internalSetBigContentTitle(safeCharSequence(t)); return this; }
        public BigTextStyle setSummaryText(CharSequence t) { internalSetSummaryText(safeCharSequence(t)); return this; }
        public java.lang.CharSequence getBigText() { return mBigText; }
        @Override public void addExtras(android.os.Bundle p0) { super.addExtras(p0); p0.putCharSequence(EXTRA_BIG_TEXT, mBigText); }
        @Override protected void restoreFromExtras(android.os.Bundle p0) { super.restoreFromExtras(p0); mBigText = p0.getCharSequence(EXTRA_BIG_TEXT); }
        public boolean areNotificationsVisiblyDifferent(android.app.Notification.Style p0) {
            return p0 == null || getClass() != p0.getClass() || !java.util.Objects.equals(String.valueOf(mBigText), String.valueOf(((BigTextStyle) p0).mBigText));
        }
        // ---- generated by tools/compat/fillmembers.py (BigTextStyle): the platform's members this class does not write (signatures only)
        public android.widget.RemoteViews makeExpandedContentView() { return null; }
        // ---- end of generated members (BigTextStyle)
    }
    public static class BigPictureStyle extends Style {
        private Icon mPicture, mBigLargeIcon; private boolean mBigLargeIconSet, mShowBigPictureWhenCollapsed; private CharSequence mPictureContentDescription;
        public BigPictureStyle() {}
        @Deprecated public BigPictureStyle(Builder b) { setBuilder(b); }
        public BigPictureStyle bigPicture(android.graphics.Bitmap b) { mPicture = b == null ? null : Icon.createWithBitmap(b); return this; }
        public BigPictureStyle bigPicture(Icon i) { mPicture = i; return this; }
        public BigPictureStyle bigLargeIcon(android.graphics.Bitmap b) { return bigLargeIcon(b == null ? null : Icon.createWithBitmap(b)); }
        public BigPictureStyle bigLargeIcon(Icon i) { mBigLargeIconSet = true; mBigLargeIcon = i; return this; }
        public BigPictureStyle setBigContentTitle(CharSequence t) { internalSetBigContentTitle(safeCharSequence(t)); return this; }
        public BigPictureStyle setSummaryText(CharSequence t) { internalSetSummaryText(safeCharSequence(t)); return this; }
        public BigPictureStyle showBigPictureWhenCollapsed(boolean b) { mShowBigPictureWhenCollapsed = b; return this; }
        public BigPictureStyle setContentDescription(CharSequence c) { mPictureContentDescription = c; return this; }
        public android.graphics.drawable.Icon getBigPicture() { return mPicture; }
        /** The picture among the extras: a bitmap's as the bitmap itself, as those who listen to notifications have always looked for it. */
        public static android.graphics.drawable.Icon getPictureIcon(android.os.Bundle p0) {
            if (p0 == null) return null;
            android.graphics.Bitmap b = p0.getParcelable(EXTRA_PICTURE, android.graphics.Bitmap.class);
            return b != null ? Icon.createWithBitmap(b) : p0.getParcelable(EXTRA_PICTURE_ICON, Icon.class);
        }
        @Override public void addExtras(android.os.Bundle p0) {
            super.addExtras(p0);
            if (mBigLargeIconSet) p0.putParcelable(EXTRA_LARGE_ICON_BIG, mBigLargeIcon);
            if (mPictureContentDescription != null) p0.putCharSequence(EXTRA_PICTURE_CONTENT_DESCRIPTION, mPictureContentDescription);
            p0.putBoolean(EXTRA_SHOW_BIG_PICTURE_WHEN_COLLAPSED, mShowBigPictureWhenCollapsed);
            boolean bitmap = mPicture != null && mPicture.getType() == Icon.TYPE_BITMAP;
            if (mPicture == null) { p0.remove(EXTRA_PICTURE); p0.remove(EXTRA_PICTURE_ICON); return; }
            p0.putParcelable(EXTRA_PICTURE, bitmap ? mPicture.getBitmap() : null);
            p0.putParcelable(EXTRA_PICTURE_ICON, bitmap ? null : mPicture);
        }
        @Override protected void restoreFromExtras(android.os.Bundle p0) {
            super.restoreFromExtras(p0);
            if (p0.containsKey(EXTRA_LARGE_ICON_BIG)) bigLargeIcon(p0.getParcelable(EXTRA_LARGE_ICON_BIG, Icon.class));
            mPictureContentDescription = p0.getCharSequence(EXTRA_PICTURE_CONTENT_DESCRIPTION);
            mShowBigPictureWhenCollapsed = p0.getBoolean(EXTRA_SHOW_BIG_PICTURE_WHEN_COLLAPSED);
            mPicture = getPictureIcon(p0);
        }
        public boolean hasSummaryInHeader() { return false; }
        // ---- generated by tools/compat/fillmembers.py (BigPictureStyle): the platform's members this class does not write (signatures only)
        public static final int MIN_ASHMEM_BITMAP_SIZE = 131072;
        public boolean areNotificationsVisiblyDifferent(android.app.Notification.Style p0) { return false; }
        public android.widget.RemoteViews makeContentView() { return null; }
        public android.widget.RemoteViews makeExpandedContentView() { return null; }
        public android.widget.RemoteViews makeHeadsUpContentView() { return null; }
        // ---- end of generated members (BigPictureStyle)
    }
    public static class InboxStyle extends Style {
        private final java.util.ArrayList<CharSequence> mTexts = new java.util.ArrayList<>(5);
        public InboxStyle() {}
        @Deprecated public InboxStyle(Builder b) { setBuilder(b); }
        public InboxStyle addLine(CharSequence l) { mTexts.add(safeCharSequence(l)); return this; }
        public InboxStyle setBigContentTitle(CharSequence t) { internalSetBigContentTitle(safeCharSequence(t)); return this; }
        public InboxStyle setSummaryText(CharSequence t) { internalSetSummaryText(safeCharSequence(t)); return this; }
        public java.util.ArrayList getLines() { return mTexts; }
        @Override public void addExtras(android.os.Bundle p0) { super.addExtras(p0); p0.putCharSequenceArray(EXTRA_TEXT_LINES, mTexts.toArray(new CharSequence[0])); }
        @Override protected void restoreFromExtras(android.os.Bundle p0) {
            super.restoreFromExtras(p0);
            mTexts.clear();
            CharSequence[] lines = p0.getCharSequenceArray(EXTRA_TEXT_LINES);
            if (lines != null) java.util.Collections.addAll(mTexts, lines);
        }
        public boolean areNotificationsVisiblyDifferent(android.app.Notification.Style p0) {
            return p0 == null || getClass() != p0.getClass() || !mTexts.toString().equals(((InboxStyle) p0).mTexts.toString());
        }
        // ---- generated by tools/compat/fillmembers.py (InboxStyle): the platform's members this class does not write (signatures only)
        public android.widget.RemoteViews makeExpandedContentView() { return null; }
        // ---- end of generated members (InboxStyle)
    }
    public static class MessagingStyle extends Style {
        private Person mUser;
        private CharSequence mConversationTitle;
        private Icon mShortcutIcon;
        private java.util.List<Message> mMessages = new java.util.ArrayList<>(), mHistoricMessages = new java.util.ArrayList<>();
        private boolean mIsGroupConversation;
        private int mConversationType, mUnreadMessageCount;
        MessagingStyle() {}
        @Deprecated public MessagingStyle(CharSequence name) { this(new Person.Builder().setName(name).build()); }
        public MessagingStyle(Person p) { mUser = p; }
        public Person getUser() { return mUser; }
        public CharSequence getUserDisplayName() { return mUser != null ? mUser.getName() : null; }
        public MessagingStyle setConversationTitle(CharSequence t) { mConversationTitle = t; return this; }
        public CharSequence getConversationTitle() { return mConversationTitle; }
        public MessagingStyle setGroupConversation(boolean g) { mIsGroupConversation = g; return this; }
        /** As set; for an app of before Android 9, whether the conversation has a title. */
        public boolean isGroupConversation() { return mBuilder != null && target(mBuilder.mContext) < 28 ? mConversationTitle != null : mIsGroupConversation; }
        @Deprecated public MessagingStyle addMessage(CharSequence t, long ts, CharSequence s) { return addMessage(new Message(t, ts, s)); }
        public MessagingStyle addMessage(CharSequence t, long ts, Person s) { return addMessage(new Message(t, ts, s)); }
        public MessagingStyle addMessage(Message m) { return add(mMessages, m); }
        public MessagingStyle addHistoricMessage(Message m) { return add(mHistoricMessages, m); }
        private MessagingStyle add(java.util.List<Message> to, Message m) { to.add(m); if (to.size() > MAXIMUM_RETAINED_MESSAGES) to.remove(0); return this; }
        public java.util.List<Message> getMessages() { return mMessages; }
        public java.util.List getHistoricMessages() { return mHistoricMessages; }
        public Icon getShortcutIcon() { return mShortcutIcon; }
        public MessagingStyle setShortcutIcon(Icon p0) { mShortcutIcon = p0; return this; }
        public int getConversationType() { return mConversationType; }
        public MessagingStyle setConversationType(int p0) { mConversationType = p0; return this; }
        public int getUnreadMessageCount() { return mUnreadMessageCount; }
        public MessagingStyle setUnreadMessageCount(int p0) { mUnreadMessageCount = p0; return this; }
        /** The last message somebody else sent, else the last of all. */
        public static Message findLatestIncomingMessage(java.util.List p0) {
            for (int i = p0.size() - 1; i >= 0; i--) {
                Message m = (Message) p0.get(i);
                if (!android.text.TextUtils.isEmpty(m.getSender())) return m;
            }
            return p0.isEmpty() ? null : (Message) p0.get(p0.size() - 1);
        }
        @Override public void addExtras(android.os.Bundle p0) {
            super.addExtras(p0);
            if (mUser != null) { p0.putCharSequence(EXTRA_SELF_DISPLAY_NAME, mUser.getName()); p0.putParcelable(EXTRA_MESSAGING_PERSON, mUser); }
            if (mConversationTitle != null) p0.putCharSequence(EXTRA_CONVERSATION_TITLE, mConversationTitle);
            if (!mMessages.isEmpty()) p0.putParcelableArray(EXTRA_MESSAGES, Message.bundles(mMessages));
            if (!mHistoricMessages.isEmpty()) p0.putParcelableArray(EXTRA_HISTORIC_MESSAGES, Message.bundles(mHistoricMessages));
            if (mShortcutIcon != null) p0.putParcelable(EXTRA_CONVERSATION_ICON, mShortcutIcon);
            p0.putInt(EXTRA_CONVERSATION_UNREAD_MESSAGE_COUNT, mUnreadMessageCount);
            titleAndText(p0);
            p0.putBoolean(EXTRA_IS_GROUP_CONVERSATION, mIsGroupConversation);
        }
        /* The notification's own title and text are the last message's: who sent it (the user, for one of the user's), after the conversation's title. */
        private void titleAndText(Bundle e) {
            Message m = findLatestIncomingMessage(mMessages);
            CharSequence sender = m == null ? null : android.text.TextUtils.isEmpty(m.getSender()) ? getUserDisplayName() : m.getSender(), title = mConversationTitle;
            if (android.text.TextUtils.isEmpty(title)) title = sender;
            else if (!android.text.TextUtils.isEmpty(sender)) {
                android.text.BidiFormatter bidi = android.text.BidiFormatter.getInstance();
                title = bidi.unicodeWrap(title) + ": " + bidi.unicodeWrap(sender);
            }
            if (title != null) e.putCharSequence(EXTRA_TITLE, title);
            if (m != null && m.getText() != null) e.putCharSequence(EXTRA_TEXT, m.getText());
        }
        @Override protected void restoreFromExtras(android.os.Bundle p0) {
            super.restoreFromExtras(p0);
            mUser = p0.getParcelable(EXTRA_MESSAGING_PERSON, Person.class);
            if (mUser == null) mUser = new Person.Builder().setName(p0.getCharSequence(EXTRA_SELF_DISPLAY_NAME)).build();
            mConversationTitle = p0.getCharSequence(EXTRA_CONVERSATION_TITLE);
            mMessages = Message.read(p0.getParcelableArray(EXTRA_MESSAGES));
            mHistoricMessages = Message.read(p0.getParcelableArray(EXTRA_HISTORIC_MESSAGES));
            mIsGroupConversation = p0.getBoolean(EXTRA_IS_GROUP_CONVERSATION);
            mUnreadMessageCount = p0.getInt(EXTRA_CONVERSATION_UNREAD_MESSAGE_COUNT);
            mShortcutIcon = p0.getParcelable(EXTRA_CONVERSATION_ICON, Icon.class);
        }
        public static final class Message {
            private final CharSequence mText; private final long mTimestamp; private final Person mSender; private final boolean mRemoteInputHistory;
            private Bundle mExtras = new Bundle(); private String mDataMimeType; private android.net.Uri mDataUri;
            @Deprecated public Message(CharSequence t, long ts, CharSequence s) { this(t, ts, s == null ? null : new Person.Builder().setName(s).build()); }
            public Message(CharSequence t, long ts, Person s) { this(t, ts, s, false); }
            public Message(CharSequence t, long ts, Person s, boolean history) { mText = safeCharSequence(t); mTimestamp = ts; mSender = s; mRemoteInputHistory = history; }
            public Message setData(String m, android.net.Uri u) { mDataMimeType = m; mDataUri = u; return this; }
            public Bundle getExtras() { return mExtras; }
            public java.lang.CharSequence getText() { return mText; }
            public long getTimestamp() { return mTimestamp; }
            public java.lang.CharSequence getSender() { return mSender == null ? null : mSender.getName(); }
            public android.app.Person getSenderPerson() { return mSender; }
            public java.lang.String getDataMimeType() { return mDataMimeType; }
            public android.net.Uri getDataUri() { return mDataUri; }
            public boolean isRemoteInputHistory() { return mRemoteInputHistory; }
            public android.os.Bundle toBundle() {
                Bundle b = new Bundle();
                if (mText != null) b.putCharSequence(KEY_TEXT, mText);
                b.putLong("time", mTimestamp);
                if (mSender != null) { b.putCharSequence("sender", mSender.getName()); b.putParcelable("sender_person", mSender); }
                if (mDataMimeType != null) b.putString("type", mDataMimeType);
                if (mDataUri != null) b.putParcelable("uri", mDataUri);
                if (mExtras != null) b.putBundle("extras", mExtras);
                if (mRemoteInputHistory) b.putBoolean("remote_input_history", true);
                return b;
            }
            public static android.app.Notification.MessagingStyle.Message getMessageFromBundle(android.os.Bundle p0) {
                if (!p0.containsKey(KEY_TEXT) || !p0.containsKey("time")) return null;
                Person by = p0.getParcelable("sender_person", Person.class);
                CharSequence name = p0.getCharSequence("sender");
                if (by == null && name != null) by = new Person.Builder().setName(name).build();
                Message m = new Message(p0.getCharSequence(KEY_TEXT), p0.getLong("time"), by, p0.getBoolean("remote_input_history"));
                if (p0.containsKey("type") && p0.containsKey("uri")) m.setData(p0.getString("type"), p0.getParcelable("uri", android.net.Uri.class));
                if (p0.getBundle("extras") != null) m.mExtras.putAll(p0.getBundle("extras"));
                return m;
            }
            static Bundle[] bundles(java.util.List<Message> messages) {
                Bundle[] b = new Bundle[messages.size()];
                for (int i = 0; i < b.length; i++) b[i] = messages.get(i).toBundle();
                return b;
            }
            static java.util.List<Message> read(android.os.Parcelable[] bundles) {
                java.util.ArrayList<Message> all = new java.util.ArrayList<>();
                if (bundles != null) for (android.os.Parcelable p : bundles) {
                    Message m = p instanceof Bundle ? getMessageFromBundle((Bundle) p) : null;
                    if (m != null) all.add(m);
                }
                return all;
            }
            public static java.util.List getMessagesFromBundleArray(android.os.Parcelable[] p0) { return read(p0); }
            // ---- generated by tools/compat/fillmembers.py (MessagingStyle.Message): the platform's members this class does not write (signatures only)
            public static final java.lang.String KEY_TEXT = "text";
            public void ensureColorContrast(int p0) {}
            public void ensureColorContrastOrStripStyling(int p0) {}
            public void visitUris(java.util.function.Consumer p0) {}
            // ---- end of generated members (MessagingStyle.Message)
        }
        // ---- generated by tools/compat/fillmembers.py (MessagingStyle): the platform's members this class does not write (signatures only)
        public static final int CONVERSATION_TYPE_IMPORTANT = 2;
        public static final int CONVERSATION_TYPE_LEGACY = 0;
        public static final int CONVERSATION_TYPE_NORMAL = 1;
        public static final int MAXIMUM_RETAINED_MESSAGES = 25;
        public void addExtras(android.os.Bundle p0, boolean p1, int p2) {}
        public boolean areNotificationsVisiblyDifferent(android.app.Notification.Style p0) { return false; }
        public java.lang.CharSequence getHeadsUpStatusBarText() { return null; }
        public android.widget.RemoteViews makeCompactHeadsUpContentView() { return null; }
        public android.widget.RemoteViews makeContentView() { return null; }
        public android.widget.RemoteViews makeExpandedContentView() { return null; }
        public android.widget.RemoteViews makeHeadsUpContentView() { return null; }
        // ---- end of generated members (MessagingStyle)
    }
    public static class DecoratedCustomViewStyle extends Style {
        public boolean displayCustomViewInline() { return true; }
        // ---- generated by tools/compat/fillmembers.py (DecoratedCustomViewStyle): the platform's members this class does not write (signatures only)
        public boolean areNotificationsVisiblyDifferent(android.app.Notification.Style p0) { return false; }
        public android.widget.RemoteViews makeContentView() { return null; }
        public android.widget.RemoteViews makeExpandedContentView() { return null; }
        public android.widget.RemoteViews makeHeadsUpContentView() { return null; }
        // ---- end of generated members (DecoratedCustomViewStyle)
    }
    public static class MediaStyle extends Style {
        private int[] mActionsToShowInCompact; private android.media.session.MediaSession.Token mToken;
        private CharSequence mDeviceName; private int mDeviceIcon; private PendingIntent mDeviceIntent;
        public MediaStyle() {}
        @Deprecated public MediaStyle(Builder b) { setBuilder(b); }
        public MediaStyle setShowActionsInCompactView(int... a) { mActionsToShowInCompact = a; return this; }
        public MediaStyle setMediaSession(android.media.session.MediaSession.Token t) { mToken = t; return this; }
        public android.app.Notification.MediaStyle setRemotePlaybackInfo(java.lang.CharSequence p0, int p1, android.app.PendingIntent p2) { mDeviceName = p0; mDeviceIcon = p1; mDeviceIntent = p2; return this; }
        @Override public android.app.Notification buildStyled(android.app.Notification p0) {
            super.buildStyled(p0);
            if (p0.category == null) p0.category = CATEGORY_TRANSPORT;
            return p0;
        }
        @Override public void addExtras(android.os.Bundle p0) {
            super.addExtras(p0);
            if (mToken != null) p0.putParcelable(EXTRA_MEDIA_SESSION, mToken);
            if (mActionsToShowInCompact != null) p0.putIntArray(EXTRA_COMPACT_ACTIONS, mActionsToShowInCompact);
            if (mDeviceName != null) p0.putCharSequence(EXTRA_MEDIA_REMOTE_DEVICE, mDeviceName);
            if (mDeviceIcon > 0) p0.putInt(EXTRA_MEDIA_REMOTE_ICON, mDeviceIcon);
            if (mDeviceIntent != null) p0.putParcelable(EXTRA_MEDIA_REMOTE_INTENT, mDeviceIntent);
        }
        @Override protected void restoreFromExtras(android.os.Bundle p0) {
            super.restoreFromExtras(p0);
            mToken = p0.getParcelable(EXTRA_MEDIA_SESSION, android.media.session.MediaSession.Token.class);
            mActionsToShowInCompact = p0.getIntArray(EXTRA_COMPACT_ACTIONS);
            mDeviceName = p0.getCharSequence(EXTRA_MEDIA_REMOTE_DEVICE);
            mDeviceIcon = p0.getInt(EXTRA_MEDIA_REMOTE_ICON);
            mDeviceIntent = p0.getParcelable(EXTRA_MEDIA_REMOTE_INTENT, PendingIntent.class);
        }
        // ---- generated by tools/compat/fillmembers.py (MediaStyle): the platform's members this class does not write (signatures only)
        protected android.widget.RemoteViews makeMediaContentView(android.widget.RemoteViews p0) { return null; }
        protected android.widget.RemoteViews makeMediaExpandedContentView(android.widget.RemoteViews p0) { return null; }
        // ---- end of generated members (MediaStyle)
    }
    public static class CallStyle extends Style {
        private int mCallType, mAnswerButtonColor, mDeclineButtonColor; private boolean mIsVideo, mAnswerButtonColorSet, mDeclineButtonColorSet;
        private Person mPerson; private PendingIntent mAnswerIntent, mDeclineIntent, mHangUpIntent; private Icon mVerificationIcon; private CharSequence mVerificationText;
        CallStyle() {}
        private CallStyle(int type, Person p, PendingIntent hangUp, PendingIntent decline, PendingIntent answer) { mCallType = type; mPerson = p; mHangUpIntent = hangUp; mDeclineIntent = decline; mAnswerIntent = answer; }
        public static CallStyle forIncomingCall(Person p, PendingIntent d, PendingIntent a) { return new CallStyle(CALL_TYPE_INCOMING, p, null, d, a); }
        public static CallStyle forOngoingCall(Person p, PendingIntent h) { return new CallStyle(CALL_TYPE_ONGOING, p, h, null, null); }
        public static CallStyle forScreeningCall(Person p, PendingIntent h, PendingIntent a) { return new CallStyle(CALL_TYPE_SCREENING, p, h, null, a); }
        public CallStyle setIsVideo(boolean v) { mIsVideo = v; return this; }
        public CallStyle setVerificationIcon(Icon i) { mVerificationIcon = i; return this; }
        public CallStyle setVerificationText(CharSequence t) { mVerificationText = safeCharSequence(t); return this; }
        public CallStyle setAnswerButtonColorHint(int c) { mAnswerButtonColor = c; mAnswerButtonColorSet = true; return this; }
        public CallStyle setDeclineButtonColorHint(int c) { mDeclineButtonColor = c; mDeclineButtonColorSet = true; return this; }
        @Override public void addExtras(android.os.Bundle p0) {
            super.addExtras(p0);
            p0.putInt(EXTRA_CALL_TYPE, mCallType);
            p0.putBoolean(EXTRA_CALL_IS_VIDEO, mIsVideo);
            p0.putParcelable(EXTRA_CALL_PERSON, mPerson);
            if (mVerificationIcon != null) p0.putParcelable(EXTRA_VERIFICATION_ICON, mVerificationIcon);
            if (mVerificationText != null) p0.putCharSequence(EXTRA_VERIFICATION_TEXT, mVerificationText);
            if (mAnswerIntent != null) p0.putParcelable(EXTRA_ANSWER_INTENT, mAnswerIntent);
            if (mDeclineIntent != null) p0.putParcelable(EXTRA_DECLINE_INTENT, mDeclineIntent);
            if (mHangUpIntent != null) p0.putParcelable(EXTRA_HANG_UP_INTENT, mHangUpIntent);
            if (mAnswerButtonColorSet) p0.putInt(EXTRA_ANSWER_COLOR, mAnswerButtonColor);
            if (mDeclineButtonColorSet) p0.putInt(EXTRA_DECLINE_COLOR, mDeclineButtonColor);
            if (mPerson != null && mPerson.getName() != null) p0.putCharSequence(EXTRA_TITLE, mPerson.getName());
            if (p0.getCharSequence(EXTRA_TEXT) == null)
                p0.putCharSequence(EXTRA_TEXT, mCallType == CALL_TYPE_INCOMING ? "Incoming call" : mCallType == CALL_TYPE_ONGOING ? "Ongoing call" : mCallType == CALL_TYPE_SCREENING ? "Screening an incoming call" : null);
        }
        @Override protected void restoreFromExtras(android.os.Bundle p0) {
            super.restoreFromExtras(p0);
            mCallType = p0.getInt(EXTRA_CALL_TYPE);
            mIsVideo = p0.getBoolean(EXTRA_CALL_IS_VIDEO);
            mPerson = p0.getParcelable(EXTRA_CALL_PERSON, Person.class);
            mVerificationIcon = p0.getParcelable(EXTRA_VERIFICATION_ICON, Icon.class);
            mVerificationText = p0.getCharSequence(EXTRA_VERIFICATION_TEXT);
            mAnswerIntent = p0.getParcelable(EXTRA_ANSWER_INTENT, PendingIntent.class);
            mDeclineIntent = p0.getParcelable(EXTRA_DECLINE_INTENT, PendingIntent.class);
            mHangUpIntent = p0.getParcelable(EXTRA_HANG_UP_INTENT, PendingIntent.class);
            if (p0.containsKey(EXTRA_ANSWER_COLOR)) setAnswerButtonColorHint(p0.getInt(EXTRA_ANSWER_COLOR));
            if (p0.containsKey(EXTRA_DECLINE_COLOR)) setDeclineButtonColorHint(p0.getInt(EXTRA_DECLINE_COLOR));
        }
        public boolean hasSummaryInHeader() { return false; }
        /** The buttons the notification was given (Android's puts its own answer and decline before them, for its shade). */
        public java.util.ArrayList getActionsListWithSystemActions() { return mBuilder == null ? new java.util.ArrayList() : new java.util.ArrayList<>(mBuilder.mActions); }
        // ---- generated by tools/compat/fillmembers.py (CallStyle): the platform's members this class does not write (signatures only)
        public static final int CALL_TYPE_INCOMING = 1;
        public static final int CALL_TYPE_ONGOING = 2;
        public static final int CALL_TYPE_SCREENING = 3;
        public static final int CALL_TYPE_UNKNOWN = 0;
        public static final boolean DEBUG_NEW_ACTION_LAYOUT = true;
        public boolean areNotificationsVisiblyDifferent(android.app.Notification.Style p0) { return false; }
        public boolean displayCustomViewInline() { return true; }
        public android.widget.RemoteViews makeCompactHeadsUpContentView() { return null; }
        public android.widget.RemoteViews makeContentView() { return null; }
        public android.widget.RemoteViews makeExpandedContentView() { return null; }
        public android.widget.RemoteViews makeHeadsUpContentView() { return null; }
        // ---- end of generated members (CallStyle)
    }
    /* The Android an app says it was made for; none said (no context), today's. */
    private static int target(android.content.Context c) {
        android.content.pm.ApplicationInfo a = c != null ? c.getApplicationInfo() : null;
        return a != null ? a.targetSdkVersion : Integer.MAX_VALUE;
    }
    public static class Builder {
        private final android.content.Context mContext;
        private final Notification mN;
        private Bundle mUserExtras = new Bundle();
        private Style mStyle;
        private java.util.ArrayList<Action> mActions = new java.util.ArrayList<>(3);
        private final java.util.ArrayList<Person> mPersonList = new java.util.ArrayList<>();
        @Deprecated public Builder(android.content.Context c) { this(c, (Notification) null); }
        public Builder(android.content.Context c, String channel) { this(c, (Notification) null); mN.mChannelId = channel; }
        /** A builder of a notification there is, as Android's recoverBuilder makes one: what is set goes into that one, and build() gives it back. */
        public Builder(android.content.Context c, Notification adopted) {
            mContext = c;
            mN = adopted != null ? adopted : new Notification();
            if (mN.extras == null) mN.extras = new Bundle();
            if (adopted == null) {
                if (target(c) < 24) mN.extras.putBoolean(EXTRA_SHOW_WHEN, true);
                return;
            }
            if (mN.actions != null) java.util.Collections.addAll(mActions, mN.actions);
            java.util.ArrayList<Person> people = mN.extras.getParcelableArrayList(EXTRA_PEOPLE_LIST);
            if (people != null) mPersonList.addAll(people);
            if (mN.mSmallIcon == null && mN.icon != 0) setSmallIcon(mN.icon);
            if (mN.mLargeIcon == null && mN.largeIcon != null) setLargeIcon(mN.largeIcon);
            Class k = mN.getNotificationStyle();
            if (k == null) return;
            try {
                java.lang.reflect.Constructor made = k.getDeclaredConstructor();
                made.setAccessible(true);
                Style s = (Style) made.newInstance();
                s.restoreFromExtras(mN.extras);
                setStyle(s);
            } catch (ReflectiveOperationException | RuntimeException e) { android.util.Log.e("Notification", "Could not create Style", e); }
        }
        public Builder setWhen(long w) { mN.when = w; return this; }
        public Builder setShowWhen(boolean s) { return extra(EXTRA_SHOW_WHEN, s); }
        public Builder setUsesChronometer(boolean b) { return extra(EXTRA_SHOW_CHRONOMETER, b); }
        public Builder setChronometerCountDown(boolean b) { return extra(EXTRA_CHRONOMETER_COUNT_DOWN, b); }
        private Builder extra(String key, boolean on) { mN.extras.putBoolean(key, on); return this; }
        private Builder extra(String key, CharSequence t) { mN.extras.putCharSequence(key, safeCharSequence(t)); return this; }
        public Builder setSmallIcon(int i) { return setSmallIcon(i != 0 ? Icon.createWithResource(mContext, i) : null); }
        public Builder setSmallIcon(int i, int l) { mN.iconLevel = l; return setSmallIcon(i); }
        public Builder setSmallIcon(Icon i) { mN.mSmallIcon = i; if (i != null && i.getType() == Icon.TYPE_RESOURCE) mN.icon = i.getResId(); return this; }
        public Builder setLargeIcon(android.graphics.Bitmap b) { return setLargeIcon(b != null ? Icon.createWithBitmap(b) : null); }
        public Builder setLargeIcon(Icon i) { mN.mLargeIcon = i; mN.extras.putParcelable(EXTRA_LARGE_ICON, i); return this; }
        public Builder setContentTitle(CharSequence t) { return extra(EXTRA_TITLE, t); }
        public Builder setContentText(CharSequence t) { return extra(EXTRA_TEXT, t); }
        public Builder setSubText(CharSequence t) { return extra(EXTRA_SUB_TEXT, t); }
        public Builder setContentInfo(CharSequence i) { return extra(EXTRA_INFO_TEXT, i); }
        public Builder setSettingsText(CharSequence t) { mN.mSettingsText = safeCharSequence(t); return this; }
        public Builder setNumber(int x) { mN.number = x; return this; }
        public Builder setProgress(int max, int p, boolean ind) { mN.extras.putInt(EXTRA_PROGRESS, p); mN.extras.putInt(EXTRA_PROGRESS_MAX, max); return extra(EXTRA_PROGRESS_INDETERMINATE, ind); }
        public Builder setRemoteInputHistory(CharSequence[] h) {
            CharSequence[] safe = h == null ? null : java.util.Arrays.copyOf(h, Math.min(h.length, 5), CharSequence[].class);
            if (safe != null) for (int i = 0; i < safe.length; i++) safe[i] = safeCharSequence(safe[i]);
            mN.extras.putCharSequenceArray(EXTRA_REMOTE_INPUT_HISTORY, safe);
            return this;
        }
        @Deprecated public Builder setContent(android.widget.RemoteViews v) { return setCustomContentView(v); }
        public Builder setCustomContentView(android.widget.RemoteViews v) { mN.contentView = v; return this; }
        public Builder setCustomBigContentView(android.widget.RemoteViews v) { mN.bigContentView = v; return this; }
        public Builder setCustomHeadsUpContentView(android.widget.RemoteViews v) { mN.headsUpContentView = v; return this; }
        public Builder setContentIntent(PendingIntent i) { mN.contentIntent = i; return this; }
        public Builder setDeleteIntent(PendingIntent i) { mN.deleteIntent = i; return this; }
        public Builder setFullScreenIntent(PendingIntent i, boolean h) { mN.fullScreenIntent = i; return setFlag(FLAG_HIGH_PRIORITY, h); }
        public Builder setTicker(CharSequence t) { mN.tickerText = safeCharSequence(t); return this; }
        @Deprecated public Builder setTicker(java.lang.CharSequence p0, android.widget.RemoteViews p1) { return setTicker(p0); }
        @Deprecated public Builder setSound(android.net.Uri u) { return setSound(u, AUDIO_ATTRIBUTES_DEFAULT); }
        @Deprecated public Builder setSound(android.net.Uri u, int s) { mN.sound = u; mN.audioStreamType = s; return this; }
        @Deprecated public Builder setSound(android.net.Uri u, android.media.AudioAttributes a) { mN.sound = u; mN.audioAttributes = a; return this; }
        @Deprecated public Builder setVibrate(long[] p) { mN.vibrate = p; return this; }
        @Deprecated public Builder setLights(int a, int on, int off) { mN.ledARGB = a; mN.ledOnMS = on; mN.ledOffMS = off; if (on != 0 || off != 0) mN.flags |= FLAG_SHOW_LIGHTS; return this; }
        @Deprecated public Builder setDefaults(int d) { mN.defaults = d; return this; }
        @Deprecated public Builder setPriority(int p) { mN.priority = p; return this; }
        public Builder setFlag(int m, boolean v) { mN.flags = v ? mN.flags | m : mN.flags & ~m; return this; }
        public Builder setOngoing(boolean o) { return setFlag(FLAG_ONGOING_EVENT, o); }
        public Builder setOnlyAlertOnce(boolean o) { return setFlag(FLAG_ONLY_ALERT_ONCE, o); }
        public Builder setAutoCancel(boolean a) { return setFlag(FLAG_AUTO_CANCEL, a); }
        public Builder setLocalOnly(boolean l) { return setFlag(FLAG_LOCAL_ONLY, l); }
        public Builder setGroupSummary(boolean s) { return setFlag(FLAG_GROUP_SUMMARY, s); }
        public Builder setColorized(boolean c) { return extra(EXTRA_COLORIZED, c); }
        public Builder setColor(int c) { mN.color = c == COLOR_DEFAULT ? c : c | 0xff000000; return this; }
        public Builder setCategory(String c) { mN.category = c; return this; }
        @Deprecated public Builder addPerson(String p) { return addPerson(new Person.Builder().setUri(p).build()); }
        public Builder addPerson(Person p) { mPersonList.add(p); return this; }
        public Builder setGroup(String g) { mN.mGroupKey = g; return this; }
        public Builder setSortKey(String k) { mN.mSortKey = k; return this; }
        public Builder setChannelId(String c) { mN.mChannelId = c; return this; }
        @Deprecated public Builder setChannel(java.lang.String p0) { return setChannelId(p0); }
        public Builder setTimeoutAfter(long t) { mN.mTimeout = t; return this; }
        @Deprecated public Builder setTimeout(long p0) { return setTimeoutAfter(p0); }
        public Builder setShortcutId(String s) { mN.mShortcutId = s; return this; }
        public Builder setLocusId(android.content.LocusId l) { mN.mLocusId = l; return this; }
        public Builder setBadgeIconType(int t) { mN.mBadgeIcon = t; return this; }
        public Builder setGroupAlertBehavior(int b) { mN.mGroupAlertBehavior = b; return this; }
        public Builder setBubbleMetadata(BubbleMetadata d) { mN.mBubbleMetadata = d; return this; }
        public Builder setAllowSystemGeneratedContextualActions(boolean b) { mN.mAllowSystemGeneratedContextualActions = b; return this; }
        public Builder setForegroundServiceBehavior(int b) { mN.mFgsDeferBehavior = b; return this; }
        public Builder setHideSmartReplies(boolean p0) { return extra(EXTRA_HIDE_SMART_REPLIES, p0); }
        public Builder setShowRemoteInputSpinner(boolean p0) { return extra(EXTRA_SHOW_REMOTE_INPUT_SPINNER, p0); }
        /** The app's own extras, apart from what the builder's setters write: null leaves them, and is nothing to add. */
        public Builder addExtras(Bundle b) { if (b != null) mUserExtras.putAll(b); return this; }
        public Builder setExtras(Bundle b) { if (b != null) mUserExtras = b; return this; }
        public Bundle getExtras() { return mUserExtras; }
        @Deprecated public Builder addAction(int i, CharSequence t, PendingIntent p) { return addAction(new Action(i, safeCharSequence(t), p)); }
        public Builder addAction(Action a) { if (a != null) mActions.add(a); return this; }
        public Builder setActions(Action... a) { mActions.clear(); if (a != null) for (Action x : a) addAction(x); return this; }
        public Builder setStyle(Style s) {
            if (mStyle == s) return this;
            mStyle = s;
            if (s == null) { mN.extras.remove(EXTRA_TEMPLATE); return this; }
            s.setBuilder(this);
            mN.extras.putString(EXTRA_TEMPLATE, s.getClass().getName());
            return this;
        }
        public Style getStyle() { return mStyle; }
        public Builder setVisibility(int v) { mN.visibility = v; return this; }
        public Builder setPublicVersion(Notification p) { mN.publicVersion = p == null ? null : p.clone(); return this; }
        public Builder extend(Extender e) { if (e != null) e.extend(this); return this; }
        /**
         * The notification, the same one each time: the app's extras with the builder's own over them, the buttons and people as
         * arrays and lists, and what its style writes. An app of before Android 7 finds views in it too, and may set them.
         */
        public Notification build() {
            Bundle all = new Bundle(mUserExtras);
            all.putAll(mN.extras);
            mN.extras = all;
            mN.creationTime = System.currentTimeMillis();
            if (mContext != null) addFieldsFromContext(mContext, mN);
            buildUnstyled();
            if (mStyle != null) {
                mStyle.reduceImageSizes(mContext);
                mStyle.purgeResources();
                mStyle.validate(mContext);
                mStyle.buildStyled(mN);
            }
            if (target(mContext) < 24 && (mStyle == null || !mStyle.displayCustomViewInline())) {
                mN.contentView = createContentView();
                mN.bigContentView = createBigContentView();
                mN.headsUpContentView = createHeadsUpContentView();
            }
            if ((mN.defaults & DEFAULT_LIGHTS) != 0) mN.flags |= FLAG_SHOW_LIGHTS;
            mN.allPendingIntents = null;
            return mN;
        }
        @Deprecated public Notification getNotification() { return build(); }
        public android.app.Notification buildInto(android.app.Notification p0) { build().cloneInto(p0, true); return p0; }
        public android.app.Notification buildUnstyled() {
            if (!mActions.isEmpty()) mN.actions = mActions.toArray(new Action[0]);
            if (!mPersonList.isEmpty()) mN.extras.putParcelableArrayList(EXTRA_PEOPLE_LIST, mPersonList);
            if (mN.containsCustomViews()) mN.extras.putBoolean(EXTRA_CONTAINS_CUSTOM_VIEW, true);
            return mN;
        }
        /*
         * A builder of what a notification already has: Google Play services' notifications called setChannelId on what it gave
         * and their thread ended in a NullPointerException while it gave null (Transit on a Lumia 650, 0.1.0.683).
         */
        public static android.app.Notification.Builder recoverBuilder(android.content.Context p0, android.app.Notification p1) { return new Builder(p0, p1); }
        /* The view Android's builder makes of its own template has here the two lines of a list's row: a title and a text. */
        private android.widget.RemoteViews template() { return new android.widget.RemoteViews(mContext != null ? mContext.getPackageName() : "android", android.R.layout.simple_list_item_2); }
        private android.widget.RemoteViews opened(android.widget.RemoteViews own) { return own != null ? own : mStyle != null || !mActions.isEmpty() ? template() : null; }
        public android.widget.RemoteViews createContentView() { return mN.contentView != null ? mN.contentView : template(); }
        public android.widget.RemoteViews createBigContentView() { return opened(mN.bigContentView); }
        public android.widget.RemoteViews createHeadsUpContentView() { return opened(mN.headsUpContentView); }
        /** No sound and no vibration: the group's others alert, or its summary. */
        public android.app.Notification.Builder setSilent(boolean p0) {
            if (!p0) return this;
            setGroupAlertBehavior(mN.isGroupSummary() ? GROUP_ALERT_CHILDREN : GROUP_ALERT_SUMMARY);
            setVibrate(null).setSound(null).setDefaults(mN.defaults & ~(DEFAULT_SOUND | DEFAULT_VIBRATE));
            return android.text.TextUtils.isEmpty(mN.mGroupKey) ? setGroup(GROUP_KEY_SILENT) : this;
        }
        // ---- generated by tools/compat/fillmembers.py (Builder): the platform's members this class does not write (signatures only)
        public static final java.lang.String EXTRA_REBUILD_BIG_CONTENT_VIEW_ACTION_COUNT = "android.rebuild.bigViewActionCount";
        public static final java.lang.String EXTRA_REBUILD_CONTENT_VIEW_ACTION_COUNT = "android.rebuild.contentViewActionCount";
        public static final java.lang.String EXTRA_REBUILD_HEADS_UP_CONTENT_VIEW_ACTION_COUNT = "android.rebuild.hudViewActionCount";
        public static int ensureButtonFillContrast(int p0, int p1) { return 0; }
        public static int getContentMarginTop(android.content.Context p0, int p1) { return 0; }
        public static java.lang.Integer getFullLengthSpanColor(java.lang.CharSequence p0) { return null; }
        public static boolean isColorDark(int p0) { return false; }
        public static void makeHeaderExpanded(android.widget.RemoteViews p0) {}
        public static android.app.Notification maybeCloneStrippedForDelivery(android.app.Notification p0) { return p0; }
        public android.widget.RemoteViews createCompactHeadsUpContentView() { return null; }
        public java.lang.CharSequence ensureColorSpanContrastOrStripStyling(java.lang.CharSequence p0, int p1) { return p0; }
        public int getBackgroundColor(boolean p0) { return 0; }
        public android.app.Notification.Colors getColors(boolean p0) { return null; }
        public java.lang.CharSequence getHeadsUpStatusBarText(boolean p0) { return null; }
        public int getSmallIconColor(boolean p0) { return 0; }
        public java.lang.String loadHeaderAppName() { return null; }
        public android.widget.RemoteViews makeLowPriorityContentView(boolean p0) { return null; }
        public android.widget.RemoteViews makeNotificationGroupHeader() { return null; }
        public android.widget.RemoteViews makePublicContentView(boolean p0) { return null; }
        public android.app.Notification.Builder setHasSummarizedContent(boolean p0) { return this; }
        public android.app.Notification.Builder setRequestPromotedOngoing(boolean p0) { return this; }
        public android.app.Notification.Builder setShortCriticalText(java.lang.String p0) { return this; }
        public android.app.Notification.Builder setSummarizedContent(java.lang.CharSequence p0) { return this; }
        public boolean usesStandardHeader() { return false; }
        public boolean usesTemplate() { return false; }
        // ---- end of generated members (Builder)
    }
    // ---- platform API stubs (tools/compat/genstubs.py)
    public interface Extender {
        android.app.Notification.Builder extend(android.app.Notification.Builder p0);
    }
    // ---- generated by tools/compat/fillmembers.py: the platform's members this class does not write (signatures only)
    public static android.media.AudioAttributes AUDIO_ATTRIBUTES_DEFAULT = new android.media.AudioAttributes.Builder().setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION).build();
    public static final java.lang.String CATEGORY_CAR_EMERGENCY = "car_emergency";
    public static final java.lang.String CATEGORY_CAR_INFORMATION = "car_information";
    public static final java.lang.String CATEGORY_CAR_WARNING = "car_warning";
    public static final java.lang.String CATEGORY_LOCATION_SHARING = "location_sharing";
    public static final java.lang.String CATEGORY_MISSED_CALL = "missed_call";
    public static final java.lang.String CATEGORY_STOPWATCH = "stopwatch";
    public static final java.lang.String CATEGORY_VOICEMAIL = "voicemail";
    public static final java.lang.String CATEGORY_WORKOUT = "workout";
    public static final int COLOR_INVALID = 1;
    public static final java.lang.String EXTRA_ALLOW_DURING_SETUP = "android.allowDuringSetup";
    public static final java.lang.String EXTRA_ANSWER_COLOR = "android.answerColor";
    public static final java.lang.String EXTRA_ANSWER_INTENT = "android.answerIntent";
    public static final java.lang.String EXTRA_APP_SUMMARIZATION = "android.app.extra.app_summarization";
    public static final java.lang.String EXTRA_AUDIO_CONTENTS_URI = "android.audioContents";
    public static final java.lang.String EXTRA_BACKGROUND_IMAGE_URI = "android.backgroundImageUri";
    public static final java.lang.String EXTRA_BUILDER_APPLICATION_INFO = "android.appInfo";
    public static final java.lang.String EXTRA_CALL_IS_VIDEO = "android.callIsVideo";
    public static final java.lang.String EXTRA_CALL_PERSON = "android.callPerson";
    public static final java.lang.String EXTRA_CALL_TYPE = "android.callType";
    public static final java.lang.String EXTRA_CHANNEL_GROUP_ID = "android.intent.extra.CHANNEL_GROUP_ID";
    public static final java.lang.String EXTRA_CHRONOMETER_COUNT_DOWN = "android.chronometerCountDown";
    public static final java.lang.String EXTRA_COLORIZED = "android.colorized";
    public static final java.lang.String EXTRA_COMPACT_ACTIONS = "android.compactActions";
    public static final java.lang.String EXTRA_CONTAINS_CUSTOM_VIEW = "android.contains.customView";
    public static final java.lang.String EXTRA_CONTAINS_SUMMARIZATION = "android.app.extra.contains_summarization";
    public static final java.lang.String EXTRA_CONVERSATION_ICON = "android.conversationIcon";
    public static final java.lang.String EXTRA_CONVERSATION_TITLE = "android.conversationTitle";
    public static final java.lang.String EXTRA_CONVERSATION_UNREAD_MESSAGE_COUNT = "android.conversationUnreadMessageCount";
    public static final java.lang.String EXTRA_DECLINE_COLOR = "android.declineColor";
    public static final java.lang.String EXTRA_DECLINE_INTENT = "android.declineIntent";
    public static final java.lang.String EXTRA_FOREGROUND_APPS = "android.foregroundApps";
    public static final java.lang.String EXTRA_HANG_UP_INTENT = "android.hangUpIntent";
    public static final java.lang.String EXTRA_HIDE_SMART_REPLIES = "android.hideSmartReplies";
    public static final java.lang.String EXTRA_HIDE_STATUS_BAR_NOTIFICATION = "android.hideStatusBarNotification";
    public static final java.lang.String EXTRA_HISTORIC_MESSAGES = "android.messages.historic";
    public static final java.lang.String EXTRA_INFO_TEXT = "android.infoText";
    public static final java.lang.String EXTRA_IS_GROUP_CONVERSATION = "android.isGroupConversation";
    public static final java.lang.String EXTRA_LARGE_ICON = "android.largeIcon";
    public static final java.lang.String EXTRA_LARGE_ICON_BIG = "android.largeIcon.big";
    public static final java.lang.String EXTRA_MEDIA_REMOTE_DEVICE = "android.mediaRemoteDevice";
    public static final java.lang.String EXTRA_MEDIA_REMOTE_ICON = "android.mediaRemoteIcon";
    public static final java.lang.String EXTRA_MEDIA_REMOTE_INTENT = "android.mediaRemoteIntent";
    public static final java.lang.String EXTRA_MEDIA_SESSION = "android.mediaSession";
    public static final java.lang.String EXTRA_MESSAGES = "android.messages";
    public static final java.lang.String EXTRA_MESSAGING_PERSON = "android.messagingUser";
    public static final java.lang.String EXTRA_NOTIFICATION_TAG = "android.intent.extra.NOTIFICATION_TAG";
    public static final java.lang.String EXTRA_PEOPLE = "android.people";
    public static final java.lang.String EXTRA_PEOPLE_LIST = "android.people.list";
    public static final java.lang.String EXTRA_PICTURE = "android.picture";
    public static final java.lang.String EXTRA_PICTURE_CONTENT_DESCRIPTION = "android.pictureContentDescription";
    public static final java.lang.String EXTRA_PICTURE_ICON = "android.pictureIcon";
    public static final java.lang.String EXTRA_PREFER_SMALL_ICON = "android.app.preferSmallIcon";
    public static final java.lang.String EXTRA_PROGRESS_END_ICON = "android.progressEndIcon";
    public static final java.lang.String EXTRA_PROGRESS_INDETERMINATE = "android.progressIndeterminate";
    public static final java.lang.String EXTRA_PROGRESS_POINTS = "android.progressPoints";
    public static final java.lang.String EXTRA_PROGRESS_SEGMENTS = "android.progressSegments";
    public static final java.lang.String EXTRA_PROGRESS_START_ICON = "android.progressStartIcon";
    public static final java.lang.String EXTRA_PROGRESS_TRACKER_ICON = "android.progressTrackerIcon";
    public static final java.lang.String EXTRA_REDUCED_IMAGES = "android.reduced.images";
    public static final java.lang.String EXTRA_REMOTE_INPUT_DRAFT = "android.remoteInputDraft";
    public static final java.lang.String EXTRA_REMOTE_INPUT_HISTORY = "android.remoteInputHistory";
    public static final java.lang.String EXTRA_REMOTE_INPUT_HISTORY_ITEMS = "android.remoteInputHistoryItems";
    public static final java.lang.String EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing";
    public static final java.lang.String EXTRA_SELF_DISPLAY_NAME = "android.selfDisplayName";
    public static final java.lang.String EXTRA_SHORT_CRITICAL_TEXT = "android.shortCriticalText";
    public static final java.lang.String EXTRA_SHOW_BIG_PICTURE_WHEN_COLLAPSED = "android.showBigPictureWhenCollapsed";
    public static final java.lang.String EXTRA_SHOW_CHRONOMETER = "android.showChronometer";
    public static final java.lang.String EXTRA_SHOW_REMOTE_INPUT_SPINNER = "android.remoteInputSpinner";
    public static final java.lang.String EXTRA_SHOW_WHEN = "android.showWhen";
    public static final java.lang.String EXTRA_SMALL_ICON = "android.icon";
    public static final java.lang.String EXTRA_STYLED_BY_PROGRESS = "android.styledByProgress";
    public static final java.lang.String EXTRA_SUBSTITUTE_APP_NAME = "android.substName";
    public static final java.lang.String EXTRA_SUMMARIZED_CONTENT = "android.summarization";
    public static final java.lang.String EXTRA_SUMMARY_TEXT = "android.summaryText";
    public static final java.lang.String EXTRA_TEMPLATE = "android.template";
    public static final java.lang.String EXTRA_TEXT_LINES = "android.textLines";
    public static final java.lang.String EXTRA_TITLE_BIG = "android.title.big";
    public static final java.lang.String EXTRA_VERIFICATION_ICON = "android.verificationIcon";
    public static final java.lang.String EXTRA_VERIFICATION_TEXT = "android.verificationText";
    public static final int FLAG_AUTOGROUP_SUMMARY = 1024;
    public static final int FLAG_BUBBLE = 4096;
    public static final int FLAG_CAN_COLORIZE = 2048;
    public static final int FLAG_FSI_REQUESTED_BUT_DENIED = 16384;
    public static final int FLAG_LIFETIME_EXTENDED_BY_DIRECT_REPLY = 65536;
    public static final int FLAG_NO_DISMISS = 8192;
    public static final int FLAG_PROMOTED_ONGOING = 262144;
    public static final int FLAG_SILENT = 131072;
    public static final int FLAG_USER_INITIATED_JOB = 32768;
    public static final java.lang.String GROUP_KEY_SILENT = "silent";
    public static final int MAX_ACTION_BUTTONS = 3;
    public static final int PROGRESS_STATE_COMPLETE = 2;
    public static final int PROGRESS_STATE_NONE = 0;
    public static final int PROGRESS_STATE_ONGOING = 1;
    public static android.os.IBinder processAllowlistToken;
    public static java.util.function.LongSupplier sElapsedRealtimeClock;
    public android.util.ArraySet allPendingIntents;
    public long creationTime;
    public android.widget.RemoteViews tickerView;
    /*
     * Into a parcel and out of one: the notification itself is in the parcel's table (megler.Parcels), and who reads it has one of
     * its own, with the same. writeToParcel was the interface's own, which writes nothing, and this constructor made an empty
     * one: an AIDL stub of the app's that is handed a notification (AndroidX's INotificationSideChannel) had one of no title.
     */
    public void writeToParcel(android.os.Parcel p, int flags) { megler.Parcels.write(p, this); }
    public Notification(android.os.Parcel p) {
        Object kept = p.readValue(null);
        if (kept instanceof Notification) ((Notification) kept).cloneInto(this, true);
    }
    @Override public Notification clone() { Notification that = new Notification(); cloneInto(that, true); return that; }
    /** This one's fields into `that`, its extras and buttons as its own; `heavy` false leaves its pictures and views out. */
    public void cloneInto(Notification that, boolean heavy) {
        if (that == this) return;
        for (java.lang.reflect.Field f : Notification.class.getDeclaredFields()) {
            if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
            try { f.setAccessible(true); f.set(that, f.get(this)); } catch (IllegalAccessException e) { throw new IllegalStateException(e); }
        }
        if (extras != null) that.extras = new Bundle(extras);
        if (vibrate != null) that.vibrate = vibrate.clone();
        if (actions != null) {
            that.actions = new Action[actions.length];
            for (int i = 0; i < actions.length; i++) if (actions[i] != null) that.actions[i] = actions[i].clone();
        }
        if (publicVersion != null) { that.publicVersion = new Notification(); publicVersion.cloneInto(that.publicVersion, heavy); }
        if (!heavy) that.lightenPayload();
    }
    /** What is large in it goes: its views, its pictures, and every object among its extras but a TV's. */
    public void lightenPayload() {
        contentView = bigContentView = headsUpContentView = tickerView = null;
        mLargeIcon = null;
        largeIcon = null;
        if (extras != null) for (String key : extras.keySet().toArray(new String[0])) {
            Object v = EXTRA_TV.equals(key) ? null : extras.get(key);
            if (v instanceof android.os.Parcelable || v instanceof android.os.Parcelable[] || v instanceof android.util.SparseArray || v instanceof java.util.ArrayList) extras.remove(key);
        }
    }
    /** Whose it is: the package of the context it was built with (Android's own do it as they build and post one). */
    public static void addFieldsFromContext(android.content.Context p0, android.app.Notification p1) { addFieldsFromContext(p0.getApplicationInfo(), p1); }
    public static void addFieldsFromContext(android.content.pm.ApplicationInfo p0, android.app.Notification p1) { p1.extras.putParcelable(EXTRA_BUILDER_APPLICATION_INFO, p0); }
    public static boolean areActionsVisiblyDifferent(android.app.Notification p0, android.app.Notification p1) { return false; }
    public static boolean areIconsDifferent(android.app.Notification p0, android.app.Notification p1) { return false; }
    public static boolean areRemoteViewsChanged(android.app.Notification.Builder p0, android.app.Notification.Builder p1) { return false; }
    public static boolean areStyledNotificationsVisiblyDifferent(android.app.Notification.Builder p0, android.app.Notification.Builder p1) { return false; }
    public static android.graphics.Bitmap getProfileBadge(android.content.Context p0) { return null; }
    public void dumpDebug(android.util.proto.ProtoOutputStream p0, long p1) {}
    public void fixSilentGroup() {}
    public android.os.IBinder getAllowlistToken() { return null; }
    public int getProgressState() { return 0; }
    public java.lang.String getShortCriticalText() { return null; }
    public java.lang.CharSequence getSummarizedContent() { return null; }
    public boolean hasAppProvidedWhen() { return false; }
    public boolean hasCompletedProgress() { return false; }
    public boolean hasPromotableCharacteristics() { return false; }
    public boolean hasPromotableStyle() { return false; }
    public boolean hasSummarizedContent() { return false; }
    public boolean isPromotedOngoing() { return false; }
    public boolean isRequestPromotedOngoing() { return false; }
    public boolean isSilent() { return false; }
    public java.lang.String loadHeaderAppName(android.content.Context p0) { return null; }
    public void overrideAllowlistToken(android.os.IBinder p0) {}
    // ---- end of generated members
    /** What a car's screen is told, in the extras: a colour, a picture and a conversation not read yet. */
    public static final class CarExtender implements android.app.Notification.Extender {
        private android.graphics.Bitmap mLargeIcon; private UnreadConversation mUnreadConversation; private int mColor;
        public CarExtender() {}
        public CarExtender(android.app.Notification p0) {
            Bundle b = p0.extras == null ? null : p0.extras.getBundle(EXTRA_CAR);
            if (b == null) return;
            mLargeIcon = b.getParcelable("large_icon", android.graphics.Bitmap.class);
            mColor = b.getInt("app_color", COLOR_DEFAULT);
            mUnreadConversation = UnreadConversation.read(b.getBundle("car_conversation"));
        }
        @Override public android.app.Notification.Builder extend(android.app.Notification.Builder p0) {
            Bundle b = new Bundle();
            if (mLargeIcon != null) b.putParcelable("large_icon", mLargeIcon);
            if (mColor != COLOR_DEFAULT) b.putInt("app_color", mColor);
            if (mUnreadConversation != null) b.putBundle("car_conversation", mUnreadConversation.bundle());
            p0.getExtras().putBundle(EXTRA_CAR, b);
            return p0;
        }
        public int getColor() { return mColor; }
        public android.graphics.Bitmap getLargeIcon() { return mLargeIcon; }
        public android.app.Notification.CarExtender.UnreadConversation getUnreadConversation() { return mUnreadConversation; }
        public android.app.Notification.CarExtender setColor(int p0) { mColor = p0; return this; }
        public android.app.Notification.CarExtender setLargeIcon(android.graphics.Bitmap p0) { mLargeIcon = p0; return this; }
        public android.app.Notification.CarExtender setUnreadConversation(android.app.Notification.CarExtender.UnreadConversation p0) { mUnreadConversation = p0; return this; }
        public static class Builder {
            private final java.util.ArrayList<String> mMessages = new java.util.ArrayList<>();
            private final String mParticipant; private RemoteInput mRemoteInput; private PendingIntent mReadPendingIntent, mReplyPendingIntent; private long mLatestTimestamp;
            public Builder(java.lang.String p0) { mParticipant = p0; }
            public android.app.Notification.CarExtender.Builder addMessage(java.lang.String p0) { mMessages.add(p0); return this; }
            public android.app.Notification.CarExtender.Builder setLatestTimestamp(long p0) { mLatestTimestamp = p0; return this; }
            public android.app.Notification.CarExtender.Builder setReadPendingIntent(android.app.PendingIntent p0) { mReadPendingIntent = p0; return this; }
            public android.app.Notification.CarExtender.Builder setReplyAction(android.app.PendingIntent p0, android.app.RemoteInput p1) { mReplyPendingIntent = p0; mRemoteInput = p1; return this; }
            public android.app.Notification.CarExtender.UnreadConversation build() {
                return new UnreadConversation(mMessages.toArray(new String[0]), mRemoteInput, mReplyPendingIntent, mReadPendingIntent, new String[] { mParticipant }, mLatestTimestamp);
            }
        }
        public static class UnreadConversation {
            private final String[] mMessages, mParticipants; private final RemoteInput mRemoteInput; private final PendingIntent mReplyPendingIntent, mReadPendingIntent; private final long mLatestTimestamp;
            UnreadConversation(String[] messages, RemoteInput input, PendingIntent reply, PendingIntent read, String[] participants, long latest) {
                mMessages = messages; mRemoteInput = input; mReplyPendingIntent = reply; mReadPendingIntent = read; mParticipants = participants; mLatestTimestamp = latest;
            }
            public long getLatestTimestamp() { return mLatestTimestamp; }
            public java.lang.String[] getMessages() { return mMessages; }
            public java.lang.String getParticipant() { return mParticipants.length > 0 ? mParticipants[0] : null; }
            public java.lang.String[] getParticipants() { return mParticipants; }
            public android.app.PendingIntent getReadPendingIntent() { return mReadPendingIntent; }
            public android.app.RemoteInput getRemoteInput() { return mRemoteInput; }
            public android.app.PendingIntent getReplyPendingIntent() { return mReplyPendingIntent; }
            Bundle bundle() {
                Bundle b = new Bundle();
                android.os.Parcelable[] messages = new android.os.Parcelable[mMessages.length];
                for (int i = 0; i < messages.length; i++) {
                    Bundle m = new Bundle();
                    m.putString("text", mMessages[i]);
                    m.putString("author", mParticipants.length > 1 ? mParticipants[0] : null);
                    messages[i] = m;
                }
                b.putParcelableArray("messages", messages);
                if (mRemoteInput != null) b.putParcelable("remote_input", mRemoteInput);
                b.putParcelable("on_reply", mReplyPendingIntent);
                b.putParcelable("on_read", mReadPendingIntent);
                b.putStringArray("participants", mParticipants);
                b.putLong("timestamp", mLatestTimestamp);
                return b;
            }
            static UnreadConversation read(Bundle b) {
                String[] of = b == null ? null : b.getStringArray("participants");
                if (of == null || of.length != 1) return null;
                android.os.Parcelable[] a = b.getParcelableArray("messages");
                String[] messages = a == null ? null : new String[a.length];
                for (int i = 0; a != null && i < a.length; i++) {
                    messages[i] = a[i] instanceof Bundle ? ((Bundle) a[i]).getString("text") : null;
                    if (messages[i] == null) return null;
                }
                return new UnreadConversation(messages, b.getParcelable("remote_input", RemoteInput.class), b.getParcelable("on_reply", PendingIntent.class), b.getParcelable("on_read", PendingIntent.class), of, b.getLong("timestamp"));
            }
        }
    }
    // ---- generated by tools/compat/genstubs.py: the platform's nested classes this class does not write
    public static class Colors {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public Colors() {}
        public int getBackgroundColor() { return (meglerProps.get("BackgroundColor") instanceof Integer ? (Integer) meglerProps.get("BackgroundColor") : 0); }
        public int getContrastColor() { return (meglerProps.get("ContrastColor") instanceof Integer ? (Integer) meglerProps.get("ContrastColor") : 0); }
        public int getErrorColor() { return (meglerProps.get("ErrorColor") instanceof Integer ? (Integer) meglerProps.get("ErrorColor") : 0); }
        public int getOnTertiaryAccentTextColor() { return (meglerProps.get("OnTertiaryAccentTextColor") instanceof Integer ? (Integer) meglerProps.get("OnTertiaryAccentTextColor") : 0); }
        public int getOnTertiaryFixedAccentTextColor() { return (meglerProps.get("OnTertiaryFixedAccentTextColor") instanceof Integer ? (Integer) meglerProps.get("OnTertiaryFixedAccentTextColor") : 0); }
        public int getPrimaryAccentColor() { return (meglerProps.get("PrimaryAccentColor") instanceof Integer ? (Integer) meglerProps.get("PrimaryAccentColor") : 0); }
        public int getPrimaryTextColor() { return (meglerProps.get("PrimaryTextColor") instanceof Integer ? (Integer) meglerProps.get("PrimaryTextColor") : 0); }
        public int getProtectionColor() { return (meglerProps.get("ProtectionColor") instanceof Integer ? (Integer) meglerProps.get("ProtectionColor") : 0); }
        public int getRippleAlpha() { return (meglerProps.get("RippleAlpha") instanceof Integer ? (Integer) meglerProps.get("RippleAlpha") : 0); }
        public int getSecondaryAccentColor() { return (meglerProps.get("SecondaryAccentColor") instanceof Integer ? (Integer) meglerProps.get("SecondaryAccentColor") : 0); }
        public int getSecondaryTextColor() { return (meglerProps.get("SecondaryTextColor") instanceof Integer ? (Integer) meglerProps.get("SecondaryTextColor") : 0); }
        public int getSemanticRedContainerHighColor() { return (meglerProps.get("SemanticRedContainerHighColor") instanceof Integer ? (Integer) meglerProps.get("SemanticRedContainerHighColor") : 0); }
        public int getTertiaryAccentColor() { return (meglerProps.get("TertiaryAccentColor") instanceof Integer ? (Integer) meglerProps.get("TertiaryAccentColor") : 0); }
        public int getTertiaryFixedDimAccentColor() { return (meglerProps.get("TertiaryFixedDimAccentColor") instanceof Integer ? (Integer) meglerProps.get("TertiaryFixedDimAccentColor") : 0); }
        public void resolvePalette(android.content.Context p0, int p1, boolean p2, boolean p3) {}
    }
    public static class DecoratedMediaCustomViewStyle extends android.app.Notification.MediaStyle {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public DecoratedMediaCustomViewStyle() { super(); }
        public boolean areNotificationsVisiblyDifferent(android.app.Notification.Style p0) { return false; }
        public boolean displayCustomViewInline() { return true; }
        public android.widget.RemoteViews makeContentView() { return null; }
        public android.widget.RemoteViews makeExpandedContentView() { return null; }
        public android.widget.RemoteViews makeHeadsUpContentView() { return null; }
    }
    public static final class Metric {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public Metric(android.app.Notification.Metric.MetricValue p0, java.lang.CharSequence p1) {}
        public java.lang.CharSequence getLabel() { return (java.lang.CharSequence) meglerProps.get("Label"); }
        public android.app.Notification.Metric.MetricValue getValue() { return (android.app.Notification.Metric.MetricValue) meglerProps.get("Value"); }
        Metric() { this((android.app.Notification.Metric.MetricValue) null, (java.lang.CharSequence) null); }
        public static final class FixedDate extends android.app.Notification.Metric.MetricValue {
            private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
            public static final int FORMAT_AUTOMATIC = 0;
            public static final int FORMAT_LONG_DATE = 1;
            public static final int FORMAT_SHORT_DATE = 2;
            public FixedDate(java.time.LocalDate p0) { super(); }
            public FixedDate(java.time.LocalDate p0, int p1) { super(); }
            public int getFormat() { return (meglerProps.get("Format") instanceof Integer ? (Integer) meglerProps.get("Format") : 0); }
            public java.time.LocalDate getValue() { return (java.time.LocalDate) meglerProps.get("Value"); }
            public void toBundle(android.os.Bundle p0) {}
            public android.app.Notification.Metric.MetricValue.ValueString toValueString(android.content.Context p0) { return null; }
            FixedDate() { this((java.time.LocalDate) null); }
        }
        public static final class FixedFloat extends android.app.Notification.Metric.MetricValue {
            private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
            public static final int DEFAULT_MAX_FRACTION_DIGITS = 2;
            public static final int DEFAULT_MIN_FRACTION_DIGITS = 0;
            public FixedFloat(float p0) { super(); }
            public FixedFloat(float p0, java.lang.CharSequence p1) { super(); }
            public FixedFloat(float p0, java.lang.CharSequence p1, int p2, int p3) { super(); }
            public int getMaxFractionDigits() { return (meglerProps.get("MaxFractionDigits") instanceof Integer ? (Integer) meglerProps.get("MaxFractionDigits") : 0); }
            public int getMinFractionDigits() { return (meglerProps.get("MinFractionDigits") instanceof Integer ? (Integer) meglerProps.get("MinFractionDigits") : 0); }
            public java.lang.CharSequence getUnit() { return (java.lang.CharSequence) meglerProps.get("Unit"); }
            public float getValue() { return (meglerProps.get("Value") instanceof Float ? (Float) meglerProps.get("Value") : 0f); }
            public void toBundle(android.os.Bundle p0) {}
            public android.app.Notification.Metric.MetricValue.ValueString toValueString(android.content.Context p0) { return null; }
            FixedFloat() { this((float) 0f); }
        }
        public static final class FixedInt extends android.app.Notification.Metric.MetricValue {
            private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
            public FixedInt(int p0) { super(); }
            public FixedInt(int p0, java.lang.CharSequence p1) { super(); }
            public java.lang.CharSequence getUnit() { return (java.lang.CharSequence) meglerProps.get("Unit"); }
            public int getValue() { return (meglerProps.get("Value") instanceof Integer ? (Integer) meglerProps.get("Value") : 0); }
            public void toBundle(android.os.Bundle p0) {}
            public android.app.Notification.Metric.MetricValue.ValueString toValueString(android.content.Context p0) { return null; }
            FixedInt() { this((int) 0); }
        }
        public static final class FixedString extends android.app.Notification.Metric.MetricValue {
            private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
            public FixedString(java.lang.CharSequence p0) { super(); }
            public FixedString(java.lang.CharSequence p0, java.lang.CharSequence p1) { super(); }
            public java.lang.CharSequence getUnit() { return (java.lang.CharSequence) meglerProps.get("Unit"); }
            public java.lang.CharSequence getValue() { return (java.lang.CharSequence) meglerProps.get("Value"); }
            public void toBundle(android.os.Bundle p0) {}
            public android.app.Notification.Metric.MetricValue.ValueString toValueString(android.content.Context p0) { return null; }
            FixedString() { this((java.lang.CharSequence) null); }
        }
        public static final class FixedTime extends android.app.Notification.Metric.MetricValue {
            private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
            public FixedTime(java.time.LocalTime p0) { super(); }
            public java.time.LocalTime getValue() { return (java.time.LocalTime) meglerProps.get("Value"); }
            public void toBundle(android.os.Bundle p0) {}
            public android.app.Notification.Metric.MetricValue.ValueString toValueString(android.content.Context p0) { return null; }
            FixedTime() { this((java.time.LocalTime) null); }
        }
        public static abstract class MetricValue {
            private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
            protected abstract void toBundle(android.os.Bundle p0);
            public abstract android.app.Notification.Metric.MetricValue.ValueString toValueString(android.content.Context p0);
            protected MetricValue() {}
            public static final class ValueString {
                private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
                public ValueString(java.lang.String p0) {}
                public ValueString(java.lang.String p0, java.lang.String p1) {}
                public java.lang.String subtext() { return null; }
                public java.lang.String text() { return null; }
                ValueString() { this((java.lang.String) null); }
            }
        }
        public static final class TimeDifference extends android.app.Notification.Metric.MetricValue {
            private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
            public static final int FORMAT_ADAPTIVE = 1;
            public static final int FORMAT_CHRONOMETER = 2;
            public static android.app.Notification.Metric.TimeDifference forPausedStopwatch(java.time.Duration p0, int p1) { return new TimeDifference(); }
            public static android.app.Notification.Metric.TimeDifference forPausedTimer(java.time.Duration p0, int p1) { return new TimeDifference(); }
            public static android.app.Notification.Metric.TimeDifference forStopwatch(long p0, int p1) { return new TimeDifference(); }
            public static android.app.Notification.Metric.TimeDifference forStopwatch(java.time.Instant p0, int p1) { return new TimeDifference(); }
            public static android.app.Notification.Metric.TimeDifference forTimer(long p0, int p1) { return new TimeDifference(); }
            public static android.app.Notification.Metric.TimeDifference forTimer(java.time.Instant p0, int p1) { return new TimeDifference(); }
            public int getFormat() { return (meglerProps.get("Format") instanceof Integer ? (Integer) meglerProps.get("Format") : 0); }
            public java.time.Duration getPausedDuration() { return (java.time.Duration) meglerProps.get("PausedDuration"); }
            public java.lang.Long getZeroElapsedRealtime() { return (java.lang.Long) meglerProps.get("ZeroElapsedRealtime"); }
            public java.time.Instant getZeroTime() { return (java.time.Instant) meglerProps.get("ZeroTime"); }
            public boolean isStopwatch() { return (meglerProps.get("Stopwatch") instanceof Boolean ? (Boolean) meglerProps.get("Stopwatch") : false); }
            public boolean isTimer() { return (meglerProps.get("Timer") instanceof Boolean ? (Boolean) meglerProps.get("Timer") : false); }
            public void toBundle(android.os.Bundle p0) {}
            public android.app.Notification.Metric.MetricValue.ValueString toValueString(android.content.Context p0) { return null; }
            protected TimeDifference() { super(); }
        }
    }
    public static final class MetricStyle extends android.app.Notification.Style {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public MetricStyle() { super(); }
        public void addExtras(android.os.Bundle p0) {}
        public android.app.Notification.MetricStyle addMetric(android.app.Notification.Metric p0) { return this; }
        public boolean areNotificationsVisiblyDifferent(android.app.Notification.Style p0) { return false; }
        public boolean displayCustomViewInline() { return false; }
        public java.util.List getMetrics() { return (meglerProps.get("Metrics") != null ? (java.util.List) meglerProps.get("Metrics") : new java.util.ArrayList()); }
        public android.widget.RemoteViews makeContentView() { return null; }
        public android.widget.RemoteViews makeExpandedContentView() { return null; }
        public android.widget.RemoteViews makeHeadsUpContentView() { return null; }
        public void restoreFromExtras(android.os.Bundle p0) {}
        public android.app.Notification.MetricStyle setMetrics(java.util.List p0) { meglerProps.put("Metrics", p0); return this; }
        public void validate(android.content.Context p0) {}
    }
    public static class ProgressStyle extends android.app.Notification.Style {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public ProgressStyle() { super(); }
        public static java.util.ArrayList getProgressPointsAsBundleList(java.util.List p0) { return new java.util.ArrayList(); }
        public static java.util.List getProgressPointsFromBundleList(java.util.List p0) { return new java.util.ArrayList(); }
        public static java.util.ArrayList getProgressSegmentsAsBundleList(java.util.List p0) { return new java.util.ArrayList(); }
        public static java.util.List getProgressSegmentsFromBundleList(java.util.List p0) { return new java.util.ArrayList(); }
        public static int sanitizeProgressColor(int p0, int p1, int p2) { return 0; }
        public void addExtras(android.os.Bundle p0) {}
        public android.app.Notification.ProgressStyle addProgressPoint(android.app.Notification.ProgressStyle.Point p0) { return this; }
        public android.app.Notification.ProgressStyle addProgressSegment(android.app.Notification.ProgressStyle.Segment p0) { return this; }
        public boolean areNotificationsVisiblyDifferent(android.app.Notification.Style p0) { return false; }
        public boolean displayCustomViewInline() { return false; }
        public int getProgress() { return (meglerProps.get("Progress") instanceof Integer ? (Integer) meglerProps.get("Progress") : 0); }
        public android.graphics.drawable.Icon getProgressEndIcon() { return (android.graphics.drawable.Icon) meglerProps.get("ProgressEndIcon"); }
        public int getProgressMax() { return (meglerProps.get("ProgressMax") instanceof Integer ? (Integer) meglerProps.get("ProgressMax") : 0); }
        public java.util.List getProgressPoints() { return (meglerProps.get("ProgressPoints") != null ? (java.util.List) meglerProps.get("ProgressPoints") : new java.util.ArrayList()); }
        public java.util.List getProgressSegments() { return (meglerProps.get("ProgressSegments") != null ? (java.util.List) meglerProps.get("ProgressSegments") : new java.util.ArrayList()); }
        public android.graphics.drawable.Icon getProgressStartIcon() { return (android.graphics.drawable.Icon) meglerProps.get("ProgressStartIcon"); }
        public android.graphics.drawable.Icon getProgressTrackerIcon() { return (android.graphics.drawable.Icon) meglerProps.get("ProgressTrackerIcon"); }
        public boolean isProgressIndeterminate() { return (meglerProps.get("ProgressIndeterminate") instanceof Boolean ? (Boolean) meglerProps.get("ProgressIndeterminate") : false); }
        public boolean isStyledByProgress() { return (meglerProps.get("StyledByProgress") instanceof Boolean ? (Boolean) meglerProps.get("StyledByProgress") : false); }
        public android.widget.RemoteViews makeContentView() { return null; }
        public android.widget.RemoteViews makeExpandedContentView() { return null; }
        public android.widget.RemoteViews makeHeadsUpContentView() { return null; }
        public void purgeResources() {}
        public void reduceImageSizes(android.content.Context p0) {}
        protected void restoreFromExtras(android.os.Bundle p0) {}
        public android.app.Notification.ProgressStyle setProgress(int p0) { meglerProps.put("Progress", Integer.valueOf(p0)); return this; }
        public android.app.Notification.ProgressStyle setProgressEndIcon(android.graphics.drawable.Icon p0) { meglerProps.put("ProgressEndIcon", p0); return this; }
        public android.app.Notification.ProgressStyle setProgressIndeterminate(boolean p0) { meglerProps.put("ProgressIndeterminate", Boolean.valueOf(p0)); return this; }
        public android.app.Notification.ProgressStyle setProgressPoints(java.util.List p0) { meglerProps.put("ProgressPoints", p0); return this; }
        public android.app.Notification.ProgressStyle setProgressSegments(java.util.List p0) { meglerProps.put("ProgressSegments", p0); return this; }
        public android.app.Notification.ProgressStyle setProgressStartIcon(android.graphics.drawable.Icon p0) { meglerProps.put("ProgressStartIcon", p0); return this; }
        public android.app.Notification.ProgressStyle setProgressTrackerIcon(android.graphics.drawable.Icon p0) { meglerProps.put("ProgressTrackerIcon", p0); return this; }
        public android.app.Notification.ProgressStyle setStyledByProgress(boolean p0) { meglerProps.put("StyledByProgress", Boolean.valueOf(p0)); return this; }
        public static final class Point {
            private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
            public Point(int p0) {}
            public int getColor() { return (meglerProps.get("Color") instanceof Integer ? (Integer) meglerProps.get("Color") : 0); }
            public int getId() { return (meglerProps.get("Id") instanceof Integer ? (Integer) meglerProps.get("Id") : 0); }
            public int getPosition() { return (meglerProps.get("Position") instanceof Integer ? (Integer) meglerProps.get("Position") : 0); }
            public android.app.Notification.ProgressStyle.Point setColor(int p0) { meglerProps.put("Color", Integer.valueOf(p0)); return this; }
            public android.app.Notification.ProgressStyle.Point setId(int p0) { meglerProps.put("Id", Integer.valueOf(p0)); return this; }
            Point() { this((int) 0); }
        }
        public static final class Segment {
            private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
            public Segment(int p0) {}
            public int getColor() { return (meglerProps.get("Color") instanceof Integer ? (Integer) meglerProps.get("Color") : 0); }
            public int getId() { return (meglerProps.get("Id") instanceof Integer ? (Integer) meglerProps.get("Id") : 0); }
            public int getLength() { return (meglerProps.get("Length") instanceof Integer ? (Integer) meglerProps.get("Length") : 0); }
            public android.app.Notification.ProgressStyle.Segment setColor(int p0) { meglerProps.put("Color", Integer.valueOf(p0)); return this; }
            public android.app.Notification.ProgressStyle.Segment setId(int p0) { meglerProps.put("Id", Integer.valueOf(p0)); return this; }
            Segment() { this((int) 0); }
        }
    }
    // ---- end of generated nested classes
    /** What a television is told, in the extras. */
    public static final class TvExtender implements android.app.Notification.Extender {
        private int mFlags = 1; private String mChannelId; private PendingIntent mContentIntent, mDeleteIntent; private boolean mSuppressShowOverApps;
        public TvExtender() {}
        public TvExtender(android.app.Notification p0) {
            Bundle b = p0.extras == null ? null : p0.extras.getBundle(EXTRA_TV);
            if (b == null) return;
            mFlags = b.getInt("flags"); mChannelId = b.getString("channel_id"); mSuppressShowOverApps = b.getBoolean("suppressShowOverApps");
            mContentIntent = b.getParcelable("content_intent", PendingIntent.class); mDeleteIntent = b.getParcelable("delete_intent", PendingIntent.class);
        }
        @Override public android.app.Notification.Builder extend(android.app.Notification.Builder p0) {
            Bundle b = new Bundle();
            b.putInt("flags", mFlags);
            b.putString("channel_id", mChannelId);
            b.putBoolean("suppressShowOverApps", mSuppressShowOverApps);
            if (mContentIntent != null) b.putParcelable("content_intent", mContentIntent);
            if (mDeleteIntent != null) b.putParcelable("delete_intent", mDeleteIntent);
            p0.getExtras().putBundle(EXTRA_TV, b);
            return p0;
        }
        public java.lang.String getChannel() { return mChannelId; }
        public java.lang.String getChannelId() { return mChannelId; }
        public android.app.PendingIntent getContentIntent() { return mContentIntent; }
        public android.app.PendingIntent getDeleteIntent() { return mDeleteIntent; }
        public boolean getSuppressShowOverApps() { return mSuppressShowOverApps; }
        public boolean isAvailableOnTv() { return (mFlags & 1) != 0; }
        public boolean isSuppressShowOverApps() { return mSuppressShowOverApps; }
        public android.app.Notification.TvExtender setChannel(java.lang.String p0) { mChannelId = p0; return this; }
        public android.app.Notification.TvExtender setChannelId(java.lang.String p0) { mChannelId = p0; return this; }
        public android.app.Notification.TvExtender setContentIntent(android.app.PendingIntent p0) { mContentIntent = p0; return this; }
        public android.app.Notification.TvExtender setDeleteIntent(android.app.PendingIntent p0) { mDeleteIntent = p0; return this; }
        public android.app.Notification.TvExtender setSuppressShowOverApps(boolean p0) { mSuppressShowOverApps = p0; return this; }
    }
    /** What a watch is told, in the extras: buttons and pages of its own, a picture behind them, how it is laid out. */
    public static final class WearableExtender implements android.app.Notification.Extender {
        public static final int SCREEN_TIMEOUT_LONG = -1;
        public static final int SCREEN_TIMEOUT_SHORT = 0;
        public static final int SIZE_DEFAULT = 0;
        public static final int SIZE_FULL_SCREEN = 5;
        public static final int SIZE_LARGE = 4;
        public static final int SIZE_MEDIUM = 3;
        public static final int SIZE_SMALL = 2;
        public static final int SIZE_XSMALL = 1;
        public static final int UNSET_ACTION_INDEX = -1;
        private static final int OFFLINE = 1, HIDE_ICON = 2, BACKGROUND_ONLY = 4, SCROLL_BOTTOM = 8, NO_CLIPPING = 16, AMBIENT = 32, LAUNCHES = 64;
        private java.util.ArrayList<Action> mActions = new java.util.ArrayList<>(); private java.util.ArrayList<Notification> mPages = new java.util.ArrayList<>();
        private int mFlags = OFFLINE, mContentIcon, mContentIconGravity = android.view.Gravity.END, mContentActionIndex = UNSET_ACTION_INDEX, mCustomSizePreset, mCustomContentHeight,
            mGravity = android.view.Gravity.BOTTOM, mHintScreenTimeout;
        private PendingIntent mDisplayIntent; private android.graphics.Bitmap mBackground; private String mDismissalId, mBridgeTag;
        public WearableExtender() {}
        public WearableExtender(android.app.Notification p0) {
            Bundle b = p0.extras == null ? null : p0.extras.getBundle(EXTRA_WEARABLE);
            if (b == null) return;
            java.util.ArrayList<Action> actions = b.getParcelableArrayList("actions");
            if (actions != null) mActions.addAll(actions);
            android.os.Parcelable[] pages = b.getParcelableArray("pages");
            if (pages != null) for (android.os.Parcelable p : pages) if (p instanceof Notification) mPages.add((Notification) p);
            mFlags = b.getInt("flags", OFFLINE);
            mDisplayIntent = b.getParcelable("displayIntent", PendingIntent.class);
            mBackground = b.getParcelable("background", android.graphics.Bitmap.class);
            mContentIcon = b.getInt("contentIcon");
            mContentIconGravity = b.getInt("contentIconGravity", android.view.Gravity.END);
            mContentActionIndex = b.getInt("contentActionIndex", UNSET_ACTION_INDEX);
            mCustomSizePreset = b.getInt("customSizePreset", SIZE_DEFAULT);
            mCustomContentHeight = b.getInt("customContentHeight");
            mGravity = b.getInt("gravity", android.view.Gravity.BOTTOM);
            mHintScreenTimeout = b.getInt("hintScreenTimeout");
            mDismissalId = b.getString("dismissalId");
            mBridgeTag = b.getString("bridgeTag");
        }
        @Override public android.app.Notification.Builder extend(android.app.Notification.Builder p0) {
            Bundle b = new Bundle();
            if (!mActions.isEmpty()) b.putParcelableArrayList("actions", mActions);
            if (mFlags != OFFLINE) b.putInt("flags", mFlags);
            if (mDisplayIntent != null) b.putParcelable("displayIntent", mDisplayIntent);
            if (!mPages.isEmpty()) b.putParcelableArray("pages", mPages.toArray(new Notification[0]));
            if (mBackground != null) b.putParcelable("background", mBackground);
            if (mContentIcon != 0) b.putInt("contentIcon", mContentIcon);
            if (mContentIconGravity != android.view.Gravity.END) b.putInt("contentIconGravity", mContentIconGravity);
            if (mContentActionIndex != UNSET_ACTION_INDEX) b.putInt("contentActionIndex", mContentActionIndex);
            if (mCustomSizePreset != SIZE_DEFAULT) b.putInt("customSizePreset", mCustomSizePreset);
            if (mCustomContentHeight != 0) b.putInt("customContentHeight", mCustomContentHeight);
            if (mGravity != android.view.Gravity.BOTTOM) b.putInt("gravity", mGravity);
            if (mHintScreenTimeout != 0) b.putInt("hintScreenTimeout", mHintScreenTimeout);
            if (mDismissalId != null) b.putString("dismissalId", mDismissalId);
            if (mBridgeTag != null) b.putString("bridgeTag", mBridgeTag);
            p0.getExtras().putBundle(EXTRA_WEARABLE, b);
            return p0;
        }
        @Override public android.app.Notification.WearableExtender clone() {
            WearableExtender w = new WearableExtender();
            w.mActions = new java.util.ArrayList<>(mActions); w.mPages = new java.util.ArrayList<>(mPages); w.mFlags = mFlags; w.mContentIcon = mContentIcon;
            w.mContentIconGravity = mContentIconGravity; w.mContentActionIndex = mContentActionIndex; w.mCustomSizePreset = mCustomSizePreset; w.mCustomContentHeight = mCustomContentHeight;
            w.mGravity = mGravity; w.mHintScreenTimeout = mHintScreenTimeout; w.mDisplayIntent = mDisplayIntent; w.mBackground = mBackground; w.mDismissalId = mDismissalId; w.mBridgeTag = mBridgeTag;
            return w;
        }
        private boolean flag(int f) { return (mFlags & f) != 0; }
        private WearableExtender set(int f, boolean on) { mFlags = on ? mFlags | f : mFlags & ~f; return this; }
        public android.app.Notification.WearableExtender addAction(android.app.Notification.Action p0) { mActions.add(p0); return this; }
        @SuppressWarnings("unchecked") public android.app.Notification.WearableExtender addActions(java.util.List p0) { mActions.addAll(p0); return this; }
        public android.app.Notification.WearableExtender clearActions() { mActions.clear(); return this; }
        public java.util.List getActions() { return mActions; }
        public android.app.Notification.WearableExtender addPage(android.app.Notification p0) { mPages.add(p0); return this; }
        @SuppressWarnings("unchecked") public android.app.Notification.WearableExtender addPages(java.util.List p0) { mPages.addAll(p0); return this; }
        public android.app.Notification.WearableExtender clearPages() { mPages.clear(); return this; }
        public java.util.List getPages() { return mPages; }
        public android.app.PendingIntent getDisplayIntent() { return mDisplayIntent; }
        public android.app.Notification.WearableExtender setDisplayIntent(android.app.PendingIntent p0) { mDisplayIntent = p0; return this; }
        public android.graphics.Bitmap getBackground() { return mBackground; }
        public android.app.Notification.WearableExtender setBackground(android.graphics.Bitmap p0) { mBackground = p0; return this; }
        public int getContentIcon() { return mContentIcon; }
        public android.app.Notification.WearableExtender setContentIcon(int p0) { mContentIcon = p0; return this; }
        public int getContentIconGravity() { return mContentIconGravity; }
        public android.app.Notification.WearableExtender setContentIconGravity(int p0) { mContentIconGravity = p0; return this; }
        public int getContentAction() { return mContentActionIndex; }
        public android.app.Notification.WearableExtender setContentAction(int p0) { mContentActionIndex = p0; return this; }
        public int getCustomSizePreset() { return mCustomSizePreset; }
        public android.app.Notification.WearableExtender setCustomSizePreset(int p0) { mCustomSizePreset = p0; return this; }
        public int getCustomContentHeight() { return mCustomContentHeight; }
        public android.app.Notification.WearableExtender setCustomContentHeight(int p0) { mCustomContentHeight = p0; return this; }
        public int getGravity() { return mGravity; }
        public android.app.Notification.WearableExtender setGravity(int p0) { mGravity = p0; return this; }
        public int getHintScreenTimeout() { return mHintScreenTimeout; }
        public android.app.Notification.WearableExtender setHintScreenTimeout(int p0) { mHintScreenTimeout = p0; return this; }
        public java.lang.String getDismissalId() { return mDismissalId; }
        public android.app.Notification.WearableExtender setDismissalId(java.lang.String p0) { mDismissalId = p0; return this; }
        public java.lang.String getBridgeTag() { return mBridgeTag; }
        public android.app.Notification.WearableExtender setBridgeTag(java.lang.String p0) { mBridgeTag = p0; return this; }
        public boolean getContentIntentAvailableOffline() { return flag(OFFLINE); }
        public android.app.Notification.WearableExtender setContentIntentAvailableOffline(boolean p0) { return set(OFFLINE, p0); }
        public boolean getHintHideIcon() { return flag(HIDE_ICON); }
        public android.app.Notification.WearableExtender setHintHideIcon(boolean p0) { return set(HIDE_ICON, p0); }
        public boolean getHintShowBackgroundOnly() { return flag(BACKGROUND_ONLY); }
        public android.app.Notification.WearableExtender setHintShowBackgroundOnly(boolean p0) { return set(BACKGROUND_ONLY, p0); }
        public boolean getStartScrollBottom() { return flag(SCROLL_BOTTOM); }
        public android.app.Notification.WearableExtender setStartScrollBottom(boolean p0) { return set(SCROLL_BOTTOM, p0); }
        public boolean getHintAvoidBackgroundClipping() { return flag(NO_CLIPPING); }
        public android.app.Notification.WearableExtender setHintAvoidBackgroundClipping(boolean p0) { return set(NO_CLIPPING, p0); }
        public boolean getHintAmbientBigPicture() { return flag(AMBIENT); }
        public android.app.Notification.WearableExtender setHintAmbientBigPicture(boolean p0) { return set(AMBIENT, p0); }
        public boolean getHintContentIntentLaunchesActivity() { return flag(LAUNCHES); }
        public android.app.Notification.WearableExtender setHintContentIntentLaunchesActivity(boolean p0) { return set(LAUNCHES, p0); }
    }
}
