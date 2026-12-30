package app.nox.tv;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** One full-screen WebView that draws the whole Monolith UI from the app's own files. */
public class MainActivity extends Activity {
    public static final String HOST = "app.nox.local";
    public static final String ORIGIN = "https://" + HOST;
    WebView web;
    Bridge bridge;
    ValueCallback<Uri[]> fileCb;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Window w = getWindow();
        w.setStatusBarColor(Color.BLACK);
        w.setNavigationBarColor(Color.BLACK);
        w.getDecorView().setBackgroundColor(Color.BLACK);
        w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);

        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setTextZoom(100);
        bridge = new Bridge(this, web);
        web.addJavascriptInterface(bridge, "Native");
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (!HOST.equals(u.getHost())) return null;
                try { return serve(u.getPath(), r.getRequestHeaders()); } catch (Exception e) { return null; }
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, String url) {
                Uri u = Uri.parse(url);
                if (HOST.equals(u.getHost())) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) { }
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (fileCb != null) fileCb.onReceiveValue(null);
                fileCb = cb;
                try { startActivityForResult(p.createIntent(), 41); } catch (Exception e) { fileCb = null; cb.onReceiveValue(null); }
                return true;
            }
        });
        setContentView(web);
        if (android.os.Build.VERSION.SDK_INT >= 35) {
            // Android 15 draws edge to edge, so make room for the keyboard ourselves.
            web.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
                @Override public android.view.WindowInsets onApplyWindowInsets(View v, android.view.WindowInsets ins) {
                    int b = ins.getSystemWindowInsetBottom(), nav = ins.getStableInsetBottom();
                    v.setPadding(0, 0, 0, b > nav + 50 ? b : 0);
                    return ins;
                }
            });
        }
        web.loadUrl(ORIGIN + "/index.html");
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req == 41 && fileCb != null) {
            Uri[] out = WebChromeClient.FileChooserParams.parseResult(res, data);
            fileCb.onReceiveValue(out);
            fileCb = null;
            return;
        }
        super.onActivityResult(req, res, data);
    }

    static String mime(String p) {
        String l = p.toLowerCase(Locale.ROOT);
        if (l.endsWith(".html")) return "text/html";
        if (l.endsWith(".js")) return "text/javascript";
        if (l.endsWith(".css")) return "text/css";
        if (l.endsWith(".woff2")) return "font/woff2";
        if (l.endsWith(".svg")) return "image/svg+xml";
        if (l.endsWith(".png")) return "image/png";
        if (l.endsWith(".jpg") || l.endsWith(".jpeg")) return "image/jpeg";
        if (l.endsWith(".webp")) return "image/webp";
        if (l.endsWith(".json")) return "application/json";
        if (l.endsWith(".mp4") || l.endsWith(".m4v")) return "video/mp4";
        if (l.endsWith(".mkv")) return "video/x-matroska";
        if (l.endsWith(".webm")) return "video/webm";
        if (l.endsWith(".txt")) return "text/plain";
        return "application/octet-stream";
    }

    WebResourceResponse serve(String path, Map<String, String> reqHeaders) throws Exception {
        if (path == null || path.equals("/")) path = "/index.html";
        if (path.contains("..")) return null;
        Map<String, String> h = new HashMap<>();
        h.put("Access-Control-Allow-Origin", "*");
        h.put("Cache-Control", "no-cache");
        if (path.startsWith("/local/") || path.startsWith("/poster/")) {
            File dir = path.startsWith("/local/") ? Store.dlDir(this) : Store.posterDir(this);
            File f = new File(dir, Uri.decode(path.substring(path.indexOf('/', 1) + 1)));
            if (!f.isFile()) return new WebResourceResponse("text/plain", "utf-8", 404, "Not found", h, null);
            long len = f.length();
            String range = null;
            for (Map.Entry<String, String> e : reqHeaders.entrySet()) if ("range".equalsIgnoreCase(e.getKey())) range = e.getValue();
            h.put("Accept-Ranges", "bytes");
            if (range != null && range.startsWith("bytes=")) {
                String[] p = range.substring(6).split("-", -1);
                long start = p[0].isEmpty() ? 0 : Long.parseLong(p[0].trim());
                long end = (p.length > 1 && !p[1].trim().isEmpty()) ? Long.parseLong(p[1].trim()) : len - 1;
                if (end >= len) end = len - 1;
                if (start > end) start = 0;
                FileInputStream in = new FileInputStream(f);
                long skipped = 0; while (skipped < start) { long k = in.skip(start - skipped); if (k <= 0) break; skipped += k; }
                h.put("Content-Range", "bytes " + start + "-" + end + "/" + len);
                h.put("Content-Length", String.valueOf(end - start + 1));
                return new WebResourceResponse(mime(f.getName()), null, 206, "Partial Content", h, new Limited(in, end - start + 1));
            }
            h.put("Content-Length", String.valueOf(len));
            return new WebResourceResponse(mime(f.getName()), null, 200, "OK", h, new FileInputStream(f));
        }
        InputStream in = getAssets().open("www" + path);
        return new WebResourceResponse(mime(path), "utf-8", 200, "OK", h, in);
    }

    /** Stops reading after n bytes, for range replies. */
    static class Limited extends InputStream {
        final InputStream in; long left;
        Limited(InputStream in, long n) { this.in = in; left = n; }
        @Override public int read() throws java.io.IOException { if (left <= 0) return -1; int c = in.read(); if (c >= 0) left--; return c; }
        @Override public int read(byte[] b, int off, int len) throws java.io.IOException {
            if (left <= 0) return -1;
            int n = in.read(b, off, (int) Math.min(len, left));
            if (n > 0) left -= n;
            return n;
        }
        @Override public void close() throws java.io.IOException { in.close(); }
    }

    @Override public void onBackPressed() {
        web.evaluateJavascript("window.H&&H.back?H.back():false", new ValueCallback<String>() {
            @Override public void onReceiveValue(String r) { if (!"true".equals(r)) MainActivity.super.onBackPressed(); }
        });
    }

    @Override protected void onPause() { super.onPause(); web.evaluateJavascript("window.H&&H.onPause&&H.onPause()", null); }
    @Override protected void onResume() { super.onResume(); if (bridge != null && bridge.immersive) bridge.applyImmersive(true); }

    @Override public void onWindowFocusChanged(boolean f) {
        super.onWindowFocusChanged(f);
        if (f && bridge != null && bridge.immersive) bridge.applyImmersive(true);
    }

    void setLandscape(boolean on) {
        setRequestedOrientation(on ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE : ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
    }

    static final int IMMERSIVE = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
}
