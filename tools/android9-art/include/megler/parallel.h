/*
 * Work of dex2oat's own beside ART's thread pools, whose threads are the runtime's: pieces that touch no Java object, each
 * on whichever of a few plain threads is free. (No std::thread: one that cannot be made ends a program without exceptions.)
 */
#ifndef MEGLER_ANDROID9_ART_PARALLEL_H_
#define MEGLER_ANDROID9_ART_PARALLEL_H_

#include <pthread.h>

#include <atomic>
#include <functional>
#include <vector>

namespace art {
namespace megler {

class Threads {
 public:
  // Up to `count` threads, each running `work` once.
  Threads(size_t count, std::function<void()> work) : work_(std::move(work)) {
    for (size_t i = 0; i < count; ++i) {
      pthread_t thread;
      if (pthread_create(&thread, nullptr, &Threads::Run, this) != 0) break;
      threads_.push_back(thread);
    }
  }
  ~Threads() {
    for (pthread_t thread : threads_) pthread_join(thread, nullptr);
  }
  size_t Count() const { return threads_.size(); }

 private:
  static void* Run(void* self) {
    static_cast<Threads*>(self)->work_();
    return nullptr;
  }

  const std::function<void()> work_;
  std::vector<pthread_t> threads_;
};

// fn(i) for every i below `count`, on up to `threads` threads, this one among them.
template <typename Fn>
void ParallelFor(size_t count, size_t threads, Fn&& fn) {
  std::atomic<size_t> next(0u);
  const auto work = [&]() {
    for (size_t i; (i = next.fetch_add(1u)) < count;) fn(i);
  };
  const Threads others(threads < 2u || count < 2u ? 0u : (threads < count ? threads : count) - 1u, work);
  work();
}

}  // namespace megler
}  // namespace art

#endif  // MEGLER_ANDROID9_ART_PARALLEL_H_
