#include "pch.h"

#include "player/WifiHost.h"

#include "shell/Platform.h"
#include "shell/ShellLog.h"
#include "shell/Strings.h"

#include <winrt/Windows.Devices.Radios.h>
#include <winrt/Windows.Devices.WiFi.h>
#include <winrt/Windows.Networking.Connectivity.h>
#include <winrt/Windows.Security.Credentials.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <condition_variable>
#include <cstring>
#include <deque>
#include <functional>
#include <memory>
#include <mutex>
#include <thread>
#include <vector>

// Left out of the app partition by the SDK's headers, in every Windows's kernelbase all the same (shell/AppPackage.cpp).
extern "C" __declspec(dllimport) HMODULE WINAPI GetModuleHandleW(LPCWSTR moduleName);

namespace megler::app {
namespace {

using winrt::Windows::Devices::Radios::Radio;
using winrt::Windows::Devices::Radios::RadioKind;
using winrt::Windows::Devices::Radios::RadioState;
using winrt::Windows::Devices::WiFi::WiFiAccessStatus;
using winrt::Windows::Devices::WiFi::WiFiAdapter;
using winrt::Windows::Devices::WiFi::WiFiAvailableNetwork;
using winrt::Windows::Devices::WiFi::WiFiConnectionStatus;
using winrt::Windows::Devices::WiFi::WiFiReconnectionKind;
using winrt::Windows::Devices::WiFi::WiFiNetworkKind;
using winrt::Windows::Devices::WiFi::WiFiNetworkReport;
using winrt::Windows::Foundation::AsyncStatus;
using winrt::Windows::Networking::Connectivity::ConnectionProfile;
using winrt::Windows::Security::Credentials::PasswordCredential;

/// How long a scan of Windows' is waited for, and how long what is known of the state and the connection is kept.
constexpr std::chrono::seconds scanLimit{10}, stateKept{10}, connectionKept{10};
/// How long what is known of the connection and of the networks Windows knows is given at once, asked for again behind it
/// (Kept::age): longer ago than that, it is waited for.
constexpr std::chrono::seconds connectionStands{60}, knownKept{30}, knownStands{3600};
/// How long a call of the core's waits for this host's thread at most: a scan's limit and a little.
constexpr std::chrono::seconds callLimit{15};
/// How long joining a network is waited for (Windows' own gives up after about 20 seconds), and turning the radio.
constexpr std::chrono::seconds joinLimit{30}, powerLimit{30};

/// A thread of the multithreaded apartment that runs what is posted to it, in order.
class Worker {
public:
    Worker() : thread_([this] { loop(); }) {}
    Worker(const Worker&) = delete;
    Worker& operator=(const Worker&) = delete;

    /// `f` run on this thread, no one waiting for it.
    void post(std::function<void()> f) {
        {
            std::lock_guard<std::mutex> lock(mutex_);
            queue_.push_back(guarded(std::move(f)));
        }
        wake_.notify_one();
    }

    /// `f` run on this thread, the caller waiting for it up to `limit`: false when it had not ended by then (it still runs,
    /// and what it fills must be the caller's to share: a shared_ptr's).
    bool run(std::function<void()> f, std::chrono::seconds limit) {
        struct Done {
            std::mutex mutex;
            std::condition_variable cv;
            bool done = false;
        };
        auto done = std::make_shared<Done>();
        {
            std::lock_guard<std::mutex> lock(mutex_);
            queue_.push_back([f = guarded(std::move(f)), done] {
                f();
                std::lock_guard<std::mutex> l(done->mutex);
                done->done = true;
                done->cv.notify_all();
            });
        }
        wake_.notify_one();
        std::unique_lock<std::mutex> lock(done->mutex);
        return done->cv.wait_for(lock, limit, [&done] { return done->done; });
    }

private:
    static std::function<void()> guarded(std::function<void()> f) {
        return [f = std::move(f)] {
            try {
                f();
            } catch (const winrt::hresult_error& e) {
                shellLog::write(format("wifi: an error of Windows' (0x%08X): %s", unsigned(e.code()), narrow(e.message()).c_str()));
            } catch (...) {
                shellLog::write("wifi: an unexpected exception");
            }
        };
    }

    void loop() {
        winrt::init_apartment(winrt::apartment_type::multi_threaded);
        for (;;) {
            std::function<void()> work;
            {
                std::unique_lock<std::mutex> lock(mutex_);
                wake_.wait(lock, [this] { return !queue_.empty(); });
                work = std::move(queue_.front());
                queue_.pop_front();
            }
            work();
        }
    }

    std::mutex mutex_;
    std::condition_variable wake_;
    std::deque<std::function<void()>> queue_;
    std::thread thread_;
};

/// The questions Windows answers at once: the state, the connection, the networks it knows.
Worker& worker() {
    // Never destroyed: an app's thread may be in a call when the process ends.
    static Worker* const w = new Worker();
    return *w;
}

/// What takes seconds: a scan, joining a network, turning the radio. They had one thread with the questions, which then waited
/// for them: WifiManager.getConnectionInfo, which Android answers at once, stood behind a scan of 4.3 seconds that Google Play
/// services had asked for, and WhatsApp's main thread with it (the HP Elite x3, 996).
Worker& slowWorker() {
    static Worker* const w = new Worker();
    return *w;
}

// What is known, under gMutex: the state as last looked at, the adapter, the last report's networks, the connection.
std::mutex gMutex;
int gState = MEGLER_WIFI_UNKNOWN;
bool gAsked = false;
std::chrono::steady_clock::time_point gStateAt{};
WiFiAdapter gAdapter{nullptr};
std::vector<megler_wifi_network> gLastReport;
/// The last report's networks as Windows gave them, which joining one takes (WiFiAdapter.ConnectAsync).
std::vector<WiFiAvailableNetwork> gLastAvailable;
bool gHaveConnection = false, gConnected = false;
megler_wifi_network gConnection = {};
std::chrono::steady_clock::time_point gConnectionAt{};
/// How often the connection may have become another (connectionChanged): what was asked before such a change is not taken for what is after it.
unsigned gConnectionChanges = 0;
/// The connection a scan was made for, whose access point no report had (connectionNow): one for each.
unsigned gScannedFor = ~0u;
/// The networks Windows knows, as knownThunk gives them, and when they were asked for; one is asking for them, or for the connection, now.
bool gHaveKnown = false;
std::string gKnown;
int gKnownCount = 0;
std::chrono::steady_clock::time_point gKnownAt{};
std::atomic<bool> gKnownAsked{false}, gConnectionAsked{false};
int gSaidState = -1;
int gScanErrors = 0;

/// (gMutex held.) What is known of the connection counts no more.
void connectionChanged() {
    gHaveConnection = false;
    gConnectionChanges++;
}

const char* accessName(WiFiAccessStatus s) {
    switch (s) {
    case WiFiAccessStatus::Allowed: return "allowed";
    case WiFiAccessStatus::DeniedByUser: return "denied by the user";
    case WiFiAccessStatus::DeniedBySystem: return "denied by the system (the package's wiFiControl, or a policy)";
    default: return "not specified";
    }
}

const char* stateName(int s) {
    switch (s) {
    case MEGLER_WIFI_ON: return "on: it can be scanned";
    case MEGLER_WIFI_OFF: return "off: the phone's Wi-Fi is switched off";
    case MEGLER_WIFI_DENIED: return "denied: Windows does not let Megler have it";
    case MEGLER_WIFI_NONE: return "none: no Wi-Fi adapter";
    default: return "not known yet";
    }
}

/// Windows' Wi-Fi radio switched off, where Windows tells (false where it does not: the radio is taken to be on).
bool radioOff() {
    try {
        for (const Radio& r : Radio::GetRadiosAsync().get())
            if (r.Kind() == RadioKind::WiFi) return r.State() == RadioState::Off;
    } catch (const winrt::hresult_error&) {
    }
    return false;
}

/// On the worker: the access (asked with `ask`), the adapter and the radio, kept under gMutex; the state returned.
int lookNow(bool ask) {
    int state = MEGLER_WIFI_UNKNOWN;
    bool asked;
    {
        std::lock_guard<std::mutex> lock(gMutex);
        asked = gAsked;
    }
    std::string said;
    if (ask || asked) {
        const WiFiAccessStatus access = WiFiAdapter::RequestAccessAsync().get();
        said = format("Windows' access: %s", accessName(access));
        if (access != WiFiAccessStatus::Allowed) {
            state = access == WiFiAccessStatus::Unspecified ? MEGLER_WIFI_UNKNOWN : MEGLER_WIFI_DENIED;
        } else {
            WiFiAdapter adapter{nullptr};
            const auto adapters = WiFiAdapter::FindAllAdaptersAsync().get();
            if (adapters.Size() > 0) adapter = adapters.GetAt(0);
            said += format(", %u Wi-Fi adapter%s", unsigned(adapters.Size()), adapters.Size() == 1 ? "" : "s");
            state = !adapter ? MEGLER_WIFI_NONE : radioOff() ? MEGLER_WIFI_OFF : MEGLER_WIFI_ON;
            std::lock_guard<std::mutex> lock(gMutex);
            gAdapter = adapter;
        }
    }
    bool say;
    {
        std::lock_guard<std::mutex> lock(gMutex);
        if (ask || asked) {
            gAsked = true;
            gState = state;
            gStateAt = std::chrono::steady_clock::now();
        } else {
            state = gState;
        }
        say = gState != gSaidState && (ask || asked);
        if (say) gSaidState = gState;
    }
    if (say) shellLog::write("wifi: " + said + "; the Wi-Fi is " + stateName(state));
    return state;
}

/// The state, looked at again where it is old (or not ON and ten seconds old), on the worker.
int state(bool ask) {
    {
        std::lock_guard<std::mutex> lock(gMutex);
        const bool fresh = std::chrono::steady_clock::now() - gStateAt < stateKept;
        if (gAsked && (gState == MEGLER_WIFI_ON || fresh) && !(ask && gState == MEGLER_WIFI_UNKNOWN)) return gState;
        if (!gAsked && !ask) return MEGLER_WIFI_UNKNOWN;
    }
    auto out = std::make_shared<int>(MEGLER_WIFI_UNKNOWN);
    if (!worker().run([out, ask] { *out = lookNow(ask); }, callLimit)) {
        shellLog::write("wifi: Windows did not say within 15 seconds whether the Wi-Fi can be scanned");
        return MEGLER_WIFI_UNKNOWN;
    }
    return *out;
}

/// "aa:bb:cc:dd:ee:ff" as a number; 0 for text that is not one.
unsigned long long bssidOf(const winrt::hstring& text) {
    const std::string s = narrow(std::wstring_view(text));
    unsigned long long v = 0;
    int digits = 0;
    for (char c : s) {
        int d = c >= '0' && c <= '9' ? c - '0' : c >= 'a' && c <= 'f' ? c - 'a' + 10 : c >= 'A' && c <= 'F' ? c - 'A' + 10 : -1;
        if (d >= 0) {
            v = v << 4 | unsigned(d);
            digits++;
        } else if (c != ':' && c != '-') {
            return 0;
        }
    }
    return digits == 12 ? v : 0;
}

/// Windows' security as megler.h's MEGLER_WIFI_SECURITY (NetworkAuthenticationType's and NetworkEncryptionType's numbers).
int securityOf(int auth, int cipher) {
    int a;
    switch (auth) {
    case 2: a = MEGLER_WIFI_AUTH_OPEN; break;          // Open80211
    case 3: a = MEGLER_WIFI_AUTH_SHARED_KEY; break;    // SharedKey80211
    case 4: a = MEGLER_WIFI_AUTH_WPA; break;           // Wpa
    case 5: a = MEGLER_WIFI_AUTH_WPA_PSK; break;       // WpaPsk
    case 7: a = MEGLER_WIFI_AUTH_RSNA; break;          // Rsna
    case 8: a = MEGLER_WIFI_AUTH_RSNA_PSK; break;      // RsnaPsk
    case 10: case 13: a = MEGLER_WIFI_AUTH_WPA3; break; // Wpa3 (Enterprise 192 bits), Wpa3Enterprise
    case 11: a = MEGLER_WIFI_AUTH_WPA3_SAE; break;     // Wpa3Sae
    case 12: a = MEGLER_WIFI_AUTH_OWE; break;          // Owe
    case 0: case 1: a = MEGLER_WIFI_AUTH_UNKNOWN; break;
    default: a = MEGLER_WIFI_AUTH_OTHER; break;        // WpaNone, Ihv
    }
    int c;
    switch (cipher) {
    case 0: c = MEGLER_WIFI_CIPHER_NONE; break;
    case 2: case 3: case 4: c = MEGLER_WIFI_CIPHER_WEP; break;   // Wep, Wep40, Wep104
    case 5: c = MEGLER_WIFI_CIPHER_TKIP; break;
    case 6: case 7: case 8: c = MEGLER_WIFI_CIPHER_CCMP; break;  // Ccmp, WpaUseGroup, RsnUseGroup
    case 10: case 11: c = MEGLER_WIFI_CIPHER_GCMP; break;        // Gcmp, Gcmp256
    default: c = MEGLER_WIFI_CIPHER_UNKNOWN; break;
    }
    return MEGLER_WIFI_SECURITY(a, c);
}

megler_wifi_network networkOf(const WiFiAvailableNetwork& n) {
    megler_wifi_network out = {};
    out.bssid = bssidOf(n.Bssid());
    const std::string ssid = narrow(std::wstring_view(n.Ssid()));
    out.ssid_size = int(std::min<size_t>(ssid.size(), sizeof(out.ssid)));
    memcpy(out.ssid, ssid.data(), size_t(out.ssid_size));
    const double rssi = n.NetworkRssiInDecibelMilliwatts();
    out.rssi_dbm = std::isfinite(rssi) ? int(std::lround(rssi)) : -127;
    out.frequency_mhz = int(n.ChannelCenterFrequencyInKilohertz() / 1000);
    try {
        const auto security = n.SecuritySettings();
        out.security = securityOf(int(security.NetworkAuthenticationType()), int(security.NetworkEncryptionType()));
    } catch (const winrt::hresult_error&) {
        out.security = MEGLER_WIFI_SECURITY(MEGLER_WIFI_AUTH_UNKNOWN, MEGLER_WIFI_CIPHER_UNKNOWN);
    }
    out.phy = int(n.PhyKind());
    out.adhoc = n.NetworkKind() == WiFiNetworkKind::Adhoc ? 1 : 0;
    return out;
}

/// On the worker: Windows' report of its last scan, whoever asked for that one (this app, another, or Windows by itself), kept as gLastReport and given in
/// `out`; its time (ns since 1970) in `when`.
void reportNow(const WiFiAdapter& adapter, std::vector<megler_wifi_network>& out, long long& when) {
    const WiFiNetworkReport report = adapter.NetworkReport();
    when = (report.Timestamp().time_since_epoch().count() - 116444736000000000LL) * 100;
    out.clear();
    std::vector<WiFiAvailableNetwork> available;
    for (const WiFiAvailableNetwork& n : report.AvailableNetworks()) {
        out.push_back(networkOf(n));
        available.push_back(n);
    }
    std::lock_guard<std::mutex> lock(gMutex);
    gLastReport = out;
    gLastAvailable = std::move(available);
}

/// On the worker: a scan and its report, into `out`; the time of the report (ns since 1970) into `when`. -1 when it failed.
int scanNow(std::vector<megler_wifi_network>& out, long long& when) {
    WiFiAdapter adapter{nullptr};
    {
        std::lock_guard<std::mutex> lock(gMutex);
        adapter = gAdapter;
    }
    if (!adapter) return -1;
    const auto t0 = std::chrono::steady_clock::now();
    auto scan = adapter.ScanAsync();
    const AsyncStatus status = scan.wait_for(scanLimit);
    if (status != AsyncStatus::Completed) {
        bool say;
        {
            std::lock_guard<std::mutex> lock(gMutex);
            say = gScanErrors++ < 5;
            // (Looked at again: the radio may have been switched off, or the access withdrawn.)
            gStateAt = {};
            if (gState == MEGLER_WIFI_ON) gState = MEGLER_WIFI_UNKNOWN;
        }
        HRESULT hr = S_OK;
        if (status == AsyncStatus::Started) {
            scan.Cancel();
        } else {
            try {
                hr = scan.ErrorCode();
            } catch (...) {
            }
        }
        if (say)
            shellLog::write(status == AsyncStatus::Started ? "wifi: Windows' scan did not end within 10 seconds"
                                                           : format("wifi: Windows' scan failed (0x%08X)", unsigned(hr)));
        return -1;
    }
    reportNow(adapter, out, when);
    {
        std::lock_guard<std::mutex> lock(gMutex);
        // (The connection's channel and security are its access point's in this report: asked again with it, the one there is standing till then.)
        gConnectionAt = std::min(gConnectionAt, std::chrono::steady_clock::now() - connectionKept);
    }
    static std::atomic<int> said{0};
    if (said++ < 1)
        shellLog::write(format("wifi: Windows' first scan: %u networks in %lld ms", unsigned(out.size()),
                               (long long)std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - t0).count()));
    return int(out.size());
}

/*
 * The association, as Windows' WLAN service has it (wlanapi.dll's WlanQueryInterface, wlan_intf_opcode_current_connection
 * and _channel_number): the access point the adapter is associated with -- its BSSID, physical layer, signal quality, the
 * link's receive and transmit rates -- and its channel. Windows' Wi-Fi of WinRT says the connected SSID alone, and a scan's
 * report does not say which of its access points is the connected one: one SSID on both bands (a dual-band router, a mesh)
 * read as its strongest access point, mostly the 2.4 GHz radio, so the connection's frequency, BSSID and standard were
 * another access point's (XStreaming said "Wi-Fi (2.4 GHz)" on a Wi-Fi 6 router, issue #89).
 *
 * The WLAN API is the desktop's in the SDK's headers: its types as wlanapi.h and windot11.h have them, and its functions
 * found by name, where Windows has them and lets the app use them -- where it does not (every phone's refuses an app's
 * package the handle, error 5), the access point is looked for by the adapter's locality (bssidByLocality), else made of the
 * scan as before, and the log says why once.
 */
struct WlanAssociation {
    bool known = false;
    unsigned long long bssid = 0;
    int phy = 0, quality = -1, rxKbps = 0, txKbps = 0, channel = 0;
};

struct WlanInterfaceInfo {         // WLAN_INTERFACE_INFO
    GUID interfaceGuid;
    WCHAR description[256];
    int state;
};
struct WlanInterfaceList {         // WLAN_INTERFACE_INFO_LIST
    DWORD count;
    DWORD index;
    WlanInterfaceInfo items[1];
};
struct WlanConnectionAttributes {  // WLAN_CONNECTION_ATTRIBUTES
    int state;                     // WLAN_INTERFACE_STATE: 1 connected
    int mode;
    WCHAR profileName[256];
    ULONG ssidLength;              // WLAN_ASSOCIATION_ATTRIBUTES: DOT11_SSID
    UCHAR ssid[32];
    int bssType;
    UCHAR bssid[6];                // DOT11_MAC_ADDRESS
    int phyType;                   // DOT11_PHY_TYPE: the numbers of WiFiPhyKind and MEGLER_WIFI_PHY_*
    ULONG phyIndex;
    ULONG signalQuality;           // 0..100: -100 to -50 dBm
    ULONG rxRateKbps, txRateKbps;
    BOOL securityEnabled, oneXEnabled;  // WLAN_SECURITY_ATTRIBUTES
    int authAlgorithm, cipherAlgorithm;
};
static_assert(sizeof(WlanConnectionAttributes) == 604, "WLAN_CONNECTION_ATTRIBUTES as wlanapi.h lays it out");
static_assert(sizeof(WlanInterfaceInfo) == 532, "WLAN_INTERFACE_INFO as wlanapi.h lays it out");

/*
 * The connection without its access point, which Windows 11 from 24H2 on says to any app (wlan_intf_opcode_realtime_connection_quality), while the
 * current connection, with its BSSID, is for one its user lets have the location: the physical layer, the signal, and each link's channel.
 */
struct WlanQualityLink {           // WLAN_REALTIME_CONNECTION_QUALITY_LINK_INFO
    UCHAR id;
    ULONG frequency;               // the channel's centre: its name says MHz, its description kHz
    ULONG bandwidth;
    LONG rssi;
    ULONG rateCount;               // WLAN_RATE_SET
    USHORT rates[126];
};
struct WlanQuality {               // WLAN_REALTIME_CONNECTION_QUALITY
    int phyType;
    ULONG linkQuality;             // 0..100: -100 to -50 dBm
    ULONG rxRate, txRate;
    BOOL multiLink;
    ULONG linkCount;
    WlanQualityLink links[1];
};
static_assert(sizeof(WlanQualityLink) == 272 && sizeof(WlanQuality) == 296, "WLAN_REALTIME_CONNECTION_QUALITY as wlanapi.h lays it out");

struct WlanApi {
    using Open = DWORD(WINAPI*)(DWORD, PVOID, PDWORD, PHANDLE);
    using Close = DWORD(WINAPI*)(HANDLE, PVOID);
    using Enum = DWORD(WINAPI*)(HANDLE, PVOID, WlanInterfaceList**);
    using Query = DWORD(WINAPI*)(HANDLE, const GUID*, int, PVOID, PDWORD, PVOID*, PVOID);
    using Free = VOID(WINAPI*)(PVOID);
    Open open = nullptr;
    Close close = nullptr;
    Enum enumerate = nullptr;
    Query query = nullptr;
    Free free = nullptr;
    HANDLE client = nullptr;
    std::string missing;           // why there is none, once found out
};

/// The WLAN API, loaded and opened once (on the worker): its client handle null, and why in `missing`, where there is none.
WlanApi& wlanApi() {
    static WlanApi* api = [] {
        auto* a = new WlanApi();
        using LoadEx = HMODULE(WINAPI*)(LPCWSTR, HANDLE, DWORD);
        HMODULE kernel = GetModuleHandleW(L"kernelbase.dll");
        if (!kernel) kernel = GetModuleHandleW(L"kernel32.dll");
        const auto loadEx = kernel ? reinterpret_cast<LoadEx>(reinterpret_cast<void*>(GetProcAddress(kernel, "LoadLibraryExW"))) : nullptr;
        const HMODULE wlan = loadEx ? loadEx(L"wlanapi.dll", nullptr, 0x00000800 /* LOAD_LIBRARY_SEARCH_SYSTEM32 */) : nullptr;
        if (!wlan) {
            a->missing = format("Windows has no wlanapi.dll for the app (error %lu)", (unsigned long)GetLastError());
            return a;
        }
        a->open = reinterpret_cast<WlanApi::Open>(reinterpret_cast<void*>(GetProcAddress(wlan, "WlanOpenHandle")));
        a->close = reinterpret_cast<WlanApi::Close>(reinterpret_cast<void*>(GetProcAddress(wlan, "WlanCloseHandle")));
        a->enumerate = reinterpret_cast<WlanApi::Enum>(reinterpret_cast<void*>(GetProcAddress(wlan, "WlanEnumInterfaces")));
        a->query = reinterpret_cast<WlanApi::Query>(reinterpret_cast<void*>(GetProcAddress(wlan, "WlanQueryInterface")));
        a->free = reinterpret_cast<WlanApi::Free>(reinterpret_cast<void*>(GetProcAddress(wlan, "WlanFreeMemory")));
        if (!a->open || !a->close || !a->enumerate || !a->query || !a->free) {
            a->missing = "wlanapi.dll lacks WlanQueryInterface and the like";
            return a;
        }
        DWORD version = 0;
        const DWORD e = a->open(2, nullptr, &version, &a->client);
        if (e != ERROR_SUCCESS) {
            a->client = nullptr;
            a->missing = format("Windows' WLAN service refused the app a handle (error %lu)", (unsigned long)e);
        }
        return a;
    }();
    return *api;
}

/// Of the WLAN service's interfaces, the one whose id is `adapterId`, else the first connected; null: neither.
const GUID* interfaceOf(const WlanInterfaceList& list, const winrt::guid& adapterId) {
    const GUID* chosen = nullptr;
    for (DWORD i = 0; i < list.count; i++) {
        const WlanInterfaceInfo& n = list.items[i];
        if (!memcmp(&n.interfaceGuid, &adapterId, sizeof(GUID))) return &n.interfaceGuid;
        if (n.state == 1 /* wlan_interface_state_connected */ && !chosen) chosen = &n.interfaceGuid;
    }
    return chosen;
}

/// On the worker: the association of the adapter whose id is `adapterId` (or the only connected one), where Windows says it.
WlanAssociation associationNow(const winrt::guid& adapterId) {
    WlanAssociation out;
    WlanApi* const api = &wlanApi();
    static std::atomic<int> said{0};
    if (!api->client) {
        if (said++ < 1)
            shellLog::write("wifi: the connection's access point is not told by the WLAN service here (" + api->missing + "): looked for by the adapter's "
                            "locality, else the access point of its SSID that the last scan heard with the connection's signal bars stands for it");
        return out;
    }
    WlanInterfaceList* list = nullptr;
    if (api->enumerate(api->client, nullptr, &list) != ERROR_SUCCESS || !list) return out;
    if (const GUID* const chosen = interfaceOf(*list, adapterId)) {
        DWORD size = 0;
        WlanConnectionAttributes* c = nullptr;
        if (api->query(api->client, chosen, 7 /* wlan_intf_opcode_current_connection */, nullptr, &size, reinterpret_cast<PVOID*>(&c), nullptr) == ERROR_SUCCESS && c) {
            if (c->state == 1 && size >= sizeof(WlanConnectionAttributes)) {
                out.known = true;
                for (int k = 0; k < 6; k++) out.bssid = out.bssid << 8 | c->bssid[k];
                out.phy = c->phyType;
                out.quality = int(c->signalQuality);
                out.rxKbps = int(std::min<ULONG>(c->rxRateKbps, 0x7FFFFFFF));
                out.txKbps = int(std::min<ULONG>(c->txRateKbps, 0x7FFFFFFF));
            }
            api->free(c);
        }
        ULONG* channel = nullptr;
        size = 0;
        if (out.known && api->query(api->client, chosen, 8 /* wlan_intf_opcode_channel_number */, nullptr, &size, reinterpret_cast<PVOID*>(&channel), nullptr) == ERROR_SUCCESS && channel) {
            out.channel = int(*channel);
            api->free(channel);
        }
    }
    api->free(list);
    return out;
}

/// On the worker: the connection of that adapter as WlanQuality has it, into `out`'s channel, physical layer and signal; false where Windows says none.
bool qualityNow(const winrt::guid& adapterId, megler_wifi_network& out) {
    WlanApi* const api = &wlanApi();
    WlanInterfaceList* list = nullptr;
    if (!api->client || api->enumerate(api->client, nullptr, &list) != ERROR_SUCCESS || !list) return false;
    bool told = false;
    if (const GUID* const chosen = interfaceOf(*list, adapterId)) {
        DWORD size = 0;
        WlanQuality* q = nullptr;
        if (api->query(api->client, chosen, 19 /* wlan_intf_opcode_realtime_connection_quality */, nullptr, &size, reinterpret_cast<PVOID*>(&q), nullptr) == ERROR_SUCCESS && q) {
            const size_t head = offsetof(WlanQuality, links);
            if (size >= head) {
                out.phy = q->phyType;
                out.rssi_dbm = int(std::min<ULONG>(q->linkQuality, 100)) / 2 - 100;
                const WlanQualityLink* best = nullptr;
                for (ULONG i = 0; i < q->linkCount && size >= head + (size_t(i) + 1) * sizeof(WlanQualityLink); i++)
                    if (!best || q->links[i].rssi > best->rssi) best = &q->links[i];
                if (best) {
                    out.frequency_mhz = int(best->frequency >= 1000000 ? best->frequency / 1000 : best->frequency);
                    if (best->rssi < 0 && best->rssi > -127) out.rssi_dbm = int(best->rssi);
                }
                told = true;
            }
            api->free(q);
        }
    }
    api->free(list);
    return told;
}

/*
 * On the worker: the BSSID of the access point the adapter is associated with, as the locality of its network (NetworkInformation.GetLanIdentifiers): for a
 * Wi-Fi adapter the network's infrastructure is that access point, by its address. 0 where Windows does not say it. A phone's WLAN service tells an app
 * nothing, and a connection of a dual-band router's was the access point of its name with the most signal, or, before any scan, none: 0 MHz.
 */
unsigned long long bssidByLocality(const winrt::guid& adapterId) {
    std::string seen;
    unsigned long long bssid = 0;
    try {
        for (const auto& id : winrt::Windows::Networking::Connectivity::NetworkInformation::GetLanIdentifiers()) {
            const auto data = id.InfrastructureId();
            if (!data) continue;
            const auto bytes = data.Value();
            const bool ours = id.NetworkAdapterId() == adapterId;
            seen += format("%s%s: type %u, %u bytes", seen.empty() ? "" : "; ", ours ? "the Wi-Fi adapter's" : "another's", unsigned(data.Type()), unsigned(bytes.Size()));
            if (!ours || bytes.Size() != 6) continue;
            for (uint32_t i = 0; i < 6; i++) bssid = bssid << 8 | bytes.GetAt(i);
        }
    } catch (const winrt::hresult_error& e) {
        seen = format("refused, 0x%08X", unsigned(e.code()));
    }
    static std::atomic<int> said{0};
    if (said++ < 1) shellLog::write("wifi: the localities of the phone's networks, as Windows says them: " + (seen.empty() ? std::string("none") : seen));
    return bssid;
}

/// A channel's centre in MHz, from its number: 2.4 GHz's 1 to 14, 5 GHz's 32 to 177; 0 for another (6 GHz numbers its
/// channels from 1 again: the scan's frequency of the BSSID is taken first, which says the band).
int frequencyOfChannel(int ch) {
    if (ch >= 1 && ch <= 13) return 2407 + 5 * ch;
    if (ch == 14) return 2484;
    if (ch >= 32 && ch <= 177) return 5000 + 5 * ch;
    return 0;
}

/// On the worker: the network the phone is connected to by Wi-Fi, kept under gMutex.
void connectionNow() {
    WiFiAdapter adapter{nullptr};
    unsigned changes;
    {
        std::lock_guard<std::mutex> lock(gMutex);
        adapter = gAdapter;
        changes = gConnectionChanges;
    }
    megler_wifi_network c = {};
    bool connected = false;
    if (adapter) {
        const auto network = adapter.NetworkAdapter();
        const ConnectionProfile profile = network.GetConnectedProfileAsync().get();
        if (profile && profile.IsWlanConnectionProfile()) {
            const std::string ssid = narrow(std::wstring_view(profile.WlanConnectionProfileDetails().GetConnectedSsid()));
            connected = true;
            c.ssid_size = int(std::min<size_t>(ssid.size(), sizeof(c.ssid)));
            memcpy(c.ssid, ssid.data(), size_t(c.ssid_size));
            c.rssi_dbm = -50;
            int bars = -1;
            if (const auto b = profile.GetSignalBars()) {
                bars = int(b.Value());
                c.rssi_dbm = -100 + 10 * bars;
            }
            // The adapter's speeds (its link's, bits a second): the rates where the WLAN service does not say them.
            c.rx_mbps = int(std::min<unsigned long long>(network.InboundMaxBitsPerSecond() / 1000000ull, 0x7FFFFFFF));
            c.tx_mbps = int(std::min<unsigned long long>(network.OutboundMaxBitsPerSecond() / 1000000ull, 0x7FFFFFFF));
            WlanAssociation a = associationNow(network.NetworkAdapterId());
            const bool byService = a.known;
            if (!a.known) {
                a.bssid = bssidByLocality(network.NetworkAdapterId());
                a.known = a.bssid != 0;
            }
            // The access point as a report of Windows' has it: the one at hand; else Windows' own newest, for which no scan is made.
            const auto inReport = [&a, &c] {
                std::lock_guard<std::mutex> lock(gMutex);
                return std::any_of(gLastReport.begin(), gLastReport.end(), [&a, &c](const megler_wifi_network& n) {
                    return a.known ? n.bssid == a.bssid : n.ssid_size == c.ssid_size && !memcmp(n.ssid, c.ssid, size_t(c.ssid_size));
                });
            };
            const char* from = "a report at hand";
            if (!inReport()) {
                std::vector<megler_wifi_network> ignored;
                long long when = 0;
                reportNow(adapter, ignored, when);
                from = "Windows' own last report";
            }
            std::lock_guard<std::mutex> lock(gMutex);
            const megler_wifi_network* heard = nullptr;
            if (a.known) {
                // The access point associated with: its channel and security as the last scan heard that BSSID.
                for (size_t i = 0; i < gLastReport.size() && !heard; i++)
                    if (gLastReport[i].bssid == a.bssid) heard = &gLastReport[i];
            } else {
                // Else the access point of the SSID the scan heard with the connection's signal bars, the strongest such (the
                // strongest of the SSID where none has them).
                bool barsMatch = false;
                for (size_t i = 0; i < gLastReport.size() && i < gLastAvailable.size(); i++) {
                    const megler_wifi_network& n = gLastReport[i];
                    if (n.ssid_size != c.ssid_size || memcmp(n.ssid, c.ssid, size_t(c.ssid_size))) continue;
                    const bool same = bars >= 0 && int(gLastAvailable[i].SignalBars()) == bars;
                    if (!heard || (same && !barsMatch) || (same == barsMatch && n.rssi_dbm > heard->rssi_dbm)) {
                        heard = &n;
                        barsMatch = same;
                    }
                }
            }
            const int rx = c.rx_mbps, tx = c.tx_mbps;
            if (heard) {
                c = *heard;
                c.rx_mbps = rx;
                c.tx_mbps = tx;
            }
            if (a.known) {
                c.bssid = a.bssid;
                if (a.phy) c.phy = a.phy;
                if (!heard) {
                    c.frequency_mhz = frequencyOfChannel(a.channel);
                    if (a.quality >= 0) c.rssi_dbm = a.quality / 2 - 100;
                }
                if (a.rxKbps > 0) c.rx_mbps = (a.rxKbps + 500) / 1000;
                if (a.txKbps > 0) c.tx_mbps = (a.txKbps + 500) / 1000;
            }
            // Heard by none yet: a scan behind the asker, once for each connection, and the connection made again of its report.
            const bool scan = !c.frequency_mhz && gScannedFor != gConnectionChanges;
            if (scan) {
                gScannedFor = gConnectionChanges;
                slowWorker().post([] {
                    std::vector<megler_wifi_network> ignored;
                    long long when = 0;
                    if (scanNow(ignored, when) >= 0) worker().post([] { connectionNow(); });
                });
            }
            static std::atomic<int> said{0};
            if (said++ < 3)
                shellLog::write(format("wifi: the connection: %s, %d MHz, PHY %d, %d dBm, %d/%d Mbit/s (receive/transmit), %s%s",
                                       byService ? "the access point associated with, as Windows' WLAN service says it"
                                       : a.known ? "the access point associated with, by the adapter's locality"
                                                 : "an access point of its SSID",
                                       c.frequency_mhz, c.phy, c.rssi_dbm, c.rx_mbps, c.tx_mbps,
                                       heard ? from : c.frequency_mhz ? "its channel from the WLAN service" : "in no report of Windows' yet", scan ? ": a scan is made for it" : ""));
        }
    }
    std::lock_guard<std::mutex> lock(gMutex);
    gHaveConnection = true;
    gConnected = connected;
    gConnection = c;
    // (Another network since it was asked for: this may be the one before, and the next question waits for the one there is.)
    gConnectionAt = std::chrono::steady_clock::now() - (changes == gConnectionChanges ? std::chrono::seconds(0) : connectionStands);
}

/// On the worker: the phone joined to the network of that SSID the last report heard, the strongest (a scan made first when none
/// did), with the password if one is given -- Windows joining it again by itself later (WiFiReconnectionKind::Automatic).
int joinNow(const std::string& ssid, const std::string& password, bool withPassword) {
    WiFiAdapter adapter{nullptr};
    WiFiAvailableNetwork best{nullptr};
    for (int round = 0; round < 2 && !best; round++) {
        if (round == 1) {
            std::vector<megler_wifi_network> ignored;
            long long when = 0;
            if (scanNow(ignored, when) < 0) break;
        }
        std::lock_guard<std::mutex> lock(gMutex);
        adapter = gAdapter;
        for (size_t i = 0; i < gLastAvailable.size() && i < gLastReport.size(); i++) {
            const megler_wifi_network& n = gLastReport[i];
            if (n.ssid_size == int(ssid.size()) && !memcmp(n.ssid, ssid.data(), ssid.size()) &&
                (!best || n.rssi_dbm > best.NetworkRssiInDecibelMilliwatts()))
                best = gLastAvailable[i];
        }
    }
    if (!adapter) return MEGLER_WIFI_JOIN_FAILED;
    if (!best) {
        shellLog::write("wifi: no network \"" + ssid + "\" was heard to join");
        return MEGLER_WIFI_JOIN_NOT_HEARD;
    }
    WiFiConnectionStatus status;
    if (withPassword) {
        PasswordCredential credential;
        credential.Password(winrt::to_hstring(password));
        status = adapter.ConnectAsync(best, WiFiReconnectionKind::Automatic, credential).get().ConnectionStatus();
    } else {
        status = adapter.ConnectAsync(best, WiFiReconnectionKind::Automatic).get().ConnectionStatus();
    }
    {
        // (The connection is asked again: it is this network now, or still the one before; and Windows may know one network more.)
        std::lock_guard<std::mutex> lock(gMutex);
        connectionChanged();
        gHaveKnown = false;
    }
    shellLog::write(format("wifi: joining \"%s\": Windows says %d", ssid.c_str(), int(status)));
    switch (status) {
    case WiFiConnectionStatus::Success: return MEGLER_WIFI_JOIN_OK;
    case WiFiConnectionStatus::AccessRevoked: return MEGLER_WIFI_JOIN_DENIED;
    case WiFiConnectionStatus::InvalidCredential: return MEGLER_WIFI_JOIN_BAD_PASSWORD;
    case WiFiConnectionStatus::NetworkNotAvailable: return MEGLER_WIFI_JOIN_NOT_HEARD;
    case WiFiConnectionStatus::Timeout: return MEGLER_WIFI_JOIN_TIMEOUT;
    default: return MEGLER_WIFI_JOIN_FAILED;
    }
}

/// On the worker: Windows' Wi-Fi radio turned on or off (Windows asks the user whether Megler may, the first time).
bool powerNow(bool on) {
    if (Radio::RequestAccessAsync().get() != winrt::Windows::Devices::Radios::RadioAccessStatus::Allowed) {
        shellLog::write("wifi: Windows does not let Megler turn the radio");
        return false;
    }
    for (const Radio& r : Radio::GetRadiosAsync().get()) {
        if (r.Kind() != RadioKind::WiFi) continue;
        const bool done = r.SetStateAsync(on ? RadioState::On : RadioState::Off).get() == winrt::Windows::Devices::Radios::RadioAccessStatus::Allowed;
        {
            // (The state is looked at again.)
            std::lock_guard<std::mutex> lock(gMutex);
            gStateAt = {};
            connectionChanged();
        }
        shellLog::write(format("wifi: the radio turned %s: %s", on ? "on" : "off", done ? "done" : "refused"));
        return done;
    }
    shellLog::write("wifi: Windows has no Wi-Fi radio to turn");
    return false;
}

int MEGLER_CB scanThunk(void*, megler_wifi_network* out, int max, long long* time_ns) {
    *time_ns = 0;
    if (state(true) != MEGLER_WIFI_ON) return -1;
    struct Result {
        std::vector<megler_wifi_network> networks;
        long long when = 0;
        int n = -1;
    };
    auto r = std::make_shared<Result>();
    if (!slowWorker().run([r] { r->n = scanNow(r->networks, r->when); }, callLimit)) return -1;
    const int n = std::min(r->n, max);
    for (int i = 0; i < n; i++) out[i] = r->networks[size_t(i)];
    *time_ns = r->when;
    return r->n < 0 ? -1 : n;
}

/// Whether Windows asks its user for the precise location at an app's first question about the Wi-Fi: Windows 11 from 24H2 (build 26100) on, once for
/// each app (learn.microsoft.com, "Changes to API behavior for Wi-Fi access and location"). Before that the question shows the user nothing.
bool asksForLocation() {
    static const bool asks = [] {
        unsigned major = 0, minor = 0, build = 0;
        return sscanf_s(platform::osVersion().c_str(), "%u.%u.%u", &major, &minor, &build) == 3 && build >= 26100;
    }();
    return asks;
}

/// At an app's first word with its WifiManager (whether the Wi-Fi is on): its connection looked for behind it, so that it is known by the time the app asks
/// for that. Not where Windows would ask its user for the location. Once.
void lookAhead() {
    static std::atomic<bool> looked{false};
    if (asksForLocation() || looked.exchange(true)) return;
    worker().post([] {
        if (lookNow(true) == MEGLER_WIFI_ON) connectionNow();
    });
}

int MEGLER_CB stateThunk(void*, bool ask) {
    if (!ask) lookAhead();
    return state(ask);
}

/// The connection as far as Windows says it to any app, its Wi-Fi not asked: the signal and the adapter's speeds, and with a WLAN service that says it the channel.
bool connectionUnasked(megler_wifi_network* out) {
    auto n = std::make_shared<megler_wifi_network>();
    auto on = std::make_shared<bool>(false);
    const bool ran = worker().run([n, on] {
        try {
            using winrt::Windows::Networking::Connectivity::NetworkInformation;
            // (The Internet's; and behind a VPN's the Wi-Fi's that is connected.)
            ConnectionProfile p = NetworkInformation::GetInternetConnectionProfile();
            if (!p || !p.IsWlanConnectionProfile()) {
                p = nullptr;
                for (const ConnectionProfile& other : NetworkInformation::GetConnectionProfiles())
                    if (other.IsWlanConnectionProfile() && other.GetNetworkConnectivityLevel() != winrt::Windows::Networking::Connectivity::NetworkConnectivityLevel::None) p = other;
            }
            if (!p) return;
            n->rssi_dbm = -50;
            if (const auto b = p.GetSignalBars()) n->rssi_dbm = -100 + 10 * int(b.Value());
            if (const auto a = p.NetworkAdapter()) {
                n->rx_mbps = int(std::min<unsigned long long>(a.InboundMaxBitsPerSecond() / 1000000ull, 0x7FFFFFFF));
                n->tx_mbps = int(std::min<unsigned long long>(a.OutboundMaxBitsPerSecond() / 1000000ull, 0x7FFFFFFF));
                const bool told = qualityNow(a.NetworkAdapterId(), *n);
                static std::atomic<int> said{0};
                if (said++ < 1)
                    shellLog::write(format("wifi: the connection, asked with no word of the location: %d MHz, PHY %d, %d dBm%s", n->frequency_mhz, n->phy, n->rssi_dbm,
                                           told ? "" : " (Windows' WLAN service says no channel)"));
            }
            *on = true;
        } catch (const winrt::hresult_error&) {
        }
    }, callLimit);
    if (!ran || !*on) return false;
    *out = *n;
    return true;
}

bool MEGLER_CB connectionThunk(void*, megler_wifi_network* out, bool located) {
    if (!located && asksForLocation()) {
        bool asked;
        {
            std::lock_guard<std::mutex> lock(gMutex);
            asked = gAsked;
        }
        if (!asked) return connectionUnasked(out);
    }
    // (Windows is asked for the access here too: an app may ask for its connection before any scan. A package without wiFiControl has none.)
    const int s = state(true);
    if (s == MEGLER_WIFI_DENIED) return connectionUnasked(out);
    if (s != MEGLER_WIFI_ON) return false;
    std::chrono::steady_clock::duration age;
    {
        std::lock_guard<std::mutex> lock(gMutex);
        age = gHaveConnection ? std::chrono::steady_clock::now() - gConnectionAt : std::chrono::steady_clock::duration::max();
    }
    if (age >= connectionStands) {
        worker().run([] { connectionNow(); }, callLimit);
    } else if (age >= connectionKept && !gConnectionAsked.exchange(true)) {
        worker().post([] {
            gConnectionAsked = false;
            connectionNow();
        });
    }
    std::lock_guard<std::mutex> lock(gMutex);
    if (gHaveConnection && gConnected) *out = gConnection;
    return gHaveConnection && gConnected;
}

int MEGLER_CB joinThunk(void*, const unsigned char* ssid, int ssidSize, const char* password) {
    if (state(true) != MEGLER_WIFI_ON) return MEGLER_WIFI_JOIN_NOT_HEARD;
    auto r = std::make_shared<int>(MEGLER_WIFI_JOIN_TIMEOUT);
    const std::string name(reinterpret_cast<const char*>(ssid), size_t(ssidSize)), pw = password ? password : "";
    const bool withPassword = password != nullptr;
    if (!slowWorker().run([r, name, pw, withPassword] { *r = joinNow(name, pw, withPassword); }, joinLimit)) return MEGLER_WIFI_JOIN_TIMEOUT;
    return *r;
}

/// On the worker: the networks Windows knows, its Wi-Fi profiles (megler_wifi_host.known): "<kind>\t<name>\n" each, by the
/// profile's authentication (open, wep, psk, eap), kept under gMutex; what was known stays where Windows will not say.
void knownNow() {
    const auto t0 = std::chrono::steady_clock::now();
    std::string text;
    int n = 0;
    try {
        for (const ConnectionProfile& p : winrt::Windows::Networking::Connectivity::NetworkInformation::GetConnectionProfiles()) {
            if (!p.IsWlanConnectionProfile()) continue;
            const std::string name = narrow(p.ProfileName());
            if (name.empty()) continue;
            std::string kind = "psk";
            try {
                using winrt::Windows::Networking::Connectivity::NetworkAuthenticationType;
                switch (p.NetworkSecuritySettings().NetworkAuthenticationType()) {
                    case NetworkAuthenticationType::None: case NetworkAuthenticationType::Open80211: kind = "open"; break;
                    case NetworkAuthenticationType::SharedKey80211: kind = "wep"; break;
                    case NetworkAuthenticationType::Wpa: case NetworkAuthenticationType::Rsna: kind = "eap"; break;
                    default: kind = "psk"; break;
                }
            } catch (const winrt::hresult_error&) {}
            text += kind + "\t" + name + "\n";
            n++;
        }
    } catch (const winrt::hresult_error& e) {
        shellLog::write(format("wifi: Windows' known networks not listed (0x%08X): %s", unsigned(e.code()), narrow(e.message()).c_str()));
        return;
    }
    {
        std::lock_guard<std::mutex> lock(gMutex);
        gKnown = std::move(text);
        gKnownCount = n;
        gHaveKnown = true;
        gKnownAt = std::chrono::steady_clock::now();
    }
    static std::atomic<int> said{0};
    if (said++ < 1)
        shellLog::write(format("wifi: Windows knows %d networks, listed in %lld ms", n,
                               (long long)std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - t0).count()));
}

/// The networks Windows knows; -1 when it would not say. Those last heard of are given at once and asked for again behind it.
int MEGLER_CB knownThunk(void*, char* out, int size) {
    std::chrono::steady_clock::duration age;
    {
        std::lock_guard<std::mutex> lock(gMutex);
        age = gHaveKnown ? std::chrono::steady_clock::now() - gKnownAt : std::chrono::steady_clock::duration::max();
    }
    if (age >= knownStands) {
        worker().run([] { knownNow(); }, callLimit);
    } else if (age >= knownKept && !gKnownAsked.exchange(true)) {
        worker().post([] {
            gKnownAsked = false;
            knownNow();
        });
    }
    std::lock_guard<std::mutex> lock(gMutex);
    if (!gHaveKnown || int(gKnown.size()) >= size) return -1;
    memcpy(out, gKnown.c_str(), gKnown.size() + 1);
    return gKnownCount;
}

bool MEGLER_CB powerThunk(void*, bool on) {
    auto r = std::make_shared<bool>(false);
    if (!slowWorker().run([r, on] { *r = powerNow(on); }, powerLimit)) return false;
    return *r;
}

} // namespace

WifiHost& WifiHost::shared() {
    // Never destroyed: an app's threads may still be in a call when the process ends.
    static WifiHost* const host = new WifiHost();
    return *host;
}

megler_wifi_host WifiHost::callbacks() {
    megler_wifi_host host = {};
    host.user = this;
    host.state = &stateThunk;
    host.scan = &scanThunk;
    host.connection = &connectionThunk;
    host.join = &joinThunk;
    host.power = &powerThunk;
    host.known = &knownThunk;
    return host;
}

void WifiHost::networkChanged() {
    std::lock_guard<std::mutex> lock(gMutex);
    connectionChanged();
    if (gHaveKnown) gKnownAt = std::min(gKnownAt, std::chrono::steady_clock::now() - knownKept);
}

std::string WifiHost::summary() {
    const int s = state(true);
    std::string out = std::string("the Wi-Fi is ") + stateName(s);
    megler_wifi_network c = {};
    if (s == MEGLER_WIFI_ON && connectionThunk(nullptr, &c, true)) out += format("; connected to \"%.*s\"", c.ssid_size, reinterpret_cast<const char*>(c.ssid));
    return out;
}

} // namespace megler::app
