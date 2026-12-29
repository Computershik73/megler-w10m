#pragma once

#include "guest_imports.h"
#include "megler_arm64_runtime.h"

#include <deque>
#include <filesystem>
#include <fstream>
#include <memory>

struct mg_sock;

namespace megler::arm64 {

class GraphicsBridge;

// Host services for one translated Megler core.
class CoreBridge {
public:
    static constexpr std::string_view data_dir = "/megler-data";

    CoreBridge(GuestMemory& memory, GuestImports& imports, std::filesystem::path scratch);
    void bindNative(GuestImports& imports, megler_arm64_host_resolver resolve, GraphicsBridge* graphics);

    static constexpr std::string_view apk_path = "/megler-data/probe.apk";
    void setApk(std::filesystem::path path);
    static constexpr std::string_view splits_path = "/megler-data/apk-splits";
    static constexpr std::string_view android_path = "/megler-data/android-root";
    std::filesystem::path split_directory, android_root;
    std::string readString(Address address, std::size_t limit = 4096) const;
    std::filesystem::path readOnlyHostPath(Address address) const { return hostPath(address, true); }
    bool ready() const;
    Address thread_pointer = 0;
    void useThreadPointer(Address& pointer) { active_tp = &pointer; }
    Address& currentThreadPointer() { return *active_tp; }
    void forgetThread(Address& pointer);
    std::optional<std::pair<Address, Address>> takeThreadCleanup(Address& pointer);
    Address copyControlText(const std::string& text);
    void releaseControlText(Address address) { release(address, false); }
    using GuestCallback = std::function<void(const HostArguments&)>;
    using GuestCallbackFactory = std::function<GuestCallback(Address)>;
    GuestCallback guestCallback(Address entry) const { return make_guest_callback(entry); }
    static std::pair<Address, Address> workerTimes();
    void setGuestCallbackFactory(GuestCallbackFactory make) { make_guest_callback = std::move(make); }
    void setLogObserver(std::function<void(std::string_view)> observer) { on_log = std::move(observer); }
    void log(std::string_view message) const;
    using HostCompletion = std::function<std::optional<Address>()>;
    void setHostAwait(std::function<void(HostCompletion)> await) { await_host = std::move(await); }

private:
    struct Allocation {
        std::uint64_t size;
        bool pages;
        Address slab = 0;
    };

    struct ReadFile {
        std::ifstream stream;
        std::uint64_t size = 0;
    };

    struct ThreadLocal {
        Address guard = 0, errno_address = 0;
        Address local_time = 0;
        std::unordered_map<Address, Address> emulated;
        std::unordered_map<std::uint32_t, Address> slots;
    };

    struct CloseNativeFile { void operator()(void* file) const; };
    struct NativeFile {
        std::shared_ptr<void> handle;
        bool append;
    };

public:
    // The file tables are private to each process, but inherited entries own the same open file.
    // Guest addresses and allocator metadata refer to the caller's memory snapshot.
    class ProcessState {
        friend class CoreBridge;
        std::unordered_map<const Address*, ThreadLocal> tls;
        std::uint32_t next_slot = 0;
        std::unordered_map<std::uint32_t, Address> tls_destructors;
        std::unordered_map<Address, NativeFile> files;
        std::unordered_map<Address, GuestMemory::SharedBytes> sections;
        std::unordered_map<Address, std::shared_ptr<mg_sock>> sockets;
        std::unordered_map<std::string, std::string> environment;
        Address before_read = 0, before_write = 0;
        std::shared_ptr<std::vector<std::uint32_t>> events;
        Address next_handle = 0x70000000;
        std::unordered_map<Address, Allocation> allocations;
        struct Slab {
            std::size_t slot = 0, live = 0;
            std::deque<Address> free;
        };
        std::unordered_map<Address, Slab> slabs;
        std::unordered_map<std::size_t, std::vector<Address>> available;
        Address next = guest_heap_start;
        Address fault_handler = 0;
        bool registered_trash = false;
        std::uint32_t path_changes = 0;
        bool tested_execute = false;
    };

    ProcessState forkState(const Address& parent_tp, Address& child_tp) const;
    void swapProcessState(ProcessState& other) noexcept;

private:
    ProcessState state;
    std::vector<std::weak_ptr<std::vector<std::byte>>> section_storage;
    GuestMemory& memory;
    std::filesystem::path scratch;
    std::filesystem::path apk;
    Address* active_tp = &thread_pointer;
    GuestCallbackFactory make_guest_callback;
    // The host enumerator may remove stale rename files. Use it only for the
    // writable scratch tree. Package directories keep read-only enumeration.
    using DirectoryEntry = std::function<void(const char*, bool, const void*)>;
    using DirectoryList = std::function<bool(const char*, const DirectoryEntry&, int*)>;
    DirectoryList list_native, list_stat_native;
    std::function<void(HostCompletion)> await_host;
    std::function<void(std::string_view)> on_log;
    Address host_name = 0;
    Address cpu_profile = 0;
    Address heap_kind = 0;

    Address allocate(std::uint64_t size, bool pages, bool commit = true);
    void release(Address address, bool pages);
    Address realloc(Address address, std::uint64_t size);
    const std::byte* readable(Address address, std::uint64_t size) const;
    std::byte* writable(Address address, std::uint64_t size);
    std::filesystem::path hostPath(Address guest_path, bool read_only = false) const;
    ReadFile openRead(Address guest_path) const;
    bool readAt(ReadFile& file, Address target, Address size, Address offset);
    Address mapRead(ReadFile& file, Address offset, Address size, unsigned permissions = PF_R);
    Address guestErrno();
    void bindCrt(GuestImports& imports);
    void bindHost(GuestImports& imports);
    void bindFiles(GuestImports& imports);
    void bindNetwork(GuestImports& imports);
};

} // namespace megler::arm64
