package android.app;

import android.graphics.Rect;
import android.util.Rational;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** What an app says of its picture in picture. */
public final class PictureInPictureParams implements android.os.Parcelable {
    private Rational mRatio, mExpanded;
    private List<RemoteAction> mActions;
    private RemoteAction mClose;
    private Rect mFrom;
    private Boolean mAuto, mSeamless;
    private CharSequence mTitle, mSubtitle;
    public PictureInPictureParams() {}
    public PictureInPictureParams(PictureInPictureParams o) { copyOnlySet(o); }
    public static class Builder {
        private final PictureInPictureParams mAll;
        public Builder() { mAll = new PictureInPictureParams(); }
        public Builder(PictureInPictureParams from) { mAll = new PictureInPictureParams(from); }
        public Builder setAspectRatio(Rational r) { mAll.mRatio = r; return this; }
        public Builder setExpandedAspectRatio(Rational r) { mAll.mExpanded = r; return this; }
        public Builder setActions(List<RemoteAction> a) { mAll.mActions = a != null ? new ArrayList<>(a) : null; return this; }
        public Builder setCloseAction(RemoteAction a) { mAll.mClose = a; return this; }
        public Builder setSourceRectHint(Rect r) { mAll.mFrom = r != null ? new Rect(r) : null; return this; }
        public Builder setAutoEnterEnabled(boolean a) { mAll.mAuto = a; return this; }
        public Builder setSeamlessResizeEnabled(boolean s) { mAll.mSeamless = s; return this; }
        public Builder setTitle(CharSequence t) { mAll.mTitle = t; return this; }
        public Builder setSubtitle(CharSequence t) { mAll.mSubtitle = t; return this; }
        public PictureInPictureParams build() { return new PictureInPictureParams(mAll); }
    }
    public void copyOnlySet(PictureInPictureParams o) {
        if (o.mRatio != null) mRatio = o.mRatio;
        if (o.mExpanded != null) mExpanded = o.mExpanded;
        if (o.mActions != null) mActions = o.mActions;
        if (o.mClose != null) mClose = o.mClose;
        if (o.mFrom != null) mFrom = new Rect(o.mFrom);
        if (o.mAuto != null) mAuto = o.mAuto;
        if (o.mSeamless != null) mSeamless = o.mSeamless;
        if (o.mTitle != null) mTitle = o.mTitle;
        if (o.mSubtitle != null) mSubtitle = o.mSubtitle;
    }
    public Rational getAspectRatio() { return mRatio; }
    public float getAspectRatioFloat() { return mRatio != null ? mRatio.floatValue() : 0; }
    public Rational getExpandedAspectRatio() { return mExpanded; }
    public float getExpandedAspectRatioFloat() { return mExpanded != null ? mExpanded.floatValue() : 0; }
    public List<RemoteAction> getActions() { return mActions != null ? mActions : new ArrayList<>(); }
    public RemoteAction getCloseAction() { return mClose; }
    public Rect getSourceRectHint() { return mFrom; }
    public CharSequence getTitle() { return mTitle; }
    public CharSequence getSubtitle() { return mSubtitle; }
    public boolean hasSetAspectRatio() { return mRatio != null; }
    public boolean hasSetExpandedAspectRatio() { return mExpanded != null; }
    public boolean hasSetActions() { return mActions != null; }
    public boolean hasSetCloseAction() { return mClose != null; }
    public boolean hasSourceBoundsHint() { return mFrom != null && !mFrom.isEmpty(); }
    public boolean hasSetTitle() { return mTitle != null; }
    public boolean hasSetSubtitle() { return mSubtitle != null; }
    public boolean isAutoEnterEnabled() { return mAuto != null && mAuto; }
    public boolean isSeamlessResizeEnabled() { return mSeamless == null || mSeamless; }
    public boolean isLaunchIntoPip() { return false; }
    public boolean empty() { return mRatio == null && mExpanded == null && mActions == null && mClose == null && mFrom == null && mAuto == null && mSeamless == null && mTitle == null && mSubtitle == null; }
    public void truncateActions(int most) { if (mActions != null) mActions = mActions.subList(0, Math.min(mActions.size(), most)); }
    public static boolean isSameAspectRatio(Rect r, Rational ratio) { return Math.abs((float) r.width() / r.height() - ratio.floatValue()) <= 0.01f; }
    @Override public boolean equals(Object x) {
        if (!(x instanceof PictureInPictureParams)) return false;
        final PictureInPictureParams o = (PictureInPictureParams) x;
        return Objects.equals(mRatio, o.mRatio) && Objects.equals(mExpanded, o.mExpanded) && Objects.equals(mActions, o.mActions) && Objects.equals(mClose, o.mClose) && Objects.equals(mFrom, o.mFrom)
            && Objects.equals(mAuto, o.mAuto) && Objects.equals(mSeamless, o.mSeamless) && Objects.equals(mTitle, o.mTitle) && Objects.equals(mSubtitle, o.mSubtitle);
    }
    @Override public int hashCode() { return Objects.hash(mRatio, mExpanded, mActions, mClose, mFrom, mAuto, mSeamless, mTitle, mSubtitle); }
    @Override public int describeContents() { return 0; }
    /* (Itself in a Parcel, of this process's objects.) */
    public static final android.os.Parcelable.Creator CREATOR = megler.Parcels.kept(PictureInPictureParams.class);
    @Override public void writeToParcel(android.os.Parcel p, int flags) { megler.Parcels.write(p, this); }
}
