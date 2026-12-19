// One app: what megler_apk_report says about its APK -- what it is, which
// engine drives it, its native libraries and what they need -- and what to do
// with it: install it as an app of the phone's own, update or uninstall it
// (ui/SeparateApps.h), its own settings, its permissions (ui/PermissionsScreen.cpp),
// clear its cache or its data, and Remove. Megler runs an app itself only in an
// auto run (auto/AutoRun.h).
#include "pch.h"

#include "megler.h"

#include "library/Library.h"
#include "player/PermissionHost.h"
#include "player/Session.h"
#include "shell/AppPackage.h"
#include "shell/Arm64Runtime.h"
#include "shell/Files.h"
#include "shell/PickedFile.h"
#include "shell/Platform.h"
#include "shell/Report.h"
#include "shell/ReportText.h"
#include "shell/ShellLog.h"
#include "shell/Strings.h"
#include "ui/AppShell.h"
#include "ui/Components.h"
#include "ui/ReportScreen.h"
#include "ui/SeparateApps.h"

#include <atomic>
#include <winrt/Windows.ApplicationModel.DataTransfer.h>
#include <winrt/Windows.Data.Json.h>
#include <winrt/Windows.Storage.Pickers.h>

namespace megler::app::ui {

using namespace winrt;
using namespace winrt::Windows::UI::Xaml;
using namespace winrt::Windows::UI::Xaml::Controls;

namespace {

std::string joined(const std::vector<std::string>& items, const char* separator) {
    std::string out;
    for (const auto& item : items) out += (out.empty() ? "" : separator) + item;
    return out;
}

/// A library's row: its name, then its size, how its code is encoded, what
/// it imports that the layer lacks, and what it needs.
UIElement libraryRow(const ApkLibrary& library) {
    const auto& p = palette();
    auto column = vstack(2);
    column.Padding(ThicknessHelper::FromLengths(16, 12, 24, 12));
    add(column, monospace(library.name, font::bodyMedium, p.onSurface));
    std::string facts = formattedByteCount(library.size);
    if (library.thumbFunctions || library.armFunctions)
        facts += format(" · %d Thumb, %d ARM functions", library.thumbFunctions, library.armFunctions);
    add(column, text(facts, font::caption, weightNormal(), p.secondaryLabel));
    if (library.missingImports > 0)
        add(column, text(format("%d imports the layer doesn't have yet", library.missingImports), font::caption, weightMedium(),
                         p.orange));
    if (!library.needs.empty())
        add(column, text("needs " + joined(library.needs, ", "), font::caption, weightNormal(), p.tertiaryLabel));
    return column;
}

/// How far Install Data from ZIP is: the bytes written of all the files it writes (megler_data_zip_install's progress).
struct DataZipProgress {
    std::atomic<uint64_t> done{0}, total{0};
    std::atomic<bool> finished{false};
    static void MEGLER_CB moved(void* user, uint64_t done, uint64_t total) {
        auto* p = static_cast<DataZipProgress*>(user);
        p->total = total;
        p->done = done;
    }
};

/*
 * Install Data from ZIP: a ZIP of the app's data the user picks (a game's OBB and its files in Android/data, as sites hand
 * them out apart from the APK) written into the app's own part of Android's storage (megler_data_zip_install says what goes
 * where). That is the shared folder's when the app is installed as an app of the phone's own and Megler's storage is not
 * the shared folder already, else Megler's own. The ZIP is read where it is (shell/PickedFile.h), off the UI thread.
 */
/// toSdcard: Install ZIP to SD Card -- the ZIP as it is into /sdcard, the shared storage (megler_sdcard_zip_install).
/// Where an app's data goes (its own part of the storage, or the shared /sdcard): the shared folder's when the app is installed
/// apart or Megler's storage is there already, else Megler's LocalState.
std::wstring dataRoot(const std::string& package) {
    const bool separate = separateApps::status(package).installed == separateApps::Installed::yes;
    const std::wstring shared = appPackage::sharedFolder();
    return !shared.empty() && (separate || appPackage::meglersStorageShared()) ? shared : platform::localStateDirectory();
}

/// A Gameloft game's data folder on the SD card, where it looks for its files (com.gameloft.android.ANMP.Gloft<code>:
/// gameloft/games/<code>/main); empty for any other app.
std::string suggestedSdcardFolder(const std::string& package) {
    static const std::string gameloft = "com.gameloft.android.ANMP.Gloft";
    if (package.compare(0, gameloft.size(), gameloft) || package.size() == gameloft.size()) return {};
    return "gameloft/games/" + package.substr(gameloft.size()) + "/main";
}

winrt::fire_and_forget installDataZip(AppShell* shell, std::string package, std::string title, bool toSdcard = false,
                                      std::string subdir = {}) {
    using namespace winrt::Windows::Storage;
    using namespace winrt::Windows::Storage::Pickers;
    StorageFile file{nullptr};
    try {
        FileOpenPicker picker;
        picker.ViewMode(PickerViewMode::List);
        picker.SuggestedStartLocation(PickerLocationId::Downloads);
        picker.FileTypeFilter().Append(L".zip");
        file = co_await picker.PickSingleFileAsync();
    } catch (const hresult_error& e) {
        shellLog::write("app page: data zip: the picker failed: " + narrow(e.message()));
    }
    if (!file) co_return;
    // The separate app's storage is the shared folder's; so is Megler's own once it was moved there (shell/Platform.cpp gives the
    // core that folder then). Only a Megler whose storage is still its LocalState, for an app not installed apart, writes there.
    const bool separate = separateApps::status(package).installed == separateApps::Installed::yes;
    const std::wstring root = dataRoot(package);
    const std::string name = narrow(file.Name());
    shellLog::write("app page: data zip " + name + " for " + package + ", into " + narrow(root) + (separate ? " (the separate app's)" : ""));
    // A dialog with a bar of how far it is, which closes itself when the files are written; the answer follows it
    // (dialogWhenFree waits for it to go). Hide leaves the work going on.
    auto state = std::make_shared<DataZipProgress>();
    AppShell::DialogSpec spec;
    spec.title = "Installing Data";
    spec.message = name + " is being written into " + (toSdcard ? "/sdcard/" + subdir : title + "'s storage") + ".";
    spec.buttons = {"Hide"};
    spec.live = [state](AppShell::DialogSpec::Live& live) {
        if (state->finished) return false;
        const uint64_t done = state->done, total = state->total;
        if (!total) {
            live.text = "Reading the ZIP file…";
            live.fraction = -1;
        } else {
            live.fraction = double(done) / double(total);
            live.text = format("%d%% · %s of %s", int(live.fraction * 100), formattedByteCount(done).c_str(),
                               formattedByteCount(total).c_str());
        }
        return true;
    };
    shell->dialog(std::move(spec), [](int, std::string) {});
    co_await winrt::resume_background();
    std::string error, done;
    try {
        // (A name of its own for each: the core finds a picked file by that name, and another install started meanwhile
        // from the page, which Hide lets the user go back to, would have taken this one's and then let go of it.)
        static std::atomic<int> installs{0};
        PickedFile picked(file, platform::localStateDirectory() + L"\\data-zip-" + std::to_wstring(++installs) + L".picked");
        if (!picked.ok()) {
            error = "Windows didn't let Megler read the file where it is.";
        } else {
            std::string answer;
            char* json = toSdcard ? megler_sdcard_zip_install(narrow(picked.path()).c_str(), narrow(root).c_str(), package.c_str(),
                                                              subdir.c_str(), &DataZipProgress::moved, state.get())
                                  : megler_data_zip_install(narrow(picked.path()).c_str(), narrow(root).c_str(), package.c_str(),
                                                            &DataZipProgress::moved, state.get());
            if (json) {
                answer = json;
                megler_free(json);
            }
            winrt::Windows::Data::Json::JsonObject o{nullptr};
            if (!winrt::Windows::Data::Json::JsonObject::TryParse(hs(answer), o) || !o || !o.HasKey(L"ok"))
                error = "The ZIP file could not be read.";
            else if (!o.GetNamedBoolean(L"ok", false))
                error = narrow(o.GetNamedString(L"error", L"The ZIP file could not be read."));
            else if (toSdcard)
                done = format("%d files (%s) are in /sdcard/%s now. Remove from SD Card on this page takes them away again.",
                              int(o.GetNamedNumber(L"files", 0)), formattedByteCount(uint64_t(o.GetNamedNumber(L"bytes", 0))).c_str(),
                              subdir.c_str());
            else
                done = format("%d files (%s), %d of them expansion files, are in %s's storage now.", int(o.GetNamedNumber(L"files", 0)),
                              formattedByteCount(uint64_t(o.GetNamedNumber(L"bytes", 0))).c_str(), int(o.GetNamedNumber(L"obbs", 0)),
                              title.c_str());
        }
    } catch (const hresult_error& e) {
        error = narrow(e.message());
    }
    shellLog::write("app page: data zip " + name + ": " + (error.empty() ? done : "failed: " + error));
    state->finished = true;
    shell->runOnUiThread([shell, error, done] {
        AppShell::DialogSpec answer;
        answer.title = error.empty() ? "Data Installed" : "Couldn't Install the Data";
        answer.message = error.empty() ? done : error;
        answer.buttons = {"OK"};
        shell->dialogWhenFree(std::move(answer), [](int, std::string) {});
    });
}

/// Remove from SD Card: the folders Install ZIP to SD Card wrote into for the app (megler_sdcard_installed), shown with what
/// they hold, and taken away once the user says so. Off the UI thread both times: they are walked.
void removeSdcardFolders(AppShell* shell, std::string package, std::string title) {
    const std::string root = narrow(dataRoot(package));
    shell->runInBackground([shell, root, package, title] {
        std::string answer;
        if (char* json = megler_sdcard_installed(root.c_str(), package.c_str(), false)) {
            answer = json;
            megler_free(json);
        }
        shell->runOnUiThread([shell, root, package, title, answer] {
            winrt::Windows::Data::Json::JsonObject o{nullptr};
            if (!winrt::Windows::Data::Json::JsonObject::TryParse(hs(answer), o) || !o || !o.HasKey(L"folders") ||
                o.GetNamedArray(L"folders").Size() == 0) {
                shell->alert("Nothing on the SD Card", "Install ZIP to SD Card has put nothing there for " + title + ".");
                return;
            }
            std::string list;
            for (auto const& v : o.GetNamedArray(L"folders")) {
                const auto f = v.GetObject();
                list += format("\n/sdcard/%s: %d files, %s", narrow(f.GetNamedString(L"path", L"")).c_str(), int(f.GetNamedNumber(L"files", 0)),
                               formattedByteCount(uint64_t(f.GetNamedNumber(L"bytes", 0))).c_str());
            }
            shell->confirm("Remove " + title + "'s files from the SD card?",
                           "What Install ZIP to SD Card put there for it is deleted, for every app:" + list +
                               "\n\nIf " + title + " is open now, close it first.",
                           "Remove", true, [shell, root, package, title] {
                               shell->runInBackground([shell, root, package, title] {
                                   std::string done;
                                   if (char* json = megler_sdcard_installed(root.c_str(), package.c_str(), true)) {
                                       done = json;
                                       megler_free(json);
                                   }
                                   winrt::Windows::Data::Json::JsonObject r{nullptr};
                                   const bool parsed = winrt::Windows::Data::Json::JsonObject::TryParse(hs(done), r) && r;
                                   const int files = parsed ? int(r.GetNamedNumber(L"files", 0)) : 0, failed = parsed ? int(r.GetNamedNumber(L"failed", 0)) : 1;
                                   const uint64_t bytes = parsed ? uint64_t(r.GetNamedNumber(L"bytes", 0)) : 0;
                                   shellLog::write(format("app page: %s's files on the SD card removed: %d files, %d not", package.c_str(), files, failed));
                                   shell->runOnUiThread([shell, files, failed, bytes] {
                                       if (!failed)
                                           shell->alert("Removed", format("%d files (%s) are gone from the SD card.", files, formattedByteCount(bytes).c_str()));
                                       else
                                           shell->alert("Partly Removed", format("%d files or folders could not be removed; the rest are gone.", failed));
                                   });
                               });
                           });
        });
    });
}

class AppDetailScreen final : public Page {
public:
    AppDetailScreen(AppShell& shell, std::string apkId) : Page(shell), id_(std::move(apkId)) {}

    std::string title() override {
        const auto entry = Library::instance().find(id_);
        return entry ? entry->title() : "App";
    }

    UIElement view() override {
        if (view_) return view_;
        host_ = ContentControl();
        host_.HorizontalContentAlignment(HorizontalAlignment::Stretch);
        view_ = scrollingPage(host_);
        return view_;
    }

    void appeared() override { separateApps::refresh(shell_); }

    void refresh() override {
        // Rebuilt when the library changes (the report arriving) or what is known of the app on the phone does.
        const unsigned generation = Library::instance().generation(), phone = separateApps::generation();
        if (generation == generation_ && phone == phoneGeneration_) return;
        generation_ = generation;
        phoneGeneration_ = phone;
        rebuild();
    }

private:
    void rebuild() {
        const auto& p = palette();
        const auto found = Library::instance().find(id_);
        if (!found) {
            auto gone = contentUnavailable(glyphs::box, "Removed", "This app is no longer in the library.");
            gone.Margin(ThicknessHelper::FromLengths(16, 64, 16, 0));
            host_.Content(gone);
            return;
        }
        const ApkEntry& entry = *found;
        const ApkReport& r = entry.report;
        const bool translated = arm64Runtime::canRun(entry);
        auto column = vstack(0);
        column.Padding(ThicknessHelper::FromLengths(16, 8, 16, 24));

        // The app as a store's page has it: its icon, its name in headline small, its package and its state under it.
        Grid header;
        ColumnDefinition c0, c1;
        c0.Width(GridLengthHelper::Auto());
        c1.Width(GridLengthHelper::FromValueAndType(1, GridUnitType::Star));
        header.ColumnDefinitions().Append(c0);
        header.ColumnDefinitions().Append(c1);
        header.Children().Append(apkIcon(entry, 72));
        auto names = vstack(4);
        names.VerticalAlignment(VerticalAlignment::Center);
        names.Margin(ThicknessHelper::FromLengths(16, 0, 0, 0));
        add(names, text(entry.title(), font::headlineSmall, weightNormal(), p.onSurface));
        if (!r.package.empty()) {
            auto package = text(r.package, font::bodyMedium, weightNormal(), p.onSurfaceVariant);
            package.TextWrapping(TextWrapping::NoWrap);
            package.TextTrimming(TextTrimming::CharacterEllipsis);
            add(names, package);
        }
        if (translated)
            add(names, text("ARM64 translation (experimental)", font::bodyMedium, weightNormal(), p.onSurfaceVariant));
        else
            add(names, apkStatus(entry, font::bodyMedium));
        Grid::SetColumn(names, 1);
        header.Children().Append(names);
        header.Margin(ThicknessHelper::FromLengths(0, 8, 0, 16));
        add(column, header);

        if (auto warnings = platformWarnings()) add(column, warnings);

        if (translated) {
            auto play = textButton("Play", [this] {
                shell_.push(makePlayerScreen(shell_, id_));
            });
            play.HorizontalAlignment(HorizontalAlignment::Left);
            add(column, play);
        }

        if (!appPackage::isSingleApp() && entry.analysed && r.valid && r.ok) add(column, phoneSection(entry));

        if (entry.analysed && r.valid && r.ok) {
            std::vector<UIElement> facts;
            std::string version = r.versionName.empty() ? std::string("—") : r.versionName;
            if (r.versionCode) version += format(" (%lld)", (long long)r.versionCode);
            facts.push_back(labeledContent("Version", version));
            facts.push_back(labeledContent("ABI", r.abi.empty() ? std::string("none usable") : r.abi));
            if (r.abis.size() > 1 || (r.abis.size() == 1 && r.abis[0] != r.abi))
                facts.push_back(labeledContent("In the APK", joined(r.abis, ", ")));
            facts.push_back(labeledContent("Engine", r.engineName() + (r.supported ? "" : " (no driver yet)")));
            if (r.minSdk || r.targetSdk)
                facts.push_back(labeledContent("Android SDK", format("min %d, target %d", r.minSdk, r.targetSdk)));
            if (!r.activity.empty()) facts.push_back(labeledContent("Activity", r.activity, true));
            if (!r.nativeLibrary.empty()) facts.push_back(labeledContent("Native Library", r.nativeLibrary, true));
            // An app that came as a bundle: the splits it is run with, and what of the bundle was not kept.
            if (!r.splits.empty()) facts.push_back(labeledContent("Split APKs", joined(r.splits, ", "), true));
            if (!r.splitsLeftOut.empty()) facts.push_back(labeledContent("Left Out of the Bundle", joined(r.splitsLeftOut, ", "), true));
            facts.push_back(labeledContent("File", entry.id + (entry.splitsDir.empty() ? "" : format(" and %u splits", unsigned(r.splits.size()))) +
                                                       " · " + formattedByteCount(entry.size)));
            add(column, listSection("About", facts));

            if (!r.libraries.empty()) {
                std::vector<UIElement> rows;
                for (const auto& library : r.libraries) rows.push_back(libraryRow(library));
                add(column, listSection(format("Libraries (%s)", r.abi.empty() ? "none usable" : r.abi.c_str()), rows,
                                        "Imports the layer doesn't have yet are calls the app would make into nothing."));
            }
            if (!r.notes.empty()) {
                std::vector<UIElement> rows;
                for (const auto& note : r.notes) rows.push_back(listItem(note, "", glyphs::info));
                add(column, listSection("Notes", rows));
            }
        } else if (entry.analysed) {
            add(column, listSection("This APK Couldn't Be Read", {listItem(r.status(), "", glyphs::warning),
                                                                  labeledContent("File", entry.id + " · " + formattedByteCount(entry.size))}));
        }

        // Removing it: a destructive action, in the error colour.
        auto remove = outlinedButton("Remove from Library", glyphs::trash, [this] { askRemove(); });
        remove.Foreground(brush(p.error));
        remove.BorderBrush(brush(p.error));
        remove.HorizontalAlignment(HorizontalAlignment::Left);
        remove.Margin(ThicknessHelper::FromLengths(0, 16, 0, 0));
        // The copy of a running app is open in the core.
        remove.IsEnabled(session::snapshot().apkId != id_ || !session::spent());
        add(column, remove);
        auto note = text(std::string(!entry.installedPackage.empty() ? "Takes the app out of Megler's list."
                                     : entry.splitsDir.empty()          ? "Removes Megler's copy of the APK."
                                                                        : "Removes Megler's copy of the app's APKs.") +
                             " The app installed on the phone stays, but Megler can no longer update it; its files and saves stay too.",
                         font::bodySmall, weightNormal(), p.onSurfaceVariant);
        note.Margin(ThicknessHelper::FromLengths(0, 8, 0, 0));
        add(column, note);

        host_.Content(column);
    }

    /// The app as an app of the phone's own (ui/SeparateApps.h): whether it is installed and from which Megler; Install or
    /// Update (Material's filled button), its own settings (tonal), Uninstall (a text button in the error colour); and, when
    /// Windows's deployment engine did not install a package made, Windows's installer, and its certificate.
    UIElement phoneSection(const ApkEntry& entry) {
        const auto& p = palette();
        const ApkReport& r = entry.report;
        const separateApps::Status s = separateApps::status(r.package);
        auto column = vstack(12);

        std::string state;
        if (s.installed == separateApps::Installed::yes)
            state = !s.outdated ? "Installed on this phone, made by this Megler (" + s.version + ")."
                    // Its Graphics changed since its package was made (shell/Graphics.h): Mesa's DLLs go in, or out, with Update.
                    : s.graphics == separateApps::Graphics::addMesa
                        ? std::string("Installed. Its Graphics are Mesa's freedreno, and its package was made without Mesa's DLLs: Update makes "
                                      "it again with them (some 20 MB more). Until then it draws with ANGLE.")
                    : s.graphics == separateApps::Graphics::dropMesa
                        ? std::string("Installed. Its Graphics are ANGLE's, and its package still carries Mesa's freedreno: Update makes it "
                                      "again without it, some 20 MB smaller. It draws with ANGLE meanwhile.")
                        : "Installed, made by Megler " + s.version + ". This is Megler " + appPackage::meglerVersion() + ": Update makes it again with this one.";
        else if (s.installed == separateApps::Installed::no)
            state = "Not installed on this phone.";
        else
            state = separateApps::listProblem().empty() ? "Asking Windows whether it is installed…"
                                                        : "Megler can't tell whether it is installed: " + separateApps::listProblem();

        const std::string id = id_, package = r.package, title = entry.title();
        const bool installed = s.installed == separateApps::Installed::yes;
        // An APK that was the installed app's, which went (uninstalled elsewhere than here), is nowhere now.
        // (Gone from the library, deleted to make room, an installed app is still made again from its copy in the shared folder.)
        const bool apkThere = files::exists(entry.path) || (installed && appPackage::hasKeptCopy(package));
        auto buttons = hstack(8);
        auto install = primaryButton(installed ? (s.outdated ? "Update" : "Install Again") : "Install", installed ? glyphs::refresh : glyphs::download,
                                     [this, id] { separateApps::install(shell_, id); });
        install.IsEnabled(arm64Runtime::canPackage(entry) && apkThere && !s.queued);
        install.HorizontalAlignment(HorizontalAlignment::Left);
        add(buttons, install);
        auto settings = tonalButton("App Settings", glyphs::settings, [this, package, title] { shell_.push(makeAppSettingsScreen(shell_, package, title)); });
        settings.HorizontalAlignment(HorizontalAlignment::Left);
        settings.IsEnabled(!s.queued);
        add(buttons, settings);
        add(column, buttons);

        add(column, text(state, font::bodyMedium, weightNormal(), s.outdated ? p.orange : p.onSurfaceVariant));
        // How it works here, told to the Megler project with its log (ui/ReportScreen.h): once it is installed, and has run.
        if (installed && report::available() && !package.empty()) {
            auto reportRow = hstack(0);
            reportRow.Margin(ThicknessHelper::FromLengths(-12, -8, 0, 0));
            report::Subject subject;
            subject.package = package;
            subject.label = title;
            subject.versionName = r.versionName;
            subject.versionCode = r.versionCode;
            add(reportRow, textButton(reportText::t("app.report"), [this, subject] { shell_.push(makeReportScreen(shell_, subject)); }));
            add(column, reportRow);
        }
        const std::string step = opened_.empty() ? s.step : opened_;
        if (!step.empty()) {
            auto progress = vstack(8);
            add(progress, text(step, font::bodyMedium, weightNormal(), p.onSurface));
            if (s.queued) {
                ProgressBar bar;
                bar.IsIndeterminate(true);
                bar.Foreground(brush(p.primary));
                bar.Background(brush(p.secondaryContainer));
                add(progress, bar);
            }
            add(column, card(progress, 12, 16));
        }
        // Android's App info: its permissions (ui/PermissionsScreen.cpp), Clear cache and Clear storage -- the core clears the
        // app's cache or data when it next starts (megler_ask_clear_cache, megler_ask_clear_data). A row of their own: with
        // Uninstall they are wider than a phone.
        auto manage = hstack(0);
        manage.Margin(ThicknessHelper::FromLengths(-12, -4, 0, 0));
        if (!package.empty()) {
            add(manage, textButton("Permissions", [this, package, title] { shell_.push(makePermissionsScreen(shell_, package, title)); }));
            add(manage, textButton("Clear Cache", [this, package, title] {
                shell_.confirm("Clear " + title + "'s cache?",
                               "What it keeps in its cache folders (its cache and code_cache, and Android/data/" + package +
                                   "/cache) is deleted the next time it starts. Its files, settings, accounts and permissions stay.",
                               "Clear Cache", false, [this, package, title] { askClearCache(package, title); });
            }));
            add(manage, textButton("Clear Data", [this, package, title] {
                // (Google's own Play services keep the Google accounts' sign-in in their data, and the accounts go with it:
                // megler.Accounts. microG keeps it in the accounts themselves, which are not this data.)
                const std::string accounts = package != "com.google.android.gms" ? ""
                    : " With Google's own Play services (not microG) your Google accounts are signed in through this data: they "
                      "are removed with it, and you sign in again afterwards.";
                shell_.confirm("Clear " + title + "'s data?",
                               "Its private files, settings, databases and the accounts it keeps, and its Android/data folder, are deleted "
                               "the next time it starts; its Android/obb files stay. If the app is open now, close it first." + accounts,
                               "Clear Data", true, [this, package, title] { askClearData(package, title); });
            }, p.error));
        }
        if (manage.Children().Size()) add(column, manage);
        if (!package.empty()) {
            // The app's data from a ZIP file (installDataZip): a game's OBB, or its files in Android/data.
            auto data = hstack(0);
            data.Margin(ThicknessHelper::FromLengths(-12, -12, 0, 0));
            add(data, textButton("Install Data from ZIP", [this, package, title] {
                shell_.confirm("Install data for " + title + "?",
                               "Pick a ZIP file of the app's data. Its .obb files go to Android/obb/" + package +
                                   ", the rest to Android/data/" + package + "/files (a ZIP that has the Android/obb or Android/data "
                                   "folders, or the app's own folder, in it keeps them). Files already there are written over. If "
                                   "the app is open now, close it first.",
                               "Pick ZIP", false, [this, package, title] { installDataZip(&shell_, package, title); });
            }));
            // A ZIP as it is into /sdcard: data a game looks for outside its own folders (gameloft/games/<code>/main/...).
            add(column, data);
            // A ZIP into a folder of /sdcard (data a game looks for outside its own folders), and that folder taken away again.
            auto sdcard = hstack(0);
            sdcard.Margin(ThicknessHelper::FromLengths(-12, -12, 0, 0));
            add(sdcard, textButton("Install ZIP to SD Card", [this, package, title] {
                AppShell::DialogSpec spec;
                spec.title = "Install a ZIP to the SD card?";
                spec.message = "Its folders and files go into this folder of the SD card (/sdcard, shared by every app) as the ZIP has "
                               "them; empty: the top of it. Megler keeps the folder for Remove from SD Card. If " + title +
                               " is open now, close it first.";
                spec.field = true;
                spec.fieldText = suggestedSdcardFolder(package);
                spec.fieldPlaceholder = "gameloft/games/A9DM/main";
                spec.buttons = {"Cancel", "Pick ZIP"};
                shell_.dialog(std::move(spec), [this, package, title](int button, std::string folder) {
                    if (button != 1) return;
                    while (!folder.empty() && (folder.back() == '/' || folder.back() == ' ')) folder.pop_back();
                    while (!folder.empty() && (folder.front() == '/' || folder.front() == ' ')) folder.erase(0, 1);
                    installDataZip(&shell_, package, title, true, folder);
                });
            }));
            add(sdcard, textButton("Remove from SD Card", [this, package, title] { removeSdcardFolders(&shell_, package, title); }, p.error));
            add(column, sdcard);
        }
        // What its files take, as its own package last measured them (Megler cannot read that package's files).
        if (!package.empty()) {
            const AppStorageSizes sizes = appStorageSizes(package);
            if (!sizes.at.empty()) {
                auto storage = text("User data " + formattedByteCount(sizes.data) + ", cache " + formattedByteCount(sizes.cache) +
                                        ", as the app measured them " + sizes.at + " (its own Settings, Storage).",
                                    font::bodySmall, weightNormal(), p.onSurfaceVariant);
                storage.TextWrapping(TextWrapping::Wrap);
                storage.Margin(ThicknessHelper::FromLengths(0, -8, 0, 0));
                add(column, storage);
            }
        }
        auto more = hstack(0);
        more.Margin(ThicknessHelper::FromLengths(-12, -12, 0, 0));
        if (installed) {
            add(more, textButton("Uninstall", [this, package, title] {
                shell_.confirm("Uninstall " + title + "?",
                               "The app goes from the phone, with its private files. What it has in Android's storage stays in the shared folder, "
                               "and Megler keeps the APK: Install puts it back.",
                               "Uninstall", true, [this, package] { separateApps::uninstall(shell_, package); });
            }, p.error));
        }
        auto trust = hstack(0);
        trust.Margin(ThicknessHelper::FromLengths(-12, -12, 0, 0));
        // The package made, when the deployment engine did not install it: Windows's own installer, as a file manager opens a
        // package, and its certificate, which Windows has to trust (shell/AppPackage.h, untrustedCertificate). (Not on an Xbox,
        // which has no installer of packages for an app to hand one to: its Device Portal is all there is.) An installed app's
        // update that Windows refused is offered so too, as the Library's card of a refused install says: without it, the app
        // could be updated only after being uninstalled, with its private files.
#if !defined(MEGLER_XBOX)
        if (!s.made.appx.empty() && (!installed || s.outdated)) {
            const std::wstring appx = s.made.appx, certificate = s.made.certificate;
            add(more, textButton("Open the Package", [this, appx] { openFile(appx); }));
            if (platform::isMobile()) {
                add(more, textButton("Open the Certificate", [this, certificate] { openFile(certificate); }));
            } else {
                // Desktop Windows opens no certificate an app hands it ("Windows didn't open it"), and only an administrator
                // can make the machine trust one: the command that does, for PowerShell run as administrator, and the
                // certificate in File Explorer, where it opens with Install Certificate. (A row of their own: four buttons
                // are wider than Megler's window.)
                add(trust, textButton("Copy the Command", [this] { copyTrustCommand(); }));
                add(trust, textButton("Show the Certificate", [this] { showCertificate(); }));
            }
        }
#endif
        if (more.Children().Size()) add(column, more);
        if (trust.Children().Size()) add(column, trust);

#if defined(MEGLER_XBOX)
        const char* installedBy = " in a package with the app's name and icon, made here and installed through the console's Device Portal.";
#else
        const char* installedBy = " in a package with the app's name and icon, made here and installed by Windows as the Store installs an app.";
#endif
        std::string footer = arm64Runtime::canPackage(entry) ? std::string("An app of the phone's own: Megler and this ") + (entry.splitsDir.empty() ? "APK" : "app's APKs") +
                                             installedBy +
                                             " It starts straight into the app, in a process of its own with its own memory; its /sdcard is "
                                             "shared with the other apps. The first time, the app's data in Megler goes along with it."
                                       : "This app can't run here: " + r.status();
        footer += " App Settings are this app's own: render size, language and region, location. Permissions are what it may have of "
                  "what Android asks about, as Android's App info has them.";
        if (!entry.installedPackage.empty())
            footer += apkThere ? " Megler keeps no copy of its APK: it reads the installed app's, and updates from it."
                               : " Its APK was the installed app's, which is gone: to install it again, install the APK again.";
        add(column, text(footer, font::bodySmall, weightNormal(), p.onSurfaceVariant));
        column.Margin(ThicknessHelper::FromLengths(0, 0, 0, 8));
        return column;
    }

    /// The ask is a file in the shared storage's folder clear-data, where the app's own package looks when it starts; when
    /// Megler's storage is not that folder (not yet copied there), it is written in both.
    void askClearData(const std::string& package, const std::string& title) {
        const bool asked = askAtStart(megler_ask_clear_data(package.c_str()), L"clear-data", package);
        shellLog::write("app page: clear the data of " + package + (asked ? ", asked" : ", could not be asked"));
        // And the user's answers to its permissions, as Android's Clear storage resets them (its next start does it as well).
        if (asked) permissionHost::forgetAll(package);
        shell_.alert(asked ? "Data Will Be Cleared" : "Couldn't Clear the Data",
                     asked ? title + "'s data goes the next time it starts." : "Megler couldn't write the request in its storage.");
    }

    /// Clear Cache likewise, in the folder clear-cache: what is in the app's cache folders goes at its next start, and nothing
    /// else -- its permissions stay.
    void askClearCache(const std::string& package, const std::string& title) {
        const bool asked = askAtStart(megler_ask_clear_cache(package.c_str()), L"clear-cache", package);
        shellLog::write("app page: clear the cache of " + package + (asked ? ", asked" : ", could not be asked"));
        shell_.alert(asked ? "Cache Will Be Cleared" : "Couldn't Clear the Cache",
                     asked ? title + "'s cache goes the next time it starts." : "Megler couldn't write the request in its storage.");
    }

    /// An ask the core wrote (`asked`) in Megler's storage, written in the shared folder too while Megler's storage is not it.
    static bool askAtStart(bool asked, const wchar_t* folder, const std::string& package) {
        const std::wstring shared = appPackage::sharedFolder();
        if (!appPackage::meglersStorageShared() && !shared.empty()) {
            files::makeDirectories(shared + L"\\" + folder);
            asked = files::write(shared + L"\\" + folder + L"\\" + widen(package), "") || asked;
        }
        return asked;
    }

    void openFile(const std::wstring& path) {
        const std::weak_ptr<Page> weak = shared_from_this();
        appPackage::openWithSystem(path, [this, weak](bool ok) {
            if (!weak.lock()) return;
            opened_ = ok ? "Handed to Windows." : "Windows didn't open it.";
            rebuild();
        });
    }

    void copyTrustCommand() {
        using namespace winrt::Windows::ApplicationModel::DataTransfer;
        const std::string command = appPackage::trustCommand();
        try {
            DataPackage data;
            data.SetText(hs(command));
            Clipboard::SetContent(data);
            opened_ = "Copied. Paste it into PowerShell run as administrator, then install again: " + command;
        } catch (const hresult_error& e) {
            shellLog::write("ui: the command could not be copied: " + narrow(e.message()));
            opened_ = "Run this in PowerShell as administrator, then install again: " + command;
        }
        rebuild();
    }

    void showCertificate() {
        const std::weak_ptr<Page> weak = shared_from_this();
        appPackage::showSigningCertificate([this, weak](bool ok) {
            if (!weak.lock()) return;
            opened_ = ok ? "In File Explorer: open MeglerApps.cer, Install Certificate, Local Machine, place it in Trusted People, then install again."
                         : "Windows didn't show it. The certificate is " + narrow(appPackage::signingCertificate()) + ".";
            rebuild();
        });
    }

    void askRemove() {
        const auto entry = Library::instance().find(id_);
        if (!entry) return;
        const std::string id = id_;
        AppShell& shell = shell_;
        shell.confirm("Remove " + entry->title() + "?", "Megler's copy of the APK is deleted. To install or update the app again you would add it again.",
                      "Remove", true, [&shell, id] {
                          Library::instance().remove(id);
                          shell.pop();
                      });
    }

    std::string id_;
    UIElement view_{nullptr};
    ContentControl host_{nullptr};
    unsigned generation_ = 0, phoneGeneration_ = 0;
    std::string opened_; // what Windows did with a file handed to it
};

} // namespace

std::shared_ptr<Page> makeAppDetailScreen(AppShell& shell, std::string apkId) {
    return std::make_shared<AppDetailScreen>(shell, std::move(apkId));
}

} // namespace megler::app::ui
