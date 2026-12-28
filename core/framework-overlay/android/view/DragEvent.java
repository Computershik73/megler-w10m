// Overlay of core/framework/src/android/view/DragEvent.java (tools/build-framework.sh): Android's class, whose getters all answered nothing.
// What is dragged goes to views of this app alone, in their windows (megler.Drag): there is no surface and no permission handed over with it.
package android.view;

import android.content.ClipData;
import android.content.ClipDescription;
import android.os.Parcel;
import android.os.Parcelable;

public class DragEvent implements Parcelable {
    public static final int ACTION_DRAG_STARTED = 1, ACTION_DRAG_LOCATION = 2, ACTION_DROP = 3, ACTION_DRAG_ENDED = 4, ACTION_DRAG_ENTERED = 5, ACTION_DRAG_EXITED = 6;
    private static final int MAX_RECYCLED = 10;
    private static DragEvent sSpare;
    private static int sSpares;

    int mAction, mFlags;
    float mX, mY, mOffsetX, mOffsetY;
    ClipDescription mClipDescription;
    ClipData mClipData;
    Object mLocalState;
    boolean mDragResult;
    /** A view was asked: one that takes what is dragged is under it. */
    boolean mEventHandlerWasCalled;
    private boolean mRecycled;
    private DragEvent mNext;

    private DragEvent() {}

    /** For megler.Drag. */
    public static DragEvent meglerObtain(int action, float x, float y, Object local, ClipDescription what, ClipData data, int flags, boolean result) {
        DragEvent e;
        synchronized (DragEvent.class) {
            e = sSpare;
            if (e != null) { sSpare = e.mNext; sSpares--; }
        }
        if (e == null) e = new DragEvent();
        e.mRecycled = false;
        e.mNext = null;
        e.mAction = action;
        e.mX = x;
        e.mY = y;
        e.mOffsetX = e.mOffsetY = 0;
        e.mClipDescription = what;
        e.mClipData = data;
        e.mLocalState = local;
        e.mFlags = flags;
        e.mDragResult = result;
        e.mEventHandlerWasCalled = false;
        return e;
    }
    public static DragEvent obtain(DragEvent from) {
        final DragEvent e = meglerObtain(from.mAction, from.mX, from.mY, from.mLocalState, from.mClipDescription, from.mClipData, from.mFlags, from.mDragResult);
        e.mOffsetX = from.mOffsetX;
        e.mOffsetY = from.mOffsetY;
        return e;
    }
    public boolean meglerAsked() { return mEventHandlerWasCalled; }

    public int getAction() { return mAction; }
    public float getX() { return mX; }
    public float getY() { return mY; }
    public float getOffsetX() { return mOffsetX; }
    public float getOffsetY() { return mOffsetY; }
    public ClipData getClipData() { return mClipData; }
    public ClipDescription getClipDescription() { return mClipDescription; }
    public Object getLocalState() { return mLocalState; }
    public boolean getResult() { return mDragResult; }
    public int getDragFlags() { return mFlags; }
    public int getDisplayId() { return 0; }
    public SurfaceControl getDragSurface() { return null; }

    public final void recycle() {
        if (mRecycled) throw new RuntimeException(toString() + " recycled twice!");
        mRecycled = true;
        mClipData = null;
        mClipDescription = null;
        mLocalState = null;
        mEventHandlerWasCalled = false;
        synchronized (DragEvent.class) {
            if (sSpares >= MAX_RECYCLED) return;
            sSpares++;
            mNext = sSpare;
            sSpare = this;
        }
    }
    public static String actionToString(int action) {
        switch (action) {
        case ACTION_DRAG_STARTED: return "ACTION_DRAG_STARTED";
        case ACTION_DRAG_LOCATION: return "ACTION_DRAG_LOCATION";
        case ACTION_DROP: return "ACTION_DROP";
        case ACTION_DRAG_ENDED: return "ACTION_DRAG_ENDED";
        case ACTION_DRAG_ENTERED: return "ACTION_DRAG_ENTERED";
        case ACTION_DRAG_EXITED: return "ACTION_DRAG_EXITED";
        default: return Integer.toString(action);
        }
    }
    @Override public String toString() {
        return "DragEvent{" + Integer.toHexString(System.identityHashCode(this)) + " action=" + mAction + " @ (" + mX + ", " + mY + ") desc=" + mClipDescription + " data=" + mClipData
            + " local=" + mLocalState + " result=" + mDragResult + "}";
    }

    public int describeContents() { return 0; }
    public void writeToParcel(Parcel to, int flags) {
        to.writeInt(mAction);
        to.writeFloat(mX);
        to.writeFloat(mY);
        to.writeFloat(mOffsetX);
        to.writeFloat(mOffsetY);
        to.writeInt(mDragResult ? 1 : 0);
        to.writeInt(mClipData != null ? 1 : 0);
        if (mClipData != null) mClipData.writeToParcel(to, flags);
        to.writeInt(mClipDescription != null ? 1 : 0);
        if (mClipDescription != null) mClipDescription.writeToParcel(to, flags);
        to.writeInt(0);     // no surface
        to.writeInt(0);     // no permissions
    }
    public static final Parcelable.Creator<DragEvent> CREATOR = new Parcelable.Creator<DragEvent>() {
        @Override public DragEvent createFromParcel(Parcel in) {
            final DragEvent e = meglerObtain(in.readInt(), in.readFloat(), in.readFloat(), null, null, null, 0, false);
            e.mOffsetX = in.readFloat();
            e.mOffsetY = in.readFloat();
            e.mDragResult = in.readInt() != 0;
            if (in.readInt() != 0) e.mClipData = ClipData.CREATOR.createFromParcel(in);
            if (in.readInt() != 0) e.mClipDescription = ClipDescription.CREATOR.createFromParcel(in);
            in.readInt();
            in.readInt();
            return e;
        }
        @Override public DragEvent[] newArray(int size) { return new DragEvent[size]; }
    };
}
