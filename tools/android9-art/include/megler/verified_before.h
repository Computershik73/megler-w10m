/*
 * An earlier compile's verification, used again (dex2oat's --megler-verified-before=<that compile's vdex>).
 *
 * An app is compiled again when Megler's framework or the boot image changed; its APK is the same. What the verifier found
 * of its classes then depends on what it asked about the classes ahead of them on the class path, and all of that is in the
 * vdex: which of them it found and with what access, which class has the field or the method, what may be assigned to what
 * (runtime/verifier/verifier_deps.h, what Android's own dex2oat goes by after an update of the system). Asked again, most
 * of it is as it was.
 *
 * Android's dex2oat takes the word of such a vdex for all of the app or for none of it, and then leaves the classes it could
 * not verify at compile time uncompiled. Here it is taken for each DEX file, and there for each class: the earlier compile
 * verified it, and it names nothing that is not as it was. Every other class is verified as if there were no such vdex. So
 * what is compiled is the same, byte for byte, as without one.
 *
 * The vdex has nothing of what the verifier asked about the app's own classes, which are what they were -- but for one the
 * class path has now as well, which is found there from now on, or no longer has; for one that cannot be loaded any more, as
 * what it extends has become final; and for those that extend or implement a class that is not what it was. They and whatever
 * names one of them are verified again, be it of another DEX file, which matters where they are verified one by one.
 *
 * For that the compiler has to find the classes loaded that the verifier would have loaded for the methods it reads: the
 * type of an expression is known only where its class is there (ReferenceTypePropagation, LookupResolvedType). They are
 * loaded here, each name in a DEX file once.
 *
 * Where dex2oat quickens the DEX files the verifier says which of a method's casts cannot fail as well: those the earlier
 * compile left beside its vdex (megler/verifier_notes.h).
 */
#ifndef MEGLER_ANDROID9_ART_VERIFIED_BEFORE_H_
#define MEGLER_ANDROID9_ART_VERIFIED_BEFORE_H_

#include <stdint.h>
#include <string.h>

#include <algorithm>
#include <atomic>
#include <functional>
#include <memory>
#include <mutex>
#include <unordered_map>
#include <unordered_set>
#include <utility>
#include <vector>

#include "art_field-inl.h"
#include "art_method-inl.h"
#include "base/macros.h"
#include "base/mutex.h"
#include "class_linker-inl.h"
#include "dex/code_item_accessors-inl.h"
#include "dex/dex_file-inl.h"
#include "dex/dex_file_exception_helpers.h"
#include "dex/dex_instruction-inl.h"
#include "dex/utf.h"
#include "dex/verification_results.h"
#include "handle_scope-inl.h"
#include "megler/verifier_notes.h"
#include "mirror/class-inl.h"
#include "mirror/class_loader.h"
#include "mirror/dex_cache-inl.h"
#include "oat_file.h"
#include "scoped_thread_state_change-inl.h"
#include "thread.h"
#include "verifier/verifier_deps.h"

namespace art {

class MeglerVerifiedBefore {
 public:
  using Runner = std::function<void(size_t, const std::function<void(size_t)>&)>;

  // `deps`: what the earlier compile noted for `dex_files`. `notes`: what more, where they are quickened, or null. `ahead`: the
  // DEX files ahead of them on the class path, after the boot class path's. `compiles`: whether methods are compiled after this.
  MeglerVerifiedBefore(const std::vector<const DexFile*>& dex_files,
                       const std::vector<const DexFile*>& ahead,
                       std::unique_ptr<verifier::VerifierDeps> deps,
                       std::unique_ptr<MeglerVerifierNotes> notes,
                       bool compiles)
      : deps_(std::move(deps)), notes_(std::move(notes)), compiles_(compiles || notes_ != nullptr), files_(dex_files.size()),
        taken_(0u) {
    for (size_t i = 0; i != dex_files.size(); ++i) {
      files_[i].dex_file = dex_files[i];
      by_dex_file_.emplace(dex_files[i], &files_[i]);
    }
    for (const DexFile* dex_file : Runtime::Current()->GetClassLinker()->GetBootClassPath()) {
      AddAhead(*dex_file);
    }
    for (const DexFile* dex_file : ahead) {
      AddAhead(*dex_file);
    }
  }

  // (Of DEX files that are compiled one by one a class may be asked for again with a later one's class loader.)
  uint32_t NumberTaken(uint32_t of) const { return std::min(taken_.load(std::memory_order_relaxed), of); }

  // Before the classes of `dex_files` are verified, whose class loader is `class_loader`. What was noted of the class path is
  // asked once for all DEX files, where each has a class loader of its own (quicken, verify) as well: it says nothing of which.
  // What still holds goes over to `now`, the notes of this compile, as if noted by it.
  void Ask(jobject class_loader, const std::vector<const DexFile*>& dex_files, verifier::VerifierDeps* now, const Runner& run)
      REQUIRES(!Locks::mutator_lock_) {
    if (deps_ != nullptr) {
      run(files_.size(), [&](size_t index) {
        FindHidden(&files_[index]);
        AskNoted(index, class_loader);
      });
      GiveOver(now);
      if (dex_files.size() != files_.size()) {
        FindOthers(run);
      }
    }
    std::vector<const char*> own;
    for (const DexFile* dex_file : dex_files) {
      for (uint32_t i = 0; i != dex_file->NumClassDefs(); ++i) {
        own.push_back(dex_file->StringByTypeIdx(dex_file->GetClassDef(i).class_idx_));
      }
      const std::vector<const char*>& others = by_dex_file_.find(dex_file)->second->others;
      own.insert(own.end(), others.begin(), others.end());
    }
    run((own.size() + kPiece - 1u) / kPiece, [&](size_t i) { AskOwn(own, i * kPiece, class_loader); });
    run(dex_files.size(), [&](size_t i) {
      File& file = *by_dex_file_.find(dex_files[i])->second;
      if (file.holds) {
        MarkChanged(&file, *now);
        file.ready = true;
      }
      file.changed = verifier::VerifierDeps::MeglerChanged();
    });
  }

  // Whether `klass` is as good as verified. Then its methods are in `results`, where there are any, as the verifier puts them.
  bool Verified(Thread* self, mirror::Class* klass, VerificationResults* results)
      REQUIRES_SHARED(Locks::mutator_lock_) {
    const DexFile& dex_file = klass->GetDexFile();
    auto it = by_dex_file_.find(&dex_file);
    if (it == by_dex_file_.end() || !it->second->ready) {
      return false;
    }
    File& file = *it->second;
    const uint16_t class_def_index = klass->GetDexClassDefIndex();
    if (class_def_index >= file.verified.size() || !file.verified[class_def_index] ||
        (file.look && file.types[dex_file.GetClassDef(class_def_index).class_idx_.index_])) {
      return false;
    }
    const uint8_t* class_data = dex_file.GetClassData(dex_file.GetClassDef(class_def_index));
    if (class_data != nullptr) {
      if (file.look || compiles_) {
        StackHandleScope<2> hs(self);
        Handle<mirror::DexCache> dex_cache(hs.NewHandle(klass->GetDexCache()));
        Handle<mirror::ClassLoader> class_loader(hs.NewHandle(klass->GetClassLoader()));
        ClassDataItemIterator methods(dex_file, class_data);
        for (methods.SkipAllFields(); methods.HasNextMethod(); methods.Next()) {
          if (methods.GetMethodCodeItem() != nullptr &&
              !LookThrough(self, &file, methods.GetMemberIndex(), methods.GetMethodCodeItem(), dex_cache, class_loader)) {
            return false;
          }
        }
      }
      if (results != nullptr) {
        ClassDataItemIterator methods(dex_file, class_data);
        for (methods.SkipAllFields(); methods.HasNextMethod(); methods.Next()) {
          if (methods.GetMethodCodeItem() != nullptr) {
            const MethodReference method(&dex_file, methods.GetMemberIndex());
            const ArrayRef<const uint32_t> casts =
                notes_ == nullptr ? ArrayRef<const uint32_t>() : notes_->files[&file - files_.data()].CastsOf(method.index);
            results->CreateVerifiedMethodFor(method, casts.data(), casts.size());
          }
        }
      }
    }
    taken_.fetch_add(1u, std::memory_order_relaxed);
    return true;
  }

 private:
  using Bits = std::unique_ptr<std::atomic<uint32_t>[]>;

  struct File {
    const DexFile* dex_file = nullptr;
    bool all_types = false;       // `changed` has every class that is not what it was, whatever else holds.
    bool holds = false;           // What was noted holds, but for `changed`.
    bool ready = false;           // It can be asked for its classes.
    bool look = false;            // Something did change.
    std::vector<bool> verified;   // By class definition: verified by the earlier compile.
    std::vector<const char*> hidden;  // Classes it defines that the class path has now and had not.
    std::vector<const char*> others;  // Classes of later files to ask for with its own (FindOthers).
    verifier::VerifierDeps::MeglerChanged changed;
    std::vector<bool> types, fields, methods;  // By index in the file: not what it was (where `look`).
    Bits loaded_types, loaded_fields, loaded_methods;  // By index in the file: loaded already (where `compiles_`).
  };

  struct HashDescriptor {
    size_t operator()(const char* descriptor) const { return ComputeModifiedUtf8Hash(descriptor); }
  };
  struct SameDescriptor {
    bool operator()(const char* a, const char* b) const { return strcmp(a, b) == 0; }
  };

  using Descriptors = std::unordered_set<const char*, HashDescriptor, SameDescriptor>;

  static constexpr uint32_t kPiece = 256u;  // Classes asked for at a time.
  static constexpr uint32_t kSafe = 0xfffffffeu, kAhead = 0xffffffffu;  // NumberOf(): nothing can be wrong with it.

  // Asks what was noted for DEX file number `index` again. For each file once, by any thread.
  void AskNoted(size_t index, jobject jclass_loader) REQUIRES(!Locks::mutator_lock_) {
    ScopedObjectAccess soa(Thread::Current());
    StackHandleScope<1> hs(soa.Self());
    Handle<mirror::ClassLoader> class_loader(hs.NewHandle(soa.Decode<mirror::ClassLoader>(jclass_loader)));
    File& file = files_[index];
    const DexFile& dex_file = *file.dex_file;
    file.holds = deps_->MeglerWhatChanged(class_loader, dex_file, soa.Self(), &file.changed);
    file.all_types = file.changed.all_types &&
        (notes_ == nullptr || (notes_->unnamed == MeglerVerifierNotes::Unnamed() &&
                               AskAncestry(notes_->files[index].ancestry, &file, class_loader, soa.Self())));
    if (!file.holds || !file.all_types) {
      LOG(INFO) << "The earlier verification of " << dex_file.GetLocation() << " does not hold any more";
      return;
    }
    std::vector<bool> not_verified(dex_file.NumTypeIds());
    for (dex::TypeIndex type_idx : deps_->GetUnverifiedClasses(dex_file)) {
      if (type_idx.index_ < not_verified.size()) {
        not_verified[type_idx.index_] = true;
      }
    }
    file.verified.resize(dex_file.NumClassDefs());
    for (size_t i = 0; i != file.verified.size(); ++i) {
      file.verified[i] = !not_verified[dex_file.GetClassDef(i).class_idx_.index_];
    }
    if (compiles_) {
      file.loaded_types = MakeBits(dex_file.NumTypeIds());
      file.loaded_fields = MakeBits(dex_file.NumFieldIds());
      file.loaded_methods = MakeBits(dex_file.NumMethodIds());
    }
  }

  // Once all have been asked. Where not all that changed is known none can be taken: another file's class may extend one that did.
  void GiveOver(verifier::VerifierDeps* now) {
    const bool all = std::all_of(files_.begin(), files_.end(), [](const File& file) { return file.all_types; });
    changed_ = NotWhatTheyWere();
    for (File& file : files_) {
      file.holds = file.holds && all;
      if (file.holds) {
        now->MeglerTakeOver(deps_.get(), *file.dex_file, file.changed);
      }
    }
    deps_.reset();
  }

  // Where the DEX files are verified one by one, which is in their order: the later files' classes each names that may not be
  // loaded any more. Those are the ones that extend or implement a class of the class path, be it through others of the app's.
  // Each is asked for once, with the first file that names it: `lost_` keeps what was found.
  void FindOthers(const Runner& run) {
    std::vector<uint32_t> first(1u, 0u);  // The number of each file's first class, and how many there are.
    for (const File& file : files_) {
      first.push_back(first.back() + file.dex_file->NumClassDefs());
    }
    std::vector<std::vector<uint32_t>> numbers(files_.size());  // By file and type: NumberOf() it, or what it is an array of.
    run(files_.size(), [&](size_t index) {
      const DexFile& dex_file = *files_[index].dex_file;
      numbers[index].resize(dex_file.NumTypeIds());
      for (uint32_t i = 0; i != dex_file.NumTypeIds(); ++i) {
        numbers[index][i] = NumberOf(ElementOf(dex_file, i), first);
      }
    });
    std::vector<bool> such(first.back());
    std::vector<bool> asked(first.back());
    for (bool more = true; more; ) {
      more = false;
      for (size_t index = 0; index != files_.size(); ++index) {
        const DexFile& dex_file = *files_[index].dex_file;
        for (uint32_t i = 0; i != dex_file.NumClassDefs(); ++i) {
          if (!such[first[index] + i] &&
              ExtendsOne(dex_file, dex_file.GetClassDef(i), [&](dex::TypeIndex type_idx) -> bool {
                const uint32_t number = numbers[index][type_idx.index_];
                return number == kAhead || (number != kSafe && such[number]);
              })) {
            such[first[index] + i] = true;
            more = true;
          }
        }
      }
    }
    for (size_t index = 0; index != files_.size(); ++index) {
      for (uint32_t i = 0; i != numbers[index].size(); ++i) {
        const uint32_t number = numbers[index][i];
        if (number >= first[index + 1u] && number < first.back() && such[number] && !asked[number]) {
          asked[number] = true;
          files_[index].others.push_back(ElementOf(*files_[index].dex_file, i));
        }
      }
    }
  }

  static const char* ElementOf(const DexFile& dex_file, uint32_t type) {
    const char* const descriptor = dex_file.StringByTypeIdx(dex::TypeIndex(type));
    return descriptor + strspn(descriptor, "[");
  }

  // Which of the app's classes it is, counted through the DEX files; kAhead: none, but one of the class path or of nowhere.
  uint32_t NumberOf(const char* descriptor, const std::vector<uint32_t>& first) const {
    if (descriptor[0] != 'L' || strcmp(descriptor, "Ljava/lang/Object;") == 0) {
      return kSafe;
    }
    if (ahead_.find(descriptor) != ahead_.end()) {
      return kAhead;
    }
    const size_t hash = ComputeModifiedUtf8Hash(descriptor);
    for (size_t i = 0; i != files_.size(); ++i) {
      const DexFile& dex_file = *files_[i].dex_file;
      const DexFile::ClassDef* const class_def = OatDexFile::FindClassDef(dex_file, descriptor, hash);
      if (class_def != nullptr) {
        return first[i] + dex_file.GetIndexForClassDef(*class_def);
      }
    }
    return kAhead;
  }

  // Whether `such` says so of what the class extends or implements itself.
  template <typename Such>
  static bool ExtendsOne(const DexFile& dex_file, const DexFile::ClassDef& class_def, const Such& such) {
    if (class_def.superclass_idx_.IsValid() && such(class_def.superclass_idx_)) {
      return true;
    }
    const DexFile::TypeList* const interfaces = dex_file.GetInterfacesList(class_def);
    for (uint32_t i = 0, n = interfaces == nullptr ? 0u : interfaces->Size(); i != n; ++i) {
      if (such(interfaces->GetTypeItem(i).type_idx_)) {
        return true;
      }
    }
    return false;
  }

  // Which of the classes from number `begin` on cannot be loaded: goes to `lost_`.
  void AskOwn(const std::vector<const char*>& own, size_t begin, jobject jclass_loader) REQUIRES(!Locks::mutator_lock_) {
    ScopedObjectAccess soa(Thread::Current());
    StackHandleScope<1> hs(soa.Self());
    Handle<mirror::ClassLoader> class_loader(hs.NewHandle(soa.Decode<mirror::ClassLoader>(jclass_loader)));
    ClassLinker* const class_linker = Runtime::Current()->GetClassLinker();
    for (size_t i = begin, end = std::min<size_t>(begin + kPiece, own.size()); i != end; ++i) {
      if (class_linker->FindClass(soa.Self(), own[i], class_loader) == nullptr) {
        soa.Self()->ClearException();
        std::lock_guard<std::mutex> hold(lock_);
        lost_.insert(own[i]);
      }
    }
  }

  // Says of which of the class path's classes the ancestry is another. False where nothing can be made of that.
  static bool AskAncestry(const std::vector<uint32_t>& ancestry,
                          File* file,
                          Handle<mirror::ClassLoader> class_loader,
                          Thread* self) REQUIRES_SHARED(Locks::mutator_lock_) {
    static constexpr size_t kMost = 256u;
    ClassLinker* const class_linker = Runtime::Current()->GetClassLinker();
    std::vector<uint32_t>* const changed = &file->changed.types;
    for (size_t i = 0; i != ancestry.size(); i += 2u) {
      const char* const descriptor = file->dex_file->StringByTypeIdx(dex::TypeIndex(ancestry[i]));
      ObjPtr<mirror::Class> klass = class_linker->FindClass(self, descriptor, class_loader);
      if (klass == nullptr) {
        self->ClearException();
      }
      if ((klass == nullptr || MeglerVerifierNotes::Ancestry(klass) != ancestry[i + 1u]) &&
          std::find(changed->begin(), changed->end(), ancestry[i]) == changed->end()) {
        if (changed->size() == kMost) {
          return false;
        }
        changed->push_back(ancestry[i]);
      }
    }
    return true;
  }

  void AddAhead(const DexFile& dex_file) {
    for (uint32_t i = 0; i != dex_file.NumClassDefs(); ++i) {
      ahead_.insert(dex_file.StringByTypeIdx(dex_file.GetClassDef(i).class_idx_));
    }
  }

  // Whether the earlier compile found the class ahead of the app's own already: then something of it is noted.
  bool WasAhead(const char* descriptor) const {
    for (const File& file : files_) {
      const DexFile::TypeId* type_id = file.dex_file->FindTypeId(descriptor);
      if (type_id != nullptr &&
          deps_->MeglerFoundAhead(*file.dex_file, file.dex_file->GetIndexForTypeId(*type_id))) {
        return true;
      }
    }
    return false;
  }

  void FindHidden(File* file) const {
    const DexFile& dex_file = *file->dex_file;
    for (uint32_t i = 0; i != dex_file.NumClassDefs(); ++i) {
      const char* const descriptor = dex_file.StringByTypeIdx(dex_file.GetClassDef(i).class_idx_);
      if (ahead_.find(descriptor) != ahead_.end() && !WasAhead(descriptor)) {
        file->hidden.push_back(descriptor);
      }
    }
  }

  // The classes that are not what they were: those the notes say so of (of which one may be the app's own now), those of the
  // app the class path has now and had not, and every class of the app that extends or implements one of them.
  Descriptors NotWhatTheyWere() const {
    Descriptors changed;
    for (const File& file : files_) {
      const DexFile& dex_file = *file.dex_file;
      for (uint32_t i : file.changed.types) {
        changed.insert(dex_file.StringByTypeIdx(dex::TypeIndex(i)));
      }
      changed.insert(file.hidden.begin(), file.hidden.end());
    }
    for (size_t before = 0u; changed.size() != before; ) {
      before = changed.size();
      for (const File& file : files_) {
        const DexFile& dex_file = *file.dex_file;
        const std::vector<bool> types = TypesOf(dex_file, changed);
        for (uint32_t i = 0; i != dex_file.NumClassDefs(); ++i) {
          const DexFile::ClassDef& class_def = dex_file.GetClassDef(i);
          if (ExtendsOne(dex_file, class_def, [&](dex::TypeIndex type_idx) -> bool { return types[type_idx.index_]; })) {
            changed.insert(dex_file.StringByTypeIdx(class_def.class_idx_));
          }
        }
      }
    }
    return changed;
  }

  // By index: the file's types that are one of `classes`, or an array of one.
  static std::vector<bool> TypesOf(const DexFile& dex_file, const Descriptors& classes) {
    std::vector<bool> types(dex_file.NumTypeIds());
    if (classes.empty()) {
      return types;
    }
    // (They are in the order of their names, so that the arrays are the last.)
    size_t i = types.size();
    for (; i != 0u; --i) {
      const char* const descriptor = dex_file.StringByTypeIdx(dex::TypeIndex(i - 1u));
      if (descriptor[0] != '[') {
        break;
      }
      types[i - 1u] = classes.find(descriptor) != classes.end() ||
          classes.find(descriptor + strspn(descriptor, "[")) != classes.end();
    }
    if (classes.size() < i / 16u) {  // A few are looked for; else each name is.
      for (const char* descriptor : classes) {
        const DexFile::TypeId* const type_id = dex_file.FindTypeId(descriptor);
        if (type_id != nullptr) {
          types[dex_file.GetIndexForTypeId(*type_id).index_] = true;
        }
      }
    } else {
      while (i-- != 0u) {
        types[i] = classes.find(dex_file.StringByTypeIdx(dex::TypeIndex(i))) != classes.end();
      }
    }
    return types;
  }

  // What of the file is not what it was, for looking a class through. With a class goes all that names it: the fields and
  // the methods of it, a field of its type, a method that takes or gives one.
  void MarkChanged(File* file, const verifier::VerifierDeps& now) const {
    const verifier::VerifierDeps::MeglerChanged& changed = file->changed;
    const DexFile& dex_file = *file->dex_file;
    file->types = TypesOf(dex_file, changed_);
    const std::vector<bool> lost = TypesOf(dex_file, lost_);
    for (size_t i = 0; i != lost.size(); ++i) {
      if (lost[i] && !now.MeglerNotFound(dex_file, dex::TypeIndex(i))) {  // (Else it could not be loaded then either.)
        file->types[i] = true;
      }
    }
    const size_t types = std::count(file->types.begin(), file->types.end(), true);
    file->look = types != 0u || !changed.fields.empty() || !changed.methods.empty();
    if (!file->look) {
      return;
    }
    LOG(INFO) << types << " classes, " << changed.fields.size() << " fields and " << changed.methods.size()
              << " methods " << dex_file.GetLocation() << " names are not what they were";
    file->fields.resize(dex_file.NumFieldIds());
    file->methods.resize(dex_file.NumMethodIds());
    for (uint32_t i : changed.fields) {
      file->fields[i] = true;
    }
    for (uint32_t i : changed.methods) {
      file->methods[i] = true;
    }
    if (types == 0u) {
      return;
    }
    std::vector<bool> prototypes(dex_file.NumProtoIds());
    for (size_t i = 0; i != prototypes.size(); ++i) {
      prototypes[i] = NamesChanged(*file, dex_file.GetProtoId(i));
    }
    for (size_t i = 0; i != file->fields.size(); ++i) {
      const DexFile::FieldId& field_id = dex_file.GetFieldId(i);
      if (file->types[field_id.class_idx_.index_] || file->types[field_id.type_idx_.index_]) {
        file->fields[i] = true;
      }
    }
    for (size_t i = 0; i != file->methods.size(); ++i) {
      const DexFile::MethodId& method_id = dex_file.GetMethodId(i);
      if (file->types[method_id.class_idx_.index_] || prototypes[method_id.proto_idx_]) {
        file->methods[i] = true;
      }
    }
  }

  static bool NamesChanged(const File& file, const DexFile::ProtoId& prototype) {
    if (file.types[prototype.return_type_idx_.index_]) {
      return true;
    }
    const DexFile::TypeList* parameters = file.dex_file->GetProtoParameters(prototype);
    for (uint32_t i = 0, n = parameters == nullptr ? 0u : parameters->Size(); i != n; ++i) {
      if (file.types[parameters->GetTypeItem(i).type_idx_.index_]) {
        return true;
      }
    }
    return false;
  }

  static Bits MakeBits(size_t count) {
    Bits bits(new std::atomic<uint32_t>[count / 32u + 1u]);
    for (size_t i = 0; i != count / 32u + 1u; ++i) {
      bits[i].store(0u, std::memory_order_relaxed);
    }
    return bits;
  }

  // Whether `bits` had it already; it has it from now on.
  static bool Had(const Bits& bits, uint32_t index) {
    std::atomic<uint32_t>& word = bits[index / 32u];
    const uint32_t bit = 1u << (index % 32u);
    return (word.load(std::memory_order_relaxed) & bit) != 0u ||
           (word.fetch_or(bit, std::memory_order_relaxed) & bit) != 0u;
  }

  void LoadType(Thread* self,
                File* file,
                dex::TypeIndex type_idx,
                Handle<mirror::DexCache> dex_cache,
                Handle<mirror::ClassLoader> class_loader) REQUIRES_SHARED(Locks::mutator_lock_) {
    if (Had(file->loaded_types, type_idx.index_)) {
      return;
    }
    const char first = file->dex_file->StringByTypeIdx(type_idx)[0];
    if (first != 'L' && first != '[') {
      return;
    }
    if (Runtime::Current()->GetClassLinker()->ResolveType(type_idx, dex_cache, class_loader) == nullptr) {
      self->ClearException();
    }
  }

  void LoadPrototype(Thread* self,
                     File* file,
                     const DexFile::ProtoId& prototype,
                     bool with_return_type,
                     Handle<mirror::DexCache> dex_cache,
                     Handle<mirror::ClassLoader> class_loader) REQUIRES_SHARED(Locks::mutator_lock_) {
    if (with_return_type) {
      LoadType(self, file, prototype.return_type_idx_, dex_cache, class_loader);
    }
    const DexFile::TypeList* parameters = file->dex_file->GetProtoParameters(prototype);
    for (uint32_t i = 0, n = parameters == nullptr ? 0u : parameters->Size(); i != n; ++i) {
      LoadType(self, file, parameters->GetTypeItem(i).type_idx_, dex_cache, class_loader);
    }
  }

  // As MethodVerifier::ResolveMethodAndCheckAccess and what follows it for an invoke.
  void LoadMethod(Thread* self,
                  File* file,
                  uint32_t method_idx,
                  Handle<mirror::DexCache> dex_cache,
                  Handle<mirror::ClassLoader> class_loader) REQUIRES_SHARED(Locks::mutator_lock_) {
    if (Had(file->loaded_methods, method_idx)) {
      return;
    }
    ClassLinker* const class_linker = Runtime::Current()->GetClassLinker();
    const DexFile::MethodId& method_id = file->dex_file->GetMethodId(method_idx);
    ArtMethod* method = nullptr;
    ObjPtr<mirror::Class> klass = class_linker->ResolveType(method_id.class_idx_, dex_cache, class_loader);
    if (klass == nullptr) {
      self->ClearException();
    } else {
      method = dex_cache->GetResolvedMethod(method_idx, class_linker->GetImagePointerSize());
      if (method == nullptr) {
        method = class_linker->FindResolvedMethod(klass, dex_cache.Get(), class_loader.Get(), method_idx);
      }
    }
    const bool returns = method != nullptr && method->ResolveReturnType() != nullptr;
    if (!returns) {
      self->ClearException();
    }
    LoadPrototype(self, file, file->dex_file->GetMethodPrototype(method_id), !returns, dex_cache, class_loader);
  }

  // As MethodVerifier::GetStaticField and GetInstanceField, and VerifyISFieldAccess, which ask for the field's type.
  void LoadField(Thread* self,
                 File* file,
                 uint32_t field_idx,
                 Handle<mirror::DexCache> dex_cache,
                 Handle<mirror::ClassLoader> class_loader) REQUIRES_SHARED(Locks::mutator_lock_) {
    if (Had(file->loaded_fields, field_idx)) {
      return;
    }
    ArtField* field =
        Runtime::Current()->GetClassLinker()->ResolveFieldJLS(field_idx, dex_cache, class_loader);
    if (field == nullptr) {
      self->ClearException();
      LoadType(self, file, file->dex_file->GetFieldId(field_idx).type_idx_, dex_cache, class_loader);
    } else if (field->ResolveType() == nullptr) {
      self->ClearException();
    }
  }

  // Goes over what the method names. False where something of it is not what it was, or an instruction is one of the few
  // for which it is not worked out here what the verifier loads: then the class is verified.
  bool LookThrough(Thread* self,
                   File* file,
                   uint32_t method_idx,
                   const DexFile::CodeItem* code_item,
                   Handle<mirror::DexCache> dex_cache,
                   Handle<mirror::ClassLoader> class_loader) REQUIRES_SHARED(Locks::mutator_lock_) {
    const DexFile& dex_file = *file->dex_file;
    const DexFile::ProtoId& own = dex_file.GetMethodPrototype(dex_file.GetMethodId(method_idx));
    CodeItemDataAccessor accessor(dex_file, code_item);
    if (file->look) {
      if (NamesChanged(*file, own)) {
        return false;
      }
      if (accessor.TriesSize() != 0u) {
        const uint8_t* handlers = accessor.GetCatchHandlerData();
        for (uint32_t i = 0, n = DecodeUnsignedLeb128(&handlers); i != n; ++i) {
          CatchHandlerIterator handler(handlers);
          for (; handler.HasNext(); handler.Next()) {
            const dex::TypeIndex type_idx = handler.GetHandlerTypeIndex();
            if (type_idx.IsValid() && file->types[type_idx.index_]) {
              return false;
            }
          }
          handlers = handler.EndDataPointer();
        }
      }
    }
    if (compiles_) {
      LoadPrototype(self, file, own, /* with_return_type */ true, dex_cache, class_loader);
    }
    for (const DexInstructionPcPair& pair : accessor) {
      const Instruction& instruction = pair.Inst();
      const Instruction::Code opcode = instruction.Opcode();
      switch (Instruction::IndexTypeOf(opcode)) {
        case Instruction::kIndexTypeRef: {
          const dex::TypeIndex type_idx(IndexOf(instruction, opcode));
          if (file->look && file->types[type_idx.index_]) {
            return false;
          }
          if (compiles_) {
            LoadType(self, file, type_idx, dex_cache, class_loader);
          }
          break;
        }
        case Instruction::kIndexFieldRef: {
          const uint32_t field_idx = IndexOf(instruction, opcode);
          if (file->look && file->fields[field_idx]) {
            return false;
          }
          if (compiles_) {
            LoadField(self, file, field_idx, dex_cache, class_loader);
          }
          break;
        }
        case Instruction::kIndexMethodRef: {
          const uint32_t called_idx = IndexOf(instruction, opcode);
          if (file->look && file->methods[called_idx]) {
            return false;
          }
          if (compiles_) {
            LoadMethod(self, file, called_idx, dex_cache, class_loader);
          }
          break;
        }
        case Instruction::kIndexMethodAndProtoRef:
        case Instruction::kIndexCallSiteRef:
        case Instruction::kIndexMethodHandleRef:
        case Instruction::kIndexProtoRef:
          return false;
        default:
          break;
      }
    }
    return true;
  }

  // An instruction's index into the DEX file: of a type, a field or a method.
  static uint32_t IndexOf(const Instruction& instruction, Instruction::Code opcode) {
    switch (Instruction::FormatOf(opcode)) {
      case Instruction::k21c: return instruction.VRegB_21c();
      case Instruction::k22c: return instruction.VRegC_22c();
      case Instruction::k35c: return instruction.VRegB_35c();
      case Instruction::k3rc: return instruction.VRegB_3rc();
      default:
        LOG(FATAL) << "No index in " << instruction.Name();
        UNREACHABLE();
    }
  }

  std::unique_ptr<verifier::VerifierDeps> deps_;
  const std::unique_ptr<MeglerVerifierNotes> notes_;
  const bool compiles_;
  Descriptors ahead_;    // The classes ahead of the app's.
  Descriptors changed_;  // NotWhatTheyWere().
  std::mutex lock_;
  Descriptors lost_;     // Of the DEX files asked about so far and of what they name, the app's classes that cannot be loaded.
  std::vector<File> files_;
  std::unordered_map<const DexFile*, File*> by_dex_file_;
  std::atomic<uint32_t> taken_;

  DISALLOW_COPY_AND_ASSIGN(MeglerVerifiedBefore);
};

}  // namespace art

#endif  // MEGLER_ANDROID9_ART_VERIFIED_BEFORE_H_
