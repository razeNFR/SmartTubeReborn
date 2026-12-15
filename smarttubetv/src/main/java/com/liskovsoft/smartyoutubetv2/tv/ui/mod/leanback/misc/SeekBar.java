/*
 * Copyright (C) 2017 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.liskovsoft.smartyoutubetv2.tv.ui.mod.leanback.misc;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Build.VERSION;
import android.os.Bundle;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import androidx.annotation.RestrictTo;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.leanback.R;
import com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.SeekBarSegment;

import java.util.ArrayList;
import java.util.List;

import static androidx.annotation.RestrictTo.Scope.LIBRARY_GROUP;

/**
 * Replacement of SeekBar, has two bar heights and two thumb size when focused/not_focused.
 * The widget does not deal with KeyEvent, it's client's responsibility to set a key listener.
 * @hide
 */
@RestrictTo(LIBRARY_GROUP)
public final class SeekBar extends View {
    /**
     * @hide
     */
    @RestrictTo(LIBRARY_GROUP)
    public abstract static class AccessibilitySeekListener {
        /**
         * Called to perform AccessibilityNodeInfoCompat.ACTION_SCROLL_FORWARD
         */
        public abstract boolean onAccessibilitySeekForward();
        /**
         * Called to perform AccessibilityNodeInfoCompat.ACTION_SCROLL_BACKWARD
         */
        public abstract boolean onAccessibilitySeekBackward();
        /**
         * Touch event handling
         */
        public abstract boolean onAccessibilitySeekProgress(int progress);
    }

    private static class SeekBarRectangle {
        public final RectF rect = new RectF();
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    }

    private final RectF mProgressRect = new RectF();
    private final RectF mSecondProgressRect = new RectF();
    private final RectF mBackgroundRect = new RectF();
    private final Paint mSecondProgressPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mProgressPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mBackgroundPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mKnobPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private int mProgress;
    private int mSecondProgress;
    private int mMax;
    private int mKnobx;

    private int mActiveRadius;
    private int mBarHeight;
    private int mActiveBarHeight;
    private final List<SeekBarRectangle> mSeekBarRectangles = new ArrayList<>();

    private AccessibilitySeekListener mAccessibilitySeekListener;

    public SeekBar(Context context, AttributeSet attrs) {
        super(context, attrs);
        setWillNotDraw(false);
        mBackgroundPaint.setColor(Color.GRAY);
        mSecondProgressPaint.setColor(Color.LTGRAY);
        mProgressPaint.setColor(Color.RED);
        mKnobPaint.setColor(Color.WHITE);
        mBarHeight = context.getResources().getDimensionPixelSize(
                R.dimen.lb_playback_transport_progressbar_bar_height);
        mActiveBarHeight = context.getResources().getDimensionPixelSize(
                R.dimen.lb_playback_transport_progressbar_active_bar_height);
        mActiveRadius = context.getResources().getDimensionPixelSize(
                R.dimen.lb_playback_transport_progressbar_active_radius);

        // Cinema modern seek bar: sleek 4dp track at rest, thickens to 7dp with crisp glowing playhead dot when focused
        mIsModern = ModernCardStyle.isEnabled(context);
        if (mIsModern) {
            float density = context.getResources().getDisplayMetrics().density;
            mBarHeight = Math.max(4, Math.round(4f * density));
            mActiveBarHeight = Math.max(7, Math.round(7f * density));
            mActiveRadius = Math.max(7, Math.round(7f * density));
            mBackgroundPaint.setColor(Color.argb(0x38, 0xFF, 0xFF, 0xFF));
            mKnobHaloPaint.setColor(0x38FFFFFF);
        }
    }

    private final boolean mIsModern;

    /**
     * Google TV: x of the current position (the seek preview is centered on it)
     */
    public float getProgressX() {
        return mProgressRect.right;
    }


    /**
     * Set radius in pixels for thumb when SeekBar is focused.
     */
    public void setActiveRadius(int radius) {
        mActiveRadius = radius;
        calculate();
    }

    /**
     * Set horizontal bar height in pixels when SeekBar is not focused.
     */
    public void setBarHeight(int barHeight) {
        mBarHeight = barHeight;
        calculate();
    }

    /**
     * Set horizontal bar height in pixels when SeekBar is focused.
     */
    public void setActiveBarHeight(int activeBarHeight) {
        mActiveBarHeight = activeBarHeight;
        calculate();
    }

    @Override
    protected void onFocusChanged(boolean gainFocus,
            int direction, Rect previouslyFocusedRect) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect);
        calculate();
        //calculateSegments();
    }

    @Override
    protected void onSizeChanged(final int w, final int h, final int oldw, final int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        calculate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (mIsModern) {
            drawModern(canvas);
            return;
        }

        final int radius = isFocused() ? mActiveRadius : mBarHeight / 2;
        canvas.drawRoundRect(mBackgroundRect, radius, radius, mBackgroundPaint);
        if (mSecondProgressRect.right > mSecondProgressRect.left) {
            canvas.drawRoundRect(mSecondProgressRect, radius, radius, mSecondProgressPaint);
        }
        canvas.drawRoundRect(mProgressRect, radius, radius, mProgressPaint);

        for (SeekBarRectangle rectangle : mSeekBarRectangles) {
            canvas.drawRoundRect(rectangle.rect, radius, radius, rectangle.paint);
        }

        if (!mIsModern) {
            canvas.drawCircle(mKnobx, getHeight() / 2, radius, mKnobPaint);
        }
    }

    private final RectF mModernRect = new RectF();
    private final RectF mSegmentGapRect = new RectF();
    private final android.graphics.Path mTrackClipPath = new android.graphics.Path();
    private final Paint mSegmentGapPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mKnobHaloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private List<SeekBarSegment> mRawSegments;

    /**
     * Cinema modern seek bar: rounded track, buffer and watched progress with SponsorBlock capsules
     * and a crisp pure-white glowing playhead dot when focused (subtle micro-dot at rest).
     */
    private void drawModern(Canvas canvas) {
        float radius = mBackgroundRect.height() / 2f;
        canvas.drawRoundRect(mBackgroundRect, radius, radius, mBackgroundPaint);

        float buffer = Math.max(mSecondProgressRect.right, mProgressRect.right);
        if (buffer > mBackgroundRect.left) {
            mModernRect.set(mBackgroundRect.left, mBackgroundRect.top, Math.min(buffer, mBackgroundRect.right), mBackgroundRect.bottom);
            canvas.drawRoundRect(mModernRect, radius, radius, mSecondProgressPaint);
        }

        if (mProgressRect.right > mBackgroundRect.left) {
            mModernRect.set(mBackgroundRect.left, mBackgroundRect.top, Math.min(mProgressRect.right, mBackgroundRect.right), mBackgroundRect.bottom);
            canvas.drawRoundRect(mModernRect, radius, radius, mProgressPaint);
        }

        if (!mSeekBarRectangles.isEmpty() && mBackgroundRect.width() > 0) {
            int saveCount = canvas.save();
            mTrackClipPath.reset();
            mTrackClipPath.addRoundRect(mBackgroundRect, radius, radius, android.graphics.Path.Direction.CW);
            if (android.os.Build.VERSION.SDK_INT >= 18) {
                canvas.clipPath(mTrackClipPath);
            }

            float density = getResources().getDisplayMetrics().density;
            float gap = Math.max(1.5f, 1.5f * density);
            mSegmentGapPaint.setColor(0xCC0A0C12);

            for (SeekBarRectangle rectangle : mSeekBarRectangles) {
                mSegmentGapRect.set(
                        Math.max(mBackgroundRect.left, rectangle.rect.left - gap),
                        mBackgroundRect.top,
                        Math.min(mBackgroundRect.right, rectangle.rect.right + gap),
                        mBackgroundRect.bottom);
                canvas.drawRoundRect(mSegmentGapRect, radius, radius, mSegmentGapPaint);
                canvas.drawRoundRect(rectangle.rect, radius, radius, rectangle.paint);
            }
            canvas.restoreToCount(saveCount);
        }

        // Playhead dot: prominent white dot + soft halo when focused, crisp minimal dot when unfocused
        if (mMax > 0 && mBackgroundRect.width() > 0) {
            float density = getResources().getDisplayMetrics().density;
            float cy = mBackgroundRect.centerY();
            float cx = Math.max(mBackgroundRect.left, Math.min(mProgressRect.right, mBackgroundRect.right));
            if (isFocused()) {
                canvas.drawCircle(cx, cy, 9.5f * density, mKnobHaloPaint);
                canvas.drawCircle(cx, cy, 6.0f * density, mKnobPaint);
            } else if (mProgressRect.right > mBackgroundRect.left + density) {
                canvas.drawCircle(cx, cy, 3.0f * density, mKnobPaint);
            }
        }
    }

    /**
     * Set progress within 0 and {@link #getMax()}
     */
    public void setProgress(int progress) {
        if (progress > mMax) {
            progress = mMax;
        } else if (progress < 0) {
            progress = 0;
        }
        mProgress = progress;
        calculate();
    }

    /**
     * Set secondary progress within 0 and {@link #getMax()}
     */
    public void setSecondaryProgress(int progress) {
        if (progress > mMax) {
            progress = mMax;
        } else if (progress < 0) {
            progress = 0;
        }
        mSecondProgress = progress;
        calculate();
    }

    /**
     * Get progress within 0 and {@link #getMax()}
     */
    public int getProgress() {
        return mProgress;
    }

    /**
     * Get secondary progress within 0 and {@link #getMax()}
     */
    public int getSecondProgress() {
        return mSecondProgress;
    }

    /**
     * Get max value.
     */
    public int getMax() {
        return mMax;
    }

    /**
     * Set max value.
     */
    public void setMax(int max) {
        this.mMax = max;
        calculate();
    }

    /**
     * Set color for progress.
     */
    public void setProgressColor(int color) {
        mProgressPaint.setColor(color);
    }

    /**
     * Set color for second progress which is usually for buffering indication.
     */
    public void setSecondaryProgressColor(int color) {
        // Google TV: the buffer is a lighter track (not the theme color)
        mSecondProgressPaint.setColor(mIsModern ? Color.argb(0x66, 0xFF, 0xFF, 0xFF) : color);
    }

    /**
     * Set color for second progress which is usually for buffering indication.
     */
    public int getSecondaryProgressColor() {
        return mSecondProgressPaint.getColor();
    }

    private void calculate() {
        final int barHeight = isFocused() ? mActiveBarHeight : mBarHeight;

        final int width = getWidth();
        final int height = getHeight();
        final int verticalPadding = (height - barHeight) / 2;

        mBackgroundRect.set(mBarHeight / 2, verticalPadding,
                width - mBarHeight / 2, height - verticalPadding);

        final int radius = isFocused() ? mActiveRadius : mBarHeight / 2;
        final int progressWidth = width - radius * 2;
        final float progressPixels = mProgress / (float) mMax * progressWidth;
        mProgressRect.set(mBarHeight / 2, verticalPadding, mBarHeight / 2 + progressPixels,
                height - verticalPadding);

        final float secondProgressPixels = mSecondProgress / (float) mMax * progressWidth;
        mSecondProgressRect.set(mProgressRect.right, verticalPadding,
                mBarHeight / 2 + secondProgressPixels, height - verticalPadding);

        mKnobx = radius + (int) progressPixels;

        if (mRawSegments != null) {
            rebuildSegments(verticalPadding, height - verticalPadding);
        } else {
            for (SeekBarRectangle seekBarRectangle : mSeekBarRectangles) {
                seekBarRectangle.rect.set(seekBarRectangle.rect.left, verticalPadding, seekBarRectangle.rect.right, height - verticalPadding);
            }
        }

        invalidate();
    }

    @Override
    public CharSequence getAccessibilityClassName() {
        return SeekBar.class.getName();
    }

    public void setAccessibilitySeekListener(AccessibilitySeekListener listener) {
        mAccessibilitySeekListener = listener;
    }

    @Override
    public boolean performAccessibilityAction(int action, Bundle arguments) {
        if (mAccessibilitySeekListener != null) {
            switch (action) {
                case AccessibilityNodeInfoCompat.ACTION_SCROLL_FORWARD:
                    return mAccessibilitySeekListener.onAccessibilitySeekForward();
                case AccessibilityNodeInfoCompat.ACTION_SCROLL_BACKWARD:
                    return mAccessibilitySeekListener.onAccessibilitySeekBackward();
            }
        }
        return super.performAccessibilityAction(action, arguments);
    }

    public void setSegments(List<SeekBarSegment> segments) {
        mRawSegments = segments;
        calculateSegments(segments);
    }

    private void calculateSegments(List<SeekBarSegment> segments) {
        if (segments == null) {
            mSeekBarRectangles.clear();
            invalidate();
            return;
        }

        final int barHeight = isFocused() ? mActiveBarHeight : mBarHeight;
        final int height = getHeight();
        final int verticalPadding = (height - barHeight) / 2;
        rebuildSegments(verticalPadding, height - verticalPadding);
        invalidate();
    }

    private void rebuildSegments(int top, int bottom) {
        mSeekBarRectangles.clear();
        if (mRawSegments == null || getWidth() <= 0) {
            return;
        }

        float trackLeft = mBackgroundRect.left > 0 ? mBackgroundRect.left : mBarHeight / 2f;
        float trackRight = mBackgroundRect.right > trackLeft ? mBackgroundRect.right : getWidth() - mBarHeight / 2f;
        float trackWidth = trackRight - trackLeft;
        if (trackWidth <= 0) {
            return;
        }

        for (SeekBarSegment segment : mRawSegments) {
            if (segment == null || segment.endProgress < 0 || segment.startProgress < 0 || segment.startProgress >= 1) {
                continue;
            }

            float endProgress = Math.min(segment.endProgress, 1f);
            float leftPixels = trackLeft + segment.startProgress * trackWidth;
            float rightPixels = trackLeft + endProgress * trackWidth;

            // Bookmark or chapter tick minimum width
            float minWidth = mIsModern ? Math.max(4f, mBarHeight * 0.85f) : mBarHeight / 2f;
            if (rightPixels - leftPixels < minWidth) {
                rightPixels = Math.min(trackRight, leftPixels + minWidth);
            }

            SeekBarRectangle rect = new SeekBarRectangle();
            rect.rect.set(leftPixels, top, rightPixels, bottom);
            rect.paint.setColor(mIsModern ? modernizeSegmentColor(segment.color) : segment.color);
            mSeekBarRectangles.add(rect);
        }
    }

    /**
     * Replaces harsh neon VGA SponsorBlock colors (#00FF00, #00FFFF, #FFFF00, #FF00FF) with
     * a cohesive, modern SmartTube Reborn palette.
     */
    private static int modernizeSegmentColor(int color) {
        int r = Color.red(color);
        int g = Color.green(color);
        int b = Color.blue(color);

        // Chapter tick (black)
        if (r < 30 && g < 30 && b < 30) {
            return 0xD90B0D13;
        }
        // Sponsor (pure green #00FF00 / #00D400) -> Soft Emerald #34D399
        if (r < 80 && g > 170 && b < 110) {
            return 0xEB34D399;
        }
        // Intro / Intermission (cyan #00FFFF) -> Soft Sky Cyan #38BDF8
        if (r < 80 && g > 170 && b > 170) {
            return 0xEB38BDF8;
        }
        // Self-promo (yellow #FFFF00) -> Warm Amber #FBBF24
        if (r > 190 && g > 180 && b < 90) {
            return 0xEBFBBF24;
        }
        // Interaction reminder / Filler (magenta/purple #FF00FF / #CC00FF) -> Soft Rose/Pink #F472B6
        if (r > 160 && g < 100 && b > 160) {
            return 0xEBF472B6;
        }
        // Outro / Credits (blue #0000FF / #0202ED) -> Soft Indigo #818CF8
        if (r < 80 && g < 100 && b > 170) {
            return 0xEB818CF8;
        }
        // Preview / Offtopic (orange/red) -> Coral #FB7185
        if (r > 190 && g < 140 && b < 100) {
            return 0xEBFB7185;
        }
        return Color.argb(0xEB, r, g, b);
    }

    // Touch interceptor

    private int mScaledTouchSlop;
    private int mPaddingLeft;
    private int mPaddingRight;
    private int mTouchProgressOffset;
    private float mTouchDownX;
    private boolean mIsDragging;

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getAction()) {
            case MotionEvent.ACTION_DOWN:
                mTouchDownX = event.getX();
                startDrag(event);
                break;

            case MotionEvent.ACTION_MOVE:
                if (mIsDragging) {
                    trackTouchEvent(event);
                } else {
                    final float x = event.getX();
                    if (Math.abs(x - mTouchDownX) > mScaledTouchSlop) {
                        startDrag(event);
                    }
                }
                break;

            case MotionEvent.ACTION_UP:
                if (mIsDragging) {
                    trackTouchEvent(event);
                    onStopTrackingTouch();
                    setPressed(false);
                } else {
                    // Touch up when we never crossed the touch slop threshold should
                    // be interpreted as a tap-seek to that location.
                    onStartTrackingTouch();
                    trackTouchEvent(event);
                    onStopTrackingTouch();
                }
                // ProgressBar doesn't know to repaint the thumb drawable
                // in its inactive state when the touch stops (because the
                // value has not apparently changed)
                invalidate();
                break;

            case MotionEvent.ACTION_CANCEL:
                if (mIsDragging) {
                    onStopTrackingTouch();
                    setPressed(false);
                }
                invalidate(); // see above explanation
                break;
        }
        return true;
    }

    private void startDrag(MotionEvent event) {
        setPressed(true);

        onStartTrackingTouch();
        trackTouchEvent(event);
        attemptClaimDrag();
    }

    private void setHotspot(float x, float y) {
        if (VERSION.SDK_INT < 21) {
            return;
        }

        final Drawable bg = getBackground();
        if (bg != null) {
            bg.setHotspot(x, y);
        }
    }
    
    private void trackTouchEvent(MotionEvent event) {
        final int x = Math.round(event.getX());
        final int y = Math.round(event.getY());
        final int width = getWidth();
        final int availableWidth = width;

        final float scale;
        float progress = 0.0f;
        if (x < mPaddingLeft) {
            scale = 0.0f;
        } else if (x > width - mPaddingRight) {
            scale = 1.0f;
        } else {
            scale = (x - mPaddingLeft) / (float) availableWidth;
            progress = mTouchProgressOffset;
        }

        final int range = getMax() - getMin();
        progress += scale * range + getMin();

        setHotspot(x, y);
        setProgress(Math.round(progress));
        if (mAccessibilitySeekListener != null) {
            mAccessibilitySeekListener.onAccessibilitySeekProgress(mProgress);
        }
    }

    /**
     * Tries to claim the user's drag motion, and requests disallowing any
     * ancestors from stealing events in the drag.
     */
    private void attemptClaimDrag() {
        //if (mParent != null) {
        //    mParent.requestDisallowInterceptTouchEvent(true);
        //}
    }

    /**
     * This is called when the user has started touching this widget.
     */
    void onStartTrackingTouch() {
        mIsDragging = true;
    }

    /**
     * This is called when the user either releases his touch or the touch is
     * canceled.
     */
    void onStopTrackingTouch() {
        mIsDragging = false;
    }

    public synchronized int getMin() {
        return 0;
    }
}
