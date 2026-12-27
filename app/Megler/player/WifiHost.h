// The phone's Wi-Fi for an Android app's android.net.wifi.WifiManager: megler_wifi_host (core/include/megler.h) over
// Windows.Devices.WiFi. The framework keeps Android's side (its scans' results as ScanResults, the broadcast, the rules of
// who may have them: megler/Wifi.java); this does what the Wi-Fi does: whether the phone can scan, a scan, and the network it
// is connected to. Google Play services in the app finds the phone's location from a scan's networks, as on Android.
//
//   state      Windows' access to the Wi-Fi (WiFiAdapter.RequestAccessAsync, asked when the core says so: nothing is shown
//              to the user for it, but on Windows 11 from 24H2 on; the package declares wiFiControl), its first Wi-Fi adapter (FindAllAdaptersAsync), and
//              its radio's state (Windows.Devices.Radios, where Windows tells it): ON, OFF, DENIED, NONE or UNKNOWN. Looked
//              at again after a scan fails, and at most every ten seconds while it is not ON.
//   scan       WiFiAdapter.ScanAsync, waited for ten seconds at most, then its NetworkReport: each network's BSSID (Windows
//              writes "aa:bb:cc:dd:ee:ff"), its SSID (Windows gives text, which is handed over as UTF-8: a name of other bytes
//              comes as Windows decoded it), NetworkRssiInDecibelMilliwatts, ChannelCenterFrequencyInKilohertz, its
//              SecuritySettings' authentication and cipher, PhyKind and NetworkKind, and the report's Timestamp.
//   connection the network adapter's connected profile (GetConnectedProfileAsync) where it is a Wi-Fi one: its SSID
//              (WlanConnectionProfileDetails.GetConnectedSsid); its BSSID as the WLAN service says it, else as the adapter's
//              locality (NetworkInformation.GetLanIdentifiers) -- a phone's WLAN service refuses every app --; its signal,
//              channel and security those of that BSSID in Windows' report of its last scan, or in that of one scan made for it
//              behind the asker; with no BSSID those of the strongest access point of that SSID. The core asks for it from an app's
//              getConnectionInfo, which some apps call over and over, many on their main thread: what is known is given at once,
//              and asked for again behind it when it is ten seconds old. Waited for: the first time, after the network changed,
//              and after a minute. For an app that may not have the location nothing is asked that would have Windows ask for it.
//   known      the networks Windows knows, its Wi-Fi profiles: the same way, half a minute and an hour.
//
// The core's calls come on the framework's own thread for the Wi-Fi ("megler-wifi") and on the app's threads for the
// connection; what needs WinRT runs on this host's own threads of the multithreaded apartment while the caller waits: one for
// the questions, one for what takes seconds (a scan, joining a network, the radio), which no question waits for. The log
// says what Windows answers of the access, the adapter and the radio as it changes, and a scan or a connection that fails;
// the core says what scans find (core/src/drivers/mg_java_wifi.c).
//
// One WifiHost serves the process: shared().
#pragma once

#include "megler.h"

#include <string>

namespace megler::app {

class WifiHost {
public:
    static WifiHost& shared();
    WifiHost(const WifiHost&) = delete;
    WifiHost& operator=(const WifiHost&) = delete;

    /// The callbacks for megler_run_config.wifi, with this as their user.
    megler_wifi_host callbacks();
    /// The phone's network may be another now (Windows said so): what is known of the connection counts no more.
    void networkChanged();
    /// What Windows says of the Wi-Fi, in a line (Windows asked for access first if it has not been).
    std::string summary();

private:
    WifiHost() = default;
};

} // namespace megler::app
