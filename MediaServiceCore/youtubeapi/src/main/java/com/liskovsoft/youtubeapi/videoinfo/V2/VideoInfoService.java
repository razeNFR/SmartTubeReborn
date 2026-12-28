package com.liskovsoft.youtubeapi.videoinfo.V2;

import android.os.SystemClock;

import androidx.annotation.Nullable;

import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.sharedutils.prefs.GlobalPreferences;
import com.liskovsoft.youtubeapi.app.AppService;
import com.liskovsoft.youtubeapi.app.PoTokenGate;
import com.liskovsoft.youtubeapi.common.helpers.AppClient;
import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper;
import com.liskovsoft.youtubeapi.service.internal.MediaServiceData;
import com.liskovsoft.youtubeapi.innertube.initialresponse.InitialResponseService;
import com.liskovsoft.youtubeapi.videoinfo.VideoInfoServiceBase;
import com.liskovsoft.youtubeapi.videoinfo.models.CaptionTrack;
import com.liskovsoft.youtubeapi.videoinfo.models.TranslationLanguage;
import com.liskovsoft.youtubeapi.videoinfo.models.VideoInfo;
import com.liskovsoft.youtubeapi.videoinfo.models.VideoInfoHls;
import com.liskovsoft.youtubeapi.videoinfo.models.VideoInfoReel;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

import retrofit2.Call;

public class VideoInfoService extends VideoInfoServiceBase {
    private static final String TAG = VideoInfoService.class.getSimpleName();
    private static final AppClient IOS_CLIENT = AppClient.VISIONOS;
    private static final AppClient TV_CLIENT = AppClient.TV_DOWNGRADED;
    private static final AppClient WEB_CLIENT = AppClient.WEB_EMBED;
    private static VideoInfoService sInstance;
    private final VideoInfoApi mVideoInfoApi;
    // Prioritized for fast startup (no Premium, verified on Shield):
    // 1. VISIONOS (1.06): 32 direct DASH formats (AV1/VP9/Opus), 0 ms JS, 0 ms PoToken, zero bot-check
    // 2. TV / TV_WII_U: authenticated fallback for 18+, private, members, live streams
    // 3. ANDROID_XR / ANDROID_VR: additional direct-DASH fallbacks
    private final static AppClient[] VIDEO_INFO_TYPE_LIST = {
            AppClient.VISIONOS, // Direct DASH/HLS (1.06 AV1/VP9), 0 ms JS, 0 ms PoToken
            AppClient.TV, // Authenticated TVHTML5: handles 18+, private, members, live streams
            AppClient.TV_WII_U, // Secondary TV fingerprint when primary TV UA is rate-limited (Morphe TV_SABR_WII_U)
            AppClient.ANDROID_XR, // Direct DASH (AV1/VP9/Opus), 0 ms JS, 0 ms PoToken (Morphe ANDROID_XR_DASH)
            AppClient.ANDROID_VR, // Direct DASH (1.64.34 below 1.65 SABR cliff), 0 ms JS, 0 ms PoToken
            AppClient.TV_DOWNGRADED, // works with old UAs like old Cobalt and old Xbox (non-tcl players)
            AppClient.WEB, // Fix video clip blocked in current location
            AppClient.WEB_EMBED, // Restricted (18+) videos
            AppClient.WEB_SAFARI,
            AppClient.IOS,
            AppClient.GEO, // Fix video clip blocked in current location
            AppClient.MWEB, // single audio language
    };
    private static final long BOT_CHECK_COOLDOWN_MS = 20L * 60_000L; // 20 min cooldown after repeated bot checks
    private final ConcurrentHashMap<AppClient, Long> mBotCheckCooldownUntilMs = new ConcurrentHashMap<>();
    @Nullable
    private volatile AppClient mActualInfoType = null;
    @Nullable
    private volatile AppClient mNextInfoType = null;
    private volatile List<TranslationLanguage> mCachedTranslationLanguages;
    private volatile boolean mIsUnplayable;

    private VideoInfoService() {
        mVideoInfoApi = RetrofitHelper.create(VideoInfoApi.class);
    }

    public static VideoInfoService instance() {
        if (sInstance == null) {
            sInstance = new VideoInfoService();
        }

        return sInstance;
    }

    public VideoInfo getVideoInfo(String videoId, String clickTrackingParams) {
        if (videoId == null) {
            return null;
        }

        AppService.instance().resetClientPlaybackNonce(); // history fix: unique value per each video info

        VideoInfo result = firstPlayable(videoId, clickTrackingParams);

        if (result == null) {
            Log.e(TAG, "Can't get video info. videoId: %s", videoId);
            return null;
        }

        long startMs = SystemClock.elapsedRealtime();
        applyFixesIfNeeded(result, videoId, clickTrackingParams);
        android.util.Log.i("STPerf", "[core] applyFixes: " + (SystemClock.elapsedRealtime() - startMs) + " ms");

        startMs = SystemClock.elapsedRealtime();
        transformFormats(result);
        android.util.Log.i("STPerf", "[core] transformFormats (sig + pot): " + (SystemClock.elapsedRealtime() - startMs) + " ms");

        persistRecentTypeIfNeeded(result);

        mIsUnplayable = result.isUnplayable();

        return result;
    }

    public VideoInfo getAuthVideoInfo(String videoId, String clickTrackingParams) {
        if (videoId == null) {
            return null;
        }

        // Only the TV client supports auth features
        return getVideoInfo(TV_CLIENT, videoId, clickTrackingParams, true);
    }

    private VideoInfo firstPlayable(String videoId, String clickTrackingParams) {
        VideoInfo result = firstInfoWith(videoId, clickTrackingParams, info -> !info.isUnplayable());

        return result != null ? result : firstInfoWith(videoId, clickTrackingParams, info -> info.getRegularFormats() != null);
    }

    private interface InfoTester {
        boolean test(VideoInfo info);
    }

    private VideoInfo firstInfoWith(String videoId, String clickTrackingParams, InfoTester infoTester) {
        //final AppClient beginType = getDefaultClient();
        final AppClient beginType = mNextInfoType != null ? mNextInfoType : VIDEO_INFO_TYPE_LIST[0];
        AppClient nextType = beginType;
        boolean visitorRotated = false;

        do {
            if (!nextType.isAuthSupported() && isInBotCheckCooldown(nextType)) {
                nextType = Helpers.getNextValue(VIDEO_INFO_TYPE_LIST, nextType);
                continue;
            }

            VideoInfo result = getVideoInfoWithRentFix(nextType, videoId, clickTrackingParams);

            // Morphe StreamingDataRequest pattern: rotate native VisitorData once if a signed-out client hits a bot check
            boolean hitBotCheck = false;
            if (!visitorRotated && result != null && !nextType.isAuthSupported() && result.isBotCheck()) {
                hitBotCheck = true;
                visitorRotated = true;
                android.util.Log.w("STPerf", "[core] bot check on " + nextType + ", rotating VisitorData and retrying");
                if (!nextType.isJsRequired()) {
                    NativeVisitorIdService.rotateVisitorData();
                } else {
                    mAppService.invalidateVisitorData();
                }
                result = getVideoInfoWithRentFix(nextType, videoId, clickTrackingParams);
            }

            if (result != null && infoTester.test(result)) {
                mBotCheckCooldownUntilMs.remove(nextType);
                return result;
            }

            if (hitBotCheck && !nextType.isAuthSupported()) {
                mBotCheckCooldownUntilMs.put(nextType, SystemClock.elapsedRealtime() + BOT_CHECK_COOLDOWN_MS);
                android.util.Log.i("STPerf", "[core] " + nextType + " cooling down for 20m after repeated bot check");
            }

            nextType = Helpers.getNextValue(VIDEO_INFO_TYPE_LIST, nextType);
        } while (nextType != beginType);

        return null;
    }

    private boolean isInBotCheckCooldown(AppClient client) {
        Long untilMs = mBotCheckCooldownUntilMs.get(client);
        if (untilMs == null) {
            return false;
        }
        if (SystemClock.elapsedRealtime() >= untilMs) {
            mBotCheckCooldownUntilMs.remove(client);
            return false;
        }
        return true;
    }

    /**
     * The client that will be tried first on the next video info request
     */
    public AppClient getStartClient() {
        return mNextInfoType != null ? mNextInfoType : VIDEO_INFO_TYPE_LIST[0];
    }

    public boolean switchNextFormat(boolean force) {
        // Try to reset pot cache for the last video
        if (!force && !mIsUnplayable && mActualInfoType != null && PoTokenGate.resetCache(mActualInfoType)) {
            return false;
        }

        // And last, try to switch the client
        nextVideoInfoType();
        return mNextInfoType == VIDEO_INFO_TYPE_LIST[0];
    }

    public void switchNextSubtitle() {
        CaptionTrack.sFormat = Helpers.getNextValue(CaptionTrack.CaptionFormat.values(), CaptionTrack.sFormat);
    }

    public void resetInfoType() {
        mBotCheckCooldownUntilMs.clear();
        resetInfoTypeToDefault();
        PoTokenGate.resetCache();
    }

    private void nextVideoInfoType() {
        mNextInfoType = Helpers.getNextValue(VIDEO_INFO_TYPE_LIST, mActualInfoType);
    }

    private VideoInfo getVideoInfoWithRentFix(AppClient client, String videoId, String clickTrackingParams) {
        VideoInfo result = getVideoInfo(client, videoId, clickTrackingParams, true);

        if (result != null && result.isRent()) {
            Log.e(TAG, "Found rent content. Show trailer instead...");
            result = getVideoInfo(client, result.getTrailerVideoId(), clickTrackingParams, true);
        }

        return result;
    }

    private VideoInfo getVideoInfo(AppClient client, String videoId, String clickTrackingParams, boolean useAuth) {
        VideoInfo result;

        if (client == AppClient.INITIAL) {
            result = InitialResponseService.getVideoInfo(videoId, client.isAuthSupported() && useAuth);
        } else {
            long startMs = SystemClock.elapsedRealtime();
            String videoInfoQuery = VideoInfoApiHelper.getVideoInfoQuery(client, videoId, clickTrackingParams);
            long queryMs = SystemClock.elapsedRealtime() - startMs;
            result = getVideoInfo(client, videoInfoQuery, useAuth);
            int adaptiveCount = result != null && result.getAdaptiveFormats() != null ? result.getAdaptiveFormats().size() : 0;
            boolean hasDirectDash = adaptiveCount > 0 && !result.getAdaptiveFormats().get(0).isBroken();
            android.util.Log.i("STPerf", "[core] player request " + client + ": query " + queryMs + " ms, request "
                    + (SystemClock.elapsedRealtime() - startMs - queryMs) + " ms, playable=" + (result != null && !result.isUnplayable())
                    + ", adaptive=" + adaptiveCount + ", directDash=" + hasDirectDash);
        }

        if (result != null) {
            result.setClient(client);
        }

        return result;
    }

    private VideoInfo getVideoInfo(AppClient client, String videoInfoQuery, boolean useAuth) {
        boolean auth = client.isAuthSupported() && useAuth;

        if (client.isReelClient()) {
            Call<VideoInfoReel> wrapper = mVideoInfoApi.getVideoInfoReel(videoInfoQuery, mAppService.getVisitorData(),
                    client.getUserAgent(), client.getInnerTubeName(), client.getClientVersion());
            return getVideoInfoReel(wrapper, auth);
        }

        if (!client.isJsRequired()) {
            String nativeVisitor = NativeVisitorIdService.getVisitorData();
            Call<VideoInfo> wrapper = mVideoInfoApi.getVideoInfoNative(videoInfoQuery, nativeVisitor,
                    client.getUserAgent(), client.getInnerTubeName(), client.getClientVersion());
            return getVideoInfo(wrapper, auth);
        }

        Call<VideoInfo> wrapper = mVideoInfoApi.getVideoInfo(videoInfoQuery, mAppService.getVisitorData(),
                client.getUserAgent(), client.getInnerTubeName(), client.getClientVersion());
        return getVideoInfo(wrapper, auth);
    }

    private @Nullable VideoInfo getVideoInfo(Call<VideoInfo> wrapper, boolean auth) {
        VideoInfo videoInfo = RetrofitHelper.get(wrapper, auth);

        if (videoInfo == null) {
            return null;
        }

        videoInfo.setAuth(auth);

        return videoInfo;
    }

    private @Nullable VideoInfo getVideoInfoReel(Call<VideoInfoReel> wrapper, boolean auth) {
        VideoInfoReel videoInfo = RetrofitHelper.get(wrapper, auth);

        if (videoInfo == null || videoInfo.getVideoInfo() == null) {
            return null;
        }

        videoInfo.getVideoInfo().setAuth(auth);

        return videoInfo.getVideoInfo();
    }

    private VideoInfoHls getVideoInfoIOSHls(String videoId, String clickTrackingParams) {
        String videoInfoQuery = VideoInfoApiHelper.getVideoInfoQuery(IOS_CLIENT, videoId, clickTrackingParams);
        return getVideoInfoHls(IOS_CLIENT, videoInfoQuery, false);
    }

    private VideoInfoHls getVideoInfoHls(AppClient client, String videoInfoQuery, boolean useAuth) {
        Call<VideoInfoHls> wrapper = mVideoInfoApi.getVideoInfoHls(videoInfoQuery, mAppService.getVisitorData(),
                client.getUserAgent(), client.getInnerTubeName(), client.getClientVersion());

        return RetrofitHelper.get(wrapper, client.isAuthSupported() && useAuth);
    }

    private void applyFixesIfNeeded(VideoInfo result, String videoId, String clickTrackingParams) {
        if (result == null || result.isUnplayable()) {
            return;
        }

        if (shouldObtainExtendedFormats(result) || result.isStoryboardBroken()) {
            Log.d(TAG, "Enable high bitrate formats...");
            VideoInfoHls videoInfoHls = getVideoInfoIOSHls(videoId, clickTrackingParams);
            if (videoInfoHls != null && shouldObtainExtendedFormats(result)) {
                result.setHlsManifestUrl(videoInfoHls.getHlsManifestUrl());
            }
            if (videoInfoHls != null && result.isStoryboardBroken()) {
                result.setStoryboardSpec(videoInfoHls.getStoryboardSpec());
            }
        }

        // TV and others has a limited number of auto generated subtitles
        if (needMoreSubtitles(result)) {
            Log.d(TAG, "Enable full list of auto generated subtitles...");

            if (mCachedTranslationLanguages == null || mCachedTranslationLanguages.size() < 100) {
                fetchTranslationLanguagesAsync(videoId, clickTrackingParams);
            }

            if (mCachedTranslationLanguages != null) {
                result.setTranslationLanguages(mCachedTranslationLanguages);
            }
        }
    }

    private volatile boolean mFetchingTranslations;

    private void fetchTranslationLanguagesAsync(String videoId, String clickTrackingParams) {
        if (mFetchingTranslations) {
            return;
        }
        mFetchingTranslations = true;
        Thread thread = new Thread(() -> {
            try {
                String query = VideoInfoApiHelper.getVideoInfoQuery(AppClient.WEB_DUMMY, videoId, clickTrackingParams);
                VideoInfo webInfo = getVideoInfo(AppClient.WEB_DUMMY, query, false);
                if (webInfo != null && webInfo.getTranslationLanguages() != null) {
                    mCachedTranslationLanguages = webInfo.getTranslationLanguages();
                }
            } catch (Exception e) {
                e.printStackTrace();
            } finally {
                mFetchingTranslations = false;
            }
        }, "SubLangFetch");
        thread.setDaemon(true);
        thread.start();
    }

    private void resetInfoTypeToDefault() {
        mNextInfoType = null;
        mActualInfoType = VIDEO_INFO_TYPE_LIST[0];
        persistVideoInfoType();
    }

    private void persistVideoInfoType() {
        if (!GlobalPreferences.isInitialized()) {
            return;
        }

        getData().setVideoInfoType(mActualInfoType != null ? mActualInfoType.ordinal() : -1);
    }

    private void persistRecentTypeIfNeeded(VideoInfo videoInfo) {
        if (videoInfo == null || videoInfo.isUnplayable() || videoInfo.getClient() == mActualInfoType) {
            return;
        }

        mActualInfoType = videoInfo.getClient();
        persistVideoInfoType();
    }

    private static boolean shouldObtainExtendedFormats(VideoInfo result) {
        return getData().isFormatEnabled(MediaServiceData.FORMATS_EXTENDED_HLS) && result.isExtendedHlsFormatsBroken();
    }

    private static boolean shouldUnlockMoreSubtitles(VideoInfo videoInfo) {
        return videoInfo != null && videoInfo.hasSubtitles() && getData().isMoreSubtitlesUnlocked();
    }

    private static boolean needMoreSubtitles(VideoInfo videoInfo) {
        return videoInfo != null && videoInfo.hasSubtitles() && (videoInfo.getTranslationLanguages() == null || videoInfo.getTranslationLanguages().size() < 100);
    }

    private static boolean isAuthSupported(AppClient client) {
        return client != null && client.isAuthSupported();
    }
}
