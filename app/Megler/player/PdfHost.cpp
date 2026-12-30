#include "pch.h"

#include "player/PdfHost.h"

#include "player/CodecWorker.h"
#include "shell/ShellLog.h"
#include "shell/Strings.h"

#include <winrt/Windows.Data.Pdf.h>
#include <winrt/Windows.Graphics.Imaging.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstring>
#include <memory>
#include <string>
#include <vector>

namespace megler::app {
namespace {

using namespace winrt::Windows::Graphics::Imaging;
using winrt::Windows::Data::Pdf::PdfDocument;
using winrt::Windows::Data::Pdf::PdfPage;
using winrt::Windows::Data::Pdf::PdfPageRenderOptions;
using winrt::Windows::Storage::Streams::DataWriter;
using winrt::Windows::Storage::Streams::InMemoryRandomAccessStream;

/// How long a document may take to open, and a page to be drawn: one that takes longer is given up on, and every later one with it (CodecWorker.h).
constexpr std::chrono::milliseconds callTime{60000};
/// Windows says a page's size in units of 1/96 inch, Android in points, 1/72.
constexpr float unitsAPoint = 96.0f / 72.0f;

struct Document {
    PdfDocument pdf{nullptr};
    PdfPage page{nullptr};     // the one drawn or asked for last: a list of pages is gone through one by one
    int index = -1;
};

/// The thread everything is done on: none of it is for a thread of the user interface, which must not wait for it.
codec::Worker& worker() {
    static codec::Worker* const w = new codec::Worker;
    return *w;
}

const PdfPage& pageOf(Document& d, int index) {
    if (d.index != index || !d.page) {
        d.page = nullptr;
        d.page = d.pdf.GetPage(uint32_t(index));
        d.index = index;
    }
    return d.page;
}

std::string sayOf(const winrt::hresult_error& e) { return format("0x%08X %s", unsigned(e.code()), narrow(e.message()).c_str()); }

void* MEGLER_CB pdfOpen(void*, const void* data, size_t size, const char* password, int* pages, int* why) {
    struct Call {
        std::vector<uint8_t> bytes;
        std::string password;
        std::shared_ptr<Document> document;
        int why = MEGLER_PDF_BROKEN;
    };
    auto call = std::make_shared<Call>();
    call->bytes.assign(static_cast<const uint8_t*>(data), static_cast<const uint8_t*>(data) + size);
    if (password) call->password = password;
    worker().run([call] {
        try {
            const auto started = std::chrono::steady_clock::now();
            InMemoryRandomAccessStream file;
            DataWriter writer(file);
            writer.WriteBytes(call->bytes);
            writer.StoreAsync().get();
            writer.DetachStream();
            file.Seek(0);
            auto d = std::make_shared<Document>();
            d->pdf = call->password.empty() ? PdfDocument::LoadFromStreamAsync(file).get()
                                            : PdfDocument::LoadFromStreamAsync(file, winrt::to_hstring(call->password)).get();
            call->document = d;
            static std::atomic<int> said{0};
            if (said++ < 8)
                shellLog::write(format("pdf: a file of %zu KB, %u pages, open in %lld ms", call->bytes.size() >> 10, d->pdf.PageCount(),
                                       (long long)std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - started).count()));
        } catch (const winrt::hresult_error& e) {
            // (ERROR_WRONG_PASSWORD, for a file that has one as well as for a wrong one.)
            if (e.code() == HRESULT_FROM_WIN32(ERROR_WRONG_PASSWORD)) call->why = MEGLER_PDF_PASSWORD;
            shellLog::write("pdf: a file of " + std::to_string(call->bytes.size() >> 10) + " KB does not open: " + sayOf(e));
        }
        call->bytes.clear();
        call->bytes.shrink_to_fit();
    }, callTime);
    *why = call->why;
    if (!call->document) return nullptr;
    *pages = int(call->document->pdf.PageCount());
    return new std::shared_ptr<Document>(call->document);
}

bool MEGLER_CB pdfPage(void*, void* pdf, int page, float* width, float* height) {
    struct Call { float width = 0, height = 0; };
    auto call = std::make_shared<Call>();
    const std::shared_ptr<Document> d = *static_cast<std::shared_ptr<Document>*>(pdf);
    worker().run([call, d, page] {
        try {
            const auto size = pageOf(*d, page).Size();
            call->width = size.Width / unitsAPoint;
            call->height = size.Height / unitsAPoint;
        } catch (const winrt::hresult_error& e) {
            shellLog::write("pdf: page " + std::to_string(page) + " is not had: " + sayOf(e));
        }
    }, callTime);
    *width = call->width;
    *height = call->height;
    return call->width > 0 && call->height > 0;
}

/// The page's part drawn by Windows as a picture's file in memory, and that read: what it can give without the programs' own graphics device.
bool MEGLER_CB pdfDraw(void*, void* pdf, int page, const float* part, void* pixels, int width, int height, int stride) {
    struct Call {
        std::vector<uint8_t> pixels;
        float left, top, right, bottom;
        bool drawn = false;
    };
    auto call = std::make_shared<Call>();
    call->left = part[0]; call->top = part[1]; call->right = part[2]; call->bottom = part[3];
    const std::shared_ptr<Document> d = *static_cast<std::shared_ptr<Document>*>(pdf);
    worker().run([call, d, page, width, height] {
        try {
            const auto started = std::chrono::steady_clock::now();
            const PdfPage& p = pageOf(*d, page);
            const auto size = p.Size();
            const float left = std::clamp(call->left * unitsAPoint, 0.0f, size.Width), top = std::clamp(call->top * unitsAPoint, 0.0f, size.Height),
                        right = std::clamp(call->right * unitsAPoint, left, size.Width), bottom = std::clamp(call->bottom * unitsAPoint, top, size.Height);
            PdfPageRenderOptions o;
            o.SourceRect({left, top, right - left, bottom - top});
            o.DestinationWidth(uint32_t(width));
            o.DestinationHeight(uint32_t(height));
            o.BackgroundColor(winrt::Windows::UI::Color{0, 0, 0, 0});
            o.IsIgnoringHighContrast(true);
            InMemoryRandomAccessStream picture;
            p.RenderToStreamAsync(picture, o).get();
            const auto drawn = std::chrono::steady_clock::now();
            const BitmapDecoder decoder = BitmapDecoder::CreateAsync(picture).get();
            BitmapTransform transform;
            if (decoder.PixelWidth() != uint32_t(width) || decoder.PixelHeight() != uint32_t(height)) {
                transform.ScaledWidth(uint32_t(width));
                transform.ScaledHeight(uint32_t(height));
                transform.InterpolationMode(BitmapInterpolationMode::Fant);
            }
            const auto read = decoder.GetPixelDataAsync(BitmapPixelFormat::Bgra8, BitmapAlphaMode::Premultiplied, transform, ExifOrientationMode::IgnoreExifOrientation,
                                                        ColorManagementMode::DoNotColorManage).get();
            const auto bytes = read.DetachPixelData();
            call->pixels.assign(bytes.begin(), bytes.end());
            call->drawn = call->pixels.size() >= size_t(width) * 4 * size_t(height);
            static std::atomic<int> said{0};
            if (said++ < 8)
                shellLog::write(format("pdf: page %d, %.0f,%.0f-%.0f,%.0f of %.0fx%.0f units at %dx%d (Windows made %ux%u): %lld ms to draw, %lld to read", page, left, top, right, bottom,
                                       size.Width, size.Height, width, height, decoder.PixelWidth(), decoder.PixelHeight(),
                                       (long long)std::chrono::duration_cast<std::chrono::milliseconds>(drawn - started).count(),
                                       (long long)std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - drawn).count()));
        } catch (const winrt::hresult_error& e) {
            shellLog::write("pdf: page " + std::to_string(page) + " is not drawn: " + sayOf(e));
        }
    }, callTime);
    if (!call->drawn) return false;
    for (int y = 0; y < height; y++)
        memcpy(static_cast<uint8_t*>(pixels) + size_t(y) * size_t(stride), call->pixels.data() + size_t(y) * size_t(width) * 4, size_t(width) * 4);
    return true;
}

void MEGLER_CB pdfClose(void*, void* pdf) {
    auto* const held = static_cast<std::shared_ptr<Document>*>(pdf);
    const std::shared_ptr<Document> d = *held;
    delete held;
    worker().run([d] {
        d->page = nullptr;
        d->pdf = nullptr;
    }, callTime);
}

} // namespace

void PdfHost::add(megler_gfx_host& host) {
    host.pdf_open = &pdfOpen;
    host.pdf_page = &pdfPage;
    host.pdf_draw = &pdfDraw;
    host.pdf_close = &pdfClose;
}

} // namespace megler::app
