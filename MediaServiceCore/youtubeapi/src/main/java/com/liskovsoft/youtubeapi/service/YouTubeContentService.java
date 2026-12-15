package com.liskovsoft.youtubeapi.service;

import com.liskovsoft.googlecommon.common.helpers.RetrofitOkHttpHelper;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.liskovsoft.mediaserviceinterfaces.ContentService;
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.youtubeapi.actions.ActionsService;
import com.liskovsoft.youtubeapi.actions.ActionsServiceWrapper;
import com.liskovsoft.youtubeapi.browse.v2.BrowseService2;
import com.liskovsoft.youtubeapi.browse.v2.BrowseService2Wrapper;
import com.liskovsoft.youtubeapi.common.models.impl.mediagroup.SearchContinuationMediaGroup;
import com.liskovsoft.youtubeapi.common.models.impl.mediagroup.SearchSectionMediaGroup;
import com.liskovsoft.youtubeapi.common.models.impl.mediagroup.SuggestionsGroup;
import com.liskovsoft.youtubeapi.next.v2.WatchNextService;
import com.liskovsoft.youtubeapi.next.v2.WatchNextServiceWrapper;
import com.liskovsoft.youtubeapi.rss.RssService;
import com.liskovsoft.youtubeapi.search.v1.SearchServiceWrapper;
import com.liskovsoft.youtubeapi.search.v2.SearchService2;
import com.liskovsoft.youtubeapi.search.v2.SearchService2Wrapper;
import com.liskovsoft.youtubeapi.service.internal.MediaServiceData;
import com.liskovsoft.youtubeapi.utils.UtilsService;
import com.liskovsoft.youtubeapi.browse.v1.BrowseService;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.youtubeapi.common.models.impl.mediagroup.BaseMediaGroup;
import com.liskovsoft.googlecommon.common.helpers.YouTubeHelper;
import com.liskovsoft.youtubeapi.search.v1.SearchService;
import com.liskovsoft.youtubeapi.search.v1.models.SearchResult;
import com.liskovsoft.youtubeapi.service.data.YouTubeMediaGroup;
import io.reactivex.Observable;
import io.reactivex.ObservableEmitter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class YouTubeContentService implements ContentService {
    private static final String TAG = YouTubeContentService.class.getSimpleName();
    private static YouTubeContentService sInstance;

    private YouTubeContentService() {
        Log.d(TAG, "Starting...");
    }

    public static ContentService instance() {
        if (sInstance == null) {
            sInstance = new YouTubeContentService();
        }

        return sInstance;
    }

    @Override
    public List<MediaGroup> getSearch(String searchText) {
        checkSigned();

        //SearchResult search = getSearchService().getSearch(searchText);
        //return YouTubeMediaGroup.from(search, MediaGroup.TYPE_SEARCH);
        return getSearchService2().getSearch(searchText);
    }

    @Override
    public List<MediaGroup> getSearch(String searchText, int options) {
        checkSigned();

        //SearchResult search = getSearchService().getSearch(searchText, options);
        //return YouTubeMediaGroup.from(search, MediaGroup.TYPE_SEARCH);
        return getSearchService2().getSearch(searchText, options);
    }

    @Override
    public Observable<List<MediaGroup>> getSearchObserve(String searchText) {
        return RxHelper.fromCallable(() -> getSearch(searchText));
    }

    @Override
    public Observable<List<MediaGroup>> getSearchObserve(String searchText, int options) {
        return RxHelper.fromCallable(() -> getSearch(searchText, options));
    }

    @Override
    public List<String> getSearchTags(String searchText) {
        checkSigned();

        return getSearchService2().getSearchTags(searchText);
    }

    @Override
    public Observable<List<String>> getSearchTagsObserve(String searchText) {
        return RxHelper.fromCallable(() -> getSearchTags(searchText));
    }

    @Override
    public MediaGroup getSubscriptions() {
        Log.d(TAG, "Getting subscriptions...");

        checkSigned();

        MediaGroup subscriptions = getBrowseService2().getSubscriptions();

        // TEMP fix. Subs not fully populated.
        //if (subscriptions != null && subscriptions.getMediaItems() != null && subscriptions.getMediaItems().size() <= 5) {
        //    MediaGroup continuation = continueGroup(subscriptions);
        //    if (continuation == null || continuation.getMediaItems() == null || continuation.getMediaItems().isEmpty()) {
        //        if (getMediaServiceData() != null && !getMediaServiceData().isLegacyUIEnabled()) {
        //            getMediaServiceData().setLegacyUIEnabled(true);
        //            return getBrowseService2().getSubscriptions();
        //        }
        //    }
        //}

        return subscriptions;
    }

    @Override
    public Observable<MediaGroup> getSubscriptionsObserve() {
        return RxHelper.fromCallable(this::getSubscriptions);
    }

    @Override
    public MediaGroup getRssFeed(String... channelIds) {
        if (channelIds == null) {
            return null;
        }

        checkSigned();

        return RssService.getFeed(channelIds);
    }

    @Override
    public Observable<MediaGroup> getRssFeedObserve(String... channelIds) {
        return RxHelper.fromCallable(() -> getRssFeed(channelIds));
    }

    @Override
    public MediaGroup getSubscribedChannels() {
        checkSigned();

        return getBrowseService2().getSubscribedChannels();
    }

    @Override
    public MediaGroup getSubscribedChannelsByNewContent() {
        checkSigned();

        //List<GridTab> subscribedChannels = getBrowseService().getSubscribedChannelsUpdate();
        //return YouTubeMediaGroup.fromTabs(subscribedChannels, MediaGroup.TYPE_CHANNEL_UPLOADS);

        return getBrowseService2().getSubscribedChannelsByNewContent();
    }

    @Override
    public MediaGroup getSubscribedChannelsByName() {
        checkSigned();

        return getBrowseService2().getSubscribedChannelsByName();
    }

    @Override
    public MediaGroup getSubscribedChannelsByLastViewed() {
        checkSigned();

        return getBrowseService2().getSubscribedChannels();
    }

    @Override
    public Observable<MediaGroup> getSubscribedChannelsObserve() {
        return RxHelper.fromCallable(this::getSubscribedChannels);
    }

    @Override
    public Observable<MediaGroup> getSubscribedChannelsByNewContentObserve() {
        return RxHelper.fromCallable(this::getSubscribedChannelsByNewContent);
    }

    @Override
    public Observable<MediaGroup> getSubscribedChannelsByNameObserve() {
        return RxHelper.fromCallable(this::getSubscribedChannelsByName);
    }

    @Override
    public Observable<MediaGroup> getSubscribedChannelsByLastViewedObserve() {
        return RxHelper.fromCallable(this::getSubscribedChannelsByLastViewed);
    }

    @Override
    public MediaGroup getRecommended() {
        Log.d(TAG, "Getting recommended...");

        checkSigned();

        kotlin.Pair<List<MediaGroup>, String> home = getBrowseService2().getHome();

        List<MediaGroup> groups = home != null ? home.getFirst() : null;

        return groups != null && !groups.isEmpty() ? groups.get(0) : null;
    }

    @Override
    public Observable<MediaGroup> getRecommendedObserve() {
        return RxHelper.fromCallable(this::getRecommended);
    }

    @Override
    public MediaGroup getHistory() {
        Log.d(TAG, "Getting history...");

        checkSigned();

        return getBrowseService2().getHistory();
    }

    @Override
    public Observable<MediaGroup> getHistoryObserve() {
        return RxHelper.fromCallable(this::getHistory);
    }

    @Override
    public MediaGroup getGroup(String reloadPageKey) {
        return getBrowseService2().getGroup(reloadPageKey, MediaGroup.TYPE_UNDEFINED, null);
    }

    @Override
    public MediaGroup getGroup(MediaItem mediaItem) {
        return mediaItem.getReloadPageKey() != null ?
                getBrowseService2().getGroup(mediaItem.getReloadPageKey(), mediaItem.getType(), mediaItem.getTitle()) :
                getBrowseService2().getChannelAsGrid(mediaItem.getChannelId());
    }

    @Override
    public Observable<MediaGroup> getGroupObserve(MediaItem mediaItem) {
        return RxHelper.fromCallable(() -> getGroup(mediaItem));
    }

    @Override
    public Observable<MediaGroup> getGroupObserve(String reloadPageKey) {
        return RxHelper.fromCallable(() -> getGroup(reloadPageKey));
    }

    @Override
    public List<MediaGroup> getHome() {
        checkSigned();

        List<MediaGroup> result = new ArrayList<>();
        kotlin.Pair<List<MediaGroup>, String> home = getBrowseService2().getHome();
        List<MediaGroup> groups = home != null ? home.getFirst() : null;

        if (groups == null) {
            Log.e(TAG, "Home group is empty");
            return null;
        }

        for (MediaGroup group : groups) {
            // Load chips
            if (group != null && group.isEmpty()) {
                List<MediaGroup> sections = getBrowseService2().continueEmptyGroup(group);

                if (sections != null) {
                    result.addAll(sections);
                }
            } else if (group != null) {
                result.add(group);
            }
        }

        return result;
    }

    @Override
    public Observable<List<MediaGroup>> getHomeObserve() {
        return RxHelper.create(emitter -> {
            checkSigned();

            emitGroups(emitter, getBrowseService2().getHome());
        });
    }

    @Override
    public Observable<List<MediaGroup>> getTrendingObserve() {
        return RxHelper.create(emitter -> {
            checkSigned();

            emitGroups(emitter, getBrowseService2().getTrending());
        });
    }

    @Override
    public Observable<MediaGroup> getShortsObserve() {
        return RxHelper.create(emitter -> {
            checkSigned();

            //emitGroup(emitter, getBrowseService2().getShorts());

            MediaGroup shorts = getBrowseService2().getShorts();

            if (shorts != null && shorts.getNextPageKey() != null) {
                emitGroup(emitter, shorts);
            } else {
                emitGroupPartial(emitter, shorts);
                emitGroup(emitter, getBrowseService2().getShorts2());
            }
        });
    }

    @Override
    public Observable<List<MediaGroup>> getKidsHomeObserve() {
        return RxHelper.create(emitter -> {
            checkSigned();

            emitGroups(emitter, getBrowseService2().getKidsHome());
        });
    }

    @Override
    public Observable<List<MediaGroup>> getSportsObserve() {
        return RxHelper.create(emitter -> {
            checkSigned();

            emitGroups(emitter, getBrowseService2().getSports());
        });
    }

    @Override
    public Observable<List<MediaGroup>> getLiveObserve() {
        return RxHelper.create(emitter -> {
            checkSigned();

            emitGroups(emitter, getBrowseService2().getLive());
        });
    }

    @Override
    public Observable<MediaGroup> getMyVideosObserve() {
        return RxHelper.fromCallable(getBrowseService2()::getMyVideos);
    }

    @Override
    public Observable<List<MediaGroup>> getMusicObserve() {
        return RxHelper.create(emitter -> {
            checkSigned();

            com.liskovsoft.youtubeapi.music.YtMusicAuth.migrateLegacySession(); // old single session: file it under its account
            com.liskovsoft.youtubeapi.music.YtMusicAuth.refreshSessionIfNeededAsync(); // non-blocking RotateCookies renewal

            String moodParams = sMusicMoodParams;
            boolean isFilter = moodParams != null && !moodParams.isEmpty();
            final boolean[] homeLoggedIn = {false};
            final boolean[] seenNewReleases = {false};
            final boolean[] injectedNewReleases = {false};
            final int[] homePageCount = {0};

            // The real YouTube Music home (or the selected filter), every page
            getBrowseService2().getMusicHomeShelves(isFilter ? moodParams : null, MUSIC_HOME_MAX_PAGES, chips -> {
                // Filters as YouTube Music returns them (before the first rows: the filter bar is built with them)
                List<String[]> result = new ArrayList<>();
                for (kotlin.Pair<String, String> chip : chips) {
                    result.add(new String[] {chip.getFirst(), chip.getSecond()});
                }
                if (!isFilter) { // a filtered page lists the chips with the "unselect" params
                    sMusicChips = result;
                }
                return kotlin.Unit.INSTANCE;
            }, loggedIn -> {
                homeLoggedIn[0] = loggedIn;
                sMusicHomeNeedsLogin = !loggedIn;
                boolean hasGoogleAccount = YouTubeSignInService.instance().getSelectedAccount() != null;
                // Top row: "Liked music" / "Your playlists" (only when a Google account is connected; sign-in banner handles logged-out state)
                if (!isFilter && hasGoogleAccount) {
                    MediaGroup top = createMusicLibraryRow(!loggedIn);
                    if (top != null && !top.isEmpty()) {
                        emitGroupsPartial(emitter, Collections.singletonList(top));
                    }
                    if (!loggedIn) {
                        // No YouTube Music session for this account: its playlists through the TV sign-in
                        List<String[]> tvPlaylists = com.liskovsoft.youtubeapi.music.YtMusicApi.getLibraryPlaylistsTv();
                        if (!tvPlaylists.isEmpty()) {
                            List<MediaItem> cards = new ArrayList<>();
                            boolean historyInserted = false;
                            for (String[] playlist : tvPlaylists) {
                                String browseId = playlist[2];
                                cards.add(com.liskovsoft.youtubeapi.service.data.YouTubeMediaItem.createPlaylistCard(playlist[0], playlist[1],
                                        browseId.substring(2), browseId, "VLLM".equals(browseId) ? LIKED_MUSIC_IMAGE : playlist[3]));
                                if (!historyInserted && "VLLM".equals(browseId)) {
                                    cards.add(createMusicHistoryCard());
                                    historyInserted = true;
                                }
                            }
                            if (!historyInserted) {
                                cards.add(Math.min(1, cards.size()), createMusicHistoryCard());
                            }
                            com.liskovsoft.youtubeapi.service.data.YouTubeMediaGroup playlists = new com.liskovsoft.youtubeapi.service.data.YouTubeMediaGroup(MediaGroup.TYPE_MUSIC);
                            playlists.setTitle(isFrench() ? "Vos playlists" : "Your playlists");
                            playlists.setMediaItems(cards);
                            emitGroupsPartial(emitter, Collections.singletonList(playlists));
                        }
                    }
                }
                return kotlin.Unit.INSTANCE;
            }, groups -> {
                homePageCount[0]++;
                if (!groups.isEmpty()) {
                    List<MediaGroup> normalized = new ArrayList<>();
                    for (MediaGroup g : groups) {
                        if (g == null || g.isEmpty()) {
                            continue;
                        }
                        normalizeMusicShelfTitle(g);
                        if (isNewReleasesShelfTitle(g.getTitle())) {
                            if (injectedNewReleases[0]) {
                                continue;
                            }
                            seenNewReleases[0] = true;
                        }
                        normalized.add(g);
                    }
                    if (!normalized.isEmpty()) {
                        emitGroupsPartial(emitter, normalized);
                    }
                }
                if (!isFilter && homePageCount[0] == 1 && !seenNewReleases[0] && !injectedNewReleases[0]) {
                    MediaGroup newReleases = buildNewReleasesGroup(homeLoggedIn[0]);
                    if (newReleases != null && !newReleases.isEmpty()) {
                        injectedNewReleases[0] = true;
                        seenNewReleases[0] = true;
                        emitGroupsPartial(emitter, Collections.singletonList(newReleases));
                    }
                }
                return kotlin.Unit.INSTANCE;
            });

            // "All": YouTube Music explore (new releases, charts...) after the home
            if (!isFilter) {
                if (com.liskovsoft.youtubeapi.music.YtMusicAuth.isSignedIn()) {
                    List<String[]> albums = com.liskovsoft.youtubeapi.music.YtMusicApi.getLibraryAlbums();
                    if (!albums.isEmpty()) {
                        List<MediaItem> albumCards = new ArrayList<>();
                        for (String[] a : albums) {
                            albumCards.add(com.liskovsoft.youtubeapi.service.data.YouTubeMediaItem.createPlaylistCard(
                                    a[0], a[1], null, a[2], a[3]));
                        }
                        com.liskovsoft.youtubeapi.service.data.YouTubeMediaGroup albumsGroup =
                                new com.liskovsoft.youtubeapi.service.data.YouTubeMediaGroup(MediaGroup.TYPE_MUSIC);
                        albumsGroup.setTitle(isFrench() ? "Albums enregistrés" : "Saved albums");
                        albumsGroup.setMediaItems(albumCards);
                        emitGroupsPartial(emitter, Collections.singletonList(albumsGroup));
                    }

                    List<String[]> artists = com.liskovsoft.youtubeapi.music.YtMusicApi.getLibraryArtists();
                    if (!artists.isEmpty()) {
                        List<MediaItem> artistCards = new ArrayList<>();
                        for (String[] ar : artists) {
                            artistCards.add(com.liskovsoft.youtubeapi.service.data.YouTubeMediaItem.createArtistCard(
                                    ar[0], ar[1], ar[2], ar[3]));
                        }
                        com.liskovsoft.youtubeapi.service.data.YouTubeMediaGroup artistsGroup =
                                new com.liskovsoft.youtubeapi.service.data.YouTubeMediaGroup(MediaGroup.TYPE_MUSIC);
                        artistsGroup.setTitle(isFrench() ? "Artistes suivis" : "Followed artists");
                        artistsGroup.setMediaItems(artistCards);
                        emitGroupsPartial(emitter, Collections.singletonList(artistsGroup));
                    }
                }

                List<MediaGroup> exploreShelves = getBrowseService2().getMusicExploreShelves();

                List<String[]> charts = com.liskovsoft.youtubeapi.music.YtMusicApi.getExploreCharts();
                if (!charts.isEmpty()) {
                    List<MediaItem> chartCards = new ArrayList<>();
                    for (String[] ch : charts) {
                        String bid = ch[2];
                        chartCards.add(com.liskovsoft.youtubeapi.service.data.YouTubeMediaItem.createPlaylistCard(
                                ch[0], ch[1], bid.startsWith("VL") ? bid.substring(2) : null, bid, ch[3]));
                    }
                    com.liskovsoft.youtubeapi.service.data.YouTubeMediaGroup chartsGroup =
                            new com.liskovsoft.youtubeapi.service.data.YouTubeMediaGroup(MediaGroup.TYPE_MUSIC);
                    chartsGroup.setTitle(isFrench() ? "Classements" : "Charts");
                    chartsGroup.setMediaItems(chartCards);
                    emitGroupsPartial(emitter, Collections.singletonList(chartsGroup));
                }
                if (exploreShelves != null && !exploreShelves.isEmpty()) {
                    List<MediaGroup> filteredExplore = new ArrayList<>();
                    for (MediaGroup g : exploreShelves) {
                        if (g == null || g.isEmpty()) {
                            continue;
                        }
                        if (seenNewReleases[0] && isNewReleasesShelfTitle(g.getTitle())) {
                            continue;
                        }
                        filteredExplore.add(g);
                    }
                    if (!filteredExplore.isEmpty()) {
                        emitGroupsPartial(emitter, filteredExplore);
                    }
                }
            }

            emitter.onComplete();
        });
    }

    private static final int MUSIC_HOME_MAX_PAGES = 8;
    private static final int RELISTEN_MAX_ITEMS = 20;
    public static final String LIKED_MUSIC_BROWSE_ID = "VLLM";
    public static final String MUSIC_HISTORY_BROWSE_ID = "FEmusic_history";
    public static final String MUSIC_HISTORY_IMAGE = "ytm://history";
    private static final String LIKED_MUSIC_IMAGE = "https://www.gstatic.com/youtube/media/ytm/images/pbg/liked-music-@576.png";
    private static volatile boolean sMusicHomeNeedsLogin;

    public static boolean isMusicHomeNeedsLogin() {
        return sMusicHomeNeedsLogin;
    }

    public static void setMusicHomeNeedsLogin(boolean needsLogin) {
        sMusicHomeNeedsLogin = needsLogin;
    }

    /**
     * LiMusic-style shelf title normalization: YouTube Music renamed "Quick picks" to "Song mixes" / "Mix de titres".
     */
    private static void normalizeMusicShelfTitle(MediaGroup group) {
        if (!(group instanceof com.liskovsoft.youtubeapi.common.models.impl.mediagroup.BaseMediaGroup)) {
            return;
        }
        String raw = group.getTitle();
        if (raw == null || raw.isEmpty()) {
            return;
        }
        String lower = raw.trim().toLowerCase(java.util.Locale.ROOT);
        if (lower.equals("mix de titres") || lower.equals("song mixes") || lower.equals("sélection rapide")) {
            ((com.liskovsoft.youtubeapi.common.models.impl.mediagroup.BaseMediaGroup) group)
                    .setTitle(isFrench() ? "Sélections rapides" : "Quick picks");
        }
    }

    private static boolean isNewReleasesShelfTitle(String title) {
        if (title == null) {
            return false;
        }
        String lower = title.toLowerCase(java.util.Locale.ROOT);
        return lower.contains("nouveaut") || lower.contains("new release");
    }

    private static MediaGroup buildNewReleasesGroup(boolean personalized) {
        List<String[]> releases = com.liskovsoft.youtubeapi.music.YtMusicApi.getNewReleases();
        if (releases == null || releases.isEmpty()) {
            return null;
        }
        List<MediaItem> cards = new ArrayList<>();
        for (String[] rel : releases) {
            String bid = rel[2];
            cards.add(com.liskovsoft.youtubeapi.service.data.YouTubeMediaItem.createPlaylistCard(
                    rel[0], rel[1], bid != null && bid.startsWith("VL") ? bid.substring(2) : null, bid, rel[3]));
        }
        com.liskovsoft.youtubeapi.service.data.YouTubeMediaGroup group =
                new com.liskovsoft.youtubeapi.service.data.YouTubeMediaGroup(MediaGroup.TYPE_MUSIC);
        if (isFrench()) {
            group.setTitle(personalized ? "Nouveautés pour vous" : "Nouveautés");
        } else {
            group.setTitle(personalized ? "New releases for you" : "New releases");
        }
        group.setMediaItems(cards);
        return group;
    }

    private static MediaItem createMusicHistoryCard() {
        return com.liskovsoft.youtubeapi.service.data.YouTubeMediaItem.createPlaylistCard(
                isFrench() ? "Historique" : "History",
                isFrench() ? "Écoutés récemment" : "Recently played",
                null, MUSIC_HISTORY_BROWSE_ID, MUSIC_HISTORY_IMAGE);
    }

    private static boolean isFrench() {
        String lang = com.liskovsoft.googlecommon.common.locale.LocaleManager.instance().getLanguage();
        if (lang == null || lang.isEmpty()) {
            lang = java.util.Locale.getDefault().getLanguage();
        }
        return lang != null && lang.startsWith("fr");
    }

    /**
     * "Liked music" card first, then (if YouTube Music can't use the account) the music of the YouTube history.
     * Sign-in CTA is handled by the dedicated full-width Google TV banner in MultipleRowsFragment.
     */
    private static MediaGroup createMusicLibraryRow(boolean withHistory) {
        List<MediaItem> items = new ArrayList<>();
        items.add(com.liskovsoft.youtubeapi.service.data.YouTubeMediaItem.createPlaylistCard(
                isFrench() ? "Musique « J'aime »" : "Liked music",
                isFrench() ? "Playlist automatique" : "Auto playlist",
                "LM", LIKED_MUSIC_BROWSE_ID, LIKED_MUSIC_IMAGE));

        if (withHistory) {
            // The real YouTube Music history (TV sign-in), else the music of the YouTube history
            MediaGroup lastPlayed = getBrowseService2().getMusicTvGroup("FEmusic_last_played", "");
            if (lastPlayed != null && lastPlayed.getMediaItems() != null) {
                for (MediaItem item : lastPlayed.getMediaItems()) {
                    if (item != null && items.size() <= RELISTEN_MAX_ITEMS + 1) {
                        items.add(item);
                    }
                }
            }
        }

        if (withHistory && items.size() <= 2) {
            try {
                MediaGroup history = getBrowseService2().getHistory();
                List<MediaItem> historyItems = history != null ? history.getMediaItems() : null;
                if (historyItems != null) {
                    // Classify the items not seen yet (in parallel, a few only)
                    java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(5);
                    List<java.util.concurrent.Future<?>> tasks = new ArrayList<>();
                    int toClassify = 0;
                    for (MediaItem item : historyItems) {
                        String videoId = item != null ? item.getVideoId() : null;
                        if (videoId != null && com.liskovsoft.youtubeapi.music.YtMusicApi.getCachedInfo(videoId) == null && toClassify++ < 15) {
                            tasks.add(pool.submit(() -> com.liskovsoft.youtubeapi.music.YtMusicApi.getMusicInfo(videoId)));
                        }
                    }
                    for (java.util.concurrent.Future<?> task : tasks) {
                        try {
                            task.get(3, java.util.concurrent.TimeUnit.SECONDS);
                        } catch (Exception ignored) {
                        }
                    }
                    pool.shutdownNow();

                    java.util.Set<String> seen = new java.util.HashSet<>();
                    for (MediaItem item : historyItems) {
                        String videoId = item != null ? item.getVideoId() : null;
                        com.liskovsoft.youtubeapi.music.YtMusicApi.MusicInfo info = com.liskovsoft.youtubeapi.music.YtMusicApi.getCachedInfo(videoId);
                        if (info != null && info.isMusic && seen.add(videoId)) {
                            items.add(item);
                            if (items.size() > RELISTEN_MAX_ITEMS) {
                                break;
                            }
                        }
                    }
                }
            } catch (Exception e) {
                android.util.Log.w("YouTubeContentService", "Recently played music error: " + e.getMessage());
            }
        }

        if (!withHistory) {
            // YouTube Music knows the account: the user's real playlists ("Liked music" first, then "History")
            List<String[]> playlists = com.liskovsoft.youtubeapi.music.YtMusicApi.getLibraryPlaylists();
            if (!playlists.isEmpty()) {
                items.clear();
                boolean historyInserted = false;
                for (String[] playlist : playlists) {
                    String browseId = playlist[2];
                    items.add(com.liskovsoft.youtubeapi.service.data.YouTubeMediaItem.createPlaylistCard(playlist[0], playlist[1],
                            browseId.startsWith("VL") ? browseId.substring(2) : null, browseId,
                            "VLLM".equals(browseId) ? LIKED_MUSIC_IMAGE : playlist[3]));
                    if (!historyInserted && "VLLM".equals(browseId)) {
                        items.add(createMusicHistoryCard());
                        historyInserted = true;
                    }
                }
                if (!historyInserted) {
                    items.add(Math.min(1, items.size()), createMusicHistoryCard());
                }
            } else {
                items.add(createMusicHistoryCard());
            }
        }

        com.liskovsoft.youtubeapi.service.data.YouTubeMediaGroup group = new com.liskovsoft.youtubeapi.service.data.YouTubeMediaGroup(MediaGroup.TYPE_MUSIC);
        group.setTitle(withHistory ? (isFrench() ? "Réécouter" : "Listen again") : (isFrench() ? "Vos playlists" : "Your playlists"));
        group.setMediaItems(items);
        return group;
    }

    /**
     * Unified YouTube Music search rows (Songs, Artists, Albums, Playlists) for integration into SmartTube's native search.
     */
    public static List<MediaGroup> searchMusicGroups(String query, boolean musicFirst) {
        List<MediaGroup> groups = new ArrayList<>();
        if (query == null || query.trim().isEmpty()) {
            return groups;
        }
        List<com.liskovsoft.youtubeapi.music.YtMusicApi.MusicSearchItem> raw =
                com.liskovsoft.youtubeapi.music.YtMusicApi.searchMusic(query.trim(), com.liskovsoft.youtubeapi.music.YtMusicApi.SEARCH_ALL);
        if (raw == null || raw.isEmpty()) {
            return groups;
        }

        List<MediaItem> songs = new ArrayList<>();
        List<MediaItem> artists = new ArrayList<>();
        List<MediaItem> albums = new ArrayList<>();
        List<MediaItem> playlists = new ArrayList<>();

        for (com.liskovsoft.youtubeapi.music.YtMusicApi.MusicSearchItem item : raw) {
            if (item == null || item.title == null || item.title.isEmpty()) {
                continue;
            }
            switch (item.kind) {
                case com.liskovsoft.youtubeapi.music.YtMusicApi.MusicSearchItem.KIND_SONG:
                    if (item.videoId != null && !item.videoId.isEmpty()) {
                        String sub = item.artist != null && !item.artist.isEmpty() ? item.artist : item.subtitle;
                        songs.add(com.liskovsoft.youtubeapi.service.data.YouTubeMediaItem.createSongCard(
                                item.videoId, item.title, sub, item.artist, item.duration, item.thumbnailUrl));
                    }
                    break;
                case com.liskovsoft.youtubeapi.music.YtMusicApi.MusicSearchItem.KIND_ARTIST:
                    if (item.browseId != null && !item.browseId.isEmpty()) {
                        artists.add(com.liskovsoft.youtubeapi.service.data.YouTubeMediaItem.createArtistCard(
                                item.title, item.subtitle, item.browseId, item.thumbnailUrl));
                    }
                    break;
                case com.liskovsoft.youtubeapi.music.YtMusicApi.MusicSearchItem.KIND_ALBUM:
                    if ((item.browseId != null && !item.browseId.isEmpty())
                            || (item.playlistId != null && !item.playlistId.isEmpty())) {
                        String sub = item.artist != null && !item.artist.isEmpty() ? item.artist : item.subtitle;
                        albums.add(com.liskovsoft.youtubeapi.service.data.YouTubeMediaItem.createPlaylistCard(
                                item.title, sub, item.playlistId, item.browseId, item.thumbnailUrl));
                    }
                    break;
                case com.liskovsoft.youtubeapi.music.YtMusicApi.MusicSearchItem.KIND_PLAYLIST:
                    if ((item.browseId != null && !item.browseId.isEmpty())
                            || (item.playlistId != null && !item.playlistId.isEmpty())) {
                        String bid = item.browseId;
                        String pid = item.playlistId;
                        if (pid == null && bid != null && bid.startsWith("VL")) {
                            pid = bid.substring(2);
                        }
                        playlists.add(com.liskovsoft.youtubeapi.service.data.YouTubeMediaItem.createPlaylistCard(
                                item.title, item.subtitle, pid, bid, item.thumbnailUrl));
                    }
                    break;
                default:
                    break;
            }
        }

        boolean fr = isFrench();
        String prefix = musicFirst ? "" : "YouTube Music · ";
        if (!songs.isEmpty()) {
            com.liskovsoft.youtubeapi.service.data.YouTubeMediaGroup g =
                    new com.liskovsoft.youtubeapi.service.data.YouTubeMediaGroup(MediaGroup.TYPE_MUSIC);
            g.setTitle(prefix + (fr ? "Titres" : "Songs"));
            g.setMediaItems(songs);
            groups.add(g);
        }
        if (!artists.isEmpty()) {
            com.liskovsoft.youtubeapi.service.data.YouTubeMediaGroup g =
                    new com.liskovsoft.youtubeapi.service.data.YouTubeMediaGroup(MediaGroup.TYPE_MUSIC);
            g.setTitle(prefix + (fr ? "Artistes" : "Artists"));
            g.setMediaItems(artists);
            groups.add(g);
        }
        if (!albums.isEmpty()) {
            com.liskovsoft.youtubeapi.service.data.YouTubeMediaGroup g =
                    new com.liskovsoft.youtubeapi.service.data.YouTubeMediaGroup(MediaGroup.TYPE_MUSIC);
            g.setTitle(prefix + "Albums");
            g.setMediaItems(albums);
            groups.add(g);
        }
        if (!playlists.isEmpty()) {
            com.liskovsoft.youtubeapi.service.data.YouTubeMediaGroup g =
                    new com.liskovsoft.youtubeapi.service.data.YouTubeMediaGroup(MediaGroup.TYPE_MUSIC);
            g.setTitle(prefix + "Playlists");
            g.setMediaItems(playlists);
            groups.add(g);
        }
        return groups;
    }

    public interface GroupPageCallback {
        boolean onPage(List<MediaItem> pageItems, boolean isFirstPage, boolean hasMorePages);
    }

    /**
     * The user's liked music (YouTube API: knows the account even when YouTube Music doesn't)
     */
    public static MediaGroup getLikedMusicGroup() {
        return withAllPages(getBrowseService2().getLikedMusic());
    }

    public static void streamLikedMusicPages(GroupPageCallback callback) {
        streamGroupPages(getBrowseService2().getLikedMusic(), callback);
    }

    public static void streamPlaylistTracksPages(String playlistId, GroupPageCallback callback) {
        streamGroupPages(getBrowseService2().getPlaylistTracksAsMusicRow(playlistId, ""), callback);
    }

    public static MediaGroup getMusicHistoryFallbackGroup() {
        return getBrowseService2().getMusicTvGroup("FEmusic_last_played", "");
    }

    private static void streamGroupPages(MediaGroup firstGroup, GroupPageCallback callback) {
        if (callback == null || firstGroup == null || firstGroup.getMediaItems() == null) {
            return;
        }
        List<MediaItem> firstItems = firstGroup.getMediaItems();
        boolean hasNext = firstGroup.getNextPageKey() != null && !firstItems.isEmpty();
        if (!callback.onPage(firstItems, true, hasNext) || !hasNext) {
            return;
        }
        int total = firstItems.size();
        MediaGroup page = firstGroup;
        for (int i = 0; i < 20 && total < 1500; i++) {
            page = getBrowseService2().continueGroup(page);
            if (page == null || page.getMediaItems() == null || page.getMediaItems().isEmpty()) {
                callback.onPage(Collections.emptyList(), false, false);
                break;
            }
            List<MediaItem> batch = page.getMediaItems();
            total += batch.size();
            boolean more = page.getNextPageKey() != null && total < 1500 && i < 19;
            if (!callback.onPage(batch, false, more) || !more) {
                break;
            }
        }
    }

    /**
     * The group with its next pages appended (long playlists)
     */
    private static MediaGroup withAllPages(MediaGroup group) {
        if (group == null || group.getMediaItems() == null) {
            return group;
        }
        List<MediaItem> all = new ArrayList<>(group.getMediaItems());
        MediaGroup page = group;
        for (int i = 0; i < 20 && all.size() < 1000; i++) {
            page = getBrowseService2().continueGroup(page);
            if (page == null || page.getMediaItems() == null || page.getMediaItems().isEmpty()) {
                break;
            }
            all.addAll(page.getMediaItems());
        }
        com.liskovsoft.youtubeapi.service.data.YouTubeMediaGroup result = new com.liskovsoft.youtubeapi.service.data.YouTubeMediaGroup(MediaGroup.TYPE_MUSIC);
        result.setTitle(group.getTitle());
        result.setMediaItems(all);
        return result;
    }

    /**
     * A playlist's tracks through the TV sign-in (private playlists when YouTube Music doesn't know the account)
     */
    public static MediaGroup getPlaylistTracksGroup(String playlistId) {
        return withAllPages(getBrowseService2().getPlaylistTracksAsMusicRow(playlistId, ""));
    }
    private static volatile String sMusicMoodParams = null;
    private static volatile List<String[]> sMusicChips = null;

    public static void resetMusicState() {
        sMusicMoodParams = null;
        sMusicChips = null;
    }

    public static void setMusicMoodParams(String params) {
        sMusicMoodParams = params;
    }

    public static String getMusicMoodParams() {
        return sMusicMoodParams;
    }

    /**
     * YouTube Music home filters as returned by YouTube Music: {title, params}. Null until the home is loaded.
     */
    public static List<String[]> getMusicChips() {
        return sMusicChips;
    }

    @Override
    public Observable<List<MediaGroup>> getNewsObserve() {
        return RxHelper.create(emitter -> {
            checkSigned();

            emitGroups(emitter, getBrowseService2().getNews());
        });
    }

    @Override
    public Observable<List<MediaGroup>> getGamingObserve() {
        return RxHelper.create(emitter -> {
            checkSigned();

            emitGroups(emitter, getBrowseService2().getGaming());
        });
    }

    @Override
    public Observable<List<MediaGroup>> getChannelObserve(String channelId) {
        return getChannelObserve(channelId, null, null);
    }

    @Override
    public Observable<List<MediaGroup>> getChannelObserve(MediaItem item) {
        return getChannelObserve(item.getChannelId(), item.getTitle(), item.getParams());
    }

    private Observable<List<MediaGroup>> getChannelObserve(String channelId, String title, String params) {
        return RxHelper.create(emitter -> {
            checkSigned();

            String canonicalId = UtilsService.canonicalChannelId(channelId);

            // Special type of channel that could be found inside Music section (see Liked row More button)
            if (YouTubeHelper.isGridChannel(canonicalId)) {
                MediaGroup gridChannel = getBrowseService2().getGridChannel(canonicalId, params);

                if (gridChannel instanceof BaseMediaGroup && !gridChannel.isEmpty()) {
                    ((BaseMediaGroup) gridChannel).setTitle(title);
                    emitGroups(emitter, Collections.singletonList(gridChannel));
                } else {
                    kotlin.Pair<List<MediaGroup>, String> channel = getBrowseService2().getChannel(canonicalId, params);
                    emitGroups(emitter, channel);
                }
            } else {
                kotlin.Pair<List<MediaGroup>, String> channel = getBrowseService2().getChannel(canonicalId, params);
                emitGroups(emitter, channel);
            }
        });
    }

    @Nullable
    private List<MediaGroup> getChannelSortingOptions(String channelId) {
        checkSigned();

        return getBrowseService2().getChannelSortingOptions(channelId);
    }

    @Override
    public Observable<List<MediaGroup>> getChannelSortingOptionsObserve(String channelId) {
        return RxHelper.fromCallable(() -> getChannelSortingOptions(channelId));
    }

    @Override
    public Observable<List<MediaGroup>> getChannelSortingOptionsObserve(MediaItem item) {
        return item != null && item.getChannelId() != null ? getChannelSortingOptionsObserve(item.getChannelId()) : null;
    }

    @Override
    public MediaGroup getChannelSearch(String channelId, String query) {
        checkSigned();

        return getBrowseService2().getChannelSearch(channelId, query);
    }

    @Override
    public Observable<MediaGroup> getChannelSearchObserve(String channelId, String query) {
        return RxHelper.fromCallable(() -> getChannelSearch(channelId, query));
    }

    private void emitGroups(ObservableEmitter<List<MediaGroup>> emitter, kotlin.Pair<List<MediaGroup>, String> groupsAndKey) {
        emitGroupsPartial(emitter, groupsAndKey);

        emitter.onComplete();
    }

    private void emitGroupsPartial(ObservableEmitter<List<MediaGroup>> emitter, kotlin.Pair<List<MediaGroup>, String> groupsAndKey) {
        if (groupsAndKey == null) {
            Log.e(TAG, "emitGroupsPartial: groupsAndKey is null");
            return;
        }

        List<MediaGroup> groups = groupsAndKey.getFirst();
        String nextKey = groupsAndKey.getSecond();

        while (groups != null && !groups.isEmpty()) {
            emitGroupsPartial(emitter, groups);
            groupsAndKey = getBrowseService2().continueSectionList(nextKey, groups.get(0).getType());
            groups = groupsAndKey != null ? groupsAndKey.getFirst() : null;
            nextKey = groupsAndKey != null ? groupsAndKey.getSecond() : null;
        }
    }

    private void emitGroups(ObservableEmitter<List<MediaGroup>> emitter, List<MediaGroup> groups) {
        emitGroupsPartial(emitter, groups);

        emitter.onComplete();
    }

    private void emitGroupsPartial(ObservableEmitter<List<MediaGroup>> emitter, List<MediaGroup> groups) {
        if (groups == null || groups.isEmpty()) {
            Log.e(TAG, "emitGroupsPartial: groups are null or empty");
            return;
        }

        MediaGroup firstGroup = groups.get(0);
        Log.d(TAG, "emitGroupsPartial: begin emitting group of type %s...", firstGroup != null ? firstGroup.getType() : null);

        List<MediaGroup> collector = new ArrayList<>();

        for (MediaGroup group : groups) { // Preserve positions
            if (group == null) {
                continue;
            }

            if (group.isEmpty()) { // Contains Chips (nested sections)?
                if (!collector.isEmpty()) {
                    emitter.onNext(collector);
                    collector = new ArrayList<>();
                }

                List<MediaGroup> sections = getBrowseService2().continueEmptyGroup(group);

                if (sections != null) {
                    emitter.onNext(sections);
                }
            } else {
                collector.add(group);
            }
        }

        if (!collector.isEmpty()) {
            emitter.onNext(collector);
        }
    }

    private void emitGroup(ObservableEmitter<MediaGroup> emitter, MediaGroup group) {
        emitGroupPartial(emitter, group);

        emitter.onComplete();
    }

    private void emitGroupPartial(ObservableEmitter<MediaGroup> emitter, MediaGroup group) {
        if (group == null) {
            Log.e(TAG, "emitGroupPartial: group is null");
            return;
        }

        Log.d(TAG, "emitGroupPartial: begin emitting group of type %s...", group.getType());

        emitter.onNext(group);
    }

    @Override
    public MediaGroup continueGroup(MediaGroup mediaGroup) {
        MediaGroup result = continueGroupChecked(mediaGroup);

        if (result == null) {
            return null;
        }

        if (result.isEmpty()) {
            // All contents has been filtered (e.g. shorts)
            return continueGroupChecked(result);
        }

        return result;
    }

    private MediaGroup continueGroupChecked(MediaGroup mediaGroup) {
        MediaGroup result = continueGroupInt(mediaGroup);

        if (result == null) {
            return null;
        }

        if (Helpers.equals(mediaGroup.getMediaItems(), result.getMediaItems()) &&
                Helpers.equals(mediaGroup.getNextPageKey(), result.getNextPageKey())) {
            // Result group is duplicate of the original. Seems that we've reached the end before. Skipping...
            return null;
        }

        return result;
    }

    private MediaGroup continueGroupInt(MediaGroup mediaGroup) {
        if (mediaGroup == null) {
            return null;
        }

        checkSigned();

        Log.d(TAG, "Continue group " + mediaGroup.getTitle() + "...");

        if (mediaGroup instanceof SuggestionsGroup) {
            return getWatchNextService().continueGroup(mediaGroup);
        }

        if (mediaGroup instanceof SearchSectionMediaGroup || mediaGroup instanceof SearchContinuationMediaGroup) {
            return getSearchService2().continueSearch(mediaGroup.getNextPageKey());
        }

        if (mediaGroup instanceof BaseMediaGroup) {
            MediaGroup group = null;

            // Fix channels with multiple empty groups (e.g. https://www.youtube.com/@RuhiCenetMedya/videos)
            for (int i = 0; i < 3; i++) {
                group = getBrowseService2().continueGroup(group == null ? mediaGroup : group);

                if (group == null || !group.isEmpty()) {
                    break;
                }
            }

            return group;
        }

        String nextKey = YouTubeHelper.extractNextKey(mediaGroup);

        switch (mediaGroup.getType()) {
            case MediaGroup.TYPE_SEARCH:
                return YouTubeMediaGroup.from(
                        getSearchService().continueSearch(nextKey),
                        mediaGroup);
            case MediaGroup.TYPE_HISTORY:
            case MediaGroup.TYPE_SUBSCRIPTIONS:
            case MediaGroup.TYPE_USER_PLAYLISTS:
            case MediaGroup.TYPE_CHANNEL_UPLOADS:
            case MediaGroup.TYPE_UNDEFINED:
                return YouTubeMediaGroup.from(
                        getBrowseService().continueGridTab(nextKey),
                        mediaGroup
                );
            default:
                return YouTubeMediaGroup.from(
                        getBrowseService().continueSection(nextKey),
                        mediaGroup
                );
        }
    }

    @Override
    public Observable<MediaGroup> continueGroupObserve(MediaGroup mediaGroup) {
        return RxHelper.fromCallable(() -> continueGroup(mediaGroup));
    }

    private void checkSigned() {
        getSignInService().checkAuth();
    }

    @Override
    public Observable<List<MediaGroup>> getPlaylistRowsObserve() {
        return RxHelper.create(emitter -> {
            checkSigned();

            MediaGroup playlists = getPlaylists();

            if (playlists != null && playlists.getMediaItems() != null) {
                for (MediaItem playlist : playlists.getMediaItems()) {
                    kotlin.Pair<List<MediaGroup>, String> content = getBrowseService2().getChannel(playlist.getChannelId(), playlist.getParams());
                    if (content != null && content.getFirst() != null) {
                        MediaGroup mediaGroup = content.getFirst().get(0);
                        if (mediaGroup instanceof BaseMediaGroup) {
                            ((BaseMediaGroup) mediaGroup).setTitle(playlist.getTitle());
                        }
                        emitter.onNext(content.getFirst());
                    }
                }
                emitter.onComplete();
            } else {
                RxHelper.onError(emitter, "getPlaylistsRowObserve: the content is null");
            }
        });
    }

    @Override
    public Observable<MediaGroup> getPlaylistsObserve() {
        return RxHelper.fromCallable(this::getPlaylists);
    }

    private MediaGroup getPlaylists() {
        checkSigned();

        return getBrowseService2().getMyPlaylists();
    }

    @Override
    public void enableHistory(boolean enable) {
        if (enable) {
            getActionsService().resumeWatchHistory();
        } else {
            getActionsService().pauseWatchHistory();
        }
    }

    @Override
    public void clearHistory() {
        getActionsService().clearWatchHistory();
    }

    @Override
    public void clearSearchHistory() {
        getActionsService().clearSearchHistory();
        getSearchService2().clearSearchHistory();
    }

    @Override
    public void removeSearchTag(String tag) {
        getSearchService2().removeTag(tag);
    }

    @NonNull
    private static YouTubeSignInService getSignInService() {
        return YouTubeSignInService.instance();
    }

    @NonNull
    private static ActionsService getActionsService() {
        return ActionsServiceWrapper.instance();
    }

    @NonNull
    private static SearchService getSearchService() {
        return SearchServiceWrapper.instance();
    }

    @NonNull
    private static SearchService2 getSearchService2() {
        return SearchService2Wrapper.INSTANCE;
    }

    @NonNull
    private static BrowseService getBrowseService() {
        return BrowseService.instance();
    }

    @NonNull
    private static BrowseService2 getBrowseService2() {
        return BrowseService2Wrapper.INSTANCE;
    }

    @NonNull
    private static WatchNextService getWatchNextService() {
        return WatchNextServiceWrapper.INSTANCE;
    }

    @Nullable
    private static MediaServiceData getMediaServiceData() {
        return MediaServiceData.instance();
    }
}
