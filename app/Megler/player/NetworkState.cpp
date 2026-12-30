#include "pch.h"

#include "player/NetworkState.h"

#include "shell/ShellLog.h"
#include "shell/Strings.h"

#include <winrt/Windows.Networking.Connectivity.h>
#include <winrt/Windows.Storage.h>

#include <winsock2.h>
#include <iphlpapi.h>

#include <atomic>
#include <chrono>
#include <condition_variable>
#include <mutex>
#include <system_error>
#include <thread>
#include <vector>

#pragma comment(lib, "iphlpapi.lib")

namespace megler::app::networkState {
namespace {

using winrt::Windows::Networking::Connectivity::ConnectionCost;
using winrt::Windows::Networking::Connectivity::ConnectionProfile;
using winrt::Windows::Networking::Connectivity::NetworkInformation;

/// A profile as Windows says it; an empty one for none.
Profile profileOf(const ConnectionProfile& p) {
    Profile out;
    if (!p) return out;
    out.present = true;
    out.level = int(p.GetNetworkConnectivityLevel());
    out.wlan = p.IsWlanConnectionProfile();
    out.wwan = p.IsWwanConnectionProfile();
    try {
        const ConnectionCost cost = p.GetConnectionCost();
        if (cost) {
            out.cost = int(cost.NetworkCostType());
            out.roaming = cost.Roaming();
            out.overDataLimit = cost.OverDataLimit();
        }
    } catch (const winrt::hresult_error&) {
        // (Its cost not said: unknown, which is metered for a cellular network alone.)
    }
    if (!out.wlan && !out.wwan) {
        try {
            const auto a = p.NetworkAdapter();
            const unsigned type = a ? unsigned(a.IanaInterfaceType()) : 0;
            out.vpn = type == 23 || type == 131 || type == 53;
        } catch (const winrt::hresult_error&) {
        }
    }
    return out;
}

/// The connected profile of that kind that reaches furthest; none where there is none.
Profile best(bool wlan) {
    Profile out;
    for (const ConnectionProfile& p : NetworkInformation::GetConnectionProfiles()) {
        if (!(wlan ? p.IsWlanConnectionProfile() : p.IsWwanConnectionProfile())) continue;
        const Profile q = profileOf(p);
        if (q.level > 0 && (!out.present || q.level > out.level)) out = q;
    }
    return out;
}

/// The profiles Windows has connected, for the log: each one's interface by its number at IANA (71 Wi-Fi, 243 and 244 cellular, 6 Ethernet, 23 and 131 a VPN's), what
/// Windows takes it for, how far it reaches and what it costs; the Internet's first. No names.
std::string connected() {
    std::string out;
    const auto one = [&out](const ConnectionProfile& p, const char* which) {
        const Profile q = profileOf(p);
        if (!q.present || q.level <= 0) return;
        unsigned type = 0;
        try {
            if (const auto a = p.NetworkAdapter()) type = unsigned(a.IanaInterfaceType());
        } catch (const winrt::hresult_error&) {
        }
        out += format("%s%s type %u%s%s, level %d, cost %d", out.empty() ? "" : "; ", which, type, q.wlan ? " wlan" : "", q.wwan ? " wwan" : "", q.level, q.cost);
    };
    try {
        one(NetworkInformation::GetInternetConnectionProfile(), "the Internet's");
        for (const ConnectionProfile& p : NetworkInformation::GetConnectionProfiles()) one(p, "one of");
    } catch (const winrt::hresult_error&) {
    }
    std::string ways;
    (void)waysOut(&ways);
    return (out.empty() ? "none" : out) + "; ways out: " + (ways.empty() ? "none" : ways);
}

/// The line of them, ten seconds later and on a thread of its own: Windows took 0.4 s to answer for three of them on the HP Elite x3, and the app whose start this was
/// waited for that (what the phone is, player/PhoneState.cpp; 0.1.0.1040).
void sayConnected() {
    try {
        std::thread([] {
            std::this_thread::sleep_for(std::chrono::seconds(10));
            try {
                winrt::init_apartment();
            } catch (const winrt::hresult_error&) {
            }
            shellLog::write("network: the profiles Windows has connected: " + connected());
        }).detach();
    } catch (const std::system_error&) {
    }
}

/// tell() one at a time: two of Windows' events at once would tell the core in either order.
std::mutex gTellMutex;
std::condition_variable gAnswered;  // gAnswering fell
std::string gSaid;
megler_network gCurrent{};
bool gHaveProfile = false;
unsigned gTold = 0;       // tell()'s number: an answer that comes after a later one's question is not told
unsigned gAnswering = 0;  // how many are on their way
std::atomic<bool> gSaidRefusal{false};
std::once_flag gWatch;
std::atomic<void (*)()> gAlso{nullptr};

/// What Windows names at once: the Internet's profile and, where that reaches nothing, the best of those the phone is on. False when it would not say.
bool named(Profile& internet, Profile& local) {
    try {
        internet = profileOf(NetworkInformation::GetInternetConnectionProfile());
        if (internet.present && internet.level > 0) return true;
        // (A Wi-Fi network with no way to the Internet is no Internet profile, but the phone is on it, as Android's would be.)
        for (const ConnectionProfile& p : NetworkInformation::GetConnectionProfiles()) {
            if (!p.IsWlanConnectionProfile() && !p.IsWwanConnectionProfile()) continue;
            const Profile candidate = profileOf(p);
            if (candidate.level <= 0) continue;
            if (!local.present || candidate.level > local.level || (candidate.level == local.level && candidate.wlan && !local.wlan)) local = candidate;
        }
        return true;
    } catch (const winrt::hresult_error& e) {
        if (!gSaidRefusal.exchange(true)) {
            shellLog::write(format("network: Windows does not say the network (0x%08X): %s; an app is told what it was told before", unsigned(e.code()),
                                   narrow(e.message()).c_str()));
        }
        return false;
    }
}

/// Whether another profile can be the one that is taken: only then is it looked for, for which Windows takes its time.
bool other(const Profile& internet) { return internet.present && internet.level > 0 && (internet.vpn || internet.wwan); }

/// That one, by the way out that is taken first; none where it is the Internet's own, or Windows would not say.
Profile carrying(const Profile& internet) {
    try {
        const int first = waysOut();
        if (first == 1) return best(true);
        if (first == 2 && internet.vpn) return best(false);
    } catch (const winrt::hresult_error&) {
    }
    return {};
}

/// That answer as the package's last process had it, kept in Windows' settings for the package; empty for none.
constexpr const wchar_t* kKept = L"network.carrying";
std::string remembered() {
    try {
        const auto v = winrt::Windows::Storage::ApplicationData::Current().LocalSettings().Values().TryLookup(kKept);
        return v ? narrow(std::wstring(winrt::unbox_value_or<winrt::hstring>(v, L""))) : std::string();
    } catch (const winrt::hresult_error&) {
        return {}; // (no package, as in the tests)
    }
}
void remember(const std::string& carrier) {
    try {
        winrt::Windows::Storage::ApplicationData::Current().LocalSettings().Values().Insert(kKept, winrt::box_value(winrt::hstring(widen(carrier))));
    } catch (const winrt::hresult_error&) {
    }
}
/// A profile in a line to keep, and back; it reaches as far as the one Windows names now.
std::string words(const Profile& p) {
    return format("%s %d %d %d", !p.present ? "none" : p.wlan ? "wlan" : "wwan", p.cost, int(p.roaming), int(p.overDataLimit));
}
Profile fromWords(const std::string& line, const Profile& internet) {
    char kind[8] = {};
    int cost = 0, roaming = 0, over = 0;
    Profile p;
    if (sscanf_s(line.c_str(), "%7s %d %d %d", kind, unsigned(sizeof(kind)), &cost, &roaming, &over) != 4) return p;
    p.wlan = !strcmp(kind, "wlan"), p.wwan = !strcmp(kind, "wwan");
    p.present = p.wlan || p.wwan;
    p.level = internet.level, p.cost = cost, p.roaming = roaming != 0, p.overDataLimit = over != 0;
    return p;
}

constexpr Sources kWindows{named, carrying, remembered, remember};
Sources gSources = kWindows;

/// The core told of it when it is another than it was told of (under gTellMutex). `until`: what it is that is told until the answer on its way is there, null for the answer.
void say(const megler_network& n, const char* until = nullptr) {
    gCurrent = n;
    gHaveProfile = true;
    const std::string said = line(n);
    if (said != gSaid) {
        gSaid = said;
        megler_set_network(&n);
        shellLog::write("network: " + said + (until ? format(" (%s; which way out is taken first is being asked)", until) : std::string()));
    }
    if (!until && n.access != MEGLER_NETWORK_NONE && n.transport != MEGLER_NETWORK_WIFI) sayConnected();
}

} // namespace

int waysOut(std::string* said) {
    // (As the core's host lists the interfaces: host/mg_host_win32.c, interfaces_now.)
    std::vector<unsigned char> room(16 * 1024);
    ULONG size = ULONG(room.size()), r = ERROR_BUFFER_OVERFLOW;
    const ULONG flags = GAA_FLAG_SKIP_ANYCAST | GAA_FLAG_SKIP_MULTICAST | GAA_FLAG_SKIP_DNS_SERVER | GAA_FLAG_SKIP_FRIENDLY_NAME | GAA_FLAG_INCLUDE_GATEWAYS;
    for (int tries = 0; tries < 4 && r == ERROR_BUFFER_OVERFLOW; tries++) {
        room.resize(size);
        r = GetAdaptersAddresses(AF_UNSPEC, flags, nullptr, reinterpret_cast<IP_ADAPTER_ADDRESSES*>(room.data()), &size);
    }
    if (r != NO_ERROR) return 0;
    int first = 0;
    unsigned long least = 0;
    for (const IP_ADAPTER_ADDRESSES* a = reinterpret_cast<const IP_ADAPTER_ADDRESSES*>(room.data()); a; a = a->Next) {
        const int kind = a->IfType == IF_TYPE_IEEE80211 ? 1 : a->IfType == IF_TYPE_WWANPP || a->IfType == IF_TYPE_WWANPP2 ? 2 : 0;
        if (!kind || a->OperStatus != IfOperStatusUp) continue;
        bool v4 = false, v6 = false;
        for (const auto* g = a->FirstGatewayAddress; g; g = g->Next) {
            if (!g->Address.lpSockaddr) continue;
            v4 = v4 || g->Address.lpSockaddr->sa_family == AF_INET;
            v6 = v6 || g->Address.lpSockaddr->sa_family == AF_INET6;
        }
        if (!v4 && !v6) continue;
        const unsigned long metric = v4 ? a->Ipv4Metric : a->Ipv6Metric;
        if (said) *said += format("%s%s, metric %lu", said->empty() ? "" : "; ", kind == 1 ? "Wi-Fi" : "the cellular network", metric);
        if (!first || metric < least) first = kind, least = metric;
    }
    return first;
}

megler_network describe(const Profile& internet, const Profile& local, const Profile& carrier) {
    megler_network n = {};
    n.transport = MEGLER_NETWORK_WIFI;
    const Profile& says = internet.present && internet.level > 0 ? internet : local;
    if (!says.present || says.level <= 0) return n;
    n.access = says.level >= 3 ? MEGLER_NETWORK_INTERNET : says.level == 2 ? MEGLER_NETWORK_CONSTRAINED : MEGLER_NETWORK_LOCAL;
    const Profile& p = carrier.present && carrier.level > 0 && (says.vpn || (says.wwan && carrier.wlan && carrier.level >= says.level)) ? carrier : says;
    n.transport = p.wlan ? MEGLER_NETWORK_WIFI : p.wwan ? MEGLER_NETWORK_CELLULAR : MEGLER_NETWORK_ETHERNET;
    n.roaming = p.roaming;
    n.metered = p.cost == 2 || p.cost == 3 || p.roaming || p.overDataLimit || (p.cost == 0 && p.wwan);
    return n;
}

std::string line(const megler_network& n) {
    if (n.access == MEGLER_NETWORK_NONE) return "no network";
    const char* reach = n.access == MEGLER_NETWORK_INTERNET ? "the Internet" : n.access == MEGLER_NETWORK_CONSTRAINED ? "the Internet behind a captive portal"
                                                                                                                     : "the local network alone";
    const char* over = n.transport == MEGLER_NETWORK_CELLULAR ? "the cellular network" : n.transport == MEGLER_NETWORK_ETHERNET ? "Ethernet" : "Wi-Fi";
    return format("%s over %s, %s%s", reach, over, n.metered ? "metered" : "not metered", n.roaming ? ", roaming" : "");
}

bool now(megler_network& out) {
    Profile internet, local;
    if (!gSources.named(internet, local)) return false;
    out = describe(internet, local, other(internet) ? gSources.carrying(internet) : Profile{});
    return true;
}

bool current(megler_network& out) {
    std::unique_lock<std::mutex> lock(gTellMutex);
    gAnswered.wait_for(lock, std::chrono::seconds(1), [] { return !gAnswering; });
    if (!gHaveProfile) return false;
    out = gCurrent;
    return true;
}

void alsoTell(void (*changed)()) { gAlso = changed; }

void tell() {
    if (const auto also = gAlso.load()) also();
    Profile internet, local;
    unsigned mine = 0;
    {
        std::lock_guard<std::mutex> lock(gTellMutex);
        if (!gSources.named(internet, local)) return;
        mine = ++gTold;
        if (!other(internet)) return say(describe(internet, local));
        // An app that has been told of a network keeps that one until the answer is there. At its start it is told what the answer was at the last one, or else what Windows
        // names: with a VPN on that is the cellular network by turns, and an app told of Wi-Fi half a second later takes up its connections anew.
        if (!gHaveProfile) {
            const Profile kept = fromWords(gSources.remembered(), internet);
            say(describe(internet, local, kept), kept.present ? "as at the last start" : "as Windows names it");
        }
        gAnswering++;
    }
    const auto rest = [internet, local, mine] {
        const Profile carrier = gSources.carrying(internet);
        if (const std::string line = words(carrier); line != gSources.remembered()) gSources.remember(line);
        std::lock_guard<std::mutex> lock(gTellMutex);
        if (mine == gTold) say(describe(internet, local, carrier));
        gAnswering--;
        gAnswered.notify_all();
    };
    try {
        std::thread([rest] {
            try {
                winrt::init_apartment();
            } catch (const winrt::hresult_error&) {
            }
            rest();
        }).detach();
    } catch (const std::system_error&) {
        rest(); // (no thread to be had: here)
    }
}

void setSources(const Sources* sources) {
    std::unique_lock<std::mutex> lock(gTellMutex);
    gAnswered.wait(lock, [] { return !gAnswering; });
    gSources = sources ? *sources : kWindows;
    gSaid.clear();
    gHaveProfile = false;
}

void watch() {
    std::call_once(gWatch, [] {
        tell();
        try {
            // Never taken off: wanted until the process ends. It comes on threads of Windows' own.
            NetworkInformation::NetworkStatusChanged([](auto&&) { tell(); });
        } catch (const winrt::hresult_error& e) {
            shellLog::write(format("network: no word of the network's changes (0x%08X): an app is told the network as it was at its start", unsigned(e.code())));
        }
    });
}

} // namespace megler::app::networkState
