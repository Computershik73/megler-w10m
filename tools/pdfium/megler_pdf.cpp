/*
 * Megler: the pages of PDF files by PDFium, Android's own reader of them, where the phone's shell has none (megler_gfx_host.pdf_open): the native half of
 * megler.Pdfium, a library of Megler's Android (/system/lib/libmegler_pdf.so, tools/build-pdfium.sh), which is loaded when an app first opens a file with
 * android.graphics.pdf.PdfRenderer.
 *
 * One thread at a time: PDFium is for one, and PdfRenderer has a lock for all of it.
 */
#include <android/bitmap.h>
#include <android/log.h>
#include <errno.h>
#include <jni.h>
#include <math.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

#include "public/fpdfview.h"

#define SAY(...) __android_log_print(ANDROID_LOG_INFO, "MeglerPdf", __VA_ARGS__)

/* Why there is none (megler.Pdf). */
enum { BROKEN = 0, PASSWORD = 1 };

namespace {

struct Document {
  FPDF_DOCUMENT pdf;
  FPDF_FILEACCESS file;
  int fd;
  FPDF_PAGE page; /* the one asked for last: a list of pages is gone through one by one, and a page is drawn in parts */
  int index;
};

int g_said;

double now_ms() {
  struct timespec t;
  clock_gettime(CLOCK_MONOTONIC, &t);
  return t.tv_sec * 1e3 + t.tv_nsec / 1e6;
}

/* The file is read as its parts are wanted, by the app's descriptor, which PdfRenderer closes after the document. */
int read_block(void* param, unsigned long position, unsigned char* to, unsigned long size) {
  const int fd = static_cast<Document*>(param)->fd;
  while (size) {
    const ssize_t n = pread(fd, to, size, static_cast<off_t>(position));
    if (n < 0 && errno == EINTR) continue;
    if (n <= 0) return 0;
    to += n;
    position += static_cast<unsigned long>(n);
    size -= static_cast<unsigned long>(n);
  }
  return 1;
}

FPDF_PAGE page_of(Document* d, int index) {
  if (d->page && d->index == index) return d->page;
  if (d->page) FPDF_ClosePage(d->page);
  d->page = FPDF_LoadPage(d->pdf, index);
  d->index = index;
  return d->page;
}

void let_go(Document* d) {
  if (d->page) FPDF_ClosePage(d->page);
  if (d->pdf) FPDF_CloseDocument(d->pdf);
  free(d);
}

/* PDFium's colours are whole beside their alpha; Android's pictures have them multiplied by it. */
void premultiply(uint8_t* pixels, int width, int height, int stride) {
  for (int y = 0; y < height; y++) {
    uint32_t* p = reinterpret_cast<uint32_t*>(pixels + static_cast<size_t>(y) * stride);
    for (int x = 0; x < width; x++) {
      const uint32_t c = p[x], a = c >> 24;
      if (a == 255) continue;
      if (!a) {
        p[x] = 0;
        continue;
      }
      /* (Two at a time, x * a / 255 rounded.) */
      uint32_t rb = (c & 0xff00ff) * a + 0x800080, g = ((c >> 8) & 0xff) * a + 0x80;
      rb = ((rb + ((rb >> 8) & 0xff00ff)) >> 8) & 0xff00ff;
      g = (g + (g >> 8)) >> 8;
      p[x] = a << 24 | g << 8 | rb;
    }
  }
}

}  // namespace

extern "C" {

/* (int fd, long size, byte[] password with a 0 after it or null, int[] out) -> the document, its pages in out[0]; or 0, and why */
JNIEXPORT jlong JNICALL Java_megler_Pdfium_open(JNIEnv* env, jclass, jint fd, jlong size, jbyteArray password, jintArray out) {
  static bool ready;
  const double began = now_ms();
  if (!ready) {
    FPDF_InitLibrary();
    ready = true;
  }
  Document* d = static_cast<Document*>(calloc(1, sizeof(Document)));
  jint said = BROKEN;
  if (!d) return 0;
  d->fd = fd;
  d->file.m_FileLen = static_cast<unsigned long>(size);
  d->file.m_GetBlock = read_block;
  d->file.m_Param = d;
  jbyte* word = password ? env->GetByteArrayElements(password, nullptr) : nullptr;
  d->pdf = FPDF_LoadCustomDocument(&d->file, reinterpret_cast<const char*>(word));
  if (word) env->ReleaseByteArrayElements(password, word, JNI_ABORT);
  if (!d->pdf) {
    const unsigned long e = FPDF_GetLastError();
    if (e == FPDF_ERR_PASSWORD || e == FPDF_ERR_SECURITY) said = PASSWORD;
    SAY("a file of %lld KB does not open: %s", static_cast<long long>(size >> 10), e == FPDF_ERR_PASSWORD ? "it wants a password" : e == FPDF_ERR_SECURITY ? "its protection is of a kind that is not known" : "no PDF file, or a broken one");
    let_go(d);
    d = nullptr;
  } else {
    said = FPDF_GetPageCount(d->pdf);
    if (g_said < 8) SAY("a file of %lld KB, %d pages, open in %.0f ms", static_cast<long long>(size >> 10), said, now_ms() - began);
  }
  env->SetIntArrayRegion(out, 0, 1, &said);
  return static_cast<jlong>(reinterpret_cast<uintptr_t>(d));
}

/* (long pdf) -> whether the file would rather be scaled as it is printed */
JNIEXPORT jboolean JNICALL Java_megler_Pdfium_scales(JNIEnv*, jclass, jlong pdf) { return FPDF_VIEWERREF_GetPrintScaling(reinterpret_cast<Document*>(static_cast<uintptr_t>(pdf))->pdf) != 0; }

/* (long pdf, int page, float[] out) -> whether there is such a page: its size, as it is to be seen, in points */
JNIEXPORT jboolean JNICALL Java_megler_Pdfium_page(JNIEnv* env, jclass, jlong pdf, jint index, jfloatArray out) {
  const FPDF_PAGE page = page_of(reinterpret_cast<Document*>(static_cast<uintptr_t>(pdf)), index);
  if (!page) return JNI_FALSE;
  const jfloat size[2] = {static_cast<jfloat>(FPDF_GetPageWidth(page)), static_cast<jfloat>(FPDF_GetPageHeight(page))};
  env->SetFloatArrayRegion(out, 0, 2, size);
  return size[0] > 0 && size[1] > 0;
}

/* (long pdf, int page, float[] part, Bitmap bitmap) -> whether the part (left, top, right, bottom, in points) is drawn over the whole of the bitmap, which is empty */
JNIEXPORT jboolean JNICALL Java_megler_Pdfium_draw(JNIEnv* env, jclass, jlong pdf, jint index, jfloatArray part, jobject bitmap) {
  const double began = now_ms();
  AndroidBitmapInfo info;
  jfloat p[4];
  void* pixels = nullptr;
  const FPDF_PAGE page = page_of(reinterpret_cast<Document*>(static_cast<uintptr_t>(pdf)), index);
  env->GetFloatArrayRegion(part, 0, 4, p);
  if (!page || !(p[2] > p[0]) || !(p[3] > p[1]) || AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS || info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 ||
      AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS)
    return JNI_FALSE;
  bool drawn = false;
  const int width = static_cast<int>(info.width), height = static_cast<int>(info.height), stride = static_cast<int>(info.stride);
  if (const FPDF_BITMAP to = FPDFBitmap_CreateEx(width, height, FPDFBitmap_BGRA, pixels, stride)) {
    /* (PDFium takes the page as so many whole points wide and high, whatever part of one it has more.) */
    const double w = FPDF_GetPageWidth(page), h = FPDF_GetPageHeight(page);
    const double sx = width / (p[2] - p[0]), sy = height / (p[3] - p[1]);
    FS_MATRIX m = {static_cast<float>(w >= 1 ? sx * w / floor(w) : sx), 0, 0, static_cast<float>(h >= 1 ? sy * h / floor(h) : sy), static_cast<float>(-p[0] * sx), static_cast<float>(-p[1] * sy)};
    const FS_RECTF all = {0, 0, static_cast<float>(width), static_cast<float>(height)};
    /* (What is written into a form's fields and over the page is a part of it too, as Windows' reader shows it.) */
    FPDF_RenderPageBitmapWithMatrix(to, page, &m, &all, FPDF_ANNOT | FPDF_REVERSE_BYTE_ORDER);
    FPDFBitmap_Destroy(to);
    premultiply(static_cast<uint8_t*>(pixels), width, height, stride);
    drawn = true;
  }
  AndroidBitmap_unlockPixels(env, bitmap);
  if (g_said++ < 8) SAY("page %d, %.0f,%.0f-%.0f,%.0f of its points at %dx%d: %.0f ms", index, p[0], p[1], p[2], p[3], width, height, now_ms() - began);
  return drawn;
}

JNIEXPORT void JNICALL Java_megler_Pdfium_close(JNIEnv*, jclass, jlong pdf) { let_go(reinterpret_cast<Document*>(static_cast<uintptr_t>(pdf))); }

}  // extern "C"
