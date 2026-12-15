package com.liskovsoft.smartyoutubetv2.tv.ui.widgets.gtv;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import androidx.annotation.Nullable;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Frosted glass for Android TV: captures a tiny downscaled snapshot on UI thread,
 * then runs the 3-pass box blur off the main thread so menu open animations stay 60fps.
 */
public final class GtvBlur {
    private static final int DOWNSCALE = 10;
    private static final int RADIUS = 5;
    private static final int PASSES = 2;

    private static final Handler sMain = new Handler(Looper.getMainLooper());
    private static final ExecutorService sBlurExec = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "SmartTube-GtvBlur");
        t.setDaemon(true);
        return t;
    });
    private static final AtomicLong sSeq = new AtomicLong(0);

    public interface Callback {
        void onBlurred(@Nullable Bitmap bitmap);
    }

    private GtvBlur() {}

    @Nullable
    public static Bitmap snapshot(View view, int width) {
        return snapshot(view, width, null);
    }

    @Nullable
    public static Bitmap snapshot(View view, int width, @Nullable Drawable background) {
        Bitmap raw = captureRaw(view, width, background);
        if (raw != null) {
            blur(raw);
        }
        return raw;
    }

    /**
     * Captures a small downscaled snapshot quickly on the UI thread, blurs off-thread,
     * and delivers the latest blurred bitmap on the main thread (stale requests auto-dropped).
     */
    public static void snapshotAsync(View view, int width, @Nullable Drawable background, Callback callback) {
        final Bitmap raw = captureRaw(view, width, background);
        if (raw == null) {
            return;
        }
        final long seq = sSeq.incrementAndGet();
        sBlurExec.execute(() -> {
            if (seq != sSeq.get()) {
                raw.recycle();
                return;
            }
            try {
                blur(raw);
            } catch (RuntimeException ignored) {
                raw.recycle();
                return;
            }
            sMain.post(() -> {
                if (seq != sSeq.get()) {
                    raw.recycle();
                    return;
                }
                callback.onBlurred(raw);
            });
        });
    }

    @Nullable
    private static Bitmap captureRaw(View view, int width, @Nullable Drawable background) {
        if (view == null || view.getWidth() == 0 || view.getHeight() == 0 || width <= 0) {
            return null;
        }

        int w = Math.max(1, width / DOWNSCALE);
        int h = Math.max(1, view.getHeight() / DOWNSCALE);

        try {
            Bitmap bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            canvas.scale(1f / DOWNSCALE, 1f / DOWNSCALE);
            if (background != null) {
                Rect bounds = background.copyBounds();
                background.setBounds(0, 0, view.getWidth(), view.getHeight());
                background.draw(canvas);
                background.setBounds(bounds);
            }
            view.draw(canvas);
            return bitmap;
        } catch (OutOfMemoryError | RuntimeException e) {
            return null;
        }
    }

    private static void blur(Bitmap bitmap) {
        int w = bitmap.getWidth();
        int h = bitmap.getHeight();
        int[] pixels = new int[w * h];
        int[] tmp = new int[w * h];
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h);

        for (int pass = 0; pass < PASSES; pass++) {
            boxBlur(pixels, tmp, w, h, true);
            boxBlur(tmp, pixels, w, h, false);
        }

        bitmap.setPixels(pixels, 0, w, 0, 0, w, h);
    }

    private static void boxBlur(int[] in, int[] out, int w, int h, boolean horizontal) {
        int lines = horizontal ? h : w;
        int length = horizontal ? w : h;
        int window = RADIUS * 2 + 1;

        for (int line = 0; line < lines; line++) {
            int a = 0, r = 0, g = 0, b = 0;

            for (int i = -RADIUS; i <= RADIUS; i++) {
                int p = in[index(line, clamp(i, length), w, horizontal)];
                a += p >>> 24; r += (p >> 16) & 0xFF; g += (p >> 8) & 0xFF; b += p & 0xFF;
            }

            for (int i = 0; i < length; i++) {
                out[index(line, i, w, horizontal)] = ((a / window) << 24) | ((r / window) << 16) | ((g / window) << 8) | (b / window);

                int pOut = in[index(line, clamp(i - RADIUS, length), w, horizontal)];
                int pIn = in[index(line, clamp(i + RADIUS + 1, length), w, horizontal)];
                a += (pIn >>> 24) - (pOut >>> 24);
                r += ((pIn >> 16) & 0xFF) - ((pOut >> 16) & 0xFF);
                g += ((pIn >> 8) & 0xFF) - ((pOut >> 8) & 0xFF);
                b += (pIn & 0xFF) - (pOut & 0xFF);
            }
        }
    }

    private static int index(int line, int pos, int w, boolean horizontal) {
        return horizontal ? line * w + pos : pos * w + line;
    }

    private static int clamp(int value, int length) {
        return value < 0 ? 0 : value >= length ? length - 1 : value;
    }
}
