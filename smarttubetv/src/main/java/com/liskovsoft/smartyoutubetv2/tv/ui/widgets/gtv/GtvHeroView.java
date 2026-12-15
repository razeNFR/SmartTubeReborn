package com.liskovsoft.smartyoutubetv2.tv.ui.widgets.gtv;

import android.content.Context;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.os.Build.VERSION;
import android.view.ViewGroup;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.view.LayoutInflater;
import com.liskovsoft.smartyoutubetv2.common.prefs.MainUIData;
import com.liskovsoft.smartyoutubetv2.tv.ui.widgets.embedplayer.EmbedPlayerView;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.bumptech.glide.request.RequestOptions;

/**
 * Google TV like presentation of the focused video (backdrop image + title, channel, info, description).
 * Drawn behind the rows. Sizes are proportional to the screen (see the mockup).
 */
public class GtvHeroView extends FrameLayout {
    private static final long UPDATE_DELAY_MS = 150;
    private static final float IMAGE_WIDTH = 0.64f;
    private static final float IMAGE_HEIGHT = 0.56f;
    private static final float TEXT_START = 0.045f;
    // Top of the rows (the selected row is aligned there)
    public static final float ROWS_TOP = 0.44f;
    private static final int TEXT_BOTTOM_GAP_DP = 44;
    private static final float TITLE_TEXT_SIZE_SP = 21;
    private static final float TITLE_LONG_TEXT_SIZE_SP = 18;
    private static final float TEXT_WIDTH = 0.42f;
    private View mImageContainer;
    private ImageView mImage;
    private View mText;
    private TextView mChannel;
    private TextView mTitle;
    private TextView mInfo;
    private TextView mDescription;
    private GtvShimmerView mDescriptionLoading;
    // The description may never come (error, no description): the placeholder doesn't stay forever
    private static final long DESCRIPTION_LOADING_MAX_MS = 5_000;
    private final Runnable mHideLoading = () -> showDescriptionLoading(false);
    // Preview of the focused video in place of the image (Settings > Interface > Card preview)
    private static final long PREVIEW_DELAY_MS = 1_200;
    private EmbedPlayerView mPreview;
    private final Runnable mStartPreview = this::startPreview;
    private Video mPendingVideo;
    private String mImageUrl;
    private final Runnable mUpdate = this::applyPendingVideo;

    public GtvHeroView(Context context) {
        super(context);
    }

    public GtvHeroView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();

        mImageContainer = findViewById(R.id.gtv_hero_image_container);
        mImage = findViewById(R.id.gtv_hero_image);
        mText = findViewById(R.id.gtv_hero_text);
        mChannel = findViewById(R.id.gtv_hero_channel);
        if (mChannel != null) {
            mChannel.setTextColor(com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle.getAccentColor(getContext()));
        }
        mTitle = findViewById(R.id.gtv_hero_title);
        mInfo = findViewById(R.id.gtv_hero_info);
        mDescription = findViewById(R.id.gtv_hero_description);

        setupTransparentScrims();
        addDescriptionLoading();
    }

    /**
     * Placeholder where the description will appear (it's loaded after a short stay on the video)
     */
    private void addDescriptionLoading() {
        if (!(mText instanceof ViewGroup)) {
            return;
        }

        mDescriptionLoading = new GtvShimmerView(getContext());
        mDescriptionLoading.setVisibility(View.GONE);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, GtvShimmerView.getHeightPx(getContext()));
        // Aligned with the first line of the description text
        params.topMargin = (int) (6 * getResources().getDisplayMetrics().density);
        ((ViewGroup) mText).addView(mDescriptionLoading, params);
    }

    private void showDescriptionLoading(boolean show) {
        if (mDescriptionLoading == null) {
            return;
        }

        removeCallbacks(mHideLoading);
        mDescriptionLoading.setVisibility(show ? View.VISIBLE : View.GONE);

        if (show) {
            postDelayed(mHideLoading, DESCRIPTION_LOADING_MAX_MS);
        }
    }

    /**
     * The scrims erase the image (transparency) instead of painting the background color over it:
     * the image fades into the page background whatever it is (the Google TV halo)
     */
    private void setupTransparentScrims() {
        if (VERSION.SDK_INT < 21 || !(mImageContainer instanceof ViewGroup)) {
            return;
        }

        ViewGroup container = (ViewGroup) mImageContainer;
        Paint erase = new Paint();
        erase.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));

        for (int i = 0; i < container.getChildCount(); i++) {
            View child = container.getChildAt(i);
            if (child != mImage) {
                child.setLayerType(View.LAYER_TYPE_HARDWARE, erase);
            }
        }

        // The erasing only applies to the image (own layer)
        container.setLayerType(View.LAYER_TYPE_HARDWARE, null);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);

        if (w == 0 || h == 0) {
            return;
        }

        // Layout changes inside onSizeChanged should be posted
        post(() -> {
            LayoutParams imageParams = (LayoutParams) mImageContainer.getLayoutParams();
            imageParams.width = (int) (w * IMAGE_WIDTH);
            imageParams.height = (int) (h * IMAGE_HEIGHT);
            mImageContainer.setLayoutParams(imageParams);

            LayoutParams textParams = (LayoutParams) mText.getLayoutParams();
            textParams.width = (int) (w * TEXT_WIDTH);
            textParams.leftMargin = getResources().getDimensionPixelSize(R.dimen.gtv_rail_width) + (int) (w * TEXT_START);
            // Anchored to the bottom: a long title grows up, not into the rows
            textParams.gravity = Gravity.BOTTOM | Gravity.START;
            textParams.bottomMargin = (int) (h * (1 - ROWS_TOP)) + (int) (TEXT_BOTTOM_GAP_DP * getResources().getDisplayMetrics().density);
            mText.setLayoutParams(textParams);
        });
    }

    /**
     * The description arrives later (prefetched video info). Ignored if another video is shown.
     */
    public void setDescription(String videoId, String description) {
        Video video = mPendingVideo;

        if (video == null || videoId == null || !videoId.equals(video.videoId) || TextUtils.isEmpty(description)) {
            return;
        }

        // Single paragraph, the view shows the beginning
        video.description = description.replaceAll("\\s+", " ").trim();
        showDescriptionLoading(false);
        setText(mDescription, video.description);
        // Soft appearance in place of the placeholder
        mDescription.setAlpha(0);
        mDescription.animate().alpha(1).setDuration(250).start();
    }

    /**
     * Hidden while the sections menu is open (the menu covers the left side)
     */
    public void setTextVisible(boolean visible) {
        mText.animate().alpha(visible ? 1 : 0).setDuration(150).start();
    }

    /**
     * Shows the video after a short delay (fast scrolling doesn't reload everything)
     */
    public void setVideo(Video video) {
        mPendingVideo = video;
        removeCallbacks(mUpdate);
        postDelayed(mUpdate, UPDATE_DELAY_MS);
    }

    private void applyPendingVideo() {
        Video video = mPendingVideo;

        if (video == null) {
            return;
        }

        removeCallbacks(mUpdate);
        removeCallbacks(mHideLoading);
        stopPreview();
        if (video.videoId != null && MainUIData.instance(getContext()).isHeroPreviewEnabled()) {
            postDelayed(mStartPreview, PREVIEW_DELAY_MS);
        }

        setText(mChannel, video.getAuthor());
        setText(mTitle, video.getTitle());
        // Long titles (3 lines) are a bit smaller
        mTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, TITLE_TEXT_SIZE_SP);
        mTitle.post(() -> {
            if (mTitle.getLineCount() > 2) {
                mTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, TITLE_LONG_TEXT_SIZE_SP);
            }
        });
        // Views and date are on the cards, keep the presentation airy
        setText(mInfo, null);
        setText(mDescription, video.description);
        mDescription.animate().cancel();
        mDescription.setAlpha(1);
        showDescriptionLoading(TextUtils.isEmpty(video.description) && video.videoId != null);

        String imageUrl = getImageUrl(video);

        if (imageUrl != null && !imageUrl.equals(mImageUrl) && androidx.core.view.ViewCompat.isAttachedToWindow(this)
                && (!(getContext() instanceof android.app.Activity) || com.liskovsoft.smartyoutubetv2.common.utils.Utils.checkActivity((android.app.Activity) getContext()))) {
            mImageUrl = imageUrl;
            // maxresdefault doesn't exist for every video
            String fallbackUrl = video.videoId != null
                    ? String.format("https://i.ytimg.com/vi/%s/hq720.jpg", video.videoId) : null;
            int targetW = mImageContainer.getWidth() > 0 ? Math.min(1280, mImageContainer.getWidth()) : 1280;
            int targetH = mImageContainer.getHeight() > 0 ? Math.min(720, mImageContainer.getHeight()) : 720;
            RequestOptions opts = RequestOptions.centerCropTransform().override(targetW, targetH);
            Glide.with(getContext())
                    .load(imageUrl)
                    .apply(opts)
                    .transition(DrawableTransitionOptions.withCrossFade(220))
                    .error(Glide.with(getContext())
                            .load(fallbackUrl != null ? fallbackUrl : video.cardImageUrl)
                            .apply(opts))
                    .into(mImage);
        }
    }

    private void startPreview() {
        Video video = mPendingVideo;

        if (video == null || video.videoId == null || !isShown() || !(mImageContainer instanceof ViewGroup)) {
            return;
        }

        if (mPreview == null) {
            mPreview = (EmbedPlayerView) LayoutInflater.from(getContext()).inflate(R.layout.gtv_hero_preview, (ViewGroup) mImageContainer, false);
            mPreview.setQuality(EmbedPlayerView.QUALITY_HIGH);
            // Above the image, under the fades
            ((ViewGroup) mImageContainer).addView(mPreview, ((ViewGroup) mImageContainer).indexOfChild(mImage) + 1);
        }

        mPreview.setMute(MainUIData.instance(getContext()).getCardPreviewType() == MainUIData.CARD_PREVIEW_HERO_MUTED);
        mPreview.openVideo(video);
    }

    /**
     * Also called when the header is hidden or the page is left (a video is opened)
     */
    public void stopPreview() {
        removeCallbacks(mStartPreview);

        if (mPreview != null) {
            EmbedPlayerView preview = mPreview;
            mPreview = null;
            preview.setMute(true);
            preview.finish();
            ((ViewGroup) mImageContainer).removeView(preview);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(mUpdate);
        removeCallbacks(mHideLoading);
        stopPreview();
        super.onDetachedFromWindow();
    }

    private static String getImageUrl(Video video) {
        if (video.videoId != null) {
            // Large thumbnail. The card image is too small for the backdrop.
            return String.format("https://i.ytimg.com/vi/%s/maxresdefault.jpg", video.videoId);
        }

        return video.bgImageUrl != null ? video.bgImageUrl : video.cardImageUrl;
    }

    private static void setText(TextView view, CharSequence text) {
        view.setText(text);
        view.setVisibility(TextUtils.isEmpty(text) ? View.GONE : View.VISIBLE);
    }
}
