/*
 * An earlier compile's code, used again where it is what the compiler would make now.
 *
 * A compile's code is its OAT file; with it goes a file of notes (--megler-notes=<file>), of what that does not say: which
 * framework it was compiled against, which of its methods the compiler made nothing of, which methods it came to where a
 * call does not name them (megler::EarlierMethods). The next compile of the same DEX
 * files, over the same boot image and with the same compiler, is given both (--megler-compiled-before=<OAT file>,
 * --megler-notes-before=<notes>), and what there is to know of the framework then and now (--megler-framework-before=<facts>,
 * --megler-framework=<facts>, framework_facts.h). It compiles the methods the framework's changes come to
 * (affected_methods.h) and takes the others' code from the OAT file (code_before.h).
 *
 * --megler-check-taken takes none, compiles all, and says of which methods the code would not have been the same.
 */
#ifndef MEGLER_ANDROID9_ART_COMPILED_BEFORE_H_
#define MEGLER_ANDROID9_ART_COMPILED_BEFORE_H_

#include <atomic>
#include <map>
#include <memory>
#include <mutex>
#include <string>
#include <unordered_map>
#include <vector>

#include "affected_methods.h"
#include "android-base/logging.h"
#include "base/os.h"
#include "base/unix_file/fd_file.h"
#include "class_table-inl.h"
#include "code_before.h"
#include "dex/method_reference.h"
#include "driver/compiler_driver.h"
#include "framework_facts.h"
#include "inline_memo.h"
#include "jit/profile_compilation_info.h"

namespace art {

class MeglerCompiledBefore {
 public:
  using Runner = megler::AffectedMethods::Runner;
  using Hash = megler::Hash;

  struct Asked {
    std::string oat_before;        // The earlier compile's OAT file,
    std::string notes_before;      // its notes,
    std::string framework_before;  // and the facts of the framework it was compiled against.
    std::string notes;             // Where this one's notes are to go.
    std::string framework;         // The facts of the framework this one is compiled against.
    bool all = false;              // To take all its code, whatever has changed (a test's).
    bool check = false;            // To take none, and compare.
    bool in_memory = false;        // Whether there is the memory for both OAT files, the earlier one's and this one's.
    const ProfileCompilationInfo* profile = nullptr;  // What this one goes by.
    std::string rules;             // The compiler's: another's code is not taken.
    uint64_t options = 0u;         // What dex2oat was asked that shows in the code.
  };

  // `outside`: the DEX files of the class loader context.
  MeglerCompiledBefore(const Asked& asked,
                       const std::vector<const DexFile*>& dex_files,
                       const std::vector<const DexFile*>& outside,
                       const megler::CodeBefore::Expected& expected,
                       size_t threads)
      : asked_(asked), dex_files_(dex_files), expected_(expected), threads_(threads), taken_(0u), left_(0u),
        compared_(0u), others_(0u) {
    for (size_t i = 0; i != dex_files.size(); ++i) {
      numbers_.emplace(dex_files[i], i);
      seen_.push_back(asked.profile != nullptr ? asked.profile->MeglerWithInlineCaches(dex_files[i]) : std::vector<uint16_t>());
    }
    std::string why;
    if (!asked.framework.empty() && !ReadFramework(outside, &why)) {
      LOG(WARNING) << "Not known what the framework is: " << why;
    }
    if (!asked.oat_before.empty() && !ReadBefore(&why)) {
      LOG(WARNING) << "No earlier code: " << why;
      code_.reset();
    }
  }

  // Once every class is as the compiler will see it.
  void Ask(jobject class_loader, const Runner& runner) {
    if (framework_ == nullptr) {
      return;
    }
    states_ = megler::AffectedMethods::States(dex_files_);
    classes_ = CountClasses(class_loader);
    if (code_ == nullptr || asked_.all || (changes_.empty() && states_ == earlier_.states)) {
      return;
    }
    std::vector<const DexFile*> files = dex_files_;
    files.insert(files.end(), beside_.begin(), beside_.end());
    affected_.reset(new megler::AffectedMethods(files, dex_files_.size(), *code_, earlier_, changes_));
    affected_->Find(runner);
    size_t affected = 0u, compiled = 0u;
    for (size_t i = 0; i != dex_files_.size(); ++i) {
      for (uint32_t index = 0; index != affected_->Of(i).size(); ++index) {
        affected += affected_->Of(i)[index];
        compiled += affected_->Of(i)[index] != 0u && code_->Has(i, index) ? 1u : 0u;
      }
    }
    LOG(INFO) << "Of the framework " << changes_.size() << " classes are not as they were for the earlier compile, which "
              << affected << " methods come to, " << compiled << " of them compiled (" << affected_->Passes() << " passes)";
  }

  // Whether it is known what the compiler makes of the method; then that is in `compiled`: null where it makes nothing.
  bool Take(CompilerDriver* driver, const MethodReference& method, CompiledMethod** compiled) {
    size_t file;
    if (asked_.check || !Known(method, &file)) {
      return false;
    }
    if (!code_->Has(file, method.index)) {
      *compiled = nullptr;
      Declined(method);
    } else {
      *compiled = code_->Make(driver, file, method.index);
      if (*compiled == nullptr) {
        left_.fetch_add(1u, std::memory_order_relaxed);
        return false;
      }
    }
    taken_.fetch_add(1u, std::memory_order_relaxed);
    return true;
  }

  // Whether it is to be told what the calls came to.
  bool KeepsNotes() const { return framework_ != nullptr && !asked_.notes.empty(); }

  // The calls in the method, and in those compiled into it, came to `methods`.
  void CameTo(const MethodReference& method, const MeglerInlineMemo::CameTo& methods) {
    std::lock_guard<std::mutex> hold(lock_);
    came_to_.emplace_back(method, methods);
  }

  // The compiler went by what classes a profile had seen at a call, in the method or in what it tried to compile into it.
  // What that says of the method is in no notes: the next compile makes it anew.
  void ByCache(const MethodReference& method) {
    std::lock_guard<std::mutex> hold(lock_);
    by_cache_.push_back(method);
  }

  // The compiler made `compiled` of the method.
  void Made(const MethodReference& method, const CompiledMethod* compiled) {
    if (compiled == nullptr) {
      Declined(method);
    }
    size_t file;
    if (asked_.check && Known(method, &file)) {
      compared_.fetch_add(1u, std::memory_order_relaxed);
      const char* const what = code_->Difference(compiled, file, method.index);
      if (what != nullptr) {
        others_.fetch_add(1u, std::memory_order_relaxed);
        LOG(ERROR) << "Not what the earlier compile made: " << method.PrettyMethod() << ", its " << what;
      }
    }
  }

  void Say(jobject class_loader) {
    if (code_ != nullptr) {
      LOG(INFO) << "Compiled by the earlier compile: " << taken_.load() << " methods"
                << (left_.load() == 0u ? std::string() : ", though not " + std::to_string(left_.load()) + " of them")
                << (asked_.check ? "; " + std::to_string(compared_.load()) + " would be, and " +
                                       std::to_string(others_.load()) + " not the same" : std::string());
    }
    if (framework_ != nullptr && CountClasses(class_loader) != classes_) {
      // What the compiler saw of a class it loaded itself is not in the notes.
      LOG(WARNING) << "No notes to keep: the compiler loaded " << CountClasses(class_loader) - classes_ << " classes";
      asked_.notes.clear();
    }
  }

  // What the calls came to is said by the classes' and the methods' names: before Keep, where an image's writer throws away
  // most classes ahead of it.
  void NameCameTo() {
    if (KeepsNotes() && !named_) {
      named_ = true;
      notes_.files.resize(dex_files_.size());
      NoteCameTo(&notes_);
      if (code_ != nullptr) {
        code_->LetGo();
      }
    }
  }

  // The notes written down for the next compile, with the code as `oat` has it.
  void Keep(CompilerDriver* driver, File* oat, const Runner& runner) {
    size_t size = 0u;
    std::vector<std::unique_ptr<uint8_t[]>> kept = linker::MeglerWritten::Take(&size);
    if (!KeepsNotes()) {
      return;
    }
    if (code_ != nullptr && asked_.all) {
      LOG(WARNING) << "No notes to keep: it is not known what the methods taken came to";
      return;
    }
    std::string why;
    std::unique_ptr<MemMap> bytes = kept.empty() ? megler::CodeBefore::Bytes(oat, asked_.in_memory, &why)
                                                 : megler::CodeBefore::Bytes(std::move(kept), size, &why);
    std::unique_ptr<megler::CodeBefore> written =
        megler::CodeBefore::Open(std::move(bytes), dex_files_, expected_, threads_, &why);
    if (written == nullptr) {
      LOG(WARNING) << "No notes to keep: " << why;
      return;
    }
    // A method that does not come back from the file as it was made is compiled the next time.
    NameCameTo();
    megler::EarlierMethods& notes = notes_;
    notes.states = states_;
    std::vector<std::pair<size_t, uint32_t>> pieces;
    for (size_t i = 0; i != dex_files_.size(); ++i) {
      for (uint32_t begin = 0; begin < dex_files_[i]->NumMethodIds(); begin += kPiece) {
        pieces.emplace_back(i, begin);
      }
    }
    std::mutex lock;
    std::map<std::string, size_t> reasons;
    runner(pieces.size(), [&](size_t i) {
      const size_t file = pieces[i].first;
      const uint32_t end = std::min(pieces[i].second + kPiece, static_cast<uint32_t>(dex_files_[file]->NumMethodIds()));
      for (uint32_t index = pieces[i].second; index != end; ++index) {
        const CompiledMethod* compiled = driver->GetCompiledMethod(MethodReference(dex_files_[file], index));
        if (compiled != nullptr && compiled->GetQuickCode().empty()) {
          compiled = nullptr;  // (Quickened only, which is in the vdex and not in the OAT file. Most of an app's are.)
        }
        const char* const what =
            compiled != nullptr || written->Has(file, index) ? written->Difference(compiled, file, index) : nullptr;
        if (what != nullptr) {
          std::lock_guard<std::mutex> hold(lock);
          notes.files[file].again.push_back(index);
          ++reasons[what];
        }
      }
    });
    std::string all;
    for (const std::pair<const std::string, size_t>& reason : reasons) {
      all += (all.empty() ? "" : ", ") + std::to_string(reason.second) + " by their " + reason.first;
    }
    if (!all.empty()) {
      LOG(WARNING) << "Methods that do not come back from the OAT file as they were made: " << all;
    }
    for (const MethodReference& method : declined_) {
      const auto it = numbers_.find(method.dex_file);
      if (it != numbers_.end()) {
        notes.files[it->second].declined.push_back(method.index);
      }
    }
    for (const MethodReference& method : by_cache_) {
      const auto it = numbers_.find(method.dex_file);
      if (it != numbers_.end()) {
        notes.files[it->second].again.push_back(method.index);
      }
    }
    if (!by_cache_.empty()) {
      LOG(INFO) << "Methods that went by the classes a profile saw at their calls, for the next compile to make anew: "
                << by_cache_.size();
    }
    for (megler::EarlierMethods::Of& file : notes.files) {
      std::sort(file.declined.begin(), file.declined.end());
      std::sort(file.again.begin(), file.again.end());
      file.again.erase(std::unique(file.again.begin(), file.again.end()), file.again.end());
    }
    Write(*written, notes);
  }

 private:
  static constexpr uint32_t kPiece = 1024u;
  static constexpr char kMagic[] = "MGNOTES1";
  static const char* OtherRules() { return "it was made by other rules"; }
  static constexpr size_t kRulesSize = 16u;

  // The notes: this, then in 32 bits each the checksums of the DEX files of the class loader context beside the
  // framework's, and of EarlierMethods the states, the methods named, and for each DEX file its three lists' lengths and
  // these.
  struct Header {
    char magic[sizeof(kMagic) - 1u];
    uint64_t framework;  // The framework's (FrameworkFacts::Id): core/src/artvm/mg_aot.c reads it here.
    char rules[kRulesSize];
    uint64_t options;
    uint64_t oat;  // The sum of the OAT file's code and tables.
    uint64_t sum;  // Of all else.
    uint32_t files, beside, states, named, words, reserved;
  };

  bool Known(const MethodReference& method, size_t* file) const {
    if (code_ == nullptr) {
      return false;
    }
    const auto it = numbers_.find(method.dex_file);
    if (it == numbers_.end()) {
      return false;
    }
    *file = it->second;
    if (asked_.all) {
      return true;
    }
    const megler::EarlierMethods::Of& lists = earlier_.files[*file];
    if ((affected_ != nullptr && affected_->Of(*file)[method.index] != 0u) ||
        std::binary_search(seen_[*file].begin(), seen_[*file].end(), method.index) ||
        std::binary_search(lists.again.begin(), lists.again.end(), method.index)) {
      return false;
    }
    // Nothing is known of a method this compile is asked for and the earlier one was not.
    return code_->Has(*file, method.index) ||
        std::binary_search(lists.declined.begin(), lists.declined.end(), method.index);
  }

  void Declined(const MethodReference& method) {
    std::lock_guard<std::mutex> hold(lock_);
    declined_.push_back(method);
  }

  // Of the class loader and its parents, the boot class path aside.
  static size_t CountClasses(jobject class_loader) {
    ScopedObjectAccess soa(Thread::Current());
    size_t count = 0u;
    ObjPtr<mirror::ClassLoader> loader = soa.Decode<mirror::ClassLoader>(class_loader);
    for (; loader != nullptr; loader = loader->GetParent()) {
      ClassTable* const table = Runtime::Current()->GetClassLinker()->ClassTableForClassLoader(loader);
      if (table != nullptr) {
        table->Visit([&count](ObjPtr<mirror::Class>) {
          ++count;
          return true;
        });
      }
    }
    return count;
  }

  bool ReadFramework(const std::vector<const DexFile*>& outside, std::string* why) {
    std::unique_ptr<megler::FrameworkFacts> framework = megler::FrameworkFacts::Open(asked_.framework, why);
    if (framework == nullptr) {
      return false;
    }
    for (const DexFile* dex_file : outside) {
      if (!framework->IsOf(*dex_file)) {
        beside_.push_back(dex_file);
      }
    }
    if (outside.size() - beside_.size() != framework->DexFiles()) {
      *why = "its facts are of another one";
      return false;
    }
    framework_ = std::move(framework);
    return true;
  }

  bool ReadBefore(std::string* why) {
    // (Asked first: after an update of Megler's that has another compiler no app's code is to be taken, and each is tens of megabytes to read.)
    std::unique_ptr<File> first(asked_.all ? nullptr : OS::OpenFileForReading(asked_.notes_before.c_str()));
    Header begun;
    if (first != nullptr && first->ReadFully(&begun, sizeof(begun)) && !Fits(begun)) {
      *why = OtherRules();
      return false;
    }
    std::unique_ptr<File> oat(OS::OpenFileForReading(asked_.oat_before.c_str()));
    if (oat == nullptr) {
      *why = "its OAT file cannot be opened";
      return false;
    }
    code_ = megler::CodeBefore::Open(
        megler::CodeBefore::Bytes(oat.get(), asked_.in_memory, why), dex_files_, expected_, threads_, why);
    if (code_ == nullptr) {
      return false;
    }
    if (asked_.all) {
      return true;
    }
    if (framework_ == nullptr) {
      *why = "nothing is known of the framework";
      return false;
    }
    std::unique_ptr<File> file(OS::OpenFileForReading(asked_.notes_before.c_str()));
    if (file == nullptr) {
      *why = "its notes cannot be opened";
      return false;
    }
    Header header;
    const int64_t size = file->GetLength() - static_cast<int64_t>(sizeof(header));
    std::vector<uint32_t> words(size > 0 ? size / sizeof(uint32_t) : 0u);
    if (size < 0 || !file->ReadFully(&header, sizeof(header)) ||
        !file->ReadFully(words.data(), words.size() * sizeof(uint32_t)) || !Read(header, words, why)) {
      *why = why->empty() ? "its notes are not in order" : *why;
      return false;
    }
    if (header.framework != framework_->Id()) {
      std::unique_ptr<megler::FrameworkFacts> before = megler::FrameworkFacts::Open(asked_.framework_before, why);
      if (before == nullptr) {
        return false;
      }
      if (before->Id() != header.framework) {
        *why = "it was compiled against a framework of which nothing is known";
        return false;
      }
      changes_ = megler::FrameworkFacts::Compare(*before, *framework_);
    }
    return true;
  }

  // Says in `notes` what the calls came to, by method: those of the methods compiled now, and of those taken.
  void NoteCameTo(megler::EarlierMethods* notes) {
    using Methods = megler::EarlierMethods;
    struct Record {
      uint32_t file, index;
      std::vector<uint32_t> methods;
    };
    std::vector<Record> records;
    std::vector<std::pair<Hash, Hash>> named;  // As they come; `notes` has them in order.
    std::map<std::pair<Hash, Hash>, uint32_t> numbers_of_named;
    const auto name = [&](const std::pair<Hash, Hash>& names) {
      const auto added = numbers_of_named.emplace(names, named.size());
      if (added.second) {
        named.push_back(names);
      }
      return Methods::kNamed + added.first->second;
    };
    ScopedObjectAccess soa(Thread::Current());
    std::unordered_map<ArtMethod*, uint32_t> known;
    known.emplace(nullptr, Methods::kUnknown);
    for (const std::pair<MethodReference, MeglerInlineMemo::CameTo>& came_to : came_to_) {
      const auto of = numbers_.find(came_to.first.dex_file);
      if (of == numbers_.end()) {
        continue;
      }
      records.push_back(Record { static_cast<uint32_t>(of->second), came_to.first.index, {} });
      for (ArtMethod* method : came_to.second) {
        const auto added = known.emplace(method, 0u);
        if (added.second) {
          const auto file = numbers_.find(method->GetDexFile());
          const auto beside = std::find(beside_.begin(), beside_.end(), method->GetDexFile());
          added.first->second =
              file != numbers_.end() ? (file->second << 16) | method->GetDexMethodIndex() :
              beside != beside_.end() ? ((dex_files_.size() + (beside - beside_.begin())) << 16) | method->GetDexMethodIndex() :
              name(std::make_pair(megler::NameOf(method->GetDeclaringClass()), megler::NameOf(method)));
        }
        records.back().methods.push_back(added.first->second);
      }
    }
    for (uint32_t file = 0; file != earlier_.files.size() && !asked_.check; ++file) {
      const std::vector<uint32_t>& came_to = earlier_.files[file].came_to;
      size_t of_file;
      for (size_t at = 0u; at != came_to.size(); at += 1u + (came_to[at] >> 16)) {
        const uint32_t index = came_to[at] & 0xffffu;
        if (Known(MethodReference(dex_files_[file], index), &of_file)) {
          records.push_back(Record { file, index, {} });
          for (size_t i = at + 1u; i != at + 1u + (came_to[at] >> 16); ++i) {
            const uint32_t method = came_to[i];
            records.back().methods.push_back(
                method < Methods::kNamed || method == Methods::kUnknown ? method : name(earlier_.named[method - Methods::kNamed]));
          }
        }
      }
    }
    std::vector<uint32_t> places(named.size());
    for (const std::pair<const std::pair<Hash, Hash>, uint32_t>& number : numbers_of_named) {
      places[number.second] = notes->named.size();
      notes->named.push_back(number.first);
    }
    for (Record& record : records) {
      for (uint32_t& method : record.methods) {
        if (method >= Methods::kNamed && method != Methods::kUnknown) {
          method = Methods::kNamed + places[method - Methods::kNamed];
        }
      }
      std::sort(record.methods.begin(), record.methods.end());
    }
    std::sort(records.begin(), records.end(), [](const Record& a, const Record& b) {
      return a.file != b.file ? a.file < b.file : a.index != b.index ? a.index < b.index : a.methods < b.methods;
    });
    for (const Record& record : records) {
      std::vector<uint32_t>* const to = &notes->files[record.file].came_to;
      to->push_back(record.index | (static_cast<uint32_t>(record.methods.size()) << 16));
      to->insert(to->end(), record.methods.begin(), record.methods.end());
    }
  }

  bool Read(const Header& header, const std::vector<uint32_t>& words, std::string* why) {
    why->clear();
    const Header expected = HeaderFor(*code_);
    if (memcmp(header.magic, expected.magic, sizeof(header.magic)) != 0 || header.words != words.size() ||
        header.sum != Sum(header, words)) {
      return false;
    }
    if (!Fits(header)) {
      *why = OtherRules();
      return false;
    }
    if (header.oat != expected.oat || header.files != expected.files) {
      *why = "its notes are of another OAT file";
      return false;
    }
    size_t at = 0u;
    const auto take = [&](size_t count, std::vector<uint32_t>* to) {
      if (count > words.size() - at) {
        return false;
      }
      to->assign(words.begin() + at, words.begin() + at + count);
      at += count;
      return true;
    };
    const auto take_sorted = [&](size_t count, std::vector<uint32_t>* to) {
      return take(count, to) && std::is_sorted(to->begin(), to->end());
    };
    std::vector<uint32_t> beside, named, lengths;
    if (!take(header.beside, &beside) || !take_sorted(header.states, &earlier_.states) ||
        header.named > words.size() || !take(header.named * 2u, &named)) {
      return false;
    }
    if (beside != Beside()) {
      *why = "it was compiled beside other DEX files";
      return false;
    }
    for (size_t i = 0; i != named.size(); i += 2u) {
      earlier_.named.emplace_back(named[i], named[i + 1u]);
    }
    earlier_.files.resize(dex_files_.size());
    for (megler::EarlierMethods::Of& file : earlier_.files) {
      if (!take(3u, &lengths) || !take_sorted(lengths[0], &file.declined) || !take_sorted(lengths[1], &file.again) ||
          !take(lengths[2], &file.came_to)) {
        return false;
      }
      size_t next = 0u;
      while (next < file.came_to.size()) {
        const uint32_t count = file.came_to[next] >> 16;
        if (count >= file.came_to.size() - next) {
          return false;
        }
        for (uint32_t i = 1u; i <= count; ++i) {
          const uint32_t method = file.came_to[next + i];
          if (method >= megler::EarlierMethods::kNamed && method != megler::EarlierMethods::kUnknown &&
              method - megler::EarlierMethods::kNamed >= earlier_.named.size()) {
            return false;
          }
        }
        next += 1u + count;
      }
    }
    return at == words.size();
  }

  void Write(const megler::CodeBefore& code, const megler::EarlierMethods& notes) const {
    std::vector<uint32_t> words = Beside();
    const auto add = [&words](const std::vector<uint32_t>& list) { words.insert(words.end(), list.begin(), list.end()); };
    add(notes.states);
    for (const std::pair<Hash, Hash>& names : notes.named) {
      words.push_back(names.first);
      words.push_back(names.second);
    }
    for (const megler::EarlierMethods::Of& file : notes.files) {
      add({ static_cast<uint32_t>(file.declined.size()), static_cast<uint32_t>(file.again.size()),
            static_cast<uint32_t>(file.came_to.size()) });
      add(file.declined);
      add(file.again);
      add(file.came_to);
    }
    Header header = HeaderFor(code);
    header.states = notes.states.size();
    header.named = notes.named.size();
    header.words = words.size();
    header.sum = Sum(header, words);
    std::unique_ptr<File> file(OS::CreateEmptyFile(asked_.notes.c_str()));
    if (file == nullptr || !file->WriteFully(&header, sizeof(header)) ||
        !file->WriteFully(words.data(), words.size() * sizeof(uint32_t)) || file->FlushCloseOrErase() != 0) {
      PLOG(WARNING) << "The notes for the next compile cannot be written";
      unlink(asked_.notes.c_str());
      return;
    }
    LOG(INFO) << "Notes kept for the next compile: " << sizeof(header) + words.size() * sizeof(uint32_t) << " bytes";
  }

  std::vector<uint32_t> Beside() const {
    std::vector<uint32_t> checksums;
    for (const DexFile* dex_file : beside_) {
      checksums.push_back(dex_file->GetLocationChecksum());
    }
    return checksums;
  }

  void SetRules(Header* header) const {
    memcpy(header->magic, kMagic, sizeof(header->magic));
    memcpy(header->rules, asked_.rules.data(), std::min(asked_.rules.size(), kRulesSize));
    header->options = asked_.options;
  }

  // Whether the notes are of a compile by the same compiler, asked for the same.
  bool Fits(const Header& header) const {
    Header expected = {};
    SetRules(&expected);
    return memcmp(header.magic, expected.magic, sizeof(header.magic)) == 0 &&
        memcmp(header.rules, expected.rules, sizeof(header.rules)) == 0 && header.options == expected.options;
  }

  Header HeaderFor(const megler::CodeBefore& code) const {
    Header header = {};
    SetRules(&header);
    header.framework = framework_->Id();
    header.oat = code.Sum(threads_);
    header.files = dex_files_.size();
    header.beside = beside_.size();
    return header;
  }

  static uint64_t Sum(Header header, const std::vector<uint32_t>& words) {
    header.sum = 0u;
    return megler::Mix(megler::OfBytes(&header, sizeof(header)),
                       megler::OfBytes(words.data(), words.size() * sizeof(uint32_t)));
  }

  Asked asked_;
  const std::vector<const DexFile*> dex_files_;
  const megler::CodeBefore::Expected expected_;
  const size_t threads_;
  std::unordered_map<const DexFile*, size_t> numbers_;
  std::vector<std::vector<uint16_t>> seen_;  // By DEX file, the methods at whose calls the profile has seen classes.

  std::unique_ptr<megler::FrameworkFacts> framework_;  // Null where nothing is known of it.
  std::vector<const DexFile*> beside_;                 // Of the class loader context, those that are not the framework's.
  std::vector<Hash> states_;                           // For this compile's notes.
  size_t classes_ = 0u;

  std::unique_ptr<megler::CodeBefore> code_;  // Null where there is none to take.
  megler::EarlierMethods earlier_;
  megler::FrameworkFacts::Changes changes_;
  std::unique_ptr<megler::AffectedMethods> affected_;  // Null where nothing changed.

  megler::EarlierMethods notes_;  // This compile's.
  bool named_ = false;

  std::mutex lock_;
  std::vector<MethodReference> declined_, by_cache_;
  std::vector<std::pair<MethodReference, MeglerInlineMemo::CameTo>> came_to_;
  std::atomic<uint32_t> taken_, left_, compared_, others_;

  DISALLOW_COPY_AND_ASSIGN(MeglerCompiledBefore);
};

}  // namespace art

#endif  // MEGLER_ANDROID9_ART_COMPILED_BEFORE_H_
