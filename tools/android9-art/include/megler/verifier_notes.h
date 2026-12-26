/*
 * What the next compile of the same DEX files is to know of what this one's verifier found, where dex2oat writes the DEX
 * files into the vdex (its --megler-verified=<file>; an app whose APK holds them compressed).
 *
 * Where they stay in the APK the vdex has the verifier's notes alone, and those are enough (megler/verified_before.h).
 * Where they go into the vdex dex2oat quickens them, and there the verifier says one thing more: which of a method's casts
 * cannot fail, for those are taken out. So this file is what the vdex would be without its DEX files, which is how
 * --megler-verified-before= reads it, and after that:
 *   by method, the places of the casts that cannot fail;
 *   by class that a DEX file names and the class path has, a hash of all it extends and implements. The verifier's notes say
 *     why a cast cannot fail, but not of one that can: with one interface more a class would make that one safe as well. So
 *     what names a class whose hash is another is verified again.
 */
#ifndef MEGLER_ANDROID9_ART_VERIFIER_NOTES_H_
#define MEGLER_ANDROID9_ART_VERIFIER_NOTES_H_

#include <stdint.h>
#include <string.h>

#include <algorithm>
#include <memory>
#include <string>
#include <vector>

#include "android-base/logging.h"
#include "base/array_ref.h"
#include "base/os.h"
#include "base/unix_file/fd_file.h"
#include "class_linker-inl.h"
#include "code_before.h"
#include "dex/dex_file-inl.h"
#include "dex/verification_results.h"
#include "dex/verified_method.h"
#include "framework_facts.h"
#include "mirror/class-inl.h"
#include "mirror/class_loader.h"
#include "mirror/iftable-inl.h"
#include "mirror/string.h"
#include "mirror/throwable.h"
#include "thread.h"
#include "vdex_file.h"
#include "verifier/verifier_deps.h"

namespace art {

class MeglerVerifierNotes {
 public:
  struct Of {  // A DEX file.
    std::vector<uint32_t> ancestry;  // Two each: a type's index and Ancestry() of its class; by index.
    std::vector<uint32_t> casts;     // Of each method that has some: its index | their number << 16, and their places.
    std::vector<uint32_t> methods;   // Where each method's begin in `casts` (once read).

    ArrayRef<const uint32_t> CastsOf(uint32_t method) const {
      const auto it = std::lower_bound(methods.begin(), methods.end(), method, [this](uint32_t at, uint32_t index) {
        return (casts[at] & 0xffffu) < index;
      });
      return it == methods.end() || (casts[*it] & 0xffffu) != method
          ? ArrayRef<const uint32_t>()
          : ArrayRef<const uint32_t>(casts.data() + *it + 1u, casts[*it] >> 16);
    }

    // Whether what was read is of the DEX file; then `methods` is right.
    bool IsOf(const DexFile& dex_file) {
      if (ancestry.size() % 2u != 0u) {
        return false;
      }
      for (size_t i = 0; i != ancestry.size(); i += 2u) {
        if (ancestry[i] >= dex_file.NumTypeIds()) {
          return false;
        }
      }
      for (size_t at = 0; at != casts.size(); at += 1u + (casts[at] >> 16)) {
        const uint32_t method = casts[at] & 0xffffu;
        if ((casts[at] >> 16) >= casts.size() - at || method >= dex_file.NumMethodIds() ||
            (!methods.empty() && method <= (casts[methods.back()] & 0xffffu))) {
          return false;
        }
        methods.push_back(at);
      }
      return true;
    }
  };

  std::vector<Of> files;
  uint32_t unnamed = 0u;  // What Unnamed() was.

  MeglerVerifierNotes() {}

  static uint32_t Ancestry(ObjPtr<mirror::Class> klass) REQUIRES_SHARED(Locks::mutator_lock_) {
    std::string storage;
    while (klass->IsArrayClass()) {
      klass = klass->GetComponentType();
    }
    uint64_t sum = klass->GetAccessFlags() & kAccJavaFlagsMask;
    for (ObjPtr<mirror::Class> of = klass; of != nullptr; of = of->GetSuperClass()) {
      sum = megler::Mix(sum, megler::OfString(of->GetDescriptor(&storage)));
    }
    for (int32_t i = 0, n = klass->GetIfTableCount(); i != n; ++i) {
      sum = megler::Mix(sum, megler::OfString(klass->GetIfTable()->GetInterface(i)->GetDescriptor(&storage)));
    }
    return megler::Short(sum);
  }

  // The same of the classes the verifier knows without a DEX file's naming them: of a constant, of what is caught.
  static uint32_t Unnamed() REQUIRES_SHARED(Locks::mutator_lock_) {
    return megler::Short(megler::Mix(
        megler::Mix(Ancestry(mirror::String::GetJavaLangString()), Ancestry(mirror::Class::GetJavaLangClass())),
        Ancestry(mirror::Throwable::GetJavaLangThrowable())));
  }

  // What the compile that has just verified `dex_files` knows of number `index` of them; for each once, by any thread.
  void Note(size_t index,
            const std::vector<const DexFile*>& dex_files,
            ObjPtr<mirror::ClassLoader> class_loader,
            VerificationResults* results,
            Thread* self) REQUIRES_SHARED(Locks::mutator_lock_) {
    const DexFile& dex_file = *dex_files[index];
    ClassLinker* const class_linker = Runtime::Current()->GetClassLinker();
    std::vector<bool> own(dex_file.NumTypeIds());
    for (uint32_t i = 0; i != dex_file.NumClassDefs(); ++i) {
      own[dex_file.GetClassDef(i).class_idx_.index_] = true;
    }
    for (uint32_t i = 0; i != dex_file.NumTypeIds(); ++i) {
      const char* const descriptor = dex_file.StringByTypeIdx(dex::TypeIndex(i));
      if (own[i] || (descriptor[0] != 'L' && descriptor[0] != '[')) {
        continue;
      }
      // (One that is not loaded nobody has asked for.)
      ObjPtr<mirror::Class> element = class_linker->LookupClass(self, descriptor, class_loader);
      while (element != nullptr && element->IsArrayClass()) {
        element = element->GetComponentType();
      }
      if (element == nullptr || element->IsPrimitive() || !element->IsResolved() ||
          std::find(dex_files.begin(), dex_files.end(), &element->GetDexFile()) != dex_files.end()) {
        continue;
      }
      files[index].ancestry.push_back(i);
      files[index].ancestry.push_back(Ancestry(element));
    }
    for (uint32_t i = 0; i != dex_file.NumMethodIds(); ++i) {
      const VerifiedMethod* const method = results->GetVerifiedMethod(MethodReference(&dex_file, i));
      const VerifiedMethod::SafeCastSet* const casts = method == nullptr ? nullptr : method->GetSafeCastSet();
      if (casts != nullptr && !casts->empty()) {
        CHECK_LE(casts->size(), 0xffffu);
        files[index].casts.push_back(i | (static_cast<uint32_t>(casts->size()) << 16));
        files[index].casts.insert(files[index].casts.end(), casts->begin(), casts->end());
      }
    }
  }

  bool Write(const std::string& path, const std::vector<const DexFile*>& dex_files, const verifier::VerifierDeps& deps) const {
    std::vector<uint8_t> noted;
    deps.Encode(dex_files, &noted);
    noted.resize(RoundUp(noted.size(), sizeof(uint32_t)));
    const VdexFile::VerifierDepsHeader header(dex_files.size(), noted.size(), /* has_dex_section */ false);
    std::vector<VdexFile::VdexChecksum> checksums;
    for (const DexFile* dex_file : dex_files) {
      checksums.push_back(dex_file->GetLocationChecksum());
    }
    std::vector<uint32_t> words = { unnamed };
    for (const Of& of : files) {
      words.push_back(of.ancestry.size());
      words.push_back(of.casts.size());
      words.insert(words.end(), of.ancestry.begin(), of.ancestry.end());
      words.insert(words.end(), of.casts.begin(), of.casts.end());
    }
    std::unique_ptr<File> file(OS::CreateEmptyFile(path.c_str()));
    if (file == nullptr || !file->WriteFully(&header, sizeof(header)) ||
        !file->WriteFully(checksums.data(), checksums.size() * sizeof(checksums[0])) ||
        !file->WriteFully(noted.data(), noted.size()) || !file->WriteFully(kMagic, sizeof(kMagic) - 1u) ||
        !file->WriteFully(words.data(), words.size() * sizeof(uint32_t)) || file->FlushCloseOrErase() != 0) {
      PLOG(WARNING) << "What the verifier found cannot be written for the next compile";
      unlink(path.c_str());
      return false;
    }
    LOG(INFO) << "What the verifier found kept for the next compile: " << noted.size() / KB << " KB of notes and "
              << words.size() * sizeof(uint32_t) / KB << " KB of casts and classes";
    return true;
  }

  // What stands behind the verifier's notes in `vdex`, which is of `dex_files`; null where there is nothing.
  static std::unique_ptr<MeglerVerifierNotes> Read(const VdexFile& vdex, const std::vector<const DexFile*>& dex_files) {
    const ArrayRef<const uint8_t> noted = vdex.GetVerifierDepsData();
    const uint8_t* const at = noted.data() + noted.size();
    const size_t size = vdex.End() - at;
    if (vdex.GetVerifierDepsHeader().HasDexSection() || !IsAligned<sizeof(uint32_t)>(at) || size < sizeof(kMagic) - 1u ||
        memcmp(at, kMagic, sizeof(kMagic) - 1u) != 0) {
      return nullptr;
    }
    const uint32_t* word = reinterpret_cast<const uint32_t*>(at + sizeof(kMagic) - 1u);
    size_t left = (size - (sizeof(kMagic) - 1u)) / sizeof(uint32_t);
    std::unique_ptr<MeglerVerifierNotes> notes(new MeglerVerifierNotes);
    if (left == 0u) {
      return nullptr;
    }
    notes->unnamed = *word++;
    --left;
    for (const DexFile* dex_file : dex_files) {
      if (left < 2u || word[0] > left - 2u || word[1] > left - 2u - word[0]) {
        return nullptr;
      }
      const uint32_t* const ancestry = word + 2;
      const uint32_t* const casts = ancestry + word[0];
      const uint32_t* const end = casts + word[1];
      notes->files.push_back(Of { { ancestry, casts }, { casts, end }, {} });
      if (!notes->files.back().IsOf(*dex_file)) {
        return nullptr;
      }
      left -= end - word;
      word = end;
    }
    return notes;
  }

 private:
  static constexpr char kMagic[] = "MGCASTS1";

  DISALLOW_COPY_AND_ASSIGN(MeglerVerifierNotes);
};

}  // namespace art

#endif  // MEGLER_ANDROID9_ART_VERIFIER_NOTES_H_
