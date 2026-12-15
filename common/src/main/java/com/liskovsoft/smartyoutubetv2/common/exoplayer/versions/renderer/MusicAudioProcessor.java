package com.liskovsoft.smartyoutubetv2.common.exoplayer.versions.renderer;

import android.content.Context;

import androidx.annotation.Nullable;

import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.audio.BaseAudioProcessor;
import com.liskovsoft.smartyoutubetv2.common.misc.MusicAudioSettings;

import java.nio.ByteBuffer;

/**
 * Real-time PCM AudioProcessor for YouTube Music playback on Android TV / Shield:
 * 1. Track-level Loudness Normalizer (attenuates loud tracks & gently lifts quiet tracks toward -14 LUFS).
 * 2. 10-band Peaking Biquad Equalizer (31 Hz .. 16 kHz) with automatic anti-clipping headroom
 *    and C1-smooth soft-clipping limiter above 0.90 full scale.
 *
 * Strictly music-only: completely bypassed (bit-exact passthrough copy) whenever non-music video
 * is playing or when both normalizer and equalizer are off/flat.
 * Zero heap allocations inside {@link #queueInput(ByteBuffer)}.
 */
public final class MusicAudioProcessor extends BaseAudioProcessor {
    private static final int BAND_COUNT = MusicAudioSettings.BAND_COUNT;
    private static final int MAX_CHANNELS = 8;
    private static final double PEAKING_Q = 1.41;
    private static final double SOFT_CLIP_KNEE = 0.90;
    private static final double SOFT_CLIP_HEADROOM = 1.0 - SOFT_CLIP_KNEE; // 0.10
    private static final double INV_32768 = 1.0 / 32768.0;

    private final Context mAppContext;
    private boolean mSupported = false;
    private int mLastRevision = -1;

    // Cached parameters refreshed only when MusicAudioSettings.getRevision() changes
    private final float[] mGainsDb = new float[BAND_COUNT];
    private final boolean[] mBandActive = new boolean[BAND_COUNT];
    private boolean mAnyBandActive = false;
    private double mTargetLinearGain = 1.0;
    private double mCurrentLinearGain = 1.0;
    private boolean mSnapGainOnNextBuffer = true;

    // Double-precision Direct Form II Transposed biquad coefficients (noise-free at 31 Hz / 48 kHz)
    private final double[] mB0 = new double[BAND_COUNT];
    private final double[] mB1 = new double[BAND_COUNT];
    private final double[] mB2 = new double[BAND_COUNT];
    private final double[] mA1 = new double[BAND_COUNT];
    private final double[] mA2 = new double[BAND_COUNT];

    // Delay states [band * MAX_CHANNELS + channel]
    private final double[] mZ1 = new double[BAND_COUNT * MAX_CHANNELS];
    private final double[] mZ2 = new double[BAND_COUNT * MAX_CHANNELS];

    public MusicAudioProcessor(@Nullable Context context) {
        mAppContext = context != null ? context.getApplicationContext() : null;
        MusicAudioSettings.ensureLoaded(mAppContext);
    }

    @Override
    public boolean configure(int sampleRateHz, int channelCount, @C.PcmEncoding int encoding) {
        boolean supported = encoding == C.ENCODING_PCM_16BIT
                && sampleRateHz > 0
                && channelCount > 0
                && channelCount <= MAX_CHANNELS;
        boolean changed = setInputFormat(sampleRateHz, channelCount, encoding) || (mSupported != supported);
        mSupported = supported;
        if (mSupported) {
            mLastRevision = -1; // force coefficient refresh for new sampleRateHz
            refreshParametersIfNeeded();
            clearFilterStates();
            mSnapGainOnNextBuffer = true;
        }
        return changed;
    }

    @Override
    public boolean isActive() {
        return mSupported && super.isActive();
    }

    @Override
    protected void onFlush() {
        clearFilterStates();
        mSnapGainOnNextBuffer = true;
    }

    @Override
    protected void onReset() {
        clearFilterStates();
        mSupported = false;
        mLastRevision = -1;
        mCurrentLinearGain = 1.0;
        mTargetLinearGain = 1.0;
        mSnapGainOnNextBuffer = true;
    }

    private void clearFilterStates() {
        for (int i = 0; i < mZ1.length; i++) {
            mZ1[i] = 0.0;
            mZ2[i] = 0.0;
        }
    }

    private void refreshParametersIfNeeded() {
        int rev = MusicAudioSettings.getRevision();
        if (rev == mLastRevision) {
            return;
        }
        mLastRevision = rev;

        if (!MusicAudioSettings.isMusicModeActive()) {
            if (mAnyBandActive) {
                clearFilterStates();
            }
            mAnyBandActive = false;
            for (int b = 0; b < BAND_COUNT; b++) {
                mBandActive[b] = false;
            }
            mTargetLinearGain = 1.0;
            return;
        }

        // 1. Track-level Loudness Normalizer gain
        double normDb = 0.0;
        if (MusicAudioSettings.isNormalizerActiveNow()) {
            normDb = MusicAudioSettings.getEffectiveNormalizerAdjustDb();
        }

        // 2. 10-band Peaking EQ coefficients + automatic anti-clipping headroom
        boolean eqOn = MusicAudioSettings.isEqualizerActiveNow();
        boolean anyActive = false;
        double maxPositiveBoostDb = 0.0;
        if (eqOn) {
            MusicAudioSettings.copyDspState(mGainsDb);
            double nyquistLimit = sampleRateHz * 0.45;
            for (int b = 0; b < BAND_COUNT; b++) {
                float gainDb = mGainsDb[b];
                double fc = MusicAudioSettings.BAND_FREQUENCIES_HZ[b];
                if (Math.abs(gainDb) < 0.05f || fc >= nyquistLimit || sampleRateHz <= 0) {
                    mBandActive[b] = false;
                    continue;
                }
                if (gainDb > maxPositiveBoostDb) {
                    maxPositiveBoostDb = gainDb;
                }
                computePeakingBiquad(b, fc, sampleRateHz, gainDb);
                mBandActive[b] = true;
                anyActive = true;
            }
        } else {
            for (int b = 0; b < BAND_COUNT; b++) {
                mBandActive[b] = false;
            }
        }

        // Gentle automatic pre-amp compensation when user boosts EQ bands to prevent distortion/pumping
        double eqPreAmpDb = maxPositiveBoostDb > 0.0 ? -Math.min(9.0, maxPositiveBoostDb * 0.55) : 0.0;
        double totalGainDb = normDb + eqPreAmpDb;
        mTargetLinearGain = Math.abs(totalGainDb) < 0.02 ? 1.0 : Math.pow(10.0, totalGainDb / 20.0);

        if (!anyActive && mAnyBandActive) {
            clearFilterStates();
        }
        mAnyBandActive = anyActive;
    }

    private void computePeakingBiquad(int band, double fc, int sampleRate, double gainDb) {
        double a = Math.pow(10.0, gainDb / 40.0);
        double w0 = 2.0 * Math.PI * fc / sampleRate;
        double cosW0 = Math.cos(w0);
        double sinW0 = Math.sin(w0);
        double alpha = sinW0 / (2.0 * PEAKING_Q);

        double b0 = 1.0 + alpha * a;
        double b1 = -2.0 * cosW0;
        double b2 = 1.0 - alpha * a;
        double a0 = 1.0 + alpha / a;
        double a1 = -2.0 * cosW0;
        double a2 = 1.0 - alpha / a;

        double invA0 = 1.0 / a0;
        mB0[band] = b0 * invA0;
        mB1[band] = b1 * invA0;
        mB2[band] = b2 * invA0;
        mA1[band] = a1 * invA0;
        mA2[band] = a2 * invA0;
    }

    @Override
    public void queueInput(ByteBuffer inputBuffer) {
        int remaining = inputBuffer.remaining();
        if (remaining == 0) {
            return;
        }

        refreshParametersIfNeeded();

        if (mSnapGainOnNextBuffer) {
            mCurrentLinearGain = mTargetLinearGain;
            mSnapGainOnNextBuffer = false;
        }

        boolean gainUnity = Math.abs(mTargetLinearGain - 1.0) < 0.001 && Math.abs(mCurrentLinearGain - 1.0) < 0.001;
        ByteBuffer out = replaceOutputBuffer(remaining);

        // Zero-DSP bit-exact passthrough fast path for non-music videos or neutral settings
        if (!mAnyBandActive && gainUnity) {
            out.put(inputBuffer);
            out.flip();
            return;
        }

        int channels = channelCount;
        int frameBytes = channels * 2;
        int frameCount = remaining / frameBytes;

        // Smooth ~13ms per-frame gain ramp to eliminate clicks/pops when toggling Normalizer or EQ live
        double gain = mCurrentLinearGain;
        double targetGain = mTargetLinearGain;
        int rampFrames = Math.max(1, Math.min(frameCount, sampleRateHz / 75));
        double gainStep = Math.abs(targetGain - gain) > 1e-6 ? (targetGain - gain) / rampFrames : 0.0;
        int rampRemaining = gainStep != 0.0 ? rampFrames : 0;

        boolean applyEq = mAnyBandActive;
        int pos = inputBuffer.position();

        for (int f = 0; f < frameCount; f++) {
            if (rampRemaining > 0) {
                gain += gainStep;
                rampRemaining--;
                if (rampRemaining == 0) {
                    gain = targetGain;
                }
            }

            for (int ch = 0; ch < channels; ch++) {
                short sample = inputBuffer.getShort(pos);
                pos += 2;

                double x = sample * INV_32768 * gain;

                if (applyEq) {
                    for (int b = 0; b < BAND_COUNT; b++) {
                        if (!mBandActive[b]) {
                            continue;
                        }
                        int idx = b * MAX_CHANNELS + ch;
                        double z1 = mZ1[idx];
                        double z2 = mZ2[idx];
                        double y = mB0[b] * x + z1;
                        mZ1[idx] = mB1[b] * x - mA1[b] * y + z2;
                        mZ2[idx] = mB2[b] * x - mA2[b] * y;
                        x = y;
                    }
                }

                // Smooth C1 soft-clipper above 0.90 FS (linear & transparent below 0.90)
                if (x > SOFT_CLIP_KNEE) {
                    x = SOFT_CLIP_KNEE + SOFT_CLIP_HEADROOM * Math.tanh((x - SOFT_CLIP_KNEE) / SOFT_CLIP_HEADROOM);
                } else if (x < -SOFT_CLIP_KNEE) {
                    x = -SOFT_CLIP_KNEE + SOFT_CLIP_HEADROOM * Math.tanh((x + SOFT_CLIP_KNEE) / SOFT_CLIP_HEADROOM);
                }

                int pcm = (int) Math.round(x * 32767.0);
                if (pcm > 32767) pcm = 32767;
                else if (pcm < -32768) pcm = -32768;
                out.putShort((short) pcm);
            }
        }

        // Copy any trailing partial bytes if present
        while (pos < inputBuffer.limit()) {
            out.put(inputBuffer.get(pos++));
        }

        mCurrentLinearGain = gain;
        inputBuffer.position(inputBuffer.limit());
        out.flip();
    }
}
