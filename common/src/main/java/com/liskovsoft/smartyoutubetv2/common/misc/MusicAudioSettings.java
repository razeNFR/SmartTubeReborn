package com.liskovsoft.smartyoutubetv2.common.misc;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.Nullable;

import com.liskovsoft.sharedutils.prefs.GlobalPreferences;

import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Persistent Music-only Audio Effects settings (LiMusic-inspired):
 * - Track-level Loudness Normalizer (global ON/OFF for all music tracks)
 * - 10-band Graphic Equalizer (31 Hz .. 16 kHz, -12 dB .. +12 dB) with presets
 *
 * Also publishes a lightweight thread-safe snapshot consumed in real time by
 * {@code MusicAudioProcessor} on the ExoPlayer audio rendering thread.
 */
public final class MusicAudioSettings {
    private static final String PREFS_NAME = "music_audio_effects_prefs";
    private static final String KEY_NORMALIZER_ENABLED = "normalizer_enabled";
    private static final String KEY_EQ_ENABLED = "eq_enabled";
    private static final String KEY_EQ_PRESET = "eq_preset";
    private static final String KEY_EQ_BANDS = "eq_bands";

    public static final int BAND_COUNT = 10;
    public static final float MIN_GAIN_DB = -12f;
    public static final float MAX_GAIN_DB = 12f;

    public static final float[] BAND_FREQUENCIES_HZ = {
            31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f
    };

    public static final String[] BAND_LABELS = {
            "31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k"
    };

    public static final int PRESET_FLAT = 0;
    public static final int PRESET_BASS = 1;
    public static final int PRESET_POP = 2;
    public static final int PRESET_ROCK = 3;
    public static final int PRESET_ELECTRONIC = 4;
    public static final int PRESET_HIPHOP = 5;
    public static final int PRESET_ACOUSTIC = 6;
    public static final int PRESET_VOCAL = 7;
    public static final int PRESET_CUSTOM = 8;
    public static final int PRESET_COUNT = 9;

    public static final float[][] PRESET_GAINS_DB = {
            { 0f,  0f,  0f,  0f,  0f,  0f,  0f,  0f,  0f,  0f}, // 0: Flat
            { 6f,  5f,  4f,  2f,  0f,  0f,  0f,  0f,  1f,  1f}, // 1: Bass Boost
            {-1f,  1f,  3f,  4f,  3f,  0f, -1f,  1f,  2f,  2f}, // 2: Pop
            { 4f,  3f,  1f, -1f, -2f,  0f,  2f,  4f,  5f,  4f}, // 3: Rock
            { 5f,  4f,  2f,  0f, -1f,  1f,  2f,  3f,  4f,  5f}, // 4: Electronic
            { 5f,  4f,  2f,  3f, -1f, -1f,  1f,  0f,  2f,  3f}, // 5: Hip-Hop
            { 2f,  2f,  1f,  1f,  2f,  1f,  2f,  3f,  2f,  1f}, // 6: Acoustic
            {-2f, -2f, -1f,  1f,  4f,  5f,  4f,  2f,  0f, -1f}, // 7: Vocal
            { 0f,  0f,  0f,  0f,  0f,  0f,  0f,  0f,  0f,  0f}  // 8: Custom
    };

    private static final AtomicInteger sRevision = new AtomicInteger(1);
    private static volatile boolean sInitialized = false;
    private static volatile boolean sNormalizerEnabled = true;
    private static volatile boolean sEqEnabled = false;
    private static volatile int sEqPreset = PRESET_FLAT;
    private static volatile float[] sEqGainsDb = new float[BAND_COUNT];

    // Live track state (automatically bypassed whenever not playing music)
    private static volatile boolean sMusicModeActive = false;
    private static volatile float sCurrentTrackLoudnessDb = 0f;

    private MusicAudioSettings() {
    }

    public static void ensureLoaded(@Nullable Context context) {
        if (sInitialized) {
            return;
        }
        SharedPreferences prefs = getPrefs(context);
        if (prefs == null) {
            return;
        }
        synchronized (MusicAudioSettings.class) {
            if (sInitialized) {
                return;
            }
            sNormalizerEnabled = prefs.getBoolean(KEY_NORMALIZER_ENABLED, true);
            sEqEnabled = prefs.getBoolean(KEY_EQ_ENABLED, false);
            int preset = prefs.getInt(KEY_EQ_PRESET, PRESET_FLAT);
            if (preset < 0 || preset >= PRESET_COUNT) {
                preset = PRESET_FLAT;
            }
            sEqPreset = preset;

            float[] parsed = new float[BAND_COUNT];
            String savedBands = prefs.getString(KEY_EQ_BANDS, null);
            if (savedBands != null && !savedBands.isEmpty()) {
                String[] parts = savedBands.split(",");
                for (int i = 0; i < BAND_COUNT && i < parts.length; i++) {
                    try {
                        parsed[i] = clampGain(Float.parseFloat(parts[i].trim()));
                    } catch (NumberFormatException ignored) {
                        parsed[i] = 0f;
                    }
                }
            } else if (preset < PRESET_CUSTOM) {
                System.arraycopy(PRESET_GAINS_DB[preset], 0, parsed, 0, BAND_COUNT);
            }
            sEqGainsDb = parsed;
            sInitialized = true;
            sRevision.incrementAndGet();
        }
    }

    @Nullable
    private static SharedPreferences getPrefs(@Nullable Context context) {
        Context app = context != null ? context.getApplicationContext() : GlobalPreferences.context();
        if (app == null) {
            app = context;
        }
        return app != null ? app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) : null;
    }

    public static int getRevision() {
        return sRevision.get();
    }

    public static boolean isNormalizerEnabled(@Nullable Context context) {
        ensureLoaded(context);
        return sNormalizerEnabled;
    }

    public static void setNormalizerEnabled(@Nullable Context context, boolean enabled) {
        ensureLoaded(context);
        sNormalizerEnabled = enabled;
        SharedPreferences prefs = getPrefs(context);
        if (prefs != null) {
            prefs.edit().putBoolean(KEY_NORMALIZER_ENABLED, enabled).apply();
        }
        sRevision.incrementAndGet();
    }

    public static boolean isEqualizerEnabled(@Nullable Context context) {
        ensureLoaded(context);
        return sEqEnabled;
    }

    public static void setEqualizerEnabled(@Nullable Context context, boolean enabled) {
        ensureLoaded(context);
        sEqEnabled = enabled;
        SharedPreferences prefs = getPrefs(context);
        if (prefs != null) {
            prefs.edit().putBoolean(KEY_EQ_ENABLED, enabled).apply();
        }
        sRevision.incrementAndGet();
    }

    public static int getEqPreset(@Nullable Context context) {
        ensureLoaded(context);
        return sEqPreset;
    }

    public static void setEqPreset(@Nullable Context context, int preset) {
        ensureLoaded(context);
        if (preset < 0 || preset >= PRESET_COUNT) {
            preset = PRESET_FLAT;
        }
        sEqPreset = preset;
        float[] next = new float[BAND_COUNT];
        if (preset < PRESET_CUSTOM) {
            System.arraycopy(PRESET_GAINS_DB[preset], 0, next, 0, BAND_COUNT);
            sEqGainsDb = next;
        }
        // Selecting a non-flat preset automatically enables the equalizer for immediate feedback
        if (preset != PRESET_FLAT && preset != PRESET_CUSTOM && !sEqEnabled) {
            sEqEnabled = true;
        }
        persistEq(context);
        sRevision.incrementAndGet();
    }

    public static float[] getEqBandGainsDb(@Nullable Context context) {
        ensureLoaded(context);
        float[] cur = sEqGainsDb;
        return Arrays.copyOf(cur, BAND_COUNT);
    }

    public static float getEqBandGainDb(@Nullable Context context, int bandIndex) {
        ensureLoaded(context);
        if (bandIndex < 0 || bandIndex >= BAND_COUNT) {
            return 0f;
        }
        return sEqGainsDb[bandIndex];
    }

    public static void setEqBandGainDb(@Nullable Context context, int bandIndex, float gainDb) {
        ensureLoaded(context);
        if (bandIndex < 0 || bandIndex >= BAND_COUNT) {
            return;
        }
        float clamped = clampGain(Math.round(gainDb * 2f) / 2f);
        float[] next = Arrays.copyOf(sEqGainsDb, BAND_COUNT);
        next[bandIndex] = clamped;
        sEqGainsDb = next;
        sEqPreset = PRESET_CUSTOM;
        if (!sEqEnabled) {
            sEqEnabled = true;
        }
        persistEq(context);
        sRevision.incrementAndGet();
    }

    public static void resetEqualizer(@Nullable Context context) {
        ensureLoaded(context);
        sEqPreset = PRESET_FLAT;
        sEqGainsDb = new float[BAND_COUNT];
        persistEq(context);
        sRevision.incrementAndGet();
    }

    private static void persistEq(@Nullable Context context) {
        SharedPreferences prefs = getPrefs(context);
        if (prefs == null) {
            return;
        }
        float[] bands = sEqGainsDb;
        StringBuilder sb = new StringBuilder(64);
        for (int i = 0; i < BAND_COUNT; i++) {
            if (i > 0) sb.append(',');
            sb.append(String.format(Locale.US, "%.1f", bands[i]));
        }
        prefs.edit()
                .putBoolean(KEY_EQ_ENABLED, sEqEnabled)
                .putInt(KEY_EQ_PRESET, sEqPreset)
                .putString(KEY_EQ_BANDS, sb.toString())
                .apply();
    }

    /**
     * Updates the live playback state for {@code MusicAudioProcessor}.
     * When {@code isMusic} is false, all music DSP (normalizer + equalizer) is completely bypassed.
     */
    public static void setActiveTrack(@Nullable Context context, boolean isMusic, float loudnessDb) {
        ensureLoaded(context);
        float safeLoudness = (Float.isNaN(loudnessDb) || Float.isInfinite(loudnessDb)) ? 0f : loudnessDb;
        if (sMusicModeActive != isMusic || Math.abs(sCurrentTrackLoudnessDb - safeLoudness) > 0.01f) {
            sMusicModeActive = isMusic;
            sCurrentTrackLoudnessDb = isMusic ? safeLoudness : 0f;
            sRevision.incrementAndGet();
        }
    }

    public static void clearActiveTrack() {
        if (sMusicModeActive || sCurrentTrackLoudnessDb != 0f) {
            sMusicModeActive = false;
            sCurrentTrackLoudnessDb = 0f;
            sRevision.incrementAndGet();
        }
    }

    public static boolean isMusicModeActive() {
        return sMusicModeActive;
    }

    public static float getCurrentTrackLoudnessDb() {
        return sCurrentTrackLoudnessDb;
    }

    /**
     * Computes the dB normalization adjustment applied to the current music track
     * relative to YouTube Music's -14 LUFS baseline (clamped to [-12 dB, +9 dB]).
     */
    public static float getEffectiveNormalizerAdjustDb() {
        float loudness = sCurrentTrackLoudnessDb;
        if (Math.abs(loudness) < 0.25f) {
            return 0f;
        }
        float adjust = -loudness;
        return Math.max(-12f, Math.min(9f, adjust));
    }

    /**
     * Copies current DSP parameters into caller-supplied arrays without heap allocations
     * on the hot audio rendering thread.
     */
    public static void copyDspState(float[] outGainsDb) {
        float[] cur = sEqGainsDb;
        if (outGainsDb != null && outGainsDb.length >= BAND_COUNT) {
            System.arraycopy(cur, 0, outGainsDb, 0, BAND_COUNT);
        }
    }

    public static boolean isNormalizerActiveNow() {
        return sMusicModeActive && sNormalizerEnabled;
    }

    public static boolean isEqualizerActiveNow() {
        return sMusicModeActive && sEqEnabled;
    }

    private static float clampGain(float db) {
        return Math.max(MIN_GAIN_DB, Math.min(MAX_GAIN_DB, db));
    }
}
