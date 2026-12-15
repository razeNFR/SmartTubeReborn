package com.liskovsoft.smartyoutubetv2.tv.ui.music;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;

/**
 * Generates crisp, cached 1:1 cover artwork matching YouTube Music's auto-playlist aesthetic
 * (such as "Liked music" {@code liked-music-@576.png}) for synthetic YouTube Music playlists like History.
 */
public final class MusicArtGenerator {
    private static final int COVER_SIZE = 576;
    private static final int BACKDROP_SIZE = 24;

    private static volatile Bitmap sHistoryCover;
    private static volatile Bitmap sHistoryBackdrop;

    private MusicArtGenerator() {
    }

    public static Bitmap getHistoryCoverBitmap() {
        Bitmap bmp = sHistoryCover;
        if (bmp != null && !bmp.isRecycled()) {
            return bmp;
        }
        synchronized (MusicArtGenerator.class) {
            if (sHistoryCover != null && !sHistoryCover.isRecycled()) {
                return sHistoryCover;
            }
            sHistoryCover = renderHistoryCover();
            return sHistoryCover;
        }
    }

    public static Bitmap getHistoryBackdropBitmap() {
        Bitmap bmp = sHistoryBackdrop;
        if (bmp != null && !bmp.isRecycled()) {
            return bmp;
        }
        synchronized (MusicArtGenerator.class) {
            if (sHistoryBackdrop != null && !sHistoryBackdrop.isRecycled()) {
                return sHistoryBackdrop;
            }
            sHistoryBackdrop = Bitmap.createScaledBitmap(getHistoryCoverBitmap(), BACKDROP_SIZE, BACKDROP_SIZE, true);
            return sHistoryBackdrop;
        }
    }

    private static Bitmap renderHistoryCover() {
        Bitmap bitmap = Bitmap.createBitmap(COVER_SIZE, COVER_SIZE, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);

        // 1. Rich multi-stop diagonal YouTube Music gradient (deep indigo -> royal violet -> cyan-slate)
        Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        bgPaint.setShader(new LinearGradient(
                0f, 0f, COVER_SIZE, COVER_SIZE,
                new int[] {0xFF1A1238, 0xFF392376, 0xFF1B4D72},
                new float[] {0f, 0.52f, 1f},
                Shader.TileMode.CLAMP));
        canvas.drawRect(0f, 0f, COVER_SIZE, COVER_SIZE, bgPaint);

        // 2. Subtle ambient radial glows matching YouTube Music pbg playlist covers
        Paint glowTop = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        glowTop.setShader(new RadialGradient(
                COVER_SIZE * 0.22f, COVER_SIZE * 0.20f, COVER_SIZE * 0.65f,
                new int[] {0x55A855F7, 0x00A855F7},
                null, Shader.TileMode.CLAMP));
        canvas.drawRect(0f, 0f, COVER_SIZE, COVER_SIZE, glowTop);

        Paint glowBottom = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        glowBottom.setShader(new RadialGradient(
                COVER_SIZE * 0.82f, COVER_SIZE * 0.80f, COVER_SIZE * 0.62f,
                new int[] {0x4838BDF8, 0x0038BDF8},
                null, Shader.TileMode.CLAMP));
        canvas.drawRect(0f, 0f, COVER_SIZE, COVER_SIZE, glowBottom);

        // 3. Soft ambient halo behind the central glyph for depth
        float cx = COVER_SIZE * 0.515f; // slight optical offset to balance left arrow head
        float cy = COVER_SIZE * 0.50f;
        float radius = 128f;

        Paint centerGlow = new Paint(Paint.ANTI_ALIAS_FLAG);
        centerGlow.setShader(new RadialGradient(
                cx, cy, radius * 1.45f,
                new int[] {0x26FFFFFF, 0x00FFFFFF},
                null, Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, radius * 1.45f, centerGlow);

        // 4. Crisp Material rounded History icon (counter-clockwise circular arrow + clock hands)
        Paint shadowPaint = createStrokePaint(26f, 0x30000000);
        Paint iconPaint = createStrokePaint(26f, Color.WHITE);

        drawHistoryGlyph(canvas, cx, cy + 5f, radius, shadowPaint);
        drawHistoryGlyph(canvas, cx, cy, radius, iconPaint);

        return bitmap;
    }

    private static Paint createStrokePaint(float strokeWidth, int color) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(strokeWidth);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setColor(color);
        return paint;
    }

    private static void drawHistoryGlyph(Canvas canvas, float cx, float cy, float r, Paint paint) {
        // Circular arc from 9 o'clock (180 deg) sweeping clockwise 312 deg to bottom-left (132 deg)
        RectF oval = new RectF(cx - r, cy - r, cx + r, cy + r);
        canvas.drawArc(oval, 180f, 312f, false, paint);

        // Rounded counter-clockwise chevron arrowhead at 9 o'clock pointing downward
        float arrowX = cx - r;
        float arrowTipY = cy + 8f;
        Path arrow = new Path();
        arrow.moveTo(arrowX - 36f, arrowTipY - 34f);
        arrow.lineTo(arrowX, arrowTipY);
        arrow.lineTo(arrowX + 36f, arrowTipY - 34f);
        canvas.drawPath(arrow, paint);

        // Clock hands at center (12 o'clock vertical -> 4 o'clock angled)
        Path hands = new Path();
        hands.moveTo(cx, cy - r * 0.48f);
        hands.lineTo(cx, cy);
        hands.lineTo(cx + r * 0.36f, cy + r * 0.23f);
        canvas.drawPath(hands, paint);
    }
}
