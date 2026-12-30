package app.nox.tv;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.Resources;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.util.Base64;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;

/** Everything the web layer can ask of the phone. */
public class Bridge {
    final MainActivity a;
    final WebView web;
    final Handler ui = new Handler(Looper.getMainLooper());
    volatile boolean immersive;

    Bridge(MainActivity a, WebView web) { this.a = a; this.web = web; }

    void js(final String code) {
        ui.post(new Runnable() { @Override public void run() { web.evaluateJavascript(code, null); } });
    }
    void emit(String event, String json) { js("window.H&&H.nat&&H.nat.on(" + JSONObject.quote(event) + "," + json + ")"); }
    void result(String id, int status, String body, String err) {
        js("window.H&&H.nat&&H.nat.res(" + JSONObject.quote(id) + "," + status + "," + JSONObject.quote(body == null ? "" : body) + "," + (err == null ? "null" : JSONObject.quote(err)) + ")");
    }

    // ---- network
    @JavascriptInterface public void http(final String id, String method, String url, String headers, String body, int timeout) {
        Net.request(id, method, url, headers, body, timeout, false, new Net.Done() {
            @Override public void done(int s, String b, String e) { result(id, s, b, e); }
        });
    }
    @JavascriptInterface public void httpData(final String id, String url, String headers) {
        Net.request(id, "GET", url, headers, null, 30000, true, new Net.Done() {
            @Override public void done(int s, String b, String e) { result(id, s, b, e); }
        });
    }
    @JavascriptInterface public void stream(final String id, String url, String headers, String body) {
        Net.stream(id, url, headers, body, new Net.Chunk() {
            @Override public void chunk(String t) { js("window.H&&H.nat&&H.nat.chunk(" + JSONObject.quote(id) + "," + JSONObject.quote(t) + ")"); }
        }, new Net.Done() {
            @Override public void done(int s, String b, String e) { result(id, s, b, e); }
        });
    }
    @JavascriptInterface public void cancel(String id) { Net.cancel(id); }
    @JavascriptInterface public boolean online() {
        try {
            NetworkInfo n = ((ConnectivityManager) a.getSystemService(Context.CONNECTIVITY_SERVICE)).getActiveNetworkInfo();
            return n != null && n.isConnected();
        } catch (Exception e) { return true; }
    }

    // ---- downloads, kept in the app's private storage
    final Downloads.Emit dlEmit = new Downloads.Emit() { @Override public void emit(String j) { Bridge.this.emit("dl", j); } };
    @JavascriptInterface public void download(String id, String url, String headers, String ext) { Downloads.start(a, id, url, headers, ext, dlEmit); }
    @JavascriptInterface public void pauseDownload(String id) { Downloads.pause(id); }
    @JavascriptInterface public boolean deleteFile(String name) {
        File f = new File(Store.dlDir(a), Store.safe(name));
        new File(Store.dlDir(a), Store.safe(name.replaceAll("\\.[^.]+$", "")) + ".part").delete();
        return !f.exists() || f.delete();
    }
    @JavascriptInterface public String listFiles() {
        JSONArray arr = new JSONArray();
        File[] fs = Store.dlDir(a).listFiles();
        if (fs != null) for (File f : fs) {
            try { arr.put(new JSONObject().put("name", f.getName()).put("size", f.length())); } catch (Exception ignored) { }
        }
        return arr.toString();
    }
    @JavascriptInterface public String storage() {
        try {
            StatFs s = new StatFs(a.getFilesDir().getPath());
            long used = 0;
            File[] fs = Store.dlDir(a).listFiles();
            if (fs != null) for (File f : fs) used += f.length();
            return new JSONObject().put("free", s.getAvailableBytes()).put("total", s.getTotalBytes()).put("used", used).toString();
        } catch (Exception e) { return "{}"; }
    }

    // ---- compression
    final Downloads.Emit cEmit = new Downloads.Emit() { @Override public void emit(String j) { Bridge.this.emit("compress", j); } };
    @JavascriptInterface public void compress(String id, String file, String quality) { Transcoder.start(a, id, file, quality, cEmit); }
    @JavascriptInterface public void cancelCompress() { Transcoder.stop(); }
    @JavascriptInterface public String codecs() { return Transcoder.caps(); }

    // ---- posters
    @JavascriptInterface public String savePoster(String key, String dataUrl) {
        try {
            String b64 = dataUrl.substring(dataUrl.indexOf(',') + 1);
            byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
            String name = Store.safe(key) + "-" + System.currentTimeMillis() + ".jpg";
            FileOutputStream o = new FileOutputStream(new File(Store.posterDir(a), name));
            o.write(bytes);
            o.close();
            return name;
        } catch (Exception e) { return ""; }
    }
    @JavascriptInterface public void deletePoster(String name) { new File(Store.posterDir(a), Store.safe(name)).delete(); }

    // ---- player helpers
    @JavascriptInterface public float getBrightness() {
        final float[] v = {-1};
        try { v[0] = a.getWindow().getAttributes().screenBrightness; } catch (Exception ignored) { }
        if (v[0] < 0) {
            try { v[0] = android.provider.Settings.System.getInt(a.getContentResolver(), android.provider.Settings.System.SCREEN_BRIGHTNESS) / 255f; }
            catch (Exception e) { v[0] = 0.5f; }
        }
        return v[0];
    }
    @JavascriptInterface public void setBrightness(final float v) {
        ui.post(new Runnable() { @Override public void run() {
            WindowManager.LayoutParams lp = a.getWindow().getAttributes();
            lp.screenBrightness = v < 0 ? -1f : Math.max(0.02f, Math.min(1f, v));
            a.getWindow().setAttributes(lp);
        } });
    }
    AudioManager am() { return (AudioManager) a.getSystemService(Context.AUDIO_SERVICE); }
    @JavascriptInterface public float getVolume() {
        AudioManager m = am();
        return m.getStreamVolume(AudioManager.STREAM_MUSIC) / (float) Math.max(1, m.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
    }
    @JavascriptInterface public void setVolume(float v) {
        AudioManager m = am();
        int max = m.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        m.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(Math.max(0, Math.min(1, v)) * max), 0);
    }
    @JavascriptInterface public void landscape(final boolean on) { ui.post(new Runnable() { @Override public void run() { a.setLandscape(on); } }); }
    @JavascriptInterface public void immersive(final boolean on) { immersive = on; ui.post(new Runnable() { @Override public void run() { applyImmersive(on); } }); }
    void applyImmersive(boolean on) {
        a.getWindow().getDecorView().setSystemUiVisibility(on ? MainActivity.IMMERSIVE : 0);
        if (on) a.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else a.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    @JavascriptInterface public void openUrl(String url) {
        try {
            Uri u = Uri.parse(url);
            String sc = u.getScheme();
            if (!"https".equals(sc) && !"http".equals(sc)) return;
            a.startActivity(new Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception ignored) { }
    }
    @JavascriptInterface public String insets() {
        if (android.os.Build.VERSION.SDK_INT < 35) return "{\"top\":0,\"bottom\":0}";
        try {
            Resources r = a.getResources();
            float d = r.getDisplayMetrics().density;
            int top = 0, bottom = 0;
            int i = r.getIdentifier("status_bar_height", "dimen", "android");
            if (i > 0) top = r.getDimensionPixelSize(i);
            int j = r.getIdentifier("navigation_bar_height", "dimen", "android");
            if (j > 0) bottom = r.getDimensionPixelSize(j);
            return new JSONObject().put("top", top / d).put("bottom", bottom / d).toString();
        } catch (Exception e) { return "{\"top\":24,\"bottom\":0}"; }
    }
    @JavascriptInterface public String version() {
        try { return a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionName; } catch (Exception e) { return "1"; }
    }

    // ---- app icon, switched with activity-aliases
    @JavascriptInterface public int getIcon() {
        android.content.pm.PackageManager pm = a.getPackageManager();
        for (int i = 1; i <= 20; i++) {
            int s = pm.getComponentEnabledSetting(new android.content.ComponentName(a, "app.nox.tv.Icon" + i));
            if (s == android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED) return i;
            if (i == 1 && s == android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT) {
                boolean other = false;
                for (int j = 2; j <= 20; j++) if (pm.getComponentEnabledSetting(new android.content.ComponentName(a, "app.nox.tv.Icon" + j)) == android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED) other = true;
                if (!other) return 1;
            }
        }
        return 1;
    }
    @JavascriptInterface public void setIcon(int n) {
        if (n < 1 || n > 20) return;
        android.content.pm.PackageManager pm = a.getPackageManager();
        pm.setComponentEnabledSetting(new android.content.ComponentName(a, "app.nox.tv.Icon" + n),
                android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED, android.content.pm.PackageManager.DONT_KILL_APP);
        for (int i = 1; i <= 20; i++) if (i != n)
            pm.setComponentEnabledSetting(new android.content.ComponentName(a, "app.nox.tv.Icon" + i),
                    android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED, android.content.pm.PackageManager.DONT_KILL_APP);
    }

    // ---- Google Images, read from a hidden page with no key, the same way Sumi finds book covers
    @JavascriptInterface public void googleImages(final String id, final String query) {
        ui.post(new Runnable() { @Override public void run() {
            final WebView wv = new WebView(a);
            wv.getSettings().setJavaScriptEnabled(true);
            wv.getSettings().setUserAgentString(Net.UA.replace(" Nox/1.0", ""));
            wv.setAlpha(0f);
            final FrameLayout host = (FrameLayout) a.findViewById(android.R.id.content);
            host.addView(wv, new FrameLayout.LayoutParams(720, 1280));
            wv.setTranslationX(-4000);
            final String js = "(function(){var h=document.documentElement.innerHTML;var re=/\\[\"(https?:\\/\\/[^\"]+?)\",(\\d+),(\\d+)\\]/g;var m,o=[],s={};"
                    + "while((m=re.exec(h))!==null){var u=m[1];if(u.indexOf('gstatic')>=0||u.indexOf('google.com')>=0)continue;"
                    + "try{u=JSON.parse('\"'+u+'\"');}catch(e){}var hh=+m[2],ww=+m[3];if(hh<ww)continue;if(!s[u]){s[u]=1;o.push(u);}if(o.length>=40)break;}"
                    + "return JSON.stringify(o);})()";
            final Runnable finish = new Runnable() { @Override public void run() {
                try { host.removeView(wv); wv.destroy(); } catch (Exception ignored) { }
            } };
            wv.setWebViewClient(new WebViewClient() {
                boolean done;
                @Override public void onPageFinished(final WebView v, String url) {
                    if (done) return;
                    done = true;
                    v.postDelayed(new Runnable() { @Override public void run() {
                        v.evaluateJavascript(js, new ValueCallback<String>() {
                            @Override public void onReceiveValue(String r) {
                                String inner = "[]";
                                try { inner = new JSONArray("[" + r + "]").optString(0, "[]"); new JSONArray(inner); } catch (Exception e) { inner = "[]"; }
                                result(id, 200, inner, null);
                                finish.run();
                            }
                        });
                    } }, 1200);
                }
            });
            ui.postDelayed(new Runnable() { @Override public void run() { if (wv.getParent() != null) { result(id, 0, "[]", "timeout"); finish.run(); } } }, 15000);
            try { wv.loadUrl("https://www.google.com/search?tbm=isch&safe=active&q=" + Uri.encode(query)); } catch (Exception e) { result(id, 0, "[]", "failed"); finish.run(); }
        } });
    }
}
