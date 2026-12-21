package org.psp2.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Display;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.ppsspp.ppsspp.PpssppActivity;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The PSP 2.0 home screen. Games and system screens open in the PSP engine (PpssppActivity). */
public class LauncherActivity extends Activity implements XmbView.Host {
	private static final int REQ_FOLDER = 1;
	private static final int REQ_MOD = 2;
	private static final String RELEASES = "https://github.com/sheikhinator/nizam/releases";
	private static final String PREF_TREE = "games_tree";

	private final List<Category> categories = new ArrayList<>();
	private final ExecutorService worker = Executors.newSingleThreadExecutor();
	private final Handler ui = new Handler(Looper.getMainLooper());
	private SharedPreferences prefs;
	private SecretStore secrets;
	private XmbView view;
	private List<Game> games = new ArrayList<>();
	private List<Game> vitaGames = new ArrayList<>();
	private List<Game> ps2Games = new ArrayList<>();
	private List<Game> ps3Games = new ArrayList<>();
	private boolean scanning;
	private int battery = -1;
	private long batteryReadAt;

	@Override
	protected void onCreate(Bundle savedInstanceState) {
		super.onCreate(savedInstanceState);
		prefs = getSharedPreferences("psp2", MODE_PRIVATE);
		secrets = new SecretStore(this);
		useHighestRefreshRate();

		Typeface display = null;
		try { display = Typeface.createFromAsset(getAssets(), "psp2/Orbitron-Bold.ttf"); } catch (Exception ignored) { }
		view = new XmbView(this, this, display);
		setContentView(view);
		view.requestFocus();
		buildCategories();
		view.selectCategory(1);
		rescan();
	}

	@Override
	protected void onResume() {
		super.onResume();
		immersive();
		// Pick up the AI save notes written during play ("Last time: ...").
		for (Game g : games) g.lastNote = prefs.getString("summary_" + g.discId, "");
		if (view != null) view.invalidate();
		askPs3Result();
	}

	@Override
	public void onWindowFocusChanged(boolean hasFocus) {
		super.onWindowFocusChanged(hasFocus);
		if (hasFocus) immersive();
	}

	@Override
	public void onBackPressed() {
		moveTaskToBack(true);   // Like a console: the home screen stays where it was.
	}

	@Override
	protected void onDestroy() {
		worker.shutdownNow();
		super.onDestroy();
	}

	private void immersive() {
		Window w = getWindow();
		w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
		if (Build.VERSION.SDK_INT >= 28) {
			w.getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
		}
		w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
				| View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
				| View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
	}

	/** Ask for the screen's fastest mode (144 Hz on the GT 50 Pro) for the home screen. */
	private void useHighestRefreshRate() {
		if (Build.VERSION.SDK_INT < 23) return;
		try {
			Display disp = getWindowManager().getDefaultDisplay();
			Display.Mode cur = disp.getMode(), best = cur;
			for (Display.Mode m : disp.getSupportedModes()) {
				if (m.getPhysicalWidth() == cur.getPhysicalWidth() && m.getPhysicalHeight() == cur.getPhysicalHeight()
						&& m.getRefreshRate() > best.getRefreshRate()) best = m;
			}
			WindowManager.LayoutParams lp = getWindow().getAttributes();
			lp.preferredDisplayModeId = best.getModeId();
			getWindow().setAttributes(lp);
		} catch (Exception ignored) { }
	}

	// ------------------------------------------------------------------ menu

	private void buildCategories() {
		categories.clear();

		Category settings = new Category("Settings", Icons.SETTINGS);
		settings.items.add(new Item("Graphics, sound and system", "Resolution, Remastered look, audio, speed", Icons.SETTINGS,
				() -> openEngine("--start-screen=gamesettings")));
		settings.items.add(new Item("Controls and shoulder triggers", "Map buttons, triggers and touch controls", Icons.CONTROLS,
				() -> openEngine("--start-screen=controls")));
		settings.items.add(new Item("Trigger test", "See where the shoulder triggers touch the screen", Icons.TOUCH,
				() -> openEngine("--start-screen=touchscreentest")));
		settings.items.add(new Item("Memory Stick folder", "Where saves, firmware and settings are kept", Icons.MEMSTICK,
				() -> openEngine("--start-screen=memstick")));
		settings.items.add(new Item("Games folder", "", Icons.FOLDER, this::pickFolder));
		settings.items.add(new Item("Edit touch buttons", "Move, resize and fade every on-screen button", Icons.TOUCH,
				() -> openEngine("--start-screen=touchlayout")));
		settings.items.add(new Item("Default control style", "Big buttons tuned for racing, action, shooters and more", Icons.CONTROLS,
				this::pickDefaultStyle));
		categories.add(settings);

		Category game = new Category("Game", Icons.GAME);
		categories.add(game);

		categories.add(new Category("Vita", Icons.VITA));
		categories.add(new Category("PS2", Icons.PS2));
		categories.add(new Category("PS3", Icons.PS3));

		Category mods = new Category("Mods", Icons.MODS);
		mods.items.add(new Item("Install a mod or texture pack", "Pick a ZIP: texture packs, patches, saves and plugins", Icons.MODS,
				this::pickMod));
		mods.items.add(new Item("Find mods with AI", "Texture packs, patches and cheats for one of your games", Icons.AI,
				this::findModsWithAi));
		mods.items.add(new Item("Cheats", "In a game, open the pause menu and choose Cheats", Icons.INFO,
				() -> info("Cheats", "Start a game, press the pause button and choose Cheats. Turn any cheat on or off there, or ask the AI button in the game to find one.")));
		mods.items.add(new Item("Texture packs folder", "Memory Stick > PSP > TEXTURES > the game's ID", Icons.MEMSTICK,
				() -> openEngine("--start-screen=memstick")));
		mods.items.add(new Item("PS2 texture packs and patches", "In PS2 mode: Settings > graphics, and the game's options", Icons.PS2,
				() -> info("PS2 mods", "PS2 mode reads replacement textures and game patches. Open PS2 mode, open its menu, and use the graphics and per-game settings. Widescreen and no-interlace patches are already on for every game.", () -> openMode("ps2"), "Open PS2 mode")));
		mods.items.add(new Item("PS3 patches", "In PS3 test mode: each game's settings", Icons.PS3,
				() -> info("PS3 patches", "PS3 test mode has its own patch and settings screen for each game. Open PS3 test mode and long-press a game.", () -> openMode("ps3"), "Open PS3 test mode")));
		categories.add(mods);

		Category network = new Category("Network", Icons.NETWORK);
		network.items.add(new Item("Online play", "Ad hoc multiplayer over the internet, with server relay", Icons.NETWORK,
				() -> openEngine("--start-screen=gamesettings")));
		categories.add(network);

		Category ai = new Category("AI", Icons.AI);
		ai.items.add(new Item("AI keys", "Groq, Gemini and OpenRouter", Icons.AI, this::editAiKeys));
		ai.items.add(new Item("Check AI providers", "Finds the fastest working one", Icons.REFRESH, this::checkAi));
		categories.add(ai);

		Category system = new Category("System", Icons.SYSTEM);
		system.items.add(new Item("PSP system menu", "The real PSP menu (XMB), from your firmware", Icons.SYSTEM,
				() -> openEngine("--xmb")));
		system.items.add(new Item("Install PSP firmware", "Add Sony's official 6.61 update file", Icons.FIRMWARE,
				() -> openEngine("--start-screen=firmware")));
		system.items.add(new Item("About PSP 2.0", "Version, licences and source", Icons.INFO, this::about));
		categories.add(system);

		refreshGameItems();
		refreshVitaItems();
		refreshPs2Items();
		refreshPs3Items();
		refreshFolderItem();
	}

	// ------------------------------------------------------------------ Vita, PS2 and PS3 modes (built in)

	/** The launch intent of a built-in engine (vita, ps2, ps3), or null if this build doesn't have it. */
	private Intent modeIntent(String id) {
		Psp2App.Engine e = Psp2App.engine(this, id);
		if (e == null || e.launcher == null || e.launcher.isEmpty()) return null;
		Intent i = new Intent();
		i.setClassName(this, e.launcher);
		return i;
	}

	private void openMode(String id) {
		Intent i = modeIntent(id);
		if (i == null) { Toast.makeText(this, "This mode isn't in this build", Toast.LENGTH_LONG).show(); return; }
		startEngine(i);
	}

	/** Open a game in PS2 or PS3 mode: both engines take the file straight from the launcher. */
	private void launchIn(String id, Game g) {
		Intent i = modeIntent(id);
		if (i == null) { Toast.makeText(this, "This mode isn't in this build", Toast.LENGTH_LONG).show(); return; }
		i.setAction(Intent.ACTION_VIEW);
		i.setData(g.uri);
		i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
		startEngine(i);
	}

	private void refreshVitaItems() {
		Category vita = categories.get(2);
		vita.items.clear();
		vita.items.add(new Item("Open Vita mode", "Vita games, firmware and settings", Icons.VITA, () -> openMode("vita")));
		for (Game g : vitaGames) vita.items.add(new Item(g, () -> {
			Toast.makeText(this, "In Vita mode, choose Install .vpk and pick " + g.fileName, Toast.LENGTH_LONG).show();
			openMode("vita");
		}));
		vita.items.add(new Item("First-time setup", "Vita mode downloads the official Vita firmware for you", Icons.FIRMWARE,
				() -> info("Vita mode setup", "Open Vita mode. On first start it asks for a folder and offers to download the official PS Vita firmware and font package. Then install games from its menu: Install .vpk, or Install firmware/pkg + zRIF for dumped games.")));
	}

	private void refreshPs2Items() {
		Category ps2 = categories.get(3);
		ps2.items.clear();
		ps2.items.add(new Item("Open PS2 mode", "PS2 games, BIOS and settings", Icons.PS2, () -> openMode("ps2")));
		for (Game g : ps2Games) ps2.items.add(new Item(g, () -> launchIn("ps2", g)));
		if (ps2Games.isEmpty()) {
			ps2.items.add(new Item(scanning ? "Looking for games…" : "No PS2 games found yet",
					"Put ISO, CHD, CSO or BIN files in your games folder", Icons.PS2, this::rescan));
		}
		ps2.items.add(new Item("Add your PS2 BIOS", "Needed once: a BIOS file dumped from your own PS2", Icons.FIRMWARE,
				() -> info("PS2 BIOS", "PS2 mode needs a BIOS file from your own PS2 console (for example SCPH-70012.bin). Open PS2 mode; on first start it asks for the BIOS. Choose the file and it's kept inside the app. No BIOS is included with PSP 2.0.",
						() -> openMode("ps2"), "Open PS2 mode")));
		ps2.items.add(new Item("Graphics", "Vulkan, 2x resolution, widescreen, Remastered colour", Icons.SETTINGS,
				() -> info("PS2 graphics", "PS2 mode starts with settings tuned for the GT 50 Pro's Mali GPU: Vulkan renderer, 2x resolution (about 720p-900p), widescreen and no-interlace patches on, and the same Remastered colour and contrast boost as PSP mode. Heavy games may run better at 1x: change it in PS2 mode's settings.",
						() -> openMode("ps2"), "Open PS2 mode")));
		ps2.items.add(new Item("Controls", "Controller auto-detected; touch fades out", Icons.CONTROLS,
				() -> info("PS2 controls", "Connect an Xbox, PlayStation or other Bluetooth controller and PS2 mode uses it right away; the touch buttons disappear.\n\nOn touch: the left and right edges are L2 and R2, so map the GT 50 Pro's shoulder triggers to those spots. L1 and R1 are slim zones near the top corners. Touch anywhere on the left or right half of the screen to get a floating stick. The face buttons and D-pad stay on screen and fade when you're not touching them. PS2 mode's own button editor and per-game settings are in its menu.")));
	}

	private void refreshPs3Items() {
		Category ps3 = categories.get(4);
		ps3.items.clear();
		ps3.items.add(new Item("Open PS3 test mode", "Experimental: many games won't start on this phone", Icons.PS3, () -> openMode("ps3")));
		for (Game g : ps3Games) ps3.items.add(new Item(g, () -> testPs3(g)));
		if (ps3Games.isEmpty()) {
			ps3.items.add(new Item(scanning ? "Looking for games…" : "No PS3 games found yet",
					"Put PS3 ISO files in your games folder, or add game folders in PS3 test mode", Icons.PS3, this::rescan));
		}
		ps3.items.add(new Item("Install PS3 firmware", "Needed once: Sony's official PS3UPDAT.PUP", Icons.FIRMWARE,
				() -> info("PS3 firmware", "PS3 test mode needs Sony's official PS3 system update file, PS3UPDAT.PUP, which you download yourself from PlayStation's website. Open PS3 test mode and choose Install firmware, then pick the file. No firmware is included with PSP 2.0.",
						() -> openMode("ps3"), "Open PS3 test mode")));
		ps3.items.add(new Item("Will it run?", "Start a game, then tell PSP 2.0 if it reached gameplay", Icons.INFO,
				() -> info("PS3 test mode", "PS3 emulation on phones is new, and MediaTek chips with Mali graphics, like the GT 50 Pro's, are the weakest case: most games won't start or will be very slow, and only some lighter games reach gameplay.\n\nPick a PS3 game in this list. When you come back, PSP 2.0 asks whether it reached gameplay and marks the game as working or not working on this phone.")));
	}

	private String ps3Key(Game g) { return "ps3_runs_" + Integer.toHexString(g.uri.toString().hashCode()); }

	private String ps3Kind(Game g) {
		String r = prefs.getString(ps3Key(g), "");
		if (r.equals("yes")) return "PS3 game · runs on this phone";
		if (r.equals("no")) return "PS3 game · didn't run on this phone";
		return "PS3 game · not tested yet";
	}

	private void testPs3(Game g) {
		prefs.edit().putString("ps3_pending", g.uri.toString()).putString("ps3_pending_title", g.title)
				.putLong("ps3_pending_at", System.currentTimeMillis()).apply();
		launchIn("ps3", g);
	}

	private void askPs3Result() {
		String pending = prefs.getString("ps3_pending", null);
		if (pending == null) return;
		// Only ask after a real try, not when coming straight back.
		if (System.currentTimeMillis() - prefs.getLong("ps3_pending_at", 0) < 15000) return;
		String title = prefs.getString("ps3_pending_title", "the game");
		prefs.edit().remove("ps3_pending").remove("ps3_pending_title").remove("ps3_pending_at").apply();
		final String key = "ps3_runs_" + Integer.toHexString(pending.hashCode());
		new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
				.setTitle("Did " + title + " reach gameplay?")
				.setMessage("PSP 2.0 remembers the answer and shows it in the PS3 list.")
				.setPositiveButton("Yes, it played", (d, w) -> markPs3(key, "yes"))
				.setNegativeButton("No", (d, w) -> markPs3(key, "no"))
				.setNeutralButton("Not sure", null)
				.show();
	}

	private void markPs3(String key, String value) {
		prefs.edit().putString(key, value).apply();
		for (Game g : ps3Games) if (ps3Key(g).equals(key)) g.kind = ps3Kind(g);
		refreshPs3Items();
		if (view != null) view.invalidate();
	}

	// ------------------------------------------------------------------ mods and controls

	private void pickMod() {
		Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
		i.addCategory(Intent.CATEGORY_OPENABLE);
		i.setType("*/*");
		i.putExtra(Intent.EXTRA_MIME_TYPES, new String[] { "application/zip", "application/x-zip-compressed", "application/x-7z-compressed", "application/octet-stream" });
		try {
			startActivityForResult(i, REQ_MOD);
		} catch (Exception e) {
			Toast.makeText(this, "This phone has no file picker", Toast.LENGTH_LONG).show();
		}
	}

	private void installMod(Uri zip) {
		// The PSP engine opens its install screen for ZIPs: texture packs, patches, saves and homebrew.
		Intent i = new Intent(this, PpssppActivity.class);
		i.setAction(Intent.ACTION_VIEW);
		i.setData(zip);
		i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
		i.putExtra(PpssppActivity.ARGS_EXTRA_KEY, "--pause-menu-exit");
		startEngine(i);
	}

	private void findModsWithAi() {
		if (!AiClient.hasKeys(this)) { info("Find mods with AI", "Add a Groq, Gemini or OpenRouter key in AI > AI keys first."); return; }
		if (games.isEmpty()) { info("Find mods with AI", "Choose your games folder first, so the AI knows which games you have."); return; }
		String[] names = new String[games.size()];
		for (int i = 0; i < names.length; i++) names[i] = games.get(i).title;
		new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
				.setTitle("Which game?")
				.setItems(names, (d, w) -> {
					Game g = games.get(w);
					Toast.makeText(this, "Asking the AI…", Toast.LENGTH_SHORT).show();
					AiClient.ask(this,
							"You help someone mod PSP games played in the PPSSPP emulator on Android. Be concrete and short. Plain text, no markdown.",
							"Game: " + g.title + (g.discId.isEmpty() ? "" : " (" + g.discId + ")")
									+ ". List the best known HD texture packs, translation or fan patches, widescreen/60fps patches and useful cheats for it, each with where to find it by name (site or community). Say how to install a texture pack in PPSSPP (ZIP into PSP/TEXTURES/<game ID>). If you are not sure something exists, say so.",
							null, (answer, error) -> info("Mods for " + g.title, answer != null ? answer : "The AI didn't answer: " + error));
				})
				.show();
	}

	private void pickDefaultStyle() {
		final String[] styles = { "Standard", "Racing", "Shooter", "Action", "Fighting", "RPG", "Sports" };
		new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
				.setTitle("Default control style")
				.setItems(styles, (d, w) -> openEngine("--start-screen=preset:" + styles[w].toLowerCase(java.util.Locale.US)))
				.show();
	}

	private void info(String title, String text) { info(title, text, null); }

	private void info(String title, String text, Runnable then) { info(title, text, then, "Open download page"); }

	private void info(String title, String text, Runnable then, String button) {
		AlertDialog.Builder b = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
				.setTitle(title).setMessage(text);
		if (then != null) {
			b.setPositiveButton(button, (d, w) -> then.run());
			b.setNegativeButton("Close", null);
		} else {
			b.setPositiveButton("OK", null);
		}
		b.show();
	}

	private void refreshGameItems() {
		Category game = categories.get(1);
		game.items.clear();
		if (prefs.getString(PREF_TREE, null) == null) {
			game.items.add(new Item("Choose your games folder", "PSP 2.0 finds PSP, Vita, PS2 and PS3 games in it",
					Icons.FOLDER, this::pickFolder));
			return;
		}
		for (Game g : games) game.items.add(new Item(g, () -> launch(g)));
		if (games.isEmpty()) {
			game.items.add(new Item(scanning ? "Looking for games…" : "No games found yet",
					scanning ? "" : "Copy your game files into the games folder", Icons.GAME, this::rescan));
		}
		game.items.add(new Item("Refresh", "Look for new games", Icons.REFRESH, this::rescan));
		game.items.add(new Item("Change games folder", "", Icons.FOLDER, this::pickFolder));
	}

	private void refreshFolderItem() {
		String tree = prefs.getString(PREF_TREE, null);
		Item folder = categories.get(0).items.get(4);
		folder.sub = tree == null ? "Not chosen yet" : Uri.decode(Uri.parse(tree).getLastPathSegment());
	}

	@Override public List<Category> categories() { return categories; }

	@Override public void onActivate(Item item) { if (item.action != null) item.action.run(); }

	@Override
	public String footer() {
		return "Games\t" + (scanning ? "…" : String.valueOf(games.size() + vitaGames.size() + ps2Games.size() + ps3Games.size()))
				+ "\nGraphics\t4K Remastered"
				+ "\nAI\t" + (anyAiKey() ? "Keys added" : "No keys");
	}

	@Override
	public int batteryPercent() {
		long now = System.currentTimeMillis();
		if (now - batteryReadAt > 30000) {
			batteryReadAt = now;
			Intent b = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
			if (b != null) {
				int level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
				battery = level < 0 ? -1 : level * 100 / Math.max(1, scale);
			}
		}
		return battery;
	}

	// ------------------------------------------------------------------ games

	private void pickFolder() {
		Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
		i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
		try {
			startActivityForResult(i, REQ_FOLDER);
		} catch (Exception e) {
			Toast.makeText(this, "This phone has no folder picker", Toast.LENGTH_LONG).show();
		}
	}

	@Override
	protected void onActivityResult(int requestCode, int resultCode, Intent data) {
		super.onActivityResult(requestCode, resultCode, data);
		if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
		if (requestCode == REQ_MOD) { installMod(data.getData()); return; }
		if (requestCode != REQ_FOLDER) return;
		Uri tree = data.getData();
		try {
			getContentResolver().takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION);
		} catch (Exception ignored) { }
		prefs.edit().putString(PREF_TREE, tree.toString()).apply();
		refreshFolderItem();
		rescan();
	}

	private void rescan() {
		String tree = prefs.getString(PREF_TREE, null);
		if (tree == null || scanning) { refreshGameItems(); return; }
		scanning = true;
		refreshGameItems();
		final Uri treeUri = Uri.parse(tree);
		worker.execute(() -> {
			List<Game> all = GameScanner.scan(getContentResolver(), treeUri);
			List<Game> found = new ArrayList<>(), vpks = new ArrayList<>(), ps2 = new ArrayList<>(), ps3 = new ArrayList<>();
			for (Game g : all) {
				g.lastNote = prefs.getString("summary_" + g.discId, "");
				String console = GameScanner.consoleOf(getContentResolver(), g);
				if ("VITA".equals(console)) { g.kind = "Vita game"; vpks.add(g); }
				else if ("PS2".equals(console)) { g.kind = "PS2 game"; ps2.add(g); }
				else if ("PS3".equals(console)) { g.kind = ps3Kind(g); ps3.add(g); }
				else found.add(g);
			}
			java.util.Comparator<Game> byName = (x, y) -> x.title.compareToIgnoreCase(y.title);
			java.util.Collections.sort(ps2, byName);
			java.util.Collections.sort(ps3, byName);
			ui.post(() -> {
				games = new ArrayList<>(found);
				vitaGames = vpks;
				ps2Games = ps2;
				ps3Games = ps3;
				scanning = false;
				refreshGameItems();
				refreshVitaItems();
				refreshPs2Items();
				refreshPs3Items();
			});
			// Titles and icons, one game at a time, so the list fills in as you look at it.
			int n = 0;
			for (Game g : found) {
				if (Thread.currentThread().isInterrupted()) return;
				GameMeta.load(getContentResolver(), g);
				g.lastNote = prefs.getString("summary_" + g.discId, "");
				if (++n % 6 == 0 || n == found.size()) ui.post(this::resortIfIdle);
			}
		});
	}

	private void resortIfIdle() {
		// Keep the list in title order once real titles arrive, without moving the card under the user.
		Category game = categories.get(1);
		Item sel = game.items.isEmpty() ? null : game.items.get(Math.min(game.selected, game.items.size() - 1));
		java.util.Collections.sort(games, (a, b) -> a.title.compareToIgnoreCase(b.title));
		refreshGameItems();
		if (sel != null && sel.game != null) {
			for (int i = 0; i < game.items.size(); i++) if (game.items.get(i).game == sel.game) { game.selected = i; break; }
		}
	}

	private void launch(Game g) {
		Intent i = new Intent(this, PpssppActivity.class);
		i.setAction(Intent.ACTION_VIEW);
		i.setData(g.uri);
		i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
		// When the game ends, come back here.
		i.putExtra(PpssppActivity.ARGS_EXTRA_KEY, "--pause-menu-exit");
		// For the in-game AI: which game this is, and where its save notes live.
		i.putExtra(Psp2Agent.EXTRA_TITLE, g.title);
		i.putExtra(Psp2Agent.EXTRA_DISC, g.discId);
		startEngine(i);
	}

	private void openEngine(String args) {
		Intent i = new Intent(this, PpssppActivity.class);
		i.putExtra(PpssppActivity.ARGS_EXTRA_KEY, args);
		startEngine(i);
	}

	private void startEngine(Intent i) {
		try {
			startActivity(i);
			overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
		} catch (Exception e) {
			Toast.makeText(this, "Couldn't start the PSP engine: " + e.getMessage(), Toast.LENGTH_LONG).show();
		}
	}

	// ------------------------------------------------------------------ AI keys

	private boolean anyAiKey() {
		for (String p : AiRouter.ALL) if (secrets.has(p)) return true;
		return false;
	}

	private void editAiKeys() {
		if (!SecretStore.supported()) {
			Toast.makeText(this, "AI keys need Android 6 or newer", Toast.LENGTH_LONG).show();
			return;
		}
		LinearLayout box = new LinearLayout(this);
		box.setOrientation(LinearLayout.VERTICAL);
		int pad = (int) (20 * getResources().getDisplayMetrics().density);
		box.setPadding(pad, pad / 2, pad, 0);
		TextView note = new TextView(this);
		note.setText("Keys are stored encrypted on this phone only. Empty boxes keep the saved key; type - to remove one.");
		box.addView(note);
		EditText[] fields = new EditText[AiRouter.ALL.length];
		for (int i = 0; i < fields.length; i++) {
			EditText f = new EditText(this);
			f.setHint(AiRouter.label(AiRouter.ALL[i]) + " API key" + (secrets.has(AiRouter.ALL[i]) ? " (saved)" : ""));
			f.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
			f.setSingleLine(true);
			box.addView(f);
			fields[i] = f;
		}
		new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
				.setTitle("AI keys")
				.setView(box)
				.setPositiveButton("Save", (dlg, which) -> {
					for (int i = 0; i < fields.length; i++) {
						String v = fields[i].getText().toString().trim();
						// An empty box keeps a saved key; "-" removes it.
						if (v.equals("-")) secrets.put(AiRouter.ALL[i], "");
						else if (!v.isEmpty()) secrets.put(AiRouter.ALL[i], v);
					}
					checkAi();
				})
				.setNeutralButton("Remove all", (dlg, which) -> {
					for (String p : AiRouter.ALL) secrets.put(p, "");
				})
				.setNegativeButton("Cancel", null)
				.show();
	}

	private void checkAi() {
		if (!anyAiKey()) {
			Toast.makeText(this, "Add a Groq, Gemini or OpenRouter key first", Toast.LENGTH_LONG).show();
			return;
		}
		Toast.makeText(this, "Checking AI providers…", Toast.LENGTH_SHORT).show();
		AiRouter router = new AiRouter(secrets);
		worker.execute(() -> {
			List<AiRouter.Result> results = router.rank();
			StringBuilder sb = new StringBuilder();
			for (int i = 0; i < results.size(); i++) {
				AiRouter.Result r = results.get(i);
				sb.append(AiRouter.label(r.provider)).append(": ").append(r.detail);
				if (i == 0 && r.ok) sb.append("  (used first)");
				sb.append('\n');
			}
			if (results.isEmpty()) sb.append("No answer from any provider.");
			prefs.edit().putString("ai_order", orderOf(results)).apply();
			ui.post(() -> new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
					.setTitle("AI providers").setMessage(sb.toString().trim()).setPositiveButton("OK", null).show());
		});
	}

	private static String orderOf(List<AiRouter.Result> results) {
		StringBuilder sb = new StringBuilder();
		for (AiRouter.Result r : results) if (r.ok) sb.append(sb.length() > 0 ? "," : "").append(r.provider);
		return sb.toString();
	}

	// ------------------------------------------------------------------ about

	private void about() {
		String version = "";
		try { version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignored) { }
		new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
				.setTitle("PSP 2.0")
				.setMessage("Version " + version + "\n\n"
						+ "PSP 2.0 is built on the PPSSPP emulator by Henrik Rydgård and the PPSSPP team, "
						+ "licensed under the GNU GPL version 2 or later. PSP 2.0's own code is under the same licence, "
						+ "and its full source is in the psp2 branch of this app's GitHub repository.\n\n"
						+ "Vita mode is the Vita3K emulator (GNU GPL v2), github.com/Vita3K/Vita3K. "
						+ "PS2 mode is PSX2 by izzy2lost, based on PCSX2 (GNU GPL v3), github.com/izzy2lost/PSX2. "
						+ "PS3 test mode is ARMSX3, based on RPCS3 (GNU GPL v2), github.com/ARMSX2/ARMSX3. "
						+ "Each engine runs in its own process; their sources are built into this app from those repositories, "
						+ "and the exact versions are listed on the release page.\n\n"
						+ "No Sony firmware, BIOS or games are included. Use your own firmware, BIOS and games.\n\n"
						+ "Orbitron font by the Orbitron Project Authors, SIL Open Font License 1.1.")
				.setPositiveButton("OK", null)
				.show();
	}
}
