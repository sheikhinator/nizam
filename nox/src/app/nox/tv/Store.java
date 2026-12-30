package app.nox.tv;

import android.content.Context;

import java.io.File;

/** App-private folders. Nothing here is visible to the phone's gallery or other apps. */
public class Store {
    public static File dlDir(Context c) { File d = new File(c.getFilesDir(), "downloads"); d.mkdirs(); return d; }
    public static File posterDir(Context c) { File d = new File(c.getFilesDir(), "posters"); d.mkdirs(); return d; }
    public static File tmpDir(Context c) { File d = new File(c.getFilesDir(), "work"); d.mkdirs(); return d; }

    public static String safe(String n) {
        if (n == null) return "x";
        String s = n.replaceAll("[^A-Za-z0-9._-]", "_");
        if (s.length() > 120) s = s.substring(0, 120);
        if (s.isEmpty() || s.startsWith(".")) s = "x" + s;
        return s;
    }
}
