package megler.test.kept;

import android.os.Parcel;
import android.os.Parcelable;

/** An object of the app's own in a state: its class is the app's, and only the app's class loader knows it. */
public class Mark implements Parcelable {
    final int number;
    final String word;
    Mark(int number, String word) { this.number = number; this.word = word; }
    @Override public int describeContents() { return 0; }
    @Override public void writeToParcel(Parcel out, int flags) { out.writeInt(number); out.writeString(word); }
    @Override public String toString() { return number + ":" + word; }
    public static final Parcelable.Creator<Mark> CREATOR = new Parcelable.Creator<Mark>() {
        @Override public Mark createFromParcel(Parcel in) { return new Mark(in.readInt(), in.readString()); }
        @Override public Mark[] newArray(int n) { return new Mark[n]; }
    };
}
