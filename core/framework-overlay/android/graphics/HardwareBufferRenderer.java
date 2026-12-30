// Overlay of core/framework/gen-src/android/graphics/HardwareBufferRenderer.java (tools/build-framework.sh), a generated stub whose obtainRenderRequest()
// answered null, which Android's never does. Nothing here draws into a HardwareBuffer: a request to is answered that it failed.
package android.graphics;

@SuppressWarnings({"unchecked", "rawtypes", "deprecation"})
public class HardwareBufferRenderer implements java.lang.AutoCloseable {
    private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
    public HardwareBufferRenderer(android.hardware.HardwareBuffer p0) {}
    public void close() {}
    public boolean isClosed() { return (meglerProps.get("Closed") instanceof Boolean ? (Boolean) meglerProps.get("Closed") : false); }
    public android.graphics.HardwareBufferRenderer.RenderRequest obtainRenderRequest() { return new RenderRequest(); }
    public void setContentRoot(android.graphics.RenderNode p0) { meglerProps.put("ContentRoot", p0); }
    public void setLightSourceAlpha(float p0, float p1) {}
    public void setLightSourceGeometry(float p0, float p1, float p2, float p3) {}
    HardwareBufferRenderer() { this((android.hardware.HardwareBuffer) null); }
    public static final class RenderRequest {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public void draw(java.util.concurrent.Executor executor, java.util.function.Consumer renderCallback) {
            final RenderResult failed = new RenderResult();
            failed.meglerProps.put("Status", Integer.valueOf(RenderResult.ERROR_UNKNOWN));
            executor.execute(() -> renderCallback.accept(failed));
        }
        public android.graphics.HardwareBufferRenderer.RenderRequest setBufferTransform(int p0) { meglerProps.put("BufferTransform", Integer.valueOf(p0)); return this; }
        public android.graphics.HardwareBufferRenderer.RenderRequest setColorSpace(android.graphics.ColorSpace p0) { meglerProps.put("ColorSpace", p0); return this; }
        protected RenderRequest() {}
    }
    public static final class RenderResult {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public static final int ERROR_UNKNOWN = 1;
        public static int SUCCESS;
        public android.hardware.SyncFence getFence() { return (android.hardware.SyncFence) meglerProps.get("Fence"); }
        public int getStatus() { return (meglerProps.get("Status") instanceof Integer ? (Integer) meglerProps.get("Status") : 0); }
        protected RenderResult() {}
    }
}
