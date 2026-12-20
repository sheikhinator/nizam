package org.psp2.launcher;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.ParcelFileDescriptor;

import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * Reads a game's title, disc ID and icon straight from the file, the way the PSP's own menu does:
 * PARAM.SFO and ICON0.PNG from inside ISO/CSO discs and EBOOT.PBP files. Read-only, a few KB per game.
 */
final class GameMeta {
	private GameMeta() {}

	static void load(ContentResolver cr, Game g) {
		g.metaLoaded = true;
		try (ParcelFileDescriptor pfd = cr.openFileDescriptor(g.uri, "r")) {
			if (pfd == null) return;
			try (FileInputStream in = new FileInputStream(pfd.getFileDescriptor())) {
				FileChannel ch = in.getChannel();
				switch (g.format) {
					case "PBP": readPbp(ch, g); break;
					case "ISO": readDisc(new IsoSectors(ch), g); break;
					case "CSO": readDisc(new CsoSectors(ch), g); break;
					case "ELF": case "PRX": g.kind = "Homebrew"; break;
					case "ZIP": g.kind = "Zipped game"; break;
					case "CHD": g.kind = "PSP game"; break;
					default: break;
				}
			}
		} catch (Exception e) {
			// Unreadable or unusual file: keep the file name as the title.
		}
	}

	// ---------- PBP (EBOOT.PBP: homebrew, PSN games, PS1 classics) ----------
	private static void readPbp(FileChannel ch, Game g) throws IOException {
		ByteBuffer h = readAt(ch, 0, 40);
		if (h == null || h.getInt(0) != 0x50425000) return;  // "\0PBP"
		int sfoOff = h.getInt(8), icon0Off = h.getInt(12), icon1Off = h.getInt(16);
		if (icon0Off > sfoOff && icon0Off - sfoOff < 65536) {
			ByteBuffer sfo = readAt(ch, sfoOff, icon0Off - sfoOff);
			if (sfo != null) applySfo(sfo, g);
		}
		if (icon1Off > icon0Off && icon1Off - icon0Off < 4 * 1024 * 1024) {
			ByteBuffer png = readAt(ch, icon0Off, icon1Off - icon0Off);
			if (png != null) g.icon = decode(png);
		}
		if (g.kind.isEmpty()) g.kind = "Homebrew";
	}

	// ---------- ISO 9660 discs, plain or CSO-compressed ----------
	interface Sectors { ByteBuffer read(long lba, int count) throws IOException; }

	static final class IsoSectors implements Sectors {
		final FileChannel ch;
		IsoSectors(FileChannel ch) { this.ch = ch; }
		public ByteBuffer read(long lba, int count) throws IOException { return readAt(ch, lba * 2048, count * 2048); }
	}

	static final class CsoSectors implements Sectors {
		final FileChannel ch;
		final int blockSize, align;
		final long total;
		CsoSectors(FileChannel ch) throws IOException {
			this.ch = ch;
			ByteBuffer h = readAt(ch, 0, 24);
			if (h == null || h.getInt(0) != 0x4F534943) throw new IOException("not CSO");  // "CISO"
			total = h.getLong(8);
			blockSize = h.getInt(16);
			align = h.get(21) & 0xFF;
			if (blockSize != 2048) throw new IOException("unusual CSO block size");
		}
		public ByteBuffer read(long lba, int count) throws IOException {
			ByteBuffer out = ByteBuffer.allocate(count * 2048).order(ByteOrder.LITTLE_ENDIAN);
			ByteBuffer idx = readAt(ch, 24 + lba * 4, (count + 1) * 4);
			if (idx == null) return null;
			for (int i = 0; i < count; i++) {
				long a = idx.getInt(i * 4) & 0xFFFFFFFFL, b = idx.getInt(i * 4 + 4) & 0xFFFFFFFFL;
				boolean plain = (a & 0x80000000L) != 0;
				long pos = (a & 0x7FFFFFFFL) << align, end = (b & 0x7FFFFFFFL) << align;
				int len = (int) Math.min(Math.max(end - pos, 0), 2048 + 1024);
				ByteBuffer raw = readAt(ch, pos, plain ? 2048 : len);
				if (raw == null) return null;
				byte[] block = new byte[2048];
				if (plain) {
					raw.get(block, 0, Math.min(2048, raw.remaining()));
				} else {
					Inflater inf = new Inflater(true);
					byte[] src = new byte[raw.remaining()];
					raw.get(src);
					inf.setInput(src);
					try { inf.inflate(block); } catch (DataFormatException e) { throw new IOException(e); } finally { inf.end(); }
				}
				out.put(block);
			}
			out.flip();
			return out;
		}
	}

	private static void readDisc(Sectors s, Game g) throws IOException {
		ByteBuffer pvd = s.read(16, 1);
		if (pvd == null || pvd.get(0) != 1 || pvd.get(1) != 'C' || pvd.get(2) != 'D') return;
		long rootLba = pvd.getInt(156 + 2) & 0xFFFFFFFFL;
		int rootLen = pvd.getInt(156 + 10);
		long[] pspGame = findEntry(s, rootLba, rootLen, "PSP_GAME");
		g.kind = "PSP game";
		if (pspGame == null) return;
		long[] sfo = findEntry(s, pspGame[0], (int) pspGame[1], "PARAM.SFO");
		if (sfo != null && sfo[1] < 65536) {
			ByteBuffer b = s.read(sfo[0], (int) ((sfo[1] + 2047) / 2048));
			if (b != null) { b.limit((int) sfo[1]); applySfo(b.slice().order(ByteOrder.LITTLE_ENDIAN), g); }
		}
		long[] icon = findEntry(s, pspGame[0], (int) pspGame[1], "ICON0.PNG");
		if (icon != null && icon[1] < 4 * 1024 * 1024) {
			ByteBuffer b = s.read(icon[0], (int) ((icon[1] + 2047) / 2048));
			if (b != null) { b.limit((int) icon[1]); g.icon = decode(b); }
		}
	}

	/** Returns {lba, length} of a named entry in a directory, or null. */
	private static long[] findEntry(Sectors s, long dirLba, int dirLen, String name) throws IOException {
		int sectors = Math.min((dirLen + 2047) / 2048, 64);
		ByteBuffer d = s.read(dirLba, sectors);
		if (d == null) return null;
		int pos = 0, limit = Math.min(d.limit(), dirLen);
		while (pos < limit) {
			int len = d.get(pos) & 0xFF;
			if (len == 0) {  // Records don't cross sectors: skip to the next one.
				pos = (pos / 2048 + 1) * 2048;
				continue;
			}
			int nameLen = d.get(pos + 32) & 0xFF;
			byte[] nb = new byte[nameLen];
			for (int i = 0; i < nameLen; i++) nb[i] = d.get(pos + 33 + i);
			String n = new String(nb, StandardCharsets.US_ASCII);
			int semi = n.indexOf(';');
			if (semi >= 0) n = n.substring(0, semi);
			if (n.equalsIgnoreCase(name)) {
				return new long[] { d.getInt(pos + 2) & 0xFFFFFFFFL, d.getInt(pos + 10) & 0xFFFFFFFFL };
			}
			pos += len;
		}
		return null;
	}

	// ---------- PARAM.SFO ----------
	private static void applySfo(ByteBuffer b, Game g) {
		b.order(ByteOrder.LITTLE_ENDIAN);
		if (b.limit() < 20 || b.getInt(0) != 0x46535000) return;  // "\0PSF"
		int keyTable = b.getInt(8), dataTable = b.getInt(12), count = b.getInt(16);
		for (int i = 0; i < count && i < 64; i++) {
			int e = 20 + i * 16;
			if (e + 16 > b.limit()) break;
			int keyOff = b.getShort(e) & 0xFFFF;
			int fmt = b.getShort(e + 2) & 0xFFFF;
			int len = b.getInt(e + 4);
			int dataOff = b.getInt(e + 12);
			String key = cstr(b, keyTable + keyOff, 64);
			if (fmt == 0x0204 || fmt == 0x0004) {
				String val = cstr(b, dataTable + dataOff, len);
				if (key.equals("TITLE") && !val.trim().isEmpty()) g.title = val.trim();
				else if (key.equals("DISC_ID")) g.discId = val.trim();
				else if (key.equals("CATEGORY")) {
					if (val.equals("ME")) g.kind = "PS1 classic";
					else if (val.equals("UG") || val.equals("EG")) g.kind = "PSP game";
					else if (val.equals("MG")) g.kind = "Homebrew";
				}
			}
		}
	}

	private static String cstr(ByteBuffer b, int off, int max) {
		if (off < 0 || off >= b.limit()) return "";
		int end = off;
		while (end < b.limit() && end - off < max && b.get(end) != 0) end++;
		byte[] out = new byte[end - off];
		for (int i = 0; i < out.length; i++) out[i] = b.get(off + i);
		return new String(out, StandardCharsets.UTF_8);
	}

	private static Bitmap decode(ByteBuffer png) {
		byte[] data = new byte[png.remaining()];
		png.get(data);
		return BitmapFactory.decodeByteArray(data, 0, data.length);
	}

	static ByteBuffer readAt(FileChannel ch, long pos, int len) throws IOException {
		if (len <= 0 || len > 16 * 1024 * 1024) return null;
		ByteBuffer b = ByteBuffer.allocate(len).order(ByteOrder.LITTLE_ENDIAN);
		while (b.hasRemaining()) {
			int r = ch.read(b, pos + b.position());
			if (r <= 0) break;
		}
		b.flip();
		return b.limit() == 0 ? null : b;
	}
}
