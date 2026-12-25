// Overlay of core/framework/gen-src/android/media/MediaDescription.java (tools/build-framework.sh).
// It differs in what it writes into a parcel: its fields, in Android's order, not itself as an object. What else the generated
// class did it does too; its text and what it equals are Android's.
//
// Why. The items of a MediaBrowserService go through a parcel inside the app: androidx's MediaBrowserServiceCompat writes its own
// items (flags, then this) and has the platform's MediaBrowser.MediaItem read them.
package android.media;

import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.Parcel;
import android.os.Parcelable;
import android.text.TextUtils;

public class MediaDescription implements Parcelable {
    public static final long BT_FOLDER_TYPE_ALBUMS = 2L;
    public static final long BT_FOLDER_TYPE_ARTISTS = 3L;
    public static final long BT_FOLDER_TYPE_GENRES = 4L;
    public static final long BT_FOLDER_TYPE_MIXED = 0L;
    public static final long BT_FOLDER_TYPE_PLAYLISTS = 5L;
    public static final long BT_FOLDER_TYPE_TITLES = 1L;
    public static final long BT_FOLDER_TYPE_YEARS = 6L;
    public static final String EXTRA_BT_FOLDER_TYPE = "android.media.extra.BT_FOLDER_TYPE";

    private final String mMediaId;
    private final CharSequence mTitle, mSubtitle, mDescription;
    private final Bitmap mIcon;
    private final Uri mIconUri, mMediaUri;
    private final Bundle mExtras;

    private MediaDescription(String mediaId, CharSequence title, CharSequence subtitle, CharSequence description, Bitmap icon, Uri iconUri, Bundle extras, Uri mediaUri) {
        mMediaId = mediaId;
        mTitle = title;
        mSubtitle = subtitle;
        mDescription = description;
        mIcon = icon;
        mIconUri = iconUri;
        mExtras = extras;
        mMediaUri = mediaUri;
    }
    private MediaDescription(Parcel in) {
        mMediaId = in.readString();
        mTitle = in.readCharSequence();
        mSubtitle = in.readCharSequence();
        mDescription = in.readCharSequence();
        mIcon = in.readParcelable(null);
        mIconUri = in.readParcelable(null);
        mExtras = in.readBundle();
        mMediaUri = in.readParcelable(null);
    }

    public String getMediaId() { return mMediaId; }
    public CharSequence getTitle() { return mTitle; }
    public CharSequence getSubtitle() { return mSubtitle; }
    public CharSequence getDescription() { return mDescription; }
    public Bitmap getIconBitmap() { return mIcon; }
    public Uri getIconUri() { return mIconUri; }
    public Bundle getExtras() { return mExtras; }
    public Uri getMediaUri() { return mMediaUri; }

    @Override public int describeContents() { return 0; }
    @Override public void writeToParcel(Parcel out, int flags) {
        out.writeString(mMediaId);
        out.writeCharSequence(mTitle);
        out.writeCharSequence(mSubtitle);
        out.writeCharSequence(mDescription);
        out.writeParcelable(mIcon, flags);
        out.writeParcelable(mIconUri, flags);
        out.writeBundle(mExtras);
        out.writeParcelable(mMediaUri, flags);
    }
    public static final Parcelable.Creator<MediaDescription> CREATOR = new Parcelable.Creator<MediaDescription>() {
        @Override public MediaDescription createFromParcel(Parcel in) { return new MediaDescription(in); }
        @Override public MediaDescription[] newArray(int n) { return new MediaDescription[n]; }
    };

    /** (By what is read of it, as Android's: its title, subtitle and description.) */
    @Override public boolean equals(Object o) {
        if (!(o instanceof MediaDescription)) return false;
        MediaDescription d = (MediaDescription) o;
        return text(mTitle, d.mTitle) && text(mSubtitle, d.mSubtitle) && text(mDescription, d.mDescription);
    }
    private static boolean text(CharSequence a, CharSequence b) { return TextUtils.equals(String.valueOf(a), String.valueOf(b)); }
    @Override public int hashCode() { return java.util.Objects.hash(String.valueOf(mTitle), String.valueOf(mSubtitle), String.valueOf(mDescription)); }
    @Override public String toString() { return mTitle + ", " + mSubtitle + ", " + mDescription; }

    public static class Builder {
        private String mMediaId;
        private CharSequence mTitle, mSubtitle, mDescription;
        private Bitmap mIcon;
        private Uri mIconUri, mMediaUri;
        private Bundle mExtras;
        public Builder() {}
        public Builder setMediaId(String id) { mMediaId = id; return this; }
        public Builder setTitle(CharSequence t) { mTitle = t; return this; }
        public Builder setSubtitle(CharSequence t) { mSubtitle = t; return this; }
        public Builder setDescription(CharSequence t) { mDescription = t; return this; }
        public Builder setIconBitmap(Bitmap b) { mIcon = b; return this; }
        public Builder setIconUri(Uri u) { mIconUri = u; return this; }
        public Builder setExtras(Bundle e) { mExtras = e; return this; }
        public Builder setMediaUri(Uri u) { mMediaUri = u; return this; }
        public MediaDescription build() { return new MediaDescription(mMediaId, mTitle, mSubtitle, mDescription, mIcon, mIconUri, mExtras, mMediaUri); }
    }
}
