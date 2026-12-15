package com.liskovsoft.smartyoutubetv2.tv.ui.playback.other;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.drawable.DrawableCompat;

import com.liskovsoft.smartyoutubetv2.common.misc.MusicAudioSettings;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle;

import java.util.Locale;

/**
 * Google TV dark-glass Music-only Audio & Effects panel (LiMusic-inspired):
 * - Global Music Volume Normalizer toggle (with live current-track loudness badge)
 * - 10-Band Graphic Equalizer toggle + 9 presets + real-time TV D-pad 10-band sliders
 *
 * All adjustments apply instantaneously on the live ExoPlayer audio stream without restarting playback.
 */
public final class GtvMusicAudioDialog {
    private static final int[] PRESET_TITLE_RES = {
            R.string.music_eq_preset_flat,
            R.string.music_eq_preset_bass,
            R.string.music_eq_preset_pop,
            R.string.music_eq_preset_rock,
            R.string.music_eq_preset_electronic,
            R.string.music_eq_preset_hiphop,
            R.string.music_eq_preset_acoustic,
            R.string.music_eq_preset_vocal,
            R.string.music_eq_preset_custom
    };

    private final Context mContext;
    private final float mDensity;
    private final int mAccent;
    private final Typeface mMediumFont = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final Typeface mBoldFont = Typeface.create("sans-serif-medium", Typeface.BOLD);

    private Dialog mDialog;
    private TextView mTrackAdjustBadge;
    private TextView mNormStatusPill;
    private TextView mEqStatusPill;
    private TextView mEqSubtitle;
    private final TextView[] mPresetChips = new TextView[MusicAudioSettings.PRESET_COUNT];
    private HorizontalScrollView mPresetScroll;
    private final EqBandView[] mBandViews = new EqBandView[MusicAudioSettings.BAND_COUNT];
    private TextView mHintText;

    private int mEditingBandIndex = -1;

    private GtvMusicAudioDialog(@NonNull Context context) {
        mContext = context;
        mDensity = context.getResources().getDisplayMetrics().density;
        mAccent = ModernCardStyle.getAccentColor(context);
        MusicAudioSettings.ensureLoaded(context);
    }

    public static void show(Context context) {
        if (context == null) {
            return;
        }
        new GtvMusicAudioDialog(context).open();
    }

    private void open() {
        mDialog = new Dialog(mContext);
        mDialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        if (mDialog.getWindow() != null) {
            mDialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            mDialog.getWindow().setDimAmount(0.55f);
        }

        DisplayMetrics dm = mContext.getResources().getDisplayMetrics();
        int cardWidth = Math.min((int) (780 * mDensity), (int) (dm.widthPixels * 0.90f));

        LinearLayout card = new LinearLayout(mContext);
        card.setOrientation(LinearLayout.VERTICAL);
        int padH = dp(24);
        int padV = dp(20);
        card.setPadding(padH, padV, padH, dp(16));
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setCornerRadius(dp(22));
        cardBg.setColor(0xF5141822);
        cardBg.setStroke(Math.max(1, dp(1.2f)), (mAccent & 0x00FFFFFF) | 0x44000000);
        card.setBackground(cardBg);

        // 1. Header row (icon + title + live track normalization badge)
        card.addView(buildHeaderRow(), new LinearLayout.LayoutParams(cardWidth - padH * 2, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 2. Top controls row (Normalizer toggle | Equalizer toggle | Reset)
        LinearLayout topRow = buildTopControlsRow();
        LinearLayout.LayoutParams topLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topLp.topMargin = dp(14);
        card.addView(topRow, topLp);

        // 3. Preset chips row
        mPresetScroll = buildPresetsRow();
        LinearLayout.LayoutParams presetLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        presetLp.topMargin = dp(12);
        card.addView(mPresetScroll, presetLp);

        // 4. 10-Band interactive graphic EQ tray
        View eqTray = buildEqBandsTray();
        LinearLayout.LayoutParams trayLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(188));
        trayLp.topMargin = dp(12);
        card.addView(eqTray, trayLp);

        // 5. D-pad helper footer
        mHintText = new TextView(mContext);
        mHintText.setText(R.string.music_audio_hint_nav);
        mHintText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        mHintText.setTextColor(0x8AFFFFFF);
        mHintText.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hintLp.topMargin = dp(10);
        card.addView(mHintText, hintLp);

        // Intercept BACK while in band edit mode so first BACK exits edit mode cleanly
        mDialog.setOnKeyListener((dialog, keyCode, event) -> {
            if ((keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) && mEditingBandIndex >= 0) {
                if (event.getAction() == KeyEvent.ACTION_UP) {
                    setEditingBand(-1);
                }
                return true;
            }
            return false;
        });

        refreshAllUi();
        mDialog.setContentView(card);
        mDialog.show();

        // Focus Normalizer toggle initially for fast 1-click access
        if (topRow.getChildCount() > 0) {
            topRow.getChildAt(0).requestFocus();
        }
    }

    private View buildHeaderRow() {
        LinearLayout header = new LinearLayout(mContext);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        ImageView icon = new ImageView(mContext);
        Drawable d = ContextCompat.getDrawable(mContext, R.drawable.ic_gtv_equalizer);
        if (d != null) {
            d = DrawableCompat.wrap(d.mutate());
            DrawableCompat.setTint(d, mAccent);
            icon.setImageDrawable(d);
        }
        int iconSize = dp(24);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(iconSize, iconSize);
        iconLp.rightMargin = dp(10);
        header.addView(icon, iconLp);

        TextView title = new TextView(mContext);
        title.setText(R.string.music_audio_effects);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
        title.setTextColor(Color.WHITE);
        title.setTypeface(mBoldFont);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        mTrackAdjustBadge = new TextView(mContext);
        mTrackAdjustBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        mTrackAdjustBadge.setTypeface(mMediumFont);
        mTrackAdjustBadge.setTextColor(0xD8FFFFFF);
        mTrackAdjustBadge.setPadding(dp(10), dp(4), dp(10), dp(4));
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setCornerRadius(dp(12));
        badgeBg.setColor(0x22FFFFFF);
        mTrackAdjustBadge.setBackground(badgeBg);
        header.addView(mTrackAdjustBadge);

        return header;
    }

    private LinearLayout buildTopControlsRow() {
        LinearLayout row = new LinearLayout(mContext);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        // Card 1: Volume Normalizer toggle
        LinearLayout normCard = createToggleCard(
                mContext.getString(R.string.music_audio_normalizer),
                mContext.getString(R.string.music_audio_normalizer_desc),
                true);
        normCard.setOnClickListener(v -> {
            boolean next = !MusicAudioSettings.isNormalizerEnabled(mContext);
            MusicAudioSettings.setNormalizerEnabled(mContext, next);
            refreshAllUi();
        });
        LinearLayout.LayoutParams normLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f);
        normLp.rightMargin = dp(10);
        row.addView(normCard, normLp);

        // Card 2: 10-Band Equalizer toggle
        LinearLayout eqCard = createToggleCard(
                mContext.getString(R.string.music_audio_equalizer),
                getPresetLabel(MusicAudioSettings.getEqPreset(mContext)),
                false);
        eqCard.setOnClickListener(v -> {
            boolean next = !MusicAudioSettings.isEqualizerEnabled(mContext);
            MusicAudioSettings.setEqualizerEnabled(mContext, next);
            refreshAllUi();
        });
        LinearLayout.LayoutParams eqLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f);
        eqLp.rightMargin = dp(10);
        row.addView(eqCard, eqLp);

        // Button 3: Reset EQ
        TextView resetBtn = new TextView(mContext);
        resetBtn.setText(R.string.music_audio_reset);
        resetBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        resetBtn.setTypeface(mMediumFont);
        resetBtn.setTextColor(0xDCE8EAED);
        resetBtn.setGravity(Gravity.CENTER);
        resetBtn.setFocusable(true);
        resetBtn.setFocusableInTouchMode(true);
        resetBtn.setPadding(dp(16), dp(14), dp(16), dp(14));
        resetBtn.setBackground(createInteractiveCardBg(dp(14)));
        resetBtn.setOnFocusChangeListener((v, hasFocus) ->
                resetBtn.setTextColor(hasFocus ? Color.WHITE : 0xDCE8EAED));
        resetBtn.setOnClickListener(v -> {
            setEditingBand(-1);
            MusicAudioSettings.resetEqualizer(mContext);
            refreshAllUi();
        });
        row.addView(resetBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));

        return row;
    }

    private LinearLayout createToggleCard(String titleText, String subText, boolean isNorm) {
        LinearLayout box = new LinearLayout(mContext);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setFocusable(true);
        box.setFocusableInTouchMode(true);
        box.setPadding(dp(14), dp(10), dp(14), dp(10));
        box.setBackground(createInteractiveCardBg(dp(14)));

        LinearLayout textCol = new LinearLayout(mContext);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView title = new TextView(mContext);
        title.setText(titleText);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        title.setTypeface(mBoldFont);
        title.setTextColor(Color.WHITE);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(title);

        TextView sub = new TextView(mContext);
        sub.setText(subText);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        sub.setTextColor(0x99FFFFFF);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(sub);

        if (!isNorm) {
            mEqSubtitle = sub;
        }

        LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        colLp.rightMargin = dp(10);
        box.addView(textCol, colLp);

        TextView pill = new TextView(mContext);
        pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        pill.setTypeface(mBoldFont);
        pill.setPadding(dp(10), dp(4), dp(10), dp(4));
        box.addView(pill);

        if (isNorm) {
            mNormStatusPill = pill;
        } else {
            mEqStatusPill = pill;
        }

        return box;
    }

    private HorizontalScrollView buildPresetsRow() {
        HorizontalScrollView scroll = new HorizontalScrollView(mContext);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setClipToPadding(false);

        LinearLayout strip = new LinearLayout(mContext);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        strip.setGravity(Gravity.CENTER_VERTICAL);

        for (int i = 0; i < MusicAudioSettings.PRESET_COUNT; i++) {
            final int presetIdx = i;
            TextView chip = new TextView(mContext);
            chip.setText(getPresetLabel(i));
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            chip.setTypeface(mMediumFont);
            chip.setSingleLine(true);
            chip.setFocusable(true);
            chip.setFocusableInTouchMode(true);
            chip.setPadding(dp(14), dp(7), dp(14), dp(7));
            chip.setOnClickListener(v -> {
                setEditingBand(-1);
                MusicAudioSettings.setEqPreset(mContext, presetIdx);
                refreshAllUi();
            });
            chip.setOnFocusChangeListener((v, hasFocus) -> {
                updatePresetChipStyle(presetIdx, hasFocus);
                if (hasFocus && mPresetScroll != null) {
                    int targetX = Math.max(0, v.getLeft() - dp(36));
                    mPresetScroll.smoothScrollTo(targetX, 0);
                }
            });

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) {
                lp.leftMargin = dp(8);
            }
            strip.addView(chip, lp);
            mPresetChips[i] = chip;
        }

        scroll.addView(strip);
        return scroll;
    }

    private View buildEqBandsTray() {
        LinearLayout tray = new LinearLayout(mContext);
        tray.setOrientation(LinearLayout.HORIZONTAL);
        tray.setGravity(Gravity.CENTER_VERTICAL);
        tray.setPadding(dp(10), dp(10), dp(10), dp(10));
        GradientDrawable trayBg = new GradientDrawable();
        trayBg.setCornerRadius(dp(16));
        trayBg.setColor(0x990A0D14);
        trayBg.setStroke(Math.max(1, dp(1)), 0x1EFFFFFF);
        tray.setBackground(trayBg);

        // Left dB scale column (+12 / 0 / -12)
        LinearLayout scaleCol = new LinearLayout(mContext);
        scaleCol.setOrientation(LinearLayout.VERTICAL);
        scaleCol.setGravity(Gravity.END);
        scaleCol.setPadding(0, dp(26), dp(6), dp(26));
        String[] ticks = {"+12", "0", "-12"};
        for (int t = 0; t < ticks.length; t++) {
            TextView tv = new TextView(mContext);
            tv.setText(ticks[t]);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
            tv.setTextColor(t == 1 ? 0x99FFFFFF : 0x55FFFFFF);
            tv.setGravity(Gravity.END | (t == 0 ? Gravity.TOP : (t == 1 ? Gravity.CENTER_VERTICAL : Gravity.BOTTOM)));
            scaleCol.addView(tv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, 0, 1f));
        }
        tray.addView(scaleCol, new LinearLayout.LayoutParams(dp(28), ViewGroup.LayoutParams.MATCH_PARENT));

        // 10 equal-width interactive EQ bands
        for (int b = 0; b < MusicAudioSettings.BAND_COUNT; b++) {
            final int bandIdx = b;
            EqBandView bandView = new EqBandView(mContext, bandIdx);
            bandView.setFocusable(true);
            bandView.setFocusableInTouchMode(true);
            bandView.setOnClickListener(v -> {
                if (mEditingBandIndex == bandIdx) {
                    setEditingBand(-1);
                } else {
                    setEditingBand(bandIdx);
                }
            });
            bandView.setOnFocusChangeListener((v, hasFocus) -> {
                if (!hasFocus && mEditingBandIndex == bandIdx) {
                    setEditingBand(-1);
                }
                bandView.invalidate();
            });
            bandView.setOnKeyListener((v, keyCode, event) -> handleBandKey(bandIdx, keyCode, event));

            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            tray.addView(bandView, blp);
            mBandViews[b] = bandView;
        }

        return tray;
    }

    private boolean handleBandKey(int bandIdx, int keyCode, KeyEvent event) {
        boolean isEditing = (mEditingBandIndex == bandIdx);
        if (event.getAction() != KeyEvent.ACTION_DOWN) {
            if (isEditing && (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE)) {
                setEditingBand(-1);
                return true;
            }
            return isEditing && (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN);
        }

        if (isEditing) {
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                float cur = MusicAudioSettings.getEqBandGainDb(mContext, bandIdx);
                MusicAudioSettings.setEqBandGainDb(mContext, bandIdx, cur + 1f);
                refreshAllUi();
                return true;
            } else if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                float cur = MusicAudioSettings.getEqBandGainDb(mContext, bandIdx);
                MusicAudioSettings.setEqBandGainDb(mContext, bandIdx, cur - 1f);
                refreshAllUi();
                return true;
            } else if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                if (bandIdx > 0) {
                    mEditingBandIndex = bandIdx - 1;
                    mBandViews[bandIdx - 1].requestFocus();
                    refreshBandStates();
                }
                return true;
            } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (bandIdx < MusicAudioSettings.BAND_COUNT - 1) {
                    mEditingBandIndex = bandIdx + 1;
                    mBandViews[bandIdx + 1].requestFocus();
                    refreshBandStates();
                }
                return true;
            } else if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
                return true; // exit on ACTION_UP
            }
        } else {
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                if (bandIdx > 0) {
                    mBandViews[bandIdx - 1].requestFocus();
                }
                return true;
            } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (bandIdx < MusicAudioSettings.BAND_COUNT - 1) {
                    mBandViews[bandIdx + 1].requestFocus();
                }
                return true;
            } else if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                return true; // stay on bottom band row
            }
        }
        return false;
    }

    private void setEditingBand(int bandIdx) {
        if (mEditingBandIndex == bandIdx) {
            return;
        }
        mEditingBandIndex = bandIdx;
        refreshBandStates();
    }

    private void refreshBandStates() {
        for (int i = 0; i < MusicAudioSettings.BAND_COUNT; i++) {
            if (mBandViews[i] != null) {
                mBandViews[i].setEditing(i == mEditingBandIndex);
            }
        }
        if (mHintText != null) {
            mHintText.setText(mEditingBandIndex >= 0 ? R.string.music_audio_hint_edit : R.string.music_audio_hint_nav);
            mHintText.setTextColor(mEditingBandIndex >= 0 ? mAccent : 0x8AFFFFFF);
        }
    }

    private void refreshAllUi() {
        boolean normOn = MusicAudioSettings.isNormalizerEnabled(mContext);
        boolean eqOn = MusicAudioSettings.isEqualizerEnabled(mContext);
        int preset = MusicAudioSettings.getEqPreset(mContext);
        float[] gains = MusicAudioSettings.getEqBandGainsDb(mContext);

        styleStatusPill(mNormStatusPill, normOn);
        styleStatusPill(mEqStatusPill, eqOn);
        if (mEqSubtitle != null) {
            mEqSubtitle.setText(getPresetLabel(preset));
        }

        if (mTrackAdjustBadge != null) {
            float adjustDb = MusicAudioSettings.getEffectiveNormalizerAdjustDb();
            if (normOn && Math.abs(adjustDb) >= 0.25f) {
                String val = String.format(Locale.getDefault(), "%+.1f dB", adjustDb);
                mTrackAdjustBadge.setText(mContext.getString(R.string.music_audio_track_adjust, val));
                mTrackAdjustBadge.setVisibility(View.VISIBLE);
            } else {
                mTrackAdjustBadge.setVisibility(View.GONE);
            }
        }

        for (int i = 0; i < MusicAudioSettings.PRESET_COUNT; i++) {
            if (mPresetChips[i] != null) {
                updatePresetChipStyle(i, mPresetChips[i].isFocused());
            }
        }

        for (int b = 0; b < MusicAudioSettings.BAND_COUNT; b++) {
            if (mBandViews[b] != null) {
                mBandViews[b].updateState(gains[b], eqOn, b == mEditingBandIndex);
            }
        }
        refreshBandStates();
    }

    private void styleStatusPill(TextView pill, boolean enabled) {
        if (pill == null) return;
        pill.setText(enabled ? R.string.music_audio_on : R.string.music_audio_off);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(12));
        if (enabled) {
            bg.setColor(mAccent);
            pill.setTextColor(Color.WHITE);
        } else {
            bg.setColor(0x28FFFFFF);
            pill.setTextColor(0xAAFFFFFF);
        }
        pill.setBackground(bg);
    }

    private void updatePresetChipStyle(int idx, boolean focused) {
        TextView chip = mPresetChips[idx];
        if (chip == null) return;
        boolean selected = MusicAudioSettings.isEqualizerEnabled(mContext)
                && MusicAudioSettings.getEqPreset(mContext) == idx;
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(16));
        if (focused) {
            bg.setColor(selected ? mAccent : 0xFF283044);
            bg.setStroke(Math.max(2, dp(1.5f)), selected ? Color.WHITE : mAccent);
            chip.setTextColor(Color.WHITE);
        } else if (selected) {
            bg.setColor((mAccent & 0x00FFFFFF) | 0x3A000000);
            bg.setStroke(Math.max(1, dp(1f)), mAccent);
            chip.setTextColor(Color.WHITE);
        } else {
            bg.setColor(0x18FFFFFF);
            chip.setTextColor(0xB8E8EAED);
        }
        chip.setBackground(bg);
    }

    private StateListDrawable createInteractiveCardBg(int radiusPx) {
        GradientDrawable normal = new GradientDrawable();
        normal.setCornerRadius(radiusPx);
        normal.setColor(0x18FFFFFF);
        normal.setStroke(Math.max(1, dp(1)), 0x1AFFFFFF);

        GradientDrawable focused = new GradientDrawable();
        focused.setCornerRadius(radiusPx);
        focused.setColor(0xFF23293A);
        focused.setStroke(Math.max(2, dp(1.6f)), mAccent);

        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_focused}, focused);
        sld.addState(new int[]{}, normal);
        return sld;
    }

    private String getPresetLabel(int presetIdx) {
        if (presetIdx < 0 || presetIdx >= PRESET_TITLE_RES.length) {
            presetIdx = 0;
        }
        return mContext.getString(PRESET_TITLE_RES[presetIdx]);
    }

    private int dp(float v) {
        return Math.round(v * mDensity);
    }

    /**
     * Zero-allocation custom-drawn vertical EQ band slider for crisp 60fps TV D-pad feedback.
     */
    private final class EqBandView extends View {
        private final int mBandIndex;
        private final String mFreqLabel;
        private float mGainDb = 0f;
        private boolean mEqEnabled = false;
        private boolean mEditing = false;

        private final Paint mBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mTrackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mThumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mZeroTickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mValuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mFreqPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF mRect = new RectF();

        EqBandView(Context context, int bandIndex) {
            super(context);
            mBandIndex = bandIndex;
            mFreqLabel = MusicAudioSettings.BAND_LABELS[bandIndex];

            mBorderPaint.setStyle(Paint.Style.STROKE);
            mTrackPaint.setColor(0x2EFFFFFF);
            mZeroTickPaint.setColor(0x50FFFFFF);
            mZeroTickPaint.setStrokeWidth(Math.max(1f, mDensity));

            mValuePaint.setTextAlign(Paint.Align.CENTER);
            mValuePaint.setTypeface(mBoldFont);
            mValuePaint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11f, getResources().getDisplayMetrics()));

            mFreqPaint.setTextAlign(Paint.Align.CENTER);
            mFreqPaint.setTypeface(mMediumFont);
            mFreqPaint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11f, getResources().getDisplayMetrics()));
        }

        void updateState(float gainDb, boolean eqEnabled, boolean editing) {
            mGainDb = gainDb;
            mEqEnabled = eqEnabled;
            mEditing = editing;
            invalidate();
        }

        void setEditing(boolean editing) {
            if (mEditing != editing) {
                mEditing = editing;
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            boolean focused = isFocused();
            float pad = 3f * mDensity;

            // Focus / Editing highlight card behind band
            if (mEditing) {
                mBgPaint.setColor((mAccent & 0x00FFFFFF) | 0x2A000000);
                mRect.set(pad, pad, w - pad, h - pad);
                canvas.drawRoundRect(mRect, 11f * mDensity, 11f * mDensity, mBgPaint);
                mBorderPaint.setColor(mAccent);
                mBorderPaint.setStrokeWidth(Math.max(2f, 1.8f * mDensity));
                canvas.drawRoundRect(mRect, 11f * mDensity, 11f * mDensity, mBorderPaint);
            } else if (focused) {
                mBgPaint.setColor(0xFF23293A);
                mRect.set(pad, pad, w - pad, h - pad);
                canvas.drawRoundRect(mRect, 11f * mDensity, 11f * mDensity, mBgPaint);
                mBorderPaint.setColor((mAccent & 0x00FFFFFF) | 0xBB000000);
                mBorderPaint.setStrokeWidth(Math.max(1.5f, 1.4f * mDensity));
                canvas.drawRoundRect(mRect, 11f * mDensity, 11f * mDensity, mBorderPaint);
            }

            float cx = w / 2f;
            float topValueY = 20f * mDensity;
            float bottomFreqY = h - 10f * mDensity;
            float trackTop = 30f * mDensity;
            float trackBottom = h - 28f * mDensity;
            float trackHeight = Math.max(10f, trackBottom - trackTop);
            float trackMidY = (trackTop + trackBottom) / 2f;
            float trackHalfW = 2.4f * mDensity;

            // dB value label on top
            int gainRounded = Math.round(mGainDb);
            String valText = gainRounded > 0 ? ("+" + gainRounded) : String.valueOf(gainRounded);
            if (mEditing) {
                mValuePaint.setColor(mAccent);
            } else if (focused) {
                mValuePaint.setColor(Color.WHITE);
            } else if (mEqEnabled && gainRounded != 0) {
                mValuePaint.setColor(0xE0FFFFFF);
            } else {
                mValuePaint.setColor(0x70FFFFFF);
            }
            canvas.drawText(valText, cx, topValueY, mValuePaint);

            // Track background
            mRect.set(cx - trackHalfW, trackTop, cx + trackHalfW, trackBottom);
            canvas.drawRoundRect(mRect, trackHalfW, trackHalfW, mTrackPaint);

            // Subtle 0 dB horizontal reference tick
            canvas.drawLine(cx - 7f * mDensity, trackMidY, cx + 7f * mDensity, trackMidY, mZeroTickPaint);

            // Normalized position (-12..+12 dB -> bottom..top)
            float norm = (mGainDb - MusicAudioSettings.MIN_GAIN_DB)
                    / (MusicAudioSettings.MAX_GAIN_DB - MusicAudioSettings.MIN_GAIN_DB);
            norm = Math.max(0f, Math.min(1f, norm));
            float thumbY = trackBottom - norm * trackHeight;

            // Active accent bar from 0 dB center line to thumb
            int fillColor = mEqEnabled || mEditing ? mAccent : 0x55FFFFFF;
            mFillPaint.setColor(fillColor);
            float fillTop = Math.min(trackMidY, thumbY);
            float fillBot = Math.max(trackMidY, thumbY);
            if (fillBot - fillTop > 1f) {
                mRect.set(cx - trackHalfW, fillTop, cx + trackHalfW, fillBot);
                canvas.drawRoundRect(mRect, trackHalfW, trackHalfW, mFillPaint);
            }

            // Thumb knob
            float thumbR = (mEditing ? 7.2f : (focused ? 6.2f : 5.0f)) * mDensity;
            if (mEditing) {
                mThumbPaint.setColor((mAccent & 0x00FFFFFF) | 0x48000000);
                canvas.drawCircle(cx, thumbY, thumbR + 4f * mDensity, mThumbPaint);
            }
            mThumbPaint.setColor(mEditing ? Color.WHITE : (focused ? Color.WHITE : (mEqEnabled ? mAccent : 0x88CCCCCC)));
            canvas.drawCircle(cx, thumbY, thumbR, mThumbPaint);
            if (mEditing) {
                mThumbPaint.setColor(mAccent);
                canvas.drawCircle(cx, thumbY, thumbR * 0.48f, mThumbPaint);
            }

            // Frequency label at bottom
            mFreqPaint.setColor(focused || mEditing ? Color.WHITE : (mEqEnabled ? 0xB8FFFFFF : 0x66FFFFFF));
            canvas.drawText(mFreqLabel, cx, bottomFreqY, mFreqPaint);
        }
    }
}
