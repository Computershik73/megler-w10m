// What a toast for an Android app's notification says (player/NotificationHost.cpp), as the XML Windows reads, and what comes
// back when it is pressed: made of the notification's words alone, with nothing of the Windows Runtime, so that the tests on a PC
// read it (core/tests/mg_shell_windows.cpp).
#pragma once

#include "megler.h"

#include "shell/Strings.h"

#include <cstdlib>
#include <ctime>
#include <optional>
#include <string>
#include <vector>

namespace megler::app::toastXml {

struct Button {
    int number = 0, kind = 0; // megler_notification_button's
    std::string title, hint;
};

/// A megler_notification's words, with the app it is of.
struct Words {
    std::string package, label;   // the Android package, and what the app is called
    bool ownPackage = false;      // the toast's head has the app's own name and icon: it runs in a package of its own
    std::string key, title, text, sub;
    int how = 0;                  // MEGLER_NOTIFICATION_*
    long long whenMs = 0, untilMs = 0;
    std::vector<Button> buttons;
};

/// What was pressed, as the toast's arguments carry it: "notification;<Android package>;<key>;<what>".
struct Pressed {
    std::string package, key;
    int what = 0;
};
inline std::string argument(const Words& n, int what) { return "notification;" + n.package + ";" + n.key + ";" + std::to_string(what); }
inline std::optional<Pressed> pressed(const std::string& argument) {
    std::vector<std::string> part(1);
    for (char c : argument) {
        if (c == ';') part.emplace_back();
        else part.back() += c;
    }
    if (part.size() != 4 || part[0] != "notification" || part[1].empty() || part[2].empty() || part[3].empty()) return std::nullopt;
    return Pressed{part[1], part[2], std::atoi(part[3].c_str())};
}
/// The name of the field whose words go with a button.
inline std::wstring field(int number) { return L"reply" + std::to_wstring(number); }

/// A text for an element or an attribute, without what XML cannot hold: control characters, half a surrogate pair.
inline std::wstring escaped(const std::string& utf8) {
    const std::wstring w = widen(utf8);
    std::wstring out;
    for (size_t i = 0; i < w.size(); ++i) {
        const wchar_t c = w[i];
        if (c == L'&') out += L"&amp;";
        else if (c == L'<') out += L"&lt;";
        else if (c == L'>') out += L"&gt;";
        else if (c == L'"') out += L"&quot;";
        else if (c == L'\n') out += L"&#10;";
        else if (c >= 0xD800 && c < 0xDC00) {
            if (i + 1 < w.size() && w[i + 1] >= 0xDC00 && w[i + 1] < 0xE000) {
                out += c;
                out += w[++i];
            }
        } else if (c >= 0x20 && !(c >= 0xDC00 && c < 0xE000) && c < 0xFFFE) out += c;
    }
    return out;
}

/// Milliseconds since 1970 (UTC) as displayTimestamp has them.
inline std::wstring isoTime(long long ms) {
    const time_t t = time_t(ms / 1000);
    tm utc = {};
    char text[40] = "";
    if (gmtime_s(&utc, &t) == 0) strftime(text, sizeof(text), "%Y-%m-%dT%H:%M:%SZ", &utc);
    return widen(text);
}

/// The toast; `icon` and `picture` are its pictures' addresses, empty for none.
inline std::wstring make(const Words& n, const std::wstring& icon, const std::wstring& picture) {
    std::wstring x = L"<toast launch=\"" + escaped(argument(n, MEGLER_NOTIFICATION_PRESSED)) + L"\"";
    if (n.how & MEGLER_NOTIFICATION_CALL) x += L" scenario=\"incomingCall\"";
    else if (n.how & MEGLER_NOTIFICATION_ALARM) x += L" scenario=\"alarm\"";
    if (n.whenMs > 0) x += L" displayTimestamp=\"" + isoTime(n.whenMs) + L"\"";
    x += L"><visual><binding template=\"ToastGeneric\">";
    x += L"<text>" + escaped(n.title.empty() ? n.label : n.title) + L"</text>";
    if (!n.text.empty()) x += L"<text>" + escaped(n.text) + L"</text>";
    // What stands apart from the words; and the app's name, where the toast's head has Megler's.
    std::string apart = n.sub;
    if (!n.ownPackage) apart = n.label + (apart.empty() ? "" : " \xC2\xB7 " + apart);
    if (!apart.empty()) x += L"<text placement=\"attribution\">" + escaped(apart) + L"</text>";
    if (!icon.empty()) x += std::wstring(L"<image placement=\"appLogoOverride\"") + (n.how & MEGLER_NOTIFICATION_ROUND ? L" hint-crop=\"circle\"" : L"") + L" src=\"" + icon + L"\"/>";
    if (!picture.empty()) x += L"<image src=\"" + picture + L"\"/>";
    x += L"</binding></visual>";
    if (!n.buttons.empty()) {
        // (The fields come before the buttons.)
        x += L"<actions>";
        for (const Button& b : n.buttons)
            if (b.kind == MEGLER_NOTIFICATION_REPLIES) x += L"<input id=\"" + field(b.number) + L"\" type=\"text\" placeHolderContent=\"" + escaped(b.hint) + L"\"/>";
        for (const Button& b : n.buttons) {
            x += L"<action content=\"" + escaped(b.title) + L"\" arguments=\"" + escaped(argument(n, b.number)) + L"\" activationType=\"" +
                 (b.kind == MEGLER_NOTIFICATION_OPENS ? L"foreground" : L"background") + L"\"";
            if (b.kind == MEGLER_NOTIFICATION_REPLIES) x += L" hint-inputId=\"" + field(b.number) + L"\"";
            x += L"/>";
        }
        x += L"</actions>";
    }
    if (n.how & (MEGLER_NOTIFICATION_SILENT | MEGLER_NOTIFICATION_QUIET)) x += L"<audio silent=\"true\"/>";
    else if (n.how & MEGLER_NOTIFICATION_CALL) x += L"<audio src=\"ms-winsoundevent:Notification.Looping.Call\" loop=\"true\"/>";
    else if (n.how & MEGLER_NOTIFICATION_ALARM) x += L"<audio src=\"ms-winsoundevent:Notification.Looping.Alarm\" loop=\"true\"/>";
    return x + L"</toast>";
}

} // namespace megler::app::toastXml
