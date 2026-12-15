package com.liskovsoft.youtubeapi.lounge;

import android.os.Build;

import org.json.JSONObject;

import java.net.URLEncoder;

public class BindParams {
    //public static final String DEVICE_ID = "2a026ce9-4429-4c5e-8ef5-0101eddf5671"; // Should be random UUID
    public static final String ZX = "xxxxxxxxxxxx";
    public static final String RID = "1337";
    public static final String APP = "lb-v4";
    public static final String ACCESS_TYPE = "permanent";
    public static final String QR = "1";
    public static final String ENFORCE_SECRET = "true";
    private static final String BASE_BIND_URL = "https://www.youtube.com/api/lounge/bc/bind" +
            "?device=LOUNGE_SCREEN" +
            "&theme=cl" +
            "&capabilities=dsp%2Cdpa%2Cmic%2Cntb%2Cvsp%2Cipv%2Cads%2Casw%2Capw%2Cpas%2Csvq%2Csads%2Cwrc" +
            "&activeDeviceCapabilities=1" +
            "&cst=m" +
            "&mdxVersion=3" +
            "&VER=8" +
            "&v=2" +
            "&t=1" +
            "&app=" + APP +
            "&zx=" + ZX;

    public static final String TEST_DATA_URL = BASE_BIND_URL + "&MODE=init";
    // Forward channel: RID is added per request (random at open, then incremented, like the official TV app)
    public static final String BIND_DATA_URL = BASE_BIND_URL;
    private static final String BIND_RPC_URL = BASE_BIND_URL + "&RID=rpc&CI=0";

    public static String createBindRpcUrl(String screenName,
                                          String deviceId,
                                          String loungeToken,
                                          String sessionId,
                                          String gSessionId,
                                          String screenIdSecret) {
        return createBindRpcUrl(screenName, deviceId, loungeToken, sessionId, gSessionId, screenIdSecret, -1);
    }

    /**
     * Backchannel (the stream of the phones' commands).<br/>
     * aid: index of the last array received in this session. The server resends what comes after it.
     */
    public static String createBindRpcUrl(String screenName,
                                          String deviceId,
                                          String loungeToken,
                                          String sessionId,
                                          String gSessionId,
                                          String screenIdSecret,
                                          int aid) {
        return createBindRpcUrl(screenName, deviceId, loungeToken, sessionId, gSessionId, screenIdSecret, aid, null);
    }

    public static String createBindRpcUrl(String screenName,
                                          String deviceId,
                                          String loungeToken,
                                          String sessionId,
                                          String gSessionId,
                                          String screenIdSecret,
                                          int aid,
                                          String obfuscatedGaiaId) {
        String url = String.format("%s&name=%s&id=%s&loungeIdToken=%s&SID=%s&gsessionid=%s&TYPE=xmlhttp",
                BIND_RPC_URL,
                encode(screenName),
                deviceId,
                loungeToken,
                sessionId,
                gSessionId);

        if (obfuscatedGaiaId != null && !obfuscatedGaiaId.isEmpty()) {
            url += "&obfuscatedGaiaId=" + encode(obfuscatedGaiaId);
        }

        if (aid >= 0) {
            url += "&AID=" + aid;
        }

        if (screenIdSecret != null) {
            url += "&screenIdSecret=" + encode(screenIdSecret) + "&enforce_screen_id_secret_validation=" + ENFORCE_SECRET;
        }

        return url;
    }

    /**
     * Closes the BrowserChannel session
     */
    public static String createTerminateUrl(String screenName,
                                            String deviceId,
                                            String loungeToken,
                                            String sessionId,
                                            String gSessionId,
                                            String screenIdSecret,
                                            int rid) {
        String url = String.format("%s&RID=%s&TYPE=terminate&name=%s&id=%s&loungeIdToken=%s&SID=%s&gsessionid=%s",
                BASE_BIND_URL,
                rid,
                encode(screenName),
                deviceId,
                loungeToken,
                sessionId,
                gSessionId);

        if (screenIdSecret != null) {
            url += "&screenIdSecret=" + encode(screenIdSecret) + "&enforce_screen_id_secret_validation=" + ENFORCE_SECRET;
        }

        return url;
    }

    /**
     * Device info sent when the screen opens its session (like the official TV app).
     */
    public static String getDeviceInfo() {
        try {
            JSONObject info = new JSONObject();
            info.put("brand", Build.MANUFACTURER);
            info.put("model", Build.MODEL);
            info.put("year", 0);
            info.put("os", "Android");
            info.put("osVersion", Build.VERSION.RELEASE);
            info.put("chipset", Build.HARDWARE != null ? Build.HARDWARE : "");
            info.put("clientName", "TVHTML5");
            info.put("clientVersion", "7.20261209.18.00");
            info.put("dialAdditionalDataSupportLevel", "full");
            info.put("mdxDialServerType", "MDX_DIAL_SERVER_TYPE_SYSTEM");
            return info.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8");
        } catch (Exception e) {
            return value;
        }
    }
}
