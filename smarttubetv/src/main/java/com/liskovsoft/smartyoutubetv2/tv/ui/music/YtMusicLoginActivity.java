package com.liskovsoft.smartyoutubetv2.tv.ui.music;

import android.annotation.SuppressLint;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Message;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.fragment.app.FragmentActivity;

import com.liskovsoft.mediaserviceinterfaces.oauth.Account;
import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.BrowsePresenter;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.youtubeapi.music.YtMusicAuth;
import com.liskovsoft.youtubeapi.service.YouTubeSignInService;

/**
 * YouTube Music sign-in (like pear-desktop / limusic): the real Google sign-in page in an in-app browser.
 * Once back on music.youtube.com, the session cookies are bound strictly to the active SmartTube account and the browser closes.
 */
public class YtMusicLoginActivity extends FragmentActivity {
    /**
     * Exact ServiceLogin flow used by Metrolist/LiMusic with genuine Android System WebView UA
     * (spoofing desktop Firefox on a Chromium WebView triggers Google's "browser may not be secure" block).
     */
    private static final String WEBVIEW_LOGIN_URL =
            "https://accounts.google.com/ServiceLogin?continue=https%3A%2F%2Fmusic.youtube.com";

    private WebView mWebView;
    private Account mTargetAccount;
    private boolean mDone;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        mTargetAccount = YouTubeSignInService.instance().getSelectedAccount();
        if (mTargetAccount == null) {
            MessageHelpers.showLongMessage(this, getString(R.string.music_login_mismatch, "?", "—"));
            finish();
            return;
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0E1016);

        try {
            mWebView = new WebView(this);
        } catch (Throwable e) { // no WebView installed
            MessageHelpers.showMessage(this, R.string.music_login_failed);
            finish();
            return;
        }

        CookieManager cookieManager = CookieManager.getInstance();
        cookieManager.setAcceptCookie(true);
        if (Build.VERSION.SDK_INT >= 21) {
            cookieManager.setAcceptThirdPartyCookies(mWebView, true);
        }

        configureWebSettings(mWebView.getSettings());

        mWebView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (Build.VERSION.SDK_INT >= 21 && request != null && !request.isForMainFrame()) {
                    return false;
                }
                Uri uri = Build.VERSION.SDK_INT >= 21 && request != null ? request.getUrl() : null;
                return shouldBlockNavigation(uri);
            }

            @Override
            @SuppressWarnings("deprecation")
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return shouldBlockNavigation(url != null ? Uri.parse(url) : null);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                checkSignedIn(url);
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
                super.doUpdateVisitedHistory(view, url, isReload);
                checkSignedIn(url);
            }
        });
        mWebView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, Message resultMsg) {
                if (resultMsg == null || !(resultMsg.obj instanceof WebView.WebViewTransport)) {
                    return false;
                }
                final WebView popup = new WebView(view.getContext());
                configureWebSettings(popup.getSettings());
                popup.setWebViewClient(new WebViewClient() {
                    private boolean redirectToParent(Uri uri) {
                        if (uri != null && !shouldBlockNavigation(uri) && mWebView != null) {
                            mWebView.loadUrl(uri.toString());
                        }
                        popup.stopLoading();
                        popup.destroy();
                        return true;
                    }

                    @Override
                    public boolean shouldOverrideUrlLoading(WebView popupView, WebResourceRequest request) {
                        Uri uri = Build.VERSION.SDK_INT >= 21 && request != null ? request.getUrl() : null;
                        return redirectToParent(uri);
                    }

                    @Override
                    @SuppressWarnings("deprecation")
                    public boolean shouldOverrideUrlLoading(WebView popupView, String url) {
                        return redirectToParent(url != null ? Uri.parse(url) : null);
                    }
                });
                ((WebView.WebViewTransport) resultMsg.obj).setWebView(popup);
                resultMsg.sendToTarget();
                return true;
            }
        });
        mWebView.setFocusable(true);
        mWebView.setFocusableInTouchMode(true);
        mWebView.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        root.addView(mWebView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        TextView hint = new TextView(this);
        String accountDesc = YtMusicAuth.describeAccount(mTargetAccount);
        String hintText = getString(R.string.music_login_hint);
        if (accountDesc != null && !accountDesc.isEmpty()) {
            hintText = hintText + "  •  " + accountDesc;
        }
        float d = getResources().getDisplayMetrics().density;
        hint.setText(hintText);
        hint.setTextColor(0xFFE8EAED);
        android.graphics.drawable.GradientDrawable hintBg = new android.graphics.drawable.GradientDrawable();
        hintBg.setCornerRadius(20 * d);
        hintBg.setColor(0xEB171B24);
        hintBg.setStroke(Math.max(1, (int) d), 0x33FFFFFF);
        hint.setBackground(hintBg);
        hint.setPadding((int) (20 * d), (int) (10 * d), (int) (20 * d), (int) (10 * d));
        if (Build.VERSION.SDK_INT >= 21) {
            hint.setElevation(12 * d);
        }
        FrameLayout.LayoutParams hintParams = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        hintParams.bottomMargin = 24;
        root.addView(hint, hintParams);

        setContentView(root);
        mWebView.post(() -> {
            if (mWebView != null) {
                mWebView.requestFocus(View.FOCUS_DOWN);
            }
        });

        // Fresh browser: Google asks which account (the saved sessions are kept apart, isolated per SmartTube account)
        android.webkit.WebStorage.getInstance().deleteAllData();
        if (Build.VERSION.SDK_INT >= 21) {
            cookieManager.removeAllCookies(removed -> {
                cookieManager.flush();
                if (mWebView != null) {
                    mWebView.loadUrl(WEBVIEW_LOGIN_URL);
                }
            });
        } else {
            cookieManager.removeAllCookie();
            if (mWebView != null) {
                mWebView.loadUrl(WEBVIEW_LOGIN_URL);
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void configureWebSettings(WebSettings settings) {
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setSupportMultipleWindows(true);
        settings.setSupportZoom(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        if (Build.VERSION.SDK_INT >= 21) {
            settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        }
        // Keep genuine Android System WebView UA (consistent with Chromium Sec-CH-UA headers & Blink engine)
        if (Build.VERSION.SDK_INT >= 17) {
            settings.setUserAgentString(WebSettings.getDefaultUserAgent(this));
        }
    }

    private static boolean shouldBlockNavigation(Uri uri) {
        if (uri == null) {
            return false;
        }
        String scheme = uri.getScheme();
        if (scheme == null || (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme))) {
            // Block intent://, market://, vnd.youtube:// redirects that would kick out of the login WebView
            return true;
        }
        String host = uri.getHost();
        if (host != null && ("play.google.com".equalsIgnoreCase(host) || host.endsWith(".play.google.com"))) {
            return true;
        }
        return false;
    }

    private void checkSignedIn(String url) {
        if (mDone || url == null || !url.startsWith("https://music.youtube.com")) {
            return;
        }
        String cookies = CookieManager.getInstance().getCookie("https://music.youtube.com");
        if (cookies == null || (!cookies.contains("SAPISID=") && !cookies.contains("__Secure-3PAPISID="))) {
            return;
        }
        mDone = true;
        if (Build.VERSION.SDK_INT >= 21) {
            CookieManager.getInstance().flush();
        }
        final Account targetAccount = mTargetAccount;
        // Identify the Google account of this session (network), then verify against the target SmartTube account
        Thread worker = new Thread(() -> {
            YtMusicAuth.SaveResult result = YtMusicAuth.saveSession(cookies, targetAccount);
            runOnUiThread(() -> {
                if (result.matchesCurrentAccount) {
                    com.liskovsoft.youtubeapi.service.YouTubeContentService.setMusicHomeNeedsLogin(false);
                    MessageHelpers.showMessage(this, R.string.music_login_done);
                } else {
                    MessageHelpers.showLongMessage(this, getString(R.string.music_login_mismatch,
                            result.sessionAccount != null ? result.sessionAccount : "?",
                            result.currentAccount != null ? result.currentAccount : "?"));
                }
                BrowsePresenter.instance(this).refresh(); // the music hub, with or without the account
                finish();
            });
        }, "SmartTube-YtMusicLogin");
        worker.setDaemon(true);
        worker.start();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && mWebView != null && mWebView.canGoBack()) {
            mWebView.goBack();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    protected void onDestroy() {
        if (mWebView != null) {
            mWebView.destroy();
            mWebView = null;
        }
        super.onDestroy();
    }
}
