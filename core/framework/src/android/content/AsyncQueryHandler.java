package android.content;

import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Message;
import android.util.Log;
import java.lang.ref.WeakReference;

/** What is asked of a content provider on a thread of its own, the answer told on the one that asked. */
public abstract class AsyncQueryHandler extends Handler {
    private static final String TAG = "AsyncQuery";
    private static final int QUERY = 1, INSERT = 2, UPDATE = 3, DELETE = 4;
    private static Looper sLooper;
    private final WeakReference<ContentResolver> mResolver;
    private final Handler mWorker;

    protected static final class WorkerArgs {
        public Uri uri;
        public Handler handler;
        public String[] projection;
        public String selection;
        public String[] selectionArgs;
        public String orderBy;
        public Object result;
        public Object cookie;
        public ContentValues values;
    }
    protected class WorkerHandler extends Handler {
        public WorkerHandler(Looper looper) { super(looper); }
        @Override public void handleMessage(Message msg) {
            final ContentResolver r = mResolver.get();
            if (r == null) return;
            final WorkerArgs a = (WorkerArgs) msg.obj;
            switch (msg.arg1) {
            case QUERY:
                Cursor c;
                try {
                    c = r.query(a.uri, a.projection, a.selection, a.selectionArgs, a.orderBy);
                    /* (Its rows are read here, not when they are first looked at.) */
                    if (c != null) c.getCount();
                } catch (Exception e) {
                    Log.w(TAG, "Exception thrown during handling EVENT_ARG_QUERY", e);
                    c = null;
                }
                a.result = c;
                break;
            case INSERT: a.result = r.insert(a.uri, a.values); break;
            case UPDATE: a.result = r.update(a.uri, a.values, a.selection, a.selectionArgs); break;
            case DELETE: a.result = r.delete(a.uri, a.selection, a.selectionArgs); break;
            }
            final Message reply = a.handler.obtainMessage(msg.what);
            reply.obj = a;
            reply.arg1 = msg.arg1;
            reply.sendToTarget();
        }
    }

    public AsyncQueryHandler(ContentResolver cr) {
        mResolver = new WeakReference<>(cr);
        synchronized (AsyncQueryHandler.class) {
            if (sLooper == null) { final HandlerThread t = new HandlerThread("AsyncQueryWorker"); t.start(); sLooper = t.getLooper(); }
        }
        mWorker = createHandler(sLooper);
    }
    protected Handler createHandler(Looper looper) { return new WorkerHandler(looper); }
    private void ask(int token, int what, Object cookie, Uri uri, String[] projection, ContentValues values, String selection, String[] selectionArgs, String orderBy) {
        final Message m = mWorker.obtainMessage(token);
        final WorkerArgs a = new WorkerArgs();
        a.handler = this;
        a.uri = uri;
        a.projection = projection;
        a.values = values;
        a.selection = selection;
        a.selectionArgs = selectionArgs;
        a.orderBy = orderBy;
        a.cookie = cookie;
        m.arg1 = what;
        m.obj = a;
        mWorker.sendMessage(m);
    }
    public void startQuery(int token, Object cookie, Uri uri, String[] projection, String selection, String[] selectionArgs, String orderBy) { ask(token, QUERY, cookie, uri, projection, null, selection, selectionArgs, orderBy); }
    public final void startInsert(int token, Object cookie, Uri uri, ContentValues initialValues) { ask(token, INSERT, cookie, uri, null, initialValues, null, null, null); }
    public final void startUpdate(int token, Object cookie, Uri uri, ContentValues values, String selection, String[] selectionArgs) { ask(token, UPDATE, cookie, uri, null, values, selection, selectionArgs, null); }
    public final void startDelete(int token, Object cookie, Uri uri, String selection, String[] selectionArgs) { ask(token, DELETE, cookie, uri, null, null, selection, selectionArgs, null); }
    /** (Of what has not begun yet.) */
    public final void cancelOperation(int token) { mWorker.removeMessages(token); }
    protected void onQueryComplete(int token, Object cookie, Cursor cursor) {}
    protected void onInsertComplete(int token, Object cookie, Uri uri) {}
    protected void onUpdateComplete(int token, Object cookie, int result) {}
    protected void onDeleteComplete(int token, Object cookie, int result) {}
    @Override public void handleMessage(Message msg) {
        final WorkerArgs a = (WorkerArgs) msg.obj;
        switch (msg.arg1) {
        case QUERY: onQueryComplete(msg.what, a.cookie, (Cursor) a.result); break;
        case INSERT: onInsertComplete(msg.what, a.cookie, (Uri) a.result); break;
        case UPDATE: onUpdateComplete(msg.what, a.cookie, (Integer) a.result); break;
        case DELETE: onDeleteComplete(msg.what, a.cookie, (Integer) a.result); break;
        }
    }
}
