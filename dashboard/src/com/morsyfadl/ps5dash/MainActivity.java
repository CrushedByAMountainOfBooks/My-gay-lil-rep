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

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.URL;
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
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
    private final AtomicBoolean discoverCancel = new AtomicBoolean();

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
        hs.setTextZoom(100); // the home screen keeps its PS5 layout even with large system fonts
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
                    final boolean ok = webAlive(host, port, 1500);
                    ui.post(new Runnable() { @Override public void run() { callHome("__probe", JSONObject.quote(reqId) + "," + ok); } });
                }
            });
        }

        /** Looks for any of the ports on every address of the phone's Wi-Fi subnet; answers window.__scan(reqId, [ips]). */
        @JavascriptInterface
        public void scan(final String reqId, final String fallbackIp, final String portsCsv) {
            pool.execute(new Runnable() {
                @Override
                public void run() {
                    final String found = scanSubnet(fallbackIp, portsCsv);
                    ui.post(new Runnable() { @Override public void run() { callHome("__scan", JSONObject.quote(reqId) + "," + found); } });
                }
            });
        }

        /**
         * Finds web pages on the PS5, streaming results:
         * window.__discoverFound(reqId, {port,title,icon}), window.__discoverProgress(reqId, pct, label), window.__discover(reqId).
         * knownCsv: ports to check first and most carefully (the apps already added + common payload ports).
         */
        @JavascriptInterface
        public void discover(final String reqId, final String host, final String knownCsv, final boolean deep) {
            discoverCancel.set(false);
            pool.execute(new Runnable() {
                @Override
                public void run() {
                    discoverPages(host, knownCsv, deep, new Listener() {
                        @Override
                        public void progress(final int pct, final String label) {
                            ui.post(new Runnable() { @Override public void run() { callHome("__discoverProgress", JSONObject.quote(reqId) + "," + pct + "," + JSONObject.quote(label)); } });
                        }

                        @Override
                        public void found(final JSONObject page) {
                            ui.post(new Runnable() { @Override public void run() { callHome("__discoverFound", JSONObject.quote(reqId) + "," + page.toString()); } });
                        }
                    }, discoverCancel);
                    ui.post(new Runnable() { @Override public void run() { callHome("__discover", JSONObject.quote(reqId)); } });
                }
            });
        }

        @JavascriptInterface
        public void cancelDiscover() {
            discoverCancel.set(true);
        }

        /** Downloads the payload list from GitHub: window.__http(reqId, ok, body). Only raw.githubusercontent.com. */
        @JavascriptInterface
        public void httpGet(final String reqId, final String url) {
            pool.execute(new Runnable() {
                @Override
                public void run() {
                    String body = null;
                    if (url != null && url.startsWith("https://raw.githubusercontent.com/")) {
                        HttpURLConnection c = null;
                        try {
                            c = (HttpURLConnection) new URL(url).openConnection();
                            c.setConnectTimeout(8000);
                            c.setReadTimeout(10000);
                            c.setUseCaches(false);
                            if (c.getResponseCode() == 200) body = readUpTo(c.getInputStream(), 2 * 1024 * 1024);
                        } catch (Exception ignored) {
                        } finally {
                            if (c != null) c.disconnect();
                        }
                    }
                    final String result = body;
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            callHome("__http", JSONObject.quote(reqId) + "," + (result != null) + "," + JSONObject.quote(result == null ? "" : result));
                        }
                    });
                }
            });
        }

        @JavascriptInterface
        public void openExternal(final String url) {
            if (url == null || !url.startsWith("https://github.com/")) return;   // only project pages
            ui.post(new Runnable() { @Override public void run() { MainActivity.this.openExternal(url); } });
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

    /**
     * The status dot: a web server really answered on this port. A bare TCP connect isn't enough:
     * VPN / private-DNS apps on the phone accept every connection themselves, so every port looks open.
     * Sends a tiny HEAD request and only reads the first bytes, so big pages aren't downloaded every 5 s.
     */
    private static boolean webAlive(String host, int port, int timeoutMs) {
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(host, port), timeoutMs);
            s.setSoTimeout(timeoutMs + 1000);
            s.getOutputStream().write(("HEAD / HTTP/1.0\r\nHost: " + host + "\r\nConnection: close\r\n\r\n").getBytes("ISO-8859-1"));
            s.getOutputStream().flush();
            byte[] b = new byte[5];
            int n = 0, r;
            InputStream in = s.getInputStream();
            while (n < b.length && (r = in.read(b, n, b.length - n)) > 0) n += r;
            return n == 5 && new String(b, "ISO-8859-1").equals("HTTP/");
        } catch (Exception e) {
            return false;
        } finally {
            try { s.close(); } catch (Exception ignored) { }
        }
    }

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

    private interface Listener {
        void progress(int pct, String label);
        void found(JSONObject page);
    }

    /**
     * Ports never touched by the scan: payload loaders run whatever bytes they receive
     * (elfldr/etaHEN 9020-9030, 9090), the FTP/shell/log/debug servers aren't web pages,
     * and some ports belong to the console itself or to payload control channels.
     */
    private static boolean skipPort(int p) {
        return (p >= 9020 && p <= 9030) || p == 9090 || p == 21 || p == 22 || p == 23 || p == 744 || p == 755
                || p == 1337 || p == 2121 || p == 2323 || p == 3232
                || p == 9295        // the PS5's own Remote Play service, not a payload
                || p == 28888;      // zftpd's control port (used to shut a running copy down)
    }

    private static void discoverPages(final String host, String knownCsv, boolean deep, final Listener out, final AtomicBoolean cancel) {
        MISSING_ICONS.clear();
        final java.util.Set<Integer> seen = java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<Integer, Boolean>());

        // 1) known ports: long timeout + retries, so the pages you already use are never missed
        java.util.LinkedHashSet<Integer> known = new java.util.LinkedHashSet<>();
        for (String part : (knownCsv == null ? "" : knownCsv).split(",")) {
            try {
                int p = Integer.parseInt(part.trim());
                if (p > 0 && p <= 65535 && !skipPort(p)) known.add(p);
            } catch (NumberFormatException ignored) { }
        }
        out.progress(1, "Checking known payload ports");
        ExecutorService first = Executors.newFixedThreadPool(16);
        for (final int p : known) {
            first.execute(new Runnable() {
                @Override
                public void run() {
                    if (cancel.get()) return;
                    if (portOpenRetry(host, p, 2000, 2)) report(host, p, out, seen);
                }
            });
        }
        first.shutdown();
        try { first.awaitTermination(60, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        if (cancel.get()) return;

        // 2) sweep: every other port in range. The PS5 throttles replies from closed ports,
        //    so the timeout is generous and found ports are identified right away, in parallel.
        final int last = deep ? 65535 : 20000;
        final String label = "Checking ports 1-" + last;
        final AtomicInteger done = new AtomicInteger();
        final ExecutorService identifyPool = Executors.newFixedThreadPool(4);
        ExecutorService sweep = Executors.newFixedThreadPool(200);
        for (int port = 1; port <= last; port++) {
            final int p = port;
            sweep.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        if (cancel.get() || skipPort(p) || seen.contains(p)) return;
                        if (portOpen(host, p, 1000)) {
                            identifyPool.execute(new Runnable() {
                                @Override
                                public void run() {
                                    if (!cancel.get()) report(host, p, out, seen);
                                }
                            });
                        }
                    } finally {
                        done.incrementAndGet();
                    }
                }
            });
        }
        sweep.shutdown();
        int lastPct = -1;
        try {
            while (!sweep.awaitTermination(400, TimeUnit.MILLISECONDS)) {
                int pct = 5 + (int) (done.get() * 93L / last);
                if (pct != lastPct) { out.progress(pct, label); lastPct = pct; }
                if (cancel.get()) { sweep.shutdownNow(); break; }
            }
            identifyPool.shutdown();
            identifyPool.awaitTermination(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (!cancel.get() && !MISSING_ICONS.isEmpty()) {
            out.progress(99, "Fetching icons");
            for (Map.Entry<Integer, List<String>> e : new ArrayList<>(MISSING_ICONS.entrySet())) {
                if (cancel.get()) break;
                for (String u : e.getValue()) {
                    if (isImage(u, 6000)) {
                        try {
                            JSONObject upd = new JSONObject();
                            upd.put("port", (int) e.getKey());
                            upd.put("icon", u);
                            upd.put("update", true);
                            out.found(upd);
                        } catch (Exception ignored) { }
                        break;
                    }
                }
            }
        }
        out.progress(100, cancel.get() ? "Stopped" : "Done");
    }

    private static void report(String host, int port, Listener out, java.util.Set<Integer> seen) {
        if (!seen.add(port)) return;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                JSONObject page = identify(host, port);
                if (page != null) out.found(page);
                return;
            } catch (Exception e) {
                try { Thread.sleep(400); } catch (InterruptedException ie) { return; }
            }
        }
    }

    private static boolean portOpenRetry(String host, int port, int timeoutMs, int tries) {
        for (int i = 0; i < tries; i++) {
            if (portOpen(host, port, timeoutMs)) return true;
        }
        return false;
    }

    private static final Pattern TITLE = Pattern.compile("<title[^>]*>([^<]*)</title>", Pattern.CASE_INSENSITIVE);
    private static final Pattern LINK = Pattern.compile("<link\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern REL = Pattern.compile("rel\\s*=\\s*[\"']([^\"']*)[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern HREF = Pattern.compile("href\\s*=\\s*[\"']([^\"']*)[\"']", Pattern.CASE_INSENSITIVE);

    /** GET / on an open port: null if it isn't a web page, else {port, title, icon}. */
    /** Icon candidates per port whose quick icon check failed during the sweep; retried patiently afterwards. */
    private static final java.util.concurrent.ConcurrentHashMap<Integer, List<String>> MISSING_ICONS = new java.util.concurrent.ConcurrentHashMap<>();

    private static JSONObject identify(String host, int port) throws Exception {
        String base = "http://" + host + ":" + port;
        HttpURLConnection c = (HttpURLConnection) new URL(base + "/").openConnection();
        c.setConnectTimeout(2000);
        c.setReadTimeout(3000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("Connection", "close");
        String html;
        try {
            int code = c.getResponseCode();
            if (code <= 0) return null;
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            html = in == null ? "" : readUpTo(in, 96 * 1024);
        } finally {
            c.disconnect();
        }
        String title = "";
        Matcher t = TITLE.matcher(html);
        if (t.find()) title = t.group(1).replaceAll("\\s+", " ").trim();
        title = title.replaceAll("(?i)\\s+v?\\d+(\\.\\d+)+\\S*$", "").trim(); // "Kraken Mount v0.5.0" -> "Kraken Mount"
        if (title.isEmpty() || title.contains("[[")) title = "Port " + port;

        // icon: the page's own <link rel=icon>/<link rel=apple-touch-icon>, then /app-icon.png, then /favicon.ico
        List<String> candidates = new ArrayList<>();
        Matcher l = LINK.matcher(html);
        List<String> touch = new ArrayList<>(), icons = new ArrayList<>();
        while (l.find()) {
            String tag = l.group();
            Matcher r = REL.matcher(tag), h = HREF.matcher(tag);
            if (!r.find() || !h.find()) continue;
            String rel = r.group(1).toLowerCase();
            String abs = absolute(base, h.group(1));
            if (abs == null) continue;
            if (rel.contains("apple-touch-icon")) touch.add(abs);
            else if (rel.contains("icon")) icons.add(abs);
        }
        candidates.addAll(touch);
        for (String i : icons) if (!i.endsWith(".svg")) candidates.add(i);
        for (String i : icons) if (i.endsWith(".svg")) candidates.add(i);
        candidates.add(base + "/app-icon.png");
        candidates.add(base + "/favicon.ico");
        String icon = "";
        for (String u : candidates) {
            if (isImage(u, 2500)) { icon = u; break; }
        }
        if (icon.isEmpty()) MISSING_ICONS.put(port, candidates);
        JSONObject o = new JSONObject();
        o.put("port", port);
        o.put("title", title);
        o.put("icon", icon);
        return o;
    }

    private static String absolute(String base, String href) {
        if (href == null || href.isEmpty() || href.startsWith("data:")) return null;
        try {
            return new URL(new URL(base + "/"), href).toString();
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean isImage(String url, int timeoutMs) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(timeoutMs);
            c.setReadTimeout(timeoutMs + 1500);
            c.setRequestProperty("Connection", "close");
            if (c.getResponseCode() != 200) return false;
            String type = c.getContentType();
            if (type != null && type.toLowerCase().startsWith("image/")) return true;
            // some payload servers send icons as text/plain or octet-stream: look at the first bytes
            byte[] b = new byte[16];
            InputStream in = c.getInputStream();
            int n = 0, r;
            while (n < b.length && (r = in.read(b, n, b.length - n)) > 0) n += r;
            String head = new String(b, 0, n, "ISO-8859-1");
            return (n >= 4 && (b[0] & 0xff) == 0x89 && head.startsWith("PNG", 1))          // PNG
                    || (n >= 3 && (b[0] & 0xff) == 0xFF && (b[1] & 0xff) == 0xD8)          // JPEG
                    || head.startsWith("GIF8")                                             // GIF
                    || (n >= 4 && b[0] == 0 && b[1] == 0 && b[2] == 1 && b[3] == 0)        // ICO
                    || (head.startsWith("RIFF") && head.contains("WEBP"))                  // WebP
                    || head.trim().startsWith("<svg") || head.trim().startsWith("<?xml");  // SVG
        } catch (Exception e) {
            return false;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static String readUpTo(InputStream in, int max) throws Exception {
        byte[] buf = new byte[max];
        int n = 0, r;
        try {
            while (n < max && (r = in.read(buf, n, max - n)) > 0) n += r;
        } catch (java.net.SocketTimeoutException slow) {
            // keep what arrived: the <head> with the title and icons comes first
        }
        return new String(buf, 0, n, "UTF-8");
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

    private static String scanSubnet(String fallbackIp, String portsCsv) {
        JSONArray found = new JSONArray();
        final String prefix = subnetPrefix(fallbackIp);
        if (prefix == null) return found.toString();
        final List<Integer> ports = new ArrayList<>();
        for (String part : (portsCsv == null ? "" : portsCsv).split(",")) {
            try {
                int p = Integer.parseInt(part.trim());
                if (p > 0 && p <= 65535 && !skipPort(p)) ports.add(p);
            } catch (NumberFormatException ignored) { }
        }
        ExecutorService ex = Executors.newFixedThreadPool(128);
        List<Future<String>> jobs = new ArrayList<>();
        for (int i = 1; i < 255; i++) {
            final String host = prefix + i;
            jobs.add(ex.submit(new Callable<String>() {
                @Override
                public String call() {
                    for (int p : ports) {
                        if (portOpen(host, p, 500)) return host;
                    }
                    return null;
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
