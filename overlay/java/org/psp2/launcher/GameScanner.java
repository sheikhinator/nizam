package org.psp2.launcher;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Finds every game in the chosen folder and its subfolders: ISO, CSO, CHD, EBOOT/PBP, ELF/PRX and ZIP. */
final class GameScanner {
	private GameScanner() {}

	static final int MAX_DEPTH = 6;
	static final int MAX_GAMES = 2000;

	static List<Game> scan(ContentResolver cr, Uri tree) {
		List<Game> out = new ArrayList<>();
		String rootId = DocumentsContract.getTreeDocumentId(tree);
		walk(cr, tree, rootId, 0, out);
		Collections.sort(out, (a, b) -> a.title.compareToIgnoreCase(b.title));
		return out;
	}

	private static void walk(ContentResolver cr, Uri tree, String docId, int depth, List<Game> out) {
		if (depth > MAX_DEPTH || out.size() >= MAX_GAMES) return;
		Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId);
		String[] cols = { DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
				DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE };
		List<String[]> dirs = new ArrayList<>();
		try (Cursor c = cr.query(children, cols, null, null, null)) {
			if (c == null) return;
			while (c.moveToNext()) {
				String id = c.getString(0), name = c.getString(1), mime = c.getString(2);
				long size = c.isNull(3) ? 0 : c.getLong(3);
				if (name == null) continue;
				if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
					// Skip system and save folders, they never hold games and can be huge.
					String n = name.toUpperCase(Locale.US);
					if (n.startsWith(".") || n.equals("ANDROID") || n.equals("SAVEDATA") || n.equals("PPSSPP_STATE")
							|| n.equals("TEXTURES") || n.equals("CHEATS") || n.equals("SYSTEM") || n.equals("NAND")) continue;
					dirs.add(new String[] { id, name });
					continue;
				}
				String fmt = formatOf(name);
				if (fmt == null) continue;
				out.add(new Game(DocumentsContract.buildDocumentUriUsingTree(tree, id), name, fmt, size));
			}
		} catch (Exception e) {
			return;
		}
		for (String[] d : dirs) walk(cr, tree, d[0], depth + 1, out);
	}

	static String formatOf(String name) {
		String n = name.toLowerCase(Locale.US);
		int dot = n.lastIndexOf('.');
		if (dot < 0) return null;
		switch (n.substring(dot + 1)) {
			case "iso": return "ISO";
			case "cso": return "CSO";
			case "chd": return "CHD";
			case "pbp": return "PBP";
			case "elf": return "ELF";
			case "prx": return n.contains("eboot") ? "PRX" : null;  // Plugins aren't games.
			case "zip": return "ZIP";
			case "vpk": return "VPK";   // Vita games, shown under Vita
			case "bin": return "BIN";   // PS2 CD images, shown under PS2
			case "zso": return "ZSO";   // compressed PS2 discs
			default: return null;
		}
	}

	/**
	 * Which console an ISO is for, from the names in its root folder: "PS2", "PS3" or "PSP".
	 * Compressed images can't be looked into cheaply, so a CHD over 1.9 GB counts as PS2.
	 */
	static String consoleOf(ContentResolver cr, Game g) {
		switch (g.format) {
			case "VPK": return "VITA";
			case "BIN": case "ZSO": return "PS2";
			case "CHD": return g.size > 1_900_000_000L ? "PS2" : "PSP";
			case "ISO": break;
			default: return "PSP";
		}
		try (android.os.ParcelFileDescriptor pfd = cr.openFileDescriptor(g.uri, "r");
			 java.io.FileInputStream in = new java.io.FileInputStream(pfd.getFileDescriptor())) {
			java.nio.channels.FileChannel ch = in.getChannel();
			java.nio.ByteBuffer pvd = java.nio.ByteBuffer.allocate(2048).order(java.nio.ByteOrder.LITTLE_ENDIAN);
			ch.read(pvd, 16L * 2048);
			byte[] b = pvd.array();
			if (b[1] != 'C' || b[2] != 'D' || b[3] != '0' || b[4] != '0' || b[5] != '1') return "PSP";
			long lba = pvd.getInt(156 + 2) & 0xffffffffL;
			int len = Math.min(pvd.getInt(156 + 10), 64 * 1024);
			if (len <= 0) return "PSP";
			java.nio.ByteBuffer dir = java.nio.ByteBuffer.allocate(len);
			ch.read(dir, lba * 2048);
			byte[] d = dir.array();
			int pos = 0;
			while (pos < len) {
				int rl = d[pos] & 0xff;
				if (rl == 0) { pos = (pos / 2048 + 1) * 2048; continue; }
				if (pos + 33 > len) break;
				int nl = d[pos + 32] & 0xff;
				if (pos + 33 + nl > len) break;
				String name = new String(d, pos + 33, nl, "US-ASCII").toUpperCase(Locale.US);
				int semi = name.indexOf(';');
				if (semi >= 0) name = name.substring(0, semi);
				if (name.equals("PS3_GAME") || name.equals("PS3_DISC.SFB")) return "PS3";
				if (name.equals("SYSTEM.CNF")) return "PS2";
				if (name.equals("PSP_GAME") || name.equals("UMD_DATA.BIN")) return "PSP";
				pos += rl;
			}
		} catch (Exception ignored) {
		}
		return "PSP";
	}

	/** "God_of_War-Ghost_of_Sparta (USA).iso" -> "God of War Ghost of Sparta (USA)" */
	static String prettyName(String fileName) {
		String n = fileName;
		int dot = n.lastIndexOf('.');
		if (dot > 0) n = n.substring(0, dot);
		if (n.equalsIgnoreCase("EBOOT")) return "Homebrew";
		return n.replace('_', ' ').trim();
	}
}
