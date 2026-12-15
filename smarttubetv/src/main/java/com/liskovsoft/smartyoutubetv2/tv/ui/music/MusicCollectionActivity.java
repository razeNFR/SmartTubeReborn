package com.liskovsoft.smartyoutubetv2.tv.ui.music;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.fragment.app.FragmentActivity;
import androidx.leanback.widget.VerticalGridView;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;
import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Playlist;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.PlaybackPresenter;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle;
import com.liskovsoft.youtubeapi.music.YtMusicApi;
import com.liskovsoft.youtubeapi.music.YtMusicApi.MusicCollection;
import com.liskovsoft.youtubeapi.music.YtMusicApi.MusicTrack;
import com.liskovsoft.youtubeapi.music.YtMusicAuth;
import com.liskovsoft.youtubeapi.service.YouTubeContentService;
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import io.reactivex.disposables.Disposable;

/**
 * YouTube Music album / playlist / mix / history page:
 * cover, title, artist, action buttons, animated skeleton loading, and progressive page streaming.
 */
public class MusicCollectionActivity extends FragmentActivity {
    public static final String EXTRA_BROWSE_ID = "browse_id";
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_THUMBNAIL = "thumbnail";
    private static final int MAX_SHUFFLE = 50;

    private float mDensity;
    private int mAccent;
    private ImageView mBackdrop;
    private ImageView mCover;
    private TextView mTitle;
    private TextView mArtist;
    private TextView mSubtitle;
    private TextView mSecondSubtitle;
    private TextView mDescription;
    private TextView mStatus;
    private LinearLayout mButtons;
    private ButtonsSkeletonView mButtonsSkeleton;
    private LinearLayout mLoadingMoreBar;
    private View mLoadingDot;
    private TextView mLoadingMoreText;
    private ValueAnimator mDotPulseAnimator;
    private TrackListSkeletonView mTrackSkeleton;
    private VerticalGridView mTracksView;

    private final List<MusicTrack> mDisplayTracks = new ArrayList<>();
    private TracksAdapter mAdapter;
    private MusicCollection mCollection;
    private boolean mAutoTrackCountSubtitle;
    private volatile boolean mCancelled;
    private Disposable mSaveAction;

    public static void start(Context context, String browseId, String title, String thumbnail) {
        Intent intent = new Intent(context, MusicCollectionActivity.class);
        intent.putExtra(EXTRA_BROWSE_ID, browseId);
        intent.putExtra(EXTRA_TITLE, title);
        intent.putExtra(EXTRA_THUMBNAIL, thumbnail);
        if (!(context instanceof android.app.Activity)) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        context.startActivity(intent);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mDensity = getResources().getDisplayMetrics().density;
        com.liskovsoft.smartyoutubetv2.common.misc.MusicHelper.setMainTaskAlive(true);
        mAccent = ModernCardStyle.getAccentColor(this);
        setContentView(buildLayout());

        String browseId = getIntent().getStringExtra(EXTRA_BROWSE_ID);
        mTitle.setText(getIntent().getStringExtra(EXTRA_TITLE));
        loadArtwork(getIntent().getStringExtra(EXTRA_THUMBNAIL));

        startLoading(browseId);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // Another album/playlist opened while this page exists: show that one
        setIntent(intent);
        recreate();
    }

    @Override
    protected void onDestroy() {
        mCancelled = true;
        stopDotPulse();
        super.onDestroy();
        if (mSaveAction != null) {
            mSaveAction.dispose();
        }
    }

    private boolean isStopping() {
        return mCancelled || isFinishing() || (Build.VERSION.SDK_INT >= 17 && isDestroyed());
    }

    private void startLoading(String browseId) {
        Thread worker = new Thread(() -> {
            final boolean[] bound = {false};

            YtMusicApi.CollectionCallback ytmCallback = new YtMusicApi.CollectionCallback() {
                @Override
                public boolean onInitialPage(MusicCollection collection, boolean hasMorePages) {
                    if (isStopping()) {
                        return false;
                    }
                    if (collection == null || collection.tracks.isEmpty()) {
                        return false;
                    }
                    if (isHistoryMusic(browseId)) {
                        if (TextUtils.isEmpty(collection.title)) {
                            collection.title = getIntent().getStringExtra(EXTRA_TITLE);
                        }
                        collection.thumbnailUrl = YouTubeContentService.MUSIC_HISTORY_IMAGE;
                    }
                    List<MusicTrack> firstBatch = new ArrayList<>(collection.tracks);
                    bound[0] = true;
                    runOnUiThread(() -> bindInitialPage(collection, firstBatch, hasMorePages));
                    return !isStopping();
                }

                @Override
                public boolean onNextPage(List<MusicTrack> newTracks, boolean hasMorePages) {
                    if (isStopping()) {
                        return false;
                    }
                    List<MusicTrack> batch = newTracks != null ? new ArrayList<>(newTracks) : Collections.emptyList();
                    runOnUiThread(() -> appendTracksPage(batch, hasMorePages));
                    return !isStopping();
                }
            };

            if (isHistoryMusic(browseId)) {
                if (YtMusicAuth.isSignedIn()) {
                    YtMusicApi.loadCollectionProgressive(YouTubeContentService.MUSIC_HISTORY_BROWSE_ID, ytmCallback);
                }
                if (!bound[0] && !isStopping()) {
                    MusicCollection fallback = loadHistoryFallback();
                    if (fallback != null && !fallback.tracks.isEmpty()) {
                        List<MusicTrack> firstBatch = new ArrayList<>(fallback.tracks);
                        bound[0] = true;
                        runOnUiThread(() -> bindInitialPage(fallback, firstBatch, false));
                    }
                }
                if (!bound[0] && !isStopping()) {
                    runOnUiThread(() -> showEmptyOrError(true));
                }
                return;
            }

            if (isLikedMusic(browseId)) {
                if (YtMusicAuth.isSignedIn()) {
                    YtMusicApi.loadCollectionProgressive("VLLM", ytmCallback);
                }
                if (!bound[0] && !isStopping()) {
                    streamTvPages("VLLM", "LM", true, bound);
                }
                if (!bound[0] && !isStopping()) {
                    runOnUiThread(() -> showEmptyOrError(false));
                }
                return;
            }

            // Standard playlist / album / mix
            YtMusicApi.loadCollectionProgressive(browseId, ytmCallback);
            if (!bound[0] && !isStopping() && browseId != null && browseId.startsWith("VL")) {
                streamTvPages(browseId, browseId.substring(2), false, bound);
            }
            if (!bound[0] && !isStopping()) {
                runOnUiThread(() -> showEmptyOrError(false));
            }
        }, "SmartTube-MusicCollection");
        worker.setDaemon(true);
        worker.start();
    }

    private void streamTvPages(String browseId, String playlistId, boolean likedMusic, boolean[] bound) {
        YouTubeContentService.GroupPageCallback pageCallback = (pageItems, isFirstPage, hasMorePages) -> {
            if (isStopping()) {
                return false;
            }
            List<MusicTrack> batch = toTracks(pageItems);
            if (isFirstPage) {
                if (batch.isEmpty()) {
                    return false;
                }
                MusicCollection col = new MusicCollection();
                col.browseId = browseId;
                col.playlistId = playlistId;
                col.title = getIntent().getStringExtra(EXTRA_TITLE);
                col.thumbnailUrl = getIntent().getStringExtra(EXTRA_THUMBNAIL);
                bound[0] = true;
                runOnUiThread(() -> bindInitialPage(col, batch, hasMorePages));
            } else {
                runOnUiThread(() -> appendTracksPage(batch, hasMorePages));
            }
            return !isStopping();
        };

        try {
            if (likedMusic) {
                YouTubeContentService.streamLikedMusicPages(pageCallback);
            } else {
                YouTubeContentService.streamPlaylistTracksPages(browseId, pageCallback);
            }
        } catch (Exception ignored) {
        }
    }

    private View buildLayout() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0B0B0F);

        // Very low resolution cover stretched over the screen: a natural blur
        mBackdrop = new ImageView(this);
        mBackdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        mBackdrop.setAlpha(0.8f); // colors of the cover, blurred (like YouTube Music)
        root.addView(mBackdrop, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        View shade = new View(this);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] {0x66000000, 0xB3000000, 0xF2000000}));
        root.addView(shade, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout columns = new LinearLayout(this);
        columns.setOrientation(LinearLayout.HORIZONTAL);
        columns.setPadding(dp(56), dp(40), dp(40), 0);
        root.addView(columns, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Left: presentation
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setGravity(Gravity.CENTER_HORIZONTAL);
        columns.addView(info, new LinearLayout.LayoutParams(dp(330), ViewGroup.LayoutParams.MATCH_PARENT));

        mArtist = text(15, 0xFFDDDDDD, false);
        mArtist.setGravity(Gravity.CENTER);
        mArtist.setVisibility(View.GONE);
        info.addView(mArtist);

        mCover = new ImageView(this);
        mCover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        if (Build.VERSION.SDK_INT >= 21) {
            mCover.setClipToOutline(true);
        }
        GradientDrawable coverShape = new GradientDrawable();
        coverShape.setCornerRadius(dp(10));
        coverShape.setColor(0xFF222222);
        mCover.setBackground(coverShape);
        LinearLayout.LayoutParams coverParams = new LinearLayout.LayoutParams(dp(220), dp(220));
        coverParams.topMargin = dp(10);
        info.addView(mCover, coverParams);

        mTitle = text(24, Color.WHITE, true);
        mTitle.setGravity(Gravity.CENTER);
        mTitle.setMaxLines(2);
        mTitle.setEllipsize(TextUtils.TruncateAt.END);
        mTitle.setPadding(0, dp(12), 0, 0);
        info.addView(mTitle);

        mSubtitle = text(14, 0xFFAAAAAA, false);
        mSubtitle.setGravity(Gravity.CENTER);
        mSubtitle.setVisibility(View.GONE);
        info.addView(mSubtitle);

        mSecondSubtitle = text(13, 0xFF888888, false);
        mSecondSubtitle.setGravity(Gravity.CENTER);
        mSecondSubtitle.setVisibility(View.GONE);
        info.addView(mSecondSubtitle);

        mDescription = text(13, 0xFFBBBBBB, false);
        mDescription.setGravity(Gravity.CENTER);
        mDescription.setMaxLines(3);
        mDescription.setEllipsize(TextUtils.TruncateAt.END);
        mDescription.setPadding(0, dp(8), 0, 0);
        mDescription.setVisibility(View.GONE);
        info.addView(mDescription);

        // Animated button pills placeholder while first page loads
        mButtonsSkeleton = new ButtonsSkeletonView(this);
        LinearLayout.LayoutParams skelBtnParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(64));
        skelBtnParams.topMargin = dp(10);
        info.addView(mButtonsSkeleton, skelBtnParams);

        mButtons = new LinearLayout(this);
        mButtons.setOrientation(LinearLayout.HORIZONTAL);
        mButtons.setGravity(Gravity.CENTER);
        mButtons.setVisibility(View.GONE);
        LinearLayout.LayoutParams buttonsParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        buttonsParams.topMargin = dp(16);
        info.addView(mButtons, buttonsParams);

        // Right: tracks + animated skeleton + subtle progressive continuation pill
        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rightParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1);
        rightParams.leftMargin = dp(40);
        columns.addView(right, rightParams);

        // Discreet animated pill shown only while continuation pages stream in the background
        mLoadingMoreBar = new LinearLayout(this);
        mLoadingMoreBar.setOrientation(LinearLayout.HORIZONTAL);
        mLoadingMoreBar.setGravity(Gravity.CENTER_VERTICAL);
        mLoadingMoreBar.setPadding(dp(12), dp(5), dp(14), dp(5));
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setCornerRadius(dp(14));
        pillBg.setColor(0x22FFFFFF);
        pillBg.setStroke(1, 0x26FFFFFF);
        mLoadingMoreBar.setBackground(pillBg);
        mLoadingMoreBar.setVisibility(View.GONE);

        mLoadingDot = new View(this);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(mAccent);
        mLoadingDot.setBackground(dotBg);
        mLoadingMoreBar.addView(mLoadingDot, new LinearLayout.LayoutParams(dp(8), dp(8)));

        mLoadingMoreText = text(12, 0xCCFFFFFF, false);
        LinearLayout.LayoutParams moreTextParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        moreTextParams.leftMargin = dp(8);
        mLoadingMoreBar.addView(mLoadingMoreText, moreTextParams);

        LinearLayout.LayoutParams moreBarParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        moreBarParams.gravity = Gravity.END;
        moreBarParams.bottomMargin = dp(4);
        right.addView(mLoadingMoreBar, moreBarParams);

        FrameLayout rightContent = new FrameLayout(this);
        right.addView(rightContent, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        mTracksView = new VerticalGridView(this);
        mTracksView.setNumColumns(1);
        mTracksView.setClipToPadding(false);
        mTracksView.setPadding(0, dp(8), 0, dp(40));
        // The list starts at the top (no gap above the first track)
        mTracksView.setWindowAlignment(VerticalGridView.WINDOW_ALIGN_BOTH_EDGE);
        mTracksView.setWindowAlignmentOffsetPercent(30f);
        mTracksView.setVisibility(View.INVISIBLE);
        rightContent.addView(mTracksView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        mTrackSkeleton = new TrackListSkeletonView(this);
        rightContent.addView(mTrackSkeleton, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        mStatus = text(15, 0xFFAAAAAA, false);
        mStatus.setGravity(Gravity.CENTER);
        mStatus.setVisibility(View.GONE);
        FrameLayout.LayoutParams statusParams = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusParams.gravity = Gravity.CENTER;
        rightContent.addView(mStatus, statusParams);

        return root;
    }

    private void bindInitialPage(MusicCollection collection, List<MusicTrack> firstBatch, boolean hasMorePages) {
        if (isStopping()) {
            return;
        }
        if (collection == null || firstBatch == null || firstBatch.isEmpty()) {
            showEmptyOrError(collection != null && isHistoryMusic(collection.browseId));
            return;
        }

        mDisplayTracks.clear();
        mDisplayTracks.addAll(firstBatch);
        mCollection = collection;

        // A single: no page, play it immediately (never auto-close Liked Music or History)
        if (!hasMorePages && mDisplayTracks.size() == 1
                && !isLikedMusic(collection.browseId) && !isHistoryMusic(collection.browseId)) {
            playFrom(0, false);
            finish();
            return;
        }

        mStatus.setVisibility(View.GONE);
        if (!TextUtils.isEmpty(collection.title)) {
            mTitle.setText(collection.title);
        }
        setOrHide(mArtist, collection.artist);
        if (!TextUtils.isEmpty(collection.artist)) {
            mArtist.setFocusable(true);
            mArtist.setFocusableInTouchMode(true);
            mArtist.setPadding(dp(12), dp(4), dp(12), dp(4));
            GradientDrawable artFocus = new GradientDrawable();
            artFocus.setCornerRadius(dp(12));
            artFocus.setColor(0x33FFFFFF);
            artFocus.setStroke(dp(1.5f), mAccent);
            StateListDrawable artBg = new StateListDrawable();
            artBg.addState(new int[] {android.R.attr.state_focused}, artFocus);
            artBg.addState(new int[] {}, new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            mArtist.setBackground(artBg);
            mArtist.setOnClickListener(v -> openCollectionArtist());
        }
        setOrHide(mSubtitle, collection.subtitle);
        mAutoTrackCountSubtitle = TextUtils.isEmpty(collection.secondSubtitle);
        if (mAutoTrackCountSubtitle) {
            setOrHide(mSecondSubtitle, formatTrackCount(mDisplayTracks.size()));
        } else {
            setOrHide(mSecondSubtitle, collection.secondSubtitle);
        }
        setOrHide(mDescription, collection.description);
        if (collection.thumbnailUrl != null) {
            loadArtwork(collection.thumbnailUrl);
        }

        // Crossfade left button skeleton -> real interactive buttons
        mButtonsSkeleton.setVisibility(View.GONE);
        mButtons.removeAllViews();
        mButtons.setAlpha(0f);
        mButtons.setVisibility(View.VISIBLE);
        View play = addButton(getString(R.string.music_album_play), true, () -> playFrom(0, false));
        addButton(getString(R.string.music_album_shuffle), false, () -> playFrom(0, true));
        if (collection.playlistId != null && !isLikedMusic(collection.browseId) && !isHistoryMusic(collection.browseId)) {
            addButton(getString(R.string.music_album_save), false, this::save);
        }
        mButtons.animate().alpha(1f).setDuration(200).start();

        // Crossfade right track skeleton -> real playable RecyclerView
        mAdapter = new TracksAdapter(mDisplayTracks);
        mTracksView.setAdapter(mAdapter);
        mTracksView.setAlpha(0f);
        mTracksView.setVisibility(View.VISIBLE);
        mTracksView.animate().alpha(1f).setDuration(220).start();

        mTrackSkeleton.animate()
                .alpha(0f)
                .setDuration(180)
                .withEndAction(() -> mTrackSkeleton.setVisibility(View.GONE))
                .start();

        updateLoadingMoreIndicator(hasMorePages);
        play.requestFocus();
    }

    private void appendTracksPage(List<MusicTrack> batch, boolean hasMorePages) {
        if (isStopping() || mAdapter == null) {
            return;
        }
        if (batch != null && !batch.isEmpty()) {
            int start = mDisplayTracks.size();
            mDisplayTracks.addAll(batch);
            mAdapter.notifyItemRangeInserted(start, batch.size());
            if (mAutoTrackCountSubtitle) {
                setOrHide(mSecondSubtitle, formatTrackCount(mDisplayTracks.size()));
            }
        }
        updateLoadingMoreIndicator(hasMorePages);
    }

    private void updateLoadingMoreIndicator(boolean hasMorePages) {
        if (hasMorePages) {
            mLoadingMoreText.setText(getString(R.string.music_loading_more, mDisplayTracks.size()));
            if (mLoadingMoreBar.getVisibility() != View.VISIBLE) {
                mLoadingMoreBar.setAlpha(0f);
                mLoadingMoreBar.setVisibility(View.VISIBLE);
                mLoadingMoreBar.animate().alpha(1f).setDuration(180).start();
            }
            startDotPulse();
        } else {
            stopDotPulse();
            if (mLoadingMoreBar.getVisibility() == View.VISIBLE) {
                mLoadingMoreBar.animate()
                        .alpha(0f)
                        .setDuration(180)
                        .withEndAction(() -> mLoadingMoreBar.setVisibility(View.GONE))
                        .start();
            }
        }
    }

    private void startDotPulse() {
        if (mDotPulseAnimator != null && mDotPulseAnimator.isRunning()) {
            return;
        }
        mDotPulseAnimator = ValueAnimator.ofFloat(0.35f, 1f);
        mDotPulseAnimator.setDuration(750);
        mDotPulseAnimator.setRepeatCount(ValueAnimator.INFINITE);
        mDotPulseAnimator.setRepeatMode(ValueAnimator.REVERSE);
        mDotPulseAnimator.addUpdateListener(anim -> mLoadingDot.setAlpha((Float) anim.getAnimatedValue()));
        mDotPulseAnimator.start();
    }

    private void stopDotPulse() {
        if (mDotPulseAnimator != null) {
            mDotPulseAnimator.cancel();
            mDotPulseAnimator = null;
        }
    }

    private void showEmptyOrError(boolean isHistory) {
        if (isStopping()) {
            return;
        }
        stopDotPulse();
        mLoadingMoreBar.setVisibility(View.GONE);
        mButtonsSkeleton.setVisibility(View.GONE);
        mTrackSkeleton.setVisibility(View.GONE);
        mTracksView.setVisibility(View.GONE);
        mStatus.setText(isHistory ? R.string.music_history_empty : R.string.music_load_failed);
        mStatus.setVisibility(View.VISIBLE);
    }

    private String formatTrackCount(int count) {
        return count + " " + getString(R.string.music_tracks);
    }

    private static boolean isLikedMusic(String browseId) {
        return "VLLM".equals(browseId) || "LM".equals(browseId);
    }

    private static boolean isHistoryMusic(String browseId) {
        return YouTubeContentService.MUSIC_HISTORY_BROWSE_ID.equals(browseId)
                || "FEmusic_last_played".equals(browseId);
    }

    private MusicCollection loadHistoryFallback() {
        MediaGroup group;
        try {
            group = YouTubeContentService.getMusicHistoryFallbackGroup();
        } catch (Exception e) {
            return null;
        }
        if (group == null || group.getMediaItems() == null) {
            return null;
        }
        MusicCollection collection = new MusicCollection();
        collection.browseId = YouTubeContentService.MUSIC_HISTORY_BROWSE_ID;
        collection.title = getIntent().getStringExtra(EXTRA_TITLE);
        collection.thumbnailUrl = YouTubeContentService.MUSIC_HISTORY_IMAGE;
        collection.tracks.addAll(toTracks(group.getMediaItems()));
        return collection;
    }

    private List<MusicTrack> toTracks(List<MediaItem> items) {
        List<MusicTrack> tracks = new ArrayList<>();
        if (items == null) {
            return tracks;
        }
        for (MediaItem item : items) {
            if (item == null || item.getVideoId() == null) {
                continue;
            }
            MusicTrack track = new MusicTrack();
            track.videoId = item.getVideoId();
            track.title = item.getTitle();
            track.artist = item.getAuthor() != null ? item.getAuthor() : (item.getSecondTitle() != null ? item.getSecondTitle().toString() : null);
            long durationMs = item.getDurationMs();
            track.duration = durationMs > 0
                    ? String.format(Locale.ROOT, "%d:%02d", durationMs / 60_000, (durationMs / 1_000) % 60)
                    : item.getBadgeText();
            track.thumbnailUrl = item.getCardImageUrl();
            tracks.add(track);
        }
        return tracks;
    }

    private void save() {
        if (mCollection == null || mCollection.playlistId == null) {
            return;
        }
        mSaveAction = YouTubeServiceManager.instance().getMediaItemService().savePlaylistObserve(mCollection.playlistId)
                .subscribe(
                        unused -> { },
                        error -> MessageHelpers.showMessage(this, R.string.music_album_save_failed),
                        () -> MessageHelpers.showMessage(this, R.string.music_album_saved));
    }

    private void playFrom(int index, boolean shuffle) {
        if (mCollection == null || mDisplayTracks.isEmpty()) {
            return;
        }

        List<Video> videos = new ArrayList<>(mDisplayTracks.size());
        for (int i = 0; i < mDisplayTracks.size(); i++) {
            videos.add(toVideo(mDisplayTracks.get(i), i));
        }

        Video first;
        if (shuffle) {
            Collections.shuffle(videos);
            // Full-playlist shuffle (no 50-track cap!): the queue drives playback
            for (Video video : videos) {
                video.playlistId = null;
                video.playlistIndex = -1;
            }
            Playlist playlist = Playlist.instance();
            playlist.clear();
            playlist.addAll(videos);
            first = videos.get(0);
            playlist.setCurrent(first);
            first.fromQueue = true;
        } else {
            int safeIndex = Math.max(0, Math.min(index, videos.size() - 1));
            first = videos.get(safeIndex);
            // History & browse feeds have no server playlistId: drive sequential Next/Prev via Playlist queue
            if (mCollection.playlistId == null) {
                int windowStart = Math.max(0, safeIndex - 25);
                int windowEnd = Math.min(videos.size(), safeIndex + 200);
                Playlist playlist = Playlist.instance();
                playlist.clear();
                playlist.addAll(new ArrayList<>(videos.subList(windowStart, windowEnd)));
                playlist.setCurrent(first);
                first.fromQueue = true;
            }
        }

        PlaybackPresenter.instance(this).openVideo(first);
        // Keep collection page on the back-stack so BACK from player returns right here!
    }

    private void openCollectionArtist() {
        if (mCollection == null || TextUtils.isEmpty(mCollection.artist)) {
            return;
        }
        String foundBid = null;
        for (MusicTrack t : mDisplayTracks) {
            if (!TextUtils.isEmpty(t.artistBrowseId)) {
                foundBid = t.artistBrowseId;
                break;
            }
        }
        if (foundBid != null) {
            MusicArtistActivity.start(this, foundBid, mCollection.artist, mCollection.thumbnailUrl);
            return;
        }
        final String artistName = mCollection.artist;
        final String cover = mCollection.thumbnailUrl;
        Thread t = new Thread(() -> {
            List<YtMusicApi.MusicSearchItem> res = YtMusicApi.searchMusic(artistName, YtMusicApi.SEARCH_ARTISTS);
            String bid = (!res.isEmpty() && !TextUtils.isEmpty(res.get(0).browseId)) ? res.get(0).browseId : null;
            runOnUiThread(() -> {
                if (!isStopping() && bid != null) {
                    MusicArtistActivity.start(this, bid, artistName, cover);
                }
            });
        }, "SmartTube-CollectionArtist");
        t.setDaemon(true);
        t.start();
    }

    private Video toVideo(MusicTrack track, int index) {
        Video video = Video.from(track.videoId);
        video.title = track.title;
        String artist = !TextUtils.isEmpty(track.artist) ? track.artist : mCollection.artist;
        video.author = artist;
        video.secondTitle = artist;
        String coverFallback = YouTubeContentService.MUSIC_HISTORY_IMAGE.equals(mCollection.thumbnailUrl)
                ? null : mCollection.thumbnailUrl;
        video.cardImageUrl = track.thumbnailUrl != null ? track.thumbnailUrl : coverFallback;
        video.playlistId = mCollection.playlistId;
        video.playlistIndex = mCollection.playlistId != null ? index : -1;
        return video;
    }

    private void loadArtwork(String url) {
        if (url == null) {
            return;
        }
        if (YouTubeContentService.MUSIC_HISTORY_IMAGE.equals(url)) {
            Glide.with(this).clear(mCover);
            Glide.with(this).clear(mBackdrop);
            mCover.setImageBitmap(MusicArtGenerator.getHistoryCoverBitmap());
            mBackdrop.setImageBitmap(MusicArtGenerator.getHistoryBackdropBitmap());
            return;
        }
        Glide.with(this).load(url).into(mCover);
        Glide.with(this).load(url).override(24, 24).into(mBackdrop);
    }

    private View addButton(String label, boolean primary, Runnable onClick) {
        TextView button = text(15, primary ? 0xFF0A0B0E : Color.WHITE, true);
        button.setText(label);
        button.setGravity(Gravity.CENTER);
        button.setFocusable(true);
        button.setFocusableInTouchMode(true);
        button.setPadding(dp(16), dp(8), dp(16), dp(8));

        GradientDrawable normal = new GradientDrawable();
        normal.setCornerRadius(dp(20));
        normal.setColor(primary ? Color.WHITE : 0x33FFFFFF);
        GradientDrawable focused = new GradientDrawable();
        focused.setCornerRadius(dp(20));
        focused.setColor(mAccent);
        StateListDrawable background = new StateListDrawable();
        background.addState(new int[] {android.R.attr.state_focused}, focused);
        background.addState(new int[] {}, normal);
        button.setBackground(background);
        button.setOnFocusChangeListener((v, hasFocus) -> button.setTextColor(hasFocus || primary ? 0xFF0A0B0E : Color.WHITE));
        button.setOnClickListener(v -> onClick.run());

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.leftMargin = dp(5);
        params.rightMargin = dp(5);
        mButtons.addView(button, params);
        return button;
    }

    private TextView text(int sizeSp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        view.setTextColor(color);
        view.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        return view;
    }

    private static void setOrHide(TextView view, String text) {
        view.setText(text);
        view.setVisibility(TextUtils.isEmpty(text) ? View.GONE : View.VISIBLE);
    }

    private int dp(float value) {
        return Math.round(value * mDensity);
    }

    /**
     * Sweeping shimmer placeholder for the left-column metadata & Play/Shuffle buttons.
     */
    private final class ButtonsSkeletonView extends View {
        private final Paint mBasePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mShimmerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix mMatrix = new Matrix();
        private final RectF mRect = new RectF();
        private LinearGradient mShader;
        private int mShimmerWidth;
        private float mPhase;
        private ValueAnimator mAnimator;

        ButtonsSkeletonView(Context context) {
            super(context);
            mBasePaint.setColor(0x18FFFFFF);
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (w > 0) {
                mShimmerWidth = Math.max(w / 2, dp(90));
                mShader = new LinearGradient(0, 0, mShimmerWidth, 0,
                        new int[] {0x00FFFFFF, 0x26FFFFFF, 0x00FFFFFF},
                        new float[] {0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
                mShimmerPaint.setShader(mShader);
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            if (w <= 0) {
                return;
            }
            if (mShader != null) {
                float tx = -mShimmerWidth + mPhase * (w + mShimmerWidth * 2f);
                mMatrix.setTranslate(tx, 0f);
                mShader.setLocalMatrix(mMatrix);
            }

            // Subtitle line placeholder
            float subW = dp(104);
            float subH = dp(11);
            mRect.set((w - subW) * 0.5f, dp(2), (w + subW) * 0.5f, dp(2) + subH);
            drawPill(canvas, mRect, subH * 0.5f);

            // Two action button pills ("Play" + "Shuffle")
            float btnY = dp(24);
            float btnH = dp(36);
            float btn1W = dp(98);
            float btn2W = dp(108);
            float gap = dp(10);
            float startX = (w - (btn1W + gap + btn2W)) * 0.5f;

            mRect.set(startX, btnY, startX + btn1W, btnY + btnH);
            drawPill(canvas, mRect, btnH * 0.5f);

            mRect.set(startX + btn1W + gap, btnY, startX + btn1W + gap + btn2W, btnY + btnH);
            drawPill(canvas, mRect, btnH * 0.5f);
        }

        private void drawPill(Canvas canvas, RectF rect, float radius) {
            canvas.drawRoundRect(rect, radius, radius, mBasePaint);
            if (mShader != null) {
                canvas.drawRoundRect(rect, radius, radius, mShimmerPaint);
            }
        }

        private void startShimmer() {
            if (mAnimator != null || getVisibility() != VISIBLE || !isAttachedToWindow()) {
                return;
            }
            mAnimator = ValueAnimator.ofFloat(0f, 1f);
            mAnimator.setDuration(1250);
            mAnimator.setRepeatCount(ValueAnimator.INFINITE);
            mAnimator.setInterpolator(new LinearInterpolator());
            mAnimator.addUpdateListener(a -> {
                mPhase = (Float) a.getAnimatedValue();
                postInvalidateOnAnimation();
            });
            mAnimator.start();
        }

        private void stopShimmer() {
            if (mAnimator != null) {
                mAnimator.cancel();
                mAnimator = null;
            }
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            startShimmer();
        }

        @Override
        protected void onDetachedFromWindow() {
            stopShimmer();
            super.onDetachedFromWindow();
        }

        @Override
        protected void onVisibilityChanged(@NonNull View changedView, int visibility) {
            super.onVisibilityChanged(changedView, visibility);
            if (visibility == VISIBLE) {
                startShimmer();
            } else {
                stopShimmer();
            }
        }
    }

    /**
     * Single-canvas 60fps YouTube Music tracklist skeleton with sweeping shimmer and vertical fade-off.
     */
    private final class TrackListSkeletonView extends View {
        private final float[] mTitleRatios = {0.50f, 0.36f, 0.62f, 0.44f, 0.56f, 0.33f, 0.48f, 0.59f, 0.41f};
        private final float[] mSubRatios = {0.28f, 0.22f, 0.34f, 0.26f, 0.20f, 0.31f, 0.24f, 0.29f, 0.23f};
        private final Paint mBasePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mShimmerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix mMatrix = new Matrix();
        private final RectF mRect = new RectF();
        private LinearGradient mShader;
        private int mShimmerWidth;
        private float mPhase;
        private ValueAnimator mAnimator;

        TrackListSkeletonView(Context context) {
            super(context);
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (w > 0) {
                mShimmerWidth = Math.max(w / 2, dp(200));
                int accentTint = (mAccent & 0x00FFFFFF) | 0x20000000;
                mShader = new LinearGradient(0, 0, mShimmerWidth, dp(24),
                        new int[] {0x00FFFFFF, 0x28FFFFFF, accentTint, 0x00FFFFFF},
                        new float[] {0f, 0.42f, 0.62f, 1f}, Shader.TileMode.CLAMP);
                mShimmerPaint.setShader(mShader);
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) {
                return;
            }
            if (mShader != null) {
                float tx = -mShimmerWidth + mPhase * (w + mShimmerWidth * 2f);
                mMatrix.setTranslate(tx, 0f);
                mShader.setLocalMatrix(mMatrix);
            }

            float rowHeight = dp(56);
            float topOffset = dp(8);
            float indexCenterX = dp(12 + 16);
            float indexW = dp(14);
            float indexH = dp(11);
            float thumbLeft = dp(12 + 32 + 8);
            float thumbSize = dp(40);
            float thumbRadius = dp(6);
            float textLeft = thumbLeft + thumbSize + dp(14);
            float durationW = dp(34);
            float durationH = dp(11);
            float durationRight = w - dp(16);
            float availableTextW = Math.max(dp(80), durationRight - durationW - dp(32) - textLeft);

            int maxRows = Math.min(mTitleRatios.length, (int) Math.ceil((h - topOffset) / rowHeight));
            for (int i = 0; i < maxRows; i++) {
                float rowTop = topOffset + i * rowHeight;
                if (rowTop >= h) {
                    break;
                }
                float fade = Math.max(0.18f, 1f - i * 0.095f);
                int baseAlpha = Math.round(0x1A * fade);
                int shimmerAlpha = Math.round(0xFF * fade);
                mBasePaint.setColor((baseAlpha << 24) | 0x00FFFFFF);
                mShimmerPaint.setAlpha(shimmerAlpha);

                float centerY = rowTop + rowHeight * 0.5f;

                // 1. Track index bar
                mRect.set(indexCenterX - indexW * 0.5f, centerY - indexH * 0.5f,
                        indexCenterX + indexW * 0.5f, centerY + indexH * 0.5f);
                drawShape(canvas, mRect, indexH * 0.5f);

                // 2. Rounded 40dp cover square
                float thumbTop = centerY - thumbSize * 0.5f;
                mRect.set(thumbLeft, thumbTop, thumbLeft + thumbSize, thumbTop + thumbSize);
                drawShape(canvas, mRect, thumbRadius);

                // 3. Song title bar
                float titleW = availableTextW * mTitleRatios[i];
                float titleH = dp(13);
                float titleTop = thumbTop + dp(5);
                mRect.set(textLeft, titleTop, textLeft + titleW, titleTop + titleH);
                drawShape(canvas, mRect, titleH * 0.5f);

                // 4. Artist / album subtitle bar
                float subW = availableTextW * mSubRatios[i];
                float subH = dp(10);
                float subTop = titleTop + titleH + dp(6);
                mRect.set(textLeft, subTop, textLeft + subW, subTop + subH);
                drawShape(canvas, mRect, subH * 0.5f);

                // 5. Right-aligned duration bar
                mRect.set(durationRight - durationW, centerY - durationH * 0.5f,
                        durationRight, centerY + durationH * 0.5f);
                drawShape(canvas, mRect, durationH * 0.5f);
            }
        }

        private void drawShape(Canvas canvas, RectF rect, float radius) {
            canvas.drawRoundRect(rect, radius, radius, mBasePaint);
            if (mShader != null) {
                canvas.drawRoundRect(rect, radius, radius, mShimmerPaint);
            }
        }

        private void startShimmer() {
            if (mAnimator != null || getVisibility() != VISIBLE || !isAttachedToWindow()) {
                return;
            }
            mAnimator = ValueAnimator.ofFloat(0f, 1f);
            mAnimator.setDuration(1250);
            mAnimator.setRepeatCount(ValueAnimator.INFINITE);
            mAnimator.setInterpolator(new LinearInterpolator());
            mAnimator.addUpdateListener(a -> {
                mPhase = (Float) a.getAnimatedValue();
                postInvalidateOnAnimation();
            });
            mAnimator.start();
        }

        private void stopShimmer() {
            if (mAnimator != null) {
                mAnimator.cancel();
                mAnimator = null;
            }
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            startShimmer();
        }

        @Override
        protected void onDetachedFromWindow() {
            stopShimmer();
            super.onDetachedFromWindow();
        }

        @Override
        protected void onVisibilityChanged(@NonNull View changedView, int visibility) {
            super.onVisibilityChanged(changedView, visibility);
            if (visibility == VISIBLE) {
                startShimmer();
            } else {
                stopShimmer();
            }
        }
    }

    private final class TracksAdapter extends RecyclerView.Adapter<TracksAdapter.Holder> {
        private final List<MusicTrack> mTracks;

        TracksAdapter(List<MusicTrack> tracks) {
            mTracks = tracks;
        }

        final class Holder extends RecyclerView.ViewHolder {
            final TextView index;
            final ImageView thumb;
            final TextView title;
            final TextView subtitle;
            final TextView duration;
            final ImageView liked;

            Holder(LinearLayout row, TextView index, ImageView thumb, TextView title, TextView subtitle, TextView duration, ImageView liked) {
                super(row);
                this.liked = liked;
                this.index = index;
                this.thumb = thumb;
                this.title = title;
                this.subtitle = subtitle;
                this.duration = duration;
            }
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            LinearLayout row = new LinearLayout(MusicCollectionActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setFocusable(true);
            row.setFocusableInTouchMode(true);
            row.setPadding(dp(12), dp(8), dp(16), dp(8));
            GradientDrawable focused = new GradientDrawable();
            focused.setCornerRadius(dp(12));
            focused.setColor(0xFF23293A);
            focused.setStroke(Math.max(2, dp(1.5f)), mAccent);
            StateListDrawable background = new StateListDrawable();
            background.addState(new int[] {android.R.attr.state_focused}, focused);
            background.addState(new int[] {}, new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            row.setBackground(background);
            // Plain params: the leanback grid converts them to its own type
            row.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            TextView index = text(15, 0xFFAAAAAA, false);
            index.setGravity(Gravity.CENTER);
            row.addView(index, new LinearLayout.LayoutParams(dp(32), ViewGroup.LayoutParams.WRAP_CONTENT));

            ImageView thumb = new ImageView(MusicCollectionActivity.this);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            GradientDrawable thumbBg = new GradientDrawable();
            thumbBg.setCornerRadius(dp(6));
            thumbBg.setColor(0xFF1C1E26);
            thumb.setBackground(thumbBg);
            if (Build.VERSION.SDK_INT >= 21) {
                thumb.setClipToOutline(true);
            }
            LinearLayout.LayoutParams thumbParams = new LinearLayout.LayoutParams(dp(40), dp(40));
            thumbParams.leftMargin = dp(8);
            row.addView(thumb, thumbParams);

            LinearLayout texts = new LinearLayout(MusicCollectionActivity.this);
            texts.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams textsParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            textsParams.leftMargin = dp(14);
            row.addView(texts, textsParams);

            TextView title = text(16, Color.WHITE, true);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(title);

            TextView subtitle = text(13, 0xFFAAAAAA, false);
            subtitle.setSingleLine(true);
            subtitle.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(subtitle);

            // Liked by the user (like YouTube Music)
            ImageView liked = new ImageView(MusicCollectionActivity.this);
            liked.setImageResource(androidx.leanback.R.drawable.lb_ic_thumb_up);
            liked.setColorFilter(Color.WHITE);
            LinearLayout.LayoutParams likedParams = new LinearLayout.LayoutParams(dp(22), dp(22));
            likedParams.leftMargin = dp(12);
            row.addView(liked, likedParams);

            TextView duration = text(14, 0xFFAAAAAA, false);
            LinearLayout.LayoutParams durationParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            durationParams.leftMargin = dp(12);
            row.addView(duration, durationParams);

            row.setOnFocusChangeListener((v, hasFocus) -> {
                title.setEllipsize(hasFocus ? TextUtils.TruncateAt.MARQUEE : TextUtils.TruncateAt.END);
                title.setMarqueeRepeatLimit(-1);
                title.setSelected(hasFocus);
            });

            return new Holder(row, index, thumb, title, subtitle, duration, liked);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            MusicTrack track = mTracks.get(position);
            holder.index.setText(!TextUtils.isEmpty(track.index) ? track.index : String.valueOf(position + 1));
            holder.title.setText(track.title);

            StringBuilder sub = new StringBuilder();
            if (!TextUtils.isEmpty(track.artist)) {
                sub.append(track.artist);
            }
            if (!TextUtils.isEmpty(track.plays)) {
                if (sub.length() > 0) {
                    sub.append(" • ");
                }
                sub.append(track.plays);
            } else if (!TextUtils.isEmpty(track.album) && (mCollection == null || !track.album.equals(mCollection.title))) {
                if (sub.length() > 0) {
                    sub.append(" • ");
                }
                sub.append(track.album);
            }
            holder.subtitle.setText(sub);
            holder.subtitle.setVisibility(sub.length() > 0 ? View.VISIBLE : View.GONE);
            holder.duration.setText(track.duration);
            holder.liked.setVisibility(track.liked ? View.VISIBLE : View.INVISIBLE);

            // Albums share one cover: show the index only. Playlists: each track's cover.
            boolean ownCover = track.thumbnailUrl != null;
            holder.thumb.setVisibility(ownCover ? View.VISIBLE : View.GONE);
            if (ownCover) {
                Glide.with(MusicCollectionActivity.this).load(track.thumbnailUrl).into(holder.thumb);
            } else {
                Glide.with(MusicCollectionActivity.this).clear(holder.thumb);
            }

            holder.itemView.setOnClickListener(v -> {
                int pos = holder.getAdapterPosition();
                if (pos != RecyclerView.NO_POSITION) {
                    playFrom(pos, false);
                }
            });
            holder.itemView.setOnLongClickListener(v -> {
                int pos = holder.getAdapterPosition();
                if (pos != RecyclerView.NO_POSITION && pos < mTracks.size()) {
                    MusicTrack clicked = mTracks.get(pos);
                    String fallbackCover = mCollection != null ? mCollection.thumbnailUrl : null;
                    String fallbackArtist = mCollection != null ? mCollection.artist : null;
                    MusicContextMenu.show(MusicCollectionActivity.this, clicked, fallbackCover, fallbackArtist, null,
                            isLiked -> notifyItemChanged(pos));
                    return true;
                }
                return false;
            });
        }

        @Override
        public int getItemCount() {
            return mTracks.size();
        }
    }
}
