package org.psp2.launcher;

import android.graphics.Bitmap;
import android.net.Uri;

/** One game (or homebrew app) found in the games folder. */
final class Game {
	final Uri uri;
	final String fileName;
	final String format;   // ISO, CSO, CHD, PBP, ELF, PRX, ZIP
	final long size;
	String title;
	String discId = "";
	String kind = "";      // "PSP game", "PS1 classic", "Homebrew", ...
	Bitmap icon;           // ICON0 from the game, if it has one
	boolean metaLoaded;
	String lastNote = "";  // AI summary of the last save, from the in-game agent

	Game(Uri uri, String fileName, String format, long size) {
		this.uri = uri;
		this.fileName = fileName;
		this.format = format;
		this.size = size;
		this.title = GameScanner.prettyName(fileName);
	}

	String meta() {
		if (lastNote != null && !lastNote.isEmpty()) return "Last time: " + lastNote;
		StringBuilder sb = new StringBuilder();
		sb.append(kind.isEmpty() ? "PSP" : kind);
		sb.append("  ·  ").append(format);
		if (size > 0) sb.append("  ·  ").append(formatSize(size));
		if (!discId.isEmpty()) sb.append("  ·  ").append(discId);
		return sb.toString();
	}

	static String formatSize(long bytes) {
		if (bytes >= 1L << 30) return String.format(java.util.Locale.US, "%.1f GB", bytes / (double) (1L << 30));
		if (bytes >= 1L << 20) return String.format(java.util.Locale.US, "%.0f MB", bytes / (double) (1L << 20));
		return String.format(java.util.Locale.US, "%.0f KB", bytes / 1024.0);
	}
}
