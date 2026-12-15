package com.liskovsoft.smartyoutubetv2.tv.presenter;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;
import androidx.leanback.widget.Row;
import androidx.leanback.widget.RowPresenter;

import com.liskovsoft.smartyoutubetv2.common.app.presenters.YTSignInPresenter;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.ui.music.YtMusicLoginActivity;
import com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle;

/**
 * Full-width Google TV sign-in banner displayed at the top of the Music tab only when signed out
 * (handles both missing Google/YouTube account and missing/expired YouTube Music session).
 */
public class MusicSignInBannerPresenter extends RowPresenter {
    public static final int MODE_YOUTUBE_ACCOUNT = 0;
    public static final int MODE_YTMUSIC = 1;
    public static final int MODE_YTMUSIC_EXPIRED = 2;

    public static class MusicSignInBannerRow extends Row {
        public final int mode;

        public MusicSignInBannerRow(int mode) {
            this.mode = mode;
        }
    }

    private static final Typeface sBold = Typeface.create("sans-serif-medium", Typeface.BOLD);
    private static final Typeface sMedium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private static final Typeface sRegular = Typeface.create("sans-serif", Typeface.NORMAL);

    public MusicSignInBannerPresenter() {
        setHeaderPresenter(null);
        setSelectEffectEnabled(false);
    }

    @Override
    protected ViewHolder createRowViewHolder(ViewGroup parent) {
        Context context = parent.getContext();
        float d = context.getResources().getDisplayMetrics().density;

        LinearLayout outer = new LinearLayout(context);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setClipChildren(false);
        outer.setClipToPadding(false);
        outer.setPadding(dp(d, 48), dp(d, 4), dp(d, 48), dp(d, 18));

        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setClipChildren(false);
        card.setClipToPadding(false);
        card.setMinimumHeight(dp(d, 88));
        card.setPadding(dp(d, 22), dp(d, 16), dp(d, 22), dp(d, 16));
        if (Build.VERSION.SDK_INT >= 21) {
            card.setElevation(4 * d);
        }

        // Left monochrome vector badge
        FrameLayout badge = new FrameLayout(context);
        ImageView icon = new ImageView(context);
        icon.setImageResource(R.drawable.ic_gtv_song);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        FrameLayout.LayoutParams iconLp = new FrameLayout.LayoutParams(dp(d, 24), dp(d, 24), Gravity.CENTER);
        badge.addView(icon, iconLp);
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(dp(d, 48), dp(d, 48));
        badgeLp.rightMargin = dp(d, 18);
        card.addView(badge, badgeLp);

        // Center text stack
        LinearLayout textCol = new LinearLayout(context);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView title = new TextView(context);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
        title.setTypeface(sBold);
        title.setTextColor(0xFFF5F7FA);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(title);

        TextView subtitle = new TextView(context);
        subtitle.setText(R.string.music_banner_subtitle);
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        subtitle.setTypeface(sRegular);
        subtitle.setTextColor(0xFFB4BCCB);
        subtitle.setMaxLines(2);
        subtitle.setEllipsize(TextUtils.TruncateAt.END);
        subtitle.setLineSpacing(0f, 1.16f);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = dp(d, 4);
        textCol.addView(subtitle, subLp);

        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textLp.rightMargin = dp(d, 24);
        card.addView(textCol, textLp);

        // Right CTA pill
        TextView cta = new TextView(context);
        cta.setFocusable(true);
        cta.setFocusableInTouchMode(true);
        cta.setGravity(Gravity.CENTER);
        cta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        cta.setPadding(dp(d, 22), dp(d, 10), dp(d, 22), dp(d, 10));
        cta.setMinHeight(dp(d, 42));
        LinearLayout.LayoutParams ctaLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        card.addView(cta, ctaLp);

        outer.addView(card, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        return new BannerViewHolder(outer, card, badge, icon, title, cta, d);
    }

    @Override
    protected void onBindRowViewHolder(RowPresenter.ViewHolder holder, Object item) {
        super.onBindRowViewHolder(holder, item);
        if (!(holder instanceof BannerViewHolder) || !(item instanceof MusicSignInBannerRow)) {
            return;
        }
        BannerViewHolder vh = (BannerViewHolder) holder;
        final int mode = ((MusicSignInBannerRow) item).mode;
        final Context context = vh.view.getContext();
        final int accent = ModernCardStyle.getAccentColor(context);

        if (mode == MODE_YOUTUBE_ACCOUNT) {
            vh.title.setText(R.string.music_banner_yt_title);
            vh.cta.setText(R.string.music_banner_cta);
        } else if (mode == MODE_YTMUSIC_EXPIRED) {
            vh.title.setText(R.string.music_banner_ytm_expired_title);
            vh.cta.setText(R.string.music_banner_cta_reconnect);
        } else {
            vh.title.setText(R.string.music_banner_ytm_title);
            vh.cta.setText(R.string.music_banner_cta);
        }

        // Badge styling
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setShape(GradientDrawable.OVAL);
        badgeBg.setColor(ColorUtils.setAlphaComponent(accent, 42));
        badgeBg.setStroke(Math.max(1, Math.round(vh.density)), ColorUtils.setAlphaComponent(accent, 96));
        vh.badge.setBackground(badgeBg);
        vh.icon.setColorFilter(accent);

        applyStyle(vh, accent, vh.cta.hasFocus());
        vh.cta.setOnFocusChangeListener((v, hasFocus) -> {
            applyStyle(vh, accent, hasFocus);
            v.animate().scaleX(hasFocus ? 1.05f : 1f).scaleY(hasFocus ? 1.05f : 1f).setDuration(120).start();
        });
        vh.cta.setOnClickListener(v -> {
            if (mode == MODE_YOUTUBE_ACCOUNT) {
                YTSignInPresenter.instance(context).start();
            } else {
                Intent intent = new Intent(context, YtMusicLoginActivity.class);
                if (!(context instanceof android.app.Activity)) {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                }
                context.startActivity(intent);
            }
        });
    }

    private static void applyStyle(BannerViewHolder vh, int accent, boolean focused) {
        int leftTint = ColorUtils.blendARGB(0xFF141822, accent, focused ? 0.22f : 0.14f);
        GradientDrawable cardBg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{leftTint, 0xEE131720});
        cardBg.setCornerRadius(16 * vh.density);
        cardBg.setStroke(
                Math.max(1, Math.round((focused ? 1.5f : 1f) * vh.density)),
                focused ? ColorUtils.setAlphaComponent(accent, 150) : 0x26FFFFFF);
        vh.card.setBackground(cardBg);

        GradientDrawable ctaBg = new GradientDrawable();
        ctaBg.setCornerRadius(21 * vh.density);
        if (focused) {
            ctaBg.setColor(accent);
            ctaBg.setStroke(0, Color.TRANSPARENT);
            vh.cta.setTextColor(0xFF0A0B0E);
            vh.cta.setTypeface(sBold);
        } else {
            ctaBg.setColor(ColorUtils.setAlphaComponent(accent, 44));
            ctaBg.setStroke(Math.max(1, Math.round(vh.density)), ColorUtils.setAlphaComponent(accent, 110));
            vh.cta.setTextColor(0xFFF5F7FA);
            vh.cta.setTypeface(sMedium);
        }
        vh.cta.setBackground(ctaBg);
    }

    private static int dp(float d, float value) {
        return Math.round(value * d);
    }

    private static final class BannerViewHolder extends ViewHolder {
        final View card;
        final View badge;
        final ImageView icon;
        final TextView title;
        final TextView cta;
        final float density;

        BannerViewHolder(View root, View card, View badge, ImageView icon, TextView title, TextView cta, float density) {
            super(root);
            this.card = card;
            this.badge = badge;
            this.icon = icon;
            this.title = title;
            this.cta = cta;
            this.density = density;
        }
    }
}
