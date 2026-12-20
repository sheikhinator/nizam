package org.psp2.launcher;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.ppsspp.ppsspp.NativeApp;

import java.io.File;
import java.io.FileInputStream;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The in-game AI helper: a small see-through button over the game that opens a panel to ask or command
 * by voice or text, get help with what's on screen, translate the screen into any language (once or live),
 * save, auto-save, save before bosses, sum up where you are, pick AI controls and find mods.
 * It talks to the PSP engine through NativeApp.sendMessageFromJava("psp2", command).
 */
public final class Psp2Agent {
	public static final String EXTRA_TITLE = "psp2.title";
	public static final String EXTRA_DISC = "psp2.disc";

	private static final int RED = 0xFFE8263A;
	private static final String[] PRESETS = { "Standard", "Racing", "Shooter", "Action", "Fighting", "RPG", "Sports" };
	private static final String[] LANGUAGES = { "English", "Urdu", "Arabic", "Hindi", "Spanish", "French", "German",
			"Portuguese", "Russian", "Turkish", "Indonesian", "Chinese", "Japanese", "Korean", "Italian", "Persian", "Bengali", "Other…" };
	private static final int REQ_MIC = 7710;

	private static Psp2Agent current;

	private final Activity activity;
	private final SharedPreferences prefs;
	private final Handler ui = new Handler(Looper.getMainLooper());
	private final ExecutorService shots = Executors.newSingleThreadExecutor();
	private final float dp;

	private FrameLayout root;
	private View aiButton;
	private LinearLayout panel;
	private TextView output, strip;
	private EditText input;
	private LinearLayout toggles;
	private View focusBeforePanel;
	private SpeechRecognizer speech;

	private String title = "", disc = "";
	private boolean inGame, resumed = true;
	private boolean liveTranslate, busyLive, busyBoss;
	private long lastBossSave;

	private Psp2Agent(Activity a) {
		activity = a;
		prefs = a.getSharedPreferences("psp2", Context.MODE_PRIVATE);
		dp = a.getResources().getDisplayMetrics().density;
	}

	// ------------------------------------------------------------------ hooks from PpssppActivity

	public static void onCreate(Activity a) {
		a.getWindow().getDecorView().post(() -> {
			if (current != null && current.activity == a) return;
			current = new Psp2Agent(a);
			current.build();
			current.setGame(a.getIntent());
			current.watchLifecycle();
		});
	}

	/** True while the AI panel's text box is in use, so typing goes to it and not to the game. */
	public static boolean wantsKeys() {
		return current != null && current.panel != null && current.panel.getVisibility() == View.VISIBLE && current.input.hasFocus();
	}

	public static void onIntent(Activity a, Intent intent) {
		if (current != null && current.activity == a) current.setGame(intent);
	}

	private void watchLifecycle() {
		activity.getApplication().registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
			@Override public void onActivityResumed(Activity a) { if (a == activity) { resumed = true; schedule(); } }
			@Override public void onActivityPaused(Activity a) { if (a == activity) { resumed = false; ui.removeCallbacksAndMessages(null); } }
			@Override public void onActivityDestroyed(Activity a) {
				if (a == activity) {
					ui.removeCallbacksAndMessages(null);
					shots.shutdownNow();
					if (speech != null) speech.destroy();
					a.getApplication().unregisterActivityLifecycleCallbacks(this);
					if (current == Psp2Agent.this) current = null;
				}
			}
			@Override public void onActivityCreated(Activity a, Bundle b) { }
			@Override public void onActivityStarted(Activity a) { }
			@Override public void onActivityStopped(Activity a) { }
			@Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
		});
	}

	private void setGame(Intent intent) {
		inGame = intent != null && intent.getData() != null;
		title = intent != null && intent.getStringExtra(EXTRA_TITLE) != null ? intent.getStringExtra(EXTRA_TITLE) : "";
		disc = intent != null && intent.getStringExtra(EXTRA_DISC) != null ? intent.getStringExtra(EXTRA_DISC) : "";
		liveTranslate = false;
		strip.setVisibility(View.GONE);
		closePanel();
		aiButton.setVisibility(inGame ? View.VISIBLE : View.GONE);
		schedule();
	}

	// ------------------------------------------------------------------ views

	private int px(float v) { return Math.round(v * dp); }

	private void build() {
		root = new FrameLayout(activity);
		activity.addContentView(root, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

		aiButton = new SparkButton(activity);
		FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(px(46), px(46));
		blp.gravity = Gravity.TOP | Gravity.START;
		blp.leftMargin = prefs.getInt("agent_x", -1) >= 0 ? prefs.getInt("agent_x", 0) : px(150);
		blp.topMargin = prefs.getInt("agent_y", -1) >= 0 ? prefs.getInt("agent_y", 0) : px(10);
		root.addView(aiButton, blp);
		aiButton.setAlpha(0.35f);
		aiButton.setOnTouchListener(new View.OnTouchListener() {
			float downX, downY; int startL, startT; boolean moved;
			@Override public boolean onTouch(View v, MotionEvent e) {
				FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) v.getLayoutParams();
				switch (e.getActionMasked()) {
					case MotionEvent.ACTION_DOWN:
						downX = e.getRawX(); downY = e.getRawY(); startL = lp.leftMargin; startT = lp.topMargin; moved = false;
						v.setAlpha(1f);
						return true;
					case MotionEvent.ACTION_MOVE:
						float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
						if (Math.abs(dx) + Math.abs(dy) > px(8)) moved = true;
						if (moved) {
							lp.leftMargin = Math.max(0, Math.min(root.getWidth() - v.getWidth(), startL + (int) dx));
							lp.topMargin = Math.max(0, Math.min(root.getHeight() - v.getHeight(), startT + (int) dy));
							v.setLayoutParams(lp);
						}
						return true;
					case MotionEvent.ACTION_UP:
					case MotionEvent.ACTION_CANCEL:
						v.setAlpha(0.35f);
						if (moved) prefs.edit().putInt("agent_x", lp.leftMargin).putInt("agent_y", lp.topMargin).apply();
						else if (e.getActionMasked() == MotionEvent.ACTION_UP) togglePanel();
						return true;
				}
				return false;
			}
		});

		strip = new TextView(activity);
		strip.setTextColor(Color.WHITE);
		strip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
		strip.setPadding(px(16), px(10), px(16), px(10));
		strip.setBackground(rounded(0xD90D0A14, 14, 0x33FFFFFF));
		strip.setMaxLines(6);
		strip.setVisibility(View.GONE);
		strip.setOnClickListener(v -> { strip.setVisibility(View.GONE); if (liveTranslate) setLive(false); });
		FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		slp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
		slp.topMargin = px(60);
		slp.leftMargin = slp.rightMargin = px(120);
		root.addView(strip, slp);

		buildPanel();
	}

	private void buildPanel() {
		panel = new LinearLayout(activity);
		panel.setOrientation(LinearLayout.VERTICAL);
		panel.setBackground(rounded(0xF20D0A14, 22, 0x40FFFFFF));
		panel.setPadding(px(16), px(14), px(16), px(14));
		panel.setClickable(true);   // Touches on the panel never reach the game.
		FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(px(400), ViewGroup.LayoutParams.MATCH_PARENT);
		plp.gravity = Gravity.END;
		plp.topMargin = plp.bottomMargin = plp.rightMargin = px(10);
		root.addView(panel, plp);
		panel.setVisibility(View.GONE);

		LinearLayout head = new LinearLayout(activity);
		head.setGravity(Gravity.CENTER_VERTICAL);
		TextView t = label("PSP 2.0 AI", 18, true);
		Typeface orbitron = null;
		try { orbitron = Typeface.createFromAsset(activity.getAssets(), "psp2/Orbitron-Bold.ttf"); } catch (Exception ignored) { }
		if (orbitron != null) t.setTypeface(orbitron);
		head.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
		TextView close = chip("Close");
		close.setOnClickListener(v -> closePanel());
		head.addView(close);
		panel.addView(head);

		// Ask box: type or speak.
		LinearLayout ask = new LinearLayout(activity);
		ask.setGravity(Gravity.CENTER_VERTICAL);
		ask.setPadding(0, px(10), 0, px(6));
		input = new EditText(activity);
		input.setHint("Ask or tell me what to change");
		input.setHintTextColor(0x80FFFFFF);
		input.setTextColor(Color.WHITE);
		input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
		input.setSingleLine(true);
		input.setImeOptions(EditorInfo.IME_ACTION_SEND | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN);
		input.setBackground(rounded(0x22FFFFFF, 14, 0));
		input.setPadding(px(12), px(8), px(12), px(8));
		input.setOnEditorActionListener((v, id, ev) -> {
			if (id == EditorInfo.IME_ACTION_SEND || (ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER)) { sendInput(); return true; }
			return false;
		});
		ask.addView(input, new LinearLayout.LayoutParams(0, px(44), 1));
		TextView mic = chip("Mic");
		mic.setOnClickListener(v -> listen());
		ask.addView(mic);
		TextView go = chip("Go");
		go.setBackground(rounded(RED, 14, 0));
		go.setOnClickListener(v -> sendInput());
		ask.addView(go);
		panel.addView(ask);

		output = label("", 14, false);
		output.setTextColor(0xE6FFFFFF);
		output.setPadding(px(4), px(4), px(4), px(8));
		output.setTextIsSelectable(true);

		ScrollView scroll = new ScrollView(activity);
		LinearLayout list = new LinearLayout(activity);
		list.setOrientation(LinearLayout.VERTICAL);
		scroll.addView(list);
		panel.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
		list.addView(output);

		list.addView(row(action("Help me here", this::help), action("Translate screen", this::translateOnce)));
		list.addView(row(action("Save now", () -> { cmd("save"); summarizeAfterSave(); }), action("Load save", () -> cmd("load"))));
		list.addView(row(action("Where am I?", this::whereAmI), action("Find mods", this::findMods)));
		list.addView(row(action("AI controls", this::suggestControls), action("Edit buttons", () -> { closePanel(); cmd("layout"); })));
		list.addView(row(action("Control style", this::pickPreset), action("Language", this::pickLanguage)));
		list.addView(row(action("Remastered on", () -> cmd("remaster on")), action("Remastered off", () -> cmd("remaster off"))));
		toggles = new LinearLayout(activity);
		toggles.setOrientation(LinearLayout.VERTICAL);
		list.addView(toggles);
		refreshToggles();
	}

	private void refreshToggles() {
		toggles.removeAllViews();
		toggles.addView(row(action("Live translate: " + (liveTranslate ? "on" : "off"), () -> setLive(!liveTranslate)),
				action("Auto-save: " + (prefs.getBoolean("autosave", true) ? "on" : "off"), () -> setPref("autosave", !prefs.getBoolean("autosave", true)))));
		toggles.addView(row(action("Save before bosses: " + (prefs.getBoolean("bossguard", false) ? "on" : "off"),
				() -> setPref("bossguard", !prefs.getBoolean("bossguard", false))), null));
	}

	private void setPref(String k, boolean v) {
		prefs.edit().putBoolean(k, v).apply();
		refreshToggles();
		schedule();
	}

	private void setLive(boolean on) {
		liveTranslate = on;
		if (!on) strip.setVisibility(View.GONE);
		refreshToggles();
		schedule();
	}

	private LinearLayout row(View a, View b) {
		LinearLayout r = new LinearLayout(activity);
		r.setPadding(0, px(4), 0, px(4));
		r.addView(a, new LinearLayout.LayoutParams(0, px(48), 1));
		View spacer = new View(activity);
		r.addView(spacer, new LinearLayout.LayoutParams(px(8), 1));
		if (b != null) r.addView(b, new LinearLayout.LayoutParams(0, px(48), 1));
		else r.addView(new View(activity), new LinearLayout.LayoutParams(0, px(48), 1));
		return r;
	}

	private TextView action(String text, Runnable r) {
		TextView v = label(text, 14, true);
		v.setGravity(Gravity.CENTER);
		v.setBackground(rounded(0x1FFFFFFF, 14, 0x30FFFFFF));
		v.setOnClickListener(x -> r.run());
		return v;
	}

	private TextView chip(String text) {
		TextView v = label(text, 14, true);
		v.setGravity(Gravity.CENTER);
		v.setPadding(px(14), px(10), px(14), px(10));
		v.setBackground(rounded(0x26FFFFFF, 14, 0));
		LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(44));
		lp.leftMargin = px(6);
		v.setLayoutParams(lp);
		return v;
	}

	private TextView label(String text, int sp, boolean bold) {
		TextView v = new TextView(activity);
		v.setText(text);
		v.setTextColor(Color.WHITE);
		v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
		if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
		return v;
	}

	private GradientDrawable rounded(int fill, float radiusDp, int strokeColor) {
		GradientDrawable g = new GradientDrawable();
		g.setColor(fill);
		g.setCornerRadius(radiusDp * dp);
		if (strokeColor != 0) g.setStroke(Math.max(1, px(1)), strokeColor);
		return g;
	}

	private void togglePanel() {
		if (panel.getVisibility() == View.VISIBLE) closePanel();
		else openPanel();
	}

	private void openPanel() {
		focusBeforePanel = activity.getCurrentFocus();
		panel.setVisibility(View.VISIBLE);
		if (!AiClient.hasKeys(activity)) {
			show("Add a Groq, Gemini or OpenRouter key in PSP 2.0 > AI to use the AI features. Saving and controls work without one.");
		}
	}

	private void closePanel() {
		if (panel == null || panel.getVisibility() != View.VISIBLE) return;
		InputMethodManager imm = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
		if (imm != null) imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
		input.clearFocus();
		panel.setVisibility(View.GONE);
		// Give keys and gamepad input back to the game.
		if (focusBeforePanel != null) focusBeforePanel.requestFocus();
	}

	private void show(String text) {
		output.setText(text);
	}

	// ------------------------------------------------------------------ engine bridge

	private static final String[] NATIVE = { "save", "load", "autosave", "res", "remaster", "ff", "fps", "touch", "opacity", "tilt", "preset", "layout", "pause", "osd" };

	private void cmd(String command) {
		String verb = command.split(" ")[0];
		for (String n : NATIVE) {
			if (n.equals(verb)) {
				try { NativeApp.sendMessageFromJava("psp2", command); } catch (Throwable ignored) { }
				return;
			}
		}
	}

	private interface ShotCallback { void done(byte[] jpeg); }

	/** A screenshot of the game, taken by the engine. Null if none came within 3 seconds. */
	private void screenshot(ShotCallback cb) {
		final File f = new File(activity.getCacheDir(), "psp2_shot_" + System.nanoTime() + ".jpg");
		try { NativeApp.sendMessageFromJava("psp2", "shot " + f.getAbsolutePath()); } catch (Throwable ignored) { }
		try {
			shots.execute(() -> {
				byte[] data = null;
				for (int i = 0; i < 30 && data == null; i++) {
					try { Thread.sleep(100); } catch (InterruptedException e) { return; }
					if (f.exists() && f.length() > 0) {
						try (FileInputStream in = new FileInputStream(f)) {
							byte[] b = new byte[(int) f.length()];
							int off = 0, n;
							while (off < b.length && (n = in.read(b, off, b.length - off)) > 0) off += n;
							data = b;
						} catch (Exception ignored) { }
						//noinspection ResultOfMethodCallIgnored
						f.delete();
					}
				}
				final byte[] out = data;
				ui.post(() -> cb.done(out));
			});
		} catch (Exception ignored) {
			cb.done(null);
		}
	}

	private String gameName() { return title.isEmpty() ? "this PSP game" : title; }

	private String language() { return prefs.getString("language", "English"); }

	// ------------------------------------------------------------------ features

	private void help() {
		show("Looking at your screen…");
		screenshot(jpeg -> AiClient.ask(activity, null,
				"I'm playing " + gameName() + " on PSP and I'm stuck. Look at this screen and tell me in up to 3 short steps what to do next. Answer in " + language() + ".",
				jpeg, (a, e) -> show(a != null ? a : e)));
	}

	private static final String TRANSLATE = "Translate every piece of readable text on this game screen into %s. "
			+ "Keep the order, one line per text box, translation only. If there's no text, or it's already in %s, answer exactly NONE.";

	private void translateOnce() {
		show("Translating…");
		screenshot(jpeg -> AiClient.ask(activity, null, String.format(Locale.US, TRANSLATE, language(), language()), jpeg, (a, e) -> {
			if (a == null) { show(e); return; }
			if (a.trim().equals("NONE")) { show("No text to translate on this screen."); return; }
			show(a.trim());
			showStrip(a.trim());
		}));
	}

	private void showStrip(String text) {
		strip.setText(text);
		strip.setVisibility(View.VISIBLE);
	}

	private void whereAmI() {
		show("Looking…");
		String last = prefs.getString("summary_" + disc, "");
		screenshot(jpeg -> AiClient.ask(activity, null,
				"I'm playing " + gameName() + ". From this screen" + (last.isEmpty() ? "" : " and my last note (\"" + last + "\")")
						+ ", sum up in 2-3 sentences where I am and what I was doing, so I can pick up again. Answer in " + language() + ".",
				jpeg, (a, e) -> show(a != null ? a : e)));
	}

	private void summarizeAfterSave() {
		if (disc.isEmpty() || !AiClient.hasKeys(activity)) return;
		ui.postDelayed(() -> screenshot(jpeg -> {
			if (jpeg == null) return;
			AiClient.ask(activity, null, "In one short sentence (under 15 words), note where the player is and what they're doing in "
					+ gameName() + ", as a reminder for next time.", jpeg, (a, e) -> {
				if (a == null) return;
				String note = a.trim().replace('\n', ' ');
				if (note.length() > 140) note = note.substring(0, 140);
				String when = DateFormat.getDateInstance(DateFormat.SHORT).format(new Date());
				prefs.edit().putString("summary_" + disc, note + " (" + when + ")").apply();
			});
		}), 1500);
	}

	private void findMods() {
		show("Looking for mods…");
		AiClient.ask(activity, null, "For the PSP game " + gameName() + (disc.isEmpty() ? "" : " (" + disc + ")")
				+ ", list the best-known texture packs, HD or translation patches and cheats that work in the PPSSPP emulator. "
				+ "One line each: name, what it does, and where players usually share it. Under 120 words. Answer in " + language() + ".",
				null, (a, e) -> show(a != null ? a.trim() + "\n\nInstall a texture pack or patch ZIP from PSP 2.0 > Mods. Cheats: pause the game > Cheats." : e));
	}

	private void suggestControls() {
		show("Working out the best controls…");
		screenshot(jpeg -> AiClient.ask(activity, null, "Pick the best on-screen control layout for the PSP game " + gameName()
				+ " from this list: Standard, Racing, Shooter, Action, Fighting, RPG, Sports. Answer with the one word only.", jpeg, (a, e) -> {
			if (a == null) { show(e); return; }
			for (String p : PRESETS) {
				if (a.toLowerCase(Locale.US).contains(p.toLowerCase(Locale.US))) {
					cmd("preset " + p);
					show(p + " controls set for this game. Tap Edit buttons to move or resize any of them.");
					return;
				}
			}
			show("The AI didn't pick a style. Try Control style to choose one yourself.");
		}));
	}

	private void pickPreset() {
		new AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
				.setTitle("Control style for this game")
				.setItems(PRESETS, (d, w) -> { cmd("preset " + PRESETS[w]); show(PRESETS[w] + " controls set. Tap Edit buttons to fine-tune them."); })
				.show();
	}

	private void pickLanguage() {
		new AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
				.setTitle("Translate and answer in")
				.setItems(LANGUAGES, (d, w) -> {
					if (w == LANGUAGES.length - 1) {
						EditText f = new EditText(activity);
						f.setHint("Any language");
						new AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
								.setTitle("Language").setView(f)
								.setPositiveButton("OK", (d2, w2) -> setLanguage(f.getText().toString().trim()))
								.setNegativeButton("Cancel", null).show();
					} else {
						setLanguage(LANGUAGES[w]);
					}
				}).show();
	}

	private void setLanguage(String lang) {
		if (lang.isEmpty()) return;
		prefs.edit().putString("language", lang).apply();
		show("Language: " + lang);
	}

	// ------------------------------------------------------------------ timers: auto-save, bosses, live translation

	private final Runnable autoSaveTick = new Runnable() {
		@Override public void run() {
			if (inGame && resumed && prefs.getBoolean("autosave", true)) cmd("autosave");
			ui.postDelayed(this, 5 * 60 * 1000);
		}
	};

	private final Runnable bossTick = new Runnable() {
		@Override public void run() {
			if (inGame && resumed && prefs.getBoolean("bossguard", false) && !busyBoss && AiClient.hasKeys(activity)
					&& System.currentTimeMillis() - lastBossSave > 3 * 60 * 1000) {
				busyBoss = true;
				screenshot(jpeg -> {
					if (jpeg == null) { busyBoss = false; return; }
					AiClient.ask(activity, null, "Answer only YES or NO. Does this PSP game screen show a boss fight about to start: "
							+ "a boss intro, a big enemy name or health bar appearing, or a boss arena door?", jpeg, (a, e) -> {
						busyBoss = false;
						if (a != null && a.trim().toUpperCase(Locale.US).startsWith("YES")) {
							lastBossSave = System.currentTimeMillis();
							cmd("autosave");
							cmd("osd PSP 2.0: boss ahead, auto-saved. Load it from the AI panel if things go wrong.");
						}
					});
				});
			}
			ui.postDelayed(this, 45 * 1000);
		}
	};

	private final Runnable liveTick = new Runnable() {
		@Override public void run() {
			if (inGame && resumed && liveTranslate && !busyLive) {
				busyLive = true;
				screenshot(jpeg -> {
					if (jpeg == null) { busyLive = false; return; }
					AiClient.ask(activity, null, String.format(Locale.US, TRANSLATE, language(), language()), jpeg, (a, e) -> {
						busyLive = false;
						if (!liveTranslate) return;
						if (a == null || a.trim().equals("NONE")) strip.setVisibility(View.GONE);
						else showStrip(a.trim());
					});
				});
			}
			if (liveTranslate) ui.postDelayed(this, 5000);
		}
	};

	private void schedule() {
		ui.removeCallbacks(autoSaveTick);
		ui.removeCallbacks(bossTick);
		ui.removeCallbacks(liveTick);
		if (!inGame || !resumed) return;
		ui.postDelayed(autoSaveTick, 5 * 60 * 1000);
		ui.postDelayed(bossTick, 45 * 1000);
		if (liveTranslate) ui.postDelayed(liveTick, 500);
	}

	// ------------------------------------------------------------------ ask and command

	private void sendInput() {
		String text = input.getText().toString().trim();
		if (text.isEmpty()) return;
		input.setText("");
		handle(text);
	}

	private void handle(String text) {
		if (runLocal(text)) return;
		show("Thinking…");
		String system = "You control PSP 2.0, a PSP console on an Android phone. The player is playing " + gameName()
				+ ". Turn the player's message into commands. Reply with JSON only: {\"commands\":[...],\"reply\":\"one short sentence\"}. "
				+ "Commands: save, load, res N (1-10; 8 is 4K, 4 is 1080p, lower is faster), remaster on|off, ff on|off (fast forward), "
				+ "fps on|off, touch on|off (on-screen buttons), opacity N (0-100), tilt on|off (tilt to steer), "
				+ "preset Standard|Racing|Shooter|Action|Fighting|RPG|Sports, layout (open the button editor), pause, "
				+ "translate, help, summary, livetranslate on|off, autosave on|off, bossguard on|off, language NAME, mods. "
				+ "If the message is a question about the game, answer it in reply with no commands. Reply in " + language() + ".";
		AiClient.ask(activity, system, text, null, (a, e) -> {
			if (a == null) { show(e); return; }
			try {
				int s = a.indexOf('{'), en = a.lastIndexOf('}');
				JSONObject o = new JSONObject(a.substring(s, en + 1));
				JSONArray cmds = o.optJSONArray("commands");
				if (cmds != null) for (int i = 0; i < cmds.length(); i++) runAgentCommand(cmds.optString(i));
				show(o.optString("reply", "Done."));
			} catch (Exception ex) {
				show(a.trim());
			}
		});
	}

	/** Common requests work instantly, without AI. */
	private boolean runLocal(String text) {
		String t = text.toLowerCase(Locale.US);
		boolean off = t.contains(" off") || t.contains("disable") || t.contains("turn off") || t.contains("stop") || t.contains("hide");
		if (t.matches("^(save|save now|save game|quick save)\\W*$")) { cmd("save"); summarizeAfterSave(); show("Saved."); return true; }
		if (t.matches("^(load|load save|load game|quick load)\\W*$")) { cmd("load"); show("Loading your save."); return true; }
		if (t.contains("4k")) { cmd("res 8"); show("Rendering in 4K."); return true; }
		if (t.contains("remaster")) { cmd(off ? "remaster off" : "remaster on"); show(off ? "Remastered look off." : "Remastered look on."); return true; }
		if (t.contains("fast forward")) { cmd(off ? "ff off" : "ff on"); show(off ? "Normal speed." : "Fast forward on."); return true; }
		if (t.matches(".*\\bfps\\b.*")) { cmd(off ? "fps off" : "fps on"); show(off ? "FPS counter off." : "FPS counter on."); return true; }
		if (t.contains("live translat")) { setLive(!off); show(off ? "Live translation off." : "Live translation on. Tap the text to stop it."); return true; }
		if (t.startsWith("translate")) { translateOnce(); return true; }
		if (t.equals("help") || t.contains("i'm stuck") || t.contains("im stuck")) { help(); return true; }
		return false;
	}

	private void runAgentCommand(String c) {
		if (c == null || c.isEmpty()) return;
		String[] p = c.trim().split(" ", 2);
		String arg = p.length > 1 ? p[1].trim() : "";
		switch (p[0]) {
			case "translate": translateOnce(); break;
			case "help": help(); break;
			case "summary": whereAmI(); break;
			case "mods": findMods(); break;
			case "livetranslate": setLive(arg.equals("on")); break;
			case "autosave": setPref("autosave", arg.equals("on")); break;
			case "bossguard": setPref("bossguard", arg.equals("on")); break;
			case "language": setLanguage(arg); break;
			case "layout": closePanel(); cmd("layout"); break;
			case "save": cmd("save"); summarizeAfterSave(); break;
			default: cmd(c.trim()); break;
		}
	}

	// ------------------------------------------------------------------ voice

	private void listen() {
		if (!SpeechRecognizer.isRecognitionAvailable(activity)) { show("Voice input isn't available on this phone."); return; }
		if (Build.VERSION.SDK_INT >= 23 && activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
			activity.requestPermissions(new String[] { Manifest.permission.RECORD_AUDIO }, REQ_MIC);
			show("Allow the microphone, then tap Mic again.");
			return;
		}
		if (speech == null) {
			speech = SpeechRecognizer.createSpeechRecognizer(activity);
			speech.setRecognitionListener(new RecognitionListener() {
				@Override public void onResults(Bundle results) {
					ArrayList<String> r = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
					if (r != null && !r.isEmpty()) { input.setText(r.get(0)); handle(r.get(0)); }
				}
				@Override public void onError(int error) { show("I didn't catch that. Tap Mic and try again."); }
				@Override public void onReadyForSpeech(Bundle params) { show("Listening…"); }
				@Override public void onBeginningOfSpeech() { }
				@Override public void onRmsChanged(float rmsdB) { }
				@Override public void onBufferReceived(byte[] buffer) { }
				@Override public void onEndOfSpeech() { }
				@Override public void onPartialResults(Bundle partialResults) { }
				@Override public void onEvent(int eventType, Bundle params) { }
			});
		}
		Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
		i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
		speech.startListening(i);
	}

	// ------------------------------------------------------------------ the floating button

	private static final class SparkButton extends View {
		private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG);
		private final Path star = new Path();

		SparkButton(Context c) {
			super(c);
			fill.setColor(0xB30D0A14);
			line.setColor(Color.WHITE);
			line.setStyle(Paint.Style.STROKE);
			line.setStrokeJoin(Paint.Join.ROUND);
		}

		@Override protected void onDraw(Canvas c) {
			float w = getWidth(), h = getHeight(), r = Math.min(w, h) / 2f;
			c.drawCircle(w / 2, h / 2, r - 1, fill);
			line.setStrokeWidth(r * 0.08f);
			line.setColor(RED);
			c.drawCircle(w / 2, h / 2, r - r * 0.08f, line);
			line.setColor(Color.WHITE);
			float s = r * 0.5f, cx = w / 2, cy = h / 2;
			star.reset();
			star.moveTo(cx, cy - s);
			star.lineTo(cx + s * 0.25f, cy - s * 0.25f);
			star.lineTo(cx + s, cy);
			star.lineTo(cx + s * 0.25f, cy + s * 0.25f);
			star.lineTo(cx, cy + s);
			star.lineTo(cx - s * 0.25f, cy + s * 0.25f);
			star.lineTo(cx - s, cy);
			star.lineTo(cx - s * 0.25f, cy - s * 0.25f);
			star.close();
			c.drawPath(star, line);
		}
	}

	@SuppressWarnings("unused")
	private static boolean empty(String s) { return TextUtils.isEmpty(s); }
}
