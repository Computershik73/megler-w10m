/*
 * What the compiler can see of the classes of Megler's framework, by name.
 *
 * An app's code goes by the framework's classes -- a field's offset, a method's place in the vtable, the body of a small
 * method compiled into its caller -- and they change with Megler, while the app's DEX files stay. This is a file of all
 * that, made once for a framework, with its odex (tools/android9-art-image.sh; dex2oat's --megler-describe-framework=):
 *   of a class: its flags and superclass, and whether the verifier has found it sound, without which its methods are
 *     compiled into no other; its objects' size, which its subclasses' fields come after; the length of its
 *     vtable, which their methods come after; the interfaces it has;
 *   of a field: its offset and flags;
 *   of a method: its flags and its place in the vtable; and its code, if the compiler may look into it.
 * Each is a number -- a hash of what it says -- under a hash of the name. Two such files, one of the framework an app was
 * compiled against and one of today's, say what has changed (Compare), and megler/affected_methods.h which of the app's
 * methods that touches.
 */
#ifndef MEGLER_ANDROID9_ART_FRAMEWORK_FACTS_H_
#define MEGLER_ANDROID9_ART_FRAMEWORK_FACTS_H_

#include <stdint.h>
#include <string.h>

#include <algorithm>
#include <memory>
#include <string>
#include <unordered_map>
#include <vector>

#include "android-base/logging.h"
#include "art_field-inl.h"
#include "art_method-inl.h"
#include "base/os.h"
#include "base/unix_file/fd_file.h"
#include "class_linker-inl.h"
#include "code_before.h"
#include "dex/code_item_accessors-inl.h"
#include "dex/dex_file-inl.h"
#include "handle_scope-inl.h"
#include "mem_map.h"
#include "mirror/class-inl.h"
#include "mirror/class_loader.h"
#include "mirror/dex_cache-inl.h"
#include "mirror/iftable-inl.h"
#include "oat_file.h"
#include "scoped_thread_state_change-inl.h"

namespace art {
namespace megler {

using Hash = uint32_t;

// (Not the sum's halves put together: that takes back Mix's last step, and with it what differs in the upper half alone.)
inline Hash Short(uint64_t sum) { return static_cast<Hash>((sum * UINT64_C(0xc4ceb9fe1a85ec53)) >> 32); }

inline uint64_t OfString(const char* string) { return OfBytes(string, strlen(string)); }

inline Hash NameOf(const char* descriptor) { return Short(OfString(descriptor)); }

inline Hash NameOf(mirror::Class* klass) REQUIRES_SHARED(Locks::mutator_lock_) {
  std::string storage;
  return NameOf(klass->GetDescriptor(&storage));
}

// A field's name and type, a method's name and signature: without the class.
inline Hash NameOf(const DexFile& dex_file, const DexFile::FieldId& id) {
  return Short(Mix(OfString(dex_file.GetFieldName(id)), OfString(dex_file.GetFieldTypeDescriptor(id))));
}

// (A constructor is its class's alone.)
inline Hash NameOf(const char* method, uint64_t proto, uint64_t of_class) {
  const uint64_t name = Mix(OfString(method), proto);
  return Short(method[0] == '<' ? Mix(name, of_class) : name);
}

inline Hash NameOf(const DexFile& dex_file, const DexFile::MethodId& id) {
  const DexFile::ProtoId& proto = dex_file.GetMethodPrototype(id);
  uint64_t types = OfString(dex_file.StringByTypeIdx(proto.return_type_idx_));
  const DexFile::TypeList* const parameters = dex_file.GetProtoParameters(proto);
  for (uint32_t i = 0; parameters != nullptr && i != parameters->Size(); ++i) {
    types = Mix(types, OfString(dex_file.StringByTypeIdx(parameters->GetTypeItem(i).type_idx_)));
  }
  return NameOf(dex_file.GetMethodName(id), types, OfString(dex_file.StringByTypeIdx(id.class_idx_)));
}

inline Hash NameOf(ArtMethod* method) REQUIRES_SHARED(Locks::mutator_lock_) {
  return NameOf(*method->GetDexFile(), method->GetDexFile()->GetMethodId(method->GetDexMethodIndex()));
}

// The compiler's limits: of a method to be compiled into its caller, and of one looked through for whether it always
// throws (CompilerOptions::kDefaultInlineMaxCodeUnits, HInliner's kMaximumNumberOfTotalInstructions).
static constexpr uint32_t kInlinedUnits = 32u;
static constexpr uint32_t kThrowingUnits = 1024u;

// Whether the compiler may compile the method into its callers.
inline bool MayBeInlined(ArtMethod* method) REQUIRES_SHARED(Locks::mutator_lock_) {
  if (method->IsNative() || method->IsAbstract() || !method->IsInvokable()) {
    return false;
  }
  const CodeItemDataAccessor code(method->DexInstructionData());
  return code.HasCodeItem() && code.TriesSize() == 0u && code.InsnsSizeInCodeUnits() <= kInlinedUnits;
}

class FrameworkFacts {
 public:
  // A class, and where its lists end; all are by name.
  struct Class {
    Hash name;
    uint32_t kind, size, vtable;
    uint32_t interfaces, fields, methods;
  };
  struct Field {
    Hash name;
    uint32_t fact;
  };
  struct Method {
    Hash name;
    uint32_t fact, code;
  };

  // What is not as it was of a class.
  struct Change {
    bool kind = false;  // Its flags or its superclass; or it was not there, or is there no more.
    bool size = false;
    bool vtable = false;
    // Those that came, went or changed; the methods whose code is another in `code`. By name.
    std::vector<Hash> interfaces, fields, methods, code;
  };
  using Changes = std::unordered_map<Hash, Change>;

  static bool Has(const std::vector<Hash>& names, Hash name) { return std::binary_search(names.begin(), names.end(), name); }

  static std::unique_ptr<FrameworkFacts> Open(const std::string& path, std::string* why) {
    std::unique_ptr<File> file(OS::OpenFileForReading(path.c_str()));
    std::unique_ptr<FrameworkFacts> facts(new FrameworkFacts);
    if (file == nullptr || !facts->Map(file.get(), why)) {
      *why = path + (file == nullptr ? " cannot be opened" : ": " + *why);
      return nullptr;
    }
    return facts;
  }

  // Names this framework.
  uint64_t Id() const { return header_->id; }

  size_t DexFiles() const { return header_->dex_files; }

  // Whether the DEX file is one of the framework's.
  bool IsOf(const DexFile& dex_file) const {
    const uint32_t* const end = dex_files_ + header_->dex_files;
    return std::find(dex_files_, end, dex_file.GetLocationChecksum()) != end;
  }

  static Changes Compare(const FrameworkFacts& before, const FrameworkFacts& now) {
    Changes changes;
    Differ(before.classes_ + 1u, before.classes_end_, now.classes_ + 1u, now.classes_end_,
           [&](const Class* a, const Class* a_end, const Class* b, const Class* b_end) {
      Change change;
      if (a_end - a != 1 || b_end - b != 1 || a->kind != b->kind) {  // (Two classes of one hash: as if changed.)
        change.kind = true;
      }
      if (a_end - a == 1 && b_end - b == 1) {
        change.size = a->size != b->size;
        change.vtable = a->vtable != b->vtable;
        Differ(before.interfaces_ + a[-1].interfaces, before.interfaces_ + a->interfaces,
               now.interfaces_ + b[-1].interfaces, now.interfaces_ + b->interfaces, Noting(&change.interfaces));
        Differ(before.fields_ + a[-1].fields, before.fields_ + a->fields,
               now.fields_ + b[-1].fields, now.fields_ + b->fields, Noting(&change.fields));
        Differ(before.methods_ + a[-1].methods, before.methods_ + a->methods,
               now.methods_ + b[-1].methods, now.methods_ + b->methods,
               [&change](const Method* x, const Method* x_end, const Method* y, const Method* y_end) {
          const bool same = x_end - x == 1 && y_end - y == 1 && x->fact == y->fact;
          (same ? change.code : change.methods).push_back(x != x_end ? x->name : y->name);
        });
      }
      if (change.kind || change.size || change.vtable || !change.interfaces.empty() || !change.fields.empty() ||
          !change.methods.empty() || !change.code.empty()) {
        changes.emplace(a != a_end ? a->name : b->name, std::move(change));
      }
    });
    return changes;
  }

  // Writes the facts of all the classes of the DEX files, as the parent of `class_loader` finds them. (That one's own are
  // the DEX files just compiled: ART asks no more for classes in them, whose lookup tables went with the OAT file's writer.)
  static bool Write(const std::vector<const DexFile*>& framework, jobject class_loader, const std::string& path) {
    std::vector<Described> classes;
    ScopedObjectAccess soa(Thread::Current());
    StackHandleScope<1> hs(soa.Self());
    Handle<mirror::ClassLoader> loader(hs.NewHandle(soa.Decode<mirror::ClassLoader>(class_loader)->GetParent()));
    size_t missing = 0u;
    // (All are loaded first: what is said of a field by its name is then the same in whatever order they are described.)
    for (bool describe : { false, true }) {
      for (const DexFile* dex_file : framework) {
        for (uint32_t i = 0; i != dex_file->NumClassDefs(); ++i) {
          const char* const descriptor = dex_file->GetClassDescriptor(dex_file->GetClassDef(i));
          ObjPtr<mirror::Class> klass = Runtime::Current()->GetClassLinker()->FindClass(soa.Self(), descriptor, loader);
          if (klass == nullptr) {
            soa.Self()->ClearException();
            missing += describe ? 1u : 0u;
          } else if (describe && &klass->GetDexFile() == dex_file) {  // (Or the boot class path has one of that name.)
            classes.push_back(Described());
            Describe(klass.Ptr(), &classes.back());
          }
        }
      }
    }
    std::sort(classes.begin(), classes.end(),
              [](const Described& a, const Described& b) { return a.of.name < b.of.name; });
    std::vector<uint32_t> words;
    Header header = {};
    memcpy(header.magic, kMagic, sizeof(header.magic));
    header.dex_files = framework.size();
    header.classes = classes.size();
    for (const DexFile* dex_file : framework) {
      words.push_back(dex_file->GetLocationChecksum());
    }
    Add(Class(), &words);  // (So that a class's lists begin where those of the one before it end.)
    for (Described& described : classes) {
      described.of.interfaces = header.interfaces += described.interfaces.size();
      described.of.fields = header.fields += described.fields.size();
      described.of.methods = header.methods += described.methods.size();
      Add(described.of, &words);
    }
    for (const Described& described : classes) {
      words.insert(words.end(), described.interfaces.begin(), described.interfaces.end());
    }
    for (const Described& described : classes) {
      for (const Field& field : described.fields) {
        Add(field, &words);
      }
    }
    for (const Described& described : classes) {
      for (const Method& method : described.methods) {
        Add(method, &words);
      }
    }
    header.id = Sum(header, words.data(), words.size());
    std::unique_ptr<File> file(OS::CreateEmptyFile(path.c_str()));
    if (file == nullptr || !file->WriteFully(&header, sizeof(header)) ||
        !file->WriteFully(words.data(), words.size() * sizeof(uint32_t)) || file->FlushCloseOrErase() != 0) {
      PLOG(ERROR) << "The framework's facts cannot be written";
      return false;
    }
    LOG(INFO) << "The framework described: " << header.classes << " classes (" << missing << " cannot be loaded), "
              << header.methods << " methods, " << header.fields << " fields, "
              << (sizeof(header) + words.size() * sizeof(uint32_t)) << " bytes";
    return true;
  }

 private:
  static constexpr char kMagic[] = "MGFRAME1";

  struct Header {
    char magic[sizeof(kMagic) - 1u];
    uint64_t id;  // The sum of all else.
    uint32_t dex_files, classes, interfaces, fields, methods, reserved;
  };

  struct Described {
    Class of;
    std::vector<Hash> interfaces;
    std::vector<Field> fields;
    std::vector<Method> methods;
  };

  FrameworkFacts() = default;

  template <typename T>
  static void Add(const T& record, std::vector<uint32_t>* words) {
    static_assert(sizeof(T) % sizeof(uint32_t) == 0u, "records are of words");
    const uint32_t* const from = reinterpret_cast<const uint32_t*>(&record);
    words->insert(words->end(), from, from + sizeof(T) / sizeof(uint32_t));
  }

  static uint64_t Sum(Header header, const uint32_t* words, size_t count) {
    header.id = 0u;
    return Mix(OfBytes(&header, sizeof(header)), OfBytes(words, count * sizeof(uint32_t)));
  }

  bool Map(File* file, std::string* why) {
    const int64_t size = file->GetLength();
    *why = "it is no description of a framework";
    if (size < static_cast<int64_t>(sizeof(Header)) || size % sizeof(uint32_t) != 0) {
      return false;
    }
    map_.reset(MemMap::MapFile(static_cast<size_t>(size), PROT_READ, MAP_PRIVATE, file->Fd(), /* start */ 0,
                               /* low_4gb */ false, "a framework's facts", why));
    if (map_ == nullptr) {
      return false;
    }
    header_ = reinterpret_cast<const Header*>(map_->Begin());
    const uint32_t* const words = reinterpret_cast<const uint32_t*>(header_ + 1);
    const size_t count = (static_cast<size_t>(size) - sizeof(Header)) / sizeof(uint32_t);
    const uint64_t expected = static_cast<uint64_t>(header_->dex_files) +
        (static_cast<uint64_t>(header_->classes) + 1u) * (sizeof(Class) / sizeof(uint32_t)) + header_->interfaces +
        static_cast<uint64_t>(header_->fields) * (sizeof(Field) / sizeof(uint32_t)) +
        static_cast<uint64_t>(header_->methods) * (sizeof(Method) / sizeof(uint32_t));
    if (memcmp(header_->magic, kMagic, sizeof(header_->magic)) != 0 || count != expected ||
        Sum(*header_, words, count) != header_->id) {
      return false;
    }
    dex_files_ = words;
    classes_ = reinterpret_cast<const Class*>(words + header_->dex_files);
    classes_end_ = classes_ + header_->classes + 1u;
    interfaces_ = reinterpret_cast<const Hash*>(classes_end_);
    fields_ = reinterpret_cast<const Field*>(interfaces_ + header_->interfaces);
    methods_ = reinterpret_cast<const Method*>(fields_ + header_->fields);
    why->clear();
    return true;
  }

  static Hash NameIn(Hash name) { return name; }
  template <typename T>
  static Hash NameIn(const T& record) { return record.name; }

  // Goes over two lists by name: `differ` is told of each name the lists do not say the same of; of every class, whose
  // lists' ends are not to be compared.
  template <typename T, typename F>
  static void Differ(const T* a, const T* a_end, const T* b, const T* b_end, const F& differ) {
    while (a != a_end || b != b_end) {
      const Hash name = a == a_end ? NameIn(*b) : b == b_end ? NameIn(*a) : std::min(NameIn(*a), NameIn(*b));
      const T* a_next = a;
      const T* b_next = b;
      for (; a_next != a_end && NameIn(*a_next) == name; ++a_next) {}
      for (; b_next != b_end && NameIn(*b_next) == name; ++b_next) {}
      if (std::is_same<T, Class>::value || a_next - a != b_next - b ||
          memcmp(a, b, (a_next - a) * sizeof(T)) != 0) {
        differ(a, a_next, b, b_next);
      }
      a = a_next;
      b = b_next;
    }
  }

  struct Noting {
    explicit Noting(std::vector<Hash>* names) : names(names) {}
    template <typename T>
    void operator()(const T* a, const T* a_end, const T* b, const T*) const {
      names->push_back(a != a_end ? NameIn(*a) : NameIn(*b));
    }
    std::vector<Hash>* const names;
  };

  static void Describe(mirror::Class* klass, Described* described) REQUIRES_SHARED(Locks::mutator_lock_) {
    const PointerSize pointer_size = Runtime::Current()->GetClassLinker()->GetImagePointerSize();
    mirror::Class* const super = klass->GetSuperClass();
    Class& of = described->of;
    of = Class();
    of.name = NameOf(klass);
    of.kind = Short(Mix(Mix(klass->GetAccessFlags() & (kAccJavaFlagsMask | kAccClassIsFinalizable),
                            klass->IsErroneous() ? 1u : IsSound(klass) ? 2u : 0u),
                        super == nullptr ? 0u : NameOf(super)));
    of.size = klass->IsVariableSize() ? 0u : klass->GetObjectSize();
    of.vtable = klass->IsInterface() ? 0u : klass->GetVTableLength();
    for (int32_t i = 0; i < klass->GetIfTableCount(); ++i) {
      described->interfaces.push_back(NameOf(klass->GetIfTable()->GetInterface(i)));
    }
    std::sort(described->interfaces.begin(), described->interfaces.end());
    for (ArtField& field : klass->GetSFields()) {
      Add(&field, described);
    }
    for (ArtField& field : klass->GetIFields()) {
      Add(&field, described);
    }
    for (ArtMethod& method : klass->GetMethods(pointer_size)) {  // With those copied from interfaces.
      described->methods.push_back(Method { NameOf(&method), Of(klass, &method), CodeOf(&method) });
    }
    std::sort(described->fields.begin(), described->fields.end(), [](const Field& a, const Field& b) {
      return a.name != b.name ? a.name < b.name : a.fact < b.fact;
    });
    std::sort(described->methods.begin(), described->methods.end(), [](const Method& a, const Method& b) {
      return a.name != b.name ? a.name < b.name : a.fact != b.fact ? a.fact < b.fact : a.code < b.code;
    });
  }

  // Whether the framework's own OAT file says that the class verified: an app's compile takes its word for it.
  static bool IsSound(mirror::Class* klass) REQUIRES_SHARED(Locks::mutator_lock_) {
    const OatFile::OatDexFile* const oat = klass->GetDexFile().GetOatDexFile();
    return klass->IsVerified() ||
        (oat != nullptr && oat->GetOatFile() != nullptr && oat->GetOatClass(klass->GetDexClassDefIndex()).GetStatus() >= ClassStatus::kVerified);
  }

  static void Add(ArtField* field, Described* described) REQUIRES_SHARED(Locks::mutator_lock_) {
    if ((field->GetAccessFlags() & kAccPrivate) == 0u) {  // (Only its own class's code names one: that says its offset, OfNamedField.)
      const DexFile& dex_file = *field->GetDexFile();
      described->fields.push_back(Field { NameOf(dex_file, dex_file.GetFieldId(field->GetDexFieldIndex())), Of(field) });
    }
  }

  static Hash Of(ArtField* field) REQUIRES_SHARED(Locks::mutator_lock_) {
    return Short(Mix(field->GetOffset().Uint32Value(), field->GetAccessFlags() & kAccJavaFlagsMask));
  }

  static Hash Of(mirror::Class* klass, ArtMethod* method) REQUIRES_SHARED(Locks::mutator_lock_) {
    constexpr uint32_t kFlags = kAccJavaFlagsMask | kAccConstructor | kAccCopied | kAccDefault;
    uint64_t fact = Mix(method->GetAccessFlags() & kFlags,
                        (method->IsDefaultConflicting() ? 1u : 0u) | (method->IsMiranda() ? 2u : 0u));
    if (method->GetDeclaringClass() != klass) {
      fact = Mix(fact, NameOf(method->GetDeclaringClass()));
    }
    // (Its index in the vtable: an interface's own methods have none there, and a direct one's says nothing.)
    return Short(method->IsDirect() || (klass->IsInterface() && !method->IsCopied()) ? fact :
                 Mix(fact, method->GetMethodIndex()));
  }

  // All of a small method's code, by names; of another, whether there is any and whether it always throws.
  static Hash CodeOf(ArtMethod* method) REQUIRES_SHARED(Locks::mutator_lock_) {
    if (method->IsNative() || method->IsAbstract() || !method->IsInvokable()) {
      return 0u;
    }
    const CodeItemDataAccessor code(method->DexInstructionData());
    if (!code.HasCodeItem()) {
      return 0u;
    }
    const uint64_t fact = Mix(code.TriesSize() == 0u ? 1u : 0u, AlwaysThrows(code) ? 1u : 0u);
    return Short(MayBeInlined(method) ? Mix(fact, OfBody(method, code)) : fact);
  }

  // As HInliner's AlwaysThrows.
  static bool AlwaysThrows(const CodeItemDataAccessor& code) {
    if (code.TriesSize() != 0u || code.InsnsSizeInCodeUnits() > kThrowingUnits) {
      return false;
    }
    bool throws = false;
    for (const DexInstructionPcPair& pair : code) {
      switch (pair.Inst().Opcode()) {
        case Instruction::RETURN:
        case Instruction::RETURN_VOID:
        case Instruction::RETURN_WIDE:
        case Instruction::RETURN_OBJECT:
        case Instruction::RETURN_VOID_NO_BARRIER:
          return false;
        case Instruction::THROW:
          throws = true;
          break;
        default:
          break;
      }
    }
    return throws;
  }

  static uint64_t OfBody(ArtMethod* method, const CodeItemDataAccessor& code) REQUIRES_SHARED(Locks::mutator_lock_) {
    const DexFile& dex_file = *method->GetDexFile();
    std::vector<uint16_t> units(code.Insns(), code.Insns() + code.InsnsSizeInCodeUnits());
    uint64_t fact = (static_cast<uint64_t>(code.RegistersSize()) << 32) | code.InsSize();
    if (method->IsConstructor() && HasFinalField(method->GetDeclaringClass())) {
      fact = Mix(fact, 1u);  // (It ends with a barrier: CompilerDriver::RequiresConstructorBarrier.)
    }
    for (const DexInstructionPcPair& pair : code) {
      const Instruction::Code opcode = pair.Inst().Opcode();
      uint16_t* const unit = &units[pair.DexPc()];
      switch (Instruction::IndexTypeOf(opcode)) {
        case Instruction::kIndexTypeRef:
          fact = Mix(fact, OfString(dex_file.StringByTypeIdx(dex::TypeIndex(unit[1]))));
          unit[1] = 0u;
          break;
        case Instruction::kIndexStringRef: {
          const bool jumbo = opcode == Instruction::CONST_STRING_JUMBO;
          fact = Mix(fact, OfString(dex_file.StringDataByIdx(
              dex::StringIndex(jumbo ? unit[1] | (static_cast<uint32_t>(unit[2]) << 16) : unit[1]))));
          unit[1] = 0u;
          unit[jumbo ? 2 : 1] = 0u;
          break;
        }
        case Instruction::kIndexFieldRef:
          fact = Mix(fact, OfNamedField(method, unit[1]));
          unit[1] = 0u;
          break;
        case Instruction::kIndexMethodRef: {
          const DexFile::MethodId& id = dex_file.GetMethodId(unit[1]);
          fact = Mix(Mix(fact, OfString(dex_file.StringByTypeIdx(id.class_idx_))), NameOf(dex_file, id));
          unit[1] = 0u;
          break;
        }
        default:
          break;  // (The indexes of what else there is stay as they are.)
      }
    }
    return Mix(fact, OfBytes(units.data(), units.size() * sizeof(uint16_t)));
  }

  static bool HasFinalField(mirror::Class* klass) REQUIRES_SHARED(Locks::mutator_lock_) {
    for (ArtField& field : klass->GetIFields()) {
      if (field.IsFinal()) {
        return true;
      }
    }
    return false;
  }

  static uint64_t OfNamedField(ArtMethod* method, uint32_t index) REQUIRES_SHARED(Locks::mutator_lock_) {
    const DexFile& dex_file = *method->GetDexFile();
    const DexFile::FieldId& id = dex_file.GetFieldId(index);
    uint64_t fact = Mix(OfString(dex_file.StringByTypeIdx(id.class_idx_)), NameOf(dex_file, id));
    ClassLinker* const linker = Runtime::Current()->GetClassLinker();
    ObjPtr<mirror::Class> klass = linker->LookupResolvedType(id.class_idx_, method);
    if (klass != nullptr) {
      for (bool is_static : { true, false }) {
        ArtField* const field = linker->FindResolvedField(klass, method->GetDexCache(), method->GetClassLoader(), index, is_static);
        fact = Mix(fact, field == nullptr ? 0u : Mix(NameOf(field->GetDeclaringClass().Ptr()), Of(field)));
      }
    }
    return fact;
  }

  std::unique_ptr<MemMap> map_;
  const Header* header_ = nullptr;
  const uint32_t* dex_files_ = nullptr;
  const Class* classes_ = nullptr;  // The first is none: where the lists of the next begin.
  const Class* classes_end_ = nullptr;
  const Hash* interfaces_ = nullptr;
  const Field* fields_ = nullptr;
  const Method* methods_ = nullptr;

  DISALLOW_COPY_AND_ASSIGN(FrameworkFacts);
};

}  // namespace megler
}  // namespace art

#endif  // MEGLER_ANDROID9_ART_FRAMEWORK_FACTS_H_
