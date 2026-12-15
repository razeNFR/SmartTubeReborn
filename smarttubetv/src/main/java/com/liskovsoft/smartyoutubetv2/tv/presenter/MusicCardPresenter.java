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
import com.liskovsoft.smartyoutubetv2.common.prefs.MainUIData;
import com.liskovsoft.smartyoutubetv2.tv.presenter.base.LongClickPresenter;
import com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle;
import com.liskovsoft.smartyoutubetv2.tv.util.ViewUtil;

/**
 * Pure YouTube Music (music.youtube.com) 1:1 Square Card Presenter:
 * Clean unobstructed 1:1 cover on top, bold Title + muted Subtitle underneath.
 */
public class MusicCardPresenter extends LongClickPresenter {
    private static final int COVER_SIZE_DP = 120; // YouTube Music "Listen again" size
    private static final int CORNER_RADIUS_DP = 8;

    private static class HolderViews {
        FrameLayout coverContainer;
        ImageView imageView;
        View focusBorder;
        TextView playIcon;
        TextView titleView;
        TextView subtitleView;
    }

    @Override
    public ViewHolder onCreateViewHolder(ViewGroup parent) {
        Context context = parent.getContext();
        float density = context.getResources().getDisplayMetrics().density;
        float scale = MainUIData.instance(context).getVideoGridScale();
        int sizePx = Math.round(COVER_SIZE_DP * density * scale);
        int radiusPx = Math.round(CORNER_RADIUS_DP * density);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFocusable(true);
        root.setFocusableInTouchMode(true);
        root.setClipChildren(false);
        root.setClipToPadding(false);
        root.setPadding(0, 0, 0, Math.round(4 * density));
        root.setLayoutParams(new ViewGroup.LayoutParams(sizePx, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout coverContainer = new FrameLayout(context);
        LinearLayout.LayoutParams coverLp = new LinearLayout.LayoutParams(sizePx, sizePx);
        coverContainer.setLayoutParams(coverLp);
        GradientDrawable coverBg = new GradientDrawable();
        coverBg.setCornerRadius(radiusPx);
        coverBg.setColor(0xFF18181B);
        coverContainer.setBackground(coverBg);
        if (android.os.Build.VERSION.SDK_INT >= 21) {
            coverContainer.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radiusPx);
                }
            });
            coverContainer.setClipToOutline(true);
        }

        ImageView imageView = new ImageView(context);
        imageView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        coverContainer.addView(imageView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Subtle centered play triangle (like Réécouter & Votre découverte du jour on music.youtube.com)
        TextView playIcon = new TextView(context);
        playIcon.setText("▶");
        playIcon.setTextColor(Color.WHITE);
        playIcon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
        playIcon.setGravity(Gravity.CENTER);
        GradientDrawable playBg = new GradientDrawable();
        playBg.setShape(GradientDrawable.OVAL);
        playBg.setColor(0x88000000);
        playIcon.setBackground(playBg);
        int playSize = Math.round(42 * density);
        FrameLayout.LayoutParams playLp = new FrameLayout.LayoutParams(playSize, playSize, Gravity.CENTER);
        coverContainer.addView(playIcon, playLp);

        // Focus ring on the 1:1 cover
        View focusBorder = new View(context);
        GradientDrawable borderDrawable = new GradientDrawable();
        borderDrawable.setCornerRadius(radiusPx);
        borderDrawable.setColor(Color.TRANSPARENT);
        borderDrawable.setStroke(Math.max(2, Math.round(2.5f * density)), Color.WHITE);
        focusBorder.setBackground(borderDrawable);
        focusBorder.setVisibility(View.GONE);
        coverContainer.addView(focusBorder, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        root.addView(coverContainer);

        TextView titleView = new TextView(context);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        titleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        titleView.setTextColor(0xFFF1F5F9);
        titleView.setMaxLines(2);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleLp.topMargin = Math.round(6 * density);
        root.addView(titleView, titleLp);

        TextView subtitleView = new TextView(context);
        subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        subtitleView.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        subtitleView.setTextColor(0x99FFFFFF);
        subtitleView.setMaxLines(1); // a tall subtitle left a big gap before the next row
        subtitleView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = Math.round(2 * density);
        root.addView(subtitleView, subLp);

        HolderViews hv = new HolderViews();
        hv.coverContainer = coverContainer;
        hv.imageView = imageView;
        hv.focusBorder = focusBorder;
        hv.playIcon = playIcon;
        hv.titleView = titleView;
        hv.subtitleView = subtitleView;
        root.setTag(hv);

        root.setOnFocusChangeListener((v, hasFocus) -> {
            int accent = ModernCardStyle.getAccentColor(context);
            GradientDrawable ring = (GradientDrawable) focusBorder.getBackground();
            ring.setStroke(Math.max(2, Math.round(2.5f * density)), accent);
            focusBorder.setVisibility(hasFocus ? View.VISIBLE : View.GONE);
            titleView.setTextColor(hasFocus ? Color.WHITE : 0xFFF1F5F9);
            subtitleView.setTextColor(hasFocus ? 0xCCFFFFFF : 0x99FFFFFF);
            GradientDrawable pBg = (GradientDrawable) playIcon.getBackground();
            pBg.setColor(hasFocus ? accent : 0x77000000);
            playIcon.setTextColor(hasFocus ? 0xFF0A0B0E : Color.WHITE);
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

        String songLabel = context.getString(com.liskovsoft.smartyoutubetv2.tv.R.string.music_mode_song);
        String secondTitle = video.getSecondTitle() != null ? video.getSecondTitle().toString() : null;
        if (secondTitle != null) {
            secondTitle = secondTitle.replace(" - Topic", "")
                    .replaceAll("(?i)(•\\s*(titre|song)\\s*)+•", "•")
                    .replaceAll("(?i)^(titre|song)\\s*•\\s*(titre|song)\\s*•", songLabel + " •")
                    .trim();
        }
        if (video.hasVideo() && secondTitle != null && !secondTitle.isEmpty()) {
            String lower = secondTitle.toLowerCase(java.util.Locale.ROOT);
            if (!lower.contains("titre") && !lower.contains("song") && !lower.contains("track")
                    && !lower.contains("video") && !lower.contains("vidéo")
                    && !lower.contains("album") && !lower.contains("single")
                    && !lower.contains("playlist") && !lower.contains("podcast")
                    && !lower.contains("episode") && !lower.contains("épisode")) {
                secondTitle = songLabel + " • " + secondTitle;
            }
        }
        hv.subtitleView.setText(secondTitle);
        hv.subtitleView.setVisibility(TextUtils.isEmpty(secondTitle) ? View.GONE : View.VISIBLE);

        // Show play triangle on direct playable tracks/mixes
        hv.playIcon.setVisibility(View.VISIBLE);
        hv.playIcon.setAlpha(video.hasVideo() ? 0.92f : 0.75f);

        if (com.liskovsoft.youtubeapi.service.YouTubeContentService.MUSIC_HISTORY_IMAGE.equals(video.getCardImageUrl())) {
            Glide.with(context).clear(hv.imageView);
            hv.imageView.setImageBitmap(com.liskovsoft.smartyoutubetv2.tv.ui.music.MusicArtGenerator.getHistoryCoverBitmap());
        } else {
            Glide.with(context)
                    .load(getSquareFriendlyImage(video))
                    .apply(ViewUtil.glideOptions())
                    .centerCrop()
                    .into(hv.imageView);
        }
    }

    /**
     * Square card without black bars: the YouTube Music cover of a song, else the 16:9 thumbnail
     * (hqdefault/sddefault are 4:3 with black bands on videos) cropped to the center.
     */
    private static String getSquareFriendlyImage(com.liskovsoft.smartyoutubetv2.common.app.models.data.Video video) {
        com.liskovsoft.youtubeapi.music.YtMusicApi.MusicInfo info = com.liskovsoft.youtubeapi.music.YtMusicApi.getCachedInfo(video.videoId);
        if (info != null && !info.partial) {
            if (info.isSong() && info.thumbnailUrl != null) {
                return info.thumbnailUrl;
            }
            if (info.audioThumbnailUrl != null) {
                return info.audioThumbnailUrl;
            }
        }
        String url = video.getCardImageUrl();
        if (url != null && url.contains("i.ytimg.com/vi/")) {
            url = url.replace("/hqdefault.jpg", "/mqdefault.jpg").replace("/sddefault.jpg", "/mqdefault.jpg")
                    .replace("/hq720.jpg", "/mqdefault.jpg");
        }
        return url;
    }

    @Override
    public void onUnbindViewHolder(ViewHolder viewHolder) {
        super.onUnbindViewHolder(viewHolder);
        if (viewHolder.view.getTag() instanceof HolderViews) {
            HolderViews hv = (HolderViews) viewHolder.view.getTag();
            Glide.with(viewHolder.view.getContext()).clear(hv.imageView);
        }
    }
}
