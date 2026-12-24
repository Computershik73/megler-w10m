// What a thread of the compiler remembers while it verifies an app's methods, one after another: which class a type's
// name stands for, and what an index of the DEX file gave in the method at hand.
//
// Android 9's verifier has a list of types for each method and nothing longer: the class of every parameter of every call
// was looked up by its name in each method anew (its hash, a lock all threads share, the tables of the boot classes and
// the app's), and in the method's own list each was sought by going through it and comparing names. All of it gives the
// same answer each time, which is what makes it safe to remember: a name of a DEX file, by its address, gives one class
// for a class loader; and a method's list only grows, so that what was first found in it always is.
//
// One for each thread that verifies ahead of time, in its VerifierDeps; a running app's verifier has none and does
// everything as before. While the VerifierDeps is a thread's the garbage collector goes over the classes here with the
// thread's own (memoryroots, patch-art.py); as it is taken off the thread they are forgotten, for of DEX files compiled one
// by one each has a class loader of its own, and the next one's may be where the last one's was.
#ifndef MEGLER_VERIFIER_MEMORY_H_
#define MEGLER_VERIFIER_MEMORY_H_

#include <stddef.h>
#include <stdint.h>

#include "base/macros.h"
#include "gc_root.h"

namespace art {

class ArtMethod;
class DexFile;

namespace mirror {
class Class;
class ClassLoader;
}  // namespace mirror

namespace verifier {

class RegType;

class MeglerVerifierMemory {
 public:
  // `method`, in each: the number (NewMethod) of the method being verified that `type` or `result` belongs to.
  struct Named {
    const char* name;            // a descriptor in a DEX file, known by its address
    GcRoot<mirror::Class> klass;  // what it stands for, or null: not known
    uint32_t method;
    const RegType* type;
  };
  struct Typed {
    uint32_t method;
    uint32_t key;
    const RegType* type;
  };
  struct Called {
    uint32_t method;
    uint32_t key;
    ArtMethod* result;
  };
  struct Numbered {
    const DexFile* dex_file;
    const char* name;
    uint32_t string_idx;
  };

  MeglerVerifierMemory() {}

  uint32_t NewMethod() { return ++methods_; }

  // A descriptor's entry, with `klass` as `loader` has it: another loader's are forgotten first.
  Named* OfName(mirror::ClassLoader* loader, const char* name) REQUIRES_SHARED(Locks::mutator_lock_) {
    if (UNLIKELY(loader_.Read<kWithoutReadBarrier>() != loader)) {
      for (Named& n : names_) {
        n = Named();
      }
      loader_ = GcRoot<mirror::ClassLoader>(loader);
    }
    Named* n = &names_[Slot(reinterpret_cast<uintptr_t>(name), kNames)];
    if (n->name != name) {
      n->name = name;
      n->klass = GcRoot<mirror::Class>();
      n->method = 0;
    }
    return n;
  }

  Typed* OfClass(mirror::Class* klass, bool precise) {
    return &classes_[precise ? 1 : 0][Slot(reinterpret_cast<uintptr_t>(klass) >> 3, kClasses)];
  }
  Typed* OfClassIndex(uint32_t key) { return &class_indexes_[key % kIndexes]; }
  Called* OfMethodIndex(uint32_t key) { return &method_indexes_[key % kIndexes]; }

  Numbered* OfString(const DexFile* dex_file, const char* name) {
    return &strings_[Slot(reinterpret_cast<uintptr_t>(name) ^ (reinterpret_cast<uintptr_t>(dex_file) >> 4), kStrings)];
  }

  void VisitRoots(RootVisitor* visitor, const RootInfo& info) REQUIRES_SHARED(Locks::mutator_lock_) {
    BufferedRootVisitor<kDefaultBufferedRootCount> buffered(visitor, info);
    buffered.VisitRootIfNonNull(loader_);
    for (Named& n : names_) {
      buffered.VisitRootIfNonNull(n.klass);
    }
  }

 private:
  static constexpr size_t kNames = 1024;
  static constexpr size_t kClasses = 256;
  static constexpr size_t kIndexes = 256;
  static constexpr size_t kStrings = 512;

  static size_t Slot(uintptr_t of, size_t slots) { return (of ^ (of >> 10)) % slots; }

  uint32_t methods_ = 0;
  GcRoot<mirror::ClassLoader> loader_;
  Named names_[kNames] = {};
  Typed classes_[2][kClasses] = {};
  Typed class_indexes_[kIndexes] = {};
  Called method_indexes_[kIndexes] = {};
  Numbered strings_[kStrings] = {};

  DISALLOW_COPY_AND_ASSIGN(MeglerVerifierMemory);
};

}  // namespace verifier
}  // namespace art

#endif  // MEGLER_VERIFIER_MEMORY_H_
