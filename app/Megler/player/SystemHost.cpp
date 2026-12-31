#include "pch.h"

#include "player/SystemHost.h"
#include "player/PlayService.h"

#include "library/PhoneAppsList.h"
#include "player/InputDevices.h"
#include "player/PermissionHost.h"
#include "player/PhoneState.h"
#include "player/PickerHost.h"
#include "player/Session.h"
#include "player/StorageHost.h"

#include "shell/AppPackage.h"
#include "shell/Files.h"
#include "shell/PhoneLinks.h"
#include "shell/Platform.h"
#include "shell/Relaunch.h"
#include "shell/ShareSheet.h"
#include "shell/SharedApks.h"
#include "shell/ShellLog.h"
#include "shell/Strings.h"
#include "shell/Text.h"

#include <winrt/Windows.ApplicationModel.Appointments.h>
#include <winrt/Windows.ApplicationModel.DataTransfer.h>
#include <winrt/Windows.ApplicationModel.Email.h>
#include <winrt/Windows.Media.MediaProperties.h>
#include <winrt/Windows.Media.Transcoding.h>
#include <winrt/Windows.Storage.FileProperties.h>
#include <winrt/Windows.Storage.Streams.h>
#include <winrt/Windows.System.UserProfile.h>

#include <roapi.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <condition_variable>
#include <future>
#include <map>
#include <memory>

namespace megler::app::systemHost {

using namespace winrt;
using winrt::Windows::Foundation::Uri;
using winrt::Windows::System::Launcher;
using winrt::Windows::System::LauncherOptions;
using winrt::Windows::UI::Core::CoreDispatcher;
using winrt::Windows::UI::Core::CoreDispatcherPriority;

namespace {

std::mutex gMutex; // everything below
CoreDispatcher gDispatcher{nullptr};
Hooks gHooks;
std::string gLabel = "The app", gPackage;
/// What the app shares.
struct Shared {
    std::string text, html, subject;
    std::vector<winrt::Windows::Storage::StorageFile> files;
};

void onUi(std::function<void()> f) {
    CoreDispatcher d{nullptr};
    {
        std::lock_guard<std::mutex> lock(gMutex);
        d = gDispatcher;
    }
    if (d) d.RunAsync(CoreDispatcherPriority::Normal, [f = std::move(f)] { f(); });
}

/// A letter by Windows' own way for one, its parts out of its link (RFC 6068): for a link Windows did not take, as one with a long text may be.
fire_and_forget writeLetter(std::wstring link) {
    using namespace winrt::Windows::ApplicationModel::Email;
    using phoneLinks::decoded;
    try {
        std::wstring to = link.substr(link.find(L':') + 1), query;
        if (const size_t at = to.find(L'?'); at != std::wstring::npos) {
            query = to.substr(at + 1);
            to.resize(at);
        }
        EmailMessage letter;
        letter.Subject(decoded(phoneLinks::valueOf(query, L"subject")));
        letter.Body(decoded(phoneLinks::valueOf(query, L"body")));
        const auto put = [](std::wstring list, winrt::Windows::Foundation::Collections::IVector<EmailRecipient> const& into) {
            while (!list.empty()) {
                const size_t comma = std::min(list.find(L','), list.size());
                if (const std::wstring one = decoded(list.substr(0, comma)); !one.empty()) into.Append(EmailRecipient(one));
                list.erase(0, comma + 1);
            }
        };
        put(to, letter.To());
        put(phoneLinks::valueOf(query, L"cc"), letter.CC());
        put(phoneLinks::valueOf(query, L"bcc"), letter.Bcc());
        co_await EmailManager::ShowComposeNewEmailAsync(letter);
        shellLog::write("system: a letter, by its parts");
    } catch (const hresult_error& e) {
        shellLog::write(format("system: a letter could not be begun (0x%08X)", unsigned(e.code().value)));
    }
}

/// A link opened by the phone's app for it, or a page of Windows' settings; a phone's link as Windows has it (shell/PhoneLinks.h).
fire_and_forget openUri(std::wstring link) {
    const phoneLinks::Address address = phoneLinks::forWindows(link, platform::isMobile());
    const std::string said = narrow(phoneLinks::said(address.uri));
    bool ok = false;
    try {
        LauncherOptions options;
        if (!address.otherwise.empty()) options.FallbackUri(Uri(address.otherwise));
        ok = co_await Launcher::LaunchUriAsync(Uri(address.uri), options);
        shellLog::write("system: " + said + (ok ? " opened" : " was not opened: Windows has nothing for it"));
    } catch (const hresult_error& e) {
        shellLog::write(format("system: %s could not be opened (0x%08X)", said.c_str(), unsigned(e.code().value)));
    }
    if (!ok && phoneLinks::schemeOf(link) == L"mailto") writeLetter(link);
}

/// Whether Windows has an app for a link of that scheme, `told` of it. On a thread of Windows' pool: the app's own waits.
fire_and_forget askWhoOpens(std::wstring uri, std::shared_ptr<std::promise<bool>> told) {
    using namespace winrt::Windows::System;
    co_await resume_background();
    bool is = true;
    std::string how;
    try {
        const LaunchQuerySupportStatus status = Launcher::QueryUriSupportAsync(Uri(uri), LaunchQuerySupportType::Uri).get();
        is = status != LaunchQuerySupportStatus::AppNotInstalled;
        how = format("%s (%d)", is ? "there is" : "there is none", int(status));
    } catch (const hresult_error& e) {
        how = format("Windows does not say (0x%08X)", unsigned(e.code().value));
    }
    shellLog::write("system: an app for " + narrow(phoneLinks::schemeOf(uri)) + ": " + how);
    told->set_value(is);
}

bool canOpenThunk(void*, const char* link) {
    const std::wstring uri = phoneLinks::forWindows(widen(link ? link : ""), platform::isMobile()).uri, scheme = phoneLinks::schemeOf(uri);
    if (scheme.empty()) return false;
    // (Asked again and again as an app fills a menu; an app may come or go meanwhile.)
    static std::mutex mutex;
    static std::map<std::wstring, std::pair<uint64_t, bool>> known;
    {
        std::lock_guard<std::mutex> lock(mutex);
        const auto at = known.find(scheme);
        if (at != known.end() && GetTickCount64() - at->second.first < 30000) return at->second.second;
    }
    const auto told = std::make_shared<std::promise<bool>>();
    std::future<bool> answer = told->get_future();
    askWhoOpens(uri, told);
    if (answer.wait_for(std::chrono::seconds(3)) != std::future_status::ready) return true;
    const bool is = answer.get();
    std::lock_guard<std::mutex> lock(mutex);
    known[scheme] = {GetTickCount64(), is};
    return is;
}

/// The hooks as they are now, for calling outside the lock.
Hooks hooks() {
    std::lock_guard<std::mutex> lock(gMutex);
    return gHooks;
}

/// A megler: link opened in the package of that family name; `then` gets whether Windows did.
fire_and_forget openIn(std::wstring family, std::wstring uri, std::function<void(bool)> then) {
    bool ok = false;
    try {
        LauncherOptions options;
        options.TargetApplicationPackageFamilyName(family);
        ok = co_await Launcher::LaunchUriAsync(Uri(uri), options);
    } catch (const hresult_error& e) {
        shellLog::write(format("system: %s could not be opened in %s (0x%08X)", narrow(uri).c_str(), narrow(family).c_str(), unsigned(e.code().value)));
    }
    shellLog::write("system: " + narrow(uri) + (ok ? " opened in " : " not opened in ") + narrow(family));
    if (then) then(ok);
}

/// The same for a package that may not be installed, asked about first. Opened all the same, Windows had put a question of its own
/// up, or nothing at all, and had not answered two minutes later: an app that is in Megler's library alone, picked out of the list
/// of a picture's receivers, never came (Material Files on the HP Elite x3, 0.1.0.1043).
fire_and_forget openInInstalled(std::wstring family, std::wstring uri, std::function<void(bool)> then) {
    using namespace winrt::Windows::System;
    bool installed = true;
    try {
        installed = co_await Launcher::QueryUriSupportAsync(Uri(uri), LaunchQuerySupportType::Uri, family) != LaunchQuerySupportStatus::AppNotInstalled;
    } catch (const hresult_error& e) {
        shellLog::write(format("system: Windows does not say whether %s is installed (0x%08X)", narrow(family).c_str(), unsigned(e.code().value)));
    }
    if (installed) {
        openIn(family, uri, then);
        co_return;
    }
    shellLog::write("system: " + narrow(family) + " is not installed");
    if (then) then(false);
}

std::wstring escaped(const std::string& s) { return std::wstring(Uri::EscapeComponent(hs(s))); }

/// Megler's page of what can go to make room (ui/FreeSpaceScreen.cpp), in Megler's own package; Windows' storage settings
/// where that could not be opened.
void openFreeSpace() {
    if (!appPackage::isSingleApp()) {
        if (auto h = hooks(); h.freeSpace) h.freeSpace();
        return;
    }
    openIn(meglerFamilyName(), appPackage::linkScheme() + L":storage", [](bool opened) {
        if (!opened) onUi([] { openUri(L"ms-settings:storagesense"); });
    });
}

void openUrlThunk(void*, const char* uri) {
    const std::wstring u = widen(uri ? uri : "");
    if (u == L"megler:storage") {
        onUi([] { openFreeSpace(); });
        return;
    }
    onUi([u] { openUri(u); });
}

/// Windows' share sheet with what the app shares, on the UI thread.
void showShareSheet(const Shared& shared) {
    using namespace winrt::Windows::ApplicationModel::DataTransfer;
    try {
        shareSheet::show([shared, label = runningLabel()](DataRequest const& request) {
            const DataPackage data = request.Data();
            data.Properties().Title(hs(shared.subject.empty() ? label : shared.subject));
            if (!shared.text.empty()) data.SetText(hs(shared.text));
            if (!shared.html.empty()) data.SetHtmlFormat(HtmlFormatHelper::CreateHtmlFormat(hs(shared.html)));
            try {
                // (A link alone, as browsers share one: for the apps that take links and no text.)
                if (shared.text.rfind("http", 0) == 0 && shared.text.find_first_of(" \n\t") == std::string::npos) data.SetWebLink(Uri(hs(shared.text)));
            } catch (const hresult_error&) {
            }
            if (shared.files.empty()) return;
            std::vector<winrt::Windows::Storage::IStorageItem> items(shared.files.begin(), shared.files.end());
            data.SetStorageItems(winrt::single_threaded_vector<winrt::Windows::Storage::IStorageItem>(std::move(items)), true);
            // (One picture, for the apps that take a picture and no files.)
            if (shared.files.size() == 1 && std::wstring_view(shared.files[0].ContentType()).rfind(L"image/", 0) == 0) {
                const auto picture = winrt::Windows::Storage::Streams::RandomAccessStreamReference::CreateFromFile(shared.files[0]);
                data.SetBitmap(picture);
                data.Properties().Thumbnail(picture);
            }
        });
        shellLog::write("system: the share sheet, with what the app shares");
    } catch (const hresult_error& e) {
        shellLog::write(format("system: no share sheet (0x%08X)", unsigned(e.code().value)));
    }
}

/// The files found by their paths (the framework's copies, in the app's own data), and the sheet asked for with them. Off the UI thread.
fire_and_forget shareAll(Shared what, std::vector<std::wstring> paths) {
    co_await resume_background();
    for (std::wstring& p : paths) {
        std::replace(p.begin(), p.end(), L'/', L'\\');
        try {
            what.files.push_back(winrt::Windows::Storage::StorageFile::GetFileFromPathAsync(p).get());
        } catch (const hresult_error& e) {
            shellLog::write(format("system: a file the app shares is not to be had (0x%08X)", unsigned(e.code().value)));
        }
    }
    if (what.files.empty() && what.text.empty() && what.html.empty()) co_return;
    shellLog::write(format("system: the app shares %s%zu file%s", what.text.empty() ? "" : "a text and ", what.files.size(), what.files.size() == 1 ? "" : "s"));
    onUi([what] { showShareSheet(what); });
}

void shareTextThunk(void*, const char* text, const char* subject) {
    Shared what;
    what.text = text ? text : "";
    what.subject = subject ? subject : "";
    shareAll(std::move(what), {});
}

bool shareThunk(void*, const megler_share* share) {
    if (!share || !shareSheet::there()) return false;
    Shared what;
    what.text = share->text ? share->text : "";
    what.html = share->html ? share->html : "";
    what.subject = share->subject ? share->subject : "";
    std::vector<std::wstring> paths;
    for (int k = 0; k < share->file_count; k++) paths.push_back(widen(share->files[k]));
    shareAll(std::move(what), std::move(paths));
    return true;
}

/// The app's file opened by Windows' app of its kind. UI thread: Windows may ask the user which that is to be, or whether to look for one in its store.
fire_and_forget launchFile(winrt::Windows::Storage::StorageFile file) {
    bool ok = false;
    try {
        ok = co_await Launcher::LaunchFileAsync(file);
    } catch (const hresult_error& e) {
        shellLog::write(format("system: the app's file could not be handed to Windows (0x%08X)", unsigned(e.code().value)));
    }
    shellLog::write("system: a file of the app's, " + narrow(std::wstring(file.FileType())) + (ok ? ", opened by Windows" : ", was not opened: Windows has nothing for it"));
    if (ok) co_return;
    if (auto h = hooks(); h.ask) h.ask(i18n::t("shell.cannotOpenFile"), i18n::t("shell.cannotOpenFileWhy"), {i18n::t("common.ok")}, [](int) {});
}

/// The file found by its path, on a thread of Windows' pool (the app's own has a small stack), `found` told whether, and then opened.
fire_and_forget findAndLaunch(std::wstring path, std::shared_ptr<std::promise<bool>> found) {
    co_await resume_background();
    winrt::Windows::Storage::StorageFile file{nullptr};
    try {
        file = winrt::Windows::Storage::StorageFile::GetFileFromPathAsync(path).get();
    } catch (const hresult_error& e) {
        shellLog::write(format("system: the file the app opens is not to be had (0x%08X)", unsigned(e.code().value)));
    }
    found->set_value(file != nullptr);
    if (file) onUi([file] { launchFile(file); });
}

bool openFileThunk(void*, const char* hostPath) {
    std::wstring path = widen(hostPath ? hostPath : "");
    std::replace(path.begin(), path.end(), L'/', L'\\');
    const auto found = std::make_shared<std::promise<bool>>();
    std::future<bool> answer = found->get_future();
    findAndLaunch(std::move(path), found);
    return answer.wait_for(std::chrono::seconds(20)) == std::future_status::ready && answer.get();
}

/// The app's picture as Windows' background, its lock screen's or both, on a thread of Windows' pool: `told` which of them were set; with no path, which of them may be.
fire_and_forget setWallpaper(std::wstring path, int which, std::shared_ptr<std::promise<int>> told) {
    using winrt::Windows::System::UserProfile::UserProfilePersonalizationSettings;
    co_await resume_background();
    int done = 0;
    try {
        if (!UserProfilePersonalizationSettings::IsSupported()) {
            shellLog::write("system: this Windows lets no app set its background");
        } else if (path.empty()) {
            done = 3;
        } else {
            const auto file = winrt::Windows::Storage::StorageFile::GetFileFromPathAsync(path).get();
            const auto settings = UserProfilePersonalizationSettings::Current();
            if ((which & 1) && settings.TrySetWallpaperImageAsync(file).get()) done |= 1;
            if ((which & 2) && settings.TrySetLockScreenImageAsync(file).get()) done |= 2;
            shellLog::write(format("system: the app's picture for Windows' background: asked %d, set %d (1 the start screen, 2 the lock screen)", which, done));
        }
    } catch (const hresult_error& e) {
        shellLog::write(format("system: the app's picture was not set as Windows' background (0x%08X), %d done", unsigned(e.code().value), done));
    }
    told->set_value(done);
}

/// Windows' tone picker, a phone's: "SaveRingtone" is its page that keeps a sound among the phone's tones, and answers the app that opened it.
constexpr wchar_t kTonePicker[] = L"Microsoft.Tonepicker_8wekyb3d8bbwe";

/// That page with the app's sound. UI thread; `told` what came of it once the user is back (MEGLER_TONE_*).
fire_and_forget launchToneSaver(winrt::Windows::Storage::StorageFile file, std::wstring name, std::shared_ptr<std::promise<int>> told) {
    int came = MEGLER_TONE_NONE;
    try {
        winrt::Windows::System::LauncherOptions options;
        options.TargetApplicationPackageFamilyName(kTonePicker);
        winrt::Windows::Foundation::Collections::ValueSet what;
        what.Insert(L"Action", box_value(L"SaveRingtone"));
        what.Insert(L"ToneFileSharingToken", box_value(winrt::Windows::ApplicationModel::DataTransfer::SharedStorageAccessManager::AddFile(file)));
        if (!name.empty()) what.Insert(L"DisplayName", box_value(hstring(name)));
        const winrt::Windows::System::LaunchUriResult result = co_await Launcher::LaunchUriForResultsAsync(Uri(L"ms-tonepicker:"), options, what);
        int said = -1;
        if (result.Status() == winrt::Windows::System::LaunchUriStatus::Success && result.Result())
            if (const auto v = result.Result().TryLookup(L"Result")) said = unbox_value_or<int32_t>(v, -1);
        shellLog::write(format("system: the phone's page for a ringtone: status %d, result %d", int(result.Status()), said));
        // (0 kept, 1 the user backed out, 2 to 6 what it does not keep; no answer, and any other: the user came back without one.)
        if (result.Status() == winrt::Windows::System::LaunchUriStatus::Success) came = said == 0 ? MEGLER_TONE_KEPT : said >= 2 && said <= 6 ? MEGLER_TONE_UNFIT : MEGLER_TONE_NOT_KEPT;
    } catch (const hresult_error& e) {
        shellLog::write(format("system: the phone's page for a ringtone did not open (0x%08X)", unsigned(e.code().value)));
    }
    told->set_value(came);
}

/// The app's sound made one that Windows keeps, on a thread of its pool, and handed on: an MP3 or WMA of a megabyte and forty seconds at the most as it is, any other as a WMA of its first forty seconds. With no path,
/// `told` at once whether there is such a page.
fire_and_forget saveTone(std::wstring path, std::wstring name, std::shared_ptr<std::promise<int>> told) {
    using namespace winrt::Windows::Media;
    co_await resume_background();
    int came = MEGLER_TONE_NONE;
    try {
        if (Launcher::QueryUriSupportAsync(Uri(L"ms-tonepicker:"), winrt::Windows::System::LaunchQuerySupportType::UriForResults, kTonePicker).get() != winrt::Windows::System::LaunchQuerySupportStatus::Available) {
            shellLog::write("system: this Windows has no page that keeps a ringtone");
        } else if (path.empty()) {
            came = MEGLER_TONE_KEPT;
        } else {
            came = MEGLER_TONE_UNFIT;
            auto file = winrt::Windows::Storage::StorageFile::GetFileFromPathAsync(path).get();
            const auto length = file.Properties().GetMusicPropertiesAsync().get().Duration();
            const uint64_t size = file.GetBasicPropertiesAsync().get().Size();
            const std::wstring kind(file.FileType());
            constexpr auto most = std::chrono::seconds(40);
            if ((kind != L".mp3" && kind != L".wma") || size > (1u << 20) || length > most) {
                const auto folder = file.GetParentAsync().get();
                const auto made = folder.CreateFileAsync(L"tone.wma", winrt::Windows::Storage::CreationCollisionOption::ReplaceExisting).get();
                Transcoding::MediaTranscoder coder;
                if (length > most) coder.TrimStopTime(most - std::chrono::milliseconds(500));
                const auto job = coder.PrepareFileTranscodeAsync(file, made, MediaProperties::MediaEncodingProfile::CreateWma(MediaProperties::AudioEncodingQuality::Medium)).get();
                shellLog::write(format("system: a sound of %.1f s, %llu KB, %s, for a ringtone: %s", std::chrono::duration<double>(length).count(), (unsigned long long)(size >> 10), narrow(kind).c_str(),
                                       job.CanTranscode() ? "made a WMA of forty seconds at the most" : format("cannot be read (%d)", int(job.FailureReason())).c_str()));
                if (job.CanTranscode()) {
                    job.TranscodeAsync().get();
                    file = made;
                } else {
                    file = nullptr;
                }
            }
            if (file) {
                onUi([file, name, told] { launchToneSaver(file, name, told); });
                co_return;
            }
        }
    } catch (const hresult_error& e) {
        shellLog::write(format("system: the app's sound could not be made a ringtone (0x%08X)", unsigned(e.code().value)));
    }
    told->set_value(came);
}

int saveToneThunk(void*, const char* hostPath, const char* name) {
    std::wstring path = widen(hostPath ? hostPath : "");
    std::replace(path.begin(), path.end(), L'/', L'\\');
    static std::atomic<int> there{MEGLER_TONE_UNFIT}; // (as yet not asked)
    const bool asks = path.empty();
    if (asks && there.load() != MEGLER_TONE_UNFIT) return there.load();
    const auto told = std::make_shared<std::promise<int>>();
    std::future<int> answer = told->get_future();
    saveTone(std::move(path), widen(name ? name : ""), told);
    // (The user listens to it there, and may take their time.)
    const int came = answer.wait_for(asks ? std::chrono::seconds(20) : std::chrono::minutes(15)) == std::future_status::ready ? answer.get() : MEGLER_TONE_NONE;
    if (asks) there = came;
    return came;
}

int setWallpaperThunk(void*, const char* hostPath, int which) {
    std::wstring path = widen(hostPath ? hostPath : "");
    std::replace(path.begin(), path.end(), L'/', L'\\');
    static std::atomic<int> may{-1};
    if (path.empty() && may.load() >= 0) return may.load();
    const bool asks = path.empty();
    const auto told = std::make_shared<std::promise<int>>();
    std::future<int> answer = told->get_future();
    setWallpaper(std::move(path), which, told);
    const int done = answer.wait_for(std::chrono::seconds(30)) == std::future_status::ready ? answer.get() : 0;
    if (asks) may = done;
    return done;
}

/// The start of the day that a time in milliseconds since 1970 is in by its date in UTC, on this phone's clock.
winrt::Windows::Foundation::DateTime localDay(int64_t ms) {
    ULARGE_INTEGER t;
    t.QuadPart = uint64_t(ms) * 10000ull + 116444736000000000ull;
    FILETIME ft = {t.LowPart, t.HighPart};
    SYSTEMTIME date = {}, utc = {};
    FileTimeToSystemTime(&ft, &date);
    date.wHour = date.wMinute = date.wSecond = date.wMilliseconds = 0;
    TzSpecificLocalTimeToSystemTime(nullptr, &date, &utc);
    SystemTimeToFileTime(&utc, &ft);
    return winrt::clock::from_file_time(winrt::file_time(ft));
}

/// What an app says of an event, kept past its call.
struct Event {
    std::string title, place, notes;
    int64_t begin = 0, end = 0;
    bool allDay = false, repeats = false;
    phoneLinks::Repeats how;
};

/// The phone's own page for a new event of its calendar, on the UI thread: `told` once it is closed, or false where Windows has none.
fire_and_forget showNewEvent(Event e, std::shared_ptr<std::promise<bool>> told) {
    using namespace winrt::Windows::ApplicationModel::Appointments;
    bool shown = false;
    try {
        Appointment a;
        a.Subject(hs(e.title));
        a.Location(hs(e.place));
        a.Details(hs(e.notes));
        a.AllDay(e.allDay);
        a.StartTime(e.allDay ? localDay(e.begin) : winrt::clock::from_sys(std::chrono::system_clock::time_point(std::chrono::milliseconds(e.begin))));
        a.Duration(e.allDay ? std::chrono::hours(24) * std::max<int64_t>(1, (e.end - e.begin + 86399999) / 86400000) : std::chrono::duration_cast<winrt::Windows::Foundation::TimeSpan>(std::chrono::milliseconds(e.end - e.begin)));
        if (e.repeats) {
            using phoneLinks::Repeats;
            AppointmentRecurrence again;
            SYSTEMTIME date = {};
            const FILETIME ft = winrt::clock::to_file_time(a.StartTime());
            FILETIME local = {};
            FileTimeToLocalFileTime(&ft, &local);
            FileTimeToSystemTime(&local, &date);
            again.Unit(e.how.unit == Repeats::Weekly ? AppointmentRecurrenceUnit::Weekly : e.how.unit == Repeats::Monthly ? AppointmentRecurrenceUnit::Monthly
                       : e.how.unit == Repeats::Yearly ? AppointmentRecurrenceUnit::Yearly : AppointmentRecurrenceUnit::Daily);
            again.Interval(e.how.every);
            if (e.how.unit == Repeats::Weekly) again.DaysOfWeek(AppointmentDaysOfWeek(e.how.days ? e.how.days : 1u << date.wDayOfWeek));
            if (e.how.unit == Repeats::Monthly || e.how.unit == Repeats::Yearly) again.Day(date.wDay);
            if (e.how.unit == Repeats::Yearly) again.Month(date.wMonth);
            if (e.how.times > 0) again.Occurrences(e.how.times);
            else if (!e.how.until.empty()) {
                SYSTEMTIME last = {};
                last.wYear = WORD(_wtoi(e.how.until.substr(0, 4).c_str()));
                last.wMonth = WORD(_wtoi(e.how.until.substr(4, 2).c_str()));
                last.wDay = WORD(_wtoi(e.how.until.substr(6, 2).c_str()));
                last.wHour = 12;
                FILETIME until = {};
                if (SystemTimeToFileTime(&last, &until)) again.Until(winrt::clock::from_file_time(winrt::file_time(until)));
            }
            a.Recurrence(again);
        }
        const winrt::hstring made = co_await AppointmentManager::ShowEditNewAppointmentAsync(a);
        shown = true;
        shellLog::write(made.empty() ? "system: the calendar's page for a new event was closed" : "system: a new event is in the calendar");
    } catch (const hresult_error& e) {
        shellLog::write(format("system: the calendar has no page for a new event (0x%08X)", unsigned(e.code().value)));
    }
    told->set_value(shown);
}

bool addEventThunk(void*, const megler_event* event) {
    if (!event) return false;
    Event e;
    e.title = event->title ? event->title : "";
    e.place = event->place ? event->place : "";
    e.notes = event->notes ? event->notes : "";
    e.begin = event->begin;
    e.end = std::max(event->begin, event->end);
    e.allDay = event->all_day;
    e.repeats = event->rule && event->rule[0];
    // (One that comes again in a way Windows' calendar does not know goes on as a file, which says it in full.)
    if (e.repeats && !phoneLinks::repeatsBy(widen(event->rule), e.how)) return false;
    const auto told = std::make_shared<std::promise<bool>>();
    std::future<bool> answer = told->get_future();
    onUi([e, told] { showNewEvent(e, told); });
    // (It says at once that it has no page; one that is there stays as long as the user takes.)
    return answer.wait_for(std::chrono::seconds(5)) != std::future_status::ready || answer.get();
}

void cannotLaunch(const std::string& why) {
    if (auto h = hooks(); h.cannotLaunch) h.cannotLaunch(why);
}

/// Megler's installer for the APK or the bundle at `path`, which the app that runs in Megler wants installed as `file`.
void askInstall(const std::wstring& path, const std::string& file) {
    onUi([path, file, from = runningLabel()] {
        if (auto h = hooks(); h.install) h.install(path, file, from);
    });
}

/// How many of the app's APKs are on their way to Megler's installer: copied, or Megler being opened on them (handingOver).
std::atomic<int> gHandingOver{0};

/// Megler opened on `file` of the shared folder's incoming\, which the app of this package has put there.
void openInstall(const std::string& file) {
    const std::wstring uri = appPackage::linkScheme() + L":install?name=" + escaped(file);
    gHandingOver++;
    onUi([uri] { openIn(meglerFamilyName(), uri, [](bool) { gHandingOver--; }); });
}

bool installFolderThunk(void*, const char* hostPath, const char* name) {
    const std::wstring shared = appPackage::sharedFolder(), file = sharedApks::handedName(widen(name ? name : ""));
    if (!hostPath || !sharedApks::handFolder(shared, widen(hostPath), file)) return false;
    shellLog::write("system: " + narrow(file) + " is Megler's to install, as it was written: nothing copied");
    if (appPackage::isSingleApp()) openInstall(narrow(file));
    else askInstall(shared + L"\\incoming\\" + file, narrow(file));
    return true;
}

bool installApkThunk(void*, const char* hostPath, const char* name) {
    const std::wstring path = widen(hostPath ? hostPath : "");
    const std::string file = name && name[0] ? name : "app.apk";
    if (!appPackage::isSingleApp()) {
        askInstall(path, file);
        return true;
    }
    // An app's own package: the APK to the shared folder's incoming\, then Megler opened on it.
    gHandingOver++;
    std::thread([path, file = narrow(sharedApks::handedName(widen(file)))] {
        struct Done {
            ~Done() { gHandingOver--; }
        } done;
        const std::wstring shared = appPackage::sharedFolder();
        if (shared.empty()) {
            shellLog::write("system: no shared folder to hand " + file + " to Megler through");
            return;
        }
        if (!sharedApks::handCopy(shared, path, widen(file))) {
            shellLog::write(format("system: %s could not be handed to Megler: the copy into the shared folder failed (error %lu)", file.c_str(), GetLastError()));
            phoneAppsList::installOutcome(file, "failed", "The APK could not be handed to Megler: the copy into the shared folder failed.");
            return;
        }
        openInstall(file);
    }).detach();
    return true;
}

bool uninstallAppThunk(void*, const char* package) {
    const std::string p = package ? package : "";
    if (p.empty() || p.find_first_of("\\/:?&=%") != std::string::npos) return false;
    std::string from;
    {
        std::lock_guard<std::mutex> lock(gMutex);
        from = gLabel;
    }
    if (!appPackage::isSingleApp()) {
        onUi([p, from] {
            if (auto h = hooks(); h.uninstall) h.uninstall(p, from);
        });
        return true;
    }
    // An app's own package: Megler, which has the library and the packages, is opened on it.
    const std::wstring uri = appPackage::linkScheme() + L":uninstall?package=" + escaped(p);
    onUi([uri] { openIn(meglerFamilyName(), uri, nullptr); });
    return true;
}

// megler_system_host.adb_key: a computer whose adb key the user has not allowed asks to debug (docs/ADB.md). Android's SystemUI
// asks "Allow USB debugging?" with the key's fingerprint and a check box, "Always allow from this computer"; here the choice
// is a button of its own. 2: always (the core keeps the key), 1: this once, 0: no -- and no answer, or Back, is no.
int adbKeyThunk(void*, const char* fingerprint, const char* comment) {
    const std::string fp = fingerprint ? fingerprint : "", who = comment && *comment ? comment : "";
    std::string message = i18n::t("adb.fingerprint", {{"fingerprint", fp}});
    if (!who.empty()) message += "\n\n" + i18n::t("adb.name", {{"name", who}});
    message += "\n\n" + i18n::t("adb.allowed");
    shellLog::write("system: a computer asks to debug over adb: " + (who.empty() ? std::string("(no name)") : who) + ", key " + fp);
    const int button = askUser(i18n::t("adb.title"), message, {i18n::t("adb.deny"), i18n::t("adb.once"), i18n::t("adb.always")});
    shellLog::write(std::string("system: adb's question answered ") +
                    (button == 2 ? "Always allow" : button == 1 ? "Allow once" : button == 0 ? "Don't allow" : "by nobody (put away)"));
    return button == 2 ? 2 : button == 1 ? 1 : 0;
}

// megler_system_host.background_app: another package of Megler's started out of sight for a request (player/PlayService.h).
int backgroundAppThunk(void*, const char* package, const char* request, int what) {
    return playService::backgroundApp(package ? package : "", request ? request : "", what);
}

/*
 * Windows.Phone.Devices.Notification.VibrationDevice, the phone's motor: on for up to five seconds, or off. Declared here from the phone
 * contract's metadata (winmdidl's IDL of Windows.Phone.PhoneContract.winmd), as player/AudioHost.cpp declares AudioRoutingManager: the SDK's
 * C++/WinRT headers have no projection of the contract. A PC has no such class.
 */
struct __declspec(uuid("1B4A6595-CFCD-4E08-92FB-C1906D04498C")) __declspec(novtable) IVibrationDevice : ::IInspectable {
    virtual HRESULT __stdcall Vibrate(int64_t duration) = 0; // (a TimeSpan: hundreds of nanoseconds)
    virtual HRESULT __stdcall Cancel() = 0;
};
struct __declspec(uuid("332FD2F1-1C69-4C91-949E-4BB67A85BDC7")) __declspec(novtable) IVibrationDeviceStatics : ::IInspectable {
    virtual HRESULT __stdcall GetDefault(IVibrationDevice** device) = 0;
};

/// The motor, or none; kept for good. Asked for on a thread of the multithreaded apartment: the app's own are in none.
IVibrationDevice* openMotor() {
    IVibrationDevice* device = nullptr;
    std::thread([&device] {
        winrt::init_apartment();
        const winrt::hstring name = L"Windows.Phone.Devices.Notification.VibrationDevice";
        winrt::com_ptr<IVibrationDeviceStatics> statics;
        HRESULT hr = RoGetActivationFactory(static_cast<HSTRING>(winrt::get_abi(name)), __uuidof(IVibrationDeviceStatics), statics.put_void());
        if (SUCCEEDED(hr)) hr = statics->GetDefault(&device);
        shellLog::write(device ? std::string("system: the phone's vibration is there") : format("system: nothing vibrates here (0x%08X)", unsigned(hr)));
    }).join();
    return device;
}

// megler_system_host.vibrate.
int vibrateThunk(void*, int ms) {
    static IVibrationDevice* const motor = openMotor();
    if (!motor) return 0;
    const HRESULT hr = ms > 0 ? motor->Vibrate(int64_t(ms > 5000 ? 5000 : ms) * 10000) : ms == 0 ? motor->Cancel() : S_OK;
    static std::atomic<bool> said{false};
    if (FAILED(hr) && !said.exchange(true)) shellLog::write(format("system: the phone's vibration refused (0x%08X)", unsigned(hr)));
    return 1;
}

bool launchAppThunk(void*, const char* package, const char* activity) {
    const std::string p = package ? package : "", a = activity ? activity : "";
    if (p.empty()) return false;
    // (its process started with no window for another app's request, while it still runs, ended first: player/PlayService.h)
    std::thread([p, a] {
        playService::waitForHeadlessEnd(p);
        onUi([p, a] { launch(p, a); });
    }).detach();
    return true;
}

/*
 * The user's "Restart now" (folderAdded): Windows ends this process as it restarts the package (RequestRestartAsync), and
 * what the app wrote into its shared mappings of files would end with it (megler_settle_files: they hold it, not the files,
 * until the app's end) -- so the app is stopped first and its databases and files settled, as PlayService's endProcess does
 * before it asks the same; and where Windows waits for this process to end (RestartPending), it ends.
 */
void restartForAddedFolder(const std::string& package) {
    session::stop();
    for (int i = 0; i < 60; i++) {
        const auto state = session::snapshot().state;
        if (state != session::State::running && state != session::State::starting) break;
        std::this_thread::sleep_for(std::chrono::milliseconds(50));
    }
    if (!megler_settle_databases(2000)) shellLog::write("picker: a database was still locked as Megler restarted");
    megler_settle_files();
    const auto why = startAgain(package);
    if (!why.empty()) {
        shellLog::write("picker: restart failed: " + why);
        return;
    }
    shellLog::write("picker: Megler restarts for the folder added; this process ends");
    shellLog::flush();
    try {
        winrt::Windows::ApplicationModel::Core::CoreApplication::Exit();
    } catch (...) {
    }
}

/*
 * A folder picked for the running app was added for its next start (pickerHost::setFolderAdded; issue #118). Only links given
 * to the running app can answer a tree request: the user is told before the request is answered as failed, so that the
 * app's own error cannot hide the reason, and where Windows can restart the package (RequestRestartAsync, a PC's) may ask for
 * that, made once the request is answered. Off the UI thread: askUser waits for it.
 */
void folderAdded(const std::function<void()>& answer) {
    const auto package = runningPackage();
    bool canRestart = false;
    try {
        canRestart = !package.empty() && winrt::Windows::Foundation::Metadata::ApiInformation::IsMethodPresent(
            L"Windows.ApplicationModel.Core.CoreApplication", L"RequestRestartAsync");
    } catch (const hresult_error&) {
    }
    std::vector<std::string> buttons{i18n::t("common.ok")};
    if (canRestart) buttons.push_back(i18n::t("picker.folder.restart"));
    const bool restart = askUser(i18n::t("picker.folder.added"), i18n::t("picker.folder.reopen"), buttons) == 1 && canRestart &&
                         runningPackage() == package;
    answer();
    if (restart) restartForAddedFolder(package);
}

} // namespace

void attach(Hooks hooks) {
    std::lock_guard<std::mutex> lock(gMutex);
    gDispatcher = winrt::Windows::UI::Core::CoreWindow::GetForCurrentThread().Dispatcher();
    gHooks = std::move(hooks);
    pickerHost::attach(gDispatcher);
    // A folder picked for an app (ACTION_OPEN_DOCUMENT_TREE) is found among the links the running app has, or added as one
    // for its next start. Only the links its layer was given: one added since this start is not in the app's storage yet,
    // and a tree of it was a path that led nowhere -- PPSSPP's write test failed in it on a phone, and on a PC it led into
    // the layer's own folder of the same name (issue #108). Such a folder, picked again, is not added twice.
    pickerHost::setStorage(
        [] {
            std::vector<pickerHost::LinkedFolder> l;
            for (const StorageHost::Link& link : StorageHost::shared().linksGiven())
                if (link.answers && !link.path.empty()) l.push_back({link.name, widen(link.path)});
            return l;
        },
        [](winrt::Windows::Storage::StorageFolder const& folder) {
            std::vector<pickerHost::LinkedFolder> added;
            for (const StorageHost::Link& link : StorageHost::shared().links())
                if (!link.path.empty()) added.push_back({link.name, widen(link.path)});
            const std::string already = pickerHost::pathInStorage(std::wstring(folder.Path()), added);
            if (!already.empty()) {
                shellLog::write("picker: the folder picked is /sdcard/" + already + ", added since the app started: apps have it from their next start");
                return already;
            }
            const std::string name = StorageHost::shared().nameForPicked(narrow(std::wstring(folder.Name())));
            if (name.empty()) return std::string();
            const std::string why = StorageHost::shared().add(folder, name);
            if (!why.empty()) shellLog::write("picker: the folder picked could not be added to Android's storage: " + why);
            return why.empty() ? name : std::string();
        });
    pickerHost::setSaved([](winrt::Windows::Storage::StorageFile const& file, std::string& why) { return StorageHost::shared().keepSaved(file, why); });
    pickerHost::setFolderAdded([](std::function<void()> answer) { folderAdded(answer); });
}

megler_system_host callbacks() {
    megler_system_host host = {};
    host.open_url = &openUrlThunk;
    host.share_text = &shareTextThunk;
    host.share = &shareThunk;
    host.open_file = &openFileThunk;
    host.set_wallpaper = &setWallpaperThunk;
    host.save_tone = &saveToneThunk;
    host.can_open = &canOpenThunk;
    host.add_event = &addEventThunk;
    host.look_at_battery = [](void*) { phoneState::lookAtBattery(); };
    host.install_apk = &installApkThunk;
    host.install_folder = &installFolderThunk;
    host.launch_app = &launchAppThunk;
    host.uninstall_app = &uninstallAppThunk;
    host.permission = &permissionHost::thunk;
    host.pick = &pickerHost::thunk;
    host.open_saved = &StorageHost::openSavedThunk;
    host.remove_saved = &StorageHost::removeSavedThunk;
    host.adb_key = &adbKeyThunk;
    host.background_app = &backgroundAppThunk;
    host.vibrate = &vibrateThunk;
    host.pointer = [](void*, int shape) { inputDevices::pointerWanted(shape); };
    return host;
}

void setRunningApp(const std::string& label, const std::string& package) {
    std::lock_guard<std::mutex> lock(gMutex);
    gLabel = label.empty() ? std::string("The app") : label;
    gPackage = package;
}

std::string runningLabel() {
    std::lock_guard<std::mutex> lock(gMutex);
    return gLabel;
}

std::string runningPackage() {
    std::lock_guard<std::mutex> lock(gMutex);
    return gPackage;
}

int askUser(const std::string& title, const std::string& message, const std::vector<std::string>& buttons) {
    struct State {
        std::mutex mutex;
        std::condition_variable cv;
        bool done = false;
        int button = -1;
    };
    auto state = std::make_shared<State>();
    {
        std::lock_guard<std::mutex> lock(gMutex);
        if (!gDispatcher || !gHooks.ask) return -1;
    }
    onUi([state, title, message, buttons] {
        auto finish = [state](int button) {
            std::lock_guard<std::mutex> lock(state->mutex);
            state->button = button;
            state->done = true;
            state->cv.notify_all();
        };
        if (auto h = hooks(); h.ask) h.ask(title, message, buttons, finish);
        else finish(-1);
    });
    std::unique_lock<std::mutex> lock(state->mutex);
    if (!state->cv.wait_for(lock, std::chrono::minutes(10), [&state] { return state->done; })) {
        shellLog::write("system: no answer to \"" + title + "\" within ten minutes: taken as put away");
        return -1;
    }
    return state->button;
}

std::wstring meglerFamilyName() { return appPackage::meglerFamilyName(); }

bool handingOver() { return gHandingOver > 0; }

void openMegler(const std::wstring& what) { openIn(meglerFamilyName(), appPackage::linkScheme() + L":" + what, nullptr); }

namespace {

/// What startAgain waits for: the UI thread's answer.
struct Again {
    std::mutex mutex;
    std::condition_variable cv;
    bool done = false;
    std::string why;
};

void againDone(const std::shared_ptr<Again>& a, std::string why) {
    std::lock_guard<std::mutex> lock(a->mutex);
    a->why = std::move(why);
    a->done = true;
    a->cv.notify_all();
}

fire_and_forget againOnUi(std::shared_ptr<Again> a, std::string package) {
    using winrt::Windows::ApplicationModel::Core::AppRestartFailureReason;
    using winrt::Windows::ApplicationModel::Core::CoreApplication;
    std::string why;
    // Windows' own restart of the package, a PC's (Windows 10 1709 on): the process ends, and Windows starts the package anew,
    // with these arguments for its launch (App.cpp, OnLaunched).
    bool can = false;
    try {
        can = winrt::Windows::Foundation::Metadata::ApiInformation::IsMethodPresent(L"Windows.ApplicationModel.Core.CoreApplication", L"RequestRestartAsync");
    } catch (const hresult_error&) {
    }
    if (can) {
        try {
            const std::wstring arguments = appPackage::isSingleApp() ? std::wstring(L"megler-restart") : L"megler-restart:" + widen(package);
            const AppRestartFailureReason r = co_await CoreApplication::RequestRestartAsync(arguments);
            if (r == AppRestartFailureReason::RestartPending) {
                shellLog::write("system: Windows restarts the package once this process has ended (RequestRestartAsync)");
                againDone(a, std::string());
                co_return;
            }
            why = format("Windows refused to restart the package (RequestRestartAsync: %s)", r == AppRestartFailureReason::NotInForeground ? "not in the foreground"
                                                                                        : r == AppRestartFailureReason::InvalidUser ? "an invalid user"
                                                                                                                                    : "another reason");
        } catch (const hresult_error& e) {
            why = format("Windows could not restart the package (RequestRestartAsync, 0x%08X)", unsigned(e.code().value));
        }
    } else {
        why = "this Windows restarts no package (RequestRestartAsync came with Windows 10 1709)";
    }
    shellLog::write("system: " + why);
    // Megler's own package, for an app's own: it starts the app again once this process has let go of its file.
    if (!appPackage::isSingleApp()) {
        againDone(a, why + "; Megler runs one app each time it is opened, and has nothing to start it again with");
        co_return;
    }
    if (!relaunch::hold(appPackage::sharedFolder(), package)) {
        againDone(a, why + format("; the file that tells Megler when this process has ended could not be made (error %lu)", GetLastError()));
        co_return;
    }
    bool ok = false;
    try {
        LauncherOptions options;
        options.TargetApplicationPackageFamilyName(meglerFamilyName());
        ok = co_await Launcher::LaunchUriAsync(Uri(appPackage::linkScheme() + L":relaunch?package=" + escaped(package)), options);
    } catch (const hresult_error& e) {
        shellLog::write(format("system: Megler could not be opened to start the app again (0x%08X)", unsigned(e.code().value)));
    }
    if (ok) shellLog::write("system: Megler starts the app again once this process has ended (megler:relaunch)");
    againDone(a, ok ? std::string() : why + "; and Megler could not be opened to start it again");
}

} // namespace

std::string startAgain(const std::string& package) {
    CoreDispatcher d{nullptr};
    {
        std::lock_guard<std::mutex> lock(gMutex);
        d = gDispatcher;
    }
    if (!d) return "there is no window to ask Windows from";
    auto a = std::make_shared<Again>();
    if (d.HasThreadAccess()) {
        // (On the UI thread nothing can be waited for: asked, and the process may end before the answer.)
        againOnUi(a, package);
        return std::string();
    }
    d.RunAsync(CoreDispatcherPriority::High, [a, package] { againOnUi(a, package); });
    std::unique_lock<std::mutex> lock(a->mutex);
    if (!a->cv.wait_for(lock, std::chrono::seconds(5), [&a] { return a->done; })) return "no answer within five seconds";
    return a->why;
}

std::wstring appFamilyName(const std::string& package) {
    char identity[64];
    if (!megler_appx_app_identity(package.c_str(), identity, sizeof(identity))) return L"";
    return widen(identity) + L"_" + std::wstring(winrt::Windows::ApplicationModel::Package::Current().Id().PublisherId());
}

void launch(const std::string& package, const std::string& activity) {
    // The activity's class goes with it: microG's sign-in, which Play Store's AccountManager asks for, is not microG's launcher.
    const std::wstring uri = appPackage::linkScheme() + L":run?package=" + escaped(package) + (activity.empty() ? L"" : L"&activity=" + escaped(activity));
    const std::wstring own = appFamilyName(package);
    shellLog::write("system: starting " + package + (activity.empty() ? "" : "/" + activity));
    // Its own package first; without one, Megler, which plays it from its library.
    openInInstalled(own, uri, [package, uri](bool ok) {
        if (ok) return;
        if (appPackage::isSingleApp()) {
            openIn(meglerFamilyName(), uri, [package](bool started) {
                if (!started) cannotLaunch(package + " is not an app of the phone's own, and Megler could not be opened.");
            });
            return;
        }
        cannotLaunch(package + " runs in Megler only, which runs one app at a time. Install it as an app of the phone's own (its page "
                               "in the Library: Install), and a launcher can start it.");
    });
}

} // namespace megler::app::systemHost
