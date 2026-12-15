package com.liskovsoft.smartyoutubetv2.common.utils;

import android.os.SystemClock;
import android.util.Log;
import com.liskovsoft.smartyoutubetv2.common.BuildConfig;

/**
 * Measures the video start time (from the load request to the first frame).<br/>
 * Filter: adb logcat -s STPerf
 */
public final class PerfLog {
    public static final String TAG = "STPerf";
    private static long sStartMs = -1;
    private static boolean sFirstFrameLogged;

    private PerfLog() {}

    public static void start(String videoId) {
        if (!BuildConfig.DEBUG) {
            return;
        }
        sStartMs = SystemClock.elapsedRealtime();
        sFirstFrameLogged = false;
        Log.i(TAG, "[app] load start: " + videoId);
    }

    public static void mark(String label) {
        if (!BuildConfig.DEBUG || sStartMs < 0) {
            return;
        }

        Log.i(TAG, "[app] " + label + ": +" + (SystemClock.elapsedRealtime() - sStartMs) + " ms");
    }

    public static void firstFrame() {
        if (!BuildConfig.DEBUG || sStartMs < 0 || sFirstFrameLogged) {
            return;
        }

        sFirstFrameLogged = true;
        mark("PLAYER READY (total)");
    }

    private static long sSectionStartMs = -1;

    /**
     * Section switch timing (from the menu selection to the content shown)
     */
    public static void sectionStart(String name) {
        if (!BuildConfig.DEBUG) {
            return;
        }
        sSectionStartMs = SystemClock.elapsedRealtime();
        Log.i(TAG, "[section] start: " + name);
    }

    public static void sectionMark(String label) {
        if (!BuildConfig.DEBUG || sSectionStartMs < 0) {
            return;
        }

        Log.i(TAG, "[section] " + label + ": +" + (SystemClock.elapsedRealtime() - sSectionStartMs) + " ms");
    }
}
