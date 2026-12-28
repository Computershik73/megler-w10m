// Where Windows.Media's player plays in the stream it is given (AudioHost's MediaOut), and what follows from that: how long
// from now a block is heard, and how long the player's request for a sample may wait for the mixer's next block.
//
// The player is asked by the owner thread alone, twice a second, and between two answers it is where the last one and the time
// since put it. The mixer's thread, which everything heard waits for, does not ask: it did at each tenth block from 0.1.0.1027 on,
// and nothing says how long Media Foundation may take to answer. (Windows 11's does at once, whatever its request for a sample is
// waiting for. On a phone with 0.1.0.1029 the mixer gave 53 to 58 % of the blocks it should have in the first twenty seconds of
// BBPlayer's music, and the player got 300 samples of silence: what comes out where each ask lasts as long as a request waits,
// 150 ms and one or two times 20 more. The log says from now on how long the answers take, and what holds the mixer.)
//
// Times are in 100 ns, as Windows' TimeSpan; `now` is any clock that goes on evenly. Without a lock of its own.
#pragma once

#include <algorithm>
#include <cstdint>

namespace megler::app {

struct PlayerPlace {
    static constexpr int64_t millisecond = 10000;
    /// An answer older than this says nothing any more (the owner thread comes round twice a second).
    static constexpr int64_t kept = 3000 * millisecond;
    /// What the player is to have left to play when a request that waited for the mixer is given silence after all.
    static constexpr int64_t spare = 120 * millisecond;

    int64_t place = -1; // -1: it does not play, or has not said
    int64_t at = 0;

    void said(int64_t position, int64_t now) {
        place = position < 0 ? -1 : position;
        at = now;
    }
    void unknown() { place = -1; }

    /// Where it plays now, or -1.
    int64_t now(int64_t t) const { return place < 0 || t < at || t - at > kept ? -1 : place + (t - at); }

    /// How much it has still to play of a stream given up to `given`; -1: not known, or it is past that (it ran dry, and stands).
    int64_t left(int64_t t, int64_t given) const {
        const int64_t p = now(t);
        return p < 0 || p > given ? -1 : given - p;
    }

    /// Until when a request that found nothing queued waits for the mixer's next block, before it is given silence: `after` from
    /// now at the least; `quiet` after the mixer's last block (`lastBlock`, 0: none yet), a mixer at work being only late; and for
    /// as long as the player has more than `spare` to play, as nobody hears that wait.
    int64_t waitUntil(int64_t t, int64_t given, int64_t lastBlock, int64_t after, int64_t quiet) const {
        int64_t until = t + after;
        if (lastBlock) until = std::max(until, lastBlock + quiet);
        const int64_t l = left(t, given);
        if (lastBlock && l > spare) until = std::max(until, t + l - spare);
        return until;
    }
};

} // namespace megler::app
