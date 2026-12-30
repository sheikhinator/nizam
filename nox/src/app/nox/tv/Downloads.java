package app.nox.tv;

import android.content.Context;
import android.os.PowerManager;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.util.concurrent.ConcurrentHashMap;

/** Saves video files into the app's private folder, with resume. The phone's gallery never sees them. */
public class Downloads {
    public interface Emit { void emit(String json); }

    static final ConcurrentHashMap<String, Boolean> RUNNING = new ConcurrentHashMap<>();
    static PowerManager.WakeLock lock;

    static synchronized void hold(Context c, boolean on) {
        try {
            if (lock == null) {
                PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
                lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nox:dl");
                lock.setReferenceCounted(false);
            }
            if (on && !lock.isHeld()) lock.acquire(6 * 60 * 60 * 1000L);
            if (!on && lock.isHeld() && RUNNING.isEmpty() && !Transcoder.busy()) lock.release();
        } catch (Exception ignored) { }
    }

    public static void start(final Context ctx, final String id, final String url, final String headers, final String ext, final Emit out) {
        if (RUNNING.containsKey(id)) return;
        RUNNING.put(id, true);
        hold(ctx, true);
        new Thread(new Runnable() {
            @Override public void run() {
                File dir = Store.dlDir(ctx);
                String base = Store.safe(id);
                File part = new File(dir, base + ".part");
                File fin = new File(dir, base + "." + Store.safe(ext == null || ext.isEmpty() ? "mp4" : ext));
                HttpURLConnection c = null;
                try {
                    long have = part.exists() ? part.length() : 0;
                    String h = headers == null || headers.isEmpty() ? "{}" : headers;
                    JSONObject hj = new JSONObject(h);
                    if (have > 0) hj.put("Range", "bytes=" + have + "-");
                    c = Net.follow("GET", url, hj.toString(), null, 60000);
                    int code = c.getResponseCode();
                    if (code >= 400) throw new Exception("The server answered " + code);
                    if (code == 200) have = 0;
                    long len = c.getContentLength();
                    String cl = c.getHeaderField("Content-Length");
                    if (cl != null) try { len = Long.parseLong(cl); } catch (Exception ignored) { }
                    long total = len > 0 ? len + have : -1;
                    String ct = c.getContentType();
                    if (ct != null && ct.startsWith("text/html")) throw new Exception("This link is a web page, not a video file");
                    InputStream in = c.getInputStream();
                    FileOutputStream fo = new FileOutputStream(part, have > 0);
                    byte[] buf = new byte[65536];
                    int n;
                    long got = have, lastT = 0, lastB = got;
                    while ((n = in.read(buf)) > 0) {
                        if (!RUNNING.containsKey(id)) { fo.close(); in.close(); send(out, id, "paused", got, total, 0, null, null); return; }
                        fo.write(buf, 0, n);
                        got += n;
                        long now = System.currentTimeMillis();
                        if (now - lastT > 700) {
                            long speed = lastT == 0 ? 0 : (got - lastB) * 1000 / Math.max(1, now - lastT);
                            send(out, id, "running", got, total, speed, null, null);
                            lastT = now; lastB = got;
                        }
                    }
                    fo.close();
                    in.close();
                    if (total > 0 && got < total) throw new Exception("The download stopped early");
                    if (fin.exists()) fin.delete();
                    if (!part.renameTo(fin)) throw new Exception("Could not finish the file");
                    send(out, id, "done", got, got, 0, fin.getName(), null);
                } catch (Exception e) {
                    send(out, id, "failed", part.length(), -1, 0, null, String.valueOf(e.getMessage()));
                } finally {
                    RUNNING.remove(id);
                    if (c != null) c.disconnect();
                    hold(ctx, false);
                }
            }
        }, "dl-" + id).start();
    }

    public static void pause(String id) { RUNNING.remove(id); }

    static void send(Emit out, String id, String state, long got, long total, long speed, String file, String err) {
        try {
            JSONObject o = new JSONObject();
            o.put("id", id).put("state", state).put("got", got).put("total", total).put("speed", speed);
            if (file != null) o.put("file", file);
            if (err != null) o.put("error", err);
            out.emit(o.toString());
        } catch (Exception ignored) { }
    }
}
