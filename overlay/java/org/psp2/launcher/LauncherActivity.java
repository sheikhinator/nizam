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

		Category vita = new Category("Vita", Icons.VITA);
		categories.add(vita);

		Category mods = new Category("Mods", Icons.MODS);
		mods.items.add(new Item("Install a mod or texture pack", "Pick a ZIP: texture packs, patches, saves and plugins", Icons.MODS,
				this::pickMod));
		mods.items.add(new Item("Find mods with AI", "Texture packs, patches and cheats for one of your games", Icons.AI,
				this::findModsWithAi));
		mods.items.add(new Item("Cheats", "In a game, open the pause menu and choose Cheats", Icons.INFO,
				() -> info("Cheats", "Start a game, press the pause button and choose Cheats. Turn any cheat on or off there, or ask the AI button in the game to find one.")));
		mods.items.add(new Item("Texture packs folder", "Memory Stick > PSP > TEXTURES > the game's ID", Icons.MEMSTICK,
				() -> openEngine("--start-screen=memstick")));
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
		refreshFolderItem();
	}

	// ------------------------------------------------------------------ Vita mode

	private String vitaPackage() {
		try (java.io.InputStream in = getAssets().open("psp2/vita_package.txt")) {
			byte[] b = new byte[256];
			int n = in.read(b);
			return n > 0 ? new String(b, 0, n, "UTF-8").trim() : null;
		} catch (Exception e) {
			return null;
		}
	}

	private Intent vitaLaunchIntent() {
		String pkg = vitaPackage();
		if (pkg == null || pkg.isEmpty()) return null;
		return getPackageManager().getLaunchIntentForPackage(pkg);
	}

	private void refreshVitaItems() {
		Category vita = categories.get(2);
		vita.items.clear();
		boolean installed = vitaLaunchIntent() != null;
		if (!installed) {
			vita.items.add(new Item("Get Vita mode", "Install the Vita engine from the same download page", Icons.VITA,
					this::getVitaMode));
		}
		vita.items.add(new Item("Open Vita mode", installed ? "Vita games, firmware and settings" : "Not installed yet",
				Icons.VITA, this::openVita));
		for (Game g : vitaGames) vita.items.add(new Item(g, () -> launchVita(g)));
		vita.items.add(new Item("First-time setup", "Vita mode downloads the official Vita firmware for you", Icons.FIRMWARE,
				() -> info("Vita mode setup", "Open Vita mode. On first start it asks for a folder and offers to download the official PS Vita firmware and font package. Then install games from its menu: Install .vpk, or Install firmware/pkg + zRIF for dumped games.")));
	}

	private void getVitaMode() {
		info("Get Vita mode", "Vita mode is the free Vita3K engine. Download the file that starts with Vita-mode from the same page as PSP 2.0 and install it. Then come back here.", () -> {
			try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(RELEASES))); } catch (Exception ignored) { }
		});
	}

	private void openVita() {
		Intent i = vitaLaunchIntent();
		if (i == null) { getVitaMode(); return; }
		startEngine(i);
	}

	private void launchVita(Game g) {
		Intent open = vitaLaunchIntent();
		if (open == null) { getVitaMode(); return; }
		// Try handing the .vpk straight to Vita mode; if it doesn't take files, open it and say how to install.
		Intent v = new Intent(Intent.ACTION_VIEW);
		v.setDataAndType(g.uri, "application/octet-stream");
		v.setPackage(vitaPackage());
		v.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
		try {
			startActivity(v);
		} catch (Exception e) {
			Toast.makeText(this, "In Vita mode, choose Install .vpk and pick " + g.fileName, Toast.LENGTH_LONG).show();
			startEngine(open);
		}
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

	private void info(String title, String text, Runnable then) {
		AlertDialog.Builder b = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
				.setTitle(title).setMessage(text);
		if (then != null) {
			b.setPositiveButton("Open download page", (d, w) -> then.run());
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
			game.items.add(new Item("Choose your games folder", "PSP 2.0 finds ISO, CSO, CHD, EBOOT, homebrew and ZIP games in it",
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
		return "Games\t" + (scanning ? "…" : String.valueOf(games.size()))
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
			List<Game> found = new ArrayList<>(), vpks = new ArrayList<>();
			for (Game g : all) {
				g.lastNote = prefs.getString("summary_" + g.discId, "");
				if ("VPK".equals(g.format)) { g.kind = "Vita game"; vpks.add(g); } else found.add(g);
			}
			ui.post(() -> {
				games = new ArrayList<>(found);
				vitaGames = vpks;
				scanning = false;
				refreshGameItems();
				refreshVitaItems();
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
						+ "No Sony firmware, BIOS or games are included. Use your own firmware update file and your own games.\n\n"
						+ "Orbitron font by the Orbitron Project Authors, SIL Open Font License 1.1.")
				.setPositiveButton("OK", null)
				.show();
	}
}
