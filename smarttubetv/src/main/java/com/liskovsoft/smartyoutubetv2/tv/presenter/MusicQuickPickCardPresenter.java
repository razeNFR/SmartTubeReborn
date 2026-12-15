package com.liskovsoft.smartyoutubetv2.tv.presenter;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.bumptech.glide.Glide;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.presenter.base.LongClickPresenter;
import com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle;
import com.liskovsoft.smartyoutubetv2.tv.util.ViewUtil;

/**
 * YouTube Music "Sélection rapide" & "Reprises et remix" Horizontal Track Card Presenter:
 * Left: 52dp x 52dp 1:1 square cover with play overlay
 * Right: Bold Song Title + "Artist • Lectures • Album" subtitle.
 */
public class MusicQuickPickCardPresenter extends LongClickPresenter {
    private static final int CARD_WIDTH_DP = 296;
    private static final int CARD_HEIGHT_DP = 68;
    private static final int THUMB_SIZE_DP = 52;

    private static class HolderViews {
        LinearLayout root;
        ImageView thumbView;
        FrameLayout playBadge;
        TextView titleView;
        TextView subtitleView;
    }

    @Override
    public ViewHolder onCreateViewHolder(ViewGroup parent) {
        Context context = parent.getContext();
        float density = context.getResources().getDisplayMetrics().density;

        int widthPx = Math.round(CARD_WIDTH_DP * density);
        int heightPx = Math.round(CARD_HEIGHT_DP * density);
        int thumbPx = Math.round(THUMB_SIZE_DP * density);
        int thumbRadiusPx = Math.round(6 * density);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setGravity(Gravity.CENTER_VERTICAL);
        root.setFocusable(true);
        root.setFocusableInTouchMode(true);
        int padH = Math.round(8 * density);
        int padV = Math.round(8 * density);
        root.setPadding(padH, padV, Math.round(14 * density), padV);
        root.setLayoutParams(new ViewGroup.LayoutParams(widthPx, heightPx));

        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setCornerRadius(Math.round(8 * density));
        cardBg.setColor(0x0DFFFFFF);
        cardBg.setStroke(Math.max(1, Math.round(density)), 0x14FFFFFF);
        root.setBackground(cardBg);

        FrameLayout thumbContainer = new FrameLayout(context);
        LinearLayout.LayoutParams thumbLp = new LinearLayout.LayoutParams(thumbPx, thumbPx);
        thumbLp.rightMargin = Math.round(12 * density);
        thumbContainer.setLayoutParams(thumbLp);
        if (android.os.Build.VERSION.SDK_INT >= 21) {
            thumbContainer.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), thumbRadiusPx);
                }
            });
            thumbContainer.setClipToOutline(true);
        }

        ImageView thumbView = new ImageView(context);
        thumbView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumbContainer.addView(thumbView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        FrameLayout playBadge = new FrameLayout(context);
        playBadge.setBackgroundColor(0x73000000);
        playBadge.setVisibility(View.GONE);
        ImageView playIcon = new ImageView(context);
        playIcon.setImageResource(R.drawable.ic_gtv_play);
        playIcon.setColorFilter(Color.WHITE);
        int playSz = Math.round(20 * density);
        playBadge.addView(playIcon, new FrameLayout.LayoutParams(playSz, playSz, Gravity.CENTER));
        thumbContainer.addView(playBadge, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        root.addView(thumbContainer);

        LinearLayout textCol = new LinearLayout(context);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams textColLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        root.addView(textCol, textColLp);

        TextView titleView = new TextView(context);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        titleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        titleView.setTextColor(Color.WHITE);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(titleView);

        TextView subtitleView = new TextView(context);
        subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        subtitleView.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        subtitleView.setTextColor(0x99FFFFFF);
        subtitleView.setSingleLine(true);
        subtitleView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = Math.round(2 * density);
        textCol.addView(subtitleView, subLp);

        HolderViews hv = new HolderViews();
        hv.root = root;
        hv.thumbView = thumbView;
        hv.playBadge = playBadge;
        hv.titleView = titleView;
        hv.subtitleView = subtitleView;
        root.setTag(hv);

        root.setOnFocusChangeListener((v, hasFocus) -> {
            int accent = ModernCardStyle.getAccentColor(context);
            GradientDrawable bg = (GradientDrawable) root.getBackground();
            if (hasFocus) {
                bg.setColor(0x26FFFFFF);
                bg.setStroke(Math.max(2, Math.round(2 * density)), accent);
                playBadge.setVisibility(View.VISIBLE);
                subtitleView.setTextColor(0xCCFFFFFF);
            } else {
                bg.setColor(0x0DFFFFFF);
                bg.setStroke(Math.max(1, Math.round(density)), 0x14FFFFFF);
                playBadge.setVisibility(View.GONE);
                subtitleView.setTextColor(0x99FFFFFF);
            }
        });

        return new ViewHolder(root);
    }

    @Override
    public void onBindViewHolder(ViewHolder viewHolder, Object item) {
        super.onBindViewHolder(viewHolder, item);

        if (!(item instanceof Video) || !(viewHolder.view.getTag() instanceof HolderViews)) {
            return;
        }

        Video video = (Video) item;
        HolderViews hv = (HolderViews) viewHolder.view.getTag();
        Context context = viewHolder.view.getContext();

        hv.titleView.setText(video.getTitle());

        String sub = video.getSecondTitle() != null ? video.getSecondTitle().toString() : null;
        if (sub != null) {
            sub = sub.replace(" - Topic", "")
                    .replaceAll("(?i)(•\\s*titre\\s*)+•", "•")
                    .replaceAll("(?i)^titre\\s*•\\s*titre\\s*•", "Titre •")
                    .trim();
        }
        hv.subtitleView.setText(sub);

        Glide.with(context)
                .load(video.getCardImageUrl())
                .apply(ViewUtil.glideOptions())
                .centerCrop()
                .into(hv.thumbView);
    }

    @Override
    public void onUnbindViewHolder(ViewHolder viewHolder) {
        super.onUnbindViewHolder(viewHolder);
        if (viewHolder.view.getTag() instanceof HolderViews) {
            HolderViews hv = (HolderViews) viewHolder.view.getTag();
            Glide.with(viewHolder.view.getContext()).clear(hv.thumbView);
        }
    }
}
