package com.liskovsoft.smartyoutubetv2.tv.ui.widgets.gtv;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Animatable;
import android.graphics.drawable.Drawable;
import android.view.animation.LinearInterpolator;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.liskovsoft.smartyoutubetv2.tv.R;

/**
 * Google TV loading indicator: a thin accent arc that grows and shrinks while turning.
 * Animatable: started and stopped by the ProgressBar.
 */
public class GtvSpinnerDrawable extends Drawable implements Animatable {
    private static final int SIZE_DP = 32;
    private static final float STROKE_DP = 3f;
    private static final long CYCLE_MS = 1_333; // one grow + shrink of the arc
    private static final float MIN_SWEEP = 12f;
    private static final float MAX_SWEEP = 270f;
    private final Paint mArcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mTrackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mRect = new RectF();
    private final int mSize;
    private final float mStroke;
    private final ValueAnimator mAnimator;
    private float mProgress; // grows without limit: whole cycles + fraction

    public GtvSpinnerDrawable(Context context) {
        float density = context.getResources().getDisplayMetrics().density;
        mSize = (int) (SIZE_DP * density);
        mStroke = STROKE_DP * density;

        mArcPaint.setStyle(Paint.Style.STROKE);
        mArcPaint.setStrokeCap(Paint.Cap.ROUND);
        mArcPaint.setStrokeWidth(mStroke);
        mArcPaint.setColor(com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle.getAccentColor(context));

        mTrackPaint.setStyle(Paint.Style.STROKE);
        mTrackPaint.setStrokeWidth(mStroke);
        mTrackPaint.setColor(0x26FFFFFF);

        mAnimator = ValueAnimator.ofFloat(0, 1);
        mAnimator.setDuration(CYCLE_MS);
        mAnimator.setRepeatCount(ValueAnimator.INFINITE);
        mAnimator.setInterpolator(new LinearInterpolator());
        mAnimator.addUpdateListener(animation -> {
            mProgress = (float) Math.floor(mProgress) + (float) animation.getAnimatedValue();
            invalidateSelf();
        });
        mAnimator.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationRepeat(android.animation.Animator animation) {
                mProgress = (float) Math.floor(mProgress) + 1;
            }
        });
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        float inset = mStroke / 2 + 1;
        mRect.set(getBounds());
        float side = Math.min(mRect.width(), mRect.height());
        float cx = mRect.centerX();
        float cy = mRect.centerY();
        mRect.set(cx - side / 2 + inset, cy - side / 2 + inset, cx + side / 2 - inset, cy + side / 2 - inset);

        // No track: only the arc (lighter)

        // First half: the head runs ahead (arc grows). Second half: the tail catches up (arc shrinks).
        float fraction = mProgress - (float) Math.floor(mProgress);
        float eased = ease(fraction < 0.5f ? fraction * 2 : (fraction - 0.5f) * 2);
        float sweep = fraction < 0.5f ? MIN_SWEEP + (MAX_SWEEP - MIN_SWEEP) * eased : MAX_SWEEP - (MAX_SWEEP - MIN_SWEEP) * eased;
        // The whole arc turns, and each cycle starts where the previous tail ended
        float cycleOffset = (float) Math.floor(mProgress) * (MAX_SWEEP - MIN_SWEEP);
        float tailAdvance = fraction < 0.5f ? 0 : (MAX_SWEEP - MIN_SWEEP) * eased;
        float start = -90 + mProgress * 360 * 0.6f + cycleOffset + tailAdvance;

        canvas.drawArc(mRect, start % 360, sweep, false, mArcPaint);
    }

    private static float ease(float t) {
        return t < 0.5f ? 4 * t * t * t : 1 - (float) Math.pow(-2 * t + 2, 3) / 2;
    }

    @Override
    public int getIntrinsicWidth() {
        return mSize;
    }

    @Override
    public int getIntrinsicHeight() {
        return mSize;
    }

    @Override
    public void start() {
        if (!mAnimator.isStarted()) {
            mAnimator.start();
        }
    }

    @Override
    public void stop() {
        mAnimator.cancel();
    }

    @Override
    public boolean isRunning() {
        return mAnimator.isRunning();
    }

    @Override
    public boolean setVisible(boolean visible, boolean restart) {
        boolean changed = super.setVisible(visible, restart);
        if (visible) {
            start();
        } else {
            stop();
        }
        return changed;
    }

    @Override
    public void setAlpha(int alpha) {
        mArcPaint.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter colorFilter) {
        mArcPaint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
