package com.liskovsoft.smartyoutubetv2.tv.ui.widgets.gtv;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;
import androidx.core.widget.ImageViewCompat;

import android.content.res.ColorStateList;

import com.liskovsoft.smartyoutubetv2.tv.R;

/**
 * Google TV: translucent search pill (search icon + hint) followed by a round mic button.
 * Both parts are focusable: the pill opens the text search, the mic starts the voice search.
 */
public class GtvSearchBar extends LinearLayout {
    private final LinearLayout mBar;
    private final ImageView mMic;

    public GtvSearchBar(Context context) {
        super(context);

        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);

        int height = getResources().getDimensionPixelSize(R.dimen.gtv_search_bar_height);
        int iconSize = getResources().getDimensionPixelSize(R.dimen.gtv_search_bar_icon_size);
        int padding = height / 3;

        // Pill
        mBar = new LinearLayout(context);
        mBar.setId(R.id.gtv_search_bar);
        mBar.setOrientation(HORIZONTAL);
        mBar.setGravity(Gravity.CENTER_VERTICAL);
        mBar.setFocusable(true);
        mBar.setFocusableInTouchMode(true);
        mBar.setPadding(padding, 0, padding, 0);

        ImageView searchIcon = new ImageView(context);
        searchIcon.setImageResource(R.drawable.ic_gtv_search);
        mBar.addView(searchIcon, new LayoutParams(iconSize, iconSize));

        TextView hint = new TextView(context);
        hint.setText(R.string.gtv_search_hint);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_PX, getResources().getDimension(R.dimen.gtv_search_bar_text_size));
        hint.setMaxLines(1);
        LayoutParams hintParams = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1);
        hintParams.setMarginStart(padding);
        mBar.addView(hint, hintParams);

        addView(mBar, new LayoutParams(getResources().getDimensionPixelSize(R.dimen.gtv_search_bar_width), height));

        // Mic
        mMic = new ImageView(context);
        mMic.setId(R.id.gtv_search_mic);
        mMic.setImageResource(R.drawable.ic_gtv_mic);
        mMic.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        mMic.setPadding(padding - 2, padding - 2, padding - 2, padding - 2);
        mMic.setFocusable(true);
        mMic.setFocusableInTouchMode(true);
        LayoutParams micParams = new LayoutParams(height, height);
        micParams.setMarginStart(padding / 2);
        addView(mMic, micParams);

        // Dpad: pill <-> mic
        mBar.setNextFocusRightId(R.id.gtv_search_mic);
        mMic.setNextFocusLeftId(R.id.gtv_search_bar);

        mBar.setOnFocusChangeListener((v, hasFocus) -> updateStyle());
        mMic.setOnFocusChangeListener((v, hasFocus) -> updateStyle());
        updateStyle();
    }

    public void setOnSearchClickListener(View.OnClickListener listener) {
        mBar.setOnClickListener(listener);
    }

    public void setOnMicClickListener(View.OnClickListener listener) {
        mMic.setOnClickListener(listener);
    }

    /**
     * The next focusable view on the right of the mic (e.g. the account button)
     */
    public void setNextFocusRightOfMic(int id) {
        mMic.setNextFocusRightId(id);
    }

    private void updateStyle() {
        int accent = com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle.getAccentColor(getContext());
        int text = ContextCompat.getColor(getContext(), R.color.gtv_text_primary);
        int secondary = ContextCompat.getColor(getContext(), R.color.gtv_text_secondary);
        float density = getResources().getDisplayMetrics().density;

        boolean barFocused = mBar.hasFocus();
        GradientDrawable pill = new GradientDrawable();
        pill.setCornerRadius(getResources().getDimension(R.dimen.gtv_search_bar_height) / 2);
        // Translucent glass, brighter with an accent outline when focused
        pill.setColor(barFocused ? Color.argb(0x40, 0xFF, 0xFF, 0xFF) : Color.argb(0x1F, 0xFF, 0xFF, 0xFF));
        pill.setStroke((int) (density * (barFocused ? 2 : 1)), barFocused ? accent : Color.argb(0x33, 0xFF, 0xFF, 0xFF));
        mBar.setBackground(pill);

        int barContent = barFocused ? text : secondary;
        ImageViewCompat.setImageTintList((ImageView) mBar.getChildAt(0), ColorStateList.valueOf(barContent));
        ((TextView) mBar.getChildAt(1)).setTextColor(barContent);

        boolean micFocused = mMic.hasFocus();
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(micFocused ? accent : Color.argb(0x1F, 0xFF, 0xFF, 0xFF));
        circle.setStroke((int) density, micFocused ? accent : Color.argb(0x33, 0xFF, 0xFF, 0xFF));
        mMic.setBackground(circle);
        ImageViewCompat.setImageTintList(mMic, ColorStateList.valueOf(
                micFocused ? ContextCompat.getColor(getContext(), R.color.gtv_on_accent) : secondary));
    }
}
