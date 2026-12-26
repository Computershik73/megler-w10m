// What a library built with MEGLER_ART_PROFILE=generate (tools/android9-art.sh) has counted -- how often each branch was
// taken, each function called and what each virtual call reached -- written to /data/local/tmp/art-profile, for
// tools/android9-art-profile.sh to make tools/android9-art/art.profdata of. In no other build.
//
// Compiled into each library with MEGLER_PROFILE_LIBRARY its name: the compiler's runtime keeps a library's counts to it.
#include <pthread.h>
#include <stdio.h>
#include <sys/stat.h>
#include <unistd.h>

extern "C" void __llvm_profile_set_filename(const char* name);
extern "C" int __llvm_profile_write_file(void);

#define JOINED(a, b) a##b
#define JOIN(a, b) JOINED(a, b)
#define TEXT_OF(a) #a
#define TEXT(a) TEXT_OF(a)

extern "C" __attribute__((visibility("default"))) void JOIN(MeglerWriteProfileOf_, MEGLER_PROFILE_LIBRARY)() {
  static char part[128];
  static char whole[128];
  mkdir("/data/local", 0777);
  mkdir("/data/local/tmp", 0777);
  mkdir("/data/local/tmp/art-profile", 0777);
  snprintf(part, sizeof(part), "/data/local/tmp/art-profile/%s-%d.part", TEXT(MEGLER_PROFILE_LIBRARY), getpid());
  snprintf(whole, sizeof(whole), "/data/local/tmp/art-profile/%s-%d.profraw", TEXT(MEGLER_PROFILE_LIBRARY), getpid());
  __llvm_profile_set_filename(part);
  if (__llvm_profile_write_file() == 0) {
    rename(part, whole);
  }
}

#ifdef MEGLER_PROFILE_WHILE_RUNNING
// libart.so: an app's process does not end in order, so its counts are written every two seconds.
extern "C" void MeglerWriteProfileOf_dexfile();
extern "C" __attribute__((visibility("default"))) void MeglerWriteProfilesWhileRunning() {
  pthread_t thread;
  auto writer = [](void*) -> void* {
    for (;;) {
      sleep(2);
      MeglerWriteProfileOf_dexfile();
      MeglerWriteProfileOf_art();
    }
    return nullptr;
  };
  if (pthread_create(&thread, nullptr, writer, nullptr) == 0) {
    pthread_detach(thread);
  }
}
#endif
