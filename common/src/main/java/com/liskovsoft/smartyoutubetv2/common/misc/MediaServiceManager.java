package com.liskovsoft.smartyoutubetv2.common.misc;

import android.content.Context;
import android.net.Uri;
import android.util.Pair;

import com.liskovsoft.mediaserviceinterfaces.ContentService;
import com.liskovsoft.mediaserviceinterfaces.MediaItemService;
import com.liskovsoft.mediaserviceinterfaces.ServiceManager;
import com.liskovsoft.mediaserviceinterfaces.NotificationsService;
import com.liskovsoft.mediaserviceinterfaces.SignInService;
import com.liskovsoft.mediaserviceinterfaces.SignInService.OnAccountChange;
import com.liskovsoft.mediaserviceinterfaces.oauth.Account;
import com.liskovsoft.mediaserviceinterfaces.data.MediaFormat;
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemMetadata;
import com.liskovsoft.mediaserviceinterfaces.data.NotificationState;
import com.liskovsoft.mediaserviceinterfaces.data.PlaylistInfo;
import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.sharedutils.okhttp.OkHttpManager;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.VideoGroup;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.service.VideoStateService;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.ChannelPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.ChannelUploadsPresenter;
import com.liskovsoft.smartyoutubetv2.common.prefs.AccountsData;
import com.liskovsoft.smartyoutubetv2.common.prefs.AppPrefs;
import com.liskovsoft.smartyoutubetv2.common.prefs.MainUIData;
import com.liskovsoft.smartyoutubetv2.common.utils.LoadingManager;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;
import com.liskovsoft.youtubeapi.music.YtMusicApi;
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import io.reactivex.Observable;
import io.reactivex.disposables.Disposable;

import java.io.IOException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.Request;
import okhttp3.Response;

public class MediaServiceManager implements OnAccountChange {
    private static final String TAG = MediaServiceManager.class.getSimpleName();
    private static MediaServiceManager sInstance;
    private final MediaItemService mItemService;
    private final ContentService mContentService;
    private final SignInService mSignInService;
    private final NotificationsService mNotificationsService;
    private Disposable mMetadataAction;
    private Disposable mUploadsAction;
    private Disposable mRowsAction;
    private Disposable mSubscribedChannelsAction;
    private Disposable mFormatInfoAction;
    private Disposable mPrefetchAction;
    private Disposable mPrefetchMusicAction;
    private Disposable mPreloadAction;
    private static final long PREFETCH_DELAY_MS = 200;
    private Video mPrefetchVideo;
    private String mPrefetchVideoId;
    private final Runnable mPrefetchFormatInfo = this::prefetchFormatInfoReal;
    private static final long PRECONNECT_INTERVAL_MS = 30_000;
    private String mPreconnectHost;
    private OnDescription mDescriptionListener;
    private Disposable mDescriptionAction;
    private static final int DESCRIPTION_CACHE_SIZE = 50;
    private final Map<String, String> mDescriptionCache = new LinkedHashMap<String, String>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > DESCRIPTION_CACHE_SIZE;
        }
    };
    private long mPreconnectTimeMs;
    private Disposable mPlaylistGroupAction;
    private Disposable mPlaylistInfosAction;
    private Disposable mHistoryAction;
    private static final int MIN_GRID_GROUP_SIZE = 13;
    private static final int MIN_ROW_GROUP_SIZE = 5;
    private static final int MIN_SCALED_GRID_GROUP_SIZE = 35;
    private static final int MIN_SCALED_ROW_GROUP_SIZE = 10;
    private final Map<Integer, Pair<Integer, Long>> mContinuations = new HashMap<>();
    private final List<AccountChangeListener> mAccountListeners = new CopyOnWriteArrayList<>();

    public interface OnMetadata {
        void onMetadata(MediaItemMetadata metadata);
    }

    public interface OnMediaGroup {
        void onMediaGroup(MediaGroup group);
    }

    public interface OnMediaGroupList {
        void onMediaGroupList(List<MediaGroup> groupList);
    }

    public interface OnFormatInfo {
        void onFormatInfo(MediaItemFormatInfo formatInfo);
    }

    public interface OnAccountList {
        void onAccountList(List<Account> accountList);
    }

    public interface OnPlaylistInfos {
        void onPlaylistInfos(List<PlaylistInfo> playlistInfos);
    }

    public interface AccountChangeListener {
        void onAccountChanged(Account account);
    }

    public interface OnError {
        void onError(Throwable error);
    }

    public interface OnComplete {
        void onComplete();
    }

    private MediaServiceManager() {
        ServiceManager service = YouTubeServiceManager.instance();
        mItemService = service.getMediaItemService();
        mContentService = service.getContentService();
        mSignInService = service.getSignInService();
        mNotificationsService = service.getNotificationsService();

        mSignInService.addOnAccountChange(this);
    }

    public static MediaServiceManager instance() {
        if (sInstance == null) {
            sInstance = new MediaServiceManager();
        }

        return sInstance;
    }

    public void loadMetadata(MediaItem mediaItem, OnMetadata onMetadata) {
        loadMetadata(mediaItem, onMetadata, null, null);
    }

    /**
     * NOTE: Load suggestions from MediaItem isn't robust. Because playlistId may be initialized from RemoteControlManager.
     */
    public void loadMetadata(MediaItem mediaItem, OnMetadata onMetadata, OnError onError, OnComplete onComplete) {
        loadMetadata(Video.from(mediaItem), onMetadata, onError, onComplete);
    }

    public void loadMetadata(Video video, OnMetadata onMetadata) {
        loadMetadata(video, onMetadata, null, null);
    }

    public void loadMetadata(Video video, OnMetadata onMetadata, OnError onError, OnComplete onComplete) {
        if (video == null) {
            return;
        }

        RxHelper.disposeActions(mMetadataAction);

        Observable<MediaItemMetadata> observable;

        // NOTE: Load suggestions from mediaItem isn't robust. Because playlistId may be initialized from RemoteControlManager.
        // Video might be loaded from Channels section (has playlistParams)
        if (video.mediaItem != null) {
            // Use additional data like playlist id
            observable = mItemService.getMetadataObserve(video.mediaItem);
        } else {
            // Simply load
            observable = mItemService.getMetadataObserve(video.videoId, video.getPlaylistId(), video.playlistIndex, video.playlistParams);
        }

        mMetadataAction = observable
                .subscribe(
                        onMetadata::onMetadata,
                        error -> {
                            Log.e(TAG, "loadMetadata error: %s", error.getMessage());
                            if (onError != null) {
                                onError.onError(error);
                            }
                        },
                        () -> {
                            if (onComplete != null) {
                                onComplete.onComplete();
                            }
                        }
                );
    }

    public void loadChannelUploads(Video item, OnMediaGroup onMediaGroup) {
        if (item == null) {
            return;
        }

        loadChannelUploads(item.mediaItem, onMediaGroup);
    }

    public void loadChannelUploads(MediaItem item, OnMediaGroup onMediaGroup) {
        if (item == null) {
            return;
        }

        RxHelper.disposeActions(mUploadsAction);

        Observable<MediaGroup> observable = mContentService.getGroupObserve(item);

        mUploadsAction = observable
                .subscribe(
                        onMediaGroup::onMediaGroup,
                        error -> {
                            onMediaGroup.onMediaGroup(null);
                            Log.e(TAG, "loadChannelUploads error: %s", error.getMessage());
                        }
                );
    }

    public void loadSubscribedChannels(OnMediaGroup onMediaGroup) {
        RxHelper.disposeActions(mSubscribedChannelsAction);

        Observable<MediaGroup> observable = mContentService.getSubscribedChannelsByNewContentObserve();

        mSubscribedChannelsAction = observable
                .subscribe(
                        onMediaGroup::onMediaGroup,
                        error -> Log.e(TAG, "loadSubscribedChannels error: %s", error.getMessage())
                );
    }

    private void loadChannelRows(Video item, OnMediaGroupList onMediaGroupList) {
        loadChannelRows(item, onMediaGroupList, null, null);
    }

    private void loadChannelRows(Video item, OnMediaGroupList onMediaGroupList, OnError onError, OnComplete onComplete) {
        if (item == null) {
            return;
        }

        RxHelper.disposeActions(mRowsAction);

        Observable<List<MediaGroup>> observable = item.mediaItem != null ?
                mContentService.getChannelObserve(item.mediaItem) : mContentService.getChannelObserve(item.channelId);

        mRowsAction = observable
                .subscribe(
                        onMediaGroupList::onMediaGroupList,
                        error -> {
                            Log.e(TAG, "loadChannelRows error: %s", error.getMessage());
                            if (onError != null) {
                                onError.onError(error);
                            }
                        },
                        () -> {
                            if (onComplete != null) {
                                onComplete.onComplete();
                            }
                        }
                );
    }

    public void loadChannelPlaylist(Video item, OnMediaGroup callback) {
        loadChannelRows(
                item,
                mediaGroupList -> callback.onMediaGroup(mediaGroupList.get(0))
        );
    }

    public void loadFormatInfo(Video item, OnFormatInfo onFormatInfo) {
        if (item == null) {
            return;
        }

        RxHelper.disposeActions(mFormatInfoAction);

        Observable<MediaItemFormatInfo> observable = mItemService.getFormatInfoObserve(item.videoId);

        mFormatInfoAction = observable
                .subscribe(
                        onFormatInfo::onFormatInfo,
                        error -> Log.e(TAG, "loadFormatInfo error: %s", error.getMessage())
                );
    }

    /**
     * Fetches the format info of the focused video in advance (after a short delay),
     * so the playback starts almost instantly when the user clicks on it.
     */
    public void prefetchFormatInfo(Video item) {
        Utils.removeCallbacks(mPrefetchFormatInfo);

        if (item == null || !item.hasVideo() || item.isLive || item.isUpcoming) {
            return;
        }

        mPrefetchVideo = item;
        mPrefetchVideoId = item.videoId;
        Utils.postDelayed(mPrefetchFormatInfo, PREFETCH_DELAY_MS);
    }

    public interface OnDescription {
        void onDescription(String videoId, String description);
    }

    /**
     * Notified with the description of the focused video (it isn't in the lists).<br/>
     * Loaded after the prefetch, i.e. only when the user stays on a video.
     */
    public void setDescriptionListener(OnDescription listener) {
        mDescriptionListener = listener;
    }

    private void loadDescription(String videoId) {
        if (mDescriptionListener == null || videoId == null) {
            return;
        }

        String cached = mDescriptionCache.get(videoId);

        if (cached != null) {
            mDescriptionListener.onDescription(videoId, cached);
            return;
        }

        RxHelper.disposeActions(mDescriptionAction);

        mDescriptionAction = mItemService.getMetadataObserve(videoId)
                .subscribe(
                        metadata -> {
                            String description = metadata != null ? metadata.getDescription() : null;
                            if (description != null) {
                                mDescriptionCache.put(videoId, description);
                                if (mDescriptionListener != null) {
                                    mDescriptionListener.onDescription(videoId, description);
                                }
                            }
                        },
                        error -> Log.e(TAG, "loadDescription error: %s", error.getMessage())
                );
    }

    private void prefetchFormatInfoReal() {
        String videoId = mPrefetchVideoId;
        Video item = mPrefetchVideo;

        if (videoId == null) {
            return;
        }

        // Cancel any stale prefetch from a previously focused card so the current card is prefetched immediately
        RxHelper.disposeActions(mPrefetchAction, mPrefetchMusicAction);

        mPrefetchVideoId = null;
        mPrefetchVideo = null;

        mPrefetchAction = mItemService.getFormatInfoObserve(videoId)
                .subscribe(
                        formatInfo -> {
                            Log.d(TAG, "Prefetched format info: %s", videoId);
                            preconnect(formatInfo);
                            loadDescription(videoId);
                        },
                        error -> Log.e(TAG, "prefetchFormatInfo error: %s", error.getMessage())
                );

        // Prefetch MusicInfo in parallel after the 200ms hover debounce so clicking ANY hovered card
        // (normal video OR music clip launched from Home/Search) hits RAM cache in 0 ms!
        if (item != null && !item.isShorts && MusicHelper.getInfo(item) == null) {
            mPrefetchMusicAction = RxHelper.fromCallable(() -> {
                        YtMusicApi.MusicInfo info = MusicHelper.loadInfoFast(item);
                        return info != null ? info : Boolean.FALSE;
                    })
                    .subscribe(
                            res -> {
                                if (MusicHelper.isAudioSwapped(item)) {
                                    String audioId = MusicHelper.getPlayedId(item);
                                    if (audioId != null && !audioId.equals(videoId)) {
                                        mItemService.getFormatInfoObserve(audioId)
                                                .subscribe(this::preconnect, err -> {});
                                    }
                                }
                            },
                            error -> Log.d(TAG, "prefetchMusicInfo error: %s", error.getMessage())
                    );
        }
    }

    /**
     * Immediately starts fetching FormatInfo + preconnecting in the background
     * while PlaybackActivity and SimpleExoPlayer are still initializing.
     */
    public void preloadFormatInfo(Video item) {
        if (item == null || item.videoId == null) {
            return;
        }

        Utils.removeCallbacks(mPrefetchFormatInfo);
        RxHelper.disposeActions(mPreloadAction);

        String targetId = MusicHelper.isAudioSwapped(item) ? MusicHelper.getPlayedId(item) : item.videoId;
        if (targetId == null) {
            targetId = item.videoId;
        }

        mPreloadAction = mItemService.getFormatInfoObserve(targetId)
                .subscribe(
                        this::preconnect,
                        error -> Log.e(TAG, "preloadFormatInfo error: %s", error.getMessage())
                );
    }

    /**
     * Opens the connection (TCP + TLS / QUIC) to the video server in advance, like the official app does,
     * so the first media request doesn't pay for the handshake.
     * Supports SABR, direct DASH adaptive formats, DASH manifest URL, and HLS manifest URL.
     */
    public void preconnect(MediaItemFormatInfo formatInfo) {
        String url = extractMediaHostUrl(formatInfo);
        String host = url != null ? Uri.parse(url).getHost() : null;

        if (host == null) {
            return;
        }

        long nowMs = System.currentTimeMillis();

        if (host.equals(mPreconnectHost) && nowMs - mPreconnectTimeMs < PRECONNECT_INTERVAL_MS) {
            return;
        }

        mPreconnectHost = host;
        mPreconnectTimeMs = nowMs;

        preconnectHost(host);
    }

    @Nullable
    private static String extractMediaHostUrl(@Nullable MediaItemFormatInfo formatInfo) {
        if (formatInfo == null) {
            return null;
        }
        if (formatInfo.getAdaptiveFormats() != null) {
            for (MediaFormat f : formatInfo.getAdaptiveFormats()) {
                if (f != null && f.getUrl() != null && !f.getUrl().isEmpty()) {
                    return f.getUrl();
                }
            }
        }
        if (formatInfo.getServerAbrStreamingUrl() != null) {
            return formatInfo.getServerAbrStreamingUrl();
        }
        if (formatInfo.getDashManifestUrl() != null) {
            return formatInfo.getDashManifestUrl();
        }
        return formatInfo.getHlsManifestUrl();
    }

    public void preconnectHost(@Nullable String host) {
        if (host == null || host.isEmpty()) {
            return;
        }
        String generate204Url = "https://" + host + "/generate_204";

        Request request = new Request.Builder().url(generate204Url).head().build();
        OkHttpManager.instance().getClient().newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(@NonNull Call call, @NonNull IOException e) {
                Log.d(TAG, "Preconnect error (%s): %s", host, e.getMessage());
            }

            @Override
            public void onResponse(@NonNull Call call, @NonNull Response response) {
                response.close();
            }
        });

        preconnectCronet(generate204Url);
    }

    private static final java.util.concurrent.Executor PRECONNECT_EXECUTOR =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "cronet-preconnect");
                t.setDaemon(true);
                return t;
            });

    private void preconnectCronet(String url) {
        try {
            Context context = com.liskovsoft.sharedutils.prefs.GlobalPreferences.sInstance != null
                    ? com.liskovsoft.sharedutils.prefs.GlobalPreferences.sInstance.getContext() : null;
            if (context == null) {
                return;
            }
            org.chromium.net.CronetEngine engine = com.liskovsoft.sharedutils.cronet.CronetManager.getEngine(context);
            if (engine == null) {
                return;
            }
            final java.nio.ByteBuffer drainBuf = java.nio.ByteBuffer.allocateDirect(64);
            engine.newUrlRequestBuilder(url, new org.chromium.net.UrlRequest.Callback() {
                @Override
                public void onRedirectReceived(org.chromium.net.UrlRequest request, org.chromium.net.UrlResponseInfo info, String newLocationUrl) {
                    request.followRedirect();
                }

                @Override
                public void onResponseStarted(org.chromium.net.UrlRequest request, org.chromium.net.UrlResponseInfo info) {
                    // Drain cleanly to onSucceeded() so Cronet returns the warm QUIC/H2 socket to its pool instead of aborting it
                    drainBuf.clear();
                    request.read(drainBuf);
                }

                @Override
                public void onReadCompleted(org.chromium.net.UrlRequest request, org.chromium.net.UrlResponseInfo info, java.nio.ByteBuffer byteBuffer) {
                    byteBuffer.clear();
                    request.read(byteBuffer);
                }

                @Override
                public void onSucceeded(org.chromium.net.UrlRequest request, org.chromium.net.UrlResponseInfo info) {
                }

                @Override
                public void onFailed(org.chromium.net.UrlRequest request, org.chromium.net.UrlResponseInfo info, org.chromium.net.CronetException error) {
                }
            }, PRECONNECT_EXECUTOR).setHttpMethod("HEAD").build().start();
        } catch (Throwable ignored) {
        }
    }

    public void loadPlaylists(Video item, OnMediaGroup onPlaylistGroup) {
        if (item == null) {
            return;
        }

        RxHelper.disposeActions(mPlaylistGroupAction);

        Observable<MediaGroup> observable = mContentService.getPlaylistsObserve();

        mPlaylistGroupAction = observable
                .subscribe(
                        onPlaylistGroup::onMediaGroup,
                        error -> Log.e(TAG, "loadPlaylists error: %s", error.getMessage())
                );
    }

    public void getPlaylistInfos(OnPlaylistInfos onPlaylistInfos) {
        RxHelper.disposeActions(mPlaylistInfosAction);

        Observable<List<PlaylistInfo>> observable = mItemService.getPlaylistsInfoObserve(null);

        mPlaylistInfosAction = observable
                .subscribe(
                        onPlaylistInfos::onPlaylistInfos,
                        error -> Log.e(TAG, "getPlaylistInfos error: %s", error.getMessage())
                );
    }

    public void loadAccounts(OnAccountList onAccountList) {
        onAccountList.onAccountList(mSignInService.getAccounts());
    }

    public void authCheck(Runnable onSuccess, Runnable onError) {
        if (onSuccess == null && onError == null) {
            return;
        }

        if (mSignInService.isSigned()) {
            if (onSuccess != null) {
                onSuccess.run();
            }
        } else {
            if (onError != null) {
                onError.run();
            }
        }
    }

    public void disposeActions() {
        RxHelper.disposeActions(mMetadataAction, mUploadsAction, mRowsAction, mSubscribedChannelsAction);
    }

    /**
     * Most tiny ui has 8 cards in a row or 24 in grid.
     */
    public boolean shouldContinueGridGroup(Context context, VideoGroup group) {
        return shouldContinueTheGroup(context, group, true);
    }

    public boolean shouldContinueRowGroup(Context context, VideoGroup group) {
        return shouldContinueTheGroup(context, group,false);
    }

    /**
     * Most tiny ui has 8 cards in a row or 24 in grid.
     */
    public boolean shouldContinueTheGroup(Context context, VideoGroup group, boolean isGrid) {
        if (group == null || group.getMediaGroup() == null) {
            return false;
        }

        Pair<Integer, Long> sizeTimestamp = mContinuations.get(group.getId());

        long currentTimeMillis = System.currentTimeMillis();
        if (sizeTimestamp != null && currentTimeMillis - sizeTimestamp.second > 3_000) { // seems that section is refreshed
            sizeTimestamp = null;
        }

        int prevSize = sizeTimestamp != null ? sizeTimestamp.first : 0;
        int newSize = Math.max(group.getSize(), 0);
        int totalSize = prevSize + newSize;

        MainUIData mainUIData = MainUIData.instance(context);

        boolean isScaledUIEnabled = mainUIData.getUIScale() < 0.8f || mainUIData.getVideoGridScale() < 0.8f;
        int minScaledSize = isGrid ? MIN_SCALED_GRID_GROUP_SIZE : MIN_SCALED_ROW_GROUP_SIZE;
        int minSize = isGrid ? MIN_GRID_GROUP_SIZE : MIN_ROW_GROUP_SIZE;
        boolean groupTooSmall = isScaledUIEnabled ? totalSize < minScaledSize : totalSize < minSize;

        mContinuations.put(group.getId(), new Pair<>(groupTooSmall ? totalSize : 0, currentTimeMillis));

        return groupTooSmall;
    }

    public void enableHistory(boolean enable) {
        if (enable) { // don't disable history for other clients
            RxHelper.runAsyncUser(() -> mContentService.enableHistory(true));
        }
    }

    public void clearHistory(Context context, Runnable onFinish) {
        RxHelper.runAsyncUser(mContentService::clearHistory, onFinish);
        VideoStateService.instance(context).clear(); // even for the logged users this needed too
    }

    public void clearSearchHistory() {
        RxHelper.runAsyncUser(mContentService::clearSearchHistory);
    }

    public void removeSearchTag(String tag) {
        RxHelper.runAsyncUser(() -> mContentService.removeSearchTag(tag));
    }

    public void updateHistory(Video video, long positionMs) {
        updateHistory(video, positionMs, MusicHelper.getActiveMusicSlot());
    }

    public void updateHistory(Video video, long positionMs, @Nullable String expectedMusicSlot) {
        if (video == null) {
            return;
        }

        final float posSec = positionMs / 1_000f;

        // Songs and official music videos: report strictly through YouTube Music (WEB_REMIX) and never to classic YouTube TV watchtime
        if (MusicHelper.isMusic(video)) {
            final String musicId = MusicHelper.getMusicHistoryId(video);
            RxHelper.runAsyncUser(() -> YtMusicApi.reportMusicPlayback(musicId, posSec, expectedMusicSlot));
            return;
        }

        if (RxHelper.isAnyActionRunning(mHistoryAction)) {
            return;
        }

        RxHelper.disposeActions(mHistoryAction);

        Observable<Void> historyObservable = RxHelper.fromRunnable(() -> {
            // Resolve pending UGC category or unclassified items before touching classic YouTube history
            if (MusicHelper.isPendingUgcCategory(video)) {
                YtMusicApi.resolveUgcCategoryIfNeeded(video.videoId);
            } else if (MusicHelper.getInfo(video) == null && !video.isLive && !video.isUpcoming && !video.isShorts) {
                MusicHelper.loadInfo(video);
            }

            if (MusicHelper.isMusic(video)) {
                YtMusicApi.reportMusicPlayback(MusicHelper.getMusicHistoryId(video), posSec, expectedMusicSlot);
                return;
            }

            if (video.mediaItem != null) {
                mItemService.updateHistoryPosition(video.mediaItem, posSec);
            } else { // video launched from ATV channels
                mItemService.updateHistoryPosition(video.videoId, posSec);
            }
        });

        mHistoryAction = RxHelper.execute(historyObservable, error -> setHistoryBroken(true), () -> setHistoryBroken(false));
    }

    public void hideNotification(Video item) {
        if (item != null && item.belongsToNotifications()) {
            RxHelper.execute(mNotificationsService.hideNotificationObserve(item.mediaItem));
        }
    }

    public void setNotificationState(NotificationState state, OnError onError) {
        RxHelper.execute(mNotificationsService.setNotificationStateObserve(state), onError::onError);
    }

    public void addToWatchLaterPlaylist(Video video) {
        addRemoveFromWatchLaterPlaylist(video, true);
    }

    public void removeFromWatchLaterPlaylist(Video video) {
        addRemoveFromWatchLaterPlaylist(video, false);
    }

    public void addRemoveFromWatchLaterPlaylist(Video video, boolean isAdd) {
        if (video == null || !mSignInService.isSigned()) {
            return;
        }

        Disposable playlistsInfoAction = mItemService.getPlaylistsInfoObserve(video.videoId)
                .subscribe(
                        videoPlaylistInfos -> {
                            PlaylistInfo watchLater = videoPlaylistInfos.get(0);

                            // BUG: YT not marked Watch later as selected
                            //if (watchLater.isSelected() == isAdd) {
                            //    return;
                            //}

                            Observable<Void> editObserve = isAdd ? mItemService.addToPlaylistObserve(watchLater.getPlaylistId(), video.videoId)
                                   : mItemService.removeFromPlaylistObserve(watchLater.getPlaylistId(), video.videoId);

                            RxHelper.execute(editObserve);
                        },
                        error -> {
                            // Fallback to something on error
                            Log.e(TAG, "Get playlists error: %s", error.getMessage());
                        }
                );
    }

    public void addAccountListener(AccountChangeListener listener) {
        if (!mAccountListeners.contains(listener)) {
            if (listener instanceof AccountsData ||
                listener instanceof AppPrefs) {
                mAccountListeners.add(0, listener); // data classes should be called before regular listeners
            } else {
                mAccountListeners.add(listener);
            }
        }
    }

    public void removeAccountListener(AccountChangeListener listener) {
        mAccountListeners.remove(listener);
    }

    public Account getSelectedAccount() {
        return mSignInService.getSelectedAccount();
    }

    public String printAccountDebugInfo() {
        return mSignInService.printDebugInfo();
    }

    @Override
    public void onAccountChanged(Account account) {
        for (AccountChangeListener listener : mAccountListeners) {
            listener.onAccountChanged(account);
        }
    }

    /**
     * Selecting right presenter for the channel.<br/>
     * Channels could be of two types: regular (usr channel) and playlist channel (contains single row, try search: 'Mon mix')
     */
    public static void chooseChannelPresenter(Context context, Video item) {
        if (item.hasVideo() || item.hasReloadPageKey()) { // a channel item from Channels section
            ChannelPresenter.instance(context).openChannel(item);
            return;
        }

        LoadingManager.showLoading(context, true);

        AtomicInteger atomicIndex = new AtomicInteger(-1);

        MediaServiceManager.instance().loadChannelRows(item, groups -> {
            LoadingManager.showLoading(context, false);

            if (groups == null || groups.isEmpty()) {
                return;
            }

            MediaGroup firstGroup = groups.get(0);
            int type = firstGroup.getType();

            if (type == MediaGroup.TYPE_CHANNEL_UPLOADS) {
                if (atomicIndex.incrementAndGet() == 0) {
                    ChannelUploadsPresenter.instance(context).clear();
                    ChannelUploadsPresenter.instance(context).setChannel(item);
                }
                // NOTE: Crashes RecycleView IndexOutOfBoundsException when doing add immediately after clear
                Utils.postDelayed(() -> ChannelUploadsPresenter.instance(context).update(firstGroup), 100);
            } else if (type == MediaGroup.TYPE_CHANNEL) {
                if (atomicIndex.incrementAndGet() == 0) {
                    ChannelPresenter.instance(context).clear();
                    ChannelPresenter.instance(context).setChannel(item);
                }
                // NOTE: Crashes RecycleView IndexOutOfBoundsException when doing add immediately after clear
                Utils.postDelayed(() -> ChannelPresenter.instance(context).updateRows(groups), 100);
            } else {
                MessageHelpers.showMessage(context, "Unknown type of channel");
            }
        }, error -> LoadingManager.showLoading(context, false), () -> LoadingManager.showLoading(context, false));
    }

    private void setHistoryBroken(boolean isBroken) {
        VideoStateService stateService = VideoStateService.instance(null);

        if (stateService != null) {
            stateService.setHistoryBroken(isBroken);
        }
    }
}