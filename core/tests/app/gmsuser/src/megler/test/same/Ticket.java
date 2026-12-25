package megler.test.same;

import android.os.Parcel;
import android.os.Parcelable;

/** An app's class under a name that Google Play services have for one of theirs, as short names of two apps often meet: nothing of theirs is to be made by it. */
public final class Ticket implements Parcelable {
    public static volatile int made;
    @Override public int describeContents() { return 0; }
    @Override public void writeToParcel(Parcel p, int flags) { p.writeLong(1); }
    public static final Creator<Ticket> CREATOR = new Creator<Ticket>() {
        @Override public Ticket createFromParcel(Parcel p) { made++; p.readLong(); return new Ticket(); }
        @Override public Ticket[] newArray(int n) { return new Ticket[n]; }
    };
}
