package com.liskovsoft.smartyoutubetv2.tv.util;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.ScaleDrawable;
import android.os.Build.VERSION;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;
import androidx.core.graphics.drawable.DrawableCompat;

import java.util.Locale;

import com.liskovsoft.smartyoutubetv2.common.prefs.MainUIData;
import com.liskovsoft.smartyoutubetv2.tv.R;

/**
 * Google TV like cards (enabled by the cardModernStyle theme attribute):
 * rounded thumbnail, focus ring, title and info written on the thumbnail over a gradient,
 * badge as a pill in the top corner.
 */
public final class ModernCardStyle {
    private static final float SCRIM_HEIGHT = 0.75f;
    private static final int BADGE_ALPHA = 0xCC;
    private static final int GOOD_LIKE_PERCENT = 90;
    private static final int FAIR_LIKE_PERCENT = 75;
    // "Channel • 1,9 M de vues • il y a 2 semaines"
    private static final String INFO_SEPARATOR = "[•·]";
    private static final String[] DATE_KEYWORDS = {"il y a", "hier", "aujourd", "ago", "yesterday", "today", "streamed", "diffusé", "premiere", "première", "publi"};

    private ModernCardStyle() {}

    public static boolean isEnabled(Context context) {
        if (context == null) {
            return true;
        }
        TypedValue value = new TypedValue();
        return !context.getTheme().resolveAttribute(R.attr.cardModernStyle, value, true)
                || (value.type == TypedValue.TYPE_INT_BOOLEAN && value.data != 0);
    }

    public static int getAccentColor(Context context) {
        if (context == null) {
            return 0xFFFF5252;
        }
        MainUIData.ColorScheme scheme = MainUIData.instance(context).getColorScheme();
        int color = scheme != null && scheme.accentColor != 0
                ? scheme.accentColor
                : ContextCompat.getColor(context, R.color.gtv_accent);
        com.liskovsoft.sharedutils.helpers.MessageHelpers.setAccentColor(color);
        return color;
    }

    public static int getAccentDimColor(Context context) {
        if (context == null) {
            return 0x33FF5252;
        }
        MainUIData.ColorScheme scheme = MainUIData.instance(context).getColorScheme();
        return scheme != null && scheme.accentDimColor != 0
                ? scheme.accentDimColor
                : ContextCompat.getColor(context, R.color.gtv_accent_dim);
    }

    /**
     * Should be called once after the card is created.
     */
    public static void apply(View cardView, int imageHeight) {
        cardView.setBackgroundColor(Color.TRANSPARENT);

        View infoField = cardView.findViewById(R.id.info_field);
        if (infoField != null) {
            infoField.setBackgroundColor(Color.TRANSPARENT);
        }

        View image = cardView.findViewById(R.id.main_image_wrapper);

        if (image instanceof RelativeLayout) {
            roundCorners(image);
            addTextOverlay((RelativeLayout) image, imageHeight);
            moveBadgeToTop((RelativeLayout) image);
            addViewsBadge((RelativeLayout) image);
            styleProgress((RelativeLayout) image);
            hideViewsOnOverlap((RelativeLayout) image);
        }

        updateSelection(cardView, false);
    }

    /**
     * Small cards: one line title, so the text doesn't cover the badges
     */
    public static void setCompact(View cardView) {
        View title = cardView.findViewById(R.id.gtv_card_title);
        if (title instanceof TextView) {
            ((TextView) title).setMaxLines(1);
        }
    }

    /**
     * Narrow cards: the views count gives way to the duration badge when both don't fit on the same line
     */
    private static void hideViewsOnOverlap(RelativeLayout image) {
        image.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            View views = image.findViewById(R.id.gtv_card_views);
            View badge = image.findViewById(R.id.extra_text_badge);
            if (views == null || badge == null || views.getVisibility() != View.VISIBLE || badge.getVisibility() != View.VISIBLE) {
                return;
            }
            int gap = image.getResources().getDimensionPixelSize(R.dimen.gtv_card_badge_padding_h);
            if (views.getRight() + gap > badge.getLeft()) {
                views.setVisibility(View.GONE);
            }
        });
    }

    /**
     * Writes the video's info on the thumbnail
     */
    public static void bind(View cardView, CharSequence title, CharSequence info) {
        setText(cardView.findViewById(R.id.gtv_card_title), title);

        // The views count goes to a pill on the thumbnail, the rest stays under the title
        // The publication date is highlighted (important info)
        String views = null;
        SpannableStringBuilder rest = new SpannableStringBuilder();
        int highlightColor = ContextCompat.getColor(cardView.getContext(), R.color.gtv_text_primary);

        if (info != null) {
            for (String part : info.toString().split(INFO_SEPARATOR)) {
                String trimmed = part.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                if (views == null && isViewsCount(trimmed)) {
                    views = shortenViews(trimmed);
                } else {
                    if (rest.length() > 0) {
                        rest.append(" • ");
                    }
                    int start = rest.length();
                    rest.append(trimmed);
                    if (isDate(trimmed)) {
                        rest.setSpan(new ForegroundColorSpan(highlightColor), start, rest.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        rest.setSpan(new StyleSpan(Typeface.BOLD), start, rest.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    }
                }
            }
        }

        setText(cardView.findViewById(R.id.gtv_card_info), rest);
        View viewsBadge = cardView.findViewById(R.id.gtv_card_views);
        setText(viewsBadge, views);
        if (viewsBadge != null) {
            viewsBadge.setTag(R.id.gtv_card_views, views); // without the likes (added later)
        }
    }

    /**
     * Video in progress: room for the progress bar under the text
     */
    public static void bindProgress(View cardView, int percentWatched) {
        View text = cardView.findViewById(R.id.gtv_card_text);

        if (text != null) {
            Resources res = cardView.getResources();
            int padding = res.getDimensionPixelSize(R.dimen.gtv_card_text_padding);
            int bottom = percentWatched > 0 ? padding + res.getDimensionPixelSize(R.dimen.gtv_card_progress_room) : padding;
            text.setPadding(padding, padding, padding, bottom);
        }
    }

    /**
     * "X min left" instead of the duration for the videos in progress (null if not applicable)
     */
    public static String getRemainingBadge(Context context, String duration, int percentWatched) {
        if (duration == null || percentWatched <= 0 || percentWatched >= 97) {
            return null;
        }

        int seconds = 0;
        for (String part : duration.trim().split(":")) {
            try {
                seconds = seconds * 60 + Integer.parseInt(part.trim());
            } catch (NumberFormatException e) {
                return null; // not a duration (e.g. "LIVE")
            }
        }

        if (seconds <= 0) {
            return null;
        }

        int remainingMin = (int) Math.ceil(seconds * (100 - percentWatched) / 100f / 60f);
        return context.getString(R.string.gtv_remaining_min, Math.max(remainingMin, 1));
    }

    private static void styleProgress(RelativeLayout image) {
        View progress = image.findViewById(R.id.clip_progress);
        View container = image.findViewById(R.id.clip_info);

        if (!(progress instanceof android.widget.ProgressBar) || container == null) {
            return;
        }

        Resources res = image.getResources();
        float density = res.getDisplayMetrics().density;

        // Rounded bar inside the thumbnail, away from the edges
        RelativeLayout.LayoutParams params = (RelativeLayout.LayoutParams) container.getLayoutParams();
        params.removeRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
        alignToImage(params);
        int margin = res.getDimensionPixelSize(R.dimen.gtv_card_progress_margin);
        params.setMargins(margin, 0, margin, margin);
        container.setLayoutParams(params);

        ViewGroup.LayoutParams progressParams = progress.getLayoutParams();
        progressParams.height = res.getDimensionPixelSize(R.dimen.gtv_card_progress_height);
        progress.setLayoutParams(progressParams);

        float radius = 3f * density;
        GradientDrawable track = new GradientDrawable();
        track.setCornerRadius(radius);
        track.setColor(0x59FFFFFF);

        GradientDrawable fill = new GradientDrawable();
        fill.setCornerRadius(radius);
        fill.setColor(getAccentColor(image.getContext()));

        ScaleDrawable scaleFill = new ScaleDrawable(fill, Gravity.START, 1.0f, -1.0f);
        LayerDrawable layerDrawable = new LayerDrawable(new Drawable[] {track, scaleFill});
        layerDrawable.setId(0, android.R.id.background);
        layerDrawable.setId(1, android.R.id.progress);

        ((android.widget.ProgressBar) progress).setProgressDrawable(layerDrawable);
    }

    /**
     * Green, amber or red depending on the share of likes
     */
    static int getLikeColorRes(int percent) {
        return percent >= GOOD_LIKE_PERCENT ? R.color.gtv_like : percent >= FAIR_LIKE_PERCENT ? R.color.gtv_like_fair : R.color.gtv_dislike;
    }

    static boolean isViewsCount(String part) {
        String lower = part.toLowerCase(Locale.ROOT);
        return lower.matches(".*\\d.*") && (lower.contains("vue") || lower.contains("view") || lower.contains("spectateur") || lower.contains("watching"));
    }

    static boolean isDate(String part) {
        String lower = part.toLowerCase(Locale.ROOT);
        for (String keyword : DATE_KEYWORDS) {
            if (lower.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    static String shortenViews(String views) {
        // YouTube uses non-breaking spaces
        return views.replaceAll("[\\s\\u00A0]de[\\s\\u00A0]vues", " vues");
    }

    private static final Typeface sMediumTypeface = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private static int sCachedRingAccent;
    private static float sCachedRingRadius;
    private static android.graphics.drawable.Drawable.ConstantState sCachedRingState;

    public static void updateSelection(View cardView, boolean selected) {
        View image = cardView.findViewById(R.id.main_image_wrapper);
        if (image != null && VERSION.SDK_INT >= 23) {
            if (selected) {
                Resources res = cardView.getResources();
                int accent = getAccentColor(cardView.getContext());
                float radius = res.getDimension(R.dimen.gtv_card_corner_radius);
                if (sCachedRingState == null || sCachedRingAccent != accent || sCachedRingRadius != radius) {
                    GradientDrawable ring = new GradientDrawable();
                    ring.setCornerRadius(radius);
                    ring.setColor(Color.TRANSPARENT);
                    int strokeWidth = Math.max(2, (int) (2.5f * res.getDisplayMetrics().density));
                    ring.setStroke(strokeWidth, accent);
                    sCachedRingAccent = accent;
                    sCachedRingRadius = radius;
                    sCachedRingState = ring.getConstantState();
                }
                if (sCachedRingState != null) {
                    image.setForeground(sCachedRingState.newDrawable());
                }
            } else {
                image.setForeground(null);
            }
        }
    }

    /**
     * Badge background: keeps the pill shape when the color changes (e.g. red for live)
     */
    public static void setBadgeColor(TextView badge, int color) {
        if (badge.getBackground() instanceof GradientDrawable) {
            ((GradientDrawable) badge.getBackground()).setColor(Color.argb(BADGE_ALPHA, Color.red(color), Color.green(color), Color.blue(color)));
        } else {
            badge.setBackgroundColor(color);
        }
    }

    private static void roundCorners(View image) {
        if (VERSION.SDK_INT < 21) {
            return;
        }

        float radius = image.getResources().getDimension(R.dimen.gtv_card_corner_radius);
        image.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        });
        image.setClipToOutline(true);
    }

    private static void addTextOverlay(RelativeLayout image, int imageHeight) {
        if (image.findViewById(R.id.gtv_card_text) != null) {
            return;
        }

        Context context = image.getContext();
        Resources res = context.getResources();

        // Below the badge and progress bar (they stay on top)
        int index = Math.min(2, image.getChildCount());

        View scrim = new View(context);
        scrim.setId(R.id.gtv_card_scrim);
        scrim.setBackgroundResource(R.drawable.gtv_card_scrim);
        // Anchored to the thumbnail (the wrapper's size depends on its content)
        RelativeLayout.LayoutParams scrimParams = new RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, (int) (imageHeight * SCRIM_HEIGHT));
        alignToImage(scrimParams);
        image.addView(scrim, index, scrimParams);

        LinearLayout text = new LinearLayout(context);
        text.setId(R.id.gtv_card_text);
        text.setOrientation(LinearLayout.VERTICAL);
        int padding = res.getDimensionPixelSize(R.dimen.gtv_card_text_padding);
        text.setPadding(padding, padding, padding, padding);

        TextView title = new TextView(context);
        title.setId(R.id.gtv_card_title);
        title.setTextColor(ContextCompat.getColor(context, R.color.gtv_text_primary));
        title.setTextSize(TypedValue.COMPLEX_UNIT_PX, res.getDimension(R.dimen.gtv_card_title_text_size));
        title.setTypeface(sMediumTypeface);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        text.addView(title);

        TextView info = new TextView(context);
        info.setId(R.id.gtv_card_info);
        info.setTextColor(ContextCompat.getColor(context, R.color.gtv_text_secondary));
        info.setTextSize(TypedValue.COMPLEX_UNIT_PX, res.getDimension(R.dimen.gtv_card_info_text_size));
        info.setMaxLines(1);
        info.setEllipsize(TextUtils.TruncateAt.END);
        text.addView(info);

        RelativeLayout.LayoutParams textParams = new RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alignToImage(textParams);
        image.addView(text, index + 1, textParams);
    }

    private static void alignToImage(RelativeLayout.LayoutParams params) {
        params.addRule(RelativeLayout.ALIGN_BOTTOM, R.id.main_image);
        params.addRule(RelativeLayout.ALIGN_LEFT, R.id.main_image);
        params.addRule(RelativeLayout.ALIGN_RIGHT, R.id.main_image);
    }

    private static void addViewsBadge(RelativeLayout image) {
        if (image.findViewById(R.id.gtv_card_views) != null) {
            return;
        }

        Resources res = image.getResources();
        TextView views = new TextView(image.getContext());
        views.setId(R.id.gtv_card_views);
        // Dark pill like the duration (readable on any thumbnail), white text, accent eye icon
        views.setBackground(createPill(res));
        views.setTextColor(ContextCompat.getColor(image.getContext(), R.color.gtv_text_primary));
        views.setTypeface(sMediumTypeface);
        Drawable eye = ContextCompat.getDrawable(image.getContext(), R.drawable.ic_gtv_eye);
        if (eye != null) {
            eye = DrawableCompat.wrap(eye.mutate());
            DrawableCompat.setTint(eye, getAccentColor(image.getContext()));
            int iconSize = res.getDimensionPixelSize(R.dimen.gtv_card_badge_icon_size);
            eye.setBounds(0, 0, iconSize, iconSize);
            views.setCompoundDrawablesRelative(eye, null, null, null);
            views.setCompoundDrawablePadding(res.getDimensionPixelSize(R.dimen.gtv_card_badge_padding_v) + 2);
        }
        views.setGravity(Gravity.CENTER_VERTICAL);
        views.setTextSize(TypedValue.COMPLEX_UNIT_PX, res.getDimension(R.dimen.gtv_card_badge_text_size));
        views.setMaxLines(1);
        int paddingH = res.getDimensionPixelSize(R.dimen.gtv_card_badge_padding_h);
        int paddingV = res.getDimensionPixelSize(R.dimen.gtv_card_badge_padding_v);
        views.setPadding(paddingH, paddingV, paddingH, paddingV);
        views.setVisibility(View.GONE);

        int margin = res.getDimensionPixelSize(R.dimen.gtv_card_badge_margin);
        RelativeLayout.LayoutParams params = new RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.addRule(RelativeLayout.ALIGN_TOP, R.id.main_image);
        params.addRule(RelativeLayout.ALIGN_LEFT, R.id.main_image);
        params.setMargins(margin, margin, margin, margin);
        image.addView(views, params);
    }

    /**
     * Share of likes after the views count, colored by score (green, amber, red)
     */
    public static void bindLikePercent(View cardView, int percent) {
        View views = cardView.findViewById(R.id.gtv_card_views);
        Object base = views != null ? views.getTag(R.id.gtv_card_views) : null;

        if (!(views instanceof TextView) || !(base instanceof CharSequence)) {
            return;
        }

        if (percent < 0) {
            ((TextView) views).setText((CharSequence) base);
            return;
        }

        int color = ContextCompat.getColor(cardView.getContext(), getLikeColorRes(percent));
        SpannableStringBuilder text = new SpannableStringBuilder((CharSequence) base).append(" · ");
        int start = text.length();
        text.append(String.format(Locale.getDefault(), "%d %%", percent));
        text.setSpan(new ForegroundColorSpan(color), start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        ((TextView) views).setText(text);
    }

    private static GradientDrawable createPill(Resources res) {
        GradientDrawable pill = new GradientDrawable();
        pill.setCornerRadius(res.getDimension(R.dimen.gtv_card_corner_radius));
        pill.setColor(Color.argb(BADGE_ALPHA, 0, 0, 0));
        return pill;
    }

    private static void moveBadgeToTop(RelativeLayout image) {
        TextView badge = image.findViewById(R.id.extra_text_badge);

        if (badge == null || badge.getParent() == image) {
            return;
        }

        Resources res = image.getResources();

        ((ViewGroup) badge.getParent()).removeView(badge);

        badge.setBackground(createPill(res));
        badge.setTextColor(ContextCompat.getColor(image.getContext(), R.color.gtv_text_primary));
        badge.setTextSize(TypedValue.COMPLEX_UNIT_PX, res.getDimension(R.dimen.gtv_card_badge_text_size));
        int paddingH = res.getDimensionPixelSize(R.dimen.gtv_card_badge_padding_h);
        int paddingV = res.getDimensionPixelSize(R.dimen.gtv_card_badge_padding_v);
        badge.setPadding(paddingH, paddingV, paddingH, paddingV);

        int margin = res.getDimensionPixelSize(R.dimen.gtv_card_badge_margin);
        RelativeLayout.LayoutParams params = new RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.addRule(RelativeLayout.ALIGN_TOP, R.id.main_image);
        params.addRule(RelativeLayout.ALIGN_RIGHT, R.id.main_image);
        params.setMargins(margin, margin, margin, margin);
        image.addView(badge, params);
    }

    private static void setText(View view, CharSequence text) {
        if (view instanceof TextView) {
            ((TextView) view).setText(text);
            view.setVisibility(TextUtils.isEmpty(text) ? View.GONE : View.VISIBLE);
        }
    }
}
