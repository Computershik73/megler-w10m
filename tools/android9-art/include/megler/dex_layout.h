/*
 * ART's layout of a DEX file by a profile (dexlayout/), done straight from the file's bytes to the new file's.
 *
 * DexLayout builds a model of the whole file out of small objects (dex_ir), sorts three of its lists and writes the model
 * back. Of an 8 MB file the model takes 1.5 to 2.5 s of a phone's fastest core and up to 230 MB, so the files of an app went
 * through it one by one, which was a third of the time an app with a profile took to compile. All it changes is known
 * beforehand: which strings, class data and code items come first, and with that the offsets that name them. This does just
 * that and gives the same file, byte for byte: with --megler-check-dex-layout dex2oat has DexLayout lay each file out as well,
 * and fails at one that differs.
 *
 * What it does not do it says (Run() is false), and DexLayout itself lays that file out: compact DEX, a file with link data,
 * sections it does not know, encodings longer than they need to be in a catch handler list, an annotation that is nowhere.
 * The file is one DexFileVerifier has passed: nothing is checked here for being inside it.
 */
#ifndef MEGLER_ANDROID9_ART_DEX_LAYOUT_H_
#define MEGLER_ANDROID9_ART_DEX_LAYOUT_H_

#include <algorithm>
#include <set>
#include <vector>

#include "base/leb128.h"
#include "dex/code_item_accessors-inl.h"
#include "dex/dex_file-inl.h"
#include "dex/dex_file_layout.h"
#include "dex/dex_instruction-inl.h"
#include "dex/modifiers.h"
#include "dex/standard_dex_file.h"
#include "jit/profile_compilation_info.h"

namespace art {
namespace megler {

class FastDexLayout {
 public:
  FastDexLayout(const DexFile& dex, const ProfileCompilationInfo& info)
      : dex_(dex), info_(info), b_(dex.Begin()), h_(dex.GetHeader()) {}

  // The new file in `out` (as long as it is) and where its code of each kind lies in `sections`.
  bool Run(std::vector<uint8_t>* out, DexLayoutSections* sections) {
    if (!dex_.IsStandardDexFile() || dex_.DataBegin() != b_ || h_.link_size_ != 0u) {
      return No("its form");
    }
    if (!ReadMap()) return false;
    ReadProfile();
    if (!ReadClasses() || !ReadAnnotations() || !ReadCode()) {
      return false;
    }
    MarkStrings();
    out_ = out;
    out->clear();
    out->resize(h_.file_size_ + h_.file_size_ / 64u + 4u * dex_.NumMethodIds() + 4096u, 0u);
    pos_ = sizeof(DexFile::Header);
    return Write(sections);
  }

  // What of the file Run() does not do.
  const char* Why() const { return why_; }

 private:
  bool No(const char* why) {
    why_ = why;
    return false;
  }

  // The items of one kind by their offsets: sorted, each once, and the new offsets beside them.
  struct Items {
    std::vector<uint32_t> old_offsets, new_offsets;
    void Add(uint32_t offset) { old_offsets.push_back(offset); }
    void Done() {
      if (!std::is_sorted(old_offsets.begin(), old_offsets.end())) {
        std::sort(old_offsets.begin(), old_offsets.end());
      }
      old_offsets.erase(std::unique(old_offsets.begin(), old_offsets.end()), old_offsets.end());
      new_offsets.assign(old_offsets.size(), 0u);
    }
    size_t Size() const { return old_offsets.size(); }
    size_t Index(uint32_t offset) const {
      const size_t i = std::lower_bound(old_offsets.begin(), old_offsets.end(), offset) - old_offsets.begin();
      DCHECK(i < old_offsets.size() && old_offsets[i] == offset);
      return i;
    }
    uint32_t New(uint32_t offset) const { return offset == 0u ? 0u : new_offsets[Index(offset)]; }
  };

  // A code item as it is in the file, its instructions after it (StandardDexFile::CodeItem, whose fields are its own).
  struct CodeItem {
    uint16_t registers_size, ins_size, outs_size, tries_size;
    uint32_t debug_info_off, insns_size;

    size_t InsnsEnd() const { return sizeof(*this) + insns_size * sizeof(uint16_t); }
    const uint16_t* Insns() const { return reinterpret_cast<const uint16_t*>(this + 1); }
  };

  struct Code {
    uint32_t offset;      // in the old file
    uint32_t post_bytes;  // its try items and catch handlers
    LayoutType type;
  };

  enum MethodFlags : uint8_t { kHot = 1, kStartup = 2, kPostStartup = 4 };

  template <typename T>
  const T* At(uint32_t offset) const { return reinterpret_cast<const T*>(b_ + offset); }

  // ---- reading

  bool ReadMap() {
    const DexFile::MapList* map = dex_.GetMapList();
    for (uint32_t i = 0; i < map->size_; ++i) {
      switch (map->list_[i].type_) {
        case DexFile::kDexTypeHeaderItem:
        case DexFile::kDexTypeStringIdItem:
        case DexFile::kDexTypeTypeIdItem:
        case DexFile::kDexTypeProtoIdItem:
        case DexFile::kDexTypeFieldIdItem:
        case DexFile::kDexTypeMethodIdItem:
        case DexFile::kDexTypeClassDefItem:
        case DexFile::kDexTypeCallSiteIdItem:
        case DexFile::kDexTypeMethodHandleItem:
        case DexFile::kDexTypeMapList:
        case DexFile::kDexTypeTypeList:
        case DexFile::kDexTypeAnnotationSetRefList:
        case DexFile::kDexTypeAnnotationSetItem:
        case DexFile::kDexTypeClassDataItem:
        case DexFile::kDexTypeCodeItem:
        case DexFile::kDexTypeStringDataItem:
        case DexFile::kDexTypeDebugInfoItem:
        case DexFile::kDexTypeEncodedArrayItem:
        case DexFile::kDexTypeAnnotationsDirectoryItem:
          break;
        case DexFile::kDexTypeAnnotationItem:
          annotations_start_ = map->list_[i].offset_;
          annotations_count_ = map->list_[i].size_;
          break;
        default:
          return No("a section of a kind it does not know");
      }
    }
    return true;
  }

  void ReadProfile() {
    profile_class_.assign(dex_.NumTypeIds(), 0u);
    method_flags_.assign(dex_.NumMethodIds(), 0u);
    std::set<dex::TypeIndex> classes;
    std::set<uint16_t> hot, startup, post_startup;
    if (!info_.GetClassesAndMethods(dex_, &classes, &hot, &startup, &post_startup)) {
      return;
    }
    for (const dex::TypeIndex& type : classes) {
      if (type.index_ < profile_class_.size()) profile_class_[type.index_] = 1u;
    }
    const auto mark = [&](const std::set<uint16_t>& methods, uint8_t flag) {
      for (uint16_t method : methods) {
        if (method < method_flags_.size()) method_flags_[method] |= flag;
      }
    };
    mark(hot, kHot);
    mark(startup, kStartup);
    mark(post_startup, kPostStartup);
  }

  bool ReadClasses() {
    const uint32_t classes = dex_.NumClassDefs();
    for (uint32_t i = 0; i < dex_.NumProtoIds(); ++i) {
      if (dex_.GetProtoId(i).parameters_off_ != 0u) type_lists_.Add(dex_.GetProtoId(i).parameters_off_);
    }
    for (uint32_t i = 0; i < classes; ++i) {
      const DexFile::ClassDef& def = dex_.GetClassDef(i);
      if (def.interfaces_off_ != 0u) type_lists_.Add(def.interfaces_off_);
      if (def.static_values_off_ != 0u) arrays_.Add(def.static_values_off_);
      if (def.class_data_off_ != 0u) class_datas_.Add(def.class_data_off_);
      if (def.annotations_off_ != 0u) directories_.Add(def.annotations_off_);
    }
    for (uint32_t i = 0; i < dex_.NumCallSiteIds(); ++i) {
      if (dex_.GetCallSiteId(i).data_off_ == 0u) return No("a call site that is nowhere");
      arrays_.Add(dex_.GetCallSiteId(i).data_off_);
    }
    type_lists_.Done();
    arrays_.Done();
    class_datas_.Done();
    directories_.Done();
    return true;
  }

  bool ReadAnnotations() {
    for (uint32_t offset : directories_.old_offsets) {
      const uint32_t* dir = At<uint32_t>(offset);  // the class's set, then the numbers of fields, methods and parameters
      if (dir[0] != 0u) sets_.Add(dir[0]);
      const uint32_t* entry = dir + 4;
      for (uint32_t i = 0; i < dir[1] + dir[2]; ++i, entry += 2) {
        if (entry[1] == 0u) return No("annotations that are nowhere");
        sets_.Add(entry[1]);
      }
      for (uint32_t i = 0; i < dir[3]; ++i, entry += 2) {
        if (entry[1] == 0u) return No("annotations that are nowhere");
        ref_lists_.Add(entry[1]);
      }
    }
    ref_lists_.Done();
    for (uint32_t offset : ref_lists_.old_offsets) {
      const uint32_t* list = At<uint32_t>(offset);
      for (uint32_t i = 0; i < list[0]; ++i) {
        if (list[1 + i] != 0u) sets_.Add(list[1 + i]);
      }
    }
    sets_.Done();
    // DexLayout keeps every annotation of the section, used or not, and any other a set names.
    annotations_.old_offsets.reserve(annotations_count_);
    uint32_t next = annotations_start_;
    for (uint32_t i = 0; i < annotations_count_; ++i) {
      annotations_.Add(next);
      const uint8_t* p = b_ + next + 1u;
      if (!SkipAnnotation(&p)) return No("an annotation");
      next = p - b_;
    }
    const size_t in_section = annotations_.old_offsets.size();
    for (uint32_t offset : sets_.old_offsets) {
      const uint32_t* set = At<uint32_t>(offset);
      for (uint32_t i = 0; i < set[0]; ++i) {
        const uint32_t item = set[1 + i];
        if (item != 0u &&
            !std::binary_search(annotations_.old_offsets.begin(), annotations_.old_offsets.begin() + in_section, item)) {
          annotations_.Add(item);
        }
      }
    }
    annotations_.Done();
    return true;
  }

  // What the methods of a class' data are, each to fn(method index, access flags, code offset).
  template <typename Fn>
  void ForEachMethod(uint32_t class_data_offset, Fn&& fn) const {
    const uint8_t* p = b_ + class_data_offset;
    const uint32_t static_fields = DecodeUnsignedLeb128(&p);
    const uint32_t instance_fields = DecodeUnsignedLeb128(&p);
    const uint32_t direct = DecodeUnsignedLeb128(&p);
    const uint32_t virtuals = DecodeUnsignedLeb128(&p);
    for (uint32_t i = 0; i < static_fields + instance_fields; ++i) {
      DecodeUnsignedLeb128(&p);
      DecodeUnsignedLeb128(&p);
    }
    for (uint32_t count : {direct, virtuals}) {
      uint32_t index = 0u;
      for (uint32_t i = 0; i < count; ++i) {
        index += DecodeUnsignedLeb128(&p);
        const uint32_t flags = DecodeUnsignedLeb128(&p);
        const uint32_t code = DecodeUnsignedLeb128(&p);
        fn(index, flags, code);
      }
    }
  }

  bool ReadCode() {
    hot_string_.assign(dex_.NumStringIds(), 0u);
    shorty_.assign(dex_.NumStringIds(), 0u);
    std::vector<Code> all;
    all.reserve(dex_.NumMethodIds());
    for (uint32_t i = 0; i < dex_.NumClassDefs(); ++i) {
      const DexFile::ClassDef& def = dex_.GetClassDef(i);
      const bool in_profile = profile_class_[def.class_idx_.index_] != 0u;
      if (def.class_data_off_ == 0u) continue;
      ForEachMethod(def.class_data_off_, [&](uint32_t method, uint32_t flags, uint32_t code) {
        if (code == 0u) return;
        // (DexLayout::LayoutCodeItems)
        const bool clinit = (flags & kAccConstructor) != 0u && (flags & kAccStatic) != 0u;
        const uint8_t hotness = method_flags_[method];
        LayoutType type = LayoutType::kLayoutTypeUnused;
        if ((hotness & kHot) != 0u) {
          type = LayoutType::kLayoutTypeHot;
        } else if ((clinit && in_profile) || hotness == kStartup) {
          type = LayoutType::kLayoutTypeStartupOnly;
        } else if (clinit) {
          type = LayoutType::kLayoutTypeUsedOnce;
        } else if (hotness != 0u) {
          type = LayoutType::kLayoutTypeSometimesUsed;
        }
        all.push_back(Code { code, 0u, type });
        if (hotness != 0u || (clinit && in_profile)) {
          MarkMethodStrings(method, code, clinit && in_profile);
        }
      });
    }
    std::sort(all.begin(), all.end(), [](const Code& a, const Code& b) { return a.offset < b.offset; });
    size_t n = 0u;
    for (const Code& code : all) {
      if (n != 0u && all[n - 1u].offset == code.offset) {
        all[n - 1u].type = MergeLayoutType(all[n - 1u].type, code.type);
      } else {
        all[n++] = code;
      }
    }
    all.resize(n);
    codes_.old_offsets.reserve(n);
    for (Code& code : all) {
      codes_.Add(code.offset);
      const CodeItem* item = At<CodeItem>(code.offset);
      const uint32_t debug = DebugInfoOf(*item);
      if (debug != 0u) debug_infos_.Add(debug);
      if (item->tries_size != 0u && !HandlersLength(*item, &code.post_bytes)) return No("a catch handler list");
    }
    codes_.new_offsets.assign(n, 0u);
    debug_infos_.Done();
    // By kind, and in a kind as they were.
    codes_in_order_.reserve(n);
    for (size_t type = 0; type < static_cast<size_t>(LayoutType::kLayoutTypeCount); ++type) {
      for (size_t i = 0; i < n; ++i) {
        if (static_cast<size_t>(all[i].type) == type) codes_in_order_.push_back(i);
      }
    }
    code_ = std::move(all);
    return true;
  }

  // (As DexFile::GetDebugInfoStream: some have an offset past the end for none.)
  uint32_t DebugInfoOf(const CodeItem& item) const {
    return item.debug_info_off >= dex_.DataSize() ? 0u : item.debug_info_off;
  }

  static bool Shortest(const uint8_t* start, const uint8_t* end, bool is_signed) {
    if (end - start < 2) return true;
    if (!is_signed) return end[-1] != 0u;
    // The last byte says nothing the one before it did not: all sign bits.
    const uint8_t last = end[-1] & 0x7f;
    const bool negative = (end[-2] & 0x40) != 0u;
    return !(last == 0x00 && !negative) && !(last == 0x7f && negative);
  }

  // The length of the try items and the handlers, which are copied as they are: no table in them is changed. False where
  // a number is written longer than it needs to be (DexLayout writes it short).
  bool HandlersLength(const CodeItem& item, uint32_t* length) const {
    const uint8_t* start = reinterpret_cast<const uint8_t*>(&item) + RoundUp(item.InsnsEnd(), 4u);
    const uint8_t* handlers = start + item.tries_size * sizeof(DexFile::TryItem);
    const uint8_t* p = handlers;
    const auto uleb = [&]() {
      const uint8_t* from = p;
      DecodeUnsignedLeb128(&p);
      return Shortest(from, p, /* is_signed */ false);
    };
    const uint8_t* from = p;
    const uint32_t lists = DecodeUnsignedLeb128(&p);
    if (!Shortest(from, p, false)) return false;
    for (uint32_t i = 0; i < lists; ++i) {
      from = p;
      const int32_t size = DecodeSignedLeb128(&p);
      if (!Shortest(from, p, true)) return false;
      const uint32_t pairs = size < 0 ? -size : size;
      for (uint32_t j = 0; j < 2u * pairs + (size <= 0 ? 1u : 0u); ++j) {
        if (!uleb()) return false;
      }
    }
    // Every try item names a list of these by where it begins; one that names something else is DexLayout's to write.
    const DexFile::TryItem* tries = reinterpret_cast<const DexFile::TryItem*>(start);
    for (uint32_t i = 0; i < item.tries_size; ++i) {
      if (tries[i].handler_off_ == 0u || tries[i].handler_off_ >= p - handlers) return false;
    }
    *length = p - start;
    return true;
  }

  // The strings a method of the profile may look up (DexLayout::LayoutStringData).
  void MarkMethodStrings(uint32_t method, uint32_t code_offset, bool startup_clinit) {
    shorty_[dex_.GetProtoId(dex_.GetMethodId(method).proto_idx_).shorty_idx_.index_] = 1u;
    const CodeItem* item = At<CodeItem>(code_offset);
    const DexInstructionIterator begin(item->Insns(), 0u), end(item->Insns(), item->insns_size);
    SafeDexInstructionIterator it(begin, end);
    for (; !it.IsErrorState() && it < end; ++it) {
      SafeDexInstructionIterator next = it;
      ++next;
      if (next.IsErrorState()) break;
      const Instruction& inst = it.Inst();
      uint32_t index = 0u;
      switch (Instruction::FormatOf(inst.Opcode())) {
        case Instruction::k21c:
        case Instruction::k35c:
        case Instruction::k3rc:
        case Instruction::k45cc:
        case Instruction::k4rcc:
        case Instruction::k31c:
          index = inst.VRegB();
          break;
        case Instruction::k22c:
          index = inst.VRegC();
          break;
        default:
          break;
      }
      switch (Instruction::IndexTypeOf(inst.Opcode())) {
        case Instruction::kIndexStringRef:
          if (index < dex_.NumStringIds()) hot_string_[index] = 1u;
          break;
        case Instruction::kIndexFieldRef:
          if (index < dex_.NumFieldIds()) {
            const DexFile::FieldId& field = dex_.GetFieldId(index);
            MarkType(field.class_idx_);
            hot_string_[field.name_idx_.index_] = 1u;
            MarkType(field.type_idx_);
          }
          break;
        case Instruction::kIndexMethodRef:
        case Instruction::kIndexMethodAndProtoRef:
          if (startup_clinit && index < dex_.NumMethodIds()) {
            const DexFile::MethodId& callee = dex_.GetMethodId(index);
            MarkType(callee.class_idx_);
            hot_string_[callee.name_idx_.index_] = 1u;
            shorty_[dex_.GetProtoId(callee.proto_idx_).shorty_idx_.index_] = 1u;
          }
          break;
        default:
          break;
      }
    }
  }

  void MarkType(dex::TypeIndex type) { hot_string_[dex_.GetTypeId(type).descriptor_idx_.index_] = 1u; }

  void MarkStrings() {
    for (uint32_t i = 0; i < dex_.NumClassDefs(); ++i) {
      const DexFile::ClassDef& def = dex_.GetClassDef(i);
      if (profile_class_[def.class_idx_.index_] == 0u) continue;
      MarkType(def.class_idx_);
      if (def.superclass_idx_.IsValid()) MarkType(def.superclass_idx_);
      if (def.interfaces_off_ != 0u) {
        const DexFile::TypeList* interfaces = At<DexFile::TypeList>(def.interfaces_off_);
        for (uint32_t j = 0; j < interfaces->Size(); ++j) MarkType(interfaces->GetTypeItem(j).type_idx_);
      }
    }
  }

  // ---- writing (`out_` is zeros past what is written, so what is skipped to an alignment is zeros)

  uint8_t* Room(size_t length) {
    if (UNLIKELY(pos_ + length > out_->size())) {
      out_->resize((pos_ + length) * 9u / 8u + 4096u, 0u);
    }
    return out_->data() + pos_;
  }
  void Put(const void* data, size_t length) {
    memcpy(Room(length), data, length);
    pos_ += length;
  }
  void Put32(uint32_t value) { Put(&value, sizeof(value)); }
  void PutUleb(uint32_t value) { pos_ = EncodeUnsignedLeb128(Room(5u), value) - out_->data(); }
  void Skip(size_t length) {
    Room(length);
    pos_ += length;
  }
  void Align(size_t alignment) { Skip(RoundUp(pos_, alignment) - pos_); }

  struct Section {
    uint16_t type;
    uint32_t size, offset;
  };
  // A section of `size` items begins here (before the first one's alignment, as DexWriter notes it).
  uint32_t Begin(uint16_t type, uint32_t size, uint32_t offset_if_empty = 0u) {
    if (size == 0u) return offset_if_empty;
    map_.push_back(Section { type, size, static_cast<uint32_t>(pos_) });
    return pos_;
  }

  bool Write(DexLayoutSections* sections) {
    DexFile::Header header = h_;
    map_.push_back(Section { DexFile::kDexTypeHeaderItem, 1u, 0u });
    header.string_ids_off_ = Begin(DexFile::kDexTypeStringIdItem, h_.string_ids_size_, h_.string_ids_off_);
    const size_t string_ids = pos_;
    Skip(h_.string_ids_size_ * sizeof(DexFile::StringId));
    header.type_ids_off_ = Begin(DexFile::kDexTypeTypeIdItem, h_.type_ids_size_, h_.type_ids_off_);
    Put(b_ + h_.type_ids_off_, h_.type_ids_size_ * sizeof(DexFile::TypeId));
    header.proto_ids_off_ = Begin(DexFile::kDexTypeProtoIdItem, h_.proto_ids_size_, h_.proto_ids_off_);
    const size_t proto_ids = pos_;
    Skip(h_.proto_ids_size_ * sizeof(DexFile::ProtoId));
    header.field_ids_off_ = Begin(DexFile::kDexTypeFieldIdItem, h_.field_ids_size_, h_.field_ids_off_);
    Put(b_ + h_.field_ids_off_, h_.field_ids_size_ * sizeof(DexFile::FieldId));
    header.method_ids_off_ = Begin(DexFile::kDexTypeMethodIdItem, h_.method_ids_size_, h_.method_ids_off_);
    Put(b_ + h_.method_ids_off_, h_.method_ids_size_ * sizeof(DexFile::MethodId));
    header.class_defs_off_ = Begin(DexFile::kDexTypeClassDefItem, h_.class_defs_size_, h_.class_defs_off_);
    const size_t class_defs = pos_;
    Skip(h_.class_defs_size_ * sizeof(DexFile::ClassDef));
    Begin(DexFile::kDexTypeCallSiteIdItem, dex_.NumCallSiteIds());
    const size_t call_sites = pos_;
    Skip(dex_.NumCallSiteIds() * sizeof(DexFile::CallSiteIdItem));
    Begin(DexFile::kDexTypeMethodHandleItem, dex_.NumMethodHandles());
    for (uint32_t i = 0; i < dex_.NumMethodHandles(); ++i) {
      const DexFile::MethodHandleItem& handle = dex_.GetMethodHandle(i);
      const uint16_t item[4] = { handle.method_handle_type_, 0u, handle.field_or_method_idx_, 0u };
      Put(item, sizeof(item));
    }

    Align(kDataAlignment);
    const uint32_t data_offset = pos_;
    WriteCode(sections);
    Begin(DexFile::kDexTypeEncodedArrayItem, arrays_.Size());
    for (size_t i = 0; i < arrays_.Size(); ++i) {
      arrays_.new_offsets[i] = pos_;
      const uint8_t* p = b_ + arrays_.old_offsets[i];
      if (!CopyArray(&p)) return No("an encoded array");
    }
    Begin(DexFile::kDexTypeAnnotationItem, annotations_.Size());
    for (size_t i = 0; i < annotations_.Size(); ++i) {
      annotations_.new_offsets[i] = pos_;
      const uint8_t* p = b_ + annotations_.old_offsets[i];
      Put(p++, 1u);  // its visibility
      if (!CopyAnnotation(&p)) return No("an annotation's value");
    }
    WriteAnnotationLists();
    Begin(DexFile::kDexTypeTypeList, type_lists_.Size());
    for (size_t i = 0; i < type_lists_.Size(); ++i) {
      Align(4u);
      type_lists_.new_offsets[i] = pos_;
      const uint32_t* list = At<uint32_t>(type_lists_.old_offsets[i]);
      Put(list, sizeof(uint32_t) + list[0] * sizeof(uint16_t));
    }
    WriteClassDatas();
    std::vector<uint32_t> string_offsets(dex_.NumStringIds());
    WriteStringDatas(&string_offsets);

    memcpy(out_->data() + string_ids, string_offsets.data(), string_offsets.size() * sizeof(uint32_t));
    uint32_t* protos = reinterpret_cast<uint32_t*>(out_->data() + proto_ids);
    for (uint32_t i = 0; i < dex_.NumProtoIds(); ++i, protos += 3) {
      const DexFile::ProtoId& proto = dex_.GetProtoId(i);
      protos[0] = proto.shorty_idx_.index_;
      protos[1] = proto.return_type_idx_.index_;
      protos[2] = type_lists_.New(proto.parameters_off_);
    }
    uint32_t* defs = reinterpret_cast<uint32_t*>(out_->data() + class_defs);
    for (uint32_t i = 0; i < dex_.NumClassDefs(); ++i, defs += 8) {
      const DexFile::ClassDef& def = dex_.GetClassDef(i);
      defs[0] = def.class_idx_.index_;
      defs[1] = def.access_flags_;
      defs[2] = def.superclass_idx_.IsValid() ? def.superclass_idx_.index_ : dex::kDexNoIndex;
      defs[3] = type_lists_.New(def.interfaces_off_);
      defs[4] = def.source_file_idx_.index_;
      defs[5] = directories_.New(def.annotations_off_);
      defs[6] = class_datas_.New(def.class_data_off_);
      defs[7] = arrays_.New(def.static_values_off_);
    }
    uint32_t* sites = reinterpret_cast<uint32_t*>(out_->data() + call_sites);
    for (uint32_t i = 0; i < dex_.NumCallSiteIds(); ++i) {
      sites[i] = arrays_.New(dex_.GetCallSiteId(i).data_off_);
    }

    Align(4u);
    header.map_off_ = pos_;
    map_.push_back(Section { DexFile::kDexTypeMapList, 1u, header.map_off_ });
    // (All in the order they were written, which is the order of their offsets.)
    Put32(map_.size());
    for (const Section& section : map_) {
      const uint16_t type[2] = { section.type, 0u };
      Put(type, sizeof(type));
      Put32(section.size);
      Put32(section.offset);
    }
    Align(kDataAlignment);
    header.data_size_ = pos_ - data_offset;
    header.data_off_ = data_offset;
    header.header_size_ = sizeof(DexFile::Header);
    header.file_size_ = pos_;
    out_->resize(pos_);
    memcpy(out_->data(), &header, sizeof(header));
    header.checksum_ = DexFile::CalculateChecksum(out_->data(), pos_);
    memcpy(out_->data(), &header, sizeof(header));
    return true;
  }

  void WriteCode(DexLayoutSections* sections) {
    DexLayoutSection& code_section =
        sections->sections_[static_cast<size_t>(DexLayoutSections::SectionType::kSectionTypeCode)];
    // Where each goes, and after them the debug infos they name: then they can be written whole.
    Begin(DexFile::kDexTypeCodeItem, code_.size());
    size_t at = pos_;
    for (uint32_t i : codes_in_order_) {
      const Code& code = code_[i];
      const CodeItem* item = At<CodeItem>(code.offset);
      const size_t start = at;
      at = RoundUp(at, 4u);
      codes_.new_offsets[i] = at;
      at += item->InsnsEnd();
      if (item->tries_size != 0u) at = RoundUp(at, 4u) + code.post_bytes;
      code_section.parts_[static_cast<size_t>(code.type)].CombineSection(start, at);
    }
    const size_t code_end = at;
    std::vector<uint32_t> debug_sizes(debug_infos_.Size());
    for (size_t i = 0; i < debug_infos_.Size(); ++i) {
      debug_infos_.new_offsets[i] = at;
      debug_sizes[i] = DebugInfoLength(b_ + debug_infos_.old_offsets[i]);
      at += debug_sizes[i];
    }
    Room(at - pos_);
    uint8_t* const out = out_->data();
    for (uint32_t i : codes_in_order_) {
      const CodeItem* item = At<CodeItem>(code_[i].offset);
      uint8_t* to = out + codes_.new_offsets[i];
      const size_t length = item->InsnsEnd();
      memcpy(to, item, length);
      const uint32_t debug = debug_infos_.New(DebugInfoOf(*item));
      memcpy(to + offsetof(CodeItem, debug_info_off), &debug, sizeof(debug));
      if (item->tries_size != 0u) {
        memcpy(to + RoundUp(length, 4u), reinterpret_cast<const uint8_t*>(item) + RoundUp(length, 4u), code_[i].post_bytes);
      }
    }
    pos_ = code_end;
    Begin(DexFile::kDexTypeDebugInfoItem, debug_infos_.Size());
    for (size_t i = 0; i < debug_infos_.Size(); ++i) {
      Put(b_ + debug_infos_.old_offsets[i], debug_sizes[i]);
    }
  }

  void WriteAnnotationLists() {
    Begin(DexFile::kDexTypeAnnotationSetItem, sets_.Size());
    for (size_t i = 0; i < sets_.Size(); ++i) {
      Align(4u);
      sets_.new_offsets[i] = pos_;
      const uint32_t* set = At<uint32_t>(sets_.old_offsets[i]);
      const size_t size_at = pos_;
      uint32_t size = 0u;
      Skip(sizeof(uint32_t));
      for (uint32_t j = 0; j < set[0]; ++j) {
        if (set[1 + j] == 0u) continue;
        Put32(annotations_.New(set[1 + j]));
        ++size;
      }
      memcpy(out_->data() + size_at, &size, sizeof(size));
    }
    Begin(DexFile::kDexTypeAnnotationSetRefList, ref_lists_.Size());
    for (size_t i = 0; i < ref_lists_.Size(); ++i) {
      Align(4u);
      ref_lists_.new_offsets[i] = pos_;
      const uint32_t* list = At<uint32_t>(ref_lists_.old_offsets[i]);
      Put32(list[0]);
      for (uint32_t j = 0; j < list[0]; ++j) Put32(sets_.New(list[1 + j]));
    }
    Begin(DexFile::kDexTypeAnnotationsDirectoryItem, directories_.Size());
    for (size_t i = 0; i < directories_.Size(); ++i) {
      Align(4u);
      directories_.new_offsets[i] = pos_;
      const uint32_t* dir = At<uint32_t>(directories_.old_offsets[i]);
      const uint32_t head[4] = { sets_.New(dir[0]), dir[1], dir[2], dir[3] };
      Put(head, sizeof(head));
      const uint32_t* entry = dir + 4;
      for (uint32_t j = 0; j < dir[1] + dir[2] + dir[3]; ++j, entry += 2) {
        Put32(entry[0]);
        Put32(j < dir[1] + dir[2] ? sets_.New(entry[1]) : ref_lists_.New(entry[1]));
      }
    }
  }

  // The classes of the profile first (DexLayout::LayoutClassDefsAndClassData).
  void WriteClassDatas() {
    Begin(DexFile::kDexTypeClassDataItem, class_datas_.Size());
    for (const uint8_t in_profile : {1u, 0u}) {
      for (uint32_t i = 0; i < dex_.NumClassDefs(); ++i) {
        const DexFile::ClassDef& def = dex_.GetClassDef(i);
        if (def.class_data_off_ == 0u || profile_class_[def.class_idx_.index_] != in_profile) continue;
        uint32_t* new_offset = &class_datas_.new_offsets[class_datas_.Index(def.class_data_off_)];
        if (*new_offset != 0u) continue;  // another class's too
        *new_offset = pos_;
        const uint8_t* p = b_ + def.class_data_off_;
        uint32_t sizes[4];
        for (uint32_t& size : sizes) PutUleb(size = DecodeUnsignedLeb128(&p));
        for (uint32_t j = 0; j < 2u * (sizes[0] + sizes[1]); ++j) PutUleb(DecodeUnsignedLeb128(&p));
        for (uint32_t j = 0; j < sizes[2] + sizes[3]; ++j) {
          PutUleb(DecodeUnsignedLeb128(&p));
          PutUleb(DecodeUnsignedLeb128(&p));
          PutUleb(codes_.New(DecodeUnsignedLeb128(&p)));
        }
      }
    }
  }

  // The strings looked up when the app starts last, the shorties among each half after the others, else as they were.
  void WriteStringDatas(std::vector<uint32_t>* offsets) {
    Begin(DexFile::kDexTypeStringDataItem, dex_.NumStringIds());
    for (const uint32_t kind : {0u, 1u, 2u, 3u}) {
      for (uint32_t i = 0; i < dex_.NumStringIds(); ++i) {
        if (hot_string_[i] * 2u + shorty_[i] != kind) continue;
        (*offsets)[i] = pos_;
        const uint8_t* p = b_ + dex_.GetStringId(dex::StringIndex(i)).string_data_off_;
        PutUleb(DecodeUnsignedLeb128(&p));
        Put(p, strlen(reinterpret_cast<const char*>(p)) + 1u);
      }
    }
  }

  // ---- encoded values, read as dex_ir reads them and written as DexWriter does

  static uint64_t ReadValue(const uint8_t** p, uint8_t length, bool sign_extend) {
    uint64_t value = 0u;
    for (uint32_t i = 0; i <= length; ++i) value |= static_cast<uint64_t>(*(*p)++) << (i * 8);
    if (sign_extend) {
      const int shift = (7 - length) * 8;
      return static_cast<uint64_t>(static_cast<int64_t>(value << shift) >> shift);
    }
    return value;
  }

  void PutValue(uint8_t type, const uint8_t* bytes, size_t length) {
    const uint8_t head = static_cast<uint8_t>(((length - 1u) << 5) | type);
    Put(&head, 1u);
    Put(bytes, length);
  }
  void PutSigned(uint8_t type, int64_t value) {
    uint8_t buffer[8];
    size_t length = 0u;
    if (value >= 0) {
      for (; value > 0x7f; value >>= 8) buffer[length++] = static_cast<uint8_t>(value);
    } else {
      for (; value < -0x80; value >>= 8) buffer[length++] = static_cast<uint8_t>(value);
    }
    buffer[length++] = static_cast<uint8_t>(value);
    PutValue(type, buffer, length);
  }
  void PutUnsigned(uint8_t type, uint32_t value) {
    uint8_t buffer[4];
    size_t length = 0u;
    do {
      buffer[length++] = static_cast<uint8_t>(value);
      value >>= 8;
    } while (value != 0u);
    PutValue(type, buffer, length);
  }
  // A float or a double: its high bytes, without the zeros at its low end.
  void PutFloating(uint8_t type, uint64_t bits, size_t size) {
    uint8_t buffer[8];
    size_t index = size;
    bits <<= (8u - size) * 8u;
    do {
      buffer[--index] = static_cast<uint8_t>(bits >> 56);
      bits <<= 8;
    } while (bits != 0u);
    PutValue(type, buffer + index, size - index);
  }

  bool CopyValue(const uint8_t** p) {
    const uint8_t head = *(*p)++;
    const uint8_t type = head & 0x1f, length = head >> 5;
    switch (type) {
      case DexFile::kDexAnnotationByte:
        PutSigned(type, static_cast<int8_t>(ReadValue(p, length, false)));
        return true;
      case DexFile::kDexAnnotationShort:
        PutSigned(type, static_cast<int16_t>(ReadValue(p, length, true)));
        return true;
      case DexFile::kDexAnnotationChar:
        PutUnsigned(type, static_cast<uint16_t>(ReadValue(p, length, false)));
        return true;
      case DexFile::kDexAnnotationInt:
        PutSigned(type, static_cast<int32_t>(ReadValue(p, length, true)));
        return true;
      case DexFile::kDexAnnotationLong:
        PutSigned(type, static_cast<int64_t>(ReadValue(p, length, true)));
        return true;
      case DexFile::kDexAnnotationFloat:
        PutFloating(type, static_cast<uint32_t>(ReadValue(p, length, false)) << ((3 - length) * 8), 4u);
        return true;
      case DexFile::kDexAnnotationDouble:
        PutFloating(type, ReadValue(p, length, false) << ((7 - length) * 8), 8u);
        return true;
      case DexFile::kDexAnnotationMethodType:
      case DexFile::kDexAnnotationMethodHandle:
      case DexFile::kDexAnnotationString:
      case DexFile::kDexAnnotationType:
      case DexFile::kDexAnnotationField:
      case DexFile::kDexAnnotationEnum:
      case DexFile::kDexAnnotationMethod:
        PutUnsigned(type, static_cast<uint32_t>(ReadValue(p, length, false)));
        return true;
      case DexFile::kDexAnnotationArray:
        Put(&type, 1u);
        return CopyArray(p);
      case DexFile::kDexAnnotationAnnotation:
        Put(&type, 1u);
        return CopyAnnotation(p);
      case DexFile::kDexAnnotationNull:
        Put(&type, 1u);
        return true;
      case DexFile::kDexAnnotationBoolean: {
        const uint8_t value = static_cast<uint8_t>((length != 0u ? 1u : 0u) << 5 | type);
        Put(&value, 1u);
        return true;
      }
      default:
        return false;
    }
  }

  bool CopyArray(const uint8_t** p) {
    const uint32_t size = DecodeUnsignedLeb128(p);
    PutUleb(size);
    for (uint32_t i = 0; i < size; ++i) {
      if (!CopyValue(p)) return false;
    }
    return true;
  }

  bool CopyAnnotation(const uint8_t** p) {
    PutUleb(DecodeUnsignedLeb128(p));  // its type
    const uint32_t size = DecodeUnsignedLeb128(p);
    PutUleb(size);
    for (uint32_t i = 0; i < size; ++i) {
      PutUleb(DecodeUnsignedLeb128(p));  // the element's name
      if (!CopyValue(p)) return false;
    }
    return true;
  }

  static bool SkipValue(const uint8_t** p) {
    const uint8_t head = *(*p)++;
    switch (head & 0x1f) {
      case DexFile::kDexAnnotationArray: {
        for (uint32_t size = DecodeUnsignedLeb128(p); size != 0u; --size) {
          if (!SkipValue(p)) return false;
        }
        return true;
      }
      case DexFile::kDexAnnotationAnnotation:
        return SkipAnnotation(p);
      case DexFile::kDexAnnotationNull:
      case DexFile::kDexAnnotationBoolean:
        return true;
      case DexFile::kDexAnnotationByte:
      case DexFile::kDexAnnotationShort:
      case DexFile::kDexAnnotationChar:
      case DexFile::kDexAnnotationInt:
      case DexFile::kDexAnnotationLong:
      case DexFile::kDexAnnotationFloat:
      case DexFile::kDexAnnotationDouble:
      case DexFile::kDexAnnotationMethodType:
      case DexFile::kDexAnnotationMethodHandle:
      case DexFile::kDexAnnotationString:
      case DexFile::kDexAnnotationType:
      case DexFile::kDexAnnotationField:
      case DexFile::kDexAnnotationEnum:
      case DexFile::kDexAnnotationMethod:
        *p += (head >> 5) + 1u;
        return true;
      default:
        return false;
    }
  }
  static bool SkipAnnotation(const uint8_t** p) {
    DecodeUnsignedLeb128(p);
    for (uint32_t size = DecodeUnsignedLeb128(p); size != 0u; --size) {
      DecodeUnsignedLeb128(p);
      if (!SkipValue(p)) return false;
    }
    return true;
  }

  // (dex_ir.cc, GetDebugInfoStreamSize)
  static uint32_t DebugInfoLength(const uint8_t* start) {
    const uint8_t* p = start;
    DecodeUnsignedLeb128(&p);
    for (uint32_t parameters = DecodeUnsignedLeb128(&p); parameters != 0u; --parameters) DecodeUnsignedLeb128(&p);
    for (;;) {
      switch (*p++) {
        case DexFile::DBG_END_SEQUENCE:
          return p - start;
        case DexFile::DBG_START_LOCAL_EXTENDED:
          DecodeUnsignedLeb128(&p);
          FALLTHROUGH_INTENDED;
        case DexFile::DBG_START_LOCAL:
          DecodeUnsignedLeb128(&p);
          DecodeUnsignedLeb128(&p);
          FALLTHROUGH_INTENDED;
        case DexFile::DBG_ADVANCE_PC:
        case DexFile::DBG_ADVANCE_LINE:
        case DexFile::DBG_END_LOCAL:
        case DexFile::DBG_RESTART_LOCAL:
        case DexFile::DBG_SET_FILE:
          DecodeUnsignedLeb128(&p);
          break;
        default:
          break;
      }
    }
  }

  static constexpr size_t kDataAlignment = 8u;  // DexWriter::kDataSectionAlignment

  const DexFile& dex_;
  const ProfileCompilationInfo& info_;
  const uint8_t* const b_;
  const DexFile::Header& h_;
  const char* why_ = "";
  uint32_t annotations_start_ = 0u, annotations_count_ = 0u;
  std::vector<uint8_t> profile_class_, method_flags_, hot_string_, shorty_;
  Items type_lists_, arrays_, class_datas_, directories_, sets_, ref_lists_, annotations_, codes_, debug_infos_;
  std::vector<Code> code_;
  std::vector<uint32_t> codes_in_order_;
  std::vector<Section> map_;
  std::vector<uint8_t>* out_ = nullptr;
  size_t pos_ = 0u;
};

}  // namespace megler
}  // namespace art

#endif  // MEGLER_ANDROID9_ART_DEX_LAYOUT_H_
