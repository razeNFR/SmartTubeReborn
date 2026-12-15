package com.liskovsoft.smartyoutubetv2.tv.ui.playback.other;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.content.ContextCompat;
import androidx.leanback.widget.Action;
import androidx.leanback.widget.ObjectAdapter;

import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.smartyoutubetv2.common.misc.SleepTimerManager;
import com.liskovsoft.smartyoutubetv2.tv.R;

/**
 * Google TV player: panel of the less used buttons, opened by the "More" button
 */
public final class GtvMorePanel {
    private static final float MAX_HEIGHT = 0.6f; // of the screen
    private final ViewGroup mRoot;
    private final VideoPlayerGlue mGlue;
    private Runnable mOnLyricsOptionsClicked;
    private Runnable mOnAudioEffectsClicked;
    private View mPanel;
    private View mPreviousFocus;

    public GtvMorePanel(ViewGroup root, VideoPlayerGlue glue) {
        mRoot = root;
        mGlue = glue;
    }

    public void setOnLyricsOptionsListener(Runnable listener) {
        mOnLyricsOptionsClicked = listener;
    }

    public void setOnAudioEffectsListener(Runnable listener) {
        mOnAudioEffectsClicked = listener;
    }

    public boolean isShown() {
        return mPanel != null;
    }

    public void show() {
        ObjectAdapter actions = mGlue.getControlsRow() != null ? mGlue.getControlsRow().getSecondaryActionsAdapter() : null;

        if (mPanel != null || actions == null || actions.size() == 0) {
            return;
        }

        Context context = mRoot.getContext();
        float density = context.getResources().getDisplayMetrics().density;

        LinearLayout list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        int padding = (int) (8 * density);
        list.setPadding(padding, padding, padding, padding);

        View first = null;
        if (mGlue.isMusicMode() && mOnAudioEffectsClicked != null) {
            Action audioOpts = new Action(
                    0x7F00AA01L,
                    getAudioEffectsLabel(context),
                    null,
                    ContextCompat.getDrawable(context, R.drawable.ic_gtv_equalizer));
            View audioRow = createItem(context, audioOpts, density, mOnAudioEffectsClicked);
            list.addView(audioRow);
            first = audioRow;
        }
        if (mGlue.isMusicMode() && mOnLyricsOptionsClicked != null) {
            Action lyricsOpts = new Action(
                    R.id.action_lyrics,
                    context.getString(R.string.music_lyrics_options),
                    null,
                    ContextCompat.getDrawable(context, R.drawable.ic_gtv_lyrics));
            View row = createItem(context, lyricsOpts, density, mOnLyricsOptionsClicked);
            list.addView(row);
            if (first == null) { first = row; }
        }
        // Quick Sleep Timer (Off / End of track / 15 / 30 / 45 / 60 min)
        Action sleepAction = new Action(
                R.id.action_screen_dimming,
                getSleepTimerLabel(context),
                null,
                ContextCompat.getDrawable(context, R.drawable.ic_gtv_sleep));
        View sleepRow = createItem(context, sleepAction, density, () -> showSleepTimerDialog(context));
        list.addView(sleepRow);
        if (first == null) {
            first = sleepRow;
        }
        for (int i = 0; i < actions.size(); i++) {
            Object item = actions.get(i);
            if (item instanceof Action) {
                View row = createItem(context, (Action) item, density, null);
                list.addView(row);
                if (first == null) {
                    first = row;
                }
            }
        }

        ScrollView scroll = new ScrollView(context) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int maxHeight = (int) (mRoot.getHeight() * MAX_HEIGHT);
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST));
            }
        };
        scroll.setVerticalScrollBarEnabled(false);
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(20 * density);
        background.setColor(0xF5141720);
        background.setStroke(Math.max(1, (int) (1.2f * density)), com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle.getAccentDimColor(context));
        scroll.setBackground(background);
        scroll.addView(list);

        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                (int) (300 * density), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
        params.rightMargin = (int) (48 * density);
        params.bottomMargin = (int) (110 * density);

        // Above the player rows (they have an elevation)
        if (android.os.Build.VERSION.SDK_INT >= 21) {
            scroll.setElevation(48 * density);
        }

        mPreviousFocus = mRoot.findFocus();
        mPanel = scroll;
        mRoot.addView(scroll, params);

        if (first != null) {
            first.requestFocus();
        }
    }

    public void hide() {
        if (mPanel == null) {
            return;
        }

        mRoot.removeView(mPanel);
        mPanel = null;

        if (mPreviousFocus != null && androidx.core.view.ViewCompat.isAttachedToWindow(mPreviousFocus)) {
            mPreviousFocus.requestFocus();
        }
        mPreviousFocus = null;
    }

    private static String getAudioEffectsLabel(Context context) {
        String base = context.getString(R.string.music_audio_effects);
        boolean norm = com.liskovsoft.smartyoutubetv2.common.misc.MusicAudioSettings.isNormalizerEnabled(context);
        boolean eq = com.liskovsoft.smartyoutubetv2.common.misc.MusicAudioSettings.isEqualizerEnabled(context);
        if (norm && eq) {
            return base + " · Norm + EQ";
        } else if (norm) {
            return base + " · Norm";
        } else if (eq) {
            return base + " · EQ";
        }
        return base;
    }

    private static String getSleepTimerLabel(Context context) {
        String base = context.getString(R.string.music_sleep_timer);
        if (SleepTimerManager.isEndOfTrack()) {
            return base + " · " + context.getString(R.string.music_sleep_end_of_track);
        }
        int rem = SleepTimerManager.getRemainingMinutes();
        if (rem > 0) {
            return base + " · " + context.getString(R.string.music_sleep_min, rem);
        }
        return base;
    }

    private static void showSleepTimerDialog(Context context) {
        float d = context.getResources().getDisplayMetrics().density;
        int accent = com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle.getAccentColor(context);

        android.app.Dialog dialog = new android.app.Dialog(context);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
            dialog.getWindow().setDimAmount(0.6f);
        }

        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        int p = (int) (20 * d);
        card.setPadding(p, p, p, (int) (14 * d));
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setCornerRadius(20 * d);
        cardBg.setColor(0xF5151923);
        cardBg.setStroke(Math.max(1, (int) (1.2f * d)), (accent & 0x00FFFFFF) | 0x44000000);
        card.setBackground(cardBg);

        TextView title = new TextView(context);
        title.setText(R.string.music_sleep_timer);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        title.setTextColor(android.graphics.Color.WHITE);
        title.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
        title.setPadding((int) (6 * d), 0, (int) (6 * d), (int) (12 * d));
        card.addView(title);

        final int[] minutesOpts = {0, -1, 15, 30, 45, 60};
        View firstBtn = null;
        int curMode = SleepTimerManager.getMode();
        int curRem = SleepTimerManager.getRemainingMinutes();

        for (int opt : minutesOpts) {
            String label;
            boolean selected;
            if (opt == 0) {
                label = context.getString(R.string.music_sleep_off);
                selected = curMode == SleepTimerManager.MODE_OFF;
            } else if (opt == -1) {
                label = context.getString(R.string.music_sleep_end_of_track);
                selected = curMode == SleepTimerManager.MODE_END_OF_TRACK;
            } else if (opt == 60) {
                label = context.getString(R.string.music_sleep_1h);
                selected = curMode == SleepTimerManager.MODE_COUNTDOWN && curRem > 45;
            } else {
                label = context.getString(R.string.music_sleep_min, opt);
                selected = curMode == SleepTimerManager.MODE_COUNTDOWN && Math.abs(curRem - opt) <= 5;
            }

            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setFocusable(true);
            row.setFocusableInTouchMode(true);
            row.setPadding((int) (14 * d), (int) (10 * d), (int) (14 * d), (int) (10 * d));

            ImageView check = new ImageView(context);
            check.setImageResource(R.drawable.ic_gtv_check);
            check.setColorFilter(accent);
            check.setVisibility(selected ? View.VISIBLE : View.INVISIBLE);
            int csz = (int) (18 * d);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(csz, csz);
            clp.rightMargin = (int) (10 * d);
            row.addView(check, clp);

            TextView btn = new TextView(context);
            btn.setText(label);
            btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            btn.setTextColor(selected ? accent : 0xFFE8EAED);
            row.addView(btn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            GradientDrawable focused = new GradientDrawable();
            focused.setCornerRadius(12 * d);
            focused.setColor(0xFF23293A);
            focused.setStroke(Math.max(2, (int) (1.5f * d)), accent);
            android.graphics.drawable.StateListDrawable bg = new android.graphics.drawable.StateListDrawable();
            bg.addState(new int[] {android.R.attr.state_focused}, focused);
            bg.addState(new int[] {}, new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
            row.setBackground(bg);

            row.setOnFocusChangeListener((v, hasFocus) -> {
                btn.setTextColor(hasFocus ? android.graphics.Color.WHITE : (selected ? accent : 0xFFE8EAED));
                check.setColorFilter(hasFocus ? android.graphics.Color.WHITE : accent);
            });
            row.setOnClickListener(v -> {
                dialog.dismiss();
                if (opt == 0) {
                    SleepTimerManager.cancel();
                    MessageHelpers.showMessage(context, context.getString(R.string.music_sleep_timer) + " : " + context.getString(R.string.music_sleep_off));
                } else if (opt == -1) {
                    SleepTimerManager.setEndOfTrack();
                    MessageHelpers.showMessage(context, R.string.music_sleep_active_track);
                } else {
                    SleepTimerManager.setMinutes(opt);
                    MessageHelpers.showMessage(context, context.getString(R.string.music_sleep_active_min, opt));
                }
            });

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams((int) (320 * d), ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = (int) (4 * d);
            card.addView(row, lp);
            if (firstBtn == null) {
                firstBtn = row;
            }
        }

        dialog.setContentView(card);
        dialog.show();
        if (firstBtn != null) {
            firstBtn.requestFocus();
        }
    }

    private boolean isInPanel(View view) {
        for (View v = view; v != null; v = v.getParent() instanceof View ? (View) v.getParent() : null) {
            if (v == mPanel) {
                return true;
            }
        }
        return false;
    }

    private View createItem(Context context, Action action, float density, Runnable customClick) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setFocusable(true);
        row.setFocusableInTouchMode(true);
        int accent = com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle.getAccentColor(context);
        GradientDrawable focusedPill = new GradientDrawable();
        focusedPill.setCornerRadius(14 * density);
        focusedPill.setColor(0xFF23293A);
        focusedPill.setStroke(Math.max(2, (int) (1.5f * density)), accent);

        android.graphics.drawable.StateListDrawable itemBg = new android.graphics.drawable.StateListDrawable();
        itemBg.addState(new int[] {android.R.attr.state_focused}, focusedPill);
        itemBg.addState(new int[] {}, new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
        row.setBackground(itemBg);
        row.setPadding((int) (14 * density), 0, (int) (14 * density), 0);
        row.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) (44 * density)));

        ImageView icon = new ImageView(context);
        icon.setImageDrawable(action.getIcon());
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int iconSize = (int) (22 * density);
        row.addView(icon, new LinearLayout.LayoutParams(iconSize, iconSize));

        TextView label = new TextView(context);
        label.setText(action.getLabel1());
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setTextColor(0xFFC4C7CC);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        labelParams.setMarginStart((int) (14 * density));
        row.addView(label, labelParams);

        row.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) {
                icon.setColorFilter(accent);
                label.setTextColor(0xFFFFFFFF);
            } else {
                icon.clearColorFilter();
                label.setTextColor(0xFFC4C7CC);
            }
            // Long labels scroll on the focused item
            label.setEllipsize(hasFocus ? TextUtils.TruncateAt.MARQUEE : TextUtils.TruncateAt.END);
            label.setMarqueeRepeatLimit(-1);
            label.setSelected(hasFocus);
        });

        row.setOnClickListener(v -> {
            hide();
            if (customClick != null) {
                customClick.run();
            } else {
                mGlue.onActionClicked(action);
            }
        });

        row.setOnKeyListener((v, keyCode, event) -> {
            if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE
                    || keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (event.getAction() == KeyEvent.ACTION_UP && (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE)) {
                    hide();
                }
                return true; // stays in the panel, BACK closes it
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                View next = v.focusSearch(keyCode == KeyEvent.KEYCODE_DPAD_UP ? View.FOCUS_UP : View.FOCUS_DOWN);
                return next == null || !isInPanel(next); // no escape to the player rows
            }
            return false;
        });

        return row;
    }
}
