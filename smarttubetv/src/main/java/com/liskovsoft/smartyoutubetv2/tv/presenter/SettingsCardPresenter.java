package com.liskovsoft.smartyoutubetv2.tv.presenter;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build.VERSION;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.core.content.ContextCompat;
import androidx.core.widget.ImageViewCompat;
import androidx.leanback.widget.Presenter;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.SettingsItem;
import com.liskovsoft.smartyoutubetv2.common.prefs.MainUIData;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle;
import com.liskovsoft.smartyoutubetv2.tv.util.ViewUtil;

public class SettingsCardPresenter extends Presenter {
    private static final int CARD_CORNER_RADIUS_DP = 16;
    private static final int BADGE_CORNER_RADIUS_DP = 13;
    private static final int CARD_HEIGHT_DP = 68;

    private static final int COLOR_CARD_BG = 0xFF1B1E26;
    private static final int COLOR_CARD_BG_FOCUSED = 0xFF262B38;
    private static final int COLOR_CARD_BORDER = 0x1AFFFFFF;
    private static final int COLOR_ICON_TINT_FOCUSED = 0xFF101218;

    private static final int COLOR_TITLE = 0xFFE8EAED;
    private static final int COLOR_TITLE_FOCUSED = 0xFFFFFFFF;
    private static final int COLOR_SUBTITLE = 0xFF9AA0A6;
    private static final int COLOR_SUBTITLE_FOCUSED = 0xFFD2D6DC;
    private static final int COLOR_CHEVRON = 0xFF5F6368;

    private int mModernCardWidthPx;

    public void setGridLayout(int columns, int totalWidthPx, int spacingPx) {
        if (columns > 0 && totalWidthPx > 0) {
            mModernCardWidthPx = (totalWidthPx - (columns - 1) * spacingPx) / columns;
        }
    }

    @Override
    public ViewHolder onCreateViewHolder(ViewGroup parent) {
        Context context = parent.getContext();
        float density = context.getResources().getDisplayMetrics().density;

        @SuppressLint("InflateParams")
        View container = LayoutInflater.from(context).inflate(R.layout.settings_card, null);
        container.setBackgroundColor(Color.TRANSPARENT);

        View wrapper = container.findViewById(R.id.settings_card_wrapper);
        View badge = container.findViewById(R.id.settings_icon_badge);
        ImageView imageView = container.findViewById(R.id.settings_image);
        TextView titleView = container.findViewById(R.id.settings_title);
        TextView subtitleView = container.findViewById(R.id.settings_subtitle);
        TextView chevronView = container.findViewById(R.id.settings_chevron);

        int heightPx = (int) (CARD_HEIGHT_DP * density);
        int widthPx = mModernCardWidthPx > 0 ? mModernCardWidthPx : (int) (360 * density);
        ViewUtil.setDimensions(wrapper, widthPx, heightPx);

        ViewUtil.setTextScrollSpeed(titleView, getCardTextScrollSpeed(context));

        applyCardStyle(wrapper, badge, imageView, titleView, subtitleView, chevronView, density, false);

        container.setOnFocusChangeListener((v, hasFocus) -> {
            applyCardStyle(wrapper, badge, imageView, titleView, subtitleView, chevronView, density, hasFocus);

            if (hasFocus) {
                ViewUtil.enableMarquee(titleView);
            } else {
                ViewUtil.disableMarquee(titleView);
            }
        });

        return new ViewHolder(container);
    }

    private static void applyCardStyle(View wrapper, View badge, ImageView icon,
                                       TextView title, TextView subtitle, TextView chevron,
                                       float density, boolean focused) {
        Context context = wrapper.getContext();
        int accent = ModernCardStyle.getAccentColor(context);
        int accentDim = ModernCardStyle.getAccentDimColor(context);

        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setCornerRadius(CARD_CORNER_RADIUS_DP * density);
        cardBg.setColor(focused ? COLOR_CARD_BG_FOCUSED : COLOR_CARD_BG);
        int strokeWidth = focused ? Math.max(2, (int) (2 * density)) : Math.max(1, (int) density);
        cardBg.setStroke(strokeWidth, focused ? accent : COLOR_CARD_BORDER);
        wrapper.setBackground(cardBg);

        if (VERSION.SDK_INT >= 21) {
            wrapper.setElevation(focused ? 8 * density : 0);
        }

        if (badge != null) {
            GradientDrawable badgeBg = new GradientDrawable();
            badgeBg.setCornerRadius(BADGE_CORNER_RADIUS_DP * density);
            badgeBg.setColor(focused ? accent : accentDim);
            badge.setBackground(badgeBg);
        }

        if (icon != null) {
            ImageViewCompat.setImageTintList(icon, ColorStateList.valueOf(focused ? COLOR_ICON_TINT_FOCUSED : accent));
        }

        if (title != null) {
            title.setTextColor(focused ? COLOR_TITLE_FOCUSED : COLOR_TITLE);
        }

        if (subtitle != null) {
            subtitle.setTextColor(focused ? COLOR_SUBTITLE_FOCUSED : COLOR_SUBTITLE);
        }

        if (chevron != null) {
            chevron.setTextColor(focused ? accent : COLOR_CHEVRON);
            chevron.setTranslationX(focused ? 2 * density : 0);
        }
    }

    @Override
    public void onBindViewHolder(ViewHolder viewHolder, Object item) {
        SettingsItem settingsItem = (SettingsItem) item;
        Context context = viewHolder.view.getContext();
        float density = context.getResources().getDisplayMetrics().density;

        View wrapper = viewHolder.view.findViewById(R.id.settings_card_wrapper);
        View badge = viewHolder.view.findViewById(R.id.settings_icon_badge);
        TextView titleView = viewHolder.view.findViewById(R.id.settings_title);
        TextView subtitleView = viewHolder.view.findViewById(R.id.settings_subtitle);
        ImageView imageView = viewHolder.view.findViewById(R.id.settings_image);
        TextView chevronView = viewHolder.view.findViewById(R.id.settings_chevron);

        titleView.setText(settingsItem.title);

        if (subtitleView != null) {
            if (!TextUtils.isEmpty(settingsItem.subtitle)) {
                subtitleView.setText(settingsItem.subtitle);
                subtitleView.setVisibility(View.VISIBLE);
            } else {
                subtitleView.setVisibility(View.GONE);
            }
        }

        if (settingsItem.imageResId > 0) {
            imageView.setImageDrawable(ContextCompat.getDrawable(context, settingsItem.imageResId));
            imageView.setVisibility(View.VISIBLE);
        } else {
            imageView.setVisibility(View.INVISIBLE);
        }

        applyCardStyle(wrapper, badge, imageView, titleView, subtitleView, chevronView, density, viewHolder.view.hasFocus());
    }

    @Override
    public void onUnbindViewHolder(ViewHolder viewHolder) {
        // NOP
    }

    private float getCardTextScrollSpeed(Context context) {
        return MainUIData.instance(context).getCardTextScrollSpeed();
    }
}
