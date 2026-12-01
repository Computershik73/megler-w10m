#include "pch.h"

#include "shell/ReportText.h"

#include "shell/Strings.h"

#include <winrt/Windows.System.UserProfile.h>

namespace megler::app::reportText {

namespace {

struct Text {
    const char* key;
    const char* en;
    const char* ru;
};

// clang-format off
const Text table[] = {
    // Where a report begins
    {"app.report", "Report How It Works", "Сообщить, как работает"},
    {"crash.send", "Send the Log", "Отправить журнал"},
    {"log.sendAll", "Send All Logs", "Отправить все журналы"},
    {"all.label", "all logs", "все журналы"},

    // The form
    {"form.title", "Report", "Отчёт"},
    {"form.intro.app",
     "A report tells the Megler project how {app} works on this device. It needs no account: the facts below, your answer "
     "and comment, and the app's log go, with personal data taken out first, and the log encrypted so that only the project "
     "can read it. Nothing is sent until you press Send.",
     "Отчёт сообщает проекту Megler, как {app} работает на этом устройстве. Учётная запись не нужна: отправляются сведения "
     "ниже, ваш ответ и комментарий и журнал приложения, из которых сначала убираются личные данные; журнал шифруется так, "
     "что прочесть его может только проект. Пока вы не нажмёте «Отправить», ничего не отправляется."},
    {"form.intro.all",
     "A report of every log Megler and its apps keep, as Save All Logs gathers them. It needs no account: the facts below, "
     "your answer and comment, and the logs go, with personal data taken out first, and the logs encrypted so that only the "
     "project can read them. Nothing is sent until you press Send.",
     "Отчёт со всеми журналами Megler и его приложений, как их собирает «Save All Logs». Учётная запись не нужна: "
     "отправляются сведения ниже, ваш ответ и комментарий и журналы, из которых сначала убираются личные данные; журналы "
     "шифруются так, что прочесть их может только проект. Пока вы не нажмёте «Отправить», ничего не отправляется."},
    {"form.crash", "{app} ended with a fault. Its log says why; say what you were doing, if you like.",
     "{app} завершилось с ошибкой. Журнал говорит почему; если хотите, напишите, что вы делали."},
    {"form.testKey",
     "This build encrypts with the TEST key (not the project's): its reports are for trying the reports out, and the "
     "project's worker cannot read them.",
     "Эта сборка шифрует ТЕСТОВЫМ ключом (не ключом проекта): её отчёты только для проверки самих отчётов, и обработчик "
     "проекта их прочесть не сможет."},

    {"facts.title", "What Is Sent About This Device", "Что отправляется об этом устройстве"},
    {"facts.device", "Device", "Устройство"},
    {"facts.class", "Class", "Класс"},
    {"facts.windows", "Windows", "Windows"},
    {"facts.megler", "Megler", "Megler"},
    {"facts.app", "App", "Приложение"},
    {"facts.apps", "Apps in the logs", "Приложения в журналах"},
    {"facts.version", "Version", "Версия"},
    {"facts.graphics", "Graphics", "Графика"},
    {"facts.flags", "Flags", "Флаги"},
    {"facts.key", "Device Key", "Ключ устройства"},
    {"facts.none", "none", "нет"},
    {"facts.footer",
     "The class is the column of the compatibility table this device's reports count for. The device key tells the "
     "project's worker that reports come from real devices; it says nothing of who you are.",
     "Класс — столбец таблицы совместимости, к которому относятся отчёты с этого устройства. Ключ устройства говорит "
     "обработчику проекта, что отчёты приходят с настоящих устройств; о том, кто вы, он ничего не говорит."},

    {"key.hello", "Windows Hello key, attested by Windows", "Ключ Windows Hello, подтверждённый Windows"},
    {"key.helloUnattested", "Windows Hello key (Windows gave no attestation)", "Ключ Windows Hello (Windows не дал подтверждения)"},
    {"key.systemId", "This device's id for Megler's publisher, hashed", "Хэш идентификатора устройства для издателя Megler"},
    {"key.none", "None: the report is checked by hand", "Нет: отчёт проверят вручную"},
    {"key.useHello", "Use a Windows Hello Key", "Использовать ключ Windows Hello"},
    {"key.helloNote",
     "Reports signed with a Windows Hello key the device's TPM attests are trusted first. Windows asks for your PIN when the "
     "key is made, and again when it signs a report.",
     "Отчёты, подписанные ключом Windows Hello, который подтверждает TPM устройства, проверяются в первую очередь. Windows "
     "спросит PIN-код, когда создаёт ключ и когда подписывает отчёт."},
    {"key.helloMade", "A Windows Hello key was made. {how}", "Ключ Windows Hello создан. {how}"},
    {"key.helloAttested", "Windows attested it.", "Windows его подтвердил."},
    {"key.helloNotAttested", "Windows did not attest it ({why}): reports go with the device's hashed id instead.",
     "Windows его не подтвердил ({why}): отчёты пойдут с хэшем идентификатора устройства."},
    {"key.helloFailed", "No Windows Hello key: {why}", "Ключа Windows Hello нет: {why}"},
    {"key.helloUnavailable", "Windows Hello is not set up on this device.", "Windows Hello на этом устройстве не настроен."},

    {"status.title", "How Does It Work?", "Как работает?"},
    {"status.works", "Works", "Работает"},
    {"status.works.detail", "Everything tried works", "Всё, что пробовали, работает"},
    {"status.caveats", "Works, With Caveats", "Работает, с оговорками"},
    {"status.caveats.detail", "Usable, with small problems", "Пользоваться можно, есть мелкие проблемы"},
    {"status.partial", "Partly Works", "Работает частично"},
    {"status.partial.detail", "Starts, but something important does not work", "Запускается, но что-то важное не работает"},
    {"status.broken", "Doesn't Work", "Не работает"},
    {"status.broken.detail", "Does not start, ends, or cannot be used", "Не запускается, закрывается или пользоваться нельзя"},

    {"comment.title", "Comment", "Комментарий"},
    {"comment.placeholder", "What doesn't work (needed for Caveats and Partly Works)",
     "Что не работает (нужно для «с оговорками» и «частично»)"},
    {"comment.footer", "Up to 1000 characters. Personal data is taken out of it too.",
     "До 1000 символов. Личные данные убираются и из него."},

    {"log.title", "The Log", "Журнал"},
    {"log.preparing", "Reading the log and taking personal data out…", "Читаю журнал и убираю личные данные…"},
    {"log.ready", "{files}. {removed} pieces of personal data taken out; {size} encrypted, in {parts} parts.",
     "{files}. Убрано личных данных: {removed}; зашифровано {size}, частей: {parts}."},
    {"log.trimmed", "The oldest lines were left out to fit a report.", "Самые старые строки не вошли, чтобы отчёт уместился."},
    {"log.noApp", "No log of {app} was found: open the app once, then report how it works.",
     "Журнал {app} не найден: откройте приложение хотя бы раз, потом сообщите, как оно работает."},
    {"log.olderMegler",
     "The log is of {app}'s last run, on Megler {old}, so the report counts for {old}. To report how it works on Megler {now}, "
     "open {app} once, then report.",
     "Журнал — от последнего запуска {app}, на Megler {old}, поэтому отчёт засчитается для {old}. Чтобы сообщить, как оно "
     "работает на Megler {now}, откройте {app} хотя бы раз, потом отправьте отчёт."},
    {"log.noAll", "No logs were found.", "Журналы не найдены."},
    {"log.notWhole",
     "The log is not whole, and the project could not tell it is Megler's (its beginning, or its times, are not there): open "
     "the app again, then report.",
     "Журнал неполный, и проект не сможет убедиться, что он от Megler (нет его начала или времени строк): откройте "
     "приложение ещё раз, потом отправьте отчёт."},
    {"log.noApps", "No app's log is among them: open an app once, then send all logs, or report one app from its page.",
     "Среди них нет журнала ни одного приложения: откройте приложение хотя бы раз, потом отправьте все журналы или сообщите "
     "о приложении с его страницы."},
    {"log.tooBig",
     "All the logs come to {size} encrypted, more than a report carries ({limit}). Send one app's log from its page instead, "
     "or Save All Logs and share the ZIP.",
     "Все журналы вместе — {size} в зашифрованном виде, больше, чем вмещает отчёт ({limit}). Отправьте журнал одного "
     "приложения с его страницы или сохраните все журналы («Save All Logs») и поделитесь ZIP-файлом."},
    {"log.failed", "The report could not be made: {why}", "Отчёт не удалось подготовить: {why}"},
    {"log.footer", "A report goes only with a log.", "Отчёт отправляется только с журналом."},

    {"view.button", "View What Will Be Sent", "Посмотреть, что будет отправлено"},
    {"view.title", "What Will Be Sent", "Что будет отправлено"},
    {"view.header",
     "Public: the issue's text, which anyone can read, and which stays in archives of GitHub's for good -- no more than this "
     "(the log's SHA-256 and parts are made at Send)",
     "Открыто: текст заявки, который виден всем и навсегда остаётся в архивах GitHub, -- не больше этого (SHA-256 журнала и "
     "число частей появляются при отправке)"},
    {"view.report", "Encrypted, with the log: the report itself, which only the project reads",
     "Зашифровано вместе с журналом: сам отчёт, который читает только проект"},
    {"view.log", "Encrypted: the log as it goes", "Зашифровано: журнал в том виде, в каком он уходит"},
    {"view.file", "--- {name}: {size} ---", "--- {name}: {size} ---"},

    {"send.button", "Send", "Отправить"},
    {"send.notSetUp", "Reports are not set up in this build", "В этой сборке отчёты не настроены"},
    {"send.notSetUp.detail", "It was built without the reports' token. Save All Logs and share the ZIP instead.",
     "Она собрана без токена для отчётов. Сохраните все журналы («Save All Logs») и поделитесь ZIP-файлом."},
    {"send.off", "Reports are turned off in Settings.", "Отчёты выключены в настройках."},
    {"send.sayWhat", "Say in the comment what does not work: the table shows it beside the status.",
     "Напишите в комментарии, что не работает: таблица покажет это рядом со статусом."},
    {"send.chooseStatus", "Choose how it works first.", "Сначала выберите, как работает."},
    {"send.signing", "Signing the report…", "Подписываю отчёт…"},
    {"send.queuedTitle", "Report Queued", "Отчёт в очереди"},
    {"send.queued",
     "It goes as soon as the network lets it, now or at a later start of Megler. The Log screen shows where it stands. Thank you!",
     "Он уйдёт, как только позволит сеть, — сейчас или при следующем запуске Megler. Где он сейчас, видно на экране «Log». "
     "Спасибо!"},
    {"send.failedTitle", "Not Sent", "Не отправлено"},

    // The queue, on the Log screen and in Settings
    {"queue.none", "No reports waiting.", "Отчётов в очереди нет."},
    {"queue.waiting", "Reports waiting: {n}. {when}", "Отчётов в очереди: {n}. {when}"},
    {"queue.sending", "Sending now.", "Отправляются."},
    {"queue.next", "Next try {time} UTC: {why}", "Следующая попытка в {time} UTC: {why}"},
    {"queue.failed", "Not sent: {n} ({why}).", "Не отправлено: {n} ({why})."},
    {"queue.sent", "Sent: {n}, the last {time} UTC.", "Отправлено: {n}, последний — {time} UTC."},
    {"queue.needsUser", "Waiting for you: {n} (it must go again, signed by Windows Hello: Send Again).",
     "Ждут вас: {n} (их нужно отправить заново с подписью Windows Hello: «Отправить снова»)."},
    {"queue.sendAgain", "Send Again", "Отправить снова"},
    {"key.helloAgain", "Windows Hello must sign it again", "Windows Hello должен подписать его заново"},
    {"queue.sendNow", "Send Now", "Отправить сейчас"},
    {"queue.delete", "Delete Waiting Reports", "Удалить отчёты из очереди"},
    {"queue.deleteConfirm", "Delete the reports not sent yet?", "Удалить ещё не отправленные отчёты?"},
    {"queue.deleteDetail", "They are taken out of the queue and never sent.", "Они будут убраны из очереди и не отправятся."},

    // Settings
    {"settings.title", "Compatibility Reports", "Отчёты о совместимости"},
    {"settings.on", "On", "Включены"},
    {"settings.on.detail", "Apps' pages, the end of an app and the Log screen offer to send a report",
     "Страницы приложений, экран завершения приложения и экран «Log» предлагают отправить отчёт"},
    {"settings.off", "Off", "Выключены"},
    {"settings.off.detail", "Megler offers no report and sends none, not even those waiting",
     "Megler не предлагает отчёты и ничего не отправляет, даже из очереди"},
    {"settings.mobileOnly",
     "The compatibility table is of Windows 10 Mobile's phones for now: this device's reports would not count, and Megler "
     "offers none here.",
     "Таблица совместимости пока только для телефонов на Windows 10 Mobile: отчёты с этого устройства не учитывались бы, и "
     "Megler их здесь не предлагает."},
    {"settings.hello", "Sign With Windows Hello", "Подписывать ключом Windows Hello"},
    {"settings.helloOn", "On: reports are signed with this device's Windows Hello key", "Включено: отчёты подписываются ключом Windows Hello этого устройства"},
    {"settings.helloOff", "Off: reports carry this device's hashed id", "Выключено: в отчётах хэш идентификатора устройства"},
    {"settings.footer",
     "Reports go to the Megler project's inbox on GitHub (megler-reports) with no account of yours; the project shows what they "
     "say in its compatibility table. Each is sent only from its form, after you press Send.",
     "Отчёты уходят в приёмник проекта Megler на GitHub (megler-reports) без вашей учётной записи; то, что в них сказано, "
     "проект показывает в таблице совместимости. Каждый отправляется только из своей формы, после нажатия «Отправить»."},
};
// clang-format on

std::string gLanguage;
std::mutex gLanguageMutex;

std::string askWindows() {
    try {
        for (auto const& tag : winrt::Windows::System::UserProfile::GlobalizationPreferences::Languages()) {
            const std::string first = narrow(std::wstring(tag));
            return first.size() >= 2 && (first[0] == 'r' || first[0] == 'R') && (first[1] == 'u' || first[1] == 'U') &&
                           (first.size() == 2 || first[2] == '-' || first[2] == '_')
                       ? "ru"
                       : "en";
        }
    } catch (...) {
    }
    return "en";
}

} // namespace

const std::string& language() {
    std::lock_guard<std::mutex> lock(gLanguageMutex);
    if (gLanguage.empty()) gLanguage = askWindows();
    return gLanguage;
}

void setLanguage(const std::string& tag) {
    std::lock_guard<std::mutex> lock(gLanguageMutex);
    gLanguage = tag;
}

std::string t(std::string_view key) {
    const bool ru = russian();
    for (const Text& text : table)
        if (key == text.key) return ru && text.ru && *text.ru ? text.ru : text.en;
    return std::string(key);
}

std::string t(std::string_view key, const std::vector<std::pair<std::string, std::string>>& values) {
    std::string s = t(key);
    for (const auto& [name, value] : values) {
        const std::string mark = "{" + name + "}";
        for (size_t at = s.find(mark); at != std::string::npos; at = s.find(mark, at + value.size())) s.replace(at, mark.size(), value);
    }
    return s;
}

std::vector<std::pair<std::string, bool>> keys() {
    std::vector<std::pair<std::string, bool>> out;
    for (const Text& text : table) out.emplace_back(text.key, text.en && *text.en && text.ru && *text.ru);
    return out;
}

} // namespace megler::app::reportText
