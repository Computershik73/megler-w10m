#include "pch.h"

#include "player/NotificationHost.h"

#include "player/AskedAhead.h"
#include "player/SystemHost.h"
#include "player/ToastXml.h"
#include "shell/AppPackage.h"
#include "shell/Files.h"
#include "shell/Platform.h"
#include "shell/ShellLog.h"
#include "shell/Strings.h"

#include <winrt/Windows.Data.Xml.Dom.h>
#include <winrt/Windows.Graphics.Imaging.h>
#include <winrt/Windows.System.Threading.h>
#include <winrt/Windows.UI.Notifications.h>

#include <atomic>
#include <chrono>
#include <deque>
#include <map>
#include <set>

namespace megler::app::notificationHost {

using namespace winrt;
using namespace winrt::Windows::UI::Notifications;
using winrt::Windows::ApplicationModel::Background::BackgroundExecutionManager;
using winrt::Windows::ApplicationModel::Background::BackgroundTaskBuilder;
using winrt::Windows::ApplicationModel::Background::BackgroundTaskRegistration;
using winrt::Windows::ApplicationModel::Background::ToastNotificationActionTrigger;
using winrt::Windows::Foundation::Collections::ValueSet;

namespace {

/// What the background task of the toasts' buttons is called, one in each package.
constexpr wchar_t taskName[] = L"MeglerNotificationAction";

struct Picture {
    std::vector<uint32_t> pixels; // 0xAARRGGBB, none when empty
    int width = 0, height = 0;
};
/// A megler_notification copied, with the app it is of.
struct Shown {
    toastXml::Words words;
    Picture icon, picture;
};

// ---- the work, in the order it came, on a thread of the pool's (the app's threads wait for none of it)

std::mutex gMutex; // the two below
std::deque<std::function<void()>> gQueue;
bool gDraining = false;

/// What was thrown, said (in a catch): a refusal of Windows', or, as C++/WinRT throws its E_OUTOFMEMORY too, no memory. One notification less, and no more
/// than that: the next is shown, and the app, whose call it may be, goes on.
void sayThrown() noexcept {
    try {
        throw;
    } catch (const hresult_error& e) {
        try {
            shellLog::write(format("notifications: refused by Windows (0x%08X %s)", unsigned(e.code().value), narrow(e.message()).c_str()));
        } catch (...) {
        }
    } catch (...) {
        try {
            shellLog::write("notifications: no memory for one");
        } catch (...) {
        }
    }
}

void drain() {
    for (;;) {
        std::function<void()> next;
        {
            std::lock_guard<std::mutex> lock(gMutex);
            if (gQueue.empty()) {
                gDraining = false;
                return;
            }
            next = std::move(gQueue.front());
            gQueue.pop_front();
        }
        try {
            next();
        } catch (...) {
            sayThrown();
        }
    }
}

void post(std::function<void()> work) {
    {
        std::lock_guard<std::mutex> lock(gMutex);
        gQueue.push_back(std::move(work));
        if (gDraining) return;
        gDraining = true;
    }
    try {
        winrt::Windows::System::Threading::ThreadPool::RunAsync([](auto&&) { drain(); });
    } catch (...) {
        std::lock_guard<std::mutex> lock(gMutex);
        gDraining = false; // (with the next one)
    }
}

// ---- only the thread that drains touches these

/// What is shown: its toast, whose events come only while it is held, and its pictures' files.
struct Kept {
    ToastNotification toast{nullptr};
    std::vector<std::wstring> files;
};
std::map<std::string, Kept> gKept;
bool gBegun = false, gTask = false;
unsigned gFiles = 0;

std::wstring folder() { return platform::localStateDirectory() + L"\\notifications"; }

/// The app's toasts, apart from those of the other apps Megler plays: sixteen digits, the most a group had before 10.0.15063.
std::wstring groupOf(const std::string& package) {
    uint64_t h = 0xcbf29ce484222325ull;
    for (unsigned char c : package) h = (h ^ c) * 0x100000001b3ull;
    return widen(format("%016llx", static_cast<unsigned long long>(h)));
}

/// A picture as a file of the package's, its address for a toast. A photo as a JPEG: before Windows 10 1709 a toast takes no
/// picture of more than 200 KB. A new name each time: Windows may read the old one's file after its toast is gone.
std::wstring pictureFile(const Picture& p, const std::string& key, bool photo, std::vector<std::wstring>& written) {
    using namespace winrt::Windows::Graphics::Imaging;
    using namespace winrt::Windows::Storage::Streams;
    if (p.pixels.empty()) return {};
    try {
        // 0xAARRGGBB in memory is the bytes B, G, R, A.
        std::vector<uint8_t> bytes(p.pixels.size() * 4);
        memcpy(bytes.data(), p.pixels.data(), bytes.size());
        InMemoryRandomAccessStream stream;
        BitmapEncoder encoder = BitmapEncoder::CreateAsync(photo ? BitmapEncoder::JpegEncoderId() : BitmapEncoder::PngEncoderId(), stream).get();
        encoder.SetPixelData(BitmapPixelFormat::Bgra8, photo ? BitmapAlphaMode::Ignore : BitmapAlphaMode::Straight, uint32_t(p.width), uint32_t(p.height), 96, 96, bytes);
        encoder.FlushAsync().get();
        const uint32_t size = uint32_t(stream.Size());
        DataReader reader(stream.GetInputStreamAt(0));
        reader.LoadAsync(size).get();
        std::string data(size, '\0');
        reader.ReadBytes({reinterpret_cast<uint8_t*>(data.data()), reinterpret_cast<uint8_t*>(data.data()) + size});
        const std::wstring name = widen(key + format("-%u-%u", unsigned(GetCurrentProcessId()), ++gFiles)) + (photo ? L".jpg" : L".png");
        if (!files::makeDirectories(folder()) || !files::write(folder() + L"\\" + name, data)) return {};
        written.push_back(folder() + L"\\" + name);
        return L"ms-appdata:///local/notifications/" + name;
    } catch (const hresult_error& e) {
        shellLog::write(format("notifications: a picture could not be written (0x%08X)", unsigned(e.code().value)));
        return {};
    }
}

/// The first toast of the process: the pictures of an earlier one's that are in the action centre no more go.
void begin() {
    if (gBegun) return;
    gBegun = true;
    std::set<std::wstring> there;
    try {
        for (ToastNotification const& t : ToastNotificationManager::History().GetHistory()) there.insert(std::wstring(t.Tag()));
    } catch (const hresult_error&) {
        return;
    }
    for (const std::wstring& name : files::list(folder(), L"*-*.*"))
        if (!there.count(name.substr(0, name.find(L'-')))) files::remove(folder() + L"\\" + name);
}

/// The background task by which a button without a page, and a reply, reach the app (backgroundActivated): in the app's own process,
/// with nothing in the manifest. Registered afresh once a process, as an updated package has to.
void registerTask() {
    if (gTask) return;
    gTask = true;
    const auto access = BackgroundExecutionManager::RequestAccessAsync().get();
    for (auto const& [id, task] : BackgroundTaskRegistration::AllTasks())
        if (task.Name() == taskName) task.Unregister(false);
    BackgroundTaskBuilder b;
    b.Name(taskName);
    b.SetTrigger(ToastNotificationActionTrigger());
    b.Register();
    shellLog::write(format("notifications: the background task of their buttons is registered (background access %d)", int(access)));
}

void removeFiles(const Kept& k) {
    for (const std::wstring& f : k.files) files::remove(f);
}

void showNow(const Shown& shown) {
    const toastXml::Words& n = shown.words;
    begin();
    for (const toastXml::Button& b : n.buttons)
        if (b.kind != MEGLER_NOTIFICATION_OPENS) {
            try {
                registerTask();
            } catch (const hresult_error& e) {
                shellLog::write(format("notifications: no background task for their buttons (0x%08X)", unsigned(e.code().value)));
            }
            break;
        }
    Kept made;
    const std::wstring icon = pictureFile(shown.icon, n.key, false, made.files), picture = pictureFile(shown.picture, n.key, true, made.files);
    winrt::Windows::Data::Xml::Dom::XmlDocument document;
    document.LoadXml(toastXml::make(n, icon, picture));
    made.toast = ToastNotification(document);
    made.toast.Tag(widen(n.key));
    made.toast.Group(groupOf(n.package));
    if (n.how & MEGLER_NOTIFICATION_QUIET) made.toast.SuppressPopup(true);
    if (n.untilMs > 0) made.toast.ExpirationTime(winrt::clock::from_time_t(time_t(n.untilMs / 1000)));
    made.toast.Dismissed([key = n.key](ToastNotification const&, ToastDismissedEventArgs const& e) {
        if (e.Reason() == ToastDismissalReason::UserCanceled) megler_notification_answer(key.c_str(), MEGLER_NOTIFICATION_PUT_AWAY, nullptr);
    });
    made.toast.Failed([](ToastNotification const&, ToastFailedEventArgs const& e) {
        shellLog::write(format("notifications: Windows did not show one (0x%08X)", unsigned(e.ErrorCode().value)));
    });
    ToastNotificationManager::CreateToastNotifier().Show(made.toast);
    Kept& kept = gKept[n.key];
    removeFiles(kept);
    kept = std::move(made);
}

void hideNow(const std::string& key, const std::string& package) {
    const auto found = gKept.find(key);
    if (found != gKept.end()) {
        const Kept k = found->second;
        gKept.erase(found);
        removeFiles(k);
        ToastNotificationManager::CreateToastNotifier().Hide(k.toast);
    }
    ToastNotificationManager::History().Remove(widen(key), groupOf(package));
}

// ---- the core's calls, on the app's threads

bool allowedNow() {
    try {
        return ToastNotificationManager::CreateToastNotifier().Setting() == NotificationSetting::Enabled;
    } catch (...) {
        return true; // (a package Windows has not seen a toast of yet has no setting either)
    }
}

AskedAhead<bool>& allowedAhead() {
    static AskedAhead<bool>* const a = new AskedAhead<bool>(); // (never destroyed: an app's thread may be asking as the process ends)
    return *a;
}

bool MEGLER_CB allowedThunk(void*) {
    if (const auto said = allowedAhead().take()) return *said;
    return allowedNow();
}

Picture pictureOf(const uint32_t* pixels, int width, int height) {
    Picture p;
    if (!pixels || width <= 0 || height <= 0) return p;
    p.pixels.assign(pixels, pixels + size_t(width) * size_t(height));
    p.width = width;
    p.height = height;
    return p;
}

void MEGLER_CB showThunk(void*, const megler_notification* n) try {
    auto s = std::make_shared<Shown>();
    toastXml::Words& w = s->words;
    w.package = systemHost::runningPackage();
    w.label = systemHost::runningLabel();
    w.ownPackage = appPackage::isSingleApp();
    w.key = n->key;
    w.title = n->title;
    w.text = n->text;
    w.sub = n->sub;
    w.how = n->how;
    w.whenMs = n->when_ms;
    w.untilMs = n->until_ms;
    for (int i = 0; i < n->button_count; ++i) w.buttons.push_back({n->buttons[i].number, n->buttons[i].kind, n->buttons[i].title, n->buttons[i].hint});
    s->icon = pictureOf(n->icon, n->icon_w, n->icon_h);
    s->picture = pictureOf(n->picture, n->picture_w, n->picture_h);
    post([s] { showNow(*s); });
} catch (...) {
    sayThrown();
}

void MEGLER_CB hideThunk(void*, const char* key) try {
    post([key = std::string(key), package = systemHost::runningPackage()] { hideNow(key, package); });
} catch (...) {
    sayThrown();
}

/// What a toast's arguments say was pressed, to the app where it runs here (`told`: it was, and works on it now); the Android package they name, empty
/// for none of ours.
std::string answered(const std::string& argument, ValueSet const& input, bool* told = nullptr) {
    const auto pressed = toastXml::pressed(argument);
    if (!pressed) return {};
    // An app that does not run, or only begins to: it opens the page once it does, where its framework kept it (megler.Notifications).
    const auto openLater = [&pressed] {
        if (pressed->what == MEGLER_NOTIFICATION_PRESSED) megler_start_activity((MEGLER_NOTIFICATION_PREFIX + pressed->key).c_str());
    };
    const std::string running = systemHost::runningPackage();
    if (pressed->package != running) {
        shellLog::write("notifications: one of " + pressed->package + " was pressed, which does not run here yet");
        // (Not where another app does: the page would be opened in that one, whose own notifications have the same keys.)
        if (running.empty()) openLater();
        return pressed->package;
    }
    std::string reply;
    bool typed = false;
    if (input) {
        if (const auto said = input.TryLookup(toastXml::field(pressed->what)).try_as<hstring>()) {
            reply = narrow(*said);
            typed = true;
        }
    }
    shellLog::write(format("notifications: %s%s", pressed->what == MEGLER_NOTIFICATION_PRESSED ? "one was pressed" : "a button of one was pressed", typed ? ", with a reply" : ""));
    const bool taken = megler_notification_answer(pressed->key.c_str(), pressed->what, typed ? reply.c_str() : nullptr);
    if (!taken) openLater();
    if (told) *told = taken;
    return pressed->package;
}

} // namespace

namespace {
/// A background task that goes on after its beginning, until it is let go of, once.
struct Held {
    winrt::Windows::ApplicationModel::Background::BackgroundTaskDeferral deferral{nullptr};
    std::atomic<bool> gone{false};
    void letGo() {
        if (!gone.exchange(true)) deferral.Complete();
    }
};
} // namespace

void prepare() {
    allowedAhead().ask([] { return allowedNow(); });
}

void forgetAhead() {
    allowedAhead().clear();
}

megler_notification_host callbacks() {
    megler_notification_host host = {};
    host.allowed = &allowedThunk;
    host.show = &showThunk;
    host.hide = &hideThunk;
    return host;
}

std::string activated(winrt::Windows::ApplicationModel::Activation::IActivatedEventArgs const& args) {
    const auto toast = args.try_as<winrt::Windows::ApplicationModel::Activation::ToastNotificationActivatedEventArgs>();
    return toast ? answered(narrow(toast.Argument()), toast.UserInput()) : std::string();
}

bool backgroundActivated(winrt::Windows::ApplicationModel::Background::IBackgroundTaskInstance const& task) {
    const auto pressed = task.TriggerDetails().try_as<ToastNotificationActionTriggerDetail>();
    if (!pressed) return false;
    // The process may have been a suspended one's, which runs again for this task and for as long as it lasts. What the app does with an answer -- its
    // receiver on its main thread, a reply on its way over the network -- comes after this has returned: the task is held for it, twenty of the thirty
    // seconds Windows gives one.
    auto held = std::make_shared<Held>();
    held->deferral = task.GetDeferral();
    task.Canceled([held](auto&&, auto&&) { held->letGo(); });
    bool told = false;
    try {
        answered(narrow(pressed.Argument()), pressed.UserInput(), &told);
        if (told) winrt::Windows::System::Threading::ThreadPoolTimer::CreateTimer([held](auto&&) { held->letGo(); }, std::chrono::seconds(20));
    } catch (...) {
        sayThrown();
        told = false;
    }
    if (!told) held->letGo();
    return true;
}

} // namespace megler::app::notificationHost
