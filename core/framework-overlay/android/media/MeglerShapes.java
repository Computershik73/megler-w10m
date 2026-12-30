/*
 * The shapes of a volume are Android's VolumeHandler and VolumeShaper and its Interpolator (frameworks/av, include/media/VolumeShaper.h and Interpolator.h):
 * Copyright 2017 The Android Open Source Project, licensed under the Apache License, Version 2.0.
 */
package android.media;

import java.util.ArrayList;

/**
 * The volume shapers of one player: curves its volume goes along while it plays (a fade, a duck), what they make together handed to the player. Android's mixer works them out
 * as it mixes; here a thread does, every ten milliseconds, for as long as one of them moves.
 */
final class MeglerShapes extends PlayerBase {
    /** The player whose volume it is. */
    interface Sound {
        boolean playing();
        /** How much of it has been played, in units of 1 / rate() of a second: what a curve of the media's own time goes by. */
        long played();
        double rate();
        /** What the shapes make of the volume together, 0 to 1. */
        void shaped(float volume);
    }

    private static final int SYSTEM_IDS = 16, MOST = 16, BAD_VALUE = -22, INVALID_OPERATION = -38;

    private static final class Shape {
        final int id;
        final float[] times, volumes;
        final int options, type;
        final double ms;
        VolumeShaper.Operation op = new VolumeShaper.Operation.Builder().build();
        boolean started;
        double offset, scale;           // from its clock to 0..1
        float volume = 1, x, delayX;

        Shape(int id, VolumeShaper.Configuration c, float[] volumes) {
            this.id = id;
            this.times = c.getTimes().clone();
            this.volumes = volumes;
            options = c.getOptionFlags();
            type = c.getInterpolatorType();
            ms = c.getDuration();
        }
        boolean clock() { return (options & VolumeShaper.Configuration.OPTION_FLAG_CLOCK_TIME) != 0; }
        boolean is(int flag) { return (op.getFlags() & flag) != 0; }
        double now(Sound s) { return clock() ? System.nanoTime() / 1000 : s.played(); }
        double at(double now) { return scale * (now - offset); }

        float volumeAt(float at) {
            final float y = curve(times, volumes, type, at);
            return (options & VolumeShaper.Configuration.OPTION_FLAG_VOLUME_IN_DBFS) != 0 ? (float) Math.pow(10, y / 10) : y;
        }
        /** Its volume now; whether it still moves is `moves`. */
        float volume(Sound s) {
            if (is(VolumeShaper.Operation.FLAG_DEFER)) { moves = false; return volumeAt(delayX); }
            final double now = now(s);
            if (!started) {
                scale = Math.max(1 / (ms * 0.001 * (clock() ? 1000000 : s.rate())), 1.0 / Long.MAX_VALUE);
                offset = now - (is(VolumeShaper.Operation.FLAG_REVERSE) ? 1 - delayX : delayX) / scale;
                started = true;
            }
            double a = at(now);
            if (is(VolumeShaper.Operation.FLAG_REVERSE)) a = 1 - a;
            moves = is(VolumeShaper.Operation.FLAG_REVERSE) ? a >= 0 : a <= 1;
            x = (float) Math.max(0, Math.min(1, a));
            return volume = volumeAt(x);
        }
        boolean moves;
    }

    private final Sound mSound;
    private final ArrayList<Shape> mShapes = new ArrayList<>(2);
    private int mIds = SYSTEM_IDS;
    private float mTold = 1;

    MeglerShapes(Sound sound) { mSound = sound; }

    /** What the curve is at x, 0 to 1: Android's four ways between its points. */
    static float curve(float[] xs, float[] ys, int type, float x) {
        int high = 0;
        while (high < xs.length && xs[high] < x) high++;
        if (high == xs.length) return ys[high - 1];
        if (high == 0) return ys[0];
        final int low = high - 1;
        if (type == VolumeShaper.Configuration.INTERPOLATOR_TYPE_STEP) return xs[high] == x ? ys[high] : ys[low];
        final float interval = xs[high] - xs[low];
        if (type == VolumeShaper.Configuration.INTERPOLATOR_TYPE_LINEAR) return ((xs[high] - x) * ys[low] + (x - xs[low]) * ys[high]) / interval;
        final boolean before = low > 0, after = high + 1 < xs.length;
        float m0, m1;
        if (type == VolumeShaper.Configuration.INTERPOLATOR_TYPE_CUBIC_MONOTONIC) {
            final float sec = (ys[high] - ys[low]) / interval;
            final float sec0 = before ? (ys[low] - ys[low - 1]) / (xs[low] - xs[low - 1]) : 0, sec1 = after ? (ys[high + 1] - ys[high]) / (xs[high + 1] - xs[high]) : 0;
            m0 = within(within((sec0 + sec) * 0.5f, 3 * sec), 3 * sec0);
            m1 = within(within((sec1 + sec) * 0.5f, 3 * sec), 3 * sec1);
        } else {
            m0 = before ? (ys[high] - ys[low - 1]) / (xs[high] - xs[low - 1]) : 0;
            m1 = after ? (ys[high + 1] - ys[low]) / (xs[high + 1] - xs[low]) : 0;
        }
        m0 *= interval;
        m1 *= interval;
        final float t = (x - xs[low]) / interval, dy = ys[high] - ys[low];
        return ys[low] + m0 * t + (3 * dy - 2 * m0 - m1 + (m0 + m1 - 2 * dy) * t) * t * t;
    }
    private static float within(float slope, float most) { return most > 0 ? Math.max(Math.min(slope, most), 0) : Math.min(Math.max(slope, most), 0); }

    private Shape find(int id) { for (Shape s : mShapes) if (s.id == id) return s; return null; }

    @Override int playerApplyVolumeShaper(VolumeShaper.Configuration c, VolumeShaper.Operation op) {
        if (c == null || op == null) return BAD_VALUE;
        int id = c.getId();
        synchronized (this) {
            if (mClosed) return INVALID_OPERATION;
            if (c.getType() == VolumeShaper.Configuration.TYPE_SCALE) {
                if (id == -1) do id = mIds = mIds == Integer.MAX_VALUE ? SYSTEM_IDS : mIds + 1; while (find(id) != null);
                float[] volumes = c.getVolumes().clone();
                final Shape replaced = op.getReplaceId() >= 0 ? find(op.getReplaceId()) : null;
                if (replaced != null) {
                    // (A join begins where the replaced one was: the new curve is stretched so that its first point is there.)
                    if ((op.getFlags() & VolumeShaper.Operation.FLAG_JOIN) != 0)
                        volumes = new VolumeShaper.Configuration.Builder(c).scaleToStartVolume(replaced.started ? replaced.volume : replaced.volumeAt(replaced.delayX)).build().getVolumes().clone();
                    mShapes.remove(replaced);
                }
                Shape s = find(id);
                if (s != null && (op.getFlags() & VolumeShaper.Operation.FLAG_CREATE_IF_NEEDED) == 0) { mShapes.remove(s); s = null; }
                if (s == null) {
                    if (mShapes.size() >= MOST) return INVALID_OPERATION;
                    mShapes.add(new Shape(id, c, volumes));
                }
            }
            final Shape s = find(id);
            if (s == null) return INVALID_OPERATION;
            if ((op.getFlags() & VolumeShaper.Operation.FLAG_TERMINATE) != 0) {
                mShapes.remove(s);
            } else {
                final boolean back = (op.getFlags() & VolumeShaper.Operation.FLAG_REVERSE) != 0;
                if (back != s.is(VolumeShaper.Operation.FLAG_REVERSE) && s.started) {
                    // Turned round where it is.
                    final double at = s.at(s.now(mSound));
                    s.offset += (at - Math.max(0, 1 - at)) / s.scale;
                }
                final float to = op.getXOffset();
                if (!Float.isNaN(to)) {
                    if (s.started) s.offset += (s.at(s.now(mSound)) - (back ? 1 - to : to)) / s.scale;
                    else s.delayX = Math.max(0, Math.min(1, to));
                }
                s.op = op;
            }
        }
        go();
        return id;
    }

    @Override VolumeShaper.State playerGetVolumeShaperState(int id) {
        tick();
        synchronized (this) {
            final Shape s = find(id);
            return s == null ? null : s.started ? new VolumeShaper.State(s.volume, s.x) : new VolumeShaper.State(s.volumeAt(s.delayX), s.delayX);
        }
    }

    /** The player plays from now on, or a shape is another: they are worked out now, and by the clock while one moves. */
    void go() {
        if (!tick()) return;
        synchronized (sMoving) {
            if (!sMoving.contains(this)) sMoving.add(this);
            if (sClock == null) {
                sClock = new Thread(MeglerShapes::clock, "volume shapes");
                sClock.setDaemon(true);
                sClock.start();
            }
            sMoving.notifyAll();
        }
    }

    /** Let go of with their player. */
    void close() { synchronized (this) { mShapes.clear(); mClosed = true; } }
    private boolean mClosed;

    /** What they make of the volume now, told where it is another; whether one of them moves. (Those of a player that does not play stand where they are.) */
    private boolean tick() {
        final float volume;
        boolean moves = false;
        synchronized (this) {
            float v = 1;
            final boolean playing = mSound.playing();
            for (Shape s : mShapes) {
                if (playing) v *= s.volume(mSound);
                else v *= s.started ? s.volume : s.volumeAt(s.delayX);
                moves |= playing && s.moves;
            }
            volume = v;
            if (volume == mTold) return moves;
            mTold = volume;
        }
        mSound.shaped(volume);
        return moves;
    }

    private static final ArrayList<MeglerShapes> sMoving = new ArrayList<>();
    private static Thread sClock;
    private static void clock() {
        final ArrayList<MeglerShapes> now = new ArrayList<>();
        while (true) {
            synchronized (sMoving) {
                try { while (sMoving.isEmpty()) sMoving.wait(); } catch (InterruptedException e) {}
                now.clear();
                now.addAll(sMoving);
            }
            for (int i = 0; i < now.size(); i++) {
                final MeglerShapes s = now.get(i);
                if (!s.tick()) synchronized (sMoving) { if (!s.tick()) sMoving.remove(s); }
            }
            try { Thread.sleep(10); } catch (InterruptedException e) {}
        }
    }
}
