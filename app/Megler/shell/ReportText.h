// The compatibility reports' words on Megler's screens (docs/REPORTS.md), in English and Russian. Megler's other screens
// are in English alone, with no resources to translate them through (the package has no .resw and no markup compiler);
// these are the first to have a second language, from a table of their own: the language Windows' first preferred one
// is, where the table has it, else English.
#pragma once

#include <string>
#include <string_view>
#include <utility>
#include <vector>

namespace megler::app::reportText {

/// The language the texts are in: "ru" or "en". Asked of Windows once (GlobalizationPreferences.Languages).
const std::string& language();
inline bool russian() { return language() == "ru"; }
/// For the tests: the language set, "" to ask Windows again.
void setLanguage(const std::string& tag);

/// The text of `key` in the language; `{name}` in it replaced by each value given for that name. A key the table lacks
/// is itself (a mistake that shows).
std::string t(std::string_view key);
std::string t(std::string_view key, const std::vector<std::pair<std::string, std::string>>& values);

/// Every key of the table and whether each has both languages: for the tests.
std::vector<std::pair<std::string, bool>> keys();

} // namespace megler::app::reportText
