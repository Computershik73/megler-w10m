// What the phone is at this moment, for an app to be told of: its time zone,
// its battery and its SIM (megler_set_timezone, megler_set_battery and
// megler_set_cellular, core/include/megler.h), and its network
// (player/NetworkState.h, megler_set_network).
//
// Windows names its time zones as tzdata does (Windows.Globalization's
// Calendar), which is the name Android wants. Of the battery it says how full
// it is, whether it is being charged and whether power is plugged in
// (Windows.System.Power's PowerManager), and what the phone measures of it:
// what goes in or out, what is in it, what it holds today and held new
// (Windows.Devices.Power's report, in milliwatts and milliwatt-hours). It does
// not say a voltage or a temperature, and the core makes those up.
#pragma once

#include <string>

namespace megler::app::phoneState {

/// Tells the core the time zone, the battery, the SIM and the network as they are, and from then on every change of them,
/// for as long as the process lives. Before an app is started; the first call does it and the others nothing -- but the
/// language and region, which Settings may change, at every call. What prepare() began is waited for.
void tell();
/// The half of it Windows says at once (the language, the theme), the rest being asked on a thread of its own; and the wait for that rest, on any thread.
void tellAtOnce();
void await();
/// Begins that on a thread of its own, once the core is up: Windows takes half a second for it on an HP Elite x3 (the SIM
/// alone a quarter), which every app's start waited for on the UI thread.
void prepare();
/// Reads the battery again and tells the core before it returns: an app asks what goes into it (megler_system_host.look_at_battery). Any thread.
void lookAtBattery();
/// The phone's own language and region, as Windows' settings have them, as a BCP 47 tag (ru-RU).
std::string locale();
/// Tells the core the language and region (Settings' or the phone's): at start-up, before the library is read, so that
/// apps' names are in that language; tell() says it again before each app.
void tellLocale();
/// The phone's accent colour (Windows' accent) and whether apps are told it is dark: Settings' choice, else Windows' theme.
/// UI thread.
uint32_t accent();
bool dark();
/// Tells the core the accent colour and the theme (megler_set_theme): tell() does it before each app.
void tellTheme();

} // namespace megler::app::phoneState
