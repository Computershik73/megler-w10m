// What the shell's decoders (CodecHost.cpp) and encoders (PictureEncoder.cpp) share: Media Foundation, started once for the process, and the
// thread a transform's calls are made on.
#pragma once

#include <windows.h>

#include <chrono>
#include <condition_variable>
#include <functional>
#include <memory>
#include <mutex>
#include <thread>

namespace megler::app::codec {

/// A delay-loaded DLL that is not there raises VcppException(ERROR_SEVERITY_ERROR,
/// ERROR_MOD_NOT_FOUND or ERROR_PROC_NOT_FOUND) at the first call into it, as in MediaHost.cpp.
/// (No C++ objects in the frames that catch it, for __try.)
inline bool missingDll(DWORD code) { return code == 0xC06D007E || code == 0xC06D007F; }

/// Media Foundation, started once for the process (MFStartup counts; this is never undone). CodecHost.cpp's.
bool started();

/// How long a transform's call may take before it is given up on: a decoder that does not return from a call of Media
/// Foundation's (the phone's HEVCVideoExtension did not, from its first sample) would otherwise hold the app's thread
/// for ever. Far longer than any call takes that returns.
constexpr std::chrono::milliseconds callLimit{8000};

/// What a piece of work threw, said in the log; for a handler of it. CodecHost.cpp's.
void workThrew() noexcept;

/// A thread in COM's multithreaded apartment that runs one piece of work at a time for whoever waits for it. A piece of
/// work that has not returned within its limit is left to the thread, which is given up on: that run and every later
/// one answer false at once, and the worker is never destroyed (its thread may yet come back to it). So what a piece of
/// work uses must outlive the caller's wait: captured by value, or shared. One that throws has run: its result is what it
/// was before it. (Thrown out of the thread, an exception is the app's end: Chrome's on an HP Elite x3, as a film of a page's
/// found no memory, 0.1.0.1045.)
class Worker {
public:
    Worker() : thread_([this] { loop(); }) {}
    ~Worker() {
        {
            std::lock_guard<std::mutex> lock(mutex_);
            quit_ = true;
        }
        wake_.notify_all();
        thread_.join();
    }
    Worker(const Worker&) = delete;
    Worker& operator=(const Worker&) = delete;

    /// Runs `work` on the thread and returns true when it has run; false when it had not after `limit`, or when an
    /// earlier run had not.
    bool run(std::function<void()> work, std::chrono::milliseconds limit = callLimit) {
        auto job = std::make_shared<Job>();
        job->work = std::move(work);
        std::unique_lock<std::mutex> lock(mutex_);
        if (stuck_) return false;
        idle_.wait(lock, [this] { return !job_ || stuck_; });
        if (stuck_) return false;
        job_ = job;
        wake_.notify_all();
        if (!done_.wait_for(lock, limit, [&job] { return job->finished; })) {
            stuck_ = true;
            idle_.notify_all();
            return false;
        }
        return true;
    }

    bool stuck() {
        std::lock_guard<std::mutex> lock(mutex_);
        return stuck_;
    }

private:
    struct Job {
        std::function<void()> work;
        bool finished = false;
    };

    void loop() {
        const HRESULT com = CoInitializeEx(nullptr, COINIT_MULTITHREADED);
        std::unique_lock<std::mutex> lock(mutex_);
        for (;;) {
            wake_.wait(lock, [this] { return quit_ || job_; });
            if (quit_ && !job_) break;
            std::shared_ptr<Job> job = job_;
            lock.unlock();
            try {
                job->work();
            } catch (...) {
                workThrew();
            }
            lock.lock();
            job->finished = true;
            job_ = nullptr;
            done_.notify_all();
            idle_.notify_one();
        }
        lock.unlock();
        if (SUCCEEDED(com)) CoUninitialize();
    }

    std::mutex mutex_;
    std::condition_variable wake_, done_, idle_;
    std::shared_ptr<Job> job_;
    bool quit_ = false, stuck_ = false;
    std::thread thread_;
};

} // namespace megler::app::codec
