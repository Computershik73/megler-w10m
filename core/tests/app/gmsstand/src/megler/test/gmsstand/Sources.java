package megler.test.gmsstand;

import android.content.Context;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Parcelable;
import java.lang.reflect.InvocationTargetException;

/**
 * An attribution source (Android 12's AttributionSource: by reflection, these apps are compiled against Android 10's) that a
 * caller sends of himself: written itself, as a Parcelable, and in a bundle. The callee holds each against who calls, as
 * Android's services do, and gives it back with one of its own.
 */
final class Sources {
    private Sources() {}

    static Parcelable of(Context c) throws ReflectiveOperationException { return (Parcelable) Context.class.getMethod("getAttributionSource").invoke(c); }
    static Object got(Object source, String what) throws ReflectiveOperationException { return source.getClass().getMethod("get" + what).invoke(source); }
    private static Parcelable read(Parcel in) throws ReflectiveOperationException {
        return (Parcelable) ((Parcelable.Creator<?>) Class.forName("android.content.AttributionSource").getField("CREATOR").get(null)).createFromParcel(in);
    }

    /* The callee's side: what is wrong with each of the three ("" where nothing is), the first of them back, and its own. */
    static void asked(Context c, Parcel data, Parcel reply) {
        try {
            Parcelable first = read(data), second = data.readParcelable(Context.class.getClassLoader());
            Bundle b = data.readBundle(Context.class.getClassLoader());
            String wrong = "";
            for (Object s : new Object[] { first, second, b.getParcelable("source") }) for (String check : new String[] { "enforceCallingUid", "enforceCallingPid" })
                try { s.getClass().getMethod(check).invoke(s); } catch (InvocationTargetException e) { wrong += check + ": " + e.getCause() + "; "; }
            reply.writeString(wrong);
            first.writeToParcel(reply, 0);
            reply.writeParcelable(of(c), 0);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    /* The caller's: null, or what is wrong; `theirUid` the callee's uid as the caller knows it. */
    static String ask(Context c, IBinder b, String theirPackage, int theirUid) throws Exception {
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        try {
            Parcelable mine = of(c);
            Bundle in = new Bundle();
            in.putParcelable("source", mine);
            mine.writeToParcel(d, 0);
            d.writeParcelable(mine, 0);
            d.writeBundle(in);
            b.transact(10, d, r, 0);
            String wrong = r.readString();
            if (!"".equals(wrong)) return wrong;
            Parcelable back = read(r), theirs = r.readParcelable(Context.class.getClassLoader());
            if (!mine.equals(back)) return "given back as " + back + " of pid " + got(back, "Pid") + ", sent " + mine + " of pid " + got(mine, "Pid");
            if (!theirPackage.equals(got(theirs, "PackageName")) || !Integer.valueOf(theirUid).equals(got(theirs, "Uid"))) return "theirs is " + theirs + ", their uid " + theirUid;
            return null;
        } finally { d.recycle(); r.recycle(); }
    }
}
