package com.liskovsoft.smartyoutubetv2.tv.presenter;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.leanback.widget.Row;
import androidx.leanback.widget.RowPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.BrowsePresenter;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.ui.music.MusicSearchActivity;
import com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle;
import com.liskovsoft.youtubeapi.service.YouTubeContentService;

import java.util.List;

/**
 * Exact YouTube Music (music.youtube.com) Top Mood & Genre Filter Chips Bar,
 * with a clean monochrome vector Search Music pill on the left.
 */
public class MusicMoodHeaderPresenter extends RowPresenter {
    public static class MusicMoodRow extends Row {
    }

    private static final int[] MOOD_STRING_IDS = {
            R.string.music_filter_all,
            R.string.music_mood_podcasts,
            R.string.music_mood_energize,
            R.string.music_mood_relax,
            R.string.music_mood_feel_good,
            R.string.music_mood_commute,
            R.string.music_mood_workout,
            R.string.music_mood_party,
            R.string.music_mood_romance,
            R.string.music_mood_focus,
            R.string.music_mood_sad,
            R.string.music_mood_sleep
    };

    private static final String[] MOOD_PARAMS = {
            null,
            "ggNCSgQIDBADSgQICRABSgQIBxABSgQICBABSgQIAxABSgQIBBABSgQIDhABSgQIDRABSgQIBhABSgQIChABSgQIBRAB",
            "ggNCSgQIDBABSgQICRADSgQIBxABSgQICBABSgQIAxABSgQIBBABSgQIDhABSgQIDRABSgQIBhABSgQIChABSgQIBRAB",
            "ggNCSgQIDBABSgQICRABSgQIBxADSgQICBABSgQIAxABSgQIBBABSgQIDhABSgQIDRABSgQIBhABSgQIChABSgQIBRAB",
            "ggNCSgQIDBABSgQICRABSgQIBxABSgQICBADSgQIAxABSgQIBBABSgQIDhABSgQIDRABSgQIBhABSgQIChABSgQIBRAB",
            "ggNCSgQIDBABSgQICRABSgQIBxABSgQICBABSgQIAxADSgQIBBABSgQIDhABSgQIDRABSgQIBhABSgQIChABSgQIBRAB",
            "ggNCSgQIDBABSgQICRABSgQIBxABSgQICBABSgQIAxABSgQIBBADSgQIDhABSgQIDRABSgQIBhABSgQIChABSgQIBRAB",
            "ggNCSgQIDBABSgQICRABSgQIBxABSgQICBABSgQIAxABSgQIBBABSgQIDhADSgQIDRABSgQIBhABSgQIChABSgQIBRAB",
            "ggNCSgQIDBABSgQICRABSgQIBxABSgQICBABSgQIAxABSgQIBBABSgQIDhABSgQIDRADSgQIBhABSgQIChABSgQIBRAB",
            "ggNCSgQIDBABSgQICRABSgQIBxABSgQICBABSgQIAxABSgQIBBABSgQIDhABSgQIDRABSgQIBhADSgQIChABSgQIBRAB",
            "ggNCSgQIDBABSgQICRABSgQIBxABSgQICBABSgQIAxABSgQIBBABSgQIDhABSgQIDRABSgQIBhABSgQIChADSgQIBRAB",
            "ggNCSgQIDBABSgQICRABSgQIBxABSgQICBABSgQIAxABSgQIBBABSgQIDhABSgQIDRABSgQIBhABSgQIChABSgQIBRAD"
    };

    private static final Typeface sTypefaceNormal = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private static final Typeface sTypefaceBold = Typeface.create("sans-serif-medium", Typeface.BOLD);

    private int mSelectedChipIndex = 0;

    public MusicMoodHeaderPresenter() {
        setHeaderPresenter(null);
        setSelectEffectEnabled(false);
    }

    @Override
    protected ViewHolder createRowViewHolder(ViewGroup parent) {
        Context context = parent.getContext();
        float density = context.getResources().getDisplayMetrics().density;

        final String[][] moods = getMoods(context);

        String activeParams = YouTubeContentService.getMusicMoodParams();
        mSelectedChipIndex = 0;
        if (activeParams != null) {
            for (int i = 0; i < moods.length; i++) {
                if (activeParams.equals(moods[i][1])) {
                    mSelectedChipIndex = i;
                    break;
                }
            }
        }

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding((int) (48 * density), (int) (8 * density), (int) (48 * density), (int) (14 * density));

        HorizontalScrollView scroll = new HorizontalScrollView(context);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setClipToPadding(false);

        LinearLayout chipsContainer = new LinearLayout(context);
        chipsContainer.setOrientation(LinearLayout.HORIZONTAL);
        chipsContainer.setGravity(Gravity.CENTER_VERTICAL);

        final TextView[] chipViews = new TextView[moods.length];

        // Dedicated YouTube Music Search chip with monochrome Google TV vector icon
        LinearLayout searchChip = new LinearLayout(context);
        searchChip.setOrientation(LinearLayout.HORIZONTAL);
        searchChip.setGravity(Gravity.CENTER_VERTICAL);
        searchChip.setFocusable(true);
        searchChip.setFocusableInTouchMode(true);
        searchChip.setPadding((int) (12 * density), (int) (6 * density), (int) (14 * density), (int) (6 * density));

        ImageView searchIcon = new ImageView(context);
        searchIcon.setImageResource(R.drawable.ic_gtv_search);
        searchIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int iconSz = (int) (16 * density);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(iconSz, iconSz);
        iconLp.rightMargin = (int) (7 * density);
        searchChip.addView(searchIcon, iconLp);

        TextView searchLabel = new TextView(context);
        searchLabel.setText(R.string.music_search_chip);
        searchLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        searchLabel.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        searchChip.addView(searchLabel);

        styleSearchChip(context, searchChip, searchIcon, searchLabel, false, density);
        searchChip.setOnFocusChangeListener((v, hasFocus) -> {
            styleSearchChip(context, searchChip, searchIcon, searchLabel, hasFocus, density);
            restyleChips(context, chipViews, density);
        });
        searchChip.setOnClickListener(v -> MusicSearchActivity.start(context));

        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, (int) (34 * density));
        searchLp.rightMargin = (int) (10 * density);
        chipsContainer.addView(searchChip, searchLp);

        for (int i = 0; i < moods.length; i++) {
            final int index = i;
            final String label = moods[i][0];
            final String moodParams = moods[i][1];

            TextView chip = new TextView(context);
            chip.setText(label);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            chip.setGravity(Gravity.CENTER);
            chip.setFocusable(true);
            chip.setFocusableInTouchMode(true);
            chip.setPadding((int) (14 * density), (int) (6 * density), (int) (14 * density), (int) (6 * density));

            chipViews[i] = chip;
            styleChip(context, chip, index == mSelectedChipIndex, false, density);

            chip.setOnFocusChangeListener((v, hasFocus) -> restyleChips(context, chipViews, density));

            chip.setOnClickListener(v -> {
                mSelectedChipIndex = index;
                for (int j = 0; j < chipViews.length; j++) {
                    styleChip(context, chipViews[j], j == mSelectedChipIndex, chipViews[j].hasFocus(), density);
                }
                YouTubeContentService.setMusicMoodParams(moodParams);
                BrowsePresenter.instance(context).refresh();
            });

            LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, (int) (34 * density));
            chipLp.rightMargin = (int) (10 * density);
            chipsContainer.addView(chip, chipLp);
        }

        final ViewTreeObserver.OnGlobalFocusChangeListener focusListener =
                (oldFocus, newFocus) -> {
                    styleSearchChip(context, searchChip, searchIcon, searchLabel, searchChip.isFocused(), density);
                    restyleChips(context, chipViews, density);
                };
        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                ViewTreeObserver vto = v.getViewTreeObserver();
                if (vto.isAlive()) {
                    vto.addOnGlobalFocusChangeListener(focusListener);
                }
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                ViewTreeObserver vto = v.getViewTreeObserver();
                if (vto.isAlive()) {
                    vto.removeOnGlobalFocusChangeListener(focusListener);
                }
            }
        });

        scroll.addView(chipsContainer);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        return new ViewHolder(root);
    }

    private static String[][] getMoods(Context context) {
        String allLabel = context.getString(R.string.music_filter_all);
        List<String[]> chips = YouTubeContentService.getMusicChips();
        if (chips == null || chips.isEmpty()) {
            String[][] defaults = new String[MOOD_STRING_IDS.length][2];
            for (int i = 0; i < MOOD_STRING_IDS.length; i++) {
                defaults[i][0] = context.getString(MOOD_STRING_IDS[i]);
                defaults[i][1] = MOOD_PARAMS[i];
            }
            return defaults;
        }
        String[][] result = new String[chips.size() + 1][];
        result[0] = new String[]{allLabel, null};
        for (int i = 0; i < chips.size(); i++) {
            result[i + 1] = chips.get(i);
        }
        return result;
    }

    private void restyleChips(Context context, TextView[] chipViews, float density) {
        for (int j = 0; j < chipViews.length; j++) {
            if (chipViews[j] != null) {
                styleChip(context, chipViews[j], j == mSelectedChipIndex, chipViews[j].isFocused(), density);
            }
        }
    }

    private void styleSearchChip(Context context, View chip, ImageView icon, TextView label, boolean isFocused, float density) {
        int state = isFocused ? 1 : 0;
        if (Integer.valueOf(state).equals(chip.getTag())) {
            return;
        }
        chip.setTag(state);

        GradientDrawable bg = chip.getBackground() instanceof GradientDrawable
                ? (GradientDrawable) chip.getBackground() : new GradientDrawable();
        bg.setCornerRadius(8 * density);
        int accent = ModernCardStyle.getAccentColor(context);

        if (isFocused) {
            bg.setColor(accent);
            bg.setStroke(0, Color.TRANSPARENT);
            icon.setColorFilter(0xFF0A0B0E);
            label.setTextColor(0xFF0A0B0E);
            label.setTypeface(sTypefaceBold);
        } else {
            bg.setColor(0x1FFFFFFF);
            bg.setStroke(Math.max(1, (int) density), 0x26FFFFFF);
            icon.setColorFilter(0xE6FFFFFF);
            label.setTextColor(0xE6FFFFFF);
            label.setTypeface(sTypefaceNormal);
        }
        chip.setBackground(bg);
    }

    private void styleChip(Context context, TextView chip, boolean isSelected, boolean isFocused, float density) {
        int state = (isFocused ? 2 : 0) | (isSelected ? 1 : 0);
        if (Integer.valueOf(state).equals(chip.getTag())) {
            return;
        }
        chip.setTag(state);

        GradientDrawable bg = chip.getBackground() instanceof GradientDrawable
                ? (GradientDrawable) chip.getBackground() : new GradientDrawable();
        bg.setCornerRadius(8 * density);
        int accent = ModernCardStyle.getAccentColor(context);

        if (isFocused) {
            bg.setColor(accent);
            bg.setStroke(0, Color.TRANSPARENT);
            chip.setTextColor(0xFF0A0B0E);
            chip.setTypeface(sTypefaceBold);
        } else if (isSelected) {
            bg.setColor(Color.WHITE);
            bg.setStroke(0, Color.TRANSPARENT);
            chip.setTextColor(0xFF030303);
            chip.setTypeface(sTypefaceBold);
        } else {
            bg.setColor(0x1FFFFFFF);
            bg.setStroke(Math.max(1, (int) density), 0x14FFFFFF);
            chip.setTextColor(0xE6FFFFFF);
            chip.setTypeface(sTypefaceNormal);
        }
        chip.setBackground(bg);
    }
}
