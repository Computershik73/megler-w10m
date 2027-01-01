// Overlay of core/framework/src/megler/EGLNative.java (tools/build-framework.sh): createTextureSurface and memoryFrame are new, everything else is the original's.
package megler;

/** EGL for the app's own threads (core/src/drivers/mg_java_gl.c): ANGLE contexts sharing the render thread's objects, window surfaces that
 *  are pbuffers the size of their SurfaceView, and a swap that puts the frame on screen where the view is. */
public final class EGLNative {
    public static native long createContext(int version, long share);
    public static native void destroyContext(long ctx);
    public static native long createSurface(int w, int h);
    /** One whose every frame is taken into memory, for a SurfaceTexture: on a picture of the system's, where the shell has them (megler_gfx_host.gl_memory). */
    public static native long createTextureSurface(int w, int h);
    /** Such a surface's frame, finished, in memory: R, G, B, A, rows from the top; 0 where it has to be read back. Its context is current. */
    public static native long memoryFrame(long surf);
    public static native void destroySurface(long surf);
    public static native boolean makeCurrent(long surf, long ctx);
    public static native boolean swap(long surf, long ctx, int x, int y, int w, int h);
    public static native boolean isRenderThread();
    public static native void hide();
}
