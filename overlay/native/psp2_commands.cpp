
// ---- PSP 2.0: commands from the in-game AI helper and the home screen, and control presets ----
// Appended to UI/NativeApp.cpp by overlay/apply.py. Runs on the UI thread through UIMessage::PSP2_COMMAND.
#include "Core/ELF/ParamSFO.h"
#include "UI/TouchControlLayoutScreen.h"

namespace {

// Control layouts built from how the biggest PSP games play: the analog nub is the main way to move
// in GTA, God of War, Burnout, Need for Speed, Metal Gear and Monster Hunter, so it sits where the
// left thumb rests and is the largest control. The face buttons, which those games hold down most
// (gas and brake, attack and jump), get the biggest targets. The D-pad stays smaller and higher,
// except in fighting games, which are played on it. L and R stay at the top corners where the
// GT 50 Pro's shoulder triggers tap.
struct Psp2Preset {
	const char *name;
	float stickX, stickY, stickScale; bool stick;
	float dpadX, dpadY, dpadScale; bool dpad;
	float faceX, faceY, faceScale;
	float lrScale;
	bool tilt;
};

const Psp2Preset g_psp2Presets[] = {
	{ "Standard", 0.13f, 0.70f, 1.60f, true, 0.09f, 0.34f, 1.20f, true, 0.86f, 0.62f, 1.60f, 1.50f, false },
	{ "Racing",   0.14f, 0.66f, 1.80f, true, 0.09f, 0.34f, 1.10f, false, 0.85f, 0.64f, 1.90f, 1.50f, false },
	{ "Shooter",  0.13f, 0.70f, 1.70f, true, 0.09f, 0.34f, 1.10f, true, 0.86f, 0.64f, 1.60f, 1.70f, false },
	{ "Action",   0.13f, 0.70f, 1.70f, true, 0.09f, 0.34f, 1.00f, true, 0.85f, 0.63f, 1.80f, 1.60f, false },
	{ "Fighting", 0.13f, 0.70f, 1.50f, false, 0.13f, 0.64f, 1.80f, true, 0.85f, 0.62f, 1.80f, 1.40f, false },
	{ "RPG",      0.13f, 0.72f, 1.50f, true, 0.10f, 0.36f, 1.50f, true, 0.86f, 0.62f, 1.50f, 1.40f, false },
	{ "Sports",   0.13f, 0.70f, 1.70f, true, 0.09f, 0.34f, 1.10f, true, 0.85f, 0.63f, 1.80f, 1.50f, false },
};

int Psp2PresetIndex(std::string_view name) {
	for (int i = 0; i < (int)ARRAY_SIZE(g_psp2Presets); i++) {
		if (equalsNoCase(name, g_psp2Presets[i].name)) return i;
	}
	return -1;
}

// Known titles, matched on the game's own title from PARAM.SFO.
int Psp2PresetForTitle(const std::string &title) {
	std::string t;
	for (char c : title) t.push_back((char)tolower((unsigned char)c));
	struct { const char *key; const char *preset; } map[] = {
		{ "burnout", "Racing" }, { "need for speed", "Racing" }, { "ridge racer", "Racing" }, { "gran turismo", "Racing" },
		{ "motorstorm", "Racing" }, { "wipeout", "Racing" }, { "midnight club", "Racing" }, { "outrun", "Racing" },
		{ "out run", "Racing" }, { "colin mcrae", "Racing" }, { "juiced", "Racing" }, { "test drive", "Racing" },
		{ "moto gp", "Racing" }, { "motogp", "Racing" }, { "mx vs", "Racing" }, { "cars", "Racing" },
		{ "grand theft auto", "Shooter" }, { "gta", "Shooter" }, { "metal gear", "Shooter" }, { "syphon filter", "Shooter" },
		{ "socom", "Shooter" }, { "resistance", "Shooter" }, { "killzone", "Shooter" }, { "battlefront", "Shooter" },
		{ "medal of honor", "Shooter" }, { "call of duty", "Shooter" }, { "ghost recon", "Shooter" }, { "splinter cell", "Shooter" },
		{ "god of war", "Action" }, { "daxter", "Action" }, { "ratchet", "Action" }, { "jak", "Action" },
		{ "prince of persia", "Action" }, { "assassin", "Action" }, { "crisis core", "Action" }, { "kingdom hearts", "Action" },
		{ "monster hunter", "Action" }, { "dissidia", "Action" }, { "god eater", "Action" }, { "gods eater", "Action" },
		{ "lego", "Action" }, { "spider-man", "Action" }, { "spiderman", "Action" }, { "dante", "Action" },
		{ "tekken", "Fighting" }, { "street fighter", "Fighting" }, { "soulcalibur", "Fighting" }, { "soul calibur", "Fighting" },
		{ "mortal kombat", "Fighting" }, { "naruto", "Fighting" }, { "dragon ball", "Fighting" }, { "bleach", "Fighting" },
		{ "blazblue", "Fighting" }, { "guilty gear", "Fighting" }, { "darkstalkers", "Fighting" }, { "king of fighters", "Fighting" },
		{ "smackdown", "Fighting" }, { "fight night", "Sports" },
		{ "final fantasy", "RPG" }, { "persona", "RPG" }, { "tactics ogre", "RPG" }, { "disgaea", "RPG" },
		{ "phantasy star", "RPG" }, { "valkyria", "RPG" }, { "ys ", "RPG" }, { "trails", "RPG" }, { "star ocean", "RPG" },
		{ "fifa", "Sports" }, { "pro evolution", "Sports" }, { "winning eleven", "Sports" }, { "nba", "Sports" },
		{ "madden", "Sports" }, { "tiger woods", "Sports" }, { "everybody's golf", "Sports" }, { "virtua tennis", "Sports" },
	};
	for (auto &m : map) {
		if (t.find(m.key) != std::string::npos) return Psp2PresetIndex(m.preset);
	}
	return -1;
}

void Psp2ApplyPresetToConfig(TouchControlConfig &tc, const Psp2Preset &p) {
	tc.touchAnalogStick.x = p.stickX; tc.touchAnalogStick.y = p.stickY; tc.touchAnalogStick.scale = p.stickScale; tc.touchAnalogStick.show = p.stick;
	tc.touchDpad.x = p.dpadX; tc.touchDpad.y = p.dpadY; tc.touchDpad.scale = p.dpadScale; tc.touchDpad.show = p.dpad;
	tc.fDpadSpacing = p.dpadScale / 1.15f;
	tc.touchActionButtonCenter.x = p.faceX; tc.touchActionButtonCenter.y = p.faceY; tc.touchActionButtonCenter.scale = p.faceScale;
	tc.fActionButtonSpacing = p.faceScale / 1.15f;
	tc.touchLKey.x = 0.06f; tc.touchLKey.y = 0.14f; tc.touchLKey.scale = p.lrScale; tc.touchLKey.show = true;
	tc.touchRKey.x = 0.94f; tc.touchRKey.y = 0.14f; tc.touchRKey.scale = p.lrScale; tc.touchRKey.show = true;
}

std::string Psp2GameTitle() {
	return g_paramSFO.IsValid() ? g_paramSFO.GetValueString("TITLE") : std::string();
}
std::string Psp2GameId() {
	return g_paramSFO.IsValid() ? g_paramSFO.GetDiscID() : std::string();
}

// Saves what changed: into the game's own settings while a game with them runs, else the main settings.
void Psp2SaveSettings() {
	if (g_Config.IsGameSpecific()) {
		g_Config.SaveGameConfig(Psp2GameId(), Psp2GameTitle());
	} else {
		g_Config.Save("psp2");
	}
}

// Applies a preset to the running game and keeps it as that game's own layout.
bool Psp2ApplyPresetForGame(int index, bool announce) {
	if (index < 0) return false;
	const std::string id = Psp2GameId();
	Psp2ApplyPresetToConfig(g_Config.touchControlsLandscape, g_psp2Presets[index]);
	if (!id.empty()) {
		if (!g_Config.IsGameSpecific()) g_Config.CreateGameConfig(id);
		g_Config.SaveGameConfig(id, Psp2GameTitle());
	}
	System_PostUIMessage(UIMessage::RECREATE_VIEWS);
	if (announce) {
		g_OSD.Show(OSDType::MESSAGE_INFO, StringFromFormat("PSP 2.0: %s controls for this game. Move or resize them in Edit touch layout.", g_psp2Presets[index].name), 4.0f);
	}
	return true;
}

bool Psp2On(const std::string &arg) {
	return arg == "on" || arg == "1" || arg == "true" || arg == "yes";
}

}  // namespace

// Called by EmuScreen when a game starts: known top titles get their tuned layout once, saved as the
// game's own settings, unless the game already has settings of its own.
void Psp2ApplyTitlePreset() {
	const std::string id = Psp2GameId();
	if (id.empty() || g_Config.IsGameSpecific() || g_Config.HasGameConfig(id)) return;
	Psp2ApplyPresetForGame(Psp2PresetForTitle(Psp2GameTitle()), true);
}

void Psp2RunCommand(const std::string &command) {
	std::string verb = command, arg;
	size_t sp = command.find(' ');
	if (sp != std::string::npos) {
		verb = command.substr(0, sp);
		arg = command.substr(sp + 1);
	}
	const bool inGame = PSP_IsInited();
	INFO_LOG(Log::System, "PSP 2.0 command: %s", command.c_str());

	if (verb == "save" || verb == "autosave") {
		if (!inGame) return;
		// The fifth slot is the AI helper's automatic save, so manual saves in slots 1-4 stay untouched.
		int slot = verb == "autosave" ? 4 : g_Config.iCurrentStateSlot;
		SaveState::SaveSlot(SaveState::GetGamePrefix(g_paramSFO), slot, [verb](SaveState::Status status, std::string_view message, std::string_view) {
			if (status == SaveState::Status::SUCCESS) {
				g_OSD.Show(OSDType::MESSAGE_SUCCESS, verb == "autosave" ? "PSP 2.0: auto-saved" : "PSP 2.0: saved", 2.0f);
			} else if (!message.empty()) {
				g_OSD.Show(OSDType::MESSAGE_WARNING, std::string(message), 3.0f);
			}
		});
	} else if (verb == "load" || verb == "loadauto") {
		if (!inGame) return;
		int slot = verb == "loadauto" ? 4 : g_Config.iCurrentStateSlot;
		std::string prefix = SaveState::GetGamePrefix(g_paramSFO);
		if (!SaveState::HasSaveInSlot(prefix, slot)) {
			g_OSD.Show(OSDType::MESSAGE_WARNING, "PSP 2.0: no save in that slot yet", 3.0f);
			return;
		}
		SaveState::LoadSlot(prefix, slot, [](SaveState::Status status, std::string_view message, std::string_view) {
			if (status != SaveState::Status::SUCCESS && !message.empty()) {
				g_OSD.Show(OSDType::MESSAGE_WARNING, std::string(message), 3.0f);
			}
		});
	} else if (verb == "shot") {
		// The AI helper's view of the game: a JPG written beside, then renamed, so it's never read half-written.
		if (!inGame || arg.empty()) return;
		Path finalPath(arg);
		Path tmpPath(arg + ".tmp");
		ScheduleScreenshot(tmpPath, ScreenshotFormat::JPG, ScreenshotType::Display, 1024, [tmpPath, finalPath](ScreenshotResult result) {
			if (result == ScreenshotResult::Success) {
				File::Rename(tmpPath, finalPath);
			}
		});
	} else if (verb == "res") {
		int res = atoi(arg.c_str());
		if (res < 1 || res > 10) return;
		g_Config.iInternalResolution = res;
		System_PostUIMessage(UIMessage::GPU_RENDER_RESIZED);
		Psp2SaveSettings();
		g_OSD.Show(OSDType::MESSAGE_INFO, StringFromFormat("PSP 2.0: rendering at %dx PSP", res), 2.0f);
	} else if (verb == "remaster") {
		if (Psp2On(arg)) {
			g_Config.vPostShaderNames = { "Bloom", "ColorCorrection", "FSR-RCAS" };
			g_Config.bTexHardwareScaling = true;
			g_Config.sTextureShaderName = "TexNNEDI3NNS16Single";
		} else {
			g_Config.vPostShaderNames.clear();
			g_Config.bTexHardwareScaling = false;
			g_Config.sTextureShaderName = "Off";
		}
		System_PostUIMessage(UIMessage::POSTSHADER_UPDATED);
		System_PostUIMessage(UIMessage::GPU_CONFIG_CHANGED);
		Psp2SaveSettings();
		g_OSD.Show(OSDType::MESSAGE_INFO, Psp2On(arg) ? "PSP 2.0: Remastered look on" : "PSP 2.0: Remastered look off", 2.0f);
	} else if (verb == "ff") {
		if (inGame) PSP_CoreParameter().fastForward = Psp2On(arg);
	} else if (verb == "fps") {
		if (Psp2On(arg)) g_Config.iShowStatusFlags |= (int)ShowStatusFlags::FPS_COUNTER;
		else g_Config.iShowStatusFlags &= ~(int)ShowStatusFlags::FPS_COUNTER;
		Psp2SaveSettings();
	} else if (verb == "touch") {
		g_Config.bShowTouchControls = Psp2On(arg);
		System_PostUIMessage(UIMessage::RECREATE_VIEWS);
		Psp2SaveSettings();
	} else if (verb == "opacity") {
		int v = atoi(arg.c_str());
		if (v < 0 || v > 100) return;
		g_Config.iTouchButtonOpacity = v;
		System_PostUIMessage(UIMessage::RECREATE_VIEWS);
		Psp2SaveSettings();
	} else if (verb == "tilt") {
		g_Config.bTiltInputEnabled = Psp2On(arg);
		Psp2SaveSettings();
		g_OSD.Show(OSDType::MESSAGE_INFO, Psp2On(arg) ? "PSP 2.0: tilt steering on" : "PSP 2.0: tilt steering off", 2.0f);
	} else if (verb == "preset") {
		int index = Psp2PresetIndex(arg);
		if (index < 0) return;
		if (inGame) {
			Psp2ApplyPresetForGame(index, true);
		} else {
			Psp2ApplyPresetToConfig(g_Config.touchControlsLandscape, g_psp2Presets[index]);
			g_Config.Save("psp2");
		}
	} else if (verb == "layout") {
		if (g_screenManager) {
			g_screenManager->push(new TouchControlLayoutScreen(inGame ? PSP_CoreParameter().fileToStart : Path()));
		}
	} else if (verb == "pause") {
		System_PostUIMessage(UIMessage::REQUEST_GAME_PAUSE);
	} else if (verb == "osd") {
		if (!arg.empty()) g_OSD.Show(OSDType::MESSAGE_INFO, arg, 4.0f);
	}
}
