package com.liskovsoft.smartyoutubetv2.common.misc;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.Nullable;

import com.liskovsoft.sharedutils.prefs.GlobalPreferences;
import com.liskovsoft.smartyoutubetv2.common.misc.LyricsService.LyricLine;
import com.liskovsoft.smartyoutubetv2.common.misc.LyricsService.LyricWord;
import com.liskovsoft.smartyoutubetv2.common.misc.LyricsService.LyricsResult;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * Persistent disk cache for lyrics (30-day hit TTL, 7-day negative cache TTL, 400-track cap)
 * plus per-track manual sync offset and preferred provider persistence.
 */
public final class LyricsDiskCache {
    private static final String TAG = "LyricsDiskCache";
    private static final String CACHE_DIR_NAME = "lyrics_cache_v5";
    private static final String PREFS_NAME = "music_lyrics_prefs";
    private static final String KEY_GLOBAL_OFFSET = "global_tv_offset_ms";
    private static final String KEY_OFFSET_PREFIX = "offset_";
    private static final String KEY_SOURCE_PREFIX = "source_";
    private static final long HIT_TTL_MS = 30L * 24 * 60 * 60 * 1000;
    private static final long MISS_TTL_MS = 7L * 24 * 60 * 60 * 1000;
    private static final int MAX_FILES = 400;
    private static final int EVICT_BATCH = 80;
    public static final int GLOBAL_OFFSET_STEP_MS = 100;
    public static final int GLOBAL_OFFSET_MIN_MS = -3_000;
    public static final int GLOBAL_OFFSET_MAX_MS = 3_000;
    public static final int OFFSET_STEP_MS = 250;
    public static final int OFFSET_MIN_MS = -5_000;
    public static final int OFFSET_MAX_MS = 5_000;

    private LyricsDiskCache() {
    }

    public static final class DiskEntry {
        public final boolean isNegativeMiss;
        @Nullable
        public final LyricsResult result;

        DiskEntry(boolean isNegativeMiss, @Nullable LyricsResult result) {
            this.isNegativeMiss = isNegativeMiss;
            this.result = result;
        }
    }

    @Nullable
    private static File getCacheDir() {
        Context ctx = GlobalPreferences.context();
        if (ctx == null) {
            return null;
        }
        File dir = new File(ctx.getCacheDir(), CACHE_DIR_NAME);
        if (!dir.exists() && !dir.mkdirs()) {
            return null;
        }
        return dir;
    }

    @Nullable
    private static SharedPreferences getPrefs() {
        Context ctx = GlobalPreferences.context();
        return ctx != null ? ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) : null;
    }

    // region Global TV / Soundbar sync offset + Per-track manual sync offset & preferred source

    public static int getGlobalOffsetMs() {
        SharedPreferences prefs = getPrefs();
        if (prefs == null) {
            return 0;
        }
        int val = prefs.getInt(KEY_GLOBAL_OFFSET, 0);
        return Math.max(GLOBAL_OFFSET_MIN_MS, Math.min(GLOBAL_OFFSET_MAX_MS, val));
    }

    public static int setGlobalOffsetMs(int offsetMs) {
        int clamped = Math.max(GLOBAL_OFFSET_MIN_MS, Math.min(GLOBAL_OFFSET_MAX_MS, offsetMs));
        SharedPreferences prefs = getPrefs();
        if (prefs != null) {
            if (clamped == 0) {
                prefs.edit().remove(KEY_GLOBAL_OFFSET).apply();
            } else {
                prefs.edit().putInt(KEY_GLOBAL_OFFSET, clamped).apply();
            }
        }
        return clamped;
    }

    public static int getManualOffsetMs(@Nullable String trackKey) {
        if (trackKey == null || trackKey.isEmpty()) {
            return 0;
        }
        SharedPreferences prefs = getPrefs();
        if (prefs == null) {
            return 0;
        }
        int val = prefs.getInt(KEY_OFFSET_PREFIX + hashKey(trackKey), 0);
        return Math.max(OFFSET_MIN_MS, Math.min(OFFSET_MAX_MS, val));
    }

    public static int setManualOffsetMs(@Nullable String trackKey, int offsetMs) {
        int clamped = Math.max(OFFSET_MIN_MS, Math.min(OFFSET_MAX_MS, offsetMs));
        if (trackKey == null || trackKey.isEmpty()) {
            return clamped;
        }
        SharedPreferences prefs = getPrefs();
        if (prefs != null) {
            String key = KEY_OFFSET_PREFIX + hashKey(trackKey);
            if (clamped == 0) {
                prefs.edit().remove(key).apply();
            } else {
                prefs.edit().putInt(key, clamped).apply();
            }
        }
        return clamped;
    }

    @Nullable
    public static String getPreferredSource(@Nullable String trackKey) {
        if (trackKey == null || trackKey.isEmpty()) {
            return null;
        }
        SharedPreferences prefs = getPrefs();
        return prefs != null ? prefs.getString(KEY_SOURCE_PREFIX + hashKey(trackKey), null) : null;
    }

    public static void setPreferredSource(@Nullable String trackKey, @Nullable String source) {
        if (trackKey == null || trackKey.isEmpty()) {
            return;
        }
        SharedPreferences prefs = getPrefs();
        if (prefs == null) {
            return;
        }
        String key = KEY_SOURCE_PREFIX + hashKey(trackKey);
        if (source == null || source.isEmpty()) {
            prefs.edit().remove(key).apply();
        } else {
            prefs.edit().putString(key, source).apply();
        }
    }

    // endregion

    // region Disk cache read/write

    @Nullable
    public static DiskEntry get(@Nullable String cacheKey) {
        if (cacheKey == null || cacheKey.isEmpty()) {
            return null;
        }
        File dir = getCacheDir();
        if (dir == null) {
            return null;
        }
        File file = new File(dir, hashKey(cacheKey) + ".json");
        if (!file.exists()) {
            return null;
        }
        try {
            String content = readFileText(file);
            if (content == null || content.isEmpty()) {
                return null;
            }
            JSONObject root = new JSONObject(content);
            long cachedAt = root.optLong("cachedAt", 0L);
            long ageMs = System.currentTimeMillis() - cachedAt;
            boolean miss = root.optBoolean("miss", false);
            if (miss) {
                if (ageMs > MISS_TTL_MS || ageMs < 0) {
                    //noinspection ResultOfMethodCallIgnored
                    file.delete();
                    return null;
                }
                return new DiskEntry(true, null);
            }
            if (ageMs > HIT_TTL_MS || ageMs < 0) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
                return null;
            }
            LyricsResult res = deserializeResult(root.optJSONObject("result"));
            if (res == null) {
                return null;
            }
            JSONArray altArr = root.optJSONArray("alternatives");
            if (altArr != null) {
                List<LyricsResult> alts = new ArrayList<>();
                for (int i = 0; i < altArr.length(); i++) {
                    LyricsResult alt = deserializeResult(altArr.optJSONObject(i));
                    if (alt != null) {
                        alts.add(alt);
                    }
                }
                if (!alts.isEmpty()) {
                    res = res.withAlternatives(alts);
                }
            }
            // Touch mtime for LRU eviction
            //noinspection ResultOfMethodCallIgnored
            file.setLastModified(System.currentTimeMillis());
            return new DiskEntry(false, res);
        } catch (Throwable t) {
            Log.w(TAG, "Cache read failed for " + cacheKey + ": " + t.getMessage());
            //noinspection ResultOfMethodCallIgnored
            file.delete();
            return null;
        }
    }

    public static void put(@Nullable String cacheKey, @Nullable LyricsResult result) {
        if (cacheKey == null || cacheKey.isEmpty()) {
            return;
        }
        File dir = getCacheDir();
        if (dir == null) {
            return;
        }
        try {
            JSONObject root = new JSONObject();
            root.put("cachedAt", System.currentTimeMillis());
            if (result == null || (result.isEmpty() && !result.isInstrumental)) {
                root.put("miss", true);
            } else {
                root.put("miss", false);
                root.put("result", serializeResult(result));
                if (result.alternatives != null && !result.alternatives.isEmpty()) {
                    JSONArray altArr = new JSONArray();
                    for (LyricsResult alt : result.alternatives) {
                        if (alt != null && (!alt.isEmpty() || alt.isInstrumental)) {
                            altArr.put(serializeResult(alt));
                        }
                    }
                    if (altArr.length() > 0) {
                        root.put("alternatives", altArr);
                    }
                }
            }
            File target = new File(dir, hashKey(cacheKey) + ".json");
            File tmp = new File(dir, hashKey(cacheKey) + ".tmp");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(root.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (!tmp.renameTo(target)) {
                // Fallback direct overwrite on filesystems where rename fails over existing
                //noinspection ResultOfMethodCallIgnored
                target.delete();
                if (!tmp.renameTo(target)) {
                    //noinspection ResultOfMethodCallIgnored
                    tmp.delete();
                }
            }
            evictIfNeeded(dir);
        } catch (Throwable t) {
            Log.w(TAG, "Cache write failed for " + cacheKey + ": " + t.getMessage());
        }
    }

    public static void invalidate(@Nullable String cacheKey) {
        if (cacheKey == null || cacheKey.isEmpty()) {
            return;
        }
        File dir = getCacheDir();
        if (dir == null) {
            return;
        }
        File target = new File(dir, hashKey(cacheKey) + ".json");
        if (target.exists()) {
            //noinspection ResultOfMethodCallIgnored
            target.delete();
        }
    }

    private static void evictIfNeeded(File dir) {
        File[] files = dir.listFiles();
        if (files == null || files.length <= MAX_FILES) {
            return;
        }
        Arrays.sort(files, Comparator.comparingLong(File::lastModified));
        int toDelete = Math.min(files.length - MAX_FILES + EVICT_BATCH, files.length);
        for (int i = 0; i < toDelete; i++) {
            //noinspection ResultOfMethodCallIgnored
            files[i].delete();
        }
    }

    private static JSONObject serializeResult(LyricsResult r) throws Exception {
        JSONObject obj = new JSONObject();
        obj.put("sy", r.isSynced);
        obj.put("ws", r.hasWordSync);
        obj.put("in", r.isInstrumental);
        obj.put("src", r.source != null ? r.source : "");
        if (r.retimedOffsetMs != 0L) {
            obj.put("ro", r.retimedOffsetMs);
        }
        JSONArray linesArr = new JSONArray();
        if (r.lines != null) {
            for (LyricLine line : r.lines) {
                JSONObject lo = new JSONObject();
                lo.put("t", line.startTimeMs);
                lo.put("e", line.endTimeMs);
                lo.put("s", line.text != null ? line.text : "");
                if (line.isBackground) {
                    lo.put("bg", true);
                }
                if (line.agent != null && !line.agent.isEmpty()) {
                    lo.put("ag", line.agent);
                }
                if (line.words != null && !line.words.isEmpty()) {
                    JSONArray wa = new JSONArray();
                    for (LyricWord w : line.words) {
                        JSONObject wo = new JSONObject();
                        wo.put("s", w.text != null ? w.text : "");
                        wo.put("t", w.startMs);
                        wo.put("e", w.endMs);
                        wa.put(wo);
                    }
                    lo.put("w", wa);
                }
                linesArr.put(lo);
            }
        }
        obj.put("l", linesArr);
        return obj;
    }

    @Nullable
    private static LyricsResult deserializeResult(@Nullable JSONObject obj) {
        if (obj == null) {
            return null;
        }
        boolean isSynced = obj.optBoolean("sy", false);
        boolean hasWordSync = obj.optBoolean("ws", false);
        boolean isInstrumental = obj.optBoolean("in", false);
        String source = obj.optString("src", "");
        long retimedOffsetMs = obj.optLong("ro", 0L);

        if (isInstrumental) {
            return LyricsResult.instrumental(source);
        }

        JSONArray linesArr = obj.optJSONArray("l");
        if (linesArr == null || linesArr.length() == 0) {
            return null;
        }
        List<LyricLine> lines = new ArrayList<>(linesArr.length());
        for (int i = 0; i < linesArr.length(); i++) {
            JSONObject lo = linesArr.optJSONObject(i);
            if (lo == null) {
                continue;
            }
            long start = lo.optLong("t", 0L);
            long end = lo.optLong("e", 0L);
            String text = LyricsService.unescapeXml(lo.optString("s", ""));
            boolean bg = lo.optBoolean("bg", false);
            String agent = lo.optString("ag", null);
            List<LyricWord> words = null;
            JSONArray wa = lo.optJSONArray("w");
            if (wa != null && wa.length() > 0) {
                words = new ArrayList<>(wa.length());
                for (int j = 0; j < wa.length(); j++) {
                    JSONObject wo = wa.optJSONObject(j);
                    if (wo != null) {
                        words.add(new LyricWord(LyricsService.unescapeXml(wo.optString("s", "")), wo.optLong("t", start), wo.optLong("e", end)));
                    }
                }
            }
            lines.add(new LyricLine(start, end, text, words, bg, agent));
        }
        if (lines.isEmpty()) {
            return null;
        }
        return new LyricsResult(lines, isSynced, hasWordSync, false, source, retimedOffsetMs, null);
    }

    @Nullable
    private static String readFileText(File file) {
        try (FileInputStream fis = new FileInputStream(file);
             ByteArrayOutputStream bos = new ByteArrayOutputStream((int) Math.min(file.length(), 131_072))) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = fis.read(buf)) != -1) {
                bos.write(buf, 0, n);
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return null;
        }
    }

    private static String hashKey(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(32);
            for (int i = 0; i < 16; i++) {
                sb.append(String.format("%02x", digest[i] & 0xFF));
            }
            return sb.toString();
        } catch (Throwable t) {
            return Integer.toHexString(input.hashCode());
        }
    }

    // endregion
}
