#include "pch.h"

#include "player/PictureEncoder.h"

#include "player/CodecWorker.h"
#include "shell/Files.h"
#include "shell/Platform.h"
#include "shell/ShellLog.h"
#include "shell/Strings.h"

#include <codecapi.h>
#include <mfapi.h>
#include <mferror.h>
#include <mftransform.h>
#include <icodecapi.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstring>
#include <deque>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

namespace megler::app {

namespace {

using codec::Worker;
using codec::missingDll;

const char* kindName(int kind) { return kind == MEGLER_CODEC_H265 ? "H.265" : "H.264"; }

/// The flag file codec-soft-encoder in LocalState\flags: Microsoft's encoder rather than the graphics chip's, to compare.
bool softWanted() {
    static const bool wanted = files::exists(platform::localStateDirectory() + L"\\flags\\codec-soft-encoder");
    return wanted;
}

HRESULT enumerate(const MFT_REGISTER_TYPE_INFO* output, UINT32 flags, IMFActivate*** found, UINT32* count) {
    __try {
        return MFTEnumEx(MFT_CATEGORY_VIDEO_ENCODER, flags, nullptr, output, found, count);
    } __except (missingDll(GetExceptionCode()) ? EXCEPTION_EXECUTE_HANDLER : EXCEPTION_CONTINUE_SEARCH) {
        return HRESULT_FROM_WIN32(ERROR_PROC_NOT_FOUND);
    }
}

struct Found {
    winrt::com_ptr<IMFActivate> activate;
    std::string name;
    bool chip = false;
};

/// The encoders Windows has for a kind, a graphics chip's first.
std::vector<Found> encodersFor(int kind) {
    std::vector<Found> all;
    if ((kind != MEGLER_CODEC_H264 && kind != MEGLER_CODEC_H265) || !codec::started()) return all;
    const MFT_REGISTER_TYPE_INFO output = {MFMediaType_Video, kind == MEGLER_CODEC_H264 ? MFVideoFormat_H264 : MFVideoFormat_HEVC};
    for (const bool chip : {true, false}) {
        if (chip && softWanted()) continue;
        IMFActivate** list = nullptr;
        UINT32 count = 0;
        const HRESULT hr = enumerate(&output, (chip ? MFT_ENUM_FLAG_HARDWARE : MFT_ENUM_FLAG_SYNCMFT | MFT_ENUM_FLAG_ASYNCMFT | MFT_ENUM_FLAG_LOCALMFT) | MFT_ENUM_FLAG_SORTANDFILTER, &list, &count);
        if (FAILED(hr)) {
            shellLog::write(format("encoder: MFTEnumEx for %s failed (0x%08X)", kindName(kind), unsigned(hr)));
            continue;
        }
        for (UINT32 i = 0; i < count; i++) {
            Found f;
            f.activate.attach(list[i]);
            f.chip = chip;
            f.name = "(no name)";
            wchar_t* name = nullptr;
            UINT32 length = 0;
            if (SUCCEEDED(f.activate->GetAllocatedString(MFT_FRIENDLY_NAME_Attribute, &name, &length)) && name) {
                f.name = narrow(name);
                CoTaskMemFree(name);
            }
            all.push_back(std::move(f));
        }
        CoTaskMemFree(list);
    }
    return all;
}

struct Unit {
    std::vector<uint8_t> bytes;
    int64_t timeUs = 0;
    bool key = false;
};

/// One encoder. All but `ready` and `handed` is its worker's thread's.
struct Encoder {
    std::unique_ptr<Worker> worker = std::make_unique<Worker>();
    int kind = 0;
    megler_codec_want want = {};
    std::string name;
    bool chip = false, async = false, ownSamples = false, failed = false, said = false, bitsRefused = false;
    winrt::com_ptr<IMFActivate> activate;
    winrt::com_ptr<IMFTransform> transform;
    winrt::com_ptr<IMFMediaEventGenerator> events;
    winrt::com_ptr<ICodecAPI> api;
    DWORD in = 0, out = 0, outBytes = 0;
    int wants = 0;          // pictures an asynchronous one has asked for
    bool ended = false;     // it has said that nothing more comes
    std::atomic<bool> left{false}; // it was not made in time, and nobody waits for it any more
    std::vector<uint8_t> sets; // the parameter sets, as its output type has them
    uint64_t pictures = 0, units = 0, bytes = 0, busyNs = 0;

    std::mutex mutex;
    std::deque<std::shared_ptr<Unit>> ready;
    std::shared_ptr<Unit> handed; // what encode_pull gave last

    bool fail(const std::string& what) {
        failed = true;
        if (!said) shellLog::write(format("encoder: %s (%s): %s", kindName(kind), name.c_str(), what.c_str()));
        said = true;
        return false;
    }

    bool set(const GUID& what, VARTYPE type, UINT32 value) {
        if (!api) return false;
        VARIANT v;
        VariantInit(&v);
        v.vt = type;
        if (type == VT_BOOL) v.boolVal = value ? VARIANT_TRUE : VARIANT_FALSE;
        else v.ulVal = value;
        return SUCCEEDED(api->SetValue(&what, &v));
    }

    void describe(IMFMediaType* type) const {
        type->SetGUID(MF_MT_MAJOR_TYPE, MFMediaType_Video);
        MFSetAttributeSize(type, MF_MT_FRAME_SIZE, UINT32(want.width), UINT32(want.height));
        MFSetAttributeRatio(type, MF_MT_FRAME_RATE, UINT32(want.rate), 1);
        MFSetAttributeRatio(type, MF_MT_PIXEL_ASPECT_RATIO, 1, 1);
        type->SetUINT32(MF_MT_INTERLACE_MODE, MFVideoInterlace_Progressive);
        const bool hd = want.matrix == MEGLER_CODEC_BT709;
        type->SetUINT32(MF_MT_YUV_MATRIX, hd ? MFVideoTransferMatrix_BT709 : MFVideoTransferMatrix_BT601);
        type->SetUINT32(MF_MT_VIDEO_PRIMARIES, hd ? MFVideoPrimaries_BT709 : MFVideoPrimaries_SMPTE170M);
        type->SetUINT32(MF_MT_TRANSFER_FUNCTION, MFVideoTransFunc_709);
        type->SetUINT32(MF_MT_VIDEO_NOMINAL_RANGE, MFNominalRange_16_235);
    }

    /// The transform's types set, the unit's first: what it is to make decides what it takes.
    bool configure() {
        winrt::com_ptr<IMFAttributes> attributes;
        UINT32 beside = 0;
        if (SUCCEEDED(transform->GetAttributes(attributes.put())) && attributes) {
            attributes->GetUINT32(MF_TRANSFORM_ASYNC, &beside);
            if (beside) attributes->SetUINT32(MF_TRANSFORM_ASYNC_UNLOCK, TRUE);
            attributes->SetUINT32(MF_LOW_LATENCY, TRUE);
        }
        async = beside != 0;
        if (async && !(events = transform.try_as<IMFMediaEventGenerator>())) return fail("works by events and has none");
        if (transform->GetStreamIDs(1, &in, 1, &out) != S_OK) in = out = 0;
        api = transform.try_as<ICodecAPI>();
        // (What one of them does not know it refuses, and goes on without.)
        set(CODECAPI_AVEncCommonRateControlMode, VT_UI4, eAVEncCommonRateControlMode_UnconstrainedVBR);
        set(CODECAPI_AVEncCommonMeanBitRate, VT_UI4, UINT32(want.bits));
        set(CODECAPI_AVLowLatencyMode, VT_BOOL, 1);
        set(CODECAPI_AVEncMPVDefaultBPictureCount, VT_UI4, 0);
        if (want.key_every > 0) set(CODECAPI_AVEncMPVGOPSize, VT_UI4, UINT32(want.key_every));
        winrt::com_ptr<IMFMediaType> type;
        HRESULT hr = E_FAIL;
        for (const UINT32 profile : {UINT32(kind == MEGLER_CODEC_H264 ? eAVEncH264VProfile_Main : eAVEncH265VProfile_Main_420_8), UINT32(kind == MEGLER_CODEC_H264 ? eAVEncH264VProfile_Base : 0), UINT32(0)}) {
            type = nullptr;
            MFCreateMediaType(type.put());
            describe(type.get());
            type->SetGUID(MF_MT_SUBTYPE, kind == MEGLER_CODEC_H264 ? MFVideoFormat_H264 : MFVideoFormat_HEVC);
            type->SetUINT32(MF_MT_AVG_BITRATE, UINT32(want.bits));
            if (profile) type->SetUINT32(MF_MT_MPEG2_PROFILE, profile);
            if (SUCCEEDED(hr = transform->SetOutputType(out, type.get(), 0))) break;
        }
        if (FAILED(hr)) return fail(format("the output type was refused (0x%08X)", unsigned(hr)));
        type = nullptr;
        MFCreateMediaType(type.put());
        describe(type.get());
        type->SetGUID(MF_MT_SUBTYPE, MFVideoFormat_NV12);
        type->SetUINT32(MF_MT_DEFAULT_STRIDE, UINT32(want.width));
        if (FAILED(hr = transform->SetInputType(in, type.get(), 0))) return fail(format("the input type was refused (0x%08X)", unsigned(hr)));
        if (!streams()) return false;
        transform->ProcessMessage(MFT_MESSAGE_NOTIFY_BEGIN_STREAMING, 0);
        transform->ProcessMessage(MFT_MESSAGE_NOTIFY_START_OF_STREAM, 0);
        return true;
    }

    /// Who brings the units' buffers, how large they are, and the parameter sets.
    bool streams() {
        MFT_OUTPUT_STREAM_INFO info = {};
        const HRESULT hr = transform->GetOutputStreamInfo(out, &info);
        if (FAILED(hr)) return fail(format("GetOutputStreamInfo 0x%08X", unsigned(hr)));
        ownSamples = (info.dwFlags & (MFT_OUTPUT_STREAM_PROVIDES_SAMPLES | MFT_OUTPUT_STREAM_CAN_PROVIDE_SAMPLES)) != 0;
        outBytes = std::max<DWORD>(info.cbSize, DWORD(want.width * want.height * 3 / 2));
        winrt::com_ptr<IMFMediaType> type;
        UINT32 size = 0;
        if (SUCCEEDED(transform->GetOutputCurrentType(out, type.put())) && type && SUCCEEDED(type->GetBlobSize(MF_MT_MPEG_SEQUENCE_HEADER, &size)) && size) {
            sets.resize(size);
            type->GetBlob(MF_MT_MPEG_SEQUENCE_HEADER, sets.data(), size, nullptr);
        }
        return true;
    }

    /// Whether a unit has the parameter sets in it: H.264's SPS (7), H.265's VPS (32).
    bool hasSets(const uint8_t* b, size_t n) const {
        for (size_t i = 0; i + 3 < n; i++) {
            if (b[i] || b[i + 1] || b[i + 2] != 1) continue;
            const int type = kind == MEGLER_CODEC_H264 ? b[i + 3] & 31 : b[i + 3] >> 1 & 63;
            if (type == (kind == MEGLER_CODEC_H264 ? 7 : 32)) return true;
            if (kind == MEGLER_CODEC_H264 ? type == 1 || type == 5 : type < 32) return false; // (a slice: nothing of the kind comes behind it)
            i += 2;
        }
        return false;
    }

    bool take(IMFSample* sample) {
        winrt::com_ptr<IMFMediaBuffer> buffer;
        BYTE* from = nullptr;
        DWORD size = 0;
        if (FAILED(sample->ConvertToContiguousBuffer(buffer.put())) || FAILED(buffer->Lock(&from, nullptr, &size))) return fail("a unit's buffer cannot be read");
        auto unit = std::make_shared<Unit>();
        LONGLONG time = 0;
        UINT32 key = 0;
        sample->GetSampleTime(&time);
        sample->GetUINT32(MFSampleExtension_CleanPoint, &key);
        unit->timeUs = time / 10;
        unit->key = key != 0 || !units;
        if (unit->key && !sets.empty() && !hasSets(from, size)) unit->bytes = sets;
        unit->bytes.insert(unit->bytes.end(), from, from + size);
        buffer->Unlock();
        units++;
        bytes += size;
        if (!size) return true;
        std::lock_guard<std::mutex> lock(mutex);
        ready.push_back(std::move(unit));
        return true;
    }

    /// One output asked for. *more: there was one, and there may be another.
    bool output(bool* more) {
        *more = false;
        winrt::com_ptr<IMFSample> ours;
        if (!ownSamples) {
            winrt::com_ptr<IMFMediaBuffer> buffer;
            if (FAILED(MFCreateSample(ours.put())) || FAILED(MFCreateMemoryBuffer(outBytes, buffer.put()))) return fail("no memory for a unit");
            ours->AddBuffer(buffer.get());
        }
        MFT_OUTPUT_DATA_BUFFER data = {};
        data.dwStreamID = out;
        data.pSample = ours.get();
        DWORD status = 0;
        const HRESULT hr = transform->ProcessOutput(0, 1, &data, &status);
        if (data.pEvents) data.pEvents->Release();
        winrt::com_ptr<IMFSample> theirs;
        if (ownSamples && data.pSample) theirs.attach(data.pSample);
        if (hr == MF_E_TRANSFORM_NEED_MORE_INPUT) return true;
        if (hr == MF_E_TRANSFORM_STREAM_CHANGE) {
            // Its own form of what was asked of it: taken.
            winrt::com_ptr<IMFMediaType> type;
            if (FAILED(transform->GetOutputAvailableType(out, 0, type.put())) || FAILED(transform->SetOutputType(out, type.get(), 0)) || !streams()) return fail("its output changed, and cannot be set anew");
            *more = true;
            return true;
        }
        if (FAILED(hr)) return fail(format("ProcessOutput 0x%08X", unsigned(hr)));
        IMFSample* sample = ownSamples ? theirs.get() : ours.get();
        *more = true;
        return !sample || (data.dwStatus & MFT_OUTPUT_DATA_BUFFER_NO_SAMPLE) ? true : take(sample);
    }

    bool outputs() {
        bool more = true;
        for (int guard = 0; more && guard < 1000; guard++)
            if (!output(&more)) return false;
        return true;
    }

    /// What an asynchronous one has said since: `until` answers true when it was waited for long enough. False when it failed.
    bool listen(const std::function<bool()>& until, int ms) {
        const auto end = std::chrono::steady_clock::now() + std::chrono::milliseconds(ms);
        for (;;) {
            winrt::com_ptr<IMFMediaEvent> event;
            const HRESULT hr = events->GetEvent(MF_EVENT_FLAG_NO_WAIT, event.put());
            if (hr == MF_E_NO_EVENTS_AVAILABLE) {
                if (until()) return true;
                if (std::chrono::steady_clock::now() >= end) return fail(format("said nothing for %d ms", ms));
                Sleep(1);
                continue;
            }
            if (FAILED(hr)) return fail(format("GetEvent 0x%08X", unsigned(hr)));
            MediaEventType type = MEUnknown;
            HRESULT status = S_OK;
            event->GetType(&type);
            event->GetStatus(&status);
            if (type == METransformNeedInput) wants++;
            else if (type == METransformHaveOutput) {
                bool more = false;
                if (!output(&more)) return false;
            } else if (type == METransformDrainComplete) ended = true;
            else if (type == MEError || FAILED(status)) return fail(format("stopped (0x%08X)", unsigned(status)));
        }
    }

    bool put(const std::vector<uint8_t>& nv12, int64_t timeUs, bool key) {
        if (failed || !transform) return false;
        const auto began = std::chrono::steady_clock::now();
        if (async && !listen([this] { return wants > 0; }, 4000)) return false;
        if (key && pictures) set(CODECAPI_AVEncVideoForceKeyFrame, VT_UI4, 1);
        winrt::com_ptr<IMFSample> sample;
        winrt::com_ptr<IMFMediaBuffer> buffer;
        BYTE* to = nullptr;
        if (FAILED(MFCreateSample(sample.put())) || FAILED(MFCreateMemoryBuffer(DWORD(nv12.size()), buffer.put())) || FAILED(buffer->Lock(&to, nullptr, nullptr))) return fail("no memory for a picture");
        memcpy(to, nv12.data(), nv12.size());
        buffer->Unlock();
        buffer->SetCurrentLength(DWORD(nv12.size()));
        sample->AddBuffer(buffer.get());
        sample->SetSampleTime(timeUs * 10);
        sample->SetSampleDuration(10000000 / std::max(1, want.rate));
        HRESULT hr = transform->ProcessInput(in, sample.get(), 0);
        if (hr == MF_E_NOTACCEPTING && !async) {
            if (!outputs()) return false;
            hr = transform->ProcessInput(in, sample.get(), 0);
        }
        if (FAILED(hr)) return fail(format("ProcessInput 0x%08X for the picture at %lld ms", unsigned(hr), (long long)(timeUs / 1000)));
        pictures++;
        const bool ok = async ? (wants--, listen([] { return true; }, 0)) : outputs();
        busyNs += uint64_t(std::chrono::duration_cast<std::chrono::nanoseconds>(std::chrono::steady_clock::now() - began).count());
        return ok;
    }

    void end() {
        if (failed || !transform) return;
        transform->ProcessMessage(MFT_MESSAGE_NOTIFY_END_OF_STREAM, 0);
        ended = false;
        transform->ProcessMessage(MFT_MESSAGE_COMMAND_DRAIN, 0);
        if (async) listen([this] { return ended; }, 4000);
        else outputs();
    }

    /**
     * Shut down, and only then let go of. One that works beside the program is let go of a second later: a callback of its own work queue may be under way, which nothing of ours can
     * wait for, and NVIDIA's holds nothing of the encoder meanwhile. It was gone under the callback, which entered a lock that was deleted, and the program ended
     * (nvEncMFTH264x.dll and nvEncMFThevcx.dll, one of some dozen encoders closed after a few pictures). Once shut down, such a callback finds so and leaves.
     */
    void close() {
        if (transform) transform->ProcessMessage(MFT_MESSAGE_NOTIFY_END_STREAMING, 0);
        api = nullptr;
        events = nullptr;
        if (activate) activate->ShutdownObject();
        if (async && transform) {
            std::thread([held = std::move(transform)]() mutable {
                std::this_thread::sleep_for(std::chrono::seconds(1));
                held = nullptr;
            }).detach();
        }
        transform = nullptr;
        activate = nullptr;
    }
};

/// Asked once for each kind, and kept.
bool limitsThunk(void*, int kind, megler_codec_limits* out) {
    static std::mutex mutex;
    static megler_codec_limits known[MEGLER_CODEC_H265 + 1] = {};
    static int asked[MEGLER_CODEC_H265 + 1] = {}; // 1: there, -1: none
    if (kind != MEGLER_CODEC_H264 && kind != MEGLER_CODEC_H265) return false;
    std::lock_guard<std::mutex> lock(mutex);
    if (!asked[kind]) {
        static Worker* const worker = new Worker(); // (never destroyed: an app's threads may still be in a call when the process ends)
        auto found = std::make_shared<std::vector<Found>>();
        worker->run([kind, found] { *found = encodersFor(kind); });
        std::string names;
        for (const Found& f : *found) names += (names.empty() ? "" : ", ") + f.name + (f.chip ? " (the graphics chip's)" : "");
        shellLog::write(format("encoder: %s: %s", kindName(kind), names.empty() ? "none" : names.c_str()));
        asked[kind] = found->empty() ? -1 : 1;
        // (Every phone's chip records 1080p; in software a phone makes 720p.)
        const bool chip = !found->empty() && found->front().chip;
        known[kind].max_width = 1920, known[kind].max_height = 1088, known[kind].max_rate = 30, known[kind].hardware = chip;
    }
    *out = known[kind];
    return asked[kind] > 0;
}

/// An encoder that takes it, the first of them that Windows lists; none of the names in `stuck`. One that does not come back from being
/// made has its name put there.
void* openPastStuck(int kind, const megler_codec_want* asked, std::vector<std::string>& stuck) {
    auto encoder = std::make_unique<Encoder>();
    Encoder* e = encoder.get();
    e->kind = kind;
    e->want = *asked;
    e->want.rate = std::clamp(e->want.rate, 1, 240);
    e->want.bits = std::max(e->want.bits, 16000);
    auto ok = std::make_shared<bool>(false);
    const bool ran = e->worker->run([e, ok, stuck] {
        for (Found& f : encodersFor(e->kind)) {
            if (std::find(stuck.begin(), stuck.end(), f.name) != stuck.end()) continue;
            e->name = f.name;
            e->chip = f.chip;
            e->failed = e->said = false;
            const HRESULT hr = f.activate->ActivateObject(__uuidof(IMFTransform), e->transform.put_void());
            if (FAILED(hr)) {
                e->fail(format("not made (0x%08X)", unsigned(hr)));
                continue;
            }
            e->activate = f.activate;
            if ((*ok = e->configure())) break;
            e->close();
        }
        shellLog::write(*ok ? format("encoder: %s by %s%s, %dx%d, %d pictures and %d kbit a second, a key picture every %d", kindName(e->kind), e->name.c_str(), e->async ? " (beside the program)" : "",
                                     e->want.width, e->want.height, e->want.rate, e->want.bits / 1000, e->want.key_every)
                            : format("encoder: none for %s of %dx%d", kindName(e->kind), e->want.width, e->want.height));
        if (*ok && e->left) {
            shellLog::write(format("encoder: %s (%s) is closed again: it was no longer waited for", kindName(e->kind), e->name.c_str()));
            e->close();
        }
    });
    if (!ran) {
        shellLog::write(format("encoder: %s (%s) did not return from being made", kindName(kind), e->name.c_str()));
        stuck.push_back(e->name);
        e->left = true;
        encoder.release(); // left to its worker's thread, which may yet come back to it
        return nullptr;
    }
    return *ok ? encoder.release() : nullptr;
}

/// (A graphics driver may not come back: NVIDIA's HEVC encoder did not within the eight seconds, once, with other tests beside it. The next
/// encoder is asked then -- another chip's, or Windows' in software --, on a thread of its own; an app that records a film had none.)
void* openThunk(void*, int kind, const megler_codec_want* asked) {
    std::vector<std::string> stuck;
    for (;;) {
        const size_t before = stuck.size();
        void* const encoder = openPastStuck(kind, asked, stuck);
        if (encoder || stuck.size() == before || stuck.size() >= 2) return encoder;
    }
}

bool encodeThunk(void*, void* encoder, const megler_codec_picture* p, bool key) {
    auto* e = static_cast<Encoder*>(encoder);
    if (e->worker->stuck() || !p || p->format != MEGLER_CODEC_NV12 || p->width != e->want.width || p->height != e->want.height) return false;
    // (The picture's bytes are the work's own: it may outlive this call.)
    auto nv12 = std::make_shared<std::vector<uint8_t>>(size_t(p->width) * p->height * 3 / 2);
    for (int y = 0; y < p->height; y++) memcpy(nv12->data() + size_t(y) * p->width, p->data + size_t(y) * p->stride, size_t(p->width));
    for (int y = 0; y < p->height / 2; y++) memcpy(nv12->data() + size_t(p->height + y) * p->width, p->chroma + size_t(y) * p->chroma_stride, size_t(p->width));
    auto ok = std::make_shared<bool>(false);
    const int64_t time = p->time_us;
    if (!e->worker->run([e, nv12, time, key, ok] { *ok = e->put(*nv12, time, key); })) {
        shellLog::write(format("encoder: %s (%s) did not return from a picture", kindName(e->kind), e->name.c_str()));
        return false;
    }
    return *ok;
}

void endThunk(void*, void* encoder) {
    auto* e = static_cast<Encoder*>(encoder);
    if (!e->worker->stuck()) e->worker->run([e] { e->end(); });
}

bool pullThunk(void*, void* encoder, megler_codec_unit* unit) {
    auto* e = static_cast<Encoder*>(encoder);
    std::lock_guard<std::mutex> lock(e->mutex);
    if (e->ready.empty()) return false;
    e->handed = e->ready.front();
    e->ready.pop_front();
    unit->data = e->handed->bytes.data();
    unit->size = e->handed->bytes.size();
    unit->time_us = e->handed->timeUs;
    unit->key = e->handed->key;
    return true;
}

void bitsThunk(void*, void* encoder, int bits) {
    auto* e = static_cast<Encoder*>(encoder);
    if (e->worker->stuck()) return;
    e->worker->run([e, bits] {
        e->want.bits = std::max(bits, 16000);
        if (!e->set(CODECAPI_AVEncCommonMeanBitRate, VT_UI4, UINT32(e->want.bits)) && !e->bitsRefused) {
            e->bitsRefused = true;
            shellLog::write(format("encoder: %s (%s) keeps the bits it began with", kindName(e->kind), e->name.c_str()));
        }
    });
}

void closeThunk(void*, void* encoder) {
    auto* e = static_cast<Encoder*>(encoder);
    if (e->worker->stuck() || !e->worker->run([e] { e->close(); })) return; // (left to its worker's thread)
    shellLog::write(format("encoder: %s (%s) closed: %llu pictures, %llu units of %llu bytes, %.1f ms a picture", kindName(e->kind), e->name.c_str(), (unsigned long long)e->pictures, (unsigned long long)e->units,
                           (unsigned long long)e->bytes, e->pictures ? double(e->busyNs) / 1e6 / double(e->pictures) : 0.0));
    delete e;
}

} // namespace

void PictureEncoder::add(megler_codec_host& host) {
    host.encode_limits = &limitsThunk;
    host.encode_open = &openThunk;
    host.encode = &encodeThunk;
    host.encode_end = &endThunk;
    host.encode_pull = &pullThunk;
    host.encode_close = &closeThunk;
    host.encode_bits = &bitsThunk;
}

} // namespace megler::app
