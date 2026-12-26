package megler.test.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.AbstractWindowedCursor;
import android.database.CharArrayBuffer;
import android.database.Cursor;
import android.database.CursorWindow;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.database.sqlite.SQLiteStatement;
import android.os.CancellationSignal;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** What Android's database classes do that is not to be seen in a query's answer: windows, the statements kept, a write-ahead log. */
final class Databases {
    private Databases() {}

    private static String thrown(java.util.concurrent.Callable<?> what) {
        try { return "nothing, but " + what.call(); } catch (Throwable t) { return t.getClass().getSimpleName() + ": " + t.getMessage(); }
    }
    private static long number(SQLiteDatabase db, String sql, String... args) {
        try (Cursor c = db.rawQuery(sql, args)) { return c.moveToFirst() ? c.getLong(0) : -1; }
    }
    private static String text(SQLiteDatabase db, String sql) {
        try (Cursor c = db.rawQuery(sql, null)) { return c.moveToFirst() ? c.getString(0) : "no row"; }
    }

    /** A query's rows are read as they are asked for, a window of 2 MB at a time, and each kind of value as Android gives it. */
    static String windows(Context context) throws Exception {
        context.deleteDatabase("windows.db");
        final StringBuilder said = new StringBuilder();
        try (SQLiteDatabase db = context.openOrCreateDatabase("windows.db", 0, null)) {
            db.execSQL("CREATE TABLE big(id INTEGER PRIMARY KEY, body TEXT)");
            final char[] page = new char[1000];
            java.util.Arrays.fill(page, 'x');
            db.beginTransaction();
            try (SQLiteStatement s = db.compileStatement("INSERT INTO big(body) VALUES(?)")) {
                for (int i = 0; i < 6000; i++) { s.bindString(1, i + new String(page)); s.executeInsert(); }
                db.setTransactionSuccessful();
            } finally { db.endTransaction(); }
            try (Cursor c = db.query("big", null, null, null, null, null, "id")) {
                final int all = c.getCount(), first = ((AbstractWindowedCursor) c).getWindow().getNumRows();
                boolean right = true;
                for (int at : new int[] { 0, 5999, 3000, 1, 5998, 2999 }) right &= c.moveToPosition(at) && c.getInt(0) == at + 1 && c.getString(1).startsWith(at + "x") && c.getString(1).length() == 1000 + String.valueOf(at).length();
                said.append("rows=").append(all).append(" windowed=").append(first > 1000 && first < 3000).append(" right=").append(right);
            }
            // A row that no window holds.
            db.execSQL("CREATE TABLE one(b BLOB)");
            db.execSQL("INSERT INTO one VALUES(zeroblob(3000000))");
            said.append("; too big: ").append(thrown(() -> { try (Cursor c = db.query("one", null, null, null, null, null, null)) { return c.getCount(); } }));
            // The values.
            db.execSQL("CREATE TABLE v(i, r, t, b, n)");
            db.execSQL("INSERT INTO v VALUES(42, 1.25, '0x10', x'6162', NULL)");
            try (Cursor c = db.query("v", null, null, null, null, null, null)) {
                c.moveToFirst();
                said.append("; types=");
                for (int k = 0; k < 5; k++) said.append(c.getType(k));
                said.append(" as text ").append(c.getString(0)).append(',').append(c.getString(1)).append(',').append(c.getString(2)).append(',').append(c.getString(4));
                said.append(" as numbers ").append(c.getLong(1)).append(',').append(c.getLong(2)).append(',').append(c.getDouble(0)).append(',').append(c.getInt(4));
                said.append(" as bytes ").append(c.getBlob(3).length).append(',').append(c.getBlob(2).length).append(',').append(c.getBlob(4));
                final CharArrayBuffer to = new CharArrayBuffer(2);
                c.copyStringToBuffer(2, to);
                said.append(" copied ").append(new String(to.data, 0, to.sizeCopied));
                said.append("; ").append(thrown(() -> c.getString(3)));
                said.append("; ").append(thrown(() -> c.getLong(9)));
            }
            // A window by itself, and through a parcel.
            final CursorWindow w = new CursorWindow("mine");
            w.setNumColumns(2);
            w.allocRow();
            w.putString("\u043f\u0440\u0438\u0432\u0435\u0442 \ud83d\ude00", 0, 0);
            w.putLong(-5, 0, 1);
            final Parcel p = Parcel.obtain();
            w.setStartPosition(7);
            w.writeToParcel(p, 0);
            p.setDataPosition(0);
            final CursorWindow back = CursorWindow.CREATOR.createFromParcel(p);
            said.append("; parcel ").append(back.getStartPosition()).append(' ').append(back.getNumRows()).append(' ').append(back.getString(7, 0).equals(w.getString(7, 0)) && back.getString(7, 0).length() == 9)
                .append(' ').append(back.getLong(7, 1)).append(' ').append(back.allocRow());
            p.recycle();
            w.close();
            back.close();
        }
        return said.toString();
    }

    /** Errors in Android's words, statements kept, what is asked of a long query's cancellation, and a value handed over as a descriptor. */
    static String statements(Context context) throws Exception {
        context.deleteDatabase("statements.db");
        final StringBuilder said = new StringBuilder();
        try (SQLiteDatabase db = context.openOrCreateDatabase("statements.db", 0, null)) {
            db.execSQL("CREATE TABLE t(id INTEGER PRIMARY KEY, name TEXT UNIQUE)");
            final ContentValues v = new ContentValues();
            for (int i = 0; i < 200; i++) { v.put("name", "n" + i); db.insertOrThrow("t", null, v); }
            // (SQLiteDebug, hidden: how often a statement was there already.)
            int hits = 0;
            final Object info = Class.forName("android.database.sqlite.SQLiteDebug").getMethod("getDatabaseInfo").invoke(null);
            for (Object one : (java.util.List<?>) info.getClass().getField("dbStats").get(info))
                if (String.valueOf(one.getClass().getField("dbName").get(one)).endsWith("statements.db")) hits = Math.max(hits, one.getClass().getField("cacheHits").getInt(one));
            said.append("kept=").append(hits >= 199);
            said.append("; ").append(thrown(() -> { v.put("name", "n1"); return db.insertOrThrow("t", null, v); }));
            said.append("; ").append(thrown(() -> db.rawQuery("SELECT * FROM gone", null)));
            said.append("; ").append(thrown(() -> { db.execSQL("SELECT 1"); return "done"; }));
            said.append("; locale=").append(text(db, "SELECT locale FROM android_metadata").equals(java.util.Locale.getDefault().toString()));
            // A migration as apps have them: a table made anew under its old name while a view names it.
            db.execSQL("CREATE TABLE old(a); ");
            db.execSQL("CREATE VIEW of_old AS SELECT a FROM old");
            db.execSQL("CREATE TABLE new_old(a, b)");
            db.execSQL("DROP TABLE old");
            said.append("; renamed: ").append(thrown(() -> { db.execSQL("ALTER TABLE new_old RENAME TO old"); return number(db, "SELECT count(*) FROM of_old"); }));
            // A query that would take minutes, called off.
            final CancellationSignal off = new CancellationSignal();
            final Thread by = new Thread(() -> { SystemClock.sleep(200); off.cancel(); });
            by.start();
            final long from = SystemClock.uptimeMillis();
            final String called = thrown(() -> { try (Cursor c = db.rawQuery("WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 2000000000) SELECT count(*) FROM n", null, off)) { return c.getCount(); } });
            by.join();
            said.append("; called off: ").append(called.replaceAll(":.*", "")).append(' ').append(SystemClock.uptimeMillis() - from < 5000);
            try (SQLiteStatement s = db.compileStatement("SELECT x'010203'"); ParcelFileDescriptor fd = s.simpleQueryForBlobFileDescriptor(); java.io.FileInputStream in = new java.io.FileInputStream(fd.getFileDescriptor())) {
                said.append("; blob ").append(fd.getStatSize()).append(' ').append(in.read()).append(in.read()).append(in.read()).append(in.read());
            }
        }
        return said.toString();
    }

    /** A write-ahead log: a transaction under way on one thread keeps no other from reading, and a commit does not wait for the disk. */
    static String log(Context context) throws Exception {
        context.deleteDatabase("log.db");
        final StringBuilder said = new StringBuilder();
        try (SQLiteDatabase db = context.openOrCreateDatabase("log.db", Context.MODE_ENABLE_WRITE_AHEAD_LOGGING, null)) {
            db.execSQL("CREATE TABLE t(n)");
            db.execSQL("INSERT INTO t VALUES(1)");
            said.append(db.isWriteAheadLoggingEnabled()).append(' ').append(text(db, "PRAGMA journal_mode")).append(' ').append(number(db, "PRAGMA synchronous"));
            final CountDownLatch written = new CountDownLatch(1), end = new CountDownLatch(1);
            final Thread writer = new Thread(() -> {
                db.beginTransactionNonExclusive();
                try {
                    db.execSQL("INSERT INTO t VALUES(2)");
                    written.countDown();
                    end.await(20, TimeUnit.SECONDS);
                    db.setTransactionSuccessful();
                } catch (InterruptedException e) {
                } finally { db.endTransaction(); }
            }, "writer");
            writer.start();
            written.await(20, TimeUnit.SECONDS);
            final long from = SystemClock.uptimeMillis();
            final long meanwhile = number(db, "SELECT count(*) FROM t");
            said.append("; meanwhile ").append(meanwhile).append(' ').append(SystemClock.uptimeMillis() - from < 5000);
            end.countDown();
            writer.join();
            said.append("; after ").append(number(db, "SELECT count(*) FROM t"));
            said.append("; file beside: ").append(new java.io.File(db.getPath() + "-wal").length() > 0);
        }
        said.append("; closed: ").append(context.getDatabasePath("log.db-wal").exists());
        // Opened with no log, it is the rollback journal's again.
        try (SQLiteDatabase db = context.openOrCreateDatabase("log.db", 0, null)) {
            said.append("; ").append(db.isWriteAheadLoggingEnabled()).append(' ').append(text(db, "PRAGMA journal_mode").equals("wal")).append(' ').append(number(db, "SELECT count(*) FROM t"));
            // What is open twice: one who writes, and one who may only read.
            db.enableWriteAheadLogging();
            try (SQLiteDatabase reader = SQLiteDatabase.openDatabase(db.getPath(), null, SQLiteDatabase.OPEN_READONLY)) {
                said.append("; twice ").append(number(reader, "SELECT count(*) FROM t"));
                db.execSQL("INSERT INTO t VALUES(3)");
                said.append(' ').append(number(reader, "SELECT count(*) FROM t")).append(' ').append(thrown(() -> { reader.execSQL("DELETE FROM t"); return "deleted"; }).replaceAll(":.*", ""));
            }
        }
        context.deleteDatabase("log.db");
        return said.toString();
    }
}
