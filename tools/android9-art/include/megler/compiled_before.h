/*
 * An earlier compile's code, used again (dex2oat's --megler-compiled-before=<that compile's OAT file>).
 */
#ifndef MEGLER_ANDROID9_ART_COMPILED_BEFORE_H_
#define MEGLER_ANDROID9_ART_COMPILED_BEFORE_H_

#include <atomic>
#include <memory>
#include <unordered_map>
#include <vector>

#include "code_before.h"
#include "dex/method_reference.h"

namespace art {

class MeglerCompiledBefore {
 public:
  MeglerCompiledBefore(const std::vector<const DexFile*>& dex_files, std::unique_ptr<megler::CodeBefore> code)
      : code_(std::move(code)), taken_(0u), left_(0u) {
    for (size_t i = 0; i != dex_files.size(); ++i) {
      numbers_.emplace(dex_files[i], i);
    }
  }

  // Whether it is known what the compiler makes of the method; then that is in `compiled`: null where it makes nothing.
  bool Take(CompilerDriver* driver, const MethodReference& method, CompiledMethod** compiled) {
    const auto it = numbers_.find(method.dex_file);
    if (it == numbers_.end()) {
      return false;
    }
    if (!code_->Has(it->second, method.index)) {
      *compiled = nullptr;
    } else {
      *compiled = code_->Make(driver, it->second, method.index);
      if (*compiled == nullptr) {
        left_.fetch_add(1u, std::memory_order_relaxed);
        return false;
      }
    }
    taken_.fetch_add(1u, std::memory_order_relaxed);
    return true;
  }

  uint32_t NumberTaken() const { return taken_.load(std::memory_order_relaxed); }
  uint32_t NumberLeft() const { return left_.load(std::memory_order_relaxed); }

 private:
  std::unique_ptr<megler::CodeBefore> code_;
  std::unordered_map<const DexFile*, size_t> numbers_;
  std::atomic<uint32_t> taken_, left_;

  DISALLOW_COPY_AND_ASSIGN(MeglerCompiledBefore);
};

}  // namespace art

#endif  // MEGLER_ANDROID9_ART_COMPILED_BEFORE_H_
