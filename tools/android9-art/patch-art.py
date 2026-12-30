#!/usr/bin/env python3
"""
Megler's changes to Android 9's ART sources, made in place before the build (tools/android9-art.sh). Each is found by
the text it goes after, says its name in a comment, and is refused loudly when that text is not found.

Every run makes them all on the files as they were fetched, which are kept beside the sources (aosp/.megler-fetched) as each
is first changed: an edit that is changed here is changed in the tree as well, and one taken away is gone. (Until 2026-12-24
an edit was left alone where its marker was found: one changed since stayed as it had been, and one whose name begins
another's was never made.)

class_linker.cc: what an app built for a later Android names that Android 9's boot classes lack, found as Megler's own
runtime finds it (core/src/dvm/mg_dvm_class.c):
  - java.nio's covariant returns: ByteBuffer.position(I)Ljava/nio/ByteBuffer; is Buffer's position(I)Ljava/nio/Buffer;
    (Java 9 gave the buffers their own; Android 9's libcore has only Buffer's, which returns the same buffer), and to the
    verifier the call gives what it names (covariantreturn, method_verifier.cc);
  - a static method or static field a boot class lacks is megler.members.<the class>'s of the same name and signature,
    the class's or one of its superclasses' (core/framework-overlay/megler/members), for app code only.

native/java_lang_Class.cc: Class.forName from the framework finds the app's classes. Megler's runtime has the app, the
framework and libcore in one namespace, and its framework names the app's classes by name alone (megler.ResInflate's
drawables, Fragment.instantiate, megler.AppRunner's components). A name the boot class loader or the framework's (the
system class loader) does not have is looked for in the app's class loader as well, the one Megler says
(MeglerSetAppLoader, artvm/mg_artvm.c).
"""
import hashlib
import re
import sys
from pathlib import Path

art = Path(sys.argv[1])
MARK = r'\bMEGLER: '


def write(p, s):
    """With the line ends the sources have on every PC: ART's own generate_operator_out.py does not know the end of an
    enum in a header whose lines end as Windows' do."""
    p.write_bytes(s.encode('utf-8'))


FETCHED = art.parent / '.megler-fetched'
texts = {}  # Of each file changed: its text so far, written at the end (write_patched).


def fetched(rel):
    """The file as it was fetched. That is one with none of Megler's markers, kept for the runs to come."""
    p, kept = art / rel, FETCHED / rel.replace('../', '')
    s = p.read_text(encoding='utf-8')
    if re.search(MARK, s) is None:
        if not kept.exists() or kept.read_text(encoding='utf-8') != s:
            kept.parent.mkdir(parents=True, exist_ok=True)
            write(kept, s)
        return s
    if not kept.exists():
        sys.exit(f'patch-art: {rel} was changed by an older patch-art.py, and there is no copy of it as it was fetched. '
                 f'Fetch the sources again: rm {art.as_posix()}/.whole {art.parent.as_posix()}/external/vixl/.whole, then '
                 'tools/android9-art-sources.sh')
    return kept.read_text(encoding='utf-8')


def patch(rel, edits):
    s = texts[rel] if rel in texts else fetched(rel)
    for tag, anchor, text, where in edits:
        if s.count(anchor) != 1:
            sys.exit(f'patch-art: {rel}: the text for {tag} is there {s.count(anchor)} times, not once')
        s = s.replace(anchor, text + anchor if where == 'before' else text if where == 'replace' else anchor + text)
        if re.search(MARK + re.escape(tag) + r'(?!\w)', s) is None:
            sys.exit(f'patch-art: {rel}: the edit {tag} does not say its own name')
    texts[rel] = s


def write_patched():
    for rel, s in texts.items():
        p = art / rel
        if p.read_bytes() != s.encode('utf-8'):
            write(p, s)
            print(f'patch-art: patched {rel}')

HELPERS = '''
// MEGLER: fallbacks (tools/android9-art/patch-art.py)
// What an app built for a later Android names that Android 9's boot classes lack, found as Megler's runtime finds it.
// MEGLER: platform (the boot class path's loader, or the system class loader, which has Megler's framework)
static bool MeglerIsPlatform(ObjPtr<mirror::ClassLoader> l) REQUIRES_SHARED(Locks::mutator_lock_) {
  if (l == nullptr) {
    return true;
  }
  jobject system = Runtime::Current()->GetSystemClassLoader();
  return system != nullptr && l.Ptr() == Thread::Current()->DecodeJObject(system).Ptr();
}

// (While dex2oat writes an app's image: a class of members found for a name in a DEX file would be made anew in tables that were just pruned, and with it the DEX cache of the framework's, which the image must not have.)
static bool g_megler_no_members = false;
void MeglerNoMembers(bool none) {
  g_megler_no_members = none;
}

static ObjPtr<mirror::Class> MeglerMembersOf(ClassLinker* linker,
                                             ObjPtr<mirror::Class> k,
                                             ObjPtr<mirror::ClassLoader> class_loader)
    REQUIRES_SHARED(Locks::mutator_lock_) {
  if (g_megler_no_members) {
    return nullptr;
  }
  std::string storage;
  std::string members = std::string("Lmegler/members/") + (k->GetDescriptor(&storage) + 1);
  Thread* self = Thread::Current();
  StackHandleScope<1> hs(self);
  Handle<mirror::ClassLoader> loader(hs.NewHandle(class_loader));
  ObjPtr<mirror::Class> found = linker->FindClass(self, members.c_str(), loader);
  if (found == nullptr) {
    self->ClearException();
  }
  return found;
}

static ArtMethod* MeglerFallbackMethod(ClassLinker* linker,
                                       ObjPtr<mirror::Class> klass,
                                       ObjPtr<mirror::DexCache> dex_cache,
                                       ObjPtr<mirror::ClassLoader> class_loader,
                                       uint32_t method_idx,
                                       PointerSize pointer_size)
    REQUIRES_SHARED(Locks::mutator_lock_) {
  const DexFile& dex_file = *dex_cache->GetDexFile();
  const DexFile::MethodId& id = dex_file.GetMethodId(method_idx);
  const char* name = dex_file.GetMethodName(id);
  std::string sig = dex_file.GetMethodSignature(id).ToString();
  std::string storage;
  const char* descriptor = klass->GetDescriptor(&storage);
  if (strncmp(descriptor, "Ljava/nio/", 10) == 0) {
    static const char* const kNames[] = { "position", "limit", "mark", "reset", "clear", "flip", "rewind" };
    size_t close = sig.find(')');
    if (close != std::string::npos && sig.compare(close + 1, std::string::npos, descriptor) == 0) {
      for (const char* n : kNames) {
        if (strcmp(name, n) == 0) {
          std::string want = sig.substr(0, close + 1) + "Ljava/nio/Buffer;";
          ArtMethod* m = klass->FindClassMethod(name, want, pointer_size);
          if (m != nullptr) {
            return m;
          }
        }
      }
    }
  }
  if (class_loader == nullptr || !MeglerIsPlatform(klass->GetClassLoader()) || klass->IsInterface()) {
    return nullptr;
  }
  for (ObjPtr<mirror::Class> k = klass; k != nullptr && MeglerIsPlatform(k->GetClassLoader()); k = k->GetSuperClass()) {
    ObjPtr<mirror::Class> members = MeglerMembersOf(linker, k, class_loader);
    if (members != nullptr) {
      ArtMethod* m = members->FindClassMethod(name, sig, pointer_size);
      // (An instance method the members class has as a static one with the object first: an invoke-virtual of it calls
      // that, as MeglerMembersStatic lets it, art_method-inl.h.)
      if (m == nullptr && sig.size() > 1 && sig[0] == '(') {
        std::string k_storage;
        m = members->FindClassMethod(name, "(" + std::string(k->GetDescriptor(&k_storage)) + sig.substr(1), pointer_size);
      }
      if (m != nullptr && m->IsStatic() && m->GetDeclaringClass() == members) {
        return m;
      }
    }
  }
  return nullptr;
}

static ArtField* MeglerFallbackStaticField(ClassLinker* linker,
                                           ObjPtr<mirror::Class> klass,
                                           const char* name,
                                           const char* type,
                                           ObjPtr<mirror::ClassLoader> class_loader)
    REQUIRES_SHARED(Locks::mutator_lock_) {
  if (class_loader == nullptr || !MeglerIsPlatform(klass->GetClassLoader())) {
    return nullptr;
  }
  for (ObjPtr<mirror::Class> k = klass; k != nullptr && MeglerIsPlatform(k->GetClassLoader()); k = k->GetSuperClass()) {
    ObjPtr<mirror::Class> members = MeglerMembersOf(linker, k, class_loader);
    if (members != nullptr) {
      ArtField* f = members->FindDeclaredStaticField(name, type);
      if (f != nullptr) {
        return f;
      }
    }
  }
  return nullptr;
}

'''

patch('runtime/class_linker.cc', [
    ('fallbacks', 'ArtMethod* ClassLinker::FindResolvedMethod(ObjPtr<mirror::Class> klass,', HELPERS, 'before'),
    ('method', '''    resolved = klass->FindClassMethod(dex_cache, method_idx, image_pointer_size_);
  }
  DCHECK(resolved == nullptr || resolved->GetDeclaringClassUnchecked() != nullptr);''', '''
  // MEGLER: method
  if (resolved == nullptr) {
    resolved = MeglerFallbackMethod(this, klass, dex_cache, class_loader, method_idx, image_pointer_size_);
  }''', 'after'),
    ('field', '''    resolved = is_static ? mirror::Class::FindStaticField(self, klass, name, type)
                         : klass->FindInstanceField(name, type);
  }
''', '''  // MEGLER: field
  if (resolved == nullptr && is_static) {
    const DexFile::FieldId& field_id = dex_file.GetFieldId(field_idx);
    resolved = MeglerFallbackStaticField(this, klass, dex_file.GetFieldName(field_id),
                                         dex_file.GetFieldTypeDescriptor(field_id), class_loader);
  }
''', 'after'),
    ('fieldjls', '''  resolved = mirror::Class::FindField(self, klass, name, type);
''', '''  // MEGLER: fieldjls
  if (resolved == nullptr) {
    resolved = MeglerFallbackStaticField(this, klass, name, type, class_loader);
  }
''', 'after'),
])

# A class an app loads with the boot class loader -- new DexFile(<its own APK>).loadClass(name, null), as Facebook's apps load
# helpers of theirs to be let call hidden members -- finds the framework's classes: on Android those lie on the boot class
# path, here Megler's framework is the system class loader's. It found none: Instagram Lite asks such a class for its method
# apply(Context, PackageManager), and the NoClassDefFoundError ended it four seconds after its start. The app's own classes
# such a class does not find, as on Android, and what the boot class path's own files ask for is as it was.
#
# And it finds one again that it has found (bootloadedlookup). A DexCache keeps the classes a file's code has named in 1024
# places, by the number of the type, and one gives way to another whose number ends alike; what has been resolved is then
# looked up in the table of the class's loader, and has to be there: ART goes on without asking. The boot class loader's
# has none of the framework's here, and the app ended at the next call of such a class's method.
BOOT_LOADED_FROM = r'''// MEGLER: bootloadedfrom (tools/android9-art/patch-art.py)
// Where a class of this DEX file finds the framework's when an app loaded it with the boot class loader; null for the files
// of the boot class path, which have no need of it.
static jobject MeglerLoaderForBootLoaded(ClassLinker* linker, const DexFile* dex_file) {
  Runtime* runtime = Runtime::Current();
  jobject system = runtime->IsAotCompiler() || !runtime->IsStarted() ? nullptr : runtime->GetSystemClassLoader();
  const std::vector<const DexFile*>& boot = linker->GetBootClassPath();
  return system == nullptr || std::find(boot.begin(), boot.end(), dex_file) != boot.end() ? nullptr : system;
}

'''
BOOT_LOADED_LOOKUP = '''    if (UNLIKELY(type == nullptr) && class_loader == nullptr) {  // MEGLER: bootloadedlookup
      jobject system = MeglerLoaderForBootLoaded(this, &dex_file);
      if (system != nullptr) {
        type = LookupClass(self, descriptor, hash, ObjPtr<mirror::ClassLoader>::DownCast(self->DecodeJObject(system)));
      }
    }
'''
BOOT_LOADED = r'''// MEGLER: bootloaded (tools/android9-art/patch-art.py)
// A class of the framework named by a class that an app loaded with the boot class loader; or null, an exception pending.
static ObjPtr<mirror::Class> MeglerFrameworkForBootLoaded(ClassLinker* linker,
                                                          Thread* self,
                                                          const char* descriptor,
                                                          Handle<mirror::DexCache> dex_cache)
    REQUIRES_SHARED(Locks::mutator_lock_) {
  jobject system = MeglerLoaderForBootLoaded(linker, dex_cache->GetDexFile());
  if (system == nullptr) {
    return nullptr;
  }
  self->ClearException();
  StackHandleScope<1> hs(self);
  Handle<mirror::ClassLoader> loader(
      hs.NewHandle(ObjPtr<mirror::ClassLoader>::DownCast(self->DecodeJObject(system))));
  return linker->FindClass(self, descriptor, loader);
}

'''
BOOT_LOADED_FIND = '''  if (UNLIKELY(resolved == nullptr) && class_loader == nullptr) {  // MEGLER: bootloadedfind
    resolved = MeglerFrameworkForBootLoaded(this, self, descriptor, dex_cache);
  }
'''
# Nothing dex2oat does: no app is compiled anew for it (compiler_rules).
RUNNING_ONLY = [BOOT_LOADED_FROM, BOOT_LOADED_LOOKUP, BOOT_LOADED, BOOT_LOADED_FIND]
patch('runtime/class_linker.cc', [
    ('bootloadedfrom', '''ObjPtr<mirror::Class> ClassLinker::DoLookupResolvedType(dex::TypeIndex type_idx,
''', BOOT_LOADED_FROM, 'before'),
    ('bootloadedlookup', '''    type = LookupClass(self, descriptor, hash, class_loader.Ptr());
''', BOOT_LOADED_LOOKUP, 'after'),
    ('bootloaded', '''ObjPtr<mirror::Class> ClassLinker::DoResolveType(dex::TypeIndex type_idx,
''', BOOT_LOADED, 'before'),
    ('bootloadedfind', '''  ObjPtr<mirror::Class> resolved = FindClass(self, descriptor, class_loader);
''', BOOT_LOADED_FIND, 'after'),
])

# What the boot class path's table keeps besides its classes -- the DexCache of each DEX file a class was loaded from with the
# boot class loader, and the DexFile -- is looked at again in a concurrent collection's pause, as the classes logged since the
# collection was over the table are. Nothing logged these, for on Android nothing else is needed: the first class loaded from
# such a file is new to the table, is logged, and keeps the DexCache itself. Here the app's processes share the table: the
# second one to load Facebook's helper (above) finds the class there, the new DexCache is the table's alone, and one put there
# while a collection marked was let go. The next collection then read a free slot as an object, and the app ended (Instagram
# Lite on 0.1.0.988, two starts of sixteen).
STRONG_ROOTS_DECL = '''
  // MEGLER: strongrootsdecl -- what is kept besides the classes and the oat files' roots.
  template<class Visitor>
  void MeglerVisitStrongRoots(const Visitor& visitor)
      NO_THREAD_SAFETY_ANALYSIS
      REQUIRES(!lock_)
      REQUIRES_SHARED(Locks::mutator_lock_);
'''
STRONG_ROOTS = '''template<class Visitor>  // MEGLER: strongroots
void ClassTable::MeglerVisitStrongRoots(const Visitor& visitor) {
  ReaderMutexLock mu(Thread::Current(), lock_);
  for (GcRoot<mirror::Object>& root : strong_roots_) {
    visitor.VisitRoot(root.AddressWithoutBarrier());
  }
}

'''
STRONG_ROOTS_NEW = '''    // MEGLER: strongrootsnew
    boot_class_table_->MeglerVisitStrongRoots(UnbufferedRootVisitor(visitor, RootInfo(kRootStickyClass)));
'''
RUNNING_ONLY += [STRONG_ROOTS_DECL, STRONG_ROOTS, STRONG_ROOTS_NEW]
patch('runtime/class_table.h', [
    ('strongrootsdecl', '''  template<class Visitor>
  void VisitRoots(const Visitor& visitor)
      NO_THREAD_SAFETY_ANALYSIS
      REQUIRES(!lock_)
      REQUIRES_SHARED(Locks::mutator_lock_);
''', STRONG_ROOTS_DECL, 'after'),
])
patch('runtime/class_table-inl.h', [
    ('strongroots', '''template <typename Visitor, ReadBarrierOption kReadBarrierOption>
bool ClassTable::Visit(Visitor& visitor) {
''', STRONG_ROOTS, 'before'),
])
patch('runtime/class_linker.cc', [
    ('strongrootsnew', '''  } else if (!kUseReadBarrier && (flags & kVisitRootFlagNewRoots) != 0) {
''', STRONG_ROOTS_NEW, 'after'),
])

APP_LOADER = r'''// MEGLER: apploader
static jobject g_megler_app_loader = nullptr;

extern "C" void MeglerSetAppLoader(JNIEnv* env, jobject loader) {
  jobject old = g_megler_app_loader;
  g_megler_app_loader = loader != nullptr ? env->NewGlobalRef(loader) : nullptr;
  if (old != nullptr) {
    env->DeleteGlobalRef(old);
  }
}

'''

FIND = r'''  Handle<mirror::Class> c(
      hs.NewHandle(class_linker->FindClass(soa.Self(), descriptor.c_str(), class_loader)));
'''

FORNAME = r'''  // MEGLER: forname
  MutableHandle<mirror::Class> c(
      hs.NewHandle(class_linker->FindClass(soa.Self(), descriptor.c_str(), class_loader)));
  if (c == nullptr && g_megler_app_loader != nullptr) {
    ObjPtr<mirror::ClassLoader> app = soa.Decode<mirror::ClassLoader>(g_megler_app_loader);
    jobject system = Runtime::Current()->GetSystemClassLoader();
    if (app != class_loader.Get() &&
        (class_loader == nullptr ||
         (system != nullptr && class_loader.Get() == soa.Decode<mirror::ClassLoader>(system)))) {
      soa.Self()->ClearException();
      StackHandleScope<1> hs2(soa.Self());
      Handle<mirror::ClassLoader> app_loader(hs2.NewHandle(app));
      c.Assign(class_linker->FindClass(soa.Self(), descriptor.c_str(), app_loader));
    }
  }
'''

# Megler's framework is not Android's: some of its methods and classes are final where Android's are open,
# and an app that overrides one is refused (LinkageError) where it runs on a phone. TikTok Lite met five
# such in a row (Handler.sendMessageAtTime, Bitmap's, SpannableStringInternal.charAt...). A final of the
# framework's, on the system class loader, is let be overridden; libcore's, on the boot class path, are
# still enforced as on Android. tools/framework-finals.py still finds the public ones at build time.
FINAL_HELPER = '''
// MEGLER: frameworkfinal
static bool MeglerFrameworkFinal(ObjPtr<mirror::Class> c) REQUIRES_SHARED(Locks::mutator_lock_) {
  ObjPtr<mirror::ClassLoader> l = c->GetClassLoader();
  if (l == nullptr) return false;
  jobject sys = Runtime::Current()->GetSystemClassLoader();
  return sys != nullptr && Thread::Current()->DecodeJObject(sys) == l;
}

'''
patch('runtime/class_linker.cc', [
    ('frameworkfinal', 'bool ClassLinker::LoadSuperAndInterfaces(Handle<mirror::Class> klass, const DexFile& dex_file) {', FINAL_HELPER, 'before'),
    ('finalclassopen', '''  if (super->IsFinal()) {
    ThrowVerifyError(klass.Get(),
                     "Superclass %s of %s is declared final",''', '''  if (super->IsFinal() && MeglerFrameworkFinal(super)) {  // MEGLER: finalclassopen
    LOG(WARNING) << "Megler: " << klass->PrettyDescriptor() << " extends the framework's final " << super->PrettyDescriptor();
  } else
''', 'before'),
    ('finalmethodopen', '''        if (super_method->IsFinal()) {
          ThrowLinkageError(klass.Get(), "Method %s overrides final method in class %s",''', '''        if (super_method->IsFinal() && MeglerFrameworkFinal(super_method->GetDeclaringClass())) {  // MEGLER: finalmethodopen
          LOG(WARNING) << "Megler: " << virtual_method->PrettyMethod() << " overrides the framework's final " << super_method->PrettyMethod();
        } else
''', 'before'),
])

# A string constant of the app's DEX files given to its code as another: Megler's flag string-swap-<old>=<new>, or a
# compatibility profile's (core/src/dvm/mg_dvm_object.c, mg_dvm_string_swap_add; core/src/drivers/mg_java_compat.c), as
# Megler's runtime does in mg_dvm_const_string. Megler tells them before the runtime is made (MeglerStringSwapAdd,
# core/src/artvm/mg_artvm.c) and is told the first time each is given (MeglerStringSwapped), for its log.
#   - "swaphelpers", "swapresolve", "swaplookup": where the class linker makes a DEX file's string an object
#     (ResolveString, LookupString), the one way every kind of code takes a string constant: the interpreter's
#     const-string, compiled code's .bss entry and its
#     runtime call (ResolveStringFromCode), the JIT's lookup as it compiles (HSharpening: the object it finds is the one it
#     puts in its code). Exactly the old text, of printable ASCII; only in DEX files that are not the system's (/system/:
#     the boot class path, the framework, the platform's libraries, Google Play services); never inside dex2oat.
#   - "stringbss": dex2oat compiling an app's DEX file (not /system/'s) takes even the boot image's strings through the
#     oat's .bss, resolved at run time by the class linker, not straight from the boot image's intern table (Android 9's
#     kBootImageInternTable). So the code compiled ahead of time holds none of the app's strings, the swap reaches it, and
#     the oat is the same with the flag or without (and is not compiled again when it changes). Each boot image string the
#     app's code uses costs a slot of its .bss and one lookup at its first use. (An oat compiled before this patch keeps
#     its boot image strings: only a constant that is also one of the boot image's own would not be given there.)
STRING_SWAP = r'''// MEGLER: swaphelpers (tools/android9-art/patch-art.py)
namespace {
struct MeglerStringSwap {
  char from[96];
  char to[96];
  uint32_t from_length;
  uint32_t to_length;
  std::atomic<int> said;
};
MeglerStringSwap g_megler_string_swaps[4];
std::atomic<int> g_megler_string_swap_count(0);

bool MeglerSwapTextOk(const char* s, size_t n) {
  if (n == 0 || n >= sizeof(g_megler_string_swaps[0].from)) {
    return false;
  }
  for (size_t i = 0; i < n; ++i) {
    if (static_cast<unsigned char>(s[i]) < 0x20 || static_cast<unsigned char>(s[i]) > 0x7e) {
      return false;
    }
  }
  return true;
}
}  // namespace

extern "C" {
// Called the first time each swap is given, with its index (MeglerStringSwapAdd's answer) and the DEX file's location.
__attribute__((visibility("default"))) void (*MeglerStringSwapped)(int index, const char* location) = nullptr;

// Before the runtime is made: `from` (exactly) given as `to`, both printable ASCII under 96 characters. Its index, or -1.
__attribute__((visibility("default"))) int MeglerStringSwapAdd(const char* from, const char* to) {
  int n = g_megler_string_swap_count.load(std::memory_order_relaxed);
  size_t from_length = strlen(from);
  size_t to_length = strlen(to);
  if (n >= 4 || !MeglerSwapTextOk(from, from_length) || !MeglerSwapTextOk(to, to_length)) {
    return -1;
  }
  memcpy(g_megler_string_swaps[n].from, from, from_length + 1);
  memcpy(g_megler_string_swaps[n].to, to, to_length + 1);
  g_megler_string_swaps[n].from_length = static_cast<uint32_t>(from_length);
  g_megler_string_swaps[n].to_length = static_cast<uint32_t>(to_length);
  g_megler_string_swaps[n].said.store(0, std::memory_order_relaxed);
  g_megler_string_swap_count.store(n + 1, std::memory_order_release);
  return n;
}
}

// (What is kept of a start's lookups is of these swaps: a string found by it is not asked for again, "resolvedkept".)
static uint32_t MeglerSwapsSum() {
  uint32_t sum = 0u;
  for (int i = 0, n = g_megler_string_swap_count.load(std::memory_order_acquire); i < n; ++i) {
    for (const char* text : { g_megler_string_swaps[i].from, g_megler_string_swaps[i].to }) {
      for (const char* p = text; ; ++p) {
        sum = (sum ^ static_cast<unsigned char>(*p)) * 0x01000193u + 1u;
        if (*p == '\0') {  // (a raw string of Python's: one backslash)
          break;
        }
      }
    }
  }
  return sum;
}

// The text the code of `dex_file` is given for its string `*utf8` (modified UTF-8, `*utf16_length` units).
static void MeglerSwapString(const DexFile& dex_file, const char** utf8, uint32_t* utf16_length) {
  const int n = g_megler_string_swap_count.load(std::memory_order_acquire);
  if (LIKELY(n == 0)) {
    return;
  }
  for (int i = 0; i < n; ++i) {
    MeglerStringSwap& s = g_megler_string_swaps[i];
    // (Of ASCII alone, its units are its bytes: the same length and the same bytes are the same string.)
    if (*utf16_length != s.from_length || strcmp(*utf8, s.from) != 0) {
      continue;
    }
    if (Runtime::Current()->IsAotCompiler() || dex_file.GetLocation().compare(0, 8, "/system/") == 0) {
      return;
    }
    if (s.said.exchange(1) == 0) {
      if (MeglerStringSwapped != nullptr) {
        MeglerStringSwapped(i, dex_file.GetLocation().c_str());
      } else {
        LOG(INFO) << "Megler: the string constant \"" << s.from << "\" of " << dex_file.GetLocation() << " given as \""
                  << s.to << "\"";
      }
    }
    *utf8 = s.to;
    *utf16_length = s.to_length;
    return;
  }
}

'''

patch('runtime/class_linker.cc', [
    ('swapincludes', '#include <algorithm>\n', '#include <atomic>  // MEGLER: swapincludes\n#include <cstring>\n', 'before'),
    ('swaphelpers', '''ObjPtr<mirror::String> ClassLinker::ResolveString(dex::StringIndex string_idx,
                                                  Handle<mirror::DexCache> dex_cache) {''', STRING_SWAP, 'before'),
    ('swapresolve', '''  ObjPtr<mirror::String> string = intern_table_->InternStrong(utf16_length, utf8_data);
''', '''  MeglerSwapString(dex_file, &utf8_data, &utf16_length);  // MEGLER: swapresolve
''', 'before'),
    ('swaplookup', '''  ObjPtr<mirror::String> string =
      intern_table_->LookupStrong(Thread::Current(), utf16_length, utf8_data);
''', '''  MeglerSwapString(dex_file, &utf8_data, &utf16_length);  // MEGLER: swaplookup
''', 'before'),
])

patch('compiler/optimizing/sharpening.cc', [
    ('stringbss', '''      // AOT app compilation. Try to lookup the string without allocating if not found.
      string = class_linker->LookupString(string_index, dex_cache.Get());
      if (string != nullptr && runtime->GetHeap()->ObjectIsInBootImageSpace(string)) {''', '''      // AOT app compilation. Try to lookup the string without allocating if not found.
      string = class_linker->LookupString(string_index, dex_cache.Get());
      // MEGLER: stringbss -- an app's DEX file takes even the boot image's strings through its .bss (patch-art.py).
      if (string != nullptr && runtime->GetHeap()->ObjectIsInBootImageSpace(string) &&
          dex_file.GetLocation().compare(0, 8, "/system/") == 0) {''', 'replace'),
])

patch('runtime/native/java_lang_Class.cc', [
    ('apploader', 'static jclass Class_classForName(JNIEnv* env, jclass, jstring javaName, jboolean initialize,', APP_LOADER, 'before'),
    ('forname', FIND, FORNAME, 'replace'),
])

# Not for libcore's BootClassLoader: its findClass asks Class.classForName(name, false, null) for every class any loader
# delegates to it, and the boot class loader is not to find the app's classes (Megler's runtime leaves it out the same
# way). The first caller that is not java.lang.Class says who asks.
FROM_BOOT = r'''// MEGLER: fromboot
static bool MeglerFromBootLoader(Thread* self) REQUIRES_SHARED(Locks::mutator_lock_) {
  for (size_t n = 1; n < 8; ++n) {
    NthCallerVisitor visitor(self, n);
    visitor.WalkStack();
    if (visitor.caller == nullptr) {
      return false;
    }
    std::string storage;
    const char* descriptor = visitor.caller->GetDeclaringClass()->GetDescriptor(&storage);
    if (strcmp(descriptor, "Ljava/lang/Class;") != 0) {
      return strcmp(descriptor, "Ljava/lang/BootClassLoader;") == 0;
    }
  }
  return false;
}

'''

patch('runtime/native/java_lang_Class.cc', [
    ('fromboot', 'static jclass Class_classForName(JNIEnv* env, jclass, jstring javaName, jboolean initialize,', FROM_BOOT, 'before'),
    ('notboot', '  if (c == nullptr && g_megler_app_loader != nullptr) {\n',
     '  // MEGLER: notboot\n  if (c == nullptr && g_megler_app_loader != nullptr && !MeglerFromBootLoader(soa.Self())) {\n', 'replace'),
])

# The collector's totals for Megler's reports, read straight from the heap: asked from any thread, attached to ART or
# not, and as the process ends (artvm/mg_artvm.c, mg_artvm_gc_totals). Zeros when no runtime runs.
GC_TOTALS = r'''// MEGLER: gctotals
extern "C" void MeglerGcTotals(uint64_t* count, uint64_t* ns) {
  Runtime* runtime = Runtime::Current();
  // (Only once the runtime has started: before, its heap is being made, its collectors' list among it.)
  gc::Heap* heap = runtime != nullptr && runtime->IsStarted() ? runtime->GetHeap() : nullptr;
  *count = heap != nullptr ? heap->GetGcCount() : 0;
  *ns = heap != nullptr ? heap->GetGcTime() : 0;
}

'''

patch('runtime/native/dalvik_system_VMDebug.cc', [
    ('gctotals', 'static jlong VMDebug_countInstancesOfClass(', GC_TOTALS, 'before'),
])

# The boot class path's loader has the framework's classes on Android, for it lies on that path. Here Megler's framework is the
# system class loader's, and java.lang.BootClassLoader found none of it: Object.class.getClassLoader().loadClass("android...") threw, and
# so did every loader whose parent it is. Google Play services 26 loads its modules with a loader of its own below API 29, which
# asks the boot class path's first and its parent, that has only Google's own classes, last: no module of theirs loaded in a Flutter app on
# a phone of Direct3D level 9_x, where Flutter is told API 28 (NoClassDefFoundError: android.content.Context; Lichess, 2026-12-24).
#
# BootClassLoader.loadClass asks here first, with no loader; nobody else does. What the system class loader has is looked for as ART
# looks for an app's classes itself: the boot class path's own files first, then the framework's, no Java called and so no loader asked again.
# The app's classes are none of it.
BOOT_FRAMEWORK = '''  // MEGLER: bootframework
  if (loader == nullptr && Runtime::Current()->IsStarted()) {
    jobject system = Runtime::Current()->GetSystemClassLoader();
    if (system != nullptr) {
      StackHandleScope<1> hs(soa.Self());
      c = VMClassLoader::FindClassInPathClassLoader(cl, soa, soa.Self(), descriptor.c_str(), descriptor_hash,
                                                    hs.NewHandle(soa.Decode<mirror::ClassLoader>(system)));
      if (c != nullptr) {
        return soa.AddLocalReference<jclass>(c);
      }
    }
  }

'''
patch('runtime/native/java_lang_VMClassLoader.cc', [
    ('bootframework', '''  // The class wasn't loaded, yet, and our fast-path did not apply (e.g., we didn't understand the
  // classloader chain).
  return nullptr;
''', BOOT_FRAMEWORK, 'before'),
])

# And a DelegateLastClassLoader's: the boot class path's classes come before its own files', and here those of Megler's framework did not, where ART looks for a class itself
# (FindClassInBaseDexClassLoader; BootClassLoader.loadClass, above, is asked where it does not know the loaders' chain). Google Play services 26 loads each of its modules with
# one, and R8 puts into a module an empty class of a name of Android's newer than the module's minSdkVersion that one of its own extends, whose initializer throws: Play Games'
# sign-in found that one for android.util.FloatProperty as its first button was made, and ended the app (Arknights, 2026-12-27: InflateException, NoClassDefFoundError).
#
# Asked at run time alone: a compile has no system class loader.
LAST_FRAMEWORK = '''    {  // MEGLER: lastframework
      jobject megler_system = Runtime::Current()->GetSystemClassLoader();
      if (megler_system != nullptr) {
        StackHandleScope<1> hs(self);
        Handle<mirror::ClassLoader> h_system(hs.NewHandle(soa.Decode<mirror::ClassLoader>(megler_system)));
        if (h_system.Get() != class_loader.Get() &&
            FindClassInBaseDexClassLoader(soa, self, descriptor, hash, h_system, result) &&
            *result != nullptr) {
          return true;  // The class is the framework's: on Android, the boot class path's.
        }
      }
    }

'''
RUNNING_ONLY += [LAST_FRAMEWORK]
patch('runtime/class_linker.cc', [
    ('lastframework', '''    *result = FindClassInBaseDexClassLoaderClassPath(soa, descriptor, hash, class_loader);
    if (*result != nullptr) {
      return true;  // Found the class in the current class loader
    }
''', LAST_FRAMEWORK, 'before'),
])

# A method that has become hot in a loop goes on in its compiled code from the middle of that loop (on-stack replacement, OSR): the stub below
# lays out the compiled method's frame and jumps behind its beginning, where a method puts by the registers it uses of its caller's. At its end
# the method takes them back from its frame all the same. The stub saved the core registers itself, and gave them back after it; not s16 to
# s31. Of those the method had used, its caller's were 0 from then on: a double or a float that compiled code kept over the call -- a constant
# of its loop's, a coordinate, a time -- was 0 once such a method had returned. Android 9's own fault, on ARM; later versions save them, as here. Seen in the test app
# data (a player's speed of 1.5 came as 0); an app's code runs so until it has been compiled ahead of time, and a plug-in's always.
patch('runtime/arch/arm/quick_entrypoints_arm.S', [
    ('osrfloats', '''    SPILL_ALL_CALLEE_SAVE_GPRS             @ Spill regs (9)
    SAVE_SIZE=9*4
''', '''    SPILL_ALL_CALLEE_SAVE_GPRS             @ Spill regs (9)
    vpush  {s16-s31}                       @ MEGLER: osrfloats (tools/android9-art/patch-art.py)
    .cfi_adjust_cfa_offset 64
    SAVE_SIZE=9*4+16*4
''', 'replace'),
    ('osrfloatsself', '''    ldr    r9, [r11, #40]                  @ Move managed thread pointer into r9
''', '''    ldr    r9, [r11, #(40+16*4)]           @ Move managed thread pointer into r9 (MEGLER: osrfloatsself)
''', 'replace'),
    ('osrfloatsshorty', '''    ldr    r4, [sp, #36]                   @ load shorty
''', '''    ldr    r4, [sp, #(36+16*4)]            @ load shorty (MEGLER: osrfloatsshorty)
''', 'replace'),
    ('osrfloatsback', '''.Losr_exit:
    pop    {r4, r5, r6, r7, r8, r9, r10, r11, pc}
''', '''.Losr_exit:
    vpop   {s16-s31}                       @ MEGLER: osrfloatsback
    .cfi_adjust_cfa_offset -64
    pop    {r4, r5, r6, r7, r8, r9, r10, r11, pc}
''', 'replace'),
])

# The first call of each method of Megler's framework that is its signature alone, said with who called it: what an app asks for that is
# not there. Megler's own runtime says it (dvm/mg_dvm_interp.c); under ART nothing did, and since the phones run it (0.1.0.953) no log of an app showed it.
#
# Megler says which methods those are, by their numbers in the framework's DEX files (tools/framework-stub-bits.py, MeglerStubsSet). As its
# class is linked such a method is given the interpreter's entry in place of its compiled code; the interpreter sees by the place of a method's
# code that it may be one, and as it is entered the first time MeglerStubCalled is told, its bit cleared, and its compiled code is its entry from then on.
# Nothing else is slower for it: a class of the framework's asks a bit a method as it is linked, once.
STUBS_INCLUDE = '''#include "nth_caller_visitor.h"  // MEGLER: stubsaidinclude
'''
STUBS_SAID = r'''// MEGLER: stubsaid (tools/android9-art/patch-art.py)
struct MeglerStubDex {
  std::atomic<const DexFile*> dex;  // null until its first class is linked
  uint32_t checksum;
  uint32_t methods;
  uint8_t* bits;
};
static MeglerStubDex g_megler_stubs[2];
static std::atomic<int> g_megler_stub_dexes(0);
// Where the code of those files' methods lies, for the interpreter (interpreter/interpreter.cc, stubcode): in a compact DEX file's data section, which
// lies apart in the .vdex, or in the file itself.
const uint16_t* g_megler_stub_lo[2] = {nullptr, nullptr};
const uint16_t* g_megler_stub_hi[2] = {nullptr, nullptr};

extern "C" {
// A signature's first call: the method, and whose code called it.
__attribute__((visibility("default"))) void (*MeglerStubCalled)(const char* method, const char* caller) = nullptr;

// Before the runtime is made: what tools/framework-stub-bits.py wrote, the caller's to keep and changed here. How many DEX files it is of.
__attribute__((visibility("default"))) int MeglerStubsSet(uint8_t* data, size_t size) {
  uint32_t word[2];
  if (size < 8 || memcmp(data, "MSTB", 4) != 0) {
    return 0;
  }
  memcpy(word, data + 4, 4);
  const uint32_t files = std::min<uint32_t>(word[0], arraysize(g_megler_stubs));
  size_t at = 8;
  for (uint32_t i = 0; i < files; ++i) {
    if (size - at < 8) {
      return 0;
    }
    memcpy(word, data + at, 8);
    at += 8;
    const size_t bytes = (static_cast<size_t>(word[1]) + 31) / 32 * 4;
    if (size - at < bytes) {
      return 0;
    }
    g_megler_stubs[i].dex.store(nullptr, std::memory_order_relaxed);
    g_megler_stubs[i].checksum = word[0];
    g_megler_stubs[i].methods = word[1];
    g_megler_stubs[i].bits = data + at;
    at += bytes;
  }
  g_megler_stub_dexes.store(static_cast<int>(files), std::memory_order_release);
  return static_cast<int>(files);
}
}

static MeglerStubDex* MeglerStubsOf(const DexFile* dex) {
  const int n = g_megler_stub_dexes.load(std::memory_order_acquire);
  for (int i = 0; i < n; ++i) {
    MeglerStubDex& s = g_megler_stubs[i];
    const DexFile* known = s.dex.load(std::memory_order_acquire);
    if (known == dex) {
      return &s;
    }
    // (By the checksum of the file it was made from: dex2oat writes a compact DEX file one of its own.)
    if (known == nullptr && dex->GetLocationChecksum() == s.checksum && dex->NumMethodIds() == s.methods) {
      g_megler_stub_hi[i] = reinterpret_cast<const uint16_t*>(dex->DataBegin() + dex->DataSize());
      g_megler_stub_lo[i] = reinterpret_cast<const uint16_t*>(dex->DataBegin());
      s.dex.store(dex, std::memory_order_release);
      return &s;
    }
  }
  return nullptr;
}

// Whether the method is a signature nobody has called yet.
static bool MeglerStubUnsaid(ArtMethod* method) REQUIRES_SHARED(Locks::mutator_lock_) {
  if (g_megler_stub_dexes.load(std::memory_order_relaxed) == 0) {
    return false;
  }
  const MeglerStubDex* s = MeglerStubsOf(method->GetDexFile());
  const uint32_t at = method->GetDexMethodIndex();
  return s != nullptr && at < s->methods && ((__atomic_load_n(&s->bits[at >> 3], __ATOMIC_RELAXED) >> (at & 7)) & 1) != 0;
}

// The interpreter enters a method of the framework's: a signature's first call is said, and its compiled code is its entry from now on (of a static
// one whose class is not initialized yet as that ends: ClassLinker::FixupStaticTrampolines asks MeglerStubUnsaid again).
void MeglerStubEntered(Thread* self, ArtMethod* method) REQUIRES_SHARED(Locks::mutator_lock_) {
  MeglerStubDex* s = MeglerStubsOf(method->GetDexFile());
  const uint32_t at = method->GetDexMethodIndex();
  if (s == nullptr || at >= s->methods) {
    return;
  }
  uint8_t* const byte = &s->bits[at >> 3];
  const uint8_t bit = static_cast<uint8_t>(1u << (at & 7));
  if ((__atomic_load_n(byte, __ATOMIC_RELAXED) & bit) == 0 ||
      (__atomic_fetch_and(byte, static_cast<uint8_t>(~bit), __ATOMIC_RELAXED) & bit) == 0) {
    return;
  }
  if (MeglerStubCalled != nullptr) {
    NthCallerVisitor visitor(self, 1);
    visitor.WalkStack();
    const std::string what = method->PrettyMethod();
    const std::string from = visitor.caller != nullptr ? visitor.caller->PrettyMethod(false) : "native code";
    MeglerStubCalled(what.c_str(), from.c_str());
  }
  ClassLinker* const linker = Runtime::Current()->GetClassLinker();
  if (linker->IsQuickToInterpreterBridge(method->GetEntryPointFromQuickCompiledCode()) &&
      (!method->IsStatic() || method->GetDeclaringClass()->IsInitialized())) {
    const void* code = method->GetOatMethodQuickCode(linker->GetImagePointerSize());
    if (code != nullptr) {
      Runtime::Current()->GetInstrumentation()->UpdateMethodsCode(method, code);
    }
  }
}

'''
STUBS_ENTRY = '''  if (UNLIKELY(MeglerStubUnsaid(method))) {  // MEGLER: stubentry
    return true;
  }

'''
RUNNING_ONLY += [STUBS_INCLUDE, STUBS_SAID, STUBS_ENTRY]
patch('runtime/class_linker.cc', [
    ('stubsaidinclude', '#include "nativehelper/scoped_local_ref.h"\n', STUBS_INCLUDE, 'after'),
    ('stubsaid', 'bool ClassLinker::ShouldUseInterpreterEntrypoint(ArtMethod* method, const void* quick_code) {\n', STUBS_SAID, 'before'),
    ('stubentry', '''    // Doing this check avoids doing compiled/interpreter transitions.
    return true;
  }

''', STUBS_ENTRY, 'after'),
])
patch('runtime/interpreter/interpreter.cc', [
    ('stubcode', '''namespace art {
namespace interpreter {
''', '''namespace art {
// MEGLER: stubcode -- whether a method's code lies in Megler's framework, some of whose methods are to be said (class_linker.cc, stubsaid).
extern const uint16_t* g_megler_stub_lo[2];
extern const uint16_t* g_megler_stub_hi[2];
void MeglerStubEntered(Thread* self, ArtMethod* method) REQUIRES_SHARED(Locks::mutator_lock_);
static ALWAYS_INLINE bool MeglerStubCode(const uint16_t* insns) {
  return (insns >= g_megler_stub_lo[0] && insns < g_megler_stub_hi[0]) ||
         (insns >= g_megler_stub_lo[1] && insns < g_megler_stub_hi[1]);
}

namespace interpreter {
''', 'replace'),
    ('stubinterp', '''  if (LIKELY(shadow_frame.GetDexPC() == 0)) {  // Entering the method, but not via deoptimization.
''', '''    if (UNLIKELY(MeglerStubCode(accessor.Insns()))) {  // MEGLER: stubinterp
      MeglerStubEntered(self, shadow_frame.GetMethod());
    }
''', 'after'),
])

# The boot class path's entries that may hold resources: jars. Megler's libcore overlay is a DEX file by itself, and
# java.lang.VMClassLoader, which opens each entry as a jar for getResource, said so with an error and its stack at the top of
# every app's log.
patch('runtime/native/java_lang_VMClassLoader.cc', [
    ('bootjars', '''  const std::vector<const DexFile*>& path =
      Runtime::Current()->GetClassLinker()->GetBootClassPath();
''', '''  // MEGLER: bootjars
  std::vector<const DexFile*> path;
  for (const DexFile* entry : Runtime::Current()->GetClassLinker()->GetBootClassPath()) {
    const std::string whole(DexFileLoader::GetBaseLocation(entry->GetLocation()));
    if (whole.size() < 4 || whole.compare(whole.size() - 4, 4, ".dex") != 0) {
      path.push_back(entry);
    }
  }
''', 'replace'),
])

# The heap's growth limit lowered further than the one the heap was made with, for an app whose allocations find no addresses
# (artvm/mg_artvm.c, "the heap's tail"): MeglerHeapLimit says the limit to VMRuntime.clampGrowthLimit's next call and reads,
# after it, the limit that came to be, whole megabytes, or 0 where nothing was lowered. The allocator is held to it first --
# its own limit was never lowered in Android, only grown -- and so nothing grows past what is then unmapped, whichever thread
# allocates meanwhile; never below what it has grown to, nor below what the collector lets the heap grow to until the next
# collection. In the sources alone: no header changes, and no app is compiled anew for it (compiler_rules).
patch('runtime/gc/allocator/rosalloc.cc', [
    ('heaplowers', 'void RosAlloc::SetFootprintLimit(size_t new_capacity) {\n', '''// MEGLER: heaplowers
extern "C" { __attribute__((visibility("hidden"))) bool MeglerHeapLowers = false; }

''', 'before'),
    ('heaplowered', '''    VLOG(heap) << "new capacity=" << capacity_;
  }
''', '''  // MEGLER: heaplowered
  if (UNLIKELY(MeglerHeapLowers) && new_capacity < capacity_) {
    capacity_ = std::max(new_capacity, footprint_);
  }
''', 'after'),
])
patch('runtime/gc/heap.cc', [
    ('heaplimit', '''void Heap::ClampGrowthLimit() {
  // Use heap bitmap lock to guard against races with BindLiveToMarkBitmap.
  ScopedObjectAccess soa(Thread::Current());
''', '''// MEGLER: heaplimit
extern "C" {
__attribute__((visibility("default"))) size_t MeglerHeapLimit = 0;
extern bool MeglerHeapLowers;
}

void Heap::ClampGrowthLimit() {
  // Use heap bitmap lock to guard against races with BindLiveToMarkBitmap.
  ScopedObjectAccess soa(Thread::Current());
  if (MeglerHeapLimit != 0) {
    size_t limit = RoundUp(std::max(MeglerHeapLimit, max_allowed_footprint_), MB);
    MeglerHeapLimit = 0;
    space::MallocSpace* space = main_space_;
    if (limit < growth_limit_ && space != nullptr && space->IsRosAllocSpace() && space == rosalloc_space_ &&
        main_space_backup_.get() == nullptr && region_space_ == nullptr) {
      MeglerHeapLowers = true;
      space->SetFootprintLimit(limit);
      MeglerHeapLowers = false;
      limit = RoundUp(space->GetFootprintLimit(), MB);
      if (limit < growth_limit_) {
        growth_limit_ = limit;
        space->SetGrowthLimit(limit);
        space->SetFootprintLimit(limit);
        MeglerHeapLimit = limit;
      }
    }
  }
''', 'replace'),
])

# A method that verified without a failure runs without the interpreter's access checks, though its class had soft failures
# elsewhere, as later ARTs mark each method by its own verification: Android 9 left every method of such a class to the
# checking interpreter (the switch interpreter, not mterp), slower and with a native frame of some 900 bytes a call, so an app's
# big classes ran slowly and deep calls overflowed (the data app's thread-stack: 2000 calls on a thread of 1 MB). On Android
# such methods are compiled ahead of time or by the JIT, which this ART does not do yet.
PER_METHOD = r'''      if ((verifier.encountered_failure_types_ & VerifyError::VERIFY_ERROR_LOCKING) != 0) {
        method->SetMustCountLocks();
      }
      // MEGLER: permethod
      // (Not on a native method: there the same flag bit is kAccFastNative, ART's "no state change around the call".)
      if (!method->IsNative() && verifier.failures_.size() == 0 && !Runtime::Current()->IsAotCompiler() &&
          !Runtime::Current()->IsVerificationSoftFail()) {
        method->SetSkipAccessChecks();
      }
'''

patch('runtime/verifier/method_verifier.cc', [
    ('permethod', '''      if ((verifier.encountered_failure_types_ & VerifyError::VERIFY_ERROR_LOCKING) != 0) {
        method->SetMustCountLocks();
      }
''', PER_METHOD, 'replace'),
])

# The hooks Megler sets for ART's opening of a class loader's native library (tools/android9-art/stubs.cc, OpenNativeLibrary:
# the linker's scope of that loader's process around the dlopen). Here, in libart's own code, to be exported: the stubs'
# archive is linked with its symbols kept local.
LIB_SCOPE = r'''// MEGLER: libscope
extern "C" {
__attribute__((visibility("default"))) int (*MeglerLibraryScopeEnter)(JNIEnv*, jobject) = nullptr;
__attribute__((visibility("default"))) void (*MeglerLibraryScopeLeave)(int) = nullptr;
}

'''

patch('runtime/native/dalvik_system_VMDebug.cc', [
    ('libscope', '// MEGLER: gctotals', LIB_SCOPE, 'before'),
])

# The linker's scope around every native method's call, by the process of its class's loader, as Megler's runtime sets it
# (dvm/mg_dvm_interp.c): a native of one of the app's other processes runs in that process's copy of its libraries, and
# getpid, exit and a fault there say that process. ART calls Megler's MeglerNativeScopeEnter with the loader's object (its
# address: the collector here never moves objects) as a native method starts, and MeglerNativeScopeLeave as it ends
# (every end pops the local references: PopLocalReferences). @CriticalNative methods have neither, as they have no JNIEnv.
# MeglerNativeCallBegins is that hook since 2026-12-25, by a name of its own as it answers: not 0 where the process whose
# code it is has ended, its libraries gone or going. The method's native code is forgotten then (UnregisterNative), and as the JNI stub
# reads it only after this, the call asks for it anew: JavaVMExt::FindCodeForNativeMethod asks Megler in turn (MeglerCallRefused) and
# throws what Megler's own runtime throws there (dvm/mg_dvm_interp.c), which megler.Processes knows -- where the call ran in what the library's
# addresses held by then.
JNI_SCOPE_DEFS = r'''// MEGLER: jniscopedefs
extern "C" {
__attribute__((visibility("default"))) int (*MeglerNativeCallBegins)(void* loader) = nullptr;
__attribute__((visibility("default"))) void (*MeglerNativeScopeLeave)() = nullptr;
// A loader's object by its reference, for Megler to know it at MeglerNativeScopeEnter.
__attribute__((visibility("default"))) void* MeglerObjectAddress(JNIEnv* env, jobject o) {
  ScopedObjectAccess soa(env);
  return soa.Decode<mirror::Object>(o).Ptr();
}
}

'''
JNI_SCOPE = r'''// MEGLER: jniscope
extern "C" int (*MeglerNativeCallBegins)(void* loader);
extern "C" void (*MeglerNativeScopeLeave)();
static inline void MeglerScopeEnter(Thread* self) REQUIRES_SHARED(Locks::mutator_lock_) {
  if (MeglerNativeCallBegins == nullptr) return;
  ArtMethod* native_method = *self->GetManagedStack()->GetTopQuickFrame();
  if (MeglerNativeCallBegins(native_method->GetDeclaringClass()->GetClassLoader()) != 0) native_method->UnregisterNative();
}
static inline void MeglerScopeLeave() {
  if (MeglerNativeScopeLeave != nullptr) MeglerNativeScopeLeave();
}

'''

patch('runtime/native/dalvik_system_VMDebug.cc', [
    ('jniscopedefs', '// MEGLER: gctotals', JNI_SCOPE_DEFS, 'before'),
])
patch('runtime/entrypoints/quick/quick_jni_entrypoints.cc', [
    ('jniscope', 'extern uint32_t JniMethodFastStart(Thread* self) {', JNI_SCOPE, 'before'),
    ('jnifaststart', '''  if (kIsDebugBuild) {
    ArtMethod* native_method = *self->GetManagedStack()->GetTopQuickFrame();
    CHECK(native_method->IsFastNative()) << native_method->PrettyMethod();
  }

  return saved_local_ref_cookie;''', '''  if (kIsDebugBuild) {
    ArtMethod* native_method = *self->GetManagedStack()->GetTopQuickFrame();
    CHECK(native_method->IsFastNative()) << native_method->PrettyMethod();
  }
  MeglerScopeEnter(self);  // MEGLER: jnifaststart

  return saved_local_ref_cookie;''', 'replace'),
    ('jnistart', '''  DCHECK(!native_method->IsFastNative() || native_method->IsSynchronized());
  if (!native_method->IsFastNative()) {''', '''  DCHECK(!native_method->IsFastNative() || native_method->IsSynchronized());
  MeglerScopeEnter(self);  // MEGLER: jnistart
  if (!native_method->IsFastNative()) {''', 'replace'),
    ('jnileave', '''  env->SetLocalRefCookie(bit_cast<IRTSegmentState>(saved_local_ref_cookie));
  self->PopHandleScope();''', '''  env->SetLocalRefCookie(bit_cast<IRTSegmentState>(saved_local_ref_cookie));
  self->PopHandleScope();
  MeglerScopeLeave();  // MEGLER: jnileave''', 'replace'),
])

# Every Java thread's stack, now and then (Megler's flag trace-stacks under ART, artvm/mg_artvm.c): a thread of ART's own,
# attached to the runtime, writes ART's dump of its threads (as SIGQUIT's, ThreadList::Dump) to the log every `seconds`,
# `times` times. For a stand-still: which thread waits for what, in which method.
DUMPER = r'''// MEGLER: threaddump
extern "C" __attribute__((visibility("default"))) void MeglerStartThreadDumper(int seconds, int times) {
  std::thread([seconds, times]() {
    Runtime* runtime = Runtime::Current();
    if (runtime == nullptr || !runtime->AttachCurrentThread("Megler stacks", true, nullptr, false)) return;
    // (Attached, the thread is in native code, as Dump wants it: it takes the mutator lock itself.)
    for (int k = 0; k < times; k++) {
      sleep(seconds);
      // Each thread's state and the method at its top, read without stopping it (ThreadList::Dump runs a checkpoint on
      // every thread, which one that never checks for it holds up for good -- the stand-still itself, often).
      std::ostringstream os;
      {
        MutexLock mu(Thread::Current(), *Locks::thread_list_lock_);
        for (Thread* t : runtime->GetThreadList()->GetList()) {
          t->ShortDump(os);
          os << " state " << t->GetState();
          const ManagedStack* stack = t->GetManagedStack();
          ShadowFrame* shadow = stack != nullptr ? stack->GetTopShadowFrame() : nullptr;
          ArtMethod** quick = stack != nullptr ? stack->GetTopQuickFrame() : nullptr;
          if (shadow != nullptr && shadow->GetMethod() != nullptr) os << ", interpreting " << shadow->GetMethod()->PrettyMethod() << " at dex pc " << shadow->GetDexPC();
          if (quick != nullptr && *quick != nullptr) os << ", in " << (*quick)->PrettyMethod();
          os << "\n";
        }
      }
      std::istringstream in(os.str());
      std::string line;
      LOG(WARNING) << "stacks: ART's threads, round " << (k + 1);
      while (std::getline(in, line)) LOG(WARNING) << "stacks: " << line;
    }
    runtime->DetachCurrentThread();
  }).detach();
}

'''

patch('runtime/native/dalvik_system_VMDebug.cc', [
    ('threadinclude', '#include <sstream>\n', '#include <sstream>\n#include <thread>  // MEGLER: threadinclude\n#include "thread_list.h"\n', 'replace'),
    ('threaddump', '// MEGLER: gctotals', DUMPER, 'before'),
])

# Where the app's main thread is, sampled always under ART (core/src/drivers/mg_java.c, hot_main; artvm/mg_artvm.c,
# mg_artvm_hot_start): Megler's own runtime's sampler reads the method its interpreter writes as it runs, which ART never
# writes, and said "outside Java 100%" every ten seconds while the Play Store's main thread left frames undrawn for 12 s.
# A thread of ART's own ("Megler hot", attached as the dumper's is) takes, every `interval` ms (MeglerHotStart, from the main
# thread itself; MeglerHotInterval: 0 rests it), the main thread's state and the top 8 frames of its Java stack, with the
# object a wait or a monitor's entry is on and, for an entry, the monitor's holder:
#   - the thread running Java (Runnable): a checkpoint (Thread::RequestCheckpoint) whose closure walks the thread's own stack
#     at its next suspend point, as Thread::RequestSynchronousCheckpoint does -- but waited for 100 ms at most: a thread that
#     does not come to one is counted "not answering" (it runs in the runtime itself: classes loaded, linked or verified, a
#     JNI call of native code; the 0.1.0.957 Play Store's verifier spent seconds so), and no other request is made until that
#     one has run, each sample meanwhile counted so too;
#   - the thread not running Java (in native code, waiting, blocked, suspended): kept from running Java again by its suspend
#     count raised, its stack walked here, then let go of (ThreadList::Resume), as RequestSynchronousCheckpoint does; one that
#     came back to Java just before is waited for 100 ms at most as above.
# Each sample's method names are copied as it is taken (no method is read later, when its class may be gone), into fixed
# tables of the ten seconds: no allocation a sample. While the thread waits for its looper's next message (nativePollOnce, or
# Object.wait from MessageQueue.next) it is sampled 4 to 25 times less often, each sample counting as many. MeglerHotReport makes the ten seconds'
# lines and begins the next ten: called by Megler's own sampler thread, not ART's, it reads the tables alone.
HOT = r'''// MEGLER: hotsampler (tools/android9-art/patch-art.py)
namespace {

constexpr int kHotFrames = 8;            // frames read from the top of the main thread's Java stack
constexpr size_t kHotName = 112;         // a method's name, "pkg.Class.method", cut to this
constexpr size_t kHotObject = 96;        // what a wait or an entry is on: "a pkg.Class" or "the class pkg.Class"
constexpr int kHotMethods = 1024;        // methods seen in ten seconds (a power of two)
constexpr int kHotPlaces = 512;          // places: a state with its top frame, its caller and its object
constexpr int kHotObjects = 64;
constexpr int kHotOwners = 16;           // monitors' holders by ART's thread id, with their names
constexpr uint32_t kHotAnswerMs = 100;   // the longest a sample waits for the thread

// (kHotUnanswered: running with Java's state and no suspend point for 100 ms -- in the runtime itself, loading, linking or
// verifying classes, or a JNI call of native code into it -- whose frames are not read.)
enum HotState { kHotRunnable, kHotNative, kHotWaiting, kHotSleeping, kHotBlocked, kHotSuspended, kHotCollector, kHotOther,
                kHotUnanswered, kHotStates };
const char* const kHotStateNames[kHotStates] = { "runnable", "native", "waiting", "sleeping", "blocked", "suspended",
                                                 "the collector", "other", "not answering" };

HotState HotStateOf(ThreadState s) {
  switch (s) {
    case kRunnable: return kHotRunnable;
    case kNative: return kHotNative;
    case kWaiting: case kTimedWaiting: return kHotWaiting;
    case kSleeping: return kHotSleeping;
    case kBlocked: return kHotBlocked;
    case kSuspended: return kHotSuspended;
    case kWaitingForGcToComplete: case kWaitingPerformingGc: case kWaitingForCheckPointsToRun: case kWaitingForGcThreadFlip:
    case kWaitingWeakGcRootRead: case kWaitingForVisitObjects: case kWaitingForGetObjectsAllocated:
      return kHotCollector;
    default: return kHotOther;
  }
}

// One sample: filled where the thread stands, its names copied then.
struct HotSample {
  uint8_t state;
  uint8_t n;
  ArtMethod* frames[kHotFrames];
  char names[kHotFrames][kHotName];
  char object[kHotObject];
  uint32_t owner;                        // a blocked entry's monitor's holder (ART's thread id), 0 for none
};

// "Lpkg/Class;" as "pkg.Class", after `prefix`.
void HotDescriptor(const char* prefix, const char* d, char* out, size_t cap) {
  size_t at = 0;
  for (; prefix != nullptr && *prefix != 0 && at + 1 < cap; prefix++) out[at++] = *prefix;
  if (d != nullptr && d[0] == 'L') d++;
  for (; d != nullptr && *d != 0 && *d != ';' && at + 1 < cap; d++) out[at++] = *d == '/' ? '.' : *d;
  out[at] = 0;
}

void HotMethodName(ArtMethod* m, char* out, size_t cap) REQUIRES_SHARED(Locks::mutator_lock_) {
  m = m->GetInterfaceMethodIfProxy(kRuntimePointerSize);
  HotDescriptor(nullptr, m->GetDeclaringClassDescriptor(), out, cap);
  size_t at = strlen(out);
  const char* name = m->GetName();
  if (at + 1 < cap) out[at++] = '.';
  for (; name != nullptr && *name != 0 && at + 1 < cap; name++) out[at++] = *name;
  out[at] = 0;
}

class HotVisitor : public StackVisitor {
 public:
  HotVisitor(Thread* t, HotSample* s) REQUIRES_SHARED(Locks::mutator_lock_)
      : StackVisitor(t, nullptr, StackVisitor::StackWalkKind::kIncludeInlinedFrames), s_(s) {}
  bool VisitFrame() OVERRIDE REQUIRES_SHARED(Locks::mutator_lock_) {
    ArtMethod* m = GetMethod();
    if (m == nullptr || m->IsRuntimeMethod()) {
      return true;
    }
    s_->frames[s_->n] = m;
    HotMethodName(m, s_->names[s_->n], kHotName);
    return ++s_->n < kHotFrames;
  }
 private:
  HotSample* const s_;
};

// The state and frames of `t`, which is this thread or one kept from running Java.
void HotTake(Thread* t, HotSample* s) REQUIRES_SHARED(Locks::mutator_lock_) {
  const ThreadState st = t->GetState();
  s->state = HotStateOf(st);
  s->n = 0;
  s->object[0] = 0;
  s->owner = 0;
  HotVisitor visitor(t, s);
  visitor.WalkStack(false);
  if (st == kBlocked || st == kWaiting || st == kTimedWaiting) {
    mirror::Object* o = Monitor::GetContendedMonitor(t);
    if (o != nullptr) {
      std::string storage;
      if (o->IsClass()) {
        HotDescriptor("the class ", o->AsClass()->GetDescriptor(&storage), s->object, kHotObject);
      } else {
        HotDescriptor("a ", o->GetClass()->GetDescriptor(&storage), s->object, kHotObject);
      }
      if (st == kBlocked) {
        s->owner = Monitor::GetLockOwnerThreadId(o);
      }
    }
  }
}

// The checkpoint the main thread runs at its next suspend point while it runs Java.
class HotClosure : public Closure {
 public:
  void Run(Thread* self) OVERRIDE NO_THREAD_SAFETY_ANALYSIS {
    HotTake(self, &sample);
    std::lock_guard<std::mutex> g(mu);
    done = true;
    cv.notify_all();
  }
  HotSample sample;
  std::mutex mu;
  std::condition_variable cv;
  bool asked = false;                    // asked of the thread, and not yet seen run
  bool done = false;
};

struct HotMethod {
  ArtMethod* m;
  uint32_t any;                          // samples with it among their top frames
  char name[kHotName];
};

struct HotPlace {
  uint8_t state;
  int16_t top, from, object;             // methods' and objects' indexes, -1 for none
  uint32_t owner;                        // the last holder seen, for an entry
  uint32_t n;
};

struct Hot {
  std::atomic<uint32_t> interval_ms;     // 0 while it rests
  uint32_t main_id;                      // the main thread's id in ART, and its tid
  pid_t main_tid;
  std::mutex mu;                         // the tables, between the sampler and a report
  HotMethod methods[kHotMethods];
  HotPlace places[kHotPlaces];
  int nplaces;
  char objects[kHotObjects][kHotObject];
  int nobjects;
  uint32_t owner_ids[kHotOwners];
  char owner_names[kHotOwners][48];
  int next_owner;
  uint32_t samples, states[kHotStates], lost;
  uint64_t since_ns;
};

Hot* g_hot = nullptr;
HotClosure* g_hot_closure = nullptr;

int HotMethodIndex(Hot* h, ArtMethod* m, const char* name) {
  uint32_t i = static_cast<uint32_t>((reinterpret_cast<uintptr_t>(m) >> 3) * 2654435761u) & (kHotMethods - 1);
  for (int k = 0; k < kHotMethods; k++, i = (i + 1) & (kHotMethods - 1)) {
    if (h->methods[i].m == m) {
      return static_cast<int>(i);
    }
    if (h->methods[i].m == nullptr) {
      h->methods[i].m = m;
      h->methods[i].any = 0;
      strlcpy(h->methods[i].name, name, kHotName);
      return static_cast<int>(i);
    }
  }
  return -1;
}

int HotObjectIndex(Hot* h, const char* object) {
  if (object[0] == 0) {
    return -1;
  }
  for (int i = 0; i < h->nobjects; i++) {
    if (strcmp(h->objects[i], object) == 0) {
      return i;
    }
  }
  if (h->nobjects == kHotObjects) {
    return -1;
  }
  strlcpy(h->objects[h->nobjects], object, kHotObject);
  return h->nobjects++;
}

// Whether two of the methods' indexes (-1 for none) name one method (overloads are one place).
bool HotSameName(Hot* h, int a, int b) {
  return a == b || (a >= 0 && b >= 0 && strcmp(h->methods[a].name, h->methods[b].name) == 0);
}

// A sample counted `weight` times (under h->mu).
void HotCount(Hot* h, const HotSample& s, uint32_t weight) {
  int index[kHotFrames];
  h->samples += weight;
  h->states[s.state] += weight;
  for (int k = 0; k < s.n; k++) {
    index[k] = HotMethodIndex(h, s.frames[k], s.names[k]);
    // (Each name once a sample: Object.wait(long) calls Object.wait(long, int), two methods of one name.)
    bool before = index[k] < 0;
    for (int j = 0; j < k && !before; j++) {
      before = index[j] == index[k] || strcmp(s.names[j], s.names[k]) == 0;
    }
    if (!before) {
      h->methods[index[k]].any += weight;
    }
  }
  // Its caller: the first frame below the top of another name (Object.wait(long) calls Object.wait(long, int)).
  int top = s.n > 0 ? index[0] : -1, from = -1;
  for (int k = 1; k < s.n; k++) {
    if (strcmp(s.names[k], s.names[0]) != 0) {
      from = index[k];
      break;
    }
  }
  if (s.n > 0 && top < 0) {
    h->lost += weight;
    return;
  }
  const int object = HotObjectIndex(h, s.object);
  for (int i = 0; i < h->nplaces; i++) {
    HotPlace& p = h->places[i];
    if (p.state == s.state && p.object == object && HotSameName(h, p.top, top) && HotSameName(h, p.from, from)) {
      p.n += weight;
      if (s.owner != 0) p.owner = s.owner;
      return;
    }
  }
  if (h->nplaces == kHotPlaces) {
    h->lost += weight;
    return;
  }
  HotPlace& p = h->places[h->nplaces++];
  p.state = s.state;
  p.top = static_cast<int16_t>(top);
  p.from = static_cast<int16_t>(from);
  p.object = static_cast<int16_t>(object);
  p.owner = s.owner;
  p.n = weight;
}

// A monitor holder's name kept by its id, read from ART's list of threads (on the sampler's thread, attached, holding no lock).
void HotOwnerName(Thread* self, Hot* h, uint32_t id) {
  {
    std::lock_guard<std::mutex> g(h->mu);
    for (int i = 0; i < kHotOwners; i++) {
      if (h->owner_ids[i] == id) {
        return;
      }
    }
  }
  std::string name;
  {
    MutexLock mu(self, *Locks::thread_list_lock_);
    Thread* o = Runtime::Current()->GetThreadList()->FindThreadByThreadId(id);
    if (o != nullptr) {
      o->GetThreadName(name);
    }
  }
  std::lock_guard<std::mutex> g(h->mu);
  const int i = h->next_owner;
  h->next_owner = (i + 1) % kHotOwners;
  h->owner_ids[i] = id;
  strlcpy(h->owner_names[i], name.empty() ? "?" : name.c_str(), sizeof(h->owner_names[i]));
}

// One sample of the main thread: 0 taken (*got); 1 none, an earlier checkpoint of ours not run yet (the thread has not come
// to a suspend point since); 3 none, it did not answer in kHotAnswerMs; 4 none this time; 2 the thread is gone.
int HotOne(Thread* self, Hot* h, HotSample* here, HotSample** got) NO_THREAD_SAFETY_ANALYSIS {
  HotClosure* c = g_hot_closure;
  ThreadList* list = Runtime::Current()->GetThreadList();
  ScopedObjectAccess soa(self);
  Locks::thread_list_lock_->ExclusiveLock(self);
  Thread* t = list->FindThreadByThreadId(h->main_id);
  if (t == nullptr || t == self || t->GetTid() != h->main_tid) {
    Locks::thread_list_lock_->ExclusiveUnlock(self);
    return 2;
  }
  {
    std::lock_guard<std::mutex> g(c->mu);
    if (c->asked && !c->done) {
      Locks::thread_list_lock_->ExclusiveUnlock(self);
      return 1;
    }
    c->asked = false;
    c->done = false;
  }
  if (t->GetState() == kRunnable) {
    bool installed;
    {
      std::lock_guard<std::mutex> g(c->mu);
      c->asked = true;
    }
    {
      MutexLock mu(self, *Locks::thread_suspend_count_lock_);
      installed = t->RequestCheckpoint(c);
    }
    if (installed) {
      // (Not runnable while it waits, so that a collection need not wait for it; the closure is ours for good.)
      Locks::thread_list_lock_->ExclusiveUnlock(self);
      bool answered;
      {
        ScopedThreadSuspension sts(self, kWaiting);
        std::unique_lock<std::mutex> g(c->mu);
        answered = c->cv.wait_for(g, std::chrono::milliseconds(kHotAnswerMs), [c] { return c->done; });
        if (answered) {
          c->asked = false;
        }
      }
      if (!answered) {
        return 3;
      }
      *got = &c->sample;
      return 0;
    }
    std::lock_guard<std::mutex> g(c->mu);
    c->asked = false;
  }
  // Not running Java: kept from it while its stack is read here. The suspension keeps the thread from being deleted.
  bool raised;
  {
    MutexLock mu(self, *Locks::thread_suspend_count_lock_);
    raised = t->ModifySuspendCount(self, +1, nullptr, SuspendReason::kInternal);
  }
  Locks::thread_list_lock_->ExclusiveUnlock(self);
  if (!raised) {
    return 4;
  }
  bool stopped;
  {
    // (It may have come back to Java before its count went up: then it stops at its next suspend point.)
    ScopedThreadSuspension sts(self, kWaiting);
    const uint64_t until = NanoTime() + MsToNs(kHotAnswerMs);
    while (!(stopped = t->GetState() != kRunnable) && NanoTime() < until) {
      sched_yield();
    }
  }
  if (stopped) {
    HotTake(t, here);
  }
  // Let go of: still running Java (it never stopped), it cannot be waiting for the count to fall, which it does only once
  // it is not runnable, and the count is lowered here; else as ThreadList::Resume does, which wakes it.
  bool lowered = false;
  {
    MutexLock mu(self, *Locks::thread_suspend_count_lock_);
    if (t->GetState() == kRunnable) {
      lowered = t->ModifySuspendCount(self, -1, nullptr, SuspendReason::kInternal);
    }
  }
  if (!lowered) {
    bool resumed = list->Resume(t, SuspendReason::kInternal);
    (void)resumed;
  }
  if (!stopped) {
    return 3;
  }
  *got = here;
  return 0;
}

// Its looper's wait for the next message: the queue's nativePollOnce, or Object.wait from MessageQueue.next.
bool HotIdle(const HotSample& s) {
  if (s.state == kHotNative && s.n > 0 && strcmp(s.names[0], "android.os.MessageQueue.nativePollOnce") == 0) {
    return true;
  }
  if (s.state != kHotWaiting || s.n < 2) {
    return false;
  }
  for (int k = 1; k < s.n; k++) {
    if (strcmp(s.names[k], s.names[0]) != 0) {
      return strcmp(s.names[k], "android.os.MessageQueue.next") == 0;
    }
  }
  return false;
}

void HotLoop() {
  Runtime* runtime = Runtime::Current();
  if (runtime == nullptr || !runtime->AttachCurrentThread("Megler hot", true, nullptr, false)) {
    return;
  }
  Thread* self = Thread::Current();
  Hot* h = g_hot;
  HotSample* here = new HotSample();
  HotSample* rest = new HotSample();  // the last sample that found the thread waiting for a message
  uint32_t weight = 1;
  uint32_t idle_ms = 0;  // how long it has been found so, sample after sample
  for (;;) {
    const uint32_t ms = h->interval_ms.load(std::memory_order_relaxed);
    if (ms == 0) {
      // (Resting while the app rests: a look a second, as Megler's own sampler's.)
      usleep(1000 * 1000);
      weight = 1;
      continue;
    }
    usleep(ms * weight * 1000);
    if (runtime->IsShuttingDown(self)) {
      // (Never ended attached: the runtime's end keeps its daemon threads.)
      for (;;) {
        sleep(3600);
      }
    }
    HotSample* got = nullptr;
    const int r = HotOne(self, h, here, &got);
    if (r == 2) {
      break;
    }
    if (r == 1 || r == 3) {
      // Not answering: each sample skipped for it counts one, a wait of kHotAnswerMs for an answer as many as it lasted.
      const uint32_t w = r == 3 ? std::max(1u, kHotAnswerMs / ms) : 1u;
      std::lock_guard<std::mutex> g(h->mu);
      h->samples += w;
      h->states[kHotUnanswered] += w;
      weight = 1;
      continue;
    }
    if (r == 4) {
      weight = 1;
      continue;
    }
    if (got->owner != 0) {
      HotOwnerName(self, h, got->owner);
    }
    const bool idle = HotIdle(*got);
    if (idle) {
      got->state = kHotWaiting;  // (In native code or not: it waits for a message.)
    }
    {
      std::lock_guard<std::mutex> g(h->mu);
      if (!idle && weight > 1) {
        // (It left its wait some time since the sample before: the time between them is the wait's, this moment's its own.)
        HotCount(h, *rest, weight - 1);
        weight = 1;
      }
      HotCount(h, *got, weight);
    }
    if (idle) {
      *rest = *got;
    }
    // (Four times less often while it waits; ten times once it has for a second and 25 times once for five: this thread's own
    // wakes, 28 a second, were the most of a still app's once the main thread slept.)
    idle_ms = idle ? idle_ms + weight * ms : 0;
    weight = !idle ? 1 : idle_ms < 1000 ? 4 : idle_ms < 5000 ? 10 : 25;
  }
  runtime->DetachCurrentThread();
}

// Text added at `*at` of `out`, cut where `end` is.
void HotPut(char* out, size_t end, size_t* at, const char* fmt, ...) {
  if (*at + 1 >= end) {
    return;
  }
  va_list ap;
  va_start(ap, fmt);
  int n = vsnprintf(out + *at, end - *at, fmt, ap);
  va_end(ap);
  if (n > 0) {
    *at = *at + static_cast<size_t>(n) < end ? *at + static_cast<size_t>(n) : end - 1;
  }
}

unsigned HotShare(uint32_t n, uint32_t of) {
  return of != 0 ? static_cast<unsigned>((static_cast<uint64_t>(n) * 100 + of / 2) / of) : 0;
}

}  // namespace

extern "C" {

// The main thread's sampler, every `interval_ms` ms, made once: called on the main thread itself (it is the thread sampled).
__attribute__((visibility("default"))) int MeglerHotStart(int interval_ms) {
  static std::atomic<int> started(0);
  Thread* self = Thread::Current();
  if (interval_ms <= 0 || self == nullptr || started.exchange(1) != 0) {
    return 0;
  }
  g_hot_closure = new HotClosure();
  g_hot = new Hot();
  g_hot->main_id = self->GetThreadId();
  g_hot->main_tid = self->GetTid();
  g_hot->since_ns = NanoTime();
  g_hot->interval_ms.store(static_cast<uint32_t>(interval_ms));
  std::thread(HotLoop).detach();
  return 1;
}

// Every `interval_ms` ms again, or none while it rests (0).
__attribute__((visibility("default"))) void MeglerHotInterval(int interval_ms) {
  if (g_hot != nullptr) {
    g_hot->interval_ms.store(interval_ms > 0 ? static_cast<uint32_t>(interval_ms) : 0u);
  }
}

// The lines of the samples since the last report, one a line ("\n" between them, each under 1000 characters), into `out`;
// its length. The tables begin again. From any thread: no Java and none of ART's locks.
__attribute__((visibility("default"))) int MeglerHotReport(char* out, int cap) {
  Hot* h = g_hot;
  if (h == nullptr || out == nullptr || cap < 64) {
    return 0;
  }
  std::lock_guard<std::mutex> g(h->mu);
  const uint64_t now = NanoTime();
  const uint32_t all = h->samples;
  size_t at = 0, end;
  out[0] = 0;
  // The states.
  end = std::min(static_cast<size_t>(cap), at + 1000);
  HotPut(out, end, &at, "hot: the main thread (ART), %u samples in %.0f s:", all, (now - h->since_ns) / 1e9);
  bool said = false;
  for (int i = 0; i < kHotStates; i++) {
    if (h->states[i] * 100 >= all && all != 0) {
      HotPut(out, end, &at, "%s %s %u%%", said ? "," : "", kHotStateNames[i], HotShare(h->states[i], all));
      said = true;
    }
  }
  if (h->lost != 0) {
    HotPut(out, end, &at, "; %u samples not counted (the tables full)", h->lost);
  }
  if (all != 0) {
    // Where it was: its places, the most first, each of 1% or more.
    HotPut(out, static_cast<size_t>(cap), &at, "\n");
    end = std::min(static_cast<size_t>(cap), at + 1000);
    HotPut(out, end, &at, "hot: the main thread (ART), %u samples, where it was:", all);
    said = false;
    for (int k = 0; k < 12; k++) {
      int best = -1;
      for (int i = 0; i < h->nplaces; i++) {
        if (h->places[i].n != 0 && (best < 0 || h->places[i].n > h->places[best].n)) best = i;
      }
      if (best < 0 || h->places[best].n * 100 < all) break;
      HotPlace& p = h->places[best];
      const size_t before = at;
      HotPut(out, end, &at, "%s %u%% %s", said ? ";" : "", HotShare(p.n, all), kHotStateNames[p.state]);
      if (p.top >= 0) HotPut(out, end, &at, " in %s", h->methods[p.top].name);
      if (p.object >= 0) HotPut(out, end, &at, p.state == kHotBlocked ? " to enter the monitor of %s" : " on %s", h->objects[p.object]);
      if (p.from >= 0) HotPut(out, end, &at, " from %s", h->methods[p.from].name);
      if (p.owner != 0) {
        const char* name = "?";
        for (int i = 0; i < kHotOwners; i++) {
          if (h->owner_ids[i] == p.owner) name = h->owner_names[i];
        }
        HotPut(out, end, &at, ", held by thread %u \"%s\"", p.owner, name);
      }
      if (p.state == kHotWaiting && p.from >= 0 && strcmp(h->methods[p.from].name, "android.os.MessageQueue.next") == 0) {
        HotPut(out, end, &at, " (its looper's wait for a message)");
      }
      if (at + 1 >= end) {
        // (No room for the whole of it: left out.)
        at = before;
        out[at] = 0;
        break;
      }
      p.n = 0;
      said = true;
    }
    // The methods most seen anywhere in its top frames.
    HotPut(out, static_cast<size_t>(cap), &at, "\n");
    end = std::min(static_cast<size_t>(cap), at + 1000);
    HotPut(out, end, &at, "hot: the main thread (ART), %u samples, the methods most in its top %d frames:", all, kHotFrames);
    said = false;
    for (int k = 0; k < 16; k++) {
      int best = -1;
      for (int i = 0; i < kHotMethods; i++) {
        if (h->methods[i].m != nullptr && h->methods[i].any != 0 && (best < 0 || h->methods[i].any > h->methods[best].any)) best = i;
      }
      if (best < 0) break;
      // (Its name's other methods with it: each sample counted one of them.)
      uint32_t any = h->methods[best].any;
      for (int i = 0; i < kHotMethods; i++) {
        if (i != best && h->methods[i].m != nullptr && h->methods[i].any != 0 && strcmp(h->methods[i].name, h->methods[best].name) == 0) {
          any += h->methods[i].any;
          h->methods[i].any = 0;
        }
      }
      if (any * 100 < all) break;
      const size_t before = at;
      HotPut(out, end, &at, "%s %u%% %s", said ? "," : "", HotShare(any, all), h->methods[best].name);
      if (at + 1 >= end) {
        at = before;
        out[at] = 0;
        break;
      }
      h->methods[best].any = 0;
      said = true;
    }
  }
  // The next ten seconds.
  memset(h->methods, 0, sizeof(h->methods));
  h->nplaces = 0;
  h->nobjects = 0;
  h->samples = 0;
  memset(h->states, 0, sizeof(h->states));
  h->lost = 0;
  h->since_ns = now;
  return static_cast<int>(at);
}

}  // extern "C"

'''

patch('runtime/native/dalvik_system_VMDebug.cc', [
    ('hotincludes', '#include <thread>  // MEGLER: threadinclude\n', '''#include <thread>  // MEGLER: threadinclude
#include <atomic>  // MEGLER: hotincludes
#include <condition_variable>
#include <mutex>
#include <stdarg.h>
#include "monitor.h"
#include "stack.h"
#include "thread-inl.h"
#include "thread_pool.h"
''', 'replace'),
    ('hotsampler', '// MEGLER: gctotals', HOT, 'before'),
])

# One library per app process (class scope): Android loads a library into one class loader, each process its own copy; under
# Megler an app's processes are scopes of one runtime, whose loaders each load the same path into their own copy (the
# linker's scope). So a path that another loader already has is kept under a name of its own for this loader.
LIBKEY = r'''// MEGLER: libkey
static std::string MeglerLibraryKey(const std::string& path, void* allocator) {
  return path + "#" + std::to_string(reinterpret_cast<uintptr_t>(allocator));
}

'''

patch('runtime/java_vm_ext.cc', [
    ('libkey', 'class Libraries {', LIBKEY, 'before'),
    ('libperloader', '''  if (library != nullptr) {
    // Use the allocator pointers for class loader equality''', '''  // MEGLER: libperloader
  if (library != nullptr && library->GetClassLoaderAllocator() != class_loader_allocator) {
    MutexLock mu(self, *Locks::jni_libraries_lock_);
    library = libraries_->Get(MeglerLibraryKey(path, class_loader_allocator));
  }
''', 'before'),
    ('libput', '''    library = libraries_->Get(path);
    if (library == nullptr) {  // We won race to get libraries_lock.
      library = new_library.release();
      libraries_->Put(path, library);''', '''    library = libraries_->Get(path);
    std::string megler_key = path;  // MEGLER: libput
    if (library != nullptr && library->GetClassLoaderAllocator() != class_loader_allocator) {
      megler_key = MeglerLibraryKey(path, class_loader_allocator);
      library = libraries_->Get(megler_key);
    }
    if (library == nullptr) {  // We won race to get libraries_lock.
      library = new_library.release();
      libraries_->Put(megler_key, library);''', 'replace'),
])

# An instance method of a boot class that Megler's framework gives apps as a static one of its megler.members class, the
# object first (MeglerFallbackMethod): invoke-virtual calls it with the same registers, the receiver its first argument.
MEMBERS_STATIC = r'''// MEGLER: membersstatic
inline bool MeglerMembersStatic(ArtMethod* m) REQUIRES_SHARED(Locks::mutator_lock_) {
  if (m == nullptr || !m->IsStatic()) {
    return false;
  }
  std::string storage;
  return strncmp(m->GetDeclaringClass()->GetDescriptor(&storage), "Lmegler/members/", 16) == 0;
}

'''

patch('runtime/art_method-inl.h', [
    ('membersstatic', 'inline bool ArtMethod::CheckIncompatibleClassChange(InvokeType type) {', MEMBERS_STATIC, 'before'),
    ('membersicce', '      return IsDirect() || (methods_class->IsInterface() && !IsCopied());',
     '      return (IsDirect() && !MeglerMembersStatic(this)) || (methods_class->IsInterface() && !IsCopied());  // MEGLER: membersicce', 'replace'),
])

patch('runtime/entrypoints/entrypoint_utils-inl.h', [
    ('membersinvoke', '''    case kVirtual: {
      ObjPtr<mirror::Class> klass = (*this_object)->GetClass();
      uint16_t vtable_index = resolved_method->GetMethodIndex();''', '''    case kVirtual: {
      if (MeglerMembersStatic(resolved_method)) {  // MEGLER: membersinvoke
        return resolved_method;
      }
      ObjPtr<mirror::Class> klass = (*this_object)->GetClass();
      uint16_t vtable_index = resolved_method->GetMethodIndex();''', 'replace'),
])

patch('runtime/verifier/method_verifier.cc', [
    ('membersverify', '''  if ((method_type == METHOD_DIRECT && (!res_method->IsDirect() || res_method->IsStatic())) ||''', '''  // MEGLER: membersverify (checked as the call site has it, as an unresolved method is)
  if (method_type == METHOD_VIRTUAL && MeglerMembersStatic(res_method)) {
    return nullptr;
  }
''', 'before'),
    # (Taken by the method found, what ByteBuffer.position(int) gave back was a Buffer, and the ByteBuffer's call made on it
    # refused the whole class as the app ran: Chrome's and Edge's message readers, on their first message.)
    ('covariantreturn', '''      ArtMethod* called_method = VerifyInvocationArgs(inst, type, is_range);
      const RegType* return_type = nullptr;
''', '''      // MEGLER: covariantreturn -- Buffer's method that answers for one of java.nio's covariant returns
      // (MeglerFallbackMethod, class_linker.cc) gives back the buffer it was called on: its type is what the call names. Every
      // other method that is found has the call's own signature.
      if (called_method != nullptr && called_method->GetDeclaringClass()->IsBootStrapClassLoaded() &&
          strcmp(called_method->GetReturnTypeDescriptor(),
                 dex_file_->GetReturnTypeDescriptor(dex_file_->GetMethodPrototype(
                     dex_file_->GetMethodId(GetMethodIdxOfInvoke(inst))))) != 0) {
        called_method = nullptr;
      }
''', 'after'),
])

# The closest user class loader on the stack is the app's or one of its processes' (megler.Processes.current, code_scope):
# Megler's framework is on ART's class path, so its classes' loader, the system class loader, is no user's here (on Megler's
# runtime the framework is the boot class path's).
patch('runtime/native/dalvik_system_VMStack.cc', [
    ('closestuser', '''        ObjPtr<mirror::Object> cl = c->GetClassLoader();
        if (cl != nullptr) {
          class_loader = cl;''', '''        ObjPtr<mirror::Object> cl = c->GetClassLoader();
        // MEGLER: closestuser
        if (cl != nullptr && system_loader != nullptr && cl == system_loader) {
          return true;
        }
        if (cl != nullptr) {
          class_loader = cl;''', 'replace'),
    ('closestfield', '''    ObjPtr<mirror::Object> class_loader;
  };
  ScopedFastNativeObjectAccess soa(env);
  ClosestUserClassLoaderVisitor visitor(soa.Self());''', '''    ObjPtr<mirror::Object> class_loader;
    ObjPtr<mirror::Object> system_loader;  // MEGLER: closestfield
  };
  ScopedFastNativeObjectAccess soa(env);
  ClosestUserClassLoaderVisitor visitor(soa.Self());
  jobject system = Runtime::Current()->GetSystemClassLoader();
  visitor.system_loader = system != nullptr ? soa.Decode<mirror::Object>(system) : nullptr;''', 'replace'),
])
patch('runtime/native/dalvik_system_VMStack.cc', [
    ('vmstackruntime', '#include "native_util.h"\n', '#include "native_util.h"\n#include "runtime.h"  // MEGLER: vmstackruntime\n', 'replace'),
])

# Whose code an uncaught exception came from (megler.Native.thrownInService under ART, dvm/mg_dvm_art.c): the loader of the
# outermost frame of its backtrace whose class is an app's or a service's (not the boot class path's, not the framework's
# system class loader), as Megler's runtime reads its own backtraces. Null once libcore has made the frames
# StackTraceElements and dropped the backtrace.
THROWN = r'''// MEGLER: thrownloader
extern "C" __attribute__((visibility("default"))) jobject MeglerThrowableLoader(JNIEnv* env, jobject throwable) {
  if (throwable == nullptr) {
    return nullptr;
  }
  // (Throwable's backtrace field by JNI: mirror::Throwable keeps it to itself.)
  ScopedLocalRef<jclass> c(env, env->FindClass("java/lang/Throwable"));
  jfieldID f = c.get() != nullptr ? env->GetFieldID(c.get(), "backtrace", "Ljava/lang/Object;") : nullptr;
  if (f == nullptr) {
    env->ExceptionClear();
    return nullptr;
  }
  ScopedLocalRef<jobject> backtrace(env, env->GetObjectField(throwable, f));
  ScopedObjectAccess soa(env);
  ObjPtr<mirror::Object> state = soa.Decode<mirror::Object>(backtrace.get());
  if (state == nullptr || !state->IsObjectArray()) {
    return nullptr;
  }
  ObjPtr<mirror::ObjectArray<mirror::Object>> parts = state->AsObjectArray<mirror::Object>();
  if (parts->GetLength() == 0 || parts->Get(0) == nullptr) {
    return nullptr;
  }
  ObjPtr<mirror::PointerArray> trace = ObjPtr<mirror::PointerArray>::DownCast(ObjPtr<mirror::Object>(parts->Get(0)));
  const int32_t depth = trace->GetLength() / 2;
  const PointerSize size = Runtime::Current()->GetClassLinker()->GetImagePointerSize();
  jobject system = Runtime::Current()->GetSystemClassLoader();
  ObjPtr<mirror::Object> system_loader = system != nullptr ? soa.Decode<mirror::Object>(system) : nullptr;
  for (int32_t i = depth - 1; i >= 0; --i) {
    ArtMethod* m = trace->GetElementPtrSize<ArtMethod*>(i, size);
    if (m == nullptr || m->GetDeclaringClass() == nullptr) {
      continue;
    }
    ObjPtr<mirror::Object> loader = m->GetDeclaringClass()->GetClassLoader();
    if (loader != nullptr && loader != system_loader) {
      return soa.AddLocalReference<jobject>(loader);
    }
  }
  return nullptr;
}

'''

patch('runtime/native/dalvik_system_VMDebug.cc', [
    ('thrownincludes', '#include "mirror/object_array-inl.h"\n', '#include "mirror/object_array-inl.h"\n#include "mirror/array-inl.h"  // MEGLER: thrownincludes\n#include "art_method-inl.h"\n#include "scoped_thread_state_change-inl.h"\n', 'replace'),
    ('thrownloader', '// MEGLER: gctotals', THROWN, 'before'),
])

# A native method of a class no table of Megler's could bind by name ahead of time, as one in a loader of its own (the
# WebView's com.android.webview.chromium.DrawFunctor, in the WebView provider's loader): when no library has it, ART asks
# Megler (MeglerFindNative, set by core/src/artvm/mg_artvm.c), which answers from its tables of host natives.
FINDNATIVE = r'''// MEGLER: findnativehook
// The pid of the process whose native method the calling thread is about to call, where that has ended; 0 for any other call.
extern "C" {
__attribute__((visibility("default"))) int (*MeglerCallRefused)() = nullptr;
}
extern "C" {
__attribute__((visibility("default"))) void* (*MeglerFindNative)(const char* cls, const char* name, const char* sig,
                                                                   int is_static) = nullptr;
}

'''

patch('runtime/java_vm_ext.cc', [
    ('findnativehook', 'void* JavaVMExt::FindCodeForNativeMethod(ArtMethod* m) {', FINDNATIVE, 'before'),
    # (Of a class of the framework's, on the system class loader, before the libraries are looked in: they are Megler's, bound
    # as each is first called, core/src/artvm/mg_artvm.c, bound_when_called.)
    ('findnativefirst', '''  void* native_method = libraries_->FindNativeMethod(self, m, detail);
''', '''  const int ended = MeglerCallRefused != nullptr ? MeglerCallRefused() : 0;
  if (UNLIKELY(ended != 0)) {
    self->ThrowNewExceptionF("Ljava/lang/IllegalStateException;", "%s: the process of its code (pid %d) has ended",
                             m->PrettyMethod(false).c_str(), ended);
    return nullptr;
  }
  void* native_method = nullptr;  // MEGLER: findnativefirst
  auto megler_find = [&]() REQUIRES_SHARED(Locks::mutator_lock_) -> void* {
    std::string storage;
    const char* descriptor = c->GetDescriptor(&storage);
    std::string cls(descriptor[0] == 'L' ? descriptor + 1 : descriptor);
    if (!cls.empty() && cls.back() == ';') {
      cls.pop_back();
    }
    return MeglerFindNative(cls.c_str(), m->GetName(), m->GetSignature().ToString().c_str(), m->IsStatic() ? 1 : 0);
  };
  jobject framework = Runtime::Current()->GetSystemClassLoader();
  if (MeglerFindNative != nullptr && framework != nullptr && c->GetClassLoader() != nullptr &&
      self->DecodeJObject(framework) == ObjPtr<mirror::Object>(c->GetClassLoader())) {
    native_method = megler_find();
    if (native_method != nullptr) {
      return native_method;
    }
  }
  native_method = libraries_->FindNativeMethod(self, m, detail);
''', 'replace'),
    ('findnativecall', '''    native_method = FindCodeForNativeMethodInAgents(m);
  }''', '''    native_method = FindCodeForNativeMethodInAgents(m);
  }
  if (native_method == nullptr && MeglerFindNative != nullptr) {  // MEGLER: findnativecall
    native_method = megler_find();
  }''', 'replace'),
])

# dex2oat as a library (libdex2oat.so, tools/android9-art.sh) that Megler's loader loads and mg_tests --dex2oat calls
# (core/tests/mg_art_mode.c): its main, exported under a name of its own, returning instead of _exit.
patch('dex2oat/dex2oat.cc', [
    ('dex2oatmain', '''int main(int argc, char** argv) {
  int result = static_cast<int>(art::Dex2oat(argc, argv));''', '''extern "C" __attribute__((visibility("default"))) int MeglerDex2oat(int argc, char** argv) {  // MEGLER: dex2oatmain
  return static_cast<int>(art::Dex2oat(argc, argv));
}

int main(int argc, char** argv) {
  int result = static_cast<int>(art::Dex2oat(argc, argv));''', 'replace'),
])

# Mini debug info (--generate-mini-debug-info, off in Megler's runs) is the one user of xz (liblzma): not built here.
patch('compiler/debug/elf_gnu_debugdata_writer.h', [
    ('xzheaders', '''#include "7zCrc.h"
#include "XzCrc64.h"
#include "XzEnc.h"''', '''// MEGLER: xzheaders -- no liblzma here; XzCompress leaves its output empty.''', 'replace'),
    ('noxzbody', '''static void XzCompress(const std::vector<uint8_t>* src, std::vector<uint8_t>* dst) {''', '''static void XzCompress(const std::vector<uint8_t>* src, std::vector<uint8_t>* dst) {  // MEGLER: noxzbody
  (void)src;
  dst->clear();
}
#if 0
static void XzCompressUnused(const std::vector<uint8_t>* src, std::vector<uint8_t>* dst) {''', 'replace'),
    ('noxzend', '''  CHECK_EQ(res, SZ_OK);
}''', '''  CHECK_EQ(res, SZ_OK);
}
#endif  // MEGLER: noxzend''', 'replace'),
])

# The boot image's oat file at the next 64 KB after the image, not the next page: on Windows a reservation starts on a
# 64 KB boundary (Megler's mmap follows an address only there, core/src/bionic/mg_libc_mem.c), and the runtime maps the
# oat file at the address the image's header names (ImageHeader::GetOatFileBegin), which need not touch the image.
patch('dex2oat/linker/image_writer.cc', [
    ('oat64k', '''  cur_image_info.oat_file_begin_ = images_end + cur_image_info.oat_offset_;''',
     '''  cur_image_info.oat_file_begin_ = AlignUp(images_end, 64 * KB) + cur_image_info.oat_offset_;  // MEGLER: oat64k''',
     'replace'),
])

# An odex compiled against the boot image is never taken without it: Megler always has the DEX files themselves, and
# ART 9 "grudgingly" ran the framework's odex when the image had failed to map on a phone (0.1.0.238), whose compiled
# code then read the image's classes at addresses with nothing there.
patch('runtime/oat_file_assistant.cc', [
    ('noimageodex', '''      if (HasOriginalDexFiles()) {
        return kOatBootImageOutOfDate;
      }
''', '''      return kOatBootImageOutOfDate;  // MEGLER: noimageodex
''', 'replace'),
    ('noimagegrudge', '''      // If we do not accept the oat file, we may not have access to dex bytecode at all. Grudgingly
      // go forward.
      FALLTHROUGH_INTENDED;
''', '''      break;  // MEGLER: noimagegrudge
''', 'replace'),
])

# ------------------------------------------------------------------ the JIT (milestone 6)
# The JIT's compiler is the one libdex2oat.so already holds (libart-compiler's objects are in it, jit_load and the rest
# exported): Megler ships no libart-compiler.so of its own.
patch('runtime/jit/jit.cc', [
    ('jitlibrary', '''      kIsDebugBuild ? "libartd-compiler.so" : "libart-compiler.so", RTLD_NOW);''',
     '''      "libdex2oat.so", RTLD_NOW);  // MEGLER: jitlibrary''', 'replace'),
    # And it is loaded as the first method is to be compiled, on the JIT's own thread, not by the app's main thread as the
    # runtime is made: its 3.5 MB of code are mapped, relocated and looked through, some 0.1 s of every app's start on an HP
    # Elite x3, whether or not anything is left to the JIT once the app is compiled ahead of time. Where it cannot be loaded,
    # said once, nothing is compiled, as before.
    ('lazycompiler', '''  if (jit_compiler_handle_ == nullptr && !LoadCompiler(error_msg)) {
    return nullptr;
  }
''', '''  // MEGLER: lazycompiler (the compiler is loaded by MeglerCompilerReady)
''', 'replace'),
    ('lazycompilerready', '''bool Jit::CompileMethod(ArtMethod* method, Thread* self, bool osr) {
  DCHECK(Runtime::Current()->UseJitCompilation());
''', '''bool Jit::MeglerCompilerReady() {  // MEGLER: lazycompilerready
  static std::mutex lock;
  static bool refused = false;
  if (LIKELY(__atomic_load_n(&jit_compiler_handle_, __ATOMIC_ACQUIRE) != nullptr)) {
    return true;
  }
  std::lock_guard<std::mutex> g(lock);
  if (jit_compiler_handle_ == nullptr && !refused) {
    std::string error_msg;
    if (!LoadCompiler(&error_msg)) {
      refused = true;
      LOG(WARNING) << "JIT: nothing is compiled: " << error_msg;
    }
  }
  return jit_compiler_handle_ != nullptr;
}

bool Jit::CompileMethod(ArtMethod* method, Thread* self, bool osr) {
  DCHECK(Runtime::Current()->UseJitCompilation());
  if (!MeglerCompilerReady()) {
    return false;
  }
''', 'replace'),
    # (Before the task has the mutator lock: a collection does not wait for the library.)
    ('lazycompilertask', '''  void Run(Thread* self) OVERRIDE {
    ScopedObjectAccess soa(self);
    if (kind_ == kCompile) {
''', '''  void Run(Thread* self) OVERRIDE {
    if (kind_ != kAllocateProfile) {
      Jit::MeglerCompilerReady();  // MEGLER: lazycompilertask
    }
    ScopedObjectAccess soa(self);
    if (kind_ == kCompile) {
''', 'replace'),
    ('lazycompilerinclude', '''#include <dlfcn.h>
''', '''#include <dlfcn.h>
#include <mutex>  // MEGLER: lazycompilerinclude
''', 'replace'),
])
patch('runtime/jit/jit.h', [
    ('lazycompilerdecl', '''  static bool LoadCompilerLibrary(std::string* error_msg);
''', '''  static bool LoadCompilerLibrary(std::string* error_msg);

  // MEGLER: lazycompilerdecl
  // Whether there is a compiler: its library is loaded by the first who asks, the JIT's thread as a method is to be compiled.
  static bool MeglerCompilerReady();
''', 'replace'),
])
# What ART compiles for ARM -- the boot image, the framework's odex, the apps' code and the JIT's -- checks null and the
# stack's end ART's own implicit way, as on Android: the object's first access, and a load 16 KB below sp at a frame's entry
# (ART_STACK_OVERFLOW_GAP_arm, tools/android9-art.sh), fault where the check fails, and ART's fault manager turns the fault
# into NullPointerException or StackOverflowError. Megler's layer hands it such a fault when none of the layer's own
# repairs was for it (tools/android9-art/sigchain.cc, MeglerHandleFault; core/src/bionic/mg_libc_misc.c,
# mg_signal_runtime_fault) and makes the page ART protects at the bottom of each thread's stack no-access (mg_libc_mem.c,
# mprotect). Until 2026-12-20 the faults were not handed on, and five edits here made the compiled code check explicitly
# (explicitchecks, explicitsetter, jitexplicit, nosodcheck, explicitso): an explicit check's code is a load of the
# thread's stack end, a compare and a branch at each frame's entry, and a compare and branch to a slow path of its own
# for each null check.

# dex2oat run by Megler inside the app's own process, at its first launch, before the app's runtime starts
# (core/src/artvm/mg_artvm.c, compile_app): its runtime is brought down in order, as ART's own tests do, not left for
# _exit, so that the app's runtime can be made after it. MeglerDex2oatInProcess is MeglerDex2oat so.
patch('dex2oat/dex2oat.cc', [
    ('orderlyflag', 'class Dex2Oat FINAL {', '''static bool g_megler_dex2oat_orderly = false;  // MEGLER: orderlyflag

class Dex2Oat FINAL {''', 'replace'),
    ('orderlydtor', '''    if (!kIsDebugBuild && !(RUNNING_ON_MEMORY_TOOL && kMemoryToolDetectsLeaks)) {
      // We want to just exit on non-debug builds, not bringing the runtime down''', '''    if (!kIsDebugBuild && !g_megler_dex2oat_orderly && !(RUNNING_ON_MEMORY_TOOL && kMemoryToolDetectsLeaks)) {  // MEGLER: orderlydtor
      // We want to just exit on non-debug builds, not bringing the runtime down''', 'replace'),
    ('inprocess', '''extern "C" __attribute__((visibility("default"))) int MeglerDex2oat(int argc, char** argv) {''',
     '''extern "C" __attribute__((visibility("default"))) int MeglerDex2oatInProcess(int argc, char** argv) {  // MEGLER: inprocess
  art::g_megler_dex2oat_orderly = true;
  int result = static_cast<int>(art::Dex2oat(argc, argv));
  art::g_megler_dex2oat_orderly = false;
  return result;
}

extern "C" __attribute__((visibility("default"))) int MeglerDex2oat(int argc, char** argv) {''', 'replace'),
])

# An app's odex keeps no room for its vdex (the .dex section, "oatdex"): ART then maps the vdex on its own (OatFileBase::
# LoadVdex with no vdex_begin_: read-only, MAP_SHARED, anywhere), which Megler's layer makes a view of the file, shared by
# every class loader over the APK (view_again), where over the odex's room, at a page's boundary, it was a copy -- a DEX
# deflated in the APK is all in the vdex: Facebook 583's 156 MB, Instagram 453's 174 MB, each a copy, once per class
# scope. The addresses are the same: the room is not reserved. The boot image's keeps its room (its oat file's address is
# fixed). MeglerDex2oatVdexInOat(1), core/src/artvm/mg_artvm.c's flag art-vdex-in-oat, brings the room back.
patch('dex2oat/dex2oat.cc', [
    ('vdexinoatflag', 'class Dex2Oat FINAL {', '''static bool g_megler_vdex_in_oat = false;  // MEGLER: vdexinoatflag
void MeglerNoMembers(bool none);  // (runtime/class_linker.cc)

class Dex2Oat FINAL {''', 'replace'),
    ('novdexroom', '''                                          oat_writer->GetVdexSize());
        if (IsImage()) {''', '''                                          (IsBootImage() || g_megler_vdex_in_oat) ? oat_writer->GetVdexSize() : 0u);  // MEGLER: novdexroom
        if (IsImage()) {''', 'replace'),
    ('vdexinoatset', '''extern "C" __attribute__((visibility("default"))) int MeglerDex2oatInProcess(int argc, char** argv) {''',
     '''extern "C" __attribute__((visibility("default"))) void MeglerDex2oatVdexInOat(int on) {  // MEGLER: vdexinoatset
  art::g_megler_vdex_in_oat = on != 0;
}

extern "C" __attribute__((visibility("default"))) int MeglerDex2oatInProcess(int argc, char** argv) {''', 'replace'),
])

# An app's own profile (the baseline profile in its APK, assets/dexopt/baseline.prof, Android 9's format) names its DEX
# files as the build had them, "classes.dex", "classes2.dex", not by the path dex2oat opens them by: as installd has
# profman do for an app's profile (--copy-and-update-profile-key), the keys are made the opened files' own, each matched
# by its checksum and its number of methods (ProfileCompilationInfo::UpdateProfileKeys), before anything reads them.
patch('dex2oat/dex2oat.cc', [
    ('profilekeys', '''    dex_files_ = MakeNonOwningPointerVector(opened_dex_files_);

    // If we need to downgrade the compiler-filter for size reasons.''', '''    dex_files_ = MakeNonOwningPointerVector(opened_dex_files_);

    if (profile_compilation_info_ != nullptr && !profile_compilation_info_->IsEmpty()) {  // MEGLER: profilekeys
      if (!profile_compilation_info_->UpdateProfileKeys(opened_dex_files_)) {
        LOG(WARNING) << "Megler: the profile's DEX files could not be named as the dex files opened";
      }
    }

    // If we need to downgrade the compiler-filter for size reasons.''', 'replace'),
])

# Memory ART gives back with madvise(MADV_DONTNEED) and uses again soon after. On Linux a page so given back costs a minor
# fault when touched again; on Windows the layer decommits it (bionic/mg_libc_mem.c, g_madvise), and the touch is an access
# violation, a commit of its 64 KB and the system's zero fill of each page: TikTok Lite, Facebook and Spotify on 934 gave
# back 64 MB every 4-5 s and touched about 60 MB of it again, 110-300 such faults a second. Two of ART's own habits:
#   - the JIT gives its compiler's arenas back after every method it compiles (JitCompiler::CompileMethod, TrimMaps, "TODO:
#     move this to an idle phase"), and the next method takes them again: given back now only once the arenas it holds
#     have more than 4 MB used (an arena taken again is zeroed as it is, Arena::Reset);
#   - a collector's stack (the allocation and live stacks, a slot per object allocated, and the mark stack) is given back
#     whole at each Reset and filled again by the next cycle: the part used (its slots up to the top) zeroed in place, the
#     rest given back as before, so that what is read past the top is zero as madvise left it.
patch('compiler/jit/jit_compiler.cc', [
    ('jittrim', '''  {
    TimingLogger::ScopedTiming t2("TrimMaps", &logger);
    runtime->GetJitArenaPool()->TrimMaps();
  }''', '''  {
    TimingLogger::ScopedTiming t2("TrimMaps", &logger);
    if (runtime->GetJitArenaPool()->GetBytesAllocated() > 4 * MB) {  // MEGLER: jittrim
      runtime->GetJitArenaPool()->TrimMaps();
    }
  }''', 'replace'),
])
patch('runtime/gc/accounting/atomic_stack.h', [
    ('stackreset', '''  void Reset() {
    DCHECK(mem_map_.get() != nullptr);
    DCHECK(begin_ != nullptr);
    front_index_.StoreRelaxed(0);
    back_index_.StoreRelaxed(0);
    debug_is_sorted_ = true;
    mem_map_->MadviseDontNeedAndZero();
  }''', '''  void Reset() {
    DCHECK(mem_map_.get() != nullptr);
    DCHECK(begin_ != nullptr);
    // MEGLER: stackreset (tools/android9-art/patch-art.py)
    const size_t used =
        std::min(static_cast<size_t>(back_index_.LoadRelaxed()), capacity_) * sizeof(StackReference<T>);
    front_index_.StoreRelaxed(0);
    back_index_.StoreRelaxed(0);
    debug_is_sorted_ = true;
    uint8_t* const begin = mem_map_->Begin();
    const size_t size = mem_map_->Size();
    std::fill(begin, begin + std::min(used, size), 0);
    if (used < size) {
      ZeroAndReleasePages(begin + used, size - used);
    }
  }''', 'replace'),
])

# A Java thread's stack: ART adds 1 MB to what is asked for ("Dalvik used the bionic pthread default stack size for native
# threads", Thread::FixStackSize), and Megler commits a stack whole: Facebook's 243 threads held 213 MB of its 2 GB under
# ART on 0.1.0.938 (110 MB under Megler's own runtime) and it ran out of addresses. The deepest any Java thread went on
# 0.1.0.939 (the stacks' census, by the pages touched): Facebook 100 KB (ExoPlayer), TikTok Lite 72 KB, Spotify 100 KB,
# of some 600 threads none past 128 KB; the natives test's deep-callbacks (native and Java calling each other 150 levels
# deep, as Meta's FlexLayout does) takes 3008 bytes a level, 451 KB. The extra is Megler's to say (MeglerSetNativeStackExtra,
# artvm/mg_artvm.c: 512 KB, the flags art-stack-kb-<N> and art-stack-1m); a thread the app asked a size for,
# GLSurfaceView's and a render thread (their GL drivers' native code), and Unity's and SDL's own, on which a game's
# native code runs as on a main thread, keep the 1 MB.
patch('runtime/thread.cc', [
    ('stackextradef', '''static size_t FixStackSize(size_t stack_size) {''', '''static size_t g_megler_native_stack_extra = 1 * MB;  // MEGLER: stackextradef (patch-art.py)

extern "C" __attribute__((visibility("default"))) void MeglerSetNativeStackExtra(size_t bytes) {
  g_megler_native_stack_extra = bytes;
}

static size_t FixStackSize(size_t stack_size) {''', 'replace'),
    ('stackextrause', '''  // Dalvik used the bionic pthread default stack size for native threads,
  // so include that here to support apps that expect large native stacks.
  stack_size += 1 * MB;''', '''  // Dalvik used the bionic pthread default stack size for native threads,
  // so include that here to support apps that expect large native stacks.
  stack_size += g_megler_native_stack_extra;  // MEGLER: stackextrause''', 'replace'),
    ('stackextrakeep', '''  child_thread->tlsPtr_.jpeer = env->NewGlobalRef(java_peer);
  stack_size = FixStackSize(stack_size);''', '''  child_thread->tlsPtr_.jpeer = env->NewGlobalRef(java_peer);
  const size_t megler_asked = stack_size;  // MEGLER: stackextrakeep
  stack_size = FixStackSize(stack_size);
  if (g_megler_native_stack_extra < 1 * MB) {
    // The whole 1 MB for a size the app asked for, for the GL and render threads, whose drivers' code is deep, and for a game's own main one.
    bool full = megler_asked != 0;
    if (!full) {
      ScopedObjectAccess soa(env);
      ArtField* f = jni::DecodeArtField(WellKnownClasses::java_lang_Thread_name);
      ObjPtr<mirror::Object> name = f->GetObject(soa.Decode<mirror::Object>(java_peer));
      if (name != nullptr && name->IsString()) {
        std::string n = name->AsString()->ToModifiedUtf8();
        full = n.compare(0, 8, "GLThread") == 0 || n.find("RenderThread") != std::string::npos ||
            n.compare(0, 2, "GL") == 0 || n == "UnityMain" || n == "SDLThread";
      }
    }
    if (full) {
      stack_size += 1 * MB - g_megler_native_stack_extra;
    }
  }''', 'replace'),
])

# Every thread that runs Java has a table of its local references, 512 entries, 8 KB, and it was a mapping of its own: 64 KB of the addresses on
# Windows, which hands them out no smaller. The 350 threads of Subway Surfers held 22 MB for 3 (0.1.0.1015). They are had out of pieces of 512 KB, 64 to
# a piece, and given back for the next thread, empty; a table that grows (Resize) goes to a mapping of its own as before.
#   - "localtables": the pieces; "localtablestake", "localtablesgive": a thread's table's beginning and end; "localtablesgrow": the end of one that has grown.
LOCAL_TABLES = '''// MEGLER: localtables (tools/android9-art/patch-art.py)
// The tables of local references of the threads' first size, out of pieces that stay the process's.
struct MeglerLocalTables {
  static constexpr size_t kTable = 512 * sizeof(IrtEntry);  // jni_env_ext.h, kLocalsInitial
  static constexpr size_t kPiece = 64 * kTable;

  std::mutex lock;
  std::vector<std::unique_ptr<MemMap>> pieces;
  std::vector<uint8_t*> free;

  // One of zeroes; null where there is no room for a piece more.
  uint8_t* Take() {
    std::lock_guard<std::mutex> mu(lock);
    if (free.empty()) {
      std::string error;
      std::unique_ptr<MemMap> piece(
          MemMap::MapAnonymous("local ref tables", nullptr, kPiece, PROT_READ | PROT_WRITE, false, false, &error));
      if (piece == nullptr) {
        return nullptr;
      }
      for (size_t at = kPiece; at != 0; at -= kTable) {
        free.push_back(piece->Begin() + at - kTable);
      }
      pieces.push_back(std::move(piece));
    }
    uint8_t* table = free.back();
    free.pop_back();
    return table;
  }

  // Back again, if it is one of these.
  void Give(uint8_t* table) {
    std::lock_guard<std::mutex> mu(lock);
    for (const std::unique_ptr<MemMap>& piece : pieces) {
      if (table >= piece->Begin() && table < piece->End()) {
        memset(table, 0, kTable);
        free.push_back(table);
        return;
      }
    }
  }
};

static MeglerLocalTables& LocalTables() {
  static MeglerLocalTables* tables = new MeglerLocalTables;  // (Never deleted: threads end after a process's static objects do.)
  return *tables;
}

'''
patch('runtime/indirect_reference_table.cc', [
    ('localtables', '''IndirectReferenceTable::IndirectReferenceTable(size_t max_count,
''', LOCAL_TABLES, 'before'),
    ('localtablesincludes', '''#include <cstdlib>
''', '''#include <memory>  // MEGLER: localtablesincludes
#include <mutex>
#include <vector>
''', 'after'),
    ('localtablestake', '''  table_mem_map_.reset(MemMap::MapAnonymous("indirect ref table", nullptr, table_bytes,
                                            PROT_READ | PROT_WRITE, false, false, error_msg));
''', '''  if (desired_kind == kLocal && table_bytes == MeglerLocalTables::kTable) {  // MEGLER: localtablestake
    uint8_t* table = LocalTables().Take();
    if (table != nullptr) {
      table_mem_map_.reset(MemMap::MapDummy("indirect ref table", table, table_bytes));
    }
  }
  if (table_mem_map_ == nullptr) {
    table_mem_map_.reset(MemMap::MapAnonymous("indirect ref table", nullptr, table_bytes,
                                              PROT_READ | PROT_WRITE, false, false, error_msg));
  }
''', 'replace'),
    ('localtablesgive', '''IndirectReferenceTable::~IndirectReferenceTable() {
}
''', '''IndirectReferenceTable::~IndirectReferenceTable() {
  if (kind_ == kLocal && table_mem_map_ != nullptr) {  // MEGLER: localtablesgive
    uint8_t* table = table_mem_map_->Begin();
    table_mem_map_.reset();
    LocalTables().Give(table);
  }
}
''', 'replace'),
    ('localtablesgrow', '''  memcpy(new_map->Begin(), table_mem_map_->Begin(), table_mem_map_->Size());
  table_mem_map_ = std::move(new_map);
''', '''  memcpy(new_map->Begin(), table_mem_map_->Begin(), table_mem_map_->Size());
  uint8_t* megler_table = table_mem_map_->Begin();  // MEGLER: localtablesgrow
  table_mem_map_ = std::move(new_map);
  if (kind_ == kLocal) {
    LocalTables().Give(megler_table);
  }
''', 'replace'),
])

# The JIT's code cache stays writable and executable for good, as Android 10's JIT has it where it cannot have two views.
# Android 9 makes the whole cache (16 MB of -Xjitmaxsize:32m) writable for each method it commits and executable again
# after, by mprotect: under Megler each such pair committed the cache's every page, set its access twice, walked it for
# system calls written there (bionic/mg_libc_mem.c, mprotect to executable: mg_patch_code_written) and flushed it, on the
# JIT's thread while the app's threads ran. Writable and executable at once is how the layer has it where the phone
# allows (mg_mem_rwx; the HP Elite x3 does); elsewhere the layer turns each page by its faults, only the pages being
# written. The cross-core barrier ART takes from a one-page mprotect (only_for_tlb_shootdown) is kept so: that page
# executable alone and writable again.
patch('runtime/jit/jit_code_cache.cc', [
    ('jitrwxcreate', '''  CheckedCall(mprotect,
              "mprotect jit code cache",
              code_map_->Begin(),
              code_map_->Size(),
              memmap_flags_prot_code_);''', '''  CheckedCall(mprotect,
              "mprotect jit code cache",
              code_map_->Begin(),
              code_map_->Size(),
              memmap_flags_prot_code_ | PROT_WRITE);  // MEGLER: jitrwxcreate''', 'replace'),
    ('jitrwxscope', '''    ScopedTrace trace("mprotect all");
    CheckedCall(
        mprotect,
        "make code writable",
        code_cache_->code_map_->Begin(),
        only_for_tlb_shootdown_ ? kPageSize : code_cache_->code_map_->Size(),
        code_cache_->memmap_flags_prot_code_ | PROT_WRITE);
  }

  ~ScopedCodeCacheWrite() {
    ScopedTrace trace("mprotect code");
    CheckedCall(
        mprotect,
        "make code protected",
        code_cache_->code_map_->Begin(),
        only_for_tlb_shootdown_ ? kPageSize : code_cache_->code_map_->Size(),
        code_cache_->memmap_flags_prot_code_);
  }''', '''    // MEGLER: jitrwxscope -- the cache is writable and executable for good (above); a barrier alone where one was asked.
    if (only_for_tlb_shootdown_) {
      ScopedTrace trace("mprotect barrier");
      CheckedCall(mprotect, "make a page executable alone", code_cache_->code_map_->Begin(), kPageSize,
                  code_cache_->memmap_flags_prot_code_);
    }
  }

  ~ScopedCodeCacheWrite() {
    if (only_for_tlb_shootdown_) {
      CheckedCall(mprotect, "make the page writable again", code_cache_->code_map_->Begin(), kPageSize,
                  code_cache_->memmap_flags_prot_code_ | PROT_WRITE);
    }
  }''', 'replace'),
])

# dex2oat run more than once in one process (compile_app: an app's base, then each of its splits, as installd runs one
# dex2oat for each): the compiler's tables of what it may run before the runtime is started are made once and kept, not
# made again by the second run, which ART took for a bug (Check failed: !tables_initialized_, the process aborted).
patch('runtime/interpreter/unstarted_runtime.cc', [
    ('unstartedonce', '''void UnstartedRuntime::Initialize() {
  CHECK(!tables_initialized_);
''', '''void UnstartedRuntime::Initialize() {
  if (tables_initialized_) {  // MEGLER: unstartedonce
    return;
  }
''', 'replace'),
])

# megler.ServiceClassLoader (core/framework-overlay/megler/ServiceClassLoader.java) is a PathClassLoader to ART: the loader of
# what Megler hosts in an app's process (Google Play services, the WebView, another app's code) and of the app's own other
# processes, a PathClassLoader subclass of Megler's framework whose classes are a PathClassLoader's -- its parent's first (the
# framework's loader, the system class loader, under ART), then its path list's. ART knew PathClassLoader and DexClassLoader
# by their exact classes alone: for any other it called the loader's loadClass in Java for every class the loader's code
# named, and there each of Google Play services' classes went through a ClassNotFoundException of the framework's loader first
# ("Unsupported class loader"; the Play Store's log on 0.1.0.957: 145 verifications of 0.1 s or more in 10 minutes, 244 s in
# all, on some 180 threads, the longest 15.8 s, waiting on those calls). Taken for a PathClassLoader, its lookups are ART's own
# (FindClassInBaseDexClassLoader, VMClassLoader.findLoadedClass), as Android's for a package's loader, with no Java and no
# lock; a chain ART does not know above it (Facebook Lite puts a loader of its own as the parent) still goes through loadClass.
#   - "svcloader", "svcpath": IsPathOrDexClassLoader (class_loader_utils.h, the class linker's and the class loader
#     context's test) takes it too: a class whose superclass is PathClassLoader itself, of that name.
#   - "svcoatinclude", "svccollisions", "svcaccept": a DEX file opened for such a loader or one under it (Google Play services'
#     modules in DelegateLastClassLoaders) is taken with its oat file as before ART knew the loader: Megler compiles those APKs
#     against its framework alone (artvm/mg_artvm.c, compile_gms; tools/android9-art-image.sh), not in the chains they are
#     opened in, and ART, not knowing the loader, took such an oat file with no check of duplicate classes; a chain it knows
#     but whose context differs from the compile's would have been checked class by class against GmsCore's 119 MB of DEX.
SERVICE_LOADER = r'''// MEGLER: svcloader (tools/android9-art/patch-art.py)
// megler.ServiceClassLoader, the loader of what Megler hosts in an app's process and of the app's other processes: a
// PathClassLoader of Megler's framework whose classes are a PathClassLoader's, its parent's first, then its path list's.
inline bool MeglerIsServiceClassLoader(ScopedObjectAccessAlreadyRunnable& soa, ObjPtr<mirror::Class> c)
    REQUIRES_SHARED(Locks::mutator_lock_) {
  return c != nullptr &&
      c->GetSuperClass() == soa.Decode<mirror::Class>(WellKnownClasses::dalvik_system_PathClassLoader) &&
      c->DescriptorEquals("Lmegler/ServiceClassLoader;");
}

'''

patch('runtime/class_loader_utils.h', [
    ('svcincludes', '#include "mirror/class_loader.h"\n', '#include "mirror/class_loader.h"\n#include "mirror/class-inl.h"  // MEGLER: svcincludes\n', 'replace'),
    ('svcloader', '// Returns true if the given class loader is either a PathClassLoader or a DexClassLoader.\n', SERVICE_LOADER, 'before'),
    ('svcpath', '''          soa.Decode<mirror::Class>(WellKnownClasses::dalvik_system_DexClassLoader));
}''', '''          soa.Decode<mirror::Class>(WellKnownClasses::dalvik_system_DexClassLoader)) ||
      MeglerIsServiceClassLoader(soa, class_loader_class);  // MEGLER: svcpath
}''', 'replace'),
])

SERVICE_COLLISIONS = r'''// MEGLER: svccollisions (tools/android9-art/patch-art.py)
// Whether `class_loader` is a megler.ServiceClassLoader or under one: its DEX files' oat files are taken as Megler compiled
// them, without a check of duplicate classes (patch-art.py says why).
static bool MeglerThroughServiceLoader(jobject class_loader) {
  if (class_loader == nullptr) {
    return false;
  }
  ScopedObjectAccess soa(Thread::Current());
  int depth = 0;
  for (ObjPtr<mirror::ClassLoader> l = soa.Decode<mirror::ClassLoader>(class_loader); l != nullptr && depth < 32;
       l = l->GetParent(), ++depth) {
    if (MeglerIsServiceClassLoader(soa, l->GetClass())) {
      return true;
    }
  }
  return false;
}

'''

patch('runtime/oat_file_manager.cc', [
    ('svcoatinclude', '#include "class_loader_context.h"\n', '#include "class_loader_context.h"\n#include "class_loader_utils.h"  // MEGLER: svcoatinclude\n', 'replace'),
    ('svccollisions', 'bool OatFileManager::HasCollisions(const OatFile* oat_file,', SERVICE_COLLISIONS, 'before'),
    ('svcaccept', '''    bool accept_oat_file =
        !HasCollisions(oat_file.get(), context.get(), /*out*/ &error_msg);''', '''    bool accept_oat_file = MeglerThroughServiceLoader(class_loader) ||  // MEGLER: svcaccept
        !HasCollisions(oat_file.get(), context.get(), /*out*/ &error_msg);''', 'replace'),
])

# An app's compiled code is of the framework it was compiled with: the vtable indexes and the field offsets of its classes are
# in it. Android's framework is in the boot image, whose checksum every oat file has, so a new framework makes each of them out
# of date; Megler's is on the class path, ahead of the app, and there ART held an oat file compiled with other files on it for
# good as long as the app had no class of a name of theirs. So an app started after an update of Megler and before Megler had
# compiled it again (which it does out of sight, within minutes) ran the code of the framework before: its calls of the
# framework's virtual methods went to whatever had their places now. Clover 3.0.2, compiled under 0.1.0.1029 and opened under
# 0.1.0.1035, called ContextWrapper.bindService for another method and ended at every start (report #395); the same under the
# emulator. Now such a file is not taken, and the app runs from its DEX files and by the JIT until it is compiled.
#   - "othersneeds", "othersdeclare", "othersdefine": whether the class path an oat file was compiled with names a file that is
#     on this one too with another checksum. (Other files, more or fewer of them, are the check of duplicate classes' as before:
#     Google Play services' modules are compiled against the framework alone.)
#   - "othersrefused": asked of every oat file with a class loader, before that check, and for the loaders that pass it by. For
#     a loader whose chain ART does not know the framework is what the system class loader has.
patch('runtime/class_loader_context.h', [
    ('othersdeclare', '''  // Creates the class loader context from the given string.
  // The format: ClassLoaderType1[ClasspathElem1:ClasspathElem2...];ClassLoaderType2[...]...
''', '''  // MEGLER: othersdeclare (tools/android9-art/patch-art.py)
  // Whether `context_spec`, the class path an oat file was compiled with, names a DEX file that this context has too, but with
  // another checksum: another version of it. `which` says the file. Files that only one of the two has do not count.
  bool MeglerCompiledWithOthers(const std::string& context_spec, std::string* which) const;

''', 'before'),
])
patch('runtime/class_loader_context.cc', [
    ('othersneeds', '#include "art_field-inl.h"\n', '#include "android-base/stringprintf.h"  // MEGLER: othersneeds\n\n', 'before'),
    ('othersdefine', '''bool ClassLoaderContext::VerifyClassLoaderContextMatch(const std::string& context_spec,
''', '''// MEGLER: othersdefine (tools/android9-art/patch-art.py)
bool ClassLoaderContext::MeglerCompiledWithOthers(const std::string& context_spec, std::string* which) const {
  ClassLoaderContext compiled;
  if (special_shared_library_ || !compiled.Parse(context_spec, /* parse_checksums */ true) ||
      compiled.special_shared_library_) {
    return false;
  }
  for (const ClassLoaderInfo& was : compiled.class_loader_chain_) {
    for (size_t k = 0; k < was.classpath.size() && k < was.checksums.size(); ++k) {
      const std::string& name = was.classpath[k];
      // (A split's says the files of its own package without their folder: "base.apk".)
      const std::string end = IsAbsoluteLocation(name) ? "" : "/" + name;
      bool there = false;
      bool same = false;
      uint32_t now = 0;
      for (const ClassLoaderInfo& is : class_loader_chain_) {
        for (size_t i = 0; i < is.classpath.size() && i < is.checksums.size(); ++i) {
          const std::string& here = is.classpath[i];
          if (here == name || (!end.empty() && here.size() > end.size() &&
                               here.compare(here.size() - end.size(), std::string::npos, end) == 0)) {
            there = true;
            now = is.checksums[i];
            same = same || now == was.checksums[k];
          }
        }
      }
      if (there && !same) {
        *which = android::base::StringPrintf("%s (%08x, now %08x)", name.c_str(), was.checksums[k], now);
        return true;
      }
    }
  }
  return false;
}

''', 'before'),
])
patch('runtime/oat_file_manager.cc', [
    ('othersrefused', '''  if ((class_loader != nullptr || dex_elements != nullptr) && oat_file != nullptr) {
    // Prevent oat files from being loaded if no class_loader or dex_elements are provided.
''', '''  // MEGLER: othersrefused (tools/android9-art/patch-art.py) -- code compiled with another version of a file that is on the class
  // path, Megler's framework before an update: its vtable indexes and field offsets are that one's. The app's DEX files, then.
  if (oat_file != nullptr && class_loader != nullptr) {
    std::unique_ptr<ClassLoaderContext> system;
    const ClassLoaderContext* with = context.get();
    if (with == nullptr && runtime->GetSystemClassLoader() != nullptr) {
      system = ClassLoaderContext::CreateContextForClassLoader(runtime->GetSystemClassLoader(), nullptr);
      with = system.get();
    }
    std::string which;
    if (with != nullptr && with->MeglerCompiledWithOthers(oat_file->GetClassLoaderContext(), &which) &&
        oat_file_assistant.HasOriginalDexFiles()) {
      LOG(WARNING) << oat_file->GetLocation() << ": compiled with another " << which
                   << ": not taken, its DEX files are run as they are";
      oat_file.reset();
    }
  }

''', 'before'),
])

# An app of the platform's own (Android's Settings: sharedUserId android.uid.system) has Android 9's framework on its class
# path after Megler's (drivers/mg_java.c, add_platform_framework), and Megler's framework has many of the platform's hidden
# interfaces and classes only as generated stand-ins (core/framework/gen-src): an interface with no method
# (android.content.om.IOverlayManager, android.net.IConnectivityManager...), an abstract class with no instance field
# (android.app.admin.PasswordMetrics...). Megler's own runtime gives such a name to the platform's definition
# (mg_dvm_fill_empty_interfaces); ART took the first file's, and the platform's own Stub and Proxy were called through the
# empty interface: Settings 9 on 0.1.0.957 ended at Display ("No interface method getOverlayInfosForTarget ... in class
# Landroid/content/om/IOverlayManager;", report #293) and its VPN summary threw on ConnectivityThread (getVpnConfig).
#   - "fillhelpers", "fillstandinsfind", "fillstandinsend": with MeglerFillStandIns set (artvm/mg_artvm.c, for such an
#     app alone), a class path's lookup that finds such a stand-in first looks on in the files after it, and takes the
#     first definition there of the same kind that is whole -- an interface that declares methods, a class that is not
#     abstract --, else the stand-in, as before.
FILL_STANDINS = r'''// MEGLER: fillhelpers (tools/android9-art/patch-art.py)
// Set by Megler before the runtime starts, for an app of the platform's own (artvm/mg_artvm.c): a generated stand-in of
// Megler's framework gives its name to the platform's whole definition in a later file of the same class path.
extern "C" {
__attribute__((visibility("default"))) int MeglerFillStandIns = 0;
}

// 1: an interface that declares no method; 2: an abstract class (not an interface) with no instance field -- Megler's
// generated stand-ins. -1: an interface that declares some; -2: a class that is not abstract. 0: anything else.
static int MeglerStandInKind(const DexFile& dex_file, const DexFile::ClassDef& def) {
  const uint32_t flags = def.GetJavaAccessFlags();
  const uint8_t* class_data = dex_file.GetClassData(def);
  uint32_t methods = 0, instance_fields = 0;
  if (class_data != nullptr) {
    ClassDataItemIterator it(dex_file, class_data);
    methods = it.NumDirectMethods() + it.NumVirtualMethods();
    instance_fields = it.NumInstanceFields();
  }
  if ((flags & kAccInterface) != 0) {
    return methods == 0 ? 1 : -1;
  }
  if ((flags & kAccAbstract) != 0) {
    return instance_fields == 0 ? 2 : 0;
  }
  return -2;
}

'''

patch('runtime/class_linker.cc', [
    ('fillhelpers', 'ObjPtr<mirror::Class> ClassLinker::FindClassInBaseDexClassLoaderClassPath(', FILL_STANDINS, 'before'),
    ('fillstandinsfind', '''  ObjPtr<mirror::Class> ret;
  auto define_class = [&](const DexFile* cp_dex_file) REQUIRES_SHARED(Locks::mutator_lock_) {
    const DexFile::ClassDef* dex_class_def =
        OatDexFile::FindClassDef(*cp_dex_file, descriptor, hash);
    if (dex_class_def != nullptr) {''', '''  ObjPtr<mirror::Class> ret;
  // MEGLER: fillstandinsfind -- a stand-in found first waits for a whole definition in a later file (FILL_STANDINS).
  const DexFile* standin_dex = nullptr;
  const DexFile::ClassDef* standin_def = nullptr;
  int standin_kind = 0;
  bool defined = false;
  auto define_class = [&](const DexFile* cp_dex_file) REQUIRES_SHARED(Locks::mutator_lock_) {
    const DexFile::ClassDef* dex_class_def =
        OatDexFile::FindClassDef(*cp_dex_file, descriptor, hash);
    if (dex_class_def != nullptr && MeglerFillStandIns != 0) {
      const int kind = MeglerStandInKind(*cp_dex_file, *dex_class_def);
      if (standin_def == nullptr && kind > 0) {
        standin_dex = cp_dex_file;
        standin_def = dex_class_def;
        standin_kind = kind;
        return true;  // Look on for the platform's whole definition.
      }
      if (standin_def != nullptr && kind != -standin_kind) {
        return true;  // Not one that fills it: look on.
      }
    }
    if (dex_class_def != nullptr) {
      defined = true;''', 'replace'),
    ('fillstandinsend', '''  VisitClassLoaderDexFiles(soa, class_loader, define_class);
  return ret;
}''', '''  VisitClassLoaderDexFiles(soa, class_loader, define_class);
  if (!defined && standin_def != nullptr) {  // MEGLER: fillstandinsend -- none fills it: the stand-in, as before.
    ret = DefineClass(soa.Self(), descriptor, hash, class_loader, *standin_dex, *standin_def);
    if (ret == nullptr) {
      CHECK(soa.Self()->IsExceptionPending()) << descriptor;
      soa.Self()->ClearException();
    }
  }
  return ret;
}''', 'replace'),
])
# And as such an app's code is compiled: its class path gives the names out as at run time (artvm/mg_artvm.c sets it for the
# compile too; dex2oat's argument --megler-fill-standins is for one run by itself, tools/android9-art-verify.sh). Without,
# the app's calls through those classes were compiled as calls to nothing known.
patch('dex2oat/dex2oat.cc', [
    ('standinsargument', '''static dex2oat::ReturnCode Dex2oat(int argc, char** argv) {
''', '''extern "C" int MeglerFillStandIns;  // MEGLER: standinsargument -- libart's (class_linker.cc)
extern "C" int MeglerVerifyAsRunning;  // And its verifier's (method_verifier.cc).

static dex2oat::ReturnCode Dex2oat(int argc, char** argv) {
  argc = std::remove_if(argv, argv + argc, [](const char* argument) {  // No options of the parser's.
    const bool fill = strcmp(argument, "--megler-fill-standins") == 0;
    const bool as_running = strcmp(argument, "--megler-verify-as-running") == 0;
    MeglerFillStandIns |= fill ? 1 : 0;
    MeglerVerifyAsRunning |= as_running ? 1 : 0;
    return fill || as_running;
  }) - argv;

''', 'replace'),
])

# Which classes a running app's ART would refuse (VerifyError). A compile lets what it cannot settle pass and leaves the
# class to be verified again as the app runs, where the same complaint refuses it: an object given as an interface it does
# not implement (Android's own INotificationManager$Stub writing Megler's StatusBarNotification[], which was no
# Parcelable: Settings' list of apps ended on it). With --megler-verify-as-running dex2oat's verifier says at once what
# the app's would, each refused class in the log -- to look a framework or an app through (tools/android9-art-verify.sh);
# what it compiles then is for nothing else.
patch('runtime/verifier/method_verifier.cc', [
    ('asrunning', '''std::ostream& MethodVerifier::Fail(VerifyError error) {
''', '''extern "C" __attribute__((visibility("default"))) int MeglerVerifyAsRunning = 0;  // MEGLER: asrunning

std::ostream& MethodVerifier::Fail(VerifyError error) {
''', 'replace'),
    ('asrunningfail', '''      if (Runtime::Current()->IsAotCompiler() || !can_load_classes_) {
        // If we're optimistically running verification at compile time, turn NO_xxx, ACCESS_xxx,
''', '''      if ((Runtime::Current()->IsAotCompiler() && MeglerVerifyAsRunning == 0) ||  // MEGLER: asrunningfail
          !can_load_classes_) {
        // If we're optimistically running verification at compile time, turn NO_xxx, ACCESS_xxx,
''', 'replace'),
    ('asrunningpending', '''    if (Runtime::Current()->IsAotCompiler()) {
      /* When AOT compiling, check that the last failure is a hard failure */
''', '''    if (Runtime::Current()->IsAotCompiler() && MeglerVerifyAsRunning == 0) {  // MEGLER: asrunningpending
      /* When AOT compiling, check that the last failure is a hard failure */
''', 'replace'),
])
patch('runtime/class_linker.cc', [
    ('asrunningclass', '''verifier::FailureKind ClassLinker::PerformClassVerification(Thread* self,
                                                            Handle<mirror::Class> klass,
                                                            verifier::HardFailLogMode log_level,
                                                            std::string* error_msg) {
  Runtime* const runtime = Runtime::Current();
  return verifier::MethodVerifier::VerifyClass(self,
                                               klass.Get(),
                                               runtime->GetCompilerCallbacks(),
                                               runtime->IsAotCompiler(),
''', '''namespace verifier {
extern "C" int MeglerVerifyAsRunning;  // MEGLER: asrunningclass
}  // namespace verifier

verifier::FailureKind ClassLinker::PerformClassVerification(Thread* self,
                                                            Handle<mirror::Class> klass,
                                                            verifier::HardFailLogMode log_level,
                                                            std::string* error_msg) {
  Runtime* const runtime = Runtime::Current();
  return verifier::MethodVerifier::VerifyClass(self,
                                               klass.Get(),
                                               runtime->GetCompilerCallbacks(),
                                               runtime->IsAotCompiler() && verifier::MeglerVerifyAsRunning == 0,
''', 'replace'),
])

# ------------------------------------------------------------------ compiling an app sooner
# What dex2oat makes of an app is what it made before, byte for byte (the DEX files and the OAT file): with less work.
#
# The inliner builds a callee's graph, runs the simple optimizations on it, tries the callee's own calls (each a graph of
# its own, and so on), and only then looks whether what it made may be inlined: it may not when it has an instruction that
# needs an environment and the callee is in another DEX file than the caller (the stack maps name a method by the caller's
# file's index). In an app of many DEX files that is most calls: 21 of the 131 s Telegram took on one core. Such a graph
# is left as soon as it has an instruction of that kind that stays: after the simple optimizations, or when a call of its
# own is found not to be inlined.
patch('compiler/optimizing/inliner.h', [
    ('inlinedoom', '''  // Run simple optimizations on `callee_graph`.
  void RunOptimizations(HGraph* callee_graph,
                        const DexFile::CodeItem* code_item,
                        const DexCompilationUnit& dex_compilation_unit)
''', '''  // Run simple optimizations on `callee_graph`. MEGLER: inlinedoom -- false where it is sure by then that the graph is not
  // inlined: `no_environment` says that it is not with any instruction that needs an environment.
  bool RunOptimizations(HGraph* callee_graph,
                        const DexFile::CodeItem* code_item,
                        const DexCompilationUnit& dex_compilation_unit,
                        bool no_environment)
''', 'replace'),
    ('inlinedoomfields', '''  DISALLOW_COPY_AND_ASSIGN(HInliner);''', '''  // MEGLER: inlinedoomfields -- `graph_` is a callee's, inlined (or one it is inlined in is) only with no instruction that
  // needs an environment; one was found that stays, so that nothing more of it is worth inlining.
  bool megler_no_environment_ = false;
  bool megler_doomed_ = false;

  DISALLOW_COPY_AND_ASSIGN(HInliner);''', 'replace'),
])
patch('compiler/optimizing/inliner.cc', [
    ('inlinedoomrun', '''          // Normal case: try to inline.
          TryInline(call);
''', '''          // Normal case: try to inline.
          if (!TryInline(call) && megler_no_environment_) {  // MEGLER: inlinedoomrun
            megler_doomed_ = true;  // The call stays, and needs an environment.
            return;
          }
''', 'replace'),
    ('inlinedoomcall', '''  RunOptimizations(callee_graph, code_item, dex_compilation_unit);
''', '''  // MEGLER: inlinedoomcall
  const bool no_environment = megler_no_environment_ ||
      !CanEncodeInlinedMethodInStackMap(*caller_compilation_unit_.GetDexFile(), resolved_method);
  if (!RunOptimizations(callee_graph, code_item, dex_compilation_unit, no_environment)) {
    LOG_FAIL(stats_, MethodCompilationStat::kNotInlinedStackMaps)
        << "Method " << callee_dex_file.PrettyMethod(method_index)
        << " could not be inlined because it needs an environment, is in a different dex file"
        << ", and cannot be encoded in the stack maps.";
    return false;
  }
''', 'replace'),
    ('inlinedoomcheck', '''void HInliner::RunOptimizations(HGraph* callee_graph,
                                const DexFile::CodeItem* code_item,
                                const DexCompilationUnit& dex_compilation_unit) {
''', '''// MEGLER: inlinedoomcheck
// Whether `graph`, a callee's after the inliner's simple optimizations and before its own calls are tried, has an
// instruction that needs an environment and stays: any but a call, which alone inlining replaces, and a call that is not
// tried (an intrinsic, an unresolved or polymorphic one).
static bool MeglerHasLastingEnvironment(HGraph* graph) {
  for (HBasicBlock* block : graph->GetReversePostOrderSkipEntryBlock()) {
    for (HInstructionIterator it(block->GetInstructions()); !it.Done(); it.Advance()) {
      HInstruction* current = it.Current();
      if (!current->NeedsEnvironment()) continue;
      HInvoke* call = current->AsInvoke();
      if (call == nullptr || call->GetIntrinsic() != Intrinsics::kNone ||
          call->IsInvokeUnresolved() || call->IsInvokePolymorphic()) {
        return true;
      }
    }
  }
  return false;
}

bool HInliner::RunOptimizations(HGraph* callee_graph,
                                const DexFile::CodeItem* code_item,
                                const DexCompilationUnit& dex_compilation_unit,
                                bool no_environment) {
''', 'replace'),
    ('inlinedoomlook', '''  // Bail early for pathological cases on the environment (for example recursive calls,
  // or too large environment).
  if (total_number_of_dex_registers_ >= kMaximumNumberOfCumulatedDexRegisters) {
    LOG_NOTE() << "Calls in " << callee_graph->GetArtMethod()->PrettyMethod()
             << " will not be inlined because the outer method has reached"
             << " its environment budget limit.";
    return;
  }
''', '''  if (no_environment && MeglerHasLastingEnvironment(callee_graph)) {  // MEGLER: inlinedoomlook
    return false;
  }

  // Bail early for pathological cases on the environment (for example recursive calls,
  // or too large environment).
  if (total_number_of_dex_registers_ >= kMaximumNumberOfCumulatedDexRegisters) {
    LOG_NOTE() << "Calls in " << callee_graph->GetArtMethod()->PrettyMethod()
             << " will not be inlined because the outer method has reached"
             << " its environment budget limit.";
    return true;
  }
''', 'replace'),
    ('inlinedoomlimit', '''             << " its instruction budget limit. " << number_of_instructions;
    return;
  }
''', '''             << " its instruction budget limit. " << number_of_instructions;
    return true;  // MEGLER: inlinedoomlimit
  }
''', 'replace'),
    ('inlinedoomend', '''                   this,
                   depth_ + 1);
  inliner.Run();
}
''', '''                   this,
                   depth_ + 1);
  inliner.megler_no_environment_ = no_environment;  // MEGLER: inlinedoomend
  inliner.Run();
  return !inliner.megler_doomed_;
}
''', 'replace'),
])

# An app's DEX files go from the APK into the vdex by way of the layout its profile asks for: each is inflated, verified,
# laid out, written, then opened from the vdex and verified again, and its table of classes made. That went file by file
# on one core, and most of it was DexLayout's model of the file: 70 of the 280 s of Instagram 453's 23 files under qemu.
# Now as many files at once as dex2oat has threads (OatWriter::MeglerWriteDexFiles; written in their order), and the
# layout straight from the file's bytes (include/megler/dex_layout.h), with DexLayout for a file it does not do. With
# --megler-check-dex-layout among dex2oat's arguments DexLayout lays every file out too, and dex2oat fails at one that
# differs.
# And a DEX file stays a DEX file. By a profile dex2oat made it CompactDex, with the data of all of an app's files in one
# section written file after file, whatever --compact-dex-level said ("not more expensive than normal dexlayout", which it
# is now): 5% less in the vdex (Instagram 453), 7% (Play Store 54), for a form native code that reads an app's DEX does
# not know and the interpreter reads slower. Later Androids have dropped it. The compiled code is the same.
patch('dex2oat/linker/oat_writer.h', [
    ('setupcheck', '''class OatWriter {
 public:
''', '''extern bool g_megler_check_dex_layout;  // MEGLER: setupcheck -- --megler-check-dex-layout

class OatWriter {
 public:
''', 'replace'),
    ('setupthreads', '''  // To produce a valid oat file, the user must first add sources with any combination of
''', '''  // MEGLER: setupthreads -- on how many threads the DEX files may be read, laid out, verified and opened, a file on one.
  void MeglerSetThreads(size_t threads) {
    megler_threads_ = threads;
  }

  // To produce a valid oat file, the user must first add sources with any combination of
''', 'replace'),
    ('setupmembers', '''  // Container of shared dex data.
  std::unique_ptr<DexContainer> dex_container_;
''', '''  // Container of shared dex data.
  std::unique_ptr<DexContainer> dex_container_;

  // MEGLER: setupmembers
  struct MeglerDexFile;
  bool MeglerReadDexFile(OatDexFile* oat_dex_file, MeglerDexFile* result) const;
  bool MeglerWriteDexFiles(OutputStream* out, File* file);
  size_t megler_threads_ = 1u;
''', 'replace'),
])
patch('dex2oat/linker/oat_writer.cc', [
    ('plaindex', '''  // If we have a profile, always use at least the default compact dex level. The reason behind
  // this is that CompactDex conversion is not more expensive than normal dexlayout.
  if (info != nullptr && compact_dex_level_ == CompactDexLevel::kCompactDexLevelNone) {
    compact_dex_level_ = kDefaultCompactDexLevel;
  }
''', '''  // MEGLER: plaindex -- by a profile too a DEX file stays one unless CompactDex is asked for (--compact-dex-level).
''', 'replace'),
    ('setupincludes', '''#include "linker/output_stream.h"
''', '''#include "linker/output_stream.h"
#include "megler/dex_layout.h"  // MEGLER: setupincludes
#include "megler/parallel.h"
''', 'replace'),
    ('setupwrite', '''    // Write dex files.
    for (OatDexFile& oat_dex_file : oat_dex_files_) {
      if (!WriteDexFile(out, file, &oat_dex_file, update_input_vdex)) {
        return false;
      }
    }
''', '''    // Write dex files.
    // MEGLER: setupwrite
    if (!update_input_vdex && compact_dex_level_ == CompactDexLevel::kCompactDexLevelNone &&
        std::all_of(oat_dex_files_.begin(), oat_dex_files_.end(),
                    [](const OatDexFile& oat_dex_file) { return oat_dex_file.source_.IsZipEntry(); })) {
      if (!MeglerWriteDexFiles(out, file)) {
        return false;
      }
    } else {
      for (OatDexFile& oat_dex_file : oat_dex_files_) {
        if (!WriteDexFile(out, file, &oat_dex_file, update_input_vdex)) {
          return false;
        }
      }
    }
''', 'replace'),
    ('setupread', '''bool OatWriter::WriteDexFile(OutputStream* out,
                             File* file,
                             OatDexFile* oat_dex_file,
                             ZipEntry* dex_file) {
''', '''// MEGLER: setupread
bool g_megler_check_dex_layout = false;

// A DEX file on its way from the APK to the vdex.
struct OatWriter::MeglerDexFile {
  std::unique_ptr<MemMap> as_it_is;         // out of the APK, where nothing is laid out
  std::unique_ptr<const DexFile> dex_file;  // the same, opened and verified, for the layout
  std::vector<uint8_t> laid_out;
  std::unique_ptr<DexContainer> container;  // laid out by DexLayout
  const uint8_t* data = nullptr;            // the one of them that is written
  bool done = false;
  bool ok = false;
};

// What WriteDexFile of a ZIP entry and LayoutAndWriteDexFile do before they write; on any thread.
bool OatWriter::MeglerReadDexFile(OatDexFile* oat_dex_file, MeglerDexFile* result) const {
  std::string error_msg;
  const std::string location(oat_dex_file->GetLocation());
  ZipEntry* zip_entry = oat_dex_file->source_.GetZipEntry();
  std::unique_ptr<MemMap> mem_map(
      zip_entry->ExtractToMemMap(location.c_str(), "classes.dex", &error_msg));
  if (mem_map == nullptr) {
    LOG(ERROR) << "Failed to extract dex file " << location << ": " << error_msg;
    return false;
  }
  if (profile_compilation_info_ == nullptr) {
    if (mem_map->Size() < oat_dex_file->dex_file_size_) {
      LOG(ERROR) << "Extracted truncated dex file. Extracted size: " << mem_map->Size()
                 << " file size from header: " << oat_dex_file->dex_file_size_
                 << " File: " << location;
      return false;
    }
    result->as_it_is = std::move(mem_map);
    result->data = result->as_it_is->Begin();
    return true;
  }
  const ArtDexFileLoader dex_file_loader;
  result->dex_file = dex_file_loader.Open(location,
                                          zip_entry->GetCrc32(),
                                          std::move(mem_map),
                                          /* verify */ !compiling_boot_image_,
                                          /* verify_checksum */ true,
                                          &error_msg);
  if (result->dex_file == nullptr) {
    LOG(ERROR) << "Failed to open dex file for layout: " << error_msg;
    return false;
  }
  CHECK_EQ(oat_dex_file->dex_file_location_checksum_, result->dex_file->GetLocationChecksum());
  DexLayoutSections sections;
  megler::FastDexLayout layout(*result->dex_file, *profile_compilation_info_);
  const bool fast = layout.Run(&result->laid_out, &sections);
  const bool check = g_megler_check_dex_layout;
  if (!fast) {
    LOG(INFO) << "Megler: DexLayout lays out " << location << ", for " << layout.Why();
  }
  if (!fast || check) {
    static std::mutex one_at_a_time;  // (its model of a file takes twenty times the file)
    std::lock_guard<std::mutex> guard(one_at_a_time);
    Options options;
    options.compact_dex_level_ = compact_dex_level_;
    options.update_checksum_ = true;
    DexLayout dex_layout(options, profile_compilation_info_, /*file*/ nullptr, /*header*/ nullptr);
    if (!dex_layout.ProcessDexFile(
            location.c_str(), result->dex_file.get(), 0, &result->container, &error_msg)) {
      LOG(WARNING) << "Failed to run dex layout, reason:" << error_msg;
      // Since we failed to convert the dex, just copy the input dex.
      result->data = result->dex_file->Begin();
      return true;
    }
    DexContainer::Section* const section = result->container->GetMainSection();
    if (fast) {
      if (section->Size() < result->laid_out.size() ||
          memcmp(section->Begin(), result->laid_out.data(), result->laid_out.size()) != 0 ||
          memcmp(&sections, &dex_layout.GetSections(), sizeof(sections)) != 0) {
        LOG(ERROR) << "Megler: " << location << " is not laid out as DexLayout does it";
        return false;
      }
      LOG(INFO) << "Megler: " << location << " is laid out as DexLayout does it";
      result->container.reset();
    } else {
      sections = dex_layout.GetSections();
      result->data = section->Begin();
    }
  }
  if (fast) {
    result->data = result->laid_out.data();
  }
  // Dex layout can affect the size of the dex file, so we update here what we have set
  // when adding the dex file as a source.
  oat_dex_file->dex_file_size_ = AsUnalignedDexFileHeader(result->data)->file_size_;
  oat_dex_file->dex_sections_layout_ = sections;
  result->dex_file.reset();
  return true;
}

bool OatWriter::MeglerWriteDexFiles(OutputStream* out, File* file) {
  const size_t count = oat_dex_files_.size();
  std::vector<MeglerDexFile> files(count);
  std::mutex lock;
  std::condition_variable changed;
  size_t next = 0u, written = 0u;
  bool failed = false;
  const size_t wanted_threads = std::min(megler_threads_, count);
  megler::Threads threads(wanted_threads < 2u ? 0u : wanted_threads, [&]() {
    std::unique_lock<std::mutex> guard(lock);
    for (;;) {
      // (Not further ahead of the writing than this: a file that waits takes its size in memory.)
      changed.wait(guard, [&]() { return failed || next == count || next <= written + wanted_threads; });
      if (failed || next == count) {
        return;
      }
      const size_t i = next++;
      guard.unlock();
      const bool ok = MeglerReadDexFile(&oat_dex_files_[i], &files[i]);
      guard.lock();
      files[i].ok = ok;
      files[i].done = true;
      changed.notify_all();
    }
  });
  bool ok = true;
  for (size_t i = 0; ok && i != count; ++i) {
    OatDexFile* const oat_dex_file = &oat_dex_files_[i];
    if (threads.Count() == 0u) {
      ok = MeglerReadDexFile(oat_dex_file, &files[i]);
    } else {
      std::unique_lock<std::mutex> guard(lock);
      changed.wait(guard, [&]() { return files[i].done; });
      ok = files[i].ok;
    }
    if (ok) {
      ok = SeekToDexFile(out, file, oat_dex_file);
    }
    if (ok && !out->WriteFully(files[i].data, oat_dex_file->dex_file_size_)) {
      PLOG(ERROR) << "Failed to write dex file " << oat_dex_file->GetLocation()
                  << " to " << out->GetLocation();
      ok = false;
    }
    if (ok && !out->Flush()) {
      PLOG(ERROR) << "Failed to flush stream after writing dex file."
                  << " File: " << oat_dex_file->GetLocation();
      ok = false;
    }
    files[i] = MeglerDexFile();
    if (ok) {
      // Update current size and account for the written data.
      DCHECK_EQ(vdex_size_, oat_dex_file->dex_file_offset_);
      vdex_size_ += oat_dex_file->dex_file_size_;
      size_dex_file_ += oat_dex_file->dex_file_size_;
    }
    std::lock_guard<std::mutex> guard(lock);
    written = i + 1u;
    failed = !ok;
    changed.notify_all();
  }
  return ok;
}

bool OatWriter::WriteDexFile(OutputStream* out,
                             File* file,
                             OatDexFile* oat_dex_file,
                             ZipEntry* dex_file) {
''', 'replace'),
    ('setupapkopen', '''    std::vector<std::unique_ptr<const DexFile>> dex_files;
    std::vector<std::unique_ptr<MemMap>> maps;
    for (OatDexFile& oat_dex_file : oat_dex_files_) {
      std::string error_msg;
      MemMap* map = oat_dex_file.source_.GetZipEntry()->MapDirectlyOrExtract(
          oat_dex_file.dex_file_location_data_, "zipped dex", &error_msg);
      if (map == nullptr) {
        LOG(ERROR) << error_msg;
        return false;
      }
      maps.emplace_back(map);
      // Now, open the dex file.
      const ArtDexFileLoader dex_file_loader;
      dex_files.emplace_back(dex_file_loader.Open(map->Begin(),
                                                  map->Size(),
                                                  oat_dex_file.GetLocation(),
                                                  oat_dex_file.dex_file_location_checksum_,
                                                  /* oat_dex_file */ nullptr,
                                                  verify,
                                                  verify,
                                                  &error_msg));
      if (dex_files.back() == nullptr) {
''', '''    // MEGLER: setupapkopen
    std::vector<std::unique_ptr<const DexFile>> dex_files;
    std::vector<std::unique_ptr<MemMap>> maps(oat_dex_files_.size());
    std::vector<std::unique_ptr<const DexFile>> megler_opened(oat_dex_files_.size());
    std::vector<std::string> megler_errors(oat_dex_files_.size());
    megler::ParallelFor(oat_dex_files_.size(), megler_threads_, [&](size_t i) {
      const OatDexFile& oat_dex_file = oat_dex_files_[i];
      // (A DEX file that is in no APK too: Android 9's own framework for the platform's own apps, tools/android9-art-image.sh. Android leaves none of those out of the vdex.)
      maps[i].reset(oat_dex_file.source_.IsRawFile()
          ? MemMap::MapFile(oat_dex_file.source_.GetRawFile()->GetLength(), PROT_READ | PROT_WRITE, MAP_PRIVATE,
                            oat_dex_file.source_.GetRawFile()->Fd(), /* start */ 0, /* low_4gb */ false,
                            oat_dex_file.GetLocation(), &megler_errors[i])
          : oat_dex_file.source_.GetZipEntry()->MapDirectlyOrExtract(
                oat_dex_file.dex_file_location_data_, "zipped dex", &megler_errors[i]));
      if (maps[i] != nullptr) {
        const ArtDexFileLoader dex_file_loader;
        megler_opened[i] = dex_file_loader.Open(maps[i]->Begin(),
                                                maps[i]->Size(),
                                                oat_dex_file.GetLocation(),
                                                oat_dex_file.dex_file_location_checksum_,
                                                /* oat_dex_file */ nullptr,
                                                verify,
                                                verify,
                                                &megler_errors[i]);
      }
    });
    for (OatDexFile& oat_dex_file : oat_dex_files_) {
      const std::string& error_msg = megler_errors[dex_files.size()];
      if (maps[dex_files.size()] == nullptr) {
        LOG(ERROR) << error_msg;
        return false;
      }
      // Now, open the dex file.
      dex_files.emplace_back(std::move(megler_opened[dex_files.size()]));
      if (dex_files.back() == nullptr) {
''', 'replace'),
    ('setupopen', '''  const ArtDexFileLoader dex_file_loader;
  std::vector<std::unique_ptr<const DexFile>> dex_files;
  for (OatDexFile& oat_dex_file : oat_dex_files_) {
    const uint8_t* raw_dex_file =
        dex_files_map->Begin() + oat_dex_file.dex_file_offset_ - map_offset;

    if (kIsDebugBuild) {
''', '''  const ArtDexFileLoader dex_file_loader;
  std::vector<std::unique_ptr<const DexFile>> dex_files;
  // MEGLER: setupopen
  std::vector<std::unique_ptr<const DexFile>> megler_opened(oat_dex_files_.size());
  std::vector<std::string> megler_errors(oat_dex_files_.size());
  megler::ParallelFor(oat_dex_files_.size(), megler_threads_, [&](size_t i) {
    const OatDexFile& oat_dex_file = oat_dex_files_[i];
    megler_opened[i] = dex_file_loader.Open(dex_files_map->Begin() + oat_dex_file.dex_file_offset_ - map_offset,
                                            oat_dex_file.dex_file_size_,
                                            oat_dex_file.GetLocation(),
                                            oat_dex_file.dex_file_location_checksum_,
                                            /* oat_dex_file */ nullptr,
                                            verify,
                                            verify,
                                            &megler_errors[i]);
  });
  for (OatDexFile& oat_dex_file : oat_dex_files_) {
    const uint8_t* raw_dex_file =
        dex_files_map->Begin() + oat_dex_file.dex_file_offset_ - map_offset;

    if (kIsDebugBuild) {
''', 'replace'),
    ('setuptakeopened', '''    // Now, open the dex file.
    dex_files.emplace_back(dex_file_loader.Open(raw_dex_file,
                                                oat_dex_file.dex_file_size_,
                                                oat_dex_file.GetLocation(),
                                                oat_dex_file.dex_file_location_checksum_,
                                                /* oat_dex_file */ nullptr,
                                                verify,
                                                verify,
                                                &error_msg));
    if (dex_files.back() == nullptr) {
''', '''    // MEGLER: setuptakeopened -- opened above
    error_msg = megler_errors[dex_files.size()];
    dex_files.emplace_back(std::move(megler_opened[dex_files.size()]));
    if (dex_files.back() == nullptr) {
''', 'replace'),
    ('setuptables', '''  DCHECK_EQ(opened_dex_files.size(), oat_dex_files_.size());
  for (size_t i = 0, size = opened_dex_files.size(); i != size; ++i) {
    OatDexFile* oat_dex_file = &oat_dex_files_[i];
    DCHECK_EQ(oat_dex_file->lookup_table_offset_, 0u);
''', '''  DCHECK_EQ(opened_dex_files.size(), oat_dex_files_.size());
  // MEGLER: setuptables
  std::vector<std::unique_ptr<TypeLookupTable>> megler_tables(oat_dex_files_.size());
  megler::ParallelFor(oat_dex_files_.size(), megler_threads_, [&](size_t i) {
    const OatDexFile& oat_dex_file = oat_dex_files_[i];
    if (oat_dex_file.create_type_lookup_table_ == CreateTypeLookupTable::kCreate &&
        !oat_dex_file.class_offsets_.empty() &&
        TypeLookupTable::RawDataLength(oat_dex_file.class_offsets_.size()) != 0u) {
      megler_tables[i] = TypeLookupTable::Create(*opened_dex_files[i], /* storage */ nullptr);
    }
  });
  for (size_t i = 0, size = opened_dex_files.size(); i != size; ++i) {
    OatDexFile* oat_dex_file = &oat_dex_files_[i];
    DCHECK_EQ(oat_dex_file->lookup_table_offset_, 0u);
''', 'replace'),
    ('setuptaketable', '''      std::unique_ptr<TypeLookupTable> type_lookup_table =
          TypeLookupTable::Create(dex_file, /* storage */ nullptr);
''', '''      std::unique_ptr<TypeLookupTable> type_lookup_table = std::move(megler_tables[i]);  // MEGLER: setuptaketable
''', 'replace'),
])
patch('dex2oat/dex2oat.cc', [
    ('setupcheckargument', '''static dex2oat::ReturnCode Dex2oat(int argc, char** argv) {
''', '''static dex2oat::ReturnCode Dex2oat(int argc, char** argv) {
  // MEGLER: setupcheckargument -- no option of the parser's.
  char** const argv_end = std::remove_if(argv, argv + argc, [](const char* argument) {
    const bool check = strcmp(argument, "--megler-check-dex-layout") == 0;
    linker::g_megler_check_dex_layout |= check;
    return check;
  });
  argc = argv_end - argv;

''', 'replace'),
    ('setupthreadcount', '''          do_oat_writer_layout ? profile_compilation_info_.get() : nullptr,
          compact_dex_level_));
''', '''          do_oat_writer_layout ? profile_compilation_info_.get() : nullptr,
          compact_dex_level_));
      oat_writers_.back()->MeglerSetThreads(thread_count_);  // MEGLER: setupthreadcount
''', 'replace'),
])

# The layout looks an app's DEX files up in its profile too, and before "profilekeys" above gives them their names there:
# it found none of them, and wrote every file in the order it had. The names are given ahead of it, by the checksum of
# the file in the APK, which the profile has; the number of methods, the other half of "profilekeys"' check, is looked
# at when the file is open. What runs and what is looked up as the app starts lies together in the vdex then.
patch('runtime/jit/profile_compilation_info.h', [
    ('earlykeys', '''  bool UpdateProfileKeys(const std::vector<std::unique_ptr<const DexFile>>& dex_files);
''', '''  bool UpdateProfileKeys(const std::vector<std::unique_ptr<const DexFile>>& dex_files);

  // MEGLER: earlykeys -- the same for one DEX file not opened yet, by its checksum alone, and what is left to check once
  // it is open: whether what the profile has of it, if anything, is of as many methods.
  void MeglerNameDexFile(const std::string& dex_location, uint32_t checksum);
  bool MeglerFits(const DexFile& dex_file) const;
''', 'replace'),
])
patch('runtime/jit/profile_compilation_info.cc', [
    ('earlykeysbody', '''bool ProfileCompilationInfo::UpdateProfileKeys(
      const std::vector<std::unique_ptr<const DexFile>>& dex_files) {
''', '''// MEGLER: earlykeysbody
void ProfileCompilationInfo::MeglerNameDexFile(const std::string& dex_location, uint32_t checksum) {
  const std::string new_profile_key = GetProfileDexFileKey(dex_location);
  if (profile_key_map_.find(new_profile_key) != profile_key_map_.end()) {
    return;
  }
  for (DexFileData* dex_data : info_) {
    if (dex_data->checksum == checksum) {
      profile_key_map_.erase(dex_data->profile_key);
      profile_key_map_.Put(new_profile_key, dex_data->profile_index);
      dex_data->profile_key = new_profile_key;
      return;
    }
  }
}

bool ProfileCompilationInfo::MeglerFits(const DexFile& dex_file) const {
  const DexFileData* dex_data = FindDexData(&dex_file);
  return dex_data == nullptr || dex_data->num_method_ids == dex_file.NumMethodIds();
}

bool ProfileCompilationInfo::UpdateProfileKeys(
      const std::vector<std::unique_ptr<const DexFile>>& dex_files) {
  for (const std::unique_ptr<const DexFile>& dex_file : dex_files) {
    if (!MeglerFits(*dex_file)) {  // (named by its checksum alone)
      profile_key_map_.erase(GetProfileDexFileKey(dex_file->GetLocation()));
    }
  }
''', 'replace'),
])
patch('dex2oat/linker/oat_writer.cc', [
    ('earlykeysuse', '''  const size_t count = oat_dex_files_.size();
  std::vector<MeglerDexFile> files(count);
''', '''  const size_t count = oat_dex_files_.size();
  if (profile_compilation_info_ != nullptr) {  // MEGLER: earlykeysuse
    for (const OatDexFile& oat_dex_file : oat_dex_files_) {
      profile_compilation_info_->MeglerNameDexFile(oat_dex_file.GetLocation(), oat_dex_file.dex_file_location_checksum_);
    }
  }
  std::vector<MeglerDexFile> files(count);
''', 'replace'),
    ('earlykeysfit', '''  DexLayoutSections sections;
  megler::FastDexLayout layout(*result->dex_file, *profile_compilation_info_);
''', '''  DexLayoutSections sections;
  ProfileCompilationInfo no_profile;  // MEGLER: earlykeysfit
  ProfileCompilationInfo* const profile =
      profile_compilation_info_->MeglerFits(*result->dex_file) ? profile_compilation_info_ : &no_profile;
  megler::FastDexLayout layout(*result->dex_file, *profile);
''', 'replace'),
    ('earlykeysslow', '''    DexLayout dex_layout(options, profile_compilation_info_, /*file*/ nullptr, /*header*/ nullptr);
    if (!dex_layout.ProcessDexFile(
            location.c_str(), result->dex_file.get(), 0, &result->container, &error_msg)) {
''', '''    DexLayout dex_layout(options, profile, /*file*/ nullptr, /*header*/ nullptr);  // MEGLER: earlykeysslow
    if (!dex_layout.ProcessDexFile(
            location.c_str(), result->dex_file.get(), 0, &result->container, &error_msg)) {
''', 'replace'),
])

# The verifier goes over a method's instructions until the types of the registers at each stay as they are. After a goto
# it went on at the goto's target, ahead of what was still to be looked at in between: after the first arm of an if the
# rest of the method was looked at, and again after the second arm; in a loop of many arms (a JSON parser, a switch in a
# coroutine) every arm went back to the loop's top with the one register it had changed, and all arms were looked at anew.
# One method of Instagram 453, X.06no.A00, took 50 of the compile's 280 s so, on one core with the others idle. Now it
# goes on with the next instruction to be looked at in the order of their addresses, and from the top when none is left:
# what flows together has flowed together, but for the loops, before what follows is looked at.
# Every instruction is still looked at last with the types that are left in the end, so that what is found is the same;
# only the types on the way there differ (and with them which dependencies the vdex notes).
patch('runtime/verifier/method_verifier.cc', [
    ('sweep', '''    /* we're still okay if branch_target is zero */
    *start_guess = work_insn_idx_ + branch_target;
  }

  DCHECK_LT(*start_guess, code_item_accessor_.InsnsSizeInCodeUnits());
  DCHECK(GetInstructionFlags(*start_guess).IsOpcode());
''', '''    // MEGLER: sweep -- on to what is next by address: the target has its turn.
    *start_guess = work_insn_idx_ + inst->SizeInCodeUnits();
  }
''', 'replace'),
])

# Each of the compiler's stages -- classes resolved, verified, initialized, compiled -- went over an app's DEX files one
# after the other, and at the end of each file all threads waited for the last of its classes: 23 files and 4 stages are
# 92 waits in Instagram 453, each as long as the longest method that happened to come last. A stage now goes over the
# classes of all files in one walk, in the same order, and waits once. The boot image's stages before the compiler
# itself stay as they were: its content depends on their order.
patch('compiler/driver/compiler_driver.cc', [
    ('onewalkincludes', '''#include <unordered_set>
#include <vector>
''', '''#include <algorithm>  // MEGLER: onewalkincludes
#include <deque>
#include <mutex>
''', 'before'),
    ('onewalkdeclared', '''void CompilerDriver::Resolve(jobject class_loader,
''', '''// MEGLER: onewalkdeclared -- the stages over the classes of all DEX files, below, next to their visitors.
static void MeglerResolveClasses(CompilerDriver* driver,
                                 jobject class_loader,
                                 const std::vector<const DexFile*>& dex_files,
                                 ThreadPool* thread_pool,
                                 size_t thread_count) REQUIRES(!Locks::mutator_lock_);
static void MeglerVerifyClasses(CompilerDriver* driver,
                                jobject class_loader,
                                const std::vector<const DexFile*>& dex_files,
                                ThreadPool* thread_pool,
                                size_t thread_count) REQUIRES(!Locks::mutator_lock_);
static void MeglerInitializeClasses(CompilerDriver* driver,
                                    jobject class_loader,
                                    const std::vector<const DexFile*>& dex_files,
                                    ThreadPool* thread_pool,
                                    size_t thread_count) REQUIRES(!Locks::mutator_lock_);

''', 'before'),
    ('onewalkhelper', '''// A fast version of SkipClass above if the class pointer is available
''', '''// MEGLER: onewalkhelper -- fn(which DEX file, which of its classes) for the classes of all files, shared among threads.
template <typename Fn>
static void MeglerForAllClasses(CompilerDriver* driver,
                                jobject class_loader,
                                const std::vector<const DexFile*>& dex_files,
                                ThreadPool* thread_pool,
                                size_t thread_count,
                                Fn fn) REQUIRES(!*Locks::mutator_lock_) {
  std::vector<size_t> ends;
  size_t count = 0u;
  for (const DexFile* dex_file : dex_files) {
    CHECK(dex_file != nullptr);
    count += dex_file->NumClassDefs();
    ends.push_back(count);
  }
  ParallelCompilationManager all(Runtime::Current()->GetClassLinker(),
                                 class_loader,
                                 driver,
                                 /* dex_file */ nullptr,
                                 dex_files,
                                 thread_pool);
  all.ForAllLambda(0u, count, [&ends, &fn](size_t index) {
    const size_t file = std::upper_bound(ends.begin(), ends.end(), index) - ends.begin();
    fn(file, index - (file == 0u ? 0u : ends[file - 1u]));
  }, thread_count);
}

// The same with a visitor for each DEX file, made with its manager and `args`.
template <typename Visitor, typename... Args>
static void MeglerVisitAllClasses(CompilerDriver* driver,
                                  jobject class_loader,
                                  const std::vector<const DexFile*>& dex_files,
                                  ThreadPool* thread_pool,
                                  size_t thread_count,
                                  Args... args) REQUIRES(!*Locks::mutator_lock_) {
  std::deque<ParallelCompilationManager> managers;
  std::deque<Visitor> visitors;
  for (const DexFile* dex_file : dex_files) {
    managers.emplace_back(Runtime::Current()->GetClassLinker(),
                          class_loader,
                          driver,
                          dex_file,
                          dex_files,
                          thread_pool);
    visitors.emplace_back(&managers.back(), args...);
  }
  MeglerForAllClasses(driver, class_loader, dex_files, thread_pool, thread_count,
                      [&visitors](size_t file, size_t class_def_index) {
                        visitors[file].Visit(class_def_index);
                      });
}

''', 'before'),
    ('onewalkresolve', '''  size_t resolve_thread_count = force_determinism ? 1U : parallel_thread_count_;

''', '''  if (!GetCompilerOptions().IsBootImage()) {  // MEGLER: onewalkresolve
    TimingLogger::ScopedTiming t("Resolve MethodsAndFields", timings);
    MeglerResolveClasses(
        this, class_loader, dex_files, resolve_thread_pool, resolve_thread_count);
    return;
  }

''', 'after'),
    ('walkerresolve', '''void CompilerDriver::ResolveDexFile(jobject class_loader,
''', '''// MEGLER: walkerresolve
static void MeglerResolveClasses(CompilerDriver* driver,
                                 jobject class_loader,
                                 const std::vector<const DexFile*>& dex_files,
                                 ThreadPool* thread_pool,
                                 size_t thread_count) {
  MeglerVisitAllClasses<ResolveClassFieldsAndMethodsVisitor>(
      driver, class_loader, dex_files, thread_pool, thread_count);
}

''', 'before'),
    ('onewalkverify', '''  size_t verify_thread_count = force_determinism ? 1U : parallel_thread_count_;
  for (const DexFile* dex_file : dex_files) {
    CHECK(dex_file != nullptr);
    VerifyDexFile(jclass_loader,
                  *dex_file,
                  dex_files,
                  verify_thread_pool,
                  verify_thread_count,
                  timings);
  }
''', '''  size_t verify_thread_count = force_determinism ? 1U : parallel_thread_count_;
  if (!GetCompilerOptions().IsBootImage()) {  // MEGLER: onewalkverify
    TimingLogger::ScopedTiming t("Verify Dex File", timings);
    MeglerVerifyClasses(this, jclass_loader, dex_files, verify_thread_pool, verify_thread_count);
  } else {
    for (const DexFile* dex_file : dex_files) {
      CHECK(dex_file != nullptr);
      VerifyDexFile(jclass_loader,
                    *dex_file,
                    dex_files,
                    verify_thread_pool,
                    verify_thread_count,
                    timings);
    }
  }
''', 'replace'),
    ('walkerverify', '''void CompilerDriver::VerifyDexFile(jobject class_loader,
''', '''// MEGLER: walkerverify
static void MeglerVerifyClasses(CompilerDriver* driver,
                                jobject class_loader,
                                const std::vector<const DexFile*>& dex_files,
                                ThreadPool* thread_pool,
                                size_t thread_count) {
  const CompilerOptions& options = driver->GetCompilerOptions();
  const verifier::HardFailLogMode log_level =
      options.AbortOnHardVerifierFailure() || options.AbortOnSoftVerifierFailure()
          ? verifier::HardFailLogMode::kLogInternalFatal
          : verifier::HardFailLogMode::kLogWarning;
  MeglerVisitAllClasses<VerifyClassVisitor>(
      driver, class_loader, dex_files, thread_pool, thread_count, log_level);
}

''', 'before'),
    ('onewalkinitialize', '''                                       TimingLogger* timings) {
  for (size_t i = 0; i != dex_files.size(); ++i) {
    const DexFile* dex_file = dex_files[i];
    CHECK(dex_file != nullptr);
    InitializeClasses(class_loader, *dex_file, dex_files, timings);
  }
''', '''                                       TimingLogger* timings) {
  if (!GetCompilerOptions().IsBootImage() &&
      !GetCompilerOptions().IsAppImage()) {  // MEGLER: onewalkinitialize
    TimingLogger::ScopedTiming t("InitializeNoClinit", timings);
    const bool force_determinism = GetCompilerOptions().IsForceDeterminism();
    MeglerInitializeClasses(this,
                            class_loader,
                            dex_files,
                            (force_determinism ? single_thread_pool_ : parallel_thread_pool_).get(),
                            force_determinism ? 1u : parallel_thread_count_);
    return;
  }
  for (size_t i = 0; i != dex_files.size(); ++i) {
    const DexFile* dex_file = dex_files[i];
    CHECK(dex_file != nullptr);
    InitializeClasses(class_loader, *dex_file, dex_files, timings);
  }
''', 'replace'),
    ('walkerinitialize', '''void CompilerDriver::InitializeClasses(jobject jni_class_loader,
''', '''// MEGLER: walkerinitialize
static void MeglerInitializeClasses(CompilerDriver* driver,
                                    jobject class_loader,
                                    const std::vector<const DexFile*>& dex_files,
                                    ThreadPool* thread_pool,
                                    size_t thread_count) {
  MeglerVisitAllClasses<InitializeClassVisitor>(
      driver, class_loader, dex_files, thread_pool, thread_count);
}

''', 'before'),
    ('walkercompile', '''template <typename CompileFn>
static void CompileDexFile(CompilerDriver* driver,
                           jobject class_loader,
                           const DexFile& dex_file,
                           const std::vector<const DexFile*>& dex_files,
                           ThreadPool* thread_pool,
                           size_t thread_count,
                           TimingLogger* timings,
                           const char* timing_name,
                           CompileFn compile_fn) {
''', '''// MEGLER: walkercompile -- all the DEX files in one walk; file_done() after the last class of each.
template <typename CompileFn, typename DoneFn>
static void CompileDexFiles(CompilerDriver* driver,
                            jobject class_loader,
                            const std::vector<const DexFile*>& dex_files,
                            ThreadPool* thread_pool,
                            size_t thread_count,
                            TimingLogger* timings,
                            const char* timing_name,
                            CompileFn compile_fn,
                            DoneFn file_done) {
''', 'replace'),
    ('onewalkcontext', '''                                     driver,
                                     &dex_file,
                                     dex_files,
                                     thread_pool);

  auto compile = [&context, &compile_fn](size_t class_def_index) {
    ScopedTrace trace(__FUNCTION__);
    const DexFile& dex_file = *context.GetDexFile();
''', '''                                     driver,
                                     /* dex_file */ nullptr,  // MEGLER: onewalkcontext
                                     dex_files,
                                     thread_pool);

  auto compile = [&context, &compile_fn](const DexFile& dex_file, size_t class_def_index) {
    ScopedTrace trace(__FUNCTION__);
''', 'replace'),
    ('onewalkcompile', '''  context.ForAllLambda(0, dex_file.NumClassDefs(), compile, thread_count);
''', '''  std::deque<Atomic<size_t>> left;  // MEGLER: onewalkcompile
  for (const DexFile* dex_file : dex_files) {
    left.emplace_back(dex_file->NumClassDefs());
  }
  MeglerForAllClasses(driver, class_loader, dex_files, thread_pool, thread_count,
                      [&](size_t file, size_t class_def_index) {
                        compile(*dex_files[file], class_def_index);
                        if (left[file].FetchAndSubSequentiallyConsistent(1u) == 1u) {
                          file_done();
                        }
                      });
''', 'replace'),
    ('onewalkdriver', '''  for (const DexFile* dex_file : dex_files) {
    CHECK(dex_file != nullptr);
    CompileDexFile(this,
                   class_loader,
                   *dex_file,
                   dex_files,
                   parallel_thread_pool_.get(),
                   parallel_thread_count_,
                   timings,
                   "Compile Dex File Quick",
                   CompileMethodQuick);
    const ArenaPool* const arena_pool = Runtime::Current()->GetArenaPool();
    const size_t arena_alloc = arena_pool->GetBytesAllocated();
    max_arena_alloc_ = std::max(arena_alloc, max_arena_alloc_);
    Runtime::Current()->ReclaimArenaPoolMemory();
  }
''', '''  std::mutex reclaim_lock;  // MEGLER: onewalkdriver
  CompileDexFiles(this,
                  class_loader,
                  dex_files,
                  parallel_thread_pool_.get(),
                  parallel_thread_count_,
                  timings,
                  "Compile Dex File Quick",
                  CompileMethodQuick,
                  [this, &reclaim_lock]() {
                    std::lock_guard<std::mutex> lock(reclaim_lock);
                    const size_t arena_alloc =
                        Runtime::Current()->GetArenaPool()->GetBytesAllocated();
                    max_arena_alloc_ = std::max(arena_alloc, max_arena_alloc_);
                    Runtime::Current()->ReclaimArenaPoolMemory();
                  });
''', 'replace'),
    ('onewalkquicken', '''    for (const DexFile* dex_file : dex_files) {
      CompileDexFile(this,
                     class_loader,
                     *dex_file,
                     dex_files,
                     parallel_thread_pool_.get(),
                     parallel_thread_count_,
                     timings,
                     "Compile Dex File Dex2Dex",
                     CompileMethodDex2Dex);
    }
''', '''    CompileDexFiles(this,  // MEGLER: onewalkquicken
                    class_loader,
                    dex_files,
                    parallel_thread_pool_.get(),
                    parallel_thread_count_,
                    timings,
                    "Compile Dex File Dex2Dex",
                    CompileMethodDex2Dex,
                    []() {});
''', 'replace'),
])

# The writer of the OAT keeps where the .bss entry of each method, type and string is in maps ordered by their names, for
# the same one named by two DEX files to be one entry, and looked each reference of each compiled method up in them twice:
# some twenty comparisons of names in the DEX files every time, 10 of the last 16 s of Instagram 453's compile, on one
# core. What a DEX file's index has given once is remembered.
patch('dex2oat/linker/oat_writer.h', [
    ('bssonce', '''  // Whether boot image tables should be mapped to the .bss. This is needed for compiled
''', '''  // MEGLER: bssonce -- the offsets in the maps above by DEX file and index, each looked up once.
  class MeglerOffsets {
   public:
    template <typename Find>
    size_t Get(const DexFile* dex_file, uint32_t index, size_t count, Find find) {
      if (dex_file != last_file_) {
        auto it = by_file_.find(dex_file);
        if (it == by_file_.end()) {
          it = by_file_.Put(dex_file, std::vector<uint32_t>(count, kUnknown));
        }
        last_file_ = dex_file;
        last_ = &it->second;
      }
      uint32_t& offset = (*last_)[index];
      if (offset == kUnknown) {
        offset = dchecked_integral_cast<uint32_t>(find());
      }
      return offset;
    }

   private:
    static constexpr uint32_t kUnknown = 0xffffffffu;
    SafeMap<const DexFile*, std::vector<uint32_t>> by_file_;
    const DexFile* last_file_ = nullptr;
    std::vector<uint32_t>* last_ = nullptr;
  };

  size_t MeglerBssOffset(const MethodReference& ref) {
    return megler_bss_methods_.Get(ref.dex_file, ref.index, ref.dex_file->NumMethodIds(),
                                   [&]() { return bss_method_entries_.Get(ref); });
  }
  size_t MeglerBssOffset(const TypeReference& ref) {
    return megler_bss_types_.Get(ref.dex_file, ref.index, ref.dex_file->NumTypeIds(),
                                 [&]() { return bss_type_entries_.Get(ref); });
  }
  size_t MeglerBssOffset(const StringReference& ref) {
    return megler_bss_strings_.Get(ref.dex_file, ref.index, ref.dex_file->NumStringIds(),
                                   [&]() { return bss_string_entries_.Get(ref); });
  }

  MeglerOffsets megler_bss_methods_;
  MeglerOffsets megler_bss_types_;
  MeglerOffsets megler_bss_strings_;

''', 'before'),
])
patch('dex2oat/linker/oat_writer.cc', [
    ('bssseen', '''          AddBssReference(target_method,
                          target_method.dex_file->NumMethodIds(),
                          &writer_->bss_method_entry_references_);
          writer_->bss_method_entries_.Overwrite(target_method, /* placeholder */ 0u);
''', '''          if (AddBssReference(target_method,  // MEGLER: bssseen -- in the map already, if not the first
                              target_method.dex_file->NumMethodIds(),
                              &writer_->bss_method_entry_references_)) {
            writer_->bss_method_entries_.Overwrite(target_method, /* placeholder */ 0u);
          }
''', 'replace'),
    ('bsstypeseen', '''          AddBssReference(target_type,
                          target_type.dex_file->NumTypeIds(),
                          &writer_->bss_type_entry_references_);
          writer_->bss_type_entries_.Overwrite(target_type, /* placeholder */ 0u);
''', '''          if (AddBssReference(target_type,  // MEGLER: bsstypeseen
                              target_type.dex_file->NumTypeIds(),
                              &writer_->bss_type_entry_references_)) {
            writer_->bss_type_entries_.Overwrite(target_type, /* placeholder */ 0u);
          }
''', 'replace'),
    ('bssstringseen', '''          AddBssReference(target_string,
                          target_string.dex_file->NumStringIds(),
                          &writer_->bss_string_entry_references_);
          writer_->bss_string_entries_.Overwrite(target_string, /* placeholder */ 0u);
''', '''          if (AddBssReference(target_string,  // MEGLER: bssstringseen
                              target_string.dex_file->NumStringIds(),
                              &writer_->bss_string_entry_references_)) {
            writer_->bss_string_entries_.Overwrite(target_string, /* placeholder */ 0u);
          }
''', 'replace'),
    ('bssfirst', '''  void AddBssReference(const DexFileReference& ref,
                       size_t number_of_indexes,
                       /*inout*/ SafeMap<const DexFile*, BitVector>* references) {
''', '''  // MEGLER: bssfirst -- whether it is the first of its DEX file and index.
  bool AddBssReference(const DexFileReference& ref,
                       size_t number_of_indexes,
                       /*inout*/ SafeMap<const DexFile*, BitVector>* references) {
''', 'replace'),
    ('bssreturn', '''    refs_it->second.SetBit(ref.index);
  }
''', '''    // MEGLER: bssreturn
    const bool first = !refs_it->second.IsBitSet(ref.index);
    refs_it->second.SetBit(ref.index);
    return first;
  }
''', 'replace'),
    ('bsssizedmethod', '''          [=](uint32_t index) {
            return bss_method_entries_.Get({dex_file, index});
          });
    }
''', '''          [=](uint32_t index) {  // MEGLER: bsssizedmethod
            return MeglerBssOffset(MethodReference(dex_file, index));
          });
    }
''', 'replace'),
    ('bsswrittenmethod', '''          [=](uint32_t index) {
            return bss_method_entries_.Get({dex_file, index});
          });
      if (method_mappings_size == 0u) {
''', '''          [=](uint32_t index) {  // MEGLER: bsswrittenmethod
            return MeglerBssOffset(MethodReference(dex_file, index));
          });
      if (method_mappings_size == 0u) {
''', 'replace'),
    ('bsssizedtype', '''          [=](uint32_t index) {
            return bss_type_entries_.Get({dex_file, dex::TypeIndex(index)});
          });
    }
''', '''          [=](uint32_t index) {  // MEGLER: bsssizedtype
            return MeglerBssOffset(TypeReference(dex_file, dex::TypeIndex(index)));
          });
    }
''', 'replace'),
    ('bsswrittentype', '''          [=](uint32_t index) {
            return bss_type_entries_.Get({dex_file, dex::TypeIndex(index)});
          });
      if (type_mappings_size == 0u) {
''', '''          [=](uint32_t index) {  // MEGLER: bsswrittentype
            return MeglerBssOffset(TypeReference(dex_file, dex::TypeIndex(index)));
          });
      if (type_mappings_size == 0u) {
''', 'replace'),
    ('bsssizedstring', '''          [=](uint32_t index) {
            return bss_string_entries_.Get({dex_file, dex::StringIndex(index)});
          });
    }
''', '''          [=](uint32_t index) {  // MEGLER: bsssizedstring
            return MeglerBssOffset(StringReference(dex_file, dex::StringIndex(index)));
          });
    }
''', 'replace'),
    ('bsswrittenstring', '''          [=](uint32_t index) {
            return bss_string_entries_.Get({dex_file, dex::StringIndex(index)});
          });
      if (string_mappings_size == 0u) {
''', '''          [=](uint32_t index) {  // MEGLER: bsswrittenstring
            return MeglerBssOffset(StringReference(dex_file, dex::StringIndex(index)));
          });
      if (string_mappings_size == 0u) {
''', 'replace'),
    ('bsspatchmethod', '''writer_->bss_method_entries_.Get(patch.TargetMethod());
''', '''writer_->MeglerBssOffset(patch.TargetMethod());  // MEGLER: bsspatchmethod
''', 'replace'),
    ('bsspatchstring', '''writer_->bss_string_entries_.Get(ref);
''', '''writer_->MeglerBssOffset(ref);  // MEGLER: bsspatchstring
''', 'replace'),
    ('bsspatchtype', '''writer_->bss_type_entries_.Get(ref);
''', '''writer_->MeglerBssOffset(ref);  // MEGLER: bsspatchtype
''', 'replace'),
])

# The libraries that count what they run (MEGLER_ART_PROFILE=generate, tools/android9-art.sh, tools/android9-art/profile.cc)
# write their counts at a compile's end, and in an app every two seconds.
patch('dex2oat/dex2oat.cc', [
    ('profiledcompile', '''static dex2oat::ReturnCode Dex2oat(int argc, char** argv) {
''', '''#ifdef MEGLER_ART_PROFILE_GENERATE  // MEGLER: profiledcompile
extern "C" void MeglerWriteProfileOf_dexfile();
extern "C" void MeglerWriteProfileOf_art();
extern "C" void MeglerWriteProfileOf_dex2oat();
struct MeglerProfiled {
  ~MeglerProfiled() {
    MeglerWriteProfileOf_dexfile();
    MeglerWriteProfileOf_art();
    MeglerWriteProfileOf_dex2oat();
  }
};
#endif

static dex2oat::ReturnCode Dex2oat(int argc, char** argv) {
#ifdef MEGLER_ART_PROFILE_GENERATE
  MeglerProfiled profiled;
#endif
''', 'replace'),
])
patch('runtime/java_vm_ext.cc', [
    ('profiledapp', '''  *p_env = Thread::Current()->GetJniEnv();
  *p_vm = runtime->GetJavaVM();
  return JNI_OK;
''', '''#ifdef MEGLER_ART_PROFILE_GENERATE  // MEGLER: profiledapp
  extern void MeglerWriteProfilesWhileRunning();
  MeglerWriteProfilesWhileRunning();
#endif
''', 'before'),
])

# The verifier remembers, for the whole of a thread's compile, which class a name stands for, and within a method what a
# class, an index of a class and an index of a method gave (tools/android9-art/include/megler/verifier_memory.h, which says
# why that is safe). A dependency noted already is not looked up again: the sets it goes into would stay as they are.
patch('runtime/verifier/verifier_deps.h', [
    ('memoryinclude', '#include "handle.h"\n', '#include "megler/verifier_memory.h"  // MEGLER: memoryinclude\n', 'after'),
    ('memoryof', ''' private:
  static constexpr uint16_t kUnresolvedMarker = static_cast<uint16_t>(-1);
''', '''  // MEGLER: memoryof -- what the thread this belongs to remembers (made when first asked for).
  MeglerVerifierMemory* MeglerMemory() {
    if (megler_memory_ == nullptr) {
      megler_memory_.reset(new MeglerVerifierMemory());
    }
    return megler_memory_.get();
  }
  // The collector sees what is remembered (memoryroots, thread.cc) only while this is a thread's: what is taken off a
  // thread forgets it. Of DEX files compiled one by one each has a class loader of its own, gone with its classes before
  // the next is made -- at the same address, maybe.
  void MeglerForgetMemory() { megler_memory_.reset(); }
  void MeglerVisitRoots(RootVisitor* visitor, const RootInfo& info)
      REQUIRES_SHARED(Locks::mutator_lock_) {
    if (megler_memory_ != nullptr) {
      megler_memory_->VisitRoots(visitor, info);
    }
  }

''', 'before'),
    ('notedalready', '''    bool Equals(const DexFileDeps& rhs) const;
  };
''', '''    // MEGLER: notedalready -- true if the outcome for index `idx` of `ids` (resolved or not) was handled before.
    enum MeglerKind { kMeglerClass, kMeglerField, kMeglerMethod, kMeglerKinds };
    bool MeglerNoted(MeglerKind kind, uint32_t idx, size_t ids, bool resolved) {
      std::vector<uint8_t>& noted = megler_noted_[kind];
      if (noted.empty()) {
        noted.resize(ids / 4u + 1u);
      }
      const uint8_t bit = static_cast<uint8_t>((resolved ? 1u : 2u) << ((idx % 4u) * 2u));
      uint8_t& of = noted[idx / 4u];
      if ((of & bit) != 0u) {
        return true;
      }
      of |= bit;
      return false;
    }
    std::vector<uint8_t> megler_noted_[kMeglerKinds];

''', 'before'),
    ('memorymember', '''  // Output only signifies if we are using the verifier deps to verify or just to generate them.
  const bool output_only_;
''', '''  // MEGLER: memorymember
  std::unique_ptr<MeglerVerifierMemory> megler_memory_;
  // The DEX file dependencies were last noted for, and where: by the thread this belongs to only.
  const DexFile* megler_last_dex_file_ = nullptr;
  DexFileDeps* megler_last_deps_ = nullptr;
  DexFileDeps* MeglerDepsToNote(const DexFile& dex_file) {
    if (megler_last_dex_file_ != &dex_file) {
      megler_last_deps_ = GetDexFileDeps(dex_file);
      megler_last_dex_file_ = &dex_file;
    }
    return megler_last_deps_;
  }

''', 'before'),
])
patch('runtime/verifier/verifier_deps.cc', [
    ('stringremembered', '''      return type_id.descriptor_idx_;
    }
  }
  std::string temp;
  return GetIdFromString(dex_file, klass->GetDescriptor(&temp));
''', '''      return type_id.descriptor_idx_;
    }
    // MEGLER: stringremembered (such a class's descriptor is its DEX file's own, where it stays)
    std::string unused;
    const char* name = klass->GetDescriptor(&unused);
    MeglerVerifierMemory::Numbered* known = MeglerMemory()->OfString(&dex_file, name);
    if (known->dex_file != &dex_file || known->name != name) {
      known->string_idx = GetIdFromString(dex_file, name).index_;
      known->dex_file = &dex_file;
      known->name = name;
    }
    return dex::StringIndex(known->string_idx);
  }
  std::string temp;
  return GetIdFromString(dex_file, klass->GetDescriptor(&temp));
''', 'replace'),
    ('classnoted', '''                                      mirror::Class* klass) {
  DexFileDeps* dex_deps = GetDexFileDeps(dex_file);
  if (dex_deps == nullptr) {
    // This invocation is from verification of a dex file which is not being compiled.
    return;
  }
''', '''                                      mirror::Class* klass) {
  DexFileDeps* dex_deps = MeglerDepsToNote(dex_file);  // MEGLER: classnoted
  if (dex_deps == nullptr) {
    // This invocation is from verification of a dex file which is not being compiled.
    return;
  }
  if (dex_deps->MeglerNoted(
          DexFileDeps::kMeglerClass, type_idx.index_, dex_file.NumTypeIds(), klass != nullptr)) {
    return;
  }
''', 'replace'),
    ('fieldnoted', '''                                      ArtField* field) {
  DexFileDeps* dex_deps = GetDexFileDeps(dex_file);
  if (dex_deps == nullptr) {
    // This invocation is from verification of a dex file which is not being compiled.
    return;
  }
''', '''                                      ArtField* field) {
  DexFileDeps* dex_deps = MeglerDepsToNote(dex_file);  // MEGLER: fieldnoted
  if (dex_deps == nullptr) {
    // This invocation is from verification of a dex file which is not being compiled.
    return;
  }
  if (dex_deps->MeglerNoted(
          DexFileDeps::kMeglerField, field_idx, dex_file.NumFieldIds(), field != nullptr)) {
    return;
  }
''', 'replace'),
    ('methodnoted', '''                                       ArtMethod* method) {
  DexFileDeps* dex_deps = GetDexFileDeps(dex_file);
  if (dex_deps == nullptr) {
    // This invocation is from verification of a dex file which is not being compiled.
    return;
  }
''', '''                                       ArtMethod* method) {
  DexFileDeps* dex_deps = MeglerDepsToNote(dex_file);  // MEGLER: methodnoted
  if (dex_deps == nullptr) {
    // This invocation is from verification of a dex file which is not being compiled.
    return;
  }
  if (dex_deps->MeglerNoted(
          DexFileDeps::kMeglerMethod, method_idx, dex_file.NumMethodIds(), method != nullptr)) {
    return;
  }
''', 'replace'),
    ('assignabledeps', '''    DCHECK_EQ(is_assignable, destination->IsAssignableFrom(source));
  }

  DexFileDeps* dex_deps = GetDexFileDeps(dex_file);
''', '''    DCHECK_EQ(is_assignable, destination->IsAssignableFrom(source));
  }

  DexFileDeps* dex_deps = MeglerDepsToNote(dex_file);  // MEGLER: assignabledeps
''', 'replace'),
])
patch('runtime/verifier/reg_type_cache.h', [
    ('typememory', '''  void VisitRoots(RootVisitor* visitor, const RootInfo& root_info)
      REQUIRES_SHARED(Locks::mutator_lock_);
  static void VisitStaticRoots(RootVisitor* visitor)
''', '''  // MEGLER: typememory -- the memory of the thread that verifies ahead of time (null in a running app), and the number
  // this method has in it.
  MeglerVerifierMemory* MeglerMemory() const { return megler_memory_; }
  uint32_t MeglerMethod() const { return megler_method_; }

''', 'before'),
    ('typefromdex', ''' private:
  void FillPrimitiveAndSmallConstantTypes() REQUIRES_SHARED(Locks::mutator_lock_);
''', ''' private:
  // MEGLER: typefromdex -- FromDescriptor's answer for a descriptor of a DEX file (which stays at its address), and for
  // one made for the call.
  const RegType& MeglerFromDex(mirror::ClassLoader* loader, const char* descriptor)
      REQUIRES_SHARED(Locks::mutator_lock_);
  const RegType& MeglerFromPassing(mirror::ClassLoader* loader, const char* descriptor)
      REQUIRES_SHARED(Locks::mutator_lock_);
  MeglerVerifierMemory* megler_memory_ = nullptr;
  uint32_t megler_method_ = 0u;

  void FillPrimitiveAndSmallConstantTypes() REQUIRES_SHARED(Locks::mutator_lock_);
''', 'replace'),
    ('typememoryname', '''class MethodVerifier;
''', '''class MeglerVerifierMemory;  // MEGLER: typememoryname
''', 'before'),
])
patch('runtime/verifier/reg_type_cache.cc', [
    ('typememoryinclude', '#include "reg_type-inl.h"\n', '#include "verifier_deps.h"  // MEGLER: typememoryinclude\n', 'after'),
    ('typefromdexuse', '''  } else if (descriptor[0] == 'L' || descriptor[0] == '[') {
    return From(loader, descriptor, precise);
  } else {
    return Conflict();
  }
}
''', '''  } else if (descriptor[0] == 'L' || descriptor[0] == '[') {
    // MEGLER: typefromdexuse
    return (megler_memory_ != nullptr && !precise) ? MeglerFromDex(loader, descriptor)
                                                   : From(loader, descriptor, precise);
  } else {
    return Conflict();
  }
}

const RegType& RegTypeCache::MeglerFromPassing(mirror::ClassLoader* loader, const char* descriptor) {
  MeglerVerifierMemory* const memory = megler_memory_;
  megler_memory_ = nullptr;  // (FindClass, which From does not call, is all that would use it)
  const RegType& type = FromDescriptor(loader, descriptor, false);
  megler_memory_ = memory;
  return type;
}

const RegType& RegTypeCache::MeglerFromDex(mirror::ClassLoader* loader, const char* descriptor) {
  MeglerVerifierMemory::Named* const known = megler_memory_->OfName(loader, descriptor);
  if (known->method == megler_method_) {
    return *known->type;
  }
  // As From: first this method's types, by name.
  const StringPiece name(descriptor);
  for (size_t i = primitive_count_; i < entries_.size(); i++) {
    if (MatchDescriptor(i, name, false)) {
      known->method = megler_method_;
      known->type = entries_[i];
      return *entries_[i];
    }
  }
  mirror::Class* const klass = known->klass.Read();
  if (klass != nullptr) {
    // The class From would find: a type of it is made as it makes one.
    RegType* entry;
    if (klass->CannotBeAssignedFromOtherTypes()) {
      entry = new (&allocator_) PreciseReferenceType(klass, name, entries_.size());
    } else {
      entry = new (&allocator_) ReferenceType(klass, name, entries_.size());
    }
    known->method = megler_method_;
    known->type = entry;
    return AddEntry(entry);
  }
  const RegType& type = From(loader, descriptor, false);
  if (type.HasClass() && known->name == descriptor) {
    known->klass = GcRoot<mirror::Class>(type.GetClass());
  }
  return type;
}
''', 'replace'),
    ('findclassknown', '''const RegType* RegTypeCache::FindClass(mirror::Class* klass, bool precise) const {
  DCHECK(klass != nullptr);
''', '''const RegType* RegTypeCache::FindClass(mirror::Class* klass, bool precise) const {
  DCHECK(klass != nullptr);
  // MEGLER: findclassknown (a class a collection has moved is not at the address its type now names)
  MeglerVerifierMemory::Typed* known = nullptr;
  if (megler_memory_ != nullptr) {
    known = megler_memory_->OfClass(klass, precise);
    if (known->method == megler_method_ && known->type->GetClass() == klass) {
      return known->type;
    }
  }
''', 'replace'),
    ('findclasskeep', '''      const RegType* reg_type = pair.second;
      if (MatchingPrecisionForClass(reg_type, precise)) {
        return reg_type;
''', '''      const RegType* reg_type = pair.second;
      if (MatchingPrecisionForClass(reg_type, precise)) {
        if (known != nullptr) {  // MEGLER: findclasskeep
          known->type = reg_type;
          known->method = megler_method_;
        }
        return reg_type;
''', 'replace'),
    ('typememoryset', '''  FillPrimitiveAndSmallConstantTypes();
}

RegTypeCache::~RegTypeCache() {
''', '''  FillPrimitiveAndSmallConstantTypes();
  if (can_load_classes && Runtime::Current()->IsAotCompiler()) {  // MEGLER: typememoryset
    VerifierDeps* deps = Thread::Current()->GetVerifierDeps();
    if (deps != nullptr) {
      megler_memory_ = deps->MeglerMemory();
      megler_method_ = megler_memory_->NewMethod();
    }
  }
}

RegTypeCache::~RegTypeCache() {
''', 'replace'),
    ('componentpassing', '''    return FromDescriptor(loader, descriptor.c_str() + 1, false);
''', '''    return MeglerFromPassing(loader, descriptor.c_str() + 1);  // MEGLER: componentpassing
''', 'replace'),
    ('erroneouspassing', '''      return FromDescriptor(loader, descriptor, false);
''', '''      return MeglerFromPassing(loader, descriptor);  // MEGLER: erroneouspassing
''', 'replace'),
])
patch('runtime/verifier/method_verifier.cc', [
    ('classindexknown', '''const RegType& MethodVerifier::ResolveClass(dex::TypeIndex class_idx) {
''', '''const RegType& MethodVerifier::ResolveClass(dex::TypeIndex class_idx) {
  // MEGLER: classindexknown -- what this method has asked before without a failure has the same answer.
  const uint32_t megler_key = class_idx.index_ * 2u + (C == CheckAccess::kYes ? 1u : 0u);
  const size_t megler_failures = failures_.size();
  MeglerVerifierMemory::Typed* megler_known = nullptr;
  if (reg_types_.MeglerMemory() != nullptr) {
    megler_known = reg_types_.MeglerMemory()->OfClassIndex(megler_key);
    if (megler_known->method == reg_types_.MeglerMethod() && megler_known->key == megler_key) {
      return *megler_known->type;
    }
  }
''', 'replace'),
    ('classindexkeep', '''      Fail(VERIFY_ERROR_ACCESS_CLASS) << "(possibly) illegal class access: '"
                                      << referrer << "' -> '" << *result << "'";
    }
  }
''', '''  if (megler_known != nullptr && failures_.size() == megler_failures) {  // MEGLER: classindexkeep
    megler_known->method = reg_types_.MeglerMethod();
    megler_known->key = megler_key;
    megler_known->type = result;
  }
''', 'after'),
    ('methodindexknown', '''    uint32_t dex_method_idx, MethodType method_type) {
  const DexFile::MethodId& method_id = dex_file_->GetMethodId(dex_method_idx);
  const RegType& klass_type = ResolveClass<CheckAccess::kYes>(method_id.class_idx_);
''', '''    uint32_t dex_method_idx, MethodType method_type) {
  // MEGLER: methodindexknown -- as in ResolveClass.
  const uint32_t megler_key = dex_method_idx * 8u + static_cast<uint32_t>(method_type);
  const size_t megler_failures = failures_.size();
  MeglerVerifierMemory::Called* megler_known = nullptr;
  if (reg_types_.MeglerMemory() != nullptr) {
    megler_known = reg_types_.MeglerMemory()->OfMethodIndex(megler_key);
    if (megler_known->method == reg_types_.MeglerMethod() && megler_known->key == megler_key) {
      return megler_known->result;
    }
  }
  const DexFile::MethodId& method_id = dex_file_->GetMethodId(dex_method_idx);
  const RegType& klass_type = ResolveClass<CheckAccess::kYes>(method_id.class_idx_);
''', 'replace'),
    ('methodindexkeep', '''                     << "not found so we were expecting to fail for some reason.";
''', '''  if (megler_known != nullptr && failures_.size() == megler_failures) {  // MEGLER: methodindexkeep
    megler_known->method = reg_types_.MeglerMethod();
    megler_known->key = megler_key;
    megler_known->result = res_method;
  }
''', 'after'),
])
patch('runtime/thread.cc', [
    ('memoryrootsinclude', '#include "verifier/method_verifier.h"\n', '#include "verifier/verifier_deps.h"  // MEGLER: memoryrootsinclude\n', 'after'),
    ('memoryroots', '''    verifier->VisitRoots(visitor, RootInfo(kRootNativeStack, thread_id));
  }
''', '''  if (Runtime::Current()->IsAotCompiler() && GetVerifierDeps() != nullptr) {  // MEGLER: memoryroots
    GetVerifierDeps()->MeglerVisitRoots(visitor, RootInfo(kRootNativeStack, thread_id));
  }
''', 'after'),
])

# DEX files an APK keeps stored and aligned -- as Google Play delivers them: the Play Store, Google Play services,
# Instagram -- stay in the APK, and nothing of the quickening is written for them, neither the instructions made quicker nor
# the record of what they were (OatWriter::WriteQuickeningInfo). Android 9 quickens them all the same, in the pages it
# mapped of the APK, which go as it ends: GetDexToDexCompilationLevel means to leave them ("dex2oat will map the dex file
# read-only, and we only need to check that") and OatWriter::OpenDexFiles opens them with nothing that says so. Here each
# page so written was a copy of its own: a tenth of the threads' time in faults, 60 MB more memory for the Play Store and
# 170 MB for Instagram, and 3 to 8 s to give it all back at the end, on the HP Elite x3. Left out: what is written is the
# same.
patch('compiler/driver/compiler_driver.h', [
    ('dexstays', '''  // Set dex files associated with the oat file being compiled.
  void SetDexFilesForOatFile(const std::vector<const DexFile*>& dex_files);
''', '''  // MEGLER: dexstays -- whether the DEX files stay as they are in the APK, no copy of them written.
  void MeglerSetDexStays(bool stays) { megler_dex_stays_ = stays; }
  bool MeglerDexStays() const { return megler_dex_stays_; }

''', 'before'),
    ('memberdexstays', '''  size_t max_arena_alloc_;
''', '''  bool megler_dex_stays_ = false;  // MEGLER: memberdexstays
''', 'after'),
])
patch('compiler/driver/compiler_driver.cc', [
    ('leavedexthatstays', '''  if (dex_file.GetContainer() != nullptr && dex_file.GetContainer()->IsReadOnly()) {
''', '''  if (driver.MeglerDexStays() ||  // MEGLER: leavedexthatstays
      (dex_file.GetContainer() != nullptr && dex_file.GetContainer()->IsReadOnly())) {
''', 'replace'),
])
patch('dex2oat/linker/oat_writer.h', [
    ('writerdexstays', '''  ~OatWriter();
''', '''
  // MEGLER: writerdexstays
  bool MeglerDexStays() const { return !extract_dex_files_into_vdex_; }
''', 'after'),
])
patch('dex2oat/dex2oat.cc', [
    ('sayingdexstays', '''    driver_->SetDexFilesForOatFile(dex_files_);
''', '''    if (!IsBootImage() && !update_input_vdex_) {  // MEGLER: sayingdexstays
      bool stays = true;
      for (const std::unique_ptr<linker::OatWriter>& oat_writer : oat_writers_) {
        stays = stays && oat_writer->MeglerDexStays();
      }
      driver_->MeglerSetDexStays(stays);
    }
''', 'after'),
])

# How long each of a compile's stages took, in the line after "dex2oat took": where a phone's time goes, asked of its log.
# (A stage's own time, that of the stages within it left out; those of less than a tenth of a second not said.)
patch('dex2oat/dex2oat.cc', [
    ('stagessaid', '''                  driver_->GetMemoryUsageString(kIsDebugBuild || VLOG_IS_ON(compiler)) :
                  "");
''', '''    std::ostringstream stages;  // MEGLER: stagessaid
    TimingLogger::TimingData times(timings_->CalculateTimingData());
    for (size_t i = 0; i < timings_->GetTimings().size(); ++i) {
      const TimingLogger::Timing& timing = timings_->GetTimings()[i];
      if (!timing.IsEndTiming() && times.GetExclusiveTime(i) >= MsToNs(100)) {
        stages << (stages.tellp() > 0 ? ", " : "") << timing.GetName() << " "
               << times.GetExclusiveTime(i) / MsToNs(100) / 10.0;
      }
    }
    LOG(INFO) << "dex2oat's stages, in seconds: " << stages.str() << "; " << timings_->GetTotalNs() / MsToNs(100) / 10.0 << " in all";
''', 'after'),
])

# The analysis of heap accesses, run twice for a method (for the elimination of loads and stores, and for the scheduler),
# looked for a reference among all it had met, one by one, for each instruction that makes one: one block in eighteen of
# all that ran when Telegram was compiled. It asks by the instruction's number now, and for a reference's locations goes
# over that reference's. It gives up as soon as it is sure to: more locations than it deals with, a volatile access or a
# monitor, of which it threw all it had away at the end. And before the elimination, which leaves a method with a try
# block alone, it is not run for one.
patch('compiler/optimizing/load_store_analysis.h', [
    ('locationslist', '''// A ReferenceInfo contains additional info about a reference such as
// whether it's a singleton, returned, etc.
''', '''class HeapLocation;  // MEGLER: locationslist

''', 'before'),
    ('locationsofreference', '''  bool IsSingletonAndNonRemovable() const {
    return is_singleton_ &&
           (!is_singleton_and_not_returned_ || !is_singleton_and_not_deopt_visible_);
  }
''', '''
  // MEGLER: locationsofreference -- the heap locations of this reference, the last made first
  HeapLocation* megler_locations_ = nullptr;
''', 'after'),
    ('locationnext', '''  // Returns the definition of declaring class' dex index.
  // It's kDeclaringClassDefIndexForArrays for an array element.
''', '''  // MEGLER: locationnext -- the next location of the same reference, and this one's index in heap_locations_
  HeapLocation* megler_next_ = nullptr;
  size_t megler_index_ = 0u;

''', 'before'),
    ('refinfoinit', '''        ref_info_array_(graph->GetAllocator()->Adapter(kArenaAllocLSA)),
''', '''        ref_info_by_id_(graph->GetAllocator()->Adapter(kArenaAllocLSA)),  // MEGLER: refinfoinit
''', 'after'),
    ('refinfocleanup', '''    heap_locations_.clear();
    ref_info_array_.clear();
''', '''    ref_info_by_id_.clear();  // MEGLER: refinfocleanup
''', 'after'),
    ('refinfobyid', '''  ReferenceInfo* FindReferenceInfoOf(HInstruction* ref) const {
    for (size_t i = 0; i < ref_info_array_.size(); i++) {
      ReferenceInfo* ref_info = ref_info_array_[i];
      if (ref_info->GetReference() == ref) {
        DCHECK_EQ(i, ref_info->GetPosition());
        return ref_info;
      }
    }
    return nullptr;
  }
''', '''  ReferenceInfo* FindReferenceInfoOf(HInstruction* ref) const {
    const size_t id = static_cast<size_t>(ref->GetId());  // MEGLER: refinfobyid
    ReferenceInfo* ref_info = id < ref_info_by_id_.size() ? ref_info_by_id_[id] : nullptr;
    DCHECK(ref_info == nullptr || ref_info->GetReference() == ref);
    return ref_info;
  }
''', 'replace'),
    ('findlocationofreference', '''    for (size_t i = 0; i < heap_locations_.size(); i++) {
      HeapLocation* loc = heap_locations_[i];
      if (loc->GetReferenceInfo() == ref_info &&
          loc->GetOffset() == offset &&
          loc->GetIndex() == index &&
          loc->GetVectorLength() == vector_length &&
          loc->GetDeclaringClassDefIndex() == declaring_class_def_index) {
        return i;
      }
    }
    return kHeapLocationNotFound;
''', '''    if (ref_info == nullptr) {  // MEGLER: findlocationofreference
      return kHeapLocationNotFound;
    }
    for (HeapLocation* loc = ref_info->megler_locations_; loc != nullptr; loc = loc->megler_next_) {
      if (loc->GetOffset() == offset &&
          loc->GetIndex() == index &&
          loc->GetVectorLength() == vector_length &&
          loc->GetDeclaringClassDefIndex() == declaring_class_def_index) {
        return loc->megler_index_;
      }
    }
    return kHeapLocationNotFound;
''', 'replace'),
    ('refinfosetid', '''      ref_info = new (GetGraph()->GetAllocator()) ReferenceInfo(instruction, pos);
      ref_info_array_.push_back(ref_info);
''', '''      const size_t id = static_cast<size_t>(instruction->GetId());  // MEGLER: refinfosetid
      CHECK_LT(id, static_cast<size_t>(GetGraph()->GetCurrentInstructionId()));
      if (id >= ref_info_by_id_.size()) {
        ref_info_by_id_.resize(GetGraph()->GetCurrentInstructionId(), nullptr);
      }
      ref_info_by_id_[id] = ref_info;
''', 'after'),
    ('locationadd', '''          HeapLocation(ref_info, offset, index, vector_length, declaring_class_def_index);
''', '''      heap_loc->megler_next_ = ref_info->megler_locations_;  // MEGLER: locationadd
      heap_loc->megler_index_ = heap_locations_.size();
      ref_info->megler_locations_ = heap_loc;
''', 'after'),
    ('refinfofield', '''  ArenaVector<ReferenceInfo*> ref_info_array_;   // All references used for heap accesses.
''', '''  // MEGLER: refinfofield -- the same by the number of the instruction that makes the reference, null where there is none.
  ArenaVector<ReferenceInfo*> ref_info_by_id_;
''', 'after'),
    ('lsaforlse', '''  void Run() OVERRIDE;

  static constexpr const char* kLoadStoreAnalysisPassName = "load_store_analysis";

 private:
''', '''  void Run() OVERRIDE;

  // MEGLER: lsaforlse -- run for the pass that eliminates loads and stores alone, which leaves some methods as they are.
  void MeglerForElimination() { megler_for_elimination_ = true; }

  static constexpr const char* kLoadStoreAnalysisPassName = "load_store_analysis";

 private:
  bool megler_for_elimination_ = false;
''', 'replace'),
])
patch('compiler/optimizing/load_store_analysis.cc', [
    ('lsagivesup', '''void LoadStoreAnalysis::Run() {
  for (HBasicBlock* block : graph_->GetReversePostOrder()) {
    heap_location_collector_.VisitBasicBlock(block);
  }
''', '''void LoadStoreAnalysis::Run() {
  if (megler_for_elimination_ && (graph_->IsDebuggable() || graph_->HasTryCatch())) {
    return;  // MEGLER: lsagivesup -- LoadStoreElimination::Run() does.
  }
  for (HBasicBlock* block : graph_->GetReversePostOrder()) {
    heap_location_collector_.VisitBasicBlock(block);
    if (heap_location_collector_.GetNumberOfHeapLocations() > kMaxNumberOfHeapLocations ||
        heap_location_collector_.HasVolatile() || heap_location_collector_.HasMonitorOps()) {
      heap_location_collector_.CleanUp();  // As below, and nothing that is still to come changes it.
      return;
    }
  }
''', 'replace'),
])
patch('compiler/optimizing/optimization.cc', [
    ('lsaofthepasses', '''        opt = most_recent_lsa = new (allocator) LoadStoreAnalysis(graph, name);
''', '''        most_recent_lsa->MeglerForElimination();  // MEGLER: lsaofthepasses
''', 'after'),
])

# Value numbering: for every instruction it went over the half of the set that holds what may be killed, though most
# instructions write nothing and most sets hold nothing that what is written touches: it keeps what the set's values
# depend on, together. And for a block that needs a set of its own it went over every block visited to find one whose set
# can be used again: such sets are put by as the last block that needs them is done. (Which of them is taken does not show
# in what is compiled: a set gives the one value equal to the one asked for, however many buckets it has.)
patch('compiler/optimizing/gvn.cc', [
    ('gvndependsadd', '''    buckets_[index] = new (allocator_) Node(instruction, hash_code, buckets_[index]);
    ++num_entries_;
''', '''    if ((hash_code & 1u) == 0u) {  // MEGLER: gvndependsadd
      megler_depends_ = megler_depends_.Union(instruction->GetSideEffects());
    }
''', 'after'),
    ('gvndependskill', '''    DeleteAllImpureWhich([side_effects](Node* node) {
      return node->GetInstruction()->GetSideEffects().MayDependOn(side_effects);
    });
''', '''    // MEGLER: gvndependskill
    if (!megler_depends_.MayDependOn(side_effects)) {
      return;
    }
    SideEffects left = SideEffects::None();
    DeleteAllImpureWhich([side_effects, &left](Node* node) {
      const SideEffects effects = node->GetInstruction()->GetSideEffects();
      if (effects.MayDependOn(side_effects)) {
        return true;
      }
      left = left.Union(effects);
      return false;
    });
    megler_depends_ = left;
''', 'replace'),
    ('gvndependsclear', '''  void Clear() {
    num_entries_ = 0;
''', '''    megler_depends_ = SideEffects::None();  // MEGLER: gvndependsclear
''', 'after'),
    ('gvndependscopy', '''    num_entries_ = other.num_entries_;
''', '''    megler_depends_ = other.megler_depends_;  // MEGLER: gvndependscopy
''', 'after'),
    ('gvndependsfield', '''  // The number of entries in the set.
  size_t num_entries_;
''', '''
  // MEGLER: gvndependsfield -- of the instructions in the buckets that can be killed (the even ones), the side effects
  // together, and perhaps of some no longer there: a value that writes to none of what they depend on kills nothing.
  SideEffects megler_depends_ = SideEffects::None();
''', 'after'),
    ('gvnfreeinit', '''        sets_(graph->GetBlocks().size(), nullptr, allocator_.Adapter(kArenaAllocGvn)),
''', '''        megler_awaited_(graph->GetBlocks().size(), 0u, allocator_.Adapter(kArenaAllocGvn)),  // MEGLER: gvnfreeinit
        megler_free_(allocator_.Adapter(kArenaAllocGvn)),
''', 'after'),
    ('gvnfreedecl', '''  // Returns false if the GlobalValueNumberer has already visited all blocks
  // which may reference `block`.
  bool WillBeReferencedAgain(HBasicBlock* block) const;

  // Iterates over visited blocks and finds one which has a ValueSet such that:
  // (a) it will not be referenced in the future, and
  // (b) it can hold a copy of `reference_set` with a reasonable load factor.
  HBasicBlock* FindVisitedBlockWithRecyclableSet(HBasicBlock* block,
                                                 const ValueSet& reference_set) const;
''', '''  // MEGLER: gvnfreedecl
  // Counts, for `block` just visited, the blocks yet to be visited which may reference it, and takes it off the counts of
  // those it references: a block whose count is down to nothing will not be referenced again.
  void MeglerVisited(HBasicBlock* block);
  void MeglerNoLongerAwaits(HBasicBlock* block);

  // Finds a ValueSet of a block which will not be referenced again that can hold a copy of `reference_set` with a
  // reasonable load factor, and takes it: null when there is none.
  ValueSet* MeglerTakeFreeSet(const ValueSet& reference_set);
''', 'replace'),
    ('gvnfreefields', '''  ScopedArenaVector<ValueSet*> sets_;
''', '''
  // MEGLER: gvnfreefields -- for a visited block, how many blocks not yet visited may reference it; and the sets of those
  // that none will.
  ScopedArenaVector<uint32_t> megler_awaited_;
  ScopedArenaVector<ValueSet*> megler_free_;
''', 'after'),
    ('gvnfreetake', '''      HBasicBlock* recyclable = FindVisitedBlockWithRecyclableSet(block, *dominator_set);
      if (recyclable == nullptr) {
''', '''      set = MeglerTakeFreeSet(*dominator_set);  // MEGLER: gvnfreetake
      if (set == nullptr) {
''', 'replace'),
    ('gvnfreeuse', '''        set = FindSetFor(recyclable);
        AbandonSetFor(recyclable);
        set->PopulateFrom(*dominator_set);
''', '''        set->PopulateFrom(*dominator_set);  // MEGLER: gvnfreeuse
''', 'replace'),
    ('gvnfreevisited', '''  visited_blocks_.SetBit(block->GetBlockId());
}

bool GlobalValueNumberer::WillBeReferencedAgain(HBasicBlock* block) const {
  DCHECK(visited_blocks_.IsBitSet(block->GetBlockId()));

  for (const HBasicBlock* dominated_block : block->GetDominatedBlocks()) {
    if (!visited_blocks_.IsBitSet(dominated_block->GetBlockId())) {
      return true;
    }
  }

  for (const HBasicBlock* successor : block->GetSuccessors()) {
    if (!visited_blocks_.IsBitSet(successor->GetBlockId())) {
      return true;
    }
  }

  return false;
}

HBasicBlock* GlobalValueNumberer::FindVisitedBlockWithRecyclableSet(
    HBasicBlock* block, const ValueSet& reference_set) const {
  HBasicBlock* secondary_match = nullptr;

  for (size_t block_id : visited_blocks_.Indexes()) {
    ValueSet* current_set = sets_[block_id];
    if (current_set == nullptr) {
      // Set was already recycled.
      continue;
    }

    HBasicBlock* current_block = block->GetGraph()->GetBlocks()[block_id];

    // We test if `current_set` has enough buckets to store a copy of
    // `reference_set` with a reasonable load factor. If we find a set whose
    // number of buckets matches perfectly, we return right away. If we find one
    // that is larger, we return it if no perfectly-matching set is found.
    // Note that we defer testing WillBeReferencedAgain until all other criteria
    // have been satisfied because it might be expensive.
    if (current_set->CanHoldCopyOf(reference_set, /* exact_match */ true)) {
      if (!WillBeReferencedAgain(current_block)) {
        return current_block;
      }
    } else if (secondary_match == nullptr &&
               current_set->CanHoldCopyOf(reference_set, /* exact_match */ false)) {
      if (!WillBeReferencedAgain(current_block)) {
        secondary_match = current_block;
      }
    }
  }

  return secondary_match;
}
''', '''  visited_blocks_.SetBit(block->GetBlockId());
  MeglerVisited(block);  // MEGLER: gvnfreevisited
}

void GlobalValueNumberer::MeglerNoLongerAwaits(HBasicBlock* block) {
  const size_t id = block->GetBlockId();
  if (visited_blocks_.IsBitSet(id)) {
    DCHECK_NE(megler_awaited_[id], 0u);
    if (--megler_awaited_[id] == 0u && sets_[id] != nullptr) {
      megler_free_.push_back(sets_[id]);
      sets_[id] = nullptr;
    }
  }
}

void GlobalValueNumberer::MeglerVisited(HBasicBlock* block) {
  const size_t id = block->GetBlockId();
  uint32_t awaited = 0u;
  for (const HBasicBlock* dominated_block : block->GetDominatedBlocks()) {
    awaited += visited_blocks_.IsBitSet(dominated_block->GetBlockId()) ? 0u : 1u;
  }
  for (const HBasicBlock* successor : block->GetSuccessors()) {
    awaited += visited_blocks_.IsBitSet(successor->GetBlockId()) ? 0u : 1u;
  }
  megler_awaited_[id] = awaited;
  if (awaited == 0u && sets_[id] != nullptr) {
    megler_free_.push_back(sets_[id]);
    sets_[id] = nullptr;
  }
  if (block->GetDominator() != nullptr) {
    MeglerNoLongerAwaits(block->GetDominator());
  }
  for (HBasicBlock* predecessor : block->GetPredecessors()) {
    if (predecessor != block) {
      MeglerNoLongerAwaits(predecessor);
    }
  }
}

ValueSet* GlobalValueNumberer::MeglerTakeFreeSet(const ValueSet& reference_set) {
  size_t found = megler_free_.size();
  for (size_t i = 0u; i != megler_free_.size(); ++i) {
    if (megler_free_[i]->CanHoldCopyOf(reference_set, /* exact_match */ true)) {
      found = i;
      break;
    }
    if (found == megler_free_.size() &&
        megler_free_[i]->CanHoldCopyOf(reference_set, /* exact_match */ false)) {
      found = i;
    }
  }
  if (found == megler_free_.size()) {
    return nullptr;
  }
  ValueSet* set = megler_free_[found];
  megler_free_[found] = megler_free_.back();
  megler_free_.pop_back();
  return set;
}
''', 'replace'),
])

# The compiler's own hash sets, made anew for a method or for a block -- the scheduler's nodes, the fences' targets, the
# places of a method's registers -- began with a thousand buckets each, to be emptied, for a handful of entries. They
# begin with sixteen, and hold a power of two of them, so that where an entry goes takes no division. Those that last
# (the classes', the strings') stay as they are, for an image holds them so; and so do those of a graph's own arena, for
# the one that clones loops goes over its set in the order it lies in.
patch('libartbase/base/hash_set.h', [
    ('hashsetmin', '''  static constexpr size_t kMinBuckets = 1000;
''', '''  static constexpr size_t kMinBuckets = HashSetSizes<Alloc>::kMinBuckets;  // MEGLER: hashsetmin
''', 'replace'),
    ('hashsetsizes', '''// Low memory version of a hash set, uses less memory than std::unordered_set since elements aren't
// boxed. Uses linear probing to resolve collisions.
''', '''// MEGLER: hashsetsizes -- the least number of buckets of a set, and whether it is always a power of two: by its allocator.
template <class Alloc>
struct HashSetSizes {
  static constexpr size_t kMinBuckets = 1000;
  static constexpr bool kPowerOfTwo = false;
};

''', 'before'),
    ('hashsetindex', '''    return hash % num_buckets_;
''', '''    if (HashSetSizes<Alloc>::kPowerOfTwo) {  // MEGLER: hashsetindex
      return hash & (num_buckets_ - 1u);
    }
''', 'before'),
    ('hashsetresize', '''    if (new_size < kMinBuckets) {
      new_size = kMinBuckets;
    }
''', '''    if (HashSetSizes<Alloc>::kPowerOfTwo) {  // MEGLER: hashsetresize
      new_size = RoundUpToPowerOfTwo(new_size);
    }
''', 'after'),
])
patch('runtime/base/scoped_arena_containers.h', [
    ('scopedhashsetsizes', '''template <typename T,
          typename EmptyFn = DefaultEmptyFn<T>,
          typename HashFn = std::hash<T>,
          typename Pred = std::equal_to<T>>
using ScopedArenaHashSet = HashSet<T, EmptyFn, HashFn, Pred, ScopedArenaAllocatorAdapter<T>>;
''', '''template <typename T>  // MEGLER: scopedhashsetsizes
struct HashSetSizes<ScopedArenaAllocatorAdapter<T>> {
  static constexpr size_t kMinBuckets = 16;
  static constexpr bool kPowerOfTwo = true;
};

''', 'before'),
])

# The check of a DEX file's sections against each other looked for a class's definition among all of the file's, one by
# one: for every class that has data, for every superclass and for every interface. It is asked of a table by the type.
patch('libdexfile/dex/dex_file_verifier.h', [
    ('classdefoftype', '''  const DexFile* const dex_file_;
''', '''  // MEGLER: classdefoftype -- the file's first class definition of a type, null where it has none: by a table made when it
  // is first asked, of the definitions as they lie in the file, whatever they say.
  const DexFile::ClassDef* MeglerClassDefOf(dex::TypeIndex type_idx);
  std::vector<uint32_t> megler_class_defs_;

''', 'before'),
])
patch('libdexfile/dex/dex_file_verifier.cc', [
    ('classdeftable', '''bool DexFileVerifier::FindClassIndexAndDef(uint32_t index,
''', '''const DexFile::ClassDef* DexFileVerifier::MeglerClassDefOf(dex::TypeIndex type_idx) {
  // MEGLER: classdeftable
  const DexFile::ClassDef* class_defs =
      reinterpret_cast<const DexFile::ClassDef*>(begin_ + header_->class_defs_off_);
  if (megler_class_defs_.empty()) {
    megler_class_defs_.assign(1u << 16, 0u);  // 0: none; else the index and one. A type's index has sixteen bits.
    for (uint32_t i = header_->class_defs_size_; i != 0u; --i) {
      megler_class_defs_[class_defs[i - 1u].class_idx_.index_] = i;  // Backwards: the first of a type stays.
    }
  }
  const uint32_t found = megler_class_defs_[type_idx.index_];
  return found == 0u ? nullptr : class_defs + (found - 1u);
}

''', 'before'),
    ('classdeffound', '''  const DexFile::ClassDef* class_def_begin =
      reinterpret_cast<const DexFile::ClassDef*>(begin_ + header_->class_defs_off_);
  for (size_t i = 0; i < header_->class_defs_size_; ++i) {
    const DexFile::ClassDef* class_def = class_def_begin + i;
    if (class_def->class_idx_ == *class_type_index) {
      *output_class_def = class_def;
      return true;
    }
  }
''', '''  const DexFile::ClassDef* class_def = MeglerClassDefOf(*class_type_index);  // MEGLER: classdeffound
  if (class_def != nullptr) {
    *output_class_def = class_def;
    return true;
  }
''', 'replace'),
    ('classdefofsuper', '''      const DexFile::ClassDef* superclass_def = dex_file_->FindClassDef(item->superclass_idx_);
''', '''      const DexFile::ClassDef* superclass_def =
          MeglerClassDefOf(item->superclass_idx_);  // MEGLER: classdefofsuper
''', 'replace'),
    ('classdefofinterface', '''            dex_file_->FindClassDef(interfaces->GetTypeItem(i).type_idx_);
''', '''            MeglerClassDefOf(interfaces->GetTypeItem(i).type_idx_);  // MEGLER: classdefofinterface
''', 'replace'),
])

# The register allocator joins the parts of a value it had split at the edges between blocks: for each edge, each value
# live across it, it went from the value's first part to the one at that place. The parts lie in the order of time and
# are asked for mostly in that order: it goes on from the part it found last.
patch('compiler/optimizing/ssa_liveness_analysis.h', [
    ('siblingfield', '''  LiveInterval* next_sibling_;
''', '''
  // MEGLER: siblingfield -- the sibling GetSiblingAt() found last. Siblings do not overlap, and one split later keeps its
  // start: what lies at a place no earlier than its start is it or one after it.
  LiveInterval* megler_found_sibling_ = nullptr;
''', 'after'),
])
patch('compiler/optimizing/ssa_liveness_analysis.cc', [
    ('siblingfrom', '''LiveInterval* LiveInterval::GetSiblingAt(size_t position) {
  LiveInterval* current = this;
  while (current != nullptr && !current->IsDefinedAt(position)) {
    current = current->GetNextSibling();
  }
  return current;
}
''', '''LiveInterval* LiveInterval::GetSiblingAt(size_t position) {
  LiveInterval* current = this;
  // MEGLER: siblingfrom
  if (megler_found_sibling_ != nullptr && megler_found_sibling_->GetStart() <= position) {
    current = megler_found_sibling_;
  }
  while (current != nullptr && !current->IsDefinedAt(position)) {
    current = current->GetNextSibling();
  }
  if (current != nullptr) {
    megler_found_sibling_ = current;
  }
  return current;
}
''', 'replace'),
    # What of ShouldBeLiveForEnvironment() is of the instruction that holds the environment, asked once for it and not for
    # each register the environment names (one of the questions is a virtual call).
    ('envholderonce', '''      for (HEnvironment* environment = current->GetEnvironment();
           environment != nullptr;
           environment = environment->GetParent()) {
        // Handle environment uses. See statements (b) and (c) of the
        // SsaLivenessAnalysis.
        for (size_t i = 0, e = environment->Size(); i < e; ++i) {
          HInstruction* instruction = environment->GetInstructionAt(i);
          bool should_be_live = ShouldBeLiveForEnvironment(current, instruction);
''', '''      const bool all_live = current->HasEnvironment() &&  // MEGLER: envholderonce
          (current->IsDeoptimize() || current->CanThrowIntoCatchBlock() || graph_->IsDebuggable());
      for (HEnvironment* environment = current->GetEnvironment();
           environment != nullptr;
           environment = environment->GetParent()) {
        // Handle environment uses. See statements (b) and (c) of the
        // SsaLivenessAnalysis.
        for (size_t i = 0, e = environment->Size(); i < e; ++i) {
          HInstruction* instruction = environment->GetInstructionAt(i);
          bool should_be_live = instruction != nullptr &&
              (all_live || instruction->GetType() == DataType::Type::kReference);
          DCHECK_EQ(should_be_live, ShouldBeLiveForEnvironment(current, instruction));
''', 'replace'),
])

# A method's stack maps: the masks of the stack put in and copied a bit at a time, and the memory for the maps and for the
# code cleared a byte at a time, though the arena's is clear as it comes.
patch('compiler/optimizing/stack_map_stream.cc', [
    ('stackmaskbytes', '''    for (size_t i = 0; i < entry_size_in_bits; i++) {
      stack_mask.StoreBit(i, stack_map.sp_mask != nullptr && stack_map.sp_mask->IsBitSet(i));
    }
''', '''    // MEGLER: stackmaskbytes -- a bit vector's words lie as the mask's bytes do, and no mask has a bit after the last one.
    const size_t mask_bytes = stack_map.sp_mask == nullptr ? 0u :
        std::min<size_t>(byte_entry_size, stack_map.sp_mask->GetStorageSize() * sizeof(uint32_t));
    if (mask_bytes != 0u) {
      memcpy(stack_mask.begin(), stack_map.sp_mask->GetRawStorage(), mask_bytes);
    }
    memset(stack_mask.begin() + mask_bytes, 0, byte_entry_size - mask_bytes);
''', 'replace'),
    ('stackmaskwords', '''      for (size_t bit_index = 0; bit_index < stack_mask_bits; ++bit_index) {
        stack_mask.StoreBit(bit_index, source.LoadBit(bit_index));
      }
''', '''      for (size_t bit_index = 0; bit_index < stack_mask_bits; bit_index += 32u) {
        const size_t bits = std::min<size_t>(32u, stack_mask_bits - bit_index);  // MEGLER: stackmaskwords
        stack_mask.StoreBits(bit_index, source.LoadBits(bit_index, bits), bits);
      }
''', 'replace'),
])
patch('runtime/stack_map.h', [
    ('livemaskwords', '''    for (uint16_t i = 0; i < number_of_dex_registers; ++i) {
      region_.StoreBit(live_bit_mask_offset_in_bits + i, live_dex_registers_mask.IsBitSet(i));
    }
''', '''    for (size_t i = 0; i < number_of_dex_registers; i += 32u) {  // MEGLER: livemaskwords
      const size_t bits = std::min<size_t>(32u, number_of_dex_registers - i);
      uint32_t live = i / 32u < live_dex_registers_mask.GetStorageSize()
          ? live_dex_registers_mask.GetRawStorageWord(i / 32u)
          : 0u;
      if (bits != 32u) {
        live &= (1u << bits) - 1u;
      }
      region_.StoreBits(live_bit_mask_offset_in_bits + i, live, bits);
    }
''', 'replace'),
])
patch('compiler/optimizing/optimizing_compiler.cc', [
    ('codeofarena', '''  explicit CodeVectorAllocator(ArenaAllocator* allocator)
      : memory_(allocator->Adapter(kArenaAllocCodeBuffer)),
        size_(0) {}

  virtual uint8_t* Allocate(size_t size) {
    size_ = size;
    memory_.resize(size);
    return &memory_[0];
  }

  size_t GetSize() const { return size_; }
  const ArenaVector<uint8_t>& GetMemory() const { return memory_; }
  uint8_t* GetData() { return memory_.data(); }

 private:
  ArenaVector<uint8_t> memory_;
  size_t size_;
''', '''  explicit CodeVectorAllocator(ArenaAllocator* allocator)  // MEGLER: codeofarena
      : allocator_(allocator),
        memory_(nullptr),
        size_(0) {}

  virtual uint8_t* Allocate(size_t size) {
    size_ = size;
    memory_ = allocator_->AllocArray<uint8_t>(size, kArenaAllocCodeBuffer);
    return memory_;
  }

  size_t GetSize() const { return size_; }
  ArrayRef<const uint8_t> GetMemory() const { return ArrayRef<const uint8_t>(memory_, size_); }
  uint8_t* GetData() { return memory_; }

 private:
  ArenaAllocator* const allocator_;
  uint8_t* memory_;
  size_t size_;
''', 'replace'),
    ('mapsofarena', '''  ArenaVector<linker::LinkerPatch> linker_patches = EmitAndSortLinkerPatches(codegen);
  ArenaVector<uint8_t> stack_map(allocator->Adapter(kArenaAllocStackMaps));
  ArenaVector<uint8_t> method_info(allocator->Adapter(kArenaAllocStackMaps));
  size_t stack_map_size = 0;
  size_t method_info_size = 0;
  codegen->ComputeStackMapAndMethodInfoSize(&stack_map_size, &method_info_size);
  stack_map.resize(stack_map_size);
  method_info.resize(method_info_size);
''', '''  ArenaVector<linker::LinkerPatch> linker_patches = EmitAndSortLinkerPatches(codegen);
  size_t stack_map_size = 0;
  size_t method_info_size = 0;
  codegen->ComputeStackMapAndMethodInfoSize(&stack_map_size, &method_info_size);
  // MEGLER: mapsofarena
  ArrayRef<uint8_t> stack_map(
      allocator->AllocArray<uint8_t>(stack_map_size, kArenaAllocStackMaps), stack_map_size);
  ArrayRef<uint8_t> method_info(
      allocator->AllocArray<uint8_t>(method_info_size, kArenaAllocStackMaps), method_info_size);
''', 'replace'),
])
# All that is compiled is in the swap file's mappings, where there is one, and at a compile's end each method's was given back
# there one by one, into sets of what is free, with every method that was only quickened: 506,000 of Spotify's, 4 s of 25 on
# the HP Elite x3. dex2oat as a program ends without that; inside a process the mappings go as they were made, all at once.
patch('compiler/utils/swap_space.h', [
    ('swapmapped', '''  mutable Mutex lock_ DEFAULT_MUTEX_ACQUIRED_AFTER;
  DISALLOW_COPY_AND_ASSIGN(SwapSpace);
''', '''  std::vector<SpaceChunk> megler_mapped_ GUARDED_BY(lock_);  // MEGLER: swapmapped -- each mapping, as it was made.

''', 'before'),
])
patch('compiler/utils/swap_space.cc', [
    ('swapmappingkept', '''  SpaceChunk new_chunk = {ptr, next_part};
''', '''  megler_mapped_.push_back(new_chunk);  // MEGLER: swapmappingkept
''', 'after'),
    ('swapunmapped', '''  // Unmap all mmapped chunks. Nothing should be allocated anymore at
  // this point, so there should be only full size chunks in free_by_start_.
  for (const SpaceChunk& chunk : free_by_start_) {
''', '''  // MEGLER: swapunmapped -- whatever is still in them (compiled_method_storage.cc, "leftinswap").
  for (const SpaceChunk& chunk : megler_mapped_) {
''', 'replace'),
])
patch('compiler/driver/compiled_method_storage.h', [
    ('storageinswap', '''  SwapAllocator<void> GetSwapSpaceAllocator() {
''', '''  // MEGLER: storageinswap -- whether all of it goes with the swap file's mappings, and nothing by itself.
  bool MeglerInSwap() const { return swap_space_ != nullptr; }

''', 'before'),
])
patch('compiler/driver/compiled_method_storage.cc', [
    ('leftinswap', '''  void Destroy(const LengthPrefixedArray<T>* array) {
    ReleaseArray(swap_space_, array);
  }
''', '''  void Destroy(const LengthPrefixedArray<T>* array) {
    if (swap_space_ == nullptr) {  // MEGLER: leftinswap -- as the set goes, right before the swap file's mappings.
      ReleaseArray(swap_space_, array);
    }
  }
''', 'replace'),
])
patch('compiler/driver/compiler_driver.cc', [
    ('methodsinswap', '''  compiled_methods_.Visit([this](const DexFileReference& ref ATTRIBUTE_UNUSED,
                                 CompiledMethod* method) {
    if (method != nullptr) {
      CompiledMethod::ReleaseSwapAllocatedCompiledMethod(this, method);
    }
  });
''', '''  if (!compiled_method_storage_.MeglerInSwap()) {  // MEGLER: methodsinswap
    compiled_methods_.Visit([this](const DexFileReference& ref ATTRIBUTE_UNUSED,
                                   CompiledMethod* method) {
      if (method != nullptr) {
        CompiledMethod::ReleaseSwapAllocatedCompiledMethod(this, method);
      }
    });
  }
''', 'replace'),
])
# One word for the verifier's nothing: 12 bytes made and thrown away for each of an app's methods, of 503,000 of Spotify's 506,000.
patch('compiler/dex/verified_method.h', [
    ('onefornothing', '''  const SafeCastSet* GetSafeCastSet() const {
''', '''  // MEGLER: onefornothing -- what there is to say of nearly every method, which is nothing: one for all of them, for good.
  static const VerifiedMethod* MeglerNothing();
  struct MeglerDelete {
    void operator()(const VerifiedMethod* method) const {
      if (method != MeglerNothing()) {
        delete method;
      }
    }
  };

''', 'before'),
])
patch('compiler/dex/verified_method.cc', [
    ('nothingmade', '''const VerifiedMethod* VerifiedMethod::Create(verifier::MethodVerifier* method_verifier) {
  DCHECK(Runtime::Current()->IsAotCompiler());
''', '''const VerifiedMethod* VerifiedMethod::MeglerNothing() {  // MEGLER: nothingmade
  static const VerifiedMethod* const nothing =
      new VerifiedMethod(/* encountered_error_types */ 0u, /* has_runtime_throw */ false);
  return nothing;
}

const VerifiedMethod* VerifiedMethod::Create(verifier::MethodVerifier* method_verifier) {
  DCHECK(Runtime::Current()->IsAotCompiler());
  if (method_verifier->GetEncounteredFailureTypes() == 0u && !method_verifier->HasInstructionThatWillThrow() &&
      !method_verifier->HasCheckCasts()) {
    return MeglerNothing();
  }
''', 'replace'),
])
patch('compiler/dex/verification_results.cc', [
    ('nothingleft', '''  STLDeleteValues(&verified_methods_);
  atomic_verified_methods_.Visit([](const DexFileReference& ref ATTRIBUTE_UNUSED,
                                    const VerifiedMethod* method) {
    delete method;
  });
''', '''  for (const auto& entry : verified_methods_) {  // MEGLER: nothingleft
    VerifiedMethod::MeglerDelete()(entry.second);
  }
  verified_methods_.clear();
  atomic_verified_methods_.Visit([](const DexFileReference& ref ATTRIBUTE_UNUSED,
                                    const VerifiedMethod* method) {
    VerifiedMethod::MeglerDelete()(method);
  });
''', 'replace'),
    ('nothingkept', '''  std::unique_ptr<const VerifiedMethod> verified_method(VerifiedMethod::Create(method_verifier));
''', '''  std::unique_ptr<const VerifiedMethod, VerifiedMethod::MeglerDelete> verified_method(  // MEGLER: nothingkept
      VerifiedMethod::Create(method_verifier));
''', 'replace'),
    ('nothingtwice', '''      CHECK_NE(verified_method.get(), existing);
''', '''      CHECK(verified_method.get() != existing || existing == VerifiedMethod::MeglerNothing());  // MEGLER: nothingtwice
''', 'replace'),
    ('nothingcreated', '''  std::unique_ptr<VerifiedMethod> verified_method = std::make_unique<VerifiedMethod>(
      /* encountered_error_types */ 0, /* has_runtime_throw */ false);
''', '''  if (megler_count == 0u) {  // MEGLER: nothingcreated
    atomic_verified_methods_.Insert(ref, /*expected*/ nullptr, VerifiedMethod::MeglerNothing());
    return;
  }
''', 'before'),
])
# What dex2oat writes went to the disk at every step: after each DEX file it took out of the APK, after each part of the OAT
# file and of the vdex -- three dozen times for Spotify, waited for each time. The files are flushed once, as they are closed;
# until then Windows writes behind.
patch('compiler/linker/file_output_stream.cc', [
    ('streamnotsynced', '''bool FileOutputStream::Flush() {
  return file_->Flush() == 0;
}
''', '''bool FileOutputStream::Flush() {
  return true;  // MEGLER: streamnotsynced -- the file has it all, and so have its views; the disk, once it is closed.
}
''', 'replace'),
])
# What dex2oat wrote as an app's OAT file it reads back whole, to say of each method whether the file gives its code as it was made (include/megler/compiled_before.h): Play
# Store's 48 MB were not in a BlackBerry Leap's memory any more by then, and took 3 to 12 s to come from its flash. Where there is the room (--megler-in-memory) they are kept.
patch('compiler/linker/file_output_stream.h', [
    ('streamkeeper', '''}  // namespace linker
''', '''// MEGLER: streamkeeper -- what is written of one file, kept in memory as well for who is to read it back.
class MeglerWritten {
 public:
  static constexpr size_t kPiece = 1024u * 1024u;

  // From now on, of this file alone.
  static void Keep(const File* file);
  // What was written of it, `size` bytes in pieces of kPiece, null where nothing was. Nothing more is kept.
  static std::vector<std::unique_ptr<uint8_t[]>> Take(size_t* size);

 private:
  static void Wrote(size_t at, const void* buffer, size_t byte_count);

  static const File* file_;
  static std::vector<std::unique_ptr<uint8_t[]>> pieces_;
  static size_t size_;
  friend class FileOutputStream;
};

''', 'before'),
    ('streamkeeperneeds', '''#include "base/os.h"
''', '''#include <memory>  // MEGLER: streamkeeperneeds
#include <vector>

''', 'before'),
])
patch('compiler/linker/file_output_stream.cc', [
    ('streamkept', '''bool FileOutputStream::WriteFully(const void* buffer, size_t byte_count) {
''', '''const File* MeglerWritten::file_ = nullptr;  // MEGLER: streamkept
std::vector<std::unique_ptr<uint8_t[]>> MeglerWritten::pieces_;
size_t MeglerWritten::size_ = 0u;

void MeglerWritten::Keep(const File* file) {
  pieces_.clear();
  size_ = 0u;
  file_ = file;
}

std::vector<std::unique_ptr<uint8_t[]>> MeglerWritten::Take(size_t* size) {
  std::vector<std::unique_ptr<uint8_t[]>> pieces = std::move(pieces_);
  *size = size_;
  Keep(nullptr);
  return pieces;
}

void MeglerWritten::Wrote(size_t at, const void* buffer, size_t byte_count) {
  const uint8_t* from = static_cast<const uint8_t*>(buffer);
  size_ = std::max(size_, at + byte_count);
  while (byte_count != 0u) {
    const size_t piece = at / kPiece, begin = at % kPiece, count = std::min(kPiece - begin, byte_count);
    if (piece >= pieces_.size()) {
      pieces_.resize(piece + 1u);
    }
    if (pieces_[piece] == nullptr) {
      pieces_[piece].reset(new uint8_t[kPiece]());
    }
    memcpy(pieces_[piece].get() + begin, from, count);
    at += count;
    from += count;
    byte_count -= count;
  }
}

''', 'before'),
    ('streamcopied', '''  return file_->WriteFully(buffer, byte_count);
''', '''  if (file_ == MeglerWritten::file_) {  // MEGLER: streamcopied
    MeglerWritten::Wrote(lseek(file_->Fd(), 0, SEEK_CUR), buffer, byte_count);
  }
''', 'before'),
    ('streamkeptneeds', '''#include <sys/types.h>
''', '''#include <string.h>  // MEGLER: streamkeptneeds
#include <algorithm>
''', 'before'),
])
patch('dex2oat/dex2oat.cc', [
    ('outputkept', '''    for (const std::unique_ptr<File>& oat_file : oat_files_) {
      elf_writers_.emplace_back(linker::CreateElfWriterQuick(instruction_set_,
''', '''    linker::MeglerWritten::Keep(g_megler_compiled.in_memory && !g_megler_compiled.notes.empty() && !IsBootImage() &&  // MEGLER: outputkept
                                        oat_files_.size() == 1u ? oat_files_[0].get() : nullptr);
''', 'before'),
])
# Where dex2oat compiles nothing it goes over an app's DEX files one by one, each with class loaders of its own, let go before
# the next ones are made. Of the ones it makes for the class path, the parents, it let go none: a global reference to each
# stayed. An Android app's have no DEX files of theirs; here Megler's framework is in one, and stayed registered with the first:
# for all of an app's DEX files but the first the framework was not found, and most of their classes were left unverified, for
# each start to verify again. (Google Play services' for every app: 12 of 13 files.)
patch('runtime/class_loader_context.cc', [
    ('parentsincludes', '''#include "handle_scope-inl.h"
''', '''#include "java_vm_ext.h"  // MEGLER: parentsincludes
''', 'after'),
    ('parentsreleased', '''    current_parent = class_linker->CreateWellKnownClassLoader(
        self,
        class_path_files,
        GetClassLoaderClass(class_loader_chain_[i].type),
        current_parent);
  }
''', '''    jobject const parent = current_parent;  // MEGLER: parentsreleased -- the one made of it holds it.
    current_parent = class_linker->CreateWellKnownClassLoader(
        self,
        class_path_files,
        GetClassLoaderClass(class_loader_chain_[i].type),
        parent);
    if (parent != nullptr) {
      soa.Vm()->DeleteGlobalRef(self, parent);
    }
  }
''', 'replace'),
    ('parentreleased', '''  return class_linker->CreateWellKnownClassLoader(
      self,
      first_class_loader_classpath,
      GetClassLoaderClass(class_loader_chain_[0].type),
      current_parent);
}
''', '''  jobject const class_loader = class_linker->CreateWellKnownClassLoader(  // MEGLER: parentreleased
      self,
      first_class_loader_classpath,
      GetClassLoaderClass(class_loader_chain_[0].type),
      current_parent);
  if (current_parent != nullptr) {
    soa.Vm()->DeleteGlobalRef(self, current_parent);
  }
  return class_loader;
}
''', 'replace'),
    # (An OAT file compiled with DEX files in sight that it is not to be held to, as one of the special shared library is held to none: Megler's framework, whose files lie
    # beside each other on the class path, tools/android9-art-image.sh.)
    ('storedspecial', '''  if (special_shared_library_) {
    return OatFile::kSpecialSharedLibrary;
  }

  if (stored_context != nullptr) {
''', '''  if (special_shared_library_ || (stored_context != nullptr && stored_context->special_shared_library_)) {  // MEGLER: storedspecial
    return OatFile::kSpecialSharedLibrary;
  }

  if (stored_context != nullptr) {
''', 'replace'),
    ('contextchecked', '''                                Runtime::Current()->IsVerificationEnabled(),
                                /*verify_checksum*/ true,
''', '''                                // MEGLER: contextchecked -- Megler's framework was verified as its own code was compiled:
                                // here its checksum is enough. (It is ahead of every app, and took 0.3 s of each.)
                                Runtime::Current()->IsVerificationEnabled() &&
                                    location.compare(0, 19, "/system/megler-art/") != 0,
                                /*verify_checksum*/ true,
''', 'replace'),
])
patch('compiler/driver/compiler_driver.cc', [
    ('validatedaside', '''        ObjectLock<mirror::Class> lock(soa.Self(), h_klass);
        // Attempt to initialize allowing initialization of parent classes but still not static
        // fields.
''', '''        {  // MEGLER: validatedaside -- for the initialization alone: not for the checks after it.
        ObjectLock<mirror::Class> lock(soa.Self(), h_klass);
        // Attempt to initialize allowing initialization of parent classes but still not static
        // fields.
''', 'replace'),
    ('validatedafter', '''        // If the class still isn't initialized, at least try some checks that initialization
        // would do so they can be skipped at runtime.
''', '''        }  // MEGLER: validatedafter
''', 'before'),
])
patch('compiler/dex/dex_to_dex_compiler.cc', [
    ('sharedstd', '''#include <android-base/logging.h>
#include <android-base/stringprintf.h>
''', '''#include <algorithm>  // MEGLER: sharedstd
#include <numeric>

''', 'before'),
    ('sharedincludes', '''#include "driver/dex_compilation_unit.h"
''', '''#include "megler/parallel.h"  // MEGLER: sharedincludes
''', 'after'),
    ('sharedsorted', '''void DexToDexCompiler::SetDexFiles(const std::vector<const DexFile*>& dex_files) {
''', '''  // MEGLER: sharedsorted -- a standard DEX file has its methods' code in itself, so what two of them share is found file by
  // file, side by side, and with no hash set of all the code there is: that was 1 s of Spotify's compile on one thread.
  if (std::none_of(dex_files.begin(), dex_files.end(), [](const DexFile* dex_file) { return dex_file->IsCompactDexFile(); })) {
    std::vector<std::vector<uint32_t>> shared(dex_files.size());
    std::vector<size_t> without_code(dex_files.size());
    megler::ParallelFor(dex_files.size(), driver_->GetThreadCount(), [&](size_t index) {
      const DexFile& dex_file = *dex_files[index];
      std::vector<uint32_t> offsets;
      offsets.reserve(dex_file.NumMethodIds());
      for (size_t i = 0; i < dex_file.NumClassDefs(); ++i) {
        const uint8_t* const class_data = dex_file.GetClassData(dex_file.GetClassDef(i));
        if (class_data != nullptr) {
          ClassDataItemIterator it(dex_file, class_data);
          for (it.SkipAllFields(); it.HasNextMethod(); it.Next()) {
            offsets.push_back(it.GetMethodCodeItemOffset());
          }
        }
      }
      std::sort(offsets.begin(), offsets.end());
      for (size_t i = 1u; i < offsets.size(); ++i) {
        if (offsets[i] == offsets[i - 1u] && offsets[i] != 0u) {
          shared[index].push_back(offsets[i]);
        }
      }
      without_code[index] = std::upper_bound(offsets.begin(), offsets.end(), 0u) - offsets.begin();
    });
    for (size_t i = 0; i != dex_files.size(); ++i) {
      for (uint32_t offset : shared[i]) {
        shared_code_items_.insert(dex_files[i]->GetCodeItem(offset));
      }
    }
    if (std::accumulate(without_code.begin(), without_code.end(), static_cast<size_t>(0u)) > 1u) {
      shared_code_items_.insert(nullptr);  // (As the hash set had it.)
    }
    return;
  }
''', 'after'),
])
patch('dex2oat/linker/oat_writer.cc', [
    ('quickenincludes', '''#include "base/file_magic.h"
''', '''#include "base/hash_map.h"  // MEGLER: quickenincludes
''', 'after'),
    ('quickengathered', '''    // Map of offsets for quicken info related to method indices.
    SafeMap<const uint8_t*, uint32_t> offset_map;
''', '''    // MEGLER: quickengathered -- which methods have some is asked on all threads, a DEX file on each, and where it was written
    // is found in a hash table: Spotify has 500,000 methods, and the tree had 200,000 leaves.
    std::vector<std::vector<ArrayRef<const uint8_t>>> infos(dex_files.size());
    megler::ParallelFor(dex_files.size(), writer_->megler_threads_, [&](size_t i) {
      infos[i].resize(dex_files[i]->NumMethodIds());
      for (uint32_t method_idx = 0; method_idx != infos[i].size(); ++method_idx) {
        const CompiledMethod* const compiled_method =
            writer_->compiler_driver_->GetCompiledMethod(MethodReference(dex_files[i], method_idx));
        if (HasQuickeningInfo(compiled_method)) {
          infos[i][method_idx] = compiled_method->GetVmapTable();
        }
      }
    });
    size_t number = 0u;
    struct NoInfo {
      void MakeEmpty(std::pair<const uint8_t*, uint32_t>& item) const { item.first = nullptr; }
      bool IsEmpty(const std::pair<const uint8_t*, uint32_t>& item) const { return item.first == nullptr; }
    };
    // Map of offsets for quicken info related to method indices.
    HashMap<const uint8_t*, uint32_t, NoInfo> offset_map;
''', 'replace'),
    ('quickenasked', '''        CompiledMethod* compiled_method = writer_->compiler_driver_->GetCompiledMethod(method_ref);
        if (compiled_method != nullptr && HasQuickeningInfo(compiled_method)) {
          ArrayRef<const uint8_t> map = compiled_method->GetVmapTable();
''', '''        const ArrayRef<const uint8_t> map = infos[number][method_idx];  // MEGLER: quickenasked
        if (!map.empty()) {
''', 'replace'),
    ('quickennext', '''        offsets->push_back(offset);
      }
    }
    return true;
  }

  size_t GetNumberOfWrittenBytes() const {
    return written_bytes_;
  }

  SafeMap<const DexFile*, std::vector<uint32_t>>& GetQuickenInfoOffsetIndicies() {
''', '''        offsets->push_back(offset);
      }
      ++number;  // MEGLER: quickennext
    }
    return true;
  }

  size_t GetNumberOfWrittenBytes() const {
    return written_bytes_;
  }

  SafeMap<const DexFile*, std::vector<uint32_t>>& GetQuickenInfoOffsetIndicies() {
''', 'replace'),
    ('quickenfound', '''          auto pair = offset_map.emplace(map.data(), written_bytes_ + 1);
          offset = pair.first->second;
          // Write out the map if it's not already written.
          if (pair.second) {
''', '''          const auto known = offset_map.Find(map.data());  // MEGLER: quickenfound
          const bool written = known != offset_map.end();
          offset = written ? known->second : written_bytes_ + 1;
          // Write out the map if it's not already written.
          if (!written) {
            offset_map.Insert(std::make_pair(map.data(), offset));
''', 'replace'),
    ('tablesmade', '''        out_table_offsets_(out_table_offsets) {}

  bool VisitDexMethods(const std::vector<const DexFile*>& dex_files) {
''', '''        out_table_offsets_(out_table_offsets) {}

  size_t megler_threads = 1u;  // MEGLER: tablesmade -- the tables are made side by side, and written one after the other.

  bool VisitDexMethods(const std::vector<const DexFile*>& dex_files) {
    std::vector<std::vector<uint8_t>> tables(dex_files.size());
    megler::ParallelFor(dex_files.size(), megler_threads, [&](size_t i) {
      CompactOffsetTable::Build(quicken_info_offset_indices_->find(dex_files[i])->second, &tables[i]);
    });
    size_t number = 0u;
''', 'replace'),
    ('tablestaken', '''      const std::vector<uint32_t>* const offsets = &it->second;

      const uint32_t current_offset = start_offset_ + written_bytes_;
''', '''      const uint32_t current_offset = start_offset_ + written_bytes_;  // MEGLER: tablestaken
''', 'replace'),
    ('tableswritten', '''      std::vector<uint8_t> table_data;
      CompactOffsetTable::Build(*offsets, &table_data);
''', '''      const std::vector<uint8_t>& table_data = tables[number++];  // MEGLER: tableswritten
''', 'replace'),
    ('tablesthreads', '''    if (!table_visitor.VisitDexMethods(*dex_files_)) {
''', '''    table_visitor.megler_threads = megler_threads_;  // MEGLER: tablesthreads
''', 'before'),
    ('codeclasses', '''// Visit all methods from all classes in all dex files with the specified visitor.
bool OatWriter::VisitDexMethods(DexMethodVisitor* visitor) {
  for (const DexFile* dex_file : *dex_files_) {
    const size_t class_def_count = dex_file->NumClassDefs();
    for (size_t class_def_index = 0; class_def_index != class_def_count; ++class_def_index) {
      if (UNLIKELY(!visitor->StartClass(dex_file, class_def_index))) {
        return false;
      }
      if (MayHaveCompiledMethods()) {
''', '''// MEGLER: codeclasses -- which of an app's classes have a method with code is found once, on all threads: another's are nothing to
// any of the visitors. Of Spotify's 500,000 methods 3,000 are compiled, and each of seven passes went over all.
void OatWriter::MeglerFindCode() {
  struct Piece {
    const DexFile* dex_file;
    uint32_t begin, end;
    size_t first;
  };
  static constexpr uint32_t kPiece = 1024u;
  std::vector<Piece> pieces;
  size_t count = 0u;
  for (const DexFile* dex_file : *dex_files_) {
    for (uint32_t begin = 0u; begin < dex_file->NumClassDefs(); begin += kPiece) {
      const uint32_t end = std::min(begin + kPiece, dex_file->NumClassDefs());
      pieces.push_back(Piece { dex_file, begin, end, count });
      count += end - begin;
    }
  }
  megler_has_code_.resize(count);
  megler::ParallelFor(pieces.size(), megler_threads_, [&](size_t i) {
    const Piece& piece = pieces[i];
    for (uint32_t index = piece.begin; index != piece.end; ++index) {
      const uint8_t* const class_data = piece.dex_file->GetClassData(piece.dex_file->GetClassDef(index));
      if (class_data != nullptr) {
        ClassDataItemIterator it(*piece.dex_file, class_data);
        bool has = false;
        for (it.SkipAllFields(); it.HasNextMethod() && !has; it.Next()) {
          has = HasCompiledCode(
              compiler_driver_->GetCompiledMethod(MethodReference(piece.dex_file, it.GetMemberIndex())));
        }
        megler_has_code_[piece.first + (index - piece.begin)] = has ? 1u : 0u;
      }
    }
  });
}

// Visit all methods from all classes in all dex files with the specified visitor.
bool OatWriter::VisitDexMethods(DexMethodVisitor* visitor) {
  const bool all = HasImage() || !MayHaveCompiledMethods();
  if (!all && megler_has_code_.empty()) {
    MeglerFindCode();
  }
  size_t number = 0u;
  for (const DexFile* dex_file : *dex_files_) {
    const size_t class_def_count = dex_file->NumClassDefs();
    for (size_t class_def_index = 0; class_def_index != class_def_count; ++class_def_index) {
      if (UNLIKELY(!visitor->StartClass(dex_file, class_def_index))) {
        return false;
      }
      if (MayHaveCompiledMethods() && (all || megler_has_code_[number++] != 0u)) {
''', 'replace'),
])
patch('dex2oat/linker/oat_writer.h', [
    ('codeclassesmembers', '''  // This pointer is only non-null after InitOatCodeDexFiles succeeds.
  std::unique_ptr<OrderedMethodList> ordered_methods_;
''', '''  // MEGLER: codeclassesmembers -- of the DEX files' classes one after the other, once it is known: whether a method has code.
  void MeglerFindCode();
  std::vector<uint8_t> megler_has_code_;

''', 'before'),
])
patch('runtime/base/mutex.cc', [
    ('briefly', '''Mutex::Mutex(const char* name, LockLevel level, bool recursive)
''', '''// MEGLER: briefly -- most of ART's locks are let go of in less time than a wait in the host's kernel and the wake out of it
// take: a thread that finds one held looks at its word for about that long before it waits, as ART does since Android 11
// (WaitBrieflyFor). Compiling Spotify was 148,000 waits, half of them for the class linker's lock.
#if ART_USE_FUTEXES
template <typename Free>
static bool MeglerFreeSoon(const AtomicInteger& state, Free is_free) {
  for (uint32_t i = 1; i <= 50; ++i) {
    volatile uint32_t spun = 0;
    for (const uint32_t spins = 10 * std::min(i, 3u); spun < spins; ) {
      spun = spun + 1;
    }
    if (is_free(state.LoadRelaxed())) {
      return true;
    }
  }
  return false;
}
#endif

''', 'before'),
    ('brieflyheld', '''        // Failed to acquire, hang up.
        ScopedContentionRecorder scr(this, SafeGetTid(self), GetExclusiveOwnerTid());
        num_contenders_++;
''', '''        if (MeglerFreeSoon(state_, [](int32_t state) { return state == 0; })) {  // MEGLER: brieflyheld
          continue;
        }
''', 'before'),
    ('brieflywritten', '''      // Failed to acquire, hang up.
      ScopedContentionRecorder scr(this, SafeGetTid(self), GetExclusiveOwnerTid());
      ++num_pending_writers_;
      if (UNLIKELY(should_respond_to_empty_checkpoint_request_)) {
        self->CheckEmptyCheckpointFromMutex();
      }
      if (futex(state_.Address(), FUTEX_WAIT, cur_state, nullptr, nullptr, 0) != 0) {
''', '''      if (MeglerFreeSoon(state_, [](int32_t state) { return state == 0; })) {  // MEGLER: brieflywritten
        continue;
      }
''', 'before'),
    ('brieflyread', '''  // Owner holds it exclusively, hang up.
  ScopedContentionRecorder scr(this, SafeGetTid(self), GetExclusiveOwnerTid());
  ++num_pending_readers_;
''', '''  if (MeglerFreeSoon(state_, [](int32_t state) { return state >= 0; })) {  // MEGLER: brieflyread
    return;
  }
''', 'before'),
])
patch('compiler/linker/buffered_output_stream.h', [
    ('streambuffer', '''  static const size_t kBufferSize = 8 * KB;
''', '''  static const size_t kBufferSize = 256 * KB;  // MEGLER: streambuffer -- each is a call of the host's: 9,000 for Telegram's code.
''', 'replace'),
])
patch('dex2oat/dex2oat.cc', [
    ('outputsynced', '''        if (!FlushOutputFile(&vdex_files_[i]) || !FlushOutputFile(&oat_files_[i])) {
''', '''        // MEGLER: outputsynced -- an app's are as they are closed (CompileApp).
        if (IsImage() && (!FlushOutputFile(&vdex_files_[i]) || !FlushOutputFile(&oat_files_[i]))) {
''', 'replace'),
])
patch('compiler/driver/compiled_method_storage.cc', [
    ('copybytes', '''  std::copy(array.begin(), array.end(), array_copy->begin());
''', '''  if (sizeof(T) == 1u) {  // MEGLER: copybytes
    memcpy(static_cast<void*>(&array_copy->At(0u)), array.data(), array.size());
    return array_copy;
  }
''', 'before'),
])

# What a DEX file's names have been found to stand for is kept in tables of 1024 entries, each for all the indices that
# leave the same remainder: right for an app that runs, for a compile a loss, which asks for all that the file names, from
# several places at once: a method not there any longer was found again by its name among those of its class and of all
# that class's superclasses. dex2oat has them whole, an entry for every type, field and method of the file (8 bytes each:
# half a megabyte for 65,536 methods). Not for a boot image, which holds these tables as a running app looks into them.
patch('runtime/mirror/dex_cache.h', [
    ('dexcachewhole', '''  // Size of type dex cache. Needs to be a power of 2 for entrypoint assumptions to hold.
''', '''  // MEGLER: dexcachewhole -- whether the tables of DEX files opened from now on have an entry for every type, field and
  // method the file has: for dex2oat, in whose process no code of theirs runs (the entrypoints know the usual size).
  static void MeglerKeepWhole(bool whole = true);
  static bool MeglerWhole() { return megler_whole_; }
  static bool megler_whole_;

''', 'before'),
])
patch('runtime/mirror/dex_cache.cc', [
    ('dexcachewholeset', '''void DexCache::InitializeDexCache(Thread* self,
''', '''bool DexCache::megler_whole_ = false;  // MEGLER: dexcachewholeset

void DexCache::MeglerKeepWhole(bool whole) {
  megler_whole_ = whole;
}

''', 'before'),
    ('dexcachetypes', '''  size_t num_types = kDexCacheTypeCacheSize;
  if (dex_file->NumTypeIds() < num_types) {
''', '''  size_t num_types = kDexCacheTypeCacheSize;
  if (dex_file->NumTypeIds() < num_types || megler_whole_) {  // MEGLER: dexcachetypes
''', 'replace'),
    ('dexcachefields', '''  size_t num_fields = kDexCacheFieldCacheSize;
  if (dex_file->NumFieldIds() < num_fields) {
''', '''  size_t num_fields = kDexCacheFieldCacheSize;
  if (dex_file->NumFieldIds() < num_fields || megler_whole_) {  // MEGLER: dexcachefields
''', 'replace'),
    ('dexcachemethods', '''  size_t num_methods = kDexCacheMethodCacheSize;
  if (dex_file->NumMethodIds() < num_methods) {
''', '''  size_t num_methods = kDexCacheMethodCacheSize;
  if (dex_file->NumMethodIds() < num_methods || megler_whole_) {  // MEGLER: dexcachemethods
''', 'replace'),
])
patch('runtime/utils/dex_cache_arrays_layout-inl.h', [
    ('layouttypes', '''  size_t cache_size = mirror::DexCache::kDexCacheTypeCacheSize;
  if (num_elements < cache_size) {
''', '''  size_t cache_size = mirror::DexCache::kDexCacheTypeCacheSize;
  if (num_elements < cache_size || mirror::DexCache::MeglerWhole()) {  // MEGLER: layouttypes
''', 'replace'),
    ('layoutfields', '''  size_t cache_size = mirror::DexCache::kDexCacheFieldCacheSize;
  if (num_elements < cache_size) {
''', '''  size_t cache_size = mirror::DexCache::kDexCacheFieldCacheSize;
  if (num_elements < cache_size || mirror::DexCache::MeglerWhole()) {  // MEGLER: layoutfields
''', 'replace'),
    ('layoutmethods', '''  size_t cache_size = mirror::DexCache::kDexCacheMethodCacheSize;
  if (num_elements < cache_size) {
''', '''  size_t cache_size = mirror::DexCache::kDexCacheMethodCacheSize;
  if (num_elements < cache_size || mirror::DexCache::MeglerWhole()) {  // MEGLER: layoutmethods
''', 'replace'),
])
patch('runtime/mirror/dex_cache-inl.h', [
    ('slottype', '''  const uint32_t slot_idx = type_idx.index_ % kDexCacheTypeCacheSize;
''', '''  const uint32_t slot_idx = type_idx.index_ < NumResolvedTypes()  // MEGLER: slottype
      ? type_idx.index_ : type_idx.index_ % kDexCacheTypeCacheSize;
''', 'replace'),
    ('slotfield', '''  const uint32_t slot_idx = field_idx % kDexCacheFieldCacheSize;
''', '''  const uint32_t slot_idx = field_idx < NumResolvedFields()  // MEGLER: slotfield
      ? field_idx : field_idx % kDexCacheFieldCacheSize;
''', 'replace'),
    ('slotmethod', '''  const uint32_t slot_idx = method_idx % kDexCacheMethodCacheSize;
''', '''  const uint32_t slot_idx = method_idx < NumResolvedMethods()  // MEGLER: slotmethod
      ? method_idx : method_idx % kDexCacheMethodCacheSize;
''', 'replace'),
])
patch('dex2oat/dex2oat.cc', [
    ('includedexcache', '''#include "mirror/class_loader.h"
''', '''#include "mirror/dex_cache.h"  // MEGLER: includedexcache
''', 'after'),
    ('keepdexcacheswhole', '''    if (!IsBootImage()) {
      // When compiling an app, create the runtime early to retrieve
''', '''    if (!IsBootImage()) {
      mirror::DexCache::MeglerKeepWhole();  // MEGLER: keepdexcacheswhole
      MeglerNoMembers(false);
    }

''', 'before'),
    # An app image has them as a running app looks into them. Whole, they were 7.4 of the 11.4 MB of Play Store's and 14.6 of the 26 of Google Play services', read at each start and held by each app, and
    # art_quick_imt_conflict_trampoline, which knows the usual size alone, never found a method of a higher number: each call of an interface's by it went the long way round (artLookupResolvedMethod).
    ('dexcachesusual', '''      image_writer_.reset(new linker::ImageWriter(*driver_,
''', '''      if (IsAppImage()) {
        mirror::DexCache::MeglerKeepWhole(false);  // MEGLER: dexcachesusual
        MeglerNoMembers(true);
        ScopedObjectAccess soa(Thread::Current());
        ClassLinker* const class_linker = Runtime::Current()->GetClassLinker();
        for (const DexFile* dex_file : dex_files_) {
          ObjPtr<mirror::DexCache> dex_cache = class_linker->FindDexCache(soa.Self(), *dex_file);
          WriterMutexLock mu(soa.Self(), *Locks::dex_lock_);
          mirror::DexCache::InitializeDexCache(soa.Self(), dex_cache, dex_cache->GetLocation(), dex_file, Runtime::Current()->GetLinearAlloc(),
                                               class_linker->GetImagePointerSize());
        }
      }

''', 'before'),
])

# A class whose superclass is the framework's is refused as it is initialized where one of its methods overrides one whose
# signature names a class that is nowhere (ValidateSuperClassDescriptors: a LinkageError). On a phone the framework has all
# the classes it names; Megler's does not, for some twenty hidden methods (Resources.getCompatibilityInfo,
# ContentResolver.acquireUnstableProvider). The visitor's first try to initialize such a class left the exception pending,
# and its second ended dex2oat over that ("No pending exception expected"), so an app with one such class had no code
# compiled at all. The class is refused as it would be where it runs, and the others are compiled.
patch('compiler/driver/compiler_driver.cc', [
    ('refusedalone', '''      manager_->GetClassLinker()->EnsureInitialized(soa.Self(), klass, false, false);
''', '''      soa.Self()->ClearException();  // MEGLER: refusedalone (what refused the class, whose status says so)
''', 'after'),
    ('refusedwithparents', '''          manager_->GetClassLinker()->EnsureInitialized(soa.Self(), klass, false, true);
''', '''          soa.Self()->ClearException();  // MEGLER: refusedwithparents
''', 'after'),
])

# How far a compile is, for who waits for it (the core's mg_aot_progress, Megler's list of apps): a number in thousandths
# that libdex2oat.so lets out, counted as the stages go over the app's classes, each stage a share of the whole by what it
# takes.
patch('compiler/driver/compiler_driver.cc', [
    ('progressstages', '''// MEGLER: onewalkhelper -- ''', '''// MEGLER: progressstages -- how far this dex2oat is, in thousandths, and until where the stage under way goes.
extern "C" __attribute__((visibility("default"))) volatile uint32_t gMeglerDex2oatProgress;
volatile uint32_t gMeglerDex2oatProgress = 0u;
static uint32_t g_megler_progress_until = 0u;

enum MeglerStage { kMeglerResolves, kMeglerVerifies, kMeglerInitializes, kMeglerCompiles, kMeglerQuickens };

static void MeglerProgressStage(CompilerDriver* driver, MeglerStage stage) {
  // Where each stage ends: of an app compiled whole, by its profile, and only verified or quickened.
  static constexpr uint32_t kEnds[3][5] = {
      { 30u, 140u, 150u, 960u, 970u },
      { 60u, 400u, 420u, 930u, 940u },
      { 100u, 780u, 800u, 850u, 950u },
  };
  const CompilerFilter::Filter filter = driver->GetCompilerOptions().GetCompilerFilter();
  const size_t kind = !CompilerFilter::IsAotCompilationEnabled(filter)
      ? 2u : CompilerFilter::DependsOnProfile(filter) ? 1u : 0u;
  g_megler_progress_until = kEnds[kind][stage];
}

''', 'before'),
    ('progresscount', '''  all.ForAllLambda(0u, count, [&ends, &fn](size_t index) {
    const size_t file = std::upper_bound(ends.begin(), ends.end(), index) - ends.begin();
    fn(file, index - (file == 0u ? 0u : ends[file - 1u]));
  }, thread_count);
''', '''  const uint32_t from = gMeglerDex2oatProgress;  // MEGLER: progresscount
  const uint32_t share = std::max(g_megler_progress_until, from) - from;
  Atomic<size_t> gone_over(0u);
  all.ForAllLambda(0u, count, [&](size_t index) {
    const size_t file = std::upper_bound(ends.begin(), ends.end(), index) - ends.begin();
    fn(file, index - (file == 0u ? 0u : ends[file - 1u]));
    const size_t gone = gone_over.FetchAndAddRelaxed(1u) + 1u;
    if (gone % 32u == 0u) {
      gMeglerDex2oatProgress = from + static_cast<uint32_t>(static_cast<uint64_t>(share) * gone / count);
    }
  }, thread_count);
  gMeglerDex2oatProgress = from + share;
''', 'replace'),
    ('progressresolve', '''  MeglerVisitAllClasses<ResolveClassFieldsAndMethodsVisitor>(
''', '''  MeglerProgressStage(driver, kMeglerResolves);  // MEGLER: progressresolve
''', 'before'),
    ('progressverify', '''  MeglerVisitAllClasses<VerifyClassVisitor>(
''', '''  MeglerProgressStage(driver, kMeglerVerifies);  // MEGLER: progressverify
''', 'before'),
    ('progressinitialize', '''  MeglerVisitAllClasses<InitializeClassVisitor>(
''', '''  MeglerProgressStage(driver, kMeglerInitializes);  // MEGLER: progressinitialize
''', 'before'),
    ('progresscompile', '''  std::deque<Atomic<size_t>> left;  // MEGLER: onewalkcompile
''', '''  // MEGLER: progresscompile
  MeglerProgressStage(driver, strcmp(timing_name, "Compile Dex File Dex2Dex") == 0 ? kMeglerQuickens : kMeglerCompiles);
''', 'before'),
])

# Most attempts at inlining that fail in an app of several DEX files fail for the callee's sake, and are made again at every
# call of it: they are remembered (include/megler/inline_memo.h). And a callee that does nothing -- Object's constructor,
# which every constructor calls in the end, was a tenth of all of Telegram's 740,000 attempts -- is inlined without its graph.
patch('compiler/driver/compiler_driver.h', [
    ('memoinclude', '''#include "driver/compiled_method_storage.h"
''', '''#include "megler/inline_memo.h"  // MEGLER: memoinclude
''', 'after'),
    ('memodriver', '''  // MEGLER: dexstays -- whether the DEX files stay as they are in the APK, no copy of them written.
''', '''  // MEGLER: memodriver -- the inliner's failed attempts, remembered: null but for dex2oat over an app.
  void MeglerRememberInlining() { megler_inline_memo_.reset(new MeglerInlineMemo); }
  MeglerInlineMemo* MeglerGetInlineMemo() const { return megler_inline_memo_.get(); }

''', 'before'),
    ('memomember', '''  bool megler_dex_stays_ = false;  // MEGLER: memberdexstays
''', '''  std::unique_ptr<MeglerInlineMemo> megler_inline_memo_;  // MEGLER: memomember
''', 'after'),
])
patch('dex2oat/dex2oat.cc', [
    ('memomade', '''    if (!IsBootImage() && !update_input_vdex_) {  // MEGLER: sayingdexstays
''', '''    if (!IsBootImage()) {  // MEGLER: memomade
      driver_->MeglerRememberInlining();
    }
''', 'before'),
])
patch('compiler/optimizing/nodes.h', [
    ('memonodes', '''#include "locations.h"
#include "mirror/class.h"
''', '''#include "megler/inline_memo.h"  // MEGLER: memonodes
''', 'after'),
    ('memograph', '''  void SetArtMethod(ArtMethod* method) { art_method_ = method; }
''', '''
  // MEGLER: memograph -- where the classes are kept that the graph's builder asks about the outermost method's; or null.
  MeglerInlineMemo::Asked* MeglerGetAsked() const { return megler_asked_; }
  void MeglerSetAsked(MeglerInlineMemo::Asked* asked) { megler_asked_ = asked; }
  // Of the outermost method's graph: where it is kept what methods the calls came to that they do not name; or null.
  MeglerInlineMemo::CameTo* MeglerGetCameTo() const { return megler_came_to_; }
  void MeglerSetCameTo(MeglerInlineMemo::CameTo* came_to) { megler_came_to_ = came_to; }
''', 'after'),
    ('memoasked', '''  // List of methods that are assumed to have single implementation.
  ArenaSet<ArtMethod*> cha_single_implementation_list_;
''', '''
  MeglerInlineMemo::Asked* megler_asked_ = nullptr;  // MEGLER: memoasked
  MeglerInlineMemo::CameTo* megler_came_to_ = nullptr;
''', 'after'),
])
patch('compiler/optimizing/instruction_builder.cc', [
    ('memonote', '''static bool IsSubClass(ObjPtr<mirror::Class> to_test, ObjPtr<mirror::Class> super_class)
''', '''// MEGLER: memonote -- something depends on what the outermost method's class has to do with `klass`.
static void MeglerNoteAsked(HGraph* graph,
                            ObjPtr<mirror::Class> outermost,
                            ObjPtr<mirror::Class> klass)
    REQUIRES_SHARED(Locks::mutator_lock_) {
  MeglerInlineMemo::Asked* const asked = graph->MeglerGetAsked();
  if (asked != nullptr) {
    asked->related = asked->related || MeglerHasToDoWith(outermost, klass);
    asked->Add(klass.Ptr());
  }
}

''', 'before'),
    ('memoinitialized', '''  if (IsSubClass(GetOutermostCompilingClass(), cls.Get())) {
    return true;
  }
''', '''  ObjPtr<mirror::Class> outermost_class = GetOutermostCompilingClass();  // MEGLER: memoinitialized
  MeglerNoteAsked(graph_, outermost_class, cls.Get());
  if (IsSubClass(outermost_class, cls.Get())) {
    return true;
  }
''', 'replace'),
    ('memoloadclass', '''  // Note: `klass` must be from `handles_`.
  HLoadClass* load_class = new (allocator_) HLoadClass(
      graph_->GetCurrentMethod(),
      type_index,
      *actual_dex_file,
      klass,
      klass != nullptr && (klass.Get() == GetOutermostCompilingClass()),
''', '''  bool is_outermost_class = false;  // MEGLER: memoloadclass
  if (klass != nullptr) {
    ObjPtr<mirror::Class> outermost_class = GetOutermostCompilingClass();
    MeglerNoteAsked(graph_, outermost_class, klass.Get());
    is_outermost_class = klass.Get() == outermost_class;
  }

  // Note: `klass` must be from `handles_`.
  HLoadClass* load_class = new (allocator_) HLoadClass(
      graph_->GetCurrentMethod(),
      type_index,
      *actual_dex_file,
      klass,
      is_outermost_class,
''', 'replace'),
])
patch('compiler/optimizing/inliner.h', [
    ('memomethods', '''  // Run simple optimizations on `callee_graph`. MEGLER: inlinedoom''', '''  // MEGLER: memomethods -- TryBuildAndInlineHelper, but for a callee that does nothing, and one that is known to fail.
  bool MeglerTryBuildAndInline(HInvoke* invoke_instruction,
                               ArtMethod* resolved_method,
                               ReferenceTypeInfo receiver_type,
                               bool same_dex_file,
                               HInstruction** return_replacement)
    REQUIRES_SHARED(Locks::mutator_lock_);
  bool MeglerInlineEmpty(HInvoke* invoke_instruction, ArtMethod* resolved_method)
    REQUIRES_SHARED(Locks::mutator_lock_);
  // The class of the method being compiled; null where it is not resolved.
  ObjPtr<mirror::Class> MeglerOutermostClass() REQUIRES_SHARED(Locks::mutator_lock_);

''', 'before'),
    ('memofields', '''  bool megler_doomed_ = false;

''', '''  // MEGLER: memofields -- why the call tried last was not inlined: something that holds wherever the callee may not have an
  // environment; or, where the callers' registers fill the environment already, something that holds wherever they do.
  bool megler_for_good_ = false;
  bool megler_for_full_ = false;
  bool megler_by_cache_ = false;         // It went by an inline cache, to several targets maybe.
  bool megler_doomed_for_good_ = false;  // megler_for_good_, of the call that megler_doomed_ is for.
  // The classes asked about by the attempt whose callee's graph `graph_` is, and by the one under way; null: not kept.
  MeglerInlineMemo::Asked* megler_asked_ = nullptr;
  MeglerInlineMemo::Asked* megler_asking_ = nullptr;
  // MeglerOutermostClass's, of the inliner that has no parent.
  bool megler_outermost_known_ = false;
  Handle<mirror::Class> megler_outermost_class_;

''', 'after'),
])
patch('compiler/optimizing/inliner.cc', [
    ('memorun', '''            megler_doomed_ = true;  // The call stays, and needs an environment.
''', '''            megler_doomed_for_good_ = megler_for_good_;  // MEGLER: memorun
''', 'after'),
    ('memoinline', '''bool HInliner::TryInline(HInvoke* invoke_instruction) {
  if (invoke_instruction->IsInvokeUnresolved() ||
      invoke_instruction->IsInvokePolymorphic()) {
''', '''bool HInliner::TryInline(HInvoke* invoke_instruction) {
  megler_for_good_ = true;  // MEGLER: memoinline -- but for what TryBuildAndInline finds, and the calls of inline caches.
  megler_by_cache_ = false;
  if (invoke_instruction->IsInvokeUnresolved() ||
      invoke_instruction->IsInvokePolymorphic()) {
''', 'replace'),
    ('memocachemono', '''    case kInlineCacheMonomorphic: {
''', '''      megler_by_cache_ = true;  // MEGLER: memocachemono
''', 'after'),
    ('memocachepoly', '''    case kInlineCachePolymorphic: {
''', '''      megler_by_cache_ = true;  // MEGLER: memocachepoly
''', 'after'),
    ('memocacheend', '''  // Try using inline caches.
  return TryInlineFromInlineCache(caller_dex_file, invoke_instruction, resolved_method);
''', '''  // Try using inline caches.
  // MEGLER: memocacheend
  const bool done = TryInlineFromInlineCache(caller_dex_file, invoke_instruction, resolved_method);
  megler_for_good_ = megler_for_good_ && !megler_by_cache_;
  return done;
''', 'replace'),
    ('memorecursion', '''  if (CountRecursiveCallsOf(method) > kMaximumNumberOfRecursiveCalls) {
''', '''    megler_for_good_ = false;  // MEGLER: memorecursion
''', 'after'),
    ('memohelper', '''  if (!TryBuildAndInlineHelper(
          invoke_instruction, method, receiver_type, same_dex_file, return_replacement)) {
''', '''  // MEGLER: memohelper
  if (!MeglerTryBuildAndInline(
          invoke_instruction, method, receiver_type, same_dex_file, return_replacement)) {
''', 'replace'),
    ('memotry', '''bool HInliner::TryBuildAndInlineHelper(HInvoke* invoke_instruction,
''', '''// MEGLER: memotry
// All that the outcome of an attempt depends on, but for the outermost method's class (megler/inline_memo.h) and the
// budgets: `full` says that the environment's is used up, else that an environment is not to be had.
static MeglerInlineMemo::Key MeglerKeyOf(HInvoke* invoke,
                                         ArtMethod* callee,
                                         ReferenceTypeInfo receiver_type,
                                         const DexFile* outermost_dex_file,
                                         bool full)
    REQUIRES_SHARED(Locks::mutator_lock_) {
  const bool receiver_known = receiver_type.IsValid() && !callee->IsStatic();
  MeglerInlineMemo::Key key;
  key.AddPointer(callee);
  key.AddPointer(outermost_dex_file);
  key.Add(static_cast<uint32_t>(invoke->GetInvokeType()) | (receiver_known ? 0x100u : 0u) | (full ? 0x200u : 0u));
  for (size_t i = 0, end = invoke->GetNumberOfArguments(); i != end; ++i) {
    HInstruction* argument = invoke->InputAt(i);
    if (argument->IsNullConstant()) {
      key.Add(1u);
    } else if (argument->IsIntConstant()) {
      key.Add(2u);
      key.Add(static_cast<uint32_t>(argument->AsIntConstant()->GetValue()));
    } else if (argument->IsLongConstant()) {
      key.Add(3u);
      key.AddLong(static_cast<uint64_t>(argument->AsLongConstant()->GetValue()));
    } else if (argument->IsFloatConstant()) {
      key.Add(4u);
      key.Add(bit_cast<uint32_t, float>(argument->AsFloatConstant()->GetValue()));
    } else if (argument->IsDoubleConstant()) {
      key.Add(5u);
      key.AddLong(bit_cast<uint64_t, double>(argument->AsDoubleConstant()->GetValue()));
    } else if (argument->GetType() == DataType::Type::kReference) {
      ReferenceTypeInfo type =
          i == 0u && receiver_known ? receiver_type : argument->GetReferenceTypeInfo();
      key.Add(6u | (argument->CanBeNull() ? 0x10u : 0u) |
              (type.IsValid() ? 0x20u | (type.IsExact() ? 0x40u : 0u) : 0u));
      if (type.IsValid()) {
        key.AddPointer(type.GetTypeHandle().Get());
      }
    } else {
      key.Add(7u);
    }
  }
  return key;
}

ObjPtr<mirror::Class> HInliner::MeglerOutermostClass() {
  HInliner* outermost = this;
  while (outermost->parent_ != nullptr) {
    outermost = const_cast<HInliner*>(outermost->parent_);
  }
  if (!outermost->megler_outermost_known_) {
    ScopedObjectAccess soa(Thread::Current());
    outermost->megler_outermost_class_ = handles_->NewHandle(
        compiler_driver_->ResolveCompilingMethodsClass(soa,
                                                       outer_compilation_unit_.GetDexCache(),
                                                       outer_compilation_unit_.GetClassLoader(),
                                                       &outer_compilation_unit_));
    outermost->megler_outermost_known_ = true;
  }
  return outermost->megler_outermost_class_.Get();
}

// A callee that is but a return: the call goes, and what follows is numbered and counted as if its graph had been made: its
// parameters, each constant among the arguments once, the entry block's suspend check and goto, the return and the exit.
bool HInliner::MeglerInlineEmpty(HInvoke* invoke_instruction, ArtMethod* resolved_method) {
  CodeItemDataAccessor accessor(resolved_method->DexInstructionData());
  if (accessor.InsnsSizeInCodeUnits() != 1u ||
      accessor.InstructionAt(0u).Opcode() != Instruction::RETURN_VOID) {
    return false;
  }
  if (resolved_method->IsConstructor() && !resolved_method->IsStatic() &&
      compiler_driver_->RequiresConstructorBarrier(
          Thread::Current(),
          resolved_method->GetDexFile(),
          resolved_method->GetDeclaringClass()->GetDexClassDefIndex())) {
    return false;
  }
  const size_t number_of_arguments = invoke_instruction->GetNumberOfArguments();
  size_t made = number_of_arguments + 4u;
  for (size_t i = 0; i != number_of_arguments; ++i) {
    HInstruction* argument = invoke_instruction->InputAt(i);
    if (argument->IsConstant()) {
      size_t first = 0;
      while (invoke_instruction->InputAt(first) != argument) {
        ++first;
      }
      made += first == i ? 1u : 0u;
    }
  }
  graph_->SetCurrentInstructionId(graph_->GetCurrentInstructionId() + static_cast<int32_t>(made));
  graph_->UpdateMaximumNumberOfOutVRegs(accessor.OutsSize());
  total_number_of_instructions_ += 2u;
  UpdateInliningBudget();
  return true;
}

bool HInliner::MeglerTryBuildAndInline(HInvoke* invoke_instruction,
                                       ArtMethod* resolved_method,
                                       ReferenceTypeInfo receiver_type,
                                       bool same_dex_file,
                                       HInstruction** return_replacement) {
  MeglerInlineMemo* const memo = compiler_driver_->MeglerGetInlineMemo();
  megler_for_good_ = false;
  megler_for_full_ = false;
  megler_asking_ = nullptr;
  if (memo != nullptr && MeglerInlineEmpty(invoke_instruction, resolved_method)) {
    *return_replacement = nullptr;
    return true;
  }
  const bool no_environment = megler_no_environment_ ||
      !CanEncodeInlinedMethodInStackMap(*caller_compilation_unit_.GetDexFile(), resolved_method);
  const bool full = total_number_of_dex_registers_ >= kMaximumNumberOfCumulatedDexRegisters;
  if (memo == nullptr || (!no_environment && !full)) {
    return TryBuildAndInlineHelper(
        invoke_instruction, resolved_method, receiver_type, same_dex_file, return_replacement);
  }

  const DexFile* const dex_file = outer_compilation_unit_.GetDexFile();
  const MeglerInlineMemo::Key key =
      MeglerKeyOf(invoke_instruction, resolved_method, receiver_type, dex_file, /* full */ false);
  const MeglerInlineMemo::Key key_full =
      MeglerKeyOf(invoke_instruction, resolved_method, receiver_type, dex_file, /* full */ true);
  ObjPtr<mirror::Class> outermost_class = MeglerOutermostClass();
  auto has_to_do_with = [outermost_class](mirror::Class* klass) NO_THREAD_SAFETY_ANALYSIS {
    return MeglerHasToDoWith(outermost_class, ObjPtr<mirror::Class>(klass));
  };
  MeglerInlineMemo::Asked asked;
  MeglerInlineMemo::CameTo* const came_to = outermost_graph_->MeglerGetCameTo();
  const size_t came_to_before = came_to != nullptr ? came_to->size() : 0u;
  bool done = false;
  if (no_environment && memo->Fails(key, has_to_do_with, &asked, came_to)) {
    megler_for_good_ = true;
  } else if (!full || !memo->Fails(key_full, has_to_do_with, &asked, came_to)) {
    megler_asking_ = &asked;
    done = TryBuildAndInlineHelper(
        invoke_instruction, resolved_method, receiver_type, same_dex_file, return_replacement);
    megler_asking_ = nullptr;
    if (!done && !asked.related) {
      if (megler_for_good_ && no_environment) {
        memo->Add(key, asked, came_to, came_to_before);
      } else if (megler_for_good_ || megler_for_full_) {
        memo->Add(key_full, asked, came_to, came_to_before);
      }
    }
  }
  if (megler_asked_ != nullptr) {
    megler_asked_->Add(asked);
  }
  return done;
}

''', 'before'),
    ('memograsp', '''  callee_graph->SetArtMethod(resolved_method);

''', '''  callee_graph->MeglerSetAsked(megler_asking_);  // MEGLER: memograsp

''', 'after'),
    ('memobuild', '''  if (builder.BuildGraph() != kAnalysisSuccess) {
''', '''    megler_for_good_ = true;  // MEGLER: memobuild
''', 'after'),
    ('memoregisters', '''  if (!RegisterAllocator::CanAllocateRegistersFor(*callee_graph,
                                                  compiler_driver_->GetInstructionSet())) {
''', '''    megler_for_good_ = true;  // MEGLER: memoregisters
''', 'after'),
    ('memolook', '''  if (no_environment && MeglerHasLastingEnvironment(callee_graph)) {  // MEGLER: inlinedoomlook
''', '''    megler_for_good_ = true;  // MEGLER: memolook
''', 'after'),
    ('memofull', '''             << " will not be inlined because the outer method has reached"
             << " its environment budget limit.";
    return true;
''', '''             << " will not be inlined because the outer method has reached"
             << " its environment budget limit.";
    // MEGLER: memofull -- nor is the callee itself, with any instruction that needs one.
    for (HBasicBlock* block : callee_graph->GetReversePostOrderSkipEntryBlock()) {
      for (HInstructionIterator it(block->GetInstructions()); !it.Done(); it.Advance()) {
        if (it.Current()->NeedsEnvironment()) {
          megler_for_full_ = true;
          return false;
        }
      }
    }
    return true;
''', 'replace'),
    ('memoend', '''  inliner.megler_no_environment_ = no_environment;  // MEGLER: inlinedoomend
  inliner.Run();
''', '''  inliner.megler_no_environment_ = no_environment;  // MEGLER: inlinedoomend
  inliner.megler_asked_ = megler_asking_;  // MEGLER: memoend
  inliner.Run();
  megler_for_good_ = inliner.megler_doomed_ && inliner.megler_doomed_for_good_;
''', 'replace'),
])

# An app compiled again because Megler's framework or the boot image changed: its verification by the earlier compile's
# word, where that still holds (include/megler/verified_before.h; dex2oat's --megler-verified-before=<the earlier vdex>).
# A quarter of the time the Play Store's compile takes by its profile, a tenth of Telegram's, and nearly all of Google Play
# services', which is verified alone. What is compiled is the same with it as without, byte for byte.
patch('runtime/verifier/verifier_deps.h', [
    ('whatchangeddeclared', '''  const std::set<dex::TypeIndex>& GetUnverifiedClasses(const DexFile& dex_file) const {
''', '''  // MEGLER: whatchangeddeclared -- the indices in a DEX file of what no longer resolves as was noted.
  struct MeglerChanged {
    std::vector<uint32_t> types;
    std::vector<uint32_t> fields;
    std::vector<uint32_t> methods;
    bool all_types = false;  // Whether `types` has all there are.
  };

  // Asks what was noted for `dex_file` again, and says in `changed` what is no longer so. False where nothing can be made
  // of the notes: something is no longer assignable as it was, which does not say what of the file stood on it, or too
  // much has changed.
  bool MeglerWhatChanged(Handle<mirror::ClassLoader> class_loader,
                         const DexFile& dex_file,
                         Thread* self,
                         MeglerChanged* changed) const
      REQUIRES_SHARED(Locks::mutator_lock_)
      REQUIRES(!Locks::verifier_deps_lock_);

  // Whether it was noted for `dex_file` that the type was found on the class path, ahead of the DEX files being compiled.
  bool MeglerFoundAhead(const DexFile& dex_file, dex::TypeIndex type_idx) const;

  // Whether it was noted that it was not found at all.
  bool MeglerNotFound(const DexFile& dex_file, dex::TypeIndex type_idx) const;

  // Takes from `before` what it noted for `dex_file`, but for what changed and for which classes were not verified: those
  // are looked at again. Nothing of the file may be noted here yet.
  void MeglerTakeOver(VerifierDeps* before, const DexFile& dex_file, const MeglerChanged& changed);

''', 'before'),
])
patch('runtime/verifier/verifier_deps.cc', [
    ('allflagsnoted', '''static constexpr uint32_t kAccVdexAccessFlags =
    kAccPublic | kAccPrivate | kAccProtected | kAccStatic | kAccInterface;
''', '''static constexpr uint32_t kAccVdexAccessFlags =
    kAccPublic | kAccPrivate | kAccProtected | kAccStatic | kAccInterface |
    kAccFinal | kAccAbstract;  // MEGLER: allflagsnoted -- a field to write, a class to make one of or to extend.
''', 'replace'),
    ('whatchanged', '''bool VerifierDeps::VerifyDexFile(Handle<mirror::ClassLoader> class_loader,
''', '''// MEGLER: whatchanged -- each of `noted` asked by itself; false where too many are not what they were.
static constexpr size_t kMeglerMost = 256u;

template <typename T, typename Holds, typename IndexOf>
static bool MeglerAskEach(const std::set<T>& noted,
                          Holds holds,
                          IndexOf index_of,
                          std::vector<uint32_t>* changed) NO_THREAD_SAFETY_ANALYSIS {
  std::set<T> one;
  for (const T& entry : noted) {
    one.clear();
    one.insert(entry);
    if (!holds(one)) {
      if (changed->size() == kMeglerMost) {
        return false;
      }
      changed->push_back(index_of(entry));
    }
  }
  return true;
}

bool VerifierDeps::MeglerWhatChanged(Handle<mirror::ClassLoader> class_loader,
                                     const DexFile& dex_file,
                                     Thread* self,
                                     MeglerChanged* changed) const {
  const DexFileDeps* deps = GetDexFileDeps(dex_file);
  if (deps == nullptr) {
    return false;
  }
  ClassLinker* const class_linker = Runtime::Current()->GetClassLinker();
  for (const ClassResolution& entry : deps->classes_) {
    // (One found on the class path is to be there still: the DEX files may have one of the name themselves.)
    const dex::TypeIndex type_idx = entry.GetDexTypeIndex();
    mirror::Class* const klass =
        FindClassAndClearException(class_linker, self, dex_file.StringByTypeIdx(type_idx), class_loader);
    if (klass == nullptr ? entry.IsResolved()
                         : !IsInClassPath(klass) || entry.GetAccessFlags() != GetAccessFlags(klass)) {
      if (changed->types.size() == kMeglerMost) {
        return false;
      }
      changed->types.push_back(type_idx.index_);
    }
  }
  changed->all_types = true;
  return MeglerAskEach(
          deps->fields_,
          [&](const std::set<FieldResolution>& one) NO_THREAD_SAFETY_ANALYSIS {
            return VerifyFields(class_loader, dex_file, one, self);
          },
          [](const FieldResolution& entry) { return entry.GetDexFieldIndex(); },
          &changed->fields) &&
      MeglerAskEach(
          deps->methods_,
          [&](const std::set<MethodResolution>& one) NO_THREAD_SAFETY_ANALYSIS {
            return VerifyMethods(class_loader, dex_file, one, self);
          },
          [](const MethodResolution& entry) { return entry.GetDexMethodIndex(); },
          &changed->methods) &&
      VerifyAssignability(
          class_loader, dex_file, deps->assignable_types_, /* expected_assignability */ true, self) &&
      VerifyAssignability(
          class_loader, dex_file, deps->unassignable_types_, /* expected_assignability */ false, self);
}

bool VerifierDeps::MeglerFoundAhead(const DexFile& dex_file, dex::TypeIndex type_idx) const {
  const DexFileDeps* deps = GetDexFileDeps(dex_file);
  if (deps == nullptr) {
    return false;
  }
  auto it = deps->classes_.lower_bound(ClassResolution(type_idx, 0u));
  return it != deps->classes_.end() && it->GetDexTypeIndex() == type_idx && it->IsResolved();
}

bool VerifierDeps::MeglerNotFound(const DexFile& dex_file, dex::TypeIndex type_idx) const {
  const DexFileDeps* deps = GetDexFileDeps(dex_file);
  return deps != nullptr && deps->classes_.find(ClassResolution(type_idx, kUnresolvedMarker)) != deps->classes_.end();
}

void VerifierDeps::MeglerTakeOver(VerifierDeps* before, const DexFile& dex_file, const MeglerChanged& changed) {
  DexFileDeps* mine = GetDexFileDeps(dex_file);
  DexFileDeps* theirs = before->GetDexFileDeps(dex_file);
  CHECK(mine->strings_.empty());  // Their strings' numbers are the ones their notes have.
  mine->strings_ = std::move(theirs->strings_);
  mine->assignable_types_ = std::move(theirs->assignable_types_);
  mine->unassignable_types_ = std::move(theirs->unassignable_types_);
  mine->classes_ = std::move(theirs->classes_);
  mine->fields_ = std::move(theirs->fields_);
  mine->methods_ = std::move(theirs->methods_);
  auto among = [](const std::vector<uint32_t>& indices, uint32_t index) {
    return std::find(indices.begin(), indices.end(), index) != indices.end();
  };
  for (auto it = mine->classes_.begin(); it != mine->classes_.end(); ) {
    it = among(changed.types, it->GetDexTypeIndex().index_) ? mine->classes_.erase(it) : std::next(it);
  }
  for (auto it = mine->fields_.begin(); it != mine->fields_.end(); ) {
    it = among(changed.fields, it->GetDexFieldIndex()) ? mine->fields_.erase(it) : std::next(it);
  }
  for (auto it = mine->methods_.begin(); it != mine->methods_.end(); ) {
    it = among(changed.methods, it->GetDexMethodIndex()) ? mine->methods_.erase(it) : std::next(it);
  }
}

''', 'before'),
    ('decodeinorder', '''    DecodeTuple(in, end, &tuple);
    set->emplace(tuple);
''', '''    DecodeTuple(in, end, &tuple);
    set->emplace_hint(set->end(), tuple);  // MEGLER: decodeinorder -- as they were written.
''', 'replace'),
])
patch('runtime/compiler_callbacks.h', [
    ('askbefore', '''  virtual bool CanUseOatStatusForVerification(mirror::Class* klass ATTRIBUTE_UNUSED)
''', '''  // MEGLER: askbefore -- whether an earlier compile's verification of `klass` holds.
  virtual bool MeglerVerifiedByEarlier(mirror::Class* klass ATTRIBUTE_UNUSED)
      REQUIRES_SHARED(Locks::mutator_lock_) {
    return false;
  }

''', 'before'),
])
patch('runtime/class_linker.cc', [
    ('verifiedbyearlier', '''  bool preverified = VerifyClassUsingOatFile(dex_file, klass.Get(), oat_file_class_status);
''', '''  bool preverified = VerifyClassUsingOatFile(dex_file, klass.Get(), oat_file_class_status);
  if (!preverified && Runtime::Current()->IsAotCompiler()) {  // MEGLER: verifiedbyearlier
    preverified = Runtime::Current()->GetCompilerCallbacks()->MeglerVerifiedByEarlier(klass.Get());
  }
''', 'replace'),
])
patch('compiler/dex/quick_compiler_callbacks.h', [
    ('driverasked', '''  void SetDexFiles(const std::vector<const DexFile*>* dex_files) {
''', '''  // MEGLER: driverasked
  bool MeglerVerifiedByEarlier(mirror::Class* klass) OVERRIDE REQUIRES_SHARED(Locks::mutator_lock_);
  void MeglerSetDriver(CompilerDriver* driver) { megler_driver_ = driver; }

''', 'before'),
    ('memberdriverasked', '''  const std::vector<const DexFile*>* dex_files_;
};
''', '''  const std::vector<const DexFile*>* dex_files_;
  CompilerDriver* megler_driver_ = nullptr;  // MEGLER: memberdriverasked
};
''', 'replace'),
])
patch('compiler/dex/quick_compiler_callbacks.cc', [
    ('driveranswers', '''bool QuickCompilerCallbacks::CanUseOatStatusForVerification(mirror::Class* klass) {
''', '''bool QuickCompilerCallbacks::MeglerVerifiedByEarlier(mirror::Class* klass) {  // MEGLER: driveranswers
  return megler_driver_ != nullptr && megler_driver_->MeglerVerifiedByEarlier(klass, verification_results_);
}

''', 'before'),
])
patch('compiler/driver/compiler_driver.h', [
    ('forwardbefore', '''class ArtField;
class BitVector;
''', '''class MeglerVerifiedBefore;  // MEGLER: forwardbefore
class MeglerVerifierNotes;
''', 'before'),
    ('depsnamed', '''namespace verifier {
class MethodVerifier;
class VerifierDepsTest;
''', '''namespace verifier {
class MethodVerifier;
class VerifierDeps;  // MEGLER: depsnamed
class VerifierDepsTest;
''', 'replace'),
    ('takesbefore', '''  // Set dex files associated with the oat file being compiled.
  void SetDexFilesForOatFile(const std::vector<const DexFile*>& dex_files);
''', '''  // MEGLER: takesbefore -- the notes an earlier compile's verifier made of the DEX files of the oat file, and what more there
  // is to know where they are quickened, or null; `ahead`, the DEX files between the boot class path and them.
  void MeglerSetVerifiedBefore(std::unique_ptr<verifier::VerifierDeps> deps,
                               std::unique_ptr<MeglerVerifierNotes> notes,
                               const std::vector<const DexFile*>& ahead);
  // Once all is compiled: what the next compile is to know of the verifier's (megler/verifier_notes.h).
  void MeglerNoteVerified(jobject class_loader, MeglerVerifierNotes* notes);
  bool MeglerVerifiedByEarlier(mirror::Class* klass, VerificationResults* results)
      REQUIRES_SHARED(Locks::mutator_lock_);

''', 'before'),
    ('keepsbefore', '''  size_t max_arena_alloc_;
''', '''  void MeglerAskBefore(jobject class_loader,
                       const std::vector<const DexFile*>& dex_files,
                       verifier::VerifierDeps* now,
                       TimingLogger* timings) REQUIRES(!Locks::mutator_lock_);
  std::unique_ptr<MeglerVerifiedBefore> megler_verified_before_;  // MEGLER: keepsbefore
''', 'after'),
])
patch('compiler/driver/compiler_driver.cc', [
    ('includesbefore', '''#include "linker/linker_patch.h"
''', '''#include "megler/verified_before.h"  // MEGLER: includesbefore
''', 'after'),
    ('asksbefore', '''    Thread::Current()->SetVerifierDeps(verifier_deps);
    // Create per-thread VerifierDeps to avoid contention on the main one.
''', '''    MeglerAskBefore(jclass_loader, dex_files, verifier_deps, timings);  // MEGLER: asksbefore
''', 'before'),
    ('beforehere', '''void CompilerDriver::Verify(jobject jclass_loader,
''', '''// MEGLER: beforehere
void CompilerDriver::MeglerSetVerifiedBefore(std::unique_ptr<verifier::VerifierDeps> deps,
                                             std::unique_ptr<MeglerVerifierNotes> notes,
                                             const std::vector<const DexFile*>& ahead) {
  megler_verified_before_.reset(new MeglerVerifiedBefore(
      dex_files_for_oat_file_, ahead, std::move(deps), std::move(notes), GetCompilerOptions().IsAotCompilationEnabled()));
}

void CompilerDriver::MeglerNoteVerified(jobject jclass_loader, MeglerVerifierNotes* notes) {
  notes->files.resize(dex_files_for_oat_file_.size());
  InitializeThreadPools();
  ParallelCompilationManager all(Runtime::Current()->GetClassLinker(), jclass_loader, this, /* dex_file */ nullptr,
                                 dex_files_for_oat_file_, parallel_thread_pool_.get());
  all.ForAllLambda(0u, notes->files.size(), [this, jclass_loader, notes](size_t index) {
    ScopedObjectAccess soa(Thread::Current());
    if (index == 0u) {
      notes->unnamed = MeglerVerifierNotes::Unnamed();
    }
    notes->Note(index, dex_files_for_oat_file_, soa.Decode<mirror::ClassLoader>(jclass_loader), verification_results_,
                soa.Self());
  }, parallel_thread_count_);
  FreeThreadPools();
}

bool CompilerDriver::MeglerVerifiedByEarlier(mirror::Class* klass, VerificationResults* results) {
  return megler_verified_before_ != nullptr && megler_verified_before_->Verified(Thread::Current(), klass, results);
}

void CompilerDriver::MeglerAskBefore(jobject jclass_loader,
                                     const std::vector<const DexFile*>& dex_files,
                                     verifier::VerifierDeps* now,
                                     TimingLogger* timings) {
  if (megler_verified_before_ == nullptr) {
    return;
  }
  TimingLogger::ScopedTiming t("Ask Earlier Verification", timings);
  ParallelCompilationManager all(Runtime::Current()->GetClassLinker(),
                                 jclass_loader,
                                 this,
                                 /* dex_file */ nullptr,
                                 dex_files_for_oat_file_,
                                 parallel_thread_pool_.get());
  megler_verified_before_->Ask(jclass_loader, dex_files, now, [&](size_t count, const std::function<void(size_t)>& fn) {
    all.ForAllLambda(0u, count, [&fn](size_t index) { fn(index); }, parallel_thread_count_);
  });
}

''', 'before'),
    ('saysbefore', '''      verifier_deps->MergeWith(*thread_deps, dex_files_for_oat_file_);
      delete thread_deps;
    }
    Thread::Current()->SetVerifierDeps(nullptr);
''', '''      verifier_deps->MergeWith(*thread_deps, dex_files_for_oat_file_);
      delete thread_deps;
    }
    Thread::Current()->SetVerifierDeps(nullptr);
    verifier_deps->MeglerForgetMemory();  // (memoryof, verifier_deps.h, says why)
    if (megler_verified_before_ != nullptr && dex_files.back() == dex_files_for_oat_file_.back()) {  // MEGLER: saysbefore
      uint32_t classes = 0u;
      for (const DexFile* dex_file : dex_files_for_oat_file_) {
        classes += dex_file->NumClassDefs();
      }
      LOG(INFO) << "Verified by the earlier compile: " << megler_verified_before_->NumberTaken(classes) << " of "
                << classes << " classes";
    }
''', 'replace'),
])
patch('dex2oat/dex2oat.cc', [
    ('beforenamed', '''class Dex2Oat FINAL {
''', '''// MEGLER: beforenamed -- the vdex an earlier compile of the same APK left (--megler-verified-before=).
static std::string g_megler_verified_before;
// Where this one is to leave what the next can take instead of its vdex, if that has the DEX files too (--megler-verified=).
static std::string g_megler_verified;

''', 'before'),
    ('beforeargument', '''static dex2oat::ReturnCode Dex2oat(int argc, char** argv) {
''', '''static dex2oat::ReturnCode Dex2oat(int argc, char** argv) {
  g_megler_verified_before.clear();  // MEGLER: beforeargument -- one run may follow another in a process.
  g_megler_verified.clear();
  argc = std::remove_if(argv, argv + argc, [](const char* argument) {
    static constexpr char kBefore[] = "--megler-verified-before=", kNow[] = "--megler-verified=";
    const bool before = strncmp(argument, kBefore, sizeof(kBefore) - 1u) == 0;
    if (!before && strncmp(argument, kNow, sizeof(kNow) - 1u) != 0) {
      return false;
    }
    (before ? g_megler_verified_before : g_megler_verified) = strchr(argument, '=') + 1;
    return true;
  }) - argv;

''', 'replace'),
    ('beforeread', '''      callbacks_->SetVerifierDeps(new verifier::VerifierDeps(dex_files_));
    }
''', '''      callbacks_->SetVerifierDeps(new verifier::VerifierDeps(dex_files_));
      MeglerReadBefore();  // MEGLER: beforeread
    }
''', 'replace'),
    ('beforereader', '''  // Create the class loader, use it to compile, and return.
  jobject CompileDexFiles(const std::vector<const DexFile*>& dex_files) {
''', '''  // MEGLER: beforereader
  void MeglerReadBefore() {
    if (g_megler_verified_before.empty() || IsBootImage()) {
      return;
    }
    std::string error_msg;
    std::unique_ptr<VdexFile> before = VdexFile::Open(g_megler_verified_before,
                                                      /* writable */ false,
                                                      /* low_4gb */ false,
                                                      /* unquicken */ false,
                                                      &error_msg);
    if (before == nullptr) {
      LOG(WARNING) << "No earlier verification: " << error_msg;
      return;
    }
    bool same = before->GetVerifierDepsHeader().GetNumberOfDexFiles() == dex_files_.size();
    for (size_t i = 0; same && i != dex_files_.size(); ++i) {
      same = before->GetLocationChecksum(i) == dex_files_[i]->GetLocationChecksum();
    }
    if (!same) {
      LOG(WARNING) << "The earlier verification is of other DEX files: " << g_megler_verified_before;
      return;
    }
    std::unique_ptr<MeglerVerifierNotes> notes;
    if (compiler_options_->IsQuickeningCompilationEnabled() && !driver_->MeglerDexStays()) {
      notes = MeglerVerifierNotes::Read(*before, dex_files_);
      if (notes == nullptr) {  // (Which casts to take out as the DEX files are quickened: megler/verifier_notes.h.)
        LOG(WARNING) << "The earlier verification says nothing of casts: " << g_megler_verified_before;
        return;
      }
    }
    callbacks_->MeglerSetDriver(driver_.get());
    driver_->MeglerSetVerifiedBefore(
        std::make_unique<verifier::VerifierDeps>(dex_files_, before->GetVerifierDepsData()),
        std::move(notes),
        class_loader_context_->FlattenOpenedDexFiles());
  }

  void MeglerKeepVerified(jobject class_loader) {
    // (Nothing is quickened by the filter verify: the vdex says it all then too.)
    if (g_megler_verified.empty() || IsBootImage() || class_loader == nullptr || driver_->MeglerDexStays() ||
        !compiler_options_->IsQuickeningCompilationEnabled()) {
      return;
    }
    TimingLogger::ScopedTiming t("Keep Verification", timings_);
    MeglerVerifierNotes notes;
    driver_->MeglerNoteVerified(class_loader, &notes);
    notes.Write(g_megler_verified, dex_files_, *callbacks_->GetVerifierDeps());
  }

''', 'before'),
])
# (Of an app whose APK holds its DEX files compressed the vdex has them too, quickened, by a word of the verifier's more:
# include/megler/verifier_notes.h, --megler-verified=.)
patch('compiler/dex/verified_method.h', [
    ('castsgiven', '''  // Returns true if the cast can statically be verified to be redundant
''', '''  // MEGLER: castsgiven -- as GenerateSafeCastSet found them at an earlier compile.
  void MeglerSetSafeCasts(const uint32_t* pcs, size_t count) {
    if (count != 0u) {
      safe_cast_set_.reset(new SafeCastSet(pcs, pcs + count));
    }
  }

''', 'before'),
])
patch('compiler/dex/verification_results.h', [
    ('castsasked', '''  void CreateVerifiedMethodFor(MethodReference ref)
''', '''  // MEGLER: castsasked -- `megler_casts`: the places of the method's casts that cannot fail.
  void CreateVerifiedMethodFor(MethodReference ref, const uint32_t* megler_casts = nullptr, size_t megler_count = 0u)
''', 'replace'),
])
patch('compiler/dex/verification_results.cc', [
    ('castsread', '''void VerificationResults::CreateVerifiedMethodFor(MethodReference ref) {
''', '''void VerificationResults::CreateVerifiedMethodFor(MethodReference ref,
                                                  const uint32_t* megler_casts,
                                                  size_t megler_count) {  // MEGLER: castsread
''', 'replace'),
    ('castsset', '''      /* encountered_error_types */ 0, /* has_runtime_throw */ false);
''', '''  verified_method->MeglerSetSafeCasts(megler_casts, megler_count);  // MEGLER: castsset
''', 'after'),
])


# Where nothing but the verification is done (the filters verify and quicken) dex2oat goes over an app's DEX files one by
# one, each with a class loader that has that file alone, to have the classes of one file in memory at a time. So a class
# that extends or names one of another file is not verified: of Google Play services' 192,662 classes in 15 files 56,237
# were left for the running app to verify, against 817 -- and the framework's classes were loaded and linked 15 times.
# Told to (--megler-dex-files-together, by the phone's memory: core/src/artvm/mg_aot.c) it goes over all at once, as it does
# where it compiles: 658 G instructions instead of 1478, 422 MB at most instead of 396.
patch('dex2oat/dex2oat.cc', [
    ('togetherflag', '''class Dex2Oat FINAL {
''', '''// MEGLER: togetherflag -- the DEX files gone over at once whatever the filter (--megler-dex-files-together).
static bool g_megler_dex_files_together = false;

''', 'before'),
    ('togetherasked', '''    return !IsImage() &&
        !update_input_vdex_ &&
        dex_files_.size() > 1 &&
''', '''    return !IsImage() &&
        !g_megler_dex_files_together &&  // MEGLER: togetherasked
        !update_input_vdex_ &&
        dex_files_.size() > 1 &&
''', 'replace'),
    ('togetherargument', '''  g_megler_verified_before.clear();  // MEGLER: beforeargument -- one run may follow another in a process.
''', '''  g_megler_dex_files_together = false;  // MEGLER: togetherargument
  argc = std::remove_if(argv, argv + argc, [](const char* argument) {
    const bool together = strcmp(argument, "--megler-dex-files-together") == 0;
    g_megler_dex_files_together |= together;
    return together;
  }) - argv;

''', 'before'),
])


# Another of the app's processes -- a browser's renderer, a sandboxed service -- is a class scope of the one process here, with a class loader of its own (megler.Processes),
# and ART opened the app's compiled code anew for each: the whole file mapped once more, 90 MB of addresses for Edge 139. The process has 2 GB; four such were 361 MB of them,
# those of processes that had ended among them, and the next renderer found no room for its libchrome.so: a black page, for good (site reports #399 and #400). Android's
# processes have 4 GB each.
# Asked to (MeglerShareCode, which megler.Processes has core/src/artvm/mg_artvm.c call round the making of such a loader), ART gives the loader the DEX files of the file
# another loader has open already: DexFile objects of its own over the same bytes, and nothing is mapped. The compiled code there is the other loader's -- it keeps the
# classes, strings and methods it has resolved in its .bss --, so these files' methods are interpreted and compiled by the JIT, and nothing of theirs is written there. That
# their classes were verified as the file was made counts for them as well; and it has to: what the compiler left quickened cannot be verified again.
#   - "withoutcode": such a DexFile says so. "sharing", "scopesharesfirst": the thread asked for, and the files taken.
#   - "nooatclass": no compiled code is found for its classes. "nobssinit", "nobssdone", "nobssroots": its registration has nothing to do with the .bss. "nobsstype",
#     "nobssstring", "nobssmethod": what JIT-compiled code of theirs resolves is not written into it.
WITHOUT_CODE = [r"""
  // MEGLER: withoutcode (tools/android9-art/patch-art.py)
  // Opened for a class loader that is not to have the compiled code: the OatDexFile is another loader's, which has the same DEX file.
  mutable bool megler_without_code_ = false;

 public:
  bool MeglerWithoutCode() const { return megler_without_code_; }
  void MeglerSetWithoutCode() const { megler_without_code_ = true; }

 private:
""", r"""  if (dex_file.MeglerWithoutCode()) {  // MEGLER: nobssinit
    oat_file = nullptr;
  }
""", r"""          !it->dex_file->MeglerWithoutCode() &&  // MEGLER: nobssdone
"""]
RUNNING_ONLY += WITHOUT_CODE
patch('libdexfile/dex/dex_file.h', [
    ('withoutcode', """  // If the dex file is located in /system/framework/.
  bool is_platform_dex_;
""", WITHOUT_CODE[0], 'after'),
])
patch('runtime/class_linker.cc', [
    ('nobssinit', """      (dex_file.GetOatDexFile() != nullptr) ? dex_file.GetOatDexFile()->GetOatFile() : nullptr;
""", WITHOUT_CODE[1], 'after'),
    ('nobssdone', """          it->dex_file->GetOatDexFile() != nullptr &&
          it->dex_file->GetOatDexFile()->GetOatFile() == oat_file) {
""", WITHOUT_CODE[2], 'before'),
])
patch('runtime/class_table.cc', [
    ('nobssroots', """    if (dex_file != nullptr && dex_file->GetOatDexFile() != nullptr) {
""", """    if (dex_file != nullptr && dex_file->GetOatDexFile() != nullptr &&
        !dex_file->MeglerWithoutCode()) {  // MEGLER: nobssroots
""", 'replace'),
])
patch('runtime/entrypoints/quick/quick_dexcache_entrypoints.cc', [
    ('nobsstype', """  if (oat_dex_file != nullptr) {
    size_t bss_offset = IndexBssMappingLookup::GetBssOffset(oat_dex_file->GetTypeBssMapping(),
""", """  if (oat_dex_file != nullptr && !dex_file->MeglerWithoutCode()) {  // MEGLER: nobsstype
    size_t bss_offset = IndexBssMappingLookup::GetBssOffset(oat_dex_file->GetTypeBssMapping(),
""", 'replace'),
    ('nobssstring', """  if (oat_dex_file != nullptr) {
    size_t bss_offset = IndexBssMappingLookup::GetBssOffset(oat_dex_file->GetStringBssMapping(),
""", """  if (oat_dex_file != nullptr && !dex_file->MeglerWithoutCode()) {  // MEGLER: nobssstring
    size_t bss_offset = IndexBssMappingLookup::GetBssOffset(oat_dex_file->GetStringBssMapping(),
""", 'replace'),
])
patch('runtime/entrypoints/quick/quick_trampoline_entrypoints.cc', [
    ('nobssmethod', """    if (called != nullptr && called_method.dex_file->GetOatDexFile() != nullptr) {
""", """    if (called != nullptr && called_method.dex_file->GetOatDexFile() != nullptr &&
        !called_method.dex_file->MeglerWithoutCode()) {  // MEGLER: nobssmethod
""", 'replace'),
])
patch('runtime/oat_file.cc', [
    ('nooatclass', """  if (oat_dex_file == nullptr || oat_dex_file->GetOatFile() == nullptr) {
    *found = false;
    return OatFile::OatClass::Invalid();
""", """  if (oat_dex_file == nullptr || oat_dex_file->GetOatFile() == nullptr ||
      dex_file.MeglerWithoutCode()) {  // MEGLER: nooatclass
    *found = false;
    return OatFile::OatClass::Invalid();
""", 'replace'),
])
patch('runtime/oat_file_manager.cc', [
    ('sharing', """std::vector<std::unique_ptr<const DexFile>> OatFileManager::OpenDexFilesFromOat(
    const char* dex_location,
""", """// MEGLER: sharing (tools/android9-art/patch-art.py) -- the thread whose next class loaders are to share another's DEX files.
static std::atomic<Thread*> g_megler_share_for(nullptr);
extern "C" __attribute__((visibility("default"))) void MeglerShareCode(int on) {
  g_megler_share_for.store(on != 0 ? Thread::Current() : nullptr);
}

""", 'before'),
    # (First of all: the assistant opens the file to say whether it is up to date, 93 MB of addresses for Edge 139 -- all that was kept for the renderer's library, for a moment.)
    ('scopesharesfirst', """  std::unique_ptr<ClassLoaderContext> context;
  // If the class_loader is null there's not much we can do. This happens if a dex files is loaded
""", """  // MEGLER: scopesharesfirst (tools/android9-art/patch-art.py)
  if (class_loader != nullptr && g_megler_share_for.load() == self) {
    const OatFile* there = nullptr;
    {
      ReaderMutexLock mu(self, *Locks::oat_file_manager_lock_);
      for (const std::unique_ptr<const OatFile>& open : oat_files_) {
        std::string none;
        if (open->GetOatDexFile(dex_location, nullptr, &none) != nullptr) {
          there = open.get();
          break;
        }
      }
    }
    if (there != nullptr) {
      std::vector<std::unique_ptr<const DexFile>> shared = OatFileAssistant::LoadDexFiles(*there, dex_location);
      for (const std::unique_ptr<const DexFile>& dex_file : shared) {
        dex_file->MeglerSetWithoutCode();
        dex::tracking::RegisterDexFile(dex_file.get());
      }
      if (!shared.empty()) {
        LOG(INFO) << dex_location << ": its DEX files as another class loader has them open, without the compiled code, "
                  << (there->Size() >> 10) << " KB that are not mapped again";
        return shared;
      }
    }
  }

""", 'before'),
])


def compiler_rules():
    '''The id of all that has a say in the code the compiler makes: its sources, dex2oat's, libdexfile's, the assembler's, and
    of the runtime's the headers -- its objects' and threads' layout -- and the class linker, but for what only a running app's
    does (RUNNING_ONLY); and what they are built with.'''
    ours = Path(__file__).resolve().parent / 'include/megler'
    trees = ((art / 'compiler', ('.h', '.cc')), (art / 'dex2oat', ('.h', '.cc')), (art / 'libdexfile', ('.h', '.cc')),
             (art / 'libartbase', ('.h',)), (art / 'runtime', ('.h',)), (art.parent / 'external/vixl/src', ('.h', '.cc')),
             (ours, ('.h',)))
    files = [(p, top) for top, kinds in trees for p in top.rglob('*') if p.suffix in kinds and
             not p.stem.endswith('_test') and p.name != 'megler_verifier_rules.h']
    files.append((art / 'runtime/class_linker.cc', art))
    script = (Path(__file__).resolve().parent.parent / 'android9-art.sh').read_text(encoding='utf-8')
    h = hashlib.sha256(' '.join(sorted(set(re.findall(r'-D(?:ART|IMT|USE|VIXL)_\w+(?:=[^\s"\')]+)?', script)))).encode() + b'\0')
    for p, top in sorted(files, key=lambda f: (f[1].name, f[0].relative_to(f[1]).as_posix())):
        source = p.read_bytes().replace(b'\r\n', b'\n')
        for text in RUNNING_ONLY:
            source = source.replace(text.encode(), b'')
        h.update(f'{top.name}/{p.relative_to(top).as_posix()}'.encode() + b'\0' + source + b'\0')
    return h.hexdigest()[:16]

# vixl, the assembler the compiler emits ARM code with, has a list of all labels and literals referred to and not yet placed,
# in the order they would go into a pool, and from it the last place the pool can go to. For every reference and every label
# placed it went through the whole list several times: for the label, for its place, and to work that place out anew -- of a
# method with hundreds of slow paths, hundreds of labels each time. A label knows now whether it is in the list and is looked
# for from both ends, a place in the list is found by halves, and each object keeps what it left of the checkpoint, so that
# one that comes or goes is taken into account only as far as something changes. What is emitted is the same.
patch('../external/vixl/src/pool-manager.h', [
    ('pooltracked', '''  // Has the object been bound to a location yet?
  bool is_bound_;
''', '''  // MEGLER: pooltracked -- is there a PoolObject for this in the PoolManager's list?
  bool megler_tracked_ = false;

  friend class PoolManager<T>;
''', 'after'),
    ('poolleft', '''  // Used only to group objects of similar type together. The PoolManager does
  // not know what the types represent.
  uint32_t type_;
''', '''
  // MEGLER: poolleft -- the checkpoint with this object and those after it in the list taken into account.
  T megler_checkpoint_ = 0;
''', 'after'),
    ('poolends', '''    for (const_objects_iter iter = objects_.begin(); iter != objects_.end();
         ++iter) {
      const PoolObject<T>& current = *iter;
      if (current.label_base_ == label) return &current;
    }
    return NULL;
''', '''    // MEGLER: poolends -- from both ends: a label bound soon after its reference is among the last, slow paths' are bound
    // in the order of theirs.
    if (label == NULL || !label->megler_tracked_) return NULL;
    const PoolObject<T>* first = objects_.data();
    const PoolObject<T>* end = first + objects_.size();
    for (; first < end; ++first) {
      if (first->label_base_ == label) return first;
      if ((--end)->label_base_ == label) return end;
    }
    return NULL;
''', 'replace'),
    ('poolbefore', '''  void RecalculateCheckpoint(SortOption sort_option = kSortRequired);
''', '''  // MEGLER: poolbefore -- the same where only the object after the first `count` changed, came or went.
  void MeglerRecalculateBefore(size_t count);
  // The most `object` adds to the pool.
  static T MeglerMaxSize(const PoolObject<T>& object) {
    return object.alignment_ - 1 + object.label_base_->GetPoolObjectSizeInBytes();
  }
''', 'after'),
    ('poolsizes', '''  // RecalculateCheckpoint.
  T max_pool_size_;
''', '''  // MEGLER: poolsizes -- the objects' part of it (MeglerMaxSize).
  T megler_objects_size_ = 0;
''', 'after'),
])
patch('../external/vixl/src/pool-manager-impl.h', [
    ('poolempty', '''  max_pool_size_ = 0;

  if (objects_.empty()) {
''', '''  megler_objects_size_ = 0;  // MEGLER: poolempty
''', 'before'),
    ('poolkept', '''    checkpoint = UpdateCheckpointForObject(checkpoint, &current);
    VIXL_ASSERT(checkpoint >= current.min_location_);
''', '''    current.megler_checkpoint_ = checkpoint;  // MEGLER: poolkept
    megler_objects_size_ += MeglerMaxSize(current);
''', 'after'),
    ('poolagain', '''template <typename T>
bool PoolManager<T>::PoolObjectLessThan(const PoolObject<T>& a,
''', '''// MEGLER: poolagain -- (once an object leaves of the checkpoint what it left before, so do all those before it.)
template <typename T>
void PoolManager<T>::MeglerRecalculateBefore(size_t count) {
  if (objects_.empty()) {
    checkpoint_ = MaxCheckpoint<T>();
    max_pool_size_ = 0;
    return;
  }
  T checkpoint = count < objects_.size() ? objects_[count].megler_checkpoint_
                                         : MaxCheckpoint<T>();
  while (count-- > 0) {
    PoolObject<T>& current = objects_[count];
    checkpoint = UpdateCheckpointForObject(checkpoint, &current);
    VIXL_ASSERT(checkpoint >= current.min_location_);
    if (checkpoint == current.megler_checkpoint_) break;
    current.megler_checkpoint_ = checkpoint;
  }
  checkpoint_ = AlignDown(objects_[0].megler_checkpoint_ - header_size_, alignment_);
  max_pool_size_ = header_size_ + 2 * (alignment_ - 1) + megler_objects_size_;
}

''', 'before'),
    ('poolplaced', '''  if (object == NULL) {
    PoolObject<T> new_object(label_base);
    new_object.RestrictRange(reference->min_object_location_,
                             reference->max_object_location_);
    new_object.RestrictAlignment(reference->object_alignment_);
    Insert(new_object);
  } else {
    object->RestrictRange(reference->min_object_location_,
                          reference->max_object_location_);
    object->RestrictAlignment(reference->object_alignment_);

    // Move the object, if needed.
    if (objects_.size() != 1) {
      PoolObject<T> new_object(*object);
      ptrdiff_t distance = std::distance(objects_.data(), object);
      objects_.erase(objects_.begin() + distance);
      Insert(new_object);
    }
  }
  // No need to sort, we inserted the object in an already sorted array.
  RecalculateCheckpoint(kNoSortRequired);
}
''', '''  PoolObject<T> new_object = object == NULL ? PoolObject<T>(label_base) : *object;  // MEGLER: poolplaced
  new_object.RestrictRange(reference->min_object_location_,
                           reference->max_object_location_);
  new_object.RestrictAlignment(reference->object_alignment_);
  if (object != NULL) {
    const size_t index = object - objects_.data();
    megler_objects_size_ -= MeglerMaxSize(*object);
    // Move the object, if needed.
    if ((index == 0 || PoolObjectLessThan(objects_[index - 1], new_object)) &&
        (index + 1 == objects_.size() || !PoolObjectLessThan(objects_[index + 1], new_object))) {
      megler_objects_size_ += MeglerMaxSize(new_object);
      *object = new_object;
      MeglerRecalculateBefore(index + 1);
      return;
    }
    objects_.erase(objects_.begin() + index);
    MeglerRecalculateBefore(index);
  }
  Insert(new_object);
}
''', 'replace'),
    ('poolhalves', '''  bool inserted = false;
  // Place the object in the right position.
  for (objects_iter iter = objects_.begin(); iter != objects_.end(); ++iter) {
    PoolObject<T>& current = *iter;
    if (!PoolObjectLessThan(current, new_object)) {
      objects_.insert(iter, new_object);
      inserted = true;
      break;
    }
  }
  if (!inserted) {
    objects_.push_back(new_object);
  }
}
''', '''  // MEGLER: poolhalves -- before the first that is not less than it.
  const size_t index =
      std::lower_bound(objects_.begin(), objects_.end(), new_object, PoolObjectLessThan) - objects_.begin();
  PoolObject<T>& placed = *objects_.insert(objects_.begin() + index, new_object);
  placed.label_base_->megler_tracked_ = true;
  megler_objects_size_ += MeglerMaxSize(placed);
  placed.megler_checkpoint_ = UpdateCheckpointForObject(
      index + 1 == objects_.size() ? MaxCheckpoint<T>() : objects_[index + 1].megler_checkpoint_, &placed);
  VIXL_ASSERT(placed.megler_checkpoint_ >= placed.min_location_);
  MeglerRecalculateBefore(index);
}
''', 'replace'),
    ('poolgone', '''  PoolObject<T>& object = *iter;
  LocationBase<T>* label_base = object.label_base_;
''', '''  label_base->megler_tracked_ = false;  // MEGLER: poolgone
  megler_objects_size_ -= MeglerMaxSize(object);
''', 'after'),
    ('poolbound', '''    RemoveAndDelete(existing_object);
    // No need to sort, we removed the object from a sorted array.
    RecalculateCheckpoint(kNoSortRequired);
''', '''    const size_t index = existing_object - objects_.data();  // MEGLER: poolbound
    RemoveAndDelete(objects_.begin() + index);
    MeglerRecalculateBefore(index);
''', 'replace'),
])


def write_rules():
    '''The id of the verifier's rules: its sources as they are built, their line ends aside; and the compiler's.'''
    h = hashlib.sha256()
    for p in sorted((art / 'runtime/verifier').iterdir(), key=lambda p: p.name):
        if p.suffix in ('.h', '.cc') and not p.stem.endswith('_test'):
            h.update(p.name.encode() + b'\0' + p.read_bytes().replace(b'\r\n', b'\n') + b'\0')
    p = art / 'dex2oat/megler_verifier_rules.h'
    s = f'#define MEGLER_VERIFIER_RULES "{h.hexdigest()[:16]}"  // Written by patch-art.py.\n'
    s += f'#define MEGLER_COMPILER_RULES "{compiler_rules()}"\n'
    if not p.exists() or p.read_text(encoding='utf-8') != s:
        write(p, s)


# What an earlier compile's verifier found is taken by one with the same rules alone: libdex2oat says which its are
# (gMeglerVerifierRules), and who keeps a vdex for the next compile notes them (core/src/artvm/mg_artvm.c, compile_app). What
# of the class linker's changes shows in what the verifier noted, which is asked again. The compiler's rules are in the notes
# dex2oat keeps (megler/compiled_before.h). Both are written once everything is patched.
patch('dex2oat/dex2oat.cc', [
    ('rulesnamed', '''extern "C" __attribute__((visibility("default"))) void MeglerDex2oatVdexInOat(int on) {  // MEGLER: vdexinoatset
''', '''#include "megler_verifier_rules.h"  // MEGLER: rulesnamed
extern "C" __attribute__((visibility("default"))) const char gMeglerVerifierRules[];
const char gMeglerVerifierRules[] = MEGLER_VERIFIER_RULES;

''', 'before'),
])

# An earlier compile's code taken where it is what this one would make (megler/compiled_before.h), and what the next compile
# has to know for that written down.
patch('compiler/driver/compiler_driver.h', [
    ('forwardcompiled', '''class MeglerVerifiedBefore;  // MEGLER: forwardbefore
''', '''class MeglerCompiledBefore;  // MEGLER: forwardcompiled
''', 'before'),
    ('takescompiled', '''  // Set dex files associated with the oat file being compiled.
  void SetDexFilesForOatFile(const std::vector<const DexFile*>& dex_files);
''', '''  // MEGLER: takescompiled -- what an earlier compile made of the DEX files of the oat file (megler/compiled_before.h).
  void MeglerSetCompiledBefore(std::unique_ptr<MeglerCompiledBefore> before);
  void MeglerAskCompiled(jobject class_loader, TimingLogger* timings);
  // Whether the method need not be compiled: then `compiled` is what the compiler would make of it.
  bool MeglerTakeCompiled(const MethodReference& method, CompiledMethod** compiled);
  // What a method's calls came to that they do not name, if anyone is to know.
  bool MeglerNotesCameTo() const;
  void MeglerCameTo(const MethodReference& method, MeglerInlineMemo::CameTo* methods);
  void MeglerCompiledMade(const MethodReference& method, const CompiledMethod* compiled);
  // Once `oat` is written.
  void MeglerKeepCompiled(unix_file::FdFile* oat);

''', 'before'),
    ('keepscompiled', '''  std::unique_ptr<MeglerVerifiedBefore> megler_verified_before_;  // MEGLER: keepsbefore
''', '''  std::unique_ptr<MeglerCompiledBefore> megler_compiled_before_;  // MEGLER: keepscompiled
''', 'after'),
])
patch('compiler/driver/compiler_driver.cc', [
    ('includescompiled', '''#include "megler/verified_before.h"  // MEGLER: includesbefore
''', '''#include "megler/compiled_before.h"  // MEGLER: includescompiled
''', 'before'),
    ('takenjni', '''        compiled_method = driver->GetCompiler()->JniCompile(
            access_flags, method_idx, dex_file, dex_cache);
''', '''        if (!driver->MeglerTakeCompiled(method_ref, &compiled_method)) {  // MEGLER: takenjni
          compiled_method = driver->GetCompiler()->JniCompile(
              access_flags, method_idx, dex_file, dex_cache);
          driver->MeglerCompiledMade(method_ref, compiled_method);
        }
''', 'replace'),
    ('takenquick', '''      if (compile) {
        // NOTE: if compiler declines to compile this method, it will return null.
        compiled_method = driver->GetCompiler()->Compile(code_item,
                                                         access_flags,
                                                         invoke_type,
                                                         class_def_idx,
                                                         method_idx,
                                                         class_loader,
                                                         dex_file,
                                                         dex_cache);
''', '''      if (compile && !driver->MeglerTakeCompiled(method_ref, &compiled_method)) {  // MEGLER: takenquick
        // NOTE: if compiler declines to compile this method, it will return null.
        compiled_method = driver->GetCompiler()->Compile(code_item,
                                                         access_flags,
                                                         invoke_type,
                                                         class_def_idx,
                                                         method_idx,
                                                         class_loader,
                                                         dex_file,
                                                         dex_cache);
        driver->MeglerCompiledMade(method_ref, compiled_method);
''', 'replace'),
    ('compiledlooked', '''  // Compile:
  // 1) Compile all classes and methods enabled for compilation. May fall back to dex-to-dex
  //    compilation.
''', '''  if (megler_compiled_before_ != nullptr) {  // MEGLER: compiledlooked
    MeglerAskCompiled(class_loader, timings);
  }
''', 'before'),
    ('compiledsaid', '''    Compile(class_loader, dex_files, timings);
  }
''', '''  if (megler_compiled_before_ != nullptr) {  // MEGLER: compiledsaid
    megler_compiled_before_->Say(class_loader);
  }
''', 'after'),
    ('compiledhere', '''// MEGLER: beforehere
''', '''// MEGLER: compiledhere
void CompilerDriver::MeglerSetCompiledBefore(std::unique_ptr<MeglerCompiledBefore> before) {
  megler_compiled_before_ = std::move(before);
}

void CompilerDriver::MeglerAskCompiled(jobject class_loader, TimingLogger* timings) {
  TimingLogger::ScopedTiming t("Ask Earlier Compile", timings);
  ParallelCompilationManager all(Runtime::Current()->GetClassLinker(), class_loader, this, /* dex_file */ nullptr,
                                 dex_files_for_oat_file_, parallel_thread_pool_.get());
  megler_compiled_before_->Ask(class_loader, [&](size_t count, const std::function<void(size_t)>& fn) {
    all.ForAllLambda(0u, count, [&fn](size_t index) { fn(index); }, parallel_thread_count_);
  });
}

bool CompilerDriver::MeglerTakeCompiled(const MethodReference& method, CompiledMethod** compiled) {
  return megler_compiled_before_ != nullptr && megler_compiled_before_->Take(this, method, compiled);
}

bool CompilerDriver::MeglerNotesCameTo() const {
  return megler_compiled_before_ != nullptr && megler_compiled_before_->KeepsNotes();
}

void CompilerDriver::MeglerCameTo(const MethodReference& method, MeglerInlineMemo::CameTo* methods) {
  if (!methods->empty()) {
    std::sort(methods->begin(), methods->end());
    methods->erase(std::unique(methods->begin(), methods->end()), methods->end());
    megler_compiled_before_->CameTo(method, *methods);
  }
}

void CompilerDriver::MeglerCompiledMade(const MethodReference& method, const CompiledMethod* compiled) {
  if (megler_compiled_before_ != nullptr) {
    megler_compiled_before_->Made(method, compiled);
  }
}

void CompilerDriver::MeglerKeepCompiled(unix_file::FdFile* oat) {
  if (megler_compiled_before_ == nullptr) {
    return;
  }
  InitializeThreadPools();
  ParallelCompilationManager all(Runtime::Current()->GetClassLinker(), /* class_loader */ nullptr, this,
                                 /* dex_file */ nullptr, dex_files_for_oat_file_, parallel_thread_pool_.get());
  megler_compiled_before_->Keep(this, oat, [&](size_t count, const std::function<void(size_t)>& fn) {
    all.ForAllLambda(0u, count, [&fn](size_t index) { fn(index); }, parallel_thread_count_);
  });
  FreeThreadPools();
}

''', 'before'),
])
patch('compiler/optimizing/optimizing_compiler.cc', [
    ('cametokept', '''  RunOptimizations(graph,
                   codegen.get(),
                   dex_compilation_unit,
                   &pass_observer,
                   handles);

  RegisterAllocator::Strategy regalloc_strategy =
''', '''  MeglerInlineMemo::CameTo came_to;  // MEGLER: cametokept
  if (compiler_driver->MeglerNotesCameTo()) {
    graph->MeglerSetCameTo(&came_to);
  }
  RunOptimizations(graph,
                   codegen.get(),
                   dex_compilation_unit,
                   &pass_observer,
                   handles);
  compiler_driver->MeglerCameTo(MethodReference(&dex_file, method_idx), &came_to);

  RegisterAllocator::Strategy regalloc_strategy =
''', 'replace'),
])
patch('compiler/optimizing/inliner.cc', [
    ('cametonote', '''/**
 * Given the `resolved_method` looked up in the dex cache, try to find
 * the actual runtime target of an interface or virtual call.
''', '''// MEGLER: cametonote -- a call came to a method it does not name (null: to none, or none is known), for whoever compiles
// this again when the method is another one (megler/affected_methods.h). The boot class path's are never.
static void MeglerNoteCameTo(HGraph* outermost_graph, ArtMethod* method) REQUIRES_SHARED(Locks::mutator_lock_) {
  MeglerInlineMemo::CameTo* const came_to = outermost_graph->MeglerGetCameTo();
  if (came_to != nullptr && (method == nullptr || method->GetDeclaringClass()->GetClassLoader() != nullptr)) {
    came_to->push_back(method);
  }
}

''', 'before'),
    ('cametoasked', '''static ArtMethod* FindVirtualOrInterfaceTarget(HInvoke* invoke, ArtMethod* resolved_method)
''', '''static ArtMethod* FindVirtualOrInterfaceTarget(HInvoke* invoke,  // MEGLER: cametoasked
                                               ArtMethod* resolved_method,
                                               HGraph* outermost_graph)
''', 'replace'),
    ('cametofound', '''  if (resolved_method == nullptr) {
    // The information we had on the receiver was not enough to find
    // the target method. Since we check above the exact type of the receiver,
''', '''  // MEGLER: cametofound
  MeglerNoteCameTo(outermost_graph,
                   resolved_method != nullptr && resolved_method->IsInvokable() ? resolved_method : nullptr);
''', 'before'),
    ('cametocalled', '''  if (invoke_instruction->IsInvokeStaticOrDirect()) {
    actual_method = resolved_method;
  } else {
    // Check if we can statically find the method.
    actual_method = FindVirtualOrInterfaceTarget(invoke_instruction, resolved_method);
  }
''', '''  if (invoke_instruction->IsInvokeStaticOrDirect()) {  // MEGLER: cametocalled
    actual_method = resolved_method;
    if (invoke_instruction->GetInvokeType() == kSuper) {
      MeglerNoteCameTo(outermost_graph_, actual_method);
    }
  } else {
    // Check if we can statically find the method.
    actual_method = FindVirtualOrInterfaceTarget(invoke_instruction, resolved_method, outermost_graph_);
  }
''', 'replace'),
])
patch('runtime/jit/profile_compilation_info.h', [
    ('withinlinecaches', '''  // Return the number of methods that were profiled.
  uint32_t GetNumberOfMethods() const;
''', '''  // MEGLER: withinlinecaches -- the methods of the DEX file of which it says at a call what classes were called there, in order.
  std::vector<uint16_t> MeglerWithInlineCaches(const DexFile* dex_file) const {
    std::vector<uint16_t> methods;
    const DexFileData* const data = FindDexData(dex_file);
    if (data != nullptr) {
      for (const auto& method : data->method_map) {
        if (!method.second.empty()) {
          methods.push_back(method.first);
        }
      }
    }
    return methods;
  }

''', 'before'),
])
patch('dex2oat/dex2oat.cc', [
    ('includescompiled', '''#include "linker/oat_writer.h"
''', '''#include "megler/compiled_before.h"  // MEGLER: includescompiled
#include "megler_verifier_rules.h"
''', 'after'),
    ('includesnotes', '''#include "megler/compiled_before.h"  // MEGLER: includescompiled
''', '''#include "megler/verifier_notes.h"  // MEGLER: includesnotes
''', 'after'),
    ('compilednamed', '''// MEGLER: togetherflag -- the DEX files gone over at once whatever the filter (--megler-dex-files-together).
''', '''// MEGLER: compilednamed -- an earlier compile's code to take, and the notes of this one to keep (megler/compiled_before.h).
static MeglerCompiledBefore::Asked g_megler_compiled;
// Where the facts of the framework are to go, which is the class loader context then (megler/framework_facts.h).
static std::string g_megler_describe_framework;

// Whether an argument is one of this run alone: where files are, how many threads.
static bool MeglerSaysNothingOfCode(const char* argument) {
  for (const char* start : { "--megler-", "--dex-file=", "--dex-fd=", "--dex-location=", "--oat-", "--output-vdex", "--input-vdex",
                             "--swap-", "--profile-file", "--boot-image=", "--class-loader-context=", "--dump-", "-j",
                             "--avoid-storing-invocation", "--app-image-", "--compiler-filter=speed" }) {
    if (strncmp(argument, start, strlen(start)) == 0) {
      return true;
    }
  }
  return false;
}

static void MeglerTakeCompiledArguments(int* argc, char** argv) {
  g_megler_compiled = MeglerCompiledBefore::Asked();
  g_megler_describe_framework.clear();
  g_megler_compiled.rules = MEGLER_COMPILER_RULES;
  for (int i = 1; i < *argc; ++i) {
    if (strcmp(argv[i], "--runtime-arg") == 0) {
      ++i;
    } else if (!MeglerSaysNothingOfCode(argv[i])) {
      g_megler_compiled.options =
          megler::Mix(g_megler_compiled.options, megler::OfBytes(argv[i], strlen(argv[i])));
    }
  }
  const std::pair<const char*, std::string*> files[] = {
      { "--megler-compiled-before=", &g_megler_compiled.oat_before },
      { "--megler-notes-before=", &g_megler_compiled.notes_before },
      { "--megler-framework-before=", &g_megler_compiled.framework_before },
      { "--megler-notes=", &g_megler_compiled.notes },
      { "--megler-framework=", &g_megler_compiled.framework },
      { "--megler-describe-framework=", &g_megler_describe_framework } };
  *argc = std::remove_if(argv, argv + *argc, [&files](const char* argument) {
    for (const std::pair<const char*, std::string*>& file : files) {
      if (strncmp(argument, file.first, strlen(file.first)) == 0) {
        *file.second = argument + strlen(file.first);
        return true;
      }
    }
    const bool all = strcmp(argument, "--megler-take-all") == 0, check = strcmp(argument, "--megler-check-taken") == 0;
    const bool memory = strcmp(argument, "--megler-in-memory") == 0;
    g_megler_compiled.all |= all;
    g_megler_compiled.check |= check;
    g_megler_compiled.in_memory |= memory;
    return all || check || memory;
  }) - argv;
}

''', 'before'),
    ('compiledargument', '''  g_megler_verified_before.clear();  // MEGLER: beforeargument -- one run may follow another in a process.
''', '''  MeglerTakeCompiledArguments(&argc, argv);  // MEGLER: compiledargument

''', 'before'),
    ('compiledasked', '''      MeglerReadBefore();  // MEGLER: beforeread
    }
''', '''    MeglerReadCompiled();  // MEGLER: compiledasked
''', 'after'),
    ('compiledreader', '''  // MEGLER: beforereader
''', '''  // MEGLER: compiledreader
  void MeglerReadCompiled() {
    if ((g_megler_compiled.oat_before.empty() && g_megler_compiled.notes.empty()) || IsBootImage() ||
        !compiler_options_->IsAotCompilationEnabled() || oat_filenames_.size() != 1u) {
      return;
    }
    for (const DexFile* dex_file : dex_files_) {  // (A profile may lay them out.)
      std::vector<uint16_t> order(dex_file->NumClassDefs());
      for (size_t i = 0; i != order.size(); ++i) {
        order[i] = dex_file->GetClassDef(i).class_idx_.index_;
      }
      g_megler_compiled.options =
          megler::Mix(g_megler_compiled.options, megler::OfBytes(order.data(), order.size() * sizeof(order[0])));
    }
    // (Of a method's code it says one thing alone, what was called at a call: such a method is made anew. An app's own profile grows with each of its starts.)
    g_megler_compiled.profile = profile_compilation_info_.get();
    driver_->MeglerSetCompiledBefore(std::make_unique<MeglerCompiledBefore>(
        g_megler_compiled,
        dex_files_,
        class_loader_context_->FlattenOpenedDexFiles(),
        megler::CodeBefore::Expected {
            instruction_set_, instruction_set_features_->AsBitmap(), image_file_location_oat_checksum_ },
        thread_count_));
  }

  bool MeglerKeepCompiled(jobject class_loader) {
    TimingLogger::ScopedTiming t("Keep Notes", timings_);
    driver_->MeglerKeepCompiled(oat_files_[0].get());
    return g_megler_describe_framework.empty() || megler::FrameworkFacts::Write(
        class_loader_context_->FlattenOpenedDexFiles(), class_loader, g_megler_describe_framework);
  }

''', 'before'),
    ('loaderread', '''  explicit ScopedGlobalRef(jobject obj) : obj_(obj) {}
''', '''  jobject get() const { return obj_; }  // MEGLER: loaderread
''', 'after'),
    ('compiledkept', '''  // Do not close the oat files here. We might have gotten the output file by file descriptor,
  // which we would lose.

  // When given --host, finish early without stripping.
  if (dex2oat.IsHost()) {
    if (!dex2oat.FlushCloseOutputFiles()) {
      return dex2oat::ReturnCode::kOther;
    }

    dex2oat.DumpTiming();
    return dex2oat::ReturnCode::kNoFailure;
  }

  // Copy stripped to unstripped location, if necessary. This will implicitly flush & close the
''', '''  if (!dex2oat.MeglerKeepCompiled(class_loader.get())) {  // MEGLER: compiledkept
    return dex2oat::ReturnCode::kOther;
  }

''', 'before'),
    ('verifiedkept', '''  if (!dex2oat.MeglerKeepCompiled(class_loader.get())) {  // MEGLER: compiledkept
''', '''  dex2oat.MeglerKeepVerified(class_loader.get());  // MEGLER: verifiedkept

''', 'before'),
])

# And beside an app image (--app-image-file), and by another profile than the earlier compile's, or by one where that had none. What the compiler makes of a method is the same with an
# image and without: it takes a class for loaded only where the boot image has it (CompilerDriver::CanAssumeClassIsLoaded), and the image's writer leaves an app's OAT file as it is. A
# profile says which methods are compiled -- one that the earlier compile was not asked for is compiled now --, which classes the image has, and how the DEX files of a vdex are laid out:
# of that the order of their classes shows in the OAT file's tables, by which its code is found (code_before.h). So that order is among what has to be as it was, and not the profile.
# Nor does "speed" make other code of a method than "speed-profile".
#
# But for the profile that ART's own saver writes of what an app ran on this phone: it has inline caches, which classes were seen at a call, and by those the inliner compiles their methods
# into the caller. A method that a cache was looked at for, in it or in what was tried to be compiled into it, is compiled anew each time (MeglerCompiledBefore::ByCache), and of the
# others nothing is taken unless the profile is the very one: another says of other methods what they called.
# (BlackBerry 10 makes an image for each app, by such a profile: Play Store's compile was 110 s of a Leap after every update of Megler's, all of its code made anew.)
patch('dex2oat/dex2oat.cc', [
    # An image is made in a way of its own (CompileImage): the OAT file is written and closed, then the classes that are none of the image's are thrown away and what is left is
    # written down. What the notes say by the classes is said before that, and the code compared with the file's after.
    ('compiledclosed', '''    driver_->MeglerKeepCompiled(oat_files_[0].get());
''', '''    // MEGLER: compiledclosed
    std::unique_ptr<File> closed(IsAppImage() ? OS::OpenFileForReading(oat_filenames_[0]) : nullptr);
    if (!IsAppImage() || closed != nullptr) {
      driver_->MeglerKeepCompiled(IsAppImage() ? closed.get() : oat_files_[0].get());
    }
''', 'replace'),
    ('keptaheadofimage', '''  dex2oat.LoadClassProfileDescriptors();
  // Keep the class loader that was used for compilation live for the rest of the compilation
  // process.
  ScopedGlobalRef class_loader(dex2oat.Compile());

''', '''  if (dex2oat.IsAppImage()) {  // MEGLER: keptaheadofimage
    dex2oat.MeglerKeepVerified(class_loader.get());
    dex2oat.MeglerNameCompiled();
  }

''', 'after'),
    ('keptbehindimage', '''  // Creates the boot.art and patches the oat files.
  if (!dex2oat.HandleImage()) {
    return dex2oat::ReturnCode::kOther;
  }

''', '''  if (dex2oat.IsAppImage() && !dex2oat.MeglerKeepCompiled(class_loader.get())) {  // MEGLER: keptbehindimage
    return dex2oat::ReturnCode::kOther;
  }

''', 'after'),
    ('compiledname', '''  bool MeglerKeepCompiled(jobject class_loader) {
''', '''  void MeglerNameCompiled() {  // MEGLER: compiledname
    TimingLogger::ScopedTiming t("Name Calls", timings_);
    driver_->MeglerNameCompiled();
  }

''', 'before'),
])
patch('compiler/driver/compiler_driver.h', [
    ('compilednametold', '''  // Once `oat` is written.
  void MeglerKeepCompiled(unix_file::FdFile* oat);
''', '''  // Before that, where the classes are gone by then.
  void MeglerNameCompiled();  // MEGLER: compilednametold
''', 'after'),
])
patch('compiler/driver/compiler_driver.cc', [
    ('compilednametell', '''void CompilerDriver::MeglerKeepCompiled(unix_file::FdFile* oat) {
''', '''void CompilerDriver::MeglerNameCompiled() {  // MEGLER: compilednametell
  if (megler_compiled_before_ != nullptr) {
    megler_compiled_before_->NameCameTo();
  }
}

''', 'before'),
])
patch('compiler/optimizing/nodes.h', [
    ('bycacheof', '''  void MeglerSetCameTo(MeglerInlineMemo::CameTo* came_to) { megler_came_to_ = came_to; }
''', '''  // MEGLER: bycacheof -- whether a call in it, or in what was tried to be compiled into it, was looked at by the classes a profile has seen there.
  bool MeglerByCache() const { return megler_by_cache_; }
  void MeglerSetByCache() { megler_by_cache_ = true; }
''', 'after'),
    ('bycachefield', '''  MeglerInlineMemo::CameTo* megler_came_to_ = nullptr;
''', '''  bool megler_by_cache_ = false;  // MEGLER: bycachefield
''', 'after'),
])
patch('compiler/optimizing/inliner.cc', [
    ('bycacheseen', '''      ? GetInlineCacheAOT(caller_dex_file, invoke_instruction, &hs, &inline_cache)
      : GetInlineCacheJIT(invoke_instruction, &hs, &inline_cache);
''', '''  if (inline_cache_type == kInlineCacheMonomorphic || inline_cache_type == kInlineCachePolymorphic ||
      inline_cache_type == kInlineCacheMissingTypes) {  // MEGLER: bycacheseen
    outermost_graph_->MeglerSetByCache();
  }
''', 'after'),
])
patch('compiler/driver/compiler_driver.h', [
    ('bycachetold', '''  void MeglerCameTo(const MethodReference& method, MeglerInlineMemo::CameTo* methods);
''', '''  void MeglerByCache(const MethodReference& method);  // MEGLER: bycachetold
''', 'after'),
])
patch('compiler/driver/compiler_driver.cc', [
    ('bycachetell', '''void CompilerDriver::MeglerCompiledMade(const MethodReference& method, const CompiledMethod* compiled) {
''', '''void CompilerDriver::MeglerByCache(const MethodReference& method) {  // MEGLER: bycachetell
  if (MeglerNotesCameTo()) {
    megler_compiled_before_->ByCache(method);
  }
}

''', 'before'),
])
patch('compiler/optimizing/optimizing_compiler.cc', [
    ('bycachekept', '''  compiler_driver->MeglerCameTo(MethodReference(&dex_file, method_idx), &came_to);
''', '''  if (graph->MeglerByCache()) {  // MEGLER: bycachekept
    compiler_driver->MeglerByCache(MethodReference(&dex_file, method_idx));
  }
''', 'after'),
])

# What tells the classes of two fields apart in the analysis of loads and stores: the fields themselves. Android goes by the
# number of the declaring class in its DEX file, which two classes of two DEX files may share, and which for a class of the
# framework is another one with each class added to the framework: the code of a method that reads fields of both went by it.
patch('compiler/optimizing/nodes.h', [
    ('whichfield', '''  uint16_t GetDeclaringClassDefIndex() const { return declaring_class_def_index_;}
''', '''  // MEGLER: whichfield -- not the class's number, which another DEX file has as well: no two fields share a place.
  intptr_t GetDeclaringClassDefIndex() const { return reinterpret_cast<intptr_t>(field_); }
''', 'replace'),
])
patch('compiler/optimizing/load_store_analysis.h', [
    ('whichforarrays', '''  static constexpr int16_t kDeclaringClassDefIndexForArrays = -1;
''', '''  static constexpr intptr_t kDeclaringClassDefIndexForArrays = -1;  // MEGLER: whichforarrays
''', 'replace'),
    ('whichmade', '''               int16_t declaring_class_def_index)
''', '''               intptr_t declaring_class_def_index)  // MEGLER: whichmade
''', 'replace'),
    ('whichgot', '''  int16_t GetDeclaringClassDefIndex() const {
''', '''  intptr_t GetDeclaringClassDefIndex() const {  // MEGLER: whichgot
''', 'replace'),
    ('whichkept', '''  const int16_t declaring_class_def_index_;
''', '''  const intptr_t declaring_class_def_index_;  // MEGLER: whichkept
''', 'replace'),
    ('whichfound', '''                               int16_t declaring_class_def_index) const {
''', '''                               intptr_t declaring_class_def_index) const {  // MEGLER: whichfound
''', 'replace'),
    ('whichcreated', '''                                        int16_t declaring_class_def_index) {
''', '''                                        intptr_t declaring_class_def_index) {  // MEGLER: whichcreated
''', 'replace'),
    ('whichvisited', '''    const uint16_t declaring_class_def_index = field_info.GetDeclaringClassDefIndex();
''', '''    const intptr_t declaring_class_def_index = field_info.GetDeclaringClassDefIndex();  // MEGLER: whichvisited
''', 'replace'),
])
patch('compiler/optimizing/load_store_elimination.cc', [
    ('whichread', '''                        int16_t declaring_class_def_index) {
''', '''                        intptr_t declaring_class_def_index) {  // MEGLER: whichread
''', 'replace'),
    ('whichwritten', '''                        int16_t declaring_class_def_index,
''', '''                        intptr_t declaring_class_def_index,  // MEGLER: whichwritten
''', 'replace'),
    ('whichinstanceget', '''  void VisitInstanceFieldGet(HInstanceFieldGet* instruction) OVERRIDE {
    HInstruction* obj = instruction->InputAt(0);
    size_t offset = instruction->GetFieldInfo().GetFieldOffset().SizeValue();
    int16_t declaring_class_def_index''', '''  void VisitInstanceFieldGet(HInstanceFieldGet* instruction) OVERRIDE {  // MEGLER: whichinstanceget
    HInstruction* obj = instruction->InputAt(0);
    size_t offset = instruction->GetFieldInfo().GetFieldOffset().SizeValue();
    intptr_t declaring_class_def_index''', 'replace'),
    ('whichinstanceset', '''  void VisitInstanceFieldSet(HInstanceFieldSet* instruction) OVERRIDE {
    HInstruction* obj = instruction->InputAt(0);
    size_t offset = instruction->GetFieldInfo().GetFieldOffset().SizeValue();
    int16_t declaring_class_def_index''', '''  void VisitInstanceFieldSet(HInstanceFieldSet* instruction) OVERRIDE {  // MEGLER: whichinstanceset
    HInstruction* obj = instruction->InputAt(0);
    size_t offset = instruction->GetFieldInfo().GetFieldOffset().SizeValue();
    intptr_t declaring_class_def_index''', 'replace'),
    ('whichstaticget', '''  void VisitStaticFieldGet(HStaticFieldGet* instruction) OVERRIDE {
    HInstruction* cls = instruction->InputAt(0);
    size_t offset = instruction->GetFieldInfo().GetFieldOffset().SizeValue();
    int16_t declaring_class_def_index''', '''  void VisitStaticFieldGet(HStaticFieldGet* instruction) OVERRIDE {  // MEGLER: whichstaticget
    HInstruction* cls = instruction->InputAt(0);
    size_t offset = instruction->GetFieldInfo().GetFieldOffset().SizeValue();
    intptr_t declaring_class_def_index''', 'replace'),
    ('whichstaticset', '''  void VisitStaticFieldSet(HStaticFieldSet* instruction) OVERRIDE {
    HInstruction* cls = instruction->InputAt(0);
    size_t offset = instruction->GetFieldInfo().GetFieldOffset().SizeValue();
    int16_t declaring_class_def_index''', '''  void VisitStaticFieldSet(HStaticFieldSet* instruction) OVERRIDE {  // MEGLER: whichstaticset
    HInstruction* cls = instruction->InputAt(0);
    size_t offset = instruction->GetFieldInfo().GetFieldOffset().SizeValue();
    intptr_t declaring_class_def_index''', 'replace'),
])

# An app's splits are compiled after its base, each by a run of dex2oat of its own in the same process, with the DEX files
# of the base, of the splits before it and of the framework as its context. All of those were gone over anew for every
# split, and taken out of the APK again where they lie compressed there: more than a second of each split's compile on a
# phone, whatever the split's own size. What this process has found good is good (its checksum is worked out anew all the
# same), and what is taken out of an APK stays until the last split has seen it (--megler-keep-context).
patch('libdexfile/dex/dex_file_verifier.h', [
    ('goodheads', '''  const std::string& FailureReason() const {
    return failure_reason_;
  }
''', '''
  // MEGLER: goodheads -- the DEX files found good in this process, by the head of each: its version, checksum, signature
  // (SHA-1) and size. One opened with such a head, and with the contents that checksum is of, need not be gone over again.
  static constexpr size_t kMeglerHeadSize = offsetof(DexFile::Header, header_size_);
  static void MeglerFoundGood(const uint8_t* head);
  static bool MeglerIsFoundGood(const uint8_t* head);
''', 'after'),
    ('goodsummed', '''  // MEGLER: classdefoftype -- the file's first class definition of a type, null where it has none: by a table made when it
''', '''  bool megler_summed_ = false;  // MEGLER: goodsummed -- the checksum in the header is that of the contents.

''', 'before'),
])
patch('libdexfile/dex/dex_file_verifier.cc', [
    ('goodincludes', '''#include <limits>
#include <memory>
''', '''#include <mutex>  // MEGLER: goodincludes
#include <set>
#include <string>
''', 'after'),
    ('goodlist', '''bool DexFileVerifier::Verify(const DexFile* dex_file,
''', '''// MEGLER: goodlist
struct MeglerGoodHeads {
  std::mutex lock;
  std::set<std::string> heads;

  static MeglerGoodHeads& Get() {
    static MeglerGoodHeads* const good = new MeglerGoodHeads;  // (Never taken down: threads may ask as the process ends.)
    return *good;
  }
};

void DexFileVerifier::MeglerFoundGood(const uint8_t* head) {
  MeglerGoodHeads& good = MeglerGoodHeads::Get();
  std::lock_guard<std::mutex> lock(good.lock);
  good.heads.emplace(reinterpret_cast<const char*>(head), kMeglerHeadSize);
}

bool DexFileVerifier::MeglerIsFoundGood(const uint8_t* head) {
  MeglerGoodHeads& good = MeglerGoodHeads::Get();
  std::lock_guard<std::mutex> lock(good.lock);
  return good.heads.count(std::string(reinterpret_cast<const char*>(head), kMeglerHeadSize)) != 0u;
}

''', 'before'),
    ('goodsum', '''  uint32_t adler_checksum = dex_file_->CalculateChecksum();
''', '''  megler_summed_ = adler_checksum == header_->checksum_;  // MEGLER: goodsum
''', 'after'),
    ('goodbefore', '''  // Check the map section.
  if (!CheckMap()) {
    return false;
  }
''', '''  if (megler_summed_ && MeglerIsFoundGood(begin_)) {  // MEGLER: goodbefore
    return true;
  }

''', 'before'),
    ('goodnow', '''  // Check references from one section to another.
  if (!CheckInterSection()) {
    return false;
  }
''', '''
  if (megler_summed_) {  // MEGLER: goodnow
    MeglerFoundGood(begin_);
  }
''', 'after'),
])
patch('runtime/zip_archive.h', [
    ('entryinto', '''  MemMap* MapDirectlyOrExtract(const char* zip_filename,
''', '''  // MEGLER: entryinto -- the entry's contents put into memory of the caller's, of GetUncompressedLength().
  bool MeglerExtractInto(uint8_t* memory, std::string* error_msg);

''', 'before'),
])
patch('runtime/zip_archive.cc', [
    ('entryfilled', '''MemMap* ZipEntry::MapDirectlyFromFile(const char* zip_filename, std::string* error_msg) {
''', '''bool ZipEntry::MeglerExtractInto(uint8_t* memory, std::string* error_msg) {  // MEGLER: entryfilled
  const int32_t error = ExtractToMemory(handle_, zip_entry_, memory, GetUncompressedLength());
  if (error) {
    *error_msg = std::string(ErrorCodeString(error));
  }
  return error == 0;
}

''', 'before'),
])
patch('runtime/dex/art_dex_file_loader.h', [
    ('extractedkeep', '''  virtual ~ArtDexFileLoader() { }
''', '''
  // MEGLER: extractedkeep -- whether the DEX files taken out of APKs from now on, on so many threads, stay in memory for
  // whoever opens them next: this run of dex2oat or the next one in the process. Told not to, it lets go of those it has.
  static void MeglerKeepExtracted(bool keep, size_t threads);
''', 'after'),
])
patch('runtime/dex/art_dex_file_loader.cc', [
    ('extractedincludes', '''#include "android-base/stringprintf.h"

#include "base/file_magic.h"
''', '''#include <algorithm>  // MEGLER: extractedincludes
#include <atomic>
#include <memory>
#include <mutex>
#include <vector>

#include "megler/parallel.h"

''', 'before'),
    ('openedincludes', '''#include "dex/standard_dex_file.h"
#include "zip_archive.h"
''', '''#include "runtime.h"  // MEGLER: openedincludes
''', 'after'),
    ('extractedlist', '''static constexpr OatDexFile* kNoOatDexFile = nullptr;
''', '''
// MEGLER: extractedlist -- a DEX file taken out of an APK, by where it was opened from and what the APK says of it. In
// memory of its own: no MemMap outlives the runtime it was made under.
struct MeglerExtracted {
  MeglerExtracted(const std::string& location, uint32_t crc, void* memory, size_t size)
      : location(location), crc(crc), begin(static_cast<uint8_t*>(memory)), size(size) { }
  ~MeglerExtracted() { munmap(begin, size); }

  const std::string location;
  const uint32_t crc;
  uint8_t* const begin;
  const size_t size;
};

class MeglerExtractedContainer : public DexFileContainer {
 public:
  explicit MeglerExtractedContainer(std::shared_ptr<MeglerExtracted> extracted) : extracted_(std::move(extracted)) { }
  int GetPermissions() OVERRIDE { return PROT_READ; }
  bool IsReadOnly() OVERRIDE { return true; }
  bool EnableWrite() OVERRIDE { return false; }
  bool DisableWrite() OVERRIDE { return true; }

 private:
  const std::shared_ptr<MeglerExtracted> extracted_;
};

static std::mutex g_megler_extracted_lock;
static size_t g_megler_extract_threads = 0u;  // 0: nothing is kept.
static std::vector<std::shared_ptr<MeglerExtracted>>* g_megler_extracted = nullptr;

void ArtDexFileLoader::MeglerKeepExtracted(bool keep, size_t threads) {
  std::lock_guard<std::mutex> lock(g_megler_extracted_lock);
  g_megler_extract_threads = keep ? std::max<size_t>(threads, 1u) : 0u;
  if (!keep) {
    delete g_megler_extracted;
    g_megler_extracted = nullptr;
  } else if (g_megler_extracted == nullptr) {
    g_megler_extracted = new std::vector<std::shared_ptr<MeglerExtracted>>;
  }
}

// The entry's contents where such are kept, taken out now if nobody has yet. Null where they are not kept, where they lie
// in the APK as they are, or where they cannot be had: whoever goes on without them says why.
static std::shared_ptr<MeglerExtracted> MeglerExtract(const std::string& location, ZipEntry* entry) {
  const size_t size = entry->GetUncompressedLength();
  {
    std::lock_guard<std::mutex> lock(g_megler_extracted_lock);
    if (g_megler_extract_threads == 0u || size == 0u || entry->IsUncompressed()) {
      return nullptr;
    }
    for (const std::shared_ptr<MeglerExtracted>& one : *g_megler_extracted) {
      if (one->crc == entry->GetCrc32() && one->size == size && one->location == location) {
        return one;
      }
    }
  }
  void* const memory = mmap(nullptr, size, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
  if (memory == MAP_FAILED) {
    return nullptr;
  }
  std::shared_ptr<MeglerExtracted> extracted(new MeglerExtracted(location, entry->GetCrc32(), memory, size));
  std::string error;
  if (!entry->MeglerExtractInto(extracted->begin, &error) || mprotect(memory, size, PROT_READ) != 0) {
    return nullptr;
  }
  std::lock_guard<std::mutex> lock(g_megler_extracted_lock);
  if (g_megler_extracted != nullptr) {
    g_megler_extracted->push_back(extracted);
  }
  return extracted;
}

// All of an APK's DEX files that are to be kept, taken out side by side.
static void MeglerExtractAll(const ZipArchive& zip_archive, const std::string& location) {
  size_t threads;
  {
    std::lock_guard<std::mutex> lock(g_megler_extracted_lock);
    threads = g_megler_extract_threads;
  }
  std::vector<std::unique_ptr<ZipEntry>> entries;
  while (threads > 1u) {
    std::string none;
    std::unique_ptr<ZipEntry> entry(
        zip_archive.Find(DexFileLoader::GetMultiDexClassesDexName(entries.size()).c_str(), &none));
    if (entry == nullptr) {
      break;
    }
    entries.push_back(std::move(entry));
  }
  megler::ParallelFor(entries.size(), threads, [&](size_t i) {
    MeglerExtract(DexFileLoader::GetMultiDexLocation(i, location.c_str()), entries[i].get());
  });
}
''', 'after'),
    # A running app's DEX files, taken out of an APK or viewed in it, are the same memory for whoever opens the same one while
    # it is open. The app's processes are scopes of one process here, and each had the whole APK's of its own: of an app not
    # compiled yet Bilibili's thirty, 222 MB, four times over -- 889 of the 2048 MB a 32-bit process has addresses for, and
    # none left as its download process began (issue #150). Nor is a file verified again that has been.
    ('openedlist', '''bool ArtDexFileLoader::GetMultiDexChecksums(const char* filename,
''', '''// MEGLER: openedlist -- the DEX files a running app has open, by where they were opened from and what the APK says of them.
struct MeglerOpened {
  std::string location;
  uint32_t crc;
  size_t size;
  std::weak_ptr<MemMap> map;
};

class MeglerOpenedContainer : public DexFileContainer {
 public:
  explicit MeglerOpenedContainer(std::shared_ptr<MemMap> map) : map_(std::move(map)) { }
  int GetPermissions() OVERRIDE { return map_->GetProtect(); }
  bool IsReadOnly() OVERRIDE { return GetPermissions() == PROT_READ; }
  bool EnableWrite() OVERRIDE { return false; }  // Others may read it.
  bool DisableWrite() OVERRIDE { return IsReadOnly() || map_->Protect(PROT_READ); }

 private:
  const std::shared_ptr<MemMap> map_;
};

static std::mutex g_megler_opened_lock;
static std::vector<MeglerOpened>* g_megler_opened = nullptr;
static std::atomic<size_t> g_megler_again_files { 0u };  // Opened again, since it was last said.
static std::atomic<size_t> g_megler_again_bytes { 0u };

// The file's memory where it is open already in this app; null otherwise, and wherever no app runs.
static std::shared_ptr<MemMap> MeglerOpenedBefore(const std::string& location, ZipEntry* entry) {
  std::lock_guard<std::mutex> lock(g_megler_opened_lock);
  if (g_megler_opened != nullptr) {
    for (const MeglerOpened& one : *g_megler_opened) {
      if (one.crc == entry->GetCrc32() && one.size == entry->GetUncompressedLength() && one.location == location) {
        std::shared_ptr<MemMap> map = one.map.lock();
        if (map != nullptr) {
          g_megler_again_files++;
          g_megler_again_bytes += one.size;
          return map;
        }
      }
    }
  }
  return nullptr;
}

// A file opened now, verified and read-only: whoever opens it next has this memory, for as long as somebody has it.
static void MeglerNowOpened(const std::string& location, ZipEntry* entry, const std::shared_ptr<MemMap>& map) {
  Runtime* runtime = Runtime::Current();
  if (runtime == nullptr || runtime->IsAotCompiler()) {
    return;
  }
  std::lock_guard<std::mutex> lock(g_megler_opened_lock);
  if (g_megler_opened == nullptr) {
    g_megler_opened = new std::vector<MeglerOpened>;
  }
  g_megler_opened->erase(std::remove_if(g_megler_opened->begin(),
                                        g_megler_opened->end(),
                                        [](const MeglerOpened& one) { return one.map.expired(); }),
                         g_megler_opened->end());
  g_megler_opened->push_back(MeglerOpened { location, entry->GetCrc32(), entry->GetUncompressedLength(), map });
}

''', 'before'),
    ('extractedhere', '''  std::unique_ptr<MemMap> map;
  if (zip_entry->IsUncompressed()) {
    if (!zip_entry->IsAlignedTo(alignof(DexFile::Header))) {
''', '''  const std::shared_ptr<MeglerExtracted> megler_extracted = MeglerExtract(location, zip_entry.get());  // MEGLER: extractedhere
  std::shared_ptr<MemMap> megler_opened = MeglerOpenedBefore(location, zip_entry.get());
  const bool megler_again = megler_opened != nullptr;
  std::unique_ptr<MemMap> map;
  if (!megler_again && zip_entry->IsUncompressed()) {
    if (!zip_entry->IsAlignedTo(alignof(DexFile::Header))) {
''', 'replace'),
    ('extractedelse', '''  if (map == nullptr) {
    // Default path for compressed ZIP entries,
    // and fallback for stored ZIP entries.
    map.reset(zip_entry->ExtractToMemMap(location.c_str(), entry_name, error_msg));
  }

  if (map == nullptr) {
    *error_msg = StringPrintf("Failed to extract '%s' from '%s': %s", entry_name, location.c_str(),
''', '''  if (map == nullptr && megler_extracted == nullptr && !megler_again) {  // MEGLER: extractedelse
    // Default path for compressed ZIP entries,
    // and fallback for stored ZIP entries.
    map.reset(zip_entry->ExtractToMemMap(location.c_str(), entry_name, error_msg));
  }

  if (map == nullptr && megler_extracted == nullptr && !megler_again) {
    *error_msg = StringPrintf("Failed to extract '%s' from '%s': %s", entry_name, location.c_str(),
''', 'replace'),
    ('extractedopened', '''  std::unique_ptr<DexFile> dex_file = OpenCommon(map->Begin(),
                                                 map->Size(),
                                                 /*data_base*/ nullptr,
                                                 /*data_size*/ 0u,
                                                 location,
                                                 zip_entry->GetCrc32(),
                                                 kNoOatDexFile,
                                                 verify,
                                                 verify_checksum,
                                                 error_msg,
                                                 std::make_unique<MemMapContainer>(std::move(map)),
                                                 &verify_result);
''', '''  // MEGLER: extractedopened
  std::unique_ptr<DexFileContainer> megler_container;
  if (map != nullptr) {
    megler_opened = std::move(map);
  }
  const uint8_t* const megler_begin = megler_extracted != nullptr ? megler_extracted->begin : megler_opened->Begin();
  const size_t megler_size = megler_extracted != nullptr ? megler_extracted->size : megler_opened->Size();
  if (megler_extracted != nullptr) {
    megler_container.reset(new MeglerExtractedContainer(megler_extracted));
  } else {
    megler_container.reset(new MeglerOpenedContainer(megler_opened));
  }
  std::unique_ptr<DexFile> dex_file = OpenCommon(megler_begin,
                                                 megler_size,
                                                 /*data_base*/ nullptr,
                                                 /*data_size*/ 0u,
                                                 location,
                                                 zip_entry->GetCrc32(),
                                                 kNoOatDexFile,
                                                 verify && !megler_again,
                                                 verify_checksum && !megler_again,
                                                 error_msg,
                                                 std::move(megler_container),
                                                 &verify_result);
''', 'replace'),
    ('openedsaid', '''      if (i == std::numeric_limits<size_t>::max()) {
        LOG(ERROR) << "Overflow in number of dex files!";
        break;
      }
    }

''', '''    const size_t megler_files = g_megler_again_files.exchange(0u);  // MEGLER: openedsaid
    const size_t megler_bytes = g_megler_again_bytes.exchange(0u);
    if (megler_files != 0u) {
      LOG(INFO) << megler_files << " of the DEX files of " << location << " were open already in this app: the same memory, "
                << megler_bytes / 1024u << " KB";
    }

''', 'after'),
    ('openednow', '''  *error_code = ZipOpenErrorCode::kNoError;
  return dex_file;
}

// Technically we do not have a limitation with respect to the number of dex files that can be in a
''', '''  if (megler_opened != nullptr && !megler_again) {  // MEGLER: openednow
    MeglerNowOpened(location, zip_entry.get(), megler_opened);
  }
''', 'before'),
    ('extractedahead', '''  DCHECK(dex_files != nullptr) << "DexFile::OpenFromZip: out-param is nullptr";
''', '''  MeglerExtractAll(zip_archive, location);  // MEGLER: extractedahead
''', 'after'),
])
patch('dex2oat/dex2oat.cc', [
    ('keptinclude', '''#include "dex/dex_file-inl.h"
''', '''#include "dex/art_dex_file_loader.h"  // MEGLER: keptinclude
''', 'before'),
    ('keptflag', '''// MEGLER: togetherflag -- the DEX files gone over at once whatever the filter (--megler-dex-files-together).
''', '''// MEGLER: keptflag -- more runs with this one's context, and maybe more to it, follow in this process (--megler-keep-context).
static bool g_megler_keep_context = false;

''', 'before'),
    ('keptargument', '''  g_megler_dex_files_together = false;  // MEGLER: togetherargument
''', '''  g_megler_keep_context = false;  // MEGLER: keptargument
  argc = std::remove_if(argv, argv + argc, [](const char* argument) {
    const bool keep = strcmp(argument, "--megler-keep-context") == 0;
    g_megler_keep_context |= keep;
    return keep;
  }) - argv;

''', 'before'),
    ('keptcontext', '''      if (!class_loader_context_->OpenDexFiles(runtime_->GetInstructionSet(), classpath_dir_)) {
        // Do not abort if we couldn't open files from the classpath. They might be
        // apks without dex files and right now are opening flow will fail them.
        LOG(WARNING) << "Failed to open classpath dex files";
      }
''', '''      ArtDexFileLoader::MeglerKeepExtracted(true, thread_count_);  // MEGLER: keptcontext
      if (!class_loader_context_->OpenDexFiles(runtime_->GetInstructionSet(), classpath_dir_)) {
        // Do not abort if we couldn't open files from the classpath. They might be
        // apks without dex files and right now are opening flow will fail them.
        LOG(WARNING) << "Failed to open classpath dex files";
      }
      ArtDexFileLoader::MeglerKeepExtracted(g_megler_keep_context, thread_count_);
''', 'replace'),
])

# An app image (--app-image-file): the classes an app's profile names, loaded and linked, for ART to map as the app starts. Its writer takes the app's
# class loader for the only one with classes; Megler's framework has a loader of its own, the app's parent, and the libraries of an
# older Android another. Their classes are none of the image's (PruneAppImageClassInternal), and neither are their tables.
patch('dex2oat/linker/image_writer.h', [
    ('apploaderfield', '''  std::unordered_set<mirror::ClassLoader*> class_loaders_;
''', '''
  // MEGLER: apploaderfield -- the loader of the DEX files that are compiled; those with a class table beside it are its parents.
  mirror::ClassLoader* megler_app_loader_ = nullptr;
''', 'after'),
])
patch('dex2oat/linker/image_writer.cc', [
    ('apploaderchild', '''      DCHECK(class_loader_ == nullptr);
      class_loader_ = class_loader;
''', '''      // MEGLER: apploaderchild -- the one that is no other's parent.
      bool megler_parent = false;
      for (ObjPtr<mirror::ClassLoader> child = class_loader_; child != nullptr; child = child->GetParent()) {
        megler_parent |= child == class_loader;
      }
      if (!megler_parent) {
        class_loader_ = class_loader;
      }
''', 'replace'),
    ('apploaderkept', '''    DCHECK_EQ(class_loader != nullptr, compile_app_image_);
''', '''    megler_app_loader_ = class_loader.Ptr();  // MEGLER: apploaderkept
''', 'after'),
    ('apploadercaches', '''    // Pass the class loader associated with the DexCache. This can either be
''', '''    if (!IsInBootImage(dex_cache.Ptr()) &&  // MEGLER: apploadercaches -- (the framework's go with its classes)
        dex_file_oat_index_map_.find(dex_cache->GetDexFile()) == dex_file_oat_index_map_.end()) {
      continue;
    }
''', 'before'),
    ('apploadertable', '''      if (class_loader->GetClassTable() != nullptr) {
''', '''      if (class_loader->GetClassTable() != nullptr && class_loader == megler_app_loader_) {  // MEGLER: apploadertable
''', 'replace'),
])

# And one such image in a process: another of the app's processes that is hosted in this one opens the app's code for a loader of its own (megler.Processes). ART
# put the image in a second time, at another place, every address in it written anew, and then found the loader none it knows: 0.4 s for nothing. That
# loader's classes are made as they are asked for.
patch('runtime/oat_file_assistant.cc', [
    ('apploaderonce', '''  std::string error_msg;
  ScopedObjectAccess soa(Thread::Current());
  std::unique_ptr<gc::space::ImageSpace> ret =
''', '''  std::string error_msg;
  ScopedObjectAccess soa(Thread::Current());
  // MEGLER: apploaderonce
  for (gc::space::ContinuousSpace* space : Runtime::Current()->GetHeap()->GetContinuousSpaces()) {
    if (space->IsImageSpace() && art_file == space->GetName()) {
      return nullptr;
    }
  }
  std::unique_ptr<gc::space::ImageSpace> ret =
''', 'replace'),
])

# An image of classes named by a list (--image-classes, tools/android9-art-image.sh). A class that an earlier DEX file of the boot class path has too -- Megler's
# libcore overlay is ahead of Android's files -- is that file's: the later one's methods of the same name are none of the image's, and the writer ended on
# the first that the overlay's class has not (Duration.toSeconds of core-oj.jar).
patch('dex2oat/linker/oat_writer.cc', [
    ('imageclassof', '''    return writer_->GetCompilerDriver()->IsImageClass(class_descriptor);
''', '''    if (!writer_->GetCompilerDriver()->IsImageClass(class_descriptor)) {
      return false;
    }
    // MEGLER: imageclassof -- the class of that name is this DEX file's, not an earlier one's.
    Thread* self = Thread::Current();
    ObjPtr<mirror::Class> klass = class_linker_->LookupResolvedType(
        dex_file_->GetClassDef(class_def_index_).class_idx_,
        class_linker_->FindDexCache(self, *dex_file_),
        class_loader_);
    return klass == nullptr || &klass->GetDexFile() == dex_file_;
''', 'replace'),
])

# What an app runs on this phone, noted as it runs by ART's profile saver (core/src/artvm/mg_artvm.c, own_profile_ready) into a file that begins as the profile the
# app's APK brings. The DEX files that profile names are made the opened files' own first, each known by its checksum, as for a compile ("profilekeys"): else what is
# noted would stand beside them, and a compile take one of the two. And what the start came to is written as soon as it is known: ART waits for the JIT to have
# compiled something more, which in an app compiled ahead of time comes late or never.
patch('runtime/jit/profile_compilation_info.h', [
    ('ownprofilenames', '''  bool UpdateProfileKeys(const std::vector<std::unique_ptr<const DexFile>>& dex_files);
''', '''
  // MEGLER: ownprofilenames -- the DEX files that both have, by their checksums, named as `other` names them.
  void MeglerNamesOf(const ProfileCompilationInfo& other);
''', 'after'),
])
patch('runtime/jit/profile_compilation_info.cc', [
    ('ownprofilenamesbody', '''bool ProfileCompilationInfo::UpdateProfileKeys(
''', '''// MEGLER: ownprofilenamesbody
void ProfileCompilationInfo::MeglerNamesOf(const ProfileCompilationInfo& other) {
  for (const DexFileData* dex_data : other.info_) {
    MeglerNameDexFile(dex_data->profile_key, dex_data->checksum);
  }
}

''', 'before'),
])
patch('runtime/jit/profile_saver.cc', [
    ('ownprofilejust', '''void ProfileSaver::Run() {
''', '''// MEGLER: ownprofilejust -- the start's classes and methods have just been looked through: not again for the save that follows (the saver's thread alone).
static bool g_megler_just_fetched = false;

''', 'before'),
    ('ownprofileatonce', '''  FetchAndCacheResolvedClassesAndMethods(/*startup*/ true);
''', '''  if (!ShuttingDown(self)) {  // MEGLER: ownprofileatonce
    g_megler_just_fetched = true;
    ProcessProfilingInfo(/*force_save*/false, /*number_of_new_methods*/nullptr);
  }
''', 'after'),
    ('ownprofilefetched', '''  FetchAndCacheResolvedClassesAndMethods(/*startup*/ false);
''', '''  if (g_megler_just_fetched) {  // MEGLER: ownprofilefetched
    g_megler_just_fetched = false;
  } else {
    FetchAndCacheResolvedClassesAndMethods(/*startup*/ false);
  }
''', 'replace'),
    ('ownprofilekeys', '''      uint64_t last_save_number_of_methods = info.GetNumberOfMethods();
''', '''      {  // MEGLER: ownprofilekeys
        auto megler_noted = profile_cache_.find(filename);
        if (megler_noted != profile_cache_.end()) {
          info.MeglerNamesOf(*megler_noted->second);
        }
      }
''', 'before'),
])

# A class of a parent's that the parent has made already. The system class loader has Megler's framework, and every app's loader is below it, so an app's first use of
# each of the framework's classes comes this way. ART went on to define the class once more -- memory for it, its DEX file's cache looked up, its lock -- and found as it put it into
# the loader's table that it was there. On Android the parent is the boot class path, whose classes it does look up first (FindClassInBootClassLoaderClassPath).
PARENT_FOUND = '''      {  // MEGLER: parentfound
        ObjPtr<mirror::Class> found = LookupClass(soa.Self(), descriptor, hash, class_loader.Get());
        if (found != nullptr) {
          ret = EnsureResolved(soa.Self(), descriptor, found);
          if (ret == nullptr) {
            CHECK(soa.Self()->IsExceptionPending()) << descriptor;
            soa.Self()->ClearException();
          }
          return false;
        }
      }
'''
RUNNING_ONLY += [PARENT_FOUND]
patch('runtime/class_linker.cc', [
    ('parentfound', '''      ObjPtr<mirror::Class> klass = DefineClass(soa.Self(),
                                                descriptor,
                                                hash,
                                                class_loader,
                                                *cp_dex_file,
                                                *dex_class_def);
''', PARENT_FOUND, 'before'),
])


# An image of the classes beside the code of a DEX file that a megler.ServiceClassLoader opens (--app-image-file: Google Play services' in every app, artvm/mg_artvm.c,
# GMS_IMAGE_AT): the class linker takes one for a PathClassLoader alone, by its exact class, and else gives it back, mapped and with every address in it written anew.
#   - "svcimage": the loader is a PathClassLoader here too (as in "svcpath").
SERVICE_IMAGE = ''' &&
        !MeglerIsServiceClassLoader(soa, class_loader->GetClass())  // MEGLER: svcimage
    '''
RUNNING_ONLY += [SERVICE_IMAGE]
patch('runtime/class_linker.cc', [
    ('svcimage', ''') {
      *error_msg = StringPrintf("Unknown class loader type %s",
''', SERVICE_IMAGE, 'before'),
])


# A monitor another thread holds: Megler is told of the wait as it begins and as it ends, with the holder's tid (MeglerLend, set by core/src/artvm/mg_artvm.c on BlackBerry 10
# alone, null elsewhere). Priorities are strict there and the processors two: what holds a monitor the app's main thread waits for stood behind every thread above it, 5.7 s of
# ten in TikTok Lite's first half minute, and has the waiter's priority meanwhile. Each turn of Lock's loop tells of its own wait: the holder may be another by then, or none.
# (monitor_lock_ is held at both calls: Megler's side takes locks of its own that nothing holds while it waits for one of ART's.)
# And a task another thread runs: FutureTask.get parks with the task as the thread's parkBlocker, whose `runner` is the thread that runs it, null before it is run. ART's park is
# Object.wait here (libcore's Thread.parkFor$), so it comes by Monitor::Wait. Asked only for a thread that has something to lend (MeglerLend's 2).
# A task still in its executor's queue has no runner to lend to (-1). The executor is found by its threads -- a java.lang.Thread whose target is a ThreadPoolExecutor's
# Worker, and in whose LinkedBlockingQueue the task is --, and all of them have the waiter's priority till it goes on (MeglerLend's 6): what stands before the task goes
# quicker too. Where there is none such the wait ends after 4 ms as if for no reason, which Object.wait and LockSupport.park may, and FutureTask.get parks again, for
# whoever runs the task by then.
# And a thread that is waited for itself: Thread.join, and Android's HandlerThread.getLooper, wait on the java.lang.Thread. One that has not run yet has no tid to lend to
# (-1 as well: both ask again in a loop).
MONITOR_LEND = r'''// MEGLER: lend
extern "C" {
__attribute__((visibility("default"))) int (*MeglerLend)(int owner_tid, int begins) = nullptr;
}

'''
MONITOR_RUNNER = r'''// MEGLER: lendrunner
// The tid of the thread that runs the java.util.concurrent.FutureTask the calling thread is about to park for, or of the thread whose peer `on` is, the object it is
// about to wait on; 0 for none, -1 for a task no thread runs yet and for a thread that has not run yet.
static pid_t MeglerRunnerWaitedFor(Thread* self, ObjPtr<mirror::Object> on) REQUIRES_SHARED(Locks::mutator_lock_) {
  if (MeglerLend == nullptr || self->GetPeer() == nullptr || MeglerLend(0, 2) == 0) {
    return 0;
  }
  static ArtField* blocker_field = nullptr;
  static ArtField* runner_field = nullptr;
  if (blocker_field == nullptr) {
    blocker_field = self->DecodeJObject(WellKnownClasses::java_lang_Thread)->AsClass()->FindDeclaredInstanceField("parkBlocker", "Ljava/lang/Object;");
    if (blocker_field == nullptr) {
      return 0;
    }
  }
  ObjPtr<mirror::Object> task = blocker_field->GetObject(self->GetPeer());
  ObjPtr<mirror::Object> runner = nullptr;
  if (task == nullptr) {
    // MEGLER: lendthread
    if (on == nullptr || !self->DecodeJObject(WellKnownClasses::java_lang_Thread)->AsClass()->IsAssignableFrom(on->GetClass())) {
      return 0;
    }
    runner = on;
  } else {
    ObjPtr<mirror::Class> k = task->GetClass();
    while (k != nullptr && !k->DescriptorEquals("Ljava/util/concurrent/FutureTask;")) {
      k = k->GetSuperClass();
    }
    if (k == nullptr || (runner_field == nullptr && (runner_field = k->FindDeclaredInstanceField("runner", "Ljava/lang/Thread;")) == nullptr)) {
      return 0;
    }
    runner = runner_field->GetObject(task);
    if (runner == nullptr) {
      return -1;
    }
  }
  // (Under the lock a thread's end needs, its native half is there where its peer says so.)
  MutexLock mu(self, *Locks::thread_list_lock_);
  Thread* t = reinterpret_cast<Thread*>(static_cast<uintptr_t>(jni::DecodeArtField(WellKnownClasses::java_lang_Thread_nativePeer)->GetLong(runner)));
  if (t == nullptr || t == self) {
    return 0;
  }
  return t->GetTid() != 0 ? t->GetTid() : -1;
}

// The threads of the executor in whose queue the FutureTask is that the calling thread is about to park for: their tids, how many.
static int MeglerPoolWaitedFor(Thread* self, pid_t* tids, int most) REQUIRES_SHARED(Locks::mutator_lock_) {
  static ArtField* blocker_field = nullptr;
  static ArtField* target_field = nullptr;
  static ArtField* pool_field = nullptr;
  static ArtField* queue_field = nullptr;
  static ArtField* head_field = nullptr;
  static ArtField* next_field = nullptr;
  static ArtField* item_field = nullptr;
  ObjPtr<mirror::Class> thread_class = self->DecodeJObject(WellKnownClasses::java_lang_Thread)->AsClass();
  if (blocker_field == nullptr) {
    blocker_field = thread_class->FindDeclaredInstanceField("parkBlocker", "Ljava/lang/Object;");
    target_field = thread_class->FindDeclaredInstanceField("target", "Ljava/lang/Runnable;");
    if (blocker_field == nullptr || target_field == nullptr) {
      return 0;
    }
  }
  ObjPtr<mirror::Object> task = blocker_field->GetObject(self->GetPeer());
  ObjPtr<mirror::Object> pools[16];
  bool has[16];
  int n = 0, npools = 0;
  if (task == nullptr) {
    return 0;
  }
  MutexLock mu(self, *Locks::thread_list_lock_);
  for (Thread* t : Runtime::Current()->GetThreadList()->GetList()) {
    ObjPtr<mirror::Object> peer = t != self ? t->GetPeerFromOtherThread() : nullptr;
    ObjPtr<mirror::Object> worker = peer != nullptr ? target_field->GetObject(peer) : nullptr;
    if (worker == nullptr || !worker->GetClass()->DescriptorEquals("Ljava/util/concurrent/ThreadPoolExecutor$Worker;")) {
      continue;
    }
    if (pool_field == nullptr) {
      pool_field = worker->GetClass()->FindDeclaredInstanceField("this$0", "Ljava/util/concurrent/ThreadPoolExecutor;");
      if (pool_field == nullptr) {
        return 0;
      }
    }
    ObjPtr<mirror::Object> pool = pool_field->GetObject(worker);
    int k = 0;
    while (k < npools && pools[k] != pool) {
      k++;
    }
    if (k == npools) {
      if (pool == nullptr || npools == static_cast<int>(arraysize(pools))) {
        continue;
      }
      if (queue_field == nullptr) {
        ObjPtr<mirror::Class> c = pool->GetClass();
        while (c != nullptr && !c->DescriptorEquals("Ljava/util/concurrent/ThreadPoolExecutor;")) {
          c = c->GetSuperClass();
        }
        queue_field = c != nullptr ? c->FindDeclaredInstanceField("workQueue", "Ljava/util/concurrent/BlockingQueue;") : nullptr;
        if (queue_field == nullptr) {
          return 0;
        }
      }
      ObjPtr<mirror::Object> queue = queue_field->GetObject(pool);
      pools[npools] = pool;
      has[npools] = false;
      if (queue != nullptr && queue->GetClass()->DescriptorEquals("Ljava/util/concurrent/LinkedBlockingQueue;")) {
        if (head_field == nullptr) {
          head_field = queue->GetClass()->FindDeclaredInstanceField("head", "Ljava/util/concurrent/LinkedBlockingQueue$Node;");
        }
        ObjPtr<mirror::Object> node = head_field != nullptr ? head_field->GetObject(queue) : nullptr;
        if (node != nullptr && next_field == nullptr) {
          item_field = node->GetClass()->FindDeclaredInstanceField("item", "Ljava/lang/Object;");
          next_field = node->GetClass()->FindDeclaredInstanceField("next", "Ljava/util/concurrent/LinkedBlockingQueue$Node;");
        }
        // (Its locks are not taken: one taken out meanwhile names itself as the next.)
        for (int steps = 0; node != nullptr && next_field != nullptr && item_field != nullptr && steps < 3000 && !has[npools]; steps++) {
          ObjPtr<mirror::Object> next = next_field->GetObject(node);
          if (next == node) {
            break;
          }
          has[npools] = item_field->GetObject(node) == task;
          node = next;
        }
      }
      npools++;
    }
    if (has[k] && n < most) {
      tids[n++] = t->GetTid();
    }
  }
  return n;
}

'''
# A wait of one thread left from outside (megler.Native.mayLeave and leaveWait, for megler.Processes): the main thread runs the code of every process of the app's here, and starts
# each; where one ends meanwhile, by a thread the main one waits for there, that wait would last for ever (WeChat's ":tools", site report #402). ART's tools interface stops a thread
# with an exception of the caller's so (openjdkjvmti/ti_thread.cc, StopThread); this one only while the thread says it may be, and only out of a wait of Java's: Object.wait and
# Thread.sleep, which park, locks and latches are made of, throw it as they come back. Not out of the runtime's own, for another thread to have a class ready: thrown there it would mark
# that class, which may be everybody's, as one that failed (ClassLinker::WaitForInitializeClass).
LEAVE_WAIT = r'''// MEGLER: leavewait
static Atomic<Thread*> megler_may_leave(nullptr);
static Atomic<bool> megler_waits(false);     // that thread is in a wait of Java's

extern "C" __attribute__((visibility("default"))) void MeglerMayLeave(JNIEnv* env, int on) {
  ScopedObjectAccess soa(env);
  Thread* const self = soa.Self();
  // What it was to leave with is over with that code, or it is in another's now. (Runnable here, so that no other thread is just setting one: that is done with this one stopped.)
  if (megler_may_leave.LoadSequentiallyConsistent() == self && self->IsAsyncExceptionPending()) {
    self->ObserveAsyncException();
    self->ClearException();
  }
  if (on != 0) {
    megler_may_leave.StoreSequentiallyConsistent(self);
  } else if (megler_may_leave.LoadSequentiallyConsistent() == self) {
    megler_may_leave.StoreSequentiallyConsistent(nullptr);
  }
}

extern "C" __attribute__((visibility("default"))) int MeglerLeaveWait(JNIEnv* env, jobject throwable) {
  ScopedObjectAccess soa(env);
  Thread* const self = soa.Self();
  StackHandleScope<1> hs(self);
  struct Leave : public Closure {
    explicit Leave(Handle<mirror::Throwable> e) : exception(e), left(false) {}
    void Run(Thread* me) OVERRIDE REQUIRES_SHARED(Locks::mutator_lock_) {
      const ThreadState state = me->GetState();
      if (megler_may_leave.LoadSequentiallyConsistent() == me && megler_waits.LoadSequentiallyConsistent() &&
          (state == kWaiting || state == kTimedWaiting || state == kSleeping)) {
        me->SetAsyncException(exception.Get());
        me->Notify();
        left = true;
      }
    }
    Handle<mirror::Throwable> exception;
    bool left;
  };
  Leave leave(hs.NewHandle(soa.Decode<mirror::Throwable>(throwable)));
  Locks::thread_list_lock_->ExclusiveLock(self);
  Thread* const target = megler_may_leave.LoadSequentiallyConsistent();
  if (target == nullptr || target == self) {
    Locks::thread_list_lock_->ExclusiveUnlock(self);
    return 0;
  }
  return target->RequestSynchronousCheckpoint(&leave) && leave.left ? 1 : 0;
}

'''
# A thread of a process that has ended goes, with what it has of Java's on its stack (megler: artvm/mg_artvm.c, mg_artvm_leave). Each of the app's processes is threads of the one here, and
# the main thread of each of Chromium's -- "ChildProcessMain", a Java thread -- ends its process by _exit, called of its native code, called of Java's run(): ART had it in its list with
# frames its collections read, and so it stood there for good with its stack of 5 MB. Edge unpacks each component it fetches in a process of its own: eleven of them in the three minutes
# after it was opened, 55 MB, and the next page that needed a renderer of its own had no 96 MB left for its libchrome.so and stayed black (HP Elite x3, 0.1.0.1040). On Android the whole Java
# machine goes with the process. Not so a thread one of whose methods holds a lock: that would be held for good, by a thread ART knows nothing of any more.
# Nor one that waits in a native method of libcore's own (Linux.readBytes, accept, poll): the AsynchronousCloseMonitor on its stack is in a list each later one is put before.
FORGET_FRAMES = r'''// MEGLER: forgetframes
extern "C" __attribute__((visibility("default"))) int MeglerForgetFrames(JNIEnv* env) {
  struct HeldLocks : public StackVisitor {
    explicit HeldLocks(Thread* t) REQUIRES_SHARED(Locks::mutator_lock_)
        : StackVisitor(t, nullptr, StackVisitor::StackWalkKind::kIncludeInlinedFrames), any(false), waits(false) {}
    bool VisitFrame() OVERRIDE REQUIRES_SHARED(Locks::mutator_lock_) {
      ArtMethod* const m = GetMethod();
      if (m == nullptr || m->IsRuntimeMethod() || m->IsProxyMethod()) {
        return true;
      }
      if (m->IsNative()) {
        // (Where it waits in one of libcore's own, an AsynchronousCloseMonitor of that stack is in a list of the whole process's: the next thread to read would write into it.)
        const char* const of = m->GetDeclaringClassDescriptor();
        any = m->IsSynchronized() || (!waits && (strncmp(of, "Llibcore/", 9) == 0 || strncmp(of, "Ljava/", 6) == 0 || strncmp(of, "Lsun/", 5) == 0));
        waits = true;
        return !any;
      }
      // (As VisitLocks has it: no "tries", no lock taken.)
      CodeItemDataAccessor accessor(m->DexInstructionData());
      if (!accessor.HasCodeItem() || accessor.TriesSize() == 0) {
        return true;
      }
      const uint32_t dex_pc = GetDexPc(/* abort_on_failure */ false);
      if (dex_pc == dex::kDexNoIndex) {
        any = true;  // (where it is cannot be said)
        return false;
      }
      std::vector<verifier::MethodVerifier::DexLockInfo> taken;
      verifier::MethodVerifier::FindLocksAtDexPc(m, dex_pc, &taken);
      any = !taken.empty();
      return !any;
    }
    bool any;
    bool waits;  // the native method it waits in has been seen, the first of them
  };
  ScopedObjectAccess soa(env);
  Thread* const self = soa.Self();
  HeldLocks held(self);
  held.WalkStack();
  if (held.any) {
    return 0;
  }
  // (Runnable here: no collection reads them as they go.)
  const ManagedStack none;
  self->PopManagedStackFragment(none);
  *reinterpret_cast<BaseHandleScope**>(reinterpret_cast<uint8_t*>(self) + Thread::TopHandleScopeOffset<kRuntimePointerSize>().Int32Value()) = nullptr;
  return 1;
}

'''
patch('runtime/monitor.cc', [
    ('leavewait', 'void Monitor::Wait(Thread* self, mirror::Object *obj, int64_t ms, int32_t ns,\n                   bool interruptShouldThrow, ThreadState why) {\n', LEAVE_WAIT, 'before'),
    ('forgetframes', 'bool Monitor::IsValidLockWord(LockWord lock_word) {\n', FORGET_FRAMES, 'before'),
    ('leavewaitinclude', '#include "well_known_classes.h"\n', '#include "mirror/throwable.h"  // MEGLER: leavewaitinclude\n#include "thread_pool.h"  // (Closure)\n', 'before'),
    ('leavewaitthrows', '''  Monitor* mon = lock_word.FatLockMonitor();
  mon->Wait(self, ms, ns, interruptShouldThrow, why);
}
''', '''  Monitor* mon = lock_word.FatLockMonitor();
  const bool leaves = interruptShouldThrow && megler_may_leave.LoadSequentiallyConsistent() == self;  // MEGLER: leavewaitthrows
  if (UNLIKELY(leaves)) {
    megler_waits.StoreSequentiallyConsistent(true);
  }
  mon->Wait(self, ms, ns, interruptShouldThrow, why);
  if (UNLIKELY(leaves)) {
    megler_waits.StoreSequentiallyConsistent(false);
    if (self->IsAsyncExceptionPending()) {
      self->ObserveAsyncException();
    }
  }
}
''', 'replace'),
    ('lendinclude', '#include "lock_word-inl.h"\n', '#include "art_field-inl.h"  // MEGLER: lendinclude\n#include "jni_internal.h"\n#include "thread_list.h"\n', 'before'),
    ('lend', 'namespace art {\n\nusing android::base::StringPrintf;\n', MONITOR_LEND, 'before'),
    ('lendwait', '''          monitor_contenders_.Wait(self);  // Still contended so wait.
''', '''          const int megler_owner = MeglerLend != nullptr ? owner_->GetTid() : 0;  // MEGLER: lendwait
          if (megler_owner != 0) {
            MeglerLend(megler_owner, 1);
          }
          monitor_contenders_.Wait(self);  // Still contended so wait.
          if (megler_owner != 0) {
            MeglerLend(megler_owner, 0);
          }
''', 'replace'),
    ('lendrunner', 'void Monitor::Wait(Thread* self, int64_t ms, int32_t ns,\n                   bool interruptShouldThrow, ThreadState why) {\n', MONITOR_RUNNER, 'before'),
    ('lendpark', '''  DCHECK(self != nullptr);
  DCHECK(why == kTimedWaiting || why == kWaiting || why == kSleeping);

  monitor_lock_.Lock(self);
''', '''  DCHECK(self != nullptr);
  DCHECK(why == kTimedWaiting || why == kWaiting || why == kSleeping);

  const int megler_runner = why == kSleeping ? 0 : MeglerRunnerWaitedFor(self, GetObject());  // MEGLER: lendpark
  pid_t megler_pool[12];
  const int megler_npool = megler_runner == -1 ? MeglerPoolWaitedFor(self, megler_pool, arraysize(megler_pool)) : 0;
  monitor_lock_.Lock(self);
''', 'replace'),
    ('lendpoll', '''      if (why == kWaiting) {
        self->GetWaitConditionVariable()->Wait(self);
      } else {
''', '''      if (why == kWaiting && megler_runner == -1 && megler_npool == 0) {  // MEGLER: lendpoll
        self->GetWaitConditionVariable()->TimedWait(self, 4, 0);
      } else if (why == kWaiting) {
        self->GetWaitConditionVariable()->Wait(self);
      } else {
''', 'replace'),
    ('lendparkbegins', '''  AppendToWaitSet(self);
  ++num_waiters_;
  int prev_lock_count = lock_count_;
''', '''  if (megler_runner != 0) {  // MEGLER: lendparkbegins
    MeglerLend(megler_runner, 1);
    for (int k = 0; k < megler_npool; k++) {
      MeglerLend(megler_pool[k], 6);
    }
  }
''', 'before'),
    ('lendparkends', '''  {
    // We reset the thread's wait_monitor_ field after transitioning back to runnable so
''', '''  if (megler_runner != 0) {  // MEGLER: lendparkends
    MeglerLend(megler_runner, 0);
  }

''', 'before'),
])


# And a stop of all threads: the one that makes it -- the collector's, at a background thread's priority -- is above the app's for as long (MeglerLend's 3 and 4). What does
# not wait for it, a player's decoders, kept the processors from it meanwhile: a pause of TikTok Lite's took 572 ms on a BlackBerry Leap, and its sound broke off for 507.
# And so is each thread that runs yet and is to stop (5, with its tid), till it does: 1.3 s of a pause was the wait for one that had no processor to come to its next check on.
patch('runtime/thread_list.cc', [
    ('lendstopdecl', 'namespace art {\n\nusing android::base::StringPrintf;\n', 'extern "C" int (*MeglerLend)(int owner_tid, int begins);  // MEGLER: lendstopdecl (runtime/monitor.cc)\n\n', 'before'),
    ('lendstop', '''  {
    ScopedTrace trace("Suspending mutator threads");
''', '''  if (MeglerLend != nullptr) {  // MEGLER: lendstop
    MeglerLend(0, 3);
  }
''', 'before'),
    ('lendstophurry', '''        thread->ClearSuspendBarrier(&pending_threads);
        pending_threads.FetchAndSubSequentiallyConsistent(1);
      }
    }
  }

  // Wait for the barrier to be passed by all runnable threads. This wait
''', '''        thread->ClearSuspendBarrier(&pending_threads);
        pending_threads.FetchAndSubSequentiallyConsistent(1);
      } else if (MeglerLend != nullptr) {  // MEGLER: lendstophurry
        MeglerLend(thread->GetTid(), 5);
      }
    }
  }

  // Wait for the barrier to be passed by all runnable threads. This wait
''', 'replace'),
    ('lendstopover', '''  if (self != nullptr) {
    VLOG(threads) << *self << " ResumeAll complete";
''', '''  if (MeglerLend != nullptr) {  // MEGLER: lendstopover
    MeglerLend(0, 4);
  }

''', 'before'),
])


# Who made each global reference and who let go of it, the last of each a slot: "accessed deleted Global" ends the app where such a reference is used next, by whoever has
# it, and says nothing of who deleted it (Play Store on a BlackBerry Leap, one start in some twenty: a thread's peer, in Thread.nativeCreate). 32 bytes a slot, of those used.
patch('runtime/java_vm_ext.cc', [
    ('refhistory', '''jobject JavaVMExt::AddGlobalRef(Thread* self, ObjPtr<mirror::Object> obj) {
''', '''// MEGLER: refhistory (tools/android9-art/patch-art.py)
struct MeglerRefNote {
  uint32_t made, gone;
  void* made_from;
  void* gone_from;
  uint32_t made_ms, gone_ms;
  int32_t made_by, gone_by;
};
static MeglerRefNote g_megler_refs[51200];

static MeglerRefNote* MeglerRefSlot(const void* ref) {
  const uint32_t at = static_cast<uint32_t>(reinterpret_cast<uintptr_t>(ref)) >> 4;  // (the kind's two bits and the serial's)
  return ref != nullptr && at < arraysize(g_megler_refs) ? &g_megler_refs[at] : nullptr;
}

void MeglerRefMade(const void* ref, void* from) {
  MeglerRefNote* const n = MeglerRefSlot(ref);
  Thread* const self = Thread::Current();
  if (n == nullptr) {
    return;
  }
  n->made = static_cast<uint32_t>(reinterpret_cast<uintptr_t>(ref));
  n->made_from = from;
  n->made_ms = static_cast<uint32_t>(MilliTime());
  n->made_by = self != nullptr ? self->GetTid() : 0;
}

void MeglerRefGone(const void* ref, void* from) {
  MeglerRefNote* const n = MeglerRefSlot(ref);
  Thread* const self = Thread::Current();
  if (n == nullptr) {
    return;
  }
  n->gone = static_cast<uint32_t>(reinterpret_cast<uintptr_t>(ref));
  n->gone_from = from;
  n->gone_ms = static_cast<uint32_t>(MilliTime());
  n->gone_by = self != nullptr ? self->GetTid() : 0;
}

static std::string MeglerRefPlace(void* from) {
  Dl_info info;
  if (from != nullptr && dladdr(from, &info) != 0 && info.dli_fname != nullptr) {
    return android::base::StringPrintf("%s+0x%zx", info.dli_fname,
                                       reinterpret_cast<size_t>(from) - reinterpret_cast<size_t>(info.dli_fbase));
  }
  return android::base::StringPrintf("%p", from);
}

void MeglerRefSay(const void* ref, const void* page, uint32_t first, uint32_t count, uint32_t there) {
  const MeglerRefNote* const n = MeglerRefSlot(ref);
  Thread* const self = Thread::Current();
  const uint32_t now = static_cast<uint32_t>(MilliTime());
  uint32_t live = 0;
  if (n == nullptr) {
    return;
  }
  for (uint32_t i = first; i < first + count && i < arraysize(g_megler_refs); i++) {
    live += g_megler_refs[i].made != 0 && g_megler_refs[i].made != g_megler_refs[i].gone ? 1 : 0;
  }
  LOG(ERROR) << android::base::StringPrintf(
      "MEGLER: the reference %p, asked for by thread %d: its slot's last was %#x, made %u ms ago by thread %d from ", ref,
      self != nullptr ? self->GetTid() : 0, n->made, now - n->made_ms, n->made_by) << MeglerRefPlace(n->made_from)
      << android::base::StringPrintf("; and the last deleted there %#x, %u ms ago by thread %d from ", n->gone,
                                     now - n->gone_ms, n->gone_by) << MeglerRefPlace(n->gone_from)
      << android::base::StringPrintf("; of the %u slots of its page of the table, %p, %u hold one and %u should", count,
                                     page, there, live);
}

''', 'before'),
    ('refhistorymade', '''    ref = globals_.Add(kIRTFirstSegment, obj, &error_msg);
  }
''', '''  MeglerRefMade(ref, __builtin_return_address(0));  // MEGLER: refhistorymade
''', 'after'),
    ('refhistorygone', '''  {
    WriterMutexLock mu(self, *Locks::jni_globals_lock_);
    if (!globals_.Remove(kIRTFirstSegment, obj)) {
''', '''  MeglerRefGone(obj, __builtin_return_address(0));  // MEGLER: refhistorygone
''', 'before'),
])
patch('runtime/indirect_reference_table-inl.h', [
    ('refsaydecl', '''namespace art {
''', '''
// MEGLER: refsaydecl (runtime/java_vm_ext.cc)
void MeglerRefSay(const void* ref, const void* page, uint32_t first, uint32_t count, uint32_t there);
''', 'after'),
    ('refsay', '''    AbortIfNoCheckJNI(android::base::StringPrintf("JNI ERROR (app bug): accessed deleted %s %p",
''', '''    if (kind_ == kGlobal) {
      // MEGLER: refsay (and how many of its page's are there: none, where the page was lost and not the reference deleted)
      const uint32_t megler_page = kPageSize / sizeof(IrtEntry), megler_first = idx / megler_page * megler_page;
      const uint32_t megler_end = std::min(megler_first + megler_page, static_cast<uint32_t>(top_index));
      uint32_t megler_there = 0;
      for (uint32_t i = megler_first; i < megler_end; i++) {
        megler_there += table_[i].GetReference()->IsNull() ? 0 : 1;
      }
      MeglerRefSay(iref, &table_[megler_first], megler_first, megler_end - megler_first, megler_there);
    }
''', 'before'),
])
patch('runtime/jni_internal.cc', [
    ('refhistoryjni', '''namespace art {
''', '''
void MeglerRefMade(const void* ref, void* from);  // MEGLER: refhistoryjni (runtime/java_vm_ext.cc)
void MeglerRefGone(const void* ref, void* from);
''', 'after'),
    ('refhistorynew', '''    ObjPtr<mirror::Object> decoded_obj = soa.Decode<mirror::Object>(obj);
    return soa.Vm()->AddGlobalRef(soa.Self(), decoded_obj);
''', '''    ObjPtr<mirror::Object> decoded_obj = soa.Decode<mirror::Object>(obj);
    jobject megler_ref = soa.Vm()->AddGlobalRef(soa.Self(), decoded_obj);  // MEGLER: refhistorynew
    MeglerRefMade(megler_ref, __builtin_return_address(0));
    return megler_ref;
''', 'replace'),
    ('refhistorydelete', '''    vm->DeleteGlobalRef(self, obj);
''', '''    MeglerRefGone(obj, __builtin_return_address(0));  // MEGLER: refhistorydelete
''', 'after'),
])


# What a start runs of an app's compiled code is noted too. ART's profile saver takes the methods whose count is not 0, that is what the interpreter ran and what the JIT compiled: of a method that had its
# code nothing was known, and the compile by an app's own profile (core/src/artvm/mg_artvm.c, own_profile) laid the code of a start's methods here and there in 40 MB of it, in the order of the classes: a start read
# a page of the flash for each one or two of them.
#
# While a start is noted (MeglerNoteFirstCalls says of which DEX files) a method that has compiled code has art_megler_first_call for its entry, which counts it once and puts its code there: some microseconds a method, at its
# first call alone. dex2oat lays a profile's methods beside each other by itself (OatWriter::LayoutCodeMethodVisitor).
patch('runtime/arch/arm/quick_entrypoints_arm.S', [
    ('firstcallstub', '''    /*
     * Called to resolve an imt conflict.
''', '''    /*
     * MEGLER: firstcallstub (tools/android9-art/patch-art.py). The entry of a compiled method until its first call, while what a start runs is noted: artMeglerFirstCall(method) answers its code, its entry from then
     * on. No frame of ART's own: nothing there waits, allocates or walks a stack. The words before it are an OatQuickMethodHeader without code, for those who look for one before an entry.
     */
    .extern artMeglerFirstCall
    .balign 16
    .word 0, 0, 0, 0
ENTRY art_megler_first_call
    push    {r0-r3, r12, lr}
    .cfi_adjust_cfa_offset 24
    .cfi_rel_offset lr, 20
    vpush   {d0-d7}
    .cfi_adjust_cfa_offset 64
    blx     artMeglerFirstCall             @ (ArtMethod*)
    str     r0, [sp, #(64+16)]             @ (its code, where r12 lies)
    vpop    {d0-d7}
    .cfi_adjust_cfa_offset -64
    pop     {r0-r3, r12, lr}
    .cfi_adjust_cfa_offset -24
    .cfi_restore lr
    bx      r12
END art_megler_first_call

''', 'before'),
])
patch('runtime/class_linker.cc', [
    ('firstcalls', '''class SetInterpreterEntrypointArtMethodVisitor : public ArtMethodVisitor {
''', '''// MEGLER: firstcalls (tools/android9-art/patch-art.py)
#if defined(__arm__)
extern "C" void art_megler_first_call(ArtMethod*);
static const void* const kMeglerFirstCall = reinterpret_cast<const void*>(art_megler_first_call);
#else  // (The other processors' assembly has none: nothing is noted there.)
static const void* const kMeglerFirstCall = nullptr;
#endif
static char g_megler_first_calls_of[1024];
static std::atomic<uint32_t> g_megler_first_calls(0);
static std::atomic<const DexFile*> g_megler_first_calls_yes(nullptr), g_megler_first_calls_no(nullptr);
static std::atomic<uint32_t> g_megler_first_called(0);

extern "C" {
// The methods of the DEX files whose name begins so, or so (a line each), are noted as they are called the first time; nullptr: those of none any more.
__attribute__((visibility("default"))) void MeglerNoteFirstCalls(const char* of) {
  if (of != nullptr) {
    snprintf(g_megler_first_calls_of, sizeof(g_megler_first_calls_of), "%s", of);
  }
  g_megler_first_calls.store(of != nullptr && kMeglerFirstCall != nullptr ? 1u : 0u);
}

// How many were so far.
__attribute__((visibility("default"))) uint32_t MeglerFirstCalls() {
  return g_megler_first_called.load();
}
}

static bool MeglerFirstCallsOf(const DexFile* dex) {
  if (dex == g_megler_first_calls_yes.load(std::memory_order_relaxed)) {
    return true;
  }
  if (dex == g_megler_first_calls_no.load(std::memory_order_relaxed)) {
    return false;
  }
  bool is = false;
  for (const char* of = g_megler_first_calls_of; *of != '\\0' && !is;) {
    const size_t n = strcspn(of, "\\n");
    is = n != 0u && dex->GetLocation().compare(0, n, of, n) == 0;
    of += of[n] == '\\0' ? n : n + 1u;
  }
  (is ? g_megler_first_calls_yes : g_megler_first_calls_no).store(dex, std::memory_order_relaxed);
  return is;
}

// The method was called.
void MeglerCalled(ArtMethod* method) REQUIRES_SHARED(Locks::mutator_lock_) {
  if (UNLIKELY(g_megler_first_calls.load(std::memory_order_relaxed) != 0) && method->GetCounter() == 0 && !method->IsNative()) {
    method->SetCounter(1);
    g_megler_first_called.fetch_add(1, std::memory_order_relaxed);
  }
}

// MEGLER: randefined -- the classes made while a start is noted, by those DEX files' code or for it, but for the ones that were made as a class was verified: a start that finds its code verified ahead does without these.
static std::mutex g_megler_defined_lock;
static std::vector<std::pair<const DexFile*, dex::TypeIndex>> g_megler_defined;
static std::atomic<int32_t> g_megler_verifying[32];  // the threads that verify one now

class MeglerVerifying {
 public:
  explicit MeglerVerifying(Thread* self) : slot_(nullptr) {
    const int32_t tid = self->GetTid();
    for (std::atomic<int32_t>& slot : g_megler_verifying) {
      int32_t none = 0;
      if (UNLIKELY(g_megler_first_calls.load(std::memory_order_relaxed) != 0) && slot.compare_exchange_strong(none, tid)) {
        slot_ = &slot;
        break;
      }
    }
  }
  ~MeglerVerifying() {
    if (slot_ != nullptr) {
      slot_->store(0);
    }
  }

 private:
  std::atomic<int32_t>* slot_;
};

static void MeglerDefined(Thread* self, ObjPtr<mirror::Class> klass) REQUIRES_SHARED(Locks::mutator_lock_) {
  if (LIKELY(g_megler_first_calls.load(std::memory_order_relaxed) == 0) || !self->CanCallIntoJava() || klass->IsProxyClass() || !MeglerFirstCallsOf(&klass->GetDexFile())) {
    return;
  }
  for (const std::atomic<int32_t>& slot : g_megler_verifying) {
    if (slot.load(std::memory_order_relaxed) == self->GetTid()) {
      return;
    }
  }
  std::lock_guard<std::mutex> lock(g_megler_defined_lock);
  g_megler_defined.emplace_back(&klass->GetDexFile(), klass->GetDexTypeIndex());
}

// The profile saver's (runtime/jit/profile_saver.cc).
std::vector<std::pair<const DexFile*, dex::TypeIndex>> MeglerDefinedClasses() {
  std::vector<std::pair<const DexFile*, dex::TypeIndex>> all;
  {
    std::lock_guard<std::mutex> lock(g_megler_defined_lock);
    all = g_megler_defined;
  }
  // (One whose class loader is gone may be gone itself: known by its address alone.)
  ScopedObjectAccess soa(Thread::Current());
  std::map<const DexFile*, bool> there;
  for (const std::pair<const DexFile*, dex::TypeIndex>& one : all) {
    if (there.find(one.first) == there.end()) {
      there[one.first] = Runtime::Current()->GetClassLinker()->IsDexFileRegistered(soa.Self(), *one.first);
    }
  }
  all.erase(std::remove_if(all.begin(), all.end(), [&there](const std::pair<const DexFile*, dex::TypeIndex>& one) { return !there[one.first]; }), all.end());
  return all;
}

// art_megler_first_call's: the method's code, its entry now.
extern "C" const void* artMeglerFirstCall(ArtMethod* method) REQUIRES_SHARED(Locks::mutator_lock_) {
  MeglerCalled(method);
  const void* code = method->GetOatMethodQuickCode(kRuntimePointerSize);
  if (code == nullptr) {
    code = GetQuickToInterpreterBridge();
  }
  if (method->GetEntryPointFromQuickCompiledCode() == kMeglerFirstCall) {
    method->SetEntryPointFromQuickCompiledCode(code);
  }
  return code;
}

// A method whose entry has just become its compiled code: the stub, until it is called.
static void MeglerAwaitFirstCall(ClassLinker* linker, ArtMethod* method) REQUIRES_SHARED(Locks::mutator_lock_) {
  if (LIKELY(g_megler_first_calls.load(std::memory_order_relaxed) == 0) || method->IsRuntimeMethod() || method->IsNative() ||
      !method->IsInvokable() || method->GetCounter() != 0) {
    return;
  }
  const void* const code = method->GetEntryPointFromQuickCompiledCode();
  if (code == nullptr || linker->IsQuickToInterpreterBridge(code) || linker->IsQuickResolutionStub(code) ||
      linker->IsQuickGenericJniStub(code) || method->IsProxyMethod() || !MeglerFirstCallsOf(method->GetDexFile())) {
    return;
  }
  // (The constructor of each proxy class is a copy of this one, its entry too, and has no code of its own to be found.)
  ObjPtr<mirror::Class> klass = method->GetDeclaringClass();
  if (method->IsConstructor() && klass->IsBootStrapClassLoaded() && klass->DescriptorEquals("Ljava/lang/reflect/Proxy;")) {
    return;
  }
  method->SetEntryPointFromQuickCompiledCode(kMeglerFirstCall);
}

class MeglerAwaitFirstCallsVisitor : public ArtMethodVisitor {
 public:
  explicit MeglerAwaitFirstCallsVisitor(ClassLinker* linker) : linker_(linker) {}
  void Visit(ArtMethod* method) OVERRIDE REQUIRES_SHARED(Locks::mutator_lock_) {
    if (!method->IsRuntimeMethod() && method->GetDeclaringClass() != nullptr) {
      MeglerAwaitFirstCall(linker_, method);
    }
  }

 private:
  ClassLinker* const linker_;
};

''', 'before'),
    ('firstcallsfixed', '''    runtime->GetInstrumentation()->UpdateMethodsCode(method, quick_code);
  }
  // Ignore virtual methods on the iterator.
''', '''    runtime->GetInstrumentation()->UpdateMethodsCode(method, quick_code);
    MeglerAwaitFirstCall(this, method);  // MEGLER: firstcallsfixed
  }
  // Ignore virtual methods on the iterator.
''', 'replace'),
    ('firstcallslinked', '''  if (method->IsNative()) {
    // Unregistering restores the dlsym lookup stub.
''', '''  MeglerAwaitFirstCall(class_linker, method);  // MEGLER: firstcallslinked
''', 'before'),
    ('firstcallsimage', '''  // Set entry point to interpreter if in InterpretOnly mode.
''', '''  // MEGLER: firstcallsimage (the classes made ready beside an app's code, or the boot image's)
  if (!runtime->IsAotCompiler() && g_megler_first_calls.load() != 0 && !out_dex_files->empty() &&
      MeglerFirstCallsOf(out_dex_files->front().get())) {
    MeglerAwaitFirstCallsVisitor visitor(this);
    header.VisitPackedArtMethods(&visitor, space->Begin(), image_pointer_size_);
  }

''', 'before'),
])
patch('runtime/entrypoints/quick/quick_trampoline_entrypoints.cc', [
    ('firstcallsdecl', '''// Lazily resolve a method for quick. Called by stub code.
''', '''void MeglerCalled(ArtMethod* method) REQUIRES_SHARED(Locks::mutator_lock_);  // MEGLER: firstcallsdecl (runtime/class_linker.cc)

''', 'before'),
    ('firstcallsstatic', '''        code = linker->GetQuickOatCodeFor(called);
''', '''        MeglerCalled(called);  // MEGLER: firstcallsstatic (a class that is being initialized calls its own)
''', 'after'),
])


# The methods an app ran at its starts on this phone, laid beside each other in its code file. dex2oat bins a profile's methods by how they are marked, but the profile most APKs bring marks tens of thousands
# "startup", all alike (Play Store's: 57,000 of its 67,000 marked ones), and what an app ran here was a few among them: its start read 791 pieces of the 38 MB. So what ran here is known apart as well, in a profile
# that has nothing of the APK's (--megler-ran=, core/src/artvm/mg_artvm.c): those methods come first of all, before the others by their bins, and code that several methods share lies where the first of them is.
# So with what ART knows of their frames (the vmap tables), which it reads as it walks a stack. Where in the file the two lie is said to the core (gMeglerRanLaid), which has them brought into memory as the app starts,
# and nothing of the rest.
patch('dex2oat/linker/oat_writer.h', [
    ('ranfirstdecl', '''class OatWriter {
 public:
''', '''extern const ProfileCompilationInfo* g_megler_ran;  // MEGLER: ranfirstdecl -- --megler-ran=, or nullptr

''', 'before'),
    ('ranfirstmembers', '''  // This pointer is only non-null after InitOatCodeDexFiles succeeds.
  std::unique_ptr<OrderedMethodList> ordered_methods_;
''', '''  // MEGLER: ranfirstmembers -- the compiled methods that g_megler_ran says ran (InitOatMaps).
  bool MeglerRan(const MethodReference& method, const CompiledMethod* compiled);
  std::unordered_set<const CompiledMethod*> megler_ran_;

''', 'before'),
    ('ranfirstset', '''#include <vector>
''', '''#include <unordered_set>  // MEGLER: ranfirstset
''', 'before'),
])
patch('dex2oat/linker/oat_writer.cc', [
    ('ranfirst', '''// CompiledMethod + metadata required to do ordered method layout.
''', '''// MEGLER: ranfirst (tools/android9-art/patch-art.py)
const ProfileCompilationInfo* g_megler_ran = nullptr;
// Where the vmap tables and the code of what ran here lie in the file: the begin and the end of each. 0: nothing is laid so.
extern "C" __attribute__((visibility("default"))) uint32_t gMeglerRanLaid[4] = { 0u, 0u, 0u, 0u };

bool OatWriter::MeglerRan(const MethodReference& method, const CompiledMethod* compiled) {
  if (!g_megler_ran->GetMethodHotness(method).IsStartup()) {
    return false;
  }
  megler_ran_.insert(compiled);
  return true;
}

''', 'before'),
    ('ranfirstfield', '''  size_t debug_info_idx;

  bool HasDebugInfo() const {
''', '''  size_t debug_info_idx;

  // 0: it ran at a start here; 1: later; 2: not (MEGLER: ranfirstfield).
  uint32_t megler_order;

  bool HasDebugInfo() const {
''', 'replace'),
    ('ranfirstorder', '''    // Use the profile's method hotness to determine sort order.
''', '''    if (megler_order != other.megler_order) {  // MEGLER: ranfirstorder
      return megler_order < other.megler_order;
    }

''', 'before'),
    ('ranfirstdata', '''          it.GetMethodCodeItem(),
          debug_info_idx
      };
''', '''          it.GetMethodCodeItem(),
          debug_info_idx,
          writer_->megler_ran_.count(compiled_method) != 0u ? 0u :  // MEGLER: ranfirstdata
              g_megler_ran != nullptr && g_megler_ran->GetMethodHotness(MethodReference(dex_file_, it.GetMemberIndex())).IsPostStartup() ? 1u : 2u
      };
''', 'replace'),
    ('ranlaid', '''      offset_ += sizeof(*method_header);  // Method header is prepended before code.
      offset_ += code_size;
      // Record absolute patch locations.
''', '''      // MEGLER: ranlaid
      if (method_data.megler_order == 0u && g_megler_ran != nullptr) {
        gMeglerRanLaid[2] = gMeglerRanLaid[2] != 0u ? gMeglerRanLaid[2] : writer_->oat_data_offset_ + offset_;
        gMeglerRanLaid[3] = writer_->oat_data_offset_ + offset_ + sizeof(*method_header) + code_size;
      }
''', 'before'),
    ('ranfirstmap', '''      DCHECK_LT(method_offsets_index_, oat_class->method_offsets_.size());
      DCHECK_EQ(oat_class->method_headers_[method_offsets_index_].GetVmapTableOffset(), 0u);

      ArrayRef<const uint8_t> map = compiled_method->GetVmapTable();
''', '''      if (megler_ran_alone_ &&  // MEGLER: ranfirstmap
          !writer_->MeglerRan(MethodReference(dex_file_, it.GetMemberIndex()), compiled_method)) {
        ++method_offsets_index_;
        return true;
      }
''', 'before'),
    ('ranfirstmapagain', '''  // Deduplication is already done on a pointer basis by the compiler driver,
  // so we can simply compare the pointers to find out if things are duplicated.
  SafeMap<const uint8_t*, uint32_t> dedupe_map_;
};

class OatWriter::InitMethodInfoVisitor : public OatDexMethodVisitor {
''', '''  // Deduplication is already done on a pointer basis by the compiler driver,
  // so we can simply compare the pointers to find out if things are duplicated.
  SafeMap<const uint8_t*, uint32_t> dedupe_map_;

 public:  // MEGLER: ranfirstmapagain
  void MeglerAgain() {
    megler_ran_alone_ = false;
    oat_class_index_ = 0u;
  }
  bool megler_ran_alone_ = false;
};

class OatWriter::InitMethodInfoVisitor : public OatDexMethodVisitor {
''', 'replace'),
    ('ranfirstmaps', '''    InitMapMethodVisitor visitor(this, offset);
    bool success = VisitDexMethods(&visitor);
''', '''    InitMapMethodVisitor visitor(this, offset);
    memset(gMeglerRanLaid, 0, sizeof(gMeglerRanLaid));
    if (g_megler_ran != nullptr) {  // MEGLER: ranfirstmaps -- (their maps first; the second time all, whose maps are there already or come behind them)
      visitor.megler_ran_alone_ = true;
      CHECK(VisitDexMethods(&visitor));
      visitor.MeglerAgain();
      gMeglerRanLaid[0] = oat_data_offset_ + offset;
      gMeglerRanLaid[1] = oat_data_offset_ + visitor.GetOffset();
      LOG(INFO) << "MEGLER: " << megler_ran_.size() << " of the compiled methods ran at a start here, their maps "
                << (visitor.GetOffset() - offset) / KB << " KB: they lie first";
    }
    bool success = VisitDexMethods(&visitor);
''', 'replace'),
    ('ranfirstwrite', '''      size_t file_offset = file_offset_;
      OutputStream* out = out_;

      uint32_t map_offset = oat_class->method_headers_[method_offsets_index_].GetVmapTableOffset();
''', '''      if (megler_ran_alone_ && writer_->megler_ran_.count(compiled_method) == 0u) {  // MEGLER: ranfirstwrite
        ++method_offsets_index_;
        return true;
      }
''', 'before'),
    ('ranfirstwriteagain', '''  }
};

class OatWriter::WriteMethodInfoVisitor : public OatDexMethodVisitor {
''', '''  }

 public:  // MEGLER: ranfirstwriteagain
  void MeglerAgain() {
    megler_ran_alone_ = false;
    oat_class_index_ = 0u;
  }
  bool megler_ran_alone_ = false;
};

class OatWriter::WriteMethodInfoVisitor : public OatDexMethodVisitor {
''', 'replace'),
    ('ranfirstwrites', '''    WriteMapMethodVisitor visitor(this, out, file_offset, relative_offset);
    if (UNLIKELY(!VisitDexMethods(&visitor))) {
''', '''    WriteMapMethodVisitor visitor(this, out, file_offset, relative_offset);
    if (g_megler_ran != nullptr) {  // MEGLER: ranfirstwrites
      visitor.megler_ran_alone_ = true;
      if (UNLIKELY(!VisitDexMethods(&visitor))) {
        return 0;
      }
      visitor.MeglerAgain();
    }
    if (UNLIKELY(!VisitDexMethods(&visitor))) {
''', 'replace'),
])
patch('dex2oat/dex2oat.cc', [
    ('ranfile', '''static void MeglerTakeCompiledArguments(int* argc, char** argv) {
''', '''// MEGLER: ranfile -- a profile of what the app ran at its starts here, and nothing of its APK's (--megler-ran=): linker/oat_writer.cc, ranfirst.
extern "C" __attribute__((visibility("default"))) const uint32_t gMeglerDex2oatTakesRan = 1u;  // (The core gives none to another.)
static std::string g_megler_ran_file;
static std::unique_ptr<ProfileCompilationInfo> g_megler_ran_info;
static void MeglerLoadRan() {
  linker::g_megler_ran = nullptr;
  g_megler_ran_info.reset();
  if (g_megler_ran_file.empty()) {
    return;
  }
  std::string error;
  ScopedFlock file = LockedFile::Open(g_megler_ran_file.c_str(), O_RDONLY, /* block */ true, &error);
  std::unique_ptr<ProfileCompilationInfo> info(new ProfileCompilationInfo());
  if (file.get() == nullptr || !info->Load(file->Fd()) || info->IsEmpty()) {
    LOG(WARNING) << "MEGLER: nothing of what the app ran is in " << g_megler_ran_file << " " << error;
    return;
  }
  g_megler_ran_info = std::move(info);
  linker::g_megler_ran = g_megler_ran_info.get();
}

''', 'before'),
    ('ranargument', '''  g_megler_verified_before.clear();  // MEGLER: beforeargument -- one run may follow another in a process.
''', '''  g_megler_ran_file.clear();  // MEGLER: ranargument
  argc = std::remove_if(argv, argv + argc, [](const char* argument) {
    static constexpr char kRan[] = "--megler-ran=";
    if (strncmp(argument, kRan, sizeof(kRan) - 1u) != 0) {
      return false;
    }
    g_megler_ran_file = argument + sizeof(kRan) - 1u;
    return true;
  }) - argv;

''', 'before'),
    ('ranimage', '''              profile_compilation_info_->GetClassDescriptors(dex_files_)));
''', '''              // MEGLER: ranimage -- (An APK's profile names classes by the ten thousand too, few of which its start makes: each of an image's is written to as it is opened.)
              (IsAppImage() && g_megler_ran_info != nullptr && !g_megler_ran_info->GetClassDescriptors(dex_files_).empty()
                  ? g_megler_ran_info.get() : profile_compilation_info_.get())->GetClassDescriptors(dex_files_)));
''', 'replace'),
    ('ranfirstkeys', '''    // If we need to downgrade the compiler-filter for size reasons.
''', '''    if (g_megler_ran_info != nullptr && !g_megler_ran_info->UpdateProfileKeys(opened_dex_files_)) {  // MEGLER: ranfirstkeys (as "profilekeys")
      LOG(WARNING) << "MEGLER: the DEX files of what ran here could not be named as the files opened";
    }

''', 'before'),
    ('runover', '''  // Allocate `dex2oat` on the heap instead of on the stack, as Clang
''', '''  // MEGLER: runover: what one run says of DEX caches and of members Megler adds is not for the app's own runtime, which may begin in this process after it. (Its destructor is the last.)
  struct MeglerRunOver {
    ~MeglerRunOver() {
      mirror::DexCache::MeglerKeepWhole(false);
      MeglerNoMembers(false);
    }
  } megler_run_over;

''', 'before'),
    ('ranload', '''  art::MemMap::Init();  // For ZipEntry::ExtractToMemMap, and vdex.
''', '''  MeglerLoadRan();  // MEGLER: ranload

''', 'before'),
])


# What is in an image, told by one word: of all of it behind its header, as it lies in memory, and of where its parts lie. The checksum an image has is its oat file's, and two images beside the same code may be of other classes
# (an app's, by what its last starts used: a lambda's class in place of another moves nothing but which is where). Such a header is of this ART alone, and says so in its version.
patch('runtime/image.h', [
    ('imagesum', '''  // Data size for the image data excluding the bitmap and the header. For compressed images, this
  // is the compressed size in the file.
  uint32_t data_size_;
''', '''
  // MEGLER: imagesum (tools/android9-art/patch-art.py)
  uint32_t megler_sum_ = 0u;
''', 'after'),
    ('imagesumasked', '''  uint64_t GetDataSize() const {
    return data_size_;
  }
''', '''
  // MEGLER: imagesumasked
  uint32_t MeglerSum() const {
    return megler_sum_;
  }
''', 'after'),
])
patch('runtime/image.cc', [
    ('imagesumversion', '''const uint8_t ImageHeader::kImageVersion[] = { '0', '5', '6', '\\0' };  // ReachabilityFence.
''', '''const uint8_t ImageHeader::kImageVersion[] = { 'M', '5', '6', '\\0' };  // MEGLER: imagesumversion -- a word longer (megler_sum_)
''', 'replace'),
])
patch('dex2oat/linker/image_writer.cc', [
    ('imagesumwritten', '''    CHECK_EQ(image_header->storage_mode_, image_storage_mode_);
''', '''    {
      uint32_t sum = 0x811c9dc5u;  // MEGLER: imagesumwritten
      for (size_t i = 0; i < ImageHeader::kSectionCount; ++i) {
        const ImageSection& section = image_header->GetImageSection(static_cast<ImageHeader::ImageSections>(i));
        sum = ((sum ^ section.Offset()) * 0x01000193u ^ section.Size()) * 0x01000193u;
        sum ^= sum >> 15;
      }
      for (size_t i = 0; i + sizeof(uint32_t) <= image_data_size; i += sizeof(uint32_t)) {
        uint32_t word;
        memcpy(&word, image_data + i, sizeof(word));
        sum = (sum ^ word) * 0x01000193u;
        sum ^= sum >> 15;
      }
      image_header->megler_sum_ = sum != 0u ? sum : 1u;
    }
''', 'before'),
])

# What compiled code has looked up at an app's start is kept for its next one. Such code finds each method, class and string of another place by a word of its oat file's .bss, which is empty as the file is opened: the first
# to come to it has ART look the thing up -- the caller's stack map, the method's entry in the DEX file, its class, its name against the class's methods --, some twenty thousand times in Play Store's first seconds, and that is
# what nearly all of the DEX files' tables were read for. Where the classes are ready made in images (the boot image, the framework's, the app's own, Google Play services'), and each of them lies where it was made to
# be, the answers are the same words at each start: they are written down when a start is over ("startover": twelve seconds after it began, and no sooner than four after the app's first frame, which the core tells of), and once more
# half a minute later, by a thread that lives for that alone, and put into the .bss as the image is opened the next time. An image that is opened later (Google Play services', at their first use) has two such looks of its own.
# Only what lies in an image is, and only where that image is the same, at the same place.
#
# A start that takes such a file gives it another name ("....resolved.1", then ".2", ".3"), and by living to keep it anew gives it its own back: what three starts after each other took and did not live so long with, whoever's
# fault that was, the fourth does without. MeglerCompareResolved: nothing is put in place; what a start looks up is held against what was kept, and the log says of each that is another.
patch('runtime/class_linker.cc', [
    ('resolvedkept', '''bool ClassLinker::AddImageSpace(
''', '''// MEGLER: resolvedkept (tools/android9-art/patch-art.py)
struct MeglerKeptHead {
  uint32_t magic, sum, oat_checksum, images, methods, roots, verdicts, numbers;  // magic: and which strings are given as others; sum: of all behind it; verdicts, numbers: words of them
};
static uint32_t MeglerSwapsSum();
struct MeglerKeptImage {
  uint32_t begin, size, sum, verdicts;  // verdicts: what the verifier found is of this one too, wherever it lies
};
static constexpr uint32_t kMeglerKeptMagic = 0x3556474du;
static constexpr size_t kMeglerKeptHeadWords = sizeof(MeglerKeptHead) / sizeof(uint32_t);
static constexpr size_t kMeglerKeptImageWords = sizeof(MeglerKeptImage) / sizeof(uint32_t);
static constexpr size_t kMeglerKeptImages = 16u;
static constexpr int kMeglerTries = 3;
static char g_megler_kept_in[512];
static std::atomic<uint32_t> g_megler_kept(0);  // 1: the folder is said; 2: and what is kept is compared alone
static std::atomic<uint32_t> g_megler_kept_taken(0);

// MEGLER: startover
static std::atomic<uint64_t> g_megler_frame(0);           // when the app's first frame came
static std::atomic<uint32_t> g_megler_start_ms(12000);

// Whether a start that began then is over now, for what is noted of it; `more`: and so many milliseconds. Where no frame comes it is after 45 seconds.
bool MeglerStartOver(uint64_t began, uint32_t more) {
  const uint32_t ms = g_megler_start_ms.load();
  const uint64_t frame = g_megler_frame.load(), least = began + MsToNs(ms);
  const uint64_t over = frame != 0 ? std::max<uint64_t>(least, frame + MsToNs(std::min(ms, 4000u))) : std::max<uint64_t>(least, began + MsToNs(45000));
  return NanoTime() >= over + MsToNs(more);
}

uint32_t MeglerStartMs() {
  return g_megler_start_ms.load();
}

extern "C" {
// The app's first frame has come.
__attribute__((visibility("default"))) void MeglerFirstFrame() {
  uint64_t none = 0;
  g_megler_frame.compare_exchange_strong(none, NanoTime());
}

// How long a start is said to take at the least (12000).
__attribute__((visibility("default"))) void MeglerStartTakes(uint32_t ms) {
  g_megler_start_ms.store(ms);
}

// The folder they are kept in; nullptr: none are, nor taken.
__attribute__((visibility("default"))) void MeglerKeepResolvedIn(const char* folder) {
  if (folder != nullptr) {
    snprintf(g_megler_kept_in, sizeof(g_megler_kept_in), "%s", folder);
  }
  g_megler_kept.store(folder != nullptr ? 1u : 0u);
}

// What is kept there is compared with what this run looks up, and neither used nor written.
__attribute__((visibility("default"))) void MeglerCompareResolved() {
  if (g_megler_kept.load() != 0) {
    g_megler_kept.store(2u);
  }
}

// How many words were put in so far.
__attribute__((visibility("default"))) uint32_t MeglerResolvedTaken() {
  return g_megler_kept_taken.load();
}
}

static uint32_t MeglerWord(const void* p) {
  return static_cast<uint32_t>(reinterpret_cast<uintptr_t>(p));
}

static std::string MeglerKeptPath(const OatFile* oat_file) {
  const std::string& location = oat_file->GetLocation();
  return std::string(g_megler_kept_in) + "/" + location.substr(location.rfind('/') + 1) + ".resolved";
}

static std::string MeglerTriedPath(const std::string& path, int tries) {
  return tries == 0 ? path : path + "." + static_cast<char>('0' + tries);
}

static uint32_t MeglerKeptSum(const std::vector<uint32_t>& data) {
  uint32_t sum = 0x811c9dc5u;
  for (size_t i = 2; i < data.size(); ++i) {
    sum = (sum ^ data[i]) * 0x01000193u;
    sum ^= sum >> 15;
  }
  return sum;
}

// What the verifier found of a class at run time (MEGLER: verdictkept). A compile leaves a class to be verified again as the app runs where anything it names is not there, or will throw: a few classes, but Play Store's
// largest among them, and with the same images, the same code and the same class path it finds the same each time. Kept are how it ended (never a refusal) and what it marked the methods with.
struct MeglerVerdict {
  uint32_t kind;                  // 0: nothing found; 1: a soft failure
  std::vector<uint32_t> methods;  // the marked ones, by their number in the DEX file, times eight: 1 to count its locks, 2 not to be compiled, 4 (of a class with a soft failure) the interpreter checks its accesses
};
// By the checksums of the oat file and of the DEX file's place in it, then by the class' number there: another of the app's processes that is hosted in this one (megler.Processes) opens the same code for a loader of its own, and
// has what was found for the first.
using MeglerVerdicts = std::map<std::pair<uint32_t, uint32_t>, std::map<uint32_t, MeglerVerdict>>;
struct MeglerKeptFile {
  uint32_t sum;
  std::string name;
};
static std::mutex g_megler_kept_lock;  // of the four below
static MeglerVerdicts g_megler_verdicts, g_megler_verdicts_before;                    // (the latter to compare with)
static std::map<std::string, MeglerKeptFile> g_megler_kept_files;                     // by their own names: what each has, and the name it has now
static std::map<const OatFile*, std::vector<uint32_t>> g_megler_kept_before;          // to compare with

static std::pair<uint32_t, uint32_t> MeglerDexKey(const OatDexFile* dex_file) {
  return std::make_pair(dex_file->GetOatFile()->GetOatHeader().GetChecksum(), dex_file->GetDexFileLocationChecksum());
}

static bool MeglerVerdictsOf(ObjPtr<mirror::Class> klass) REQUIRES_SHARED(Locks::mutator_lock_) {
  return g_megler_kept.load() != 0 && !Runtime::Current()->IsAotCompiler() && klass->GetDexFile().GetOatDexFile() != nullptr &&
         !klass->GetDexFile().MeglerWithoutCode();
}

static bool MeglerVerdictIn(const MeglerVerdicts& verdicts, ObjPtr<mirror::Class> klass, MeglerVerdict* verdict) REQUIRES_SHARED(Locks::mutator_lock_) {
  std::lock_guard<std::mutex> lock(g_megler_kept_lock);
  auto of = verdicts.find(MeglerDexKey(klass->GetDexFile().GetOatDexFile()));
  if (of == verdicts.end()) {
    return false;
  }
  auto it = of->second.find(klass->GetDexClassDefIndex());
  if (it == of->second.end()) {
    return false;
  }
  *verdict = it->second;
  return true;
}

static bool MeglerKnownVerdict(ObjPtr<mirror::Class> klass, verifier::FailureKind* kind) REQUIRES_SHARED(Locks::mutator_lock_) {
  MeglerVerdict verdict;
  if (!MeglerVerdictsOf(klass) || !MeglerVerdictIn(g_megler_verdicts, klass, &verdict)) {
    return false;
  }
  if (!verdict.methods.empty() || verdict.kind != 0u) {
    for (ArtMethod& method : klass->GetDeclaredMethods(kRuntimePointerSize)) {
      auto it = std::lower_bound(verdict.methods.begin(), verdict.methods.end(), method.GetDexMethodIndex() << 3);
      const uint32_t marked = it != verdict.methods.end() && *it >> 3 == method.GetDexMethodIndex() ? *it & 7u : 0u;
      if ((marked & 1u) != 0u) {
        method.SetMustCountLocks();
      }
      if ((marked & 2u) != 0u) {
        method.SetDontCompile();
      }
      // (As the verifier leaves the others: MEGLER: permethod. Without a failure the class linker does it for all of them.)
      if (verdict.kind != 0u && (marked & 4u) == 0u && !method.IsNative()) {
        method.SetSkipAccessChecks();
      }
    }
  }
  *kind = verdict.kind == 0u ? verifier::FailureKind::kNoFailure : verifier::FailureKind::kSoftFailure;
  return true;
}

static void MeglerNoteVerdict(ObjPtr<mirror::Class> klass, verifier::FailureKind kind, uint64_t ns) REQUIRES_SHARED(Locks::mutator_lock_) {
  if (!MeglerVerdictsOf(klass)) {
    return;
  }
  MeglerVerdict verdict = { kind == verifier::FailureKind::kNoFailure ? 0u : 1u, std::vector<uint32_t>() };
  for (ArtMethod& method : klass->GetDeclaredMethods(kRuntimePointerSize)) {
    const uint32_t marked = (method.MustCountLocks() ? 1u : 0u) | (method.IsInvokable() && !method.IsCompilable() ? 2u : 0u) |
        (verdict.kind != 0u && !method.IsNative() && !method.SkipAccessChecks() ? 4u : 0u);
    if (marked != 0u) {
      verdict.methods.push_back(method.GetDexMethodIndex() << 3 | marked);
    }
  }
  std::sort(verdict.methods.begin(), verdict.methods.end());
  if (g_megler_kept.load() == 2u) {
    MeglerVerdict before;
    if (MeglerVerdictIn(g_megler_verdicts_before, klass, &before) &&
        (kind == verifier::FailureKind::kHardFailure || before.kind != verdict.kind || before.methods != verdict.methods)) {
      LOG(ERROR) << "MEGLER: another finding of the verifier's than what was kept: " << klass->PrettyDescriptor() << ": " << verdict.kind << " (" << verdict.methods.size() << " methods marked), before "
                 << before.kind << " (" << before.methods.size() << ")";
    }
  }
  if (kind == verifier::FailureKind::kHardFailure) {
    return;
  }
  if (ns > MsToNs(20)) {
    LOG(INFO) << "MEGLER: " << klass->PrettyDescriptor() << " verified at run time in " << PrettyDuration(ns) << ": what was found is kept (" << klass->GetDexFile().GetLocation() << ")";
  }
  std::lock_guard<std::mutex> lock(g_megler_kept_lock);
  g_megler_verdicts[MeglerDexKey(klass->GetDexFile().GetOatDexFile())][klass->GetDexClassDefIndex()] = std::move(verdict);
}

static std::vector<gc::space::ImageSpace*> MeglerImages() REQUIRES_SHARED(Locks::mutator_lock_) {
  std::vector<gc::space::ImageSpace*> images;
  for (gc::space::ContinuousSpace* space : Runtime::Current()->GetHeap()->GetContinuousSpaces()) {
    if (space->IsImageSpace() && images.size() < kMeglerKeptImages) {
      images.push_back(space->AsImageSpace());
    }
  }
  return images;
}

static int MeglerImageOf(const std::vector<gc::space::ImageSpace*>& images, const void* p) {
  for (size_t i = 0; i < images.size(); ++i) {
    const ImageHeader& header = images[i]->GetImageHeader();
    const uint8_t* const begin = header.GetImageBegin();
    if (reinterpret_cast<const uint8_t*>(p) >= begin && reinterpret_cast<const uint8_t*>(p) < begin + header.GetImageSize()) {
      return static_cast<int>(i);
    }
  }
  return -1;
}

// What the numbers of a DEX file stand for, as an earlier start found it (MEGLER: numbered). The words of compiled code are not all that is looked up by name: ART asks for types, methods, fields and strings itself, as it resolves a
// call, makes a class or runs an initializer, and a running app's DEX caches have 1024 of each, by the number's last ten bits. What was not there was looked up by its name: three pages of the DEX file for the name, three more for
// each class it is held against. Kept are the answers that lie in an image, of the DEX caches that lie in one: such a DEX cache is of one class loader, for which a number stands for the same thing each time.
enum MeglerNumberKind : uint32_t { kMeglerType = 0u, kMeglerString = 1u, kMeglerMethod = 2u, kMeglerMethodOf = 3u, kMeglerField = 4u, kMeglerShorty = 5u, kMeglerShortyMore = 6u };
static constexpr uint32_t kMeglerNumberBits = 29u;
struct MeglerNumbers {                                 // of one DEX cache
  const mirror::DexCache* of;
  const OatFile* oat_file;                             // the image it lies in is beside this one's code,
  uint32_t at;                                         // and it is this one of its DEX caches
  std::atomic<const std::vector<uint32_t>*> known;     // kinds and numbers in order, then as many words, what they stand for
};
static constexpr uint32_t kMeglerCachesMost = 128u;
static MeglerNumbers g_megler_caches[kMeglerCachesMost];
static std::atomic<uint32_t> g_megler_caches_count(0);
struct MeglerNoted {
  uint32_t cache, key, word;
};
static constexpr size_t kMeglerNotedMost = 200000u;
static std::atomic<bool> g_megler_noting(false);       // a start's answers are written down
static std::mutex g_megler_noted_lock;
static std::vector<MeglerNoted> g_megler_noted;        // under it

static int MeglerCacheOf(ObjPtr<mirror::DexCache> dex_cache) REQUIRES_SHARED(Locks::mutator_lock_) {
  for (uint32_t i = 0, n = g_megler_caches_count.load(std::memory_order_acquire); i < n; ++i) {
    if (g_megler_caches[i].of == dex_cache.Ptr()) {
      return static_cast<int>(i);
    }
  }
  return -1;
}

static uint32_t MeglerNumberIn(const std::vector<uint32_t>& known, uint32_t key) {
  const size_t n = known.size() / 2u;
  const auto end = known.begin() + n, it = std::lower_bound(known.begin(), end, key);
  return it != end && *it == key ? known[n + (it - known.begin())] : 0u;
}

// 0: not known.
static uint32_t MeglerNumbered(ObjPtr<mirror::DexCache> dex_cache, MeglerNumberKind kind, uint32_t number) REQUIRES_SHARED(Locks::mutator_lock_) {
  if (g_megler_kept.load(std::memory_order_relaxed) != 1u) {
    return 0u;
  }
  const int cache = MeglerCacheOf(dex_cache);
  const std::vector<uint32_t>* const known = cache >= 0 ? g_megler_caches[cache].known.load(std::memory_order_acquire) : nullptr;
  return known != nullptr ? MeglerNumberIn(*known, kind << kMeglerNumberBits | number) : 0u;
}

static void MeglerNumber(ObjPtr<mirror::DexCache> dex_cache, MeglerNumberKind kind, uint32_t number, uint32_t word) REQUIRES_SHARED(Locks::mutator_lock_) {
  if (word == 0u || !g_megler_noting.load(std::memory_order_relaxed)) {
    return;
  }
  const int cache = MeglerCacheOf(dex_cache);
  if (cache >= 0) {
    std::lock_guard<std::mutex> lock(g_megler_noted_lock);
    if (g_megler_noted.size() < kMeglerNotedMost) {
      g_megler_noted.push_back(MeglerNoted{ static_cast<uint32_t>(cache), kind << kMeglerNumberBits | number, word });
    }
  }
}

// The types of a static method's arguments ("shorty"), which are read in its DEX file, three pages, as it is called before its class is initialized: `text`, room for nine.
const char* MeglerShortyOf(ArtMethod* method, char* text, uint32_t* length) REQUIRES_SHARED(Locks::mutator_lock_) {
  const uint32_t words[3] = { MeglerNumbered(method->GetDexCache(), kMeglerShorty, method->GetDexMethodIndex()),
                              MeglerNumbered(method->GetDexCache(), kMeglerShortyMore, method->GetDexMethodIndex()), 0u };
  if (words[0] == 0u) {
    return nullptr;
  }
  memcpy(text, words, 9u);
  *length = strlen(text);
  return text;
}

void MeglerNoteShorty(ArtMethod* method, const char* shorty, uint32_t length) REQUIRES_SHARED(Locks::mutator_lock_) {
  if (length != 0u && length <= 8u && g_megler_noting.load(std::memory_order_relaxed)) {
    uint32_t words[2] = { 0u, 0u };
    memcpy(words, shorty, length);
    MeglerNumber(method->GetDexCache(), kMeglerShorty, method->GetDexMethodIndex(), words[0]);
    MeglerNumber(method->GetDexCache(), kMeglerShortyMore, method->GetDexMethodIndex(), words[1]);
  }
}

// What is known of each DEX cache of this oat file's image by now: its place among them, how many, their keys, their words.
static std::vector<uint32_t> MeglerNumbersOf(const OatFile* oat_file, const std::vector<gc::space::ImageSpace*>& images, uint32_t* used) REQUIRES_SHARED(Locks::mutator_lock_) {
  std::vector<uint32_t> all;
  std::vector<MeglerNoted> noted;
  {
    std::lock_guard<std::mutex> lock(g_megler_noted_lock);
    noted = g_megler_noted;
  }
  for (uint32_t i = 0, n = g_megler_caches_count.load(std::memory_order_acquire); i < n; ++i) {
    if (g_megler_caches[i].oat_file != oat_file) {
      continue;
    }
    std::map<uint32_t, uint32_t> words;
    const std::vector<uint32_t>* const known = g_megler_caches[i].known.load(std::memory_order_acquire);
    for (size_t k = 0, count = known != nullptr ? known->size() / 2u : 0u; k < count; ++k) {
      words[(*known)[k]] = (*known)[count + k];
    }
    for (const MeglerNoted& one : noted) {
      if (one.cache == i) {
        words[one.key] = one.word;
      }
    }
    for (auto it = words.begin(); it != words.end();) {
      const uint32_t kind = it->first >> kMeglerNumberBits;
      const int in = kind == kMeglerShorty || kind == kMeglerShortyMore ? 0 : MeglerImageOf(images, reinterpret_cast<const void*>(static_cast<uintptr_t>(it->second)));
      if (in < 0) {
        it = words.erase(it);
        continue;
      }
      if (kind != kMeglerShorty && kind != kMeglerShortyMore) {
        *used |= 1u << in;
      }
      ++it;
    }
    if (words.empty()) {
      continue;
    }
    all.push_back(g_megler_caches[i].at);
    all.push_back(static_cast<uint32_t>(words.size()));
    for (const auto& one : words) {
      all.push_back(one.first);
    }
    for (const auto& one : words) {
      all.push_back(one.second);
    }
  }
  return all;
}

// What the code of this oat file has looked up by now, as the file it is kept in has it; empty: nothing.
static std::vector<uint32_t> MeglerResolvedOf(const OatFile* oat_file, const std::vector<gc::space::ImageSpace*>& images) REQUIRES_SHARED(Locks::mutator_lock_) {
  ArtMethod* const unresolved = Runtime::Current()->GetResolutionMethod();
  std::vector<uint32_t> methods, roots, verdicts, data;
  uint32_t used = 0, used_by_verifier = 0;
  ArrayRef<ArtMethod*> bss_methods = oat_file->GetBssMethods();
  for (size_t i = 0; i < bss_methods.size(); ++i) {
    ArtMethod* const method = bss_methods[i];
    const int in = method != nullptr && method != unresolved ? MeglerImageOf(images, method) : -1;
    if (in >= 0) {
      used |= 1u << in;
      methods.push_back(i);
      methods.push_back(MeglerWord(method));
    }
  }
  ArrayRef<GcRoot<mirror::Object>> bss_roots = oat_file->GetBssGcRoots();
  for (size_t i = 0; i < bss_roots.size(); ++i) {
    mirror::Object* const object = bss_roots[i].Read<kWithoutReadBarrier>();
    const int in = object != nullptr ? MeglerImageOf(images, object) : -1;
    if (in >= 0) {
      used |= 1u << in;
      roots.push_back(i);
      roots.push_back(MeglerWord(object));
    }
  }
  // (By the DEX files' order in the oat file. What was found holds for the boot image, the framework's and this one.)
  {
    std::lock_guard<std::mutex> lock(g_megler_kept_lock);
    const std::vector<const OatDexFile*>& dex_files = oat_file->GetOatDexFiles();
    for (size_t i = 0; i < dex_files.size(); ++i) {
      auto of = g_megler_verdicts.find(MeglerDexKey(dex_files[i]));
      if (of == g_megler_verdicts.end()) {
        continue;
      }
      for (const auto& one : of->second) {
        verdicts.push_back(i);
        verdicts.push_back(one.first);
        verdicts.push_back(one.second.kind | static_cast<uint32_t>(one.second.methods.size()) << 1);
        verdicts.insert(verdicts.end(), one.second.methods.begin(), one.second.methods.end());
      }
    }
  }
  for (size_t i = 0; i < images.size() && !verdicts.empty(); ++i) {
    const OatFile* const of = images[i]->GetOatFile();
    if (!images[i]->GetImageHeader().IsAppImage() || of == oat_file || (of != nullptr && of->GetLocation().find("/megler-art/") != std::string::npos)) {
      used |= 1u << i;
      used_by_verifier |= 1u << i;
    }
  }
  const std::vector<uint32_t> numbers = MeglerNumbersOf(oat_file, images, &used);
  if (methods.empty() && roots.empty() && verdicts.empty() && numbers.empty()) {
    return data;
  }
  const MeglerKeptHead head = { kMeglerKeptMagic ^ MeglerSwapsSum(), 0u, oat_file->GetOatHeader().GetChecksum(), static_cast<uint32_t>(POPCOUNT(used)), static_cast<uint32_t>(methods.size() / 2u),
                                static_cast<uint32_t>(roots.size() / 2u), static_cast<uint32_t>(verdicts.size()), static_cast<uint32_t>(numbers.size()) };
  data.resize(kMeglerKeptHeadWords);
  memcpy(data.data(), &head, sizeof(head));
  for (size_t i = 0; i < images.size(); ++i) {
    if ((used >> i & 1u) != 0u) {
      const ImageHeader& header = images[i]->GetImageHeader();
      const MeglerKeptImage kept = { MeglerWord(header.GetImageBegin()), static_cast<uint32_t>(header.GetImageSize()), header.MeglerSum(), used_by_verifier >> i & 1u };
      data.resize(data.size() + kMeglerKeptImageWords);
      memcpy(data.data() + data.size() - kMeglerKeptImageWords, &kept, sizeof(kept));
    }
  }
  data.insert(data.end(), methods.begin(), methods.end());
  data.insert(data.end(), roots.begin(), roots.end());
  data.insert(data.end(), verdicts.begin(), verdicts.end());
  data.insert(data.end(), numbers.begin(), numbers.end());
  data[1] = MeglerKeptSum(data);
  return data;
}

// MeglerCompareResolved's: what the code has looked up by now, against what an earlier start had.
static void MeglerCompare(const OatFile* oat_file) REQUIRES_SHARED(Locks::mutator_lock_) {
  std::vector<uint32_t> data;
  {
    std::lock_guard<std::mutex> lock(g_megler_kept_lock);
    auto it = g_megler_kept_before.find(oat_file);
    if (it == g_megler_kept_before.end()) {
      return;
    }
    data = it->second;
  }
  MeglerKeptHead head;
  memcpy(&head, data.data(), sizeof(head));
  const uint32_t* at = data.data() + kMeglerKeptHeadWords + head.images * kMeglerKeptImageWords;
  ArtMethod* const unresolved = Runtime::Current()->GetResolutionMethod();
  ArrayRef<ArtMethod*> bss_methods = oat_file->GetBssMethods();
  ArrayRef<GcRoot<mirror::Object>> bss_roots = oat_file->GetBssGcRoots();
  uint32_t same = 0, not_yet = 0, other = 0;
  for (uint32_t i = 0; i < head.methods; ++i, at += 2) {
    ArtMethod* const method = bss_methods[at[0]];
    if (method == nullptr || method == unresolved) {
      ++not_yet;
    } else if (MeglerWord(method) == at[1]) {
      ++same;
    } else if (++other <= 20u) {
      LOG(ERROR) << "MEGLER: another method than what was kept, at " << at[0] << ": " << method->PrettyMethod() << " " << method << ", before "
                 << reinterpret_cast<ArtMethod*>(static_cast<uintptr_t>(at[1]))->PrettyMethod() << " " << std::hex << at[1];
    }
  }
  for (uint32_t i = 0; i < head.roots; ++i, at += 2) {
    mirror::Object* const object = bss_roots[at[0]].Read<kWithoutReadBarrier>();
    if (object == nullptr) {
      ++not_yet;
    } else if (MeglerWord(object) == at[1]) {
      ++same;
    } else if (++other <= 20u) {
      LOG(ERROR) << "MEGLER: another class or string than what was kept, at " << at[0] << ": " << object->PrettyTypeOf() << " " << object << ", before " << std::hex << at[1];
    }
  }
  // (And by number: what this start found of them, one after another.)
  std::vector<MeglerNoted> noted;
  {
    std::lock_guard<std::mutex> lock(g_megler_noted_lock);
    noted = g_megler_noted;
  }
  uint32_t numbers_same = 0, numbers_new = 0;
  for (const MeglerNoted& one : noted) {
    if (g_megler_caches[one.cache].oat_file != oat_file) {
      continue;
    }
    const std::vector<uint32_t>* const known = g_megler_caches[one.cache].known.load(std::memory_order_acquire);
    const uint32_t word = known != nullptr ? MeglerNumberIn(*known, one.key) : 0u;
    if (word == 0u) {
      ++numbers_new;
    } else if (word == one.word) {
      ++numbers_same;
    } else if (++other <= 20u) {
      LOG(ERROR) << "MEGLER: another answer than what was kept for number " << (one.key & ((1u << kMeglerNumberBits) - 1u)) << " of kind " << (one.key >> kMeglerNumberBits) << " in "
                 << const_cast<mirror::DexCache*>(g_megler_caches[one.cache].of)->GetDexFile()->GetLocation() << ": " << std::hex << one.word << ", before " << word;
    }
  }
  LOG(INFO) << "MEGLER: compared with what the code looked up at an earlier start: " << same << " the same, " << other << " others, " << not_yet << " not looked up by now; by number " << numbers_same
            << " the same, " << numbers_new << " new or in no image (" << oat_file->GetLocation() << ")";
}

// The app has run for a while: what the code of each oat file with an image beside it has looked up by now.
void MeglerKeepResolved() {
  const uint32_t mode = g_megler_kept.load();
  if (mode == 0) {
    return;
  }
  std::vector<std::pair<std::string, std::vector<uint32_t>>> all;
  {
    ScopedObjectAccess soa(Thread::Current());
    const std::vector<gc::space::ImageSpace*> images = MeglerImages();
    for (gc::space::ImageSpace* image : images) {
      const OatFile* const oat_file = image->GetImageHeader().IsAppImage() ? image->GetOatFile() : nullptr;
      if (oat_file == nullptr) {
        continue;
      }
      if (mode == 2u) {
        MeglerCompare(oat_file);
        continue;
      }
      std::vector<uint32_t> data = MeglerResolvedOf(oat_file, images);
      if (!data.empty()) {
        all.emplace_back(MeglerKeptPath(oat_file), std::move(data));
      }
      soa.Self()->AllowThreadSuspension();
    }
  }
  for (const auto& one : all) {
    MeglerKeptFile had = { 0u, "" };
    {
      std::lock_guard<std::mutex> lock(g_megler_kept_lock);
      auto it = g_megler_kept_files.find(one.first);
      if (it != g_megler_kept_files.end()) {
        had = it->second;
      }
    }
    // (Nothing new: its own name back, if it has another.)
    if (had.sum == one.second[1] && !had.name.empty() && (had.name == one.first || rename(had.name.c_str(), one.first.c_str()) == 0)) {
      std::lock_guard<std::mutex> lock(g_megler_kept_lock);
      g_megler_kept_files[one.first].name = one.first;
      continue;
    }
    const std::string next = one.first + ".next";
    std::unique_ptr<File> file(OS::CreateEmptyFile(next.c_str()));
    const bool ok = file != nullptr && file->WriteFully(one.second.data(), one.second.size() * sizeof(uint32_t)) && file->FlushClose() == 0;
    if (!ok || rename(next.c_str(), one.first.c_str()) != 0) {
      if (file != nullptr) {
        file->Erase();
      }
      unlink(next.c_str());
      LOG(WARNING) << "MEGLER: what the code looked up is not kept: " << one.first;
      continue;
    }
    for (int tries = 1; tries <= kMeglerTries; ++tries) {
      unlink(MeglerTriedPath(one.first, tries).c_str());
    }
    {
      std::lock_guard<std::mutex> lock(g_megler_kept_lock);
      g_megler_kept_files[one.first] = MeglerKeptFile{ one.second[1], one.first };
    }
    LOG(INFO) << "MEGLER: what the code looked up is kept for the next start: " << one.second[4] << " methods, " << one.second[5] << " classes and strings, " << one.second[6] << " words of the verifier's, "
              << one.second[7] / 2u << " answers by number (" << one.first << ")";
  }
}

static std::mutex g_megler_keeper_lock;
static bool g_megler_keeper = false;           // it lives. Under that lock, as
static uint64_t g_megler_last_opened = 0;      // when the last such image was

static void* MeglerKeeper(void*) {
  const uint64_t began = NanoTime();
  const uint32_t ms = MeglerStartMs();
  for (;;) {
    uint64_t opened;
    {
      std::lock_guard<std::mutex> lock(g_megler_keeper_lock);
      opened = g_megler_last_opened;
    }
    for (uint32_t more : { 0u, ms * 11u / 4u }) {
      while (!MeglerStartOver(began, more) || NanoTime() < opened + MsToNs(std::min(ms, 4000u) + more)) {
        usleep(500000);
      }
      Runtime* const runtime = Runtime::Current();
      if (runtime == nullptr || !runtime->AttachCurrentThread("megler-keeper", /* as_daemon */ true, /* thread_group */ nullptr, /* create_peer */ false)) {
        return nullptr;  // (the runtime ends)
      }
      MeglerKeepResolved();
      runtime->DetachCurrentThread();
    }
    std::lock_guard<std::mutex> lock(g_megler_keeper_lock);
    if (g_megler_last_opened == opened) {
      g_megler_keeper = false;
      // (Nor are answers written down any more: nobody will look.)
      g_megler_noting.store(false);
      std::lock_guard<std::mutex> noted(g_megler_noted_lock);
      std::vector<MeglerNoted>().swap(g_megler_noted);
      return nullptr;
    }
  }
}

static void MeglerOpened() {
  bool begin;
  {
    std::lock_guard<std::mutex> lock(g_megler_keeper_lock);
    g_megler_last_opened = NanoTime();
    g_megler_noting.store(true);
    begin = !g_megler_keeper;
    g_megler_keeper = true;
  }
  pthread_t keeper;
  if (begin && pthread_create(&keeper, nullptr, &MeglerKeeper, nullptr) == 0) {
    pthread_detach(keeper);
  }
}

// An image is opened, its oat file's .bss still empty.
static void MeglerTakeResolved(const OatFile* oat_file, ObjPtr<mirror::ObjectArray<mirror::DexCache>> dex_caches) REQUIRES_SHARED(Locks::mutator_lock_) {
  const uint32_t mode = g_megler_kept.load();
  if (mode == 0) {
    return;
  }
  // (Images are opened one at a time, but not all by one thread.)
  static std::mutex caches_lock;
  uint32_t first_cache;
  {
    std::lock_guard<std::mutex> lock(caches_lock);
    first_cache = g_megler_caches_count.load();
    uint32_t n = first_cache;
    for (int32_t i = 0; i < dex_caches->GetLength() && n < kMeglerCachesMost; ++i, ++n) {
      g_megler_caches[n].of = dex_caches->Get(i);
      g_megler_caches[n].oat_file = oat_file;
      g_megler_caches[n].at = static_cast<uint32_t>(i);
      g_megler_caches[n].known.store(nullptr);
    }
    g_megler_caches_count.store(n, std::memory_order_release);
  }
  MeglerOpened();
  const uint64_t start_time = NanoTime();
  const std::string path = MeglerKeptPath(oat_file);
  std::string name;
  for (int tries = 0; tries < kMeglerTries && name.empty(); ++tries) {
    const std::string now = MeglerTriedPath(path, tries), then = MeglerTriedPath(path, tries + 1);
    if (mode == 2u ? access(now.c_str(), R_OK) == 0 : rename(now.c_str(), then.c_str()) == 0) {
      name = mode == 2u ? now : then;
    }
  }
  if (name.empty()) {
    if (mode != 2u && unlink(MeglerTriedPath(path, kMeglerTries).c_str()) == 0) {
      LOG(WARNING) << "MEGLER: what the code looked up at an earlier start is not taken: the last " << kMeglerTries << " starts that took it did not live to keep it anew (" << path << ")";
    }
    return;
  }
  std::unique_ptr<File> file(OS::OpenFileForReading(name.c_str()));
  const int64_t length = file != nullptr ? file->GetLength() : 0;
  if (length < static_cast<int64_t>(sizeof(MeglerKeptHead)) || length % 4 != 0 || length > 64 * static_cast<int64_t>(MB)) {
    return;
  }
  std::vector<uint32_t> data(length / 4);
  MeglerKeptHead head;
  if (!file->ReadFully(data.data(), length)) {
    return;
  }
  memcpy(&head, data.data(), sizeof(head));
  const uint64_t words = kMeglerKeptHeadWords + static_cast<uint64_t>(kMeglerKeptImageWords) * head.images + 2ull * head.methods + 2ull * head.roots + head.verdicts + head.numbers;
  if (head.magic != (kMeglerKeptMagic ^ MeglerSwapsSum()) || head.oat_checksum != oat_file->GetOatHeader().GetChecksum() || words != data.size() ||
      head.sum != MeglerKeptSum(data)) {
    return;
  }
  const std::vector<gc::space::ImageSpace*> images = MeglerImages();
  const uint32_t* at = data.data() + kMeglerKeptHeadWords;
  // (One that is not open yet, or lies elsewhere, has nothing of its own taken: of the framework's two the first is opened without the second.)
  std::vector<std::pair<uint32_t, uint32_t>> there;
  bool verifier_same = true;
  for (uint32_t i = 0; i < head.images; ++i, at += kMeglerKeptImageWords) {
    MeglerKeptImage kept;
    memcpy(&kept, at, sizeof(kept));
    bool known = false;
    for (gc::space::ImageSpace* image : images) {
      const ImageHeader& header = image->GetImageHeader();
      if (header.GetImageSize() == kept.size && header.MeglerSum() == kept.sum) {
        known = true;
        if (MeglerWord(header.GetImageBegin()) == kept.begin) {
          there.emplace_back(kept.begin, kept.size);
        }
      }
    }
    verifier_same = verifier_same && (known || kept.verdicts == 0u);
  }
  auto is_there = [&there](uint32_t word) {
    for (const std::pair<uint32_t, uint32_t>& image : there) {
      if (word - image.first < image.second) {
        return true;
      }
    }
    return false;
  };
  ArtMethod* const unresolved = Runtime::Current()->GetResolutionMethod();
  ArrayRef<ArtMethod*> bss_methods = oat_file->GetBssMethods();
  ArrayRef<GcRoot<mirror::Object>> bss_roots = oat_file->GetBssGcRoots();
  std::vector<uint32_t> before_methods, before_roots;  // (to compare with)
  uint32_t taken = 0;
  for (uint32_t i = 0; i < head.methods; ++i, at += 2) {
    if (at[0] < bss_methods.size() && bss_methods[at[0]] == unresolved && is_there(at[1])) {
      if (mode == 2u) {
        before_methods.insert(before_methods.end(), at, at + 2);
      } else {
        bss_methods[at[0]] = reinterpret_cast<ArtMethod*>(static_cast<uintptr_t>(at[1]));
      }
      ++taken;
    }
  }
  for (uint32_t i = 0; i < head.roots; ++i, at += 2) {
    if (at[0] < bss_roots.size() && bss_roots[at[0]].IsNull() && is_there(at[1])) {
      if (mode == 2u) {
        before_roots.insert(before_roots.end(), at, at + 2);
      } else {
        bss_roots[at[0]] = GcRoot<mirror::Object>(reinterpret_cast<mirror::Object*>(static_cast<uintptr_t>(at[1])));
      }
      ++taken;
    }
  }
  uint32_t verdicts = 0;
  {
    const std::vector<const OatDexFile*>& dex_files = oat_file->GetOatDexFiles();
    const uint32_t* const end = data.data() + data.size() - head.numbers;
    std::lock_guard<std::mutex> lock(g_megler_kept_lock);
    MeglerVerdicts& into = mode == 2u ? g_megler_verdicts_before : g_megler_verdicts;
    while (verifier_same && at + 3 <= end) {
      const uint32_t count = at[2] >> 1;
      if (count > static_cast<size_t>(end - at - 3)) {
        break;
      }
      if (at[0] < dex_files.size()) {
        into[MeglerDexKey(dex_files[at[0]])][at[1]] = MeglerVerdict{ at[2] & 1u, std::vector<uint32_t>(at + 3, at + 3 + count) };
        ++verdicts;
      }
      at += 3 + count;
    }
    if (mode == 2u) {
      std::vector<uint32_t>& before = g_megler_kept_before[oat_file];
      head.images = 0;
      head.methods = before_methods.size() / 2u;
      head.roots = before_roots.size() / 2u;
      before.resize(kMeglerKeptHeadWords);
      memcpy(before.data(), &head, sizeof(head));
      before.insert(before.end(), before_methods.begin(), before_methods.end());
      before.insert(before.end(), before_roots.begin(), before_roots.end());
    } else {
      g_megler_kept_files[path] = MeglerKeptFile{ head.sum, name };
    }
  }
  uint32_t numbers = 0;
  {
    const uint32_t* const end = data.data() + data.size();
    const uint32_t caches = g_megler_caches_count.load();
    at = end - head.numbers;
    while (end - at >= 2 && at[1] <= static_cast<size_t>(end - at - 2) / 2u) {
      const uint32_t cache = at[0], count = at[1];
      const uint32_t* const keys = at + 2;
      const uint32_t* const words_of = keys + count;
      at = words_of + count;
      if (cache >= caches - first_cache || g_megler_caches[first_cache + cache].oat_file != oat_file) {
        continue;
      }
      std::unique_ptr<std::vector<uint32_t>> known(new std::vector<uint32_t>());
      std::vector<uint32_t> answers;
      known->reserve(2u * count);
      for (uint32_t i = 0; i < count; ++i) {
        const uint32_t kind = keys[i] >> kMeglerNumberBits;
        if (kind == kMeglerShorty || kind == kMeglerShortyMore || is_there(words_of[i])) {
          known->push_back(keys[i]);
          answers.push_back(words_of[i]);
        }
      }
      known->insert(known->end(), answers.begin(), answers.end());
      numbers += answers.size();
      // (It lives as long as the process: others look into it without a lock.)
      g_megler_caches[first_cache + cache].known.store(known.release(), std::memory_order_release);
    }
  }
  g_megler_kept_taken.fetch_add(mode == 2u ? 0u : taken);
  LOG(INFO) << "MEGLER: " << taken << " of what the code looked up at an earlier start " << (mode == 2u ? "to be compared" : "put in place") << ", " << numbers << " answers by number, and " << verdicts
            << " classes known to the verifier, in " << PrettyDuration(NanoTime() - start_time) << " (" << name << ")";
}

''', 'before'),
    ('resolvedtaken', '''  if (kIsDebugBuild && app_image) {
    // This verification needs to happen after the classes have been added to the class loader.
''', '''  if (app_image && !runtime->IsAotCompiler()) {
    MeglerTakeResolved(oat_file, dex_caches.Get());  // MEGLER: resolvedtaken
  }

''', 'before'),
])
# (And the profile saver's own look at a start waits for the same.)
patch('runtime/jit/profile_saver.cc', [
    ('startoversaver', '''      const uint64_t current_time = NanoTime();
      if (current_time >= end_time) {
        break;
      }
      period_condition_.TimedWait(self, NsToMs(end_time - current_time), 0);
''', '''      if (MeglerStartOver(end_time - MsToNs(options_.GetSaveResolvedClassesDelayMs()), 0)) {  // MEGLER: startoversaver (runtime/class_linker.cc)
        break;
      }
      period_condition_.TimedWait(self, 500, 0);
''', 'replace'),
    ('startoverdeclared', '''void ProfileSaver::Run() {
''', '''bool MeglerStartOver(uint64_t began, uint32_t more);  // MEGLER: startoverdeclared
''', 'before'),
])


patch('runtime/class_linker.cc', [
    ('verdictkeptuse', '''  if (!preverified) {
    verifier_failure = PerformClassVerification(self, klass, log_level, &error_msg);
  }
''', '''  if (!preverified && !MeglerKnownVerdict(klass.Get(), &verifier_failure)) {  // MEGLER: verdictkeptuse
    const uint64_t megler_began = NanoTime();
    MeglerVerifying megler_verifying(self);
    verifier_failure = PerformClassVerification(self, klass, log_level, &error_msg);
    MeglerNoteVerdict(klass.Get(), verifier_failure, NanoTime() - megler_began);
  }
''', 'replace'),
    ('verdictkeptincludes', '''#include <map>
''', '''#include <mutex>  // MEGLER: verdictkeptincludes
''', 'after'),
])

patch('runtime/jit/profile_saver.cc', [
    ('ranlater', '''  // When we save without waiting for JIT notifications we use a simple
  // exponential back off policy bounded by max_wait_without_jit.
''', '''  // MEGLER: ranlater -- what the app has run by half a minute later is noted too, as run after its start: it is laid behind that (linker/oat_writer.cc, ranfirst).
  for (const uint64_t end_time = NanoTime() + MsToNs(33000); !ShuttingDown(self);) {
    const uint64_t now = NanoTime();
    if (now >= end_time) {
      ProcessProfilingInfo(/*force_save*/true, /*number_of_new_methods*/nullptr);
      break;
    }
    MutexLock mu(self, wait_lock_);
    period_condition_.TimedWait(self, std::min<uint64_t>(NsToMs(end_time - now) + 1, 5000u), 0);
  }

''', 'before'),
])
# (A class initializer is run by ART itself, and its call is counted by nobody.)
patch('runtime/class_linker.cc', [
    ('randefinednoted', '''  jit::Jit::NewTypeLoadedIfUsingJit(h_new_class.Get());
''', '''  MeglerDefined(self, h_new_class.Get());  // MEGLER: randefinednoted
''', 'before'),
    ('ranclinitcalled', '''      clinit->Invoke(self, nullptr, 0, &result, "V");
''', '''      MeglerCalled(clinit);  // MEGLER: ranclinitcalled
''', 'before'),
])

# The classes that a verified class' catch blocks name were all looked up as it was first used, for which the beginning of each of its methods' code was read, with the pages of the DEX file they lie in: some 150 pages of Play
# Store's first seconds. They are looked up as an exception comes to such a block, by the very code that finds it (ArtMethod::FindCatchBlock, which resolves each and bears with one that is not there): so they are left to that where the class
# was verified ahead or before. Most of them not even then ("catchnames"): a block whose type nobody has looked up takes the exception only if that, or a class it is made of, has the type's name, and one of java's own is the boot class
# path's for every loader. So nothing has to be loaded to find it, which a StackOverflowError, on the last of its thread's stack, has no room for.
patch('runtime/class_linker.cc', [
    ('catchtypes', '''    // Make sure all classes referenced by catch blocks are resolved.
    ResolveClassExceptionHandlerTypes(klass);
''', '''    // Make sure all classes referenced by catch blocks are resolved.
    if (Runtime::Current()->IsAotCompiler() || g_megler_kept.load() == 0) {  // MEGLER: catchtypes
      ResolveClassExceptionHandlerTypes(klass);
    }
''', 'replace'),
])

patch('runtime/art_method.cc', [
    ('catchnames', '''uint32_t ArtMethod::FindCatchBlock(Handle<mirror::Class> exception_type,
''', '''// MEGLER: catchnames -- 0: the exception is not of this type, which nobody has looked up; 1: it is; 2: that is to be asked of the type itself.
static int MeglerCatches(ArtMethod* method, dex::TypeIndex type_idx, ObjPtr<mirror::Class> exception_type) REQUIRES_SHARED(Locks::mutator_lock_) {
  if (method->LookupResolvedClassFromTypeIndex(type_idx) != nullptr) {
    return 2;
  }
  const char* const descriptor = method->GetTypeDescriptorFromTypeIdx(type_idx);
  for (ObjPtr<mirror::Class> k = exception_type; k != nullptr; k = k->GetSuperClass()) {
    if (k->DescriptorEquals(descriptor)) {
      return k->IsBootStrapClassLoaded() && strncmp(descriptor, "Ljava/", 6) == 0 ? 1 : 2;
    }
  }
  return 0;
}

''', 'before'),
    ('catchnamesasked', '''    // Does this catch exception type apply?
''', '''    const int megler_catches = MeglerCatches(this, iter_type_idx, exception_type.Get());  // MEGLER: catchnamesasked
    if (megler_catches == 1) {
      found_dex_pc = it.GetHandlerAddress();
      break;
    }
    if (megler_catches == 0) {
      continue;
    }
''', 'before'),
])

# Class initializers are compiled where one is known to have run at a start here (ranfirst): dex2oat leaves them all to the interpreter, which reads each from its place in the DEX files, 500 pages of Play Store's first seconds.
patch('compiler/dex/verification_results.cc', [
    ('ranclinit', '''bool VerificationResults::IsCandidateForCompilation(MethodReference&,
                                                    const uint32_t access_flags) {
''', '''bool (*MeglerRanHere)(const MethodReference& method) = nullptr;  // MEGLER: ranclinit (dex2oat/dex2oat.cc)

bool VerificationResults::IsCandidateForCompilation(MethodReference& megler_method,
                                                    const uint32_t access_flags) {
''', 'replace'),
    ('ranclinituse', '''     ((access_flags & kAccConstructor) != 0) && ((access_flags & kAccStatic) != 0)) {
''', '''     ((access_flags & kAccConstructor) != 0) && ((access_flags & kAccStatic) != 0) &&
      !(MeglerRanHere != nullptr && MeglerRanHere(megler_method))) {  // MEGLER: ranclinituse
''', 'replace'),
])
patch('dex2oat/dex2oat.cc', [
    ('ranclinitset', '''static void MeglerLoadRan() {
  linker::g_megler_ran = nullptr;
''', '''extern bool (*MeglerRanHere)(const MethodReference& method);  // MEGLER: ranclinitset (compiler/dex/verification_results.cc)
static bool MeglerRan(const MethodReference& method) {
  return linker::g_megler_ran->GetMethodHotness(method).IsInProfile();
}
static void MeglerLoadRan() {
  linker::g_megler_ran = nullptr;
  MeglerRanHere = nullptr;
''', 'replace'),
    ('ranclinitloaded', '''  linker::g_megler_ran = g_megler_ran_info.get();
''', '''  MeglerRanHere = MeglerRan;  // MEGLER: ranclinitloaded
''', 'after'),
])


# The profile of what ran here alone ("....ran", ranfirst) names the classes a start used: those a method of was called, with the classes and interfaces they are made of, and those that were made for another reason than to verify
# one that names them ("randefined"): an object's cast, a class's name in the code, a constant. ART's saver takes every class that was loaded, and
# that is each the verifier came to as the app ran without compiled code, and later each in the app's image, used or not: of 27,000 classes Play Store's first seconds loaded it used a fourth, and its image was three times as long as it had to be.
patch('runtime/jit/profile_saver.cc', [
    ('ranused', '''static void SampleClassesAndExecutedMethods(pthread_t profiler_pthread,
''', '''// MEGLER: ranused
std::vector<std::pair<const DexFile*, dex::TypeIndex>> MeglerDefinedClasses();  // (runtime/class_linker.cc)
static void MeglerUsed(ObjPtr<mirror::Class> klass, TypeReferenceCollection* used) REQUIRES_SHARED(Locks::mutator_lock_) {
  for (ObjPtr<mirror::Class> k = klass; k != nullptr && k->GetClassLoader() != nullptr; k = k->GetSuperClass()) {
    if (!k->IsProxyClass() && !k->IsArrayClass()) {
      used->AddReference(&k->GetDexFile(), k->GetDexTypeIndex());
    }
  }
  for (int32_t i = 0; i < klass->GetIfTableCount(); ++i) {
    ObjPtr<mirror::Class> k = klass->GetIfTable()->GetInterface(i);
    if (k->GetClassLoader() != nullptr) {
      used->AddReference(&k->GetDexFile(), k->GetDexTypeIndex());
    }
  }
}
static TypeReferenceCollection* g_megler_used = nullptr;

''', 'before'),
    ('ranusedsampled', '''      // Visit all of the methods in the class to see which ones were executed.
      for (ArtMethod& method : klass->GetMethods(kRuntimePointerSize)) {
        if (!method.IsNative()) {
          DCHECK(!method.IsProxyMethod());
          const uint16_t counter = method.GetCounter();
''', '''      // Visit all of the methods in the class to see which ones were executed.
      bool megler_used = false;  // MEGLER: ranusedsampled
      for (ArtMethod& method : klass->GetMethods(kRuntimePointerSize)) {
        if (!method.IsNative()) {
          DCHECK(!method.IsProxyMethod());
          const uint16_t counter = method.GetCounter();
          if (!megler_used && counter != 0 && g_megler_used != nullptr && startup) {
            megler_used = true;
            MeglerUsed(klass, g_megler_used);
          }
''', 'replace'),
    ('ranusedmade', '''  SampleClassesAndExecutedMethods(profiler_pthread,
                                  options_.GetProfileBootClassPath(),
''', '''  TypeReferenceCollection megler_used(allocator.Adapter(), allocator.Adapter());  // MEGLER: ranusedmade
  g_megler_used = startup ? &megler_used : nullptr;
''', 'before'),
    ('ranusedmore', '''  MutexLock mu(self, *Locks::profiler_lock_);
  uint64_t total_number_of_profile_entries_cached = 0;
''', '''  if (g_megler_used != nullptr) {  // MEGLER: ranusedmore
    for (const std::pair<const DexFile*, dex::TypeIndex>& made : MeglerDefinedClasses()) {
      g_megler_used->AddReference(made.first, made.second);
    }
    g_megler_used = nullptr;
  }
''', 'before'),
    ('ranusedtaken', '''    for (const auto& pair : resolved_classes.GetMap()) {
''', '''    const bool megler_ran = filename.size() > 4u && filename.compare(filename.size() - 4u, 4u, ".ran") == 0;  // MEGLER: ranusedtaken
    for (const auto& pair : megler_ran ? megler_used.GetMap() : resolved_classes.GetMap()) {  // (none but at the start's look)
''', 'replace'),
])

# Where a type, a method, a field or a string is asked for by its number in a DEX file and that DEX cache has it not (any more): what an earlier start found, if that is known (numbered); and what is found now is written down.
patch('runtime/class_linker.cc', [
    ('numberedtype', '''  Thread* self = Thread::Current();
  const char* descriptor = dex_cache->GetDexFile()->StringByTypeIdx(type_idx);
  ObjPtr<mirror::Class> resolved = FindClass(self, descriptor, class_loader);
''', '''  if (const uint32_t known = MeglerNumbered(dex_cache.Get(), kMeglerType, type_idx.index_)) {  // MEGLER: numberedtype
    ObjPtr<mirror::Class> type = reinterpret_cast<mirror::Class*>(static_cast<uintptr_t>(known));
    dex_cache->SetResolvedType(type_idx, type);
    return type;
  }
''', 'before'),
    ('numberedtypenoted', '''    //       same name to be loaded simultaneously by different loaders
    dex_cache->SetResolvedType(type_idx, resolved);
''', '''    MeglerNumber(dex_cache.Get(), kMeglerType, type_idx.index_, MeglerWord(resolved.Ptr()));  // MEGLER: numberedtypenoted
''', 'after'),
    ('numberedtypelook', '''  const DexFile& dex_file = *dex_cache->GetDexFile();
  const char* descriptor = dex_file.StringByTypeIdx(type_idx);
  DCHECK_NE(*descriptor, '\\0') << "descriptor is empty string";
''', '''  if (const uint32_t known = MeglerNumbered(dex_cache, kMeglerType, type_idx.index_)) {  // MEGLER: numberedtypelook
    ObjPtr<mirror::Class> known_type = reinterpret_cast<mirror::Class*>(static_cast<uintptr_t>(known));
    dex_cache->SetResolvedType(type_idx, known_type);
    return known_type;
  }
''', 'before'),
    ('numberedtypelooknoted', '''    if (type->IsResolved()) {
      dex_cache->SetResolvedType(type_idx, type);
''', '''      MeglerNumber(dex_cache, kMeglerType, type_idx.index_, MeglerWord(type.Ptr()));  // MEGLER: numberedtypelooknoted
''', 'after'),
    ('numberedstring', '''  const DexFile& dex_file = *dex_cache->GetDexFile();
  uint32_t utf16_length;
  const char* utf8_data = dex_file.StringDataAndUtf16LengthByIdx(string_idx, &utf16_length);
  MeglerSwapString(dex_file, &utf8_data, &utf16_length);  // MEGLER: swapresolve
''', '''  if (const uint32_t known = MeglerNumbered(dex_cache.Get(), kMeglerString, string_idx.index_)) {  // MEGLER: numberedstring
    ObjPtr<mirror::String> text = reinterpret_cast<mirror::String*>(static_cast<uintptr_t>(known));
    dex_cache->SetResolvedString(string_idx, text);
    return text;
  }
''', 'before'),
    ('numberedstringnoted', '''  ObjPtr<mirror::String> string = intern_table_->InternStrong(utf16_length, utf8_data);
  if (string != nullptr) {
''', '''    MeglerNumber(dex_cache.Get(), kMeglerString, string_idx.index_, MeglerWord(string.Ptr()));  // MEGLER: numberedstringnoted
''', 'after'),
    ('numberedstringlook', '''  const DexFile& dex_file = *dex_cache->GetDexFile();
  uint32_t utf16_length;
  const char* utf8_data = dex_file.StringDataAndUtf16LengthByIdx(string_idx, &utf16_length);
  MeglerSwapString(dex_file, &utf8_data, &utf16_length);  // MEGLER: swaplookup
''', '''  if (const uint32_t known = MeglerNumbered(dex_cache, kMeglerString, string_idx.index_)) {  // MEGLER: numberedstringlook
    ObjPtr<mirror::String> text = reinterpret_cast<mirror::String*>(static_cast<uintptr_t>(known));
    dex_cache->SetResolvedString(string_idx, text);
    return text;
  }
''', 'before'),
    ('numberedfield', '''                                    bool is_static) {
  DCHECK(dex_cache != nullptr);
  ArtField* resolved = dex_cache->GetResolvedField(field_idx, image_pointer_size_);
''', '''  if (resolved == nullptr && (resolved = reinterpret_cast<ArtField*>(static_cast<uintptr_t>(MeglerNumbered(dex_cache.Get(), kMeglerField, field_idx)))) != nullptr) {  // MEGLER: numberedfield
    dex_cache->SetResolvedField(field_idx, resolved, image_pointer_size_);
  }
''', 'after'),
    ('numberedfieldjls', '''                                       Handle<mirror::ClassLoader> class_loader) {
  DCHECK(dex_cache != nullptr);
  ArtField* resolved = dex_cache->GetResolvedField(field_idx, image_pointer_size_);
''', '''  if (resolved == nullptr && (resolved = reinterpret_cast<ArtField*>(static_cast<uintptr_t>(MeglerNumbered(dex_cache.Get(), kMeglerField, field_idx)))) != nullptr) {  // MEGLER: numberedfieldjls
    dex_cache->SetResolvedField(field_idx, resolved, image_pointer_size_);
  }
''', 'after'),
    ('numberedfieldlook', '''                                           bool is_static) {
  const DexFile& dex_file = *dex_cache->GetDexFile();
  const DexFile::FieldId& field_id = dex_file.GetFieldId(field_idx);
  ObjPtr<mirror::Class> klass = dex_cache->GetResolvedType(field_id.class_idx_);
''', '''                                           bool is_static) {
  if (const uint32_t known = MeglerNumbered(dex_cache, kMeglerField, field_idx)) {  // MEGLER: numberedfieldlook
    ArtField* const known_field = reinterpret_cast<ArtField*>(static_cast<uintptr_t>(known));
    dex_cache->SetResolvedField(field_idx, known_field, image_pointer_size_);
    return known_field;
  }
  const DexFile& dex_file = *dex_cache->GetDexFile();
  const DexFile::FieldId& field_id = dex_file.GetFieldId(field_idx);
  ObjPtr<mirror::Class> klass = dex_cache->GetResolvedType(field_id.class_idx_);
''', 'replace'),
    ('numberedfieldnoted', '''    dex_cache->SetResolvedField(field_idx, resolved, image_pointer_size_);
  }

  return resolved;
}

ArtField* ClassLinker::FindResolvedFieldJLS(ObjPtr<mirror::Class> klass,
''', '''    dex_cache->SetResolvedField(field_idx, resolved, image_pointer_size_);
    MeglerNumber(dex_cache, kMeglerField, field_idx, MeglerWord(resolved));  // MEGLER: numberedfieldnoted
  }

  return resolved;
}

ArtField* ClassLinker::FindResolvedFieldJLS(ObjPtr<mirror::Class> klass,
''', 'replace'),
    ('numberedfieldjlsnoted', '''    dex_cache->SetResolvedField(field_idx, resolved, image_pointer_size_);
  }

  return resolved;
}

ObjPtr<mirror::MethodType> ClassLinker::ResolveMethodType(
''', '''    dex_cache->SetResolvedField(field_idx, resolved, image_pointer_size_);
    MeglerNumber(dex_cache, kMeglerField, field_idx, MeglerWord(resolved));  // MEGLER: numberedfieldjlsnoted
  }

  return resolved;
}

ObjPtr<mirror::MethodType> ClassLinker::ResolveMethodType(
''', 'replace'),
    ('numberedmethod', '''  bool valid_dex_cache_method = resolved != nullptr;
''', '''  if (resolved == nullptr && (resolved = reinterpret_cast<ArtMethod*>(static_cast<uintptr_t>(MeglerNumbered(dex_cache.Get(), kMeglerMethod, method_idx)))) != nullptr) {  // MEGLER: numberedmethod
    dex_cache->SetResolvedMethod(method_idx, resolved, pointer_size);
  }
''', 'before'),
    ('numberedmethodof', '''    klass = LookupResolvedType(method_id.class_idx_, dex_cache.Get(), class_loader.Get());
    if (UNLIKELY(klass == nullptr)) {
      // We normaly should not end up here. However the verifier currently doesn't guarantee
''', '''    // MEGLER: numberedmethodof (the class it is named with: its number alone is in the DEX file's table)
    klass = reinterpret_cast<mirror::Class*>(static_cast<uintptr_t>(MeglerNumbered(dex_cache.Get(), kMeglerMethodOf, method_idx)));
    if (klass == nullptr) {
      klass = LookupResolvedType(method_id.class_idx_, dex_cache.Get(), class_loader.Get());
    }
    if (UNLIKELY(klass == nullptr)) {
      // We normaly should not end up here. However the verifier currently doesn't guarantee
''', 'replace'),
    ('numberedmethodnoted', '''    // Be a good citizen and update the dex cache to speed subsequent calls.
    dex_cache->SetResolvedMethod(method_idx, resolved, image_pointer_size_);
''', '''    MeglerNumber(dex_cache, kMeglerMethod, method_idx, MeglerWord(resolved));  // MEGLER: numberedmethodnoted
    MeglerNumber(dex_cache, kMeglerMethodOf, method_idx, MeglerWord(klass.Ptr()));
''', 'after'),
    # An initialized class's static methods get their code: its class data was read to count them, and is again for its static fields' values, though most classes have none said there.
    ('fixupcounted', '''  const DexFile& dex_file = klass->GetDexFile();
  const DexFile::ClassDef* dex_class_def = klass->GetClassDef();
  CHECK(dex_class_def != nullptr);
  const uint8_t* class_data = dex_file.GetClassData(*dex_class_def);
  // There should always be class data if there were direct methods.
  CHECK(class_data != nullptr) << klass->PrettyDescriptor();
  ClassDataItemIterator it(dex_file, class_data);
  it.SkipAllFields();
  bool has_oat_class;
  OatFile::OatClass oat_class = OatFile::FindOatClass(dex_file,
                                                      klass->GetDexClassDefIndex(),
                                                      &has_oat_class);
  // Link the code of methods skipped by LinkCode.
  for (size_t method_index = 0; it.HasNextDirectMethod(); ++method_index, it.Next()) {
''', '''  // MEGLER: fixupcounted (they are here in the order they have there)
  const DexFile& dex_file = klass->GetDexFile();
  bool has_oat_class;
  OatFile::OatClass oat_class = OatFile::FindOatClass(dex_file,
                                                      klass->GetDexClassDefIndex(),
                                                      &has_oat_class);
  // Link the code of methods skipped by LinkCode.
  for (size_t method_index = 0, direct = klass->NumDirectMethods(); method_index < direct; ++method_index) {
''', 'replace'),
    ('staticvaluesalone', '''    const DexFile& dex_file = *dex_cache->GetDexFile();
    const uint8_t* class_data = dex_file.GetClassData(*dex_class_def);
    ClassDataItemIterator field_it(dex_file, class_data);
    if (value_it.HasNext()) {
''', '''    if (value_it.HasNext()) {  // MEGLER: staticvaluesalone
      const DexFile& dex_file = *dex_cache->GetDexFile();
      const uint8_t* class_data = dex_file.GetClassData(*dex_class_def);
      ClassDataItemIterator field_it(dex_file, class_data);
''', 'replace'),
])
# A call "super.m()" is compiled for the method it comes to, and takes that one's word of the .bss; where the superclass does not have it itself the call names another number, the superclass' own. The trampoline knows the call by the
# number it names (no stack map of ours says the other: kEnableDexLayoutOptimizations), found no word for it, and filled none: each such call came through it again for ever, one with each frame that any app draws, from one line of the
# framework's (DecorView.draw). Bound now at its first (superbound).
# And while a class is initialized its static methods keep the trampoline, for other threads to wait there: the initializer's own calls come through it each time, 1,600 of them in one of Play Store's classes (staticatonce).
patch('runtime/entrypoints/quick/quick_trampoline_entrypoints.cc', [
    ('shortyknowndecl', '''// Lazily resolve a method for quick. Called by stub code.
''', '''const char* MeglerShortyOf(ArtMethod* method, char* text, uint32_t* length) REQUIRES_SHARED(Locks::mutator_lock_);  // MEGLER: shortyknowndecl (runtime/class_linker.cc)
void MeglerNoteShorty(ArtMethod* method, const char* shorty, uint32_t length) REQUIRES_SHARED(Locks::mutator_lock_);
''', 'before'),
    ('staticatonce', '''  ArtMethod* caller = nullptr;
  if (!called_method_known_on_entry) {
    caller = QuickArgumentVisitor::GetCallingMethod(sp);
    called_method.dex_file = caller->GetDexFile();
''', '''  if (called_method_known_on_entry) {  // MEGLER: staticatonce
    ObjPtr<mirror::Class> initialized = called->GetDeclaringClass();
    if (initialized->GetStatus() == ClassStatus::kInitializing && initialized->GetClinitThreadId() == self->GetTid() && !Dbg::IsDebuggerActive()) {
      const void* const own = linker->GetQuickOatCodeFor(called);
      MeglerCalled(called);
      self->EndAssertNoThreadSuspension(old_cause);
      *sp = called;
      return own;
    }
  }
''', 'before'),
    ('shortyknown', '''  uint32_t shorty_len;
  const char* shorty =
      called_method.dex_file->GetMethodShorty(called_method.GetMethodId(), &shorty_len);
  RememberForGcArgumentVisitor visitor(sp, invoke_type == kStatic, shorty, shorty_len, &soa);
''', '''  uint32_t shorty_len;
  char megler_shorty[9];  // MEGLER: shortyknown
  const char* shorty = called_method_known_on_entry ? MeglerShortyOf(called, megler_shorty, &shorty_len) : nullptr;
  if (shorty == nullptr) {
    shorty = called_method.dex_file->GetMethodShorty(called_method.GetMethodId(), &shorty_len);
    if (called_method_known_on_entry) {
      MeglerNoteShorty(called, shorty, shorty_len);
    }
  }
  RememberForGcArgumentVisitor visitor(sp, invoke_type == kStatic, shorty, shorty_len, &soa);
''', 'replace'),
    ('superbound', '''          called = caller->GetDeclaringClass()->GetSuperClass()->GetVTableEntry(
              called->GetMethodIndex(), kRuntimePointerSize);
        }
''', '''        // MEGLER: superbound
        const OatDexFile* const megler_oat = called != nullptr && called->GetDexFile() == called_method.dex_file && !called_method.dex_file->MeglerWithoutCode() ? called_method.dex_file->GetOatDexFile() : nullptr;
        if (megler_oat != nullptr && called->GetDexMethodIndex() != called_method.index) {
          const size_t offset = IndexBssMappingLookup::GetBssOffset(megler_oat->GetMethodBssMapping(), called->GetDexMethodIndex(), called_method.dex_file->NumMethodIds(), static_cast<size_t>(kRuntimePointerSize));
          if (offset != IndexBssMappingLookup::npos) {
            *reinterpret_cast<ArtMethod**>(const_cast<uint8_t*>(megler_oat->GetOatFile()->BssBegin() + offset)) = called;
          }
        }
''', 'after'),
])


# java.lang.Object's methods called through an interface that does not declare them: `future.toString()`, which Java's compilers since 18 write as a call of the interface's (invoke-interface), and R8 leaves so for newer Androids. ART 9
# sends it through the class' table of interface methods, 43 places by the methods' names, where no such method has a place of its own: where a method of an interface's is in that place it was run without a look (Map.toString() ran
# Map.containsValue(), Runnable.hashCode() AutoCloseable.close()), and where none is, or several are, the first class' method was kept in the place's record, which other classes share, and given to them: Play Store ended in the toString()
# of another future's class (a BlackBerry Leap, 2026-12-30). It has 157 such calls. Now they are what they are where the class is known, virtual calls, as later Androids' compiler makes them (objectcall); the interpreter does not take what is
# in the place (objectfound), and nothing is kept of them (objectcalled). The data test app's step later-objects.
patch('compiler/optimizing/instruction_builder.cc', [
    ('objectcall', '''  // Potential class initialization check, in the case of a static method call.
  HClinitCheck* clinit_check = nullptr;
  HInvoke* invoke = nullptr;
''', '''  if (invoke_type == kInterface) {  // MEGLER: objectcall
    ScopedObjectAccess soa(Thread::Current());
    if (resolved_method->GetDeclaringClass()->IsObjectClass()) {
      invoke_type = kVirtual;
    }
  }

''', 'before'),
])
patch('runtime/entrypoints/entrypoint_utils-inl.h', [
    ('objectfound', '''      ArtMethod* imt_method = klass->GetImt(pointer_size)->Get(imt_index, pointer_size);
      if (!imt_method->IsRuntimeMethod()) {
''', '''      ArtMethod* imt_method = klass->GetImt(pointer_size)->Get(imt_index, pointer_size);
      if (!imt_method->IsRuntimeMethod() && !resolved_method->GetDeclaringClass()->IsObjectClass()) {  // MEGLER: objectfound
''', 'replace'),
])
patch('runtime/entrypoints/quick/quick_trampoline_entrypoints.cc', [
    ('objectcalled', '''  DCHECK(!interface_method->IsRuntimeMethod());
  // Look whether we have a match in the ImtConflictTable.
''', '''  if (UNLIKELY(interface_method->GetDeclaringClass()->IsObjectClass())) {  // MEGLER: objectcalled
    method = cls->FindVirtualMethodForVirtual(interface_method, kRuntimePointerSize);
    return GetTwoWordSuccessValue(reinterpret_cast<uintptr_t>(method->GetEntryPointFromQuickCompiledCode()),
                                  reinterpret_cast<uintptr_t>(method));
  }

''', 'before'),
])


write_patched()
write_rules()
