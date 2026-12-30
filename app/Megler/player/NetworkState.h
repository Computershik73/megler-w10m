// The phone's network, for an Android app's ConnectivityManager (megler_set_network, core/include/megler.h; the framework's
// megler.Connectivity), as Windows says it (Windows.Networking.Connectivity): the Internet connection profile
// (NetworkInformation.GetInternetConnectionProfile) and its connectivity level -- the Internet, the Internet behind a captive
// portal (ConstrainedInternetAccess), the local network alone, none --; what it goes over: a WLAN profile is Wi-Fi, a WWAN
// one the cellular network, any other Ethernet (a PC's cable, a phone's USB); and its cost (ConnectionCost): a fixed or
// variable plan, roaming, or over its data limit is metered, and so is a cellular network whose cost Windows does not know,
// as Android takes a cellular network to be. Where Windows names no Internet profile, or one that reaches nothing, a Wi-Fi
// or cellular profile that reaches the local network is the network the phone is on (a Wi-Fi network with no way to the
// Internet); with none of those there is no network. The same on a phone and on a PC.
//
// With a VPN on, a phone that is on Wi-Fi and has a SIM card names now the one, now the other and now the VPN's own as the
// Internet's, all three connected (an HP Elite x3, 2026-12-30): WhatsApp waited for Wi-Fi with the phone on it, told of a
// metered cellular network. There the network is the one whose way out is taken first, by the metrics of its routes: what
// is sent goes by that one, inside the VPN's own connection too, and it is what Android takes when both are there. Windows
// took a third of a second to say which on that phone, and every app's start waited for it (0.1.0.1053): it is asked on a
// thread of its own, the app is told until then what the answer was at its last start, and once more when it is another.
//
// Said to the core before an app starts and at each of Windows' NetworkStatusChanged, which comes on a thread of Windows'
// own; the log says each state once ("network: ..."). Where Windows will not say, the core is told nothing and keeps what
// it has -- at first, the Internet over Wi-Fi, which is what apps were always told.
//
// Play Store on the HP Elite x3 with no network (package 778) asked its user to sign in again, where Android shows its
// "You're offline" page: Megler had told it the phone was connected over Wi-Fi, always.
#pragma once

#include "megler.h"

#include <string>

namespace megler::app::networkState {

/// What Windows says of a connection profile, in its own numbers.
struct Profile {
    bool present = false;            // there is one
    int level = 0;                   // NetworkConnectivityLevel: 0 none, 1 local access, 2 constrained Internet access, 3 Internet access
    bool wlan = false, wwan = false; // IsWlanConnectionProfile, IsWwanConnectionProfile
    bool vpn = false;                // its interface is a VPN's (a PPP one, a tunnel or a virtual one, by its number at IANA)
    int cost = 0;                    // NetworkCostType: 0 unknown, 1 unrestricted, 2 fixed, 3 variable
    bool roaming = false, overDataLimit = false;
};

/// The network the core is told of: the Internet profile's, or where it reaches nothing (or there is none) the local one's
/// -- the Wi-Fi or cellular profile with the most access, which the caller picks --, or none. `carrier`: the Wi-Fi or
/// cellular profile whose way out is taken first, where the Internet's is a VPN's or the cellular network's with Wi-Fi there
/// too: what is sent goes over that one, and it says the cost; how far it reaches the Internet's still says.
megler_network describe(const Profile& internet, const Profile& local, const Profile& carrier = {});
/// Which of the two has the way out that is taken first: 0 neither has one, 1 Wi-Fi, 2 the cellular network. `said`: both, for the log.
int waysOut(std::string* said = nullptr);
/// In the log's words: "the Internet over Wi-Fi, not metered".
std::string line(const megler_network& n);
/// What Windows says now, all of it asked here; false when it would not say.
bool now(megler_network& out);
/// The last profile Windows reported, accessible from player threads without a WinRT apartment; waited for, a second at most, while an answer is on its way.
bool current(megler_network& out);
/// Tells the core what Windows says now when it has changed since it was last told (and says it in the log). Where the
/// Internet's is a VPN's or the cellular network's, which way out is taken first is asked on a thread of its own, and the
/// core told then; the first time it is told until then what the answer was in the package's last process, else what
/// Windows names.
void tell();
/// Windows' answers, for the tests to give others: `named` the Internet's profile and the local one (now(), above), false
/// where it would not say; `carrying` the profile whose way out is taken first (describe's `carrier`), which takes its time;
/// `remembered` and `remember` that answer in a line, kept from one process of the package to the next.
struct Sources {
    bool (*named)(Profile& internet, Profile& local);
    Profile (*carrying)(const Profile& internet);
    std::string (*remembered)();
    void (*remember)(const std::string& carrier);
};
/// These from now on (null: Windows' own), once every answer on its way is there; what the core was told is forgotten.
void setSources(const Sources* sources);
/// `changed` called at each tell() before it asks, whatever comes of it: the phone may be on another network of the same kind (the Wi-Fi's host, whose word of the connection
/// counts no more then). One; from the thread Windows' word comes on.
void alsoTell(void (*changed)());
/// tell() now and at every change of Windows' from now on, for as long as the process lives; the first call does it, the
/// others nothing.
void watch();

} // namespace megler::app::networkState
