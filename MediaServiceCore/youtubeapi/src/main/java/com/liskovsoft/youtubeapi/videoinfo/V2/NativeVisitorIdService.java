package com.liskovsoft.youtubeapi.videoinfo.V2;

import androidx.annotation.Nullable;

import com.liskovsoft.sharedutils.okhttp.OkHttpManager;

import org.json.JSONObject;

import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Fetches and caches a native client visitorData from youtubei.googleapis.com/youtubei/v1/visitor_id
 * (Morphe SpoofVideoStreamsPatch pattern). Avoids sending TVHTML5 visitorData to VISIONOS / ANDROID_XR / ANDROID_VR,
 * which triggers "Sign in to confirm you're not a bot".
 */
public final class NativeVisitorIdService {
    private static final String VISITOR_ID_URL = "https://youtubei.googleapis.com/youtubei/v1/visitor_id?prettyPrint=false";
    private static final String USER_AGENT = "com.google.android.apps.youtube.vr.oculus/1.69.27 (Linux; U; Android 14; SM-I610 Build/UP1A.231005.007) gzip";
    private static final String BODY = "{\"context\":{\"client\":{\"clientName\":\"ANDROID_VR\",\"clientVersion\":\"1.69.27\",\"androidSdkVersion\":34,\"osName\":\"Android\",\"osVersion\":\"14\",\"deviceMake\":\"Samsung\",\"deviceModel\":\"SM-I610\",\"hl\":\"en\",\"gl\":\"US\"}}}";
    private static final MediaType JSON_TYPE = MediaType.parse("application/json; charset=utf-8");
    private static final long TTL_MS = 60 * 60 * 1_000L; // 1 hour

    private static volatile String sVisitorData;
    private static volatile long sFetchedAtMs;
    private static final Object LOCK = new Object();

    private NativeVisitorIdService() {
    }

    @Nullable
    public static String getVisitorData() {
        String cached = sVisitorData;
        if (cached != null && (System.currentTimeMillis() - sFetchedAtMs) < TTL_MS) {
            return cached;
        }

        synchronized (LOCK) {
            cached = sVisitorData;
            if (cached != null && (System.currentTimeMillis() - sFetchedAtMs) < TTL_MS) {
                return cached;
            }
            return fetchFreshLocked();
        }
    }

    @Nullable
    public static String rotateVisitorData() {
        synchronized (LOCK) {
            sVisitorData = null;
            sFetchedAtMs = 0;
            return fetchFreshLocked();
        }
    }

    public static void invalidate() {
        sVisitorData = null;
        sFetchedAtMs = 0;
    }

    @Nullable
    private static String fetchFreshLocked() {
        try {
            Request req = new Request.Builder()
                    .url(VISITOR_ID_URL)
                    .header("User-Agent", USER_AGENT)
                    .header("X-Goog-Api-Format-Version", "2")
                    .post(RequestBody.create(JSON_TYPE, BODY))
                    .build();
            try (Response resp = OkHttpManager.instance().getClient().newCall(req).execute()) {
                if (resp.isSuccessful() && resp.body() != null) {
                    String raw = resp.body().string();
                    JSONObject root = new JSONObject(raw);
                    JSONObject ctx = root.optJSONObject("responseContext");
                    String vd = ctx != null ? ctx.optString("visitorData", null) : null;
                    if (vd != null && !vd.isEmpty()) {
                        sVisitorData = vd;
                        sFetchedAtMs = System.currentTimeMillis();
                        return vd;
                    }
                }
            }
        } catch (Throwable t) {
            android.util.Log.w("STPerf", "[core] NativeVisitorId fetch failed: " + t.getMessage());
        }
        return null;
    }
}
