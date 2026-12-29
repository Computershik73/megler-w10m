#include "core_bridge.h"
#include "graphics_bridge.h"
#include "host/mg_host.h"

#include <algorithm>
#include <exception>
#include <vector>
#include <cstring>
#include <stdexcept>
#include <type_traits>
#include <utility>

namespace megler::arm64 {
namespace {

// Generate the register adapter from the actual mg_host.h declaration. No guest
// pointer, callback, floating argument or stack slot can enter this fast path.
template<class R, class... A, size_t... I>
Address scalarCall(R (*fn)(A...), const HostArguments& regs, std::index_sequence<I...>) {
    static_assert(sizeof...(A) <= 8 && (std::is_integral_v<A> && ...));
    static_assert(std::is_integral_v<R> && sizeof(R) <= sizeof(Address));
    static_assert(((sizeof(A) <= sizeof(Address)) && ...));
    auto result = fn(static_cast<A>(regs[I])...);
    if constexpr (sizeof(R) <= 4) return static_cast<uint32_t>(result);
    return static_cast<Address>(result);
}

template<class R, class... A>
HostFunction scalar(R (*fn)(A...)) {
    return [fn](const HostArguments& regs) { return scalarCall(fn, regs, std::index_sequence_for<A...>{}); };
}

std::string utf8Path(const std::filesystem::path& path) {
    const auto text = path.u8string();
    return {text.begin(), text.end()};
}

} // namespace

void CoreBridge::bindNative(GuestImports& imports, megler_arm64_host_resolver resolve, GraphicsBridge* graphics) {
    if (!resolve) return;
    // This list is trusted translator code. Never ask the host to resolve an
    // arbitrary symbol read from an ELF, or pass a native address to the guest.
    unsigned used = 0;
    const auto install = [&](const char* name, HostFunction handler) {
        if (imports.bind(name, std::move(handler))) ++used;
    };
#define NATIVE(name) (imports.requested(#name) ? reinterpret_cast<decltype(&name)>(resolve(#name)) : nullptr)
#define SCALAR(name) do { if (auto fn = NATIVE(name)) install(#name, scalar(fn)); } while (false)
    SCALAR(mg_time_monotonic_ns);
    SCALAR(mg_time_realtime_ns);
    SCALAR(mg_process_cpu_ns);
    SCALAR(mg_process_self_id);
    SCALAR(mg_host_last_error);
    SCALAR(mg_mem_physical);
    SCALAR(mg_mem_page_faults);
    SCALAR(mg_host_has_fast_cores);
    // QPC ticks and nanoseconds must never be mixed with the standalone clock.
    auto ticks = NATIVE(mg_time_ticks);
    auto convert = NATIVE(mg_ticks_ns);
    if (ticks && convert) {
        install("mg_time_ticks", scalar(ticks));
        install("mg_ticks_ns", scalar(convert));
    }

    const auto output = [this](Address address, auto value) {
        if (address && !memory.write(address, value))
            throw std::runtime_error("invalid translated host output");
    };
    if (auto fn = NATIVE(mg_time_utc_offset))
        install("mg_time_utc_offset", [fn, output](const HostArguments& a) {
            bool dst = false;
            const auto seconds = fn(static_cast<i64>(a[0]), &dst);
            output(a[1], dst);
            return static_cast<uint32_t>(seconds);
        });
    if (auto fn = NATIVE(mg_mem_commit_charge))
        install("mg_mem_commit_charge", [fn, output](const HostArguments& a) {
            u64 privateBytes{}, sharedBytes{};
            if (!fn(&privateBytes, &sharedBytes)) return false;
            output(a[0], privateBytes);
            output(a[1], sharedBytes);
            return true;
        });
    if (auto fn = NATIVE(mg_mem_commit_peak))
        install("mg_mem_commit_peak", [fn, output](const HostArguments& a) {
            u64 peak{};
            if (!fn(&peak)) return false;
            output(a[0], peak);
            return true;
        });

    // Reports describe the actual host, but affinity and scheduler policy
    // remain virtual. Zero-initialize scratch storage, never expose host tails.
    const auto report = [this](auto fn) {
        return [this, fn](const HostArguments& a) {
            if (!a[0] || !a[1]) return false;
            std::vector<char> text(std::min<Address>(a[1], 65536));
            const bool ok = fn(text.data(), text.size());
            text.back() = 0;
            const auto size = std::strlen(text.data()) + 1;
            std::memcpy(writable(a[0], size), text.data(), size);
            return ok;
        };
    };
#define REPORT(name) do { if (auto fn = NATIVE(name)) install(#name, report(fn)); } while (false)
    REPORT(mg_host_core_busy);
    REPORT(mg_host_power_state);
    REPORT(mg_host_fast_cores_now);
#undef REPORT
    if (auto fn = NATIVE(mg_host_gpu_adapter))
        install("mg_host_gpu_adapter", [this, fn, output](const HostArguments& a) {
            if (!a[0] || !a[1]) return false;
            std::vector<char> text(std::min<Address>(a[1], 4096));
            u32 vendor{};
            const bool ok = fn(text.data(), text.size(), &vendor);
            text.back() = 0;
            const auto size = std::strlen(text.data()) + 1;
            std::memcpy(writable(a[0], size), text.data(), size);
            output(a[2], vendor);
            return ok;
        });

    // Only the native window route creates D3D device tokens. Mesa and
    // off-screen contexts retain the graphics bridge's own capability policy.
    if (graphics) {
        SCALAR(mg_host_d3d11_hardware_level);
        const auto deviceQuery = [graphics](auto fn) {
            return [graphics, fn](const HostArguments& a) -> Address {
                auto* device = graphics->d3dDevice(a[0]);
                return device ? static_cast<uint32_t>(fn(device)) : 0;
            };
        };
        if (auto fn = NATIVE(mg_host_d3d11_feature_level))
            install("mg_host_d3d11_feature_level", deviceQuery(fn));
        if (auto fn = NATIVE(mg_host_d3d11_removed_reason))
            install("mg_host_d3d11_removed_reason", deviceQuery(fn));
        const auto pairQuery = [graphics, output]<class T>(bool (*fn)(void*, T*, T*)) {
            return [graphics, output, fn](const HostArguments& a) {
                auto* device = graphics->d3dDevice(a[0]);
                T first{}, second{};
                if (!device || !fn(device, &first, &second)) return false;
                output(a[1], first);
                output(a[2], second);
                return true;
            };
        };
        if (auto fn = NATIVE(mg_host_d3d11_options)) install("mg_host_d3d11_options", pairQuery(fn));
        if (auto fn = NATIVE(mg_host_gpu_memory)) install("mg_host_gpu_memory", pairQuery(fn));
    }
#undef SCALAR

    // Translate each path through the existing mount, read-only and reparse
    // checks before invoking Windows. Never use a guest string as a host path.
    const auto path = [this](Address address, bool readOnly = false) {
        return utf8Path(hostPath(address, readOnly));
    };
    const auto checked = [output](Address error, auto fn, auto... args) {
        int code = 0;
        const bool ok = fn(args..., &code);
        if (!ok) output(error, code);
        return ok;
    };
    // Do not unwind through the C host. Finish its enumeration and let it
    // close the directory before propagating a translated callback failure.
    struct DirectoryContext {
        const DirectoryEntry& deliver;
        std::exception_ptr failure;
        void emit(const char* name, bool directory, const mg_stat* stat) noexcept {
            if (failure) return;
            try { deliver(name, directory, stat); }
            catch (...) { failure = std::current_exception(); }
        }
    };
    if (auto fn = NATIVE(mg_path_list)) {
        list_native = [fn](const char* folder, const DirectoryEntry& entry, int* code) {
            DirectoryContext ctx{entry, {}};
            const bool ok = fn(folder, [](const char* name, bool dir, void* user) {
                static_cast<DirectoryContext*>(user)->emit(name, dir, nullptr);
            }, &ctx, code);
            if (ctx.failure) std::rethrow_exception(ctx.failure);
            return ok;
        };
        ++used;
    }
    if (auto fn = NATIVE(mg_path_list_stat)) {
        list_stat_native = [fn](const char* folder, const DirectoryEntry& entry, int* code) {
            DirectoryContext ctx{entry, {}};
            const bool ok = fn(folder, [](const char* name, const mg_stat* stat, void* user) {
                static_cast<DirectoryContext*>(user)->emit(name, stat->is_dir, stat);
            }, &ctx, code);
            if (ctx.failure) std::rethrow_exception(ctx.failure);
            return ok;
        };
        ++used;
    }
    const auto mutate = [path, checked](auto fn) {
        return [path, checked, fn](const HostArguments& a) {
            return checked(a[1], fn, path(a[0]).c_str());
        };
    };
    if (auto fn = NATIVE(mg_path_mkdir)) install("mg_path_mkdir", mutate(fn));
    if (auto fn = NATIVE(mg_path_rmdir)) install("mg_path_rmdir", mutate(fn));
    if (auto fn = NATIVE(mg_path_remove)) install("mg_path_remove", mutate(fn));
    if (auto fn = NATIVE(mg_path_mkdirs))
        install("mg_path_mkdirs", [path, fn](const HostArguments& a) { return fn(path(a[0]).c_str()); });
    if (auto fn = NATIVE(mg_path_rename))
        install("mg_path_rename", [path, checked, fn](const HostArguments& a) {
            return checked(a[2], fn, path(a[0]).c_str(), path(a[1]).c_str());
        });
    if (auto fn = NATIVE(mg_path_set_times))
        install("mg_path_set_times", [path, checked, fn](const HostArguments& a) {
            return checked(a[3], fn, path(a[0]).c_str(), static_cast<i64>(a[1]), static_cast<i64>(a[2]));
        });
    if (auto fn = NATIVE(mg_path_set_writable))
        install("mg_path_set_writable", [path, checked, fn](const HostArguments& a) {
            return checked(a[2], fn, path(a[0]).c_str(), (a[1] & 0xff) != 0);
        });
    if (auto fn = NATIVE(mg_path_stat))
        install("mg_path_stat", [path, checked, fn, output](const HostArguments& a) {
            mg_stat st{};
            if (!a[1] || !checked(a[2], fn, path(a[0], true).c_str(), &st)) return false;
            output(a[1], st);
            return true;
        });
    if (auto fn = NATIVE(mg_path_volume))
        install("mg_path_volume", [path, fn](const HostArguments& a) { return fn(path(a[0], true).c_str()); });
    if (auto fn = NATIVE(mg_path_space))
        install("mg_path_space", [path, fn, output](const HostArguments& a) {
            u64 total{}, available{};
            if (!fn(path(a[0], true).c_str(), &total, &available)) return false;
            output(a[1], total);
            output(a[2], available);
            return true;
        });
    if (auto fn = NATIVE(mg_file_write_all))
        install("mg_file_write_all", [this, path, fn](const HostArguments& a) {
            if (readString(a[0]) == apk_path) return false;
            const auto target = path(a[0]);
            const auto* bytes = a[2] ? readable(a[1], a[2]) : nullptr;
            return fn(target.c_str(), bytes, a[2]);
        });
#undef NATIVE
    log("ARM64: using " + std::to_string(used) + " original Megler host bindings");
}

} // namespace megler::arm64
