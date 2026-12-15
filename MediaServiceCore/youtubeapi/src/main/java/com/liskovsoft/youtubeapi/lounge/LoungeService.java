package com.liskovsoft.youtubeapi.lounge;

import android.content.Context;
import android.media.AudioManager;
import com.liskovsoft.mediaserviceinterfaces.RemoteControlService;
import com.liskovsoft.sharedutils.helpers.AppInfoHelpers;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.sharedutils.prefs.GlobalPreferences;
import com.liskovsoft.googlecommon.common.converters.jsonpath.typeadapter.JsonPathTypeAdapter;
import com.liskovsoft.googlecommon.common.helpers.DefaultHeaders;
import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper;
import com.liskovsoft.googlecommon.common.helpers.RetrofitOkHttpHelper;
import com.liskovsoft.googlecommon.common.helpers.ServiceHelper;
import com.liskovsoft.googlecommon.common.models.auth.info.AccountInt;
import com.liskovsoft.googlecommon.service.oauth.YouTubeAccount;
import com.liskovsoft.mediaserviceinterfaces.oauth.Account;
import com.liskovsoft.youtubeapi.app.AppService;
import com.liskovsoft.youtubeapi.auth.V2.AuthService;
import com.liskovsoft.youtubeapi.lounge.models.bind.ScreenId;
import com.liskovsoft.youtubeapi.lounge.models.commands.CommandItem;
import com.liskovsoft.youtubeapi.lounge.models.commands.CommandList;
import com.liskovsoft.youtubeapi.lounge.models.commands.PlaylistParams;
import com.liskovsoft.youtubeapi.lounge.models.info.PairingCodeV2;
import com.liskovsoft.youtubeapi.lounge.models.info.TokenInfo;
import com.liskovsoft.youtubeapi.lounge.models.info.TokenInfoList;
import com.liskovsoft.youtubeapi.service.YouTubeSignInService;
import com.liskovsoft.youtubeapi.service.internal.MediaServiceData;
import okhttp3.FormBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Request.Builder;
import okhttp3.Response;
import retrofit2.Call;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.nio.charset.Charset;
import java.util.Map;
import org.json.JSONObject;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

public class LoungeService {
    private static final String TAG = LoungeService.class.getSimpleName();
    private static final long TOKEN_ACTIVE_TIME_MS = 30 * 60 * 1_000;
    // Keep the backchannel long-poll alive for 3 min (Cobalt/TVHTML5 style) so passively attached
    // phones stay connected cleanly without dropping every 30s.
    private static final long BACKCHANNEL_MAX_TIME_MS = 180_000;
    private static final long DIAL_LAUNCH_GRACE_MS = 15_000;
    private volatile long mLastDialPairingMs;
    private static LoungeService sInstance;
    private final BindManager mBindManager;
    private final InfoManager mInfoManager;
    private final CommandManager mCommandManager;
    private final JsonPathTypeAdapter<CommandList> mLineSkipAdapter;
    private String mScreenName;
    private String mLoungeToken;
    private String mDeviceId;
    private long mTokenInitTimeMs;
    private String mScreenId;
    private String mScreenIdSecret;
    private String mSessionId;
    private String mGSessionId;
    private String mCtt;
    private String mPlaylistIndex;
    private String mPlaylistId;
    // Phone's queue: the video it asked for and the queue's video ids
    private String mPlaylistVideoId;
    private String[] mPlaylistVideoIds;
    private boolean mTokenHasAuth;
    // Last known playback state. Used to answer the phone's queries even when the player is closed.
    private volatile String mLastVideoId;
    private long mLastPositionMs = -1;
    private long mLastDurationMs = -1;
    private int mLastState = RemoteControlService.STATE_IDLE;
    private long mLastSnapshotTimeMs;
    private volatile int mLastVolume = -1;
    // Index of the last array received in the current session (BrowserChannel AID)
    private volatile int mLastArrayId = -1;
    private volatile okhttp3.Call mBackchannelCall;
    private OkHttpClient mBackchannelClient;
    private volatile boolean mNewSessionRequested;
    // BrowserChannel request id and offset of the forward channel: RID random at open, ofs starts at 0 and advances by count
    private int mRid;
    private int mOfs;
    private long mLastNowPlayingAutoReplyMs;
    // Dedicated lock for playback snapshot & queue fields so network I/O never blocks state updates or causes videoId races
    private final Object mStateLock = new Object();
    // Session state given by the server (loungeStatus). Persisted across restarts so phones auto-reattach on cold start.
    private volatile String mCachedSessionState;
    private volatile String mRemoteRefreshIntervalMs;
    // Cobalt / YouTube TV DIAL identity tokens from /tv_config (required by YouTube & YouTube Music mobile for cold auto-connect!)
    private volatile String mYumi;
    private volatile String mOisi;
    private volatile String mOisiTimestamp;
    private volatile long mTvConfigFetchTimeMs;
    private volatile String mObfuscatedGaiaId;
    private volatile String mLastDialPlayerState;
    private volatile String mLastAuthFingerprint = "";
    private OkHttpClient mTvConfigClient;
    private boolean mAccountListenerRegistered;
    private final com.liskovsoft.mediaserviceinterfaces.SignInService.OnAccountChange mAccountChangeListener = account -> {
        android.util.Log.i(TAG, "Account changed -> refreshing /tv_config DIAL identity (yumi/oisi) and Lounge session");
        mLastAuthFingerprint = "";
        mTvConfigFetchTimeMs = 0;
        mOisi = null;
        mOisiTimestamp = null;
        mObfuscatedGaiaId = null;
        mLoungeToken = null;
        this.mPostExecutor.execute(() -> {
            initConstants();
            mNewSessionRequested = true;
            reopenBackchannel("account changed");
        });
    };
    private volatile Runnable mOnIdentityUpdatedListener;
    // Forward channel: one request at a time, in order (see postCommand)
    private final java.util.concurrent.ScheduledExecutorService mPostExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "SmartTube-Lounge-Post");
        thread.setDaemon(true);
        return thread;
    });

    private LoungeService() {
        mBindManager = RetrofitHelper.create(BindManager.class);
        mInfoManager = RetrofitHelper.create(InfoManager.class);
        mCommandManager = RetrofitHelper.create(CommandManager.class);
        mLineSkipAdapter = RetrofitHelper.adaptJsonPathSkip(CommandList.class);
    }

    public static LoungeService instance() {
        if (sInstance == null) {
            sInstance = new LoungeService();
        }

        return sInstance;
    }

    public String getScreenId() {
        if (mScreenId == null && MediaServiceData.instance().getScreenId() == null) {
            initConstants();
        }
        return mScreenId != null ? mScreenId : MediaServiceData.instance().getScreenId();
    }

    public String getLoungeToken() {
        if (mLoungeToken == null || isTokenOutdated()) {
            initConstants();
        }
        return mLoungeToken;
    }

    /**
     * How often the phones must refresh the lounge token (DIAL additional data, like the official TV app).
     */
    public String getRemoteRefreshIntervalMs() {
        return mRemoteRefreshIntervalMs;
    }

    public String getDeviceId() {
        if (mDeviceId == null) {
            mDeviceId = MediaServiceData.instance().getDeviceId();
        }
        return mDeviceId;
    }

    public String getYumi() {
        return mYumi;
    }

    public String getOisi() {
        return mOisi;
    }

    public String getOisiTimestamp() {
        return mOisiTimestamp;
    }

    public String getObfuscatedGaiaId() {
        return mObfuscatedGaiaId;
    }

    /**
     * Exact YouTube TV (Kabuki sYb/wP) DIAL <playerState> value:
     * "2" when actively playing, "3" when paused/buffering, null when idle/stopped.
     */
    public String getDialPlayerState() {
        String vid = mLastVideoId;
        if (vid == null || vid.isEmpty()) {
            return null;
        }
        return mLastState == RemoteControlService.STATE_PLAYING ? "2" : "3";
    }

    private void notifyDialPlayerStateIfChanged() {
        String nowState = getDialPlayerState();
        String prev = mLastDialPlayerState;
        if ((nowState == null && prev == null) || (nowState != null && nowState.equals(prev))) {
            return;
        }
        mLastDialPlayerState = nowState;
        Runnable listener = mOnIdentityUpdatedListener;
        if (listener != null) {
            try {
                listener.run();
            } catch (Throwable ignored) {}
        }
    }

    public void setOnIdentityUpdatedListener(Runnable listener) {
        mOnIdentityUpdatedListener = listener;
    }

    /**
     * Triggers /tv_config (yumi + oisi) and obfuscatedGaiaId fetch if missing or stale.
     * Safe to call from background threads (e.g. DialDiscoveryServer startup).
     */
    public void ensureDialIdentityReady() {
        initConstants();
    }

    public boolean registerDialPairingCode(String pairingCode) {
        if (pairingCode == null || pairingCode.isEmpty()) {
            return false;
        }
        initConstants();
        if (mScreenId == null) {
            return false;
        }
        try {
            FormBody.Builder formBuilder = new FormBody.Builder()
                    .add("access_type", BindParams.ACCESS_TYPE)
                    .add("app", BindParams.APP)
                    .add("pairing_code", pairingCode)
                    .add("screen_id", mScreenId)
                    .add("screen_name", mScreenName != null ? mScreenName : "SmartTube Reborn")
                    .add("device_id", mDeviceId != null ? mDeviceId : "")
                    .add("screen_id_type", "STANDARD");
            addScreenSecret(formBuilder);
            FormBody formBody = formBuilder.build();
            Builder reqBuilder = new Builder()
                    .url("https://www.youtube.com/api/lounge/pairing/register_pairing_code")
                    .post(formBody);
            if (mLoungeToken != null) {
                reqBuilder.header("X-YouTube-LoungeId-Token", mLoungeToken);
            }
            for (Map.Entry<String, String> entry : RetrofitOkHttpHelper.getAuthHeaders().entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    reqBuilder.header(entry.getKey(), entry.getValue());
                }
            }
            try (Response response = RetrofitOkHttpHelper.getClient().newCall(reqBuilder.build()).execute()) {
                int code = response.code();
                android.util.Log.i(TAG, "registerDialPairingCode(" + pairingCode + ") -> HTTP " + code + " for screenId=" + mScreenId);
                if (response.isSuccessful()) {
                    // Its connection only reached a new session (like the TV app launched by DIAL), not the current one.
                    mLastDialPairingMs = System.currentTimeMillis();
                    mNewSessionRequested = true;
                    reopenBackchannel("DIAL pairing, new session");
                }
                return response.isSuccessful();
            }
        } catch (Exception e) {
            Log.e(TAG, "registerDialPairingCode error: " + e.getMessage());
            android.util.Log.e(TAG, "registerDialPairingCode error: " + e.getMessage());
            return false;
        }
    }

    public String getPairingCode() {
        initConstants();

        return getPairingCodeInt();
    }

    private String getPairingCodeInt() {
        if (mLoungeToken == null || mScreenId == null) {
            return null;
        }

        Call<PairingCodeV2> pairingCodeWrapper = mInfoManager.getPairingCodeV2(
                mLoungeToken,
                mScreenId,
                mScreenName,
                BindParams.ACCESS_TYPE,
                BindParams.APP,
                mDeviceId,
                BindParams.QR,
                mScreenIdSecret,
                mScreenIdSecret != null ? mScreenId : null,
                mScreenIdSecret != null ? BindParams.ENFORCE_SECRET : null);
        PairingCodeV2 pairingCode = RetrofitHelper.get(pairingCodeWrapper);

        mLoungeToken = null; // apply changes (restart the service)

        // Pairing code XXX-XXX-XXX-XXX
        return pairingCode != null ? pairingCode.getPairingCode() : null;
    }

    /**
     * Process couldn't be stopped, only interrupted.
     */
    public void startListening(OnCommand callback) {
        // It's common to stream to be interrupted multiple times
        while (true) {
            try {
                initConstants();
                startListeningInt(callback);
                if (!mNewSessionRequested) {
                    Thread.sleep(3_000); // fix too frequent request
                }
            } catch (SocketTimeoutException e) {
                Log.e(TAG, "Connection hanged. Reconnecting...");
            } catch (InterruptedIOException e) {
                Log.e(TAG, "Oops. Stopping. Listening thread interrupted.");
                break;
            } catch (InterruptedException e) {
                Log.e(TAG, "Oops. Stopping. Listening thread interrupted.");
                break;
            } catch (NullPointerException e) {
                Log.e(TAG, "Oops. Stopping. Got NPE.");
                e.printStackTrace();
                break;
            } catch (Exception e) {
                Log.e(TAG, e.getMessage());
                // Continue to listen whichever is happening.
            }
        }
    }

    private synchronized void initConstants() {
        try {
            YouTubeSignInService signInService = YouTubeSignInService.instance();
            if (!mAccountListenerRegistered) {
                mAccountListenerRegistered = true;
                signInService.addOnAccountChange(mAccountChangeListener);
            }
            signInService.checkAuth();
        } catch (Throwable ignored) {}

        Map<String, String> authHeaders = RetrofitOkHttpHelper.getAuthHeaders();
        String authHeader = authHeaders.get("Authorization");
        String pageIdHeader = authHeaders.get("X-Goog-Pageid");
        boolean hasAuthNow = authHeader != null && !authHeader.isEmpty();
        String authFingerprint = (authHeader != null ? authHeader : "") + "|" + (pageIdHeader != null ? pageIdHeader : "");
        boolean authChanged = !authFingerprint.equals(mLastAuthFingerprint);
        if (authChanged) {
            mLastAuthFingerprint = authFingerprint;
            mTvConfigFetchTimeMs = 0;
            mObfuscatedGaiaId = null;
            if (hasAuthNow) {
                mLoungeToken = null;
            }
        } else if (hasAuthNow && !mTokenHasAuth) {
            mLoungeToken = null;
        }

        if (mScreenName == null) {
            mScreenName = String.format(
                    "%s (%s)",
                    Helpers.getUserDeviceName(GlobalPreferences.context()),
                    AppInfoHelpers.getAppLabel(GlobalPreferences.context())
            );
        }

        if (mLoungeToken == null || isTokenOutdated()) {
            TokenInfo screen = getTokenInfo();

            if (screen != null) {
                mLoungeToken = screen.getLoungeToken();
                mScreenId = screen.getScreenId();
                mScreenIdSecret = MediaServiceData.instance().getScreenIdSecret();
                mTokenInitTimeMs = System.currentTimeMillis();
                mTokenHasAuth = hasAuthNow;
                mRemoteRefreshIntervalMs = screen.getRemoteRefreshIntervalMs();
                android.util.Log.i(TAG, "Lounge token initialized: screenId=" + mScreenId + ", hasSecret=" + (mScreenIdSecret != null) + ", hasAuth=" + mTokenHasAuth);
            }
        }

        if (mDeviceId == null) {
            mDeviceId = MediaServiceData.instance().getDeviceId();
        }

        if (mCachedSessionState == null) {
            mCachedSessionState = MediaServiceData.instance().getCachedSessionState();
            if (mCachedSessionState != null) {
                android.util.Log.i(TAG, "Restored persisted cachedSessionState (len=" + mCachedSessionState.length() + ")");
            }
        }

        if (hasAuthNow && mObfuscatedGaiaId == null) {
            fetchObfuscatedGaiaId(pageIdHeader);
        }

        if (mTvConfigFetchTimeMs == 0 || (System.currentTimeMillis() - mTvConfigFetchTimeMs) > TOKEN_ACTIVE_TIME_MS
                || (hasAuthNow && (mOisi == null || "null".equals(mOisi)))) {
            fetchTvConfigIdentity(authHeader, pageIdHeader);
        }
    }

    /**
     * Fetches yumi and oisi from official YouTube TV /tv_config endpoint (identical to Cobalt/TizenTube Kabuki Zxa).
     * Mobile YouTube and YouTube Music require oisi + oisiTimestamp + yumi in DIAL additionalData to verify
     * same-account ownership before auto-connecting on cold start.
     */
    private static String extractYtCfgString(String html, String key) {
        if (html == null || key == null) return null;
        String needle = "\"" + key + "\":\"";
        int idx = html.indexOf(needle);
        if (idx < 0) return null;
        int start = idx + needle.length();
        int end = html.indexOf('"', start);
        if (end <= start) return null;
        return html.substring(start, end).replace("\\u003d", "=").replace("\\/", "/");
    }

    private synchronized OkHttpClient getTvConfigClient() {
        if (mTvConfigClient == null) {
            // Standard HTTP/2 OkHttpClient (no forced HTTP/1.1 or legacy TLS cipher override)
            mTvConfigClient = new OkHttpClient.Builder()
                    .connectTimeout(10, TimeUnit.SECONDS)
                    .readTimeout(10, TimeUnit.SECONDS)
                    .build();
        }
        return mTvConfigClient;
    }

    private void fetchTvConfigIdentity(String authHeader, String pageIdHeader) {
        try {
            String release = android.os.Build.VERSION.RELEASE != null ? android.os.Build.VERSION.RELEASE : "11";
            String manufacturer = android.os.Build.MANUFACTURER != null ? android.os.Build.MANUFACTURER : "NVIDIA";
            String model = android.os.Build.MODEL != null ? android.os.Build.MODEL : "SHIELD Android TV";
            String hw = android.os.Build.HARDWARE != null ? android.os.Build.HARDWARE : "darcy";
            String buildId = android.os.Build.ID != null ? android.os.Build.ID : "RQ1A.210105.003";

            String cobaltUa = "Mozilla/5.0 (Linux arm64-v8a; Android " + release + ") Cobalt/27.lts.10.1034943-gold (unlike Gecko) v8/8.8.278.8-jit gles Starboard/17, "
                    + manufacturer + "_ATV_" + hw + "_0/" + buildId + " (" + manufacturer + ", " + model + ") com.google.android.youtube.tv/5.30.301";

            OkHttpClient h2Client = getTvConfigClient();

            // Step 1: Bootstrap /tv session tokens (visitorData, deviceExperimentId, EACR, LAVA, cookies)
            String eacr = null, lava = null, visitorData = null, devExpId = null, cookie = null;
            try {
                Request tvReq = new Builder()
                        .url("https://www.youtube.com/tv")
                        .get()
                        .header("User-Agent", cobaltUa)
                        .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                        .header("Accept-Language", "fr-FR,fr;q=0.9,en;q=0.8")
                        .build();
                try (Response tvResp = h2Client.newCall(tvReq).execute()) {
                    if (tvResp.isSuccessful() && tvResp.body() != null) {
                        StringBuilder csb = new StringBuilder();
                        for (String sc : tvResp.headers("Set-Cookie")) {
                            String scLower = sc.toLowerCase(java.util.Locale.ROOT);
                            if (scLower.contains("path=/tv;") || scLower.endsWith("path=/tv")) continue;
                            if (scLower.contains("expires=tue, 19-mar-2024") || scLower.contains("max-age=0")) continue;
                            int semi = sc.indexOf(';');
                            String pair = semi > 0 ? sc.substring(0, semi).trim() : sc.trim();
                            if (!pair.isEmpty() && !pair.endsWith("=")) {
                                if (csb.length() > 0) csb.append("; ");
                                csb.append(pair);
                            }
                        }
                        cookie = csb.toString();
                        String html = tvResp.body().string();
                        eacr = extractYtCfgString(html, "LIVING_ROOM_EACR_TOKEN");
                        lava = extractYtCfgString(html, "SERIALIZED_LAVA_DEVICE_CONTEXT");
                        visitorData = extractYtCfgString(html, "visitorData");
                        devExpId = extractYtCfgString(html, "deviceExperimentId");
                    }
                }
            } catch (Throwable e) {
                android.util.Log.w(TAG, "tv bootstrap warning: " + e.getMessage());
            }

            // Step 2: Fetch /tv_config WITH &ifa=<deviceId> (required by YouTube backend to emit 92-char <oisi>!)
            String ifa = (mDeviceId != null && !mDeviceId.isEmpty()) ? mDeviceId : java.util.UUID.randomUUID().toString();
            String url = "https://www.youtube.com/tv_config?action_get_config=true&client=lb4&theme=cl&ifa="
                    + java.net.URLEncoder.encode(ifa, "UTF-8");
            if (pageIdHeader != null && !pageIdHeader.isEmpty()) {
                url += "&pageId=" + java.net.URLEncoder.encode(pageIdHeader, "UTF-8");
            }

            Builder rb = new Builder()
                    .url(url)
                    .get()
                    .header("User-Agent", cobaltUa)
                    .header("Referer", DefaultHeaders.REFERER)
                    .header("Accept", "*/*")
                    .header("Accept-Language", "fr-FR,fr;q=0.9,en;q=0.8")
                    .header("Sec-Fetch-Site", "same-origin")
                    .header("Sec-Fetch-Mode", "cors")
                    .header("Sec-Fetch-Dest", "empty");
            if (authHeader != null && !authHeader.isEmpty()) {
                rb.header("Authorization", authHeader);
            }
            if (pageIdHeader != null && !pageIdHeader.isEmpty()) {
                rb.header("X-Goog-PageId", pageIdHeader);
            }
            if (visitorData != null && !visitorData.isEmpty()) rb.header("X-Goog-Visitor-Id", visitorData);
            if (devExpId != null && !devExpId.isEmpty()) rb.header("X-YouTube-Device-Experiment-Id", devExpId);
            if (eacr != null && !eacr.isEmpty()) rb.header("X-YouTube-EACR-Token", eacr);
            if (lava != null && !lava.isEmpty()) rb.header("X-YouTube-Lava-Device-Context", lava);
            if (cookie != null && !cookie.isEmpty()) rb.header("Cookie", cookie);

            String prevOisi = mOisi;
            try (Response response = h2Client.newCall(rb.build()).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    String body = response.body().string();
                    int jsonStart = body.indexOf("{");
                    if (jsonStart > 0) body = body.substring(jsonStart);
                    JSONObject root = new JSONObject(body);
                    JSONObject authCfg = root.optJSONObject("authenticatedConfig");
                    if (authCfg != null) {
                        String y = authCfg.optString("yumi", null);
                        String o = authCfg.optString("oisi", null);
                        if (y != null && !y.isEmpty() && y.length() <= 128) {
                            mYumi = y;
                        }
                        if (o != null && !o.isEmpty()) {
                            mOisi = o;
                        } else if (authHeader == null || authHeader.isEmpty()) {
                            mOisi = "null";
                        }
                    }
                } else {
                    android.util.Log.w(TAG, "tv_config HTTP " + response.code());
                }
            }
            mOisiTimestamp = String.valueOf(System.currentTimeMillis());
            mTvConfigFetchTimeMs = System.currentTimeMillis();
            android.util.Log.i(TAG, "DIAL identity ready: yumiLen=" + (mYumi != null ? mYumi.length() : 0)
                    + ", oisiLen=" + (mOisi != null ? mOisi.length() : 0)
                    + ", oisiValid=" + (mOisi != null && !"null".equals(mOisi)));
            if (mOisi != null && !mOisi.equals(prevOisi) && mOnIdentityUpdatedListener != null) {
                try {
                    mOnIdentityUpdatedListener.run();
                } catch (Throwable ignored) {}
            }
        } catch (Throwable e) {
            android.util.Log.w(TAG, "tv_config fetch error: " + e.getMessage());
        }
    }
    private void fetchObfuscatedGaiaId(String pageIdHeader) {
        try {
            if (pageIdHeader != null && !pageIdHeader.isEmpty()) {
                mObfuscatedGaiaId = pageIdHeader;
                android.util.Log.i(TAG, "Using delegated pageId as obfuscatedGaiaId (len=" + pageIdHeader.length() + ")");
                return;
            }
            Account selected = YouTubeSignInService.instance().getSelectedAccount();
            if (selected instanceof YouTubeAccount) {
                String accPageId = ((YouTubeAccount) selected).getPageIdToken();
                if (accPageId != null && !accPageId.isEmpty()) {
                    mObfuscatedGaiaId = accPageId;
                    android.util.Log.i(TAG, "Using account pageIdToken as obfuscatedGaiaId (len=" + accPageId.length() + ")");
                    return;
                }
            }
            java.util.List<AccountInt> accounts = AuthService.instance().getAccounts();
            if (accounts != null) {
                String fallback = null;
                for (AccountInt acc : accounts) {
                    if (acc == null) continue;
                    String gaiaId = acc.getObfuscatedGaiaId();
                    if (gaiaId == null || gaiaId.isEmpty()) continue;
                    if (acc.isSelected()) {
                        mObfuscatedGaiaId = gaiaId;
                        break;
                    }
                    if (fallback == null) {
                        fallback = gaiaId;
                    }
                }
                if (mObfuscatedGaiaId == null) {
                    mObfuscatedGaiaId = fallback;
                }
                if (mObfuscatedGaiaId != null) {
                    android.util.Log.i(TAG, "Resolved obfuscatedGaiaId from accounts_list (len=" + mObfuscatedGaiaId.length() + ")");
                }
            }
        } catch (Throwable e) {
            android.util.Log.w(TAG, "fetchObfuscatedGaiaId error: " + e.getMessage());
        }
    }

    private void startListeningInt(OnCommand callback) throws IOException {
        Log.d(TAG, "Opening session...");

        mNewSessionRequested = false;
        CommandList sessionInfos = getSessionBind();

        if (sessionInfos == null) {
            Log.e(TAG, "Can't open a session because it's empty. Expired lounge token or too frequent request?");
            mLoungeToken = null;
            return;
        }

        mSessionId = sessionInfos.getParam(CommandItem.TYPE_SESSION_ID);
        mGSessionId = sessionInfos.getParam(CommandItem.TYPE_G_SESSION_ID);

        Log.d(TAG, "SID: %s, gsessionid: %s", mSessionId, mGSessionId);
        android.util.Log.i(TAG, "Lounge session opened: screenId=" + mScreenId + ", deviceId=" + mDeviceId + ", SID=" + mSessionId + ", hasAuth=" + mTokenHasAuth);

        mLastArrayId = -1;
        trackArrayIds(sessionInfos);

        if (mDeviceId != null) {
            postCommand(CommandParams.getOnDiscoveryDeviceId(mDeviceId));
        }

        // Initial commands: TYPE_SESSION_ID, TYPE_G_SESSION_ID, TYPE_LOUNGE_STATUS, cached setPlaylist...
        processCommands(sessionInfos, callback, true);

        // Same session, the backchannel is reopened regularly (like the official TV app).
        // Stops when the session is gone (new session) or the service must restart.
        while (mLoungeToken != null && readBackchannel(callback)) {
            android.util.Log.i(TAG, "Backchannel reopened, SID=" + mSessionId + ", AID=" + mLastArrayId);
        }

        Log.d(TAG, "Closing session...");
    }

    private synchronized OkHttpClient getBackchannelClient() {
        if (mBackchannelClient == null) {
            mBackchannelClient = RetrofitOkHttpHelper.getClient().newBuilder()
                    .readTimeout(BACKCHANNEL_MAX_TIME_MS + 10_000, TimeUnit.MILLISECONDS)
                    .callTimeout(BACKCHANNEL_MAX_TIME_MS, TimeUnit.MILLISECONDS)
                    .build();
        }
        return mBackchannelClient;
    }

    /**
     * Reads the phones' commands until the server closes the stream or {@link #BACKCHANNEL_MAX_TIME_MS} is elapsed.
     * @return true to reopen the backchannel in the same session, false to open a new session
     */
    private boolean readBackchannel(OnCommand callback) throws IOException {
        String url = BindParams.createBindRpcUrl(
                mScreenName,
                mDeviceId,
                mLoungeToken,
                mSessionId,
                mGSessionId,
                mScreenIdSecret,
                mLastArrayId,
                mObfuscatedGaiaId);
        Request request = new Builder().url(url).build();
        OkHttpClient client = getBackchannelClient();

        Log.d(TAG, "Starting read session...");

        okhttp3.Call call = client.newCall(request);
        mBackchannelCall = call;
        long startTimeMs = System.currentTimeMillis();
        boolean hasData = false;

        try (Response response = call.execute()) {
            if (!response.isSuccessful() || response.body() == null) {
                // 400 Unknown SID, 410 Gone...: the session is over
                android.util.Log.w(TAG, "Backchannel -> HTTP " + response.code() + ". Opening a new session...");
                return false;
            }

            BufferedReader reader = new BufferedReader(new InputStreamReader(response.body().byteStream()));
            String result = "";
            String line;

            while ((line = reader.readLine()) != null) {
                if (mLoungeToken == null) {
                    // restart service
                    return false;
                }

                hasData = true;
                result += line + "\n";

                boolean isLastLine = line.equals("]") && !result.endsWith("\"noop\"]\n]\n");

                if (isLastLine) {
                    Log.d(TAG, "New command: \n" + result);

                    CommandList infos = toCommandInfos(result);
                    trackArrayIds(infos);

                    processCommands(infos, callback, false);

                    result = "";
                }
            }
        } catch (IOException e) {
            // Canceled by us (timeout or reopen request). A thread interruption (the listening is stopped) isn't a cancel.
            if (call.isCanceled() && !Thread.currentThread().isInterrupted()) {
                return !mNewSessionRequested;
            }
            throw e;
        } finally {
            if (mBackchannelCall == call) {
                mBackchannelCall = null;
            }
        }

        // The server closed the stream. Avoid a tight loop if it does it right away.
        return hasData || System.currentTimeMillis() - startTimeMs > 1_000;
    }

    /**
     * Reopens the backchannel now (same session): picks up what the server holds for this TV (e.g. a phone connection).
     */
    private void reopenBackchannel(String reason) {
        okhttp3.Call call = mBackchannelCall;
        if (call != null && !call.isCanceled()) {
            android.util.Log.i(TAG, "Reopening backchannel: " + reason);
            call.cancel();
        }
    }

    private void trackArrayIds(CommandList commandList) {
        if (commandList == null || commandList.getCommands() == null) {
            return;
        }
        for (CommandItem commandItem : commandList.getCommands()) {
            if (commandItem != null && commandItem.getIndex() > mLastArrayId) {
                mLastArrayId = commandItem.getIndex();
            }
        }
    }

    private void processCommands(CommandList commandList, OnCommand callback, boolean isInitial) {
        if (commandList == null || commandList.getCommands() == null) {
            return;
        }
        for (CommandItem commandItem : commandList.getCommands()) {
            if (commandItem == null) {
                continue;
            }
            String type = commandItem.getType();
            if (!CommandItem.TYPE_NOOP.equals(type)) {
                android.util.Log.i(TAG, "Lounge command received: " + type + (isInitial ? " (initial)" : ""));
            }
            if (CommandItem.TYPE_LOUNGE_STATUS.equals(type) && commandItem.getCachedSessionState() != null) {
                mCachedSessionState = commandItem.getCachedSessionState();
                MediaServiceData.instance().setCachedSessionState(mCachedSessionState);
            }
            if (CommandItem.TYPE_GRACEFUL_RECONNECT.equals(type)) {
                // The server retires this session: open a new one, with the cached state (like the official TV app)
                android.util.Log.i(TAG, "gracefulReconnect received: opening a new session");
                mNewSessionRequested = true;
                reopenBackchannel("gracefulReconnect");
                continue;
            }
            // On routine session bind/reconnect (not a fresh DIAL launch), ignore stale cached setPlaylist
            // so the TV never auto-reopens an old video after the user exited playback!
            if (isInitial && CommandItem.TYPE_SET_PLAYLIST.equals(type)
                    && (System.currentTimeMillis() - mLastDialPairingMs) > DIAL_LAUNCH_GRACE_MS) {
                android.util.Log.i(TAG, "Ignoring stale initial cached setPlaylist on reconnect");
                updateData(commandItem);
                continue;
            }
            updateData(commandItem);
            autoReply(commandItem);
            callback.onCommand(commandItem);
        }
    }

    /**
     * Answers the phone's state queries right away, from the last known playback state.<br/>
     * The phone (YouTube, YouTube Music) won't finish the connection (cast icon stays outlined)
     * until it gets these answers. Don't rely on the player here: it may be closed or showing a preview.
     */
    private void autoReply(CommandItem commandItem) {
        if (commandItem == null || commandItem.getType() == null) {
            return;
        }

        switch (commandItem.getType()) {
            case CommandItem.TYPE_REMOTE_CONNECTED:
                mLastNowPlayingAutoReplyMs = System.currentTimeMillis();
                postCommand(
                        createNowPlaying(),
                        createStateChangeFromSnapshot(),
                        CommandParams.getOnPrevNextChange(true, true),
                        CommandParams.getOnVolumeChanged(getCurrentVolume()));
                break;
            case CommandItem.TYPE_GET_NOW_PLAYING:
                if (System.currentTimeMillis() - mLastNowPlayingAutoReplyMs < 400) {
                    break;
                }
                mLastNowPlayingAutoReplyMs = System.currentTimeMillis();
                postCommand(
                        createNowPlaying(),
                        createStateChangeFromSnapshot(),
                        CommandParams.getOnPrevNextChange(true, true));
                break;
            case CommandItem.TYPE_GET_VOLUME:
                postCommand(CommandParams.getOnVolumeChanged(getCurrentVolume()));
                break;
            case CommandItem.TYPE_GET_SUBTITLES_TRACK:
                postCommand(CommandParams.getOnSubtitlesTrackChanged(null, null));
                break;
            case CommandItem.TYPE_ALWAYS_CONNECTED_PING:
                if (commandItem.getHandshakeId() != null && !commandItem.getHandshakeId().isEmpty()) {
                    android.util.Log.i(TAG, "Replying alwaysConnectedHandshakeAwarenessPing: " + commandItem.getHandshakeId());
                    postCommand(CommandParams.getAlwaysConnectedHandshakeAwarenessPing(commandItem.getHandshakeId()));
                }
                break;
        }
    }

    public void postStartPlaying(String videoId, long positionMs, long durationMs, int state) {
        Log.d(TAG, "Post nowPlaying id: %s, pos: %s, dur: %s...", videoId, positionMs, durationMs);
        android.util.Log.i(TAG, "Post nowPlaying id=" + videoId + ", pos=" + positionMs + ", dur=" + durationMs + ", state=" + state);

        if (videoId == null || videoId.isEmpty()) {
            synchronized (mStateLock) {
                mCtt = null;
                mPlaylistId = null;
                mPlaylistIndex = null;
                mPlaylistVideoId = null;
                mPlaylistVideoIds = null;
                updateSnapshotLocked(null, -1, -1, RemoteControlService.STATE_IDLE);
            }
            postCommand(CommandParams.getNowPlayingIdle());
            notifyDialPlayerStateIfChanged();
            return;
        }

        // Live stream fix (negative position)
        if (positionMs < 0) {
            positionMs = durationMs;
        }

        Map<String, String> nowPlaying;
        Map<String, String> stateChange;
        boolean doTwoStepTransition;
        synchronized (mStateLock) {
            boolean isNewTrack = !videoId.equals(mLastVideoId);
            syncPlaylistDataLocked(videoId);
            updateSnapshotLocked(videoId, positionMs, durationMs, state);
            doTwoStepTransition = isNewTrack && state == RemoteControlService.STATE_PLAYING && positionMs < 2_000;
            // Official YouTube TV (Kabuki) 2-step track transition:
            // Step 1: nowPlaying(state=3 buffering) triggers mobile mini-player open/refresh immediately
            // Step 2 (+250ms): nowPlaying(state=1 playing) + onStateChange(state=1) commits PLAYING to phone & ADS.
            nowPlaying = createNowPlayingLocked(doTwoStepTransition ? CommandParams.STATE_IDLE : toLoungeState(state));
            stateChange = doTwoStepTransition ? null : createStateChangeFromSnapshotLocked();
        }

        if (doTwoStepTransition) {
            postCommand(nowPlaying, CommandParams.getOnPrevNextChange(true, true));
            final String expectedVideoId = videoId;
            try {
                mPostExecutor.schedule(() -> {
                    Map<String, String> npPlaying;
                    Map<String, String> scPlaying;
                    synchronized (mStateLock) {
                        if (!expectedVideoId.equals(mLastVideoId)) {
                            return;
                        }
                        npPlaying = createNowPlayingLocked(toLoungeState(mLastState));
                        scPlaying = createStateChangeFromSnapshotLocked();
                    }
                    postCommandInt(new Map[] {npPlaying, scPlaying, CommandParams.getOnPrevNextChange(true, true)});
                }, 250, TimeUnit.MILLISECONDS);
            } catch (RejectedExecutionException ignored) {}
        } else {
            postCommand(nowPlaying, stateChange, CommandParams.getOnPrevNextChange(true, true));
        }
        notifyDialPlayerStateIfChanged();
    }

    /**
     * The video may have been started on the TV itself (not by the phone).<br/>
     * Then don't report the phone's old queue (listId, index, ctt): the phone trusts the index
     * and would start its own old track instead of showing what the TV is playing.
     */
    private void syncPlaylistDataLocked(String videoId) {
        if (videoId == null || mPlaylistId == null || videoId.equals(mPlaylistVideoId)) {
            return;
        }

        if (mPlaylistVideoIds != null) {
            for (int i = 0; i < mPlaylistVideoIds.length; i++) {
                if (videoId.equals(mPlaylistVideoIds[i])) {
                    // Still inside the phone's queue
                    mPlaylistVideoId = videoId;
                    mPlaylistIndex = String.valueOf(i);
                    return;
                }
            }
        }

        android.util.Log.i(TAG, "Video " + videoId + " isn't from the phone's queue. Forgetting the queue " + mPlaylistId);
        mCtt = null;
        mPlaylistId = null;
        mPlaylistIndex = null;
        mPlaylistVideoId = null;
        mPlaylistVideoIds = null;
    }

    public void postStateChange(long positionMs, long durationMs, int state) {
        synchronized (mStateLock) {
            if (mLastVideoId != null) {
                mLastPositionMs = positionMs;
                if (durationMs > 0) {
                    mLastDurationMs = durationMs;
                }
                mLastState = state;
                mLastSnapshotTimeMs = System.currentTimeMillis();
            }
        }
        Map<String, String> stateChange = createStateChange(positionMs, durationMs, toLoungeState(state));
        postCommand(stateChange);
        notifyDialPlayerStateIfChanged();
    }

    private void updateSnapshotLocked(String videoId, long positionMs, long durationMs, int state) {
        mLastVideoId = videoId;
        mLastPositionMs = positionMs;
        mLastDurationMs = durationMs;
        mLastState = state;
        mLastSnapshotTimeMs = System.currentTimeMillis();
    }

    private long getSnapshotPositionMsLocked() {
        long positionMs = mLastPositionMs;
        if (mLastState == RemoteControlService.STATE_PLAYING && positionMs >= 0) {
            positionMs += System.currentTimeMillis() - mLastSnapshotTimeMs;
            if (mLastDurationMs > 0 && positionMs > mLastDurationMs) {
                positionMs = mLastDurationMs;
            }
        }
        return positionMs;
    }

    private Map<String, String> createNowPlaying() {
        synchronized (mStateLock) {
            return createNowPlayingLocked(toLoungeState(mLastState));
        }
    }

    private Map<String, String> createNowPlayingLocked(int loungeState) {
        String videoId = mLastVideoId;

        if (videoId == null || videoId.isEmpty()) {
            return CommandParams.getNowPlayingIdle();
        }

        String playlistId = mPlaylistId;
        String playlistIndex = mPlaylistIndex;

        if (playlistId == null) {
            // Started on the TV: its own queue, like the official TV app. Otherwise the phone keeps showing its old queue.
            playlistId = "RD" + videoId;
            playlistIndex = "0";
        }

        android.util.Log.i(TAG, "nowPlaying -> videoId=" + videoId + ", listId=" + playlistId + ", index=" + playlistIndex + ", state=" + loungeState);

        return CommandParams.getNowPlaying(videoId, getSnapshotPositionMsLocked(), mLastDurationMs, loungeState, mCtt, playlistId, playlistIndex);
    }

    private Map<String, String> createStateChangeFromSnapshot() {
        synchronized (mStateLock) {
            return createStateChangeFromSnapshotLocked();
        }
    }

    private Map<String, String> createStateChangeFromSnapshotLocked() {
        if (mLastVideoId == null || mLastVideoId.isEmpty()) {
            return null;
        }

        return createStateChange(getSnapshotPositionMsLocked(), mLastDurationMs, toLoungeState(mLastState));
    }

    private int getCurrentVolume() {
        if (mLastVolume >= 0) {
            return mLastVolume;
        }

        try {
            AudioManager audioManager = (AudioManager) GlobalPreferences.context().getSystemService(Context.AUDIO_SERVICE);
            int max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            if (max > 0) {
                return Math.round(audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) * 100f / max);
            }
        } catch (Throwable ignored) {}

        return 100;
    }

    private Map<String, String> createStateChange(long positionMs, long durationMs, int state) {
        // Live stream fix (negative position)
        if (positionMs < 0) {
            //positionMs = Math.abs(positionMs);
            // Live stream has no duration, so we can set position to duration to avoid negative value.
            // In fact, if you want to keep the time on the phone consistent with the time on the TV,
            // you need to synchronize the duration every second; otherwise, the effect will be very poor, and the time will keep flickering.
            // So it's better to set the position directly to duration.
            // Anyway, there is no duration for live broadcasts, and the phone will directly display "live broadcasting" instead of showing the time.
            positionMs = durationMs;
        }

        Map<String, String> stateChange = null;

        if (durationMs > 0 && positionMs <= durationMs) {
            Log.d(TAG, "Post onStateChange pos: %s, dur: %s, state: %s...", positionMs, durationMs, state);

            stateChange = CommandParams.getOnStateChange(
                    positionMs,
                    durationMs,
                    state
            );
        }

        return stateChange;
    }

    public void postVolumeChange(int volume) {
        if (volume == -1) {
            return;
        }
        Log.d(TAG, "Post onVolumeChanged: %s...", volume);
        mLastVolume = volume;
        postCommand(CommandParams.getOnVolumeChanged(volume));
    }

    public void postSubtitleChange(String vssId, String languageCode) {
        vssId = vssId != null ? vssId.trim() : "";

        if (vssId.isEmpty()) {
            Log.d(TAG, "Post onSubtitleChange: cc off");
            postCommand(CommandParams.getOnSubtitlesTrackChanged(null, null));
        } else {
            Log.d(TAG, "Post onSubtitleChange: %s", languageCode);
            postCommand(CommandParams.getOnSubtitlesTrackChanged(vssId, languageCode));
        }
    }

    /**
     * Leaves the lounge (app sent to the background): tells the phones, then closes the session.<br/>
     * Network calls: run off the main thread.
     */
    public void disconnect() {
        String sessionId = mSessionId;
        String gSessionId = mGSessionId;
        if (sessionId == null || gSessionId == null) {
            return;
        }

        try {
            // Sent before the terminate request (same order of the RIDs)
            Future<?> sent = postCommand(CommandParams.getLoungeScreenDisconnected());
            if (sent != null) {
                sent.get(5, TimeUnit.SECONDS);
            }
        } catch (Exception e) {
            android.util.Log.w(TAG, "loungeScreenDisconnected error: " + e.getMessage());
        }

        try {
            int rid;
            synchronized (this) {
                rid = mRid++;
            }
            String url = BindParams.createTerminateUrl(mScreenName, mDeviceId, mLoungeToken, sessionId, gSessionId, mScreenIdSecret, rid);
            Request request = new Builder().url(url).build();
            try (Response response = RetrofitOkHttpHelper.getClient().newCall(request).execute()) {
                android.util.Log.i(TAG, "Lounge session closed (app in background): HTTP " + response.code());
            }
        } catch (Exception e) {
            android.util.Log.w(TAG, "Lounge terminate error: " + e.getMessage());
        }

        mSessionId = null;
        mGSessionId = null;
    }

    /**
     * Closes the active BrowserChannel session cleanly when the TV app goes to the background,
     * without sending an explicit unpair signal so phones reattach seamlessly when reopened.
     */
    public void closeSession() {
        okhttp3.Call activeCall = mBackchannelCall;
        if (activeCall != null && !activeCall.isCanceled()) {
            activeCall.cancel();
        }
        String sessionId = mSessionId;
        String gSessionId = mGSessionId;
        if (sessionId == null || gSessionId == null) {
            return;
        }
        mSessionId = null;
        mGSessionId = null;
        try {
            int rid;
            synchronized (this) {
                rid = mRid++;
            }
            String url = BindParams.createTerminateUrl(mScreenName, mDeviceId, mLoungeToken, sessionId, gSessionId, mScreenIdSecret, rid);
            Request request = new Builder().url(url).build();
            try (Response response = RetrofitOkHttpHelper.getClient().newCall(request).execute()) {
                android.util.Log.i(TAG, "Lounge BrowserChannel terminated (background): HTTP " + response.code());
            }
        } catch (Exception e) {
            android.util.Log.w(TAG, "Lounge closeSession error: " + e.getMessage());
        }
    }

    public void resetData() {
        MediaServiceData.instance().setScreenId(null, null);
        MediaServiceData.instance().setDeviceId(null);
        MediaServiceData.instance().setCachedSessionState(null);
        mCachedSessionState = null;
        mLoungeToken = null;
    }

    private void postOnPrevNextChange() {
        if (!ServiceHelper.checkNonNull(mSessionId, mGSessionId)) {
            return;
        }

        Log.d(TAG, "Post onPrevNextChange...");

        postCommand(CommandParams.getOnPrevNextChange());
    }

    private void updateData(CommandItem info) {
        if (info != null && info.getPlaylistParams() != null) {
            PlaylistParams playlistData = info.getPlaylistParams();
            mCtt = playlistData.getCtt() != null ? playlistData.getCtt() : mCtt;
            mPlaylistIndex = playlistData.getPlaylistIndex() != null ? playlistData.getPlaylistIndex() : mPlaylistIndex;
            mPlaylistId = playlistData.getPlaylistId() != null ? playlistData.getPlaylistId() : mPlaylistId;

            // Only the queue commands (setPlaylist, updatePlaylist) have listId
            if (playlistData.getPlaylistId() != null) {
                synchronized (mStateLock) {
                    if (playlistData.getVideoId() != null) {
                        mPlaylistVideoId = playlistData.getVideoId();
                    }
                    if (playlistData.getVideoIds() != null) {
                        mPlaylistVideoIds = playlistData.getVideoIds();
                    }

                    // updatePlaylist with no videos (PLAYLIST_CLEARED): forget the cleared queue immediately.
                    if (CommandItem.TYPE_UPDATE_PLAYLIST.equals(info.getType())
                            && playlistData.getVideoId() == null && playlistData.getVideoIds() == null) {
                        mCtt = null;
                        mPlaylistId = null;
                        mPlaylistIndex = null;
                        mPlaylistVideoId = null;
                        mPlaylistVideoIds = null;
                    } else if (CommandItem.TYPE_UPDATE_PLAYLIST.equals(info.getType()) && mLastVideoId != null) {
                        // updatePlaylist (e.g. on reconnection) is the phone's queue, not a request to play it.
                        // Keep it only if the TV is playing one of its videos.
                        mPlaylistVideoId = null;
                        syncPlaylistDataLocked(mLastVideoId);
                    }
                }
            }
        }
    }

    private TokenInfo getTokenInfo() {
        TokenInfo tokenInfo = null;
        String screenId = MediaServiceData.instance().getScreenId();

        // Old style screens (no secret) are no longer joined by the phones. Replace them.
        if (screenId == null || MediaServiceData.instance().getScreenIdSecret() == null) {
            screenId = createScreenWithSecret();
        }

        if (screenId != null) {
            Call<TokenInfoList> tokenInfoListWrapper = mInfoManager.getTokenInfo(screenId);
            TokenInfoList tokenInfoList = RetrofitHelper.get(tokenInfoListWrapper);

            if (tokenInfoList != null && tokenInfoList.getTokenInfos() != null && !tokenInfoList.getTokenInfos().isEmpty()) {
                tokenInfo = tokenInfoList.getTokenInfos().get(0);
            }
        }

        return tokenInfo;
    }

    /**
     * New style screen (64 hex chars) with a secret, like the official TV app.<br/>
     * The phones (YouTube, YouTube Music) only join the lounge of such screens.
     */
    private String createScreenWithSecret() {
        Builder reqBuilder = new Builder()
                .url("https://www.youtube.com/api/lounge/pairing/generate_screen_id?enable_screen_id_secret_generation=true");
        // Associate the TV screen with the active Google account so YouTube / YouTube Music mobile
        // on the same Wi-Fi & account can auto-attach seamlessly (Cobalt / YouTube TV parity).
        for (Map.Entry<String, String> entry : RetrofitOkHttpHelper.getAuthHeaders().entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null) {
                reqBuilder.header(entry.getKey(), entry.getValue());
            }
        }
        Request request = reqBuilder.build();

        try (Response response = RetrofitOkHttpHelper.getClient().newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) {
                android.util.Log.e(TAG, "generate_screen_id -> HTTP " + response.code());
                return null;
            }

            JSONObject json = new JSONObject(response.body().string());
            String screenId = json.optString("screenId", null);
            String secret = json.optString("screenIdSecret", null);

            if (screenId == null || screenId.isEmpty() || secret == null || secret.isEmpty()) {
                android.util.Log.e(TAG, "generate_screen_id: screenId or screenIdSecret is missing");
                return null;
            }

            MediaServiceData.instance().setScreenId(screenId, secret);
            android.util.Log.i(TAG, "New screen with secret created: screenId=" + screenId);
            return screenId;
        } catch (Exception e) {
            android.util.Log.e(TAG, "generate_screen_id error: " + e.getMessage());
            return null;
        }
    }

    private void addScreenSecret(FormBody.Builder formBuilder) {
        if (mScreenIdSecret != null && mScreenId != null) {
            formBuilder.add("screenIdSecret", mScreenIdSecret)
                    .add("screenId", mScreenId)
                    .add("enforce_screen_id_secret_validation", BindParams.ENFORCE_SECRET);
        }
    }

    private CommandList getSessionBind() {
        int rid;
        synchronized (this) {
            // Like the official TV app (BrowserChannel): random RID at open, ofs starts at 0 per session
            mRid = (int) (Math.random() * 100_000);
            mOfs = 0;
            rid = mRid++;
        }
        Call<CommandList> bindDataWrapper = mCommandManager.getSessionData(mScreenName, mDeviceId, mObfuscatedGaiaId, mLoungeToken,
                mScreenIdSecret, mScreenIdSecret != null ? BindParams.ENFORCE_SECRET : null,
                String.valueOf(rid), "1", mCachedSessionState, BindParams.getDeviceInfo(), mDeviceId, 0);

        return RetrofitHelper.get(bindDataWrapper);
    }

    private CommandList toCommandInfos(String result) {
        return mLineSkipAdapter.read(new ByteArrayInputStream(result.getBytes(Charset.forName("UTF-8"))));
    }

    /**
     * Like the official TV app: the forward channel sends one request at a time, in order, and a request is never aborted.<br/>
     * An aborted request (e.g. the caller's Rx action disposed by the next state change) leaves a hole in the RIDs:
     * the server then drops the session (HTTP 400) and the phone misses the state (e.g. stays paused).
     */
    @SafeVarargs
    private final Future<?> postCommand(Map<String, String>... commands) {
        try {
            return mPostExecutor.submit(() -> postCommandInt(commands));
        } catch (RejectedExecutionException e) {
            return null;
        }
    }

    private void postCommandInt(Map<String, String>[] commands) {
        String sessionId = mSessionId;
        String gSessionId = mGSessionId;
        if (!ServiceHelper.checkNonNull(sessionId, gSessionId)) {
            Log.e(TAG, "Can't send command. Error: mSessionId, mGSessionId is null");
            return;
        }

        int count = 0;
        for (Map<String, String> cmd : commands) {
            if (cmd != null) {
                count++;
            }
        }
        if (count == 0) {
            return;
        }

        int rid;
        int ofs;
        synchronized (this) {
            rid = mRid++;
            ofs = mOfs;
            mOfs += count;
        }

        Map<String, String> packaged = CommandParams.packageCommands(ofs, commands);

        if (packaged == null) {
            return;
        }

        Call<Void> wrapper = mCommandManager.postCommand(
                mScreenName, mDeviceId, mObfuscatedGaiaId, mLoungeToken, sessionId, gSessionId,
                mScreenIdSecret, mScreenIdSecret != null ? BindParams.ENFORCE_SECRET : null,
                String.valueOf(rid), mLastArrayId >= 0 ? String.valueOf(mLastArrayId) : null, packaged);
        try {
            retrofit2.Response<Void> response = wrapper.execute();
            int code = response.code();
            if (code != 200) {
                android.util.Log.w(TAG, "postCommand rid=" + rid + ", ofs=" + ofs + ", count=" + count + " -> HTTP " + code);
                if (code == 400 || code == 410) {
                    mNewSessionRequested = true;
                    reopenBackchannel("postCommand HTTP " + code);
                }
            } else {
                android.util.Log.i(TAG, "postCommand rid=" + rid + ", ofs=" + ofs + ", count=" + count + " -> HTTP 200");
            }
        } catch (Exception e) {
            android.util.Log.w(TAG, "postCommand rid=" + rid + ", ofs=" + ofs + " error: " + e.getMessage());
        }
    }

    private boolean isTokenOutdated() {
        return System.currentTimeMillis() - mTokenInitTimeMs > TOKEN_ACTIVE_TIME_MS;
    }

    public interface OnCommand {
        void onCommand(CommandItem info);
    }

    private int toLoungeState(int state) {
        switch (state) {
            case RemoteControlService.STATE_PLAYING:
                return CommandParams.STATE_PLAYING;
            case RemoteControlService.STATE_PAUSED:
                return CommandParams.STATE_PAUSED;
            default:
                return CommandParams.STATE_IDLE;
        }
    }
}
