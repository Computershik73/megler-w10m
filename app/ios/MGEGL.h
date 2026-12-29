/*
 * EGL over EAGL: what the core asks ANGLE for on Windows 10 Mobile, made of
 * iOS's own OpenGL ES (MGEGL.m says how).
 *
 * The core takes EGL's and OpenGL ES's functions by name from MGEGLResolve
 * (megler_set_gl_provider). The app's window is a CAEAGLLayer of the
 * shell's: the shell hands it over as the "texture" of its window host
 * (acquire_target), the core makes a surface of it through
 * eglCreatePbufferFromClientBuffer, and the shell's present shows the
 * finished frame with MGEGLPresent.
 */
#import <OpenGLES/EAGL.h>
#import <QuartzCore/QuartzCore.h>

#ifdef __cplusplus
extern "C" {
#endif

/* The function the core asks for by name: EGL's, OpenGL ES's, or the shell's stand-in for one. NULL when there is none. */
void *MGEGLResolve(const char *name);

/* Shows the last frame drawn into the surface made of `layer`, from the thread whose context drew it. */
void MGEGLPresent(CAEAGLLayer *layer);

/* The frame drawn into the surface made of `layer`, before it is shown, as a PNG file at `path`: for unattended runs (flag shots). */
BOOL MGEGLCapture(CAEAGLLayer *layer, NSString *path);

/* Everything the sharegroup's own context gave the GPU, finished: before Megler is suspended (QA1766). */
void MGEGLFinish(void);

/* A context of the sharegroup, warmed (MGEGL.m, warm), not current; nil where there is no OpenGL ES. For the window's drawing (MGCanvasGL.m). */
EAGLContext *MGEGLSharedContext(void);

/* What the device's OpenGL ES is, for the log: "OpenGL ES 2.0 on PowerVR SGX 543". */
NSString *MGEGLDescribe(void);

/*
 * Pictures kept on the graphics processor (megler_gfx_host's texture_frame and draw_texture, MGGfx.m): a pbuffer's shared
 * picture (the handle eglQuerySurfacePointerANGLE gives, its rows bottom first) copied into a texture of the sharegroup,
 * *texture made or remade to its size (*width, *height) as needed; on any thread. NO where the handle is none of these or
 * the copy failed. MGEGLDeleteTexture lets go of such a texture.
 */
BOOL MGEGLCopyShared(const void *handle, unsigned *texture, int *width, int *height);
void MGEGLDeleteTexture(unsigned texture);

/* One picture to show: its texture (rows bottom first), where in the window's pixels (the top left 0, 0) and the clip there. */
typedef struct MGEGLQuad {
    unsigned texture;
    float x, y, w, h;
    float clip_x, clip_y, clip_w, clip_h;
    float alpha;                       /* 0..1 */
} MGEGLQuad;

/*
 * The pictures drawn into `layer` (a CAEAGLLayer of the shell's, under the window's picture of its views, which leaves holes
 * where they show), a window of window_w x window_h pixels stretched over the layer, the rest black, and shown. On the main
 * thread. n == 0: the layer shown black.
 */
void MGEGLComposeQuads(CAEAGLLayer *layer, const MGEGLQuad *quads, int n, int window_w, int window_h);

/* The compositor made and its first draw done now, while the process has addresses to spare (MGEGL.m, warm). Main thread. */
void MGEGLWarmCompositor(CAEAGLLayer *layer);

/* The same, and what was drawn read back first, upright, as an image of the layer's pixels (the caller releases it); NULL
   where it could not be. For the shots. On the main thread. */
CGImageRef MGEGLComposeQuadsImage(CAEAGLLayer *layer, const MGEGLQuad *quads, int n, int window_w, int window_h);

/* A texture of the sharegroup (MGEGLCopyShared's) read back as an image (the caller releases it), its rows bottom first as
   OpenGL has them: drawn as it is into a context whose y goes down, the picture stands upright. NULL where it cannot be
   read. On any thread. */
CGImageRef MGEGLTextureImage(unsigned texture, int width, int height);

#ifdef __cplusplus
}
#endif
