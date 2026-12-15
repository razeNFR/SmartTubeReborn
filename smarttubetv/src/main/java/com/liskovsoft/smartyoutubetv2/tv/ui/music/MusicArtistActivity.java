package com.liskovsoft.smartyoutubetv2.tv.ui.music;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.Nullable;
import androidx.fragment.app.FragmentActivity;

import com.bumptech.glide.Glide;
import com.bumptech.glide.request.RequestOptions;
import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Playlist;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.PlaybackPresenter;
import com.liskovsoft.smartyoutubetv2.common.misc.MusicHelper;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.ui.widgets.gtv.GtvBackground;
import com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle;
import com.liskovsoft.youtubeapi.music.YtMusicApi;
import com.liskovsoft.youtubeapi.music.YtMusicApi.ArtistItem;
import com.liskovsoft.youtubeapi.music.YtMusicApi.ArtistPage;
import com.liskovsoft.youtubeapi.music.YtMusicApi.ArtistShelf;
import com.liskovsoft.youtubeapi.music.YtMusicApi.MusicTrack;
import com.liskovsoft.youtubeapi.music.YtMusicAuth;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Full YouTube Music Artist Page (Google TV dark glass aesthetic, monochrome vector icons).
 */
public class MusicArtistActivity extends FragmentActivity {
    public static final String EXTRA_BROWSE_ID = "browse_id";
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_THUMBNAIL = "thumbnail";

    private float mDensity;
    private int mAccent;
    private FrameLayout mRoot;
    private ImageView mBanner;
    private ImageView mAvatar;
    private TextView mName;
    private TextView mMeta;
    private LinearLayout mActionsRow;
    private LinearLayout mContentContainer;
    private TextView mStatus;
    private ImageView mSubscribeIcon;
    private TextView mSubscribeLabel;

    private ArtistPage mPage;
    private volatile boolean mCancelled;

    public static void start(Context context, String browseId, @Nullable String title, @Nullable String thumbnail) {
        if (context == null || TextUtils.isEmpty(browseId)) {
            return;
        }
        Intent intent = new Intent(context, MusicArtistActivity.class);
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
        MusicHelper.setMainTaskAlive(true);
        mAccent = ModernCardStyle.getAccentColor(this);
        setContentView(buildLayout());

        String browseId = getIntent().getStringExtra(EXTRA_BROWSE_ID);
        String initialTitle = getIntent().getStringExtra(EXTRA_TITLE);
        String initialThumb = getIntent().getStringExtra(EXTRA_THUMBNAIL);
        if (!TextUtils.isEmpty(initialTitle)) {
            mName.setText(initialTitle);
        }
        if (!TextUtils.isEmpty(initialThumb)) {
            loadHeroImages(initialThumb, initialThumb);
        }
        loadArtist(browseId);
    }

    @Override
    protected void onDestroy() {
        mCancelled = true;
        super.onDestroy();
    }

    private boolean isStopping() {
        return mCancelled || isFinishing() || (Build.VERSION.SDK_INT >= 17 && isDestroyed());
    }

    private View buildLayout() {
        mRoot = new FrameLayout(this);
        mRoot.setBackground(GtvBackground.create(this));

        mBanner = new ImageView(this);
        mBanner.setScaleType(ImageView.ScaleType.CENTER_CROP);
        mBanner.setAlpha(0.45f);
        mRoot.addView(mBanner, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(340)));

        View bannerShade = new View(this);
        bannerShade.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] {0x44101318, 0xCC101318, 0xFF101318}));
        mRoot.addView(bannerShade, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(360)));

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        mRoot.addView(scroll, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(56), dp(42), dp(56), dp(48));
        scroll.addView(page, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.HORIZONTAL);
        hero.setGravity(Gravity.CENTER_VERTICAL);
        page.addView(hero, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        mAvatar = new ImageView(this);
        mAvatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable avatarBg = new GradientDrawable();
        avatarBg.setShape(GradientDrawable.OVAL);
        avatarBg.setColor(0xFF1B1E26);
        avatarBg.setStroke(dp(2), 0x33FFFFFF);
        mAvatar.setBackground(avatarBg);
        if (Build.VERSION.SDK_INT >= 21) {
            mAvatar.setClipToOutline(true);
        }
        hero.addView(mAvatar, new LinearLayout.LayoutParams(dp(136), dp(136)));

        LinearLayout heroInfo = new LinearLayout(this);
        heroInfo.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams heroInfoLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        heroInfoLp.leftMargin = dp(28);
        hero.addView(heroInfo, heroInfoLp);

        mName = makeText(34, Color.WHITE, true);
        mName.setMaxLines(2);
        mName.setEllipsize(TextUtils.TruncateAt.END);
        heroInfo.addView(mName);

        mMeta = makeText(14, 0xFFBDC1C6, false);
        mMeta.setPadding(0, dp(4), 0, 0);
        mMeta.setVisibility(View.GONE);
        heroInfo.addView(mMeta);

        mActionsRow = new LinearLayout(this);
        mActionsRow.setOrientation(LinearLayout.HORIZONTAL);
        mActionsRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actionsLp.topMargin = dp(18);
        heroInfo.addView(mActionsRow, actionsLp);

        mStatus = makeText(15, 0xFF9AA0A6, false);
        mStatus.setText(R.string.music_loading);
        mStatus.setPadding(0, dp(36), 0, 0);
        page.addView(mStatus);

        mContentContainer = new LinearLayout(this);
        mContentContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams contentLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        contentLp.topMargin = dp(28);
        page.addView(mContentContainer, contentLp);

        return mRoot;
    }

    private void loadArtist(String browseId) {
        Thread worker = new Thread(() -> {
            ArtistPage page = YtMusicApi.getArtistPage(browseId);
            runOnUiThread(() -> {
                if (isStopping()) {
                    return;
                }
                if (page == null) {
                    mStatus.setText(R.string.music_load_failed);
                    mStatus.setVisibility(View.VISIBLE);
                    return;
                }
                bindArtistPage(page);
            });
        }, "SmartTube-MusicArtist");
        worker.setDaemon(true);
        worker.start();
    }

    private void bindArtistPage(ArtistPage page) {
        mPage = page;
        mStatus.setVisibility(View.GONE);

        if (!TextUtils.isEmpty(page.name)) {
            mName.setText(page.name);
        }
        StringBuilder meta = new StringBuilder();
        if (!TextUtils.isEmpty(page.subscribersText)) {
            meta.append(page.subscribersText);
        }
        if (!TextUtils.isEmpty(page.monthlyAudience)) {
            if (meta.length() > 0) meta.append(" · ");
            meta.append(page.monthlyAudience);
        }
        if (meta.length() > 0) {
            mMeta.setText(meta.toString());
            mMeta.setVisibility(View.VISIBLE);
        }

        if (!TextUtils.isEmpty(page.bannerUrl) || !TextUtils.isEmpty(page.avatarUrl)) {
            loadHeroImages(page.bannerUrl, page.avatarUrl);
        }

        mActionsRow.removeAllViews();
        View firstFocus = null;

        if (!TextUtils.isEmpty(page.radioVideoId) || !TextUtils.isEmpty(page.radioPlaylistId) || !page.topSongs.isEmpty()) {
            firstFocus = addHeroButton(R.drawable.ic_gtv_radio, getString(R.string.music_artist_radio), true, this::startRadio);
        }
        if (!TextUtils.isEmpty(page.shuffleVideoId) || !page.topSongs.isEmpty()) {
            View shuf = addHeroButton(R.drawable.ic_gtv_shuffle, getString(R.string.music_album_shuffle), false, this::startShuffle);
            if (firstFocus == null) firstFocus = shuf;
        }
        if (!TextUtils.isEmpty(page.subscribeChannelId)) {
            View sub = addSubscribeButton(page.subscribed);
            if (firstFocus == null) firstFocus = sub;
        }

        mContentContainer.removeAllViews();

        if (!page.topSongs.isEmpty()) {
            LinearLayout topHeader = new LinearLayout(this);
            topHeader.setOrientation(LinearLayout.HORIZONTAL);
            topHeader.setGravity(Gravity.CENTER_VERTICAL);
            TextView heading = makeText(20, Color.WHITE, true);
            heading.setText(R.string.music_artist_top_songs);
            topHeader.addView(heading, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (!TextUtils.isEmpty(page.topSongsBrowseId)) {
                TextView seeAll = addSmallPill(getString(R.string.music_artist_see_all), () ->
                        MusicCollectionActivity.start(this, page.topSongsBrowseId,
                                (page.name != null ? page.name + " — " : "") + getString(R.string.music_artist_top_songs),
                                page.avatarUrl));
                topHeader.addView(seeAll);
            }
            LinearLayout.LayoutParams thLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            thLp.bottomMargin = dp(12);
            mContentContainer.addView(topHeader, thLp);

            int limit = Math.min(8, page.topSongs.size());
            for (int i = 0; i < limit; i++) {
                final int index = i;
                MusicTrack track = page.topSongs.get(i);
                mContentContainer.addView(buildTrackRow(track, index));
            }
        }

        for (ArtistShelf shelf : page.shelves) {
            if (shelf.items.isEmpty()) {
                continue;
            }
            addCarouselShelf(shelf);
        }

        if (!TextUtils.isEmpty(page.description)) {
            TextView aboutHeading = makeText(18, Color.WHITE, true);
            aboutHeading.setText(R.string.music_artist_about);
            aboutHeading.setPadding(0, dp(28), 0, dp(8));
            mContentContainer.addView(aboutHeading);

            TextView bio = makeText(14, 0xFF9AA0A6, false);
            bio.setText(page.description);
            bio.setMaxLines(6);
            bio.setEllipsize(TextUtils.TruncateAt.END);
            bio.setLineSpacing(dp(3), 1f);
            mContentContainer.addView(bio);
        }

        if (firstFocus != null) {
            firstFocus.requestFocus();
        }
    }

    private View buildTrackRow(MusicTrack track, int index) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setFocusable(true);
        row.setFocusableInTouchMode(true);
        row.setPadding(dp(12), dp(8), dp(16), dp(8));

        GradientDrawable focused = new GradientDrawable();
        focused.setCornerRadius(dp(12));
        focused.setColor(0xFF23293A);
        focused.setStroke(Math.max(2, dp(1.5f)), mAccent);
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[] {android.R.attr.state_focused}, focused);
        bg.addState(new int[] {}, new ColorDrawable(Color.TRANSPARENT));
        row.setBackground(bg);

        TextView num = makeText(14, 0xFF9AA0A6, false);
        num.setText(String.valueOf(index + 1));
        num.setGravity(Gravity.CENTER);
        row.addView(num, new LinearLayout.LayoutParams(dp(28), ViewGroup.LayoutParams.WRAP_CONTENT));

        ImageView thumb = new ImageView(this);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable thumbBg = new GradientDrawable();
        thumbBg.setCornerRadius(dp(6));
        thumbBg.setColor(0xFF1B1E26);
        thumb.setBackground(thumbBg);
        if (Build.VERSION.SDK_INT >= 21) {
            thumb.setClipToOutline(true);
        }
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(dp(44), dp(44));
        tlp.leftMargin = dp(8);
        row.addView(thumb, tlp);
        if (!TextUtils.isEmpty(track.thumbnailUrl)) {
            Glide.with(this).load(track.thumbnailUrl).into(thumb);
        }

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams txtLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        txtLp.leftMargin = dp(14);
        row.addView(texts, txtLp);

        TextView title = makeText(16, Color.WHITE, true);
        title.setText(track.title);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(title);

        StringBuilder sub = new StringBuilder();
        if (!TextUtils.isEmpty(track.album)) sub.append(track.album);
        if (!TextUtils.isEmpty(track.plays)) {
            if (sub.length() > 0) sub.append(" · ");
            sub.append(track.plays);
        }
        if (sub.length() > 0) {
            TextView subView = makeText(13, 0xFF9AA0A6, false);
            subView.setText(sub.toString());
            subView.setSingleLine(true);
            subView.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(subView);
        }

        ImageView liked = new ImageView(this);
        liked.setImageResource(R.drawable.ic_gtv_heart_filled);
        liked.setColorFilter(Color.WHITE);
        liked.setVisibility(track.liked ? View.VISIBLE : View.INVISIBLE);
        LinearLayout.LayoutParams lkp = new LinearLayout.LayoutParams(dp(18), dp(18));
        lkp.leftMargin = dp(12);
        row.addView(liked, lkp);

        if (!TextUtils.isEmpty(track.duration)) {
            TextView dur = makeText(14, 0xFF9AA0A6, false);
            dur.setText(track.duration);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dlp.leftMargin = dp(12);
            row.addView(dur, dlp);
        }

        row.setOnFocusChangeListener((v, hasFocus) -> {
            title.setEllipsize(hasFocus ? TextUtils.TruncateAt.MARQUEE : TextUtils.TruncateAt.END);
            title.setMarqueeRepeatLimit(-1);
            title.setSelected(hasFocus);
        });
        row.setOnClickListener(v -> playTopSong(index));
        row.setOnLongClickListener(v -> {
            MusicContextMenu.show(this, track, mPage != null ? mPage.avatarUrl : null,
                    mPage != null ? mPage.name : null, mPage != null ? mPage.browseId : null,
                    isLiked -> liked.setVisibility(isLiked ? View.VISIBLE : View.INVISIBLE));
            return true;
        });

        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.bottomMargin = dp(2);
        row.setLayoutParams(rowLp);
        return row;
    }

    private void addCarouselShelf(ArtistShelf shelf) {
        TextView heading = makeText(20, Color.WHITE, true);
        heading.setText(!TextUtils.isEmpty(shelf.title) ? shelf.title : "");
        heading.setPadding(0, dp(26), 0, dp(12));
        mContentContainer.addView(heading);

        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setClipToPadding(false);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(2), dp(4), dp(2), dp(8));
        hsv.addView(row);

        for (ArtistItem item : shelf.items) {
            boolean isArtist = (item.browseId != null && item.browseId.startsWith("UC"))
                    || (item.pageType != null && item.pageType.contains("ARTIST"));
            boolean isVideo = item.videoId != null && (item.browseId == null || item.browseId.isEmpty());

            int cardW = isVideo ? dp(216) : dp(158);
            int imgH = isVideo ? dp(122) : dp(158);

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setGravity(isArtist ? Gravity.CENTER_HORIZONTAL : Gravity.START);
            card.setFocusable(true);
            card.setFocusableInTouchMode(true);
            card.setPadding(dp(8), dp(8), dp(8), dp(10));

            GradientDrawable focused = new GradientDrawable();
            focused.setCornerRadius(dp(14));
            focused.setColor(0xFF1E2433);
            focused.setStroke(dp(2), 0xFFF1F3F4);
            StateListDrawable cardBg = new StateListDrawable();
            cardBg.addState(new int[] {android.R.attr.state_focused}, focused);
            cardBg.addState(new int[] {}, new ColorDrawable(Color.TRANSPARENT));
            card.setBackground(cardBg);

            ImageView img = new ImageView(this);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            GradientDrawable imgShape = new GradientDrawable();
            if (isArtist) {
                imgShape.setShape(GradientDrawable.OVAL);
            } else {
                imgShape.setCornerRadius(dp(10));
            }
            imgShape.setColor(0xFF1B1E26);
            img.setBackground(imgShape);
            if (Build.VERSION.SDK_INT >= 21) {
                img.setClipToOutline(true);
            }
            int imgW = cardW - dp(16);
            int actualImgH = isArtist ? imgW : imgH;
            card.addView(img, new LinearLayout.LayoutParams(imgW, actualImgH));
            if (!TextUtils.isEmpty(item.thumbnailUrl)) {
                if (isArtist) {
                    Glide.with(this).load(item.thumbnailUrl).apply(RequestOptions.circleCropTransform()).into(img);
                } else {
                    Glide.with(this).load(item.thumbnailUrl).into(img);
                }
            }

            TextView title = makeText(14, Color.WHITE, true);
            title.setText(item.title);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setGravity(isArtist ? Gravity.CENTER : Gravity.START);
            title.setPadding(0, dp(8), 0, 0);
            card.addView(title, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            if (!TextUtils.isEmpty(item.subtitle)) {
                TextView sub = makeText(12, 0xFF9AA0A6, false);
                sub.setText(item.subtitle);
                sub.setSingleLine(true);
                sub.setEllipsize(TextUtils.TruncateAt.END);
                sub.setGravity(isArtist ? Gravity.CENTER : Gravity.START);
                sub.setPadding(0, dp(2), 0, 0);
                card.addView(sub, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }

            card.setOnFocusChangeListener((v, hasFocus) -> {
                v.animate().scaleX(hasFocus ? 1.04f : 1f).scaleY(hasFocus ? 1.04f : 1f).setDuration(120).start();
                title.setEllipsize(hasFocus ? TextUtils.TruncateAt.MARQUEE : TextUtils.TruncateAt.END);
                title.setMarqueeRepeatLimit(-1);
                title.setSelected(hasFocus);
            });
            card.setOnClickListener(v -> onShelfItemClick(item, isArtist));

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(cardW, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(12);
            row.addView(card, lp);
        }

        mContentContainer.addView(hsv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void onShelfItemClick(ArtistItem item, boolean isArtist) {
        if (isArtist && !TextUtils.isEmpty(item.browseId)) {
            MusicArtistActivity.start(this, item.browseId, item.title, item.thumbnailUrl);
        } else if (!TextUtils.isEmpty(item.browseId)) {
            MusicCollectionActivity.start(this, item.browseId, item.title, item.thumbnailUrl);
        } else if (!TextUtils.isEmpty(item.videoId)) {
            Video v = Video.from(item.videoId);
            v.title = item.title;
            v.author = mPage != null ? mPage.name : item.subtitle;
            v.secondTitle = item.subtitle;
            v.cardImageUrl = item.thumbnailUrl;
            if (!TextUtils.isEmpty(item.playlistId)) {
                v.playlistId = item.playlistId;
            }
            PlaybackPresenter.instance(this).openVideo(v);
        }
    }

    private void playTopSong(int index) {
        if (mPage == null || mPage.topSongs.isEmpty()) {
            return;
        }
        List<Video> videos = new ArrayList<>(mPage.topSongs.size());
        for (MusicTrack t : mPage.topSongs) {
            videos.add(trackToVideo(t));
        }
        int safe = Math.max(0, Math.min(index, videos.size() - 1));
        Playlist playlist = Playlist.instance();
        playlist.clear();
        playlist.addAll(videos);
        Video target = videos.get(safe);
        playlist.setCurrent(target);
        target.fromQueue = true;
        PlaybackPresenter.instance(this).openVideo(target);
    }

    private void startRadio() {
        if (mPage == null) {
            return;
        }
        String vid = mPage.radioVideoId;
        String pid = mPage.radioPlaylistId;
        if (TextUtils.isEmpty(vid) && !mPage.topSongs.isEmpty()) {
            vid = mPage.topSongs.get(0).videoId;
            if (TextUtils.isEmpty(pid)) {
                pid = "RDAMVM" + vid;
            }
        }
        if (TextUtils.isEmpty(vid)) {
            return;
        }
        Video v = Video.from(vid);
        v.title = !mPage.topSongs.isEmpty() ? mPage.topSongs.get(0).title : mPage.name;
        v.author = mPage.name;
        v.secondTitle = mPage.name;
        v.cardImageUrl = mPage.avatarUrl;
        v.playlistId = pid;
        PlaybackPresenter.instance(this).openVideo(v);
    }

    private void startShuffle() {
        if (mPage == null) {
            return;
        }
        if (!mPage.topSongs.isEmpty()) {
            List<Video> videos = new ArrayList<>(mPage.topSongs.size());
            for (MusicTrack t : mPage.topSongs) {
                videos.add(trackToVideo(t));
            }
            Collections.shuffle(videos);
            Playlist playlist = Playlist.instance();
            playlist.clear();
            playlist.addAll(videos);
            Video first = videos.get(0);
            playlist.setCurrent(first);
            first.fromQueue = true;
            PlaybackPresenter.instance(this).openVideo(first);
        } else if (!TextUtils.isEmpty(mPage.shuffleVideoId)) {
            Video v = Video.from(mPage.shuffleVideoId);
            v.author = mPage.name;
            v.cardImageUrl = mPage.avatarUrl;
            v.playlistId = mPage.shufflePlaylistId;
            PlaybackPresenter.instance(this).openVideo(v);
        }
    }

    private void toggleSubscribe() {
        if (mPage == null || TextUtils.isEmpty(mPage.subscribeChannelId)) {
            return;
        }
        if (!YtMusicAuth.isSignedIn()) {
            MessageHelpers.showMessage(this, R.string.music_ctx_action_failed);
            return;
        }
        final boolean target = !mPage.subscribed;
        Thread worker = new Thread(() -> {
            boolean ok = YtMusicApi.toggleArtistSubscribe(mPage.subscribeChannelId, target);
            runOnUiThread(() -> {
                if (isStopping()) return;
                if (ok) {
                    mPage.subscribed = target;
                    if (mSubscribeLabel != null) {
                        mSubscribeLabel.setText(target ? R.string.music_artist_subscribed : R.string.music_artist_subscribe);
                    }
                    if (mSubscribeIcon != null) {
                        mSubscribeIcon.setVisibility(target ? View.VISIBLE : View.GONE);
                    }
                } else {
                    MessageHelpers.showMessage(this, R.string.music_ctx_action_failed);
                }
            });
        }, "SmartTube-ArtistSub");
        worker.setDaemon(true);
        worker.start();
    }

    private Video trackToVideo(MusicTrack track) {
        Video v = Video.from(track.videoId);
        v.title = track.title;
        v.author = !TextUtils.isEmpty(track.artist) ? track.artist : (mPage != null ? mPage.name : null);
        v.secondTitle = v.author;
        v.cardImageUrl = !TextUtils.isEmpty(track.thumbnailUrl) ? track.thumbnailUrl : (mPage != null ? mPage.avatarUrl : null);
        return v;
    }

    private void loadHeroImages(@Nullable String bannerUrl, @Nullable String avatarUrl) {
        if (!TextUtils.isEmpty(bannerUrl)) {
            Glide.with(this).load(bannerUrl).into(mBanner);
        }
        String av = !TextUtils.isEmpty(avatarUrl) ? avatarUrl : bannerUrl;
        if (!TextUtils.isEmpty(av)) {
            Glide.with(this).load(av).apply(RequestOptions.circleCropTransform()).into(mAvatar);
        }
    }

    private View addHeroButton(@DrawableRes int iconRes, String label, boolean primary, Runnable onClick) {
        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER);
        pill.setFocusable(true);
        pill.setFocusableInTouchMode(true);
        pill.setPadding(dp(18), dp(10), dp(20), dp(10));

        ImageView icon = new ImageView(this);
        icon.setImageResource(iconRes);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setColorFilter(primary ? 0xFF0B1A33 : Color.WHITE);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(18), dp(18));
        iconLp.rightMargin = dp(8);
        pill.addView(icon, iconLp);

        TextView text = makeText(14, primary ? 0xFF0B1A33 : Color.WHITE, true);
        text.setText(label);
        pill.addView(text);

        GradientDrawable normal = new GradientDrawable();
        normal.setCornerRadius(dp(22));
        normal.setColor(primary ? Color.WHITE : 0x26FFFFFF);
        if (!primary) {
            normal.setStroke(1, 0x33FFFFFF);
        }
        GradientDrawable focused = new GradientDrawable();
        focused.setCornerRadius(dp(22));
        focused.setColor(mAccent);
        focused.setStroke(dp(2), 0xFFF1F3F4);

        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[] {android.R.attr.state_focused}, focused);
        bg.addState(new int[] {}, normal);
        pill.setBackground(bg);

        pill.setOnFocusChangeListener((v, hasFocus) -> {
            int fg = hasFocus || primary ? 0xFF0B1A33 : Color.WHITE;
            icon.setColorFilter(fg);
            text.setTextColor(fg);
        });
        pill.setOnClickListener(v -> onClick.run());

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(12);
        mActionsRow.addView(pill, lp);
        return pill;
    }

    private View addSubscribeButton(boolean subscribed) {
        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER);
        pill.setFocusable(true);
        pill.setFocusableInTouchMode(true);
        pill.setPadding(dp(18), dp(10), dp(20), dp(10));

        mSubscribeIcon = new ImageView(this);
        mSubscribeIcon.setImageResource(R.drawable.ic_gtv_check);
        mSubscribeIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        mSubscribeIcon.setColorFilter(Color.WHITE);
        mSubscribeIcon.setVisibility(subscribed ? View.VISIBLE : View.GONE);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(17), dp(17));
        iconLp.rightMargin = dp(7);
        pill.addView(mSubscribeIcon, iconLp);

        mSubscribeLabel = makeText(14, Color.WHITE, true);
        mSubscribeLabel.setText(subscribed ? R.string.music_artist_subscribed : R.string.music_artist_subscribe);
        pill.addView(mSubscribeLabel);

        GradientDrawable normal = new GradientDrawable();
        normal.setCornerRadius(dp(22));
        normal.setColor(0x26FFFFFF);
        normal.setStroke(1, 0x33FFFFFF);
        GradientDrawable focused = new GradientDrawable();
        focused.setCornerRadius(dp(22));
        focused.setColor(mAccent);
        focused.setStroke(dp(2), 0xFFF1F3F4);

        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[] {android.R.attr.state_focused}, focused);
        bg.addState(new int[] {}, normal);
        pill.setBackground(bg);

        pill.setOnFocusChangeListener((v, hasFocus) -> {
            int fg = hasFocus ? 0xFF0B1A33 : Color.WHITE;
            mSubscribeIcon.setColorFilter(fg);
            mSubscribeLabel.setTextColor(fg);
        });
        pill.setOnClickListener(v -> toggleSubscribe());

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(12);
        mActionsRow.addView(pill, lp);
        return pill;
    }

    private TextView addSmallPill(String label, Runnable onClick) {
        TextView btn = makeText(13, 0xFFE8EAED, true);
        btn.setText(label);
        btn.setFocusable(true);
        btn.setFocusableInTouchMode(true);
        btn.setPadding(dp(14), dp(6), dp(14), dp(6));

        GradientDrawable normal = new GradientDrawable();
        normal.setCornerRadius(dp(16));
        normal.setColor(0x1FFFFFFF);
        GradientDrawable focused = new GradientDrawable();
        focused.setCornerRadius(dp(16));
        focused.setColor(mAccent);

        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[] {android.R.attr.state_focused}, focused);
        bg.addState(new int[] {}, normal);
        btn.setBackground(bg);
        btn.setOnFocusChangeListener((v, hasFocus) -> btn.setTextColor(hasFocus ? 0xFF0B1A33 : 0xFFE8EAED));
        btn.setOnClickListener(v -> onClick.run());
        return btn;
    }

    private TextView makeText(int sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        tv.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        return tv;
    }

    private int dp(float v) {
        return Math.round(v * mDensity);
    }
}
