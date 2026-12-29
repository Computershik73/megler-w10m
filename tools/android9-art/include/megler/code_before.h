/*
 * What the compiler made of an app's methods, got back from the OAT file dex2oat wrote of them.
 *
 * A method's code in an OAT file is the compiler's but for its references to the file's .bss, where the runtime keeps the
 * classes, methods and strings the code names: a movw, a movt and an add of the pc, whose two halves of a distance the
 * linker fills in (linker::LinkerPatch, dex2oat/linker/arm/relative_patcher_thumb2.cc). With the halves out again, and the
 * patches worked out from where they pointed, the file's writer makes the same file of it as of the compiler's own.
 *
 * Which class, method or string a slot of .bss is for, the file says for each of its DEX files. Two of them may share a
 * slot, and the compiler goes by the method's own DEX file wherever that names the thing (HInstructionBuilder::
 * BuildLoadClass, the inliner's FindMethodIndexIn). Whether all this is so of a file, the file is asked when it is written
 * (megler/compiled_before.h): a method that does not come back as the compiler made it is not taken from it.
 */
#ifndef MEGLER_ANDROID9_ART_CODE_BEFORE_H_
#define MEGLER_ANDROID9_ART_CODE_BEFORE_H_

#include <stdint.h>
#include <string.h>
#include <sys/mman.h>

#include <algorithm>
#include <atomic>
#include <memory>
#include <string>
#include <vector>

#include "arch/instruction_set.h"
#include "base/array_ref.h"
#include "base/bit_utils.h"
#include "base/leb128.h"
#include "base/unix_file/fd_file.h"
#include "class_table-inl.h"
#include "compiled_method.h"
#include "dex/dex_file-inl.h"
#include "driver/compiler_driver.h"
#include "elf_utils.h"
#include "gc/heap.h"
#include "gc/space/image_space.h"
#include "index_bss_mapping.h"
#include "linker/file_output_stream.h"
#include "linker/linker_patch.h"
#include "mem_map.h"
#include "method_info.h"
#include "mirror/class-inl.h"
#include "oat.h"
#include "oat_quick_method_header.h"
#include "parallel.h"
#include "scoped_thread_state_change-inl.h"
#include "stack_map.h"

namespace art {
namespace megler {

// (Another result for each other `a`, and for each other `b`.)
static inline uint64_t Mix(uint64_t a, uint64_t b) {
  uint64_t x = a * UINT64_C(0x9e3779b97f4a7c15) + b;
  x = (x ^ (x >> 32)) * UINT64_C(0xff51afd7ed558ccd);
  return x ^ (x >> 32);
}

static inline uint64_t OfBytes(const void* bytes, size_t size) {
  const uint8_t* at = static_cast<const uint8_t*>(bytes);
  uint64_t sum = size;
  for (; size >= sizeof(uint64_t); at += sizeof(uint64_t), size -= sizeof(uint64_t)) {
    uint64_t word;
    memcpy(&word, at, sizeof(word));
    sum = Mix(sum, word);
  }
  uint64_t rest = 0u;
  memcpy(&rest, at, size);
  return Mix(sum, rest);
}

class CodeBefore {
 public:
  // What of an OAT file has to be as in this compile for its code to be of any use here.
  struct Expected {
    InstructionSet instruction_set;  // Of the code.
    uint32_t features;               // The instruction set's, as bits.
    uint32_t image_checksum;         // Of the boot image's OAT files.
  };

  // The file, or with `in_memory` all it has, read in turn: all of it is gone over, from many places at a time, and a phone's flash gives a page met so 0.3 to 0.9 ms (a BlackBerry
  // Leap: 48 MB of an app's code in 4 to 12 s, 1.9 when read a megabyte at a time). Null, with `why`, where that cannot be.
  static std::unique_ptr<MemMap> Bytes(unix_file::FdFile* file, bool in_memory, std::string* why) {
    const int64_t size = file->GetLength();
    if (size < static_cast<int64_t>(sizeof(Elf32_Ehdr))) {
      *why = "it is too short";
      return nullptr;
    }
    std::unique_ptr<MemMap> map(in_memory
        ? MemMap::MapAnonymous("an OAT file read", nullptr, size, PROT_READ | PROT_WRITE, /* low_4gb */ false, /* reuse */ false, why)
        : MemMap::MapFile(size, PROT_READ, MAP_PRIVATE, file->Fd(), /* start */ 0, /* low_4gb */ false, "an OAT file read", why));
    for (int64_t at = 0; in_memory && map != nullptr && at < size; at += kRead) {
      if (!file->PreadFully(map->Begin() + at, std::min(kRead, size - at), at)) {
        *why = "it cannot be read";
        return nullptr;
      }
    }
    return map;
  }

  // The same of one kept as it was written, in pieces (linker/file_output_stream.h), which go as they are put together.
  static std::unique_ptr<MemMap> Bytes(std::vector<std::unique_ptr<uint8_t[]>> pieces, size_t size, std::string* why) {
    std::unique_ptr<MemMap> map(size < sizeof(Elf32_Ehdr) ? nullptr :
        MemMap::MapAnonymous("an OAT file written", nullptr, size, PROT_READ | PROT_WRITE, /* low_4gb */ false, /* reuse */ false, why));
    for (size_t i = 0; map != nullptr && i != pieces.size(); ++i) {
      const size_t at = i * linker::MeglerWritten::kPiece;
      if (pieces[i] != nullptr && at < size) {
        memcpy(map->Begin() + at, pieces[i].get(), std::min(linker::MeglerWritten::kPiece, size - at));
      }
      pieces[i].reset();
    }
    return map;
  }

  // Null, with `why`, where the file whose bytes are in `map` is not to be used.
  static std::unique_ptr<CodeBefore> Open(std::unique_ptr<MemMap> map,
                                          const std::vector<const DexFile*>& dex_files,
                                          const Expected& expected,
                                          size_t threads,
                                          std::string* why) {
    if (map == nullptr) {
      return nullptr;
    }
    if (expected.instruction_set != InstructionSet::kThumb2) {
      *why = "not for this instruction set";
      return nullptr;
    }
    std::unique_ptr<CodeBefore> before(new CodeBefore);
    before->map_ = std::move(map);
    if (!before->FindOatData(why) || !before->ReadHeader(expected, dex_files.size(), why)) {
      return nullptr;
    }
    const uint8_t* at = before->oat_ + before->Header().GetOatDexFilesOffset();
    for (const DexFile* dex_file : dex_files) {
      if (!before->ReadDexFile(dex_file, &at, why)) {
        return nullptr;
      }
    }
    std::atomic<bool> good(true);
    ParallelFor(dex_files.size(), threads, [&](size_t i) {
      if (!before->ReadMethods(&before->files_[i])) {
        good = false;
      }
    });
    if (!good) {
      *why = "its tables are not in order";
      return nullptr;
    }
    return before;
  }

  // Of all the file's tables and code.
  uint64_t Sum(size_t threads) const {
    std::vector<uint64_t> sums((oat_size_ + kSummed - 1u) / kSummed);
    ParallelFor(sums.size(), threads, [&](size_t i) {
      sums[i] = OfBytes(oat_ + i * kSummed, std::min(kSummed, oat_size_ - i * kSummed));
    });
    return OfBytes(sums.data(), sums.size() * sizeof(uint64_t));
  }

  // No code is asked of it any more, only which methods it has: the bytes go.
  void LetGo() {
    map_.reset();
    oat_ = nullptr;
  }

  // Whether the method has code in the file.
  bool Has(size_t file, uint32_t method_idx) const { return files_[file].code[method_idx] != 0u; }

  // Whether the class was found in order when the file was made.
  bool WasVerified(size_t file, uint32_t class_def) const {
    const uint32_t offset = files_[file].class_offsets[class_def];
    return offset != 0u &&
        *reinterpret_cast<const int16_t*>(oat_ + offset) >= static_cast<int16_t>(ClassStatus::kVerified);
  }

  // Whether nothing was to be had of the class then.
  bool WasErroneous(size_t file, uint32_t class_def) const {
    const uint32_t offset = files_[file].class_offsets[class_def];
    return offset != 0u && *reinterpret_cast<const int16_t*>(oat_ + offset) < 0;
  }

  // What the compiler made of the method; null where that cannot be told.
  CompiledMethod* Make(CompilerDriver* driver, size_t file, uint32_t method_idx) const {
    Method method;
    if (!Get(file, method_idx, &method)) {
      return nullptr;
    }
    return CompiledMethod::SwapAllocCompiledMethod(driver,
                                                   driver->GetInstructionSet(),
                                                   ArrayRef<const uint8_t>(method.code),
                                                   method.header->GetFrameInfo().FrameSizeInBytes(),
                                                   method.header->GetFrameInfo().CoreSpillMask(),
                                                   method.header->GetFrameInfo().FpSpillMask(),
                                                   method.method_info,
                                                   method.vmap_table,
                                                   /* cfi_info */ ArrayRef<const uint8_t>(),
                                                   ArrayRef<const linker::LinkerPatch>(method.patches));
  }

  // What of the method does not come back from the file as it is in `compiled`: null where all does.
  const char* Difference(const CompiledMethod* compiled, size_t file, uint32_t method_idx) const {
    if (compiled == nullptr) {
      return Has(file, method_idx) ? "code, for none" : nullptr;
    }
    Method method;
    return !Get(file, method_idx, &method) ? "references" :
        compiled->GetFrameSizeInBytes() != method.header->GetFrameInfo().FrameSizeInBytes() ||
        compiled->GetCoreSpillMask() != method.header->GetFrameInfo().CoreSpillMask() ||
        compiled->GetFpSpillMask() != method.header->GetFrameInfo().FpSpillMask() ? "frame" :
        !Same(compiled->GetQuickCode(), ArrayRef<const uint8_t>(method.code)) ? "code" :
        !Same(compiled->GetMethodInfo(), method.method_info) ? "method info" :
        !Same(compiled->GetVmapTable(), method.vmap_table) ? "vmap table" :
        !Same(compiled->GetPatches(), ArrayRef<const linker::LinkerPatch>(method.patches)) ? "patches" : nullptr;
  }

 private:
  struct File {
    const DexFile* dex_file = nullptr;
    const uint32_t* class_offsets = nullptr;
    const IndexBssMapping* methods = nullptr;
    const IndexBssMapping* types = nullptr;
    const IndexBssMapping* strings = nullptr;
    std::vector<uint32_t> code;   // By method index: the code's offset, with the Thumb bit; 0 where there is none.
    std::vector<uint32_t> slots;  // By slot of .bss after the boot image's tables: what the file has it for.
    std::unique_ptr<std::atomic<uint32_t>[]> boot_types;  // By word of the boot image's tables: type index + 1, once known.
  };

  enum SlotKind : uint32_t { kNone = 0u, kMethod = 1u << 30, kType = 2u << 30, kString = 3u << 30, kKind = 3u << 30 };

  struct Method {
    const OatQuickMethodHeader* header = nullptr;
    std::vector<uint8_t> code;
    ArrayRef<const uint8_t> method_info;
    ArrayRef<const uint8_t> vmap_table;
    std::vector<linker::LinkerPatch> patches;
  };

  static constexpr size_t kReferenceSize = 10u;  // movw, movt, add
  static constexpr size_t kSummed = 256u * 1024u;
  static constexpr int64_t kRead = 1024 * 1024;

  CodeBefore() = default;

  template <typename T>
  static bool Same(const ArrayRef<const T>& a, const ArrayRef<const T>& b) {
    return a.size() == b.size() && std::equal(a.begin(), a.end(), b.begin());
  }

  const OatHeader& Header() const { return *reinterpret_cast<const OatHeader*>(oat_); }

  // Whether [offset, offset + size) is in the OAT data.
  bool In(size_t offset, size_t size) const { return offset <= oat_size_ && size <= oat_size_ - offset; }

  // The OAT data in the ELF file, by its dynamic symbols (linker/elf_builder.h, PrepareDynamicSection).
  bool FindOatData(std::string* why) {
    const uint8_t* const elf = map_->Begin();
    const size_t size = map_->Size();
    const Elf32_Ehdr& header = *reinterpret_cast<const Elf32_Ehdr*>(elf);
    *why = "it is no OAT file";
    if (memcmp(header.e_ident, ELFMAG, SELFMAG) != 0 || header.e_ident[EI_CLASS] != ELFCLASS32 ||
        header.e_shentsize != sizeof(Elf32_Shdr) || header.e_phentsize != sizeof(Elf32_Phdr) ||
        header.e_shoff > size || header.e_shnum > (size - header.e_shoff) / sizeof(Elf32_Shdr) ||
        header.e_phoff > size || header.e_phnum > (size - header.e_phoff) / sizeof(Elf32_Phdr)) {
      return false;
    }
    const Elf32_Shdr* const sections = reinterpret_cast<const Elf32_Shdr*>(elf + header.e_shoff);
    uint32_t data = 0u, last_word = 0u, bss = 0u, bss_methods = 0u, bss_end = 0u;
    for (size_t i = 0; i != header.e_shnum; ++i) {
      const Elf32_Shdr& section = sections[i];
      if (section.sh_type != SHT_DYNSYM || section.sh_link >= header.e_shnum) {
        continue;
      }
      const Elf32_Shdr& strings = sections[section.sh_link];
      if (section.sh_offset > size || section.sh_size > size - section.sh_offset ||
          strings.sh_offset > size || strings.sh_size > size - strings.sh_offset || strings.sh_size == 0u ||
          elf[strings.sh_offset + strings.sh_size - 1u] != 0u) {
        return false;
      }
      const Elf32_Sym* const symbols = reinterpret_cast<const Elf32_Sym*>(elf + section.sh_offset);
      for (size_t k = 0; k != section.sh_size / sizeof(Elf32_Sym); ++k) {
        if (symbols[k].st_name >= strings.sh_size) {
          return false;
        }
        const char* const name = reinterpret_cast<const char*>(elf + strings.sh_offset + symbols[k].st_name);
        const uint32_t value = symbols[k].st_value;
        if (strcmp(name, "oatdata") == 0) data = value;
        if (strcmp(name, "oatlastword") == 0) last_word = value;
        if (strcmp(name, "oatbss") == 0) bss = value;
        if (strcmp(name, "oatbssmethods") == 0) bss_methods = value;
        if (strcmp(name, "oatbssroots") == 0 && bss_methods == 0u) bss_methods = value;
        if (strcmp(name, "oatbsslastword") == 0) bss_end = value + 4u;
      }
    }
    if (data == 0u || last_word < data || (bss != 0u && (bss < last_word || bss_end <= bss))) {
      return false;
    }
    // Its read-only data and its code lie in the file as in memory.
    const Elf32_Phdr* const segments = reinterpret_cast<const Elf32_Phdr*>(elf + header.e_phoff);
    const uint32_t end = last_word + 4u;
    uint32_t reached = data, delta = 0u;
    bool first = true;
    for (size_t i = 0; i != header.e_phnum && reached < end; ++i) {
      const Elf32_Phdr& segment = segments[i];
      if (segment.p_type != PT_LOAD || segment.p_vaddr > reached || reached - segment.p_vaddr >= segment.p_filesz) {
        continue;
      }
      if (segment.p_offset > size || segment.p_filesz > size - segment.p_offset ||
          (!first && segment.p_vaddr - segment.p_offset != delta)) {
        return false;
      }
      delta = segment.p_vaddr - segment.p_offset;
      first = false;
      // (What is between two segments is the end of a page.)
      reached = RoundUp(segment.p_vaddr + segment.p_filesz, kPageSize);
    }
    if (reached < end || end - delta > size) {
      return false;
    }
    oat_ = elf + (data - delta);
    oat_size_ = end - data;
    if (bss != 0u) {
      bss_start_ = bss - data;
      bss_tables_ = (bss_methods != 0u ? bss_methods : bss_end) - bss;
      bss_size_ = bss_end - bss;
    }
    why->clear();
    return true;
  }

  bool ReadHeader(const Expected& expected, size_t dex_files, std::string* why) {
    if (!In(0u, sizeof(OatHeader)) || !Header().IsValid() ||
        !In(sizeof(OatHeader), Header().GetKeyValueStoreSize()) ||
        !In(Header().GetOatDexFilesOffset(), 0u)) {
      *why = "its header is not in order";
      return false;
    }
    const InstructionSet instruction_set = Header().GetInstructionSet();
    if ((instruction_set != InstructionSet::kThumb2 && instruction_set != InstructionSet::kArm) ||
        Header().GetInstructionSetFeaturesBitmap() != expected.features) {
      *why = "it is for another processor";
      return false;
    }
    if (Header().GetImageFileLocationOatChecksum() != expected.image_checksum) {
      *why = "the boot image is another one";
      return false;
    }
    if (Header().GetDexFileCount() != dex_files) {
      *why = "it is of other DEX files";
      return false;
    }
    uint32_t tables = 0u;
    for (gc::space::ImageSpace* space : Runtime::Current()->GetHeap()->GetBootImageSpaces()) {
      tables += space->GetImageHeader().GetBootImageConstantTablesSize();
    }
    if (bss_tables_ != 0u && bss_tables_ != tables) {  // (They are there only where the code needs them.)
      *why = "the boot image's tables are of another size";
      return false;
    }
    return true;
  }

  // As OatFileBase::Setup goes over them.
  bool ReadDexFile(const DexFile* dex_file, const uint8_t** at, std::string* why) {
    uint32_t location_size, words[8];
    *why = "its DEX files are not in order";
    if (!Read(at, &location_size) || !In(*at - oat_, location_size)) {
      return false;
    }
    *at += location_size;
    for (uint32_t& word : words) {
      if (!Read(at, &word)) {
        return false;
      }
    }
    // The checksum, the DEX file, the classes, the lookup table, the layout, and three mappings.
    if (words[0] != dex_file->GetLocationChecksum()) {
      *why = "it is of other DEX files";
      return false;
    }
    if (words[2] % sizeof(uint32_t) != 0u || !In(words[2], dex_file->NumClassDefs() * sizeof(uint32_t))) {
      return false;
    }
    File file;
    file.dex_file = dex_file;
    file.class_offsets = reinterpret_cast<const uint32_t*>(oat_ + words[2]);
    if (!Mapping(words[5], &file.methods) || !Mapping(words[6], &file.types) || !Mapping(words[7], &file.strings)) {
      return false;
    }
    files_.push_back(std::move(file));
    why->clear();
    return true;
  }

  bool Read(const uint8_t** at, uint32_t* word) const {
    if (!In(*at - oat_, sizeof(*word))) {
      return false;
    }
    memcpy(word, *at, sizeof(*word));
    *at += sizeof(*word);
    return true;
  }

  bool Mapping(uint32_t offset, const IndexBssMapping** mapping) const {
    if (offset == 0u) {
      return true;
    }
    if (offset % alignof(IndexBssMapping) != 0u || !In(offset, sizeof(IndexBssMapping))) {
      return false;
    }
    *mapping = reinterpret_cast<const IndexBssMapping*>(oat_ + offset);
    return (*mapping)->size() <= oat_size_ / sizeof(IndexBssMappingEntry) &&
        In(offset, IndexBssMapping::ComputeSize((*mapping)->size()));
  }

  // Where each method's code is, and what each slot of .bss is for.
  bool ReadMethods(File* file) const {
    const DexFile& dex_file = *file->dex_file;
    file->slots.resize((bss_size_ - bss_tables_) / sizeof(uint32_t));
    file->boot_types.reset(new std::atomic<uint32_t>[bss_tables_ / sizeof(uint32_t)]());
    if (!ReadMapping(file, file->methods, dex_file.NumMethodIds(), kMethod) ||
        !ReadMapping(file, file->types, dex_file.NumTypeIds(), kType) ||
        !ReadMapping(file, file->strings, dex_file.NumStringIds(), kString)) {
      return false;
    }
    file->code.resize(dex_file.NumMethodIds());
    for (uint32_t i = 0; i != dex_file.NumClassDefs(); ++i) {
      const uint32_t offset = file->class_offsets[i];
      if (offset == 0u) {
        continue;
      }
      // An OatClass: the class's status and which of its methods have code, then where.
      if (offset % sizeof(uint32_t) != 0u || !In(offset, sizeof(uint32_t))) {
        return false;
      }
      const uint16_t type = reinterpret_cast<const uint16_t*>(oat_ + offset)[1];
      const uint8_t* const class_data = dex_file.GetClassData(dex_file.GetClassDef(i));
      if (type == kOatClassNoneCompiled || class_data == nullptr) {
        continue;
      }
      size_t next = offset + sizeof(uint32_t);
      const uint32_t* bitmap = nullptr;
      uint32_t bits = 0u;
      if (type == kOatClassSomeCompiled) {
        if (!In(next, sizeof(uint32_t))) {
          return false;
        }
        const uint32_t bitmap_size = *reinterpret_cast<const uint32_t*>(oat_ + next);
        next += sizeof(uint32_t);
        if (!In(next, bitmap_size)) {
          return false;
        }
        bitmap = reinterpret_cast<const uint32_t*>(oat_ + next);
        bits = bitmap_size * kBitsPerByte;
        next += bitmap_size;
      } else if (type != kOatClassAllCompiled) {
        return false;
      }
      ClassDataItemIterator methods(dex_file, class_data);
      methods.SkipAllFields();
      for (uint32_t k = 0; methods.HasNextMethod(); methods.Next(), ++k) {
        if (bitmap != nullptr && (k >= bits || (bitmap[k / 32u] & (1u << (k % 32u))) == 0u)) {
          continue;
        }
        if (!In(next, sizeof(uint32_t))) {
          return false;
        }
        const uint32_t code = *reinterpret_cast<const uint32_t*>(oat_ + next);
        next += sizeof(uint32_t);
        if (code != 0u && !CodeInOrder(code)) {
          return false;
        }
        file->code[methods.GetMemberIndex()] = code;
      }
    }
    return true;
  }

  bool CodeInOrder(uint32_t code) const {
    const uint32_t begin = code & ~1u;
    if ((code & 1u) == 0u || begin < sizeof(OatQuickMethodHeader) || !In(begin, 0u)) {
      return false;
    }
    const OatQuickMethodHeader& header = *OatQuickMethodHeader::FromCodePointer(oat_ + begin);
    return !header.HasShouldDeoptimizeFlag() && In(begin, header.GetCodeSize()) &&
        header.GetVmapTableOffset() <= begin && header.GetMethodInfoOffset() <= begin;
  }

  bool ReadMapping(File* file, const IndexBssMapping* mapping, uint32_t indexes, SlotKind kind) const {
    if (mapping == nullptr) {
      return true;
    }
    const size_t index_bits = IndexBssMappingEntry::IndexBits(indexes);
    for (const IndexBssMappingEntry& entry : *mapping) {
      const uint32_t index = entry.GetIndex(index_bits);
      // The entry's own index, and those before it whose bits are set, a slot before for each.
      const uint32_t mask = index_bits == 32u ? 0u : entry.GetMask(index_bits);
      uint32_t offset = entry.bss_offset;
      if (index >= indexes || !Slot(file, offset, kind | index)) {
        return false;
      }
      for (uint32_t back = 1u; back <= 32u - index_bits; ++back) {
        if ((mask & (1u << (32u - index_bits - back))) != 0u) {
          offset -= sizeof(uint32_t);
          if (back > index || !Slot(file, offset, kind | (index - back))) {
            return false;
          }
        }
      }
    }
    return true;
  }

  // `offset`: in .bss.
  bool Slot(File* file, uint32_t offset, uint32_t what) const {
    if (offset < bss_tables_ || offset % sizeof(uint32_t) != 0u || offset >= bss_size_) {
      return false;
    }
    file->slots[(offset - bss_tables_) / sizeof(uint32_t)] = what;
    return true;
  }

  bool Get(size_t file, uint32_t method_idx, Method* method) const {
    const uint32_t code = files_[file].code[method_idx];
    if (code == 0u) {
      return false;
    }
    const uint32_t begin = code & ~1u;
    method->header = OatQuickMethodHeader::FromCodePointer(oat_ + begin);
    method->code.assign(oat_ + begin, oat_ + begin + method->header->GetCodeSize());
    if (method->header->GetVmapTableOffset() != 0u) {
      const uint8_t* const table = oat_ + begin - method->header->GetVmapTableOffset();
      const CodeInfoEncoding encoding(table);
      method->vmap_table = ArrayRef<const uint8_t>(table, encoding.HeaderSize() + encoding.NonHeaderSize());
    }
    if (method->header->GetMethodInfoOffset() != 0u) {
      const uint8_t* const info = oat_ + begin - method->header->GetMethodInfoOffset();
      method->method_info =
          ArrayRef<const uint8_t>(info, MethodInfo::ComputeSize(MethodInfo(info).NumMethodIndices()));
    }
    return TakeOutReferences(files_[file], begin, method);
  }

  static uint32_t Half(const std::vector<uint8_t>& code, size_t at) { return code[at] | (code[at + 1u] << 8); }

  // The 16 bits of a movw or a movt.
  static uint32_t Immediate(uint32_t first, uint32_t second) {
    return ((first & 0xfu) << 12) | ((first & 0x400u) << 1) | ((second & 0x7000u) >> 4) | (second & 0xffu);
  }

  // Finds the references to .bss, puts them back to what the compiler leaves for the linker, and notes the patches: by
  // their place in the code, as OptimizingCompiler::EmitAndSortLinkerPatches has them.
  bool TakeOutReferences(const File& file, uint32_t begin, Method* method) const {
    std::vector<uint8_t>& code = method->code;
    for (size_t at = 0; at + kReferenceSize <= code.size(); at += 2u) {
      const uint32_t movw = Half(code, at);
      if ((movw & 0xfbf0u) != 0xf240u) {
        continue;
      }
      const uint32_t movw_low = Half(code, at + 2u), movt = Half(code, at + 4u), movt_low = Half(code, at + 6u);
      const uint32_t add = Half(code, at + 8u), out = (movw_low >> 8) & 0xfu;
      if ((movw_low & 0x8000u) != 0u || (movt & 0xfbf0u) != 0xf2c0u || (movt_low & 0x8000u) != 0u ||
          ((movt_low >> 8) & 0xfu) != out || add != (0x4478u | (out & 7u) | ((out & 8u) << 4))) {
        continue;
      }
      const uint32_t distance = Immediate(movw, movw_low) | (Immediate(movt, movt_low) << 16);
      const uint32_t target = begin + static_cast<uint32_t>(at) + 8u + 4u + distance;
      if (target < bss_start_ || target - bss_start_ >= bss_size_ || target % sizeof(uint32_t) != 0u) {
        return false;
      }
      const uint32_t slot = target - bss_start_;
      const uint32_t pc = static_cast<uint32_t>(at) + 8u;
      const uint32_t boot_type = slot < bss_tables_ ? BootType(file, slot) : 0u;
      uint32_t what = kNone;
      if (slot < bss_tables_ ? boot_type == 0u : !What(file, slot, &what)) {
        return false;
      }
      const uint32_t index = what & ~kKind;
      for (uint32_t half = 0u; half != 8u; half += 4u) {
        method->patches.push_back(
            boot_type != 0u ? linker::LinkerPatch::TypeClassTablePatch(at + half, file.dex_file, pc, boot_type - 1u) :
            (what & kKind) == kMethod ? linker::LinkerPatch::MethodBssEntryPatch(at + half, file.dex_file, pc, index) :
            (what & kKind) == kType ? linker::LinkerPatch::TypeBssEntryPatch(at + half, file.dex_file, pc, index) :
            linker::LinkerPatch::StringBssEntryPatch(at + half, file.dex_file, pc, index));
        code[at + half] &= 0xf0u;       // imm4
        code[at + half + 1u] &= 0xfbu;  // i
        code[at + half + 2u] = 0u;      // imm8
        code[at + half + 3u] &= 0x8fu;  // imm3
      }
      at += kReferenceSize - 2u;
    }
    return true;
  }

  // What the DEX file has the slot of .bss for. (One it does not name, and another DEX file does, is not worked out.)
  bool What(const File& file, uint32_t slot, uint32_t* what) const {
    *what = file.slots[(slot - bss_tables_) / sizeof(uint32_t)];
    return *what != kNone;
  }

  // The type index + 1 the DEX file has for the class in this slot of the boot image's class table; 0 where it has none.
  uint32_t BootType(const File& file, uint32_t slot) const {
    std::atomic<uint32_t>& known = file.boot_types[slot / sizeof(uint32_t)];
    uint32_t type = known.load(std::memory_order_relaxed);
    if (type != 0u) {
      return type;
    }
    ScopedObjectAccess soa(Thread::Current());
    for (gc::space::ImageSpace* space : Runtime::Current()->GetHeap()->GetBootImageSpaces()) {
      const ImageHeader& header = space->GetImageHeader();
      if (slot >= header.GetBootImageConstantTablesSize()) {
        slot -= header.GetBootImageConstantTablesSize();
        continue;
      }
      const uint32_t offset = header.GetBootImageConstantTablesOffset() + slot;
      if (!header.GetClassTableSection().Contains(offset)) {
        return 0u;
      }
      ObjPtr<mirror::Class> klass =
          reinterpret_cast<const ClassTable::TableSlot*>(space->Begin() + offset)->Read<kWithoutReadBarrier>();
      if (klass == nullptr) {
        return 0u;
      }
      std::string storage;
      const DexFile::TypeId* const type_id = file.dex_file->FindTypeId(klass->GetDescriptor(&storage));
      if (type_id == nullptr) {
        return 0u;
      }
      type = file.dex_file->GetIndexForTypeId(*type_id).index_ + 1u;
      known.store(type, std::memory_order_relaxed);
      return type;
    }
    return 0u;
  }

  std::unique_ptr<MemMap> map_;
  const uint8_t* oat_ = nullptr;
  size_t oat_size_ = 0u;
  uint32_t bss_start_ = 0u;   // From the OAT data's begin.
  uint32_t bss_tables_ = 0u;  // The size of the boot image's tables at the begin of .bss.
  uint32_t bss_size_ = 0u;
  std::vector<File> files_;

  DISALLOW_COPY_AND_ASSIGN(CodeBefore);
};

}  // namespace megler
}  // namespace art

#endif  // MEGLER_ANDROID9_ART_CODE_BEFORE_H_
