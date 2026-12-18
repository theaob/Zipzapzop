package com.onurbaykal.zipzapzop;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Base64;
import android.view.Display;
import android.view.View;
import android.view.WindowInsets;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import java.io.FileOutputStream;
import java.io.IOException;

// Hosts the ZipZapZop web game, bundled under assets/, in a full-screen WebView.
public class MainActivity extends Activity {
    private static final String NOTIFY_PERMISSION = "android.permission.POST_NOTIFICATIONS";
    private static final int REQ_NOTIFY = 1;
    private WebView web;
    private int pendingHour, pendingMinute;
    private Monetization money;
    private Telemetry telemetry;
    private volatile String adsState; // read by the page from the JavaScript thread
    private GameServices games;
    private volatile String gamesState;
    private BackHandler back;
    private FrameLayout bannerHost;
    private volatile int bannerHeight; // dp, 0 when there is no banner; read by the page when it (re)loads
    private volatile String pendingLink; // "date|difficulty" from a shared Daily link, until the page takes it

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        web = new WebView(this);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setBackgroundColor(getResources().getColor(R.color.bg));
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true); // best times and daily results live in localStorage
        s.setAllowFileAccess(true);
        s.setTextZoom(100);
        web.setWebViewClient(new WebViewClient() {
            // Web links (privacy policy, terms) open in the browser instead of replacing the game.
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri url = request.getUrl();
                if (!"http".equals(url.getScheme()) && !"https".equals(url.getScheme())) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, url)); } catch (ActivityNotFoundException e) { }
                return true;
            }
        });
        web.addJavascriptInterface(new Bridge(), "ZipZapZopAndroid");
        // From targetSdk 35 the app draws behind the system bars; pad the game clear of them.
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(getResources().getColor(R.color.bg));
        root.addView(web);
        // The banner ad floats over the game in a slot the page keeps free under the board's buttons (see placeBanner).
        bannerHost = new FrameLayout(this);
        bannerHost.setVisibility(View.GONE);
        root.addView(bannerHost, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, android.view.Gravity.TOP));
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
                return insets.consumeSystemWindowInsets();
            }
        });
        setContentView(root);
        telemetry = new Telemetry(this);
        telemetry.refreshConsent();
        money = new Monetization(this, new Runnable() {
            @Override
            public void run() { pushAdsState(); }
        }, new RewardedAdListener() {
            @Override
            public void rewardedAd(String purpose, String result) {
                web.evaluateJavascript("window.zzzRewardedAd && window.zzzRewardedAd('" + purpose + "', '" + result + "')", null);
            }
        });
        adsState = money.stateJson();
        // No banner on an Android Auto car screen: only the phone's own display gets one.
        if (getWindowManager().getDefaultDisplay().getDisplayId() == Display.DEFAULT_DISPLAY) {
            money.attachBanner(bannerHost, new Monetization.BannerListener() {
                @Override
                public void bannerReady(int heightDp) {
                    bannerHeight = heightDp;
                    web.evaluateJavascript("window.zzzBanner && window.zzzBanner(" + heightDp + ")", null);
                }
            });
        }
        // A link the game was started with (not again when Android recreates the game after a rotation or restart).
        if (savedInstanceState == null) pendingLink = getIntent().getStringExtra(LinkActivity.EXTRA_LINK);
        if (savedInstanceState != null) web.restoreState(savedInstanceState);
        else web.loadUrl("file:///android_asset/index.html");
        Reminder.schedule(this); // alarms are dropped when the app is force-stopped
        money.start();
        games = new GameServices(this, new Runnable() {
            @Override
            public void run() { pushGamesState(); }
        });
        gamesState = games.stateJson(); // signs in from onResume, which runs right after this on launch
        back = new BackHandler(this, new Runnable() {
            @Override
            public void run() { handleBack(); }
        });
    }

    // Back goes to the page first: it closes Settings, or asks for a second press before exiting.
    private void handleBack() {
        web.evaluateJavascript("window.zzzBack ? zzzBack() : 'exit'", new android.webkit.ValueCallback<String>() {
            @Override
            public void onReceiveValue(String result) {
                if ("\"exit\"".equals(result)) finish();
            }
        });
    }

    @Override
    public void onBackPressed() { handleBack(); } // Android 12 and older; newer versions use BackHandler

    // Sends the ads/purchase state to the page's settings sheet. Main thread only.
    private void pushAdsState() {
        telemetry.refreshConsent(); // consent changes arrive the same way
        adsState = money.stateJson();
        web.evaluateJavascript("window.zzzAdsState && window.zzzAdsState(" + adsState + ")", null);
    }

    // Sends the Play Games sign-in state to the page, which then resends achievements and scores. Main thread only.
    private void pushGamesState() {
        gamesState = games.stateJson();
        web.evaluateJavascript("window.zzzGamesState && window.zzzGamesState(" + gamesState + ")", null);
    }

    // A shared link while the game is already running: LinkActivity brings this same game forward.
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String link = intent.getStringExtra(LinkActivity.EXTRA_LINK);
        if (link == null) return;
        pendingLink = link;
        web.evaluateJavascript("window.zzzLink && window.zzzLink()", null); // if the page is still loading, it takes it at startup
    }

    @Override
    protected void onResume() {
        super.onResume();
        games.onResume();
        if (web != null) web.evaluateJavascript("window.zzzActive && window.zzzActive(true)", null); // restarts the puzzle clock
    }

    @Override
    protected void onPause() {
        // Stops the puzzle clock while the app is in the background (or a full-screen ad is showing).
        if (web != null) web.evaluateJavascript("window.zzzActive && window.zzzActive(false)", null);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        back.destroy();
        money.destroy();
        super.onDestroy();
    }

    private void onUi(Runnable r) { runOnUiThread(r); }

    // Turning the reminder on asks for the notification permission first on Android 13+.
    private void setReminder(boolean on, int hour, int minute) {
        if (on && Build.VERSION.SDK_INT >= 33 && checkSelfPermission(NOTIFY_PERMISSION) != PackageManager.PERMISSION_GRANTED) {
            pendingHour = hour; pendingMinute = minute;
            requestPermissions(new String[] { NOTIFY_PERMISSION }, REQ_NOTIFY);
            return;
        }
        Reminder.configure(this, on, hour, minute);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        if (code != REQ_NOTIFY) return;
        boolean granted = results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
        Reminder.configure(this, granted, pendingHour, pendingMinute);
        if (!granted) web.evaluateJavascript("window.zzzReminderDenied && window.zzzReminderDenied()", null);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        web.saveState(out);
    }

    // Exposed to the page as window.ZipZapZopAndroid: sharing (WebView has no Web Share API), the daily reminder,
    // ads (rewarded ones for extra hints and energy) plus the remove-ads and Endless purchases, analytics, and Play Games.
    private class Bridge {
        @JavascriptInterface
        public void setReminder(final boolean on, final int hour, final int minute) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() { MainActivity.this.setReminder(on, hour, minute); }
            });
        }

        @JavascriptInterface
        public String adsState() { return adsState; }

        // "1.0 (24)": version name and build number, for the Settings sheet.
        @JavascriptInterface
        @SuppressWarnings("deprecation") // versionCode: the local SDK predates getLongVersionCode()
        public String appVersion() {
            try {
                android.content.pm.PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
                return info.versionName + " (" + info.versionCode + ")";
            } catch (PackageManager.NameNotFoundException e) {
                return "";
            }
        }

        @JavascriptInterface
        public void watchRewardedAd(final String purpose) {
            // Only known purposes, since it is echoed back into JavaScript.
            if (!"hint".equals(purpose) && !"energy".equals(purpose) && !"archive".equals(purpose)) return;
            onUi(new Runnable() { @Override public void run() { money.watchRewardedAd(purpose); } });
        }

        @JavascriptInterface
        public int bannerHeight() { return bannerHeight; }

        // The shared Daily link the game was opened with, once ("2026-11-09|hard"), or "".
        @JavascriptInterface
        public synchronized String takeLink() {
            String l = pendingLink;
            pendingLink = null;
            return l == null ? "" : l;
        }

        // The page reports how much room it has for a banner under the board, in CSS pixels (= dp); 0 for none.
        @JavascriptInterface
        public void sizeBanner(final int width, final int maxHeight) {
            onUi(new Runnable() { @Override public void run() { money.sizeBanner(width, maxHeight); } });
        }

        // The page reports where its banner slot is, in CSS pixels from the top of the game, or that it has none
        // right now (Learn, a sheet open, the slot scrolled away).
        @JavascriptInterface
        public void placeBanner(final boolean visible, final double top) {
            onUi(new Runnable() { @Override public void run() {
                bannerHost.setTranslationY((float) (top * getResources().getDisplayMetrics().density));
                money.setBannerWanted(visible);
            } });
        }

        @JavascriptInterface
        public void buyRemoveAds() {
            onUi(new Runnable() { @Override public void run() { money.buyRemoveAds(); } });
        }

        @JavascriptInterface
        public void buyEndless() {
            onUi(new Runnable() { @Override public void run() { money.buyEndless(); } });
        }

        @JavascriptInterface
        public void restorePurchase() {
            onUi(new Runnable() { @Override public void run() { money.restore(); } });
        }

        @JavascriptInterface
        public void privacyOptions() {
            onUi(new Runnable() { @Override public void run() { money.showPrivacyOptions(); } });
        }

        // Gameplay events and JavaScript errors for Analytics and Crashlytics (only with consent).
        @JavascriptInterface
        public void track(final String name, final String params) {
            onUi(new Runnable() { @Override public void run() { telemetry.event(name, params); } });
        }

        @JavascriptInterface
        public void userProperty(final String name, final String value) {
            onUi(new Runnable() { @Override public void run() { telemetry.userProperty(name, value); } });
        }

        @JavascriptInterface
        public void pageError(final String message) {
            onUi(new Runnable() { @Override public void run() { telemetry.pageError(message); } });
        }

        // Google Play Games: sign-in state, achievements, leaderboard scores, Game Stats events and Play Games' own screens.
        @JavascriptInterface
        public String gamesState() { return gamesState; }

        @JavascriptInterface
        public void gamesSignIn() {
            onUi(new Runnable() { @Override public void run() { games.signIn(); } });
        }

        @JavascriptInterface
        public void gamesUnlock(final String key) {
            onUi(new Runnable() { @Override public void run() { games.unlock(key); } });
        }

        @JavascriptInterface
        public void gamesScore(final String key, final double score) {
            onUi(new Runnable() { @Override public void run() { games.submitScore(key, (long) score); } });
        }

        @JavascriptInterface
        public void gamesEvent(final String name, final String propsJson) {
            onUi(new Runnable() { @Override public void run() { games.recordEvent(name, propsJson); } });
        }

        @JavascriptInterface
        public void gamesShowAchievements() {
            onUi(new Runnable() { @Override public void run() { games.showAchievements(); } });
        }

        @JavascriptInterface
        public void gamesShowLeaderboards() {
            onUi(new Runnable() { @Override public void run() { games.showLeaderboards(); } });
        }

        @JavascriptInterface
        public void dailiesDone(String date) { Reminder.markAllDone(MainActivity.this, date); }

        // Smarter reminders: "at my usual time" and the evening streak nudge, a Daily solve (to learn the
        // usual time), and the streak the nudge protects. usualReminderTime() is "HH:MM" or "" while learning.
        @JavascriptInterface
        public void setReminderOptions(boolean usualTime, boolean streakNudge) { Reminder.options(MainActivity.this, usualTime, streakNudge); }

        @JavascriptInterface
        public void dailySolved() { Reminder.dailySolved(MainActivity.this); }

        @JavascriptInterface
        public void streakState(String riskDay, int streak, boolean covered) { Reminder.streakState(MainActivity.this, riskDay, streak, covered); }

        @JavascriptInterface
        public String usualReminderTime() { return Reminder.usualTime(MainActivity.this); }

        @JavascriptInterface
        public void share(final String text) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    Intent send = new Intent(Intent.ACTION_SEND);
                    send.setType("text/plain");
                    send.putExtra(Intent.EXTRA_TEXT, text);
                    startActivity(Intent.createChooser(send, "Share result"));
                }
            });
        }

        // Result picture (base64 PNG drawn by the page) plus text with the store link, through ShareProvider.
        @JavascriptInterface
        public void shareImage(final String text, final String pngBase64) { shareFile(text, pngBase64, ShareProvider.PNG); }

        // Replay of the winning line (base64 MP4 encoded by the page), the same way.
        @JavascriptInterface
        public void shareVideo(final String text, final String mp4Base64) { shareFile(text, mp4Base64, ShareProvider.MP4); }

        private void shareFile(final String text, final String base64, final String name) {
            final Uri uri;
            try {
                byte[] data = Base64.decode(base64, Base64.DEFAULT);
                FileOutputStream out = new FileOutputStream(ShareProvider.file(MainActivity.this, name));
                try { out.write(data); } finally { out.close(); }
                uri = ShareProvider.uri(MainActivity.this, name);
            } catch (IOException | IllegalArgumentException e) {
                share(text);
                return;
            }
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    Intent send = new Intent(Intent.ACTION_SEND);
                    send.setType(ShareProvider.type(name));
                    send.putExtra(Intent.EXTRA_STREAM, uri);
                    send.putExtra(Intent.EXTRA_TEXT, text);
                    // ClipData carries the read grant through the chooser to the app picked, and shows a preview.
                    send.setClipData(ClipData.newRawUri(null, uri));
                    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    try { startActivity(Intent.createChooser(send, "Share result")); }
                    catch (ActivityNotFoundException e) { share(text); }
                }
            });
        }
    }
}
