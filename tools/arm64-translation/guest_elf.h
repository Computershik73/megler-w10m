#pragma once

#include <array>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <functional>
#include <memory>
#include <optional>
#include <span>
#include <string>
#include <string_view>
#include <unordered_map>
#include <vector>

#include "elf/mg_elf.h"

namespace megler::arm64 {

using Address = std::uint64_t;

// Heap addresses advance even when blocks are freed. Keep worker stacks in a separate guest range.
inline constexpr Address guest_heap_start = 0x10000000;
inline constexpr Address guest_worker_stacks_start = 0x10000000000;

class GuestMemory {
public:
    void map(Address start, std::uint64_t size, unsigned permissions, std::span<const std::byte> contents = {});
    const std::byte* view(Address address, std::uint64_t size, unsigned permissions = PF_R) const;
    std::span<const std::byte> readablePrefix(Address address, std::size_t limit) const;
    // Like Jadyx, specialize aligned instruction fetches. Keep only a hint,
    // never a pointer or copied page across remaps, snapshots or JIT writes.
    std::optional<std::uint32_t> instruction(Address address) const {
        if (address & 3) return std::nullopt;
        if (address >= external_start) return read<std::uint32_t>(address, PF_X);
        const auto fits = [&](const Segment& s) {
            return s.size() >= 4 && address - s.start <= s.size() - 4;
        };
        if (code_segment >= segments.size() || !fits(segments[code_segment])) {
            const auto* s = findSegment(address, 4);
            if (!s) return std::nullopt;
            code_segment = static_cast<std::size_t>(s - segments.data());
        }
        const auto& s = segments[code_segment];
        const auto offset = address - s.start;
        if (s.pages.empty()) {
            if (!(s.permissions & PF_X)) return std::nullopt;
        } else {
            const auto access = s.pages[offset / page_size];
            if (access < 0 || !(access & PF_X)) return std::nullopt;
        }
        std::uint32_t word;
        std::memcpy(&word, s.data() + offset, sizeof(word));
        return word;
    }
    void sealReadOnly(Address address, std::uint64_t size);
    // Driver-owned storage is borrowed until the GLES buffer is unmapped.
    Address mapExternal(std::span<std::byte> storage, unsigned permissions);
    void unmapExternal(Address address);
    static constexpr std::uint64_t page_size = 4096;
    static constexpr std::uint64_t max_mapped_bytes = 640 * 1024 * 1024;
    static constexpr std::uint64_t max_reserved_bytes = 16ull << 30;
    std::uint64_t mappedBytes() const { return mapped; }
    // Eager snapshot for private mappings. The caller accounts for the parent and other processes.
    std::unique_ptr<GuestMemory> snapshotPrivate(std::uint64_t remaining_bytes) const;
    using SharedBytes = std::shared_ptr<std::vector<std::byte>>;
    bool mapShared(Address start, std::uint64_t size, unsigned permissions, std::shared_ptr<std::byte> storage);
    bool reserve(Address start, std::uint64_t size);
    bool commit(Address start, std::uint64_t size, unsigned permissions);
    bool decommit(Address start, std::uint64_t size);
    std::optional<int> pageAccess(Address address) const;
    void openWriteWatch(Address start, std::uint64_t size);
    bool watchWrites(Address start, std::uint64_t size);
    std::optional<std::vector<std::uint32_t>> writtenPages(
        Address start, std::uint64_t size, std::size_t capacity, bool reset);
    std::byte* writable(Address address, std::uint64_t size);
    bool protect(Address start, std::uint64_t size, unsigned permissions, bool committedOnly = false);
    bool unmap(Address start, std::uint64_t size);

    template<class T> std::optional<T> read(Address address, unsigned permissions = PF_R) const {
        const auto* bytes = view(address, sizeof(T), permissions);
        if (!bytes)
            return std::nullopt;

        T value;
        std::memcpy(&value, bytes, sizeof(value));
        return value;
    }

    template<class T> bool write(Address address, T value) {
        auto* target = writable(address, sizeof(T));
        if (!target)
            return false;

        std::memcpy(target, &value, sizeof(value));
        return true;
    }

private:
    struct ReleaseReservation {
        void operator()(std::byte* base) const noexcept;
    };
    struct Segment {
        Address start;
        unsigned permissions;
        std::vector<std::byte> bytes;
        std::vector<std::int8_t> pages;
        mutable std::vector<std::uint8_t> dirty;
        std::unique_ptr<std::byte, ReleaseReservation> reservation{};
        std::uint64_t committed = 0;
        std::shared_ptr<std::byte> shared{};
        std::size_t size() const { return reservation || shared ? pages.size() * page_size : bytes.size(); }
        const std::byte* data() const { return shared ? shared.get() : reservation ? reservation.get() : bytes.data(); }
    };
    struct Range {
        Address start;
        std::uint64_t size;
    };

    std::vector<Segment>::iterator insertionPoint(Address start, Address end);
    void removeUnmapped();
    const Segment* findSegment(Address address, std::uint64_t size) const;
    Segment* pageSegment(Address start, std::uint64_t size);
    static constexpr Address external_start = 0x20000000000;
    struct ExternalRange {
        Address address;
        std::span<std::byte> storage;
        unsigned permissions;
    };
    Address external_next = external_start;
    std::vector<ExternalRange> external_ranges;
    std::vector<Segment> segments;
    std::size_t unmapped_segments = 0;
    std::vector<Range> read_only;
    Address read_only_end = 0;
    // One-based hints, rechecked against the current segment table on every access.
    mutable std::array<std::size_t, 64> recent_segments{};
    mutable std::size_t code_segment = 0;
    std::uint64_t mapped = 0;
    std::uint64_t reserved = 0;
};

struct ElfImage {
    GuestMemory memory;
    std::unordered_map<std::string, Address> functions;
    std::vector<Address> initializers;
};

using ImportResolver = std::function<std::optional<Address>(std::string_view)>;

// Maps one little-endian AArch64 shared object. Relocations use guest virtual addresses.
ElfImage loadElf(std::span<const std::byte> file, Address bias, const ImportResolver& resolve);

} // namespace megler::arm64
