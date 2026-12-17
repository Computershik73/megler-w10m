// libsigchain's three functions (art/sigchainlib/sigchain.h), for ART as Megler loads it: a library, not the main
// executable. Android's libsigchain.so interposes sigaction(), signal() and sigprocmask() for the whole process, so that
// ART's handlers stay first whatever an app installs; that needs it ahead of libc in every library's lookup, which a
// library Megler loads is not. Here ART's special handlers are kept, in the order given, and one handler of this file's
// is installed for each signal they are for: it calls them in turn and, when none claims the signal, does what the
// handler that was there before would have (or the default). EnsureFrontOfChain installs it again.
//
// Megler does not deliver a fault to a guest's handler yet (docs/ART-PLAN.md, part 2), so for now these handlers are
// only installed; under the interpreter alone (-Xint) ART needs none of them.

#include <errno.h>
#include <pthread.h>
#include <signal.h>
#include <string.h>

#include "sigchain.h"

namespace art {

namespace {

constexpr int kMaxSignal = 65;
constexpr int kMaxSpecial = 4;

struct Chain {
  bool installed;
  struct sigaction previous;
  SigchainAction special[kMaxSpecial];
  int count;
};

Chain chains[kMaxSignal];
pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;

void Handler(int signo, siginfo_t* info, void* context) {
  if (signo <= 0 || signo >= kMaxSignal) return;
  Chain& c = chains[signo];
  for (int i = 0; i < c.count; i++) {
    sigset_t previous_mask;
    pthread_sigmask(SIG_SETMASK, &c.special[i].sc_mask, &previous_mask);
    bool handled = c.special[i].sc_sigaction(signo, info, context);
    pthread_sigmask(SIG_SETMASK, &previous_mask, nullptr);
    if (handled) return;
  }
  // None claimed it: the handler that was there before, or the signal's default.
  if (c.previous.sa_flags & SA_SIGINFO) {
    if (c.previous.sa_sigaction != nullptr) {
      c.previous.sa_sigaction(signo, info, context);
      return;
    }
  } else if (c.previous.sa_handler != SIG_IGN && c.previous.sa_handler != SIG_DFL) {
    c.previous.sa_handler(signo);
    return;
  } else if (c.previous.sa_handler == SIG_IGN) {
    return;
  }
  struct sigaction dfl;
  memset(&dfl, 0, sizeof(dfl));
  dfl.sa_handler = SIG_DFL;
  sigaction(signo, &dfl, nullptr);
}

void Install(int signo) {
  Chain& c = chains[signo];
  struct sigaction sa, old;
  memset(&sa, 0, sizeof(sa));
  sa.sa_sigaction = Handler;
  sa.sa_flags = SA_SIGINFO | SA_ONSTACK | SA_RESTART;
  sigfillset(&sa.sa_mask);
  if (sigaction(signo, &sa, &old) == 0 && !(old.sa_flags & SA_SIGINFO && old.sa_sigaction == Handler)) {
    c.previous = old;
  }
  c.installed = true;
}

}  // namespace

extern "C" void AddSpecialSignalHandlerFn(int signal, SigchainAction* sa) {
  if (signal <= 0 || signal >= kMaxSignal || sa == nullptr) return;
  pthread_mutex_lock(&lock);
  Chain& c = chains[signal];
  if (c.count < kMaxSpecial) c.special[c.count++] = *sa;
  if (!c.installed) Install(signal);
  pthread_mutex_unlock(&lock);
}

extern "C" void RemoveSpecialSignalHandlerFn(int signal, bool (*fn)(int, siginfo_t*, void*)) {
  if (signal <= 0 || signal >= kMaxSignal) return;
  pthread_mutex_lock(&lock);
  Chain& c = chains[signal];
  for (int i = 0; i < c.count; i++) {
    if (c.special[i].sc_sigaction == fn) {
      for (int j = i + 1; j < c.count; j++) c.special[j - 1] = c.special[j];
      c.count--;
      break;
    }
  }
  pthread_mutex_unlock(&lock);
}

extern "C" void EnsureFrontOfChain(int signal) {
  if (signal <= 0 || signal >= kMaxSignal) return;
  pthread_mutex_lock(&lock);
  Install(signal);
  pthread_mutex_unlock(&lock);
}

}  // namespace art
