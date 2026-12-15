package com.liskovsoft.smartyoutubetv2.common.misc;

import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.Log;
import android.util.LruCache;

import androidx.annotation.Nullable;

import com.liskovsoft.sharedutils.okhttp.OkHttpManager;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.youtubeapi.music.YtMusicApi;
import com.liskovsoft.youtubeapi.music.YtMusicApi.MusicInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 2026 Multi-Provider Karaoke Lyrics Engine (LiMusic + Metrolist architecture):
 * - Parallel Tier 1 word-synced providers: Limusic, Boidu, SimpMusic, Lrc.Red, Paxsenix, Unison
 * - Parallel Tier 2 line-synced/fallback providers: LRCLIB, YouTube Music (ANDROID_MUSIC), Netease (YRC/LRC), KuGou
 * - Progressive UI delivery (shows first synced hit fast, upgrades seamlessly to word-synced when ready)
 * - Persistent 30-day disk cache + 7-day negative cache + per-track sync offset & source picker
 * - Automatic Music Video retiming via YouTube timedtext captions when watching an OMV clip in video mode
 */
public class LyricsService {
    private static final String TAG = "LyricsService";
    private static final String USER_AGENT = "SmartTube/32.72 (AndroidTV)";

    private static final long GRACE_FOR_WORD_SYNC_MS = 750L;
    private static final long OVERALL_FETCH_CAP_MS = 4_800L;
    private static final long ALTERNATIVES_TAIL_MS = 900L;

    // Unbounded queue coordinator executor (never drops callbacks silently!)
    private static final ExecutorService sCoordinatorExecutor = new ThreadPoolExecutor(
            2, 4, 30L, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>());

    // Provider worker pool (parallel HTTP calls across up to 10 providers)
    private static final ExecutorService sProviderPool = new ThreadPoolExecutor(
            6, 16, 30L, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>());

    private static volatile OkHttpClient sHttpClient;

    private static OkHttpClient getHttpClient() {
        OkHttpClient client = sHttpClient;
        if (client == null) {
            synchronized (LyricsService.class) {
                client = sHttpClient;
                if (client == null) {
                    client = OkHttpManager.instance().getClient().newBuilder()
                            .connectTimeout(5, TimeUnit.SECONDS)
                            .readTimeout(6, TimeUnit.SECONDS)
                            .writeTimeout(5, TimeUnit.SECONDS)
                            .build();
                    sHttpClient = client;
                }
            }
        }
        return client;
    }

    private static final Handler sMainHandler = new Handler(Looper.getMainLooper());
    private static final LruCache<String, LyricsResult> sMemoryCache = new LruCache<>(128);
    private static final AtomicLong sRequestSeq = new AtomicLong(0);

    // Regex patterns
    private static final Pattern LRC_LINE_PATTERN = Pattern.compile("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?]");
    private static final Pattern LRC_OFFSET_PATTERN = Pattern.compile("\\[offset\\s*:\\s*([+-]?\\d+)\\s*]", Pattern.CASE_INSENSITIVE);
    private static final Pattern ELRC_WORD_PATTERN = Pattern.compile("<(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?>([^<]*)");
    private static final Pattern YRC_LINE_PATTERN = Pattern.compile("^\\[(\\d+),(\\d+)](.*)$");
    private static final Pattern YRC_WORD_PATTERN = Pattern.compile("\\((\\d+),(\\d+),\\d+\\)([^\\(]*)");
    private static final Pattern TTML_P_PATTERN = Pattern.compile("<p\\b([^>]*)>(.*?)</p>", Pattern.DOTALL);
    private static final Pattern ATTR_PATTERN = Pattern.compile("([a-zA-Z0-9_:-]+)\\s*=\\s*\"([^\"]*)\"");
    private static final Pattern XML_ENTITY_DEC = Pattern.compile("&#(\\d+);");
    private static final Pattern XML_ENTITY_HEX = Pattern.compile("&#x([0-9a-fA-F]+);");

    private static final Pattern PARENS_NOISE_PATTERN = Pattern.compile(
            "(?i)\\s*[\\(\\[](?:official\\s*(?:music\\s*)?(?:video|audio|lyric|lyrics|visualizer|mv|hd|4k)|"
                    + "clip\\s*officiel|vid[eé]o\\s*officielle|audio\\s*officiel|paroles|lyrics?|"
                    + "hd|hq|4k|8k|remastered(?:\\s*\\d{4})?|explicit|clean\\s*version|"
                    + "topic|visualizer|mv|m/v|music\\s*video|lyric\\s*video|live(?:\\s*at[^\\)\\]]*)?|"
                    + "feat\\.?[^\\)\\]]*|ft\\.?[^\\)\\]]*|prod\\.?[^\\)\\]]*|with\\s+lyrics)[\\)\\]]");
    private static final Pattern PIPE_NOISE_PATTERN = Pattern.compile("\\s*[|•·]\\s*.*$");
    private static final Pattern FEAT_INLINE_PATTERN = Pattern.compile("(?i)\\s+(?:feat\\.?|ft\\.?|featuring)\\s+.*$");
    private static final Pattern ARTIST_SUFFIX_PATTERN = Pattern.compile(
            "(?i)\\s*(?:-\\s*topic|vevo|official|officiel|music|records|entertainment|tv)$");

    // region Data models

    public static final class LyricWord {
        public final String text;
        public final long startMs;
        public final long endMs;

        public LyricWord(String text, long startMs, long endMs) {
            this.text = text;
            this.startMs = startMs;
            this.endMs = endMs;
        }
    }

    public static final class LyricLine {
        public final long startTimeMs;
        public final long endTimeMs;
        public final String text;
        @Nullable
        public final List<LyricWord> words;
        public final boolean isBackground;
        @Nullable
        public final String agent;

        public LyricLine(long startTimeMs, String text) {
            this(startTimeMs, 0L, text, null, false, null);
        }

        public LyricLine(long startTimeMs, long endTimeMs, String text, @Nullable List<LyricWord> words) {
            this(startTimeMs, endTimeMs, text, words, false, null);
        }

        public LyricLine(long startTimeMs, long endTimeMs, String text,
                         @Nullable List<LyricWord> words, boolean isBackground, @Nullable String agent) {
            this.startTimeMs = startTimeMs;
            this.endTimeMs = endTimeMs;
            this.text = text;
            this.words = words;
            this.isBackground = isBackground;
            this.agent = agent;
        }
    }

    public static final class LyricsResult {
        public final List<LyricLine> lines;
        public final boolean isSynced;
        public final boolean hasWordSync;
        public final boolean isInstrumental;
        public final String source;
        public final long retimedOffsetMs;
        public final List<LyricsResult> alternatives;

        public LyricsResult(List<LyricLine> lines, boolean isSynced, boolean hasWordSync, String source) {
            this(lines, isSynced, hasWordSync, false, source, 0L, null);
        }

        public LyricsResult(List<LyricLine> lines, boolean isSynced, boolean hasWordSync,
                            boolean isInstrumental, String source, long retimedOffsetMs,
                            @Nullable List<LyricsResult> alternatives) {
            this.lines = lines != null ? lines : Collections.emptyList();
            this.isSynced = isSynced;
            this.hasWordSync = hasWordSync;
            this.isInstrumental = isInstrumental;
            this.source = source != null ? source : "";
            this.retimedOffsetMs = retimedOffsetMs;
            this.alternatives = alternatives != null ? alternatives : Collections.emptyList();
        }

        public boolean isEmpty() {
            return lines == null || lines.isEmpty();
        }

        public LyricsResult withAlternatives(List<LyricsResult> alts) {
            return new LyricsResult(lines, isSynced, hasWordSync, isInstrumental, source, retimedOffsetMs, alts);
        }

        public static LyricsResult empty() {
            return new LyricsResult(Collections.emptyList(), false, false, false, "", 0L, null);
        }

        public static LyricsResult instrumental(String source) {
            return new LyricsResult(Collections.emptyList(), true, false, true, source, 0L, null);
        }
    }

    public interface LyricsCallback {
        void onLyricsLoaded(@Nullable LyricsResult result);
    }

    // endregion

    // region Music classification helpers

    public static boolean isMusicVideo(@Nullable Video video) {
        return MusicHelper.isMusic(video);
    }

    public static boolean isAudioTrack(@Nullable Video video) {
        return MusicHelper.isAudioStage(video);
    }

    public static String getCleanArtist(@Nullable Video video) {
        if (video == null) {
            return "";
        }
        String raw = video.getAuthor();
        if (raw == null || raw.trim().isEmpty()) {
            CharSequence second = video.getSecondTitle();
            if (second != null) {
                raw = second.toString().split("[•·|]")[0].trim();
            }
        }
        return cleanArtist(raw);
    }

    public static String[] extractArtistAndTrack(String rawTitle, String fallbackArtist) {
        String title = rawTitle != null ? rawTitle.trim() : "";
        String artist = fallbackArtist != null ? fallbackArtist.trim() : "";

        title = PIPE_NOISE_PATTERN.matcher(title).replaceAll("").trim();
        title = PARENS_NOISE_PATTERN.matcher(title).replaceAll("").trim();

        String[] separators = {" - ", " – ", " — ", " : "};
        for (String sep : separators) {
            int idx = title.indexOf(sep);
            if (idx > 0 && idx < title.length() - sep.length()) {
                String left = title.substring(0, idx).trim();
                String right = title.substring(idx + sep.length()).trim();
                if (!left.isEmpty() && !right.isEmpty()) {
                    artist = cleanArtist(left);
                    title = cleanTrack(right);
                    return new String[]{artist, title};
                }
            }
        }

        return new String[]{cleanArtist(artist), cleanTrack(title)};
    }

    /**
     * Stable key used for disk cache, per-track manual sync offset, and preferred source selection.
     * Distinguishes video-mode OMV clips from swapped audio-stage songs so retimed lyrics don't collide.
     */
    public static String getTrackKey(@Nullable Video video) {
        if (video == null) {
            return "";
        }
        String playedId = MusicHelper.getPlayedId(video);
        if (playedId != null && !playedId.isEmpty()) {
            boolean isVideoModeClip = MusicHelper.canToggleVideoMode(video) && MusicHelper.isVideoMode(video.videoId);
            return isVideoModeClip ? playedId + ":video" : playedId;
        }
        String[] pair = extractArtistAndTrack(video.getTitle(), getCleanArtist(video));
        return (pair[0] + "|" + pair[1]).toLowerCase(Locale.ROOT);
    }

    // endregion

    // region Public fetch / prefetch / source selection

    public static void prefetch(@Nullable Video video) {
        if (video == null) {
            return;
        }
        fetchLyricsInternal(video, 0L, false, true, null);
    }

    public static void fetchLyrics(@Nullable Video video, LyricsCallback callback) {
        fetchLyrics(video, 0L, false, callback);
    }

    public static void fetchLyrics(@Nullable Video video, long durationMs, LyricsCallback callback) {
        fetchLyrics(video, durationMs, false, callback);
    }

    public static void fetchLyrics(@Nullable Video video, long durationMs, boolean forceRefresh, LyricsCallback callback) {
        fetchLyricsInternal(video, durationMs, forceRefresh, false, callback);
    }

    /**
     * Switches the active lyrics for {@code video} to one of its cached alternatives and remembers the choice.
     */
    @Nullable
    public static LyricsResult selectAlternativeSource(@Nullable Video video, @Nullable LyricsResult current, String sourceName) {
        if (video == null || current == null || sourceName == null || sourceName.isEmpty()) {
            return current;
        }
        String key = getTrackKey(video);
        LyricsDiskCache.setPreferredSource(key, sourceName);

        LyricsResult chosen = null;
        if (sourceName.equals(current.source)) {
            chosen = current;
        } else if (current.alternatives != null) {
            for (LyricsResult alt : current.alternatives) {
                if (alt != null && sourceName.equals(alt.source)) {
                    chosen = alt;
                    break;
                }
            }
        }
        if (chosen != null) {
            LyricsResult updated = chosen.withAlternatives(current.alternatives);
            if (!key.isEmpty()) {
                sMemoryCache.put(key, updated);
                sCoordinatorExecutor.execute(() -> LyricsDiskCache.put(key, updated));
            }
            return updated;
        }
        return current;
    }

    private static void fetchLyricsInternal(@Nullable Video video, long durationMs, boolean forceRefresh,
                                            boolean isPrefetch, @Nullable LyricsCallback callback) {
        if (video == null) {
            deliverMain(callback, LyricsResult.empty());
            return;
        }

        final long reqId = isPrefetch ? -1L : sRequestSeq.incrementAndGet();

        sCoordinatorExecutor.execute(() -> {
            try {
                // 1. Resolve MusicInfo FIRST so playedId, clean title/artist, and song duration are accurate BEFORE cache lookup
                MusicInfo ytm = MusicHelper.getInfo(video);
                if (ytm == null || ytm.partial) {
                    MusicInfo loaded = MusicHelper.loadInfoFast(video);
                    if (loaded != null) {
                        ytm = loaded;
                    }
                }

                String playedId = MusicHelper.getPlayedId(video);
                if (playedId == null || playedId.isEmpty()) {
                    playedId = video.videoId;
                }
                String audioId = (ytm != null && ytm.hasAudioVersion()) ? ytm.audioVideoId : playedId;
                boolean isVideoModeOmv = ytm != null && ytm.isOfficialVideo()
                        && (!MusicHelper.isAudioSwapped(video));

                String artist;
                String track;
                String album = null;
                long durSec = durationMs > 0 ? Math.round(durationMs / 1000.0) : 0L;

                if (ytm != null && ytm.isMusic && !ytm.partial && ytm.title != null && !ytm.title.isEmpty()) {
                    track = ytm.isOfficialVideo() || YtMusicApi.TYPE_USER_VIDEO.equals(ytm.type)
                            ? cleanTrack(YtMusicApi.cleanTitle(ytm.title, ytm.artist))
                            : ytm.title.trim();
                    artist = cleanArtist(ytm.artist != null ? YtMusicApi.cleanArtist(ytm.artist) : "");
                    album = ytm.album;
                    if (durSec <= 0) {
                        durSec = MusicHelper.isAudioSwapped(video) && ytm.audioDurationSec > 0
                                ? ytm.audioDurationSec : ytm.durationSec;
                    }
                } else {
                    String[] extracted = extractArtistAndTrack(video.getTitle(), getCleanArtist(video));
                    artist = extracted[0];
                    track = extracted[1];
                }

                // Studio duration for provider matching (when watching an OMV clip, studio song duration matches providers much better!)
                long studioDurSec = (ytm != null && ytm.audioDurationSec > 0) ? ytm.audioDurationSec : durSec;
                long clipDurSec = (ytm != null && ytm.durationSec > 0) ? ytm.durationSec : durSec;

                if (track.isEmpty()) {
                    deliverIfCurrent(reqId, callback, LyricsResult.empty());
                    return;
                }

                final String cacheKey = getTrackKey(video);
                final String preferredSource = LyricsDiskCache.getPreferredSource(cacheKey);

                // 2. Check RAM cache
                if (!forceRefresh && !cacheKey.isEmpty()) {
                    LyricsResult mem = sMemoryCache.get(cacheKey);
                    if (mem != null) {
                        LyricsResult picked = applyPreferredSource(mem, preferredSource);
                        deliverIfCurrent(reqId, callback, picked);
                        return;
                    }
                }

                // 3. Check Disk cache (hits + negative misses)
                if (!forceRefresh && !cacheKey.isEmpty()) {
                    LyricsDiskCache.DiskEntry disk = LyricsDiskCache.get(cacheKey);
                    if (disk != null) {
                        if (disk.isNegativeMiss) {
                            LyricsResult empty = LyricsResult.empty();
                            sMemoryCache.put(cacheKey, empty);
                            deliverIfCurrent(reqId, callback, empty);
                            return;
                        }
                        if (disk.result != null) {
                            LyricsResult picked = applyPreferredSource(disk.result, preferredSource);
                            sMemoryCache.put(cacheKey, picked);
                            deliverIfCurrent(reqId, callback, picked);
                            return;
                        }
                    }
                }

                if (forceRefresh && !cacheKey.isEmpty()) {
                    sMemoryCache.remove(cacheKey);
                    LyricsDiskCache.invalidate(cacheKey);
                }

                if (!isCurrent(reqId)) {
                    return;
                }

                // 4. Launch all providers in parallel!
                final String fArtist = artist;
                final String fTrack = track;
                final String fAlbum = album;
                final long fStudioDur = studioDurSec;
                final String fPlayedId = playedId;
                final String fAudioId = audioId;
                final MusicInfo fYtm = ytm;

                CompletionService<LyricsResult> ecs = new ExecutorCompletionService<>(sProviderPool);
                List<Future<LyricsResult>> futures = new ArrayList<>();

                // Tier 1: Exact LiMusic word-synced providers + Boidu & Paxsenix (SimpMusic removed)
                if (fAudioId != null && !fAudioId.isEmpty()) {
                    futures.add(ecs.submit(() -> fetchFromLimusic(fAudioId, fTrack, fArtist, fStudioDur)));
                    futures.add(ecs.submit(() -> fetchFromUnison(fAudioId, fPlayedId, fTrack, fArtist, fStudioDur)));
                }
                futures.add(ecs.submit(() -> fetchFromLyricsPlus(fTrack, fArtist, fAlbum, fStudioDur)));
                futures.add(ecs.submit(() -> fetchFromLrcRed(fTrack, fArtist, fStudioDur)));
                futures.add(ecs.submit(() -> fetchFromBoidu(fTrack, fArtist, fStudioDur)));
                futures.add(ecs.submit(() -> fetchFromPaxsenix(fTrack, fArtist, fStudioDur)));

                // Tier 2: Line-synced & multi-language fallbacks (LiMusic order)
                futures.add(ecs.submit(() -> fetchFromLrclib(fArtist, fTrack, fAlbum, fStudioDur)));
                if (fPlayedId != null && !fPlayedId.isEmpty()) {
                    futures.add(ecs.submit(() -> fetchFromYouTubeMusic(fPlayedId, fYtm)));
                }
                futures.add(ecs.submit(() -> fetchFromNetease(fArtist, fTrack, fStudioDur)));
                futures.add(ecs.submit(() -> fetchFromKuGou(fArtist, fTrack, fStudioDur)));

                Map<String, LyricsResult> bySource = new LinkedHashMap<>();
                LyricsResult bestWordSynced = null;
                LyricsResult bestLineSynced = null;
                LyricsResult bestPlain = null;
                LyricsResult instrumentalHit = null;
                LyricsResult preferredHit = null;

                LyricsResult lastDelivered = null;
                long startTime = System.currentTimeMillis();
                long firstLineSyncedAt = 0L;
                long firstWordSyncedAt = 0L;
                int total = futures.size();

                for (int done = 0; done < total; done++) {
                    if (!isCurrent(reqId)) {
                        cancelAll(futures);
                        return;
                    }

                    long elapsed = System.currentTimeMillis() - startTime;
                    long remainingCap = OVERALL_FETCH_CAP_MS - elapsed;
                    if (remainingCap <= 0) {
                        break;
                    }

                    // Once we already have a great word-synced result (and preferred if requested),
                    // only wait a short tail to gather alternatives for the Source Picker.
                    long waitMs = remainingCap;
                    boolean haveDesired = (preferredSource != null)
                            ? (preferredHit != null)
                            : (bestWordSynced != null);
                    if (haveDesired) {
                        long tailLeft = ALTERNATIVES_TAIL_MS - (System.currentTimeMillis() - firstWordSyncedAt);
                        if (tailLeft <= 0) {
                            break;
                        }
                        waitMs = Math.min(waitMs, tailLeft);
                    } else if (bestLineSynced != null && lastDelivered == null) {
                        long graceLeft = GRACE_FOR_WORD_SYNC_MS - (System.currentTimeMillis() - firstLineSyncedAt);
                        if (graceLeft <= 0) {
                            // Grace window expired -> progressively deliver line-synced right away!
                            lastDelivered = bestLineSynced;
                            deliverIfCurrent(reqId, callback, maybeRetime(bestLineSynced, isVideoModeOmv, video.videoId, clipDurSec, fStudioDur));
                        } else {
                            waitMs = Math.min(waitMs, graceLeft);
                        }
                    }

                    Future<LyricsResult> f;
                    try {
                        f = ecs.poll(Math.max(40L, waitMs), TimeUnit.MILLISECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }

                    if (f == null) {
                        // Poll timed out on grace window or tail window
                        if (bestLineSynced != null && lastDelivered == null && !haveDesired) {
                            lastDelivered = bestLineSynced;
                            deliverIfCurrent(reqId, callback, maybeRetime(bestLineSynced, isVideoModeOmv, video.videoId, clipDurSec, fStudioDur));
                            done--; // keep collecting remaining futures within overall cap
                            continue;
                        }
                        break;
                    }

                    LyricsResult r = null;
                    try {
                        r = f.get();
                    } catch (Throwable ignored) {
                    }

                    if (r == null) {
                        continue;
                    }
                    if (r.isInstrumental) {
                        instrumentalHit = r;
                        if (!r.source.isEmpty()) {
                            bySource.put(r.source, r);
                        }
                        continue;
                    }
                    if (r.isEmpty()) {
                        continue;
                    }

                    bySource.put(r.source, r);

                    if (preferredSource != null && preferredSource.equals(r.source)) {
                        preferredHit = r;
                        if (firstWordSyncedAt == 0L) {
                            firstWordSyncedAt = System.currentTimeMillis();
                        }
                    }

                    if (r.hasWordSync) {
                        if (bestWordSynced == null || providerPriority(r) < providerPriority(bestWordSynced)) {
                            bestWordSynced = r;
                        }
                        if (firstWordSyncedAt == 0L) {
                            firstWordSyncedAt = System.currentTimeMillis();
                        }
                    } else if (r.isSynced) {
                        if (bestLineSynced == null || providerPriority(r) < providerPriority(bestLineSynced)) {
                            bestLineSynced = r;
                        }
                        if (firstLineSyncedAt == 0L) {
                            firstLineSyncedAt = System.currentTimeMillis();
                        }
                    } else {
                        if (bestPlain == null || providerPriority(r) < providerPriority(bestPlain)) {
                            bestPlain = r;
                        }
                    }

                    // Progressive immediate delivery on preferred or first word-synced hit!
                    LyricsResult immediate = preferredHit != null ? preferredHit : bestWordSynced;
                    if (immediate != null && (lastDelivered == null || (!lastDelivered.hasWordSync && immediate.hasWordSync)
                            || (preferredHit != null && lastDelivered != preferredHit))) {
                        lastDelivered = immediate;
                        LyricsResult retimed = maybeRetime(immediate, isVideoModeOmv, video.videoId, clipDurSec, fStudioDur);
                        List<LyricsResult> altsNow = buildSortedAlternatives(bySource);
                        deliverIfCurrent(reqId, callback, retimed.withAlternatives(altsNow));
                    }
                }

                cancelAll(futures);

                // Pick final winner
                LyricsResult winner;
                if (preferredHit != null) {
                    winner = preferredHit;
                } else if (bestWordSynced != null) {
                    winner = bestWordSynced;
                } else if (bestLineSynced != null) {
                    winner = bestLineSynced;
                } else if (instrumentalHit != null) {
                    winner = instrumentalHit;
                } else if (bestPlain != null) {
                    winner = bestPlain;
                } else {
                    winner = LyricsResult.empty();
                }

                if (!winner.isEmpty() && winner.isSynced) {
                    winner = maybeRetime(winner, isVideoModeOmv, video.videoId, clipDurSec, fStudioDur);
                }

                List<LyricsResult> alternatives = buildSortedAlternatives(bySource);
                if (!alternatives.isEmpty()) {
                    winner = winner.withAlternatives(alternatives);
                }

                // Persist to RAM + disk cache (including negative cache if all providers missed)
                if (!cacheKey.isEmpty()) {
                    sMemoryCache.put(cacheKey, winner);
                    LyricsDiskCache.put(cacheKey, winner);
                }

                Log.i(TAG, "Resolved lyrics for \"" + fArtist + " - " + fTrack + "\" -> "
                        + (winner.isInstrumental ? "INSTRUMENTAL (" + winner.source + ")"
                        : winner.isEmpty() ? "NONE"
                        : winner.source + " (word=" + winner.hasWordSync + ", sync=" + winner.isSynced
                        + ", lines=" + winner.lines.size() + ", alts=" + alternatives.size()
                        + (winner.retimedOffsetMs != 0 ? ", retimed=" + winner.retimedOffsetMs + "ms" : "") + ")"));

                // Deliver final result (updates alternatives list or delivers final fallback)
                boolean needFinalDeliver = lastDelivered == null
                        || !winner.source.equals(lastDelivered.source)
                        || winner.hasWordSync != lastDelivered.hasWordSync
                        || winner.alternatives.size() != lastDelivered.alternatives.size();
                if (needFinalDeliver) {
                    deliverIfCurrent(reqId, callback, winner);
                }
            } catch (Throwable t) {
                Log.w(TAG, "Lyrics fetch failed: " + t.getMessage());
                deliverIfCurrent(reqId, callback, LyricsResult.empty());
            }
        });
    }

    private static LyricsResult maybeRetime(LyricsResult result, boolean isVideoModeOmv,
                                            @Nullable String clipVideoId, long clipDurSec, long studioDurSec) {
        if (!isVideoModeOmv || clipVideoId == null || clipVideoId.isEmpty()
                || result == null || !result.isSynced || result.isEmpty() || result.retimedOffsetMs != 0L) {
            return result;
        }
        // Only spend network call retiming if clip duration actually differs from studio song duration (> 4s),
        // or if studio duration wasn't known (typical for OMV clips with skits/intros).
        boolean durationMismatch = (studioDurSec <= 0) || (clipDurSec > 0 && Math.abs(clipDurSec - studioDurSec) > 4L);
        if (!durationMismatch) {
            return result;
        }
        return MusicVideoLyricsRetimer.retimeForMusicVideo(getHttpClient(), clipVideoId, result);
    }

    private static LyricsResult applyPreferredSource(LyricsResult cached, @Nullable String preferredSource) {
        if (preferredSource == null || preferredSource.isEmpty() || preferredSource.equals(cached.source)) {
            return cached;
        }
        if (cached.alternatives != null) {
            for (LyricsResult alt : cached.alternatives) {
                if (alt != null && preferredSource.equals(alt.source)) {
                    return alt.withAlternatives(cached.alternatives);
                }
            }
        }
        return cached;
    }

    private static List<LyricsResult> buildSortedAlternatives(Map<String, LyricsResult> bySource) {
        if (bySource.isEmpty()) {
            return Collections.emptyList();
        }
        List<LyricsResult> list = new ArrayList<>(bySource.values());
        Collections.sort(list, Comparator.comparingInt(LyricsService::providerPriority));
        return list;
    }

    private static int providerPriority(LyricsResult r) {
        int tier = r.hasWordSync ? 0 : (r.isSynced ? 100 : (r.isInstrumental ? 180 : 200));
        switch (r.source) {
            case "Limusic": return tier + 1;
            case "Unison": return tier + 2;
            case "LyricsPlus": return tier + 3;
            case "Lrc.Red": return tier + 4;
            case "Boidu": return tier + 5;
            case "Paxsenix": return tier + 6;
            case "LRCLIB": return tier + 7;
            case "YouTube Music": return tier + 8;
            case "Netease": return tier + 9;
            case "KuGou": return tier + 10;
            default: return tier + 20;
        }
    }

    private static boolean isCurrent(long reqId) {
        return reqId < 0 || reqId == sRequestSeq.get();
    }

    private static void deliverIfCurrent(long reqId, @Nullable LyricsCallback callback, LyricsResult result) {
        if (callback == null || !isCurrent(reqId)) {
            return;
        }
        deliverMain(callback, result);
    }

    private static void deliverMain(@Nullable LyricsCallback callback, LyricsResult result) {
        if (callback == null) {
            return;
        }
        sMainHandler.post(() -> callback.onLyricsLoaded(result));
    }

    private static void cancelAll(List<Future<LyricsResult>> futures) {
        for (Future<LyricsResult> f : futures) {
            if (!f.isDone()) {
                f.cancel(true);
            }
        }
    }

    // endregion

    // region Provider 1: Limusic (Cloudflare edge, word-synced TTML / JSON / eLRC)

    @Nullable
    private static LyricsResult fetchFromLimusic(String videoId, String track, String artist, long durationSec) {
        try {
            StringBuilder url = new StringBuilder("https://lyrics.limusic.app/v1/lyrics/")
                    .append(URLEncoder.encode(videoId, "UTF-8"))
                    .append("?title=").append(URLEncoder.encode(track, "UTF-8"))
                    .append("&artist=").append(URLEncoder.encode(artist, "UTF-8"));
            if (durationSec > 0) {
                url.append("&duration=").append(durationSec);
            }
            String body = httpGet(url.toString());
            if (body == null || body.isEmpty()) {
                return null;
            }
            if (body.trim().startsWith("<")) {
                return parseTtml(body, "Limusic");
            }
            JSONObject obj = new JSONObject(body);
            return parseGenericLyricsJson(obj, "Limusic");
        } catch (Throwable ignored) {
            return null;
        }
    }

    // endregion

    // region Provider 2: Boidu (Apple Music TTML word-synced)

    @Nullable
    private static LyricsResult fetchFromBoidu(String track, String artist, long durationSec) {
        if (track.isEmpty()) {
            return null;
        }
        try {
            StringBuilder url = new StringBuilder("https://lyrics-api.boidu.dev/getLyrics?s=")
                    .append(URLEncoder.encode(track, "UTF-8"))
                    .append("&a=").append(URLEncoder.encode(artist, "UTF-8"));
            if (durationSec > 0) {
                url.append("&d=").append(durationSec);
            }
            String body = httpGet(url.toString());
            if (body == null || body.isEmpty()) {
                return null;
            }
            JSONObject obj = new JSONObject(body);
            // Sanity check metadata if returned
            String respArtist = obj.optString("artist", "");
            if (!artist.isEmpty() && !respArtist.isEmpty() && !artistMatches(artist, respArtist)) {
                return null;
            }
            String ttml = obj.optString("ttml", "");
            if (!ttml.isEmpty()) {
                return parseTtml(ttml, "Boidu");
            }
            return parseGenericLyricsJson(obj, "Boidu");
        } catch (Throwable ignored) {
            return null;
        }
    }

    // endregion

    // region Provider 3: LyricsPlus (LiMusic's Apple Music KPOE word-synced backend)

    @Nullable
    private static LyricsResult fetchFromLyricsPlus(String track, String artist, @Nullable String album, long durationSec) {
        if (track.isEmpty()) {
            return null;
        }
        try {
            StringBuilder url = new StringBuilder("https://lyricsplus.binimum.org/v2/lyrics/get?title=")
                    .append(URLEncoder.encode(track, "UTF-8"))
                    .append("&artist=").append(URLEncoder.encode(artist, "UTF-8"));
            if (album != null && !album.isEmpty()) {
                url.append("&album=").append(URLEncoder.encode(album, "UTF-8"));
            }
            if (durationSec > 0) {
                url.append("&duration=").append(durationSec);
            }
            String body = httpGet(url.toString());
            if (body == null || body.isEmpty()) {
                return null;
            }
            JSONObject root = new JSONObject(body);
            JSONObject meta = root.optJSONObject("metadata");
            if (meta != null && durationSec > 0) {
                String totalDurStr = meta.optString("totalDuration", "");
                if (!totalDurStr.isEmpty()) {
                    long theirMs = parseTtmlTimeMs(totalDurStr);
                    if (theirMs > 0 && Math.abs(durationSec - (theirMs / 1000.0)) > 6.0) {
                        return null;
                    }
                }
            }

            JSONArray arr = root.optJSONArray("lyrics");
            if (arr == null || arr.length() == 0) {
                return null;
            }

            boolean isWordTimed = "Word".equalsIgnoreCase(root.optString("type", ""));
            List<LyricLine> lines = new ArrayList<>();
            boolean hasRealWordSync = false;
            int distinctNonZeroStarts = 0;
            long lastSeenStart = -1L;

            for (int i = 0; i < arr.length(); i++) {
                JSONObject l = arr.optJSONObject(i);
                if (l == null) continue;
                long timeMs = l.optLong("time", 0L);
                long durMs = l.optLong("duration", 0L);
                long endMs = durMs > 0 ? (timeMs + durMs) : 0L;
                String text = unescapeXml(l.optString("text", "")).replaceAll("\\s+", " ").trim();

                JSONObject element = l.optJSONObject("element");
                String agent = null;
                boolean isBg = false;
                if (element != null) {
                    if (element.optBoolean("isBackground", false)) {
                        isBg = true;
                    }
                    String singer = element.optString("singer", "");
                    if (!singer.isEmpty()) {
                        agent = singer;
                    } else if (element.optBoolean("oppositeTurn", false)) {
                        agent = "v2";
                    }
                }

                List<LyricWord> words = null;
                JSONArray syllabus = l.optJSONArray("syllabus");
                if (isWordTimed && syllabus != null && syllabus.length() > 0) {
                    words = new ArrayList<>(syllabus.length());
                    StringBuilder sb = new StringBuilder();
                    for (int j = 0; j < syllabus.length(); j++) {
                        JSONObject w = syllabus.optJSONObject(j);
                        if (w == null) continue;
                        String rawW = unescapeXml(w.optString("text", ""));
                        if (rawW.isEmpty()) continue;
                        long ws = w.optLong("time", timeMs);
                        long wDur = w.optLong("duration", 0L);
                        long we = wDur > 0 ? (ws + wDur) : -1L;
                        // Preserve Apple syllable spacing exactly (syllables without trailing space stay joined!)
                        String cleanW = rawW.replaceAll("\\s{2,}", " ");
                        if (sb.length() > 0 && sb.charAt(sb.length() - 1) == ' ' && cleanW.startsWith(" ")) {
                            cleanW = cleanW.substring(1);
                        }
                        if (cleanW.isEmpty()) continue;
                        words.add(new LyricWord(cleanW, ws, we));
                        sb.append(cleanW);
                    }
                    // Fill any missing syllable endMs from next syllable startMs or line endMs
                    for (int j = 0; j < words.size(); j++) {
                        LyricWord cw = words.get(j);
                        if (cw.endMs <= cw.startMs) {
                            long we = (j + 1 < words.size() && words.get(j + 1).startMs > cw.startMs)
                                    ? words.get(j + 1).startMs
                                    : (endMs > cw.startMs ? endMs : cw.startMs + 600L);
                            words.set(j, new LyricWord(cw.text, cw.startMs, we));
                        }
                    }
                    if (!words.isEmpty()) {
                        hasRealWordSync = true;
                        String rebuilt = sb.toString().replaceAll("\\s+", " ").trim();
                        if (!rebuilt.isEmpty()) {
                            text = rebuilt;
                        }
                    } else {
                        words = null;
                    }
                }

                if (timeMs > 0 && timeMs != lastSeenStart) {
                    distinctNonZeroStarts++;
                    lastSeenStart = timeMs;
                }
                if (text.isEmpty()) {
                    if (timeMs > 0) {
                        lines.add(new LyricLine(timeMs, endMs, "♪", null, false, null));
                    }
                    continue;
                }
                lines.add(new LyricLine(timeMs, endMs, text, words, isBg, agent));
            }

            if (lines.isEmpty()) {
                return null;
            }
            // Guard against Apple untimed lyrics stamped all at 0ms (LiMusic #539)
            if (distinctNonZeroStarts < 2 && lines.size() > 1) {
                return new LyricsResult(lines, false, false, false, "LyricsPlus", 0L, null);
            }
            Collections.sort(lines, Comparator.comparingLong(l -> l.startTimeMs));
            finalizeLineWords(lines);
            return new LyricsResult(lines, true, hasRealWordSync, false, "LyricsPlus", 0L, null);
        } catch (Throwable ignored) {
            return null;
        }
    }

    // endregion

    // region Provider 4: Lrc.Red (Apple Music ISRC word-synced eLRC)

    @Nullable
    private static LyricsResult fetchFromLrcRed(String track, String artist, long durationSec) {
        if (track.isEmpty()) {
            return null;
        }
        try {
            String q = (artist.isEmpty() ? track : artist + " " + track).trim();
            String searchUrl = "https://lrc.red/search.json?q=" + URLEncoder.encode(q, "UTF-8");
            String body = httpGet(searchUrl);
            if (body == null || body.isEmpty()) {
                return null;
            }
            JSONArray items;
            String trimmed = body.trim();
            if (trimmed.startsWith("[")) {
                items = new JSONArray(trimmed);
            } else {
                JSONObject obj = new JSONObject(trimmed);
                items = obj.optJSONArray("hits");
                if (items == null) items = obj.optJSONArray("results");
                if (items == null) items = obj.optJSONArray("data");
                if (items == null) items = obj.optJSONArray("tracks");
            }
            if (items == null || items.length() == 0) {
                return null;
            }

            String bestIsrc = null;
            int bestScore = -1;
            for (int i = 0; i < Math.min(items.length(), 10); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null) continue;
                String isrc = item.optString("isrc", "");
                if (isrc.isEmpty()) continue;
                String itemTitle = item.optString("title", item.optString("name", ""));
                String itemArtist = item.optString("artist", item.optString("artistName", ""));
                if (!titleMatches(track, itemTitle)) continue;
                if (!artist.isEmpty() && !itemArtist.isEmpty() && !artistMatches(artist, itemArtist)) continue;

                double rawDur = item.optDouble("duration", 0.0);
                long itemDur = rawDur > 10_000.0 ? Math.round(rawDur / 1000.0) : Math.round(rawDur);
                if (durationSec > 0 && itemDur > 0 && Math.abs(itemDur - durationSec) > 8L) continue;

                int score = 100;
                if (durationSec > 0 && itemDur > 0) {
                    score -= (int) Math.min(40, Math.abs(itemDur - durationSec) * 4);
                }
                if (score > bestScore) {
                    bestScore = score;
                    bestIsrc = isrc;
                }
            }

            if (bestIsrc == null) {
                return null;
            }
            String lrc = httpGet("https://lrc.red/s/" + URLEncoder.encode(bestIsrc, "UTF-8") + ".lrc");
            if (lrc != null && !lrc.isEmpty()) {
                return parseLrc(lrc, "Lrc.Red");
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    // endregion

    // region Provider 5: Paxsenix (Apple Music TTML / Syllable JSON)

    @Nullable
    private static LyricsResult fetchFromPaxsenix(String track, String artist, long durationSec) {
        if (track.isEmpty()) {
            return null;
        }
        try {
            String q = (artist.isEmpty() ? track : artist + " " + track).trim();
            String searchBody = httpGet("https://lyrics.paxsenix.org/apple-music/search?q=" + URLEncoder.encode(q, "UTF-8"));
            if (searchBody == null || searchBody.isEmpty()) {
                return null;
            }
            JSONArray results;
            String trimmed = searchBody.trim();
            if (trimmed.startsWith("[")) {
                results = new JSONArray(trimmed);
            } else {
                JSONObject obj = new JSONObject(trimmed);
                results = obj.optJSONArray("results");
                if (results == null) results = obj.optJSONArray("data");
            }
            if (results == null || results.length() == 0) {
                return null;
            }

            String bestId = null;
            int bestScore = -1;
            for (int i = 0; i < Math.min(results.length(), 8); i++) {
                JSONObject item = results.optJSONObject(i);
                if (item == null) continue;
                String id = item.optString("id", "");
                if (id.isEmpty()) continue;
                String itemTitle = item.optString("songName", item.optString("name", item.optString("title", "")));
                String itemArtist = item.optString("artistName", item.optString("artist", ""));
                if (!titleMatches(track, itemTitle)) continue;
                if (!artist.isEmpty() && !itemArtist.isEmpty() && !artistMatches(artist, itemArtist)) continue;

                long itemDur = item.optLong("duration", 0L);
                if (itemDur > 10_000L) itemDur = Math.round(itemDur / 1000.0);
                if (durationSec > 0 && itemDur > 0 && Math.abs(itemDur - durationSec) > 8L) continue;

                int score = 100;
                if (durationSec > 0 && itemDur > 0) {
                    score -= (int) Math.min(40, Math.abs(itemDur - durationSec) * 4);
                }
                if (score > bestScore) {
                    bestScore = score;
                    bestId = id;
                }
            }

            if (bestId == null) {
                return null;
            }
            String lyricsBody = httpGet("https://lyrics.paxsenix.org/apple-music/lyrics?id=" + URLEncoder.encode(bestId, "UTF-8"));
            if (lyricsBody == null || lyricsBody.isEmpty()) {
                return null;
            }
            if (lyricsBody.trim().startsWith("<")) {
                return parseTtml(lyricsBody, "Paxsenix");
            }
            return parseGenericLyricsJson(new JSONObject(lyricsBody), "Paxsenix");
        } catch (Throwable ignored) {
        }
        return null;
    }

    // endregion

    // region Provider 6: Unison (BetterLyrics — exact LiMusic endpoint unison.betterlyrics.org/lyrics)

    @Nullable
    private static LyricsResult fetchFromUnison(String audioId, @Nullable String playedId,
                                                String track, String artist, long durationSec) {
        try {
            if (audioId != null && !audioId.isEmpty()) {
                LyricsResult r = fetchUnisonUrl("https://unison.betterlyrics.org/lyrics?v="
                        + URLEncoder.encode(audioId, "UTF-8"));
                if (r != null && !r.isEmpty()) {
                    return r;
                }
            }
            if (playedId != null && !playedId.isEmpty() && !playedId.equals(audioId)) {
                LyricsResult r = fetchUnisonUrl("https://unison.betterlyrics.org/lyrics?v="
                        + URLEncoder.encode(playedId, "UTF-8"));
                if (r != null && !r.isEmpty()) {
                    return r;
                }
            }
            if (!track.isEmpty()) {
                StringBuilder url = new StringBuilder("https://unison.betterlyrics.org/lyrics?song=")
                        .append(URLEncoder.encode(track, "UTF-8"));
                if (!artist.isEmpty()) {
                    url.append("&artist=").append(URLEncoder.encode(artist, "UTF-8"));
                }
                if (durationSec > 0) {
                    url.append("&duration=").append(durationSec);
                }
                return fetchUnisonUrl(url.toString());
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    @Nullable
    private static LyricsResult fetchUnisonUrl(String url) throws Exception {
        String body = httpGet(url);
        if (body == null || body.isEmpty()) {
            return null;
        }
        JSONObject obj = new JSONObject(body);
        // Official Unison wire shape: { "data": { "lyrics": "...", "format": "ttml"|"lrc"|"plain" } }
        JSONObject data = obj.optJSONObject("data");
        if (data != null) {
            String rawLyrics = data.optString("lyrics", "");
            String format = data.optString("format", "");
            if (!rawLyrics.isEmpty() && !"null".equalsIgnoreCase(rawLyrics)) {
                if ("plain".equalsIgnoreCase(format)) {
                    return parsePlain(rawLyrics, "Unison");
                }
                String trimmed = rawLyrics.trim();
                if ("ttml".equalsIgnoreCase(format) || trimmed.startsWith("<") || trimmed.contains("<p ")) {
                    LyricsResult res = parseTtml(rawLyrics, "Unison");
                    if (res != null && !res.isEmpty()) {
                        return res;
                    }
                }
                LyricsResult res = parseLrc(rawLyrics, "Unison");
                if (res != null && !res.isEmpty()) {
                    return res;
                }
            }
        }
        String ttml = obj.optString("ttml", "");
        if (!ttml.isEmpty()) {
            LyricsResult res = parseTtml(ttml, "Unison");
            if (res != null && !res.isEmpty()) {
                return res;
            }
        }
        String lrc = obj.optString("lrc", "");
        if (!lrc.isEmpty()) {
            return parseLrc(lrc, "Unison");
        }
        return parseGenericLyricsJson(obj, "Unison");
    }

    // endregion

    // region Provider 7: LRCLIB (with instrumental flag + relaxed multi-artist matching)

    @Nullable
    private static LyricsResult fetchFromLrclib(String artist, String track, @Nullable String album, long durationSec) {
        try {
            // 1. Exact GET when artist + track + duration are known
            if (!artist.isEmpty() && durationSec > 0) {
                StringBuilder url = new StringBuilder("https://lrclib.net/api/get?artist_name=")
                        .append(URLEncoder.encode(artist, "UTF-8"))
                        .append("&track_name=").append(URLEncoder.encode(track, "UTF-8"))
                        .append("&duration=").append(durationSec);
                if (album != null && !album.isEmpty()) {
                    url.append("&album_name=").append(URLEncoder.encode(album, "UTF-8"));
                }
                String body = httpGet(url.toString());
                if (body != null && !body.isEmpty()) {
                    JSONObject obj = new JSONObject(body);
                    if (obj.optBoolean("instrumental", false)) {
                        return LyricsResult.instrumental("LRCLIB");
                    }
                    LyricsResult res = parseLrclibObject(obj);
                    if (res != null && !res.isEmpty()) {
                        return res;
                    }
                }
            }

            // 2. Search fallback
            String query = (artist.isEmpty() ? track : artist + " " + track).trim();
            String searchBody = httpGet("https://lrclib.net/api/search?q=" + URLEncoder.encode(query, "UTF-8"));
            if (searchBody == null || searchBody.isEmpty()) {
                return null;
            }
            JSONArray arr = new JSONArray(searchBody);
            JSONObject bestObj = null;
            int bestScore = -1;
            boolean sawExactInstrumental = false;

            for (int i = 0; i < Math.min(arr.length(), 15); i++) {
                JSONObject item = arr.optJSONObject(i);
                if (item == null) continue;
                String itemTrack = item.optString("trackName", "");
                String itemArtist = item.optString("artistName", "");
                if (!titleMatches(track, itemTrack)) continue;
                if (!artist.isEmpty() && !artistMatches(artist, itemArtist)) continue;

                double itemDur = item.optDouble("duration", 0);
                if (durationSec > 0 && itemDur > 0 && Math.abs(itemDur - durationSec) > 10.0) {
                    continue;
                }
                if (item.optBoolean("instrumental", false)) {
                    sawExactInstrumental = true;
                    continue;
                }

                String synced = item.optString("syncedLyrics", "");
                String plain = item.optString("plainLyrics", "");
                boolean hasSynced = !synced.isEmpty() && !"null".equalsIgnoreCase(synced);
                boolean hasPlain = !plain.isEmpty() && !"null".equalsIgnoreCase(plain);
                if (!hasSynced && !hasPlain) continue;

                int score = hasSynced ? 200 : 80;
                if (durationSec > 0 && itemDur > 0) {
                    score -= (int) Math.min(50, Math.abs(itemDur - durationSec) * 5);
                }
                if (score > bestScore) {
                    bestScore = score;
                    bestObj = item;
                }
            }

            if (bestObj != null) {
                return parseLrclibObject(bestObj);
            }
            if (sawExactInstrumental) {
                return LyricsResult.instrumental("LRCLIB");
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    @Nullable
    private static LyricsResult parseLrclibObject(JSONObject obj) {
        String synced = obj.optString("syncedLyrics", "");
        if (!synced.isEmpty() && !"null".equalsIgnoreCase(synced)) {
            LyricsResult r = parseLrc(synced, "LRCLIB");
            if (r != null && !r.isEmpty()) {
                return r;
            }
        }
        String plain = obj.optString("plainLyrics", "");
        if (!plain.isEmpty() && !"null".equalsIgnoreCase(plain)) {
            return parsePlain(plain, "LRCLIB");
        }
        return null;
    }

    // endregion

    // region Provider 8: YouTube Music (ANDROID_MUSIC 8.25.52 with real endTimesMs)

    @Nullable
    private static LyricsResult fetchFromYouTubeMusic(String playedId, @Nullable MusicInfo cachedInfo) {
        try {
            MusicInfo info = cachedInfo;
            if (info == null || info.lyricsBrowseId == null) {
                info = YtMusicApi.getMusicInfo(playedId);
            }
            if (info == null || info.lyricsBrowseId == null) {
                return null;
            }
            YtMusicApi.YtLyrics yt = YtMusicApi.getLyrics(info.lyricsBrowseId);
            if (yt == null || yt.lines.isEmpty()) {
                return null;
            }
            List<LyricLine> lines = new ArrayList<>();
            if (yt.synced && yt.timesMs.size() == yt.lines.size()) {
                for (int i = 0; i < yt.lines.size(); i++) {
                    String text = yt.lines.get(i) != null ? yt.lines.get(i).trim() : "";
                    if (text.isEmpty()) continue;
                    long start = yt.timesMs.get(i);
                    long end = (i < yt.endTimesMs.size() && yt.endTimesMs.get(i) > start)
                            ? yt.endTimesMs.get(i) : 0L;
                    lines.add(new LyricLine(start, end, text, null, false, null));
                }
                if (lines.isEmpty()) {
                    return null;
                }
                finalizeLineWords(lines);
                return new LyricsResult(lines, true, false, false, "YouTube Music", 0L, null);
            } else {
                for (String text : yt.lines) {
                    if (text != null && !text.trim().isEmpty()) {
                        lines.add(new LyricLine(0L, text.trim()));
                    }
                }
                return lines.isEmpty() ? null : new LyricsResult(lines, false, false, false, "YouTube Music", 0L, null);
            }
        } catch (Throwable ignored) {
            return null;
        }
    }

    // endregion

    // region Provider 9: Netease (YRC word-synced -> klyric -> LRC)

    @Nullable
    private static LyricsResult fetchFromNetease(String artist, String track, long durationSec) {
        try {
            String keyword = (artist.isEmpty() ? track : artist + " " + track).trim();
            String searchUrl = "https://music.xianqiao.wang/neteaseapiv2/search?keywords="
                    + URLEncoder.encode(keyword, "UTF-8") + "&type=1&limit=6";
            String searchJson = httpGet(searchUrl);
            if (searchJson == null || searchJson.isEmpty()) {
                return null;
            }
            JSONObject root = new JSONObject(searchJson);
            JSONObject result = root.optJSONObject("result");
            if (result == null) return null;
            JSONArray songs = result.optJSONArray("songs");
            if (songs == null || songs.length() == 0) return null;

            long bestId = -1L;
            int bestScore = -1;
            for (int i = 0; i < songs.length(); i++) {
                JSONObject song = songs.optJSONObject(i);
                if (song == null) continue;
                String sName = song.optString("name", "");
                if (!titleMatches(track, sName)) continue;

                StringBuilder sArtists = new StringBuilder();
                JSONArray artistsArr = song.optJSONArray("artists");
                if (artistsArr != null) {
                    for (int j = 0; j < artistsArr.length(); j++) {
                        JSONObject a = artistsArr.optJSONObject(j);
                        if (a != null) {
                            if (sArtists.length() > 0) sArtists.append(" ");
                            sArtists.append(a.optString("name", ""));
                        }
                    }
                }
                if (!artist.isEmpty() && !artistMatches(artist, sArtists.toString())) continue;

                long durMs = song.optLong("duration", 0L);
                long durS = durMs > 0 ? Math.round(durMs / 1000.0) : 0L;
                if (durationSec > 0 && durS > 0 && Math.abs(durS - durationSec) > 8L) continue;

                int score = 100;
                if (durationSec > 0 && durS > 0) {
                    score -= (int) Math.min(40, Math.abs(durS - durationSec) * 4);
                }
                if (score > bestScore) {
                    bestScore = score;
                    bestId = song.optLong("id", -1L);
                }
            }
            if (bestId <= 0) {
                return null;
            }

            // Try official endpoint with yv=1 first for true word-synced YRC, fallback to mirror
            String lyricJson = httpGet("https://music.163.com/api/song/lyric?id=" + bestId + "&lv=1&kv=1&yv=1&tv=-1");
            if (lyricJson == null || lyricJson.isEmpty() || !lyricJson.contains("lyric")) {
                lyricJson = httpGet("https://music.xianqiao.wang/neteaseapiv2/lyric?id=" + bestId);
            }
            if (lyricJson == null || lyricJson.isEmpty()) {
                return null;
            }
            JSONObject lyricRoot = new JSONObject(lyricJson);

            // 1. Word-synced YRC
            JSONObject yrcObj = lyricRoot.optJSONObject("yrc");
            if (yrcObj != null) {
                String yrc = yrcObj.optString("lyric", "");
                if (!yrc.isEmpty()) {
                    LyricsResult res = parseNeteaseYrc(yrc, "Netease");
                    if (res != null && !res.isEmpty()) {
                        return res;
                    }
                }
            }

            // 2. Standard LRC
            JSONObject lrcObj = lyricRoot.optJSONObject("lrc");
            if (lrcObj != null) {
                String lrc = lrcObj.optString("lyric", "");
                if (!lrc.isEmpty()) {
                    return parseLrc(lrc, "Netease");
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    // endregion

    // region Provider 10: KuGou (Search + Base64 LRC download)

    @Nullable
    private static LyricsResult fetchFromKuGou(String artist, String track, long durationSec) {
        if (track.isEmpty()) {
            return null;
        }
        try {
            String kw = (artist.isEmpty() ? track : artist + " - " + track).trim();
            long durMs = durationSec > 0 ? durationSec * 1000L : 0L;
            StringBuilder searchUrl = new StringBuilder("https://krcs.kugou.com/search?ver=1&man=yes&client=mobi&keyword=")
                    .append(URLEncoder.encode(kw, "UTF-8"));
            if (durMs > 0) {
                searchUrl.append("&duration=").append(durMs);
            }
            String body = httpGet(searchUrl.toString());
            if (body == null || body.isEmpty()) {
                return null;
            }
            JSONObject root = new JSONObject(body);
            JSONArray candidates = root.optJSONArray("candidates");
            if (candidates == null || candidates.length() == 0) {
                return null;
            }

            JSONObject best = null;
            int bestScore = -1;
            for (int i = 0; i < Math.min(candidates.length(), 6); i++) {
                JSONObject c = candidates.optJSONObject(i);
                if (c == null) continue;
                String song = c.optString("song", "");
                String singer = c.optString("singer", "");
                if (!titleMatches(track, song)) continue;
                if (!artist.isEmpty() && !singer.isEmpty() && !artistMatches(artist, singer)) continue;
                long cDur = c.optLong("duration", 0L);
                if (durMs > 0 && cDur > 0 && Math.abs(cDur - durMs) > 8_000L) continue;

                int score = c.optInt("score", 50);
                if (score > bestScore) {
                    bestScore = score;
                    best = c;
                }
            }
            if (best == null) {
                return null;
            }

            String id = best.optString("id", "");
            String accessKey = best.optString("accesskey", "");
            if (id.isEmpty() || accessKey.isEmpty()) {
                return null;
            }

            String dlUrl = "https://krcs.kugou.com/download?ver=1&client=pc&id="
                    + URLEncoder.encode(id, "UTF-8")
                    + "&accesskey=" + URLEncoder.encode(accessKey, "UTF-8")
                    + "&fmt=lrc&charset=utf8";
            String dlBody = httpGet(dlUrl);
            if (dlBody == null || dlBody.isEmpty()) {
                return null;
            }
            JSONObject dlObj = new JSONObject(dlBody);
            String contentB64 = dlObj.optString("content", "");
            if (contentB64.isEmpty()) {
                return null;
            }
            byte[] decoded = Base64.decode(contentB64, Base64.DEFAULT);
            String lrc = new String(decoded, StandardCharsets.UTF_8);
            return parseLrc(lrc, "KuGou");
        } catch (Throwable ignored) {
            return null;
        }
    }

    // endregion

    // region Generic JSON parser (Limusic / Paxsenix / Unison JSON shapes)

    @Nullable
    private static LyricsResult parseGenericLyricsJson(JSONObject obj, String source) {
        if (obj == null) return null;

        if (obj.optBoolean("instrumental", false)) {
            return LyricsResult.instrumental(source);
        }

        String ttml = obj.optString("ttml", "");
        if (!ttml.isEmpty() && !"null".equalsIgnoreCase(ttml)) {
            LyricsResult r = parseTtml(ttml, source);
            if (r != null && !r.isEmpty()) return r;
        }

        for (String key : new String[]{"elrc", "richSyncLyrics", "syncedLyrics", "lrc"}) {
            String val = obj.optString(key, "");
            if (!val.isEmpty() && !"null".equalsIgnoreCase(val)) {
                LyricsResult r = parseLrc(val, source);
                if (r != null && !r.isEmpty()) return r;
            }
        }

        // Structured JSON line arrays (Paxsenix `content[]`, Limusic `lines[]`, BetterLyrics `lyrics[]`)
        JSONArray arr = obj.optJSONArray("content");
        if (arr == null) arr = obj.optJSONArray("lines");
        if (arr == null) arr = obj.optJSONArray("lyrics");
        if (arr != null && arr.length() > 0) {
            LyricsResult r = parseStructuredJsonLines(arr, source);
            if (r != null && !r.isEmpty()) return r;
        }

        String plain = obj.optString("plainLyrics", obj.optString("lyricsText", ""));
        if (!plain.isEmpty() && !"null".equalsIgnoreCase(plain)) {
            return parsePlain(plain, source);
        }
        return null;
    }

    @Nullable
    private static LyricsResult parseStructuredJsonLines(JSONArray arr, String source) {
        List<LyricLine> lines = new ArrayList<>();
        boolean hasRealWordSync = false;
        int nonZeroTimedLines = 0;

        for (int i = 0; i < arr.length(); i++) {
            JSONObject item = arr.optJSONObject(i);
            if (item == null) continue;

            long startMs = readTimeMs(item, "time_ms", "start_ms", "startTimeMs", "timestamp", "time", "start", "begin", "startTime");
            long endMs = readTimeMs(item, "end_time_ms", "end_ms", "endTimeMs", "endtime", "end", "endTime");
            boolean isBg = item.optBoolean("is_background", false)
                    || item.optBoolean("isBackground", false)
                    || item.optBoolean("background", false);
            String agent = item.optString("oppositeTurn", "").equalsIgnoreCase("true") ? "v2"
                    : item.optString("agent", null);

            List<LyricWord> words = new ArrayList<>();
            List<LyricWord> bgInlineWords = new ArrayList<>();
            StringBuilder lineText = new StringBuilder();
            StringBuilder bgInlineText = new StringBuilder();

            // Limusic `words[]` (snake_case `start_ms`/`end_ms`/`bg`), Paxsenix `text[]`, BetterLyrics `syllabus[]`
            JSONArray wordArr = item.optJSONArray("words");
            if (wordArr == null) wordArr = item.optJSONArray("text");
            if (wordArr == null) wordArr = item.optJSONArray("syllabus");

            if (wordArr != null && wordArr.length() > 0) {
                // First pass: parse raw word texts and explicit start/end timestamps without guessing end = lineEnd
                List<String> rawLeadTexts = new ArrayList<>();
                List<Long> rawLeadStarts = new ArrayList<>();
                List<Long> rawLeadEnds = new ArrayList<>();
                List<Boolean> rawLeadPart = new ArrayList<>();

                List<String> rawBgTexts = new ArrayList<>();
                List<Long> rawBgStarts = new ArrayList<>();
                List<Long> rawBgEnds = new ArrayList<>();
                List<Boolean> rawBgPart = new ArrayList<>();

                int validTimedWords = 0;
                for (int j = 0; j < wordArr.length(); j++) {
                    JSONObject wObj = wordArr.optJSONObject(j);
                    if (wObj == null) continue;
                    String rawWt = unescapeXml(wObj.optString("text", wObj.optString("word", "")));
                    String trimmedWt = rawWt.replaceAll("\\s+", " ").trim();
                    if (trimmedWt.isEmpty()) continue;
                    long ws = readTimeMs(wObj, "start_ms", "time_ms", "startTimeMs", "timestamp", "time", "start", "startTime");
                    long we = readTimeMs(wObj, "end_ms", "end_time_ms", "endTimeMs", "endtime", "end", "endTime");
                    if (ws > 0 || we > 0) {
                        validTimedWords++;
                    }
                    if (ws <= 0) ws = startMs;
                    boolean isWordBg = wObj.optBoolean("bg", false) || wObj.optBoolean("isBackground", false);
                    // Preserve explicit syllable join (`part: true`) or trailing-no-space CJK/joined fragments
                    boolean isPart = wObj.has("part") && wObj.optBoolean("part", false);

                    if (isWordBg && !isBg) {
                        rawBgTexts.add(trimmedWt);
                        rawBgStarts.add(ws);
                        rawBgEnds.add(we > ws ? we : -1L);
                        rawBgPart.add(isPart);
                    } else {
                        rawLeadTexts.add(trimmedWt);
                        rawLeadStarts.add(ws);
                        rawLeadEnds.add(we > ws ? we : -1L);
                        rawLeadPart.add(isPart);
                    }
                }

                // Second pass (exact LiMusic LyricMotion.kt `endOf(i)` rule):
                // explicit endMs -> else next word's startMs -> else line endMs -> else startMs + 600ms
                resolveJsonWordList(rawLeadTexts, rawLeadStarts, rawLeadEnds, rawLeadPart, endMs, words, lineText);
                resolveJsonWordList(rawBgTexts, rawBgStarts, rawBgEnds, rawBgPart, endMs, bgInlineWords, bgInlineText);

                if ((!words.isEmpty() || !bgInlineWords.isEmpty()) && validTimedWords > 0) {
                    hasRealWordSync = true;
                    if (!words.isEmpty()) {
                        if (startMs <= 0) startMs = words.get(0).startMs;
                        if (endMs <= startMs) endMs = words.get(words.size() - 1).endMs;
                    } else if (!bgInlineWords.isEmpty()) {
                        if (startMs <= 0) startMs = bgInlineWords.get(0).startMs;
                        if (endMs <= startMs) endMs = bgInlineWords.get(bgInlineWords.size() - 1).endMs;
                    }
                }
            } else {
                String txt = unescapeXml(item.optString("text", item.optString("words", item.optString("line", ""))))
                        .replaceAll("\\s+", " ").trim();
                lineText.append(txt);
            }

            if (startMs > 0 || endMs > 0) {
                nonZeroTimedLines++;
            }

            String finalTxt = lineText.toString().replaceAll("\\s+", " ").trim();
            if (!finalTxt.isEmpty()) {
                lines.add(new LyricLine(startMs, endMs, finalTxt, words.isEmpty() ? null : words, isBg, agent));
            } else if (startMs > 0 && bgInlineWords.isEmpty()) {
                // Limusic Lyrics marks explicit instrumental breaks with a timed empty line
                lines.add(new LyricLine(startMs, endMs, "♪", null, false, null));
            }

            if (!bgInlineWords.isEmpty()) {
                String bgTxt = bgInlineText.toString().replaceAll("\\s+", " ").trim();
                if (!bgTxt.isEmpty()) {
                    long bgStart = bgInlineWords.get(0).startMs;
                    long bgEnd = bgInlineWords.get(bgInlineWords.size() - 1).endMs;
                    lines.add(new LyricLine(bgStart, bgEnd, bgTxt, bgInlineWords, true, agent));
                }
            }

            // Optional attached background vocal lines (Paxsenix `backgroundText`)
            JSONArray bgArr = item.optJSONArray("backgroundText");
            if (bgArr != null && bgArr.length() > 0) {
                List<String> bgT = new ArrayList<>();
                List<Long> bgS = new ArrayList<>();
                List<Long> bgE = new ArrayList<>();
                List<Boolean> bgP = new ArrayList<>();
                for (int j = 0; j < bgArr.length(); j++) {
                    JSONObject wObj = bgArr.optJSONObject(j);
                    if (wObj == null) continue;
                    String wt = unescapeXml(wObj.optString("text", "")).replaceAll("\\s+", " ").trim();
                    if (wt.isEmpty()) continue;
                    long ws = readTimeMs(wObj, "start_ms", "time_ms", "startTimeMs", "timestamp", "start");
                    long we = readTimeMs(wObj, "end_ms", "end_time_ms", "endTimeMs", "endtime", "end");
                    if (ws <= 0) ws = startMs;
                    bgT.add(wt);
                    bgS.add(ws);
                    bgE.add(we > ws ? we : -1L);
                    bgP.add(wObj.has("part") && wObj.optBoolean("part", false));
                }
                List<LyricWord> bgWords = new ArrayList<>();
                StringBuilder bgSb = new StringBuilder();
                resolveJsonWordList(bgT, bgS, bgE, bgP, endMs, bgWords, bgSb);
                String bgTxt = bgSb.toString().replaceAll("\\s+", " ").trim();
                if (!bgTxt.isEmpty() && !bgWords.isEmpty()) {
                    long bgStart = bgWords.get(0).startMs;
                    long bgEnd = bgWords.get(bgWords.size() - 1).endMs;
                    lines.add(new LyricLine(bgStart, bgEnd, bgTxt, bgWords, true, agent));
                }
            }
        }

        if (lines.isEmpty()) return null;
        // Sanity guard: if multiple lines exist but almost none parsed a real non-zero timestamp,
        // NEVER report them as synced (prevents jumping straight to the last line!).
        boolean validTiming = (lines.size() == 1) ? (nonZeroTimedLines > 0) : (nonZeroTimedLines >= Math.max(2, lines.size() / 2));
        if (!validTiming) {
            return null;
        }
        Collections.sort(lines, Comparator.comparingLong(l -> l.startTimeMs));
        finalizeLineWords(lines);
        return new LyricsResult(lines, true, hasRealWordSync, false, source, 0L, null);
    }

    /**
     * Resolves clean single-spaced words & exact end timestamps following LiMusic's `LyricMotion.kt`:
     * explicit endMs -> else next word's startMs -> else line endMs -> else startMs + 600ms.
     */
    private static void resolveJsonWordList(List<String> texts, List<Long> starts, List<Long> ends,
                                            List<Boolean> parts, long lineEndMs,
                                            List<LyricWord> outWords, StringBuilder outText) {
        int n = texts.size();
        for (int i = 0; i < n; i++) {
            String t = texts.get(i);
            long ws = starts.get(i);
            long we = ends.get(i);
            if (we <= ws) {
                if (i + 1 < n && starts.get(i + 1) > ws) {
                    we = starts.get(i + 1);
                } else if (lineEndMs > ws) {
                    we = lineEndMs;
                } else {
                    we = ws + 600L;
                }
            }
            boolean isPart = parts.get(i);
            boolean needSpace = !isPart && i < n - 1 && !containsCjk(t);
            String token = needSpace ? (t + " ") : t;
            outWords.add(new LyricWord(token, ws, we));
            outText.append(token);
        }
    }

    private static long readTimeMs(JSONObject obj, String... keys) {
        for (String key : keys) {
            if (!obj.has(key) || obj.isNull(key)) continue;
            Object v = obj.opt(key);
            if (v instanceof Number) {
                double d = ((Number) v).doubleValue();
                // Some APIs return seconds as floats (e.g. 12.45), others milliseconds (>= 1000 or int)
                if (v instanceof Double || v instanceof Float) {
                    return d < 2000.0 && d != Math.floor(d) ? Math.round(d * 1000.0) : Math.round(d);
                }
                return Math.round(d);
            } else if (v instanceof String) {
                String s = ((String) v).trim();
                if (!s.isEmpty()) {
                    long parsed = parseTtmlTimeMs(s);
                    if (parsed >= 0) return parsed;
                }
            }
        }
        return 0L;
    }

    // endregion

    // region Robust TTML Parser (nested x-bg, ttm:agent, leading/trailing text, missing ends, numeric entities)

    @Nullable
    private static LyricsResult parseTtml(String ttml, String source) {
        if (ttml == null || ttml.isEmpty()) {
            return null;
        }
        List<LyricLine> lines = new ArrayList<>();
        boolean hasRealWordSync = false;

        Matcher pMatcher = TTML_P_PATTERN.matcher(ttml);
        while (pMatcher.find()) {
            String pAttrs = pMatcher.group(1);
            String pInner = pMatcher.group(2);

            long pBegin = parseTtmlTimeMs(extractAttr(pAttrs, "begin"));
            long pEnd = parseTtmlTimeMs(extractAttr(pAttrs, "end"));
            if (pBegin < 0) continue;
            String agent = extractAttr(pAttrs, "ttm:agent");

            TtmlParseBucket mainBucket = new TtmlParseBucket();
            List<TtmlParseBucket> bgBuckets = new ArrayList<>();
            parseTtmlContent(pInner, pBegin, pEnd, false, mainBucket, bgBuckets);

            LyricLine mainLine = buildTtmlLine(mainBucket, pBegin, pEnd, false, agent);
            if (mainLine != null) {
                if (mainBucket.hasTimedSpans) hasRealWordSync = true;
                lines.add(mainLine);
            }

            for (TtmlParseBucket bg : bgBuckets) {
                LyricLine bgLine = buildTtmlLine(bg, bg.firstBegin >= 0 ? bg.firstBegin : pBegin,
                        bg.lastEnd > 0 ? bg.lastEnd : pEnd, true, agent);
                if (bgLine != null) {
                    if (bg.hasTimedSpans) hasRealWordSync = true;
                    lines.add(bgLine);
                }
            }
        }

        if (lines.isEmpty()) {
            return null;
        }
        Collections.sort(lines, Comparator.comparingLong(l -> l.startTimeMs));
        finalizeLineWords(lines);
        return new LyricsResult(lines, true, hasRealWordSync, false, source, 0L, null);
    }

    private static final class TtmlParseBucket {
        final List<LyricWord> rawWords = new ArrayList<>();
        final StringBuilder fullText = new StringBuilder();
        boolean hasTimedSpans = false;
        long firstBegin = -1L;
        long lastEnd = 0L;
    }

    /**
     * Depth-aware span walker inside a TTML &lt;p&gt; element.
     * Cleanly separates nested &lt;span ttm:role="x-bg"&gt; background vocals from the main line
     * instead of truncating at the first inner &lt;/span&gt;, and preserves bare text outside spans.
     */
    private static void parseTtmlContent(String inner, long parentBegin, long parentEnd, boolean inBg,
                                         TtmlParseBucket mainBucket, List<TtmlParseBucket> bgBuckets) {
        int pos = 0;
        int len = inner.length();
        while (pos < len) {
            int lt = inner.indexOf('<', pos);
            if (lt < 0) {
                appendBareText(inner.substring(pos), parentBegin, parentEnd, mainBucket);
                break;
            }
            if (lt > pos) {
                appendBareText(inner.substring(pos, lt), parentBegin, parentEnd, mainBucket);
            }
            int gt = inner.indexOf('>', lt);
            if (gt < 0) break;

            String tag = inner.substring(lt + 1, gt).trim();
            if (tag.startsWith("/") || tag.startsWith("!") || tag.startsWith("?")) {
                pos = gt + 1;
                continue;
            }
            boolean selfClosing = tag.endsWith("/");
            if (tag.toLowerCase(Locale.ROOT).startsWith("br")) {
                appendBareText(" ", parentBegin, parentEnd, mainBucket);
                pos = gt + 1;
                continue;
            }
            if (selfClosing) {
                pos = gt + 1;
                continue;
            }

            // Check if this is a <span ...> tag
            if (tag.length() >= 4 && tag.substring(0, 4).equalsIgnoreCase("span")
                    && (tag.length() == 4 || Character.isWhitespace(tag.charAt(4)))) {
                String attrs = tag.substring(4);
                int closeIdx = findMatchingCloseSpan(inner, gt + 1);
                if (closeIdx < 0) {
                    pos = gt + 1;
                    continue;
                }
                String childInner = inner.substring(gt + 1, closeIdx);
                long sBegin = parseTtmlTimeMs(extractAttr(attrs, "begin"));
                long sEnd = parseTtmlTimeMs(extractAttr(attrs, "end"));
                String role = extractAttr(attrs, "ttm:role");
                boolean isBgSpan = "x-bg".equalsIgnoreCase(role);

                if (isBgSpan && !inBg) {
                    TtmlParseBucket bg = new TtmlParseBucket();
                    long bgStart = sBegin >= 0 ? sBegin : parentBegin;
                    long bgEnd = sEnd > 0 ? sEnd : parentEnd;
                    parseTtmlContent(childInner, bgStart, bgEnd, true, bg, bgBuckets);
                    if (bg.fullText.toString().trim().length() > 0) {
                        bgBuckets.add(bg);
                    }
                } else if (childInner.contains("<span")) {
                    // Nested wrapper span (e.g., styling span around timed word spans)
                    long effStart = sBegin >= 0 ? sBegin : parentBegin;
                    long effEnd = sEnd > 0 ? sEnd : parentEnd;
                    parseTtmlContent(childInner, effStart, effEnd, inBg, mainBucket, bgBuckets);
                } else {
                    String text = unescapeXml(childInner.replaceAll("<[^>]+>", ""));
                    if (!text.isEmpty()) {
                        long effBegin = sBegin >= 0 ? sBegin : parentBegin;
                        long effEnd = sEnd > 0 ? sEnd : -1L; // filled in buildTtmlLine if missing
                        if (sBegin >= 0) {
                            mainBucket.hasTimedSpans = true;
                        }
                        if (mainBucket.firstBegin < 0 || (effBegin >= 0 && effBegin < mainBucket.firstBegin)) {
                            mainBucket.firstBegin = effBegin;
                        }
                        if (effEnd > mainBucket.lastEnd) {
                            mainBucket.lastEnd = effEnd;
                        }
                        mainBucket.rawWords.add(new LyricWord(text, effBegin, effEnd));
                        mainBucket.fullText.append(text);
                    }
                }
                pos = closeIdx + 7; // skip "</span>"
            } else {
                pos = gt + 1;
            }
        }
    }

    private static int findMatchingCloseSpan(String s, int fromIndex) {
        int depth = 1;
        int i = fromIndex;
        int len = s.length();
        while (i < len) {
            int nextOpen = indexOfTag(s, "<span", i);
            int nextClose = indexOfIgnoreCase(s, "</span>", i);
            if (nextClose < 0) return -1;
            if (nextOpen >= 0 && nextOpen < nextClose) {
                int gt = s.indexOf('>', nextOpen);
                if (gt > nextOpen && s.charAt(gt - 1) != '/') {
                    depth++;
                }
                i = (gt >= 0 ? gt + 1 : nextOpen + 5);
            } else {
                depth--;
                if (depth == 0) {
                    return nextClose;
                }
                i = nextClose + 7;
            }
        }
        return -1;
    }

    private static int indexOfTag(String s, String tagLower, int from) {
        int len = s.length();
        int tLen = tagLower.length();
        int i = from;
        while (i <= len - tLen) {
            int idx = indexOfIgnoreCase(s, tagLower, i);
            if (idx < 0) return -1;
            int after = idx + tLen;
            if (after >= len || Character.isWhitespace(s.charAt(after)) || s.charAt(after) == '>' || s.charAt(after) == '/') {
                return idx;
            }
            i = after;
        }
        return -1;
    }

    private static int indexOfIgnoreCase(String s, String needleLower, int from) {
        int nLen = needleLower.length();
        int max = s.length() - nLen;
        for (int i = from; i <= max; i++) {
            if (s.regionMatches(true, i, needleLower, 0, nLen)) {
                return i;
            }
        }
        return -1;
    }

    private static void appendBareText(String raw, long parentBegin, long parentEnd, TtmlParseBucket bucket) {
        String text = unescapeXml(raw);
        if (text.isEmpty()) return;
        // Preserve inter-span whitespace on previous word so words stay separated
        if (text.trim().isEmpty()) {
            if (!bucket.rawWords.isEmpty()) {
                int last = bucket.rawWords.size() - 1;
                LyricWord prev = bucket.rawWords.get(last);
                if (!prev.text.endsWith(" ")) {
                    bucket.rawWords.set(last, new LyricWord(prev.text + " ", prev.startMs, prev.endMs));
                }
            }
            if (bucket.fullText.length() > 0 && bucket.fullText.charAt(bucket.fullText.length() - 1) != ' ') {
                bucket.fullText.append(' ');
            }
            return;
        }
        bucket.rawWords.add(new LyricWord(text, parentBegin, -1L));
        bucket.fullText.append(text);
    }

    @Nullable
    private static LyricLine buildTtmlLine(TtmlParseBucket bucket, long pBegin, long pEnd,
                                           boolean isBackground, @Nullable String agent) {
        String text = bucket.fullText.toString().replaceAll("\\s+", " ").trim();
        if (text.isEmpty()) {
            return null;
        }
        // Strip wrapping parentheses on x-bg lines only if redundant? No, Apple Music keeps "(ooh)" cleanly.
        List<LyricWord> resolvedWords = null;
        if (bucket.hasTimedSpans && !bucket.rawWords.isEmpty()) {
            resolvedWords = new ArrayList<>(bucket.rawWords.size());
            for (int i = 0; i < bucket.rawWords.size(); i++) {
                LyricWord w = bucket.rawWords.get(i);
                long ws = w.startMs >= 0 ? w.startMs : pBegin;
                long we = w.endMs;
                if (we <= ws) {
                    // Interpolate missing end from next timed word's start or line's end
                    if (i + 1 < bucket.rawWords.size() && bucket.rawWords.get(i + 1).startMs > ws) {
                        we = bucket.rawWords.get(i + 1).startMs;
                    } else if (pEnd > ws) {
                        we = pEnd;
                    } else {
                        we = ws + 300L;
                    }
                }
                resolvedWords.add(new LyricWord(w.text, ws, we));
            }
        }
        long start = pBegin >= 0 ? pBegin : (bucket.firstBegin >= 0 ? bucket.firstBegin : 0L);
        long end = pEnd > start ? pEnd : (bucket.lastEnd > start ? bucket.lastEnd : 0L);
        return new LyricLine(start, end, text, resolvedWords, isBackground, agent);
    }

    @Nullable
    private static String extractAttr(String attrs, String name) {
        if (attrs == null || attrs.isEmpty()) return null;
        Matcher m = ATTR_PATTERN.matcher(attrs);
        while (m.find()) {
            if (name.equals(m.group(1))) {
                return m.group(2);
            }
        }
        return null;
    }

    private static long parseTtmlTimeMs(@Nullable String timeStr) {
        if (timeStr == null || timeStr.isEmpty()) return -1L;
        String s = timeStr.trim();
        try {
            if (s.endsWith("ms")) {
                return Math.round(Double.parseDouble(s.substring(0, s.length() - 2)));
            }
            if (s.endsWith("s")) {
                return Math.round(Double.parseDouble(s.substring(0, s.length() - 1)) * 1000.0);
            }
            String[] parts = s.split(":");
            if (parts.length == 3) {
                return Math.round((Double.parseDouble(parts[0]) * 3600.0
                        + Double.parseDouble(parts[1]) * 60.0
                        + Double.parseDouble(parts[2])) * 1000.0);
            } else if (parts.length == 2) {
                return Math.round((Double.parseDouble(parts[0]) * 60.0
                        + Double.parseDouble(parts[1])) * 1000.0);
            } else {
                double val = Double.parseDouble(s);
                return s.contains(".") ? Math.round(val * 1000.0) : Math.round(val * 1000.0);
            }
        } catch (Throwable e) {
            return -1L;
        }
    }

    public static String unescapeXml(String s) {
        if (s == null || s.indexOf('&') < 0) return s != null ? s : "";
        String out = s.replace("&amp;", "&")
                .replace("&apos;", "'")
                .replace("&quot;", "\"")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&nbsp;", " ");
        if (out.contains("&#")) {
            StringBuffer sb = new StringBuffer();
            Matcher dm = XML_ENTITY_DEC.matcher(out);
            while (dm.find()) {
                try {
                    int cp = Integer.parseInt(dm.group(1));
                    dm.appendReplacement(sb, Matcher.quoteReplacement(new String(Character.toChars(cp))));
                } catch (Throwable ignored) {
                }
            }
            dm.appendTail(sb);
            out = sb.toString();

            sb.setLength(0);
            Matcher hm = XML_ENTITY_HEX.matcher(out);
            while (hm.find()) {
                try {
                    int cp = Integer.parseInt(hm.group(1), 16);
                    hm.appendReplacement(sb, Matcher.quoteReplacement(new String(Character.toChars(cp))));
                } catch (Throwable ignored) {
                }
            }
            hm.appendTail(sb);
            out = sb.toString();
        }
        return out;
    }

    // endregion

    // region LRC / eLRC (word-synced) / Netease YRC / Plain Parsers

    @Nullable
    private static LyricsResult parseLrc(String lrc, String source) {
        if (lrc == null || lrc.trim().isEmpty()) {
            return null;
        }

        // Standard LRC [offset:+/-ms] tag (positive = timestamps shifted earlier)
        long offsetMs = 0L;
        Matcher om = LRC_OFFSET_PATTERN.matcher(lrc);
        if (om.find()) {
            try {
                offsetMs = Long.parseLong(om.group(1));
            } catch (NumberFormatException ignored) {
            }
        }

        List<LyricLine> lines = new ArrayList<>();
        boolean hasRealWordSync = false;

        for (String rawLine : lrc.split("\\r?\\n")) {
            Matcher m = LRC_LINE_PATTERN.matcher(rawLine);
            List<Long> times = new ArrayList<>();
            int lastEnd = 0;
            while (m.find()) {
                long min = Long.parseLong(m.group(1));
                long sec = Long.parseLong(m.group(2));
                String frac = m.group(3);
                long ms = parseFracMs(frac);
                long t = Math.max(0L, (min * 60_000L + sec * 1_000L + ms) - offsetMs);
                times.add(t);
                lastEnd = m.end();
            }
            if (times.isEmpty()) continue;

            String remainder = unescapeXml(rawLine.substring(lastEnd)).trim();
            if (remainder.isEmpty()) {
                // LiMusic preserves timed empty LRC lines as explicit instrumental break notes (♪)
                for (long t : times) {
                    if (t > 0L) {
                        lines.add(new LyricLine(t, 0L, "♪", null, false, null));
                    }
                }
                continue;
            }

            // Check for Enhanced LRC (eLRC) inline word tags: <mm:ss.xx>word (port of LiMusic RichSyncParser.kt)
            if (remainder.contains("<") && ELRC_WORD_PATTERN.matcher(remainder).find()) {
                List<String> wTexts = new ArrayList<>();
                List<Long> wStarts = new ArrayList<>();
                List<Long> wEnds = new ArrayList<>();

                Matcher wm = ELRC_WORD_PATTERN.matcher(remainder);
                boolean first = true;
                while (wm.find()) {
                    if (first && wm.start() > 0) {
                        String lead = remainder.substring(0, wm.start()).replaceAll("\\s+", " ").trim();
                        if (!lead.isEmpty()) {
                            wTexts.add(lead);
                            wStarts.add(times.get(0));
                            wEnds.add(-1L);
                        }
                    }
                    first = false;
                    long wMin = Long.parseLong(wm.group(1));
                    long wSec = Long.parseLong(wm.group(2));
                    long wMs = parseFracMs(wm.group(3));
                    long wt = Math.max(0L, (wMin * 60_000L + wSec * 1_000L + wMs) - offsetMs);
                    String wordStr = wm.group(4).replaceAll("\\s+", " ").trim();

                    if (!wordStr.isEmpty()) {
                        wTexts.add(wordStr);
                        wStarts.add(wt);
                        wEnds.add(-1L);
                    } else if (!wEnds.isEmpty() && wEnds.get(wEnds.size() - 1) < 0L) {
                        // A timestamp with blank text after it marks the EXACT end time of the previous word!
                        wEnds.set(wEnds.size() - 1, wt);
                    }
                }

                List<LyricWord> elrcWords = new ArrayList<>(wTexts.size());
                StringBuilder textSb = new StringBuilder();
                int wn = wTexts.size();
                for (int i = 0; i < wn; i++) {
                    String wt = wTexts.get(i);
                    long ws = wStarts.get(i);
                    long we = wEnds.get(i);
                    if (we <= ws) {
                        if (i + 1 < wn && wStarts.get(i + 1) > ws) {
                            we = wStarts.get(i + 1);
                        } else {
                            we = ws + Math.max(300L, Math.min(900L, wt.length() * 85L));
                        }
                    }
                    boolean needSpace = i < wn - 1 && !containsCjk(wt);
                    String token = needSpace ? (wt + " ") : wt;
                    elrcWords.add(new LyricWord(token, ws, we));
                    textSb.append(token);
                }
                String cleanTxt = textSb.toString().trim();
                if (!cleanTxt.isEmpty() && !elrcWords.isEmpty()) {
                    hasRealWordSync = true;
                    long lineStart = times.get(0);
                    long lineEnd = elrcWords.get(elrcWords.size() - 1).endMs;
                    lines.add(new LyricLine(lineStart, lineEnd, cleanTxt, elrcWords, false, null));
                }
            } else {
                String cleanRemainder = remainder.replaceAll("\\s+", " ").trim();
                for (long t : times) {
                    lines.add(new LyricLine(t, 0L, cleanRemainder, null, false, null));
                }
            }
        }

        if (lines.isEmpty()) {
            return null;
        }
        Collections.sort(lines, Comparator.comparingLong(l -> l.startTimeMs));
        finalizeLineWords(lines);
        return new LyricsResult(lines, true, hasRealWordSync, false, source, 0L, null);
    }

    @Nullable
    private static LyricsResult parseNeteaseYrc(String yrc, String source) {
        if (yrc == null || yrc.trim().isEmpty()) {
            return null;
        }
        List<LyricLine> lines = new ArrayList<>();
        for (String rawLine : yrc.split("\\r?\\n")) {
            String trimmed = rawLine.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("{")) continue; // skip JSON credit lines
            Matcher lm = YRC_LINE_PATTERN.matcher(trimmed);
            if (!lm.matches()) continue;

            long lineStart = Long.parseLong(lm.group(1));
            long lineDur = Long.parseLong(lm.group(2));
            long lineEnd = lineStart + lineDur;
            String body = lm.group(3);

            List<LyricWord> words = new ArrayList<>();
            StringBuilder textSb = new StringBuilder();
            Matcher wm = YRC_WORD_PATTERN.matcher(body);
            while (wm.find()) {
                long ws = Long.parseLong(wm.group(1));
                long wd = Long.parseLong(wm.group(2));
                String wt = unescapeXml(wm.group(3));
                if (wt == null || wt.isEmpty()) continue;
                words.add(new LyricWord(wt, ws, Math.max(ws + 40L, ws + wd)));
                textSb.append(wt);
            }
            String cleanText = textSb.toString().trim();
            if (!cleanText.isEmpty() && !words.isEmpty()) {
                lines.add(new LyricLine(lineStart, lineEnd, cleanText, words, false, null));
            }
        }
        if (lines.isEmpty()) {
            return null;
        }
        Collections.sort(lines, Comparator.comparingLong(l -> l.startTimeMs));
        finalizeLineWords(lines);
        return new LyricsResult(lines, true, true, false, source, 0L, null);
    }

    @Nullable
    private static LyricsResult parsePlain(String plain, String source) {
        List<LyricLine> lines = new ArrayList<>();
        for (String rawLine : plain.split("\\r?\\n")) {
            String trimmed = unescapeXml(rawLine).trim();
            if (!trimmed.isEmpty()) {
                lines.add(new LyricLine(0L, trimmed));
            }
        }
        return lines.isEmpty() ? null : new LyricsResult(lines, false, false, false, source, 0L, null);
    }

    private static long parseFracMs(@Nullable String frac) {
        if (frac == null || frac.isEmpty()) return 0L;
        if (frac.length() == 1) return Long.parseLong(frac) * 100L;
        if (frac.length() == 2) return Long.parseLong(frac) * 10L;
        return Long.parseLong(frac.substring(0, 3));
    }

    /**
     * Computes realistic line end times and CJK-aware synthetic word timings for line-synced sources.
     * Fixes the bug where Japanese/Chinese/Korean lines without spaces collapsed into 1 single token capped at 1s.
     */
    private static void finalizeLineWords(List<LyricLine> lines) {
        // Remove consecutive duplicate break notes ("♪") or breaks starting < 1.2s before the next line
        for (int i = lines.size() - 1; i >= 0; i--) {
            LyricLine l = lines.get(i);
            if ("♪".equals(l.text)) {
                boolean dupPrev = i > 0 && "♪".equals(lines.get(i - 1).text);
                boolean tooShort = i + 1 < lines.size() && (lines.get(i + 1).startTimeMs - l.startTimeMs) < 1_200L;
                if (dupPrev || tooShort) {
                    lines.remove(i);
                }
            }
        }
        for (int i = 0; i < lines.size(); i++) {
            LyricLine cur = lines.get(i);
            long lineEnd = cur.endTimeMs;
            if (lineEnd <= cur.startTimeMs) {
                long nextStart = -1L;
                for (int j = i + 1; j < lines.size(); j++) {
                    if (!lines.get(j).isBackground && lines.get(j).startTimeMs > cur.startTimeMs) {
                        nextStart = lines.get(j).startTimeMs;
                        break;
                    }
                }
                if (nextStart > cur.startTimeMs) {
                    lineEnd = Math.min(nextStart, cur.startTimeMs + 9_000L);
                } else {
                    lineEnd = cur.startTimeMs + Math.max(2_500L, Math.min(7_000L, cur.text.length() * 95L));
                }
            }

            if (cur.words != null && !cur.words.isEmpty()) {
                if (cur.endTimeMs != lineEnd) {
                    lines.set(i, new LyricLine(cur.startTimeMs, lineEnd, cur.text, cur.words, cur.isBackground, cur.agent));
                }
                continue;
            }

            List<String> tokens = splitIntoKaraokeTokens(cur.text);
            if (tokens.isEmpty()) {
                continue;
            }

            long lineDur = Math.max(350L, lineEnd - cur.startTimeMs);
            // Leave a tiny breath at end of very long lines without capping CJK/long phrases at 1s
            long activeDur = Math.min(lineDur, Math.max(1_200L, (long) (lineDur * 0.94)));

            int totalWeight = 0;
            int[] weights = new int[tokens.size()];
            for (int t = 0; t < tokens.size(); t++) {
                String tok = tokens.get(t);
                int w = Math.max(1, tok.trim().length());
                if (containsCjk(tok)) {
                    w *= 2; // CJK ideographs/syllables carry more vocal time per character
                }
                weights[t] = w;
                totalWeight += w;
            }

            List<LyricWord> synthWords = new ArrayList<>(tokens.size());
            long cursor = cur.startTimeMs;
            for (int t = 0; t < tokens.size(); t++) {
                long wDur = Math.max(60L, Math.round(activeDur * (weights[t] / (double) totalWeight)));
                long wEnd = (t == tokens.size() - 1) ? cur.startTimeMs + activeDur : Math.min(cur.startTimeMs + activeDur, cursor + wDur);
                if (wEnd <= cursor) wEnd = cursor + 40L;
                synthWords.add(new LyricWord(tokens.get(t), cursor, wEnd));
                cursor = wEnd;
            }

            lines.set(i, new LyricLine(cur.startTimeMs, lineEnd, cur.text, synthWords, cur.isBackground, cur.agent));
        }
    }

    /**
     * Splits Latin/Cyrillic text by whitespace words, and CJK (Japanese/Chinese/Korean) runs into
     * per-character/short syllable chunks so karaoke sweeps smoothly across scripts without spaces.
     */
    private static List<String> splitIntoKaraokeTokens(String text) {
        if (text == null || text.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> out = new ArrayList<>();
        if (!containsCjk(text)) {
            String[] parts = text.split("\\s+");
            for (int i = 0; i < parts.length; i++) {
                if (parts[i].isEmpty()) continue;
                out.add(i < parts.length - 1 ? parts[i] + " " : parts[i]);
            }
            return out;
        }

        StringBuilder buf = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (isCjkChar(c)) {
                if (buf.length() > 0) {
                    out.add(buf.toString());
                    buf.setLength(0);
                }
                // Attach trailing Japanese/Chinese punctuation to the same token
                StringBuilder cjkTok = new StringBuilder().append(c);
                while (i + 1 < text.length() && isCjkPunct(text.charAt(i + 1))) {
                    cjkTok.append(text.charAt(++i));
                }
                out.add(cjkTok.toString());
            } else if (Character.isWhitespace(c)) {
                if (buf.length() > 0) {
                    buf.append(' ');
                    out.add(buf.toString());
                    buf.setLength(0);
                } else if (!out.isEmpty()) {
                    int last = out.size() - 1;
                    if (!out.get(last).endsWith(" ")) {
                        out.set(last, out.get(last) + " ");
                    }
                }
            } else {
                buf.append(c);
            }
        }
        if (buf.length() > 0) {
            out.add(buf.toString());
        }
        return out;
    }

    private static boolean containsCjk(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (isCjkChar(s.charAt(i))) return true;
        }
        return false;
    }

    private static boolean isCjkChar(char c) {
        return (c >= 0x3040 && c <= 0x30FF) // Hiragana & Katakana
                || (c >= 0x3400 && c <= 0x9FFF) // CJK Unified Ideographs
                || (c >= 0xAC00 && c <= 0xD7AF); // Hangul Syllables
    }

    private static boolean isCjkPunct(char c) {
        return c == '、' || c == '。' || c == '！' || c == '？' || c == 'ー' || c == 'っ' || c == 'ッ';
    }

    // endregion

    // region Normalization, matching & HTTP helpers

    private static String cleanArtist(@Nullable String raw) {
        if (raw == null) return "";
        String cleaned = ARTIST_SUFFIX_PATTERN.matcher(raw.trim()).replaceAll("").trim();
        return cleaned.replaceAll("\\s+", " ");
    }

    private static String cleanTrack(@Nullable String raw) {
        if (raw == null) return "";
        String cleaned = PIPE_NOISE_PATTERN.matcher(raw.trim()).replaceAll("").trim();
        cleaned = PARENS_NOISE_PATTERN.matcher(cleaned).replaceAll("").trim();
        cleaned = FEAT_INLINE_PATTERN.matcher(cleaned).replaceAll("").trim();
        return cleaned.replaceAll("\\s+", " ").trim();
    }

    private static String normalizeForMatch(@Nullable String s) {
        if (s == null || s.isEmpty()) return "";
        String nfd = Normalizer.normalize(s.toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        return nfd.replaceAll("\\p{InCombiningDiacriticalMarks}+", "")
                .replaceAll("[^\\p{L}\\p{Nd}\\s]", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    private static boolean titleMatches(String wanted, String candidate) {
        String a = normalizeForMatch(cleanTrack(wanted));
        String b = normalizeForMatch(cleanTrack(candidate));
        if (a.isEmpty() || b.isEmpty()) return false;
        if (a.equals(b) || a.contains(b) || b.contains(a)) return true;
        String[] ta = a.split(" ");
        String[] tb = b.split(" ");
        int matches = 0;
        for (String w : ta) {
            if (w.length() < 2) continue;
            for (String w2 : tb) {
                if (w.equals(w2)) {
                    matches++;
                    break;
                }
            }
        }
        int needed = Math.max(1, (int) Math.ceil(Math.min(ta.length, tb.length) * 0.65));
        return matches >= needed;
    }

    /**
     * Relaxed multi-artist matching: splits "Artist A, Artist B & Artist C" / "Artist A x Artist B"
     * and matches if ANY primary artist matches (fixes LRCLIB/Lrc.Red/Paxsenix dropping collaborations).
     */
    private static boolean artistMatches(String wanted, String candidate) {
        String a = normalizeForMatch(wanted);
        String b = normalizeForMatch(candidate);
        if (a.isEmpty() || b.isEmpty()) return true;
        if (a.equals(b) || a.contains(b) || b.contains(a)) return true;

        String[] aParts = wanted.split("(?i)\\s*(?:,|&|\\bx\\b|\\bfeat\\.?\\b|\\bft\\.?\\b|\\band\\b|\\bet\\b|\\+|/|•)\\s*");
        String[] bParts = candidate.split("(?i)\\s*(?:,|&|\\bx\\b|\\bfeat\\.?\\b|\\bft\\.?\\b|\\band\\b|\\bet\\b|\\+|/|•)\\s*");
        for (String ap : aParts) {
            String na = normalizeForMatch(ap);
            if (na.length() < 2) continue;
            for (String bp : bParts) {
                String nb = normalizeForMatch(bp);
                if (nb.length() < 2) continue;
                if (na.equals(nb) || na.contains(nb) || nb.contains(na)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Nullable
    private static String httpGet(String url) {
        return httpGet(url, USER_AGENT);
    }

    @Nullable
    private static String httpGet(String url, String userAgent) {
        try {
            Request req = new Request.Builder()
                    .url(url)
                    .header("User-Agent", userAgent)
                    .header("Accept", "application/json, text/plain, application/xml, */*")
                    .build();
            try (Response resp = getHttpClient().newCall(req).execute()) {
                if (resp.isSuccessful() && resp.body() != null) {
                    return resp.body().string();
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    // endregion
}
