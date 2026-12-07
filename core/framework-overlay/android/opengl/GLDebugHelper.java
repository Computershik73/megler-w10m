// Overlay of core/framework/gen-src/android/opengl/GLDebugHelper.java (tools/build-framework.sh).
// The generated class's wrap() gave null, so an app whose GLSurfaceView (or its own copy of Android's, as Corona's games
// carry: Progressbar95, Checkers Elite) asks for GL error checks or a call log had a null GL10 and ended on its first call
// (glGetString in checkGLDriver). Here wrap() gives what Android's gives, a GL or an EGL that does each call and then:
//  - CONFIG_CHECK_GL_ERROR: glGetError, and a GLException with its code where it is not GL_NO_ERROR (GLErrorWrapper);
//  - CONFIG_CHECK_THREAD: a GLException ERROR_WRONG_THREAD for a call from another thread than the first's (GLErrorWrapper);
//  - a Writer: each call written to it, its arguments named where CONFIG_LOG_ARGUMENT_NAMES asks (GLLogWrapper,
//    EGLLogWrapper, which checks EGL's errors too where CONFIG_CHECK_GL_ERROR is set).
// A Proxy of every interface the GL or the EGL given has (GL10, GL11, their extensions), so the app's casts hold as on Android.
package android.opengl;

import java.io.IOException;
import java.io.Writer;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.LinkedHashSet;

import javax.microedition.khronos.egl.EGL;
import javax.microedition.khronos.egl.EGL10;
import javax.microedition.khronos.opengles.GL;
import javax.microedition.khronos.opengles.GL10;

public class GLDebugHelper {
    public static final int CONFIG_CHECK_GL_ERROR = 1;
    public static final int CONFIG_CHECK_THREAD = 2;
    public static final int CONFIG_LOG_ARGUMENT_NAMES = 4;
    public static final int ERROR_WRONG_THREAD = 0x7000;

    public GLDebugHelper() {}

    public static GL wrap(GL gl, int configFlags, Writer log) {
        if (gl == null) return null;
        if (configFlags != 0) gl = (GL) proxy(gl, new Checks(gl, configFlags, null, false));
        if (log != null) gl = (GL) proxy(gl, new Checks(gl, 0, log, (configFlags & CONFIG_LOG_ARGUMENT_NAMES) != 0));
        return gl;
    }

    public static EGL wrap(EGL egl, int configFlags, Writer log) {
        if (egl == null || log == null) return egl;
        return (EGL) proxy(egl, new Checks(egl, configFlags & CONFIG_CHECK_GL_ERROR, log, (configFlags & CONFIG_LOG_ARGUMENT_NAMES) != 0));
    }

    /* A Proxy of every interface of the object's class and of its superclasses, in the loader of the object's class. */
    private static Object proxy(Object target, InvocationHandler h) {
        LinkedHashSet<Class<?>> all = new LinkedHashSet<>();
        for (Class<?> c = target.getClass(); c != null; c = c.getSuperclass()) addInterfaces(c, all);
        ClassLoader loader = target.getClass().getClassLoader();
        if (loader == null) loader = GLDebugHelper.class.getClassLoader();
        return Proxy.newProxyInstance(loader, all.toArray(new Class<?>[0]), h);
    }

    private static void addInterfaces(Class<?> c, LinkedHashSet<Class<?>> all) {
        for (Class<?> i : c.getInterfaces()) {
            if (all.add(i)) addInterfaces(i, all);
        }
    }

    private static final class Checks implements InvocationHandler {
        private final Object target;
        private final boolean isEgl, checkError, checkThread, names;
        private final Writer log;
        private Thread ours;

        Checks(Object target, int flags, Writer log, boolean names) {
            this.target = target;
            this.isEgl = target instanceof EGL10;
            this.checkError = (flags & CONFIG_CHECK_GL_ERROR) != 0;
            this.checkThread = (flags & CONFIG_CHECK_THREAD) != 0;
            this.log = log;
            this.names = names;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            if (method.getDeclaringClass() == Object.class) {
                switch (method.getName()) {
                case "equals": return proxy == args[0];
                case "hashCode": return System.identityHashCode(proxy);
                case "toString": return "GLDebugHelper(" + target + ")";
                default: break;
                }
            }
            if (checkThread && !isEgl) {
                Thread now = Thread.currentThread();
                if (ours == null) ours = now;
                else if (ours != now) throw new GLException(ERROR_WRONG_THREAD, "OpenGL method called from wrong thread.");
            }
            Object result;
            try {
                result = method.invoke(target, args);
            } catch (InvocationTargetException e) {
                throw e.getCause() != null ? e.getCause() : e;
            }
            if (log != null) say(method, args, result);
            if (isEgl) {
                if (!method.getName().equals("eglGetError")) eglErrors();
            } else if (checkError && !method.getName().equals("glGetError") && target instanceof GL10) {
                int error = ((GL10) target).glGetError();
                if (error != GL10.GL_NO_ERROR) throw new GLException(error);
            }
            return result;
        }

        private void eglErrors() {
            int error = ((EGL10) target).eglGetError();
            if (error == EGL10.EGL_SUCCESS) return;
            String said = "eglError: 0x" + Integer.toHexString(error);
            line(said);
            if (checkError) throw new GLException(error, said);
        }

        private void say(Method method, Object[] args, Object result) {
            StringBuilder b = new StringBuilder(method.getName()).append('(');
            Class<?>[] types = method.getParameterTypes();
            for (int i = 0; args != null && i < args.length; i++) {
                if (i > 0) b.append(", ");
                if (names) b.append("arg").append(i).append('=');
                Object a = args[i];
                if (a instanceof Integer && types[i] == int.class) b.append("0x").append(Integer.toHexString((Integer) a));
                else b.append(a);
            }
            b.append(");");
            if (method.getReturnType() != void.class) b.append(" returns ").append(result).append(';');
            line(b.toString());
        }

        private void line(String s) {
            try {
                log.write(s);
                log.write('\n');
                log.flush();
            } catch (IOException e) {
                // (Android's wrappers drop what their Writer refuses too.)
            }
        }
    }
}
