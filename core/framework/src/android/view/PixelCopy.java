package android.view;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/**
 * What a window or a surface shows, copied into a bitmap. (It was a signature that did nothing and never called back: an app that had asked
 * for the picture it was to share waited for it for ever.) A window's picture is its views drawn anew; the frames of a SurfaceView that
 * come from a canvas, a camera or a decoder are drawn by the view here and are in it, where Android leaves a hole. A surface's picture is its
 * newest frame of those kinds. Of a frame OpenGL draws there is no copy to be had here: a hole in the window's picture, and the answer
 * that there is no data for the surface's own.
 */
public final class PixelCopy {
    public static final int SUCCESS = 0, ERROR_UNKNOWN = 1, ERROR_TIMEOUT = 2, ERROR_SOURCE_NO_DATA = 3, ERROR_SOURCE_INVALID = 4, ERROR_DESTINATION_INVALID = 5;
    public interface OnPixelCopyFinishedListener { void onPixelCopyFinished(int copyResult); }

    private PixelCopy() {}

    public static void request(SurfaceView source, Bitmap dest, OnPixelCopyFinishedListener listener, Handler listenerThread) { request(source.getHolder().getSurface(), dest, listener, listenerThread); }
    public static void request(SurfaceView source, Rect srcRect, Bitmap dest, OnPixelCopyFinishedListener listener, Handler listenerThread) { request(source.getHolder().getSurface(), srcRect, dest, listener, listenerThread); }
    public static void request(Surface source, Bitmap dest, OnPixelCopyFinishedListener listener, Handler listenerThread) { request(source, null, dest, listener, listenerThread); }
    public static void request(Surface source, Rect srcRect, Bitmap dest, OnPixelCopyFinishedListener listener, Handler listenerThread) {
        check(dest);
        check(source, srcRect);
        int result = copy(source, srcRect, dest);
        listenerThread.post(() -> listener.onPixelCopyFinished(result));
    }
    public static void request(Window source, Bitmap dest, OnPixelCopyFinishedListener listener, Handler listenerThread) { request(source, null, dest, listener, listenerThread); }
    public static void request(Window source, Rect srcRect, Bitmap dest, OnPixelCopyFinishedListener listener, Handler listenerThread) {
        check(dest);
        View decor = decor(source);
        if (srcRect != null && srcRect.isEmpty()) throw new IllegalArgumentException("sourceRect is empty");
        Rect from = srcRect != null ? new Rect(srcRect) : null;
        onMain(() -> {
            int result = copy(decor, from, dest);
            listenerThread.post(() -> listener.onPixelCopyFinished(result));
        });
    }

    private static void check(Bitmap dest) {
        if (dest == null) throw new IllegalArgumentException("Bitmap cannot be null");
        if (dest.isRecycled()) throw new IllegalArgumentException("Bitmap is recycled");
        if (!dest.isMutable()) throw new IllegalArgumentException("Bitmap is immutable");
    }
    private static void check(Surface source, Rect srcRect) {
        if (source == null || !source.isValid()) throw new IllegalArgumentException("Surface isn't valid, source.isValid() == false");
        if (srcRect != null && srcRect.isEmpty()) throw new IllegalArgumentException("sourceRect is empty");
    }
    private static View decor(Window source) {
        if (source == null) throw new IllegalArgumentException("source is null");
        View decor = source.peekDecorView();
        if (decor == null) throw new IllegalArgumentException("Only able to copy windows with decor views");
        if (!decor.isAttachedToWindow()) throw new IllegalArgumentException("Window doesn't have a backing surface!");
        return decor;
    }
    /* (Views are drawn on their own thread.) */
    private static void onMain(Runnable r) {
        if (Looper.myLooper() == Looper.getMainLooper()) r.run(); else new Handler(Looper.getMainLooper()).post(r);
    }

    /* A canvas of dest on which what is drawn at from's corners comes to dest's: cleared, as the whole of dest is the copy's. */
    private static Canvas onto(Bitmap dest, Rect from) {
        Canvas c = new Canvas(dest);
        c.drawColor(0, android.graphics.PorterDuff.Mode.CLEAR);
        Matrix m = new Matrix();
        m.setTranslate(-from.left, -from.top);
        m.postScale((float) dest.getWidth() / from.width(), (float) dest.getHeight() / from.height());
        c.concat(m);
        return c;
    }
    private static int copy(View decor, Rect from, Bitmap dest) {
        if (decor.getWidth() <= 0 || decor.getHeight() <= 0) return ERROR_SOURCE_NO_DATA;
        if (dest.isRecycled()) return ERROR_DESTINATION_INVALID;
        Canvas c = onto(dest, from != null ? from : new Rect(0, 0, decor.getWidth(), decor.getHeight()));
        decor.draw(c);
        c.meglerRelease();
        return SUCCESS;
    }
    private static boolean sSaid;
    private static int copy(Surface source, Rect from, Bitmap dest) {
        SurfaceView view = source.meglerView;
        android.graphics.SurfaceTexture texture = source.meglerTexture;
        Bitmap whole = null;            /* the newest frame, or how large one on the graphics processor is */
        int id = 0, w = 0, h = 0, turn = texture != null ? texture.meglerTurn() : 0;
        if (texture != null) {
            if (texture.meglerGpuNewest()) { id = texture.meglerGpuIdGiven(); w = texture.meglerGpuWidth(); h = texture.meglerGpuHeight(); }
            else whole = texture.meglerFront();
        } else if (view != null) {
            int[] gpu = new int[4];
            whole = view.meglerFrame(gpu);
            id = gpu[0]; w = gpu[1]; h = gpu[2]; turn = gpu[3];
        }
        if (whole != null) { w = whole.getWidth(); h = whole.getHeight(); }
        if (w <= 0 || h <= 0) {
            if (!sSaid) {
                sSaid = true;
                android.util.Log.i("PixelCopy", "a surface's picture was asked for, and there is no frame of it that can be copied (what OpenGL draws is not copied here): the app is told that there is none (said once)");
            }
            return ERROR_SOURCE_NO_DATA;
        }
        boolean aside = megler.media.Turn.aside(turn);
        Canvas c = onto(dest, from != null ? from : new Rect(0, 0, aside ? h : w, aside ? w : h));
        megler.media.Turn.canvas(c, turn, aside ? h : w, aside ? w : h);
        if (whole != null) c.drawBitmap(whole, 0, 0, new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
        else c.meglerDrawTexture(id, 0, 0, w, h, 255);
        c.meglerRelease();
        return SUCCESS;
    }

    // ---- Android 14's way of asking
    public static void request(Request request, Executor callbackExecutor, Consumer<Result> listener) {
        Runnable copy = () -> {
            Bitmap dest = request.mDest;
            int result;
            if (request.mView != null) {
                Rect from = request.mFrom != null ? request.mFrom : new Rect(0, 0, request.mView.getWidth(), request.mView.getHeight());
                if (dest == null && !from.isEmpty()) dest = Bitmap.createBitmap(from.width(), from.height(), Bitmap.Config.ARGB_8888);
                result = dest != null ? copy(request.mView, from, dest) : ERROR_SOURCE_NO_DATA;
            } else {
                Rect from = request.mFrom != null ? request.mFrom : size(request.mSurface);
                if (dest == null && from != null) dest = Bitmap.createBitmap(from.width(), from.height(), Bitmap.Config.ARGB_8888);
                result = dest != null ? copy(request.mSurface, request.mFrom, dest) : ERROR_SOURCE_NO_DATA;
            }
            Result r = new Result(result, dest);
            callbackExecutor.execute(() -> listener.accept(r));
        };
        if (request.mView != null) onMain(copy); else copy.run();
    }
    private static Rect size(Surface s) {
        if (s.meglerView != null) { int[] wh = s.meglerView.meglerSurfaceSize(); return new Rect(0, 0, wh[0], wh[1]); }
        Bitmap front = s.meglerTexture != null ? s.meglerTexture.meglerFront() : null;
        return front != null ? new Rect(0, 0, front.getWidth(), front.getHeight()) : null;
    }

    public static final class Request {
        private final Surface mSurface;
        private final View mView;
        private final Rect mFrom;
        private final Bitmap mDest;
        private Request(Surface surface, View view, Rect from, Bitmap dest) { mSurface = surface; mView = view; mFrom = from; mDest = dest; }
        public Bitmap getDestinationBitmap() { return mDest; }
        public Rect getSourceRect() { return mFrom; }
        public void request(Executor callbackExecutor, Consumer<Result> listener) { PixelCopy.request(this, callbackExecutor, listener); }

        public static final class Builder {
            private final Surface mSurface;
            private final View mView;
            private Rect mFrom;
            private Bitmap mDest;
            private Builder(Surface surface, View view) { mSurface = surface; mView = view; }
            public static Builder ofWindow(Window source) { return new Builder(null, decor(source)); }
            public static Builder ofWindow(View source) {
                if (source == null || !source.isAttachedToWindow()) throw new IllegalArgumentException("View must be attached to a window");
                return new Builder(null, source.getRootView());
            }
            public static Builder ofSurface(Surface source) { check(source, null); return new Builder(source, null); }
            public static Builder ofSurface(SurfaceView source) { return ofSurface(source.getHolder().getSurface()); }
            public Builder setSourceRect(Rect srcRect) { mFrom = srcRect == null ? null : new Rect(srcRect); return this; }
            public Builder setDestinationBitmap(Bitmap destination) { if (destination != null) check(destination); mDest = destination; return this; }
            public Request build() {
                if (mFrom != null && mFrom.isEmpty()) throw new IllegalArgumentException("sourceRect is empty");
                return new Request(mSurface, mView, mFrom, mDest);
            }
        }
    }

    public static final class Result {
        private final int mStatus;
        private final Bitmap mBitmap;
        private Result(int status, Bitmap bitmap) { mStatus = status; mBitmap = bitmap; }
        public int getStatus() { return mStatus; }
        public Bitmap getBitmap() {
            if (mStatus != SUCCESS) throw new IllegalStateException("Copy request didn't succeed, status = " + mStatus);
            return mBitmap;
        }
    }
}
