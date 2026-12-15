package com.liskovsoft.youtubeapi.music;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.Nullable;

import com.liskovsoft.googlecommon.common.locale.LocaleManager;
import com.liskovsoft.sharedutils.okhttp.OkHttpManager;
import com.liskovsoft.sharedutils.prefs.GlobalPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Small YouTube Music (music.youtube.com) client.<br/>
 * Tells what a video really is (song, official video, user video, not music), finds the song version of
 * an official video, and reads the queue, the lyrics and the album/playlist pages.<br/>
 * All calls are blocking: run them off the main thread.
 */
public final class YtMusicApi {
    private static final String TAG = "YtMusicApi";
    private static final String MUSIC_API = "https://music.youtube.com/youtubei/v1/";
    private static final String WEB_API = "https://www.youtube.com/youtubei/v1/";
    private static final String WEB_REMIX_VERSION = "1.20251015.03.00";
    private static final String WEB_VERSION = "2.20251015.01.00";
    private static final String ANDROID_MUSIC_VERSION = "8.25.52";
    private static final String USER_AGENT_WEB = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36";
    private static final String USER_AGENT_ANDROID_MUSIC = "com.google.android.apps.youtube.music/8.25.52 (Linux; U; Android 14; Pixel 8) gzip";
    /**
     * YouTube Music search filters (official WEB_REMIX base64 filter params)
     */
    public static final int SEARCH_ALL = 0;
    public static final int SEARCH_SONGS = 1;
    public static final int SEARCH_VIDEOS = 2;
    public static final int SEARCH_ALBUMS = 3;
    public static final int SEARCH_ARTISTS = 4;
    public static final int SEARCH_PLAYLISTS = 5;

    private static final String SONGS_FILTER = "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D";
    private static final String VIDEOS_FILTER = "EgWKAQIQAWoKEAkQBRAKEAMQBA%3D%3D";
    private static final String ALBUMS_FILTER = "EgWKAQIYAWoKEAkQBRAKEAMQBA%3D%3D";
    private static final String ARTISTS_FILTER = "EgWKAQIgAWoKEAkQBRAKEAMQBA%3D%3D";
    private static final String PLAYLISTS_FILTER = "EgeKAQQoAEABagoQAxAEEAkQBRAK";
    private static final MediaType JSON = MediaType.parse("application/json");
    private static final String PREFS_NAME = "ytmusic_info";
    private static final int PREFS_MAX_ENTRIES = 2000;
    private static final String CPN_ALPHABET = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_";
    private static final long FRESH_TRACKING_TTL_MS = 2 * 60_000L;
    private static final long PLAYBACK_SESSION_TTL_MS = 25 * 60_000L;

    public static final String TYPE_SONG = "ATV";
    public static final String TYPE_OFFICIAL_VIDEO = "OMV";
    public static final String TYPE_OFFICIAL_SOURCE = "OFFICIAL_SOURCE_MUSIC";
    public static final String TYPE_USER_VIDEO = "UGC";
    public static final String TYPE_PODCAST = "PODCAST_EPISODE";

    private static final Map<String, MusicInfo> sCache = new ConcurrentHashMap<>();
    private static final Object sPlaybackLock = new Object();
    private static final java.security.SecureRandom sRandom = new java.security.SecureRandom();
    private static final Map<String, FreshTracking> sFreshTracking = new java.util.LinkedHashMap<String, FreshTracking>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, FreshTracking> eldest) {
            return size() > 32;
        }
    };
    private static MusicPlaybackSession sCurrentPlayback;

    private YtMusicApi() {
    }

    // region Data

    public static final class MusicInfo {
        public final String videoId;
        /**
         * ATV, OMV, UGC, OFFICIAL_SOURCE_MUSIC, PODCAST_EPISODE or null (not music)
         */
        public String type;
        public String category;
        public boolean isMusic;
        public String title;
        public String artist;
        public long durationSec;
        public String thumbnailUrl;
        /**
         * Song version of an official video (null if none)
         */
        public String audioVideoId;
        public long audioDurationSec;
        public String audioThumbnailUrl;
        public String album;
        public String albumBrowseId;
        public String artistBrowseId;
        public String lyricsBrowseId;
        public boolean nextLoaded;
        /**
         * Restored from legacy disk cache: only the type is known
         */
        public boolean partial;
        public boolean categoryPending;

        MusicInfo(String videoId) {
            this.videoId = videoId;
        }

        public boolean isSong() {
            return TYPE_SONG.equals(type);
        }

        public boolean isOfficialVideo() {
            return TYPE_OFFICIAL_VIDEO.equals(type) || TYPE_OFFICIAL_SOURCE.equals(type);
        }

        public boolean hasAudioVersion() {
            return audioVideoId != null && !audioVideoId.isEmpty();
        }
    }

    public static final class MusicTrack {
        public String videoId;
        public String title;
        public String artist;
        public String album;
        public String artistBrowseId;
        public String albumBrowseId;
        public String duration;
        public String plays;
        public String index;
        public String thumbnailUrl;
        public String type;
        /**
         * Liked by the user (YouTube Music account)
         */
        public boolean liked;
    }

    public static final class QueuePage {
        public final List<MusicTrack> tracks = new ArrayList<>();
        public String continuation;
        public String playlistId;
    }

    public static final class ArtistItem {
        public String title;
        public String subtitle;
        public String browseId;
        public String videoId;
        public String playlistId;
        public String thumbnailUrl;
        public String pageType;
    }

    public static final class ArtistShelf {
        public String title;
        public String browseId;
        public final List<ArtistItem> items = new ArrayList<>();
    }

    public static final class ArtistPage {
        public String browseId;
        public String name;
        public String description;
        public String subscribersText;
        public String monthlyAudience;
        public String bannerUrl;
        public String avatarUrl;
        public String radioPlaylistId;
        public String radioVideoId;
        public String shufflePlaylistId;
        public String shuffleVideoId;
        public boolean subscribed;
        public String subscribeChannelId;
        public String topSongsBrowseId;
        public final List<MusicTrack> topSongs = new ArrayList<>();
        public final List<ArtistShelf> shelves = new ArrayList<>();
    }

    public static final class MusicSearchItem {
        public static final int KIND_SONG = 0;
        public static final int KIND_VIDEO = 1;
        public static final int KIND_ALBUM = 2;
        public static final int KIND_ARTIST = 3;
        public static final int KIND_PLAYLIST = 4;

        public int kind;
        public String videoId;
        public String browseId;
        public String playlistId;
        public String title;
        public String subtitle;
        public String artist;
        public String album;
        public String duration;
        public String thumbnailUrl;
        public String artistBrowseId;
        public String albumBrowseId;
    }

    public static final class MusicCollection {
        public String browseId;
        public String playlistId;
        public String title;
        public String artist;
        public String subtitle;
        public String secondSubtitle;
        public String description;
        public String thumbnailUrl;
        public final List<MusicTrack> tracks = new ArrayList<>();
    }

    public static final class YtLyrics {
        public boolean synced;
        public final List<Long> timesMs = new ArrayList<>();
        public final List<Long> endTimesMs = new ArrayList<>();
        public final List<String> lines = new ArrayList<>();
        public String source;
    }

    // endregion

    // region Music info

    /**
     * Cached info only (no network)
     */
    @Nullable
    public static MusicInfo getCachedInfo(String videoId) {
        if (videoId == null) {
            return null;
        }
        MusicInfo info = sCache.get(videoId);
        if (info == null) {
            info = restoreInfo(videoId);
            if (info != null) {
                sCache.put(videoId, info);
            }
        }
        return info;
    }

    /**
     * Full info: type, clean title/artist, song version of an official video.<br/>
     * Returns null on network error (caller should fall back).
     */
    @Nullable
    public static MusicInfo getMusicInfo(String videoId) {
        return getMusicInfo(videoId, true);
    }

    /**
     * Startup-optimized variant: detects songs (ATV) and official clips (OMV + audio version) immediately,
     * without blocking normal UGC videos on a second sequential player request.
     */
    @Nullable
    public static MusicInfo getMusicInfoFast(String videoId) {
        return getMusicInfo(videoId, false);
    }

    @Nullable
    private static MusicInfo getMusicInfo(String videoId, boolean resolveUgcCategoryNow) {
        if (videoId == null || videoId.isEmpty()) {
            return null;
        }

        MusicInfo cached = getCachedInfo(videoId);
        if (cached != null && !cached.partial) {
            if (resolveUgcCategoryNow && cached.categoryPending) {
                resolveUgcCategoryIfNeeded(videoId);
            }
            return cached;
        }

        String activeSlotBefore = YtMusicAuth.getActiveSessionKey();
        JSONObject player = post(MUSIC_API + "player", webRemixBody().put2("videoId", videoId).json, false);
        if (player == null) {
            return cached;
        }
        if (activeSlotBefore != null && activeSlotBefore.equals(YtMusicAuth.getActiveSessionKey())) {
            cacheFreshTracking(activeSlotBefore, videoId, player);
        }

        MusicInfo info = new MusicInfo(videoId);
        JSONObject details = player.optJSONObject("videoDetails");
        if (details != null) {
            String rawType = details.optString("musicVideoType", null);
            info.type = rawType != null ? rawType.replace("MUSIC_VIDEO_TYPE_", "") : null;
            info.title = details.optString("title", null);
            info.artist = details.optString("author", null);
            String chId = details.optString("channelId", null);
            if (chId != null && chId.startsWith("UC")) {
                info.artistBrowseId = chId;
            }
            info.durationSec = parseLong(details.optString("lengthSeconds", "0"));
            info.thumbnailUrl = lastThumbnail(details.optJSONObject("thumbnail"));
        }

        if (TYPE_USER_VIDEO.equals(info.type)) {
            if (resolveUgcCategoryNow) {
                // YouTube Music labels many non music videos as UGC. Keep only the ones the uploader filed as Music.
                info.category = getCategory(videoId);
                info.isMusic = "Music".equalsIgnoreCase(info.category);
            } else {
                info.categoryPending = true;
            }
        } else {
            info.isMusic = TYPE_SONG.equals(info.type) || TYPE_OFFICIAL_VIDEO.equals(info.type) || TYPE_OFFICIAL_SOURCE.equals(info.type);
        }

        if (info.isOfficialVideo()) {
            findAudioVersion(info);
        }

        sCache.put(videoId, info);
        persistInfo(info);
        Log.i(TAG, String.format("Music info %s: type=%s, music=%s, pendingCat=%s, title=%s, artist=%s, audio=%s",
                videoId, info.type, info.isMusic, info.categoryPending, info.title, info.artist, info.audioVideoId));

        return info;
    }

    public static boolean applyKnownCategory(String videoId, @Nullable String category) {
        if (videoId == null || category == null || category.isEmpty()) {
            return false;
        }
        MusicInfo info = getCachedInfo(videoId);
        if (info == null || !TYPE_USER_VIDEO.equals(info.type)) {
            return info != null && info.isMusic;
        }
        info.category = category;
        info.isMusic = "Music".equalsIgnoreCase(category);
        info.categoryPending = false;
        persistInfo(info);
        return info.isMusic;
    }

    public static boolean resolveUgcCategoryIfNeeded(String videoId) {
        if (videoId == null) {
            return false;
        }
        MusicInfo info = getCachedInfo(videoId);
        if (info == null || !TYPE_USER_VIDEO.equals(info.type) || !info.categoryPending) {
            return info != null && info.isMusic;
        }
        String category = getCategory(videoId);
        info.category = category;
        info.isMusic = "Music".equalsIgnoreCase(category);
        info.categoryPending = false;
        persistInfo(info);
        return info.isMusic;
    }

    /**
     * Album and lyrics id (YouTube Music "next"). Fills the info in place.
     */
    public static void loadNextInfo(MusicInfo info) {
        if (info == null || info.nextLoaded) {
            return;
        }

        String playedId = info.hasAudioVersion() ? info.audioVideoId : info.videoId;
        JSONObject next = post(MUSIC_API + "next", webRemixBody().put2("videoId", playedId).json, false);
        if (next == null) {
            return;
        }

        info.nextLoaded = true;

        JSONArray tabs = path(next, "contents", "singleColumnMusicWatchNextResultsRenderer", "tabbedRenderer",
                "watchNextTabbedResultsRenderer").optJSONArray("tabs");
        if (tabs != null) {
            for (int i = 0; i < tabs.length(); i++) {
                JSONObject tab = tabs.optJSONObject(i).optJSONObject("tabRenderer");
                String browseId = tab != null ? path(tab, "endpoint", "browseEndpoint").optString("browseId", "") : "";
                if (browseId.startsWith("MPLY")) {
                    info.lyricsBrowseId = browseId;
                }
            }
        }

        List<MusicTrack> queue = parseQueue(next);
        for (MusicTrack track : queue) {
            if (playedId.equals(track.videoId)) {
                if (track.album != null) {
                    info.album = track.album;
                }
                if (track.artistBrowseId != null && !track.artistBrowseId.isEmpty()) {
                    info.artistBrowseId = track.artistBrowseId;
                }
                if (track.albumBrowseId != null && !track.albumBrowseId.isEmpty()) {
                    info.albumBrowseId = track.albumBrowseId;
                }
                break;
            }
        }

        String json = next.toString();
        int albumPos = json.indexOf("\"browseId\":\"MPREb_");
        if (albumPos > 0) {
            int start = albumPos + "\"browseId\":\"".length();
            int end = json.indexOf('"', start);
            if (end > start) {
                info.albumBrowseId = json.substring(start, end);
            }
        }
    }

    private static void findAudioVersion(MusicInfo info) {
        if (info.title == null || info.artist == null) {
            return;
        }

        String cleanTitle = cleanTitle(info.title, info.artist);
        String query = info.artist + " " + cleanTitle;
        JSONObject search = post(MUSIC_API + "search",
                webRemixBody().put2("query", query).put2("params", SONGS_FILTER).json, false);
        if (search == null) {
            return;
        }

        List<MusicTrack> songs = new ArrayList<>();
        collectResponsiveItems(search, songs, 10);

        String normTitle = normalize(cleanTitle);
        String normArtist = normalize(cleanArtist(info.artist));

        for (MusicTrack song : songs) {
            if (song.videoId == null || song.videoId.equals(info.videoId)) {
                continue;
            }
            String songTitle = normalize(cleanTitle(song.title, song.artist));
            String songArtist = normalize(song.artist);
            boolean titleOk = !songTitle.isEmpty() && (songTitle.equals(normTitle)
                    || (songTitle.length() >= 4 && normTitle.contains(songTitle))
                    || (normTitle.length() >= 4 && songTitle.contains(normTitle)));
            boolean artistOk = !songArtist.isEmpty() && !normArtist.isEmpty()
                    && (songArtist.contains(normArtist) || normArtist.contains(songArtist));
            if (titleOk && artistOk) {
                info.audioVideoId = song.videoId;
                info.audioDurationSec = parseDurationSec(song.duration);
                info.audioThumbnailUrl = song.thumbnailUrl;
                if (song.album != null) {
                    info.album = song.album;
                }
                return;
            }
        }
    }

    @Nullable
    private static String getCategory(String videoId) {
        JSONObject body = new JsonBuilder().put2("context", new JsonBuilder()
                .put2("client", new JsonBuilder()
                        .put2("clientName", "WEB")
                        .put2("clientVersion", WEB_VERSION)
                        .put2("hl", "en").json).json)
                .put2("videoId", videoId).json;
        JSONObject player = post(WEB_API + "player", body, false);
        return player != null ? path(player, "microformat", "playerMicroformatRenderer").optString("category", null) : null;
    }

    // endregion

    // region Queue, lyrics, collections

    /**
     * YouTube Music queue ("Up next"): the playlist when known, else the song radio
     */
    public static List<MusicTrack> getQueue(String videoId, @Nullable String playlistId) {
        QueuePage page = getQueuePage(videoId, playlistId);
        return page != null ? page.tracks : Collections.emptyList();
    }

    /**
     * Full YouTube Music queue page with continuation token for infinite radio / >25-track playlists.
     */
    @Nullable
    public static QueuePage getQueuePage(String videoId, @Nullable String playlistId) {
        if (videoId == null) {
            return null;
        }
        String listId = playlistId != null && !playlistId.isEmpty() ? playlistId : "RDAMVM" + videoId;
        JSONObject next = post(MUSIC_API + "next", webRemixBody()
                .put2("videoId", videoId).put2("playlistId", listId).put2("isAudioOnly", true).json, false);
        if (next == null) {
            return null;
        }
        QueuePage page = new QueuePage();
        page.playlistId = listId;
        page.tracks.addAll(parseQueue(next));
        page.continuation = findQueueContinuation(next);
        return page;
    }

    /**
     * Loads the next page of a YouTube Music queue using its continuation token.
     */
    @Nullable
    public static QueuePage getQueueContinuation(String continuation) {
        if (continuation == null || continuation.isEmpty()) {
            return null;
        }
        JSONObject next = post(MUSIC_API + "next", webRemixBody()
                .put2("continuation", continuation).put2("isAudioOnly", true).json, false);
        if (next == null) {
            return null;
        }
        QueuePage page = new QueuePage();
        page.tracks.addAll(parseQueue(next));
        page.continuation = findQueueContinuation(next);
        return page;
    }

    @Nullable
    private static String findQueueContinuation(JSONObject next) {
        JSONObject panel = findFirst(next, "playlistPanelRenderer");
        if (panel == null) {
            panel = findFirst(next, "playlistPanelContinuation");
        }
        if (panel != null) {
            JSONArray conts = panel.optJSONArray("continuations");
            if (conts != null) {
                for (int i = 0; i < conts.length(); i++) {
                    JSONObject c = conts.optJSONObject(i);
                    if (c == null) continue;
                    String tok = path(c, "nextRadioContinuationData").optString("continuation", null);
                    if (tok == null) tok = path(c, "nextContinuationData").optString("continuation", null);
                    if (tok != null && !tok.isEmpty()) {
                        return tok;
                    }
                }
            }
        }
        return findContinuation(next);
    }

    /**
     * YouTube Music lyrics: synced (ANDROID_MUSIC mobile client) or plain text
     */
    @Nullable
    public static YtLyrics getLyrics(String lyricsBrowseId) {
        if (lyricsBrowseId == null) {
            return null;
        }

        // Synced lyrics: ANDROID_MUSIC returns timedLyricsData (with start & end ms) OR plain shelf in 1 call
        JSONObject androidBody = new JsonBuilder().put2("context", new JsonBuilder()
                .put2("client", new JsonBuilder()
                        .put2("clientName", "ANDROID_MUSIC")
                        .put2("clientVersion", ANDROID_MUSIC_VERSION)
                        .put2("deviceMake", "Google")
                        .put2("deviceModel", "Pixel 8")
                        .put2("osName", "Android")
                        .put2("osVersion", "14")
                        .put2("androidSdkVersion", 34)
                        .put2("hl", getLanguage())
                        .put2("gl", getCountry()).json).json)
                .put2("browseId", lyricsBrowseId).json;
        JSONObject timed = post(MUSIC_API + "browse", androidBody, true);
        if (timed != null) {
            YtLyrics result = new YtLyrics();
            collectTimedLyrics(timed, result);
            if (!result.lines.isEmpty() && result.timesMs.size() == result.lines.size()) {
                result.synced = true;
                if (result.source == null || result.source.isEmpty()) {
                    result.source = "YouTube Music";
                }
                return result;
            }
            YtLyrics plainFromMobile = extractPlainLyrics(timed);
            if (plainFromMobile != null) {
                return plainFromMobile;
            }
        }

        JSONObject plain = post(MUSIC_API + "browse", webRemixBody().put2("browseId", lyricsBrowseId).json, false);
        return plain != null ? extractPlainLyrics(plain) : null;
    }

    @Nullable
    private static YtLyrics extractPlainLyrics(JSONObject root) {
        JSONObject shelf = findFirst(root, "musicDescriptionShelfRenderer");
        if (shelf == null) {
            return null;
        }
        String text = runs(shelf.optJSONObject("description"));
        if (text.trim().isEmpty()) {
            return null;
        }
        YtLyrics result = new YtLyrics();
        for (String line : text.split("\\r?\\n")) {
            result.lines.add(line.trim());
        }
        String footer = runs(shelf.optJSONObject("footer"));
        result.source = !footer.isEmpty() ? footer : "YouTube Music";
        return result;
    }

    public interface CollectionCallback {
        boolean onInitialPage(MusicCollection collection, boolean hasMorePages);

        boolean onNextPage(List<MusicTrack> newTracks, boolean hasMorePages);
    }

    /**
     * Album (MPREb_...), playlist (VL... or a bare playlist id), mix page, or history (FEmusic_history)
     */
    @Nullable
    public static MusicCollection getCollection(String browseIdOrPlaylistId) {
        final MusicCollection[] holder = new MusicCollection[1];
        loadCollectionProgressive(browseIdOrPlaylistId, new CollectionCallback() {
            @Override
            public boolean onInitialPage(MusicCollection collection, boolean hasMorePages) {
                holder[0] = collection;
                return true;
            }

            @Override
            public boolean onNextPage(List<MusicTrack> newTracks, boolean hasMorePages) {
                if (holder[0] != null) {
                    holder[0].tracks.addAll(newTracks);
                }
                return true;
            }
        });
        return holder[0];
    }

    /**
     * Streams the header + first ~100 tracks immediately, then streams continuation pages one by one
     * until finished or cancelled by {@code callback} returning {@code false}.
     */
    public static void loadCollectionProgressive(String browseIdOrPlaylistId, CollectionCallback callback) {
        if (browseIdOrPlaylistId == null || browseIdOrPlaylistId.isEmpty() || callback == null) {
            return;
        }
        String browseId = browseIdOrPlaylistId;
        if (!browseId.startsWith("MPREb_") && !browseId.startsWith("VL")
                && !browseId.startsWith("UC") && !browseId.startsWith("FE")) {
            browseId = "VL" + browseId;
        }
        boolean isHistory = browseId.startsWith("FE");

        JSONObject browse = post(MUSIC_API + "browse", webRemixBody().put2("browseId", browseId).json, false);
        if (browse == null) {
            Log.w(TAG, "Collection " + browseId + ": no answer");
            return;
        }

        MusicCollection result = new MusicCollection();
        result.browseId = browseId;

        JSONObject header = findFirst(browse, "musicResponsiveHeaderRenderer");
        if (header == null) {
            header = findFirst(browse, "musicDetailHeaderRenderer");
        }
        if (header == null) {
            header = findFirst(browse, "musicEditablePlaylistDetailHeaderRenderer");
        }
        if (header != null) {
            result.title = runs(header.optJSONObject("title"));
            result.artist = runs(header.optJSONObject("straplineTextOne"));
            result.subtitle = runs(header.optJSONObject("subtitle"));
            result.secondSubtitle = runs(header.optJSONObject("secondSubtitle"));
            JSONObject descShelf = findFirst(header, "musicDescriptionShelfRenderer");
            result.description = descShelf != null ? runs(descShelf.optJSONObject("description")) : runs(header.optJSONObject("description"));
            JSONObject thumb = findFirst(header, "musicThumbnailRenderer");
            result.thumbnailUrl = thumb != null ? lastThumbnail(thumb.optJSONObject("thumbnail")) : null;
            String headerJson = header.toString();
            result.playlistId = extractValue(headerJson, "\"playlistId\":\"");
        }

        if (result.playlistId == null && browseId.startsWith("VL")) {
            result.playlistId = browseId.substring(2);
        }

        int maxTracks = 1500;
        HashSet<String> seenIds = isHistory ? new HashSet<String>() : null;
        List<MusicTrack> firstRaw = new ArrayList<>();
        collectResponsiveItems(browse, firstRaw, maxTracks);
        appendFilteredTracks(firstRaw, result.tracks, seenIds, maxTracks);

        if (result.thumbnailUrl == null && !result.tracks.isEmpty() && !isHistory && !"VLLM".equals(browseId)) {
            result.thumbnailUrl = result.tracks.get(0).thumbnailUrl;
        }

        String token = result.tracks.size() < maxTracks ? findContinuation(browse) : null;
        if (!callback.onInitialPage(result, token != null)) {
            return;
        }

        int totalCount = result.tracks.size();
        for (int page = 0; token != null && page < 20 && totalCount < maxTracks; page++) {
            JSONObject next = post(MUSIC_API + "browse", webRemixBody().put2("continuation", token).json, false);
            if (next == null) {
                callback.onNextPage(Collections.emptyList(), false);
                break;
            }
            List<MusicTrack> rawBatch = new ArrayList<>();
            collectResponsiveItems(next, rawBatch, maxTracks - totalCount);
            List<MusicTrack> batch = new ArrayList<>();
            appendFilteredTracks(rawBatch, batch, seenIds, maxTracks - totalCount);
            if (batch.isEmpty() && rawBatch.isEmpty()) {
                callback.onNextPage(Collections.emptyList(), false);
                break;
            }
            totalCount += batch.size();
            token = totalCount < maxTracks ? findContinuation(next) : null;
            if (!callback.onNextPage(batch, token != null)) {
                break;
            }
        }
        Log.i(TAG, "Collection " + browseId + ": header=" + (result.title != null) + ", tracks=" + totalCount);
    }

    private static void appendFilteredTracks(List<MusicTrack> src, List<MusicTrack> dst,
                                             @Nullable java.util.Set<String> seenIds, int maxToAdd) {
        int added = 0;
        for (MusicTrack track : src) {
            if (added >= maxToAdd) {
                break;
            }
            if (track == null || track.videoId == null) {
                continue;
            }
            if (seenIds != null && !seenIds.add(track.videoId)) {
                continue;
            }
            dst.add(track);
            added++;
        }
    }

    /**
     * The user's YouTube Music playlists ("Liked music" first), paginated across all pages. Needs the account.
     */
    public static List<String[]> getLibraryPlaylists() {
        return getLibraryTwoRowBrowse("FEmusic_liked_playlists", false, 6);
    }

    /**
     * The user's saved YouTube Music albums, as {title, subtitle, browseId (MPREb_...), thumbnail}.
     */
    public static List<String[]> getLibraryAlbums() {
        return getLibraryTwoRowBrowse("FEmusic_liked_albums", false, 4);
    }

    /**
     * The user's followed/library YouTube Music artists, as {name, subtitle, browseId (UC...), thumbnail}.
     */
    public static List<String[]> getLibraryArtists() {
        List<String[]> result = new ArrayList<>();
        if (!YtMusicAuth.isSignedIn()) {
            return result;
        }
        java.util.Set<String> seen = new HashSet<>();
        String[] browseIds = new String[] {"FEmusic_library_corpus_track_artists", "FEmusic_library_corpus_artists"};
        for (String browseId : browseIds) {
            JSONObject browse = post(MUSIC_API + "browse", webRemixBody().put2("browseId", browseId).json, false);
            if (browse == null) {
                continue;
            }
            collectArtistRows(browse, result, seen);
            String token = findContinuation(browse);
            for (int p = 0; token != null && p < 3 && result.size() < 80; p++) {
                JSONObject next = post(MUSIC_API + "browse", webRemixBody().put2("continuation", token).json, false);
                if (next == null) break;
                int before = result.size();
                collectArtistRows(next, result, seen);
                if (result.size() == before) break;
                token = findContinuation(next);
            }
            if (!result.isEmpty()) {
                break;
            }
        }
        return result;
    }

    private static List<String[]> getLibraryTwoRowBrowse(String browseId, boolean includeArtists, int maxPages) {
        List<String[]> result = new ArrayList<>();
        if (!YtMusicAuth.isSignedIn()) {
            return result;
        }
        java.util.Set<String> seen = new HashSet<>();
        JSONObject browse = post(MUSIC_API + "browse", webRemixBody().put2("browseId", browseId).json, false);
        if (browse == null) {
            return result;
        }
        collectTwoRowItemsDedup(browse, result, seen, includeArtists);
        String token = findContinuation(browse);
        for (int p = 0; token != null && p < maxPages && result.size() < 200; p++) {
            JSONObject next = post(MUSIC_API + "browse", webRemixBody().put2("continuation", token).json, false);
            if (next == null) break;
            int before = result.size();
            collectTwoRowItemsDedup(next, result, seen, includeArtists);
            if (result.size() == before) break;
            token = findContinuation(next);
        }
        return result;
    }

    private static void collectTwoRowItemsDedup(Object node, List<String[]> out, java.util.Set<String> seen, boolean includeArtists) {
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            JSONObject item = obj.optJSONObject("musicTwoRowItemRenderer");
            if (item != null) {
                String browseId = path(item, "navigationEndpoint", "browseEndpoint").optString("browseId", null);
                String pageType = path(item, "navigationEndpoint", "browseEndpoint", "browseEndpointContextSupportedConfigs",
                        "browseEndpointContextMusicConfig").optString("pageType", "");
                JSONObject thumb = findFirst(item, "musicThumbnailRenderer");
                String thumbnail = thumb != null ? lastThumbnail(thumb.optJSONObject("thumbnail")) : null;
                String title = runs(item.optJSONObject("title"));
                boolean isCollection = browseId != null && (browseId.startsWith("VL") || browseId.startsWith("MPREb_"))
                        && !browseId.startsWith("VLRD")
                        && !pageType.contains("ARTIST") && !pageType.contains("PODCAST") && !pageType.contains("USER_CHANNEL");
                boolean isArtist = includeArtists && browseId != null && browseId.startsWith("UC");
                if ((isCollection || isArtist) && seen.add(browseId)) {
                    out.add(new String[] {title, runs(item.optJSONObject("subtitle")), browseId, thumbnail});
                }
                return;
            }
            JSONArray names = obj.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    collectTwoRowItemsDedup(obj.opt(names.optString(i)), out, seen, includeArtists);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) {
                collectTwoRowItemsDedup(arr.opt(i), out, seen, includeArtists);
            }
        }
    }

    private static void collectArtistRows(Object node, List<String[]> out, java.util.Set<String> seen) {
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            JSONObject item = obj.optJSONObject("musicResponsiveListItemRenderer");
            if (item != null) {
                String browseId = path(item, "navigationEndpoint", "browseEndpoint").optString("browseId", null);
                if (browseId != null && (browseId.startsWith("UC") || browseId.startsWith("MPLAUC"))) {
                    String channelId = browseId.startsWith("MPLAUC") ? browseId.substring(4) : browseId;
                    if (seen.add(channelId)) {
                        JSONArray flex = item.optJSONArray("flexColumns");
                        String name = flex != null && flex.length() > 0
                                ? runs(path(flex.optJSONObject(0), "musicResponsiveListItemFlexColumnRenderer", "text")) : "";
                        String sub = flex != null && flex.length() > 1
                                ? runs(path(flex.optJSONObject(1), "musicResponsiveListItemFlexColumnRenderer", "text")) : "";
                        JSONObject thumb = findFirst(item.optJSONObject("thumbnail"), "musicThumbnailRenderer");
                        String img = thumb != null ? lastThumbnail(thumb.optJSONObject("thumbnail")) : null;
                        if (!name.isEmpty()) {
                            out.add(new String[] {name, sub, channelId, img});
                        }
                    }
                }
                return;
            }
            JSONObject twoRow = obj.optJSONObject("musicTwoRowItemRenderer");
            if (twoRow != null) {
                String browseId = path(twoRow, "navigationEndpoint", "browseEndpoint").optString("browseId", null);
                if (browseId != null && browseId.startsWith("UC") && seen.add(browseId)) {
                    String name = runs(twoRow.optJSONObject("title"));
                    String sub = runs(twoRow.optJSONObject("subtitle"));
                    JSONObject thumb = findFirst(twoRow, "musicThumbnailRenderer");
                    String img = thumb != null ? lastThumbnail(thumb.optJSONObject("thumbnail")) : null;
                    if (!name.isEmpty()) {
                        out.add(new String[] {name, sub, browseId, img});
                    }
                }
                return;
            }
            JSONArray names = obj.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    collectArtistRows(obj.opt(names.optString(i)), out, seen);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) {
                collectArtistRows(arr.opt(i), out, seen);
            }
        }
    }

    /**
     * Full YouTube Music Artist Page (WEB_REMIX browse(UC...)): banner, subscribers, Radio/Shuffle, Top songs, Albums, Singles, Similar artists.
     */
    @Nullable
    public static ArtistPage getArtistPage(String channelBrowseId) {
        if (channelBrowseId == null || channelBrowseId.isEmpty()) {
            return null;
        }
        String browseId = channelBrowseId.startsWith("MPLAUC") ? channelBrowseId.substring(4) : channelBrowseId;
        JSONObject browse = post(MUSIC_API + "browse", webRemixBody().put2("browseId", browseId).json, false);
        if (browse == null) {
            return null;
        }

        ArtistPage page = new ArtistPage();
        page.browseId = browseId;

        JSONObject header = findFirst(browse, "musicImmersiveHeaderRenderer");
        if (header == null) {
            header = findFirst(browse, "musicVisualHeaderRenderer");
        }
        if (header != null) {
            page.name = runs(header.optJSONObject("title"));
            page.description = runs(header.optJSONObject("description"));
            page.monthlyAudience = runs(header.optJSONObject("monthlyListenerCount"));

            JSONObject thumb = findFirst(header.optJSONObject("thumbnail"), "musicThumbnailRenderer");
            page.bannerUrl = thumb != null ? lastThumbnail(thumb.optJSONObject("thumbnail")) : null;
            JSONObject fgThumb = findFirst(header.optJSONObject("foregroundThumbnail"), "musicThumbnailRenderer");
            page.avatarUrl = fgThumb != null ? lastThumbnail(fgThumb.optJSONObject("thumbnail")) : page.bannerUrl;

            JSONObject playBtn = path(header, "playButton", "buttonRenderer", "navigationEndpoint", "watchEndpoint");
            page.shuffleVideoId = playBtn.optString("videoId", null);
            page.shufflePlaylistId = playBtn.optString("playlistId", null);

            JSONObject radioBtn = path(header, "startRadioButton", "buttonRenderer", "navigationEndpoint", "watchEndpoint");
            page.radioVideoId = radioBtn.optString("videoId", null);
            page.radioPlaylistId = radioBtn.optString("playlistId", null);

            JSONObject subBtn = path(header, "subscriptionButton", "subscribeButtonRenderer");
            if (subBtn.length() > 0) {
                page.subscribed = subBtn.optBoolean("subscribed", false);
                page.subscribeChannelId = subBtn.optString("channelId", browseId);
                page.subscribersText = runs(subBtn.optJSONObject("longSubscriberCountText"));
                if (page.subscribersText.isEmpty()) {
                    page.subscribersText = runs(subBtn.optJSONObject("subscriberCountText"));
                }
            }
        }

        // Top songs shelf (musicShelfRenderer)
        JSONObject topShelf = findFirst(browse, "musicShelfRenderer");
        if (topShelf != null) {
            String moreId = path(topShelf, "bottomEndpoint", "browseEndpoint").optString("browseId", null);
            if (moreId == null) {
                moreId = path(topShelf, "title", "runs").length() > 0 ? null : null;
                JSONArray tr = path(topShelf, "title").optJSONArray("runs");
                if (tr != null && tr.length() > 0) {
                    moreId = path(tr.optJSONObject(0), "navigationEndpoint", "browseEndpoint").optString("browseId", null);
                }
            }
            page.topSongsBrowseId = moreId;
            collectResponsiveItems(topShelf, page.topSongs, 15);
            for (MusicTrack t : page.topSongs) {
                if ((t.artist == null || t.artist.isEmpty()) && page.name != null) {
                    t.artist = page.name;
                }
                if (t.artistBrowseId == null) {
                    t.artistBrowseId = browseId;
                }
            }
        }

        // Carousel shelves: Albums, Singles & EPs, Videos, Featured on, Fans might also like
        collectArtistCarousels(browse, page.shelves);
        Log.i(TAG, "Artist page " + browseId + ": name=" + page.name + ", topSongs=" + page.topSongs.size() + ", shelves=" + page.shelves.size());
        return (page.name != null && !page.name.isEmpty()) || !page.topSongs.isEmpty() || !page.shelves.isEmpty() ? page : null;
    }

    private static void collectArtistCarousels(Object node, List<ArtistShelf> out) {
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            JSONObject carousel = obj.optJSONObject("musicCarouselShelfRenderer");
            if (carousel != null) {
                ArtistShelf shelf = new ArtistShelf();
                JSONObject hdr = path(carousel, "header", "musicCarouselShelfBasicHeaderRenderer");
                shelf.title = runs(hdr.optJSONObject("title"));
                shelf.browseId = path(hdr, "moreContentButton", "buttonRenderer", "navigationEndpoint", "browseEndpoint").optString("browseId", null);
                JSONArray contents = carousel.optJSONArray("contents");
                if (contents != null) {
                    for (int i = 0; i < contents.length(); i++) {
                        JSONObject c = contents.optJSONObject(i);
                        if (c == null) continue;
                        JSONObject twoRow = c.optJSONObject("musicTwoRowItemRenderer");
                        if (twoRow != null) {
                            ArtistItem ai = new ArtistItem();
                            ai.title = runs(twoRow.optJSONObject("title"));
                            ai.subtitle = runs(twoRow.optJSONObject("subtitle"));
                            JSONObject nav = twoRow.optJSONObject("navigationEndpoint");
                            ai.browseId = path(nav, "browseEndpoint").optString("browseId", null);
                            ai.pageType = path(nav, "browseEndpoint", "browseEndpointContextSupportedConfigs",
                                    "browseEndpointContextMusicConfig").optString("pageType", "");
                            ai.videoId = path(nav, "watchEndpoint").optString("videoId", null);
                            ai.playlistId = path(nav, "watchEndpoint").optString("playlistId", null);
                            JSONObject thumb = findFirst(twoRow, "musicThumbnailRenderer");
                            ai.thumbnailUrl = thumb != null ? lastThumbnail(thumb.optJSONObject("thumbnail")) : null;
                            if (ai.title != null && !ai.title.isEmpty() && (ai.browseId != null || ai.videoId != null)) {
                                shelf.items.add(ai);
                            }
                        }
                    }
                }
                if (!shelf.items.isEmpty()) {
                    out.add(shelf);
                }
                return;
            }
            JSONArray names = obj.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    collectArtistCarousels(obj.opt(names.optString(i)), out);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) {
                collectArtistCarousels(arr.opt(i), out);
            }
        }
    }

    /**
     * Subscribes or unsubscribes to a YouTube Music artist channel.
     */
    public static boolean toggleArtistSubscribe(String channelId, boolean subscribe) {
        if (channelId == null || channelId.isEmpty() || !YtMusicAuth.isSignedIn()) {
            return false;
        }
        try {
            JSONArray channels = new JSONArray();
            channels.put(channelId);
            JSONObject body = webRemixBody().put2("channelIds", channels).json;
            JSONObject resp = post(MUSIC_API + (subscribe ? "subscription/subscribe" : "subscription/unsubscribe"), body, false);
            return resp != null;
        } catch (Exception e) {
            Log.w(TAG, "Artist subscribe error: " + e.getMessage());
            return false;
        }
    }

    /**
     * Likes or removes like on a YouTube Music track (uses the official ATV song ID).
     */
    public static boolean setTrackLike(String videoId, boolean like) {
        if (videoId == null || videoId.isEmpty() || !YtMusicAuth.isSignedIn()) {
            return false;
        }
        try {
            JSONObject target = new JSONObject();
            target.put("videoId", videoId);
            JSONObject body = webRemixBody().put2("target", target).json;
            JSONObject resp = post(MUSIC_API + (like ? "like/like" : "like/removelike"), body, false);
            return resp != null;
        } catch (Exception e) {
            Log.w(TAG, "Track like error: " + e.getMessage());
            return false;
        }
    }

    /**
     * Adds a track to one of the user's YouTube Music playlists.
     */
    public static boolean addTrackToPlaylist(String playlistId, String videoId) {
        if (playlistId == null || playlistId.isEmpty() || videoId == null || videoId.isEmpty() || !YtMusicAuth.isSignedIn()) {
            return false;
        }
        try {
            String cleanPid = playlistId.startsWith("VL") ? playlistId.substring(2) : playlistId;
            JSONObject action = new JSONObject();
            action.put("action", "ACTION_ADD_VIDEO");
            action.put("addedVideoId", videoId);
            action.put("dedupeOption", "DEDUPE_OPTION_CHECK");
            JSONArray actions = new JSONArray();
            actions.put(action);
            JSONObject body = webRemixBody().put2("playlistId", cleanPid).put2("actions", actions).json;
            JSONObject resp = post(MUSIC_API + "browse/edit_playlist", body, false);
            return resp != null;
        } catch (Exception e) {
            Log.w(TAG, "Add track to playlist error: " + e.getMessage());
            return false;
        }
    }

    /**
     * Dedicated YouTube Music Search (WEB_REMIX) with filter tabs: All, Songs, Videos, Albums, Artists, Playlists.
     */
    public static List<MusicSearchItem> searchMusic(String query, int filterType) {
        List<MusicSearchItem> result = new ArrayList<>();
        if (query == null || query.trim().isEmpty()) {
            return result;
        }
        JsonBuilder body = webRemixBody().put2("query", query.trim());
        String params = null;
        switch (filterType) {
            case SEARCH_SONGS: params = SONGS_FILTER; break;
            case SEARCH_VIDEOS: params = VIDEOS_FILTER; break;
            case SEARCH_ALBUMS: params = ALBUMS_FILTER; break;
            case SEARCH_ARTISTS: params = ARTISTS_FILTER; break;
            case SEARCH_PLAYLISTS: params = PLAYLISTS_FILTER; break;
            default: break;
        }
        if (params != null) {
            body.put2("params", params);
        }
        JSONObject resp = post(MUSIC_API + "search", body.json, false);
        if (resp == null) {
            return result;
        }
        java.util.Set<String> seen = new HashSet<>();
        // Top result card (musicCardShelfRenderer)
        JSONObject cardShelf = findFirst(resp, "musicCardShelfRenderer");
        if (cardShelf != null) {
            MusicSearchItem top = parseSearchCardShelf(cardShelf);
            if (top != null) {
                String key = top.videoId != null ? "v:" + top.videoId : "b:" + top.browseId;
                if (seen.add(key)) {
                    result.add(top);
                }
            }
        }
        collectSearchItems(resp, result, seen, filterType, 40);
        return result;
    }

    @Nullable
    private static MusicSearchItem parseSearchCardShelf(JSONObject card) {
        JSONObject titleObj = card.optJSONObject("title");
        String title = runs(titleObj);
        if (title.isEmpty()) return null;
        MusicSearchItem item = new MusicSearchItem();
        item.title = title;
        item.subtitle = runs(card.optJSONObject("subtitle"));
        JSONObject nav = null;
        JSONArray titleRuns = titleObj != null ? titleObj.optJSONArray("runs") : null;
        if (titleRuns != null && titleRuns.length() > 0 && titleRuns.optJSONObject(0) != null) {
            nav = titleRuns.optJSONObject(0).optJSONObject("navigationEndpoint");
        }
        if (nav == null) nav = card.optJSONObject("onTap");
        item.videoId = path(nav, "watchEndpoint").optString("videoId", null);
        item.playlistId = path(nav, "watchEndpoint").optString("playlistId", null);
        item.browseId = path(nav, "browseEndpoint").optString("browseId", null);
        String pageType = path(nav, "browseEndpoint", "browseEndpointContextSupportedConfigs",
                "browseEndpointContextMusicConfig").optString("pageType", "");
        JSONObject thumb = findFirst(card.optJSONObject("thumbnail"), "musicThumbnailRenderer");
        item.thumbnailUrl = thumb != null ? lastThumbnail(thumb.optJSONObject("thumbnail")) : null;
        if (item.videoId != null) {
            item.kind = MusicSearchItem.KIND_SONG;
            item.artist = item.subtitle;
        } else if (item.browseId != null && (item.browseId.startsWith("UC") || pageType.contains("ARTIST"))) {
            item.kind = MusicSearchItem.KIND_ARTIST;
        } else if (item.browseId != null && (item.browseId.startsWith("MPREb_") || pageType.contains("ALBUM"))) {
            item.kind = MusicSearchItem.KIND_ALBUM;
        } else if (item.browseId != null && (item.browseId.startsWith("VL") || pageType.contains("PLAYLIST"))) {
            item.kind = MusicSearchItem.KIND_PLAYLIST;
        } else {
            return null;
        }
        return item;
    }

    private static void collectSearchItems(Object node, List<MusicSearchItem> out, java.util.Set<String> seen, int filterType, int max) {
        if (out.size() >= max || node == null) return;
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            JSONObject item = obj.optJSONObject("musicResponsiveListItemRenderer");
            if (item != null) {
                MusicSearchItem parsed = parseSearchResponsiveItem(item, filterType);
                if (parsed != null) {
                    String key = parsed.videoId != null ? "v:" + parsed.videoId : "b:" + parsed.browseId;
                    if (seen.add(key)) {
                        out.add(parsed);
                    }
                }
                return;
            }
            JSONArray names = obj.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    collectSearchItems(obj.opt(names.optString(i)), out, seen, filterType, max);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) {
                collectSearchItems(arr.opt(i), out, seen, filterType, max);
            }
        }
    }

    @Nullable
    private static MusicSearchItem parseSearchResponsiveItem(JSONObject item, int filterType) {
        JSONObject nav = item.optJSONObject("navigationEndpoint");
        String browseId = path(nav, "browseEndpoint").optString("browseId", null);
        String pageType = path(nav, "browseEndpoint", "browseEndpointContextSupportedConfigs",
                "browseEndpointContextMusicConfig").optString("pageType", "");

        if (browseId != null && !browseId.isEmpty()
                && (browseId.startsWith("UC") || browseId.startsWith("MPREb_") || browseId.startsWith("VL")
                || pageType.contains("ARTIST") || pageType.contains("ALBUM") || pageType.contains("PLAYLIST"))) {
            JSONArray flex = item.optJSONArray("flexColumns");
            String title = flex != null && flex.length() > 0
                    ? runs(path(flex.optJSONObject(0), "musicResponsiveListItemFlexColumnRenderer", "text")) : "";
            String sub = flex != null && flex.length() > 1
                    ? runs(path(flex.optJSONObject(1), "musicResponsiveListItemFlexColumnRenderer", "text")) : "";
            if (title.isEmpty()) return null;
            MusicSearchItem res = new MusicSearchItem();
            res.browseId = browseId;
            res.title = title;
            res.subtitle = sub;
            JSONObject thumb = findFirst(item.optJSONObject("thumbnail"), "musicThumbnailRenderer");
            res.thumbnailUrl = thumb != null ? lastThumbnail(thumb.optJSONObject("thumbnail")) : null;
            if (browseId.startsWith("UC") || pageType.contains("ARTIST")) {
                res.kind = MusicSearchItem.KIND_ARTIST;
            } else if (browseId.startsWith("MPREb_") || pageType.contains("ALBUM")) {
                res.kind = MusicSearchItem.KIND_ALBUM;
            } else {
                res.kind = MusicSearchItem.KIND_PLAYLIST;
            }
            return res;
        }

        MusicTrack track = parseResponsiveItem(item);
        if (track == null || track.videoId == null) return null;
        MusicSearchItem res = new MusicSearchItem();
        res.kind = filterType == SEARCH_VIDEOS ? MusicSearchItem.KIND_VIDEO : MusicSearchItem.KIND_SONG;
        res.videoId = track.videoId;
        res.title = track.title;
        res.artist = track.artist;
        res.album = track.album;
        res.duration = track.duration;
        res.thumbnailUrl = track.thumbnailUrl;
        res.artistBrowseId = track.artistBrowseId;
        res.albumBrowseId = track.albumBrowseId;
        StringBuilder sb = new StringBuilder();
        if (track.artist != null && !track.artist.isEmpty()) sb.append(track.artist);
        if (track.album != null && !track.album.isEmpty()) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(track.album);
        }
        if (track.duration != null && !track.duration.isEmpty()) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(track.duration);
        }
        res.subtitle = sb.toString();
        return res;
    }

    /**
     * YouTube Music Charts (FEmusic_charts): Top charts playlists & trending music videos.
     */
    public static List<String[]> getExploreCharts() {
        List<String[]> result = new ArrayList<>();
        JSONObject browse = post(MUSIC_API + "browse", webRemixBody().put2("browseId", "FEmusic_charts").json, false);
        if (browse != null) {
            collectTwoRowItemsDedup(browse, result, new HashSet<>(), false);
        }
        return result;
    }

    /**
     * New album & single releases (personalized when YouTube Music is signed in), as {title, subtitle, browseId, thumbnail}.
     */
    public static List<String[]> getNewReleases() {
        List<String[]> result = new ArrayList<>();
        JSONObject browse = post(MUSIC_API + "browse", webRemixBody().put2("browseId", "FEmusic_new_releases_albums").json, false);
        if (browse != null) {
            collectTwoRowItemsDedup(browse, result, new HashSet<>(), false);
        }
        return result;
    }

    /**
     * The user's YouTube Music playlists through the TV sign-in (when YouTube Music doesn't know the account),
     * as {title, subtitle, browseId, thumbnail}
     */
    public static List<String[]> getLibraryPlaylistsTv() {
        List<String[]> result = new ArrayList<>();
        try {
            String body = com.liskovsoft.youtubeapi.common.helpers.PostDataHelper.createQuery(
                    com.liskovsoft.youtubeapi.common.helpers.AppClient.TV, "\"browseId\":\"FEmusic_liked_playlists\"");
            Request request = new Request.Builder()
                    .url(WEB_API + "browse")
                    .post(RequestBody.create(JSON, body))
                    .header("Content-Type", "application/json")
                    .header("User-Agent", com.liskovsoft.googlecommon.common.helpers.DefaultHeaders.USER_AGENT_TV)
                    .header("Referer", "https://www.youtube.com/tv")
                    .build();
            try (Response response = com.liskovsoft.googlecommon.common.helpers.RetrofitOkHttpHelper.getClient().newCall(request).execute()) {
                if (response.body() == null) {
                    return result;
                }
                JSONObject json = new JSONObject(response.body().string());
                java.util.Set<String> renderers = new java.util.LinkedHashSet<>();
                collectPlaylistCards(json, result, renderers, new java.util.HashSet<>());
                Log.i(TAG, "TV library playlists: " + result.size() + " (renderers: " + renderers + ")");
            }
        } catch (Exception e) {
            Log.w(TAG, "TV library playlists error: " + e.getMessage());
        }
        return result;
    }

    /**
     * Any card that points to a playlist (tile, grid playlist, two row item...)
     */
    private static void collectPlaylistCards(Object node, List<String[]> out, java.util.Set<String> renderers, java.util.Set<String> seen) {
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            JSONArray names = obj.names();
            if (names == null) {
                return;
            }
            for (int i = 0; i < names.length(); i++) {
                String name = names.optString(i);
                JSONObject child = obj.optJSONObject(name);
                if (child != null && name.endsWith("Renderer") && !name.contains("Shelf") && !name.contains("section")
                        && !name.contains("Section") && !name.contains("grid") && !name.equals("gridRenderer")) {
                    String json = child.toString();
                    String playlistId = extractValue(json, "\"playlistId\":\"");
                    if (playlistId == null) {
                        String contentId = extractValue(json, "\"contentId\":\"");
                        if (contentId != null && json.contains("TILE_CONTENT_TYPE_PLAYLIST")) {
                            playlistId = contentId;
                        }
                    }
                    String browseId = extractValue(json, "\"browseId\":\"VL");
                    if (playlistId == null && browseId != null) {
                        playlistId = browseId;
                    }
                    if (playlistId != null && !playlistId.startsWith("RD") && seen.add(playlistId)) {
                        renderers.add(name);
                        JSONObject titleObj = findFirst(child, "title");
                        String title = titleObj != null ? runs(titleObj) : "";
                        if (title.isEmpty()) {
                            title = extractValue(json, "\"simpleText\":\"");
                        }
                        out.add(new String[] {title, null, "VL" + playlistId, extractValue(json, "\"url\":\"")});
                        continue;
                    }
                }
                collectPlaylistCards(obj.opt(name), out, renderers, seen);
            }
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) {
                collectPlaylistCards(arr.opt(i), out, renderers, seen);
            }
        }
    }

    private static void collectTwoRowItems(Object node, List<String[]> out) {
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            JSONObject item = obj.optJSONObject("musicTwoRowItemRenderer");
            if (item != null) {
                String browseId = path(item, "navigationEndpoint", "browseEndpoint").optString("browseId", null);
                String pageType = path(item, "navigationEndpoint", "browseEndpoint", "browseEndpointContextSupportedConfigs",
                        "browseEndpointContextMusicConfig").optString("pageType", "");
                JSONObject thumb = findFirst(item, "musicThumbnailRenderer");
                String thumbnail = thumb != null ? lastThumbnail(thumb.optJSONObject("thumbnail")) : null;
                String title = runs(item.optJSONObject("title"));
                Log.i(TAG, "Library item: " + title + " -> " + browseId + " (" + pageType + "), image=" + (thumbnail != null));
                // Playlists and albums only (not artists, podcasts, "new playlist" buttons...)
                boolean isCollection = browseId != null && (browseId.startsWith("VL") || browseId.startsWith("MPREb_"))
                        && !browseId.startsWith("VLRD") // saved radios (e.g. an artist radio): no page
                        && !pageType.contains("ARTIST") && !pageType.contains("PODCAST") && !pageType.contains("USER_CHANNEL");
                if (isCollection) {
                    out.add(new String[] {title, runs(item.optJSONObject("subtitle")), browseId, thumbnail});
                }
                return;
            }
            JSONArray names = obj.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    collectTwoRowItems(obj.opt(names.optString(i)), out);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) {
                collectTwoRowItems(arr.opt(i), out);
            }
        }
    }

    @Nullable
    private static String findContinuation(JSONObject response) {
        JSONObject command = findFirst(response, "continuationCommand");
        if (command != null && command.has("token")) {
            return command.optString("token");
        }
        JSONObject data = findFirst(response, "nextContinuationData");
        return data != null ? data.optString("continuation", null) : null;
    }

    // endregion

    // region Parsing

    private static List<MusicTrack> parseQueue(JSONObject next) {
        List<MusicTrack> result = new ArrayList<>();
        JSONObject panel = findFirst(next, "playlistPanelRenderer");
        JSONArray contents = panel != null ? panel.optJSONArray("contents") : null;
        if (contents == null) {
            return result;
        }
        for (int i = 0; i < contents.length(); i++) {
            JSONObject item = contents.optJSONObject(i);
            if (item == null) {
                continue;
            }
            JSONObject video = item.optJSONObject("playlistPanelVideoRenderer");
            if (video == null) {
                video = path(item, "playlistPanelVideoWrapperRenderer", "primaryRenderer").optJSONObject("playlistPanelVideoRenderer");
            }
            if (video == null || !video.has("videoId")) {
                continue;
            }
            MusicTrack track = new MusicTrack();
            track.videoId = video.optString("videoId");
            track.title = runs(video.optJSONObject("title"));
            JSONArray byline = path(video, "longBylineText").optJSONArray("runs");
            if (byline != null) {
                List<String> parts = splitRuns(byline);
                track.artist = parts.size() > 0 ? parts.get(0) : null;
                if (parts.size() > 1 && !isStatsToken(parts.get(1))) {
                    track.album = parts.get(1);
                }
                for (int r = 0; r < byline.length(); r++) {
                    JSONObject run = byline.optJSONObject(r);
                    String bid = run != null ? path(run, "navigationEndpoint", "browseEndpoint").optString("browseId", null) : null;
                    if (bid != null) {
                        if (bid.startsWith("UC") && track.artistBrowseId == null) {
                            track.artistBrowseId = bid;
                        } else if (bid.startsWith("MPREb_") && track.albumBrowseId == null) {
                            track.albumBrowseId = bid;
                        }
                    }
                }
            }
            track.duration = runs(video.optJSONObject("lengthText"));
            track.thumbnailUrl = lastThumbnail(video.optJSONObject("thumbnail"));
            track.type = path(video, "navigationEndpoint", "watchEndpoint", "watchEndpointMusicSupportedConfigs",
                    "watchEndpointMusicConfig").optString("musicVideoType", null);
            result.add(track);
        }
        return result;
    }

    /**
     * Rows of a search result, album or playlist
     */
    private static void collectResponsiveItems(Object node, List<MusicTrack> out, int max) {
        if (out.size() >= max || node == null) {
            return;
        }
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            JSONObject item = obj.optJSONObject("musicResponsiveListItemRenderer");
            if (item != null) {
                MusicTrack track = parseResponsiveItem(item);
                if (track != null) {
                    out.add(track);
                }
                return;
            }
            JSONArray names = obj.names();
            if (names == null) {
                return;
            }
            for (int i = 0; i < names.length(); i++) {
                collectResponsiveItems(obj.opt(names.optString(i)), out, max);
            }
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) {
                collectResponsiveItems(arr.opt(i), out, max);
            }
        }
    }

    @Nullable
    private static MusicTrack parseResponsiveItem(JSONObject item) {
        String videoId = path(item, "playlistItemData").optString("videoId", null);
        if (videoId == null) {
            videoId = extractValue(path(item, "overlay").toString(), "\"videoId\":\"");
        }
        if (videoId == null) {
            videoId = extractValue(item.toString(), "\"videoId\":\"");
        }
        if (videoId == null) {
            return null;
        }
        MusicTrack track = new MusicTrack();
        track.videoId = videoId;
        track.index = runs(item.optJSONObject("index"));

        JSONArray flex = item.optJSONArray("flexColumns");
        List<String> columns = new ArrayList<>();
        List<JSONArray> columnRuns = new ArrayList<>();
        if (flex != null) {
            for (int i = 0; i < flex.length(); i++) {
                JSONObject text = path(flex.optJSONObject(i), "musicResponsiveListItemFlexColumnRenderer", "text");
                columns.add(runs(text));
                JSONArray rArr = text.optJSONArray("runs");
                columnRuns.add(rArr);
                if (rArr != null) {
                    for (int r = 0; r < rArr.length(); r++) {
                        JSONObject run = rArr.optJSONObject(r);
                        String bid = run != null ? path(run, "navigationEndpoint", "browseEndpoint").optString("browseId", null) : null;
                        if (bid != null) {
                            if (bid.startsWith("UC") && track.artistBrowseId == null) {
                                track.artistBrowseId = bid;
                            } else if (bid.startsWith("MPREb_") && track.albumBrowseId == null) {
                                track.albumBrowseId = bid;
                            }
                        }
                    }
                }
            }
        }
        track.title = columns.size() > 0 ? columns.get(0) : "";

        // Search: "Song • Artist • Album • 3:33" in column 1. Album page: column 1 empty, column 2 = plays. Playlist: artist, album
        if (columnRuns.size() > 1 && columnRuns.get(1) != null) {
            List<String> parts = splitRuns(columnRuns.get(1));
            List<String> clean = new ArrayList<>();
            for (String part : parts) {
                if (isTypeToken(part)) {
                    continue;
                }
                if (part.matches("^\\d{1,2}:\\d{2}(:\\d{2})?$")) {
                    track.duration = part;
                    continue;
                }
                if (isStatsToken(part)) {
                    track.plays = part;
                    continue;
                }
                clean.add(part);
            }
            if (clean.size() > 0) {
                track.artist = clean.get(0);
            }
            if (clean.size() > 1) {
                track.album = clean.get(1);
            }
        }
        if (columns.size() > 2) {
            String third = columns.get(2);
            if (isStatsToken(third)) {
                track.plays = third;
            } else if (track.album == null && !third.isEmpty()) {
                track.album = third;
            }
        }

        JSONArray fixed = item.optJSONArray("fixedColumns");
        if (fixed != null && fixed.length() > 0) {
            String duration = runs(path(fixed.optJSONObject(0), "musicResponsiveListItemFixedColumnRenderer", "text"));
            if (!duration.isEmpty()) {
                track.duration = duration;
            }
        }

        JSONObject thumb = findFirst(item.optJSONObject("thumbnail"), "musicThumbnailRenderer");
        track.thumbnailUrl = thumb != null ? lastThumbnail(thumb.optJSONObject("thumbnail")) : null;
        String rawItem = item.toString();
        track.liked = rawItem.contains("\"likeStatus\":\"LIKE\"");
        if (track.artistBrowseId == null) {
            String uc = extractValue(rawItem, "\"browseId\":\"UC");
            if (uc != null && uc.length() >= 16) {
                track.artistBrowseId = "UC" + uc;
            }
        }
        if (track.albumBrowseId == null) {
            String alb = extractValue(rawItem, "\"browseId\":\"MPREb_");
            if (alb != null && !alb.isEmpty()) {
                track.albumBrowseId = "MPREb_" + alb;
            }
        }
        return track;
    }

    private static void collectTimedLyrics(Object node, YtLyrics out) {
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            if (out.source == null && obj.has("sourceMessage")) {
                String src = obj.optString("sourceMessage", "");
                if (!src.isEmpty()) {
                    out.source = src;
                }
            }
            JSONArray timed = obj.optJSONArray("timedLyricsData");
            if (timed != null) {
                for (int i = 0; i < timed.length(); i++) {
                    JSONObject line = timed.optJSONObject(i);
                    if (line == null || !line.has("lyricLine")) {
                        continue;
                    }
                    JSONObject cue = line.optJSONObject("cueRange");
                    if (cue == null || !cue.has("startTimeMilliseconds")) {
                        continue; // credits, or unsynced lyrics
                    }
                    out.lines.add(line.optString("lyricLine", ""));
                    out.timesMs.add(parseLong(cue.optString("startTimeMilliseconds", "0")));
                    out.endTimesMs.add(parseLong(cue.optString("endTimeMilliseconds", "0")));
                }
                return;
            }
            JSONArray names = obj.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    collectTimedLyrics(obj.opt(names.optString(i)), out);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) {
                collectTimedLyrics(arr.opt(i), out);
            }
        }
    }

    private static List<String> splitRuns(JSONArray runs) {
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (int i = 0; i < runs.length(); i++) {
            String text = runs.optJSONObject(i) != null ? runs.optJSONObject(i).optString("text", "") : "";
            if (text.trim().equals("•") || text.trim().equals("·")) {
                if (current.length() > 0) {
                    parts.add(current.toString().trim());
                }
                current.setLength(0);
            } else {
                current.append(text);
            }
        }
        if (current.toString().trim().length() > 0) {
            parts.add(current.toString().trim());
        }
        return parts;
    }

    private static boolean isTypeToken(String token) {
        String t = token.trim().toLowerCase(Locale.ROOT);
        return t.equals("titre") || t.equals("song") || t.equals("vidéo") || t.equals("video") || t.equals("single")
                || t.equals("album") || t.equals("ep") || t.equals("playlist") || t.equals("épisode") || t.equals("episode");
    }

    private static boolean isStatsToken(String token) {
        String t = token.toLowerCase(Locale.ROOT);
        return t.contains("lecture") || t.contains("vue") || t.contains("view") || t.contains("play")
                || t.contains("j'aime") || t.contains("like");
    }

    // endregion

    // region Text helpers

    /**
     * Title without the asides that no catalogue files a song under: "(Official Video)", "[Clip]", "| ...", "Artist - "
     */
    public static String cleanTitle(String title, @Nullable String artist) {
        if (title == null) {
            return "";
        }
        String t = title.split("\\|")[0];
        t = t.replaceAll("[\\(\\[【（][^\\)\\]】）]*[\\)\\]】）]", " ");
        t = t.replaceAll("(?i)\\b(ft\\.?|feat\\.?|featuring)\\b.*", " ");
        if (t.contains(" - ")) {
            String[] parts = t.split("\\s+-\\s+", 2);
            String normArtist = normalize(cleanArtist(artist));
            if (!normArtist.isEmpty() && normalize(parts[0]).contains(normArtist) || normArtist.isEmpty()) {
                t = parts[1];
            } else if (!normArtist.isEmpty() && normalize(parts[1]).contains(normArtist)) {
                t = parts[0];
            }
        }
        t = t.replaceAll("(?i)\\b(official|officiel|clip|video|vidéo|audio|lyrics?|paroles|visualizer)\\b", " ");
        return t.replaceAll("[\"«»“”]", " ").replaceAll("\\s+", " ").trim();
    }

    public static String cleanArtist(@Nullable String artist) {
        if (artist == null) {
            return "";
        }
        return artist.replaceAll("(?i)\\s*-\\s*topic$", "").replaceAll("(?i)vevo$", "")
                .replaceAll("(?i)\\bofficial\\b", "").trim();
    }

    /**
     * Lower case, no accents, letters and digits only
     */
    public static String normalize(@Nullable String text) {
        if (text == null) {
            return "";
        }
        String n = Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return n.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", "");
    }

    public static long parseDurationSec(@Nullable String duration) {
        if (duration == null || duration.isEmpty()) {
            return 0;
        }
        long total = 0;
        for (String part : duration.trim().split(":")) {
            try {
                total = total * 60 + Long.parseLong(part.trim());
            } catch (NumberFormatException e) {
                return 0;
            }
        }
        return total;
    }

    // endregion

    // region YouTube Music playback history (WEB_REMIX only — isolated from classic YouTube TV watchtime)

    private static final class FreshTracking {
        final String playbackUrl;
        final String watchtimeUrl;
        final float lengthSec;
        final long createdAtMs;

        FreshTracking(@Nullable String playbackUrl, @Nullable String watchtimeUrl, float lengthSec) {
            this.playbackUrl = playbackUrl;
            this.watchtimeUrl = watchtimeUrl;
            this.lengthSec = lengthSec;
            this.createdAtMs = System.currentTimeMillis();
        }
    }

    private static final class MusicPlaybackSession {
        final String accountSlot;
        final String videoId;
        final String cpn;
        final String playbackUrl;
        final String watchtimeUrl;
        final float lengthSec;
        final long startedAtMs;
        float lastPosSec;
        boolean playbackSent;
        boolean finalSent;

        MusicPlaybackSession(String accountSlot, String videoId, String cpn, FreshTracking tracking) {
            this.accountSlot = accountSlot;
            this.videoId = videoId;
            this.cpn = cpn;
            this.playbackUrl = tracking.playbackUrl;
            this.watchtimeUrl = tracking.watchtimeUrl;
            this.lengthSec = tracking.lengthSec;
            this.startedAtMs = System.currentTimeMillis();
        }
    }

    private static void cacheFreshTracking(String slot, String videoId, JSONObject player) {
        FreshTracking tracking = parseTracking(player);
        if (tracking == null) {
            return;
        }
        synchronized (sPlaybackLock) {
            sFreshTracking.put(slot + ":" + videoId, tracking);
        }
    }

    @Nullable
    private static FreshTracking parseTracking(@Nullable JSONObject player) {
        if (player == null) {
            return null;
        }
        String playbackUrl = rewriteMusicTrackingHost(
                path(player, "playbackTracking", "videostatsPlaybackUrl").optString("baseUrl", null));
        String watchtimeUrl = rewriteMusicTrackingHost(
                path(player, "playbackTracking", "videostatsWatchtimeUrl").optString("baseUrl", null));
        if (playbackUrl == null && watchtimeUrl == null) {
            return null;
        }
        float lengthSec = parseLong(path(player, "videoDetails").optString("lengthSeconds", "0"));
        return new FreshTracking(playbackUrl, watchtimeUrl, lengthSec);
    }

    @Nullable
    private static String rewriteMusicTrackingHost(@Nullable String url) {
        if (url == null || url.isEmpty()) {
            return null;
        }
        if (url.startsWith("https://s.youtube.com/")) {
            return "https://music.youtube.com/" + url.substring("https://s.youtube.com/".length());
        }
        if (url.startsWith("http://s.youtube.com/")) {
            return "https://music.youtube.com/" + url.substring("http://s.youtube.com/".length());
        }
        if (url.startsWith("https://www.youtube.com/")) {
            return "https://music.youtube.com/" + url.substring("https://www.youtube.com/".length());
        }
        return url;
    }

    /**
     * Reports music listening strictly through the YouTube Music client ({@code c=WEB_REMIX} on {@code music.youtube.com})
     * using the isolated YouTube Music session of the active SmartTube account.<br/>
     * Does nothing if no YouTube Music session is connected or if the active account changed since the track started.
     */
    public static void reportMusicPlayback(@Nullable String videoId, float positionSec, @Nullable String expectedSlot) {
        if (videoId == null || videoId.isEmpty()) {
            return;
        }
        String activeSlot = YtMusicAuth.getActiveSessionKey();
        if (activeSlot == null) {
            return;
        }
        String targetSlot = expectedSlot != null && !expectedSlot.isEmpty() ? expectedSlot : activeSlot;
        if (!targetSlot.equals(activeSlot)) {
            return;
        }

        synchronized (sPlaybackLock) {
            long now = System.currentTimeMillis();
            boolean needNewSession = sCurrentPlayback == null
                    || !targetSlot.equals(sCurrentPlayback.accountSlot)
                    || !videoId.equals(sCurrentPlayback.videoId)
                    || (now - sCurrentPlayback.startedAtMs > PLAYBACK_SESSION_TTL_MS)
                    || (sCurrentPlayback.finalSent && positionSec < 15f)
                    || (sCurrentPlayback.playbackSent && positionSec < 10f && positionSec + 15f < sCurrentPlayback.lastPosSec);

            if (needNewSession) {
                FreshTracking tracking = sFreshTracking.remove(targetSlot + ":" + videoId);
                if (tracking == null || now - tracking.createdAtMs > FRESH_TRACKING_TTL_MS) {
                    tracking = fetchTrackingForSlot(videoId, targetSlot);
                }
                if (tracking == null) {
                    return;
                }
                sCurrentPlayback = new MusicPlaybackSession(targetSlot, videoId, generateCpn(), tracking);
            }

            MusicPlaybackSession session = sCurrentPlayback;
            float len = session.lengthSec > 0 ? session.lengthSec : Math.max(positionSec, 1f);
            float pos = positionSec <= 0 ? len : Math.min(Math.max(positionSec, 0f), len);

            if (!session.playbackSent && session.playbackUrl != null) {
                StringBuilder pbUrl = new StringBuilder(session.playbackUrl);
                appendParamIfMissing(pbUrl, "ver", "2");
                appendParamIfMissing(pbUrl, "c", "WEB_REMIX");
                appendParamIfMissing(pbUrl, "cpn", session.cpn);
                appendParamIfMissing(pbUrl, "cmt", formatSec(pos));
                if (sendTrackingGet(pbUrl.toString(), targetSlot)) {
                    session.playbackSent = true;
                    Log.i(TAG, "Reported YT Music play (WEB_REMIX): videoId=" + videoId);
                } else {
                    return;
                }
            }

            if (session.watchtimeUrl != null) {
                boolean isFinal = session.lengthSec > 0 && (session.lengthSec - pos <= Math.min(15f, session.lengthSec * 0.1f));
                if (!isFinal && session.lastPosSec > 0 && Math.abs(pos - session.lastPosSec) < 2f) {
                    return;
                }
                StringBuilder wtUrl = new StringBuilder(session.watchtimeUrl);
                appendParamIfMissing(wtUrl, "ver", "2");
                appendParamIfMissing(wtUrl, "c", "WEB_REMIX");
                appendParamIfMissing(wtUrl, "cpn", session.cpn);
                appendParamIfMissing(wtUrl, "len", formatSec(len));
                appendParamIfMissing(wtUrl, "st", formatSec(session.lastPosSec));
                appendParamIfMissing(wtUrl, "et", formatSec(pos));
                appendParamIfMissing(wtUrl, "cmt", formatSec(pos));
                if (isFinal) {
                    appendParamIfMissing(wtUrl, "final", "1");
                }
                if (sendTrackingGet(wtUrl.toString(), targetSlot)) {
                    session.lastPosSec = pos;
                    if (isFinal) {
                        session.finalSent = true;
                    }
                }
            }
        }
    }

    @Nullable
    private static FreshTracking fetchTrackingForSlot(String videoId, String expectedSlot) {
        try {
            OkHttpClient client = OkHttpManager.instance().getClient();
            JSONObject body = webRemixBody().put2("videoId", videoId).json;
            Request.Builder builder = new Request.Builder()
                    .url(MUSIC_API + "player?prettyPrint=false")
                    .post(RequestBody.create(JSON, body.toString()))
                    .header("Content-Type", "application/json")
                    .header("User-Agent", USER_AGENT_WEB)
                    .header("Origin", "https://music.youtube.com")
                    .header("Referer", "https://music.youtube.com/");
            if (!YtMusicAuth.applyHeadersForSlot(builder, expectedSlot)) {
                return null;
            }
            try (Response response = client.newCall(builder.build()).execute()) {
                YtMusicAuth.onResponseCookies(expectedSlot, response.headers("Set-Cookie"));
                if (!response.isSuccessful() || response.body() == null) {
                    return null;
                }
                return parseTracking(new JSONObject(response.body().string()));
            }
        } catch (Exception e) {
            Log.w(TAG, "Tracking player fetch error for " + videoId + ": " + e.getMessage());
            return null;
        }
    }

    private static boolean sendTrackingGet(String url, String expectedSlot) {
        try {
            OkHttpClient client = OkHttpManager.instance().getClient();
            Request.Builder builder = new Request.Builder()
                    .url(url)
                    .get()
                    .header("User-Agent", USER_AGENT_WEB)
                    .header("Origin", "https://music.youtube.com")
                    .header("Referer", "https://music.youtube.com/");
            if (!YtMusicAuth.applyHeadersForSlot(builder, expectedSlot)) {
                return false;
            }
            try (Response response = client.newCall(builder.build()).execute()) {
                YtMusicAuth.onResponseCookies(expectedSlot, response.headers("Set-Cookie"));
                return response.isSuccessful();
            }
        } catch (Exception e) {
            Log.w(TAG, "Tracking ping error: " + e.getMessage());
            return false;
        }
    }

    private static void appendParamIfMissing(StringBuilder url, String key, String value) {
        if (url.indexOf("?" + key + "=") >= 0 || url.indexOf("&" + key + "=") >= 0) {
            return;
        }
        url.append(url.indexOf("?") >= 0 ? '&' : '?').append(key).append('=').append(value);
    }

    private static String formatSec(float sec) {
        return String.format(Locale.US, "%.3f", Math.max(sec, 0f));
    }

    private static String generateCpn() {
        char[] buf = new char[16];
        for (int i = 0; i < buf.length; i++) {
            buf[i] = CPN_ALPHABET.charAt(sRandom.nextInt(CPN_ALPHABET.length()));
        }
        return new String(buf);
    }

    // endregion

    // region Json helpers

    private static final class JsonBuilder {
        final JSONObject json = new JSONObject();

        JsonBuilder put2(String key, Object value) {
            try {
                json.put(key, value);
            } catch (Exception ignored) {
            }
            return this;
        }
    }

    private static JsonBuilder webRemixBody() {
        return new JsonBuilder().put2("context", new JsonBuilder()
                .put2("client", new JsonBuilder()
                        .put2("clientName", "WEB_REMIX")
                        .put2("clientVersion", WEB_REMIX_VERSION)
                        .put2("hl", getLanguage())
                        .put2("gl", getCountry()).json).json);
    }

    private static String getLanguage() {
        try {
            String lang = LocaleManager.instance().getLanguage();
            return lang != null && !lang.isEmpty() ? lang : "fr";
        } catch (Throwable e) {
            return "fr";
        }
    }

    private static String getCountry() {
        try {
            String country = LocaleManager.instance().getCountry();
            return country != null && !country.isEmpty() ? country : "FR";
        } catch (Throwable e) {
            return "FR";
        }
    }

    @Nullable
    private static JSONObject post(String url, JSONObject body, boolean ios) {
        try {
            OkHttpClient client = OkHttpManager.instance().getClient();
            Request.Builder builder = new Request.Builder()
                    .url(url + (url.contains("?") ? "&" : "?") + "prettyPrint=false")
                    .post(RequestBody.create(JSON, body.toString()))
                    .header("Content-Type", "application/json");
            String sessionKey = null;
            if (ios) {
                builder.header("User-Agent", USER_AGENT_ANDROID_MUSIC)
                        .header("X-Youtube-Client-Name", "21")
                        .header("X-Youtube-Client-Version", ANDROID_MUSIC_VERSION);
            } else if (url.startsWith(MUSIC_API)) {
                builder.header("User-Agent", USER_AGENT_WEB)
                        .header("Origin", "https://music.youtube.com")
                        .header("Referer", "https://music.youtube.com/");
                sessionKey = YtMusicAuth.applyHeaders(builder); // the user's YouTube Music account, when signed in
            } else {
                builder.header("User-Agent", USER_AGENT_WEB)
                        .header("Origin", "https://www.youtube.com")
                        .header("Referer", "https://www.youtube.com/");
            }
            try (Response response = client.newCall(builder.build()).execute()) {
                if (sessionKey != null) {
                    YtMusicAuth.onResponseCookies(sessionKey, response.headers("Set-Cookie"));
                }
                if (!response.isSuccessful() || response.body() == null) {
                    Log.w(TAG, "HTTP " + response.code() + " for " + url);
                    return null;
                }
                return new JSONObject(response.body().string());
            }
        } catch (Exception e) {
            Log.w(TAG, "Request error for " + url + ": " + e.getMessage());
            return null;
        }
    }

    /**
     * Never null: an empty object when a key is missing
     */
    private static JSONObject path(@Nullable JSONObject root, String... keys) {
        JSONObject current = root;
        for (String key : keys) {
            if (current == null) {
                return new JSONObject();
            }
            current = current.optJSONObject(key);
        }
        return current != null ? current : new JSONObject();
    }

    @Nullable
    private static JSONObject findFirst(@Nullable Object node, String key) {
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            JSONObject direct = obj.optJSONObject(key);
            if (direct != null) {
                return direct;
            }
            JSONArray names = obj.names();
            if (names == null) {
                return null;
            }
            for (int i = 0; i < names.length(); i++) {
                JSONObject found = findFirst(obj.opt(names.optString(i)), key);
                if (found != null) {
                    return found;
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject found = findFirst(arr.opt(i), key);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    public static String runs(@Nullable JSONObject textObj) {
        if (textObj == null) {
            return "";
        }
        JSONArray runs = textObj.optJSONArray("runs");
        if (runs == null) {
            return textObj.optString("simpleText", "");
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < runs.length(); i++) {
            JSONObject run = runs.optJSONObject(i);
            if (run != null) {
                sb.append(run.optString("text", ""));
            }
        }
        return sb.toString();
    }

    @Nullable
    private static String lastThumbnail(@Nullable JSONObject thumbnailObj) {
        if (thumbnailObj == null) {
            return null;
        }
        JSONArray thumbs = thumbnailObj.optJSONArray("thumbnails");
        if (thumbs == null || thumbs.length() == 0) {
            return null;
        }
        JSONObject last = thumbs.optJSONObject(thumbs.length() - 1);
        return last != null ? last.optString("url", null) : null;
    }

    @Nullable
    private static String extractValue(String json, String prefix) {
        int pos = json.indexOf(prefix);
        if (pos < 0) {
            return null;
        }
        int start = pos + prefix.length();
        int end = json.indexOf('"', start);
        return end > start ? json.substring(start, end) : null;
    }

    private static long parseLong(String value) {
        try {
            return Long.parseLong(value.trim());
        } catch (Exception e) {
            return 0;
        }
    }

    // endregion

    // region Disk cache (type only, to filter "Continue watching" after a restart)

    private static SharedPreferences getPrefs() {
        Context context = GlobalPreferences.context();
        return context != null ? context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) : null;
    }

    private static void persistInfo(MusicInfo info) {
        SharedPreferences prefs = getPrefs();
        if (prefs == null) {
            return;
        }
        if (prefs.getAll().size() > PREFS_MAX_ENTRIES) {
            prefs.edit().clear().apply();
        }
        try {
            JSONObject obj = new JSONObject();
            obj.put("v", 2);
            if (info.type != null) obj.put("t", info.type);
            if (info.category != null) obj.put("c", info.category);
            obj.put("cp", info.categoryPending);
            obj.put("m", info.isMusic);
            if (info.title != null) obj.put("ti", info.title);
            if (info.artist != null) obj.put("ar", info.artist);
            if (info.durationSec > 0) obj.put("d", info.durationSec);
            if (info.thumbnailUrl != null) obj.put("th", info.thumbnailUrl);
            if (info.audioVideoId != null) obj.put("aid", info.audioVideoId);
            if (info.audioDurationSec > 0) obj.put("ad", info.audioDurationSec);
            if (info.audioThumbnailUrl != null) obj.put("ath", info.audioThumbnailUrl);
            if (info.album != null) obj.put("al", info.album);
            prefs.edit().putString(info.videoId, obj.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    @Nullable
    private static MusicInfo restoreInfo(String videoId) {
        SharedPreferences prefs = getPrefs();
        String value = prefs != null ? prefs.getString(videoId, null) : null;
        if (value == null) {
            return null;
        }
        if (value.startsWith("{")) {
            try {
                JSONObject obj = new JSONObject(value);
                MusicInfo info = new MusicInfo(videoId);
                info.partial = false;
                info.type = obj.optString("t", null);
                info.category = obj.optString("c", null);
                info.categoryPending = obj.optBoolean("cp", false);
                info.isMusic = obj.optBoolean("m", false);
                info.title = obj.optString("ti", null);
                info.artist = obj.optString("ar", null);
                info.durationSec = obj.optLong("d", 0);
                info.thumbnailUrl = obj.optString("th", null);
                info.audioVideoId = obj.optString("aid", null);
                info.audioDurationSec = obj.optLong("ad", 0);
                info.audioThumbnailUrl = obj.optString("ath", null);
                info.album = obj.optString("al", null);
                return info;
            } catch (Exception ignored) {
                return null;
            }
        }
        String[] parts = value.split("\\|", -1);
        MusicInfo info = new MusicInfo(videoId);
        info.partial = true;
        info.type = parts.length > 0 && !parts[0].isEmpty() ? parts[0] : null;
        info.isMusic = parts.length > 1 && "1".equals(parts[1]);
        info.audioVideoId = parts.length > 2 && !parts[2].isEmpty() ? parts[2] : null;
        return info;
    }

    // endregion
}
