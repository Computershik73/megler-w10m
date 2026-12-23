/*
 * What the inliner tried in vain, remembered for as long as dex2oat runs.
 *
 * An attempt at inlining builds the callee's graph, runs the simple optimizations on it and tries the callee's own calls.
 * In an app of several DEX files most of those that fail do so for a reason that lies in the callee: an instruction that
 * needs an environment stays, which code of another DEX file may not have where it is inlined (no stack map names it). And
 * the same callee is tried at every call of it: Telegram's AndroidUtilities.dp(float) 26,732 times, 24,263 of them in vain.
 *
 * Such an attempt is a function of its key: the callee and how it is invoked, what is known of its arguments (a constant's
 * value; a reference's class, whether that is exact, whether it may be null), the DEX file of the method being compiled, and
 * why an environment may not stay. And of the class of the method being compiled: the graph's builder asks whether a class
 * is that one or one it comes from, for then it is initialised (HInstructionBuilder::IsInitialized, BuildLoadClass). The
 * classes it asked about are kept with the key, and the attempt is known to fail only for a class that has nothing to do
 * with any of them, as the one had that it failed for.
 *
 * For dex2oat over an app alone, where what the key names stays as it is while methods are compiled. In a running app a
 * class that is not initialised now may be later: the JIT has no memo.
 */
#ifndef MEGLER_ANDROID9_ART_INLINE_MEMO_H_
#define MEGLER_ANDROID9_ART_INLINE_MEMO_H_

#include <stdint.h>

#include <mutex>
#include <unordered_map>
#include <vector>

#include "base/macros.h"
#include "base/mutex.h"

namespace art {

namespace mirror {
class Class;
}  // namespace mirror

class MeglerInlineMemo {
 public:
  // A key, as 128 bits made of all of it: of a million keys, two would be taken for one in one run of 10^26.
  class Key {
   public:
    void Add(uint32_t word) {
      first_ = (first_ ^ word) * UINT64_C(0x9E3779B97F4A7C15);
      first_ ^= first_ >> 32;
      second_ = (second_ + word) * UINT64_C(0xC2B2AE3D27D4EB4F);
      second_ ^= second_ >> 29;
    }
    void AddLong(uint64_t value) {
      Add(static_cast<uint32_t>(value));
      Add(static_cast<uint32_t>(value >> 32));
    }
    void AddPointer(const void* pointer) {
      const uintptr_t value = reinterpret_cast<uintptr_t>(pointer);
      Add(static_cast<uint32_t>(value));
      if (sizeof(value) > sizeof(uint32_t)) {
        Add(static_cast<uint32_t>(static_cast<uint64_t>(value) >> 32));
      }
    }

   private:
    uint64_t first_ = 1u;
    uint64_t second_ = 2u;
    friend class MeglerInlineMemo;
  };

  // The classes an attempt asked about, and whether the class of the method being compiled had to do with one.
  struct Asked {
    std::vector<mirror::Class*> classes;
    bool related = false;

    void Add(mirror::Class* klass) {
      for (mirror::Class* known : classes) {
        if (known == klass) {
          return;
        }
      }
      classes.push_back(klass);
    }
    void Add(const Asked& other) {
      related = related || other.related;
      for (mirror::Class* klass : other.classes) {
        Add(klass);
      }
    }
  };

  // Whether the attempt is known to fail for a class of which `related` says of none of the classes asked about that it has
  // to do with it. Those classes are added to `asked`.
  template <typename Related>
  bool Fails(const Key& key, Related related, Asked* asked) {
    Shard& shard = shards_[key.second_ % kShards];
    std::lock_guard<std::mutex> lock(shard.lock);
    auto it = shard.attempts.find(key.first_);
    if (it == shard.attempts.end() || it->second.second != key.second_) {
      return false;
    }
    for (mirror::Class* klass : it->second.classes) {
      if (related(klass)) {
        return false;
      }
    }
    for (mirror::Class* klass : it->second.classes) {
      asked->Add(klass);
    }
    return true;
  }

  // The attempt failed for a class that has nothing to do with those of `asked`.
  void Add(const Key& key, const Asked& asked) {
    Shard& shard = shards_[key.second_ % kShards];
    std::lock_guard<std::mutex> lock(shard.lock);
    if (shard.attempts.size() < kMost / kShards) {
      shard.attempts.emplace(key.first_, Attempt { key.second_, asked.classes });
    }
  }

 private:
  struct Attempt {
    uint64_t second;
    std::vector<mirror::Class*> classes;
  };
  struct Shard {
    std::mutex lock;
    std::unordered_map<uint64_t, Attempt> attempts;
  };

  static constexpr size_t kShards = 16u;
  // At some 70 bytes each.
  static constexpr size_t kMost = 256u * 1024u;

  Shard shards_[kShards];
};

// Whether `outermost`, the class of the method being compiled (null: not known), is `klass` or comes from it.
template <typename OutermostPtr, typename ClassPtr>
static inline bool MeglerHasToDoWith(OutermostPtr outermost, ClassPtr klass)
    REQUIRES_SHARED(Locks::mutator_lock_) {
  return outermost != nullptr &&
      (outermost == klass || (!outermost->IsInterface() && outermost->IsSubClass(klass)));
}

}  // namespace art

#endif  // MEGLER_ANDROID9_ART_INLINE_MEMO_H_
