#!/usr/bin/env python3
"""Applies the PSP 2.0 overlay to a PPSSPP checkout. Usage: apply.py <ppsspp_dir>

Every patch checks that its anchor text is present, so a PPSSPP update that moves
code makes the build fail loudly instead of silently shipping without a patch.
"""
import os, re, shutil, sys

ROOT = sys.argv[1]
HERE = os.path.dirname(os.path.abspath(__file__))


def patch(rel, old, new, count=1):
    path = os.path.join(ROOT, rel)
    with open(path, encoding="utf-8") as f:
        text = f.read()
    n = text.count(old)
    if n < count:
        sys.exit(f"apply.py: anchor not found in {rel}:\n{old}")
    text = text.replace(old, new, count)
    with open(path, "w", encoding="utf-8") as f:
        f.write(text)
    print(f"patched {rel}")


# 1. App identity: own package id so it installs beside a normal PPSSPP, name "PSP 2.0".
patch("android/build.gradle.kts",
      'create("normal") {\n\t\t\tisDefault = true\n\t\t\tapplicationId = "org.ppsspp.ppsspp"',
      'create("normal") {\n\t\t\tisDefault = true\n\t\t\tapplicationId = "com.sheikh.psp2"')
# Only 64-bit ARM: the GT 50 Pro is arm64, and it halves the build time.
patch("android/build.gradle.kts",
      'abiFilters.addAll(listOf("armeabi-v7a", "arm64-v8a", "x86_64"))',
      'abiFilters.addAll(listOf("arm64-v8a"))')
patch("android/res/values/strings.xml",
      '<string name="app_name">PPSSPP</string>',
      '<string name="app_name">PSP 2.0</string>')
patch("android/res/values/strings.xml",
      '<string name="shortcut_name">PPSSPP shortcut</string>',
      '<string name="shortcut_name">PSP 2.0 shortcut</string>')

# 2. Our launcher is the home screen; the PSP engine keeps its file associations.
patch("android/AndroidManifest.xml",
      """                <action android:name="android.intent.action.MAIN" />

                <category android:name="android.intent.category.LAUNCHER" />
                <category android:name="android.intent.category.LEANBACK_LAUNCHER" />
            </intent-filter>""",
      """                <action android:name="org.psp2.action.ENGINE" />
                <category android:name="android.intent.category.DEFAULT" />
            </intent-filter>""")
# Let the launcher see Vita mode (another app) and the phone's speech recognizer (Android 11+ package visibility).
patch("android/AndroidManifest.xml",
      """    <uses-permission android:name="android.permission.INTERNET" />""",
      """    <uses-permission android:name="android.permission.INTERNET" />
    <queries>
        <intent>
            <action android:name="android.intent.action.MAIN" />
            <category android:name="android.intent.category.LAUNCHER" />
        </intent>
        <intent>
            <action android:name="android.speech.RecognitionService" />
        </intent>
    </queries>""")
patch("android/AndroidManifest.xml",
      """        <meta-data android:name="isGame" android:value="true" />""",
      """        <meta-data android:name="isGame" android:value="true" />
        <activity
            android:name="org.psp2.launcher.LauncherActivity"
            android:theme="@style/Psp2LauncherTheme"
            android:screenOrientation="sensorLandscape"
            android:configChanges="keyboard|keyboardHidden|navigation|orientation|screenSize|screenLayout|smallestScreenSize|uiMode|density"
            android:launchMode="singleTask"
            android:resizeableActivity="true"
            android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
                <category android:name="android.intent.category.LEANBACK_LAUNCHER" />
            </intent-filter>
        </activity>""")

# 3. Back on the engine's top menu returns to the PSP 2.0 home screen, keeping the engine warm.
patch("android/src/org/ppsspp/ppsspp/PpssppActivity.java",
      """				if (NativeApp.isAtTopLevel()) {
					// Pass through to normal logic, allowing backing out of the main screen.""",
      """				if (NativeApp.isAtTopLevel()) {
					// PSP 2.0: go back to our home screen instead of closing the engine.
					try {
						Intent home = new Intent(PpssppActivity.this, org.psp2.launcher.LauncherActivity.class);
						home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
						startActivity(home);
						moveTaskToBack(true);
						return;
					} catch (Exception e) {
						Log.e(TAG, "PSP 2.0: couldn't return to the home screen: " + e);
					}
					// Pass through to normal logic, allowing backing out of the main screen.""")

# 4. While the engine is already running, the home screen can still open its settings,
#    controls and firmware screens (upstream only applies --start-screen on a cold start).
patch("android/jni/app-android.cpp",
      """		if (options.bootFilenames.empty() && options.bootVSH.value_or(false)) {""",
      """		if (options.pauseMenuExit.has_value()) {
			// PSP 2.0 launcher: when the game ends, go back to the home screen.
			g_Config.bPauseMenuExitsEmulator = options.pauseMenuExit.value();
		}
		if (options.bootFilenames.empty() && options.startScreen.has_value()) {
			// PSP 2.0 launcher: open a screen in the running engine.
			const std::string &screen = options.startScreen.value();
			if (screen == "gamesettings") {
				System_PostUIMessage(UIMessage::SHOW_SETTINGS);
			} else if (screen == "controls") {
				System_PostUIMessage(UIMessage::SHOW_CONTROL_MAPPING);
			} else if (screen == "firmware") {
				System_PostUIMessage(UIMessage::SHOW_FIRMWARE_SCREEN);
			}
			return;
		}
		if (options.bootFilenames.empty() && options.bootVSH.value_or(false)) {""")
# And "controls" as a cold-start screen too.
patch("UI/NativeApp.cpp",
      """		} else if (equals(cmdLineOptions.startScreen.value(), "firmware")) {""",
      """		} else if (equals(cmdLineOptions.startScreen.value(), "controls")) {
			g_screenManager->switchScreen(new MainScreen());
			g_screenManager->push(new ControlMappingScreen(Path()));
		} else if (equals(cmdLineOptions.startScreen.value(), "firmware")) {""")
with open(os.path.join(ROOT, "UI/NativeApp.cpp"), encoding="utf-8") as f:
    if '#include "UI/ControlMappingScreen.h"' not in f.read():
        patch("UI/NativeApp.cpp", '#include "UI/MainScreen.h"',
              '#include "UI/MainScreen.h"\n#include "UI/ControlMappingScreen.h"')

# 5. Defaults tuned for the GT 50 Pro (all still changeable in Settings).
patch("Core/Config.cpp",
      """	int scale = longestDisplaySide >= 1000 ? 2 : 1;""",
      """	// PSP 2.0: 8x PSP (3840x2176, 4K) on 2K-class phone screens like the GT 50 Pro, shrunk to the
	// screen for extra sharpness. The auto step-down in EmuScreen lowers it per game if a game slows.
	int scale = longestDisplaySide >= 2000 ? 8 : (longestDisplaySide >= 1000 ? 2 : 1);""")
patch("Core/Config.cpp",
      """ConfigSetting("EnableWlan", SETTING(g_Config, bEnableWlan), false,""",
      """ConfigSetting("EnableWlan", SETTING(g_Config, bEnableWlan), true,""")
patch("Core/Config.cpp",
      """ConfigSetting("ThemeName", SETTING(g_Config, sThemeName), "Default",""",
      """ConfigSetting("ThemeName", SETTING(g_Config, sThemeName), "PSP 2.0",""")

# 5a. Speed on a 12 GB phone: keep the whole game in RAM so the storage never makes it stutter.
patch("Core/Config.cpp",
      """ConfigSetting("CacheFullIsoInRam", SETTING(g_Config, bCacheFullIsoInRam), false,""",
      """ConfigSetting("CacheFullIsoInRam", SETTING(g_Config, bCacheFullIsoInRam), true,""")

# 5d. Clean on-screen controls: thin outlines, see-through, and they fade out a few seconds after the
#     last touch. L and R stay at the top corners, where the shoulder triggers tap.
patch("Core/Config.cpp",
      """ConfigSetting("TouchButtonOpacity", SETTING(g_Config, iTouchButtonOpacity), 65,""",
      """ConfigSetting("TouchButtonOpacity", SETTING(g_Config, iTouchButtonOpacity), 35,""")
patch("Core/Config.cpp",
      """ConfigSetting("TouchButtonHideSeconds", SETTING(g_Config, iTouchButtonHideSeconds), 8,""",
      """ConfigSetting("TouchButtonHideSeconds", SETTING(g_Config, iTouchButtonHideSeconds), 4,""")

# 5b. "Remastered" look on first run: AI (NNEDI3 neural network) texture upscaling, soft bloom,
#     richer colour and AMD FSR sharpening. All of it can be changed or turned off in Graphics settings.
patch("Core/Config.cpp",
      """ConfigSetting("TexHardwareScaling", SETTING(g_Config, bTexHardwareScaling), false,""",
      """ConfigSetting("TexHardwareScaling", SETTING(g_Config, bTexHardwareScaling), true,""")
patch("Core/Config.cpp",
      """ConfigSetting("TextureShader", SETTING(g_Config, sTextureShaderName), "Off",""",
      """ConfigSetting("TextureShader", SETTING(g_Config, sTextureShaderName), "TexNNEDI3NNS16Single",""")
patch("Core/Config.cpp",
      """	if (IsVREnabled() && !postShadersInitialized) {""",
      """	if (!IsVREnabled() && !postShadersInitialized) {
		// PSP 2.0 Remastered chain.
		postShaderChain->Set("PostShader1", "Bloom");
		postShaderChain->Set("PostShader2", "ColorCorrection");
		postShaderChain->Set("PostShader3", "FSR-RCAS");
		postShaderSetting->Set("BloomSettingCurrentValue1", 0.25f);
		postShaderSetting->Set("BloomSettingCurrentValue2", 0.45f);
		postShaderSetting->Set("ColorCorrectionSettingCurrentValue1", 1.0f);
		postShaderSetting->Set("ColorCorrectionSettingCurrentValue2", 1.15f);
		postShaderSetting->Set("ColorCorrectionSettingCurrentValue3", 1.08f);
		postShaderSetting->Set("ColorCorrectionSettingCurrentValue4", 1.0f);
		postShaderSetting->Set("FSR-RCASSettingCurrentValue1", 0.45f);
	}
	if (IsVREnabled() && !postShadersInitialized) {""")

# 5c. Auto step-down: if a game can't hold full speed at a high rendering resolution, lower it one
#     step at a time (never below 3x) and remember the result for that game.
patch("UI/EmuScreen.cpp", "void EmuScreen::update() {", r"""// ---- PSP 2.0 auto resolution step-down ----
#include "Common/Data/Format/IniFile.h"
#include "Common/StringUtils.h"
#include "Common/TimeUtil.h"
#include "Core/HW/Display.h"
#include "Core/ELF/ParamSFO.h"
static int g_psp2PreferredRes = -1;    // What the user picked, restored for each new game.
static std::string g_psp2Game;
static double g_psp2SlowSince = 0.0;
static double g_psp2RunningSince = 0.0;

static Path Psp2ResFile() {
	return GetSysDirectory(DIRECTORY_SYSTEM) / "psp2_resolution.ini";
}

static void Psp2SetRes(int res) {
	if (res == g_Config.iInternalResolution) return;
	g_Config.iInternalResolution = res;
	System_PostUIMessage(UIMessage::GPU_RENDER_RESIZED);
}

void Psp2ApplyTitlePreset();  // UI/NativeApp.cpp (PSP 2.0)

static void Psp2AutoResolution(bool running) {
	const double now = time_now_d();
	if (!running) {
		g_psp2SlowSince = 0.0;
		g_psp2RunningSince = 0.0;
		return;
	}
	if (g_psp2RunningSince == 0.0) g_psp2RunningSince = now;
	std::string game = g_paramSFO.IsValid() ? g_paramSFO.GetDiscID() : std::string();
	if (game.empty()) return;
	if (game != g_psp2Game) {
		// New game: start from the user's choice, or the step this game needed last time.
		if (g_psp2PreferredRes < 0 || g_psp2Game.empty()) g_psp2PreferredRes = g_Config.iInternalResolution;
		g_psp2Game = game;
		int res = g_psp2PreferredRes;
		IniFile ini;
		int remembered = 0;
		if (ini.Load(Psp2ResFile()) && ini.GetOrCreateSection("Resolution")->Get(game, &remembered) && remembered > 0 && remembered < res) {
			res = remembered;
		}
		Psp2SetRes(res);
		g_psp2SlowSince = 0.0;
		g_psp2RunningSince = now;
		Psp2ApplyTitlePreset();
		return;
	}
	// Give loading screens time to settle, and leave fast-forward and low resolutions alone.
	if (now - g_psp2RunningSince < 20.0 || PSP_CoreParameter().fastForward || g_Config.iInternalResolution <= 3) {
		g_psp2SlowSince = 0.0;
		return;
	}
	float vps = 0.0f;
	__DisplayGetFPS(&vps, nullptr, nullptr);
	if (vps <= 0.0f || vps >= 57.0f) {  // 59.94 is full speed.
		g_psp2SlowSince = 0.0;
		return;
	}
	if (g_psp2SlowSince == 0.0) {
		g_psp2SlowSince = now;
		return;
	}
	if (now - g_psp2SlowSince < 6.0) return;
	int res = g_Config.iInternalResolution;
	int next = res > 6 ? 6 : res - 1;
	if (next < 3) next = 3;
	Psp2SetRes(next);
	g_psp2SlowSince = 0.0;
	g_psp2RunningSince = now - 10.0;  // Wait 10 seconds before judging the new step.
	IniFile ini;
	ini.Load(Psp2ResFile());
	ini.GetOrCreateSection("Resolution")->Set(game, next);
	ini.Save(Psp2ResFile());
	g_OSD.Show(OSDType::MESSAGE_INFO, StringFromFormat("PSP 2.0: resolution set to %dx PSP to keep full speed", next), 3.0f);
}

static void Psp2RestorePreferredResolution() {
	if (g_psp2PreferredRes > 0) Psp2SetRes(g_psp2PreferredRes);
	g_psp2Game.clear();
}

void EmuScreen::update() {
	Psp2AutoResolution(PSP_IsInited() && !bootPending_ && coreState == CORE_RUNNING_CPU && !PSP_HasBootRequest());
""")
# Put the user's own resolution back when a game ends, so it isn't saved lowered.
patch("UI/EmuScreen.cpp", """void EmuScreen::leaveGame() {
""", """void EmuScreen::leaveGame() {
	Psp2RestorePreferredResolution();
""")

# 8. Big, easy-to-hit touch controls, laid out from the top PSP games (analog nub where the left thumb
#    rests, large face buttons, L and R at the top corners for the shoulder triggers). Every button can
#    still be moved, resized and hidden in the touch layout editor, per game or for all games.
patch("UI/GamepadEmu.cpp",
      """	// Pause button. Has some special handling, it MUST be visible on some platforms.""",
      """	if (!portrait) {
		// PSP 2.0 default layout (fractions of the screen; only used for buttons not placed yet).
		initTouchPos(&config->touchAnalogStick, xres * 0.13f, yres * 0.70f, 1.60f / 1.15f);
		initTouchPos(&config->touchDpad, xres * 0.09f, yres * 0.34f, 1.20f / 1.15f);
		initTouchPos(&config->touchActionButtonCenter, xres * 0.86f, yres * 0.62f, 1.60f / 1.15f);
		initTouchPos(&config->touchLKey, xres * 0.06f, yres * 0.14f, 1.50f / 1.15f);
		initTouchPos(&config->touchRKey, xres * 0.94f, yres * 0.14f, 1.50f / 1.15f);
		initTouchPos(&config->touchSelectKey, xres * 0.43f, yres * 0.92f);
		initTouchPos(&config->touchStartKey, xres * 0.57f, yres * 0.92f);
		initTouchPos(&config->touchFastForwardKey, xres * 0.30f, yres * 0.92f, 0.9f);
	}

	// Pause button. Has some special handling, it MUST be visible on some platforms.""")
# Face buttons and D-pad spread out to match the bigger size.
patch("Core/Config.cpp",
      """ConfigSetting("ActionButtonSpacing2", SETTING(g_Config.touchControlsLandscape, fActionButtonSpacing), 1.0f,""",
      """ConfigSetting("ActionButtonSpacing2", SETTING(g_Config.touchControlsLandscape, fActionButtonSpacing), 1.39f,""")
patch("Core/Config.cpp",
      """ConfigSetting("DPadSpacing", SETTING(g_Config.touchControlsLandscape, fDpadSpacing), 1.0f,""",
      """ConfigSetting("DPadSpacing", SETTING(g_Config.touchControlsLandscape, fDpadSpacing), 1.04f,""")
patch("Core/Config.cpp",
      """	reset(&touchActionButtonCenter);
	fActionButtonSpacing = 1.0f;
	reset(&touchDpad);
	fDpadSpacing = 1.0f;""",
      """	reset(&touchActionButtonCenter);
	fActionButtonSpacing = 1.39f;
	reset(&touchDpad);
	fDpadSpacing = 1.04f;""")

# 9. Commands from the in-game AI helper and the home screen (save, load, screenshot for the AI, resolution,
#    Remastered look, control presets, the touch layout editor...), and presets for the top PSP games.
patch("Common/System/System.h",
      """	GAME_FILE_CHANGED,""",
      """	GAME_FILE_CHANGED,
	PSP2_COMMAND,  // PSP 2.0: a command from the AI helper or the home screen. The value is the command.""")
patch("android/jni/app-android.cpp",
      """	} else if (msg == "softKeyboardHidden") {""",
      """	} else if (msg == "psp2") {
		System_PostUIMessage(UIMessage::PSP2_COMMAND, prm);
	} else if (msg == "softKeyboardHidden") {""")
patch("UI/NativeApp.cpp",
      """bool HandleGlobalMessage(UIMessage message, const std::string &value);""",
      """bool HandleGlobalMessage(UIMessage message, const std::string &value);
void Psp2RunCommand(const std::string &command);""")
patch("UI/NativeApp.cpp",
      """	} else if (message == UIMessage::SAVESTATE_DISPLAY_SLOT) {""",
      """	} else if (message == UIMessage::PSP2_COMMAND) {
		Psp2RunCommand(value);
		return true;
	} else if (message == UIMessage::SAVESTATE_DISPLAY_SLOT) {""")
with open(os.path.join(HERE, "native/psp2_commands.cpp"), encoding="utf-8") as f:
    native = f.read()
with open(os.path.join(ROOT, "UI/NativeApp.cpp"), "a", encoding="utf-8") as f:
    f.write("\n" + native)
print("appended PSP 2.0 commands")
# The home screen can open the touch layout editor directly.
patch("UI/NativeApp.cpp",
      """		} else if (equals(cmdLineOptions.startScreen.value(), "firmware")) {""",
      """		} else if (equals(cmdLineOptions.startScreen.value(), "touchlayout")) {
			g_screenManager->switchScreen(new MainScreen());
			g_screenManager->push(new TouchControlLayoutScreen(Path()));
		} else if (startsWith(cmdLineOptions.startScreen.value(), "preset:")) {
			g_screenManager->switchScreen(new MainScreen());
			System_PostUIMessage(UIMessage::PSP2_COMMAND, "preset " + cmdLineOptions.startScreen.value().substr(7));
		} else if (equals(cmdLineOptions.startScreen.value(), "firmware")) {""")
patch("UI/NativeApp.cpp", '#include "UI/EmuScreen.h"',
      '#include "UI/EmuScreen.h"\n#include "UI/TouchControlLayoutScreen.h"')
patch("android/jni/app-android.cpp",
      """			} else if (screen == "firmware") {""",
      """			} else if (screen == "touchlayout") {
				System_PostUIMessage(UIMessage::PSP2_COMMAND, "layout");
			} else if (screen.rfind("preset:", 0) == 0) {
				System_PostUIMessage(UIMessage::PSP2_COMMAND, "preset " + screen.substr(7));
			} else if (screen == "firmware") {""")

# 10. The in-game AI helper rides on top of the engine's screen.
patch("android/src/org/ppsspp/ppsspp/PpssppActivity.java",
      """		super.onCreate(savedInstanceState);
""",
      """		super.onCreate(savedInstanceState);
		org.psp2.launcher.Psp2Agent.onCreate(this);
""")
patch("android/src/org/ppsspp/ppsspp/PpssppActivity.java",
      """			setIntent(intent);
""",
      """			setIntent(intent);
			org.psp2.launcher.Psp2Agent.onIntent(this, intent);
""")
patch("android/src/org/ppsspp/ppsspp/PpssppActivity.java",
      """	public boolean dispatchKeyEvent(KeyEvent event) {
		if (m_hasNoNativeBinary) {""",
      """	public boolean dispatchKeyEvent(KeyEvent event) {
		if (org.psp2.launcher.Psp2Agent.wantsKeys()) {
			return super.dispatchKeyEvent(event);  // Typing in the PSP 2.0 AI panel.
		}
		if (m_hasNoNativeBinary) {""")

# 6. PSP 2.0 colour theme for the engine's menus (pause menu, settings).
with open(os.path.join(HERE, "theme.ini"), encoding="utf-8") as f:
    theme = f.read()
with open(os.path.join(ROOT, "assets/themes/defaultthemes.ini"), "a", encoding="utf-8") as f:
    f.write("\n" + theme)
print("added theme")

# 7. Launcher code, resources and icons.
shutil.copytree(os.path.join(HERE, "java/org/psp2"), os.path.join(ROOT, "android/src/org/psp2"), dirs_exist_ok=True)
shutil.copytree(os.path.join(HERE, "res"), os.path.join(ROOT, "android/res"), dirs_exist_ok=True)
shutil.copytree(os.path.join(HERE, "icons"), os.path.join(ROOT, "android/normal/res"), dirs_exist_ok=True)
shutil.copytree(os.path.join(HERE, "assets"), os.path.join(ROOT, "assets"), dirs_exist_ok=True)
print("copied launcher, resources, icons and font")
