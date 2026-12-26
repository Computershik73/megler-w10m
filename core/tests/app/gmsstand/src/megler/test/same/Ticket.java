package megler.test.same;

import android.os.Bundle;
import android.os.Parcel;
import android.os.Parcelable;

/** What an intent for a screen of the stand-in's holds, of a class of its own. Its client has another class of this name. */
public final class Ticket implements Parcelable {
    /** Another kind of its own: one that is serialized. */
    public static final class Stub implements java.io.Serializable {
        private static final long serialVersionUID = 1;
        public final String word;
        public Stub(String word) { this.word = word; }
    }

    private final String word;
    private final Ticket inner;
    private final Bundle more;
    public Ticket(String word, Ticket inner, Bundle more) { this.word = word; this.inner = inner; this.more = more; }
    private Ticket(Parcel p) {
        word = p.readString();
        inner = p.readParcelable(Ticket.class.getClassLoader());
        more = p.readBundle(Ticket.class.getClassLoader());
    }

    /** One that holds two others, one of them in a bundle. */
    public static Ticket whole() {
        Bundle b = new Bundle();
        b.putParcelable("last", new Ticket("three", null, null));
        b.putInt("n", 3);
        return new Ticket("one", new Ticket("two", null, null), b);
    }
    /** Null where it is as whole() makes it, else what it is. */
    public String wrong() {
        Ticket last = more == null ? null : more.<Ticket>getParcelable("last");
        return "one".equals(word) && inner != null && "two".equals(inner.word) && last != null && "three".equals(last.word) && more.getInt("n") == 3 ? null
            : "a ticket \"" + word + "\" with " + inner + " and " + more;
    }

    @Override public int describeContents() { return 0; }
    @Override public void writeToParcel(Parcel p, int flags) {
        p.writeString(word);
        p.writeParcelable(inner, 0);
        p.writeBundle(more);
    }
    public static final Creator<Ticket> CREATOR = new Creator<Ticket>() {
        @Override public Ticket createFromParcel(Parcel p) { return new Ticket(p); }
        @Override public Ticket[] newArray(int n) { return new Ticket[n]; }
    };
}
