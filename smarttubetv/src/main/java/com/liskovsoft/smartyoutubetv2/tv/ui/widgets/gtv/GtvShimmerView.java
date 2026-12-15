package com.liskovsoft.smartyoutubetv2.tv.ui.widgets.gtv;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * Placeholder of text lines being loaded: rounded bars with a light sweeping across (skeleton shimmer).
 * Animates only while visible.
 */
public class GtvShimmerView extends View {
    private static final float[] LINE_WIDTHS = {1f, 0.68f};
    private static final int LINE_HEIGHT_DP = 10;
    private static final int LINE_GAP_DP = 10;
    private static final long SWEEP_MS = 1300;
    private final Paint mBasePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mLightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix mLightMatrix = new Matrix();
    private final RectF mRect = new RectF();
    private final float mDensity;
    private ValueAnimator mAnimator;
    private float mProgress;

    public GtvShimmerView(Context context) {
        super(context);
        mDensity = getResources().getDisplayMetrics().density;
        mBasePaint.setColor(Color.argb(0x1F, 0xFF, 0xFF, 0xFF));
    }

    public static int getHeightPx(Context context) {
        float density = context.getResources().getDisplayMetrics().density;
        return (int) ((LINE_WIDTHS.length * LINE_HEIGHT_DP + (LINE_WIDTHS.length - 1) * LINE_GAP_DP) * density);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        // Light band: a third of the width
        float band = w / 3f;
        mLightPaint.setShader(new LinearGradient(0, 0, band, 0,
                new int[] {Color.TRANSPARENT, Color.argb(0x2E, 0xFF, 0xFF, 0xFF), Color.TRANSPARENT}, null, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int width = getWidth();
        float lineHeight = LINE_HEIGHT_DP * mDensity;
        float radius = lineHeight / 2;

        // From fully left of the view to fully right
        float band = width / 3f;
        mLightMatrix.setTranslate(-band + (width + band) * mProgress, 0);
        if (mLightPaint.getShader() != null) {
            mLightPaint.getShader().setLocalMatrix(mLightMatrix);
        }

        float top = 0;
        for (float lineWidth : LINE_WIDTHS) {
            mRect.set(0, top, width * lineWidth, top + lineHeight);
            canvas.drawRoundRect(mRect, radius, radius, mBasePaint);
            canvas.drawRoundRect(mRect, radius, radius, mLightPaint);
            top += lineHeight + LINE_GAP_DP * mDensity;
        }
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        updateAnimation();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        updateAnimation();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        stopAnimation();
    }

    private void updateAnimation() {
        if (androidx.core.view.ViewCompat.isAttachedToWindow(this) && isShown()) {
            startAnimation();
        } else {
            stopAnimation();
        }
    }

    private void startAnimation() {
        if (mAnimator != null) {
            return;
        }

        mAnimator = ValueAnimator.ofFloat(0, 1);
        mAnimator.setDuration(SWEEP_MS);
        mAnimator.setInterpolator(new LinearInterpolator());
        mAnimator.setRepeatCount(ValueAnimator.INFINITE);
        mAnimator.addUpdateListener(animation -> {
            mProgress = (float) animation.getAnimatedValue();
            invalidate();
        });
        mAnimator.start();
    }

    private void stopAnimation() {
        if (mAnimator != null) {
            mAnimator.cancel();
            mAnimator = null;
        }
    }
}
