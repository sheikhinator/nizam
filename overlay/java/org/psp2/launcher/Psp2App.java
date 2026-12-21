package org.psp2.launcher;

import android.app.Application;
import android.content.ComponentCallbacks2;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * PSP 2.0's application. PSP mode and the launcher run in the main process; Vita, PS2 and PS3
 * modes each run in a process of their own (:vita, :ps2, :ps3). In an engine's process this starts
 * that engine the way its own app would have started it.
 */
public class Psp2App extends Application {
	private static final String TAG = "PSP2";

	/** One line of assets/psp2/engines.txt: id|process|launcher activity|application class. */
	static final class Engine {
		final String id, process, launcher, appClass;
		Engine(String id, String process, String launcher, String appClass) {
			this.id = id; this.process = process; this.launcher = launcher; this.appClass = appClass;
		}
	}

	private Application engineApp;

	static List<Engine> engines(Context c) {
		List<Engine> out = new ArrayList<>();
		try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getAssets().open("psp2/engines.txt"), "UTF-8"))) {
			String line;
			while ((line = r.readLine()) != null) {
				String[] p = line.trim().split("\\|", -1);
				if (p.length >= 4 && !p[0].isEmpty()) out.add(new Engine(p[0], p[1], p[2], p[3]));
			}
		} catch (Exception e) {
			Log.w(TAG, "no engine table", e);
		}
		return out;
	}

	static Engine engine(Context c, String id) {
		for (Engine e : engines(c)) if (e.id.equals(id)) return e;
		return null;
	}

	@Override
	public void onCreate() {
		super.onCreate();
		String proc = Application.getProcessName();
		String pkg = getPackageName();
		if (proc == null || !proc.startsWith(pkg + ":")) return;
		String suffix = proc.substring(pkg.length());
		for (Engine e : engines(this)) {
			if (suffix.startsWith(e.process)) {
				bootEngine(e);
				return;
			}
		}
	}

	private void bootEngine(Engine e) {
		Log.i(TAG, "starting " + e.id + " mode");
		firstRunDefaults(e.id);
		// androidx.startup normally runs only in the main process; engines need it too (WorkManager).
		try {
			Class<?> ai = Class.forName("androidx.startup.AppInitializer");
			Object inst = ai.getMethod("getInstance", Context.class).invoke(null, this);
			Method m;
			try {
				m = ai.getDeclaredMethod("discoverAndInitialize", Class.class);
				m.setAccessible(true);
				m.invoke(inst, Class.forName("androidx.startup.InitializationProvider"));
			} catch (NoSuchMethodException none) {
				m = ai.getDeclaredMethod("discoverAndInitialize");
				m.setAccessible(true);
				m.invoke(inst);
			}
		} catch (Throwable t) {
			Log.w(TAG, "startup initializers", t);
		}
		if (e.appClass == null || e.appClass.isEmpty()) return;
		try {
			Application app = (Application) Class.forName(e.appClass).getDeclaredConstructor().newInstance();
			Method attach = ContextWrapper.class.getDeclaredMethod("attachBaseContext", Context.class);
			attach.setAccessible(true);
			attach.invoke(app, getBaseContext());
			engineApp = app;
			// Coil looks for its image loader on the application; hand it the engine's.
			try {
				Class<?> factory = Class.forName("coil.ImageLoaderFactory");
				if (factory.isInstance(app)) {
					Class.forName("coil.Coil").getMethod("setImageLoader", factory).invoke(null, app);
				}
			} catch (ClassNotFoundException ignored) {
			} catch (Throwable t) {
				Log.w(TAG, "coil", t);
			}
			app.onCreate();
		} catch (Throwable t) {
			Log.e(TAG, "couldn't start " + e.appClass, t);
		}
	}

	/** PSP 2.0's starting settings for each engine, written once and then left to the player. */
	private void firstRunDefaults(String id) {
		SharedPreferences mark = getSharedPreferences("psp2_engines", MODE_PRIVATE);
		if (mark.getBoolean("defaults_" + id, false)) return;
		if ("ps2".equals(id)) {
			// Tuned for a Mali GPU: Vulkan, 2x resolution (about 1080p), widescreen patches on.
			getSharedPreferences("app_prefs", MODE_PRIVATE).edit()
					.putInt("renderer", 14)
					.putFloat("upscale_multiplier", 2.0f)
					.putBoolean("widescreen_patches", true)
					.putBoolean("no_interlacing_patches", true)
					.putBoolean("async_texture_loading", true)
					.putBoolean("psp2_remastered", true)
					.putBoolean("psp2_touch_layer", true)
					.commit();
		} else if ("ps3".equals(id)) {
			// Half-screen invisible sticks, slim shoulders, touch controls hide when a controller is used.
			getSharedPreferences("ARMSX2", MODE_PRIVATE).edit()
					.putBoolean("touch.fullHalfSticks", true)
					.putBoolean("touch.floatingStick", true)
					.putBoolean("touch.tightShoulders", true)
					.putInt("touch.visibilityMode", 11)
					.commit();
		}
		mark.edit().putBoolean("defaults_" + id, true).commit();
	}

	@Override
	public void onConfigurationChanged(Configuration c) {
		super.onConfigurationChanged(c);
		if (engineApp != null) engineApp.onConfigurationChanged(c);
	}

	@Override
	public void onLowMemory() {
		super.onLowMemory();
		if (engineApp != null) engineApp.onLowMemory();
	}

	@Override
	public void onTrimMemory(int level) {
		super.onTrimMemory(level);
		if (engineApp != null && level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE) engineApp.onTrimMemory(level);
	}
}
