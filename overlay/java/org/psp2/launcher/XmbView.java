package org.psp2.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.GestureDetector;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * The PSP 2.0 home screen, in the "PSP era reborn" style: deep red waves, a row of categories, and the
 * selected item on a frosted glass card. Drawn by hand on a Canvas and animated every display frame,
 * so it runs at the screen's full refresh rate (up to 144 Hz on the GT 50 Pro).
 */
final class XmbView extends View {
	static final int RED = 0xFFE8263A;

	interface Host {
		List<Category> categories();
		void onActivate(Item item);
		String footer();
		int batteryPercent();
	}

	private final Host host;
	private int cat = 1;               // Selected category (Game).
	private float catAnim = 1f;        // Animated position of the category row.
	private float itemAnim = 0f;       // Animated position of the item list.
	private final long startNanos = System.nanoTime();
	private final Typeface display, body, bodyBold;
	private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
	private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
	private final Path wave = new Path();
	private final GestureDetector gestures;
	private float scrollX, scrollY;
	private LinearGradient bgGrad;
	private RadialGradient glow;
	private int lastW, lastH;
	private final SimpleDateFormat clock = new SimpleDateFormat("h:mm a", Locale.getDefault());

	XmbView(Context ctx, Host host, Typeface display) {
		super(ctx);
		this.host = host;
		this.display = display != null ? display : Typeface.create("sans-serif-medium", Typeface.BOLD);
		this.body = Typeface.create("sans-serif", Typeface.NORMAL);
		this.bodyBold = Typeface.create("sans-serif-medium", Typeface.NORMAL);
		stroke.setStyle(Paint.Style.STROKE);
		stroke.setStrokeCap(Paint.Cap.ROUND);
		stroke.setStrokeJoin(Paint.Join.ROUND);
		setFocusable(true);
		setFocusableInTouchMode(true);
		setHapticFeedbackEnabled(true);
		gestures = new GestureDetector(ctx, new Gestures());
	}

	// ------------------------------------------------------------------ drawing

	@Override
	protected void onDraw(Canvas c) {
		final int w = getWidth(), h = getHeight();
		final float d = h / 1080f;   // Layout unit: the design is drawn for a 1080-pixel-tall screen.
		final float t = (System.nanoTime() - startNanos) / 1e9f;
		final List<Category> cats = host.categories();
		if (cats.isEmpty()) return;
		cat = Math.max(0, Math.min(cat, cats.size() - 1));
		Category cur = cats.get(cat);
		cur.selected = Math.max(0, Math.min(cur.selected, Math.max(0, cur.items.size() - 1)));

		// Ease the row and list towards the selection.
		catAnim += (cat - catAnim) * 0.22f;
		itemAnim += (cur.selected - itemAnim) * 0.24f;

		drawBackground(c, w, h, d, t);
		drawStatusBar(c, w, d);

		// Category row.
		final float rowY = 300 * d, selX = w * 0.30f, gap = 230 * d;
		for (int i = 0; i < cats.size(); i++) {
			float x = selX + (i - catAnim) * gap;
			if (x < -gap || x > w + gap) continue;
			boolean sel = i == cat;
			float dist = Math.min(1f, Math.abs(i - catAnim));
			float size = (sel ? 104 : 78) * d - dist * 6 * d;
			int alpha = sel ? 255 : 150;
			if (sel) {
				p.setStyle(Paint.Style.FILL);
				p.setShader(new RadialGradient(x, rowY, 120 * d, 0x55FF4A5E, 0x00FF4A5E, Shader.TileMode.CLAMP));
				c.drawCircle(x, rowY, 120 * d, p);
				p.setShader(null);
			}
			stroke.setColor(Color.argb(alpha, 255, 255, 255));
			stroke.setStrokeWidth((sel ? 5.5f : 4.5f) * d);
			Icons.draw(c, cats.get(i).icon, x, rowY, size, stroke);
			if (sel) {
				text(c, cats.get(i).name, x, rowY + 95 * d, 34 * d, display, 0xFFFFFFFF, Paint.Align.CENTER);
			}
		}

		// Items of the selected category: the selected one on a glass card, the next ones as rows below.
		final float cardX = selX - 70 * d, cardY = 430 * d, cardW = Math.min(1180 * d, w - cardX - 420 * d), cardH = 230 * d;
		List<Item> items = cur.items;
		if (items.isEmpty()) {
			text(c, "Nothing here yet", cardX + 40 * d, cardY + 80 * d, 36 * d, body, 0xB0FFFFFF, Paint.Align.LEFT);
		} else {
			// Rows after the card.
			float rowTop = cardY + cardH + 30 * d;
			for (int i = cur.selected + 1; i < items.size(); i++) {
				float y = rowTop + (i - cur.selected - 1) * 96 * d - (itemAnim - cur.selected) * 96 * d;
				if (y > h) break;
				int a = Math.max(40, 220 - (i - cur.selected - 1) * 45);
				drawRow(c, items.get(i), cardX + 40 * d, y, d, a);
			}
			// Rows before the card fade out upwards, under the category row.
			for (int i = cur.selected - 1; i >= 0 && i >= cur.selected - 1; i--) {
				float y = cardY - 96 * d * (cur.selected - i) + 20 * d;
				if (y < rowY + 120 * d) break;
				drawRow(c, items.get(i), cardX + 40 * d, y, d, 90);
			}
			drawCard(c, items.get(cur.selected), cardX, cardY, cardW, cardH, d);
		}

		drawInfoPanel(c, w, h, d);
		drawHints(c, w, h, d);
		postInvalidateOnAnimation();   // Keep the waves moving at the display's refresh rate.
	}

	private void drawBackground(Canvas c, int w, int h, float d, float t) {
		if (bgGrad == null || w != lastW || h != lastH) {
			bgGrad = new LinearGradient(0, 0, w * 0.3f, h, 0xFF7A0F22, 0xFF120408, Shader.TileMode.CLAMP);
			glow = new RadialGradient(w * 0.78f, h * 0.18f, h * 0.9f, 0x40FF5A6E, 0x00FF5A6E, Shader.TileMode.CLAMP);
			lastW = w; lastH = h;
		}
		p.setStyle(Paint.Style.FILL);
		p.setShader(bgGrad);
		c.drawRect(0, 0, w, h, p);
		p.setShader(glow);
		c.drawRect(0, 0, w, h, p);
		p.setShader(null);

		// Three slow ribbons, like the PSP's own menu wave.
		for (int k = 0; k < 3; k++) {
			float base = h * (0.62f + k * 0.07f);
			float amp = h * (0.07f - k * 0.015f);
			float speed = 0.22f + k * 0.07f;
			wave.reset();
			int steps = 64;
			for (int i = 0; i <= steps; i++) {
				float x = w * i / (float) steps;
				float y = base + (float) (Math.sin(x / w * 6.28 * (1.1 + k * 0.35) + t * speed + k * 1.7) * amp
						+ Math.sin(x / w * 12.5 + t * speed * 1.6 + k) * amp * 0.25);
				if (i == 0) wave.moveTo(x, y); else wave.lineTo(x, y);
			}
			Path fill = new Path(wave);
			fill.lineTo(w, h);
			fill.lineTo(0, h);
			fill.close();
			p.setColor(Color.argb(14 + k * 6, 255, 255, 255));
			c.drawPath(fill, p);
			stroke.setColor(Color.argb(60 - k * 12, 255, 255, 255));
			stroke.setStrokeWidth(2.2f * d);
			c.drawPath(wave, stroke);
		}
	}

	private void drawStatusBar(Canvas c, int w, float d) {
		// Logo: white handheld outline with a red screen.
		float lx = 60 * d, ly = 52 * d, s = 0.55f * d;
		stroke.setColor(0xFFFFFFFF);
		stroke.setStrokeWidth(5 * s);
		c.drawRoundRect(new RectF(lx, ly, lx + 120 * s, ly + 56 * s), 28 * s, 28 * s, stroke);
		p.setStyle(Paint.Style.FILL);
		p.setColor(RED);
		c.drawRoundRect(new RectF(lx + 34 * s, ly + 12 * s, lx + 86 * s, ly + 44 * s), 5 * s, 5 * s, p);
		p.setColor(0xFFFFFFFF);
		c.drawCircle(lx + 17 * s, ly + 28 * s, 6 * s, p);
		c.drawCircle(lx + 103 * s, ly + 28 * s, 6 * s, p);
		text(c, "PSP 2.0", lx + 140 * s, ly + 41 * s, 30 * d, display, 0xFFFFFFFF, Paint.Align.LEFT);

		String right = clock.format(new Date());
		int batt = host.batteryPercent();
		if (batt >= 0) right += "     " + batt + "%";
		text(c, right, w - 60 * d, ly + 41 * s, 30 * d, bodyBold, 0xE6FFFFFF, Paint.Align.RIGHT);
	}

	private void drawCard(Canvas c, Item it, float x, float y, float cw, float ch, float d) {
		RectF r = new RectF(x, y, x + cw, y + ch);
		float rad = 34 * d;
		// Frosted glass: translucent fill, soft top highlight, hairline border.
		p.setStyle(Paint.Style.FILL);
		p.setShader(new LinearGradient(0, y, 0, y + ch, 0x33FFFFFF, 0x14FFFFFF, Shader.TileMode.CLAMP));
		c.drawRoundRect(r, rad, rad, p);
		p.setShader(null);
		stroke.setColor(0x40FFFFFF);
		stroke.setStrokeWidth(2 * d);
		c.drawRoundRect(r, rad, rad, stroke);

		// Art: the game's own icon, or a drawn tile.
		float pad = 25 * d, artH = ch - pad * 2, artW = it.game != null ? artH * 144f / 80f : artH;
		RectF art = new RectF(x + pad, y + pad, x + pad + artW, y + pad + artH);
		Bitmap icon = it.game != null ? it.game.icon : null;
		if (icon != null) {
			BitmapShader bs = new BitmapShader(icon, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
			Matrix m = new Matrix();
			m.setRectToRect(new RectF(0, 0, icon.getWidth(), icon.getHeight()), art, Matrix.ScaleToFit.FILL);
			bs.setLocalMatrix(m);
			p.setShader(bs);
			c.drawRoundRect(art, 18 * d, 18 * d, p);
			p.setShader(null);
		} else {
			p.setShader(new LinearGradient(art.left, art.top, art.right, art.bottom, 0xFF5A0C1C, 0xFF1C060C, Shader.TileMode.CLAMP));
			c.drawRoundRect(art, 18 * d, 18 * d, p);
			p.setShader(null);
			stroke.setColor(0xE6FFFFFF);
			stroke.setStrokeWidth(4.5f * d);
			Icons.draw(c, it.icon, art.centerX(), art.centerY(), Math.min(art.width(), art.height()) * 0.55f, stroke);
		}
		stroke.setColor(0x33FFFFFF);
		stroke.setStrokeWidth(1.5f * d);
		c.drawRoundRect(art, 18 * d, 18 * d, stroke);

		float tx = art.right + 34 * d, maxW = r.right - tx - 30 * d;
		text(c, ellipsize(it.title(), 46 * d, display, maxW), tx, y + 92 * d, 46 * d, display, 0xFFFFFFFF, Paint.Align.LEFT);
		String sub = it.sub();
		if (sub != null) text(c, ellipsize(sub, 28 * d, body, maxW), tx, y + 140 * d, 28 * d, body, 0xC8FFFFFF, Paint.Align.LEFT);
		// "✕ Play" hint in the corner.
		String verb = it.game != null ? "Play" : "Open";
		float hx = r.right - 40 * d, hy = r.bottom - 34 * d;
		float tw = measure(verb, 28 * d, bodyBold);
		text(c, verb, hx, hy, 28 * d, bodyBold, 0xFFFFFFFF, Paint.Align.RIGHT);
		drawCross(c, hx - tw - 30 * d, hy - 10 * d, 15 * d, d);
	}

	private void drawRow(Canvas c, Item it, float x, float y, float d, int alpha) {
		stroke.setColor(Color.argb(alpha, 255, 255, 255));
		stroke.setStrokeWidth(3.5f * d);
		Bitmap icon = it.game != null ? it.game.icon : null;
		if (icon != null) {
			RectF art = new RectF(x, y - 28 * d, x + 100 * d, y + 28 * d);
			p.setAlpha(alpha);
			c.drawBitmap(icon, null, art, p);
			p.setAlpha(255);
		} else {
			Icons.draw(c, it.icon, x + 50 * d, y, 52 * d, stroke);
		}
		text(c, ellipsize(it.title(), 34 * d, bodyBold, 900 * d), x + 130 * d, y + 12 * d, 34 * d, bodyBold, Color.argb(alpha, 255, 255, 255), Paint.Align.LEFT);
	}

	private void drawInfoPanel(Canvas c, int w, int h, float d) {
		String footer = host.footer();
		if (footer == null || footer.isEmpty()) return;
		String[] lines = footer.split("\n");
		float pw = 360 * d, ph = (60 + lines.length * 46) * d;
		RectF r = new RectF(w - pw - 60 * d, 430 * d, w - 60 * d, 430 * d + ph);
		p.setStyle(Paint.Style.FILL);
		p.setColor(0x1FFFFFFF);
		c.drawRoundRect(r, 28 * d, 28 * d, p);
		stroke.setColor(0x30FFFFFF);
		stroke.setStrokeWidth(1.5f * d);
		c.drawRoundRect(r, 28 * d, 28 * d, stroke);
		for (int i = 0; i < lines.length; i++) {
			String[] kv = lines[i].split("\t");
			float y = r.top + 56 * d + i * 46 * d;
			text(c, kv[0], r.left + 30 * d, y, 26 * d, body, 0xB0FFFFFF, Paint.Align.LEFT);
			if (kv.length > 1) text(c, kv[1], r.right - 30 * d, y, 26 * d, bodyBold, 0xFFFFFFFF, Paint.Align.RIGHT);
		}
	}

	private void drawHints(Canvas c, int w, int h, float d) {
		float y = h - 60 * d;
		float x = w - 60 * d;
		x = hint(c, "Back", x, y, d, false, "○");
		x = hint(c, "Select", x - 50 * d, y, d, true, null);
		// L / R pills at the top corners, where the GT 50 Pro's shoulder triggers sit.
		pill(c, "L", 60 * d, 140 * d, d);
		pill(c, "R", w - 60 * d - 64 * d, 140 * d, d);
		text(c, "Switch category", w / 2f, h - 60 * d, 24 * d, body, 0x80FFFFFF, Paint.Align.CENTER);
	}

	private float hint(Canvas c, String label, float right, float y, float d, boolean cross, String sym) {
		float tw = measure(label, 28 * d, bodyBold);
		text(c, label, right, y, 28 * d, bodyBold, 0xE6FFFFFF, Paint.Align.RIGHT);
		float sx = right - tw - 30 * d;
		if (cross) {
			drawCross(c, sx, y - 10 * d, 15 * d, d);
		} else {
			stroke.setColor(0xE6FFFFFF);
			stroke.setStrokeWidth(3.5f * d);
			c.drawCircle(sx, y - 10 * d, 15 * d, stroke);
		}
		return sx - 30 * d;
	}

	private void drawCross(Canvas c, float cx, float cy, float r, float d) {
		stroke.setColor(0xE6FFFFFF);
		stroke.setStrokeWidth(3.5f * d);
		c.drawCircle(cx, cy, r, stroke);
		float k = r * 0.45f;
		c.drawLine(cx - k, cy - k, cx + k, cy + k, stroke);
		c.drawLine(cx - k, cy + k, cx + k, cy - k, stroke);
	}

	private void pill(Canvas c, String s, float x, float y, float d) {
		RectF r = new RectF(x, y, x + 64 * d, y + 40 * d);
		p.setStyle(Paint.Style.FILL);
		p.setColor(0x26FFFFFF);
		c.drawRoundRect(r, 20 * d, 20 * d, p);
		text(c, s, r.centerX(), r.centerY() + 10 * d, 28 * d, display, 0xFFFFFFFF, Paint.Align.CENTER);
	}

	private void text(Canvas c, String s, float x, float y, float size, Typeface tf, int color, Paint.Align align) {
		p.setShader(null);
		p.setStyle(Paint.Style.FILL);
		p.setTypeface(tf);
		p.setTextSize(size);
		p.setColor(color);
		p.setTextAlign(align);
		c.drawText(s, x, y, p);
		p.setTextAlign(Paint.Align.LEFT);
	}

	private float measure(String s, float size, Typeface tf) {
		p.setTypeface(tf);
		p.setTextSize(size);
		return p.measureText(s);
	}

	private String ellipsize(String s, float size, Typeface tf, float maxW) {
		if (s == null) return "";
		if (measure(s, size, tf) <= maxW) return s;
		String e = s;
		while (e.length() > 1 && measure(e + "…", size, tf) > maxW) e = e.substring(0, e.length() - 1);
		return e.trim() + "…";
	}

	// ------------------------------------------------------------------ input

	void moveCategory(int delta) {
		int n = host.categories().size();
		int next = Math.max(0, Math.min(n - 1, cat + delta));
		if (next != cat) { cat = next; tick(); }
	}

	void moveItem(int delta) {
		Category cur = host.categories().get(cat);
		int next = Math.max(0, Math.min(cur.items.size() - 1, cur.selected + delta));
		if (next != cur.selected) { cur.selected = next; tick(); }
	}

	void selectCategory(int index) { cat = index; catAnim = index; }

	void activate() {
		Category cur = host.categories().get(cat);
		if (cur.items.isEmpty()) return;
		performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
		host.onActivate(cur.items.get(cur.selected));
	}

	private void tick() {
		performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
	}

	@Override
	public boolean onKeyDown(int keyCode, KeyEvent event) {
		switch (keyCode) {
			case KeyEvent.KEYCODE_DPAD_LEFT: case KeyEvent.KEYCODE_BUTTON_L1: case KeyEvent.KEYCODE_BUTTON_L2:
				moveCategory(-1); return true;
			case KeyEvent.KEYCODE_DPAD_RIGHT: case KeyEvent.KEYCODE_BUTTON_R1: case KeyEvent.KEYCODE_BUTTON_R2:
				moveCategory(1); return true;
			case KeyEvent.KEYCODE_DPAD_UP: moveItem(-1); return true;
			case KeyEvent.KEYCODE_DPAD_DOWN: moveItem(1); return true;
			case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_BUTTON_A:
			case KeyEvent.KEYCODE_BUTTON_START:
				activate(); return true;
			default: return super.onKeyDown(keyCode, event);
		}
	}

	@Override
	public boolean onTouchEvent(MotionEvent e) {
		if (e.getActionMasked() == MotionEvent.ACTION_DOWN) { scrollX = 0; scrollY = 0; }
		return gestures.onTouchEvent(e) || super.onTouchEvent(e);
	}

	private final class Gestures extends GestureDetector.SimpleOnGestureListener {
		@Override public boolean onDown(MotionEvent e) { return true; }

		@Override
		public boolean onSingleTapUp(MotionEvent e) {
			final int w = getWidth(), h = getHeight();
			final float d = h / 1080f, x = e.getX(), y = e.getY();
			// Shoulder trigger zones (top corners): map the GT 50 Pro's triggers to these in Game Space.
			if (y < 260 * d && x < w * 0.12f) { moveCategory(-1); return true; }
			if (y < 260 * d && x > w * 0.88f) { moveCategory(1); return true; }
			// Category row.
			final float rowY = 300 * d, selX = w * 0.30f, gap = 230 * d;
			if (Math.abs(y - rowY) < 110 * d) {
				int i = Math.round((x - selX) / gap + catAnim);
				int n = host.categories().size();
				if (i >= 0 && i < n && i != cat) { cat = i; tick(); }
				return true;
			}
			// Card: open it. Rows below: select, then a second tap opens.
			Category cur = host.categories().get(cat);
			final float cardY = 430 * d, cardH = 230 * d;
			if (y >= cardY && y <= cardY + cardH && x < w - 420 * d) { activate(); return true; }
			if (y > cardY + cardH) {
				int idx = cur.selected + 1 + (int) ((y - (cardY + cardH + 30 * d) + 48 * d) / (96 * d));
				if (idx < cur.items.size()) { cur.selected = idx; tick(); }
				return true;
			}
			if (y < cardY && y > rowY + 110 * d && cur.selected > 0) { moveItem(-1); return true; }
			return false;
		}

		@Override
		public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) {
			final float d = getHeight() / 1080f;
			scrollX += dx; scrollY += dy;
			if (Math.abs(scrollX) > Math.abs(scrollY)) {
				while (scrollX > 200 * d) { moveCategory(1); scrollX -= 200 * d; }
				while (scrollX < -200 * d) { moveCategory(-1); scrollX += 200 * d; }
			} else {
				while (scrollY > 90 * d) { moveItem(1); scrollY -= 90 * d; }
				while (scrollY < -90 * d) { moveItem(-1); scrollY += 90 * d; }
			}
			return true;
		}

		@Override
		public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
			if (Math.abs(vy) > Math.abs(vx) && Math.abs(vy) > 2500) {
				moveItem(vy < 0 ? (int) Math.min(8, -vy / 2500) : -(int) Math.min(8, vy / 2500));
				return true;
			}
			return false;
		}
	}
}
