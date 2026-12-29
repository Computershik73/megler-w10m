#include "core_bridge.h"
#include <sstream>
#include "host/mg_host.h"
extern "C" {
#include "appx/mg_appx.h"
int mg_test_heap_whole(void);
int mg_test_plain_refusal(void);
}
#include "host/mg_host_names.h"

#include <algorithm>
#include <atomic>
#include <bit>
#include <chrono>
#include <cmath>
#include <cerrno>
#include <cstdio>
#include <cstdlib>
#include <ctime>
#include <limits>
#include <locale>
#include <stdexcept>
#include <type_traits>
#include <utility>

#define WIN32_LEAN_AND_MEAN
#define NOMINMAX
#include <windows.h>
#include <bcrypt.h>

namespace megler::arm64 {
namespace {

constexpr auto page = GuestMemory::page_size;
constexpr std::uint64_t allocation_limit = 64 * 1024 * 1024;
// A virtual arena may exceed the commit budget. GuestMemory charges pages as they are committed.
constexpr std::uint64_t page_range_limit = GuestMemory::max_reserved_bytes;
// Larger application heap blocks still count toward the guest's total memory limit.
constexpr std::uint64_t heap_block_limit = 128 * 1024 * 1024;

constexpr char bridge_name[] = "win32-x64-arm64-translated";

template<class Clock> Address nanosecondsNow() {
    return static_cast<Address>(std::chrono::duration_cast<std::chrono::nanoseconds>(
        Clock::now().time_since_epoch()).count());
}

unsigned elfPermissions(Address mask) {
    if (mask > MG_PROT_RWX)
        throw std::runtime_error("invalid guest page protection");
    return ((mask & MG_PROT_R) ? PF_R : 0) | ((mask & 2) ? PF_W : 0) | ((mask & 4) ? PF_X : 0);
}

int ioError(DWORD code) {
    switch (code) {
    case ERROR_FILE_NOT_FOUND:
    case ERROR_PATH_NOT_FOUND: return MG_E_NOENT;
    case ERROR_ACCESS_DENIED: return MG_E_ACCESS;
    case ERROR_SHARING_VIOLATION:
    case ERROR_LOCK_VIOLATION:
    case ERROR_IO_PENDING: return MG_E_BUSY;
    case ERROR_NEGATIVE_SEEK:
    case ERROR_INVALID_PARAMETER: return MG_E_INVAL;
    case ERROR_DISK_FULL: return MG_E_NOSPC;
    case ERROR_DIR_NOT_EMPTY: return MG_E_NOTEMPTY;
    case ERROR_DIRECTORY: return MG_E_NOTDIR;
    case ERROR_FILE_EXISTS:
    case ERROR_ALREADY_EXISTS: return MG_E_EXIST;
    default: return MG_E_IO;
    }
}

std::filesystem::path win32Path(const std::filesystem::path& path) {
    if (path.native().size() < MAX_PATH - 12)
        return path;
    const auto absolute = std::filesystem::absolute(path).lexically_normal().make_preferred();
    const auto& name = absolute.native();
    if (name.starts_with(L"\\\\?\\") || name.starts_with(L"\\\\.\\"))
        return absolute;
    if (name.starts_with(L"\\\\"))
        return std::filesystem::path(L"\\\\?\\UNC\\" + name.substr(2));
    return std::filesystem::path(L"\\\\?\\" + name);
}

DWORD setFileWritable(const std::filesystem::path& path, DWORD attributes, bool writable) {
    auto requested = attributes & ~static_cast<DWORD>(FILE_ATTRIBUTE_NORMAL | FILE_ATTRIBUTE_READONLY);
    if (!writable)
        requested |= FILE_ATTRIBUTE_READONLY;
    if (!requested)
        requested = FILE_ATTRIBUTE_NORMAL;
    return requested == attributes || SetFileAttributesW(path.c_str(), requested) ? ERROR_SUCCESS : GetLastError();
}

DWORD setPathTimes(const std::filesystem::path& path, std::int64_t access, std::int64_t modified) {
    CREATEFILE2_EXTENDED_PARAMETERS params{};
    params.dwSize = sizeof(params);
    params.dwFileFlags = FILE_FLAG_BACKUP_SEMANTICS;
    const auto file = CreateFile2(path.c_str(), FILE_WRITE_ATTRIBUTES,
        FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE, OPEN_EXISTING, &params);
    if (file == INVALID_HANDLE_VALUE)
        return GetLastError();

    const auto fileTime = [](std::int64_t ns) -> FILETIME {
        constexpr std::int64_t unix_epoch = 116444736000000000;
        const auto ticks = static_cast<std::uint64_t>(ns / 100 + unix_epoch);
        return {static_cast<DWORD>(ticks), static_cast<DWORD>(ticks >> 32)};
    };
    const auto access_time = fileTime(access);
    const auto modified_time = fileTime(modified);
    const auto error = SetFileTime(file, nullptr, access == MG_TIME_KEEP ? nullptr : &access_time,
                                  modified == MG_TIME_KEEP ? nullptr : &modified_time)
                           ? ERROR_SUCCESS : GetLastError();
    CloseHandle(file);
    return error;
}

DWORD statPath(const std::filesystem::path& path, mg_stat& st) {
    WIN32_FILE_ATTRIBUTE_DATA attributes{};
    if (!GetFileAttributesExW(path.c_str(), GetFileExInfoStandard, &attributes))
        return GetLastError();
    const auto ns = [](FILETIME time) {
        constexpr std::uint64_t unix_epoch = 116444736000000000;
        const auto ticks = (std::uint64_t{time.dwHighDateTime} << 32) | time.dwLowDateTime;
        return static_cast<std::int64_t>((ticks - unix_epoch) * 100);
    };
    st.is_dir = (attributes.dwFileAttributes & FILE_ATTRIBUTE_DIRECTORY) != 0;
    st.read_only = !st.is_dir && (attributes.dwFileAttributes & FILE_ATTRIBUTE_READONLY) != 0;
    st.size = (std::uint64_t{attributes.nFileSizeHigh} << 32) | attributes.nFileSizeLow;
    st.mtime_ns = ns(attributes.ftLastWriteTime);
    st.atime_ns = ns(attributes.ftLastAccessTime);
    st.ctime_ns = ns(attributes.ftCreationTime);
    return ERROR_SUCCESS;
}

Address intResult(int value) {
    return static_cast<std::uint32_t>(value);
}

} // namespace

CoreBridge::CoreBridge(GuestMemory& memory, GuestImports& imports, std::filesystem::path scratch)
    : memory(memory), scratch(std::move(scratch)) {
    host_name = state.next;
    state.next += page;
    memory.map(host_name, sizeof(bridge_name), PF_R, std::as_bytes(std::span(bridge_name)));
    constexpr char off[] = "off";
    cpu_profile = state.next;
    state.next += page;
    memory.map(cpu_profile, sizeof(off), PF_R, std::as_bytes(std::span(off)));
    constexpr char guest_heap[] = "the translated guest heap";
    heap_kind = state.next;
    state.next += page;
    memory.map(heap_kind, sizeof(guest_heap), PF_R, std::as_bytes(std::span(guest_heap)));
    bindCrt(imports);
    bindHost(imports);
    bindFiles(imports);
    bindNetwork(imports);
}

void CoreBridge::CloseNativeFile::operator()(void* file) const {
    CloseHandle(file);
}

CoreBridge::ProcessState CoreBridge::forkState(const Address& parent_tp, Address& child_tp) const {
    ProcessState child = state;
    child.tls.clear();
    if (const auto caller = state.tls.find(&parent_tp); caller != state.tls.end())
        child.tls.emplace(&child_tp, caller->second);
    child_tp = parent_tp;
    return child;
}

void CoreBridge::swapProcessState(ProcessState& other) noexcept {
    std::swap(state, other);
}

void CoreBridge::setApk(std::filesystem::path path) {
    apk = std::move(path);
}

void CoreBridge::log(std::string_view message) const {
    std::printf("%.*s\n", static_cast<int>(message.size()), message.data());
    if (on_log) on_log(message);
}

bool CoreBridge::ready() const {
    return state.registered_trash && state.tested_execute && state.fault_handler;
}

std::string CoreBridge::readString(Address address, std::size_t limit) const {
    std::string result;
    constexpr std::size_t block_size = 256;
    while (result.size() < limit) {
        const auto bytes = memory.readablePrefix(address + result.size(), std::min(block_size, limit - result.size()));
        if (bytes.empty())
            throw std::runtime_error("guest string outside readable memory");
        const auto* text = reinterpret_cast<const char*>(bytes.data());
        const auto* end = static_cast<const char*>(std::memchr(text, 0, bytes.size()));
        result.append(text, end ? static_cast<std::size_t>(end - text) : bytes.size());
        if (end)
            return result;
    }
    throw std::runtime_error("unterminated guest string");
}

const std::byte* CoreBridge::readable(Address address, std::uint64_t size) const {
    const auto* view = memory.view(address, size);
    if (!view) {
        std::ostringstream message;
        message << "guest range is not readable: address=0x" << std::hex << address
                << " size=0x" << size << " readable prefix=0x" << memory.readablePrefix(address, size).size();
        throw std::runtime_error(message.str());
    }
    return view;
}

std::byte* CoreBridge::writable(Address address, std::uint64_t size) {
    auto* view = memory.writable(address, size);
    if (!view)
        throw std::runtime_error("guest range is not writable");
    return view;
}

Address CoreBridge::allocate(std::uint64_t size, bool pages, bool commit) {
    if (size > (pages ? page_range_limit : heap_block_limit))
        return 0;
    // The core's Windows mmap allocator assumes VirtualAlloc granularity
    // for each reservation. Commits and protection changes are still 4 KiB.
    const auto align = pages ? 65536ull : 16ull;
    const auto base = (state.next + align - 1) & ~(align - 1);
    const auto bytes = pages ? (std::max<std::uint64_t>(size, 1) + page - 1) & ~(page - 1)
                             : std::max<std::uint64_t>(size, 1);
    // Guest malloc blocks share ordinary RW pages. Keep allocator metadata
    // outside the guest and copy it with each virtual process snapshot.
    if (!pages && bytes <= 2 * page) {
        constexpr Address span = 65536;
        std::size_t slot = 16;
        while (slot < bytes) slot *= 2;
        auto& available = state.available[slot];
        if (available.empty()) {
            const Address start = (state.next + span - 1) & ~(span - 1);
            if (span > GuestMemory::max_mapped_bytes - memory.mappedBytes() ||
                start > guest_worker_stacks_start - span) return 0;
            memory.map(start, span, PF_R | PF_W);
            state.next = start + span;
            auto& slab = state.slabs[start];
            slab.slot = slot;
            for (Address off = 0; off < span; off += slot) slab.free.push_back(start + off);
            available.push_back(start);
        }
        const Address start = available.back();
        auto& slab = state.slabs.at(start);
        const Address ptr = slab.free.front();
        slab.free.pop_front();
        if (slab.free.empty()) available.pop_back();
        ++slab.live;
        std::memset(writable(ptr, slot), 0, slot);
        state.allocations.emplace(ptr, Allocation{bytes, false, start});
        return ptr;
    }
    if (((!pages || commit) && bytes > GuestMemory::max_mapped_bytes - memory.mappedBytes()) ||
        base >= guest_worker_stacks_start || bytes > guest_worker_stacks_start - base)
        return 0;
    if (pages) {
        if (!memory.reserve(base, bytes))
            return 0;
        if (commit && !memory.commit(base, bytes, PF_R | PF_W)) {
            memory.unmap(base, bytes);
            return 0;
        }
    } else {
        memory.map(base, bytes, PF_R | PF_W);
    }
    state.allocations.emplace(base, Allocation{bytes, pages});
    state.next = base + bytes;
    return base;
}

void CoreBridge::release(Address address, bool pages) {
    if (!address)
        return;
    auto entry = state.allocations.find(address);
    if (entry == state.allocations.end() || entry->second.pages != pages) {
        std::ostringstream message;
        message << (entry == state.allocations.end() ? "unknown allocation" : "wrong allocation kind")
                << " at 0x" << std::hex << address;
        throw std::runtime_error(message.str());
    }
    if (const auto start = entry->second.slab) {
        auto& slab = state.slabs.at(start);
        auto& available = state.available.at(slab.slot);
        if (slab.free.empty()) available.push_back(start);
        slab.free.push_back(address);
        // Return empty slabs when the translated process approaches its memory budget.
        if (!--slab.live && memory.mappedBytes() > GuestMemory::max_mapped_bytes * 3 / 4) {
            std::erase(available, start);
            state.slabs.erase(start);
            if (!memory.unmap(start, 65536)) throw std::runtime_error("invalid guest heap slab");
        }
    } else if (!memory.unmap(address, entry->second.size)) {
        std::ostringstream message;
        message << "cannot unmap allocation at 0x" << std::hex << address
                << " of size 0x" << entry->second.size;
        throw std::runtime_error(message.str());
    }
    state.allocations.erase(entry);
}

Address CoreBridge::realloc(Address address, std::uint64_t size) {
    if (!address)
        return allocate(size, false);
    if (!size) {
        release(address, false);
        return 0;
    }
    auto entry = state.allocations.find(address);
    if (entry == state.allocations.end() || entry->second.pages)
        throw std::runtime_error("invalid guest allocation");
    const auto copy = std::min(size, entry->second.size);
    const auto target = allocate(size, false);
    if (target) {
        std::memcpy(writable(target, copy), readable(address, copy), copy);
        release(address, false);
    }
    return target;
}

Address CoreBridge::copyControlText(const std::string& text) {
    if (text.size() >= allocation_limit)
        throw std::runtime_error("translated text input is too large");
    const auto address = allocate(text.size() + 1, false);
    if (!address)
        throw std::runtime_error("cannot allocate translated text input");
    std::memcpy(writable(address, text.size() + 1), text.c_str(), text.size() + 1);
    return address;
}

void CoreBridge::forgetThread(Address& pointer) {
    const auto thread = state.tls.find(&pointer);
    if (thread == state.tls.end())
        return;
    for (const auto& variable : thread->second.emulated) {
        const auto allocation = state.allocations.find(variable.second);
        if (allocation != state.allocations.end())
            release(allocation->first, allocation->second.pages);
    }
    release(thread->second.local_time, false);
    release(thread->second.errno_address, false);
    state.tls.erase(thread);
}

std::optional<std::pair<Address, Address>> CoreBridge::takeThreadCleanup(Address& pointer) {
    const auto thread = state.tls.find(&pointer);
    if (thread == state.tls.end())
        return std::nullopt;
    auto& slots = thread->second.slots;
    for (const auto& [key, callback] : state.tls_destructors) {
        if (const auto value = slots.find(key); value != slots.end() && value->second) {
            const auto argument = value->second;
            slots.erase(value);
            return std::pair{callback, argument};
        }
    }
    return std::nullopt;
}

Address CoreBridge::guestErrno() {
    auto& address = state.tls[active_tp].errno_address;
    if (!address)
        address = allocate(sizeof(std::int32_t), false);
    if (!address)
        throw std::runtime_error("cannot allocate guest errno");
    return address;
}

void CoreBridge::bindCrt(GuestImports& imports) {
    imports.bind("__errno", [this](const auto&) { return guestErrno(); });
    imports.bind("tolower", [](const auto& args) {
        const auto value = static_cast<std::int32_t>(args[0]);
        return static_cast<std::uint32_t>(value >= 'A' && value <= 'Z' ? value + ('a' - 'A') : value);
    });
    imports.bind("toupper", [](const auto& args) {
        const auto value = static_cast<std::int32_t>(args[0]);
        return static_cast<std::uint32_t>(value >= 'a' && value <= 'z' ? value - ('a' - 'A') : value);
    });
    using Class = std::ctype_base;
    const std::pair<const char*, Class::mask> character_classes[] = {
        {"isalnum", Class::alnum}, {"isalpha", Class::alpha}, {"isblank", Class::blank},
        {"iscntrl", Class::cntrl}, {"isdigit", Class::digit}, {"isgraph", Class::graph},
        {"islower", Class::lower}, {"isprint", Class::print}, {"ispunct", Class::punct},
        {"isspace", Class::space}, {"isupper", Class::upper}, {"isxdigit", Class::xdigit},
    };
    for (const auto& [name, mask] : character_classes) {
        imports.bind(name, [mask](const auto& args) {
            const auto value = static_cast<std::int32_t>(args[0]);
            return value >= 0 && value < 128 &&
                   std::use_facet<std::ctype<char>>(std::locale::classic()).is(mask, static_cast<char>(value));
        });
    }
    const auto bind_math = [&imports]<class T, class... Arg>(const char* name, T (*fn)(Arg...)) {
        using Bits = std::conditional_t<sizeof(T) == 4, std::uint32_t, std::uint64_t>;
        imports.bindRegisters(name, [fn](const auto&, const HostVectorArguments& fp) -> Address {
            return [&]<std::size_t... I>(std::index_sequence<I...>) -> Address {
                const T result = fn(std::bit_cast<T>(static_cast<Bits>(fp[I]))...);
                return std::bit_cast<Bits>(result);
            }(std::index_sequence_for<Arg...>{});
        }, true);
    };
#define MEGLER_MATH_UNARY(name) \
    bind_math(#name, static_cast<double (*)(double)>(std::name)); \
    bind_math(#name "f", static_cast<float (*)(float)>(std::name));
#define MEGLER_MATH_BINARY(name) \
    bind_math(#name, static_cast<double (*)(double, double)>(std::name)); \
    bind_math(#name "f", static_cast<float (*)(float, float)>(std::name));
#define MEGLER_MATH_TERNARY(name) \
    bind_math(#name, static_cast<double (*)(double, double, double)>(std::name)); \
    bind_math(#name "f", static_cast<float (*)(float, float, float)>(std::name));
#include "host/win32/mg_crt_math.inc"
#undef MEGLER_MATH_TERNARY
#undef MEGLER_MATH_BINARY
#undef MEGLER_MATH_UNARY
    imports.bindRegisters("mg_crt_format_double", [this](const auto& a, const auto& fp) {
        const auto spec = readString(a[2], 32);
        if (spec.size() < 2 || spec.front() != '%' ||
            std::string_view("aAeEfFgG").find(spec.back()) == std::string_view::npos)
            return intResult(-1);
        std::string_view fields(spec.data() + 1, spec.size() - 2);
        fields.remove_prefix(std::min(fields.size(), fields.find_first_not_of("-+ #0")));
        const auto parse_number = [&] {
            std::uint64_t value = 0;
            while (!fields.empty() && fields.front() >= '0' && fields.front() <= '9') {
                value = value * 10 + (fields.front() - '0');
                if (value > allocation_limit)
                    return false;
                fields.remove_prefix(1);
            }
            return true;
        };
        if (!parse_number())
            return intResult(-1);
        if (!fields.empty() && fields.front() == '.') {
            fields.remove_prefix(1);
            if (!parse_number())
                return intResult(-1);
        }
        if (!fields.empty() || a[1] > allocation_limit)
            return intResult(-1);
        auto* out = a[1] ? reinterpret_cast<char*>(writable(a[0], a[1])) : nullptr;
        return intResult(std::snprintf(out, a[1], spec.c_str(), std::bit_cast<double>(fp[0])));
    });
    imports.bind("getenv", [this](const auto& a) {
        // The probe does not expose the Windows process environment to Android.
        return readString(a[0]) == "MEGLER_CPU" ? cpu_profile : Address{0};
    });
    imports.bind("malloc", [this](const auto& a) { return allocate(a[0], false); });
    imports.bind("calloc", [this](const auto& a) {
        return a[0] && a[1] > heap_block_limit / a[0] ? 0 : allocate(a[0] * a[1], false);
    });
    imports.bind("realloc", [this](const auto& a) { return realloc(a[0], a[1]); });
    imports.bind("free", [this](const auto& a) {
        release(a[0], false);
        return 0;
    });
    imports.bind("memset", [this](const auto& a) {
        if (a[2])
            std::memset(writable(a[0], a[2]), static_cast<unsigned char>(a[1]), a[2]);
        return a[0];
    });
    const auto move = [this](const auto& a) {
        if (a[2])
            std::memmove(writable(a[0], a[2]), readable(a[1], a[2]), a[2]);
        return a[0];
    };
    imports.bind("memcpy", move);
    imports.bind("memmove", move);
    imports.bind("memcmp", [this](const auto& a) {
        return intResult(a[2] ? std::memcmp(readable(a[0], a[2]), readable(a[1], a[2]), a[2]) : 0);
    });
    imports.bind("memchr", [this](const auto& a) -> Address {
        if (!a[2])
            return 0;
        const auto value = static_cast<unsigned char>(a[1]);
        if (const auto* start = memory.view(a[0], a[2])) {
            const auto* found = static_cast<const std::byte*>(std::memchr(start, value, a[2]));
            return found ? a[0] + (found - start) : 0;
        }
        for (Address i = 0; i < a[2]; ++i) {
            const auto ch = memory.read<unsigned char>(a[0] + i);
            if (!ch)
                throw std::runtime_error("guest memchr reached unreadable memory");
            if (*ch == value)
                return a[0] + i;
        }
        return 0;
    });
    imports.bind("atoi", [this](const auto& a) { return intResult(std::atoi(readString(a[0]).c_str())); });
    // Android's long and long long are both 64-bit in this guest.
    const auto parse_integer = [this](const HostArguments& a, auto parse) -> Address {
        const auto input = readString(a[0]);
        char* end = nullptr;
        const int base = static_cast<std::int32_t>(a[2]);
        if (base != 0 && (base < 2 || base > 36)) {
            if (!memory.write<std::int32_t>(guestErrno(), EINVAL))
                throw std::runtime_error("invalid guest errno pointer");
            return Address{0};
        }
        errno = 0;
        const auto value = parse(input.c_str(), &end, base);
        const auto error = errno;
        if (a[1] && !memory.write(a[1], a[0] + static_cast<Address>(end - input.c_str())))
            throw std::runtime_error("invalid guest integer conversion end pointer");
        if (error && !memory.write<std::int32_t>(guestErrno(), error))
            throw std::runtime_error("invalid guest errno pointer");
        return static_cast<Address>(value);
    };
    for (const auto* name : {"strtol", "strtoll"})
        imports.bind(name, [parse_integer](const auto& a) { return parse_integer(a, std::strtoll); });
    for (const auto* name : {"strtoul", "strtoull"})
        imports.bind(name, [parse_integer](const auto& a) { return parse_integer(a, std::strtoull); });
    const auto bind_decimal = [this, &imports]<class T>(const char* name, T (*parse)(const char*, char**)) {
        imports.bindRegisters(name, [this, parse](const auto& a, const auto&) -> Address {
            using Bits = std::conditional_t<sizeof(T) == 4, std::uint32_t, std::uint64_t>;
            const auto input = readString(a[0]);
            char* end = nullptr;
            errno = 0;
            const T value = parse(input.c_str(), &end);
            const int error = errno;
            if (a[1] && !memory.write(a[1], a[0] + static_cast<Address>(end - input.c_str())))
                throw std::runtime_error("invalid guest decimal conversion end pointer");
            if (error && !memory.write<std::int32_t>(guestErrno(), error))
                throw std::runtime_error("invalid guest errno pointer");
            return std::bit_cast<Bits>(value);
        }, true);
    };
    imports.bindRegisters("atof", [this](const auto& a, const auto&) {
        return std::bit_cast<Address>(std::atof(readString(a[0]).c_str()));
    }, true);
    const auto extra_math = [this, &imports]<class T>(const char* nan_name, const char* rem_name, T (*make_nan)(const char*)) {
        using Bits = std::conditional_t<sizeof(T) == 4, std::uint32_t, std::uint64_t>;
        imports.bindRegisters(nan_name, [this, make_nan](const auto& a, const auto&) {
            return std::bit_cast<Bits>(make_nan(readString(a[0]).c_str()));
        }, true);
        imports.bindRegisters(rem_name, [this](const auto& a, const auto& fp) {
            int quotient = 0;
            const T result = std::remquo(std::bit_cast<T>(static_cast<Bits>(fp[0])),
                                         std::bit_cast<T>(static_cast<Bits>(fp[1])), &quotient);
            if (!memory.write(a[0], quotient))
                throw std::runtime_error("invalid remquo quotient");
            return std::bit_cast<Bits>(result);
        }, true);
    };
    extra_math("nan", "remquo", std::nan);
    extra_math("nanf", "remquof", std::nanf);
    imports.bind("wcslen", [this](const auto& a) -> Address {
        // Bionic wchar_t is 32 bits even on hosts using UTF-16.
        for (Address i = 0; i < allocation_limit / 4; ++i) {
            const auto ch = memory.read<std::uint32_t>(a[0] + 4 * i);
            if (!ch) break;
            if (!*ch) return i;
        }
        throw std::runtime_error("invalid wide string");
    });
    imports.bind("__assert2", [this](const auto& a) -> Address {
        throw std::runtime_error(readString(a[0]) + ":" + std::to_string(static_cast<int>(a[1])) +
                                 ": assertion failed: " + readString(a[3]));
    });
    imports.bind("time", [this](const auto& a) {
        const auto now = std::time(nullptr);
        if (a[0] && !memory.write(a[0], now)) throw std::runtime_error("invalid time output");
        return now;
    });
    imports.bind("localtime", [this](const auto& a) -> Address {
        const auto when = memory.read<std::time_t>(a[0]);
        std::tm tm{};
        if (!when || localtime_s(&tm, &*when)) return 0;
        struct AndroidTm {
            int sec, min, hour, day, month, year, weekday, yearday, dst, padding;
            std::int64_t offset;
            Address zone;
            char abbreviation[32];
        };
        auto& addr = state.tls[active_tp].local_time;
        if (!addr) addr = allocate(sizeof(AndroidTm), false);
        if (!addr) return 0;
        auto copy = tm;
        AndroidTm value{tm.tm_sec, tm.tm_min, tm.tm_hour, tm.tm_mday, tm.tm_mon, tm.tm_year,
                        tm.tm_wday, tm.tm_yday, tm.tm_isdst, 0, _mkgmtime64(&copy) - *when,
                        addr + offsetof(AndroidTm, abbreviation), {}};
        std::strftime(value.abbreviation, sizeof(value.abbreviation), "%Z", &tm);
        return memory.write(addr, value) ? addr : 0;
    });
    bind_decimal("strtod", std::strtod);
    bind_decimal("strtof", std::strtof);
    const auto bind_split = [this, &imports]<class T, class Output>(const char* name, T (*split)(T, Output*)) {
        imports.bindRegisters(name, [this, split](const auto& a, const auto& fp) -> Address {
            using Bits = std::conditional_t<sizeof(T) == 4, std::uint32_t, std::uint64_t>;
            const auto input = std::bit_cast<T>(static_cast<Bits>(fp[0]));
            Output other{};
            const T result = split(input, &other);
            if (!memory.write(a[0], other))
                throw std::runtime_error("invalid guest math output pointer");
            return std::bit_cast<Bits>(result);
        }, true);
    };
    bind_split("frexp", static_cast<double (*)(double, int*)>(std::frexp));
    bind_split("frexpf", static_cast<float (*)(float, int*)>(std::frexp));
    bind_split("modf", static_cast<double (*)(double, double*)>(std::modf));
    bind_split("modff", static_cast<float (*)(float, float*)>(std::modf));
    const auto bind_sincos = [this, &imports]<class T>(const char* name, T*) {
        imports.bindRegisters(name, [this](const auto& a, const auto& fp) -> Address {
            using Bits = std::conditional_t<sizeof(T) == 4, std::uint32_t, std::uint64_t>;
            const auto angle = std::bit_cast<T>(static_cast<Bits>(fp[0]));
            if (!memory.write(a[0], std::sin(angle)) || !memory.write(a[1], std::cos(angle)))
                throw std::runtime_error("invalid guest sine or cosine output pointer");
            return 0;
        });
    };
    bind_sincos("sincos", static_cast<double*>(nullptr));
    bind_sincos("sincosf", static_cast<float*>(nullptr));
    imports.bindRegisters("ilogb", [](const auto&, const auto& fp) {
        return intResult(std::ilogb(std::bit_cast<double>(fp[0])));
    });
    imports.bindRegisters("ilogbf", [](const auto&, const auto& fp) {
        return intResult(std::ilogb(std::bit_cast<float>(static_cast<std::uint32_t>(fp[0]))));
    });
    const auto bind_scale = [this, &imports]<class T>(const char* name, T (*scale)(T, int), bool wide_exponent = false) {
        imports.bindRegisters(name, [this, scale, wide_exponent](const auto& a, const auto& fp) -> Address {
            using Bits = std::conditional_t<sizeof(T) == 4, std::uint32_t, std::uint64_t>;
            // Android long is 64 bits. Larger exponents already exceed either floating-point range.
            const int exponent = wide_exponent
                ? static_cast<int>(std::clamp<std::int64_t>(std::bit_cast<std::int64_t>(a[0]), INT_MIN, INT_MAX))
                : static_cast<int>(a[0]);
            errno = 0;
            const T result = scale(std::bit_cast<T>(static_cast<Bits>(fp[0])), exponent);
            const int error = errno;
            if (error && !memory.write<std::int32_t>(guestErrno(), error))
                throw std::runtime_error("invalid guest scaling error pointer");
            return std::bit_cast<Bits>(result);
        }, true);
    };
    bind_scale("ldexp", static_cast<double (*)(double, int)>(std::ldexp));
    bind_scale("ldexpf", static_cast<float (*)(float, int)>(std::ldexp));
    bind_scale("scalbn", static_cast<double (*)(double, int)>(std::scalbn));
    bind_scale("scalbnf", static_cast<float (*)(float, int)>(std::scalbn));
    bind_scale("scalbln", static_cast<double (*)(double, int)>(std::scalbn), true);
    bind_scale("scalblnf", static_cast<float (*)(float, int)>(std::scalbn), true);
    const auto storeString = [this](Address destination, const std::string& source) {
        std::memcpy(writable(destination, source.size() + 1), source.c_str(), source.size() + 1);
    };
    imports.bind("strcpy", [this, storeString](const auto& a) {
        storeString(a[0], readString(a[1]));
        return a[0];
    });
    imports.bind("strncpy", [this](const auto& a) {
        if (!a[2])
            return a[0];
        auto* destination = reinterpret_cast<char*>(writable(a[0], a[2]));
        Address i = 0;
        for (; i < a[2]; ++i) {
            const auto ch = memory.read<char>(a[1] + i);
            if (!ch)
                throw std::runtime_error("guest strncpy reached unreadable memory");
            if (!*ch)
                break;
            destination[i] = *ch;
        }
        std::memset(destination + i, 0, a[2] - i);
        return a[0];
    });
    imports.bind("strcat", [this, storeString](const auto& a) {
        storeString(a[0] + readString(a[0]).size(), readString(a[1]));
        return a[0];
    });
    imports.bind("strncat", [this, storeString](const auto& a) {
        const auto destination = a[0] + readString(a[0]).size();
        std::string source;
        for (Address i = 0; i < a[2]; ++i) {
            const auto ch = memory.read<char>(a[1] + i);
            if (!ch)
                throw std::runtime_error("guest strncat reached unreadable memory");
            if (!*ch)
                break;
            source += *ch;
        }
        storeString(destination, source);
        return a[0];
    });
    imports.bind("strspn", [this](const auto& a) {
        const auto input = readString(a[0], allocation_limit);
        return std::strspn(input.c_str(), readString(a[1]).c_str());
    });
    imports.bind("strcspn", [this](const auto& a) {
        const auto input = readString(a[0], allocation_limit);
        return std::strcspn(input.c_str(), readString(a[1]).c_str());
    });
    imports.bind("strpbrk", [this](const auto& a) -> Address {
        const auto input = readString(a[0], allocation_limit);
        const auto offset = input.find_first_of(readString(a[1]));
        return offset == std::string::npos ? 0 : a[0] + offset;
    });
    imports.bind("strlen", [this](const auto& a) { return readString(a[0], allocation_limit).size(); });
    imports.bind("strcmp", [this](const auto& a) {
        return intResult(readString(a[0]).compare(readString(a[1])));
    });
    imports.bind("strncmp", [this](const auto& a) {
        for (std::uint64_t i = 0; i < a[2]; ++i) {
            const auto left = memory.read<unsigned char>(a[0] + i);
            const auto right = memory.read<unsigned char>(a[1] + i);
            if (!left || !right)
                throw std::runtime_error("guest string outside readable memory");
            if (*left != *right || !*left)
                return intResult(*left - *right);
        }
        return Address{0};
    });
    imports.bind("strrchr", [this](const auto& a) -> Address {
        const auto text = readString(a[0]);
        const char ch = static_cast<char>(a[1]);
        const auto found = ch ? text.rfind(ch) : text.size();
        return found == std::string::npos ? 0 : a[0] + found;
    });
    imports.bind("strstr", [this](const auto& a) -> Address {
        const auto found = readString(a[0]).find(readString(a[1]));
        return found == std::string::npos ? 0 : a[0] + found;
    });
    imports.bind("strchr", [this](const auto& a) -> Address {
        const auto text = readString(a[0]);
        const char ch = static_cast<char>(a[1]);
        const auto found = ch ? text.find(ch) : text.size();
        return found == std::string::npos ? 0 : a[0] + found;
    });
}

std::filesystem::path CoreBridge::hostPath(Address guest_path, bool read_only) const {
    const auto text = readString(guest_path);
    if (!(text == data_dir || (text.starts_with(data_dir) && text[data_dir.size()] == '/')))
        throw std::runtime_error("path is outside the probe's guest directory: " + text);

    if (text == apk_path && !apk.empty()) {
        if (!read_only)
            throw std::runtime_error("guest APK is read-only");
        return win32Path(apk);
    }

    auto path = scratch;
    const auto check_reparse = [](const std::filesystem::path& candidate) {
        const DWORD attrs = GetFileAttributesW(win32Path(candidate).c_str());
        if (attrs != INVALID_FILE_ATTRIBUTES && (attrs & FILE_ATTRIBUTE_REPARSE_POINT))
            throw std::runtime_error("probe path resolves through a reparse point");
    };
    check_reparse(path);

    std::string_view rest(text);
    const auto below = [&](std::string_view mount) {
        return text == mount || (text.starts_with(mount) && text[mount.size()] == '/');
    };
    if ((!split_directory.empty() && below(splits_path)) || (!android_root.empty() && below(android_path))) {
        if (!read_only)
            throw std::runtime_error("guest package files are read-only");
        const bool splits = below(splits_path);
        path = splits ? split_directory : android_root;
        check_reparse(path);
        rest.remove_prefix(splits ? splits_path.size() : android_path.size());
    } else {
        rest.remove_prefix(data_dir.size());
    }
    while (!rest.empty()) {
        rest.remove_prefix(1);
        const auto slash = rest.find('/');
        const auto part = rest.substr(0, slash);
        if (part.empty() || part == "." || part == "..")
            throw std::runtime_error("invalid path component in probe directory: " + text);

        // Paths passed to host imports are already encoded by Android's mount mapping. Reject
        // raw Windows specials here so a component cannot change where the host looks for it.
        const std::string name(part);
        std::string canonical(name.size() * 3 + 1, '\0');
        mg_encode_host_name(canonical.data(), name.c_str(), false);
        if (std::string_view(canonical.c_str()) != part)
            throw std::runtime_error("invalid Windows path component in probe directory: " + text);
        path /= std::u8string(part.begin(), part.end());
        check_reparse(path);
        if (slash == std::string_view::npos)
            break;
        rest.remove_prefix(slash);
    }
    return win32Path(path);
}

std::pair<Address, Address> CoreBridge::workerTimes() {
    FILETIME created{}, ended{}, kernel{}, user{};
    if (!GetThreadTimes(GetCurrentThread(), &created, &ended, &kernel, &user)) return {};
    const auto ns = [](FILETIME t) { return ((Address(t.dwHighDateTime) << 32) | t.dwLowDateTime) * 100; };
    return {ns(user), ns(kernel)};
}

void CoreBridge::bindHost(GuestImports& imports) {
    const auto outString = [this](Address at, Address size) {
        return at && size ? reinterpret_cast<char*>(writable(at, size)) : nullptr;
    };
    imports.bind("mg_appx_app_identity", [this, outString](const auto& a) {
        return a[1] && a[2] && mg_appx_app_identity(readString(a[0]).c_str(), outString(a[1], a[2]), a[2]);
    });
    imports.bind("mg_appx_capabilities", [this](const auto& a) -> Address {
        const int count = static_cast<int>(a[1]);
        if (count < 0 || count > 65536) return 0;
        std::vector<std::string> names;
        std::vector<const char*> pointers;
        names.reserve(count);
        for (int i = 0; i < count; ++i) {
            const auto ptr = memory.read<Address>(a[0] + sizeof(Address) * i);
            if (!ptr || !*ptr) return 0;
            names.push_back(readString(*ptr));
            pointers.push_back(names.back().c_str());
        }
        return mg_appx_capabilities(pointers.data(), count, a[2] != 0);
    });
    imports.bind("mg_appx_app_manifest", [this, outString](const auto& a) -> Address {
        const auto optional = [this](Address at) { return at ? readString(at) : std::string{}; };
        std::unique_ptr<char, decltype(&std::free)> xml(mg_appx_app_manifest(
            readString(a[0], allocation_limit).c_str(), readString(a[1]).c_str(), optional(a[2]).c_str(),
            optional(a[3]).c_str(), optional(a[4]).c_str(), static_cast<int>(a[5]), outString(a[6], a[7]), a[7]), &std::free);
        return xml ? copyControlText(xml.get()) : 0;
    });
    imports.bindStack("mg_appx_pri_rename", [this, outString](const auto& a, Address sp) {
        const auto len = memory.read<Address>(sp);
        if (!len || !a[1] || a[1] > allocation_limit) return false;
        return mg_appx_pri_rename(reinterpret_cast<const u8*>(readable(a[0], a[1])), a[1], readString(a[2]).c_str(),
                                  static_cast<u32>(a[3]), static_cast<u32>(a[4]), readString(a[5]).c_str(),
                                  reinterpret_cast<u8*>(writable(a[6], a[1])), outString(a[7], *len), *len);
    });
    imports.bind("mg_fault_resume_at", [this](const auto& a) {
        // ARM64 mg_fault.regs is at byte 24. The x64 host's PC index differs.
        const auto regs = memory.read<Address>(a[0] + 24);
        if (!regs || !*regs || !memory.write(*regs + 32 * sizeof(Address), a[1]))
            throw std::runtime_error("invalid ARM64 fault context");
        return 0;
    });
    imports.bind("mg_host_frame_bgra", [this](const auto& a) {
        const auto width = static_cast<std::int32_t>(a[2]);
        const auto height = static_cast<std::int32_t>(a[3]);
        if (width <= 0 || width > 8192 || height <= 0 || height > 8192)
            throw std::runtime_error("invalid ARM64 frame conversion dimensions");
        const Address bytes = static_cast<Address>(width) * height * 4;
        if (std::max(a[0], a[1]) - std::min(a[0], a[1]) < bytes)
            throw std::runtime_error("ARM64 frame conversion buffers overlap");
        auto* out = reinterpret_cast<u8*>(writable(a[0], bytes));
        const auto* source = reinterpret_cast<const u8*>(readable(a[1], bytes));
        mg_host_frame_bgra(out, source, width, height, (a[4] & 0xff) != 0);
        return 0;
    });
    imports.bind("mg_mem_limit", [](const auto&) { return GuestMemory::max_mapped_bytes; });
    imports.bind("mg_mem_usage", [this](const auto&) { return memory.mappedBytes(); });
    imports.bind("mg_mem_available", [this](const auto&) { return GuestMemory::max_mapped_bytes - memory.mappedBytes(); });
    imports.bind("mg_mem_physical", [](const auto&) {
        MEMORYSTATUSEX status{};
        status.dwLength = sizeof(status);
        return GlobalMemoryStatusEx(&status) ? status.ullTotalPhys : 0;
    });
    // No room of the machine's own that Windows ends an app by is known.
    imports.bind("mg_mem_room", [](const auto&) -> Address { return ~Address{0}; });
    imports.bind("mg_mem_set_probe", [](const auto& a) {
        if (a[0] || a[1])
            throw std::runtime_error("guest memory probe callbacks are unavailable");
        return 0;
    });
    imports.bind("mg_foreign_set", [](const auto& a) {
        if (a[0])
            throw std::runtime_error("guest storage links are unavailable in the probe");
        return 0;
    });
    imports.bind("mg_path_mkdir", [this](const auto& a) {
        const auto path = hostPath(a[0]);
        if (CreateDirectoryW(path.c_str(), nullptr))
            return true;

        const DWORD error = GetLastError();
        const auto code = error == ERROR_ALREADY_EXISTS ? MG_E_EXIST :
                          error == ERROR_PATH_NOT_FOUND ? MG_E_NOENT :
                          error == ERROR_ACCESS_DENIED ? MG_E_ACCESS : MG_E_IO;
        if (a[1] && !memory.write<std::int32_t>(a[1], code))
            throw std::runtime_error("invalid mkdir error pointer");
        return false;
    });
    imports.bind("mg_name_to_host", [this](const auto& a) {
        const auto name = readString(a[0]);
        std::string mapped(name.size() * 3 + 1, '\0');
        mg_encode_host_name(mapped.data(), name.c_str(), a[1] == MG_NAME_HOST);
        const auto size = std::strlen(mapped.c_str()) + 1;
        const auto target = allocate(size, false);
        if (!target) throw std::runtime_error("guest path mapping allocation failed");
        std::memcpy(writable(target, size), mapped.c_str(), size);
        return target;
    });
    imports.bind("mg_path_is_foreign", [this](const auto& a) {
        return readString(a[0]).starts_with(MG_FOREIGN_PREFIX);
    });
    imports.bind("mg_path_set_writable", [this](const auto& a) {
        const auto path = hostPath(a[0]);
        const auto attributes = GetFileAttributesW(path.c_str());
        const auto error = attributes == INVALID_FILE_ATTRIBUTES ? GetLastError() :
                           attributes & FILE_ATTRIBUTE_DIRECTORY ? ERROR_SUCCESS :
                           setFileWritable(path, attributes, a[1] != 0);
        if (error != ERROR_SUCCESS && a[2] && !memory.write(a[2], ioError(error)))
            throw std::runtime_error("invalid guest chmod error pointer");
        return error == ERROR_SUCCESS;
    });
    imports.bind("mg_path_remove", [this](const auto& a) {
        const auto path = hostPath(a[0]);
        if (DeleteFileW(path.c_str()))
            return true;
        auto error = GetLastError();
        if (error == ERROR_ACCESS_DENIED) {
            const auto attributes = GetFileAttributesW(path.c_str());
            if (attributes != INVALID_FILE_ATTRIBUTES && !(attributes & FILE_ATTRIBUTE_DIRECTORY) &&
                (attributes & FILE_ATTRIBUTE_READONLY) && setFileWritable(path, attributes, true) == ERROR_SUCCESS) {
                if (DeleteFileW(path.c_str()))
                    return true;
                error = GetLastError();
                SetFileAttributesW(path.c_str(), attributes);
            }
        }
        if (a[1] && !memory.write(a[1], ioError(error)))
            throw std::runtime_error("invalid guest remove error pointer");
        return false;
    });
    imports.bind("mg_path_rmdir", [this](const auto& a) {
        const auto path = hostPath(a[0]);
        if (RemoveDirectoryW(path.c_str()))
            return true;
        if (a[1] && !memory.write(a[1], ioError(GetLastError())))
            throw std::runtime_error("invalid guest rmdir error pointer");
        return false;
    });
    imports.bind("mg_path_rename", [this](const auto& a) {
        const auto from = hostPath(a[0]);
        const auto to = hostPath(a[1]);
        if (MoveFileExW(from.c_str(), to.c_str(), MOVEFILE_REPLACE_EXISTING))
            return true;
        auto error = GetLastError();
        if (error == ERROR_ACCESS_DENIED) {
            const auto attributes = GetFileAttributesW(to.c_str());
            if (attributes != INVALID_FILE_ATTRIBUTES && !(attributes & FILE_ATTRIBUTE_DIRECTORY) &&
                (attributes & FILE_ATTRIBUTE_READONLY) && setFileWritable(to, attributes, true) == ERROR_SUCCESS) {
                if (MoveFileExW(from.c_str(), to.c_str(), MOVEFILE_REPLACE_EXISTING))
                    return true;
                error = GetLastError();
                SetFileAttributesW(to.c_str(), attributes);
            }
        }
        if (a[2] && !memory.write(a[2], ioError(error)))
            throw std::runtime_error("invalid guest rename error pointer");
        return false;
    });
    imports.bind("mg_path_mkdirs", [this](const auto& a) {
        const auto path = hostPath(a[0]);
        std::error_code error;
        std::filesystem::create_directories(path, error);
        return !error && std::filesystem::is_directory(path, error);
    });
    imports.bind("mg_path_add_trash", [this](const auto& a) {
        const auto path = hostPath(a[0]);
        if (path != win32Path(scratch) || !std::filesystem::is_directory(path))
            throw std::runtime_error("trash must belong to the probe's data directory");
        state.registered_trash = true;
        return 0;
    });
    const auto list = [this](const auto& a, bool with_stat) {
        if (!make_guest_callback)
            throw std::runtime_error("guest directory callback is unavailable");

        const auto path = hostPath(a[0], true);
        const auto writeError = [&](int code) {
            if (a[3] && !memory.write(a[3], code))
                throw std::runtime_error("invalid directory listing error pointer");
        };
        GuestCallback callback;
        const DirectoryEntry deliver = [&](const char* name, bool directory, const void* metadata) {
            const auto size = std::strlen(name) + 1;
            const auto metadata_size = with_stat ? sizeof(mg_stat) : 0;
            const auto buffer = allocate(metadata_size + size, false);
            if (!buffer) throw std::runtime_error("guest directory item allocation failed");
            try {
                const auto name_ptr = buffer + metadata_size;
                std::memcpy(writable(name_ptr, size), name, size);
                if (with_stat) std::memcpy(writable(buffer, metadata_size), metadata, metadata_size);
                if (!callback) callback = make_guest_callback(a[1]);
                callback({name_ptr, with_stat ? buffer : Address{directory}, a[2]});
            } catch (...) {
                release(buffer, false);
                throw;
            }
            release(buffer, false);
        };
        const auto& native = with_stat ? list_stat_native : list_native;
        if (native) {
            const auto guest = readString(a[0]);
            if (!guest.starts_with(android_path) && !guest.starts_with(splits_path) && guest != apk_path) {
                const auto text = hostPath(a[0]).u8string();
                int code = 0;
                const bool ok = native(reinterpret_cast<const char*>(text.c_str()), deliver, &code);
                if (!ok) writeError(code);
                return ok;
            }
        }
        std::error_code error;
        auto it = std::filesystem::directory_iterator(path, error);
        if (error) {
            writeError(error == std::errc::no_such_file_or_directory ? MG_E_NOENT : MG_E_IO);
            return false;
        }
        const auto report = [&](const std::filesystem::path& entry, const std::u8string& name) {
            mg_stat st{};
            if (const auto status = statPath(entry, st); status != ERROR_SUCCESS) {
                writeError(ioError(status));
                return false;
            }
            std::string decoded(name.begin(), name.end());
            mg_decode_host_name(decoded.data());
            deliver(decoded.c_str(), st.is_dir, &st);
            return true;
        };
        if (with_stat && !report(path, u8"."))
            return false;
        for (; !error && it != std::filesystem::directory_iterator{}; it.increment(error))
            if (!report(it->path(), it->path().filename().u8string()))
                return false;
        if (error) {
            writeError(MG_E_IO);
            return false;
        }
        return true;
    };
    imports.bind("mg_path_list", [list](const auto& a) { return list(a, false); });
    imports.bind("mg_path_list_stat", [list](const auto& a) { return list(a, true); });
    imports.bind("mg_path_stat", [this](const auto& a) {
        const auto path = hostPath(a[0], true);
        mg_stat st{};
        if (const auto status = statPath(path, st); status != ERROR_SUCCESS) {
            if (a[2] && !memory.write<std::int32_t>(a[2], ioError(status)))
                throw std::runtime_error("invalid stat error pointer");
            return false;
        }
        if (!memory.write(a[1], st))
            throw std::runtime_error("invalid stat result pointer");
        return true;
    });
    imports.bind("mg_path_set_times", [this](const auto& a) {
        const auto error = setPathTimes(hostPath(a[0]), static_cast<std::int64_t>(a[1]), static_cast<std::int64_t>(a[2]));
        if (error != ERROR_SUCCESS && a[3] && !memory.write(a[3], ioError(error)))
            throw std::runtime_error("invalid guest file time error pointer");
        return error == ERROR_SUCCESS;
    });
    imports.bind("mg_path_volume", [this](const auto& a) -> Address {
        const auto path = hostPath(a[0], true);
        CREATEFILE2_EXTENDED_PARAMETERS params{};
        params.dwSize = sizeof(params);
        params.dwFileFlags = FILE_FLAG_BACKUP_SEMANTICS;
        const auto file = CreateFile2(path.c_str(), FILE_READ_ATTRIBUTES,
            FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE, OPEN_EXISTING, &params);
        if (file == INVALID_HANDLE_VALUE) return 0;
        BY_HANDLE_FILE_INFORMATION info{};
        const auto ok = GetFileInformationByHandle(file, &info);
        CloseHandle(file);
        return ok ? info.dwVolumeSerialNumber : 0;
    });
    imports.bind("mg_path_space", [this](const auto& a) {
        const auto path = hostPath(a[0], true);
        ULARGE_INTEGER available{}, total{};
        if (!GetDiskFreeSpaceExW(path.c_str(), &available, &total, nullptr))
            return false;
        if (!memory.write(a[1], total.QuadPart) || !memory.write(a[2], available.QuadPart))
            throw std::runtime_error("invalid guest volume space output");
        return true;
    });
    const auto monotonic = [](const auto&) { return nanosecondsNow<std::chrono::steady_clock>(); };
    imports.bind("mg_time_monotonic_ns", monotonic);
    imports.bind("mg_time_ticks", monotonic);
    imports.bind("mg_ticks_ns", [](const auto& a) { return a[0]; });
    imports.bind("mg_time_realtime_ns", [](const auto&) { return nanosecondsNow<std::chrono::system_clock>(); });
    imports.bind("mg_time_utc_offset", [this](const auto& a) {
        const __time64_t seconds = static_cast<__time64_t>(a[0]);
        std::tm local{};
        if (_localtime64_s(&local, &seconds))
            throw std::runtime_error("invalid local time");
        if (a[1] && !memory.write<std::uint8_t>(a[1], local.tm_isdst > 0))
            throw std::runtime_error("invalid daylight-saving flag pointer");
        return intResult(static_cast<int>(_mkgmtime64(&local) - seconds));
    });
    imports.bind("mg_random", [this](const auto& a) {
        if (a[1] && BCryptGenRandom(nullptr, reinterpret_cast<PUCHAR>(writable(a[0], a[1])),
                                   static_cast<ULONG>(a[1]), BCRYPT_USE_SYSTEM_PREFERRED_RNG) < 0)
            throw std::runtime_error("Windows entropy source failed");
        return 0;
    });
    // The native Windows address-space reporter does not describe guest allocations.
    imports.bind("mg_test_heap_whole", [](const auto&) { return mg_test_heap_whole(); });
    imports.bind("mg_test_plain_refusal", [](const auto&) { return mg_test_plain_refusal(); });
    imports.bind("mg_host_set_address_whose", [](const auto&) { return 0; });
    imports.bind("mg_host_address_map", [](const auto&) { return 0; });
    imports.bind("mg_host_free_stretches", [](const auto&) { return false; });
    // The translator has no separate emergency address reservation to release.
    imports.bind("mg_host_reserve_free_for", [](const auto&) { return false; });
    imports.bind("mg_host_reserve_held", [this](const auto& a) {
        if (a[0] && !memory.write(a[0], std::uint32_t{0}))
            throw std::runtime_error("invalid guest reserve count output");
        return 0;
    });
    // (Host calls the core came to make after PR #124's base, on every EGL display and window swap: mg_egl.c's line of
    // the driver's write-combined memory, and ANGLE's uniforms way read from the environment. Nothing to say here.)
    imports.bind("mg_host_combined_bytes", [this](const auto& a) {
        if (a[0] && !memory.write(a[0], std::uint32_t{0}))
            throw std::runtime_error("invalid guest write-combined count output");
        return 0;
    });
    imports.bind("mg_host_setenv", [this](const auto& a) {
        const auto key = readString(a[0]);
        if (key.empty() || key.find('=') != std::string::npos) return false;
        state.environment[key] = readString(a[1]);
        return true;
    });
    imports.bind("mg_host_getenv", [this](const auto& a) {
        const auto it = state.environment.find(readString(a[0]));
        if (it == state.environment.end() || !a[2]) return false;
        const auto n = std::min<std::size_t>(it->second.size(), a[2] - 1);
        auto* dst = writable(a[1], n + 1);
        std::memcpy(dst, it->second.data(), n);
        dst[n] = std::byte{};
        return true;
    });
    imports.bind("mg_host_address_space", [](const auto&) { return false; });
    imports.bind("mg_host_address_census", [](const auto&) { return false; });
    imports.bind("mg_mem_page_faults", [](const auto&) { return 0; });
    imports.bind("mg_mem_paged_stats", [this](const auto& a) {
        if (!memory.write<std::uint64_t>(a[0], 0) || !memory.write<std::uint64_t>(a[1], 0))
            throw std::runtime_error("invalid guest address for the paged memory's numbers");
        return 0;
    });
    imports.bind("mg_mem_commit_charge", [](const auto&) { return false; });
    imports.bind("mg_views_set_high", [](const auto& a) {
        if (static_cast<std::int32_t>(a[0]) > 0)
            throw std::runtime_error("high-address file views are unavailable in the probe");
        return 0;
    });
    imports.bind("mg_mem_set_before_system_read", [this](const auto& a) { state.before_read = a[0]; return 0; });
    imports.bind("mg_mem_set_before_system_write", [this](const auto& a) { state.before_write = a[0]; return 0; });
    // Event counters are inherited by virtual children. All turns are serialized.
    imports.bind("mg_proc_events_make", [this](const auto& a) {
        const int count = static_cast<int>(a[0]);
        if (count <= 0 || count > 65536) return false;
        state.events = std::make_shared<std::vector<std::uint32_t>>(count);
        return true;
    });
    imports.bind("mg_proc_event_seq", [this](const auto& a) {
        return state.events && a[0] < state.events->size() ? state.events->at(a[0]) : 0u;
    });
    imports.bind("mg_proc_event_set", [this](const auto& a) {
        if (state.events && a[0] < state.events->size()) ++state.events->at(a[0]);
        return 0;
    });
    imports.bind("mg_proc_event_wait", [this](const auto& a) -> Address {
        const auto events = state.events;
        if (!events || a[0] >= events->size()) return 0;
        const auto changed = [events, i = a[0], seq = static_cast<std::uint32_t>(a[1])] {
            return events->at(i) != seq;
        };
        if (changed()) return 1;
        if (!a[2] || !await_host) return 0;
        using Clock = std::chrono::steady_clock;
        const auto start = Clock::now();
        await_host([start, changed, timeout = a[2]]() -> std::optional<Address> {
            if (changed()) return 1;
            if (static_cast<Address>(std::chrono::duration_cast<std::chrono::nanoseconds>(Clock::now() - start).count()) >= timeout)
                return 0;
            return std::nullopt;
        });
        return 0;
    });
    // Native process cloning is distinct from MEGLER_PROCESS_FORK. Never return a child
    // result (zero) here or hand a guest an OS process handle.
    const auto explain = [this](Address dst, Address len) {
        constexpr std::string_view reason = "Unavailable on the cooperative ARM64 translator";
        if (!dst || !len) return;
        const auto n = std::min<std::size_t>(len - 1, reason.size());
        auto* out = writable(dst, n + 1);
        std::memcpy(out, reason.data(), n);
        out[n] = std::byte{};
    };
    imports.bind("mg_host_fork", [explain](const auto& a) { explain(a[2], a[3]); return -1; });
    imports.bind("mg_host_probe_fork", [explain](const auto& a) { explain(a[2], a[3]); return false; });
    imports.bind("mg_host_kmt_trace_start", [explain](const auto& a) { explain(a[1], a[2]); return 0; });
    for (auto name : {"mg_thread_interrupt_report", "mg_thread_suspend_report", "mg_host_probe_breakpoints",
                      "mg_host_core_busy", "mg_host_power_state", "mg_host_fast_cores_now"})
        imports.bind(name, [explain](const auto& a) { explain(a[0], a[1]); return false; });
    imports.bind("mg_host_gpu_adapter", [this](const auto& a) {
        if (a[0] && a[1]) memory.write(a[0], char{});
        if (a[2]) memory.write(a[2], std::uint32_t{});
        return false;
    });
    // No native child process, debugger context, OS module loader or hardware affinity.
    // These optional queries return false, zero frames or a null handle.
    for (auto name : {"mg_host_parent", "mg_hproc_open", "mg_hproc_read", "mg_hproc_write", "mg_hproc_kill",
                      "mg_hproc_ended", "mg_breakpoints_arm", "mg_thread_interrupted_regs", "mg_host_repair_known_fault",
                      "mg_host_unwind", "mg_dl_open_file", "mg_host_module_dump", "mg_host_kmt_probe",
                      "mg_host_fast_cores_hard", "mg_thread_prefer_fast_cores", "mg_host_stderr_to_log_begin",
                      "mg_mem_commit_peak", "mg_host_reserve_refill", "mg_host_reserve_take"})
        imports.bind(name, [](const auto&) { return 0; });
    // No corresponding native lifecycle. File and section handles already follow ProcessState.
    for (auto name : {"mg_host_fork_started", "mg_hproc_close", "mg_host_reserve_want", "mg_host_tpm_probe",
                      "mg_host_stderr_to_log_end", "mg_host_stderr_watch", "mg_thread_priorities_off",
                      "mg_mem_set_available_probe", "mg_file_set_inherit", "mg_section_set_inherit", "mg_sock_set_notify_one"})
        imports.bind(name, [](const auto&) { return 0; });
    // The guest has one cooperative CPU and private copies of file mappings.
    // No host address-space best-fit allocator, per-core clocks or Windows exception stream.
    for (auto name : {"mg_mem_alloc_fit", "mg_mem_fit_window", "mg_host_reserve_carve",
                      "mg_view_holds_file", "mg_host_export_near", "mg_host_core_clocks",
                      "mg_machine_cpu_ns", "mg_thread_ran_by_priority", "mg_thread_lock_lifts",
                      "mg_thread_watch_starved", "mg_host_timer_fine", "mg_thread_wait_say",
                      "mg_thread_wait_of", "mg_thread_wakes",
                      "mg_cpu_current", "mg_thread_set_app",
                      // What QNX's strict priorities need: each app thread's level, name and time. And no file is mapped over the caller's own pages.
                      "mg_thread_set_priority_of_app", "mg_thread_told", "mg_thread_budgets",
                      "mg_thread_base_here", "mg_thread_base_behind", "mg_file_map_own",
                      // Memory given back is closed until it is touched, as on Windows.
                      "mg_mem_touch_fills",
                      // Memory behind a file is for a system without swap (iOS).
                      "mg_mem_alloc_paged",
                      // No separate host reservation or file-view counters for guest mappings.
                      "mg_host_reserved_in", "mg_views_kb", "mg_views_high_made"})
        imports.bind(name, [](const auto&) -> Address { return 0; });
    // Guest threads share a cooperative CPU. Never install a guest callback
    // on the Windows worker. Report no asynchronous delivery so sig_kick
    // leaves the signal pending for a guest signal check or a wait wakeup.
    imports.bind("mg_thread_set_interrupt", [](const auto&) -> Address { return 0; });
    imports.bind("mg_thread_interrupt_live", [](const auto&) { return false; });
    imports.bind("mg_thread_interrupt_on", [](const auto&) { return false; });
    // Guest threads are scheduled cooperatively. No Windows priority was changed.
    imports.bind("mg_thread_lift_begin", [](const auto&) { return intResult(-1); });
    imports.bind("mg_thread_lift_end", [](const auto&) -> Address { return 0; });
    imports.bind("mg_mem_touched_from", [](const auto&) -> Address { return ~Address{0}; });
    imports.bind("mg_mem_flush_writes", [](const auto&) {
        std::atomic_thread_fence(std::memory_order_seq_cst);
        return true;
    });
    // Guest threads are scheduled cooperatively: nobody takes an address between its release and the next call.
    imports.bind("mg_mem_hold_places", [](const auto&) -> Address { return 0; });
    imports.bind("mg_mem_places_waited", [](const auto&) -> Address { return 0; });
    imports.bind("mg_host_page_costs", [](const auto&) -> Address { return 0; });
    imports.bind("mg_host_pages_said", [](const auto&) -> Address { return 0; });
    // A guest thread's stack is the probe's own memory, all of it there: none is given back over a long wait.
    // And none grows by a guard page of Windows' own; the outputs of the count are zeroed by who asks. An interruption's registers are nobody's: none is made.
    for (const auto name : {"mg_thread_stack_rest", "mg_thread_stack_back", "mg_thread_stacks_rest_set", "mg_thread_stacks_rest_on", "mg_thread_stack_lazy", "mg_thread_stacks_lazy",
                            "mg_thread_interrupted_regs", "mg_thread_interrupted_set"})
        imports.bind(name, [](const auto&) -> Address { return 0; });
    imports.bind("mg_thread_stacks_resting", [this](const auto& a) {
        for (int i = 0; i < 4; ++i)
            if (!memory.write(a[i], std::uint32_t{}))
                throw std::runtime_error("invalid resting stacks output");
        return 0;
    });
    // The probe asks about its files by whole paths and times none of them; what it changed is always more than before.
    imports.bind("mg_path_add_root", [](const auto&) -> Address { return 0; });
    imports.bind("mg_path_from_roots", [](const auto&) -> Address { return 0; });
    imports.bind("mg_path_changes", [this](const auto&) -> Address { return ++state.path_changes; });
    imports.bind("mg_host_call_costs", [this](const auto& a) {
        if (!memory.write(a[0], std::array<mg_call_cost, MG_CALLS>{}))
            throw std::runtime_error("invalid file call costs output");
        return 0;
    });
    imports.bind("mg_host_opened_most", [this](const auto& a) {
        if (a[1] && !memory.write(a[0], std::uint8_t{}))
            throw std::runtime_error("invalid opened files output");
        return 0;
    });
    imports.bind("mg_host_memory_costs", [this](const auto& a) {
        if (!memory.write(a[0], std::array<mg_call_cost, MG_MEMORY_CALLS>{}))
            throw std::runtime_error("invalid memory call costs output");
        return 0;
    });
    imports.bind("mg_host_exception_counts", [this](const auto& a) {
        if (!memory.write(a[0], std::array<std::uint32_t, MG_EXC_KINDS>{}))
            throw std::runtime_error("invalid exception counts output");
        return 0;
    });
    imports.bind("mg_thread_held_up", [this](const auto& a) {
        // The cooperative scheduler has no OS suspension or kernel wait statistics.
        if ((a[1] && !memory.write(a[1], std::uint64_t{})) ||
            (a[2] && !memory.write(a[2], std::uint32_t{})) ||
            (a[3] && !memory.write(a[3], std::uint64_t{})))
            throw std::runtime_error("invalid thread statistics output");
        return 0;
    });
    imports.bind("mg_mem_alloc", [this](const auto& a) { return allocate(a[0], true); });
    // Use the core's write-then-execute path for translated Dalvik JIT pages.
    imports.bind("mg_mem_rwx", [](const auto&) { return false; });
    imports.bind("mg_mem_watch_open", [this](const auto& a) {
        memory.openWriteWatch(a[0], a[1]);
        return 0;
    });
    imports.bind("mg_mem_alloc_watched", [this](const auto& a) -> Address {
        const auto address = allocate(a[0], true);
        const auto size = (std::max<Address>(a[0], 1) + page - 1) & ~(page - 1);
        if (address && memory.watchWrites(address, size))
            return address;
        if (address)
            release(address, true);
        SetLastError(ERROR_NOT_ENOUGH_MEMORY);
        return 0;
    });
    imports.bind("mg_host_last_error", [](const auto&) { return GetLastError(); });
    imports.bind("mg_mem_written_pages", [this](const auto& a) -> Address {
        const auto max = static_cast<std::int32_t>(a[3]);
        if (max < 0)
            return intResult(-1);
        const auto pages = memory.writtenPages(a[0], a[1], static_cast<std::size_t>(max), (a[4] & 0xff) != 0);
        if (!pages)
            return intResult(-1);
        if (!pages->empty()) {
            const auto size = pages->size() * sizeof(pages->front());
            std::memcpy(writable(a[2], size), pages->data(), size);
        }
        return pages->size();
    });
    imports.bind("mg_mem_protect_copies", [this](const auto& a) {
        return a[1] && a[1] <= page_range_limit && memory.protect(a[0], a[1], PF_R | PF_W);
    });
    imports.bind("mg_mem_stack_end", [this](const auto& a) {
        return a[1] && a[1] <= page_range_limit && memory.protect(a[0], a[1], 0);
    });
    imports.bind("mg_mem_reserve_largest", [this](const auto& a) { return allocate(a[0], true, false); });
    imports.bind("mg_mem_reserve", [this](const auto& a) { return allocate(a[0], true, false); });
    imports.bind("mg_mem_reserve_at", [this](const auto& a) -> Address {
        const Address base = a[0], bytes = a[1];
        if (base < guest_heap_start || base % 65536 || !bytes || bytes > page_range_limit ||
            base >= guest_worker_stacks_start || bytes > guest_worker_stacks_start - base ||
            !memory.reserve(base, bytes))
            return 0;
        state.allocations.emplace(base, Allocation{bytes, true});
        state.next = std::max(state.next, base + bytes);
        return base;
    });
    imports.bind("mg_mem_reserve_high", [this](const auto& a) { return allocate(a[0], true, false); });
    imports.bind("mg_mem_commit", [this](const auto& a) {
        if (!a[1] || a[1] > page_range_limit)
            return false;
        return memory.commit(a[0], (a[1] + page - 1) & ~(page - 1), elfPermissions(a[2]));
    });
    // Anonymous MADV_DONTNEED: there is no host page-fault handler for
    // translated loads. Zero writable pages in place, reporting no decommit.
    imports.bind("mg_mem_discard", [this](const auto& a) -> Address {
        if (a[0] % page || a[1] % page || a[1] > page_range_limit || a[0] + a[1] < a[0])
            return 0;
        for (Address offset = 0; offset < a[1]; offset += page)
            if (auto* bytes = memory.writable(a[0] + offset, page))
                std::memset(bytes, 0, page);
        return 0;
    });
    imports.bind("mg_mem_page_state", [this](const auto& a) {
        const auto access = memory.pageAccess(a[0]);
        if (!access) return false;
        const int prot = *access < 0 ? -1 : ((*access & PF_X) ? MG_PROT_RX :
                         (*access & PF_W) ? MG_PROT_RW : (*access & PF_R) ? MG_PROT_R : MG_PROT_NONE);
        return memory.write(a[1], std::uint8_t(*access >= 0)) && memory.write(a[2], prot);
    });
    imports.bind("mg_mem_can_read", [this](const auto& a) { return memory.readablePrefix(a[0], a[1]).size() >= a[1]; });
    imports.bind("mg_thread_interrupt_report", [this](const auto& a) {
        if (a[1] && !memory.write(a[0], std::uint8_t{}))
            throw std::runtime_error("invalid interruption report output");
        return 0;
    });
    imports.bind("mg_mem_writable", [this](const auto& a) {
        const auto access = memory.pageAccess(a[0]);
        return access && *access >= 0 && (*access & PF_W);
    });
    imports.bind("mg_mem_decommit", [this](const auto& a) {
        if (!a[1] || a[1] > page_range_limit)
            return false;
        return memory.decommit(a[0], (a[1] + page - 1) & ~(page - 1));
    });
    // As on the POSIX host, ask the core to count open pages for its memory report.
    imports.bind("mg_mem_committed", [](const auto&) -> Address { return ~Address{0}; });
    imports.bind("mg_mem_protect_committed", [this](const auto& a) {
        if (!a[1] || a[1] > page_range_limit) return false;
        const auto permissions = elfPermissions(a[2]);
        const bool changed = memory.protect(a[0], (a[1] + page - 1) & ~(page - 1), permissions, true);
        if (changed && (permissions & PF_X)) state.tested_execute = true;
        return changed;
    });
    imports.bind("mg_mem_protect", [this](const auto& a) {
        if (!a[1] || a[1] > page_range_limit)
            return false;

        const auto n = (a[1] + page - 1) & ~(page - 1);
        const auto permissions = elfPermissions(a[2]);
        const bool changed = memory.protect(a[0], n, permissions);
        if (changed && (permissions & PF_X))
            state.tested_execute = true;
        return changed;
    });
    imports.bind("mg_mem_release", [this](const auto& a) {
        release(a[0], true);
        return 0;
    });
    imports.bind("mg_crt_emutls_get_address", [this](const auto& a) -> Address {
        auto& variables = state.tls[active_tp].emulated;
        if (const auto entry = variables.find(a[0]); entry != variables.end())
            return entry->second;

        // Clang's emutls control record uses four AArch64 machine words.
        const auto control = memory.read<std::array<Address, 4>>(a[0]);
        if (!control)
            throw std::runtime_error("invalid emutls descriptor");
        const auto [size, align, index, initial] = *control;
        if (align > page || (align && (align & (align - 1))))
            throw std::runtime_error("invalid guest TLS alignment");

        const auto address = allocate(size, align > 16);
        if (!address)
            throw std::runtime_error("guest TLS allocation failed");
        if (initial && size)
            std::memcpy(writable(address, size), readable(initial, size), size);
        variables.emplace(a[0], address);
        return address;
    });
    imports.bind("mg_tls_alloc", [this](const auto&) { return state.next_slot++; });
    imports.bind("mg_tls_alloc_ending", [this](const auto& a) {
        if ((a[0] & 3) || !memory.view(a[0], sizeof(std::uint32_t), PF_X))
            throw std::runtime_error("invalid guest TLS destructor");
        const auto key = state.next_slot++;
        state.tls_destructors.emplace(key, a[0]);
        return key;
    });
    imports.bind("mg_tls_set_ending", [this](const auto& a) {
        const auto key = static_cast<std::uint32_t>(a[0]);
        if (!state.tls_destructors.contains(key))
            throw std::runtime_error("invalid guest TLS destructor key");
        state.tls[active_tp].slots[key] = a[1];
        return 0;
    });
    imports.bind("mg_tls_get", [this](const auto& a) {
        if (a[0] >= state.next_slot)
            throw std::runtime_error("invalid guest TLS key");
        const auto& slots = state.tls[active_tp].slots;
        const auto entry = slots.find(static_cast<std::uint32_t>(a[0]));
        return entry == slots.end() ? Address{0} : entry->second;
    });
    imports.bind("mg_tls_set", [this](const auto& a) {
        if (a[0] >= state.next_slot)
            throw std::runtime_error("invalid guest TLS key");
        state.tls[active_tp].slots[static_cast<std::uint32_t>(a[0])] = a[1];
        return 0;
    });
    imports.bind("mg_guest_tp_native", [](const auto&) { return 1; });
    imports.bind("mg_guest_tp_where", [this](const auto& a) {
        return memory.write<std::uint32_t>(a[0], 0) && memory.write<std::uint32_t>(a[1], 0);
    });
    imports.bind("mg_guest_tp_get", [this](const auto&) { return *active_tp; });
    imports.bind("mg_guest_guard_set", [this](const auto& a) {
        state.tls[active_tp].guard = a[0];
        return 0;
    });
    imports.bind("mg_guest_tp_set", [this](const auto& a) {
        *active_tp = a[0];
        return 0;
    });
    imports.bind("mg_fault_set_handler", [this](const auto& a) {
        if (a[0] && !memory.view(a[0], sizeof(std::uint32_t), PF_X))
            throw std::runtime_error("guest fault handler is outside executable memory");
        state.fault_handler = a[0];
        return 0;
    });
    // Translated guest instructions do not use native ARM64 hardware breakpoint slots.
    imports.bind("mg_breakpoint_count", [](const auto&) { return 0; });
    // Windows x64 has no ARM64 TEB in x18 to sample.
    imports.bind("mg_thread_set_x18_report", [](const auto&) { return 0; });
    imports.bind("mg_host_name", [this](const auto&) { return host_name; });
    imports.bind("mg_heap_kind", [this](const auto&) { return heap_kind; });
    imports.bind("mg_host_print", [this](const auto& a) {
        log(readString(a[0]));
        return 0;
    });
    imports.bind("mg_process_self_id", [](const auto&) { return GetCurrentProcessId(); });
    const auto cpuTime = [](bool process) -> Address {
        FILETIME created{}, ended{}, kernel{}, user{};
        if (!(process ? GetProcessTimes(GetCurrentProcess(), &created, &ended, &kernel, &user)
                      : GetThreadTimes(GetCurrentThread(), &created, &ended, &kernel, &user))) return 0;
        const auto ticks = [](FILETIME t) { return (Address(t.dwHighDateTime) << 32) | t.dwLowDateTime; };
        return (ticks(kernel) + ticks(user)) * 100;
    };
    imports.bind("mg_process_cpu_ns", [cpuTime](const auto&) { return cpuTime(true); });
    // Only the current worker has a directly accessible Windows thread handle.
    imports.bind("mg_thread_cpu_ns", [cpuTime](const auto& a) { return a[0] ? Address{0} : cpuTime(false); });
    imports.bind("mg_thread_self_id", [](const auto&) { return GetCurrentThreadId(); });
    imports.bind("mg_atomic_xchg", [this](const auto& a) {
        const auto old = memory.read<std::uint32_t>(a[0]);
        if (!old || !memory.write(a[0], static_cast<std::uint32_t>(a[1])))
            throw std::runtime_error("invalid guest atomic");
        return *old;
    });
    const auto compareAddress = [this](const auto& a) {
        const auto old = memory.read<Address>(a[0]);
        if (!old || (*old == a[1] && !memory.write(a[0], a[2])))
            throw std::runtime_error("invalid guest address atomic");
        return *old;
    };
    imports.bind("mg_atomic_cas_ptr", compareAddress);
    imports.bind("mg_atomic_cas64", compareAddress);
    imports.bind("mg_atomic_cas", [this](const auto& a) {
        const auto old = memory.read<std::uint32_t>(a[0]);
        if (!old || (*old == static_cast<std::uint32_t>(a[1]) &&
                     !memory.write(a[0], static_cast<std::uint32_t>(a[2]))))
            throw std::runtime_error("invalid guest atomic");
        return *old;
    });
    imports.bind("mg_atomic_add", [this](const auto& a) {
        const auto old = memory.read<std::uint32_t>(a[0]);
        if (!old)
            throw std::runtime_error("invalid guest atomic");
        const std::uint32_t updated = *old + static_cast<std::uint32_t>(a[1]);
        if (!memory.write(a[0], updated))
            throw std::runtime_error("invalid guest atomic");
        return updated;
    });
    imports.bind("mg_cond_init", [this](const auto& a) {
        if (!memory.write<Address>(a[0], 0))
            throw std::runtime_error("invalid guest condition variable");
        return 0;
    });
    imports.bind("mg_host_has_fast_cores", [](const auto&) { return false; });
    imports.bind("mg_host_module_at", [](const auto&) { return false; });
    imports.bind("mg_host_module_stamp", [](const auto&) { return false; });
    imports.bind("mg_lock_init", [this](const auto& a) {
        if (!memory.write<Address>(a[0], 0))
            throw std::runtime_error("invalid guest lock address");
        return 0;
    });
    imports.bind("mg_lock_acquire", [this](const auto& a) {
        if (memory.read<Address>(a[0]) != 0 || !memory.write<Address>(a[0], 1))
            throw std::runtime_error("cannot acquire guest lock on the probe thread");
        return 0;
    });
    imports.bind("mg_lock_try", [this](const auto& a) {
        const auto state = memory.read<Address>(a[0]);
        if (!state)
            throw std::runtime_error("invalid guest lock address");
        return *state == 0 && memory.write<Address>(a[0], 1);
    });
    // (One thread: a lock that is not to be had now is not to be had by any deadline.)
    imports.bind("mg_lock_acquire_by", [this](const auto& a) {
        const auto state = memory.read<Address>(a[0]);
        if (!state)
            throw std::runtime_error("invalid guest lock address");
        return *state == 0 && memory.write<Address>(a[0], 1);
    });
    imports.bind("mg_lock_release", [this](const auto& a) {
        if (memory.read<Address>(a[0]) != 1 || !memory.write<Address>(a[0], 0))
            throw std::runtime_error("cannot release guest lock on the probe thread");
        return 0;
    });
}

CoreBridge::ReadFile CoreBridge::openRead(Address guest_path) const {
    const auto name = readString(guest_path);
    if (name != data_dir && !(name.starts_with(data_dir) && name[data_dir.size()] == '/'))
        return {};
    const auto path = hostPath(guest_path, true);
    std::error_code error;
    if (!std::filesystem::is_regular_file(path, error))
        return {};
    std::ifstream stream(path, std::ios::binary | std::ios::ate);
    const auto size = stream.tellg();
    if (size < 0)
        return {};
    return {std::move(stream), static_cast<std::uint64_t>(size)};
}

bool CoreBridge::readAt(ReadFile& file, Address target, Address size, Address offset) {
    if (!size)
        return true;
    file.stream.clear();
    file.stream.seekg(static_cast<std::streamoff>(offset));
    return static_cast<bool>(file.stream.read(reinterpret_cast<char*>(writable(target, size)), static_cast<std::streamsize>(size)));
}

Address CoreBridge::mapRead(ReadFile& file, Address offset, Address size, unsigned permissions) {
    if (!size || offset >= file.size || size > file.size - offset)
        return 0;
    const auto bytes = allocate(size, true);
    if (!bytes)
        return 0;
    if (!readAt(file, bytes, size, offset)) {
        release(bytes, true);
        return 0;
    }
    if (!memory.protect(bytes, state.allocations.at(bytes).size, permissions))
        throw std::runtime_error("cannot protect a guest file view");
    return bytes;
}

void CoreBridge::bindFiles(GuestImports& imports) {
    imports.bind("mg_map_open", [this](const auto& a) {
        auto file = openRead(a[1]);
        const auto bytes = file.stream.is_open() ? mapRead(file, 0, file.size) : 0;
        // mg_map on the guest holds the data address, length and two opaque handles.
        static_assert(sizeof(mg_map) == 4 * sizeof(Address));
        const std::array<Address, 4> view{bytes, bytes ? file.size : 0, 0, 0};
        if (!memory.write(a[0], view))
            throw std::runtime_error("invalid guest map output");
        return bytes != 0;
    });
    imports.bind("mg_map_close", [this](const auto& a) {
        const auto bytes = memory.read<Address>(a[0]);
        if (!bytes || !memory.write(a[0], std::array<Address, 4>{}))
            throw std::runtime_error("invalid guest map");
        release(*bytes, true);
        return 0;
    });
    imports.bind("mg_file_write_all", [this](const auto& a) {
        if (readString(a[0]) == apk_path)
            return false;
        const auto path = hostPath(a[0]);
        std::ofstream file(path, std::ios::binary | std::ios::trunc);
        if (!file)
            return false;
        if (a[2])
            file.write(reinterpret_cast<const char*>(readable(a[1], a[2])), static_cast<std::streamsize>(a[2]));
        file.close();
        return !file.fail();
    });
    const auto setError = [this](Address address, int error) {
        if (address && !memory.write(address, error))
            throw std::runtime_error("invalid guest file error pointer");
    };
    // Cross-instance locking and foreign handles require an OS-backed shared mapping.
    // Refuse them at open time, as on hosts without the corresponding lock primitive.
    imports.bind("mg_xfile_open", [setError](const auto& a) { setError(a[2], MG_E_INVAL); return 0; });
    imports.bind("mg_host_open_handle", [setError](const auto& a) { setError(a[3], MG_E_ACCESS); return 0; });
    for (auto name : {"mg_xfile_close", "mg_xfile_map", "mg_xfile_take", "mg_xfile_give", "mg_xfile_cancel",
                      "mg_xfile_unmap", "mg_file_by_handle", "mg_section_map_over"})
        imports.bind(name, [](const auto&) { return 0; });
    const auto handle = [this](Address token) -> HANDLE {
        const auto file = state.files.find(token);
        return file != state.files.end() ? file->second.handle.get() : INVALID_HANDLE_VALUE;
    };
    const auto openFile = [this, setError](const auto& a) -> Address {
        constexpr Address supported = MG_O_READ | MG_O_WRITE | MG_O_CREATE | MG_O_EXCL | MG_O_TRUNC | MG_O_APPEND;
        const auto flags = a[1];
        const bool read_only = !(flags & (MG_O_WRITE | MG_O_CREATE | MG_O_TRUNC | MG_O_APPEND));
        const auto name = readString(a[0]);
        const auto atMount = [&name](std::string_view mount) {
            return name == mount || (name.starts_with(mount) && name[mount.size()] == '/');
        };
        if (!(flags & (MG_O_READ | MG_O_WRITE)) || flags & ~supported) {
            setError(a[2], MG_E_INVAL);
            return 0;
        }
        if (!atMount(data_dir)) {
            setError(a[2], MG_E_NOENT);
            return 0;
        }
        if (!read_only && (name == apk_path || (!split_directory.empty() && atMount(splits_path)) ||
                          (!android_root.empty() && atMount(android_path)))) {
            setError(a[2], MG_E_ACCESS);
            return 0;
        }
        const auto path = hostPath(a[0], read_only);
        const bool create = (flags & MG_O_CREATE) != 0;
        const bool truncate = (flags & MG_O_TRUNC) != 0;
        const DWORD mode = create ? (flags & MG_O_EXCL ? CREATE_NEW : truncate ? CREATE_ALWAYS : OPEN_ALWAYS)
                                  : (truncate ? TRUNCATE_EXISTING : OPEN_EXISTING);
        const DWORD access = ((flags & MG_O_READ) ? GENERIC_READ : 0) | ((flags & MG_O_WRITE) ? GENERIC_WRITE : 0);
        const auto file = CreateFile2(path.c_str(), access, FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE, mode, nullptr);
        if (file == INVALID_HANDLE_VALUE) {
            setError(a[2], ioError(GetLastError()));
            return 0;
        }
        const auto token = state.next_handle++;
        state.files.emplace(token, NativeFile{std::shared_ptr<void>(file, CloseNativeFile{}), (flags & MG_O_APPEND) != 0});
        return token;
    };
    imports.bind("mg_file_open", openFile);
    imports.bind("fopen", [this, openFile](const auto& a) -> Address {
        const auto mode = readString(a[1]);
        if (mode.empty() || mode.find_first_not_of("rwa+bxet") != std::string::npos) return 0;
        Address flags = 0;
        switch (mode.front()) {
        case 'r': flags = MG_O_READ; break;
        case 'w': flags = MG_O_WRITE | MG_O_CREATE | MG_O_TRUNC; break;
        case 'a': flags = MG_O_WRITE | MG_O_CREATE | MG_O_APPEND; break;
        default: return 0;
        }
        if (mode.find('+') != std::string::npos) flags |= MG_O_READ | MG_O_WRITE;
        if (mode.find('x') != std::string::npos) flags |= MG_O_EXCL;
        return openFile(HostArguments{a[0], flags, guestErrno()});
    });
    imports.bind("fclose", [this](const auto& a) { return state.files.erase(a[0]) ? 0 : EOF; });
    // Writes go directly to the handle or log. There is no userspace buffer to flush.
    const auto standard = [](Address stream) {
        return stream == GuestImports::out_token || stream == GuestImports::err_token;
    };
    imports.bind("fflush", [this, standard](const auto& a) {
        return !a[0] || standard(a[0]) || state.files.contains(a[0]) ? 0 : EOF;
    });
    const auto output = [this, standard, handle](Address stream, const char* data, Address size) -> Address {
        if (standard(stream)) {
            log(std::string_view(data, size));
            return size;
        }
        const auto file = handle(stream);
        if (file == INVALID_HANDLE_VALUE ||
            (state.files.at(stream).append && !SetFilePointerEx(file, LARGE_INTEGER{}, nullptr, FILE_END)))
            return 0;
        DWORD written = 0;
        return WriteFile(file, data, static_cast<DWORD>(size), &written, nullptr) ? written : 0;
    };
    imports.bind("fwrite", [this, output](const auto& a) -> Address {
        if (!a[1] || !a[2] || a[2] > MAXDWORD / a[1]) return 0;
        const auto bytes = a[1] * a[2];
        return output(a[3], reinterpret_cast<const char*>(readable(a[0], bytes)), bytes) / a[1];
    });
    imports.bind("fputc", [output](const auto& a) {
        const char c = static_cast<char>(a[0]);
        return output(a[1], &c, 1) ? static_cast<unsigned char>(c) : EOF;
    });
    imports.bind("fputs", [this, output](const auto& a) {
        const auto text = readString(a[0], allocation_limit);
        return output(a[1], text.data(), text.size()) == text.size() ? 0 : EOF;
    });
    imports.bind("mg_file_copy", [this, openFile, handle](const auto& a) {
        auto source = openRead(a[0]);
        if (!source.stream.is_open()) return false;
        const auto target = openFile(HostArguments{a[1], MG_O_WRITE | MG_O_CREATE | MG_O_EXCL});
        if (!target) return false;
        std::array<char, 16384> buf;
        auto left = source.size;
        while (left) {
            const auto n = static_cast<DWORD>(std::min<std::uint64_t>(left, buf.size()));
            DWORD done = 0;
            if (!source.stream.read(buf.data(), n) ||
                !WriteFile(handle(target), buf.data(), n, &done, nullptr) || done != n) break;
            left -= done;
        }
        state.files.erase(target);
        if (left) DeleteFileW(hostPath(a[1]).c_str());
        return !left;
    });

    const auto transfer = [this, handle, setError](const HostArguments& a, bool write, bool positioned) -> Address {
        const auto file = handle(a[0]);
        const auto size = static_cast<DWORD>(std::min<Address>(a[2], MAXDWORD));
        if (!size)
            return 0;
        const auto before = write ? state.before_read : state.before_write;
        if (before && make_guest_callback) make_guest_callback(before)(HostArguments{a[1], size});
        if (write && !positioned && file != INVALID_HANDLE_VALUE && state.files.at(a[0]).append &&
            !SetFilePointerEx(file, LARGE_INTEGER{}, nullptr, FILE_END)) {
            setError(a[3], ioError(GetLastError()));
            return std::numeric_limits<Address>::max();
        }
        // Guest host calls run serially on the scheduler. Positioned operations leave the
        // shared handle's cursor unchanged, including when two guest processes inherited it.
        LARGE_INTEGER saved{};
        OVERLAPPED offset{};
        if (positioned) {
            if (!SetFilePointerEx(file, LARGE_INTEGER{}, &saved, FILE_CURRENT)) {
                setError(a[4], ioError(GetLastError()));
                return std::numeric_limits<Address>::max();
            }
            offset.Offset = static_cast<DWORD>(a[3]);
            offset.OffsetHigh = static_cast<DWORD>(a[3] >> 32);
        }
        DWORD moved = 0;
        const auto ok = write ? WriteFile(file, readable(a[1], size), size, &moved, positioned ? &offset : nullptr)
                              : ::ReadFile(file, writable(a[1], size), size, &moved, positioned ? &offset : nullptr);
        const auto error = ok ? ERROR_SUCCESS : GetLastError();
        if (positioned)
            SetFilePointerEx(file, saved, nullptr, FILE_BEGIN);
        if (ok || (!write && error == ERROR_HANDLE_EOF))
            return moved;
        setError(a[positioned ? 4 : 3], ioError(error));
        return std::numeric_limits<Address>::max();
    };
    imports.bind("mg_file_read", [transfer](const auto& a) { return transfer(a, false, false); });
    imports.bind("mg_file_pread", [transfer](const auto& a) { return transfer(a, false, true); });
    imports.bind("mg_file_write", [transfer](const auto& a) { return transfer(a, true, false); });
    imports.bind("mg_file_pwrite", [transfer](const auto& a) { return transfer(a, true, true); });
    imports.bind("mg_file_read_all", [this](const auto& a) -> Address {
        auto file = openRead(a[0]);
        if (!file.stream.is_open() || file.size >= allocation_limit)
            return 0;
        const auto bytes = allocate(file.size + 1, false);
        if (!bytes)
            return 0;
        if (!readAt(file, bytes, file.size, 0)) {
            release(bytes, false);
            return 0;
        }
        if (!memory.write(bytes + file.size, char{0}) || (a[1] && !memory.write(a[1], file.size)))
            throw std::runtime_error("invalid guest file read buffer");
        return bytes;
    });
    // Read views have the same mapping and unmapping contract on Windows.
    const auto mapFile = [this, handle, transfer](const auto& a) -> Address {
        LARGE_INTEGER size{};
        if (!a[2] || !GetFileSizeEx(handle(a[0]), &size) || a[1] >= static_cast<Address>(size.QuadPart) ||
            a[2] > static_cast<Address>(size.QuadPart) - a[1])
            return 0;
        const auto bytes = allocate(a[2], true);
        if (!bytes)
            return 0;
        if (transfer(HostArguments{a[0], bytes, a[2], a[1], 0}, false, true) != a[2]) {
            release(bytes, true);
            return 0;
        }
        const auto mapped = state.allocations.at(bytes).size;
        if (!memory.protect(bytes, mapped, PF_R) || !memory.write(a[3], bytes) || !memory.write(a[4], mapped))
            throw std::runtime_error("invalid guest file view");
        return bytes;
    };
    imports.bind("mg_file_map_shared", [this, handle](const auto& a) -> Address {
        const auto file = handle(a[0]);
        LARGE_INTEGER length{};
        if (!a[2] || !GetFileSizeEx(file, &length) || a[1] >= static_cast<Address>(length.QuadPart) ||
            a[2] > static_cast<Address>(length.QuadPart) - a[1]) return 0;
        const Address aligned = a[1] & ~Address(65535), delta = a[1] - aligned;
        const Address size = (delta + a[2] + page - 1) & ~(page - 1);
        const Address base = (state.next + 65535) & ~Address(65535);
        if (size > GuestMemory::max_mapped_bytes - memory.mappedBytes() || base >= guest_worker_stacks_start ||
            size > guest_worker_stacks_start - base) return 0;
        const auto mapping = CreateFileMappingFromApp(file, nullptr, PAGE_READWRITE, 0, nullptr);
        if (!mapping) return 0;
        auto* view = static_cast<std::byte*>(MapViewOfFileFromApp(mapping, FILE_MAP_WRITE, aligned, delta + a[2]));
        CloseHandle(mapping);
        if (!view) return 0;
        std::shared_ptr<std::byte> storage(view, [](std::byte* p) { UnmapViewOfFile(p); });
        if (!memory.mapShared(base, size, PF_R | PF_W, std::move(storage))) return 0;
        state.allocations.emplace(base, Allocation{size, true});
        state.next = base + size;
        if (!memory.write(a[3], base) || !memory.write(a[4], delta + a[2])) {
            release(base, true);
            return 0;
        }
        return base + delta;
    });
    imports.bind("mg_file_map_cow", mapFile);
    imports.bind("mg_file_map", mapFile);
    imports.bind("mg_file_read_view", mapFile);
    // No memory is one with a file here: a database that other processes open has no write-ahead log (sqlite/mg_sqlite.c).
    imports.bind("mg_file_map_shared", [](const auto&) { return 0; });
    // Contiguous, read-only copies are used for DEX. The core falls back to them when holed views are unavailable.
    for (auto name : {"mg_file_map_holed", "mg_file_read_view_holed"})
        imports.bind(name, [](const auto&) { return 0; });
    // A section survives its last handle while views remain, including views in virtual children.
    const auto createSection = [this](Address size) -> Address {
        if (!size || size > GuestMemory::max_mapped_bytes) return 0;
        size = (size + page - 1) & ~(page - 1);
        std::erase_if(section_storage, [](const auto& ref) { return ref.expired(); });
        Address total = size;
        for (const auto& ref : section_storage)
            if (const auto live = ref.lock()) total += live->size();
        if (total > GuestMemory::max_mapped_bytes) return 0;
        try {
            auto block = std::make_shared<std::vector<std::byte>>(size);
            section_storage.emplace_back(block);
            const auto token = state.next_handle++;
            state.sections.emplace(token, std::move(block));
            return token;
        } catch (const std::bad_alloc&) { return 0; }
    };
    for (auto name : {"mg_section_create", "mg_section_create_code"})
        imports.bind(name, [createSection](const auto& a) { return createSection(a[0]); });
    imports.bind("mg_section_of_file", [this, createSection](const auto& a) -> Address {
        auto file = openRead(a[0]);
        if (!file.stream.is_open()) return 0;
        const auto token = createSection(file.size);
        if (token && !file.stream.read(reinterpret_cast<char*>(state.sections.at(token)->data()), file.size)) {
            state.sections.erase(token);
            return 0;
        }
        return token;
    });
    imports.bind("mg_section_close", [this](const auto& a) { state.sections.erase(a[0]); return 0; });
    imports.bind("mg_section_write", [this](const auto& a) {
        const auto it = state.sections.find(a[0]);
        if (it == state.sections.end() || a[1] > it->second->size() || a[3] > it->second->size() - a[1]) return false;
        if (a[3]) std::memmove(it->second->data() + a[1], readable(a[2], a[3]), a[3]);
        return true;
    });
    const auto mapSection = [this](Address token, Address offset, Address size, unsigned prot, Address out) -> Address {
        const auto it = state.sections.find(token);
        if (it == state.sections.end() || !size || size > it->second->size()) return 0;
        const Address base = (state.next + 65535) & ~Address(65535);
        size = (size + page - 1) & ~(page - 1);
        if (base >= guest_worker_stacks_start || size > guest_worker_stacks_start - base ||
            offset > it->second->size() - size ||
            !memory.mapShared(base, size, prot, std::shared_ptr<std::byte>(it->second, it->second->data() + offset))) return 0;
        state.allocations.emplace(base, Allocation{size, true});
        state.next = base + size;
        if (out && !memory.write(out, base)) {
            release(base, true);
            return 0;
        }
        return base;
    };
    imports.bind("mg_section_map", [mapSection](const auto& a) {
        return mapSection(a[0], a[1], a[2], a[3] ? PF_R | PF_W : PF_R, a[4]);
    });
    imports.bind("mg_section_map_code", [mapSection](const auto& a) {
        return mapSection(a[0], a[1], a[2], PF_R | PF_X, a[3]);
    });
    imports.bind("mg_shared_alloc", [this, createSection, mapSection](const auto& a) {
        const auto token = createSection(a[0]);
        const auto ptr = mapSection(token, 0, a[0], PF_R | PF_W, 0);
        state.sections.erase(token);
        return ptr;
    });
    imports.bind("mg_section_map_private", [this](const auto& a) -> Address {
        const auto it = state.sections.find(a[0]);
        const Address at = a[3], size = a[2];
        if (it == state.sections.end() || a[1] > it->second->size() || !size || size > it->second->size() - a[1] ||
            at < guest_heap_start || at >= guest_worker_stacks_start || size > guest_worker_stacks_start - at ||
            !memory.reserve(at, size)) return 0;
        if (!memory.commit(at, size, PF_R | PF_W)) {
            memory.unmap(at, size);
            return 0;
        }
        std::memcpy(writable(at, size), it->second->data() + a[1], size);
        if (!memory.protect(at, size, 0)) {
            memory.unmap(at, size);
            return 0;
        }
        state.allocations.emplace(at, Allocation{size, true});
        state.next = std::max(state.next, at + size);
        return at;
    });
    imports.bind("mg_section_unmap_reserve", [this](const auto& a) -> Address {
        const auto it = state.allocations.find(a[0]);
        if (it == state.allocations.end() || !it->second.pages || it->second.size != a[1]) return 0;
        release(a[0], true);
        if (!memory.reserve(a[0], a[1])) return 0;
        state.allocations.emplace(a[0], Allocation{a[1], true});
        return a[0];
    });
    // The guest loader can copy ELF text into private memory instead of using shared code sections.
    imports.bind("mg_section_code_views", [](const auto&) { return false; });
    imports.bind("mg_file_map_code", [this](const auto& a) -> Address {
        auto file = openRead(a[0]);
        if (!file.stream.is_open())
            return 0;
        const auto bytes = mapRead(file, 0, file.size, PF_R | PF_X);
        if (bytes && !memory.write(a[1], file.size))
            throw std::runtime_error("invalid guest code view size output");
        return bytes;
    });
    imports.bind("mg_section_unmap", [this](const auto& a) {
        release(a[0], true);
        return 0;
    });
    imports.bind("mg_file_close", [this](const auto& a) {
        if (!state.files.erase(a[0]))
            throw std::runtime_error("invalid guest file handle");
        return 0;
    });
    imports.bind("mg_file_sync", [handle](const auto& a) {
        return FlushFileBuffers(handle(a[0])) != 0;
    });
    imports.bind("mg_file_stat", [this, handle](const auto& a) {
        FILE_BASIC_INFO basic{};
        FILE_STANDARD_INFO standard{};
        FILE_ID_INFO identity{};
        const auto file = handle(a[0]);
        if (!GetFileInformationByHandleEx(file, FileBasicInfo, &basic, sizeof(basic)) ||
            !GetFileInformationByHandleEx(file, FileStandardInfo, &standard, sizeof(standard)))
            return false;
        const auto ns = [](LARGE_INTEGER time) {
            constexpr std::int64_t unix_epoch = 116444736000000000;
            return (time.QuadPart - unix_epoch) * 100;
        };
        mg_stat status{};
        status.size = standard.EndOfFile.QuadPart;
        status.is_dir = standard.Directory != 0;
        status.read_only = (basic.FileAttributes & FILE_ATTRIBUTE_READONLY) != 0;
        status.mtime_ns = ns(basic.LastWriteTime);
        status.atime_ns = ns(basic.LastAccessTime);
        status.ctime_ns = ns(basic.CreationTime);
        if (GetFileInformationByHandleEx(file, FileIdInfo, &identity, sizeof(identity)))
            std::memcpy(&status.id, identity.FileId.Identifier, sizeof(status.id));
        return memory.write(a[1], status);
    });
    imports.bind("mg_file_seek", [handle, setError](const auto& a) -> Address {
        LARGE_INTEGER delta{}, position{};
        delta.QuadPart = std::bit_cast<std::int64_t>(a[1]);
        if (a[2] <= 2 && SetFilePointerEx(handle(a[0]), delta, &position, static_cast<DWORD>(a[2])))
            return static_cast<Address>(position.QuadPart);
        setError(a[3], a[2] > 2 ? MG_E_INVAL : ioError(GetLastError()));
        return std::numeric_limits<Address>::max();
    });
    imports.bind("mg_file_truncate", [handle, setError](const auto& a) {
        FILE_END_OF_FILE_INFO end{};
        end.EndOfFile.QuadPart = std::bit_cast<std::int64_t>(a[1]);
        if (SetFileInformationByHandle(handle(a[0]), FileEndOfFileInfo, &end, sizeof(end)))
            return true;
        setError(a[2], ioError(GetLastError()));
        return false;
    });
    const auto rangeOffset = [](Address offset) {
        OVERLAPPED location{};
        location.Offset = static_cast<DWORD>(offset);
        location.OffsetHigh = static_cast<DWORD>(offset >> 32);
        return location;
    };
    const auto unlock = [handle, rangeOffset](Address token, Address offset, Address length) {
        auto location = rangeOffset(offset);
        UnlockFileEx(handle(token), 0, static_cast<DWORD>(length), static_cast<DWORD>(length >> 32), &location);
    };
    const auto lock = [handle, rangeOffset](Address token, Address offset, Address length, bool exclusive) {
        auto location = rangeOffset(offset);
        const DWORD flags = LOCKFILE_FAIL_IMMEDIATELY | (exclusive ? LOCKFILE_EXCLUSIVE_LOCK : 0);
        return LockFileEx(handle(token), flags, 0, static_cast<DWORD>(length), static_cast<DWORD>(length >> 32),
                          &location) ? ERROR_SUCCESS : GetLastError();
    };
    imports.bind("mg_file_lock", [lock, setError](const auto& a) {
        const auto error = lock(a[0], a[1], a[2], a[3] != 0);
        if (error == ERROR_SUCCESS || error == ERROR_INVALID_FUNCTION || error == ERROR_NOT_SUPPORTED)
            return true;
        setError(a[4], ioError(error));
        return false;
    });
    imports.bind("mg_file_unlock", [unlock](const auto& a) {
        unlock(a[0], a[1], a[2]);
        return 0;
    });
    imports.bind("mg_file_locked_elsewhere", [lock, unlock](const auto& a) {
        const auto error = lock(a[0], a[1], a[2], true);
        if (error == ERROR_SUCCESS)
            unlock(a[0], a[1], a[2]);
        return error == ERROR_LOCK_VIOLATION || error == ERROR_IO_PENDING;
    });
}

} // namespace megler::arm64
