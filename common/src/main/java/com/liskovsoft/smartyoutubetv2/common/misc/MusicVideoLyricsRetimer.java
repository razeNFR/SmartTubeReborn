package com.liskovsoft.smartyoutubetv2.common.misc;

import android.util.Log;

import androidx.annotation.Nullable;

import com.liskovsoft.smartyoutubetv2.common.misc.LyricsService.LyricLine;
import com.liskovsoft.smartyoutubetv2.common.misc.LyricsService.LyricWord;
import com.liskovsoft.smartyoutubetv2.common.misc.LyricsService.LyricsResult;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Retimes studio-synced lyrics to match an Official Music Video (OMV) clip when the user watches
 * in Video mode and the clip has a skit/intro/different duration compared to the studio song.
 * Uses YouTube's lightweight timedtext track list + json3 captions to find anchor line offsets
 * and applies a robust median shift (only when confident across >= 3 anchors).
 */
public final class MusicVideoLyricsRetimer {
    private static final String TAG = "MvLyricsRetimer";
    private static final String USER_AGENT = "SmartTube/32.72 (AndroidTV)";
    private static final Pattern TRACK_TAG = Pattern.compile("<track\\s+([^/>]+)/?>");
    private static final Pattern ATTR_PATTERN = Pattern.compile("([a-zA-Z_]+)=\"([^\"]*)\"");
    private static final long MIN_SHIFT_MS = 1_200L;
    private static final long MAX_SHIFT_MS = 95_000L;

    private MusicVideoLyricsRetimer() {
    }

    private static final class CaptionCue {
        final long startMs;
        final Set<String> tokens;

        CaptionCue(long startMs, Set<String> tokens) {
            this.startMs = startMs;
            this.tokens = tokens;
        }
    }

    /**
     * Attempts to align {@code studioLyrics} to the timeline of {@code clipVideoId}.
     * Returns the shifted result if a confident offset is found, or the original result unchanged.
     */
    public static LyricsResult retimeForMusicVideo(OkHttpClient client, String clipVideoId, LyricsResult studioLyrics) {
        if (client == null || clipVideoId == null || clipVideoId.isEmpty()
                || studioLyrics == null || !studioLyrics.isSynced || studioLyrics.isEmpty()) {
            return studioLyrics;
        }
        try {
            List<CaptionCue> cues = fetchCaptionCues(client, clipVideoId);
            if (cues.size() < 4) {
                return studioLyrics;
            }

            List<Long> candidateDeltas = new ArrayList<>();
            int checkedLines = 0;
            for (LyricLine line : studioLyrics.lines) {
                if (line.isBackground || line.text == null) {
                    continue;
                }
                Set<String> lineTokens = tokenize(line.text);
                if (lineTokens.size() < 3) {
                    continue;
                }
                checkedLines++;
                if (checkedLines > 30) {
                    break;
                }

                double bestScore = 0.0;
                long bestDelta = 0L;
                for (CaptionCue cue : cues) {
                    long delta = cue.startMs - line.startTimeMs;
                    if (delta < -25_000L || delta > MAX_SHIFT_MS) {
                        continue;
                    }
                    double score = jaccardOverlap(lineTokens, cue.tokens);
                    if (score > bestScore) {
                        bestScore = score;
                        bestDelta = delta;
                    }
                }
                if (bestScore >= 0.45) {
                    candidateDeltas.add(bestDelta);
                }
            }

            if (candidateDeltas.size() < 3) {
                return studioLyrics;
            }

            Collections.sort(candidateDeltas);
            long medianDelta = candidateDeltas.get(candidateDeltas.size() / 2);

            // Check consistency: count how many anchors agree with the median within +/- 2.5s
            int consistent = 0;
            long sumConsistent = 0L;
            for (long d : candidateDeltas) {
                if (Math.abs(d - medianDelta) <= 2_500L) {
                    consistent++;
                    sumConsistent += d;
                }
            }

            if (consistent < 3 || consistent * 2 < candidateDeltas.size()) {
                return studioLyrics;
            }

            long finalShiftMs = Math.round(sumConsistent / (double) consistent);
            if (Math.abs(finalShiftMs) < MIN_SHIFT_MS || Math.abs(finalShiftMs) > MAX_SHIFT_MS) {
                return studioLyrics;
            }

            Log.i(TAG, "Retimed MV lyrics for " + clipVideoId + " by " + finalShiftMs
                    + " ms (" + consistent + "/" + candidateDeltas.size() + " anchors)");
            return shiftLyrics(studioLyrics, finalShiftMs);
        } catch (Throwable t) {
            Log.d(TAG, "Retime skipped for " + clipVideoId + ": " + t.getMessage());
            return studioLyrics;
        }
    }

    public static LyricsResult shiftLyrics(LyricsResult src, long deltaMs) {
        if (src == null || src.lines == null || deltaMs == 0L) {
            return src;
        }
        List<LyricLine> shiftedLines = new ArrayList<>(src.lines.size());
        for (LyricLine line : src.lines) {
            long s = Math.max(0L, line.startTimeMs + deltaMs);
            long e = line.endTimeMs > 0 ? Math.max(s + 100L, line.endTimeMs + deltaMs) : 0L;
            List<LyricWord> shiftedWords = null;
            if (line.words != null && !line.words.isEmpty()) {
                shiftedWords = new ArrayList<>(line.words.size());
                for (LyricWord w : line.words) {
                    long ws = Math.max(0L, w.startMs + deltaMs);
                    long we = Math.max(ws + 40L, w.endMs + deltaMs);
                    shiftedWords.add(new LyricWord(w.text, ws, we));
                }
            }
            shiftedLines.add(new LyricLine(s, e, line.text, shiftedWords, line.isBackground, line.agent));
        }
        return new LyricsResult(shiftedLines, src.isSynced, src.hasWordSync, src.isInstrumental,
                src.source, src.retimedOffsetMs + deltaMs, src.alternatives);
    }

    private static List<CaptionCue> fetchCaptionCues(OkHttpClient client, String videoId) {
        // 1. Discover available manual caption tracks via timedtext list (fast, ~1KB XML)
        String bestLang = null;
        String bestName = null;
        String listXml = httpGet(client, "https://www.youtube.com/api/timedtext?type=list&v=" + videoId);
        if (listXml != null && listXml.contains("<track")) {
            Matcher m = TRACK_TAG.matcher(listXml);
            while (m.find()) {
                String attrs = m.group(1);
                String lang = extractAttr(attrs, "lang_code");
                String name = extractAttr(attrs, "name");
                String langDefault = extractAttr(attrs, "lang_default");
                if (lang == null || lang.isEmpty()) {
                    continue;
                }
                if (bestLang == null || "true".equalsIgnoreCase(langDefault)) {
                    bestLang = lang;
                    bestName = name;
                    if ("true".equalsIgnoreCase(langDefault)) {
                        break;
                    }
                }
            }
        }

        String json = null;
        if (bestLang != null) {
            try {
                StringBuilder url = new StringBuilder("https://www.youtube.com/api/timedtext?v=")
                        .append(videoId)
                        .append("&lang=").append(URLEncoder.encode(bestLang, "UTF-8"))
                        .append("&fmt=json3");
                if (bestName != null && !bestName.isEmpty()) {
                    url.append("&name=").append(URLEncoder.encode(bestName, "UTF-8"));
                }
                json = httpGet(client, url.toString());
            } catch (Exception ignored) {
            }
        }

        // 2. Fallback to auto-generated captions (en / fr) if no manual captions exist
        if (json == null || json.isEmpty()) {
            json = httpGet(client, "https://www.youtube.com/api/timedtext?v=" + videoId + "&lang=en&kind=asr&fmt=json3");
        }
        if (json == null || json.isEmpty()) {
            json = httpGet(client, "https://www.youtube.com/api/timedtext?v=" + videoId + "&lang=fr&kind=asr&fmt=json3");
        }
        if (json == null || json.isEmpty()) {
            return Collections.emptyList();
        }

        List<CaptionCue> cues = new ArrayList<>();
        try {
            JSONObject root = new JSONObject(json);
            JSONArray events = root.optJSONArray("events");
            if (events == null) {
                return cues;
            }
            for (int i = 0; i < events.length(); i++) {
                JSONObject ev = events.optJSONObject(i);
                if (ev == null || !ev.has("tStartMs")) {
                    continue;
                }
                JSONArray segs = ev.optJSONArray("segs");
                if (segs == null || segs.length() == 0) {
                    continue;
                }
                StringBuilder sb = new StringBuilder();
                for (int j = 0; j < segs.length(); j++) {
                    JSONObject seg = segs.optJSONObject(j);
                    if (seg != null) {
                        sb.append(seg.optString("utf8", ""));
                    }
                }
                String text = sb.toString().replace('\n', ' ').trim();
                if (text.isEmpty() || text.startsWith("[")) {
                    continue;
                }
                Set<String> tokens = tokenize(text);
                if (tokens.size() >= 2) {
                    cues.add(new CaptionCue(ev.optLong("tStartMs", 0L), tokens));
                }
            }
        } catch (Throwable ignored) {
        }
        return cues;
    }

    @Nullable
    private static String extractAttr(String attrs, String name) {
        Matcher m = ATTR_PATTERN.matcher(attrs);
        while (m.find()) {
            if (name.equals(m.group(1))) {
                return m.group(2);
            }
        }
        return null;
    }

    private static Set<String> tokenize(String text) {
        if (text == null || text.isEmpty()) {
            return Collections.emptySet();
        }
        String norm = Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{InCombiningDiacriticalMarks}+", "")
                .replaceAll("[^\\p{L}\\p{Nd}\\s]", " ")
                .trim();
        if (norm.isEmpty()) {
            return Collections.emptySet();
        }
        String[] parts = norm.split("\\s+");
        Set<String> out = new HashSet<>(parts.length);
        for (String p : parts) {
            if (p.length() >= 2) {
                out.add(p);
            }
        }
        return out;
    }

    private static double jaccardOverlap(Set<String> a, Set<String> b) {
        if (a.isEmpty() || b.isEmpty()) {
            return 0.0;
        }
        int inter = 0;
        for (String t : a) {
            if (b.contains(t)) {
                inter++;
            }
        }
        if (inter == 0) {
            return 0.0;
        }
        int denom = Math.min(a.size(), b.size());
        return inter / (double) denom;
    }

    @Nullable
    private static String httpGet(OkHttpClient client, String url) {
        try {
            Request req = new Request.Builder()
                    .url(url)
                    .header("User-Agent", USER_AGENT)
                    .build();
            try (Response resp = client.newCall(req).execute()) {
                if (resp.isSuccessful() && resp.body() != null) {
                    return resp.body().string();
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }
}
