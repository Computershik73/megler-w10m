// What Windows names what an Android app's links ask of a phone (player/SystemHost.cpp opens them; tested by core/tests/mg_shell_windows.cpp). A
// text message is sms: there, a place on the map geo:, the way to one google.navigation: (megler.WindowsApps hands them on as they are); Windows'
// own apps have addresses of their own for these, as Microsoft's documentation has them ("Launch the default app for a URI"): ms-chat:, bingmaps:,
// ms-drive-to:. Its Maps are gone from Windows 11, so that a place has an address in the web beside it, for a Windows without them.
//
// And how an event comes again, as an app's calendar entry says it (RFC 5545's rule), for Windows' calendar.
#pragma once

#include "shell/Strings.h"

#include <algorithm>
#include <cstdint>
#include <cwctype>
#include <string>
#include <string_view>
#include <utility>
#include <vector>

namespace megler::app::phoneLinks {

/// What Windows opens for a link, and what its browser opens where Windows has no app for that (empty: nothing).
struct Address {
    std::wstring uri, otherwise;
};

/// The scheme of a link in small letters, without its colon; empty for none.
inline std::wstring schemeOf(std::wstring_view link) {
    const size_t colon = link.find(L':');
    if (colon == std::wstring_view::npos) return {};
    std::wstring s(link.substr(0, colon));
    std::transform(s.begin(), s.end(), s.begin(), [](wchar_t c) { return wchar_t(c < 128 ? std::towlower(c) : c); });
    return s;
}

/// A link's part as it was before it was written into the link ("%20" a space), and the other way: all but letters, digits and -._~ written out.
inline std::wstring decoded(std::wstring_view s) {
    const auto digit = [](wchar_t c) { return c >= L'0' && c <= L'9' ? c - L'0' : c >= L'a' && c <= L'f' ? c - L'a' + 10 : c >= L'A' && c <= L'F' ? c - L'A' + 10 : -1; };
    const std::string in = narrow(s);
    std::string out;
    for (size_t k = 0; k < in.size(); k++) {
        const int high = in[k] == '%' && k + 2 < in.size() ? digit(wchar_t(in[k + 1])) : -1, low = high >= 0 ? digit(wchar_t(in[k + 2])) : -1;
        if (low >= 0) {
            out += char(high * 16 + low);
            k += 2;
        } else {
            out += in[k];
        }
    }
    return widen(out);
}
/// What a place's link asks for, where a space may be a plus sign too (Google's documentation of geo: has both).
inline std::wstring asked(std::wstring s) {
    std::replace(s.begin(), s.end(), L'+', L' ');
    return decoded(s);
}
inline std::wstring encoded(std::wstring_view s) {
    static const char hex[] = "0123456789ABCDEF";
    std::wstring out;
    for (const char c : narrow(s)) {
        const auto b = static_cast<unsigned char>(c);
        if ((b >= '0' && b <= '9') || (b >= 'a' && b <= 'z') || (b >= 'A' && b <= 'Z') || b == '-' || b == '.' || b == '_' || b == '~') {
            out += wchar_t(b);
        } else {
            out += L'%';
            out += wchar_t(hex[b >> 4]);
            out += wchar_t(hex[b & 15]);
        }
    }
    return out;
}

/// The value of `name` in a link's query ("z=3&q=..."), as it is written there; empty for none. A name in any letters.
inline std::wstring valueOf(std::wstring_view query, std::wstring_view name) {
    while (!query.empty()) {
        const size_t end = std::min(query.find(L'&'), query.size());
        const std::wstring_view one = query.substr(0, end);
        const size_t is = one.find(L'=');
        if (is == name.size() && std::equal(name.begin(), name.end(), one.begin(), [](wchar_t a, wchar_t b) { return std::towlower(a) == std::towlower(b); }))
            return std::wstring(one.substr(is + 1));
        query.remove_prefix(end == query.size() ? end : end + 1);
    }
    return {};
}

/// A place by its two numbers, as "37.7,-122.4" says it, with a name in brackets behind them or not.
struct Point {
    std::wstring latitude, longitude, name;
};
inline bool pointOf(std::wstring_view s, Point& p) {
    const auto number = [&s](std::wstring& out, double most) {
        while (!s.empty() && (s[0] == L' ' || s[0] == L'+')) s.remove_prefix(1);
        size_t n = !s.empty() && s[0] == L'-' ? 1 : 0;
        const size_t first = n;
        while (n < s.size() && ((s[n] >= L'0' && s[n] <= L'9') || s[n] == L'.')) n++;
        if (n == first || std::count(s.begin(), s.begin() + n, L'.') > 1) return false;
        out = std::wstring(s.substr(0, n));
        s.remove_prefix(n);
        const double v = std::wcstod(out.c_str(), nullptr);
        return v >= -most && v <= most;
    };
    if (!number(p.latitude, 90) || s.empty() || s[0] != L',') return false;
    s.remove_prefix(1);
    if (!number(p.longitude, 180)) return false;
    while (!s.empty() && s[0] == L' ') s.remove_prefix(1);
    p.name.clear();
    if (s.empty()) return true;
    if (s[0] != L'(') return false;
    s.remove_prefix(1);
    if (!s.empty() && s.back() == L')') s.remove_suffix(1);
    p.name = std::wstring(s);
    return true;
}
/// Nowhere: "geo:0,0?q=..." asks for what its query says alone.
inline bool nowhere(const Point& p) { return std::wcstod(p.latitude.c_str(), nullptr) == 0 && std::wcstod(p.longitude.c_str(), nullptr) == 0; }

/// The link as Windows has it. `phone`: Windows 10 Mobile, whose settings have their own name for the sounds' page.
inline Address forWindows(const std::wstring& link, bool phone) {
    const std::wstring scheme = schemeOf(link);
    std::wstring_view rest = std::wstring_view(link).substr(scheme.empty() ? 0 : scheme.size() + 1);
    if (scheme == L"ms-settings") return {phone && rest == L"sound" ? L"ms-settings:sounds" : link, {}};
    std::wstring_view query;
    if (const size_t at = rest.find(L'?'); at != std::wstring_view::npos) {
        query = rest.substr(at + 1);
        rest = rest.substr(0, at);
    }
    if (scheme == L"sms" || scheme == L"smsto" || scheme == L"mms" || scheme == L"mmsto") {
        const std::wstring to = encoded(decoded(rest)), text = encoded(decoded(valueOf(query, L"body")));
        std::wstring uri = L"ms-chat:";
        if (!to.empty()) uri += L"?Addresses=" + to;
        if (!text.empty()) uri += (to.empty() ? L"?Body=" : L"&Body=") + text;
        return {uri, {}};
    }
    const std::wstring maps = L"https://www.google.com/maps/";
    if (scheme == L"geo") {
        Point at, named;
        const bool there = pointOf(decoded(rest.substr(0, rest.find(L';'))), at) && !nowhere(at);
        const std::wstring what = asked(valueOf(query, L"q"));
        std::wstring zoom = valueOf(query, L"z");
        if (zoom.empty() || zoom.size() > 2 || !std::all_of(zoom.begin(), zoom.end(), [](wchar_t c) { return c >= L'0' && c <= L'9'; })) zoom = L"16";
        if (!what.empty() && pointOf(what, named)) {
            const std::wstring name = named.name.empty() ? named.latitude + L", " + named.longitude : named.name;
            return {L"bingmaps:?cp=" + named.latitude + L"~" + named.longitude + L"&lvl=" + zoom + L"&collection=point." + named.latitude + L"_" + named.longitude + L"_" + encoded(name),
                    maps + L"search/?api=1&query=" + encoded(named.latitude + L"," + named.longitude)};
        }
        if (!what.empty()) return {L"bingmaps:?q=" + encoded(what) + (there ? L"&cp=" + at.latitude + L"~" + at.longitude : L""), maps + L"search/?api=1&query=" + encoded(what)};
        if (!there) return {L"bingmaps:", maps};
        return {L"bingmaps:?cp=" + at.latitude + L"~" + at.longitude + L"&lvl=" + zoom,
                maps + L"@?api=1&map_action=map&center=" + encoded(at.latitude + L"," + at.longitude) + L"&zoom=" + zoom};
    }
    if (scheme == L"google.navigation") {
        // (Its parts come after the colon with no question mark: "google.navigation:q=55.7,37.6&mode=w".)
        const std::wstring_view parts = query.empty() ? rest : query;
        const std::wstring to = asked(valueOf(parts, L"q")), mode = valueOf(parts, L"mode");
        const bool walks = mode == L"w";
        const std::wstring otherwise = maps + L"dir/?api=1&destination=" + encoded(to) + L"&travelmode=" + (walks ? L"walking" : mode == L"b" ? L"bicycling" : L"driving");
        Point p;
        if (to.empty()) return {L"bingmaps:", maps};
        if (pointOf(to, p))
            return {std::wstring(walks ? L"ms-walk-to:" : L"ms-drive-to:") + L"?destination.latitude=" + p.latitude + L"&destination.longitude=" + p.longitude +
                        (p.name.empty() ? L"" : L"&destination.name=" + encoded(p.name)),
                    otherwise};
        return {L"bingmaps:?rtp=~adr." + encoded(to) + L"&mode=" + (walks ? L"w" : L"d"), otherwise};
    }
    return {link, {}};
}

/// What the log may say of a link: a web page's site, a page of the settings whole, of any other its scheme alone -- what follows may be a code to sign
/// in by, a letter, a number.
inline std::wstring said(const std::wstring& link) {
    const std::wstring scheme = schemeOf(link);
    if (scheme.empty()) return L"an address without a scheme";
    if (scheme == L"http" || scheme == L"https") {
        const size_t from = link.find(L"//");
        if (from != std::wstring::npos) {
            const std::wstring site = link.substr(from + 2, link.find_first_of(L"/?#", from + 2) - (from + 2));
            return scheme + L"://" + site.substr(site.rfind(L'@') == std::wstring::npos ? 0 : site.rfind(L'@') + 1);
        }
    }
    const size_t end = scheme.rfind(L"ms-settings", 0) == 0 ? link.size() : scheme == L"megler" ? link.find(L'?') : scheme.size() + 1;
    return link.substr(0, end);
}

/// How an event comes again. Days as Windows' calendar counts them (AppointmentDaysOfWeek: Sunday 1, Monday 2, Tuesday 4 ... Saturday 64).
struct Repeats {
    enum Unit { Daily, Weekly, Monthly, Yearly } unit = Daily;
    uint32_t every = 1, times = 0; // times: 0, for ever or until
    std::wstring until;            // "20270131", the last day; empty: none
    uint32_t days = 0;
};
/// RFC 5545's rule read ("FREQ=WEEKLY;BYDAY=MO,WE;COUNT=10"); false for one Windows' calendar has not, or that says more than is known here.
inline bool repeatsBy(std::wstring_view rule, Repeats& r) {
    if (rule.substr(0, 6) == L"RRULE:") rule.remove_prefix(6);
    bool said = false;
    const auto count = [](std::wstring_view s, uint32_t& out) {
        if (s.empty() || s.size() > 4 || !std::all_of(s.begin(), s.end(), [](wchar_t c) { return c >= L'0' && c <= L'9'; })) return false;
        out = uint32_t(std::wcstoul(std::wstring(s).c_str(), nullptr, 10));
        return out > 0;
    };
    while (!rule.empty()) {
        const size_t end = std::min(rule.find(L';'), rule.size()), is = rule.substr(0, end).find(L'=');
        if (is == std::wstring_view::npos) return false;
        const std::wstring_view name = rule.substr(0, is);
        std::wstring_view value = rule.substr(is + 1, end - is - 1);
        rule.remove_prefix(end == rule.size() ? end : end + 1);
        if (name == L"FREQ") {
            said = true;
            if (value == L"DAILY") r.unit = Repeats::Daily;
            else if (value == L"WEEKLY") r.unit = Repeats::Weekly;
            else if (value == L"MONTHLY") r.unit = Repeats::Monthly;
            else if (value == L"YEARLY") r.unit = Repeats::Yearly;
            else return false;
        } else if (name == L"INTERVAL") {
            if (!count(value, r.every)) return false;
        } else if (name == L"COUNT") {
            if (!count(value, r.times)) return false;
        } else if (name == L"UNTIL") {
            if (value.size() < 8 || !std::all_of(value.begin(), value.begin() + 8, [](wchar_t c) { return c >= L'0' && c <= L'9'; })) return false;
            r.until = std::wstring(value.substr(0, 8));
        } else if (name == L"BYDAY") {
            static const wchar_t* const names[] = {L"SU", L"MO", L"TU", L"WE", L"TH", L"FR", L"SA"};
            while (!value.empty()) {
                const size_t comma = std::min(value.find(L','), value.size());
                const auto day = std::find(std::begin(names), std::end(names), value.substr(0, comma));
                if (day == std::end(names)) return false;
                r.days |= 1u << (day - std::begin(names));
                value.remove_prefix(comma == value.size() ? comma : comma + 1);
            }
        } else if (name != L"WKST") {
            return false;
        }
    }
    return said && (r.days == 0 || r.unit == Repeats::Weekly);
}

} // namespace megler::app::phoneLinks
