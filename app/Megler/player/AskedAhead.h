// An answer of Windows' asked for before anyone wants it. Most apps ask a few things as they start, on their main thread, that
// Windows is slow to say: whether the app's notifications are shown, whether it may have the location (0.05 to 0.2 s each on an
// HP Elite x3, the first time). An app's own package asks them on a thread of its own from the moment it starts (App.cpp).
#pragma once

#include <chrono>
#include <future>
#include <memory>
#include <mutex>
#include <optional>
#include <utility>

namespace megler::app {

template <class T>
class AskedAhead {
public:
    /// `ask` called here, on the caller's thread; whoever takes the answer meanwhile waits for it.
    template <class F>
    void ask(F&& ask) {
        const auto answer = std::make_shared<std::promise<T>>();
        {
            std::lock_guard<std::mutex> lock(mutex_);
            answer_ = answer->get_future();
            at_ = std::chrono::steady_clock::now();
        }
        try {
            answer->set_value(ask());
        } catch (...) {
            answer->set_exception(std::current_exception());
        }
    }

    /// Forgets any answer asked ahead: wherever it may have become another (the window out of sight or not in front, a question of Windows' answered).
    void clear() {
        std::lock_guard<std::mutex> lock(mutex_);
        answer_ = {};
    }

    /// The answer, once, to the first who asks for it; none to anyone after, nor sixty seconds after it was asked for (a heavy
    /// app on a weak phone may not reach Application.onCreate for 15 to 25 seconds, and leaving the foreground clears it), nor
    /// where Windows would not say: those ask Windows.
    std::optional<T> take() {
        std::future<T> answer;
        {
            std::lock_guard<std::mutex> lock(mutex_);
            answer = std::move(answer_);
            answer_ = {};
            if (!answer.valid() || std::chrono::steady_clock::now() - at_ > std::chrono::seconds(60)) return std::nullopt;
        }
        try {
            return answer.get();
        } catch (...) {
            return std::nullopt;
        }
    }

private:
    std::mutex mutex_;
    std::future<T> answer_;
    std::chrono::steady_clock::time_point at_{};
};

} // namespace megler::app
