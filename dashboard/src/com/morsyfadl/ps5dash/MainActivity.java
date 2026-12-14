package com.morsyfadl.ps5dash;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.os.Environment;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.URLUtil;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * PS5 Dashboard: a PS5-style home screen (assets/home) plus one in-app WebView per
 * payload web page. Pages stay alive in the background, so switching apps never
 * reloads them and nothing piles up as browser tabs.
 */
public class MainActivity extends Activity {

    private static final String HOME_URL = "file:///android_asset/home/index.html";
    private static final int BG = 0xFF05070C;
    private static final int BAR = 0xFF0B0E15;
    private static final int FILE_REQUEST = 42;

    private final Map<String, WebView> services = new HashMap<>();
    private final ExecutorService pool = Executors.newCachedThreadPool();
    private final Handler ui = new Handler(Looper.getMainLooper());

    private SharedPreferences prefs;
    private WebView home;
    private LinearLayout serviceLayer;
    private FrameLayout serviceContainer;
    private TextView titleView;
    private String currentId;
    private String currentUrl;
    private ValueCallback<Uri[]> pendingFiles;

    private final View.OnClickListener goHomeClick = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            goHome();
        }
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Window w = getWindow();
        w.setStatusBarColor(BG);
        w.setNavigationBarColor(BG);
        prefs = getSharedPreferences("dashboard", MODE_PRIVATE);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(BG);

        // Home screen
        home = new WebView(this);
        setup(home);
        WebSettings hs = home.getSettings();
        hs.setSupportZoom(false);
        hs.setBuiltInZoomControls(false);
        home.addJavascriptInterface(new Bridge(), "Native");
        home.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                Uri u = req.getUrl();
                if ("file".equals(u.getScheme())) return false;
                openExternal(u.toString());
                return true;
            }
        });
        root.addView(home, match());

        // Service layer: a slim bar + the payload page
        serviceLayer = new LinearLayout(this);
        serviceLayer.setOrientation(LinearLayout.VERTICAL);
        serviceLayer.setBackgroundColor(BG);
        serviceLayer.setVisibility(View.GONE);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(BAR);

        TextView back = barButton("‹", 30);
        back.setContentDescription("Home");
        back.setOnClickListener(goHomeClick);

        titleView = new TextView(this);
        titleView.setTextColor(Color.WHITE);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        titleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleView.setOnClickListener(goHomeClick);

        TextView reload = barButton("↻", 22);
        reload.setContentDescription("Reload");
        reload.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                WebView s = services.get(currentId);
                if (s != null) s.reload();
            }
        });

        bar.addView(back, new LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.MATCH_PARENT));
        bar.addView(titleView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bar.addView(reload, new LinearLayout.LayoutParams(dp(48), ViewGroup.LayoutParams.MATCH_PARENT));
        serviceLayer.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50)));

        serviceContainer = new FrameLayout(this);
        serviceLayer.addView(serviceContainer, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(serviceLayer, match());

        setContentView(root);
        home.loadUrl(HOME_URL);
    }

    // ---------- WebView setup ----------

    private void setup(WebView v) {
        WebSettings s = v.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setSupportMultipleWindows(false);
        v.setBackgroundColor(BG);
        v.setOverScrollMode(View.OVER_SCROLL_NEVER);
        v.setWebChromeClient(new Chrome());
        v.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String userAgent, String disposition, String mime, long length) {
                download(url, userAgent, disposition, mime);
            }
        });
    }

    private WebViewClient serviceClient(final String title, final String baseUrl) {
        final String host = Uri.parse(baseUrl).getHost();
        return new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                Uri u = req.getUrl();
                String scheme = u.getScheme();
                if (scheme == null) return false;
                // Pages on the PS5 stay in the app; anything else (GitHub, Ko-fi...) goes to the browser.
                if ((scheme.equals("http") || scheme.equals("https")) && host != null && host.equalsIgnoreCase(u.getHost())) return false;
                if (scheme.equals("about") || scheme.equals("data") || scheme.equals("blob") || scheme.equals("javascript")) return false;
                openExternal(u.toString());
                return true;
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest req, WebResourceError err) {
                if (req.isForMainFrame()) showError(view, title, req.getUrl().toString());
            }
        };
    }

    /** Saves a file from a payload page to Downloads, without leaving the app. */
    private void download(String url, String userAgent, String disposition, String mime) {
        if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) {
            Toast.makeText(this, "This page's download type isn't supported in the app", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            String name = URLUtil.guessFileName(url, disposition, mime);
            DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url));
            if (mime != null) r.setMimeType(mime);
            if (userAgent != null) r.addRequestHeader("User-Agent", userAgent);
            String cookies = CookieManager.getInstance().getCookie(url);
            if (cookies != null) r.addRequestHeader("Cookie", cookies);
            r.setTitle(name);
            r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            r.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name);
            DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            dm.enqueue(r);
            Toast.makeText(this, "Downloading " + name, Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "Download failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void showError(WebView view, String title, String url) {
        String html = "<!doctype html><html><head><meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<style>body{margin:0;min-height:100vh;display:flex;flex-direction:column;align-items:center;justify-content:center;"
                + "background:#05070c;color:#fff;font-family:sans-serif;text-align:center;padding:24px;box-sizing:border-box}"
                + "h2{font-weight:300;font-size:26px;margin:0 0 10px}p{color:rgba(255,255,255,.62);line-height:1.5;margin:0 0 26px}"
                + "a{background:#fff;color:#000;padding:15px 40px;border-radius:14px;text-decoration:none;font-weight:600}</style></head><body>"
                + "<h2>Can't reach " + esc(title) + "</h2><p>" + esc(url) + "<br>Is the payload running on your PS5?</p>"
                + "<a href='" + esc(url) + "'>Try again</a></body></html>";
        view.loadDataWithBaseURL(null, html, "text/html", "utf-8", null);
    }

    private class Chrome extends WebChromeClient {
        @Override
        public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
            if (pendingFiles != null) pendingFiles.onReceiveValue(null);
            pendingFiles = callback;
            // Payload pages ask for ".elf"/".bin" style types, which Android pickers don't understand: allow any file.
            Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            if (params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE) intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            try {
                startActivityForResult(Intent.createChooser(intent, "Choose a file"), FILE_REQUEST);
                return true;
            } catch (ActivityNotFoundException e) {
                pendingFiles = null;
                return false;
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != FILE_REQUEST || pendingFiles == null) return;
        Uri[] uris = null;
        if (resultCode == RESULT_OK && data != null) {
            ClipData clip = data.getClipData();
            if (clip != null && clip.getItemCount() > 0) {
                uris = new Uri[clip.getItemCount()];
                for (int i = 0; i < uris.length; i++) uris[i] = clip.getItemAt(i).getUri();
            } else if (data.getData() != null) {
                uris = new Uri[]{data.getData()};
            }
        }
        pendingFiles.onReceiveValue(uris);
        pendingFiles = null;
    }

    // ---------- switching between home and payload pages ----------

    private void showService(String id, String title, String url) {
        WebView v = services.get(id);
        if (v != null && !url.equals(v.getTag())) {
            dropService(id);
            v = null;
        }
        if (v == null) {
            v = new WebView(this);
            setup(v);
            v.setWebViewClient(serviceClient(title, url));
            v.setTag(url);
            services.put(id, v);
            serviceContainer.addView(v, match());
            v.loadUrl(url);
        }
        for (WebView o : services.values()) o.setVisibility(o == v ? View.VISIBLE : View.GONE);
        currentId = id;
        currentUrl = url;
        titleView.setText(title);

        serviceLayer.animate().cancel();
        if (serviceLayer.getVisibility() != View.VISIBLE) {
            serviceLayer.setAlpha(0f);
            serviceLayer.setTranslationY(dp(24));
            serviceLayer.setVisibility(View.VISIBLE);
        }
        serviceLayer.animate().alpha(1f).translationY(0f).setDuration(180).start();
        callHome("__visible", "false");
    }

    private void goHome() {
        if (currentId == null) return;
        currentId = null;
        serviceLayer.animate().cancel();
        serviceLayer.animate().alpha(0f).translationY(dp(24)).setDuration(160)
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        serviceLayer.setVisibility(View.GONE);
                    }
                }).start();
        callHome("__visible", "true");
    }

    private void dropService(String id) {
        WebView v = services.remove(id);
        if (v == null) return;
        serviceContainer.removeView(v);
        v.destroy();
        if (id.equals(currentId)) goHome();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (currentId != null) {
            WebView v = services.get(currentId);
            if (v != null && v.canGoBack()) v.goBack();
            else goHome();
            return;
        }
        home.evaluateJavascript("window.__back ? window.__back() : false", new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String value) {
                if (!"true".equals(value)) moveTaskToBack(true);
            }
        });
    }

    @Override
    protected void onPause() {
        super.onPause();
        home.onPause();
        for (WebView v : services.values()) v.onPause();
        callHome("__visible", "false");
    }

    @Override
    protected void onResume() {
        super.onResume();
        home.onResume();
        for (WebView v : services.values()) v.onResume();
        if (currentId == null) callHome("__visible", "true");
    }

    @Override
    protected void onDestroy() {
        pool.shutdownNow();
        for (WebView v : services.values()) v.destroy();
        services.clear();
        home.destroy();
        super.onDestroy();
    }

    // ---------- bridge used by assets/home/app.js ----------

    private class Bridge {
        @JavascriptInterface
        public String getConfig() {
            return prefs.getString("config", "");
        }

        @JavascriptInterface
        public void saveConfig(String json) {
            prefs.edit().putString("config", json).apply();
        }

        @JavascriptInterface
        public void open(final String id, final String title, final String url) {
            ui.post(new Runnable() { @Override public void run() { showService(id, title, url); } });
        }

        @JavascriptInterface
        public void reload(final String id) {
            ui.post(new Runnable() { @Override public void run() { dropService(id); } });
        }

        /** TCP check of host:port; answers window.__probe(reqId, ok). */
        @JavascriptInterface
        public void probe(final String reqId, final String host, final int port) {
            pool.execute(new Runnable() {
                @Override
                public void run() {
                    final boolean ok = portOpen(host, port, 1500);
                    ui.post(new Runnable() { @Override public void run() { callHome("__probe", JSONObject.quote(reqId) + "," + ok); } });
                }
            });
        }

        /** Looks for port on every address of the phone's Wi-Fi subnet; answers window.__scan(reqId, [ips]). */
        @JavascriptInterface
        public void scan(final String reqId, final String fallbackIp, final int port) {
            pool.execute(new Runnable() {
                @Override
                public void run() {
                    final String found = scanSubnet(fallbackIp, port);
                    ui.post(new Runnable() { @Override public void run() { callHome("__scan", JSONObject.quote(reqId) + "," + found); } });
                }
            });
        }

        @JavascriptInterface
        public void copy(final String text) {
            ui.post(new Runnable() {
                @Override
                public void run() {
                    ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("PS5 address", text));
                }
            });
        }

        @JavascriptInterface
        public void haptic() {
            ui.post(new Runnable() { @Override public void run() { home.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); } });
        }

        @JavascriptInterface
        public String version() {
            try {
                return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            } catch (Exception e) {
                return "";
            }
        }
    }

    // ---------- network helpers (run on the pool) ----------

    private static boolean portOpen(String host, int port, int timeoutMs) {
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(host, port), timeoutMs);
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            try { s.close(); } catch (Exception ignored) { }
        }
    }

    private static String subnetPrefix(String fallbackIp) {
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback() || ni.isVirtual()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) {
                        String ip = a.getHostAddress();
                        return ip.substring(0, ip.lastIndexOf('.') + 1);
                    }
                }
            }
        } catch (Exception ignored) { }
        if (fallbackIp != null && fallbackIp.matches("\\d+\\.\\d+\\.\\d+\\.\\d+")) {
            return fallbackIp.substring(0, fallbackIp.lastIndexOf('.') + 1);
        }
        return null;
    }

    private static String scanSubnet(String fallbackIp, final int port) {
        JSONArray found = new JSONArray();
        final String prefix = subnetPrefix(fallbackIp);
        if (prefix == null) return found.toString();
        ExecutorService ex = Executors.newFixedThreadPool(48);
        List<Future<String>> jobs = new ArrayList<>();
        for (int i = 1; i < 255; i++) {
            final String host = prefix + i;
            jobs.add(ex.submit(new Callable<String>() {
                @Override
                public String call() {
                    return portOpen(host, port, 600) ? host : null;
                }
            }));
        }
        for (Future<String> f : jobs) {
            try {
                String h = f.get();
                if (h != null) found.put(h);
            } catch (Exception ignored) { }
        }
        ex.shutdownNow();
        return found.toString();
    }

    // ---------- small helpers ----------

    private void callHome(String fn, String args) {
        home.evaluateJavascript("window." + fn + " && window." + fn + "(" + args + ")", null);
    }

    private void openExternal(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            Toast.makeText(this, "No app can open " + url, Toast.LENGTH_SHORT).show();
        }
    }

    private TextView barButton(String text, int sp) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(Color.WHITE);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setGravity(Gravity.CENTER);
        TypedValue tv = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)) {
            t.setBackgroundResource(tv.resourceId);
        }
        t.setClickable(true);
        return t;
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("'", "&#39;").replace("\"", "&quot;");
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private static FrameLayout.LayoutParams match() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }
}
