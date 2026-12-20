#include "pch.h"

#include "player/WindowsVolume.h"

#include "shell/Platform.h"
#include "shell/ShellLog.h"
#include "shell/Strings.h"

#include <mmdeviceapi.h>
#include <endpointvolume.h>

#include <winrt/Windows.Media.Devices.h>

#include <atomic>
#include <chrono>
#include <mutex>

// (Not declared for an app; kernelbase.dll has it, as player/WifiHost.cpp uses it.)
extern "C" __declspec(dllimport) HMODULE WINAPI GetModuleHandleW(LPCWSTR moduleName);

namespace megler::app::windowsVolume {

namespace {

/// The context Megler's own changes of the endpoint's volume are made with: a notification with it is said as Megler's.
const GUID ownContext = {0x6d3b5f21, 0x9c4e, 0x4a8b, {0x9f, 0x31, 0x52, 0x0b, 0x7e, 0x44, 0xa1, 0x90}};

/// How long an activation is waited for.
constexpr DWORD activationMilliseconds = 5000;
/// How many changes are said in the log: a volume key held down is one every few hundred milliseconds.
constexpr unsigned changesSaid = 40;

/// ActivateAudioInterfaceAsync's answer: an agile object (winrt::implements makes it one), as Windows calls it on a thread of
/// its own's multithreaded apartment.
struct Activation : winrt::implements<Activation, IActivateAudioInterfaceCompletionHandler> {
    HANDLE done = CreateEventExW(nullptr, nullptr, CREATE_EVENT_MANUAL_RESET, EVENT_MODIFY_STATE | SYNCHRONIZE);
    ~Activation() {
        if (done) CloseHandle(done);
    }
    HRESULT __stdcall ActivateCompleted(IActivateAudioInterfaceAsyncOperation*) noexcept override {
        if (done) SetEvent(done);
        return S_OK;
    }
};

/// ActivateAudioInterfaceAsync for IAudioEndpointVolume, with MMDevAPI.dll delay-loaded (tools/build-appx.sh), as XAudio2 is
/// (player/AudioHost.cpp): a device without it gets an HRESULT instead of an app that fails to start. (No C++ objects in
/// this frame, for __try.)
HRESULT activateAsync(LPCWSTR id, IActivateAudioInterfaceCompletionHandler* handler, IActivateAudioInterfaceAsyncOperation** operation) {
    __try {
        return ActivateAudioInterfaceAsync(id, __uuidof(IAudioEndpointVolume), nullptr, handler, operation);
    } __except (GetExceptionCode() == 0xC06D007E || GetExceptionCode() == 0xC06D007F ? EXCEPTION_EXECUTE_HANDLER : EXCEPTION_CONTINUE_SEARCH) {
        return HRESULT_FROM_WIN32(ERROR_MOD_NOT_FOUND);
    }
}

/// IAudioEndpointVolume on the device `id`; null and why (`hr`) when Windows would not give it.
winrt::com_ptr<IAudioEndpointVolume> activate(const std::wstring& id, HRESULT& hr, unsigned& ms) {
    const auto began = std::chrono::steady_clock::now();
    const auto took = [&] { ms = unsigned(std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - began).count()); };
    auto handler = winrt::make_self<Activation>();
    winrt::com_ptr<IActivateAudioInterfaceAsyncOperation> operation;
    hr = activateAsync(id.c_str(), handler.get(), operation.put());
    if (FAILED(hr) || !operation) {
        took();
        return nullptr;
    }
    if (WaitForSingleObjectEx(handler->done, activationMilliseconds, FALSE) != WAIT_OBJECT_0) {
        took();
        hr = HRESULT_FROM_WIN32(ERROR_TIMEOUT);
        return nullptr;
    }
    took();
    HRESULT result = E_FAIL;
    winrt::com_ptr<IUnknown> activated;
    hr = operation->GetActivateResult(&result, activated.put());
    if (SUCCEEDED(hr)) hr = result;
    if (FAILED(hr) || !activated) return nullptr;
    auto volume = activated.try_as<IAudioEndpointVolume>();
    if (!volume) hr = E_NOINTERFACE;
    return volume;
}

/// What the endpoint's volume answers: its level, in decibels too, its range and steps, and its mute.
struct EndpointSeen {
    HRESULT levelHr = E_FAIL, dbHr = E_FAIL, rangeHr = E_FAIL, stepsHr = E_FAIL, muteHr = E_FAIL;
    float level = 0, db = 0, minDb = 0, maxDb = 0, stepDb = 0;
    UINT step = 0, steps = 0;
    BOOL muted = FALSE;
};

EndpointSeen look(IAudioEndpointVolume* v) {
    EndpointSeen s;
    s.levelHr = v->GetMasterVolumeLevelScalar(&s.level);
    s.dbHr = v->GetMasterVolumeLevel(&s.db);
    s.rangeHr = v->GetVolumeRange(&s.minDb, &s.maxDb, &s.stepDb);
    s.stepsHr = v->GetVolumeStepInfo(&s.step, &s.steps);
    s.muteHr = v->GetMute(&s.muted);
    return s;
}

std::string said(const EndpointSeen& s) {
    std::string line = SUCCEEDED(s.levelHr) ? format("level %.3f", double(s.level)) : format("no level (0x%08X)", unsigned(s.levelHr));
    if (SUCCEEDED(s.dbHr)) line += format(", %.1f dB", double(s.db));
    if (SUCCEEDED(s.rangeHr)) line += format(" of %.1f..%.1f dB by %.2f", double(s.minDb), double(s.maxDb), double(s.stepDb));
    line += SUCCEEDED(s.stepsHr) ? format(", step %u of %u", s.step, s.steps) : format(", no steps (0x%08X)", unsigned(s.stepsHr));
    line += SUCCEEDED(s.muteHr) ? (s.muted ? ", muted" : ", not muted") : format(", no mute (0x%08X)", unsigned(s.muteHr));
    return line;
}

/// The phone's volumes (WindowsVolume.h): ntdll's Windows Notification Facility calls, found by name (an app's headers have none).
struct WnfName {
    ULONG data[2];
};
using WnfCallback = LONG(NTAPI*)(WnfName name, ULONG changeStamp, const void* typeId, void* context, const void* buffer, ULONG length);
using WnfQuery = LONG(NTAPI*)(ULONG* changeStamp, WnfName name, WnfCallback callback, void* context, const void* typeId);
using WnfSubscribe = LONG(NTAPI*)(void** subscription, WnfName name, ULONG changeStamp, WnfCallback callback, void* context, const void* typeId,
                                   ULONG serializationGroup, ULONG flags);

struct Wnf {
    WnfQuery query = nullptr;
    WnfSubscribe subscribe = nullptr;
    bool found() const { return query && subscribe; }
};

const Wnf& wnf() {
    static const Wnf w = [] {
        Wnf f;
        if (HMODULE ntdll = GetModuleHandleW(L"ntdll.dll")) {
            f.query = reinterpret_cast<WnfQuery>(reinterpret_cast<void*>(GetProcAddress(ntdll, "RtlQueryWnfStateData")));
            f.subscribe = reinterpret_cast<WnfSubscribe>(reinterpret_cast<void*>(GetProcAddress(ntdll, "RtlSubscribeWnfStateChangeNotification")));
        }
        return f;
    }();
    return w;
}

const WnfName phoneState = {{phoneStateLow, phoneStateHigh}};

struct PhoneRead {
    LONG status = -1;
    ULONG size = 0;
    uint8_t bytes[phoneStateSize] = {};
};

LONG NTAPI phoneCopy(WnfName, ULONG, const void*, void* context, const void* buffer, ULONG length) {
    auto* read = static_cast<PhoneRead*>(context);
    read->size = length;
    if (buffer && length == phoneStateSize) memcpy(read->bytes, buffer, phoneStateSize);
    return 0;
}

PhoneRead readPhone() {
    PhoneRead r;
    if (!wnf().query) return r;
    ULONG stamp = 0;
    r.status = wnf().query(&stamp, phoneState, &phoneCopy, &r, nullptr);
    return r;
}

std::string hex(const uint8_t* p, size_t n) {
    std::string s;
    for (size_t i = 0; i < n; ++i) s += format(i && i % 4 == 0 ? " %02x" : "%02x", p[i]);
    return s;
}

struct EndpointNotify;

/// The process's one follower (start): what is followed, and what the core was last told.
struct Follower {
    std::mutex m;                       // the endpoint, its notifications' registration, the source (start, outputChanged, set)
    std::function<void(const Reading&)> tell;
    std::atomic<Source> source{Source::none}; // (read by the phone's notifications, on a thread of Windows')
    bool started = false;
    winrt::com_ptr<IAudioEndpointVolume> endpoint;
    winrt::com_ptr<EndpointNotify> notify;
    bool registered = false;
    std::wstring endpointId;
    std::atomic<bool> settable{false};
    std::atomic<unsigned> generation{0}; // which endpoint's notifications count: a late one of the last output's does not
    std::atomic<unsigned> heard{0}, phoneHeard{0}, sets{0};
    void* subscription = nullptr;       // the phone's volumes' (never let go of: the process's own to its end)
    std::mutex toldMutex;               // told, and the call of `tell`
    Reading told;
    bool toldOnce = false;
};

Follower& follower() {
    static Follower* f = new Follower(); // (never destroyed: Windows' threads may call in until the process ends)
    return *f;
}

/// Where Windows' volume stands, to the core: the same again is no news.
void tellCore(const Reading& now) {
    Follower& f = follower();
    std::lock_guard<std::mutex> lock(f.toldMutex);
    if (f.toldOnce && f.told == now) return;
    f.told = now;
    f.toldOnce = true;
    if (f.tell) f.tell(now);
}

struct EndpointNotify : winrt::implements<EndpointNotify, IAudioEndpointVolumeCallback> {
    unsigned generation = 0;
    bool follows = false; // a PC's: its level is told; a phone's: counted and said only (WindowsVolume.h)
    HRESULT __stdcall OnNotify(PAUDIO_VOLUME_NOTIFICATION_DATA d) noexcept override {
        if (!d) return S_OK;
        Follower& f = follower();
        const unsigned n = ++f.heard;
        const bool own = IsEqualGUID(d->guidEventContext, ownContext) != FALSE;
        if (n <= changesSaid)
            shellLog::write(format("volume: the endpoint's volume moved (%s): level %.3f%s%s", changeWhose(own), double(d->fMasterVolume),
                                   d->bMuted ? ", muted" : "", follows ? "" : ", not followed (a phone's endpoint volume is the call's)"));
        if (!follows || generation != f.generation.load()) return S_OK;
        Reading r;
        r.followed = true;
        r.level = d->fMasterVolume;
        r.muted = d->bMuted != FALSE;
        r.settable = f.settable.load();
        tellCore(r);
        return S_OK;
    }
};

LONG NTAPI phoneChanged(WnfName, ULONG, const void*, void*, const void* buffer, ULONG length) {
    Follower& f = follower();
    const PhoneVolumes v = decodePhone(buffer, length);
    const unsigned n = ++f.phoneHeard;
    if (n <= changesSaid)
        shellLog::write(v.valid ? format("volume: the phone's volumes moved: ringer and notifications %.3f, call %.3f, Media + apps %.3f (word %u)", double(v.ringer),
                                         double(v.call), double(v.media), unsigned(v.context))
                                : format("volume: the phone's volumes' state came as %lu bytes that are not volumes", length));
    if (!v.valid || f.source != Source::phone) return 0;
    Reading r;
    r.followed = true;
    r.level = v.media;
    tellCore(r);
    return 0;
}

/// Under f.m: the endpoint's volume let go of (its notifications first).
void dropEndpoint(Follower& f) {
    ++f.generation;
    if (f.endpoint && f.notify && f.registered) f.endpoint->UnregisterControlChangeNotify(f.notify.get());
    f.registered = false;
    f.notify = nullptr;
    f.endpoint = nullptr;
    f.endpointId.clear();
}

std::wstring defaultOutput(HRESULT& hr) {
    hr = S_OK;
    try {
        return std::wstring(winrt::Windows::Media::Devices::MediaDevice::GetDefaultAudioRenderId(winrt::Windows::Media::Devices::AudioDeviceRole::Default));
    } catch (winrt::hresult_error const& e) {
        hr = e.code().value;
        return std::wstring();
    }
}

/*
 * Under f.m: the endpoint's volume of the default output activated, asked and said in the log; on a PC followed (its
 * notifications registered, whether an app may set it found by setting it to the level it has), on a phone only asked.
 * Whether it reads.
 */
bool takeEndpoint(Follower& f, bool mobile, const char* why) {
    dropEndpoint(f);
    HRESULT idHr = S_OK;
    const std::wstring id = defaultOutput(idHr);
    if (id.empty()) {
        shellLog::write(format("volume: %s: Windows names no default output (0x%08X): no endpoint volume", why, unsigned(idHr)));
        return false;
    }
    HRESULT hr = E_FAIL;
    unsigned ms = 0;
    auto volume = activate(id, hr, ms);
    if (!volume) {
        shellLog::write(format("volume: %s: IAudioEndpointVolume through ActivateAudioInterfaceAsync on the default output %s: refused (0x%08X) after %u ms",
                               why, narrow(id).c_str(), unsigned(hr), ms));
        return false;
    }
    const EndpointSeen seen = look(volume.get());
    // (Set to the level it has: nothing is heard to change, and Windows says whether an app may set it. A phone's is said
    // to refuse; asked all the same, so that its log says it.)
    HRESULT setHr = E_FAIL;
    if (SUCCEEDED(seen.levelHr)) setHr = volume->SetMasterVolumeLevelScalar(seen.level, &ownContext);
    auto notify = winrt::make_self<EndpointNotify>();
    notify->generation = f.generation.load();
    notify->follows = !mobile;
    const HRESULT registerHr = volume->RegisterControlChangeNotify(notify.get());
    shellLog::write(format("volume: %s: IAudioEndpointVolume through ActivateAudioInterfaceAsync on the default output %s: given in %u ms; ", why,
                           narrow(id).c_str(), ms) +
                    said(seen) + format("; set to that level: 0x%08X; change notifications: 0x%08X", unsigned(setHr), unsigned(registerHr)));
    f.endpoint = volume;
    f.notify = notify;
    f.registered = SUCCEEDED(registerHr);
    f.endpointId = id;
    if (!mobile) f.settable.store(SUCCEEDED(setHr));
    return SUCCEEDED(seen.levelHr);
}

/// Under f.m: the endpoint's volume as it is now, to the core (a PC's, where notifications are not had, or after a set).
void tellEndpoint(Follower& f) {
    if (f.source != Source::endpoint || !f.endpoint) return;
    float level = 0;
    BOOL muted = FALSE;
    if (FAILED(f.endpoint->GetMasterVolumeLevelScalar(&level))) return;
    f.endpoint->GetMute(&muted);
    Reading r;
    r.followed = true;
    r.level = level;
    r.muted = muted != FALSE;
    r.settable = f.settable.load();
    tellCore(r);
}

/// IMMDeviceEnumerator, the desktop's way to the outputs, as an app container is given it or not (CoCreateInstanceFromApp): for the log.
std::string enumeratorSaid() {
    static const CLSID enumerator = {0xBCDE0395, 0xE52F, 0x467C, {0x8E, 0x3D, 0xC4, 0x57, 0x92, 0x91, 0x69, 0x2E}};
    static const IID enumeratorIid = {0xA95664D2, 0x9614, 0x4F35, {0xA7, 0x46, 0xDE, 0x8D, 0xB6, 0x36, 0x17, 0xE6}};
    MULTI_QI qi = {&enumeratorIid, nullptr, S_OK};
    HRESULT hr = CoCreateInstanceFromApp(enumerator, nullptr, CLSCTX_INPROC_SERVER, nullptr, 1, &qi);
    if (SUCCEEDED(hr)) hr = qi.hr;
    if (qi.pItf) qi.pItf->Release();
    return format("volume: IMMDeviceEnumerator through CoCreateInstanceFromApp: 0x%08X%s", unsigned(hr), SUCCEEDED(hr) ? " (given; not used)" : "");
}

} // namespace

void start(std::function<void(const Reading&)> tell) {
    Follower& f = follower();
    std::lock_guard<std::mutex> lock(f.m);
    if (f.started) return;
    f.started = true;
    {
        std::lock_guard<std::mutex> told(f.toldMutex);
        f.tell = std::move(tell);
    }
    const bool mobile = platform::isMobile();
    shellLog::write(std::string("volume: Windows' volume, which Android's media volume is, on ") + (mobile ? "Windows 10 Mobile" : "this Windows") +
                    " (player/WindowsVolume.h):");
    const bool endpointReads = takeEndpoint(f, mobile, "at the start");
    shellLog::write(enumeratorSaid());
    bool phoneReads = false;
    if (mobile) {
        const Wnf& w = wnf();
        if (!w.found()) {
            shellLog::write("volume: the phone's volumes: ntdll.dll has no RtlQueryWnfStateData or RtlSubscribeWnfStateChangeNotification");
        } else {
            const PhoneRead r = readPhone();
            const PhoneVolumes v = r.status == 0 ? decodePhone(r.bytes, r.size) : PhoneVolumes();
            phoneReads = v.valid;
            std::string line = format("volume: the phone's volumes (WNF state %08X %08X): read 0x%08X, %lu bytes", unsigned(phoneStateHigh),
                                      unsigned(phoneStateLow), unsigned(r.status), r.size);
            if (r.size == phoneStateSize) line += " (" + hex(r.bytes, phoneStateSize) + ")";
            if (v.valid)
                line += format(": ringer and notifications %.3f, call %.3f, Media + apps %.3f (word %u)", double(v.ringer), double(v.call), double(v.media),
                               unsigned(v.context));
            shellLog::write(line);
            if (phoneReads) {
                // (Its notifications are Windows' word of each move; the current state comes with the first, too.)
                f.source = Source::phone;
                const LONG st = w.subscribe(&f.subscription, phoneState, 0, &phoneChanged, nullptr, nullptr, 0, 0);
                shellLog::write(format("volume: the phone's volumes watched: 0x%08X%s", unsigned(st), st == 0 ? "" : " (read again as the app's sound host comes round)"));
                if (st != 0) f.subscription = nullptr;
                Reading now;
                now.followed = true;
                now.level = v.media;
                tellCore(now);
            }
        }
    }
    f.source = choose(mobile, endpointReads, phoneReads);
    if (f.source == Source::endpoint) tellEndpoint(f);
    if (f.source == Source::none) tellCore(Reading());
    const Reading now = [&] {
        std::lock_guard<std::mutex> told(f.toldMutex);
        return f.told;
    }();
    shellLog::write(f.source == Source::none
                        ? std::string("volume: Android's media volume follows none of Windows' volumes here: it is each app's own")
                        : format("volume: Android's media volume follows %s: %.3f (%d of 15)%s, ", sourceName(f.source.load()), double(now.level), step(now.level),
                                 now.muted ? ", muted" : "") +
                              (now.settable ? "set where an app sets it" : "which Windows doesn't let an app set"));
}

void outputChanged() {
    Follower& f = follower();
    std::lock_guard<std::mutex> lock(f.m);
    if (!f.started || platform::isMobile()) return;
    HRESULT hr = S_OK;
    const std::wstring id = defaultOutput(hr);
    if (!id.empty() && id == f.endpointId) return;
    const bool reads = takeEndpoint(f, false, "the default output changed");
    f.source = choose(false, reads, false);
    if (f.source == Source::endpoint) tellEndpoint(f);
    else tellCore(Reading());
}

void poll() {
    Follower& f = follower();
    std::unique_lock<std::mutex> lock(f.m, std::try_to_lock);
    if (!lock.owns_lock() || !f.started) return;
    if (f.source == Source::endpoint && !f.registered) tellEndpoint(f);
    if (f.source == Source::phone && !f.subscription) {
        const PhoneRead r = readPhone();
        const PhoneVolumes v = r.status == 0 ? decodePhone(r.bytes, r.size) : PhoneVolumes();
        if (!v.valid) return;
        Reading now;
        now.followed = true;
        now.level = v.media;
        tellCore(now);
    }
}

bool set(float level, int mute) {
    Follower& f = follower();
    std::lock_guard<std::mutex> lock(f.m);
    if (f.source != Source::endpoint || !f.endpoint || !f.settable.load()) return false;
    level = level < 0 ? 0 : level > 1 ? 1 : level;
    HRESULT hr = f.endpoint->SetMasterVolumeLevelScalar(level, &ownContext);
    HRESULT muteHr = S_OK;
    if (SUCCEEDED(hr) && mute >= 0) muteHr = f.endpoint->SetMute(mute ? TRUE : FALSE, &ownContext);
    if (++f.sets <= changesSaid || FAILED(hr) || FAILED(muteHr))
        shellLog::write(format("volume: an app set Windows' volume to %.3f%s: 0x%08X", double(level), mute < 0 ? "" : mute ? ", muted" : ", unmuted", unsigned(hr)) +
                        (mute >= 0 ? format(", mute 0x%08X", unsigned(muteHr)) : std::string()));
    // (Windows' word of it comes too; told here as well, in case it does not.)
    tellEndpoint(f);
    return SUCCEEDED(hr) && SUCCEEDED(muteHr);
}

std::vector<std::string> probeEndpoint() {
    std::vector<std::string> lines;
    HRESULT idHr = S_OK;
    const std::wstring id = defaultOutput(idHr);
    if (id.empty()) {
        lines.push_back(format("no default output (0x%08X)", unsigned(idHr)));
        return lines;
    }
    HRESULT hr = E_FAIL;
    unsigned ms = 0;
    auto volume = activate(id, hr, ms);
    lines.push_back(format("activation 0x%08X in %u ms", unsigned(hr), ms));
    if (volume) lines.push_back(said(look(volume.get())));
    lines.push_back(enumeratorSaid());
    return lines;
}

} // namespace megler::app::windowsVolume
