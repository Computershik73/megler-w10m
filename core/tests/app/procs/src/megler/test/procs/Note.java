package megler.test.procs;

import android.os.Parcel;
import android.os.Parcelable;

/** An object of a class of the app's that goes among an intent's extras from one of its processes to another (Seen). */
public final class Note implements Parcelable {
    final String text;

    Note(String text) { this.text = text; }

    @Override public int describeContents() { return 0; }
    @Override public void writeToParcel(Parcel p, int flags) { p.writeString(text); }

    public static final Creator<Note> CREATOR = new Creator<Note>() {
        @Override public Note createFromParcel(Parcel p) { return new Note(p.readString()); }
        @Override public Note[] newArray(int n) { return new Note[n]; }
    };
}
