package com.liskovsoft.smartyoutubetv2.tv.ui.widgets.gtv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

import androidx.leanback.widget.VerticalGridView;

/**
 * Grid whose items fade out at its top edge. The fade erases the items (transparency),
 * so it works over any background (the Google TV halo), unlike a band painted in the background color.
 */
public class FadingVerticalGridView extends VerticalGridView {
    private final Paint mFadePaint = new Paint();
    private int mFadeHeight;

    public FadingVerticalGridView(Context context) {
        super(context);
    }

    public FadingVerticalGridView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public FadingVerticalGridView(Context context, AttributeSet attrs, int defStyle) {
        super(context, attrs, defStyle);
    }

    public void setTopFadeHeight(int heightPx) {
        mFadeHeight = heightPx;
        // Opaque at the edge = fully erased, transparent at the bottom of the fade = untouched
        mFadePaint.setShader(heightPx > 0 ? new LinearGradient(0, 0, 0, heightPx, Color.BLACK, Color.TRANSPARENT, Shader.TileMode.CLAMP) : null);
        mFadePaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
        invalidate();
    }

    /**
     * NOTE: draw() is skipped for the grids without background (willNotDraw), the children are drawn here
     */
    @Override
    protected void dispatchDraw(Canvas canvas) {
        int width = getWidth();
        int fade = Math.min(mFadeHeight, getHeight());

        // Nothing scrolled under the top edge: no fade (keeps the zoomed focused card of the first row intact)
        if (fade <= 0 || width <= 0 || isAtTop()) {
            super.dispatchDraw(canvas);
            return;
        }

        // Under the fade: as usual
        int save = canvas.save();
        canvas.clipRect(0, fade, width, getHeight());
        super.dispatchDraw(canvas);
        canvas.restoreToCount(save);

        // The fade band only goes through an offscreen layer and ONLY draws children intersecting [0, fade)
        save = android.os.Build.VERSION.SDK_INT >= 21
                ? canvas.saveLayer(0, 0, width, fade, null)
                : canvas.saveLayer(0, 0, width, fade, null, Canvas.ALL_SAVE_FLAG);
        long drawingTime = getDrawingTime();
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == VISIBLE && child.getTop() < fade && child.getBottom() > 0) {
                drawChild(canvas, child, drawingTime);
            }
        }
        canvas.drawRect(0, 0, width, fade, mFadePaint);
        canvas.restoreToCount(save);
    }

    private boolean isAtTop() {
        View first = getChildCount() > 0 ? getChildAt(0) : null;
        return first == null || (getChildAdapterPosition(first) == 0 && first.getTop() >= getPaddingTop() - 1);
    }
}
