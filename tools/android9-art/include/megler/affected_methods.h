/*
 * Which of the methods an earlier compile compiled may be another code now.
 *
 * The DEX files are the same, and so are the boot class path and the compiler; Megler's framework is another one, of which
 * it is known what changed (megler/framework_facts.h). A method's code is another where the compiler came to anything of
 * that: by what the method names, or by what is named in a method compiled into it, and so on. The compiler is asked for
 * nothing here, and where it is not plain that something is as it was, the method is taken for affected.
 *
 * What a change comes to:
 *   a class's flags or superclass: its subclasses are other types too, and whoever names one of them is affected;
 *   an interface a class has now, or has no more: who names both the interface and the class or one of its subclasses -- the
 *     compiler asks whether a class has an interface only of what is named;
 *   its objects' size: the offsets of its subclasses' fields;
 *   its vtable's length: the places of its subclasses' own methods, and the offsets of their static fields;
 *   a field, a method: who names it, by whatever subclass; and of a method who names the one it overrides;
 *   a method's code, if it may be compiled into its callers: they are affected, and if one of them is as small, its callers.
 *
 * Which method a call comes to is plain by its name, but for one that a subclass may have another of: that the compiler
 * finds where it knows what class exactly the object is of. What it came to so was written down by the earlier compile
 * (EarlierMethods::came_to): as long as nothing of all that has changed, it comes to the same.
 */
#ifndef MEGLER_ANDROID9_ART_AFFECTED_METHODS_H_
#define MEGLER_ANDROID9_ART_AFFECTED_METHODS_H_

#include <algorithm>
#include <functional>
#include <string>
#include <unordered_map>
#include <unordered_set>
#include <utility>
#include <vector>

#include "base/hash_map.h"
#include "code_before.h"
#include "dex/dex_file_exception_helpers.h"
#include "framework_facts.h"

namespace art {
namespace megler {

// What an earlier compile's notes say of its methods.
struct EarlierMethods {
  // Of a DEX file, by method index: those the compiler made nothing of; those whose code is not to be taken; and which
  // methods it came to where a call does not name them, by what class exactly the object was of or as a superclass's: a
  // method's index and their number << 16, then those.
  struct Of {
    std::vector<uint32_t> declined, again, came_to;
  };

  // A method in 32 bits: the number of its DEX file -- of those compiled, then those beside the framework's -- << 16 and its
  // index; from kNamed the number of one in `named`; or kUnknown. (None is said of the boot class path's.)
  static constexpr uint32_t kNamed = 0xff000000u;
  static constexpr uint32_t kUnknown = 0xffffffffu;

  std::vector<Of> files;
  std::vector<std::pair<Hash, Hash>> named;  // The framework's: the class and the method. In order.
  // The classes that are not compiled here that the compiler may look into, and whether they were found in order: it does
  // where one was verified, as the superclass of an app's say.
  std::vector<Hash> states;
};

class AffectedMethods {
 public:
  // Runs fn(i) for each i below the count on the compiler's threads.
  using Runner = std::function<void(size_t, const std::function<void(size_t)>&)>;

  // `files`: the DEX files compiled, then those of the class loader context that are not the framework's.
  AffectedMethods(const std::vector<const DexFile*>& files,
                  size_t compiled,
                  const CodeBefore& code,
                  const EarlierMethods& earlier,
                  const FrameworkFacts::Changes& changes)
      : compiled_(compiled), code_(code), earlier_(earlier), changes_(changes),
        linker_(Runtime::Current()->GetClassLinker()), pointer_size_(linker_->GetImagePointerSize()) {
    for (const DexFile* dex_file : files) {
      AddFile(dex_file);
    }
    ours_ = files_.size();
  }

  // For EarlierMethods::states.
  static std::vector<Hash> States(const std::vector<const DexFile*>& compiled) {
    std::vector<Hash> states;
    ScopedObjectAccess soa(Thread::Current());
    for (mirror::Class* klass : LoadedClasses()) {
      if (klass->GetClassLoader() != nullptr && StateOf(klass) != kNotAsked &&
          std::find(compiled.begin(), compiled.end(), &klass->GetDexFile()) == compiled.end()) {
        states.push_back(Short(Mix(NameOf(klass), StateOf(klass))));
      }
    }
    std::sort(states.begin(), states.end());
    return states;
  }

  void Find(const Runner& runner) {
    const auto run = [&](size_t count, const std::function<void(size_t)>& fn) {
      runner(count, [&](size_t i) {
        ScopedObjectAccess soa(Thread::Current());
        fn(i);
      });
    };
    {
      ScopedObjectAccess soa(Thread::Current());
      FindClasses();
    }
    run(files_.size(), [this](size_t i) { FindNamed(&files_[i]); });
    run(files_.size(), [this](size_t i) { FindBodies(i); });
    GatherBodies();
    Pieces([](const File& file) { return file.fields.size(); }, run, [this](File* file, uint32_t i) {
      file->fields[i] = FieldIsOther(*file, i);
    });
    Pieces([](const File& file) { return file.methods.size(); }, run, [this](File* file, uint32_t i) {
      LookAtMethod(file, i);
    });
    calls_.resize((bodies_.size() + kPiece - 1u) / kPiece);
    run(calls_.size(), [this](size_t i) {
      for (size_t body = i * kPiece; body != std::min(bodies_.size(), (i + 1u) * kPiece); ++body) {
        LookIntoBody(&bodies_[body], &calls_[i]);
      }
    });
    Spread();
    ScopedObjectAccess soa(Thread::Current());
    FindAffected();
    for (size_t number = 0u; !names_tell_ && number != compiled_; ++number) {
      std::fill(files_[number].affected.begin(), files_[number].affected.end(), 1u);
    }
  }

  // Of a DEX file compiled, by method index: not 0 for a method to be compiled.
  const std::vector<uint8_t>& Of(size_t file) const { return files_[file].affected; }
  size_t Passes() const { return passes_; }

 private:
  static constexpr size_t kPiece = 1024u;

  enum Kind : uint8_t { kBoot, kFramework, kFile };

  enum State : uint32_t { kNotAsked, kNotInOrder, kInOrder };

  // What is not as it was of a class, with all it comes from.
  struct About {
    Kind kind = kBoot;
    const FrameworkFacts::Change* change = nullptr;  // Of a boot class: of the one with the members Megler adds to it.
    bool near = false;    // Something of it or of a class it comes from is.
    bool type = false;    // What it is.
    bool size = false;    // Its objects' size.
    bool vtable = false;  // Its vtable's length.
    bool state = false;   // Whether the compiler looks into its methods; or it is not known to do as it did.
    uint32_t got = 0u;    // The interfaces it has now, or has no more (see interfaces_).
  };

  // What the compiler would ask by a name: of interfaces that classes got or lost, and of classes that did.
  struct Asks {
    uint32_t interfaces = 0u, got = 0u;
    void Add(const Asks& other) {
      interfaces |= other.interfaces;
      got |= other.got;
    }
  };

  struct File;

  // A method that may be compiled into its callers, or was asked for, or has something of its own that is not as it was.
  struct Body {
    ArtMethod* method;
    File* file;
    bool small;
    bool changed;  // What there is to know of it but for what it names.
    bool other;    // That, or what it names, or what is compiled into it.
    bool moved;    // Its place in the vtable.
    Asks asks;
    uint32_t calls_end = 0u;  // Of the bodies it calls: they begin where those of the body before it end.
  };

  struct NoBody {
    void MakeEmpty(std::pair<uint64_t, int32_t>& item) const { item.first = 0u; }
    bool IsEmpty(const std::pair<uint64_t, int32_t>& item) const { return item.first == 0u; }
  };

  struct File {
    const DexFile* dex_file = nullptr;
    mirror::DexCache* dex_cache = nullptr;  // Null where nothing of the file was loaded.
    mirror::ClassLoader* class_loader = nullptr;
    // By type index: the class, or an array's elements', whether it is not as it was, and what is asked of it.
    std::vector<mirror::Class*> classes;
    std::vector<uint8_t> types;
    std::vector<Asks> asked_of_types;
    // By prototype index.
    std::vector<uint8_t> protos;
    std::vector<Asks> asked_of_protos;
    std::vector<uint8_t> fields;  // By field index: whether it is not as it was, 1 as a class's, 2 as an object's.
    // By method index: the name; whether it is not as it was, 1, and is an interface's that classes got or lost, 2; the
    // body of the method it is by its name.
    std::vector<Hash> names;
    std::vector<uint8_t> methods;
    std::vector<int32_t> targets;
    // By method index, of the methods the file defines: the body, and whether it is affected.
    std::vector<int32_t> own;
    std::vector<uint8_t> affected;
    // Its bodies, until they are all in bodies_, and by class and name which of them, counted from the first.
    std::vector<Body> bodies;
    HashMap<uint64_t, int32_t, NoBody> by_name;
    int32_t first = 0;
    bool names_tell = true;
  };

  static constexpr int32_t kNone = -1;  // Nothing need be known of it.
  static constexpr int32_t kGone = -2;  // Nothing can be known of it.

  static bool IsClass(ObjPtr<mirror::Class> klass) REQUIRES_SHARED(Locks::mutator_lock_) {
    return !klass->IsPrimitive() && !klass->IsArrayClass() && !klass->IsProxyClass() && !klass->IsTemp() &&
        klass->GetDexCache() != nullptr;
  }

  static std::vector<mirror::Class*> LoadedClasses() REQUIRES_SHARED(Locks::mutator_lock_) {
    struct Visitor : public ClassVisitor {
      bool operator()(ObjPtr<mirror::Class> klass) OVERRIDE REQUIRES_SHARED(Locks::mutator_lock_) {
        if (IsClass(klass)) {
          classes.push_back(klass.Ptr());
        }
        return true;
      }
      std::vector<mirror::Class*> classes;
    };
    Visitor visitor;
    Runtime::Current()->GetClassLinker()->VisitClasses(&visitor);
    return std::move(visitor.classes);
  }

  static State StateOf(mirror::Class* klass) REQUIRES_SHARED(Locks::mutator_lock_) {
    return klass->IsVerified() ? kInOrder :
        klass->IsErroneous() || klass->GetStatus() >= ClassStatus::kRetryVerificationAtRuntime ? kNotInOrder : kNotAsked;
  }

  bool HasOtherState(mirror::Class* klass, Hash name) const REQUIRES_SHARED(Locks::mutator_lock_) {
    const auto was = [&](State state) {
      return std::binary_search(earlier_.states.begin(), earlier_.states.end(), Short(Mix(name, state)));
    };
    const State state = StateOf(klass);
    return state == kInOrder ? !was(kInOrder) : state == kNotInOrder || was(kInOrder) || was(kNotInOrder);
  }

  // The index of what the instruction names: in its second 16 bits, whatever its format.
  static uint32_t IndexIn(const Instruction& instruction) {
    return reinterpret_cast<const uint16_t*>(&instruction)[1];
  }

  size_t AddFile(const DexFile* dex_file) {
    const auto added = numbers_.emplace(dex_file, files_.size());
    if (added.second) {
      files_.push_back(File());
      files_.back().dex_file = dex_file;
    }
    return added.first->second;
  }

  // Runs fn(file, index) for each index of each file.
  template <typename Count, typename Run, typename Fn>
  void Pieces(const Count& count, const Run& run, const Fn& fn) {
    std::vector<std::pair<File*, uint32_t>> pieces;
    for (File& file : files_) {
      for (uint32_t begin = 0; begin < count(file); begin += kPiece) {
        pieces.emplace_back(&file, begin);
      }
    }
    run(pieces.size(), [&](size_t i) {
      File* const file = pieces[i].first;
      for (uint32_t index = pieces[i].second; index != std::min<size_t>(pieces[i].second + kPiece, count(*file)); ++index) {
        fn(file, index);
      }
    });
  }

  const About& Of(mirror::Class* klass) const {
    static const About kNothing;
    const auto it = about_.find(klass);
    return it != about_.end() ? it->second : kNothing;
  }

  // The loaded classes and what is not as it was of them, and the methods that are not by themselves.
  void FindClasses() REQUIRES_SHARED(Locks::mutator_lock_) {
    std::unordered_set<Hash> interfaces;
    for (const std::pair<const Hash, FrameworkFacts::Change>& change : changes_) {
      interfaces.insert(change.second.interfaces.begin(), change.second.interfaces.end());
    }
    const std::vector<mirror::Class*> all = LoadedClasses();
    about_.reserve(all.size());
    for (mirror::Class* klass : all) {
      if (klass->GetClassLoader() != nullptr) {
        File* const file = &files_[AddFile(&klass->GetDexFile())];
        file->dex_cache = klass->GetDexCache();
        file->class_loader = klass->GetClassLoader();
        const Hash name = klass->IsInterface() && !interfaces.empty() ? NameOf(klass) : 0u;
        if (interfaces.count(name) != 0u) {
          names_tell_ &= interfaces_.emplace(name, std::make_pair(klass, 1u << (interfaces_.size() % 32u))).second;
        }
      }
    }
    for (mirror::Class* klass : all) {
      const About& about = LookAt(klass);
      if (about.kind == kFramework && about.change != nullptr) {
        for (Hash name : about.change->methods) {  // (With those that are there no more.)
          others_[name].push_back(klass);
        }
        // An interface's methods are called by the name of one that comes from it. (A class has them as its own.)
        for (Hash interface : about.change->interfaces) {
          const auto it = klass->IsInterface() ? interfaces_.find(interface) : interfaces_.end();
          if (it != interfaces_.end()) {
            for (ArtMethod& method : it->second.first->GetDeclaredMethods(pointer_size_)) {
              others_[NameOf(&method)].push_back(klass);
            }
          }
        }
      }
    }
    for (const auto& interface : interfaces_) {
      for (ArtMethod& method : interface.second.first->GetDeclaredMethods(pointer_size_)) {
        of_interfaces_[NameOf(&method)].push_back(interface.second);
      }
    }
    // Of the classes with such methods: the interfaces they and their subclasses have.
    for (const std::pair<const Hash, std::vector<mirror::Class*>>& other : others_) {
      for (mirror::Class* klass : other.second) {
        below_.emplace(klass, std::unordered_set<mirror::Class*>());
      }
    }
    for (mirror::Class* klass : all) {
      if (below_.empty() || !klass->IsResolved() || klass->IsInterface()) {
        continue;
      }
      for (mirror::Class* k = klass; k != nullptr; k = k->GetSuperClass()) {
        const auto below = below_.find(k);
        for (int32_t i = 0; below != below_.end() && i < klass->GetIfTableCount(); ++i) {
          below->second.insert(klass->GetIfTable()->GetInterface(i));
        }
      }
    }
  }

  const About& LookAt(mirror::Class* klass) REQUIRES_SHARED(Locks::mutator_lock_) {
    const auto known = about_.find(klass);
    if (known != about_.end()) {
      return known->second;
    }
    About about;
    if (klass->GetClassLoader() == nullptr) {
      std::string storage;  // (class_linker.cc, MeglerMembersOf)
      const auto change = changes_.find(NameOf((std::string("Lmegler/members/") + (klass->GetDescriptor(&storage) + 1)).c_str()));
      about.change = change != changes_.end() ? &change->second : nullptr;
    } else {
      const size_t file = numbers_.find(&klass->GetDexFile())->second;
      about.kind = file < ours_ ? kFile : kFramework;
      if (file < compiled_) {
        about.state = StateOf(klass) != kInOrder || !code_.WasVerified(file, klass->GetDexClassDefIndex());
        about.type = klass->IsErroneous() || code_.WasErroneous(file, klass->GetDexClassDefIndex());
      } else {
        const Hash name = NameOf(klass);
        const auto change = about.kind == kFramework ? changes_.find(name) : changes_.end();
        about.state = HasOtherState(klass, name);
        if (change != changes_.end()) {
          about.change = &change->second;
          about.type = change->second.kind;
          about.size = change->second.size;
          about.vtable = change->second.vtable;
          for (Hash interface : change->second.interfaces) {
            const auto it = interfaces_.find(interface);
            if (it != interfaces_.end()) {
              about.got |= it->second.second;
            } else {
              about.type = true;  // (It is gone, or the boot class path's, in which no code is looked at here.)
            }
          }
        }
      }
    }
    about.near = about.change != nullptr || about.type;
    if (!klass->IsResolved()) {
      about.near = about.type = about.size = about.vtable = about.state = true;  // (Nothing more can be said of it.)
    } else {
      mirror::Class* const super = klass->GetSuperClass();
      if (super != nullptr) {
        const About of_super = LookAt(super);
        about.near |= of_super.near;
        about.type |= of_super.type;
        about.got |= of_super.got;
        if (about.kind == kFile) {
          about.size = of_super.size;
          about.vtable = of_super.vtable;
        }
      }
      for (int32_t i = 0; i < klass->GetIfTableCount(); ++i) {
        mirror::Class* const interface = klass->GetIfTable()->GetInterface(i);
        const About of_interface = interface == klass ? About() : LookAt(interface);
        about.near |= of_interface.near;
        about.type |= of_interface.type;
        about.got |= of_interface.got;
        if (about.kind == kFile && of_interface.kind == kFramework && of_interface.change != nullptr) {
          // (Its methods the class has none for take places at the end of the class's vtable.)
          about.vtable |= of_interface.change->kind || !of_interface.change->interfaces.empty() ||
              !of_interface.change->methods.empty();
        }
      }
      // (What an interface's method is copied for has its place after them, and a call of it names no method of the class.)
      about.type |= about.kind == kFile && about.vtable && klass->GetCopiedMethods(pointer_size_).size() != 0u;
    }
    return about_.emplace(klass, about).first->second;
  }

  // Whether the method's place in the vtable is counted from the end of another class's whose length changed.
  bool PlaceMoved(ArtMethod* method) const REQUIRES_SHARED(Locks::mutator_lock_) {
    if (method->IsDirect() || method->GetDeclaringClass()->IsInterface()) {
      return false;
    }
    mirror::Class* klass = method->GetDeclaringClass();
    for (; Of(klass).kind == kFile; klass = klass->GetSuperClass()) {
      mirror::Class* const super = klass->GetSuperClass();
      if (method->GetMethodIndex() >= super->GetVTableLength()) {
        return Of(super).vtable;
      }
    }
    return false;  // (The framework's, as the method of this name there says.)
  }

  // What the file names: the classes, the methods' names, and which types are not as they were.
  void FindNamed(File* file) REQUIRES_SHARED(Locks::mutator_lock_) {
    const DexFile& dex_file = *file->dex_file;
    file->affected.resize(dex_file.NumMethodIds());
    file->own.resize(dex_file.NumMethodIds(), kNone);
    if (file->dex_cache == nullptr) {
      return;
    }
    file->fields.resize(dex_file.NumFieldIds());
    file->methods.resize(dex_file.NumMethodIds());
    file->targets.resize(dex_file.NumMethodIds(), kNone);
    file->names.reserve(dex_file.NumMethodIds());
    std::vector<uint64_t> names(dex_file.NumTypeIds());
    for (uint32_t i = 0; i != dex_file.NumTypeIds(); ++i) {
      const char* const descriptor = dex_file.StringByTypeIdx(dex::TypeIndex(i));
      const char* const element = descriptor + strspn(descriptor, "[");
      mirror::Class* klass = linker_->LookupResolvedType(dex::TypeIndex(i), file->dex_cache, file->class_loader).Ptr();
      while (klass != nullptr && klass->IsArrayClass()) {
        klass = klass->GetComponentType();
      }
      names[i] = OfString(descriptor);
      const Hash name = element == descriptor ? Short(names[i]) : NameOf(element);
      const About& about = klass != nullptr ? Of(klass) : About();
      const auto change = changes_.find(name);  // (Also where the framework has the class no more.)
      const auto interface = interfaces_.find(name);
      Asks asks;
      asks.interfaces = interface != interfaces_.end() ? interface->second.second : 0u;
      asks.got = about.got;
      file->classes.push_back(klass);
      file->types.push_back((change != changes_.end() && change->second.kind) || about.type ? 1u : 0u);
      file->asked_of_types.push_back(asks);
    }
    std::vector<uint64_t> protos(dex_file.NumProtoIds());
    for (uint32_t i = 0; i != dex_file.NumProtoIds(); ++i) {
      const DexFile::ProtoId& proto = dex_file.GetProtoId(i);
      const uint32_t returned = proto.return_type_idx_.index_;
      uint8_t other = file->types[returned];
      Asks asks = file->asked_of_types[returned];
      protos[i] = names[returned];
      const DexFile::TypeList* const types = dex_file.GetProtoParameters(proto);
      for (uint32_t k = 0; types != nullptr && k != types->Size(); ++k) {
        const uint32_t type = types->GetTypeItem(k).type_idx_.index_;
        other |= file->types[type];
        asks.Add(file->asked_of_types[type]);
        protos[i] = Mix(protos[i], names[type]);
      }
      file->protos.push_back(other);
      file->asked_of_protos.push_back(asks);
    }
    for (uint32_t i = 0; i != dex_file.NumMethodIds(); ++i) {
      const DexFile::MethodId& id = dex_file.GetMethodId(i);
      file->names.push_back(NameOf(dex_file.GetMethodName(id), protos[id.proto_idx_], names[id.class_idx_.index_]));
    }
  }

  // The methods of a file there is something to know of.
  void FindBodies(size_t number) REQUIRES_SHARED(Locks::mutator_lock_) {
    File& file = files_[number];
    for (uint32_t i = 0; file.dex_cache != nullptr && i != file.dex_file->NumClassDefs(); ++i) {
      const DexFile::ClassDef& class_def = file.dex_file->GetClassDef(i);
      mirror::Class* const klass = file.classes[class_def.class_idx_.index_];
      if (klass == nullptr || !klass->IsResolved() || &klass->GetDexFile() != file.dex_file) {
        SayGone(&file, class_def);
        continue;
      }
      const About& about = Of(klass);
      if (about.kind == kFramework && StateOf(klass) == kNotAsked && !about.state) {
        continue;
      }
      for (ArtMethod& method : klass->GetDeclaredMethods(pointer_size_)) {
        const uint32_t index = method.GetDexMethodIndex();
        Body body;
        body.method = &method;
        body.file = &file;
        body.small = MayBeInlined(&method);
        body.changed = about.type || about.state || !(method.IsAbstract() || method.IsCompilable()) ||
            (about.kind == kFramework && about.change != nullptr && FrameworkFacts::Has(about.change->code, file.names[index]));
        body.other = body.changed;
        body.moved = about.kind == kFile && about.near && PlaceMoved(&method);
        if (body.small || body.other || body.moved || WasAsked(number, index)) {
          const int32_t own = static_cast<int32_t>(file.bodies.size());
          const uint64_t key = KeyOf(klass, file.names[index]);
          file.own[index] = own;
          if (file.by_name.Find(key) != file.by_name.end()) {
            file.names_tell = false;
          } else {
            file.by_name.Insert(std::make_pair(key, own));
          }
          file.bodies.push_back(body);
        }
      }
    }
  }

  // Those of all files one after the other, and their numbers so.
  void GatherBodies() {
    size_t count = 0u;
    for (const File& file : files_) {
      count += file.bodies.size();
    }
    bodies_.reserve(count);
    for (File& file : files_) {
      file.first = static_cast<int32_t>(bodies_.size());
      for (int32_t& own : file.own) {
        own += own >= 0 ? file.first : 0;
      }
      bodies_.insert(bodies_.end(), file.bodies.begin(), file.bodies.end());
      std::vector<Body>().swap(file.bodies);
      names_tell_ &= file.names_tell;
    }
  }

  static uint64_t KeyOf(mirror::Class* klass, Hash name) {
    return (static_cast<uint64_t>(reinterpret_cast<uintptr_t>(klass)) << 32) | name;
  }

  void SayGone(File* file, const DexFile::ClassDef& class_def) const {
    const uint8_t* const class_data = file->dex_file->GetClassData(class_def);
    if (class_data != nullptr) {
      ClassDataItemIterator it(*file->dex_file, class_data);
      for (it.SkipAllFields(); it.HasNextMethod(); it.Next()) {
        file->affected[it.GetMemberIndex()] = 1u;
        file->own[it.GetMemberIndex()] = kGone;
      }
    }
  }

  // Whether the earlier compile was asked for the method.
  bool WasAsked(size_t file, uint32_t index) const {
    return file < compiled_ && (code_.Has(file, index) ||
                                std::binary_search(earlier_.files[file].declined.begin(), earlier_.files[file].declined.end(), index));
  }

  uint8_t FieldIsOther(const File& file, uint32_t index) const REQUIRES_SHARED(Locks::mutator_lock_) {
    const DexFile::FieldId& id = file.dex_file->GetFieldId(index);
    if (file.types[id.class_idx_.index_] != 0u || file.types[id.type_idx_.index_] != 0u) {
      return 3u;
    }
    mirror::Class* const klass = file.classes[id.class_idx_.index_];
    if (klass == nullptr || !Of(klass).near) {
      return 0u;
    }
    const Hash name = NameOf(*file.dex_file, id);
    const char* const field_name = file.dex_file->GetFieldName(id);
    const char* const type = file.dex_file->GetFieldTypeDescriptor(id);
    ArtField* const of_class = mirror::Class::FindStaticField(Thread::Current(), klass, field_name, type);
    ArtField* const of_object = klass->FindInstanceField(field_name, type);
    uint8_t other = 0u;
    if (of_object != nullptr && Of(of_object->GetDeclaringClass().Ptr()).kind == kFile &&
        Of(of_object->GetDeclaringClass().Ptr()).size) {
      other |= 2u;
    }
    mirror::Class* const declaring = of_class != nullptr ? of_class->GetDeclaringClass().Ptr() : nullptr;
    if (declaring != nullptr && Of(declaring).kind == kFile && Of(declaring).vtable) {
      other |= 1u;
    }
    const auto look_at = [&](mirror::Class* k) REQUIRES_SHARED(Locks::mutator_lock_) {
      const About& about = Of(k);
      if (about.change == nullptr) {
        return;
      }
      if (about.kind == kFramework && FrameworkFacts::Has(about.change->fields, name)) {
        other = 3u;
      }
      // An interface's constant is found before a superclass's: k may have another one now.
      if (about.kind == kFramework ? !about.change->interfaces.empty() && (declaring == nullptr || !IsBelow(declaring, k)) :
                                     declaring == nullptr || Of(declaring).kind == kFramework) {
        other |= 1u;
      }
    };
    for (mirror::Class* k = klass; k != nullptr; k = k->GetSuperClass()) {
      look_at(k);
    }
    for (int32_t i = 0; i < klass->GetIfTableCount(); ++i) {
      look_at(klass->GetIfTable()->GetInterface(i));
    }
    return other;
  }

  static bool IsBelow(mirror::Class* klass, mirror::Class* other) REQUIRES_SHARED(Locks::mutator_lock_) {
    return klass == other || (!klass->IsInterface() && klass->IsSubClass(other));
  }

  static bool HasInterface(mirror::Class* klass, mirror::Class* interface) REQUIRES_SHARED(Locks::mutator_lock_) {
    for (int32_t i = 0; i < klass->GetIfTableCount(); ++i) {
      if (klass->GetIfTable()->GetInterface(i) == interface) {
        return true;
      }
    }
    return false;
  }

  void LookAtMethod(File* file, uint32_t index) REQUIRES_SHARED(Locks::mutator_lock_) {
    const DexFile::MethodId& id = file->dex_file->GetMethodId(index);
    mirror::Class* const klass = file->classes[id.class_idx_.index_];
    file->methods[index] = file->types[id.class_idx_.index_] | file->protos[id.proto_idx_];
    if (klass == nullptr || !klass->IsResolved()) {
      return;
    }
    const Hash name = file->names[index];
    const int32_t target = Find(klass, name);
    file->targets[index] = target;
    if ((target != kNone && bodies_[target].moved) || ComesToOther(klass, name) ||
        (Of(klass).near && ComesToOtherMembers(*file, index, klass))) {
      file->methods[index] |= 1u;
    }
    if (InterfacesOf(klass, name) != 0u) {
      file->methods[index] |= 2u;
    }
  }

  // The body of the method that a class has or has by its superclasses, if there is something to know of it.
  int32_t Find(mirror::Class* klass, Hash name) const REQUIRES_SHARED(Locks::mutator_lock_) {
    for (; klass != nullptr && klass->GetClassLoader() != nullptr; klass = klass->GetSuperClass()) {
      const auto number = numbers_.find(&klass->GetDexFile());
      if (number != numbers_.end()) {
        const File& file = files_[number->second];
        const auto it = file.by_name.Find(KeyOf(klass, name));
        if (it != file.by_name.end()) {
          return file.first + it->second;
        }
      }
    }
    return kNone;
  }

  // Whether the method of the name that a class has, or a subclass has in its place, is among those of the framework that
  // are not as they were.
  bool ComesToOther(mirror::Class* klass, Hash name) const REQUIRES_SHARED(Locks::mutator_lock_) {
    const auto others = others_.find(name);
    return others != others_.end() &&
        std::any_of(others->second.begin(), others->second.end(), [&](mirror::Class* other) NO_THREAD_SAFETY_ANALYSIS {
          return other->IsInterface() || (klass->IsInterface() ? below_.find(other)->second.count(klass) != 0u :
                                                                 klass->IsSubClass(other) || other->IsSubClass(klass));
        });
  }

  // Whether the method may be of those that Megler adds to a boot class, and they are not as they were.
  bool ComesToOtherMembers(const File& file, uint32_t index, mirror::Class* klass) const REQUIRES_SHARED(Locks::mutator_lock_) {
    for (mirror::Class* k = klass; k != nullptr; k = k->GetSuperClass()) {
      if (Of(k).kind == kBoot && Of(k).change != nullptr) {
        ArtMethod* const method = linker_->FindResolvedMethod(klass, file.dex_cache, file.class_loader, index);
        return method == nullptr || Of(method->GetDeclaringClass()).kind == kFramework;
      }
    }
    return false;
  }

  // Of the interfaces that classes got or lost, those whose own method it is.
  uint32_t InterfacesOf(mirror::Class* klass, Hash name) const REQUIRES_SHARED(Locks::mutator_lock_) {
    uint32_t interfaces = 0u;
    const auto it = of_interfaces_.find(name);
    if (it != of_interfaces_.end()) {
      for (const std::pair<mirror::Class*, uint32_t>& interface : it->second) {
        interfaces |= HasInterface(klass, interface.first) ? interface.second : 0u;
      }
    }
    return interfaces;
  }

  // Finds whether what the body names is not as it was, what it asks, and which bodies it calls.
  void LookIntoBody(Body* body, std::vector<int32_t>* calls) const REQUIRES_SHARED(Locks::mutator_lock_) {
    const size_t before = calls->size();
    if (!body->other && body->method->GetCodeItem() != nullptr && NamesOther(body, calls)) {
      body->other = true;
    }
    if (body->other) {
      calls->resize(before);
    }
    body->calls_end = calls->size();
  }

  bool NamesOther(Body* body, std::vector<int32_t>* calls) const REQUIRES_SHARED(Locks::mutator_lock_) {
    const File& file = *body->file;
    const DexFile& dex_file = *file.dex_file;
    const size_t before = calls->size();
    const auto names = [&](dex::TypeIndex type) {
      body->asks.Add(file.asked_of_types[type.index_]);
      return file.types[type.index_] != 0u;
    };
    // (What a method names that is not compiled into its callers is nothing to them.)
    const auto calls_changed = [&](int32_t target) {
      if (target != kNone && bodies_[target].small &&
          std::find(calls->begin() + before, calls->end(), target) == calls->end()) {
        calls->push_back(target);
      }
      return target != kNone && bodies_[target].changed;
    };
    const DexFile::MethodId& own_id = dex_file.GetMethodId(body->method->GetDexMethodIndex());
    body->asks.Add(file.asked_of_types[own_id.class_idx_.index_]);
    body->asks.Add(file.asked_of_protos[own_id.proto_idx_]);
    if (file.protos[own_id.proto_idx_] != 0u) {
      return true;
    }
    const CodeItemDataAccessor code = body->method->DexInstructionData();
    for (const DexInstructionPcPair& pair : code) {
      const Instruction& instruction = pair.Inst();
      const Instruction::Code opcode = instruction.Opcode();
      switch (Instruction::IndexTypeOf(opcode)) {
        case Instruction::kIndexTypeRef:
          if (names(dex::TypeIndex(IndexIn(instruction)))) {
            return true;
          }
          break;
        case Instruction::kIndexFieldRef: {
          const DexFile::FieldId& id = dex_file.GetFieldId(IndexIn(instruction));
          const bool of_class = opcode >= Instruction::SGET && opcode <= Instruction::SPUT_SHORT;
          if ((file.fields[IndexIn(instruction)] & (of_class ? 1u : 2u)) != 0u) {
            return true;
          }
          names(id.class_idx_);
          names(id.type_idx_);
          break;
        }
        case Instruction::kIndexMethodRef: {
          const uint32_t index = IndexIn(instruction);
          const DexFile::MethodId& id = dex_file.GetMethodId(index);
          if ((file.methods[index] & 1u) != 0u) {
            return true;
          }
          names(id.class_idx_);
          body->asks.Add(file.asked_of_protos[id.proto_idx_]);
          mirror::Class* const klass = file.classes[id.class_idx_.index_];
          if ((file.methods[index] & 2u) != 0u) {
            body->asks.interfaces |= InterfacesOf(klass, file.names[index]);
          }
          switch (opcode) {
            case Instruction::INVOKE_STATIC:
            case Instruction::INVOKE_STATIC_RANGE:
            case Instruction::INVOKE_DIRECT:
            case Instruction::INVOKE_DIRECT_RANGE:
              if (calls_changed(file.targets[index])) {
                return true;
              }
              break;
            default: {
              // One that no subclass has another of (HInliner's FindVirtualOrInterfaceTarget). What the others come to is
              // noted, where it is known (EarlierMethods::came_to).
              const int32_t target = file.targets[index];
              if (target != kNone &&
                  (bodies_[target].method->IsFinal() || bodies_[target].method->GetDeclaringClass()->IsFinal()) &&
                  calls_changed(target)) {
                return true;
              }
              break;
            }
          }
          break;
        }
        case Instruction::kIndexMethodAndProtoRef:
        case Instruction::kIndexCallSiteRef:
        case Instruction::kIndexMethodHandleRef:
        case Instruction::kIndexProtoRef:
          return true;  // (Few have these, and what they name was not looked at.)
        default:
          break;
      }
    }
    if (code.TriesSize() != 0u) {
      const uint8_t* handlers = code.GetCatchHandlerData();
      for (uint32_t left = DecodeUnsignedLeb128(&handlers); left != 0u; --left) {
        CatchHandlerIterator it(handlers);
        for (; it.HasNext(); it.Next()) {
          if (it.GetHandlerTypeIndex().IsValid() && names(it.GetHandlerTypeIndex())) {
            return true;
          }
        }
        handlers = it.EndDataPointer();
      }
    }
    return false;
  }

  // What is compiled into a body is that body's.
  void Spread() {
    for (bool more = true; more;) {
      more = false;
      ++passes_;
      for (size_t i = 0; i != bodies_.size(); ++i) {
        Body& body = bodies_[i];
        const std::vector<int32_t>& calls = calls_[i / kPiece];
        for (uint32_t k = i % kPiece == 0u ? 0u : bodies_[i - 1u].calls_end; k != body.calls_end && !body.other; ++k) {
          const Body& called = bodies_[calls[k]];
          const Asks was = body.asks;
          body.asks.Add(called.asks);
          body.other = called.other;
          more |= body.other || body.asks.interfaces != was.interfaces || body.asks.got != was.got;
        }
      }
    }
  }

  // Which of the methods asked for are affected: by their bodies, or by what they came to.
  void FindAffected() REQUIRES_SHARED(Locks::mutator_lock_) {
    std::vector<int32_t> named;  // The bodies of the framework's methods.
    std::unordered_map<Hash, mirror::Class*> classes;
    for (const std::pair<mirror::Class* const, About>& about : about_) {
      if (about.second.kind == kFramework) {
        names_tell_ &= classes.emplace(NameOf(about.first), about.first).second;
      }
    }
    for (const std::pair<Hash, Hash>& name : earlier_.named) {
      const auto it = classes.find(name.first);
      named.push_back(it == classes.end() || !it->second->IsResolved() ? kGone : Find(it->second, name.second));
    }
    for (size_t number = 0u; number != compiled_; ++number) {
      File& file = files_[number];
      for (int32_t own : file.own) {
        if (own >= 0) {
          const Body& body = bodies_[own];
          file.affected[body.method->GetDexMethodIndex()] =
              body.other || (body.asks.interfaces & body.asks.got) != 0u ? 1u : 0u;
        }
      }
      const std::vector<uint32_t>& came_to = earlier_.files[number].came_to;
      for (size_t at = 0u; at < came_to.size();) {
        const uint32_t index = came_to[at] & 0xffffu;
        const size_t end = at + 1u + (came_to[at] >> 16);
        const int32_t own = index < file.own.size() ? file.own[index] : kGone;
        Asks asks = own >= 0 ? bodies_[own].asks : Asks();
        bool other = own < 0;
        for (++at; at != end; ++at) {
          const uint32_t method = came_to[at];
          int32_t body = kGone;
          if (method >= EarlierMethods::kNamed) {
            body = method - EarlierMethods::kNamed < named.size() ? named[method - EarlierMethods::kNamed] : kGone;
          } else if ((method >> 16) < ours_ && (method & 0xffffu) < files_[method >> 16].own.size()) {
            body = files_[method >> 16].own[method & 0xffffu];
          }
          if (body < 0) {
            other |= body == kGone;
            continue;
          }
          const Body& came_to_body = bodies_[body];
          other |= came_to_body.changed || came_to_body.moved || (came_to_body.small && came_to_body.other);
          if (came_to_body.small) {
            asks.Add(came_to_body.asks);
          }
        }
        if (index < file.affected.size() && (other || (asks.interfaces & asks.got) != 0u)) {
          file.affected[index] = 1u;
        }
      }
    }
  }

  const size_t compiled_;
  const CodeBefore& code_;
  const EarlierMethods& earlier_;
  const FrameworkFacts::Changes& changes_;
  ClassLinker* const linker_;
  const PointerSize pointer_size_;

  // (dex2oat's collector moves no object.)
  size_t ours_ = 0u;  // How many of the files are not the framework's.
  std::vector<File> files_;
  std::unordered_map<const DexFile*, size_t> numbers_;
  std::unordered_map<mirror::Class*, About> about_;
  // The framework's interfaces that classes of it got or lost, by name, and a bit for each. (More than 32 share them.)
  std::unordered_map<Hash, std::pair<mirror::Class*, uint32_t>> interfaces_;
  std::unordered_map<Hash, std::vector<std::pair<mirror::Class*, uint32_t>>> of_interfaces_;  // By their methods' names.
  // The framework's methods that are not as they were -- but for their code --, or are no more: by name, whose.
  std::unordered_map<Hash, std::vector<mirror::Class*>> others_;
  std::unordered_map<mirror::Class*, std::unordered_set<mirror::Class*>> below_;
  std::vector<Body> bodies_;
  std::vector<std::vector<int32_t>> calls_;        // By a kPiece of the bodies.
  bool names_tell_ = true;  // Not where two names of one kind have one hash: then all methods are taken for affected.
  size_t passes_ = 0u;

  DISALLOW_COPY_AND_ASSIGN(AffectedMethods);
};

}  // namespace megler
}  // namespace art

#endif  // MEGLER_ANDROID9_ART_AFFECTED_METHODS_H_
