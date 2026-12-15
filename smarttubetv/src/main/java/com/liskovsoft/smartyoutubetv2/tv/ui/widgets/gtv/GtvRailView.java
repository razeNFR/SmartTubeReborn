package com.liskovsoft.smartyoutubetv2.tv.ui.widgets.gtv;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.widget.ImageViewCompat;

import com.bumptech.glide.Glide;
import com.bumptech.glide.request.RequestOptions;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.ui.music.GtvSidebarMiniPlayer;
import com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle;

import java.util.ArrayList;
import java.util.List;

/**
 * Google TV / Nuvio like icon rail on the left side (not focusable, it reflects the sections menu).
 * When background music is playing, shows a circular album cover with a live progress ring
 * and subtle equalizer directly underneath the Music icon.
 */
public class GtvRailView extends LinearLayout {
    private static final String TINTED = "tinted";
    private static final float MIN_SCALE = 0.55f;
    private static final float MIN_ICON_SCALE = 0.7f;
    private static final long NOW_PLAYING_POLL_MS = 500L;

    private int mSelectedIndex = -1;
    private final List<Item> mItems = new ArrayList<>();
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    @Nullable
    private RailNowPlayingView mNowPlayingView;
    private boolean mPolling;

    private final Runnable mPollRunnable = new Runnable() {
        @Override
        public void run() {
            if (!mPolling) {
                return;
            }
            if (mNowPlayingView != null) {
                mNowPlayingView.refresh();
            }
            mHandler.postDelayed(this, NOW_PLAYING_POLL_MS);
        }
    };

    public static class Item {
        public final int iconResId;
        public final String iconUrl;
        public final int sectionIndex;
        public final boolean isNowPlaying;

        public Item(int iconResId, String iconUrl) {
            this(iconResId, iconUrl, -1, false);
        }

        public Item(int iconResId, String iconUrl, int sectionIndex, boolean isNowPlaying) {
            this.iconResId = iconResId;
            this.iconUrl = iconUrl;
            this.sectionIndex = sectionIndex;
            this.isNowPlaying = isNowPlaying;
        }
    }

    public GtvRailView(Context context) {
        super(context);
        init();
    }

    public GtvRailView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    }

    public void setItems(List<Item> items) {
        mItems.clear();
        mItems.addAll(items);
        removeAllViews();
        mNowPlayingView = null;

        for (Item item : items) {
            if (item.isNowPlaying) {
                RailNowPlayingView np = new RailNowPlayingView(getContext());
                mNowPlayingView = np;
                addView(np);
                continue;
            }

            FrameLayout container = new FrameLayout(getContext());
            ImageView icon = new ImageView(getContext());
            container.addView(icon);

            if (item.iconUrl != null) {
                Glide.with(getContext()).load(item.iconUrl).apply(RequestOptions.circleCropTransform()).into(icon);
            } else if (item.iconResId > 0) {
                icon.setImageResource(item.iconResId);
                icon.setTag(TINTED);
            }

            addView(container);
        }

        applySizes(getHeight());

        int selected = mSelectedIndex;
        mSelectedIndex = -1;
        setSelectedIndex(selected);

        if (mNowPlayingView != null) {
            mNowPlayingView.refresh();
            startPolling();
        } else {
            stopPolling();
        }
    }

    public void refreshNowPlaying() {
        if (mNowPlayingView != null) {
            mNowPlayingView.refresh();
        }
    }

    private void startPolling() {
        if (mPolling || !isAttachedToWindow()) {
            return;
        }
        mPolling = true;
        mHandler.removeCallbacks(mPollRunnable);
        mHandler.postDelayed(mPollRunnable, NOW_PLAYING_POLL_MS);
    }

    private void stopPolling() {
        mPolling = false;
        mHandler.removeCallbacks(mPollRunnable);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (mNowPlayingView != null) {
            startPolling();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        stopPolling();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (h != oldh) {
            post(() -> applySizes(h));
        }
    }

    private void applySizes(int height) {
        int count = getChildCount();
        if (count == 0) {
            return;
        }

        int itemSize = getResources().getDimensionPixelSize(R.dimen.gtv_rail_item_size);
        int iconSize = getResources().getDimensionPixelSize(R.dimen.gtv_rail_icon_size);
        int spacing = getResources().getDimensionPixelSize(R.dimen.gtv_rail_item_spacing);
        int margin = getResources().getDimensionPixelSize(R.dimen.gtv_rail_top_padding);

        float scale = 1f;
        int available = height - margin * 2;
        if (height > 0 && count * (itemSize + spacing) > available) {
            scale = Math.max(MIN_SCALE, available / (float) (count * (itemSize + spacing)));
        }

        int scaledItem = (int) (itemSize * scale);
        int scaledIcon = Math.min((int) (iconSize * Math.max(scale, MIN_ICON_SCALE)), scaledItem);
        int scaledSpacing = (int) (spacing * scale);

        for (int i = 0; i < count; i++) {
            View child = getChildAt(i);
            LayoutParams params = new LayoutParams(scaledItem, scaledItem);
            params.setMargins(0, scaledSpacing / 2, 0, scaledSpacing / 2);
            child.setLayoutParams(params);
            if (child instanceof RailNowPlayingView) {
                ((RailNowPlayingView) child).setTargetSize(scaledItem);
            } else if (child instanceof FrameLayout && ((FrameLayout) child).getChildCount() > 0) {
                View icon = ((FrameLayout) child).getChildAt(0);
                icon.setLayoutParams(new FrameLayout.LayoutParams(scaledIcon, scaledIcon, Gravity.CENTER));
            }
        }
    }

    public void setSelectedIndex(int sectionIndex) {
        mSelectedIndex = sectionIndex;

        for (int i = 0; i < getChildCount() && i < mItems.size(); i++) {
            Item item = mItems.get(i);
            if (item.isNowPlaying) {
                continue;
            }
            FrameLayout container = (FrameLayout) getChildAt(i);
            ImageView icon = (ImageView) container.getChildAt(0);
            int idx = item.sectionIndex >= 0 ? item.sectionIndex : i;
            boolean selected = idx == sectionIndex;

            if (selected) {
                GradientDrawable pill = new GradientDrawable();
                pill.setShape(GradientDrawable.OVAL);
                pill.setColor(ModernCardStyle.getAccentDimColor(getContext()));
                container.setBackground(pill);
            } else {
                container.setBackground(null);
            }

            if (TINTED.equals(icon.getTag())) {
                int tint = selected ? ModernCardStyle.getAccentColor(getContext())
                        : ContextCompat.getColor(getContext(), R.color.gtv_text_secondary);
                ImageViewCompat.setImageTintList(icon, ColorStateList.valueOf(tint));
            }
        }
    }

    /**
     * Circular album art badge with an accent progress ring and animated equalizer (or pause vector)
     * displayed directly under the Music icon when music plays in background.
     */
    private static final class RailNowPlayingView extends FrameLayout {
        private final ImageView mCover;
        private final RingAndBadgeOverlay mOverlay;
        private final float mDensity;
        private String mLoadedUrl;

        RailNowPlayingView(Context context) {
            super(context);
            mDensity = context.getResources().getDisplayMetrics().density;
            int accent = ModernCardStyle.getAccentColor(context);

            mCover = new ImageView(context);
            mCover.setScaleType(ImageView.ScaleType.CENTER_CROP);
            addView(mCover, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));

            mOverlay = new RingAndBadgeOverlay(context, accent);
            addView(mOverlay, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }

        void setTargetSize(int containerSize) {
            int pad = Math.max(Math.round(3.5f * mDensity), Math.round(containerSize * 0.11f));
            LayoutParams lp = new LayoutParams(containerSize - pad * 2, containerSize - pad * 2, Gravity.CENTER);
            mCover.setLayoutParams(lp);
        }

        void refresh() {
            Context ctx = getContext();
            boolean playing = GtvSidebarMiniPlayer.isPlaying(ctx);
            float progress = GtvSidebarMiniPlayer.getProgressFraction(ctx);
            mOverlay.update(progress, playing);

            String url = GtvSidebarMiniPlayer.getCoverUrl(ctx);
            if (url != null && !url.equals(mLoadedUrl)) {
                mLoadedUrl = url;
                try {
                    Glide.with(ctx).load(url).apply(RequestOptions.circleCropTransform()).into(mCover);
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static final class RingAndBadgeOverlay extends View {
        private final Paint mTrackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mArcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mShadePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mBarPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF mArcRect = new RectF();
        private final float mStrokePx;
        private float mProgress;
        private boolean mPlaying;
        private float mPhase;

        RingAndBadgeOverlay(Context context, int accent) {
            super(context);
            float d = context.getResources().getDisplayMetrics().density;
            mStrokePx = 2.2f * d;

            mTrackPaint.setStyle(Paint.Style.STROKE);
            mTrackPaint.setStrokeWidth(mStrokePx);
            mTrackPaint.setColor(0x2EFFFFFF);

            mArcPaint.setStyle(Paint.Style.STROKE);
            mArcPaint.setStrokeWidth(mStrokePx);
            mArcPaint.setStrokeCap(Paint.Cap.ROUND);
            mArcPaint.setColor(accent);

            mShadePaint.setColor(0x5A000000);
            mBarPaint.setColor(Color.WHITE);
        }

        void update(float progress, boolean playing) {
            boolean changed = Math.abs(progress - mProgress) > 0.004f || playing != mPlaying;
            mProgress = progress;
            mPlaying = playing;
            if (changed) {
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) {
                return;
            }
            float cx = w * 0.5f;
            float cy = h * 0.5f;
            float radius = Math.min(w, h) * 0.5f - mStrokePx;

            // Subtle dark scrim inside cover for crisp equalizer contrast
            canvas.drawCircle(cx, cy, Math.max(0f, radius - mStrokePx * 1.4f), mShadePaint);

            // Track ring + live progress arc
            mArcRect.set(cx - radius, cy - radius, cx + radius, cy + radius);
            canvas.drawOval(mArcRect, mTrackPaint);
            if (mProgress > 0f) {
                canvas.drawArc(mArcRect, -90f, 360f * mProgress, false, mArcPaint);
            }

            if (mPlaying) {
                // Crisp 3-bar monochrome equalizer centered in the badge
                float barW = radius * 0.17f;
                float gap = radius * 0.14f;
                float totalW = barW * 3 + gap * 2;
                float startX = cx - totalW * 0.5f;
                float baseY = cy + radius * 0.34f;
                float maxH = radius * 0.68f;
                for (int i = 0; i < 3; i++) {
                    float wave = (float) (0.35 + 0.65 * Math.abs(Math.sin(mPhase + i * 1.15)));
                    float bh = maxH * wave;
                    float x = startX + i * (barW + gap);
                    canvas.drawRoundRect(x, baseY - bh, x + barW, baseY, barW * 0.5f, barW * 0.5f, mBarPaint);
                }
                mPhase += 0.15f;
                postInvalidateDelayed(55);
            } else {
                // Clean monochrome two-bar pause glyph
                float barW = radius * 0.18f;
                float gap = radius * 0.18f;
                float bh = radius * 0.58f;
                float top = cy - bh * 0.5f;
                canvas.drawRoundRect(cx - gap * 0.5f - barW, top, cx - gap * 0.5f, top + bh, barW * 0.4f, barW * 0.4f, mBarPaint);
                canvas.drawRoundRect(cx + gap * 0.5f, top, cx + gap * 0.5f + barW, top + bh, barW * 0.4f, barW * 0.4f, mBarPaint);
            }
        }
    }
}
