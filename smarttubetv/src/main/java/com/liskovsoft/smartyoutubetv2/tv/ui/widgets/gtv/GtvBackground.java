package com.liskovsoft.smartyoutubetv2.tv.ui.widgets.gtv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.liskovsoft.smartyoutubetv2.tv.R;

/**
 * Google TV page background: dark base with a halo of the accent color coming from the top left corner.
 * The halo color follows the accent color.
 */
public final class GtvBackground extends Drawable {
    // Brightness of the accent hue at the corner and in the middle of the halo, then the plain base
    private static final float[] HALO_VALUE = {0.34f, 0.17f};
    private static final float SATURATION_BOOST = 1.5f;
    private static final float[] STOPS = {0f, 0.45f, 0.85f};
    // The halo is an ellipse: wider than high
    private static final float RADIUS_X = 1.2f; // of the width
    private static final float RADIUS_Y = 0.9f; // of the height
    private final Paint mBasePaint = new Paint();
    private final Paint mHaloPaint = new Paint(Paint.DITHER_FLAG);
    private final int mBaseColor;
    private final int mAccentColor;
    private final int[] mColors = new int[STOPS.length];

    private GtvBackground(int baseColor, int accentColor) {
        mBaseColor = baseColor;
        mAccentColor = accentColor;
        mBasePaint.setColor(baseColor);
        // Deep and saturated version of the accent (a light pastel accent would give a greyish halo)
        float[] hsv = new float[3];
        Color.colorToHSV(accentColor, hsv);
        float saturation = Math.min(1f, hsv[1] * SATURATION_BOOST);
        mColors[0] = Color.HSVToColor(new float[] {hsv[0], saturation, HALO_VALUE[0]});
        mColors[1] = Color.HSVToColor(new float[] {hsv[0], saturation * 0.85f, HALO_VALUE[1]});
        mColors[2] = baseColor;
    }

    public static Drawable create(Context context) {
        return new GtvBackground(ContextCompat.getColor(context, R.color.gtv_background), com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle.getAccentColor(context));
    }

    @Override
    protected void onBoundsChange(Rect bounds) {
        super.onBoundsChange(bounds);

        if (bounds.isEmpty()) {
            return;
        }

        // Circle of radius = width, stretched vertically to the wanted ellipse
        float radius = bounds.width() * RADIUS_X;
        RadialGradient halo = new RadialGradient(0, 0, radius, mColors, STOPS, Shader.TileMode.CLAMP);
        Matrix matrix = new Matrix();
        matrix.setScale(1f, bounds.height() * RADIUS_Y / radius);
        matrix.postTranslate(bounds.left, bounds.top);
        halo.setLocalMatrix(matrix);
        mHaloPaint.setShader(halo);
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        Rect bounds = getBounds();
        // Halo shader is opaque (clamps to baseColor): skip redundant full-screen base fill
        canvas.drawRect(bounds, mHaloPaint.getShader() != null ? mHaloPaint : mBasePaint);
    }

    @Override
    public void setAlpha(int alpha) {
        mBasePaint.setAlpha(alpha);
        mHaloPaint.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter colorFilter) {
        mBasePaint.setColorFilter(colorFilter);
        mHaloPaint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.OPAQUE;
    }

    public int getBaseColor() {
        return mBaseColor;
    }

    /**
     * Required: BackgroundManager shares the background between the activities through a copy
     * (getConstantState().newDrawable(), null = crash when the player opens)
     */
    @Override
    public ConstantState getConstantState() {
        return new State(mBaseColor, mAccentColor);
    }

    private static final class State extends ConstantState {
        private final int mBase;
        private final int mAccent;

        State(int base, int accent) {
            mBase = base;
            mAccent = accent;
        }

        @NonNull
        @Override
        public Drawable newDrawable() {
            return new GtvBackground(mBase, mAccent);
        }

        @Override
        public int getChangingConfigurations() {
            return 0;
        }
    }
}
