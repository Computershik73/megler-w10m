package megler.test.ipcshared;

import android.os.Parcel;
import android.os.Parcelable;

/** A Parcelable of the apps' own, which both have, as an app and Google Play services both have those of their client library. */
public class Named implements Parcelable {
    public final String name;
    public Named(String name) { this.name = name; }
    @Override public int describeContents() { return 0; }
    @Override public void writeToParcel(Parcel p, int flags) { p.writeString(name); }
    public static final Creator<Named> CREATOR = new Creator<Named>() {
        @Override public Named createFromParcel(Parcel p) { return new Named(p.readString()); }
        @Override public Named[] newArray(int n) { return new Named[n]; }
    };
}
