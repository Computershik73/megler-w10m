// Free Up Space: what Megler can take away to make room, with what each thing takes, chosen by the user and confirmed before
// it goes. Android's Settings opens it from Storage's "Free up space" (megler:storage; megler.AppRunner), and Megler's own
// Settings from Apps' Storage.
//
// What is offered is shell/FreeSpace.h's -- old logs, files of apps not installed, what those left in the shared storage --,
// Megler's own packages in Pictures\Megler that are installed already (appPackage::installedMeglerPackages), and the apps'
// caches. Chosen when the page opens: the logs and the files of apps that are gone, which nobody made or downloaded. An
// app's data, and accounts, are not here at all: Clear Data is on the app's own page.
//
// An app's cache is in its own package, which nobody else can write in: the app's package is started out of sight to clear it
// (playService::settleStorage), one after another; where that cannot be, the cache goes when the app next starts, and the page
// says of which apps that is. The list of the installed packages is asked for again before anything goes, and
// separateApps::freeSpaceNow removes with it, while no package is being installed.
#include "pch.h"

#include "library/Library.h"
#include "player/PlayService.h"
#include "shell/AppPackage.h"
#include "shell/Files.h"
#include "shell/FreeSpace.h"
#include "shell/Platform.h"
#include "shell/ShellLog.h"
#include "shell/Strings.h"
#include "shell/Text.h"
#include "ui/AppShell.h"
#include "ui/SeparateApps.h"
#include "ui/Theme.h"

#include "megler.h"

#include <algorithm>
#include <mutex>
#include <set>

namespace megler::app::ui {

using i18n::plural;
using i18n::t;
using namespace winrt;
using namespace winrt::Windows::UI::Xaml;
using namespace winrt::Windows::UI::Xaml::Controls;

bool askClearCacheOf(const std::string& package) {
    bool asked = megler_ask_clear_cache(package.c_str());
    const std::wstring shared = appPackage::sharedFolder();
    // (Written in the shared folder too while Megler's own storage is not it: that is where the app's package looks.)
    if (!appPackage::meglersStorageShared() && !shared.empty()) {
        files::makeDirectories(shared + L"\\clear-cache");
        asked = files::write(shared + L"\\clear-cache\\" + widen(package), "") || asked;
    }
    return asked;
}

bool clearCacheNow(const std::string& package) {
    // An app that runs in Megler itself has its files here.
    if (separateApps::status(package).installed == separateApps::Installed::no) return megler_settle_storage(package.c_str(), nullptr);
    return playService::settleStorage(package);
}

namespace {

/// One thing on the page.
struct Row {
    enum class What { thing, packages, cache } what = What::thing;
    freeSpace::Thing thing;
    std::string package, title;   // a cache's app
    unsigned count = 0;           // packages: how many
    std::string names;            // ... and their files' names
    uint64_t bytes = 0;
    bool chosen = false;
    /// What it is told by when the page looks again.
    std::string key() const {
        return what == What::cache ? "cache " + package : what == What::packages ? "packages" : format("thing %d ", int(thing.kind)) + thing.package;
    }
};

struct Found {
    std::vector<Row> rows;
    unsigned unmeasured = 0;  // apps whose caches are not known: they have not run since they measure themselves
    bool listed = false;      // which apps are installed is known
};

freeSpace::Places places() { return {appPackage::sharedFolder(), platform::localStateDirectory()}; }

/// Everything measured. A worker thread.
Found lookNow() {
    Found f;
    const freeSpace::Phone phone = separateApps::phoneNow();
    f.listed = phone.listed;
    for (auto& thing : freeSpace::look(places(), phone)) {
        Row r;
        r.bytes = thing.bytes;
        r.chosen = freeSpace::chosenAtFirst(thing.kind);
        r.thing = std::move(thing);
        f.rows.push_back(std::move(r));
    }
    const appPackage::MeglerPackages packages = appPackage::installedMeglerPackages(false);
    if (!packages.names.empty()) {
        Row r;
        r.what = Row::What::packages;
        r.bytes = packages.bytes;
        r.count = unsigned(packages.names.size());
        for (size_t i = 0; i < packages.names.size() && i < 3; i++) r.names += (i ? ", " : "") + packages.names[i];
        if (packages.names.size() > 3) r.names += ", …";
        f.rows.push_back(std::move(r));
    }
    std::vector<Row> caches;
    std::set<std::string> had;
    for (const ApkEntry& e : Library::instance().entries()) {
        const std::string& package = e.report.package;
        if (package.empty() || !had.insert(package).second) continue;
        megler_storage_use use;
        const std::string apk = narrow(e.path);
        if (!megler_storage_used(package.c_str(), apk.c_str(), &use)) continue;
        if (!use.measured_ms && separateApps::status(package).installed == separateApps::Installed::yes) f.unmeasured++;
        if (!use.cache) continue;
        Row r;
        r.what = Row::What::cache;
        r.package = package;
        r.title = e.title();
        r.bytes = use.cache;
        caches.push_back(std::move(r));
    }
    std::sort(caches.begin(), caches.end(), [](const Row& a, const Row& b) { return a.bytes > b.bytes; });
    for (auto& r : caches) f.rows.push_back(std::move(r));
    return f;
}

std::string titleOf(const Row& r) {
    if (r.what == Row::What::cache) return r.title;
    if (r.what == Row::What::packages) return t("free.packages");
    switch (r.thing.kind) {
    case freeSpace::Kind::logs: return t("free.logs");
    case freeSpace::Kind::leftovers: return t("free.leftovers");
    default: return t("free.leftData", {{"app", r.thing.package}});
    }
}

std::string detailOf(const Row& r) {
    if (r.what == Row::What::cache) return std::string();
    if (r.what == Row::What::packages) return t("free.packages.detail", {{"names", r.names}});
    switch (r.thing.kind) {
    case freeSpace::Kind::logs: return t("free.logs.detail");
    case freeSpace::Kind::leftovers: return t("free.leftovers.detail");
    default: return t("free.leftData.detail");
    }
}

/// What the worker is at, for the page's line, and how it ended.
struct Progress {
    std::mutex mutex;
    std::string line;
    uint64_t freed = 0;
    unsigned failed = 0;
    std::vector<std::string> later;  // the apps whose caches go at their next start
    void say(std::string what) {
        std::lock_guard<std::mutex> lock(mutex);
        line = std::move(what);
    }
    std::string said() {
        std::lock_guard<std::mutex> lock(mutex);
        return line;
    }
};

class FreeSpaceScreen final : public Page {
public:
    using Page::Page;

    std::string title() override { return t("free.title"); }

    UIElement view() override {
        if (!view_) {
            host_ = ContentControl();
            host_.HorizontalContentAlignment(HorizontalAlignment::Stretch);
            view_ = scrollingPage(host_);
            rebuild();
            look();
        }
        return view_;
    }

    void refresh() override {
        if (!progress_ || !now_) return;
        const std::string said = progress_->said();
        if (said == shown_) return;
        shown_ = said;
        now_.Text(hs(said));
    }

private:
    std::weak_ptr<FreeSpaceScreen> weakThis() { return std::static_pointer_cast<FreeSpaceScreen>(shared_from_this()); }

    /// The list of the installed packages asked for, then everything measured: what the user had chosen stays chosen.
    void look() {
        looking_ = true;
        const std::weak_ptr<FreeSpaceScreen> weak = weakThis();
        separateApps::askList(shell_, [weak] {
            auto self = weak.lock();
            if (!self) return;
            auto found = std::make_shared<Found>();
            self->shell_.runInBackground([found] { *found = lookNow(); },
                                         [weak, found] {
                                             if (auto self = weak.lock()) self->looked(*found);
                                         });
        });
    }

    void looked(const Found& found) {
        std::map<std::string, bool> had;
        for (const Row& r : found_.rows) had[r.key()] = r.chosen;
        found_ = found;
        uint64_t all = 0;
        for (Row& r : found_.rows) {
            const auto it = had.find(r.key());
            if (it != had.end()) r.chosen = it->second;
            all += r.bytes;
        }
        looking_ = false;
        shellLog::write(format("free space: %zu things found, %s in all", found_.rows.size(), formattedByteCount(all).c_str()) +
                        (found_.listed ? "" : "; which apps are installed is not known: nothing of theirs is offered") +
                        (found_.unmeasured ? format("; %u apps have not measured themselves", found_.unmeasured) : std::string()));
        rebuild();
    }

    uint64_t chosenBytes() const {
        uint64_t n = 0;
        for (const Row& r : found_.rows)
            if (r.chosen) n += r.bytes;
        return n;
    }

    /// A row of a list of which several may be chosen, as Material's: a check box, the title and a line under it, the size.
    Grid checkRow(const std::string& title, const std::string& detail, const std::string& size, bool chosen) {
        const auto& p = palette();
        Grid row;
        for (int i = 0; i < 3; i++) {
            ColumnDefinition c;
            c.Width(i == 1 ? GridLengthHelper::FromValueAndType(1, GridUnitType::Star) : GridLengthHelper::Auto());
            row.ColumnDefinitions().Append(c);
        }
        Border box;
        box.Width(18);
        box.Height(18);
        box.CornerRadius(CornerRadiusHelper::FromUniformRadius(2));
        box.BorderThickness(ThicknessHelper::FromUniformLength(chosen ? 0 : 2));
        box.BorderBrush(brush(p.onSurfaceVariant));
        box.VerticalAlignment(VerticalAlignment::Center);
        box.Margin(ThicknessHelper::FromLengths(3, 0, 19, 0));
        if (chosen) {
            box.Background(brush(p.primary));
            box.Child(icon(glyphs::checkmark, 14, p.onPrimary));
        }
        row.Children().Append(box);
        auto titles = vstack(0);
        titles.VerticalAlignment(VerticalAlignment::Center);
        auto first = text(title, font::bodyLarge, weightNormal(), p.onSurface);
        first.TextWrapping(TextWrapping::Wrap);
        add(titles, first);
        if (!detail.empty()) {
            auto second = text(detail, font::bodyMedium, weightNormal(), p.onSurfaceVariant);
            second.TextWrapping(TextWrapping::Wrap);
            add(titles, second);
        }
        Grid::SetColumn(titles, 1);
        row.Children().Append(titles);
        auto takes = text(size, font::bodyMedium, weightNormal(), p.onSurfaceVariant);
        takes.VerticalAlignment(VerticalAlignment::Center);
        takes.Margin(ThicknessHelper::FromLengths(16, 0, 0, 0));
        Grid::SetColumn(takes, 2);
        row.Children().Append(takes);
        row.MinHeight(56);
        row.Padding(ThicknessHelper::FromLengths(16, 8, 24, 8));
        return row;
    }

    UIElement rowOf(size_t i) {
        const Row& r = found_.rows[i];
        const std::string title = titleOf(r);
        return button(checkRow(title, detailOf(r), formattedByteCount(r.bytes), r.chosen), [this, i] {
            if (i < found_.rows.size()) found_.rows[i].chosen = !found_.rows[i].chosen;
            rebuild();
        }, ButtonKind::plain, title);
    }

    /// A line of what is going on, with a bar over it.
    UIElement busyLine(const std::string& what) {
        const auto& p = palette();
        auto column = vstack(8);
        column.Margin(ThicknessHelper::FromLengths(0, 16, 0, 8));
        now_ = text(what, font::bodyMedium, weightNormal(), p.onSurface);
        now_.TextWrapping(TextWrapping::Wrap);
        shown_ = what;
        add(column, now_);
        ProgressBar bar;
        bar.IsIndeterminate(true);
        bar.Foreground(brush(p.primary));
        bar.Background(brush(p.secondaryContainer));
        add(column, bar);
        return column;
    }

    void rebuild() {
        if (!host_) return;
        const auto& p = palette();
        now_ = nullptr;
        auto column = vstack(0);
        column.Padding(ThicknessHelper::FromLengths(16, 0, 16, 24));
        const auto paragraph = [&](const std::string& words, Color color) {
            auto line = text(words, font::bodyMedium, weightNormal(), color);
            line.TextWrapping(TextWrapping::Wrap);
            line.Margin(ThicknessHelper::FromLengths(0, 8, 0, 8));
            add(column, line);
        };
        paragraph(t("free.intro"), p.onSurfaceVariant);
        if (!result_.empty()) paragraph(result_, p.primary);
        if (progress_) {
            add(column, busyLine(progress_->said()));
        } else if (looking_) {
            add(column, busyLine(t("free.looking")));
        } else {
            std::vector<UIElement> things, caches;
            uint64_t cacheBytes = 0;
            bool allCaches = true;
            for (size_t i = 0; i < found_.rows.size(); i++) {
                const Row& r = found_.rows[i];
                if (r.what != Row::What::cache) {
                    things.push_back(rowOf(i));
                    continue;
                }
                caches.push_back(rowOf(i));
                cacheBytes += r.bytes;
                allCaches = allCaches && r.chosen;
            }
            if (things.empty()) things.push_back(listItem(t("free.nothing"), t("free.nothing.detail"), glyphs::checkmark));
            add(column, listSection(t("free.files"), things, found_.listed ? std::string() : t("free.unlisted")));
            if (caches.size() > 1)
                caches.insert(caches.begin(), button(checkRow(t("free.caches.all"), std::string(), formattedByteCount(cacheBytes), allCaches), [this, allCaches] {
                    for (Row& r : found_.rows)
                        if (r.what == Row::What::cache) r.chosen = !allCaches;
                    rebuild();
                }, ButtonKind::plain, t("free.caches.all")));
            if (!caches.empty() || found_.unmeasured) {
                if (caches.empty()) caches.push_back(listItem(t("free.caches.none"), t("free.nothing.detail")));
                add(column, listSection(t("free.caches"), caches,
                                        t("free.caches.footer") + (found_.unmeasured ? " " + plural("free.unmeasured", int(found_.unmeasured)) : std::string())));
            }
            const uint64_t chosen = chosenBytes();
            auto go = primaryButton(chosen ? t("free.button", {{"size", formattedByteCount(chosen)}}) : t("free.choose"), glyphs::trash, [this] { confirm(); });
            go.IsEnabled(chosen > 0);
            go.Margin(ThicknessHelper::FromLengths(0, 16, 0, 0));
            add(column, go);
        }
#if !defined(MEGLER_XBOX)
        // What is not Megler's: Windows' own storage settings (a phone's other apps, its temporary files).
        add(column, listSection(t("free.more"), {button(listItem(t("free.windows"), t("free.windows.detail"), glyphs::openExternal), [] {
            winrt::Windows::System::Launcher::LaunchUriAsync(winrt::Windows::Foundation::Uri(L"ms-settings:storagesense"));
        }, ButtonKind::plain, t("free.windows"))}));
#endif
        host_.Content(column);
    }

    void confirm() {
        std::string what;
        unsigned caches = 0;
        for (const Row& r : found_.rows) {
            if (!r.chosen) continue;
            if (r.what == Row::What::cache) caches++;
            else what += "\n• " + titleOf(r) + " — " + formattedByteCount(r.bytes);
        }
        uint64_t cacheBytes = 0;
        for (const Row& r : found_.rows)
            if (r.chosen && r.what == Row::What::cache) cacheBytes += r.bytes;
        if (caches) what += "\n• " + plural("free.confirm.caches", int(caches)) + " — " + formattedByteCount(cacheBytes);
        const std::weak_ptr<FreeSpaceScreen> weak = weakThis();
        shell_.confirm(t("free.confirm.title", {{"size", formattedByteCount(chosenBytes())}}), t("free.confirm.message") + what, t("free.confirm.button"), true, [weak] {
            if (auto self = weak.lock()) self->go();
        });
    }

    /// The chosen things removed, with the list of the installed packages asked for again first.
    void go() {
        if (progress_) return;
        auto chosen = std::make_shared<std::vector<Row>>();
        for (const Row& r : found_.rows)
            if (r.chosen) chosen->push_back(r);
        if (chosen->empty()) return;
        progress_ = std::make_shared<Progress>();
        progress_->say(t("free.working"));
        result_.clear();
        rebuild();
        const std::weak_ptr<FreeSpaceScreen> weak = weakThis();
        const auto progress = progress_;
        separateApps::askList(shell_, [weak, chosen, progress] {
            auto self = weak.lock();
            if (!self) return;
            self->shell_.runInBackground([chosen, progress] { work(*chosen, *progress); },
                                         [weak] {
                                             if (auto self = weak.lock()) self->done();
                                         });
        });
    }

    static void work(const std::vector<Row>& chosen, Progress& progress) {
        std::vector<freeSpace::Thing> things;
        for (const Row& r : chosen)
            if (r.what == Row::What::thing) things.push_back(r.thing);
        uint64_t freed = 0;
        unsigned failed = 0;
        if (!things.empty()) {
            const freeSpace::Removed removed = separateApps::freeSpaceNow(things, places());
            freed += removed.bytes;
            failed += removed.failed;
        }
        std::vector<std::string> later;
        for (const Row& r : chosen) {
            if (r.what == Row::What::packages) {
                const appPackage::MeglerPackages gone = appPackage::installedMeglerPackages(true);
                freed += gone.bytes;
                failed += gone.failed;
            }
            if (r.what != Row::What::cache) continue;
            progress.say(t("free.clearing", {{"app", r.title}}));
            const bool asked = askClearCacheOf(r.package), cleared = asked && clearCacheNow(r.package);
            shellLog::write("free space: the cache of " + r.package + " (" + formattedByteCount(r.bytes) + ")" +
                            (cleared ? " cleared" : asked ? " goes when the app next starts" : " could not be asked to be cleared"));
            megler_storage_use use;
            if (cleared) freed += megler_storage_used(r.package.c_str(), nullptr, &use) && use.cache < r.bytes ? r.bytes - use.cache : 0;
            else if (asked) later.push_back(r.title);
            else failed++;
        }
        shellLog::write("free space: " + formattedByteCount(freed) + " freed" + (failed ? format(", %u could not be removed", failed) : std::string()) +
                        (later.empty() ? std::string() : format("; %zu caches go when their apps next start", later.size())));
        std::lock_guard<std::mutex> lock(progress.mutex);
        progress.freed = freed;
        progress.failed = failed;
        progress.later = std::move(later);
    }

    void done() {
        const auto progress = progress_;
        progress_ = nullptr;
        if (!progress) return;
        result_ = t("free.done", {{"size", formattedByteCount(progress->freed)}});
        if (!progress->later.empty()) {
            std::string names;
            for (const std::string& n : progress->later) names += (names.empty() ? "" : ", ") + n;
            result_ += " " + t("free.later", {{"apps", names}});
        }
        if (progress->failed) result_ += " " + plural("free.failed", int(progress->failed));
        for (Row& r : found_.rows) r.chosen = false;
        looking_ = true;
        rebuild();
        look();
    }

    Found found_;
    bool looking_ = false;
    std::string result_, shown_;
    std::shared_ptr<Progress> progress_;  // while something is being removed
    TextBlock now_{nullptr};
    ContentControl host_{nullptr};
    UIElement view_{nullptr};
};

} // namespace

std::shared_ptr<Page> makeFreeSpaceScreen(AppShell& shell) { return std::make_shared<FreeSpaceScreen>(shell); }

} // namespace megler::app::ui
