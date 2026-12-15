package com.liskovsoft.appupdatechecker2.core;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager.NameNotFoundException;
import android.net.Uri;
import android.os.AsyncTask;

import com.liskovsoft.appupdatechecker2.other.downloadmanager.DownloadManager;
import com.liskovsoft.appupdatechecker2.other.downloadmanager.DownloadManager.MyRequest;
import com.liskovsoft.sharedutils.helpers.DeviceHelpers;
import com.liskovsoft.sharedutils.locale.LocaleUtility;
import com.liskovsoft.sharedutils.mylogger.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Map.Entry;
import java.util.TreeMap;

import com.liskovsoft.appupdatechecker2.utils.StreamUtils;

/**
 * A fairly simple non-Market app update checker. Give it a URL pointing to a JSON file
 * and it will compare its version (from the manifest file) to the versions listed in the JSON.
 * If there are newer version(s), it will provide the changelog between the installed version
 * and the latest version. The updater checks against the versionCode, but displays the versionName.
 *
 * While you can create your own OnAppUpdateListener to listen for new updates, OnUpdateDialog is
 * a handy implementation that displays a Dialog with a bulleted list and a button to do the upgrade.
 *
 * The JSON format looks like this:
 * <pre>
 * {
 * "package": {
 * "downloadUrl": "http://locast.mit.edu/connects/lcc.apk"
 * },
 *
 * "1.4.3": {
 * "versionCode": 6,
 * "changelog": ["New automatic update checker", "Improved template interactions"]
 * "changelog_ru": ["Новая система проверки оьновлений", "Улучшенное взаимодействие шаблонов"]
 * },
 * "1.4.2": {
 * "versionCode": 5,
 * "changelog": ["fixed crash when saving cast"]
 * }
 * }
 * </pre>
 *
 * @author <a href="mailto:spomeroy@mit.edu">Steve Pomeroy</a>
 */
public class AppVersionChecker {
    private final static String TAG = AppVersionChecker.class.getSimpleName();
    private int mCurrentAppVersion;
    private String mCurrentAppVersionName = "0.0";
    private JSONObject mVersionInfo;
    private final Context mContext;
    private boolean mInProgress;
    private final AppVersionCheckerListener mListener;

    @SuppressWarnings("deprecation")
    public AppVersionChecker(Context context, AppVersionCheckerListener listener) {
        mContext = context;
        mListener = listener;

        try {
            android.content.pm.PackageInfo pInfo = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            mCurrentAppVersion = pInfo.versionCode;
            mCurrentAppVersionName = pInfo.versionName != null ? pInfo.versionName : "0.0";
        } catch (final NameNotFoundException e) {
            String msg = "Cannot get version for self!";
            Log.e(TAG, msg);
            mListener.onCheckError(new IllegalStateException(msg));
        }
    }

    /**
     * Checks for updates regardless of when the last check happened or if checking for updates is enabled.<br/>
     * URL pointing to a JSON file with the update list <br/>
     * @param versionListUrls url array, tests url by access, first worked is used
     */
    public void checkForUpdates(Uri[] versionListUrls) {
        Log.d(TAG, "Checking for updates...");

        if (mInProgress) {
            Log.e(TAG, "Another update is running. Cancelling...");
            return;
        }

        if (versionListUrls == null || versionListUrls.length == 0) {
            Log.w(TAG, "Supplied url update list is null or empty");
        } else if (mJsonUpdateTask == null) {
            mListener.processDownloadUrls(versionListUrls);

            mJsonUpdateTask = new GetVersionJsonTask();
            mJsonUpdateTask.execute(versionListUrls);
        } else {
            String msg = "checkForUpdates() called while already checking for updates. Ignoring...";
            Log.e(TAG, msg);
            mListener.onCheckError(new IllegalStateException(msg));
        }
    }

    // why oh why is the JSON API so poorly integrated into java?
    @SuppressWarnings("unchecked")
    private void triggerFromJson(JSONObject jo) throws JSONException {
        // Native GitHub Releases API support (https://api.github.com/repos/<owner>/<repo>/releases/latest)
        if (jo.has("tag_name") && jo.has("assets")) {
            triggerFromGitHubRelease(jo);
            return;
        }

        final ArrayList<String> changelog = new ArrayList<String>();

        // keep a sorted map of versionCode to the version information objects.
        // Most recent is at the top.
        final TreeMap<Integer, JSONObject> versionMap = new TreeMap<Integer, JSONObject>(new Comparator<Integer>() {
            public int compare(Integer object1, Integer object2) {
                return object2.compareTo(object1);
            }
        });

        for (final Iterator<String> i = jo.keys(); i.hasNext(); ) {
            final String versionName = i.next();
            if (versionName.equals("package")) {
                mVersionInfo = jo.getJSONObject(versionName);
                continue;
            }
            final JSONObject versionInfo = jo.getJSONObject(versionName);
            versionInfo.put("versionName", versionName);

            final int versionCode = versionInfo.getInt("versionCode");
            versionMap.put(versionCode, versionInfo);
        }
        final int latestVersionNumber = versionMap.firstKey();
        final String latestVersionName = versionMap.get(latestVersionNumber).getString("versionName");

        final Uri[] downloadUrls;

        if (mVersionInfo.has("downloadUrlList_" + DeviceHelpers.getPrimaryAbi())) {
            JSONArray urls = mVersionInfo.getJSONArray("downloadUrlList_" + DeviceHelpers.getPrimaryAbi());
            downloadUrls = parse(urls);
        } else if (mVersionInfo.has("downloadUrlList")) {
            JSONArray urls = mVersionInfo.getJSONArray("downloadUrlList");
            downloadUrls = parse(urls);
        } else {
            String url = mVersionInfo.getString("downloadUrl");
            downloadUrls = new Uri[]{Uri.parse(url)};
        }

        if (downloadUrls != null) {
            mListener.processDownloadUrls(downloadUrls);
        }

        if (mCurrentAppVersion > latestVersionNumber) {
            Log.d(TAG, "We're newer than the latest published version (" + latestVersionName + "). Living in the future...");
            mListener.onChangelogReceived(true, latestVersionName, latestVersionNumber, null, downloadUrls);
            return;
        }

        if (mCurrentAppVersion == latestVersionNumber) {
            Log.d(TAG, "We're at the latest version (" + mCurrentAppVersion + ")");
            mListener.onChangelogReceived(true, latestVersionName, latestVersionNumber, null, downloadUrls);
            return;
        }

        // construct the changelog. Newest entries are at the top.
        for (final Entry<Integer, JSONObject> version : versionMap.headMap(mCurrentAppVersion).entrySet()) {
            final JSONObject versionInfo = version.getValue();

            JSONArray versionChangelog = versionInfo.optJSONArray("changelog_" + LocaleUtility.getCurrentLanguage(mContext));

            if (versionChangelog == null) {
                versionChangelog = versionInfo.optJSONArray("changelog");
            }

            if (versionChangelog != null) {
                final int len = versionChangelog.length();
                for (int i = 0; i < len; i++) {
                    changelog.add(versionChangelog.getString(i));
                }
            }
        }

        mListener.onChangelogReceived(false, latestVersionName, latestVersionNumber, changelog, downloadUrls);
    }

    /**
     * Parses a GitHub Releases API JSON payload ({@code /releases/latest}), compares semantic versions
     * (e.g. "v1.1" vs installed "1.0"), selects the matching ABI APK asset, and extracts release notes.
     */
    private void triggerFromGitHubRelease(JSONObject jo) {
        String rawTag = jo.optString("tag_name", "").trim();
        if (rawTag.isEmpty()) {
            mListener.onCheckError(new IllegalStateException("GitHub release missing tag_name"));
            return;
        }
        String remoteVersion = rawTag.replaceFirst("^[vV]", "").trim();
        String localVersion = mCurrentAppVersionName != null
                ? mCurrentAppVersionName.replaceFirst("^[vV]", "").split("[-\\s]")[0].trim()
                : "0.0";

        int latestVersionNumber = toSyntheticVersionCode(remoteVersion);
        boolean isUpdateAvailable = compareSemVer(remoteVersion, localVersion) > 0;

        Uri[] downloadUrls = selectGitHubApkUris(jo.optJSONArray("assets"));
        if (downloadUrls == null || downloadUrls.length == 0) {
            if (!isUpdateAvailable) {
                mListener.onChangelogReceived(true, remoteVersion, latestVersionNumber, null, null);
            } else {
                mListener.onCheckError(new IllegalStateException("No compatible APK found in GitHub release " + rawTag));
            }
            return;
        }

        mListener.processDownloadUrls(downloadUrls);

        if (!isUpdateAvailable) {
            Log.d(TAG, "GitHub release " + remoteVersion + " <= installed " + localVersion + " (up to date)");
            mListener.onChangelogReceived(true, remoteVersion, latestVersionNumber, null, downloadUrls);
            return;
        }

        ArrayList<String> changelog = parseGitHubChangelog(jo.optString("body", ""), remoteVersion);
        mListener.onChangelogReceived(false, remoteVersion, latestVersionNumber, changelog, downloadUrls);
    }

    private Uri[] selectGitHubApkUris(JSONArray assets) {
        if (assets == null || assets.length() == 0) {
            return null;
        }
        String primaryAbi = DeviceHelpers.getPrimaryAbi();
        if (primaryAbi == null) {
            primaryAbi = "";
        }
        String abiLower = primaryAbi.toLowerCase(java.util.Locale.ROOT);

        Uri exactAbi = null;
        Uri universal = null;
        Uri arm32Fallback = null;
        Uri firstApk = null;

        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset == null) continue;
            String name = asset.optString("name", "").toLowerCase(java.util.Locale.ROOT);
            String url = asset.optString("browser_download_url", "");
            if (!name.endsWith(".apk") || url.isEmpty()) continue;

            Uri uri = Uri.parse(url);
            if (firstApk == null) firstApk = uri;
            if (!abiLower.isEmpty() && name.contains(abiLower)) {
                exactAbi = uri;
            } else if (name.contains("universal")) {
                universal = uri;
            } else if ("arm64-v8a".equals(abiLower) && name.contains("armeabi-v7a")) {
                arm32Fallback = uri;
            }
        }

        List<Uri> ordered = new ArrayList<>();
        if (exactAbi != null) ordered.add(exactAbi);
        if (universal != null && !ordered.contains(universal)) ordered.add(universal);
        if (arm32Fallback != null && !ordered.contains(arm32Fallback)) ordered.add(arm32Fallback);
        if (ordered.isEmpty() && firstApk != null) ordered.add(firstApk);
        return ordered.toArray(new Uri[0]);
    }

    private static ArrayList<String> parseGitHubChangelog(String body, String version) {
        ArrayList<String> lines = new ArrayList<>();
        if (body != null && !body.trim().isEmpty()) {
            for (String raw : body.split("\\r?\\n")) {
                String s = raw.trim();
                if (s.isEmpty() || s.startsWith("---") || s.startsWith("===")) {
                    continue;
                }
                s = s.replaceFirst("^#{1,6}\\s*", "")
                        .replaceFirst("^[-*•]\\s*", "")
                        .replace("**", "")
                        .replace("`", "")
                        .trim();
                if (!s.isEmpty()) {
                    lines.add(s);
                    if (lines.size() >= 30) {
                        break;
                    }
                }
            }
        }
        if (lines.isEmpty()) {
            lines.add("SmartTube Reborn " + version);
        }
        return lines;
    }

    private static int compareSemVer(String a, String b) {
        int[] pa = parseVersionParts(a);
        int[] pb = parseVersionParts(b);
        int len = Math.max(pa.length, pb.length);
        for (int i = 0; i < len; i++) {
            int va = i < pa.length ? pa[i] : 0;
            int vb = i < pb.length ? pb[i] : 0;
            if (va != vb) {
                return Integer.compare(va, vb);
            }
        }
        return 0;
    }

    private static int toSyntheticVersionCode(String version) {
        int[] p = parseVersionParts(version);
        int major = p.length > 0 ? p[0] : 0;
        int minor = p.length > 1 ? p[1] : 0;
        int patch = p.length > 2 ? p[2] : 0;
        return Math.max(1, major * 10_000 + minor * 100 + patch);
    }

    private static int[] parseVersionParts(String version) {
        if (version == null || version.isEmpty()) {
            return new int[]{0};
        }
        String core = version.replaceFirst("^[vV]", "").split("[-\\s]")[0];
        String[] rawParts = core.split("\\.");
        int[] nums = new int[rawParts.length];
        for (int i = 0; i < rawParts.length; i++) {
            try {
                nums[i] = Integer.parseInt(rawParts[i].replaceAll("[^0-9]", ""));
            } catch (NumberFormatException ignored) {
                nums[i] = 0;
            }
        }
        return nums;
    }

    private Uri[] parse(JSONArray urls) {
        List<Uri> res = new ArrayList<>();
        for (int i = 0; i < urls.length(); i++) {
            String url = null;
            try {
                url = urls.getString(i);
            } catch (JSONException e) {
                e.printStackTrace();
            }

            if (url != null)
                res.add(Uri.parse(url));
        }
        return res.toArray(new Uri[] {});
    }

    private class VersionCheckException extends Exception {
        private static final long serialVersionUID = 397593559982487816L;

        public VersionCheckException(String msg) {
            super(msg);
        }
    }

    /**
     * Send off an intent to start the download of the app.
     */
    public void startUpgrade() {
        try {
            final Uri downloadUri = Uri.parse(mVersionInfo.getString("downloadUrl"));
            mContext.startActivity(new Intent(Intent.ACTION_VIEW, downloadUri));
        } catch (final JSONException e) {
            e.printStackTrace();
        }
    }

    private GetVersionJsonTask mJsonUpdateTask;

    private class GetVersionJsonTask extends AsyncTask<Uri[], Integer, JSONObject> {
        private Exception mLastException;

        @Override
        protected void onProgressUpdate(Integer... values) {
            Log.d(TAG, "update check progress: " + values[0]);
            super.onProgressUpdate(values);
        }

        @Override
        protected JSONObject doInBackground(Uri[]... params) {
            mInProgress = true;
            publishProgress(0);

            final Uri[] urls = params[0];
            JSONObject jo = null;

            publishProgress(50);

            for (Uri url : urls) {
                jo = getJSON(url);
                if (jo != null)
                    break;
            }

            return jo;
        }

        private JSONObject getJSON(Uri urlStr) {
            JSONObject jo = null;
            try {
                DownloadManager manager = new DownloadManager(mContext);
                MyRequest request = new MyRequest(urlStr);
                long reqId = manager.enqueue(request);

                InputStream content = manager.getStreamForDownloadedFile(reqId);
                jo = new JSONObject(StreamUtils.inputStreamToString(content));
            } catch (final Exception ex) {
                // IllegalStateException | IllegalArgumentException | JSONException | SocketTimeoutException |
                // SocketException | StreamResetException | SSLException | ProtocolException
                Log.e(TAG, ex.getMessage(), ex);
                mLastException = ex;
            } finally {
                publishProgress(100);
            }

            return jo;
        }

        @Override
        protected void onPostExecute(JSONObject result) {
            if (result != null) {
                try {
                    triggerFromJson(result);
                } catch (final JSONException e) {
                    String msg = "Error in JSON version file.";
                    Log.e(TAG, msg, e);
                    mListener.onCheckError(new IllegalStateException(msg));
                }
            } else {
                mListener.onCheckError(mLastException != null ? mLastException : new Exception("Unknown error. JSON content is null"));
            }

            mInProgress = false;
            mJsonUpdateTask = null;
        }
    }

    public boolean isInProgress() {
        return mInProgress;
    }
}
