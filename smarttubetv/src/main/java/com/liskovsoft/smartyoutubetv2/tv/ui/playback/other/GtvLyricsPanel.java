package com.liskovsoft.smartyoutubetv2.tv.ui.playback.other;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.bumptech.glide.Glide;
import com.bumptech.glide.request.target.SimpleTarget;
import com.bumptech.glide.request.transition.Transition;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.OptionItem;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.UiOptionItem;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.AppDialogPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.views.PlaybackView;
import com.liskovsoft.smartyoutubetv2.common.misc.LyricsDiskCache;
import com.liskovsoft.smartyoutubetv2.common.misc.LyricsService;
import com.liskovsoft.smartyoutubetv2.common.misc.LyricsService.LyricLine;
import com.liskovsoft.smartyoutubetv2.common.misc.LyricsService.LyricWord;
import com.liskovsoft.smartyoutubetv2.common.misc.LyricsService.LyricsResult;
import com.liskovsoft.smartyoutubetv2.common.misc.MusicHelper;
import com.liskovsoft.smartyoutubetv2.common.misc.MusicQueue;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle;
import com.liskovsoft.smartyoutubetv2.tv.util.ViewUtil;
import com.liskovsoft.youtubeapi.music.YtMusicApi;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 60 fps SmartTube Reborn Music Stage & Karaoke Lyrics Engine:
 * 1. Audio Stage (full-screen off-thread blurred cover art + centered 1:1 cover + Title + Artist).
 * 2. Split-Stage for Music Video Clips when Lyrics is ON (rounded live 16:9 clip + right-side karaoke).
 * 3. Zero-allocation Canvas StaticLayout renderer with sub-pixel horizontal clip karaoke sweep,
 *    duet alignment (v1/v2), dimmed background vocals (x-bg), animated instrumental interlude dots,
 *    per-track manual sync offset, source picker dialog, and D-pad browse/seek mode.
 */
public final class GtvLyricsPanel {
    private static final int COLOR_INACTIVE_LYRIC = 0x61FFFFFF;
    private static final int COLOR_INACTIVE_BG_LYRIC = 0x46FFFFFF;
    private static final int COLOR_ACTIVE_LYRIC = 0xFFFFFFFF;
    private static final int COLOR_ACTIVE_BG_LYRIC = 0xD8FFFFFF;
    private static final int COLOR_PLAIN_LYRIC = 0x99FFFFFF;
    private static final int COLOR_PLAIN_CURRENT = 0xFFFFFFFF;
    private static final long INTERLUDE_MIN_GAP_MS = 4_500L;
    private static final long PAUSED_POLL_MS = 280L;

    // Exact LiMusic (LyricMotion.kt / LyricsView.kt) motion & visual constants
    private static final float LYRICS_FOCUS_RATIO = 0.37f;
    private static final double SPRING_OMEGA = 9.0; // critically damped: ~650ms buttery settle, 0 overshoot
    private static final double SWEEP_CATCH_UP_MS = 150.0;
    private static final double SWEEP_SNAP_MS = 500.0;
    private static final double SWEEP_MAX_EXTRAPOLATION_MS = 250.0;
    private static final long BREATH_SCROLL_LEAD_MS = 320L;
    private static final float ALPHA_PAST = 0.28f;
    private static final float ALPHA_UPCOMING = 0.38f;
    private static final float ALPHA_ACTIVE_UNSUNG = 0.58f;
    private static final float ALPHA_BG_MULTIPLIER = 0.70f;
    private static final float SCALE_RESTING = 0.955f;
    private static final float SCALE_ACTIVE = 1.00f;

    private static final ExecutorService sBlurExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "LyricsArtBlur");
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });

    private final ViewGroup mRoot;
    private final PlaybackView mPlayerUI;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final AtomicInteger mArtworkSeq = new AtomicInteger(0);
    private final AtomicInteger mFetchSeq = new AtomicInteger(0);

    private FrameLayout mOverlayRoot;
    private StageBackdropView mBackdropView;
    private LinearLayout mCenterPiece;
    private ImageView mAlbumCoverView;
    private TextView mStageTitleView;
    private TextView mStageArtistView;

    private FrameLayout mLyricsSideWrapper;
    private ScrollView mScrollView;
    private LinearLayout mLyricsListContainer;
    private TextView mStatusBadgeView;
    private TextView mBrowseHintView;

    private boolean mLyricsEnabled = false;
    private boolean mIsAudioStageActive = false;
    private boolean mIsPausedLifecycle = false;
    private boolean mTickerRunning = false;
    private boolean mBrowseModeActive = false;
    private int mBrowseSelectedIndex = -1;

    private String mLoadedVideoId;
    private String mLoadedTrackKey;
    private String mLoadedArtworkUrl;
    private int mGlobalOffsetMs = 0;
    private int mManualOffsetMs = 0;
    private LyricsResult mCurrentLyrics;
    private final List<LineHolder> mLineHolders = new ArrayList<>();
    private int mActiveLineIndex = -1;
    private int mScrollTargetIndex = -1;
    private int mPlainCurrentIndex = -1;
    private float[] mPlainWeights;
    private float mPlainTotalWeight;

    // Smoothed 60fps sweep playhead (port of LiMusic rememberSweepPlayhead)
    private long mLastReportedPlayerMs = -1L;
    private long mLastReportedNanos = -1L;
    private long mLastFrameNanos = -1L;
    private double mSmoothPlayheadMs = 0.0;

    // Critically damped spring scroll state (port of LiMusic LyricsGlide)
    private double mScrollPosY = 0.0;
    private double mScrollVelY = 0.0;
    private double mScrollTargetY = 0.0;
    private boolean mScrollSpringActive = false;
    private boolean mHasPlacedInitialScroll = false;

    private static final class LineHolder {
        final LyricLine line;
        final LyricsLineView view;

        LineHolder(LyricLine line, LyricsLineView view) {
            this.line = line;
            this.view = view;
        }
    }

    // region Zero-allocation 60fps Canvas Karaoke Line View

    /**
     * Direct-Canvas LiMusic-grade lyric line renderer:
     * - Rebuilds StaticLayout ONLY when text or width changes (never during playback).
     * - Smoothly animates opacity (past 28%, upcoming 38%, active unsung 58%, sung 100%) and subtle scale (0.955 -> 1.00).
     * - Soft horizontal gradient feather (0.55em) on the active word-by-word sweep with zero per-frame heap allocations.
     * - Gently pulsing instrumental break note ("♪") while active and playing.
     */
    private static final class LyricsLineView extends View {
        static final int STATE_UPCOMING = 0;
        static final int STATE_ACTIVE = 1;
        static final int STATE_PAST = 2;

        private final TextPaint mBasePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        private final TextPaint mActivePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        private final TextPaint mSweepPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        private final Paint mBrowseBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mBrowseBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF mBrowseRect = new RectF();
        private final Matrix mSweepMatrix = new Matrix();
        private final LinearGradient mSweepGradient;
        private final float mFeatherPx;

        private final LyricLine mLine;
        private final boolean mIsSynced;
        private final boolean mRightAligned;
        private final boolean mIsInterlude;
        private final Layout.Alignment mAlignment;
        private final int[] mWordCharStarts;
        private final int[] mWordCharEnds;
        private final String mRenderText;
        private final float mCornerRadiusPx;
        private final float mBgMultiplier;

        private StaticLayout mBaseLayout;
        private StaticLayout mActiveLayout;
        private StaticLayout mSweepLayout;
        private int mLastLayoutWidth = -1;

        private int mState = STATE_UPCOMING;
        private float mLineAlpha = ALPHA_UPCOMING;
        private float mWakeAlpha = ALPHA_UPCOMING;
        private float mScale = SCALE_RESTING;
        private float mPulsePhase = 0f;
        private boolean mIsPlainHighlight = false;
        private boolean mIsBrowseFocused = false;
        private float mSungCharProgress = -1f; // continuous char index in mRenderText, or Float.MAX_VALUE for full active line

        LyricsLineView(Context context, LyricLine line, boolean isSynced, boolean rightAligned,
                       Typeface typeface, float density, int accentColor) {
            super(context);
            mLine = line;
            mIsSynced = isSynced;
            mRightAligned = rightAligned;
            mIsInterlude = isInterludeLine(line);
            mAlignment = rightAligned ? Layout.Alignment.ALIGN_OPPOSITE : Layout.Alignment.ALIGN_NORMAL;
            mCornerRadiusPx = 12f * density;
            mBgMultiplier = line.isBackground ? ALPHA_BG_MULTIPLIER : 1.0f;

            float sp = line.isBackground ? 17.5f : (mIsInterlude ? 30f : 23.5f);
            float textPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, context.getResources().getDisplayMetrics());
            mFeatherPx = Math.max(8f, textPx * 0.55f);

            mBasePaint.setTypeface(typeface);
            mBasePaint.setTextSize(textPx);
            mBasePaint.setColor(isSynced ? COLOR_INACTIVE_LYRIC : COLOR_PLAIN_LYRIC);

            mActivePaint.setTypeface(typeface);
            mActivePaint.setTextSize(textPx);
            int fullActiveColor = line.isBackground ? COLOR_ACTIVE_BG_LYRIC : COLOR_ACTIVE_LYRIC;
            mActivePaint.setColor(isSynced ? fullActiveColor : COLOR_PLAIN_CURRENT);

            mSweepPaint.setTypeface(typeface);
            mSweepPaint.setTextSize(textPx);
            mSweepPaint.setColor(fullActiveColor);
            mSweepGradient = new LinearGradient(
                    0f, 0f, mFeatherPx, 0f,
                    fullActiveColor, fullActiveColor & 0x00FFFFFF,
                    Shader.TileMode.CLAMP);
            mSweepPaint.setShader(mSweepGradient);

            mBrowseBgPaint.setColor(0x28FFFFFF);
            mBrowseBorderPaint.setStyle(Paint.Style.STROKE);
            mBrowseBorderPaint.setStrokeWidth(Math.max(2f, 1.5f * density));
            mBrowseBorderPaint.setColor(accentColor);

            // Precompute exact word character ranges once (normalizing any duplicate whitespace cleanly)
            if (line.words != null && !line.words.isEmpty()) {
                StringBuilder sb = new StringBuilder();
                int count = line.words.size();
                mWordCharStarts = new int[count];
                mWordCharEnds = new int[count];
                for (int i = 0; i < count; i++) {
                    LyricWord w = line.words.get(i);
                    String wt = w.text != null ? w.text.replaceAll("\\s{2,}", " ") : "";
                    if (sb.length() > 0 && sb.charAt(sb.length() - 1) == ' ' && wt.startsWith(" ")) {
                        wt = wt.substring(1);
                    }
                    mWordCharStarts[i] = sb.length();
                    sb.append(wt);
                    mWordCharEnds[i] = sb.length();
                }
                mRenderText = sb.toString().trim();
            } else {
                mWordCharStarts = null;
                mWordCharEnds = null;
                mRenderText = line.text != null ? line.text.replaceAll("\\s{2,}", " ").trim() : "";
            }

            if (!isSynced) {
                mLineAlpha = 0.68f;
                mScale = 1.0f;
            }

            int padV = (int) ((line.isBackground ? 6 : 11) * density);
            int padH = (int) (10 * density);
            setPadding(padH, padV, padH, padV);
            setFocusable(false);
            setClickable(false);
        }

        void setVisualState(int newState, boolean snap) {
            if (mState == newState && !snap) {
                return;
            }
            int prev = mState;
            mState = newState;
            if (newState == STATE_PAST && prev == STATE_ACTIVE) {
                // Keep finished sung appearance while fading softly into the past dim tone
                mSungCharProgress = Float.MAX_VALUE;
            } else if (newState == STATE_UPCOMING) {
                mSungCharProgress = 0f;
            }
            if (snap) {
                mLineAlpha = targetLineAlpha();
                mWakeAlpha = newState == STATE_ACTIVE ? ALPHA_ACTIVE_UNSUNG : ALPHA_UPCOMING;
                mScale = newState == STATE_ACTIVE ? SCALE_ACTIVE : SCALE_RESTING;
            }
            invalidate();
        }

        private float targetLineAlpha() {
            if (!mIsSynced) {
                return mIsPlainHighlight ? 1.0f : 0.62f;
            }
            if (mState == STATE_ACTIVE) return 1.0f;
            if (mState == STATE_PAST) return ALPHA_PAST;
            return ALPHA_UPCOMING;
        }

        /**
         * Advances smooth spring-like opacity, wake brightness, scale & break-note pulse.
         * Only invalidates when values perceptibly changed (zero idle redraw overhead).
         */
        void stepVisualTransition(float dtSec, boolean isPlaying) {
            if (!mIsSynced) {
                return;
            }
            boolean dirty = false;
            float tAlpha = targetLineAlpha();
            float tWake = (mState == STATE_ACTIVE) ? ALPHA_ACTIVE_UNSUNG : ALPHA_UPCOMING;
            float tScale = (mState == STATE_ACTIVE) ? SCALE_ACTIVE : SCALE_RESTING;

            float alphaFactor = 1f - (float) Math.exp(-8.5 * dtSec);
            float scaleFactor = 1f - (float) Math.exp(-10.5 * dtSec);

            if (Math.abs(mLineAlpha - tAlpha) > 0.004f) {
                mLineAlpha += (tAlpha - mLineAlpha) * alphaFactor;
                dirty = true;
            } else if (mLineAlpha != tAlpha) {
                mLineAlpha = tAlpha;
                dirty = true;
            }

            if (Math.abs(mWakeAlpha - tWake) > 0.004f) {
                mWakeAlpha += (tWake - mWakeAlpha) * alphaFactor;
                dirty = true;
            } else if (mWakeAlpha != tWake) {
                mWakeAlpha = tWake;
                dirty = true;
            }

            if (Math.abs(mScale - tScale) > 0.001f) {
                mScale += (tScale - mScale) * scaleFactor;
                dirty = true;
            } else if (mScale != tScale) {
                mScale = tScale;
                dirty = true;
            }

            if (mIsInterlude && mState == STATE_ACTIVE) {
                if (isPlaying) {
                    mPulsePhase += dtSec * 4.2f;
                    dirty = true;
                }
            } else if (mPulsePhase != 0f) {
                mPulsePhase = 0f;
                dirty = true;
            }

            if (dirty) {
                invalidate();
            }
        }

        void setPlainHighlight(boolean highlighted) {
            if (mIsPlainHighlight == highlighted) {
                return;
            }
            mIsPlainHighlight = highlighted;
            invalidate();
        }

        void setBrowseFocused(boolean focused) {
            if (mIsBrowseFocused == focused) {
                return;
            }
            mIsBrowseFocused = focused;
            invalidate();
        }

        /**
         * Updates karaoke sweep progress for the active line.
         * Only calls invalidate() if the visual progress changed perceptibly.
         */
        void updateActiveProgress(long effectivePosMs) {
            float newProgress;
            if (!mIsSynced || mIsInterlude || mLine.words == null || mLine.words.isEmpty() || mWordCharStarts == null) {
                newProgress = Float.MAX_VALUE; // whole line active
            } else {
                newProgress = computeSungCharProgress(effectivePosMs);
            }

            if (mState != STATE_ACTIVE) {
                setVisualState(STATE_ACTIVE, false);
            }
            if (Math.abs(newProgress - mSungCharProgress) > 0.01f) {
                mSungCharProgress = newProgress;
                invalidate();
            }
        }

        private float computeSungCharProgress(long posMs) {
            List<LyricWord> words = mLine.words;
            int n = words.size();
            float sung = 0f;
            for (int i = 0; i < n; i++) {
                LyricWord w = words.get(i);
                int startChar = mWordCharStarts[i];
                int endChar = mWordCharEnds[i];
                if (endChar <= startChar) continue;
                long endMs = w.endMs;
                if (endMs <= w.startMs) {
                    endMs = (i + 1 < n && words.get(i + 1).startMs > w.startMs)
                            ? words.get(i + 1).startMs : w.startMs + 600L;
                }
                if (posMs >= endMs) {
                    sung = endChar;
                } else if (posMs <= w.startMs) {
                    break;
                } else {
                    long dur = Math.max(40L, endMs - w.startMs);
                    float frac = Math.max(0f, Math.min(1f, (posMs - w.startMs) / (float) dur));
                    sung = startChar + frac * (endChar - startChar);
                    break;
                }
            }
            return sung;
        }

        private void ensureLayouts(int availWidth) {
            if (availWidth <= 0) availWidth = 1;
            if (mBaseLayout != null && mLastLayoutWidth == availWidth) {
                return;
            }
            mLastLayoutWidth = availWidth;
            mBaseLayout = buildStaticLayout(mRenderText, mBasePaint, availWidth, mAlignment);
            mActiveLayout = buildStaticLayout(mRenderText, mActivePaint, availWidth, mAlignment);
            mSweepLayout = buildStaticLayout(mRenderText, mSweepPaint, availWidth, mAlignment);
        }

        @SuppressWarnings("deprecation")
        private static StaticLayout buildStaticLayout(String text, TextPaint paint, int width, Layout.Alignment align) {
            if (Build.VERSION.SDK_INT >= 23) {
                return StaticLayout.Builder.obtain(text, 0, text.length(), paint, width)
                        .setAlignment(align)
                        .setLineSpacing(2f, 1.18f)
                        .setIncludePad(false)
                        .build();
            }
            return new StaticLayout(text, paint, width, align, 1.18f, 2f, false);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int width = MeasureSpec.getSize(widthMeasureSpec);
            int avail = Math.max(1, width - getPaddingLeft() - getPaddingRight());
            ensureLayouts(avail);
            int height = (mBaseLayout != null ? mBaseLayout.getHeight() : 0) + getPaddingTop() + getPaddingBottom();
            setMeasuredDimension(width, height);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            int avail = Math.max(1, w - getPaddingLeft() - getPaddingRight());
            ensureLayouts(avail);
            if (mBaseLayout == null || mActiveLayout == null || mSweepLayout == null) {
                return;
            }

            if (mIsBrowseFocused) {
                mBrowseRect.set(2f, 2f, w - 2f, h - 2f);
                canvas.drawRoundRect(mBrowseRect, mCornerRadiusPx, mCornerRadiusPx, mBrowseBgPaint);
                canvas.drawRoundRect(mBrowseRect, mCornerRadiusPx, mCornerRadiusPx, mBrowseBorderPaint);
            }

            int padL = getPaddingLeft();
            int padT = getPaddingTop();

            canvas.save();
            canvas.translate(padL, padT);

            if (!mIsSynced) {
                (mIsPlainHighlight ? mActiveLayout : mBaseLayout).draw(canvas);
                canvas.restore();
                return;
            }

            // Smooth subtle scale pivoted at left edge (or right edge for duet v2), exact LiMusic style
            float drawScale = mScale;
            if (mIsInterlude && mState == STATE_ACTIVE) {
                float pulse = 0.5f + 0.5f * (float) Math.sin(mPulsePhase);
                drawScale *= (0.96f + 0.10f * pulse);
            }
            if (Math.abs(drawScale - 1.0f) > 0.001f) {
                float pivotX = mRightAligned ? avail : 0f;
                float pivotY = mBaseLayout.getHeight() * 0.5f;
                canvas.scale(drawScale, drawScale, pivotX, pivotY);
            }

            // Break note ("♪"): gentle breathing alpha while active
            if (mIsInterlude) {
                float alpha = mLineAlpha * mBgMultiplier;
                if (mState == STATE_ACTIVE) {
                    float pulse = 0.5f + 0.5f * (float) Math.sin(mPulsePhase);
                    alpha = (0.55f + 0.45f * pulse) * mLineAlpha;
                }
                mActivePaint.setAlpha(Math.max(15, Math.min(255, Math.round(alpha * 255f))));
                mActiveLayout.draw(canvas);
                canvas.restore();
                return;
            }

            // Non-active line (past or upcoming) OR whole-line mode: smooth animated line alpha
            boolean hasWordSweep = mState == STATE_ACTIVE && mWordCharStarts != null && mSungCharProgress < mRenderText.length();
            if (!hasWordSweep) {
                float alpha = mLineAlpha * mBgMultiplier;
                mActivePaint.setAlpha(Math.max(15, Math.min(255, Math.round(alpha * 255f))));
                mActiveLayout.draw(canvas);
                canvas.restore();
                return;
            }

            // Active word-synced line:
            // 1. Draw unsung base text at smooth waking brightness (0.38 -> 0.58, exact LiMusic contrast!)
            int baseAlphaInt = Math.max(15, Math.min(255, Math.round(mWakeAlpha * mBgMultiplier * 255f)));
            mBasePaint.setAlpha(baseAlphaInt);
            mBaseLayout.draw(canvas);

            // 2. Draw sung karaoke sweep with soft 0.55em feathered gradient edge (zero allocations!)
            if (mSungCharProgress > 0f) {
                int fullAlphaInt = Math.max(15, Math.min(255, Math.round(mLineAlpha * mBgMultiplier * 255f)));
                mActivePaint.setAlpha(fullAlphaInt);

                int lineCount = mActiveLayout.getLineCount();
                int textLen = mRenderText.length();
                for (int row = 0; row < lineCount; row++) {
                    int rowStart = mActiveLayout.getLineStart(row);
                    int rowEnd = mActiveLayout.getLineEnd(row);
                    if (mSungCharProgress <= rowStart) {
                        break;
                    }
                    int rowTop = mActiveLayout.getLineTop(row);
                    int rowBottom = mActiveLayout.getLineBottom(row);

                    canvas.save();
                    if (mSungCharProgress >= rowEnd) {
                        canvas.clipRect(0, rowTop, avail, rowBottom);
                        mActiveLayout.draw(canvas);
                    } else {
                        int floorChar = Math.max(rowStart, Math.min(textLen - 1, (int) Math.floor(mSungCharProgress)));
                        float frac = mSungCharProgress - floorChar;
                        float x0 = mActiveLayout.getPrimaryHorizontal(floorChar);
                        float x1 = (floorChar + 1 < rowEnd && floorChar + 1 <= textLen)
                                ? mActiveLayout.getPrimaryHorizontal(floorChar + 1)
                                : mActiveLayout.getLineRight(row);
                        if (x1 >= x0) {
                            float rowLeft = mActiveLayout.getLineLeft(row);
                            float rowRight = mActiveLayout.getLineRight(row);
                            float rowW = Math.max(1f, rowRight - rowLeft);
                            float sweepX = x0 + (x1 - x0) * frac;
                            float p = Math.max(0f, Math.min(1f, (sweepX - rowLeft) / rowW));
                            // LiMusic feathered edge: lit up to litEnd, softly fading across mFeatherPx
                            float litEnd = rowLeft + p * rowW - (1f - p) * mFeatherPx;
                            mSweepMatrix.setTranslate(litEnd, 0f);
                            mSweepGradient.setLocalMatrix(mSweepMatrix);
                            mSweepPaint.setAlpha(fullAlphaInt);
                            canvas.clipRect(0, rowTop, avail, rowBottom);
                            mSweepLayout.draw(canvas);
                        } else {
                            // RTL fallback
                            float clipLeft = x0 + (x1 - x0) * frac;
                            canvas.clipRect(clipLeft, rowTop, avail, rowBottom);
                            mActiveLayout.draw(canvas);
                        }
                    }
                    canvas.restore();
                }
            }

            canvas.restore();
        }
    }

    // endregion

    // region Backdrop View (hardware layer ONLY when punching a video cutout)

    private static final class StageBackdropView extends View {
        private final Paint mBitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint mDimPaint = new Paint();
        private final Paint mClearPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Rect mSrcRect = new Rect();
        private final Rect mDstRect = new Rect();
        private final RectF mCutoutRect = new RectF();
        private Bitmap mBlurredBitmap;
        private boolean mPunchVideoHole = false;
        private final float mCornerRadiusPx;

        StageBackdropView(Context context) {
            super(context);
            float density = context.getResources().getDisplayMetrics().density;
            mCornerRadiusPx = 16f * density;
            mDimPaint.setColor(0x46000000);
            mClearPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
            mBorderPaint.setStyle(Paint.Style.STROKE);
            mBorderPaint.setStrokeWidth(Math.max(2f, 1.5f * density));
            mBorderPaint.setColor(0x38FFFFFF);
            // Default LAYER_TYPE_NONE on Audio Stage (zero full-screen offscreen FBO overhead!)
            setLayerType(LAYER_TYPE_NONE, null);
        }

        void setBlurredBitmap(Bitmap bmp) {
            mBlurredBitmap = bmp;
            invalidate();
        }

        void setVideoCutout(boolean punchHole, float left, float top, float right, float bottom) {
            if (mPunchVideoHole != punchHole) {
                mPunchVideoHole = punchHole;
                // PorterDuff.Mode.CLEAR requires an offscreen layer ONLY while the video cutout is active
                setLayerType(punchHole ? LAYER_TYPE_HARDWARE : LAYER_TYPE_NONE, null);
            }
            mCutoutRect.set(left, top, right, bottom);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) {
                return;
            }

            if (mBlurredBitmap != null && !mBlurredBitmap.isRecycled()) {
                mSrcRect.set(0, 0, mBlurredBitmap.getWidth(), mBlurredBitmap.getHeight());
                mDstRect.set(0, 0, w, h);
                canvas.drawBitmap(mBlurredBitmap, mSrcRect, mDstRect, mBitmapPaint);
            } else {
                canvas.drawColor(0xFF14161E);
            }

            canvas.drawRect(0, 0, w, h, mDimPaint);

            if (mPunchVideoHole && mCutoutRect.width() > 0 && mCutoutRect.height() > 0) {
                canvas.drawRoundRect(mCutoutRect, mCornerRadiusPx, mCornerRadiusPx, mClearPaint);
                canvas.drawRoundRect(mCutoutRect, mCornerRadiusPx, mCornerRadiusPx, mBorderPaint);
            }
        }
    }

    // endregion

    // region VSync 60fps Sync Loop (auto-pauses when playback paused or fragment paused)

    private final Runnable mFrameTick = new Runnable() {
        @Override
        public void run() {
            if (!mLyricsEnabled || mIsPausedLifecycle || mOverlayRoot == null || mScrollView == null) {
                mTickerRunning = false;
                return;
            }

            long nowNanos = System.nanoTime();
            float dtSec = mLastFrameNanos < 0L ? 0.016f : (float) Math.min(0.05, Math.max(0.001, (nowNanos - mLastFrameNanos) / 1e9));
            boolean playing = mPlayerUI.isPlaying();

            if (mCurrentLyrics != null && !mCurrentLyrics.isEmpty()) {
                if (mCurrentLyrics.isSynced) {
                    updateKaraokeProgress(nowNanos, dtSec, playing);
                } else {
                    stepPlainLyrics();
                }
            }
            mLastFrameNanos = nowNanos;

            // Keep 60fps running while playing OR while spring scroll / opacity transitions settle
            if (playing || mScrollSpringActive) {
                mScrollView.postOnAnimation(this);
            } else {
                mLastFrameNanos = -1L;
                mHandler.postDelayed(this, PAUSED_POLL_MS);
            }
        }
    };

    private void startTickerIfNeeded() {
        if (!mLyricsEnabled || mIsPausedLifecycle || mScrollView == null || mTickerRunning) {
            return;
        }
        mTickerRunning = true;
        mLastFrameNanos = -1L;
        mHandler.removeCallbacks(mFrameTick);
        mScrollView.removeCallbacks(mFrameTick);
        mScrollView.postOnAnimation(mFrameTick);
    }

    private void stopTicker() {
        mTickerRunning = false;
        mLastFrameNanos = -1L;
        mHandler.removeCallbacks(mFrameTick);
        if (mScrollView != null) {
            mScrollView.removeCallbacks(mFrameTick);
        }
        resetMotionState();
    }

    private void resetMotionState() {
        mScrollSpringActive = false;
        mScrollVelY = 0.0;
        mHasPlacedInitialScroll = false;
        mLastReportedPlayerMs = -1L;
        mLastReportedNanos = -1L;
        mLastFrameNanos = -1L;
    }

    // endregion

    public GtvLyricsPanel(ViewGroup root, PlaybackView playerUI) {
        mRoot = root;
        mPlayerUI = playerUI;
    }

    public boolean isShown() {
        return mLyricsEnabled;
    }

    public boolean isLyricsEnabled() {
        return mLyricsEnabled;
    }

    public boolean isAudioStageActive() {
        return mIsAudioStageActive;
    }

    public boolean isBrowseModeActive() {
        return mBrowseModeActive && mLyricsEnabled && !mLineHolders.isEmpty();
    }

    public void onPause() {
        mIsPausedLifecycle = true;
        stopTicker();
    }

    public void onResume() {
        mIsPausedLifecycle = false;
        if (mLyricsEnabled && mOverlayRoot != null) {
            startTickerIfNeeded();
        }
    }

    public boolean toggle() {
        setLyricsEnabled(!mLyricsEnabled);
        MusicHelper.setLyricsEnabled(mRoot.getContext(), mLyricsEnabled);
        return mLyricsEnabled;
    }

    public void setLyricsEnabled(boolean enabled) {
        mLyricsEnabled = enabled;
        if (!enabled) {
            exitBrowseMode();
        }
        ensureOverlayCreated();
        Video currentVideo = mPlayerUI.getVideo();
        if (currentVideo != null) {
            bindStageMetadata(currentVideo);
        }
        updateStageAndLyricsLayout(true);

        if (mLyricsEnabled) {
            loadLyricsForCurrentVideo(false, false);
            startTickerIfNeeded();
        } else {
            stopTicker();
        }
    }

    public void show() {
        setLyricsEnabled(true);
    }

    public void hide() {
        stopTicker();
        exitBrowseMode();
        mLyricsEnabled = false;
        mArtworkSeq.incrementAndGet();
        mFetchSeq.incrementAndGet();
        resetVideoSurfaceTransform(false);
        if (mOverlayRoot != null) {
            mRoot.removeView(mOverlayRoot);
            mOverlayRoot = null;
        }
        mLineHolders.clear();
        mActiveLineIndex = -1;
        mScrollTargetIndex = -1;
        mPlainCurrentIndex = -1;
        mLoadedVideoId = null;
        mLoadedTrackKey = null;
        mLoadedArtworkUrl = null;
        mCurrentLyrics = null;
    }

    public void onVideoChanged(Video video) {
        if (video == null) {
            return;
        }
        ensureOverlayCreated();

        boolean wantLyrics = MusicHelper.isMusic(video) && MusicHelper.isLyricsEnabled(mRoot.getContext());
        if (wantLyrics != mLyricsEnabled) {
            mLyricsEnabled = wantLyrics;
            if (!wantLyrics) {
                exitBrowseMode();
                stopTicker();
            }
        }

        String newTrackKey = LyricsService.getTrackKey(video);
        String newVid = video.videoId != null ? video.videoId : video.getTitle();
        if (newTrackKey == null || !newTrackKey.equals(mLoadedTrackKey)) {
            exitBrowseMode();
            mCurrentLyrics = null;
            mLoadedVideoId = newVid;
            mLoadedTrackKey = newTrackKey;
            mGlobalOffsetMs = LyricsDiskCache.getGlobalOffsetMs();
            mManualOffsetMs = LyricsDiskCache.getManualOffsetMs(newTrackKey);
            mLineHolders.clear();
            mActiveLineIndex = -1;
            mScrollTargetIndex = -1;
            mPlainCurrentIndex = -1;
        }

        mIsAudioStageActive = LyricsService.isAudioTrack(video);
        bindStageMetadata(video);
        updateStageAndLyricsLayout(false);

        if (mLyricsEnabled) {
            loadLyricsForCurrentVideo(false, false);
            startTickerIfNeeded();
        } else {
            stopTicker();
        }
    }

    // region D-Pad Browse & Seek Mode + Lyrics Options Dialog

    public void enterBrowseMode() {
        if (!mLyricsEnabled || mLineHolders.isEmpty() || mCurrentLyrics == null || !mCurrentLyrics.isSynced) {
            return;
        }
        mBrowseModeActive = true;
        int startIdx = mActiveLineIndex >= 0 && mActiveLineIndex < mLineHolders.size() ? mActiveLineIndex : 0;
        setBrowseSelectedIndex(startIdx);
        if (mBrowseHintView != null) {
            mBrowseHintView.setVisibility(View.VISIBLE);
        }
        mPlayerUI.showOverlay(false);
    }

    public void exitBrowseMode() {
        if (!mBrowseModeActive) {
            return;
        }
        mBrowseModeActive = false;
        if (mBrowseSelectedIndex >= 0 && mBrowseSelectedIndex < mLineHolders.size()) {
            mLineHolders.get(mBrowseSelectedIndex).view.setBrowseFocused(false);
        }
        mBrowseSelectedIndex = -1;
        if (mBrowseHintView != null) {
            mBrowseHintView.setVisibility(View.GONE);
        }
    }

    private void setBrowseSelectedIndex(int idx) {
        if (mLineHolders.isEmpty()) return;
        int clamped = Math.max(0, Math.min(mLineHolders.size() - 1, idx));
        if (mBrowseSelectedIndex >= 0 && mBrowseSelectedIndex < mLineHolders.size()) {
            mLineHolders.get(mBrowseSelectedIndex).view.setBrowseFocused(false);
        }
        mBrowseSelectedIndex = clamped;
        LineHolder holder = mLineHolders.get(clamped);
        holder.view.setBrowseFocused(true);
        scrollToViewCentered(holder.view);
    }

    public boolean dispatchKeyEvent(KeyEvent event) {
        if (!isBrowseModeActive()) {
            return false;
        }
        int keyCode = event.getKeyCode();
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                setBrowseSelectedIndex(mBrowseSelectedIndex - 1);
                return true;
            } else if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                setBrowseSelectedIndex(mBrowseSelectedIndex + 1);
                return true;
            } else if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
                if (mBrowseSelectedIndex >= 0 && mBrowseSelectedIndex < mLineHolders.size()) {
                    // Exact LiMusic formula: lyrics clock = playerPos - globalOffset - manualOffset -> seek = lineStart + offsets + 50ms
                    long targetMs = Math.max(0L, mLineHolders.get(mBrowseSelectedIndex).line.startTimeMs
                            + mGlobalOffsetMs + mManualOffsetMs + 50L);
                    mPlayerUI.setPositionMs(targetMs);
                    mSmoothPlayheadMs = targetMs;
                    mLastReportedPlayerMs = targetMs;
                    mLastReportedNanos = System.nanoTime();
                    exitBrowseMode();
                    updateKaraokeProgress();
                }
                return true;
            } else if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
                return true; // consume DOWN, exit on UP
            }
        } else if (event.getAction() == KeyEvent.ACTION_UP) {
            if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
                exitBrowseMode();
                return true;
            }
        }
        return false;
    }

    /**
     * Opens SmartTube's native TV dialog for Lyrics Sync Offset (±250ms), Source Picker,
     * D-pad Browse/Seek mode, and Reload.
     */
    public void openOptionsDialog() {
        Context context = mRoot.getContext();
        Video video = mPlayerUI.getVideo();
        if (context == null || video == null) {
            return;
        }
        if (!mLyricsEnabled) {
            setLyricsEnabled(true);
            MusicHelper.setLyricsEnabled(context, true);
        }

        AppDialogPresenter dialog = AppDialogPresenter.instance(context);
        final String trackKey = LyricsService.getTrackKey(video);
        mGlobalOffsetMs = LyricsDiskCache.getGlobalOffsetMs();
        mManualOffsetMs = LyricsDiskCache.getManualOffsetMs(trackKey);

        // 1. Global TV / Soundbar Sync Offset (persisted for all music tracks)
        if (mCurrentLyrics != null && mCurrentLyrics.isSynced && !mCurrentLyrics.isEmpty()) {
            String globalLabel = formatOffsetSec(mGlobalOffsetMs);
            List<OptionItem> globalOptions = new ArrayList<>();
            globalOptions.add(UiOptionItem.from(
                    context.getString(R.string.music_lyrics_global_earlier),
                    item -> {
                        mGlobalOffsetMs = LyricsDiskCache.setGlobalOffsetMs(mGlobalOffsetMs - LyricsDiskCache.GLOBAL_OFFSET_STEP_MS);
                        updateStatusBadge();
                        updateKaraokeProgress();
                        dialog.closeDialog();
                        openOptionsDialog();
                    }
            ));
            globalOptions.add(UiOptionItem.from(
                    context.getString(R.string.music_lyrics_global_later),
                    item -> {
                        mGlobalOffsetMs = LyricsDiskCache.setGlobalOffsetMs(mGlobalOffsetMs + LyricsDiskCache.GLOBAL_OFFSET_STEP_MS);
                        updateStatusBadge();
                        updateKaraokeProgress();
                        dialog.closeDialog();
                        openOptionsDialog();
                    }
            ));
            if (mGlobalOffsetMs != 0) {
                globalOptions.add(UiOptionItem.from(
                        context.getString(R.string.music_lyrics_global_reset),
                        item -> {
                            mGlobalOffsetMs = LyricsDiskCache.setGlobalOffsetMs(0);
                            updateStatusBadge();
                            updateKaraokeProgress();
                            dialog.closeDialog();
                            openOptionsDialog();
                        }
                ));
            }
            dialog.appendStringsCategory(
                    context.getString(R.string.music_lyrics_global_offset, globalLabel),
                    globalOptions);

            // 1b. Per-track Sync Offset controls
            String offsetLabel = formatOffsetSec(mManualOffsetMs);
            List<OptionItem> syncOptions = new ArrayList<>();
            syncOptions.add(UiOptionItem.from(
                    context.getString(R.string.music_lyrics_offset_earlier),
                    item -> {
                        mManualOffsetMs = LyricsDiskCache.setManualOffsetMs(trackKey, mManualOffsetMs - LyricsDiskCache.OFFSET_STEP_MS);
                        updateStatusBadge();
                        updateKaraokeProgress();
                        dialog.closeDialog();
                        openOptionsDialog();
                    }
            ));
            syncOptions.add(UiOptionItem.from(
                    context.getString(R.string.music_lyrics_offset_later),
                    item -> {
                        mManualOffsetMs = LyricsDiskCache.setManualOffsetMs(trackKey, mManualOffsetMs + LyricsDiskCache.OFFSET_STEP_MS);
                        updateStatusBadge();
                        updateKaraokeProgress();
                        dialog.closeDialog();
                        openOptionsDialog();
                    }
            ));
            if (mManualOffsetMs != 0) {
                syncOptions.add(UiOptionItem.from(
                        context.getString(R.string.music_lyrics_offset_reset),
                        item -> {
                            mManualOffsetMs = LyricsDiskCache.setManualOffsetMs(trackKey, 0);
                            updateStatusBadge();
                            updateKaraokeProgress();
                            dialog.closeDialog();
                            openOptionsDialog();
                        }
                ));
            }
            dialog.appendStringsCategory(
                    context.getString(R.string.music_lyrics_track_offset, offsetLabel),
                    syncOptions);
        }

        // 2. Source Picker (shows all providers returned during parallel race)
        if (mCurrentLyrics != null && mCurrentLyrics.alternatives != null && !mCurrentLyrics.alternatives.isEmpty()) {
            List<OptionItem> sourceItems = new ArrayList<>();
            for (LyricsResult alt : mCurrentLyrics.alternatives) {
                if (alt == null || alt.source == null || alt.source.isEmpty()) continue;
                String tag = alt.isInstrumental
                        ? context.getString(R.string.music_lyrics_instrumental)
                        : alt.hasWordSync ? context.getString(R.string.music_lyrics_tag_word)
                        : alt.isSynced ? context.getString(R.string.music_lyrics_tag_line)
                        : context.getString(R.string.music_lyrics_tag_plain);
                String label = alt.source + " · " + tag;
                boolean selected = alt.source.equals(mCurrentLyrics.source);
                sourceItems.add(UiOptionItem.from(label, item -> {
                    LyricsResult switched = LyricsService.selectAlternativeSource(video, mCurrentLyrics, alt.source);
                    if (switched != null) {
                        mCurrentLyrics = switched;
                        renderLyricsLines();
                    }
                    dialog.closeDialog();
                }, selected));
            }
            if (!sourceItems.isEmpty()) {
                dialog.appendRadioCategory(context.getString(R.string.music_lyrics_source_picker), sourceItems);
            }
        }

        // 3. Browse & Seek Lyrics (D-pad)
        if (mCurrentLyrics != null && mCurrentLyrics.isSynced && !mLineHolders.isEmpty()) {
            dialog.appendSingleButton(UiOptionItem.from(
                    context.getString(R.string.music_lyrics_browse_seek),
                    item -> {
                        dialog.closeDialog();
                        mHandler.post(this::enterBrowseMode);
                    }
            ));
        }

        // 4. Reload lyrics (bypass disk + negative cache)
        dialog.appendSingleButton(UiOptionItem.from(
                context.getString(R.string.music_lyrics_reload),
                item -> {
                    dialog.closeDialog();
                    loadLyricsForCurrentVideo(true, true);
                }
        ));

        dialog.showDialog(context.getString(R.string.music_lyrics_options));
    }

    private static String formatOffsetSec(int offsetMs) {
        if (offsetMs == 0) return "0.00s";
        return String.format(Locale.US, "%+.2fs", offsetMs / 1000.0);
    }

    // endregion

    // region Layout & Stage Setup (Proportional, zero hardcoded 960dp pixels)

    private void ensureOverlayCreated() {
        if (mOverlayRoot != null) {
            return;
        }
        Context context = mRoot.getContext();
        float density = context.getResources().getDisplayMetrics().density;
        int rootW = getEffectiveRootWidth();
        int rootH = getEffectiveRootHeight();

        mOverlayRoot = new FrameLayout(context);
        mOverlayRoot.setFocusable(false);
        mOverlayRoot.setClickable(false);
        mOverlayRoot.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        // 1. Full-screen Blurred Backdrop
        mBackdropView = new StageBackdropView(context);
        mBackdropView.setFocusable(false);
        mOverlayRoot.addView(mBackdropView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        // 2. Stage Column (Album Cover OR 16:9 Live Video Cutout Anchor + Title + Artist)
        mCenterPiece = new LinearLayout(context);
        mCenterPiece.setOrientation(LinearLayout.VERTICAL);
        mCenterPiece.setGravity(Gravity.CENTER_HORIZONTAL);
        mCenterPiece.setFocusable(false);

        int coverSize = computeCoverSizePx(rootH);
        mAlbumCoverView = new ImageView(context);
        mAlbumCoverView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable coverShape = new GradientDrawable();
        coverShape.setCornerRadius(14 * density);
        coverShape.setColor(0xFF1E1E24);
        mAlbumCoverView.setBackground(coverShape);
        if (Build.VERSION.SDK_INT >= 21) {
            mAlbumCoverView.setClipToOutline(true);
            mAlbumCoverView.setElevation(24 * density);
        }
        mCenterPiece.addView(mAlbumCoverView, new LinearLayout.LayoutParams(coverSize, coverSize));

        int maxMetaW = (int) (rootW * 0.42f);
        mStageTitleView = new TextView(context);
        mStageTitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f);
        mStageTitleView.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        mStageTitleView.setTextColor(Color.WHITE);
        mStageTitleView.setGravity(Gravity.CENTER);
        mStageTitleView.setMaxLines(2);
        mStageTitleView.setEllipsize(TextUtils.TruncateAt.END);
        mStageTitleView.setMaxWidth(maxMetaW);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleLp.topMargin = (int) (18 * density);
        mCenterPiece.addView(mStageTitleView, titleLp);

        mStageArtistView = new TextView(context);
        mStageArtistView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        mStageArtistView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        mStageArtistView.setTextColor(0xC8FFFFFF);
        mStageArtistView.setGravity(Gravity.CENTER);
        mStageArtistView.setSingleLine(true);
        mStageArtistView.setEllipsize(TextUtils.TruncateAt.END);
        mStageArtistView.setMaxWidth(maxMetaW);
        LinearLayout.LayoutParams artistLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        artistLp.topMargin = (int) (4 * density);
        mCenterPiece.addView(mStageArtistView, artistLp);

        mOverlayRoot.addView(mCenterPiece, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));

        // 3. Right-Side Borderless Floating 60fps Karaoke Viewport (proportional 54% width)
        mLyricsSideWrapper = new FrameLayout(context);
        mLyricsSideWrapper.setFocusable(false);
        mLyricsSideWrapper.setClickable(false);

        mScrollView = new ScrollView(context);
        mScrollView.setVerticalScrollBarEnabled(false);
        mScrollView.setVerticalFadingEdgeEnabled(true);
        mScrollView.setFadingEdgeLength((int) (56 * density));
        mScrollView.setSmoothScrollingEnabled(false);
        mScrollView.setFocusable(false);
        mScrollView.setClickable(false);

        mLyricsListContainer = new LinearLayout(context);
        mLyricsListContainer.setOrientation(LinearLayout.VERTICAL);
        mLyricsListContainer.setFocusable(false);
        int padLeft = (int) (36 * density);
        int padRight = (int) (48 * density);
        int padTop = (int) (rootH * 0.34f);
        int padBottom = (int) (rootH * 0.52f);
        mLyricsListContainer.setPadding(padLeft, padTop, padRight, padBottom);
        mScrollView.addView(mLyricsListContainer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams scrollLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
        scrollLp.bottomMargin = (int) (40 * density);
        mLyricsSideWrapper.addView(mScrollView, scrollLp);

        // Subtle source + sync badge (bottom-right below scroll viewport, never overlapping lyrics)
        mStatusBadgeView = new TextView(context);
        mStatusBadgeView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        mStatusBadgeView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        mStatusBadgeView.setTextColor(0x90FFFFFF);
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setCornerRadius(10 * density);
        badgeBg.setColor(0x42000000);
        mStatusBadgeView.setBackground(badgeBg);
        mStatusBadgeView.setPadding((int) (10 * density), (int) (4 * density), (int) (10 * density), (int) (4 * density));
        mStatusBadgeView.setVisibility(View.GONE);
        FrameLayout.LayoutParams badgeLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.END);
        badgeLp.rightMargin = (int) (36 * density);
        badgeLp.bottomMargin = (int) (12 * density);
        mLyricsSideWrapper.addView(mStatusBadgeView, badgeLp);

        // Browse-mode hint bar (shown ONLY while user is navigating lyrics with D-pad)
        mBrowseHintView = new TextView(context);
        mBrowseHintView.setText(context.getString(R.string.music_lyrics_browse_hint));
        mBrowseHintView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        mBrowseHintView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        mBrowseHintView.setTextColor(Color.WHITE);
        GradientDrawable hintBg = new GradientDrawable();
        hintBg.setCornerRadius(14 * density);
        hintBg.setColor(0xC8141720);
        hintBg.setStroke(Math.max(1, (int) (1.2f * density)), ModernCardStyle.getAccentColor(context));
        mBrowseHintView.setBackground(hintBg);
        mBrowseHintView.setPadding((int) (14 * density), (int) (7 * density), (int) (14 * density), (int) (7 * density));
        mBrowseHintView.setVisibility(View.GONE);
        FrameLayout.LayoutParams hintLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        hintLp.rightMargin = (int) (44 * density);
        hintLp.topMargin = (int) (26 * density);
        mLyricsSideWrapper.addView(mBrowseHintView, hintLp);

        int lyricsSideWidth = Math.round(rootW * 0.54f);
        mOverlayRoot.addView(mLyricsSideWrapper, new FrameLayout.LayoutParams(
                lyricsSideWidth,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.END | Gravity.CENTER_VERTICAL));

        // Insert right below Leanback's playback_fragment_background so player HUD draws on top
        View bgView = mRoot.findViewById(R.id.playback_fragment_background);
        int insertIndex = bgView != null ? mRoot.indexOfChild(bgView) : -1;
        if (insertIndex >= 0) {
            mRoot.addView(mOverlayRoot, insertIndex);
        } else {
            mRoot.addView(mOverlayRoot);
        }
    }

    private int getEffectiveRootWidth() {
        int w = mRoot.getWidth();
        return w > 0 ? w : mRoot.getResources().getDisplayMetrics().widthPixels;
    }

    private int getEffectiveRootHeight() {
        int h = mRoot.getHeight();
        return h > 0 ? h : mRoot.getResources().getDisplayMetrics().heightPixels;
    }

    private int computeCoverSizePx(int rootH) {
        return Math.round(rootH * 0.435f);
    }

    private void updateStageAndLyricsLayout(boolean animate) {
        if (mOverlayRoot == null) {
            return;
        }
        int rootW = getEffectiveRootWidth();
        int rootH = getEffectiveRootHeight();

        // Keep proportional lyrics width synced if root was measured after creation
        ViewGroup.LayoutParams sideLp = mLyricsSideWrapper.getLayoutParams();
        int desiredSideW = Math.round(rootW * 0.54f);
        if (sideLp != null && Math.abs(sideLp.width - desiredSideW) > 4) {
            sideLp.width = desiredSideW;
            mLyricsSideWrapper.setLayoutParams(sideLp);
        }

        boolean showStageOrLyrics = mIsAudioStageActive || mLyricsEnabled;
        mOverlayRoot.setVisibility(showStageOrLyrics ? View.VISIBLE : View.GONE);

        if (!showStageOrLyrics) {
            mBackdropView.setVideoCutout(false, 0, 0, 0, 0);
            resetVideoSurfaceTransform(animate);
            return;
        }

        mBackdropView.setVisibility(View.VISIBLE);
        mCenterPiece.setVisibility(View.VISIBLE);

        float leftShiftX = -rootW * 0.23f;
        LinearLayout.LayoutParams coverLp = (LinearLayout.LayoutParams) mAlbumCoverView.getLayoutParams();
        if (mIsAudioStageActive) {
            int squarePx = computeCoverSizePx(rootH);
            if (coverLp.width != squarePx || coverLp.height != squarePx) {
                coverLp.width = squarePx;
                coverLp.height = squarePx;
                mAlbumCoverView.setLayoutParams(coverLp);
            }
            mAlbumCoverView.setVisibility(View.VISIBLE);
            mBackdropView.setVideoCutout(false, 0, 0, 0, 0);
            resetVideoSurfaceTransform(false);

            float targetX = mLyricsEnabled ? leftShiftX : 0f;
            if (animate) {
                mCenterPiece.animate().translationX(targetX).setDuration(260).start();
            } else {
                mCenterPiece.animate().cancel();
                mCenterPiece.setTranslationX(targetX);
            }
        } else {
            int videoBoxW = Math.round(rootW * 0.405f);
            int videoBoxH = Math.round(videoBoxW * 9f / 16f);
            if (coverLp.width != videoBoxW || coverLp.height != videoBoxH) {
                coverLp.width = videoBoxW;
                coverLp.height = videoBoxH;
                mAlbumCoverView.setLayoutParams(coverLp);
            }
            mAlbumCoverView.setVisibility(View.INVISIBLE);

            mCenterPiece.animate().cancel();
            mCenterPiece.setTranslationX(leftShiftX);

            mOverlayRoot.post(() -> applyVideoClipLeftStageTransform(videoBoxW, videoBoxH, leftShiftX, animate));
        }

        if (mLyricsEnabled) {
            if (mLyricsSideWrapper.getVisibility() != View.VISIBLE) {
                mLyricsSideWrapper.setAlpha(0f);
                mLyricsSideWrapper.setVisibility(View.VISIBLE);
                mLyricsSideWrapper.animate().alpha(1f).setDuration(220).start();
            }
        } else {
            mLyricsSideWrapper.setVisibility(View.GONE);
        }
    }

    private void applyVideoClipLeftStageTransform(int boxW, int boxH, float offsetX, boolean animate) {
        if (mOverlayRoot == null || !mLyricsEnabled || mIsAudioStageActive) {
            return;
        }
        int rootW = getEffectiveRootWidth();
        int rootH = getEffectiveRootHeight();

        float centerX = (rootW / 2f) + offsetX;
        int totalCenterH = mCenterPiece.getHeight();
        float boxCenterY;
        if (totalCenterH > 0) {
            float centerPieceTop = (rootH - totalCenterH) / 2f;
            boxCenterY = centerPieceTop + (boxH / 2f);
        } else {
            boxCenterY = (rootH / 2f) - (rootH * 0.05f);
        }

        float left = centerX - (boxW / 2f);
        float top = boxCenterY - (boxH / 2f);
        float right = centerX + (boxW / 2f);
        float bottom = boxCenterY + (boxH / 2f);

        mBackdropView.setVideoCutout(true, left, top, right, bottom);

        View surfaceRoot = mRoot.findViewById(R.id.surface_root);
        if (surfaceRoot != null) {
            float scaleX = (boxW + 6f) / (float) rootW;
            float scaleY = (boxH + 6f) / (float) rootH;
            float scale = Math.max(scaleX, scaleY);
            float transX = centerX - (rootW / 2f);
            float transY = boxCenterY - (rootH / 2f);

            if (animate) {
                surfaceRoot.animate()
                        .scaleX(scale).scaleY(scale)
                        .translationX(transX).translationY(transY)
                        .setDuration(260).start();
            } else {
                surfaceRoot.animate().cancel();
                surfaceRoot.setScaleX(scale);
                surfaceRoot.setScaleY(scale);
                surfaceRoot.setTranslationX(transX);
                surfaceRoot.setTranslationY(transY);
            }
        }
    }

    private void resetVideoSurfaceTransform(boolean animate) {
        View surfaceRoot = mRoot.findViewById(R.id.surface_root);
        if (surfaceRoot != null) {
            if (animate) {
                surfaceRoot.animate()
                        .scaleX(1f).scaleY(1f)
                        .translationX(0f).translationY(0f)
                        .setDuration(240).start();
            } else {
                surfaceRoot.animate().cancel();
                surfaceRoot.setScaleX(1f);
                surfaceRoot.setScaleY(1f);
                surfaceRoot.setTranslationX(0f);
                surfaceRoot.setTranslationY(0f);
            }
        }
    }

    // endregion

    // region Off-Main-Thread Artwork & Blur Pipeline

    private void bindStageMetadata(Video video) {
        if (video == null || mStageTitleView == null) {
            return;
        }
        String rawTitle = video.getTitle() != null ? video.getTitle() : "";
        String cleanArtist = LyricsService.getCleanArtist(video);

        String displayTitle = rawTitle;
        YtMusicApi.MusicInfo musicInfo = MusicHelper.getInfo(video);
        if (musicInfo != null && musicInfo.isMusic && !musicInfo.partial) {
            displayTitle = MusicHelper.getTitle(video);
            cleanArtist = MusicHelper.getArtist(video);
        } else if (rawTitle.contains(" - ")) {
            String[] split = LyricsService.extractArtistAndTrack(rawTitle, cleanArtist);
            if (!split[0].isEmpty() && !split[1].isEmpty()) {
                cleanArtist = split[0];
                displayTitle = split[1];
            }
        }

        if (!TextUtils.equals(mStageTitleView.getText(), displayTitle)) {
            mStageTitleView.setText(displayTitle);
        }
        if (!TextUtils.equals(mStageArtistView.getText(), cleanArtist)) {
            mStageArtistView.setText(cleanArtist);
        }
        mStageArtistView.setVisibility(cleanArtist.isEmpty() ? View.GONE : View.VISIBLE);

        String artUrl = video.getCardImageUrl();
        if (musicInfo != null && !musicInfo.partial) {
            String cover = MusicHelper.isAudioSwapped(video) ? musicInfo.audioThumbnailUrl
                    : (musicInfo.isSong() ? musicInfo.thumbnailUrl : null);
            if (cover != null) {
                artUrl = cover;
            }
        }
        if (artUrl != null && !artUrl.equals(mLoadedArtworkUrl)) {
            mLoadedArtworkUrl = artUrl;
            final int artToken = mArtworkSeq.incrementAndGet();
            Context context = mRoot.getContext();
            Glide.with(context)
                    .asBitmap()
                    .load(artUrl)
                    .apply(ViewUtil.glideOptions())
                    .into(new SimpleTarget<Bitmap>(480, 480) {
                        @Override
                        public void onResourceReady(@NonNull Bitmap resource, @Nullable Transition<? super Bitmap> transition) {
                            if (artToken != mArtworkSeq.get() || mAlbumCoverView == null || mBackdropView == null) {
                                return;
                            }
                            // Copy bitmap before handing to background thread so Glide never recycles under us
                            Bitmap safeCopy;
                            try {
                                safeCopy = resource.copy(Bitmap.Config.ARGB_8888, false);
                            } catch (Throwable t) {
                                safeCopy = resource;
                            }
                            final Bitmap input = safeCopy;
                            sBlurExecutor.execute(() -> {
                                if (artToken != mArtworkSeq.get()) {
                                    return;
                                }
                                Bitmap squareCrop = cropCenterSquare(input);
                                Bitmap blurred = createSmoothBackdropBlur(squareCrop);
                                mHandler.post(() -> {
                                    if (artToken != mArtworkSeq.get() || mAlbumCoverView == null || mBackdropView == null) {
                                        return;
                                    }
                                    mAlbumCoverView.setImageBitmap(squareCrop);
                                    mBackdropView.setBlurredBitmap(blurred);
                                });
                            });
                        }
                    });
        }
    }

    private static Bitmap cropCenterSquare(Bitmap src) {
        if (src == null) return null;
        int w = src.getWidth();
        int h = src.getHeight();
        if (w == h) return src;
        int size = Math.min(w, h);
        int x = (w - size) / 2;
        int y = (h - size) / 2;
        try {
            return Bitmap.createBitmap(src, x, y, size, size);
        } catch (Throwable t) {
            return src;
        }
    }

    private static Bitmap createSmoothBackdropBlur(Bitmap src) {
        if (src == null) return null;
        try {
            int smallW = 56;
            int smallH = 56;
            Bitmap small = Bitmap.createScaledBitmap(src, smallW, smallH, true);
            int[] pixels = new int[smallW * smallH];
            small.getPixels(pixels, 0, smallW, 0, 0, smallW, smallH);
            if (small != src) {
                small.recycle();
            }

            int[] temp = new int[smallW * smallH];
            int radius = 6;
            for (int pass = 0; pass < 3; pass++) {
                for (int y = 0; y < smallH; y++) {
                    int rowOffset = y * smallW;
                    for (int x = 0; x < smallW; x++) {
                        int r = 0, g = 0, b = 0, count = 0;
                        for (int k = -radius; k <= radius; k++) {
                            int nx = Math.min(smallW - 1, Math.max(0, x + k));
                            int c = pixels[rowOffset + nx];
                            r += (c >> 16) & 0xFF;
                            g += (c >> 8) & 0xFF;
                            b += c & 0xFF;
                            count++;
                        }
                        temp[rowOffset + x] = 0xFF000000 | ((r / count) << 16) | ((g / count) << 8) | (b / count);
                    }
                }
                for (int y = 0; y < smallH; y++) {
                    for (int x = 0; x < smallW; x++) {
                        int r = 0, g = 0, b = 0, count = 0;
                        for (int k = -radius; k <= radius; k++) {
                            int ny = Math.min(smallH - 1, Math.max(0, y + k));
                            int c = temp[ny * smallW + x];
                            r += (c >> 16) & 0xFF;
                            g += (c >> 8) & 0xFF;
                            b += c & 0xFF;
                            count++;
                        }
                        pixels[y * smallW + x] = 0xFF000000 | ((r / count) << 16) | ((g / count) << 8) | (b / count);
                    }
                }
            }

            Bitmap blurred = Bitmap.createBitmap(smallW, smallH, Bitmap.Config.ARGB_8888);
            blurred.setPixels(pixels, 0, smallW, 0, 0, smallW, smallH);
            return blurred;
        } catch (Throwable t) {
            return src;
        }
    }

    // endregion

    // region Progressive Lyrics Loading & Next-Track Prefetch

    private void loadLyricsForCurrentVideo(boolean forceRender, boolean forceNetworkRefresh) {
        Video video = mPlayerUI.getVideo();
        if (video == null) {
            showPlaceholder("♪");
            return;
        }
        String trackKey = LyricsService.getTrackKey(video);
        if (!forceRender && !forceNetworkRefresh && trackKey.equals(mLoadedTrackKey)
                && mCurrentLyrics != null && (!mCurrentLyrics.isEmpty() || mCurrentLyrics.isInstrumental)) {
            if (mLineHolders.isEmpty() && !mCurrentLyrics.isInstrumental) {
                renderLyricsLines();
            }
            return;
        }

        mLoadedTrackKey = trackKey;
        mLoadedVideoId = video.videoId != null ? video.videoId : video.getTitle();
        mGlobalOffsetMs = LyricsDiskCache.getGlobalOffsetMs();
        mManualOffsetMs = LyricsDiskCache.getManualOffsetMs(trackKey);
        mLineHolders.clear();
        mActiveLineIndex = -1;
        mScrollTargetIndex = -1;
        mPlainCurrentIndex = -1;
        updateStatusBadge();

        showPlaceholder(mRoot.getContext().getString(R.string.music_lyrics_searching));

        // Prefer MusicInfo's exact duration when available (never stale from previous ExoPlayer track)
        long durMs = 0L;
        YtMusicApi.MusicInfo info = MusicHelper.getInfo(video);
        if (info != null && !info.partial) {
            long sec = MusicHelper.isAudioSwapped(video) && info.audioDurationSec > 0
                    ? info.audioDurationSec : info.durationSec;
            if (sec > 0) {
                durMs = sec * 1000L;
            }
        }
        if (durMs <= 0) {
            long playerDur = mPlayerUI.getDurationMs();
            if (playerDur > 10_000L && playerDur < 3_600_000L) {
                durMs = playerDur;
            }
        }

        final int token = mFetchSeq.incrementAndGet();
        final String requestedKey = trackKey;

        LyricsService.fetchLyrics(video, durMs, forceNetworkRefresh, result -> {
            if (token != mFetchSeq.get()) {
                return;
            }
            Video current = mPlayerUI.getVideo();
            String currentKey = LyricsService.getTrackKey(current);
            if (!requestedKey.equals(currentKey)) {
                return;
            }

            // Never downgrade a word-synced display to line-synced
            if (mCurrentLyrics != null && mCurrentLyrics.hasWordSync
                    && result != null && !result.hasWordSync && !forceNetworkRefresh) {
                // Only merge newly discovered alternatives list
                if (result.alternatives != null && result.alternatives.size() > mCurrentLyrics.alternatives.size()) {
                    mCurrentLyrics = mCurrentLyrics.withAlternatives(result.alternatives);
                }
                return;
            }

            boolean sameLines = mCurrentLyrics != null && result != null
                    && mCurrentLyrics.source.equals(result.source)
                    && mCurrentLyrics.lines.size() == result.lines.size()
                    && mCurrentLyrics.hasWordSync == result.hasWordSync
                    && mCurrentLyrics.isInstrumental == result.isInstrumental;

            mCurrentLyrics = result;
            if (mLyricsEnabled && !sameLines) {
                renderLyricsLines();
            } else {
                updateStatusBadge();
            }

            // Prefetch lyrics for the next track in the YouTube Music queue for 0ms instant skip!
            if (current != null) {
                Video nextMusic = MusicQueue.getNext(current);
                if (nextMusic != null) {
                    LyricsService.prefetch(nextMusic);
                }
            }
        });
    }

    // endregion

    // region Rendering, O(1) Sync, Plain Scroll & Interlude Dots

    private void showPlaceholder(String message) {
        if (mLyricsListContainer == null) {
            return;
        }
        mLyricsListContainer.removeAllViews();
        Context context = mRoot.getContext();
        float density = context.getResources().getDisplayMetrics().density;

        TextView tv = new TextView(context);
        tv.setText(message);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f);
        tv.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        tv.setTextColor(COLOR_INACTIVE_LYRIC);
        tv.setGravity(Gravity.START);
        tv.setPadding(0, (int) (80 * density), 0, (int) (80 * density));
        mLyricsListContainer.addView(tv);
    }

    private void renderLyricsLines() {
        if (mLyricsListContainer == null) {
            return;
        }
        mLyricsListContainer.removeAllViews();
        if (mScrollView != null) {
            resetMotionState();
            mScrollView.scrollTo(0, 0);
            mScrollPosY = 0.0;
            mScrollTargetY = 0.0;
        }
        mLineHolders.clear();
        mActiveLineIndex = -1;
        mScrollTargetIndex = -1;
        mPlainCurrentIndex = -1;
        mPlainWeights = null;

        Context context = mRoot.getContext();
        if (mCurrentLyrics == null || (mCurrentLyrics.isEmpty() && !mCurrentLyrics.isInstrumental)) {
            showPlaceholder(context.getString(R.string.music_lyrics_unavailable));
            updateStatusBadge();
            return;
        }

        if (mCurrentLyrics.isInstrumental) {
            showPlaceholder(context.getString(R.string.music_lyrics_instrumental));
            updateStatusBadge();
            return;
        }

        float density = context.getResources().getDisplayMetrics().density;
        Typeface proFont = Typeface.create("sans-serif", Typeface.BOLD);
        int accent = ModernCardStyle.getAccentColor(context);

        // Detect duet (both v1 and v2 agents present) so v2 aligns cleanly on the right
        boolean hasV1 = false;
        boolean hasV2 = false;
        for (LyricLine l : mCurrentLyrics.lines) {
            if ("v1".equalsIgnoreCase(l.agent)) hasV1 = true;
            else if ("v2".equalsIgnoreCase(l.agent)) hasV2 = true;
        }
        boolean isDuet = hasV1 && hasV2;

        // Build display list with inline LiMusic-style "♪" interlude lines between long instrumental breaks (>= 4.5s)
        List<LyricLine> displayLines = mCurrentLyrics.isSynced
                ? buildLinesWithInlineInterludes(mCurrentLyrics.lines)
                : mCurrentLyrics.lines;

        for (int i = 0; i < displayLines.size(); i++) {
            LyricLine line = displayLines.get(i);
            boolean rightAlign = isDuet && "v2".equalsIgnoreCase(line.agent);
            LyricsLineView lineView = new LyricsLineView(
                    context, line, mCurrentLyrics.isSynced, rightAlign, proFont, density, accent);
            mLyricsListContainer.addView(lineView, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            mLineHolders.add(new LineHolder(line, lineView));
        }

        if (!mCurrentLyrics.isSynced) {
            precomputePlainWeights();
        }

        updateStatusBadge();
        updateKaraokeProgress();
        startTickerIfNeeded();
    }

    private void updateStatusBadge() {
        if (mStatusBadgeView == null) return;
        if (mCurrentLyrics == null || (mCurrentLyrics.isEmpty() && !mCurrentLyrics.isInstrumental)
                || TextUtils.isEmpty(mCurrentLyrics.source)) {
            mStatusBadgeView.setVisibility(View.GONE);
            return;
        }
        Context ctx = mRoot.getContext();
        StringBuilder sb = new StringBuilder(mCurrentLyrics.source);
        if (mCurrentLyrics.isInstrumental) {
            sb.append(" · ").append(ctx.getString(R.string.music_lyrics_instrumental));
        } else if (mCurrentLyrics.hasWordSync) {
            sb.append(" · ").append(ctx.getString(R.string.music_lyrics_tag_word));
        } else if (mCurrentLyrics.isSynced) {
            sb.append(" · ").append(ctx.getString(R.string.music_lyrics_tag_line));
        } else {
            sb.append(" · ").append(ctx.getString(R.string.music_lyrics_tag_plain));
        }
        if (mCurrentLyrics.retimedOffsetMs != 0L) {
            sb.append(" · MV ").append(formatOffsetSec((int) mCurrentLyrics.retimedOffsetMs));
        }
        if (mGlobalOffsetMs != 0) {
            sb.append(" · TV ").append(formatOffsetSec(mGlobalOffsetMs));
        }
        if (mManualOffsetMs != 0) {
            sb.append(" · ").append(formatOffsetSec(mManualOffsetMs));
        }
        mStatusBadgeView.setText(sb.toString());
        mStatusBadgeView.setVisibility(View.VISIBLE);
    }

    private void updateKaraokeProgress() {
        updateKaraokeProgress(System.nanoTime(), 0.016f, mPlayerUI.isPlaying());
    }

    /**
     * LiMusic-grade 60fps engine:
     * 1. Smoothed sweep playhead (eliminates ExoPlayer 40-100ms polling micro-stutter).
     * 2. Exact LiMusic offset sign (`playhead - globalOffset - manualOffset`).
     * 3. Coordinated line fade/scale transitions (past 28% / upcoming 38% / active 58%->100%)
     *    so finished lines melt gently into past tone instead of sticking bright above center.
     * 4. Critically damped spring scroll (~650ms settle, zero overshoot) anchored at 37% height.
     */
    private void updateKaraokeProgress(long nowNanos, float dtSec, boolean isPlaying) {
        if (mLineHolders.isEmpty() || mCurrentLyrics == null || !mCurrentLyrics.isSynced) {
            return;
        }

        long rawPosMs = mPlayerUI.getPositionMs();
        if (rawPosMs < 0) return;

        // 1. Smoothed playhead (port of LiMusic LyricMotion.kt rememberSweepPlayhead)
        if (!isPlaying || mLastReportedNanos < 0L) {
            mSmoothPlayheadMs = rawPosMs;
            mLastReportedPlayerMs = rawPosMs;
            mLastReportedNanos = nowNanos;
        } else {
            if (rawPosMs != mLastReportedPlayerMs) {
                mLastReportedPlayerMs = rawPosMs;
                mLastReportedNanos = nowNanos;
            }
            double extrap = Math.min(SWEEP_MAX_EXTRAPOLATION_MS, (nowNanos - mLastReportedNanos) / 1_000_000.0);
            double target = mLastReportedPlayerMs + extrap;
            double dtMs = dtSec * 1000.0;
            if (Math.abs(target - mSmoothPlayheadMs) > SWEEP_SNAP_MS) {
                mSmoothPlayheadMs = target;
            } else {
                double advanced = mSmoothPlayheadMs + dtMs;
                double catchUp = Math.min(1.0, dtMs / SWEEP_CATCH_UP_MS);
                mSmoothPlayheadMs = Math.max(mSmoothPlayheadMs, advanced + (target - advanced) * catchUp);
            }
        }

        // Exact LiMusic clock: player position MINUS offsets (negative = earlier, positive = later)
        long posMs = Math.round(mSmoothPlayheadMs) - mGlobalOffsetMs - mManualOffsetMs;

        // 2. Active line lookup + clean end-of-phrase release (prevents upper line sticking bright)
        int rawIdx = findActiveLineIndex(posMs);
        boolean curLineFinished = false;
        int nextIdxAfterFinished = -1;
        if (rawIdx >= 0 && rawIdx < mLineHolders.size()) {
            LyricLine cur = mLineHolders.get(rawIdx).line;
            LyricLine next = (rawIdx + 1 < mLineHolders.size()) ? mLineHolders.get(rawIdx + 1).line : null;
            if (!isInterludeLine(cur) && cur.endTimeMs > cur.startTimeMs && posMs >= cur.endTimeMs + 100L) {
                if (next == null || (next.startTimeMs - cur.endTimeMs) >= 240L) {
                    curLineFinished = true;
                    nextIdxAfterFinished = rawIdx + 1;
                }
            }
        }

        int effectiveActiveIdx = curLineFinished ? -1 : rawIdx;
        int pastCutoff = curLineFinished ? rawIdx : (rawIdx - 1);

        boolean initialSnap = !mHasPlacedInitialScroll && rawIdx >= 0;
        if (effectiveActiveIdx != mActiveLineIndex || curLineFinished || initialSnap) {
            int count = mLineHolders.size();
            for (int i = 0; i < count; i++) {
                int desiredState;
                if (i == effectiveActiveIdx) {
                    desiredState = LyricsLineView.STATE_ACTIVE;
                } else if (i <= pastCutoff) {
                    desiredState = LyricsLineView.STATE_PAST;
                } else {
                    desiredState = LyricsLineView.STATE_UPCOMING;
                }
                mLineHolders.get(i).view.setVisualState(desiredState, initialSnap);
            }
            mActiveLineIndex = effectiveActiveIdx;
        }

        if (mActiveLineIndex >= 0 && mActiveLineIndex < mLineHolders.size()) {
            mLineHolders.get(mActiveLineIndex).view.updateActiveProgress(posMs);
        }

        // Advance smooth fade / scale / break-note pulse transitions on lines near the viewport
        int centerHint = rawIdx >= 0 ? rawIdx : 0;
        int winStart = Math.max(0, centerHint - 10);
        int winEnd = Math.min(mLineHolders.size() - 1, centerHint + 12);
        for (int i = winStart; i <= winEnd; i++) {
            mLineHolders.get(i).view.stepVisualTransition(dtSec, isPlaying);
        }

        // 3. Coordinated spring scroll: follows active line, and only glides early to next line
        //    ONCE the previous line has finished singing (so finished line is ALREADY dimming!).
        if (!mBrowseModeActive) {
            int scrollIdx = rawIdx;
            if (curLineFinished && nextIdxAfterFinished >= 0 && nextIdxAfterFinished < mLineHolders.size()) {
                long timeToNext = mLineHolders.get(nextIdxAfterFinished).line.startTimeMs - posMs;
                if (timeToNext <= BREATH_SCROLL_LEAD_MS) {
                    scrollIdx = nextIdxAfterFinished;
                }
            }
            if (scrollIdx >= 0 && scrollIdx < mLineHolders.size() && scrollIdx != mScrollTargetIndex) {
                mScrollTargetIndex = scrollIdx;
                scrollToViewCentered(mLineHolders.get(scrollIdx).view);
            }
        }
        // Always step spring scroll (both during playback and during D-pad browse mode)
        stepSpringScroll(dtSec);
    }

    private int findActiveLineIndex(long posMs) {
        int lo = 0;
        int hi = mLineHolders.size() - 1;
        int ans = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (mLineHolders.get(mid).line.startTimeMs <= posMs) {
                ans = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return ans;
    }

    private static boolean isInterludeLine(LyricLine line) {
        return line != null && "♪".equals(line.text);
    }

    /**
     * Exact LiMusic behavior (`LyricsView.kt`): NEVER invent fake "♪" notes from gaps between vocal
     * lines (prevents misplaced "♪" between held notes like on "Un homme libre"). Keeps explicit
     * source-marked break notes and only adds an intro note BEFORE line 0 if the song has a long intro (>= 5.5s).
     */
    private static List<LyricLine> buildLinesWithInlineInterludes(List<LyricLine> source) {
        List<LyricLine> out = new ArrayList<>(source.size() + 1);
        if (source.isEmpty()) {
            return out;
        }
        long firstStart = source.get(0).startTimeMs;
        if (firstStart >= 5_500L && !isInterludeLine(source.get(0))) {
            out.add(createInterludeLine(0L, firstStart));
        }
        out.addAll(source);
        return out;
    }

    private static LyricLine createInterludeLine(long startMs, long endMs) {
        long safeEnd = Math.max(startMs + 500L, endMs);
        List<LyricWord> note = new ArrayList<>(1);
        note.add(new LyricWord("♪", startMs, safeEnd));
        return new LyricLine(startMs, safeEnd, "♪", note, false, null);
    }

    private void scrollToViewCentered(View targetView) {
        if (mScrollView == null || targetView == null) return;
        int scrollHeight = mScrollView.getHeight();
        if (scrollHeight > 0 && targetView.getHeight() > 0) {
            setScrollSpringTarget(computeFocusScrollY(targetView, scrollHeight), !mHasPlacedInitialScroll);
        } else {
            mScrollView.post(() -> {
                if (mScrollView != null && targetView != null) {
                    int h = mScrollView.getHeight();
                    if (h > 0) {
                        setScrollSpringTarget(computeFocusScrollY(targetView, h), !mHasPlacedInitialScroll);
                    }
                }
            });
        }
    }

    private int computeFocusScrollY(View targetView, int scrollHeight) {
        int focusOffset = Math.round(scrollHeight * LYRICS_FOCUS_RATIO);
        int rawTarget = targetView.getTop() + (targetView.getHeight() / 2) - focusOffset;
        int maxScroll = mLyricsListContainer != null
                ? Math.max(0, mLyricsListContainer.getHeight() - scrollHeight)
                : rawTarget;
        return Math.max(0, Math.min(maxScroll, rawTarget));
    }

    /**
     * Critically-damped spring scroll target (exact LiMusic feel: ~650ms buttery glide, zero overshoot,
     * seamless velocity carry-over across rapid consecutive lines).
     */
    private void setScrollSpringTarget(int targetY, boolean instantSnap) {
        if (mScrollView == null) return;
        mHasPlacedInitialScroll = true;
        int currentY = mScrollView.getScrollY();
        if (instantSnap || Math.abs(targetY - currentY) > 1_100) {
            mScrollPosY = targetY;
            mScrollTargetY = targetY;
            mScrollVelY = 0.0;
            mScrollSpringActive = false;
            mScrollView.scrollTo(0, targetY);
            return;
        }
        if (!mScrollSpringActive) {
            mScrollPosY = currentY;
            mScrollVelY = 0.0;
        }
        mScrollTargetY = targetY;
        mScrollSpringActive = true;
        startTickerIfNeeded();
    }

    private void stepSpringScroll(float dtSec) {
        if (!mScrollSpringActive || mScrollView == null) {
            return;
        }
        double displacement = mScrollPosY - mScrollTargetY;
        if (Math.abs(displacement) < 0.4 && Math.abs(mScrollVelY) < 4.0) {
            mScrollPosY = mScrollTargetY;
            mScrollVelY = 0.0;
            mScrollSpringActive = false;
            mScrollView.scrollTo(0, (int) Math.round(mScrollTargetY));
            return;
        }
        // Critically damped spring (zeta = 1.0): a = -w^2 * x - 2*w*v
        double accel = -(SPRING_OMEGA * SPRING_OMEGA) * displacement - (2.0 * SPRING_OMEGA) * mScrollVelY;
        mScrollVelY += accel * dtSec;
        mScrollPosY += mScrollVelY * dtSec;
        mScrollView.scrollTo(0, (int) Math.round(mScrollPosY));
    }

    private void precomputePlainWeights() {
        int count = mLineHolders.size();
        mPlainWeights = new float[count];
        mPlainTotalWeight = 0f;
        for (int i = 0; i < count; i++) {
            String text = mLineHolders.get(i).line.text;
            int len = text != null ? text.trim().length() : 0;
            mPlainWeights[i] = len <= 1 ? 2f : Math.max(6f, len);
            mPlainTotalWeight += mPlainWeights[i];
        }
    }

    private void stepPlainLyrics() {
        if (mPlainWeights == null || mPlainWeights.length != mLineHolders.size() || mPlainTotalWeight <= 0f) {
            return;
        }
        long durMs = mPlayerUI.getDurationMs();
        long posMs = mPlayerUI.getPositionMs();
        int viewHeight = mScrollView.getHeight();
        int maxScroll = mLyricsListContainer.getHeight() - viewHeight;
        if (durMs <= 0 || posMs < 0 || viewHeight <= 0) {
            return;
        }

        float progress = Math.max(0f, Math.min(1f, (posMs - durMs * 0.06f) / (durMs * 0.86f)));
        float target = progress * mPlainTotalWeight;
        float cumulative = 0f;
        int count = mLineHolders.size();
        int index = count - 1;
        float fraction = 1f;
        for (int i = 0; i < count; i++) {
            if (cumulative + mPlainWeights[i] >= target) {
                index = i;
                fraction = mPlainWeights[i] > 0 ? (target - cumulative) / mPlainWeights[i] : 0f;
                break;
            }
            cumulative += mPlainWeights[i];
        }

        if (index != mPlainCurrentIndex) {
            if (mPlainCurrentIndex >= 0 && mPlainCurrentIndex < count) {
                mLineHolders.get(mPlainCurrentIndex).view.setPlainHighlight(false);
            }
            mLineHolders.get(index).view.setPlainHighlight(true);
            mPlainCurrentIndex = index;
        }

        if (maxScroll <= 0 || mBrowseModeActive) {
            return;
        }

        View line = mLineHolders.get(index).view;
        float lineCenter = line.getTop() + line.getHeight() * fraction;
        int targetY = Math.round(Math.max(0, Math.min(maxScroll, lineCenter - viewHeight / 2f)));
        int currentY = mScrollView.getScrollY();
        int delta = targetY - currentY;
        if (delta != 0) {
            int step = Math.abs(delta) <= 1 ? delta : Math.round(delta * 0.12f);
            if (step == 0) {
                step = delta > 0 ? 1 : -1;
            }
            mScrollView.scrollTo(0, currentY + step);
        }
    }

    // endregion
}
