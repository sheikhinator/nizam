package app.nox.tv;

import android.util.Base64;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Iterator;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Plain HTTP for the web layer, free of browser CORS rules. */
public class Net {
    static final ExecutorService POOL = Executors.newFixedThreadPool(8);
    static final ConcurrentHashMap<String, HttpURLConnection> LIVE = new ConcurrentHashMap<>();
    static final String UA = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36 Nox/1.0";

    public interface Done { void done(int status, String body, String err); }
    public interface Chunk { void chunk(String text); }

    static HttpURLConnection open(String method, String url, String headersJson, String body, int timeoutMs) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setInstanceFollowRedirects(true);
        c.setConnectTimeout(Math.min(timeoutMs, 15000));
        c.setReadTimeout(timeoutMs);
        c.setRequestMethod(method == null || method.isEmpty() ? "GET" : method);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept-Encoding", "identity");
        if (headersJson != null && !headersJson.isEmpty()) {
            JSONObject h = new JSONObject(headersJson);
            Iterator<String> it = h.keys();
            while (it.hasNext()) { String k = it.next(); c.setRequestProperty(k, h.optString(k)); }
        }
        if (body != null && !body.isEmpty()) {
            c.setDoOutput(true);
            byte[] b = body.getBytes("UTF-8");
            c.setFixedLengthStreamingMode(b.length);
            OutputStream os = c.getOutputStream();
            os.write(b);
            os.close();
        }
        return c;
    }

    static byte[] readAll(InputStream in, int max) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) { bo.write(buf, 0, n); if (bo.size() > max) break; }
        in.close();
        return bo.toByteArray();
    }

    /** Follows http to https redirects too, which HttpURLConnection won't. */
    static HttpURLConnection follow(String method, String url, String headers, String body, int timeout) throws Exception {
        HttpURLConnection c = open(method, url, headers, body, timeout);
        for (int i = 0; i < 5; i++) {
            int code = c.getResponseCode();
            if (code < 300 || code >= 400) return c;
            String loc = c.getHeaderField("Location");
            if (loc == null) return c;
            url = new URL(new URL(url), loc).toString();
            c.disconnect();
            c = open(method, url, headers, ("GET".equals(method) || method == null) ? null : body, timeout);
        }
        return c;
    }

    public static void request(final String id, final String method, final String url, final String headers, final String body, final int timeoutMs, final boolean binary, final Done d) {
        POOL.execute(new Runnable() {
            @Override public void run() {
                HttpURLConnection c = null;
                try {
                    c = follow(method, url, headers, body, timeoutMs <= 0 ? 30000 : timeoutMs);
                    LIVE.put(id, c);
                    int code = c.getResponseCode();
                    InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
                    byte[] b = in == null ? new byte[0] : readAll(in, binary ? 25_000_000 : 12_000_000);
                    String out;
                    if (binary) {
                        String ct = c.getContentType();
                        out = "data:" + (ct == null ? "image/jpeg" : ct.split(";")[0]) + ";base64," + Base64.encodeToString(b, Base64.NO_WRAP);
                    } else out = new String(b, "UTF-8");
                    d.done(code, out, null);
                } catch (Exception e) {
                    d.done(0, "", String.valueOf(e.getMessage()));
                } finally {
                    LIVE.remove(id);
                    if (c != null) c.disconnect();
                }
            }
        });
    }

    /** Reads a server-sent-events reply and hands each line on as it arrives. */
    public static void stream(final String id, final String url, final String headers, final String body, final Chunk ch, final Done d) {
        POOL.execute(new Runnable() {
            @Override public void run() {
                HttpURLConnection c = null;
                try {
                    c = open("POST", url, headers, body, 120000);
                    LIVE.put(id, c);
                    int code = c.getResponseCode();
                    if (code >= 400) {
                        InputStream es = c.getErrorStream();
                        d.done(code, es == null ? "" : new String(readAll(es, 200000), "UTF-8"), null);
                        return;
                    }
                    BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
                    StringBuilder sb = new StringBuilder();
                    long last = System.currentTimeMillis();
                    String line;
                    while ((line = r.readLine()) != null) {
                        if (!LIVE.containsKey(id)) break;
                        sb.append(line).append('\n');
                        long now = System.currentTimeMillis();
                        if (now - last > 40) { ch.chunk(sb.toString()); sb.setLength(0); last = now; }
                    }
                    if (sb.length() > 0) ch.chunk(sb.toString());
                    d.done(code, "", null);
                } catch (Exception e) {
                    d.done(0, "", String.valueOf(e.getMessage()));
                } finally {
                    LIVE.remove(id);
                    if (c != null) c.disconnect();
                }
            }
        });
    }

    public static void cancel(String id) {
        HttpURLConnection c = LIVE.remove(id);
        if (c != null) try { c.disconnect(); } catch (Exception ignored) { }
    }
}
