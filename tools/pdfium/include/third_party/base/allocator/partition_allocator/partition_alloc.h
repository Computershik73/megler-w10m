/*
 * Megler: PDFium's memory from malloc, in place of Chromium's PartitionAlloc, which takes address space by 2 MB at a time for each
 * of three heaps: of what a 32-bit app has here, that is too much for a page of a PDF file. What core/fxcrt/fx_memory.cpp and
 * string_data_template.h name of it, and no more. Found before the tree's own by the order of the include folders (tools/build-pdfium.sh).
 */
#ifndef MEGLER_PDFIUM_PARTITION_ALLOC_H_
#define MEGLER_PDFIUM_PARTITION_ALLOC_H_

#include <stddef.h>
#include <stdlib.h>

#include "third_party/base/compiler_specific.h"
#include "third_party/base/numerics/safe_math.h" /* (a file of the tree has it by way of this one) */

namespace pdfium {
namespace base {

enum { PartitionAllocReturnNull = 1, PartitionAllocZeroFill = 2 };
typedef void (*MeglerOutOfMemory)();
inline MeglerOutOfMemory& MeglerOutOfMemoryIs() {
  static MeglerOutOfMemory f = nullptr;
  return f;
}
inline void PartitionAllocGlobalInit(MeglerOutOfMemory f) { MeglerOutOfMemoryIs() = f; }

struct PartitionRootGeneric {
  void* AllocFlags(int flags, size_t size, const char*) {
    void* p = flags & PartitionAllocZeroFill ? calloc(1, size ? size : 1) : malloc(size ? size : 1);
    if (!p && !(flags & PartitionAllocReturnNull)) {
      if (MeglerOutOfMemoryIs()) MeglerOutOfMemoryIs()();
      abort();
    }
    return p;
  }
  void* Alloc(size_t size, const char* type) { return AllocFlags(0, size, type); }
  void Free(void* p) { free(p); }
};

struct PartitionAllocatorGeneric {
  void init() {}
  PartitionRootGeneric* root() { return &root_; }
  PartitionRootGeneric root_;
};

inline void* PartitionAllocGenericFlags(PartitionRootGeneric* root, int flags, size_t size, const char* type) { return root->AllocFlags(flags, size, type); }
inline void* PartitionReallocGenericFlags(PartitionRootGeneric* root, int flags, void* p, size_t size, const char* type) {
  if (!p) return root->AllocFlags(flags, size, type);
  if (!size) {
    free(p);
    return nullptr;
  }
  return realloc(p, size);
}
inline void PartitionFree(void* p) { free(p); }

}  // namespace base
}  // namespace pdfium

#endif
