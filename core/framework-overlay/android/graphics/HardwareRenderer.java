// Overlay of core/framework/gen-src/android/graphics/HardwareRenderer.java (tools/build-framework.sh), a generated stub that drew nothing: createRenderRequest()
// answered null, which Android's never does. A frame asked for is drawn here: the content's node on the surface given (Surface.lockHardwareCanvas), at
// once and on the calling thread, where Android hands it to its render thread. What says how it is lit, or observes it, is taken and not used.
package android.graphics;

@SuppressWarnings({"unchecked", "rawtypes", "deprecation"})
public class HardwareRenderer {
    private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
    public static final int CACHE_TRIM_ALL = 0;
    public static final int CACHE_TRIM_FONT = 1;
    public static final int CACHE_TRIM_RESOURCES = 2;
    public static final int FLAG_DUMP_ALL = 1;
    public static final int FLAG_DUMP_FRAMESTATS = 1;
    public static final int FLAG_DUMP_RESET = 2;
    public static final int SYNC_CONTEXT_IS_STOPPED = 4;
    public static final int SYNC_FRAME_DROPPED = 8;
    public static final int SYNC_LOST_SURFACE_REWARD_IF_FOUND = 2;
    public static final int SYNC_OK = 0;
    public static final int SYNC_REDRAW_REQUESTED = 1;
    protected android.graphics.RenderNode mRootNode;
    public HardwareRenderer() {}
    public static void copySurfaceInto(android.view.Surface p0, android.graphics.HardwareRenderer.CopyRequest p1) {}
    public static android.graphics.Bitmap createHardwareBitmap(android.graphics.RenderNode p0, int p1, int p2) { return null; }
    public static void disableVsync() {}
    public static void dumpGlobalProfileInfo(java.io.FileDescriptor p0, int p1) {}
    public static boolean isDrawingEnabled() { return false; }
    protected static boolean isWebViewOverlaysEnabled() { return false; }
    public static void overrideProperty(java.lang.String p0, java.lang.String p1) {}
    public static void preInitBufferAllocator() {}
    public static int preload() { return 0; }
    public static void sendDeviceConfigurationForDebugging(android.content.res.Configuration p0) {}
    public static void setContextForInit(android.content.Context p0) {}
    public static void setContextPriority(int p0) {}
    public static void setDebuggingEnabled(boolean p0) {}
    public static void setDrawingEnabled(boolean p0) {}
    public static void setFPSDivisor(int p0) {}
    public static void setHighContrastText(boolean p0) {}
    public static void setIsSystemOrPersistent() {}
    public static void setIsolatedProcess(boolean p0) {}
    public static void setPackageName(java.lang.String p0) {}
    public static void setRtAnimationsEnabled(boolean p0) {}
    public static void setupDiskCache(java.io.File p0) {}
    protected static void setupPersistentGraphicsCache(java.lang.String p0, java.lang.String p1, java.lang.String p2) {}
    public static void trimCaches(int p0) {}
    public static void trimMemory(int p0) {}
    public void addObserver(long p0) {}
    public void addObserver(android.graphics.HardwareRendererObserver p0) {}
    public void addRenderNode(android.graphics.RenderNode p0, boolean p1) {}
    public void allocateBuffers() {}
    public void buildLayer(android.graphics.RenderNode p0) {}
    public void clearContent() { meglerProps.remove("ContentRoot"); }
    public boolean copyLayerInto(android.graphics.TextureLayer p0, android.graphics.Bitmap p1) { return false; }
    public android.graphics.HardwareRenderer.FrameRenderRequest createRenderRequest() { return new FrameRenderRequest(this); }
    public android.graphics.TextureLayer createTextureLayer() { return null; }
    public void destroy() {
        meglerProps.remove("ContentRoot");
        meglerProps.remove("Surface");
    }
    public void detachSurfaceTexture(long p0) {}
    public void drawRenderNode(android.graphics.RenderNode p0) {}
    public void dumpProfileInfo(java.io.FileDescriptor p0, int p1) {}
    public void fence() {}
    public void forceDrawNextFrame() {}
    public boolean isOpaque() { return (meglerProps.get("Opaque") instanceof Boolean ? (Boolean) meglerProps.get("Opaque") : false); }
    public boolean loadSystemProperties() { return false; }
    public void notifyCallbackPending() {}
    public void notifyExpensiveFrame() {}
    public int notifyExpensiveFrameWithRateLimit(java.lang.String p0) { return 0; }
    public void notifyFramePending() {}
    public int notifyRendererForGpuLoadUp(java.lang.String p0) { return 0; }
    public void onLayerDestroyed(android.graphics.TextureLayer p0) {}
    public boolean pause() { return false; }
    public void pushLayerUpdate(android.graphics.TextureLayer p0) {}
    public void registerAnimatingRenderNode(android.graphics.RenderNode p0) {}
    public void registerVectorDrawableAnimator(android.view.NativeVectorDrawableAnimator p0) {}
    public void removeObserver(long p0) {}
    public void removeObserver(android.graphics.HardwareRendererObserver p0) {}
    public void removeRenderNode(android.graphics.RenderNode p0) {}
    protected void setASurfaceTransactionCallback(android.graphics.HardwareRenderer.ASurfaceTransactionCallback p0) { meglerProps.put("ASurfaceTransactionCallback", p0); }
    public float setColorMode(int p0) { return 0f; }
    public void setColorMode(int p0, float p1) {}
    public void setContentDrawBounds(int p0, int p1, int p2, int p3) {}
    public void setContentRoot(android.graphics.RenderNode p0) { meglerProps.put("ContentRoot", p0); }
    public boolean setForceDark(int p0) { return false; }
    public void setFrameCallback(android.graphics.HardwareRenderer.FrameDrawingCallback p0) { meglerProps.put("FrameCallback", p0); }
    public void setFrameCommitCallback(android.graphics.HardwareRenderer.FrameCommitCallback p0) { meglerProps.put("FrameCommitCallback", p0); }
    public void setFrameCompleteCallback(android.graphics.HardwareRenderer.FrameCompleteCallback p0) { meglerProps.put("FrameCompleteCallback", p0); }
    public void setLightSourceAlpha(float p0, float p1) {}
    public void setLightSourceGeometry(float p0, float p1, float p2, float p3) {}
    public void setName(java.lang.String p0) { meglerProps.put("Name", p0); }
    public void setOpaque(boolean p0) { meglerProps.put("Opaque", Boolean.valueOf(p0)); }
    public void setPictureCaptureCallback(android.graphics.HardwareRenderer.PictureCapturedCallback p0) { meglerProps.put("PictureCaptureCallback", p0); }
    protected void setPrepareSurfaceControlForWebviewCallback(android.graphics.HardwareRenderer.PrepareSurfaceControlForWebviewCallback p0) { meglerProps.put("PrepareSurfaceControlForWebviewCallback", p0); }
    public void setStopped(boolean p0) { meglerProps.put("Stopped", Boolean.valueOf(p0)); }
    public void setSurface(android.view.Surface p0) { meglerProps.put("Surface", p0); }
    public void setSurface(android.view.Surface p0, boolean p1) {}
    public void setSurfaceControl(android.view.SurfaceControl p0, android.graphics.BLASTBufferQueue p1) {}
    public void setTargetHdrSdrRatio(float p0) { meglerProps.put("TargetHdrSdrRatio", Float.valueOf(p0)); }
    public void start() {}
    public void stop() {}
    public void stopDrawing() {}
    public int syncAndDrawFrame(android.graphics.FrameInfo p0) { return 0; }
    public interface ASurfaceTransactionCallback {
        boolean onMergeTransaction(long p0, long p1, long p2);
    }
    public static abstract class CopyRequest {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        protected android.graphics.Bitmap mDestinationBitmap;
        protected CopyRequest(android.graphics.Rect p0, android.graphics.Bitmap p1) {}
        public long getDestinationBitmap(int p0, int p1) { return 0L; }
        public abstract void onCopyFinished(int p0);
        CopyRequest() { this((android.graphics.Rect) null, (android.graphics.Bitmap) null); }
    }
    public interface FrameCommitCallback {
        void onFrameCommit(boolean p0);
    }
    public interface FrameCompleteCallback {
        void onFrameComplete();
    }
    public interface FrameDrawingCallback {
        default android.graphics.HardwareRenderer.FrameCommitCallback onFrameDraw(int p0, long p1) { return null; }
        void onFrameDraw(long p0);
    }
    public static final class FrameRenderRequest {
        private final HardwareRenderer mOf;
        private java.util.concurrent.Executor mExecutor;
        private java.lang.Runnable mCommitted;
        FrameRenderRequest(HardwareRenderer of) { mOf = of; }
        public FrameRenderRequest setFrameCommitCallback(java.util.concurrent.Executor executor, java.lang.Runnable frameCommitCallback) {
            mExecutor = executor;
            mCommitted = frameCommitCallback;
            return this;
        }
        public void setFrameInfo(android.graphics.FrameInfo info) {}
        public FrameRenderRequest setVsyncTime(long vsyncTime) { return this; }
        public FrameRenderRequest setWaitForPresent(boolean shouldWait) { return this; }
        public int syncAndDraw() {
            final android.view.Surface on = (android.view.Surface) mOf.meglerProps.get("Surface");
            if (on == null || !on.isValid()) return SYNC_LOST_SURFACE_REWARD_IF_FOUND;
            if (Boolean.TRUE.equals(mOf.meglerProps.get("Stopped"))) return SYNC_CONTEXT_IS_STOPPED;
            final RenderNode root = (RenderNode) mOf.meglerProps.get("ContentRoot");
            final Canvas c = on.lockHardwareCanvas();
            try {
                c.drawColor(mOf.isOpaque() ? 0xFF000000 : 0, PorterDuff.Mode.SRC);
                if (root != null) c.drawRenderNode(root);
            } finally {
                on.unlockCanvasAndPost(c);
            }
            if (mCommitted != null && mExecutor != null) mExecutor.execute(mCommitted);
            return SYNC_OK;
        }
    }
    public interface PictureCapturedCallback {
        void onPictureCaptured(android.graphics.Picture p0);
    }
    public interface PrepareSurfaceControlForWebviewCallback {
        void prepare();
    }
}
