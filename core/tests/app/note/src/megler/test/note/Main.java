package megler.test.note;

import android.app.Activity;
import android.graphics.SurfaceTexture;
import android.hardware.Camera;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.MediaRecorder;
import android.opengl.EGL14;
import android.opengl.EGLExt;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Log;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.Locale;
import javax.microedition.khronos.egl.EGL10;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.egl.EGLContext;
import javax.microedition.khronos.egl.EGLDisplay;
import javax.microedition.khronos.egl.EGLSurface;

/** See the manifest. */
public class Main extends Activity {
    private static final String T = "NoteTest";
    private static final int SIDE = 384, SECONDS = 5, RATE = 48000;
    private static final String VERTEX = "uniform mat4 uSTMatrix; attribute vec4 aPosition; attribute vec4 aTextureCoord; varying vec2 vTextureCoord;"
            + "void main() { gl_Position = aPosition; vTextureCoord = (uSTMatrix * aTextureCoord).xy; }";
    private static final String FRAGMENT = "#extension GL_OES_EGL_image_external : require\nprecision highp float; varying vec2 vTextureCoord; uniform samplerExternalOES sTexture;"
            + "void main() { gl_FragColor = texture2D(sTexture, vTextureCoord); }";

    /** The view that holds the texture's, whose invalidate() looks at it, as Telegram's: called while it is made it finds none. */
    private static final class Round extends FrameLayout {
        private int[] looks;
        private void looksMade() { looks = new int[1]; }
        final TextureView texture;
        Round(Activity a, boolean asTelegram) {
            super(a);
            if (!asTelegram) looksMade();
            texture = new TextureView(a) {
                @Override public void invalidate() { super.invalidate(); looks[0]++; }
            };
            texture.setOpaque(false);
            looksMade();
            // (Cut to a circle by its parent's outline, and half seen as it comes, as Telegram's.)
            final FrameLayout circle = new FrameLayout(a);
            circle.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View v, android.graphics.Outline o) { o.setOval(0, 0, v.getWidth(), v.getHeight()); }
            });
            circle.setClipToOutline(true);
            circle.addView(texture, new LayoutParams(-1, -1));
            addView(circle, new LayoutParams(720, 720));
            circle.setScaleX(0.6f);
            circle.setScaleY(0.6f);
            circle.setAlpha(0.2f);
            circle.animate().scaleX(1).scaleY(1).alpha(1).setDuration(900).setStartDelay(1500);
        }
    }

    private Preview preview;
    private int failed;

    private void said(String step, boolean ok, String what) {
        if (!ok) failed++;
        Log.i(T, step + (ok ? " ok " : " FAILED ") + what);
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Round made = null;
        try { made = new Round(this, true); } catch (RuntimeException e) { said("view", false, e.toString()); }
        if (made != null) said("view", true, "its invalidate() is not called while it is made");
        final Round round = made != null ? made : new Round(this, false);
        // Every second start by the camera's second interface (Camera2), as Telegram's own round messages are recorded.
        final android.content.SharedPreferences kept = getSharedPreferences("starts", 0);
        second = kept.getBoolean("second", false);
        kept.edit().putBoolean("second", !second).apply();
        // (With a file of the name `painted` in the app's folder: colours in the place of the camera's picture in the view, for looking at the screen.)
        painted = new File(getFilesDir(), "painted").exists() || new File("/data/local/tmp/painted").exists() || new File(getExternalFilesDir(null), "painted").exists();
        final android.widget.FrameLayout all = new android.widget.FrameLayout(this);
        all.addView(round);
        // (Telegram has a glow run round the voice panel meanwhile, a RuntimeShader's; and a clock.)
        glow = new Glow(this);
        all.addView(glow, new android.widget.FrameLayout.LayoutParams(-1, 155, android.view.Gravity.BOTTOM));
        setContentView(all);
        clock.postDelayed(tick, 100);
        round.texture.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture t, int w, int h) {
                if (preview != null) return;
                Log.i(T, "texture " + w + "x" + h);
                preview = new Preview(t);
                preview.start();
            }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture t, int w, int h) {}
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture t) { return true; }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture t) { shown++; }
        });
    }
    private volatile int shown;
    private boolean second, painted;
    private Glow glow;
    private final Handler clock = new Handler(android.os.Looper.getMainLooper());
    private long asked, latest;
    /** The main thread's clock: how late it was at the most, and all in all. */
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            final long now = SystemClock.uptimeMillis();
            if (asked != 0 && now - asked > latest) latest = now - asked;
            asked = now + 100;
            clock.postDelayed(this, 100);
        }
    };

    /** A line of light round a panel, by a program for each pixel (RuntimeShader), another in each frame. */
    static final class Glow extends View {
        private static final String AGSL = "uniform float2 uSize;\nuniform float uTime;\nuniform float3 uInk[2];\nlayout(color) uniform half4 uBack;\n"
            + "float edge(float2 p, float2 b, float r) { float2 q = abs(p) - b + r; return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r; }\n"
            + "half4 main(float2 at) {\n  float2 h = uSize * 0.5;\n  float d = abs(edge(at - h, h - 20.0, 40.0));\n  if (d > 20.0) return half4(0.0);\n"
            + "  float turn = atan(at.y - h.y, at.x - h.x) / 6.2832;\n  float3 ink = mix(uInk[0], uInk[1], 0.5 + 0.5 * sin(6.2832 * (turn * 3.0 - uTime)));\n"
            + "  float a = saturate(exp(-d / 6.0));\n  return half4(half3(ink) * a, a) * uBack.a;\n}\n";
        private android.graphics.Shader shader;
        private java.lang.reflect.Method one, more;
        private final android.graphics.Paint paint = new android.graphics.Paint();
        int frames;
        long spent;
        Glow(android.content.Context c) {
            super(c);
            try {
                final Class<?> k = Class.forName("android.graphics.RuntimeShader");
                shader = (android.graphics.Shader) k.getConstructor(String.class).newInstance(AGSL);
                one = k.getMethod("setFloatUniform", String.class, float.class);
                more = k.getMethod("setFloatUniform", String.class, float[].class);
                more.invoke(shader, "uInk", new float[] { 0.1f, 0.5f, 1, 0.7f, 0.2f, 1 });
                k.getMethod("setColorUniform", String.class, int.class).invoke(shader, "uBack", 0xFFFFFFFF);
            } catch (Exception e) { Log.w(T, "no RuntimeShader", e); shader = null; }
        }
        @Override protected void onDraw(android.graphics.Canvas c) {
            if (shader == null) return;
            final long t0 = System.nanoTime();
            try {
                more.invoke(shader, "uSize", new float[] { getWidth(), getHeight() });
                one.invoke(shader, "uTime", (SystemClock.uptimeMillis() % 100000) / 1000f);
            } catch (Exception e) { return; }
            paint.setShader(shader);
            c.drawRect(0, 0, getWidth(), getHeight(), paint);
            spent += System.nanoTime() - t0;
            frames++;
            postInvalidateOnAnimation();
        }
    }

    private static int program() {
        final int p = GLES20.glCreateProgram();
        for (int k = 0; k < 2; k++) {
            final int s = GLES20.glCreateShader(k == 0 ? GLES20.GL_VERTEX_SHADER : GLES20.GL_FRAGMENT_SHADER);
            GLES20.glShaderSource(s, k == 0 ? VERTEX : FRAGMENT);
            GLES20.glCompileShader(s);
            final int[] ok = new int[1];
            GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
            if (ok[0] == 0) throw new RuntimeException("shader " + k + ": " + GLES20.glGetShaderInfoLog(s));
            GLES20.glAttachShader(p, s);
        }
        GLES20.glLinkProgram(p);
        return p;
    }
    private static FloatBuffer floats(float... f) {
        final FloatBuffer b = ByteBuffer.allocateDirect(f.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        b.put(f).position(0);
        return b;
    }
    private static void draw(int program, int texture, float[] st) {
        GLES20.glUseProgram(program);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture);
        final int at = GLES20.glGetAttribLocation(program, "aPosition"), tc = GLES20.glGetAttribLocation(program, "aTextureCoord");
        GLES20.glVertexAttribPointer(at, 2, GLES20.GL_FLOAT, false, 8, floats(-1, -1, 1, -1, -1, 1, 1, 1));
        GLES20.glEnableVertexAttribArray(at);
        GLES20.glVertexAttribPointer(tc, 2, GLES20.GL_FLOAT, false, 8, floats(0, 0, 1, 0, 0, 1, 1, 1));
        GLES20.glEnableVertexAttribArray(tc);
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "uSTMatrix"), 1, false, st, 0);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
    }
    /** How light the middle of what was drawn is, 0 to 255: the mean of 16 x 16 pixels. */
    private static int light(int side) {
        final ByteBuffer px = ByteBuffer.allocateDirect(16 * 16 * 4).order(ByteOrder.nativeOrder());
        GLES20.glReadPixels(side / 2, side / 2, 16, 16, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, px);
        int sum = 0;
        for (int i = 0; i < 16 * 16 * 4; i++) if (i % 4 != 3) sum += px.get(i) & 255;
        return sum / (16 * 16 * 3);
    }

    /** The preview's thread: EGL10 on the TextureView's texture, the camera's texture its own. */
    private final class Preview extends HandlerThread {
        private final SurfaceTexture to;
        private Handler h;
        private EGL10 egl;
        private EGLDisplay display;
        private EGLSurface surface;
        private EGLContext context;
        private SurfaceTexture from;
        private Camera camera;
        private Film film;
        private int program, frames, light = -1;
        private final int[] texture = new int[1];
        private final float[] st = new float[16];
        private long began;
        private boolean over;
        private long took, drew, swapped;

        Preview(SurfaceTexture to) { super("note preview"); this.to = to; }

        @Override protected void onLooperPrepared() {
            h = new Handler(getLooper());
            try { begin(); } catch (Throwable t) { said("preview", false, t.toString()); Log.w(T, t); end(); }
        }

        private void begin() throws Exception {
            egl = (EGL10) EGLContext.getEGL();
            display = egl.eglGetDisplay(EGL10.EGL_DEFAULT_DISPLAY);
            egl.eglInitialize(display, new int[2]);
            final EGLConfig[] configs = new EGLConfig[1];
            final int[] n = new int[1];
            egl.eglChooseConfig(display, new int[] { EGL10.EGL_RENDERABLE_TYPE, 4, EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8, EGL10.EGL_BLUE_SIZE, 8, EGL10.EGL_ALPHA_SIZE, 0,
                    EGL10.EGL_DEPTH_SIZE, 0, EGL10.EGL_STENCIL_SIZE, 0, EGL10.EGL_NONE }, configs, 1, n);
            context = egl.eglCreateContext(display, configs[0], EGL10.EGL_NO_CONTEXT, new int[] { 0x3098, 2, EGL10.EGL_NONE });
            surface = egl.eglCreateWindowSurface(display, configs[0], to, null);
            said("egl10", n[0] == 1 && context != EGL10.EGL_NO_CONTEXT && surface != EGL10.EGL_NO_SURFACE && egl.eglMakeCurrent(display, surface, surface, context),
                    "configurations " + n[0] + ", error 0x" + Integer.toHexString(egl.eglGetError()));
            program = program();
            GLES20.glGenTextures(1, texture, 0);
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture[0]);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
            from = new SurfaceTexture(texture[0]);
            from.setOnFrameAvailableListener(t -> h.post(this::frame));
            if (second) openSecond(); else openFirst();
            h.postDelayed(this::end, (SECONDS + 12) * 1000);
        }

        @SuppressWarnings("deprecation") private void openFirst() throws Exception {
            int front = 0;
            final Camera.CameraInfo info = new Camera.CameraInfo();
            for (int i = 0; i < Camera.getNumberOfCameras(); i++) { Camera.getCameraInfo(i, info); if (info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT) front = i; }
            camera = Camera.open(front);
            final Camera.Parameters p = camera.getParameters();
            Camera.Size best = null;
            for (Camera.Size s : p.getSupportedPreviewSizes()) if (best == null || Math.abs(s.width * s.height - 640 * 480) < Math.abs(best.width * best.height - 640 * 480)) best = s;
            p.setPreviewSize(best.width, best.height);
            camera.setParameters(p);
            camera.setDisplayOrientation(90);
            from.setDefaultBufferSize(best.width, best.height);
            camera.setPreviewTexture(from);
            camera.startPreview();
            said("camera", true, "number " + front + ", " + best.width + "x" + best.height);
        }
        private android.hardware.camera2.CameraDevice device;
        private void openSecond() throws Exception {
            final android.hardware.camera2.CameraManager m = (android.hardware.camera2.CameraManager) getSystemService(CAMERA_SERVICE);
            String front = null;
            for (String id : m.getCameraIdList())
                if (m.getCameraCharacteristics(id).get(android.hardware.camera2.CameraCharacteristics.LENS_FACING) == android.hardware.camera2.CameraCharacteristics.LENS_FACING_FRONT) front = id;
            from.setDefaultBufferSize(1280, 720);
            final android.view.Surface s = new android.view.Surface(from);
            final String id = front;
            m.openCamera(id, new android.hardware.camera2.CameraDevice.StateCallback() {
                @Override public void onOpened(android.hardware.camera2.CameraDevice d) {
                    device = d;
                    try {
                        final android.hardware.camera2.CaptureRequest.Builder q = d.createCaptureRequest(android.hardware.camera2.CameraDevice.TEMPLATE_RECORD);
                        q.addTarget(s);
                        d.createCaptureSession(java.util.Collections.singletonList(s), new android.hardware.camera2.CameraCaptureSession.StateCallback() {
                            @Override public void onConfigured(android.hardware.camera2.CameraCaptureSession c) {
                                try { c.setRepeatingRequest(q.build(), null, h); said("camera", true, "the second interface, " + id); } catch (Exception e) { said("camera", false, e.toString()); }
                            }
                            @Override public void onConfigureFailed(android.hardware.camera2.CameraCaptureSession c) { said("camera", false, "not configured"); }
                        }, h);
                    } catch (Exception e) { said("camera", false, e.toString()); }
                }
                @Override public void onDisconnected(android.hardware.camera2.CameraDevice d) {}
                @Override public void onError(android.hardware.camera2.CameraDevice d, int e) { said("camera", false, "error " + e); }
            }, h);
        }

        private void frame() {
            if (over) return;
            final long t0 = System.nanoTime();
            egl.eglMakeCurrent(display, surface, surface, context);
            from.updateTexImage();
            from.getTransformMatrix(st);
            final long t1 = System.nanoTime();
            try {
                if (film == null) {
                    began = SystemClock.uptimeMillis();
                    film = new Film(EGL14.eglGetCurrentContext(), texture[0]);
                    film.start();
                }
            } catch (Throwable t) { said("film", false, t.toString()); Log.w(T, t); end(); return; }
            film.frame(st.clone(), from.getTimestamp());
            GLES20.glViewport(0, 0, 720, 720);
            draw(program, texture[0], st);
            if (painted) {
                GLES20.glClearColor(1, frames % 2 * 0.5f, 0, 1);
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
            }
            if (frames == 20) light = light(720);
            final long t2 = System.nanoTime();
            egl.eglSwapBuffers(display, surface);
            took += t1 - t0;
            drew += t2 - t1;
            swapped += System.nanoTime() - t2;
            frames++;
            if (SystemClock.uptimeMillis() - began > SECONDS * 1000) end();
        }

        private void end() {
            if (over) return;
            over = true;
            final float s = (SystemClock.uptimeMillis() - began) / 1000f;
            said("preview", frames > 20 && light > 0, String.format(Locale.ROOT, "%d frames in %.1f s, %d shown by the view, light %d, error 0x%x; a frame's ms: %.1f for the camera's picture, %.1f drawing, %.1f the swap", frames, s,
                    shown, light, GLES20.glGetError(), took / 1e6 / Math.max(1, frames), drew / 1e6 / Math.max(1, frames), swapped / 1e6 / Math.max(1, frames)));
            said("main", latest < 500, "its clock " + latest + " ms late at the most; the glow " + glow.frames + " frames, " + (glow.spent / 1000 / Math.max(1, glow.frames)) + " us each on the main thread");
            if (device != null) device.close();
            if (camera != null) { camera.stopPreview(); camera.release(); }
            if (film != null) film.finish(); else done();
        }
    }

    private void done() { Log.i(T, "done failed=" + failed); }

    /** The film's thread: EGL14 with the preview's context shared, on the encoder's surface; and the sound's, which the microphone's thread gives it. */
    private final class Film extends HandlerThread {
        private final android.opengl.EGLContext shared;
        private final int texture;
        private Handler h;
        private MediaCodec video, audio;
        private MediaMuxer muxer;
        private File file;
        private android.opengl.EGLDisplay display;
        private android.opengl.EGLSurface surface;
        private android.opengl.EGLContext context;
        private int program, drawn, light = -1, videoTrack = -1, audioTrack = -1, waiting, loud;
        private long first = -1, soundAt, firstOut, lastOut;
        private int encoded, written;
        private long swapped;
        private boolean muxes, over;
        private volatile boolean records = true;

        Film(android.opengl.EGLContext shared, int texture) { super("note film"); this.shared = shared; this.texture = texture; }

        @Override protected void onLooperPrepared() {
            h = new Handler(getLooper());
            try { begin(); } catch (Throwable t) { over = true; said("film", false, t.toString()); Log.w(T, t); done(); }
        }

        void frame(float[] st, long at) {
            synchronized (this) { if (h == null || waiting > 2) return; waiting++; }
            h.post(() -> { try { one(st, at); } catch (Throwable t) { if (!over) { over = true; said("film-frame", false, t.toString()); Log.w(T, t); } } synchronized (this) { waiting--; } });
        }
        void finish() { records = false; if (h != null) h.postDelayed(this::end, 300); else done(); }

        private void begin() throws Exception {
            file = new File(getCacheDir(), "note.mp4");
            muxer = new MediaMuxer(file.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            final MediaFormat a = MediaFormat.createAudioFormat("audio/mp4a-latm", RATE, 1);
            a.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            a.setInteger(MediaFormat.KEY_BIT_RATE, 32000);
            a.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 20480);
            audio = MediaCodec.createEncoderByType("audio/mp4a-latm");
            audio.configure(a, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            audio.start();
            final MediaFormat v = MediaFormat.createVideoFormat("video/avc", SIDE, SIDE);
            v.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            v.setInteger(MediaFormat.KEY_BIT_RATE, 1000 * 1024);
            v.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
            v.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
            video = MediaCodec.createEncoderByType("video/avc");
            video.configure(v, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            final android.view.Surface to = video.createInputSurface();
            video.start();
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            EGL14.eglInitialize(display, new int[1], 0, new int[1], 0);
            final android.opengl.EGLConfig[] configs = new android.opengl.EGLConfig[1];
            final int[] n = new int[1];
            EGL14.eglChooseConfig(display, new int[] { EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    0x3142, 1, EGL14.EGL_NONE }, 0, configs, 0, 1, n, 0);
            context = EGL14.eglCreateContext(display, configs[0], shared, new int[] { EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE }, 0);
            surface = EGL14.eglCreateWindowSurface(display, configs[0], to, new int[] { EGL14.EGL_NONE }, 0);
            final boolean made = EGL14.eglMakeCurrent(display, surface, surface, context);
            said("egl14", n[0] == 1 && made, "configurations " + n[0] + ", current " + made + ", error 0x" + Integer.toHexString(EGL14.eglGetError()));
            program = program();
            new Thread(this::microphone, "note microphone").start();
        }

        private void microphone() {
            final int size = Math.max(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), 3584 * 14);
            final AudioRecord r = new AudioRecord(MediaRecorder.AudioSource.DEFAULT, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size);
            if (r.getState() != AudioRecord.STATE_INITIALIZED) { said("microphone", false, "not initialised"); return; }
            r.startRecording();
            while (records) {
                final ByteBuffer b = ByteBuffer.allocateDirect(2048).order(ByteOrder.nativeOrder());
                final int got = r.read(b, 2048);
                if (got <= 0) break;
                h.post(() -> { try { sound(b, got); } catch (Throwable t) { if (!over) { over = true; said("film-sound", false, t.toString()); Log.w(T, t); } } });
            }
            r.stop();
            r.release();
        }

        private void sound(ByteBuffer b, int n) {
            if (over) return;
            for (int i = 0; i + 1 < n; i += 2) loud = Math.max(loud, Math.abs(b.getShort(i)));
            final int in = audio.dequeueInputBuffer(20000);
            if (in >= 0) {
                b.position(0).limit(n);
                final ByteBuffer to = audio.getInputBuffer(in);
                to.put(b);
                audio.queueInputBuffer(in, 0, n, soundAt * 1000000 / RATE, 0);
                soundAt += n / 2;
            }
            drain(audio, false);
        }

        private void one(float[] st, long at) {
            if (over) return;
            drain(video, false);
            if (first < 0) first = at;
            GLES20.glViewport(0, 0, SIDE, SIDE);
            draw(program, texture, st);
            if (drawn == 20) light = light(SIDE);
            EGLExt.eglPresentationTimeANDROID(display, surface, at - first);
            final long t = System.nanoTime();
            EGL14.eglSwapBuffers(display, surface);
            swapped += System.nanoTime() - t;
            drawn++;
        }

        private void drain(MediaCodec c, boolean end) {
            final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            final long until = SystemClock.uptimeMillis() + (end ? 8000 : 0);
            for (;;) {
                final int out = c.dequeueOutputBuffer(info, end ? 10000 : 0);
                if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (c == video) videoTrack = muxer.addTrack(c.getOutputFormat()); else audioTrack = muxer.addTrack(c.getOutputFormat());
                    if (videoTrack >= 0 && audioTrack >= 0 && !muxes) { muxer.start(); muxes = true; }
                } else if (out >= 0) {
                    if (c == video && info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        if (encoded++ == 0) firstOut = info.presentationTimeUs;
                        lastOut = info.presentationTimeUs;
                        if (muxes) written++;
                    }
                    if (muxes && info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) muxer.writeSampleData(c == video ? videoTrack : audioTrack, c.getOutputBuffer(out), info);
                    c.releaseOutputBuffer(out, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return;
                } else if (!end || SystemClock.uptimeMillis() > until) return;
            }
        }

        private void end() {
            try {
                if (!over) {
                    video.signalEndOfInputStream();
                    drain(video, true);
                    final int in = audio.dequeueInputBuffer(20000);
                    if (in >= 0) audio.queueInputBuffer(in, 0, 0, soundAt * 1000000 / RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                    drain(audio, true);
                    over = true;
                    said("film", drawn > 20 && light > 0 && muxes, drawn + " pictures drawn for the encoder, light " + light + ", error 0x" + Integer.toHexString(GLES20.glGetError())
                            + "; " + encoded + " encoded, from " + firstOut / 1000 + " to " + lastOut / 1000 + " ms, " + written + " of them written, " + swapped / 1000000 / Math.max(1, drawn) + " ms a swap; sound " + soundAt * 1000 / RATE + " ms, the loudest " + loud);
                    if (muxes) muxer.stop();
                    look();
                }
            } catch (Throwable t) { said("film-end", false, t.toString()); Log.w(T, t); }
            file.delete();
            done();
        }

        private void look() throws Exception {
            final MediaExtractor x = new MediaExtractor();
            x.setDataSource(file.getPath());
            final StringBuilder s = new StringBuilder(file.length() / 1024 + " KB");
            boolean ok = x.getTrackCount() == 2;
            for (int t = 0; t < x.getTrackCount(); t++) {
                final MediaFormat f = x.getTrackFormat(t);
                x.selectTrack(t);
                int n = 0;
                long last = 0;
                s.append(t == 0 ? "; the first at " + x.getSampleTime() : "");
                for (; x.getSampleTime() >= 0; n++) { last = x.getSampleTime(); if (!x.advance()) { n++; break; } }
                x.unselectTrack(t);
                x.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                s.append("; ").append(f.getString(MediaFormat.KEY_MIME)).append(' ').append(n).append(" in ").append(last / 1000).append(" ms");
                ok &= n > 20 && last > 2000000;
            }
            x.release();
            said("file", ok, s.toString());
        }
    }
}
