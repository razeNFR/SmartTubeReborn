package com.liskovsoft.youtubeapi.music;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.Nullable;

import com.liskovsoft.googlecommon.service.oauth.YouTubeAccount;
import com.liskovsoft.mediaserviceinterfaces.oauth.Account;
import com.liskovsoft.sharedutils.okhttp.OkHttpManager;
import com.liskovsoft.sharedutils.prefs.GlobalPreferences;
import com.liskovsoft.youtubeapi.service.YouTubeSignInService;

import org.json.JSONObject;

import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * YouTube Music account (like pear-desktop / limusic): the cookies of a real Google sign-in made in an in-app browser.<br/>
 * Strictly isolated per SmartTube account (including Brand Accounts / secondary channels via pageIdToken).<br/>
 * The session used is exclusively the one bound to the account currently selected in SmartTube (none: classic hub).<br/>
 * Requests to music.youtube.com carry it with the SAPISIDHASH signatures.
 */
public final class YtMusicAuth {
    private static final String TAG = "YtMusicAuth";
    public static final String PREFS_NAME = "ytmusic_auth";
    private static final String KEY_LEGACY_COOKIES = "cookies";
    private static final String KEY_SESSIONS = "sessions";
    private static final String KEY_REFRESHED = "refreshed";
    private static final String ORIGIN = "https://music.youtube.com";
    private static final String YOUTUBE_ORIGIN = "https://www.youtube.com";
    public static final String LOGIN_URL = "https://accounts.google.com/ServiceLogin?ltmpl=music&service=youtube&passive=true"
            + "&continue=https%3A%2F%2Fmusic.youtube.com%2F";
    /**
     * Google refuses the sign-in in an "embedded browser": present the browser as desktop Firefox
     */
    public static final String BROWSER_USER_AGENT = "Mozilla/5.0 (X11; Linux x86_64; rv:128.0) Gecko/20100101 Firefox/128.0";
    private static final long REFRESH_INTERVAL_MS = 30 * 60 * 1_000;
    private static final Pattern EMAIL_SIMPLE = Pattern.compile("\"email\":\\{\"simpleText\":\"([^\"]+)\"");
    private static final Pattern EMAIL_RUNS = Pattern.compile("\"email\":\\{\"runs\":\\[\\{\"text\":\"([^\"]+)\"");
    private static final Pattern NAME_SIMPLE = Pattern.compile("\"accountName\":\\{\"simpleText\":\"([^\"]+)\"");
    private static final Pattern NAME_RUNS = Pattern.compile("\"accountName\":\\{\"runs\":\\[\\{\"text\":\"([^\"]+)\"");
    private static final MediaType JSON = MediaType.parse("application/json");
    private static final Set<String> ROTATABLE_AUTH_COOKIES = new HashSet<>(Arrays.asList(
            "SID", "HSID", "SSID", "APISID", "SAPISID",
            "__Secure-1PSID", "__Secure-3PSID",
            "__Secure-1PAPISID", "__Secure-3PAPISID",
            "__Secure-1PSIDTS", "__Secure-3PSIDTS", "SIDTS",
            "SIDCC", "__Secure-1PSIDCC", "__Secure-3PSIDCC",
            "LOGIN_INFO", "PREF"
    ));

    /**
     * Account slot key ("p:pageId", "e:email", "t:tokenHash", or legacy "n:name") -> cookie header
     */
    private static final Map<String, String> sSessions = new LinkedHashMap<>();
    /**
     * Cookies of the session of the account currently selected in SmartTube
     */
    private static final Map<String, String> sCookies = new LinkedHashMap<>();
    private static String sActiveKey;
    private static String sLegacyCookies;
    private static boolean sLoaded;
    private static boolean sLogged;

    /**
     * Result of a sign-in
     */
    public static final class SaveResult {
        public boolean signedIn;
        public boolean matchesCurrentAccount;
        public String sessionAccount;
        public String currentAccount;
    }

    private YtMusicAuth() {
    }

    /**
     * A YouTube Music session exists for the account currently selected in SmartTube
     */
    public static synchronized boolean isSignedIn() {
        load();
        syncActive();
        return getSapisid(sCookies) != null;
    }

    /**
     * Isolated session slot key of the YouTube Music account currently active, or {@code null} if none.
     */
    @Nullable
    public static synchronized String getActiveSessionKey() {
        load();
        syncActive();
        return sActiveKey != null && getSapisid(sCookies) != null ? sActiveKey : null;
    }

    /**
     * Saves the session of a sign-in under the SmartTube account it belongs to.<br/>
     * Network call (identifies the account): run off the main thread.
     */
    public static SaveResult saveSession(String cookieHeader) {
        return saveSession(cookieHeader, getCurrentAccount());
    }

    /**
     * Saves the session of a sign-in for a specific target SmartTube account.<br/>
     * Strictly refuses to overwrite another account's session if the Google account signed in does not match {@code target}.
     */
    public static SaveResult saveSession(String cookieHeader, @Nullable Account target) {
        SaveResult result = new SaveResult();
        Map<String, String> cookies = new LinkedHashMap<>();
        parseInto(cookieHeader, cookies);
        if (getSapisid(cookies) == null) {
            return result;
        }
        result.signedIn = true;

        String[] identity = identify(cookies); // {email, name}
        String sessionEmail = trimToNull(identity[0]);
        String sessionName = trimToNull(identity[1]);
        result.sessionAccount = sessionEmail != null ? sessionEmail : sessionName;
        result.currentAccount = describeAccount(target);

        if (target == null) {
            result.matchesCurrentAccount = false;
            Log.w(TAG, "Refusing to save YouTube Music session: no SmartTube account is selected");
            return result;
        }

        result.matchesCurrentAccount = matchesAccount(target, sessionEmail, sessionName);
        if (!result.matchesCurrentAccount) {
            Log.w(TAG, "Refusing to save YouTube Music session for " + result.sessionAccount
                    + ": active SmartTube account is " + result.currentAccount);
            return result;
        }

        String primaryKey = getPrimaryKey(target);
        if (primaryKey == null) {
            result.matchesCurrentAccount = false;
            return result;
        }

        synchronized (YtMusicAuth.class) {
            load();
            removeLegacyAliasesLocked(target, primaryKey);
            sSessions.put(primaryKey, toHeader(cookies));
            sActiveKey = null;
            sCookies.clear();
            sLogged = false;
            syncActive();
            persist();
        }
        Log.i(TAG, "YouTube Music session saved for " + result.sessionAccount + " under slot " + primaryKey
                + " (SmartTube account: " + result.currentAccount + ")");
        return result;
    }

    /**
     * Sessions saved before the "one session per account" logic: file them under their account if unambiguous. Network call.
     */
    public static void migrateLegacySession() {
        String legacy;
        synchronized (YtMusicAuth.class) {
            load();
            legacy = sLegacyCookies;
            sLegacyCookies = null;
        }
        if (legacy == null || legacy.isEmpty()) {
            return;
        }
        Account current = getCurrentAccount();
        if (current != null) {
            saveSession(legacy, current);
        }
        Context context = GlobalPreferences.context();
        if (context != null) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().remove(KEY_LEGACY_COOKIES).apply();
        }
    }

    public static synchronized void signOut() {
        load();
        Account current = getCurrentAccount();
        if (current != null) {
            removeSessionLocked(current);
        } else if (sActiveKey != null) {
            sSessions.remove(sActiveKey);
        }
        sActiveKey = null;
        sCookies.clear();
        sLogged = false;
        persist();
    }

    /**
     * Called when the selected SmartTube account changes so memory state immediately switches to the new account's isolated slot.
     */
    public static synchronized void onAccountChanged() {
        load();
        sActiveKey = null;
        sCookies.clear();
        sLogged = false;
        syncActive();
    }

    /**
     * Removes any stored YouTube Music session belonging to a SmartTube account removed by the user.
     */
    public static synchronized void removeSession(@Nullable Account account) {
        if (account == null) {
            return;
        }
        load();
        if (removeSessionLocked(account)) {
            sActiveKey = null;
            sCookies.clear();
            sLogged = false;
            syncActive();
            persist();
        }
    }

    /**
     * Adds the active SmartTube account's YouTube Music headers to a music.youtube.com request.
     *
     * @return the session slot key whose cookies were attached, or {@code null} if the current SmartTube account has no YT Music session.
     */
    @Nullable
    public static synchronized String applyHeaders(Request.Builder builder) {
        return applyHeaders(builder, ORIGIN);
    }

    /**
     * Same session for another Google origin (e.g. https://www.youtube.com).
     *
     * @return the session slot key whose cookies were attached, or {@code null} if none.
     */
    @Nullable
    public static synchronized String applyHeaders(Request.Builder builder, String origin) {
        load();
        syncActive();
        if (sActiveKey == null || getSapisid(sCookies) == null) {
            return null;
        }
        applyHeaders(builder, origin, sCookies);

        if (!sLogged) {
            sLogged = true;
            Log.i(TAG, "Account headers applied for slot=" + sActiveKey + ", cookies=" + sCookies.keySet());
        }
        return sActiveKey;
    }

    /**
     * Attaches headers strictly for {@code expectedSlot}, refusing if the active SmartTube account switched away.
     */
    public static synchronized boolean applyHeadersForSlot(Request.Builder builder, @Nullable String expectedSlot) {
        if (expectedSlot == null || expectedSlot.isEmpty()) {
            return false;
        }
        load();
        syncActive();
        if (!expectedSlot.equals(sActiveKey) || getSapisid(sCookies) == null) {
            return false;
        }
        applyHeaders(builder, ORIGIN, sCookies);
        return true;
    }

    private static void applyHeaders(Request.Builder builder, String origin, Map<String, String> cookies) {
        // Same signatures as a browser (and yt-dlp): SAPISIDHASH, SAPISID1PHASH, SAPISID3PHASH
        long now = System.currentTimeMillis() / 1000;
        StringBuilder authorization = new StringBuilder();
        appendHash(authorization, "SAPISIDHASH", getSapisid(cookies), now, origin);
        appendHash(authorization, "SAPISID1PHASH", cookies.get("__Secure-1PAPISID"), now, origin);
        appendHash(authorization, "SAPISID3PHASH", cookies.get("__Secure-3PAPISID"), now, origin);

        builder.header("Cookie", toHeader(cookies))
                .header("Authorization", authorization.toString())
                .header("X-Origin", origin)
                .header("Origin", origin)
                .header("X-Goog-AuthUser", "0");
        Account current = getCurrentAccount();
        if (current instanceof YouTubeAccount) {
            String pageId = ((YouTubeAccount) current).getPageIdToken();
            if (pageId != null && !pageId.isEmpty()) {
                builder.header("X-Goog-PageId", pageId);
            }
        }
    }

    /**
     * Google rotates some cookies: update ONLY the exact session slot that initiated the HTTP request.
     * Even if the user switched SmartTube accounts while this request was in flight, cookies never cross-contaminate.
     */
    public static synchronized void onResponseCookies(@Nullable String sessionKey, @Nullable List<String> setCookies) {
        if (sessionKey == null || setCookies == null || setCookies.isEmpty()) {
            return;
        }
        load();
        String storedHeader = sSessions.get(sessionKey);
        if (storedHeader == null || storedHeader.isEmpty()) {
            return;
        }
        Map<String, String> targetCookies = new LinkedHashMap<>();
        parseInto(storedHeader, targetCookies);
        if (targetCookies.isEmpty()) {
            return;
        }
        if (mergeSetCookies(targetCookies, setCookies)) {
            sSessions.put(sessionKey, toHeader(targetCookies));
            if (sessionKey.equals(sActiveKey)) {
                sCookies.clear();
                sCookies.putAll(targetCookies);
            }
            persist();
        }
    }

    /**
     * Non-blocking wrapper around {@link #refreshSessionIfNeeded()} so Music home loading never stalls on RotateCookies.
     */
    public static void refreshSessionIfNeededAsync() {
        Context context = GlobalPreferences.context();
        if (context == null) {
            return;
        }
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        if (System.currentTimeMillis() - prefs.getLong(KEY_REFRESHED, 0) < REFRESH_INTERVAL_MS) {
            return;
        }
        Thread t = new Thread(YtMusicAuth::refreshSessionIfNeeded, "SmartTube-YtmRotate");
        t.setDaemon(true);
        t.start();
    }

    /**
     * Keeps every account's session alive, without a browser: asks Google to renew
     * short-lived cookies (RotateCookies), account by account, strictly within each account's own cookie jar.<br/>
     * Network calls: run off the main thread.
     */
    public static void refreshSessionIfNeeded() {
        Context context = GlobalPreferences.context();
        if (context == null) {
            return;
        }
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        if (System.currentTimeMillis() - prefs.getLong(KEY_REFRESHED, 0) < REFRESH_INTERVAL_MS) {
            return;
        }
        prefs.edit().putLong(KEY_REFRESHED, System.currentTimeMillis()).apply();

        Map<String, String> sessions;
        synchronized (YtMusicAuth.class) {
            load();
            sessions = new LinkedHashMap<>(sSessions);
        }

        for (Map.Entry<String, String> session : sessions.entrySet()) {
            String slotKey = session.getKey();
            Map<String, String> cookies = new LinkedHashMap<>();
            parseInto(session.getValue(), cookies);
            if (getSapisid(cookies) == null) {
                continue;
            }
            RotateResult result = rotate(cookies);
            Log.i(TAG, "Session renewal for " + slotKey + ": HTTP " + result.httpCode + ", renewed=" + result.changed);
            if (result.changed) {
                synchronized (YtMusicAuth.class) {
                    if (sSessions.containsKey(slotKey)) {
                        sSessions.put(slotKey, toHeader(cookies));
                        if (slotKey.equals(sActiveKey)) {
                            sCookies.clear();
                            sCookies.putAll(cookies);
                        }
                        persist();
                    }
                }
            }
        }
    }

    private static final class RotateResult {
        final int httpCode;
        final boolean changed;

        RotateResult(int httpCode, boolean changed) {
            this.httpCode = httpCode;
            this.changed = changed;
        }
    }

    /**
     * One RotateCookies call (YouTube accounts domain). The new cookies are merged into the map.
     */
    private static RotateResult rotate(Map<String, String> cookies) {
        try {
            Request request = new Request.Builder()
                    .url("https://accounts.youtube.com/RotateCookies")
                    .post(RequestBody.create(JSON, "[000,\"-0000000000000000000\"]"))
                    .header("Content-Type", "application/json")
                    .header("User-Agent", BROWSER_USER_AGENT)
                    .header("Origin", "https://accounts.youtube.com")
                    .header("Cookie", toHeader(cookies))
                    .build();
            try (Response response = OkHttpManager.instance().getClient().newCall(request).execute()) {
                boolean changed = mergeSetCookies(cookies, response.headers("Set-Cookie"));
                return new RotateResult(response.code(), changed);
            }
        } catch (Exception e) {
            Log.w(TAG, "Session renewal error: " + e.getMessage());
            return new RotateResult(-1, false);
        }
    }

    private static boolean mergeSetCookies(Map<String, String> cookies, @Nullable List<String> setCookies) {
        if (setCookies == null || setCookies.isEmpty()) {
            return false;
        }
        boolean changed = false;
        for (String setCookie : setCookies) {
            if (setCookie == null) {
                continue;
            }
            String pair = setCookie.split(";", 2)[0];
            int eq = pair.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String name = pair.substring(0, eq).trim();
            String value = pair.substring(eq + 1).trim();
            if (value.isEmpty() || "deleted".equalsIgnoreCase(value)) {
                continue;
            }
            if (cookies.containsKey(name) || ROTATABLE_AUTH_COOKIES.contains(name)) {
                if (!value.equals(cookies.get(name))) {
                    cookies.put(name, value);
                    changed = true;
                }
            }
        }
        return changed;
    }

    // region Account Isolation & Matching

    @Nullable
    private static Account getCurrentAccount() {
        try {
            return YouTubeSignInService.instance().getSelectedAccount();
        } catch (Throwable e) {
            return null;
        }
    }

    @Nullable
    private static List<Account> getAllAccounts() {
        try {
            return YouTubeSignInService.instance().getAccounts();
        } catch (Throwable e) {
            return null;
        }
    }

    /**
     * Deterministic, collision-free primary key for a SmartTube account:
     * 1. Brand / delegated channel: {@code p:<pageIdToken>} (isolates multiple channels under the same Gmail)
     * 2. Primary email account: {@code e:<email>}
     * 3. OAuth token hash fallback (when TV OAuth has not populated email yet): {@code t:<sha1(refreshToken)>}
     * 4. Display name fallback: {@code n:<name>}
     */
    @Nullable
    private static String getPrimaryKey(@Nullable Account account) {
        if (account == null) {
            return null;
        }
        if (account instanceof YouTubeAccount) {
            String pageId = trimToNull(((YouTubeAccount) account).getPageIdToken());
            if (pageId != null) {
                return "p:" + pageId;
            }
        }
        String email = trimToNull(account.getEmail());
        if (email != null) {
            return "e:" + email.toLowerCase(Locale.ROOT);
        }
        if (account instanceof YouTubeAccount) {
            String refreshToken = trimToNull(((YouTubeAccount) account).getRefreshToken());
            if (refreshToken != null) {
                return "t:" + sha1(refreshToken);
            }
        }
        String name = trimToNull(account.getName());
        if (name != null) {
            return "n:" + name.toLowerCase(Locale.ROOT);
        }
        return null;
    }

    /**
     * Resolves the stored session key for {@code account}, seamlessly promoting unambiguous legacy keys
     * (e.g. {@code t:<token>} after {@code email} is synced, or legacy {@code n:<name>} when unique across all SmartTube accounts)
     * without ever sharing sessions across distinct accounts or Brand channels.
     */
    @Nullable
    private static String resolveKeyForAccount(@Nullable Account account) {
        String primary = getPrimaryKey(account);
        if (primary == null) {
            return null;
        }
        if (sSessions.containsKey(primary)) {
            return primary;
        }

        // Brand accounts (p:<pageId>) must NEVER inherit the main channel's e:<email> or n:<name> session
        if (primary.startsWith("p:")) {
            return primary;
        }

        // Promotion 1: account previously saved under t:<sha1(refreshToken)> before email was synced
        if (account instanceof YouTubeAccount) {
            String refreshToken = trimToNull(((YouTubeAccount) account).getRefreshToken());
            if (refreshToken != null) {
                String tokenKey = "t:" + sha1(refreshToken);
                if (!tokenKey.equals(primary) && sSessions.containsKey(tokenKey)) {
                    String cookies = sSessions.remove(tokenKey);
                    sSessions.put(primary, cookies);
                    persist();
                    return primary;
                }
            }
        }

        // Promotion 2: legacy n:<name> session ONLY if no other SmartTube account shares this display name
        String name = trimToNull(account.getName());
        if (name != null) {
            String legacyNameKey = "n:" + name.toLowerCase(Locale.ROOT);
            if (!legacyNameKey.equals(primary) && sSessions.containsKey(legacyNameKey) && isNameUniqueAmongAccounts(account, name)) {
                String cookies = sSessions.remove(legacyNameKey);
                sSessions.put(primary, cookies);
                persist();
                return primary;
            }
        }

        return primary;
    }

    private static boolean isNameUniqueAmongAccounts(Account target, String name) {
        List<Account> accounts = getAllAccounts();
        if (accounts == null || accounts.isEmpty()) {
            return true;
        }
        int matches = 0;
        for (Account acc : accounts) {
            if (acc == null) {
                continue;
            }
            String accName = trimToNull(acc.getName());
            if (accName != null && accName.equalsIgnoreCase(name)) {
                matches++;
                if (matches > 1) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean hasMultipleChannelsForEmail(String email) {
        List<Account> accounts = getAllAccounts();
        if (accounts == null || accounts.size() <= 1) {
            return false;
        }
        int count = 0;
        for (Account acc : accounts) {
            String accEmail = acc != null ? trimToNull(acc.getEmail()) : null;
            if (accEmail != null && accEmail.equalsIgnoreCase(email)) {
                if (++count > 1) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean matchesAccount(Account target, @Nullable String sessionEmail, @Nullable String sessionName) {
        // If Google's account_menu markup changed or failed so neither email nor name could be parsed,
        // bind to the explicit target account the user initiated login from rather than bricking sign-in.
        if (sessionEmail == null && sessionName == null) {
            return true;
        }

        String targetEmail = trimToNull(target.getEmail());
        String targetName = trimToNull(target.getName());
        String targetChannel = (target instanceof YouTubeAccount) ? trimToNull(((YouTubeAccount) target).getChannelName()) : null;

        if (targetEmail != null && sessionEmail != null) {
            if (!targetEmail.equalsIgnoreCase(sessionEmail)) {
                return false;
            }
            // Same Google email: if user has multiple channels under this Gmail in SmartTube and WebView reported a channel name,
            // verify the channel name matches when targetName/targetChannel is available.
            if (hasMultipleChannelsForEmail(targetEmail) && sessionName != null && (targetName != null || targetChannel != null)) {
                boolean nameMatch = (targetName != null && targetName.equalsIgnoreCase(sessionName))
                        || (targetChannel != null && targetChannel.equalsIgnoreCase(sessionName));
                if (!nameMatch) {
                    return false;
                }
            }
            return true;
        }

        // TV OAuth sometimes omits email; verify by display/channel name when available
        if (sessionName != null && (targetName != null || targetChannel != null)) {
            return (targetName != null && targetName.equalsIgnoreCase(sessionName))
                    || (targetChannel != null && targetChannel.equalsIgnoreCase(sessionName));
        }

        // sessionEmail != null while targetEmail == null (and sessionName was omitted by Google):
        // reject ONLY if another SmartTube account explicitly owns sessionEmail!
        if (sessionEmail != null) {
            List<Account> accounts = getAllAccounts();
            if (accounts != null) {
                for (Account other : accounts) {
                    if (other != null && !other.equals(target)) {
                        String otherEmail = trimToNull(other.getEmail());
                        if (otherEmail != null && otherEmail.equalsIgnoreCase(sessionEmail)) {
                            return false;
                        }
                    }
                }
            }
            return true;
        }

        return false;
    }

    private static void removeLegacyAliasesLocked(Account account, String keepPrimaryKey) {
        if (account instanceof YouTubeAccount) {
            String refreshToken = trimToNull(((YouTubeAccount) account).getRefreshToken());
            if (refreshToken != null) {
                String tokenKey = "t:" + sha1(refreshToken);
                if (!tokenKey.equals(keepPrimaryKey)) {
                    sSessions.remove(tokenKey);
                }
            }
        }
        String name = trimToNull(account.getName());
        if (name != null && isNameUniqueAmongAccounts(account, name)) {
            String nameKey = "n:" + name.toLowerCase(Locale.ROOT);
            if (!nameKey.equals(keepPrimaryKey)) {
                sSessions.remove(nameKey);
            }
        }
    }

    private static boolean removeSessionLocked(Account account) {
        boolean removed = false;
        String primary = getPrimaryKey(account);
        if (primary != null && sSessions.remove(primary) != null) {
            removed = true;
        }
        if (account instanceof YouTubeAccount) {
            String refreshToken = trimToNull(((YouTubeAccount) account).getRefreshToken());
            if (refreshToken != null && sSessions.remove("t:" + sha1(refreshToken)) != null) {
                removed = true;
            }
        }
        String name = trimToNull(account.getName());
        if (name != null && isNameUniqueAmongAccounts(account, name)) {
            if (sSessions.remove("n:" + name.toLowerCase(Locale.ROOT)) != null) {
                removed = true;
            }
        }
        return removed;
    }

    @Nullable
    public static String describeAccount(@Nullable Account account) {
        if (account == null) {
            return null;
        }
        String name = trimToNull(account.getName());
        String email = trimToNull(account.getEmail());
        if (name != null && email != null && !name.equalsIgnoreCase(email)) {
            return name + " (" + email + ")";
        }
        return email != null ? email : name;
    }

    @Nullable
    private static String trimToNull(@Nullable String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * Picks exclusively the session bound to the account currently selected in SmartTube.
     * When no account is selected in SmartTube, clears active cookies completely.
     */
    private static void syncActive() {
        Account current = getCurrentAccount();
        if (current == null) {
            sActiveKey = null;
            sCookies.clear();
            return;
        }
        String key = resolveKeyForAccount(current);
        if (key != null && key.equals(sActiveKey)) {
            return;
        }
        sActiveKey = key;
        sCookies.clear();
        sLogged = false;
        if (key != null) {
            String header = sSessions.get(key);
            if (header != null && !header.isEmpty()) {
                parseInto(header, sCookies);
            }
        }
    }

    /**
     * {email, name} of the Google account of these cookies (YouTube account menu)
     */
    private static String[] identify(Map<String, String> cookies) {
        String[] result = new String[2];
        try {
            String body = "{\"context\":{\"client\":{\"clientName\":\"WEB\",\"clientVersion\":\"2.20251015.01.00\",\"hl\":\"en\"}}}";
            Request.Builder builder = new Request.Builder()
                    .url(YOUTUBE_ORIGIN + "/youtubei/v1/account/account_menu?prettyPrint=false")
                    .post(RequestBody.create(JSON, body))
                    .header("Content-Type", "application/json")
                    .header("User-Agent", BROWSER_USER_AGENT);
            applyHeaders(builder, YOUTUBE_ORIGIN, cookies);
            try (Response response = OkHttpManager.instance().getClient().newCall(builder.build()).execute()) {
                String text = response.body() != null ? response.body().string() : "";
                Matcher email = EMAIL_SIMPLE.matcher(text);
                if (email.find()) {
                    result[0] = email.group(1);
                } else {
                    Matcher emailRuns = EMAIL_RUNS.matcher(text);
                    if (emailRuns.find()) {
                        result[0] = emailRuns.group(1);
                    }
                }
                Matcher name = NAME_SIMPLE.matcher(text);
                if (name.find()) {
                    result[1] = name.group(1);
                } else {
                    Matcher runs = NAME_RUNS.matcher(text);
                    if (runs.find()) {
                        result[1] = runs.group(1);
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Account identification error: " + e.getMessage());
        }
        return result;
    }

    // endregion

    // region Storage

    @Nullable
    private static String getSapisid(Map<String, String> cookies) {
        String value = cookies.get("SAPISID");
        if (value == null) {
            value = cookies.get("__Secure-3PAPISID");
        }
        return value != null && !value.isEmpty() ? value : null;
    }

    private static void appendHash(StringBuilder out, String scheme, @Nullable String sid, long now, String origin) {
        if (sid == null || sid.isEmpty()) {
            return;
        }
        if (out.length() > 0) {
            out.append(' ');
        }
        out.append(scheme).append(' ').append(now).append('_').append(sha1(now + " " + sid + " " + origin));
    }

    private static String toHeader(Map<String, String> cookies) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> cookie : cookies.entrySet()) {
            if (sb.length() > 0) {
                sb.append("; ");
            }
            sb.append(cookie.getKey()).append('=').append(cookie.getValue());
        }
        return sb.toString();
    }

    private static void parseInto(@Nullable String header, Map<String, String> out) {
        if (header == null) {
            return;
        }
        for (String part : header.split(";")) {
            int eq = part.indexOf('=');
            if (eq > 0) {
                out.put(part.substring(0, eq).trim(), part.substring(eq + 1).trim());
            }
        }
    }

    private static void load() {
        if (sLoaded) {
            return;
        }
        Context context = GlobalPreferences.context();
        if (context == null) {
            return;
        }
        sLoaded = true;
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        sLegacyCookies = prefs.getString(KEY_LEGACY_COOKIES, null);
        try {
            JSONObject sessions = new JSONObject(prefs.getString(KEY_SESSIONS, "{}"));
            Iterator<String> keys = sessions.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                sSessions.put(key, sessions.optString(key));
            }
        } catch (Exception ignored) {
        }
    }

    private static void persist() {
        Context context = GlobalPreferences.context();
        if (context == null) {
            return;
        }
        JSONObject sessions = new JSONObject();
        for (Map.Entry<String, String> session : sSessions.entrySet()) {
            try {
                sessions.put(session.getKey(), session.getValue());
            } catch (Exception ignored) {
            }
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(KEY_SESSIONS, sessions.toString()).apply();
    }

    private static String sha1(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            byte[] hash = digest.digest(text.getBytes("UTF-8"));
            StringBuilder hex = new StringBuilder();
            for (byte b : hash) {
                hex.append(String.format(Locale.ROOT, "%02x", b));
            }
            return hex.toString();
        } catch (Exception e) {
            return "";
        }
    }

    // endregion
}
