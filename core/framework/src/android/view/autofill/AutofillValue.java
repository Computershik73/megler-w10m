package android.view.autofill;

import android.os.Parcel;
import android.os.Parcelable;
import java.util.Objects;

/** What a field is filled with: a text, whether it is on, which of a list, or a time. (Each was empty, whatever it was made of.) */
public final class AutofillValue implements Parcelable {
    private final int mType;
    private final Object mValue;
    private AutofillValue(int type, Object value) { mType = type; mValue = value; }
    public static AutofillValue forText(CharSequence t) { return t == null ? null : new AutofillValue(1, android.text.TextUtils.stringOrSpannedString(t)); }
    public static AutofillValue forToggle(boolean on) { return new AutofillValue(2, on); }
    public static AutofillValue forList(int which) { return new AutofillValue(3, which); }
    public static AutofillValue forDate(long time) { return new AutofillValue(4, time); }
    private Object is(int type, String what) { if (mType != type) throw new IllegalStateException("value must be a " + what + " value, not type=" + mType); return mValue; }
    public CharSequence getTextValue() { return (CharSequence) is(1, "text"); }
    public boolean getToggleValue() { return (Boolean) is(2, "toggle"); }
    public int getListValue() { return (Integer) is(3, "list"); }
    public long getDateValue() { return (Long) is(4, "date"); }
    public boolean isText() { return mType == 1; }
    public boolean isToggle() { return mType == 2; }
    public boolean isList() { return mType == 3; }
    public boolean isDate() { return mType == 4; }
    public boolean isEmpty() { return isText() && ((CharSequence) mValue).length() == 0; }
    @Override public boolean equals(Object x) {
        if (this == x) return true;
        if (!(x instanceof AutofillValue) || mType != ((AutofillValue) x).mType) return false;
        return isText() ? mValue.toString().equals(((AutofillValue) x).mValue.toString()) : mValue.equals(((AutofillValue) x).mValue);
    }
    @Override public int hashCode() { return mType + mValue.hashCode(); }
    @Override public String toString() { return "[type=" + mType + ", value=" + (isText() ? ((CharSequence) mValue).length() + "_chars" : mValue) + "]"; }
    @Override public int describeContents() { return 0; }
    @Override public void writeToParcel(Parcel p, int flags) {
        p.writeInt(mType);
        if (mType == 1) p.writeCharSequence((CharSequence) mValue);
        else if (mType == 2) p.writeInt((Boolean) mValue ? 1 : 0);
        else if (mType == 3) p.writeInt((Integer) mValue);
        else p.writeLong((Long) mValue);
    }
    public static final Parcelable.Creator<AutofillValue> CREATOR = new Parcelable.Creator<AutofillValue>() {
        @Override public AutofillValue createFromParcel(Parcel p) {
            final int type = p.readInt();
            return new AutofillValue(type, type == 1 ? p.readCharSequence() : type == 2 ? (Object) (p.readInt() != 0) : type == 3 ? (Object) p.readInt() : (Object) p.readLong());
        }
        @Override public AutofillValue[] newArray(int n) { return new AutofillValue[n]; }
    };
}
