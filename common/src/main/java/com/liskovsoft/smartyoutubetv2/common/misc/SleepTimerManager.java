package com.liskovsoft.smartyoutubetv2.common.misc;

import android.os.SystemClock;

/**
 * Quick Sleep Timer for YouTube Music & Video playback:
 * supports Off, End of current track, or fixed countdown (15 / 30 / 45 / 60 min).
 */
public final class SleepTimerManager {
    public static final int MODE_OFF = 0;
    public static final int MODE_END_OF_TRACK = 1;
    public static final int MODE_COUNTDOWN = 2;

    private static volatile int sMode = MODE_OFF;
    private static volatile long sTargetElapsedMs = 0L;

    private SleepTimerManager() {
    }

    public static synchronized void cancel() {
        sMode = MODE_OFF;
        sTargetElapsedMs = 0L;
    }

    public static synchronized void setEndOfTrack() {
        sMode = MODE_END_OF_TRACK;
        sTargetElapsedMs = 0L;
    }

    public static synchronized void setMinutes(int minutes) {
        if (minutes <= 0) {
            cancel();
            return;
        }
        sMode = MODE_COUNTDOWN;
        sTargetElapsedMs = SystemClock.elapsedRealtime() + minutes * 60_000L;
    }

    public static int getMode() {
        return sMode;
    }

    public static boolean isActive() {
        return sMode != MODE_OFF;
    }

    public static boolean isEndOfTrack() {
        return sMode == MODE_END_OF_TRACK;
    }

    /**
     * Returns true once when an End-of-Track timer should stop playback, and clears it.
     */
    public static synchronized boolean consumeEndOfTrack() {
        if (sMode == MODE_END_OF_TRACK) {
            sMode = MODE_OFF;
            sTargetElapsedMs = 0L;
            return true;
        }
        return false;
    }

    /**
     * Returns true once when a countdown timer has expired, and clears it.
     */
    public static synchronized boolean consumeIfExpired() {
        if (sMode == MODE_COUNTDOWN && sTargetElapsedMs > 0L && SystemClock.elapsedRealtime() >= sTargetElapsedMs) {
            sMode = MODE_OFF;
            sTargetElapsedMs = 0L;
            return true;
        }
        return false;
    }

    /**
     * Remaining whole minutes (rounded up) when in countdown mode, else 0.
     */
    public static int getRemainingMinutes() {
        if (sMode != MODE_COUNTDOWN || sTargetElapsedMs <= 0L) {
            return 0;
        }
        long remMs = sTargetElapsedMs - SystemClock.elapsedRealtime();
        if (remMs <= 0L) {
            return 0;
        }
        return (int) Math.max(1L, (remMs + 59_999L) / 60_000L);
    }
}
