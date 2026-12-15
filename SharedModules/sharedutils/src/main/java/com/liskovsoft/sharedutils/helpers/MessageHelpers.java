package com.liskovsoft.sharedutils.helpers;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import com.liskovsoft.sharedutils.R;

public class MessageHelpers {
    private static final int MAX_LEN = 300;
    private static final int CLEANUP_TIMEOUT_MS = 5_000;
    private static @Nullable Toast sLastToast;
    private static final Runnable sCleanupContext = MessageHelpers::cancelToasts;
    private static final Handler sHandler = new Handler(Looper.getMainLooper());
    private static float sTextSize;
    private static int sAccentColor = 0xFFFF5252;

    public static void setAccentColor(int accentColor) {
        if (accentColor != 0) {
            sAccentColor = accentColor;
        }
    }

    public static void showMessage(final Context ctx, final String TAG, final Throwable ex) {
        showMessage(ctx, TAG + ": %s", Helpers.toString(ex));
    }

    public static void showMessage(final Context ctx, final String template, Object... params) {
        showMessage(ctx, String.format(template, params));
    }

    public static void showMessage(final Context ctx, final String msg) {
        showMessage(ctx, msg, false);
    }

    public static void showMessage(final Context ctx, final String msg, final boolean isLong) {
        if (ctx == null || msg == null || msg.isEmpty()) {
            return;
        }

        final Context context = ctx.getApplicationContext(); // memory leak fix

        Runnable toast = () -> {
            try {
                String finalMsg = Helpers.ellipsize(msg, MAX_LEN);
                Toast currentToast = Toast.makeText(context, finalMsg, isLong ? Toast.LENGTH_LONG : Toast.LENGTH_SHORT);
                fixTextSize(currentToast, context, finalMsg);
                addAndCancelPrev(currentToast);
                currentToast.show();

                setupCleanup();
            } catch (Exception ex) { // NPE fix
                ex.printStackTrace();
            }
        };

        if (Looper.myLooper() == Looper.getMainLooper()) {
            toast.run();
        } else {
            new Handler(Looper.getMainLooper()).post(toast);
        }
    }

    /**
     * Shows toast message.<br/>
     * Uses resource id as message.
     * @param ctx context
     * @param resId resource id
     */
    public static void showMessage(Context ctx, int resId) {
        if (ctx != null) {
            showMessage(ctx, ctx.getResources().getString(resId));
        }
    }

    /**
     * Shows formatted toast message.<br/>
     * Uses resource id as message.
     * @param ctx context
     * @param resId resource id
     * @param formatArgs format arguments
     */
    public static void showMessage(Context ctx, int resId, Object... formatArgs) {
        if (ctx != null) {
            showMessage(ctx, ctx.getResources().getString(resId, formatArgs));
        }
    }

    /**
     * Shows long toast message.<br/>
     * Uses resource id as message.
     * @param ctx context
     * @param resId resource id
     */
    public static void showLongMessage(Context ctx, int resId) {
        if (ctx != null) {
            showLongMessage(ctx, ctx.getResources().getString(resId));
        }
    }

    public static void showLongMessage(Context ctx, String msg) {
        if (ctx != null) {
            showMessage(ctx, msg, true);
        }
    }

    public static void showLongMessage(Context ctx, String template, Object... params) {
        if (ctx != null) {
            showMessage(ctx, String.format(template, params), true);
        }
    }

    public static void showLongMessageEndPause(Context context, int resId) {
        showLongMessage(context, resId);

        try {
            Thread.sleep(5_000);
        } catch (InterruptedException e) {
            e.printStackTrace();
        }
    }

    public static void cancelToasts() {
        if (sLastToast != null) {
            sLastToast.cancel();
            sLastToast = null;
        }
    }

    private static boolean isAppInForeground() {
        try {
            android.app.ActivityManager.RunningAppProcessInfo info = new android.app.ActivityManager.RunningAppProcessInfo();
            android.app.ActivityManager.getMyMemoryState(info);
            return info.importance <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
        } catch (Throwable ignored) {
            return true;
        }
    }

    private static void fixTextSize(Toast toast, Context context, CharSequence fallbackMsg) {
        if (sTextSize == 0) {
            // Maintain text size between app rebooting
            sTextSize = context.getResources().getDimension(R.dimen.dialog_text_size);
        }

        // Android 11+ (API 30+) suppresses custom-view Toasts posted while the app is in the background
        if (android.os.Build.VERSION.SDK_INT >= 30 && !isAppInForeground()) {
            return;
        }

        try {
            float density = context.getResources().getDisplayMetrics().density;
            TextView existingTextView = extractMessageView(toast);
            CharSequence text = existingTextView != null ? existingTextView.getText() : fallbackMsg;
            if (text != null && text.length() > 0) {
                android.widget.LinearLayout pill = new android.widget.LinearLayout(context);
                pill.setOrientation(android.widget.LinearLayout.HORIZONTAL);
                pill.setGravity(android.view.Gravity.CENTER_VERTICAL);
                int padH = (int) (18 * density);
                int padV = (int) (10 * density);
                pill.setPadding(padH, padV, padH, padV);

                android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
                bg.setCornerRadius(24 * density);
                bg.setColor(0xEE141722);
                int r = android.graphics.Color.red(sAccentColor);
                int g = android.graphics.Color.green(sAccentColor);
                int b = android.graphics.Color.blue(sAccentColor);
                bg.setStroke(Math.max(1, (int) (1.5f * density)), android.graphics.Color.argb(0xAA, r, g, b));
                pill.setBackground(bg);

                android.view.View dot = new android.view.View(context);
                android.graphics.drawable.GradientDrawable dotBg = new android.graphics.drawable.GradientDrawable();
                dotBg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
                dotBg.setColor(sAccentColor);
                dot.setBackground(dotBg);
                int dotSize = (int) (8 * density);
                android.widget.LinearLayout.LayoutParams dotParams = new android.widget.LinearLayout.LayoutParams(dotSize, dotSize);
                dotParams.setMarginEnd((int) (10 * density));
                pill.addView(dot, dotParams);

                TextView tv = new TextView(context);
                tv.setText(text);
                tv.setTextColor(0xFFF3F4F6);
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
                tv.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
                tv.setMaxLines(3);
                pill.addView(tv);

                toast.setGravity(android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL, 0, (int) (36 * density));
                toast.setView(pill);
                return;
            }
        } catch (Throwable ignored) {
            // Fallback to default toast styling
        }

        TextView messageTextView = extractMessageView(toast);

        if (messageTextView != null) {
            messageTextView.setTextSize(TypedValue.COMPLEX_UNIT_PX, sTextSize);
        }
    }

    private static void addAndCancelPrev(Toast newToast) {
        cancelToasts();

        sLastToast = newToast;
    }

    private static @Nullable TextView extractMessageView(Toast toast) {
        ViewGroup group = (ViewGroup) toast.getView();

        if (group == null) {
            return null;
        }

        return (TextView) group.getChildAt(0);
    }

    private static void setupCleanup() {
        sHandler.removeCallbacks(sCleanupContext);
        sHandler.postDelayed(sCleanupContext, CLEANUP_TIMEOUT_MS);
    }
}
