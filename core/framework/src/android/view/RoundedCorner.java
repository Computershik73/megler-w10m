package android.view;

import android.graphics.Point;

/** A corner of the display that is round. */
public final class RoundedCorner implements android.os.Parcelable {
    public static final int POSITION_TOP_LEFT = 0, POSITION_TOP_RIGHT = 1, POSITION_BOTTOM_RIGHT = 2, POSITION_BOTTOM_LEFT = 3;
    private final int mPosition, mRadius;
    private final Point mCenter;
    public RoundedCorner(int position) { this(position, 0, 0, 0); }
    public RoundedCorner(int position, int radius, int centerX, int centerY) { mPosition = position; mRadius = radius; mCenter = new Point(centerX, centerY); }
    public int getPosition() { return mPosition; }
    public int getRadius() { return mRadius; }
    public Point getCenter() { return new Point(mCenter); }
    public boolean isEmpty() { return mRadius == 0 || mCenter.x <= 0 || mCenter.y <= 0; }
    @Override public boolean equals(Object o) { return o instanceof RoundedCorner && mPosition == ((RoundedCorner) o).mPosition && mRadius == ((RoundedCorner) o).mRadius && mCenter.equals(((RoundedCorner) o).mCenter); }
    @Override public int hashCode() { return 31 * (31 * mPosition + mRadius) + mCenter.hashCode(); }
    @Override public String toString() { return "RoundedCorner{position=" + (mPosition == 0 ? "TopLeft" : mPosition == 1 ? "TopRight" : mPosition == 2 ? "BottomRight" : "BottomLeft") + ", radius=" + mRadius + ", center=" + mCenter + '}'; }
    @Override public int describeContents() { return 0; }
    @Override public void writeToParcel(android.os.Parcel p, int flags) { p.writeInt(mPosition); p.writeInt(mRadius); p.writeInt(mCenter.x); p.writeInt(mCenter.y); }
    public static final android.os.Parcelable.Creator<RoundedCorner> CREATOR = new android.os.Parcelable.Creator<RoundedCorner>() {
        @Override public RoundedCorner createFromParcel(android.os.Parcel p) { return new RoundedCorner(p.readInt(), p.readInt(), p.readInt(), p.readInt()); }
        @Override public RoundedCorner[] newArray(int n) { return new RoundedCorner[n]; }
    };
}
