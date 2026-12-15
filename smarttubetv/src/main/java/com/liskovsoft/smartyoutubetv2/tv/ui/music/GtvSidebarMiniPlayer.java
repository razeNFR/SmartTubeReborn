package com.liskovsoft.smartyoutubetv2.tv.ui.music;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.bumptech.glide.Glide;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.PlaybackPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.views.PlaybackView;
import com.liskovsoft.smartyoutubetv2.common.app.views.ViewManager;
import com.liskovsoft.smartyoutubetv2.common.misc.MusicHelper;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle;

/**
 * Compact Google TV Mini-Player card embedded directly beneath "Music" inside the Leanback sidebar.
 * Pure monochrome Material vector icons, crisp focus states matching gtv_menu_item_background,
 * zero emojis, zero screen obstruction.
 */
public final class GtvSidebarMiniPlayer extends LinearLayout {
    private static final long POLL_MS = 500L;

    public interface OnVisibilityChangedListener {
        void onVisibilityChanged(boolean active);
    }

    private final float mDensity;
    private final int mAccent;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final LinearLayout mTrackButton;
    private final ImageView mCover;
    private final EqOverlayView mEq;
    private final TextView mTitle;
    private final TextView mArtist;
    private final ThinProgressView mProgress;
    private final ImageView mPlayPauseBtn;

    @Nullable
    private OnVisibilityChangedListener mListener;
    @Nullable
    private Runnable mOnClosedByUser;
    private String mLoadedCoverUrl;
    private boolean mLastActive;
    private boolean mPolling;

    private final Runnable mPollRunnable = new Runnable() {
        @Override
        public void run() {
            if (!mPolling) {
                return;
            }
            refresh();
            mHandler.postDelayed(this, POLL_MS);
        }
    };

    public static boolean isActive(@Nullable Context context) {
        if (context == null || !MusicHelper.isMiniPlayerEnabled(context)) {
            return false;
        }
        PlaybackView player = PlaybackPresenter.instance(context).getView();
        Video video = player != null ? player.getVideo() : null;
        return player != null
                && player.isEngineInitialized()
                && player.isEngineBlocked()
                && video != null
                && MusicHelper.isMusic(video);
    }

    public static float getProgressFraction(@Nullable Context context) {
        if (context == null) {
            return 0f;
        }
        PlaybackView player = PlaybackPresenter.instance(context).getView();
        if (player == null || !player.isEngineInitialized()) {
            return 0f;
        }
        long dur = player.getDurationMs();
        long pos = player.getPositionMs();
        return dur > 0 ? Math.max(0f, Math.min(1f, (float) pos / (float) dur)) : 0f;
    }

    public static boolean isPlaying(@Nullable Context context) {
        if (context == null) {
            return false;
        }
        PlaybackView player = PlaybackPresenter.instance(context).getView();
        return player != null && player.isEngineInitialized() && player.isPlaying();
    }

    @Nullable
    public static String getCoverUrl(@Nullable Context context) {
        if (context == null) {
            return null;
        }
        PlaybackView player = PlaybackPresenter.instance(context).getView();
        Video video = player != null ? player.getVideo() : null;
        return video != null ? video.getCardImageUrl() : null;
    }

    public GtvSidebarMiniPlayer(@NonNull Context context) {
        super(context);
        mDensity = context.getResources().getDisplayMetrics().density;
        mAccent = ModernCardStyle.getAccentColor(context);

        setOrientation(VERTICAL);
        setClipChildren(false);
        setClipToPadding(false);
        setPadding(dp(10), dp(10), dp(10), dp(10));

        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setCornerRadius(dp(14));
        cardBg.setColor(0x16FFFFFF);
        cardBg.setStroke(Math.max(1, dp(1)), 0x1FFFFFFF);
        setBackground(cardBg);

        // 1. Top clickable track info row (OK -> reopen fullscreen player)
        mTrackButton = new LinearLayout(context);
        mTrackButton.setOrientation(HORIZONTAL);
        mTrackButton.setGravity(Gravity.CENTER_VERTICAL);
        mTrackButton.setFocusable(true);
        mTrackButton.setFocusableInTouchMode(true);
        mTrackButton.setPadding(dp(6), dp(6), dp(8), dp(6));

        GradientDrawable trackNormal = new GradientDrawable();
        trackNormal.setCornerRadius(dp(10));
        trackNormal.setColor(Color.TRANSPARENT);
        GradientDrawable trackFocused = new GradientDrawable();
        trackFocused.setCornerRadius(dp(10));
        trackFocused.setColor(0xFF262C3B);
        trackFocused.setStroke(dp(1.5f), 0xFFF1F3F4);
        StateListDrawable trackBg = new StateListDrawable();
        trackBg.addState(new int[] {android.R.attr.state_focused}, trackFocused);
        trackBg.addState(new int[] {}, trackNormal);
        mTrackButton.setBackground(trackBg);

        FrameLayout coverWrap = new FrameLayout(context);
        GradientDrawable coverShape = new GradientDrawable();
        coverShape.setCornerRadius(dp(7));
        coverShape.setColor(0xFF1F2430);
        coverWrap.setBackground(coverShape);
        if (Build.VERSION.SDK_INT >= 21) {
            coverWrap.setClipToOutline(true);
        }

        mCover = new ImageView(context);
        mCover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        coverWrap.addView(mCover, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        mEq = new EqOverlayView(context, mAccent);
        coverWrap.addView(mEq, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        mTrackButton.addView(coverWrap, new LayoutParams(dp(38), dp(38)));

        LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(VERTICAL);
        LayoutParams textLp = new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textLp.leftMargin = dp(10);
        mTrackButton.addView(texts, textLp);

        mTitle = new TextView(context);
        mTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        mTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        mTitle.setTextColor(0xFFE8EAED);
        mTitle.setSingleLine(true);
        mTitle.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(mTitle);

        mArtist = new TextView(context);
        mArtist.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        mArtist.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        mArtist.setTextColor(0xFF9AA0A6);
        mArtist.setSingleLine(true);
        mArtist.setEllipsize(TextUtils.TruncateAt.END);
        mArtist.setPadding(0, dp(1), 0, 0);
        texts.addView(mArtist);

        ImageView expandIcon = new ImageView(context);
        expandIcon.setImageResource(R.drawable.ic_gtv_open_in_full);
        expandIcon.setColorFilter(0xFF9AA0A6);
        LayoutParams expLp = new LayoutParams(dp(14), dp(14));
        expLp.leftMargin = dp(6);
        mTrackButton.addView(expandIcon, expLp);

        mTrackButton.setOnFocusChangeListener((v, hasFocus) -> {
            mTitle.setTextColor(hasFocus ? Color.WHITE : 0xFFE8EAED);
            mTitle.setEllipsize(hasFocus ? TextUtils.TruncateAt.MARQUEE : TextUtils.TruncateAt.END);
            mTitle.setMarqueeRepeatLimit(-1);
            mTitle.setSelected(hasFocus);
            expandIcon.setColorFilter(hasFocus ? mAccent : 0xFF9AA0A6);
        });
        mTrackButton.setOnClickListener(v -> ViewManager.instance(getContext()).startView(PlaybackView.class));

        addView(mTrackButton, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 2. Thin progress bar
        mProgress = new ThinProgressView(context, mAccent);
        LayoutParams progLp = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2.5f));
        progLp.topMargin = dp(7);
        progLp.bottomMargin = dp(8);
        progLp.leftMargin = dp(4);
        progLp.rightMargin = dp(4);
        addView(mProgress, progLp);

        // 3. Controls row: Prev, Play/Pause, Next, Close (pure monochrome Material vectors)
        LinearLayout controls = new LinearLayout(context);
        controls.setOrientation(HORIZONTAL);
        controls.setGravity(Gravity.CENTER);

        controls.addView(createControlBtn(R.drawable.ic_gtv_prev, false, () -> {
            PlaybackPresenter.instance(getContext()).onPreviousClicked();
            mHandler.postDelayed(this::refresh, 220);
        }), createBtnLp(false));

        mPlayPauseBtn = createControlBtn(R.drawable.ic_gtv_pause, true, () -> {
            PlaybackView player = PlaybackPresenter.instance(getContext()).getView();
            if (player != null) {
                player.setPlayWhenReady(!player.getPlayWhenReady());
                refresh();
            }
        });
        controls.addView(mPlayPauseBtn, createBtnLp(true));

        controls.addView(createControlBtn(R.drawable.ic_gtv_next, false, () -> {
            PlaybackPresenter.instance(getContext()).onNextClicked();
            mHandler.postDelayed(this::refresh, 220);
        }), createBtnLp(false));

        controls.addView(createControlBtn(R.drawable.ic_gtv_close, false, () -> {
            PlaybackView player = PlaybackPresenter.instance(getContext()).getView();
            if (player != null) {
                player.setPlayWhenReady(false);
                player.blockEngine(false);
                player.finishReally();
            }
            refresh();
            if (mOnClosedByUser != null) {
                mOnClosedByUser.run();
            }
        }), createBtnLp(false));

        addView(controls, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        setVisibility(GONE);
    }

    public void setOnVisibilityChangedListener(@Nullable OnVisibilityChangedListener listener) {
        mListener = listener;
    }

    public void setOnClosedByUser(@Nullable Runnable onClosed) {
        mOnClosedByUser = onClosed;
    }

    public boolean refresh() {
        Context ctx = getContext();
        boolean active = isActive(ctx);
        boolean changed = active != mLastActive;
        mLastActive = active;

        if (!active) {
            if (getVisibility() != GONE) {
                setVisibility(GONE);
            }
            mEq.setPlaying(false);
            if (changed && mListener != null) {
                mListener.onVisibilityChanged(false);
            }
            return false;
        }

        if (getVisibility() != VISIBLE) {
            setVisibility(VISIBLE);
        }

        PlaybackView player = PlaybackPresenter.instance(ctx).getView();
        Video video = player != null ? player.getVideo() : null;
        if (player != null && video != null) {
            boolean playing = player.isPlaying();
            mEq.setPlaying(playing);
            mPlayPauseBtn.setImageResource(playing ? R.drawable.ic_gtv_pause : R.drawable.ic_gtv_play);

            String title = MusicHelper.getTitle(video);
            String artist = MusicHelper.getArtist(video);
            mTitle.setText(!TextUtils.isEmpty(title) ? title : (video.title != null ? video.title : ""));
            mArtist.setText(!TextUtils.isEmpty(artist) ? artist : "");

            long dur = player.getDurationMs();
            long pos = player.getPositionMs();
            mProgress.setProgress(dur > 0 ? Math.max(0f, Math.min(1f, (float) pos / (float) dur)) : 0f);

            String coverUrl = video.getCardImageUrl();
            if (coverUrl != null && !coverUrl.equals(mLoadedCoverUrl)) {
                mLoadedCoverUrl = coverUrl;
                try {
                    Glide.with(ctx).load(coverUrl).into(mCover);
                } catch (Exception ignored) {
                }
            }
        }

        if (changed && mListener != null) {
            mListener.onVisibilityChanged(true);
        }
        return true;
    }

    public void startPolling() {
        mPolling = true;
        refresh();
        mHandler.removeCallbacks(mPollRunnable);
        mHandler.postDelayed(mPollRunnable, POLL_MS);
    }

    public void stopPolling() {
        mPolling = false;
        mHandler.removeCallbacks(mPollRunnable);
        mEq.setPlaying(false);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        startPolling();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopPolling();
        super.onDetachedFromWindow();
    }

    private LayoutParams createBtnLp(boolean primary) {
        int size = dp(primary ? 36 : 32);
        LayoutParams lp = new LayoutParams(size, size);
        lp.leftMargin = dp(4);
        lp.rightMargin = dp(4);
        return lp;
    }

    private ImageView createControlBtn(@DrawableRes int iconRes, boolean primary, Runnable onClick) {
        ImageView btn = new ImageView(getContext());
        btn.setImageResource(iconRes);
        btn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        btn.setFocusable(true);
        btn.setFocusableInTouchMode(true);
        int pad = dp(primary ? 7 : 6);
        btn.setPadding(pad, pad, pad, pad);

        int normalIconTint = primary ? Color.WHITE : 0xFFC4C7CC;
        btn.setColorFilter(normalIconTint);

        GradientDrawable normal = new GradientDrawable();
        normal.setShape(GradientDrawable.OVAL);
        normal.setColor(primary ? 0x26FFFFFF : 0x12FFFFFF);

        GradientDrawable focused = new GradientDrawable();
        focused.setShape(GradientDrawable.OVAL);
        focused.setColor(0xFFF1F3F4);

        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[] {android.R.attr.state_focused}, focused);
        bg.addState(new int[] {}, normal);
        btn.setBackground(bg);

        btn.setOnFocusChangeListener((v, hasFocus) -> {
            btn.setColorFilter(hasFocus ? 0xFF101318 : normalIconTint);
            v.animate().scaleX(hasFocus ? 1.1f : 1f).scaleY(hasFocus ? 1.1f : 1f).setDuration(100).start();
        });
        btn.setOnClickListener(v -> onClick.run());
        return btn;
    }

    private int dp(float v) {
        return Math.round(v * mDensity);
    }

    private static final class ThinProgressView extends View {
        private final Paint mTrack = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mFill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float mProgress;

        ThinProgressView(Context context, int accent) {
            super(context);
            mTrack.setColor(0x22FFFFFF);
            mFill.setColor(accent);
        }

        void setProgress(float progress) {
            if (Math.abs(progress - mProgress) > 0.002f) {
                mProgress = progress;
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            float r = h * 0.5f;
            canvas.drawRoundRect(0, 0, w, h, r, r, mTrack);
            if (mProgress > 0f) {
                canvas.drawRoundRect(0, 0, Math.max(h, w * mProgress), h, r, r, mFill);
            }
        }
    }

    private static final class EqOverlayView extends View {
        private final Paint mShade = new Paint();
        private final Paint mBar = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean mPlaying;
        private float mPhase;

        EqOverlayView(Context context, int accent) {
            super(context);
            mShade.setColor(0x4D000000);
            mBar.setColor(accent);
        }

        void setPlaying(boolean playing) {
            if (mPlaying != playing) {
                mPlaying = playing;
                setVisibility(playing ? VISIBLE : GONE);
                if (playing) {
                    postInvalidateOnAnimation();
                }
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (!mPlaying) {
                return;
            }
            int w = getWidth();
            int h = getHeight();
            canvas.drawRect(0, 0, w, h, mShade);

            float barW = w * 0.11f;
            float gap = w * 0.09f;
            float totalW = barW * 3 + gap * 2;
            float startX = (w - totalW) * 0.5f;
            float baseY = h * 0.78f;
            float maxH = h * 0.50f;

            for (int i = 0; i < 3; i++) {
                float wave = (float) (0.35 + 0.65 * Math.abs(Math.sin(mPhase + i * 1.15)));
                float bh = maxH * wave;
                float x = startX + i * (barW + gap);
                canvas.drawRoundRect(x, baseY - bh, x + barW, baseY, barW * 0.5f, barW * 0.5f, mBar);
            }
            mPhase += 0.14f;
            postInvalidateDelayed(50);
        }
    }
}
