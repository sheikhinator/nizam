package org.psp2.launcher;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

/** The home screen's line icons, drawn as vectors so they stay sharp at any size. */
final class Icons {
	static final int SETTINGS = 0, GAME = 1, NETWORK = 2, SYSTEM = 3, FOLDER = 4, REFRESH = 5, CONTROLS = 6,
			MEMSTICK = 7, FIRMWARE = 8, INFO = 9, AI = 10, TOUCH = 11,
			VITA = 12, MODS = 13, PS2 = 14, PS3 = 15;

	private Icons() {}

	/** Draws icon {@code kind} centred at (cx, cy), {@code s} pixels across, with a stroke paint. */
	static void draw(Canvas c, int kind, float cx, float cy, float s, Paint p) {
		float h = s / 2f;
		float sw = p.getStrokeWidth();
		Path path = new Path();
		switch (kind) {
			case SETTINGS: {
				// Gear: ring and eight teeth.
				c.drawCircle(cx, cy, h * 0.42f, p);
				c.drawCircle(cx, cy, h * 0.16f, p);
				for (int i = 0; i < 8; i++) {
					double a = Math.PI * 2 * i / 8;
					float x1 = cx + (float) Math.cos(a) * h * 0.52f, y1 = cy + (float) Math.sin(a) * h * 0.52f;
					float x2 = cx + (float) Math.cos(a) * h * 0.78f, y2 = cy + (float) Math.sin(a) * h * 0.78f;
					c.drawLine(x1, y1, x2, y2, p);
				}
				break;
			}
			case GAME: case CONTROLS: {
				RectF r = new RectF(cx - h * 0.9f, cy - h * 0.45f, cx + h * 0.9f, cy + h * 0.45f);
				c.drawRoundRect(r, h * 0.45f, h * 0.45f, p);
				c.drawLine(cx - h * 0.6f, cy, cx - h * 0.3f, cy, p);
				c.drawLine(cx - h * 0.45f, cy - h * 0.15f, cx - h * 0.45f, cy + h * 0.15f, p);
				c.drawCircle(cx + h * 0.35f, cy - h * 0.08f, sw * 0.9f, p);
				c.drawCircle(cx + h * 0.55f, cy + h * 0.1f, sw * 0.9f, p);
				break;
			}
			case NETWORK: {
				c.drawCircle(cx, cy, h * 0.8f, p);
				c.drawOval(new RectF(cx - h * 0.35f, cy - h * 0.8f, cx + h * 0.35f, cy + h * 0.8f), p);
				c.drawLine(cx - h * 0.8f, cy, cx + h * 0.8f, cy, p);
				c.drawLine(cx - h * 0.68f, cy - h * 0.4f, cx + h * 0.68f, cy - h * 0.4f, p);
				c.drawLine(cx - h * 0.68f, cy + h * 0.4f, cx + h * 0.68f, cy + h * 0.4f, p);
				break;
			}
			case SYSTEM: case FIRMWARE: {
				// The PSP 2.0 handheld outline.
				RectF r = new RectF(cx - h * 0.95f, cy - h * 0.44f, cx + h * 0.95f, cy + h * 0.44f);
				c.drawRoundRect(r, h * 0.44f, h * 0.44f, p);
				c.drawRoundRect(new RectF(cx - h * 0.4f, cy - h * 0.24f, cx + h * 0.4f, cy + h * 0.24f), h * 0.06f, h * 0.06f, p);
				c.drawCircle(cx - h * 0.68f, cy, sw * 0.9f, p);
				c.drawCircle(cx + h * 0.68f, cy, sw * 0.9f, p);
				if (kind == FIRMWARE) c.drawLine(cx, cy - h * 0.12f, cx, cy + h * 0.12f, p);
				break;
			}
			case FOLDER: {
				path.moveTo(cx - h * 0.8f, cy - h * 0.5f);
				path.lineTo(cx - h * 0.25f, cy - h * 0.5f);
				path.lineTo(cx - h * 0.1f, cy - h * 0.32f);
				path.lineTo(cx + h * 0.8f, cy - h * 0.32f);
				path.lineTo(cx + h * 0.8f, cy + h * 0.55f);
				path.lineTo(cx - h * 0.8f, cy + h * 0.55f);
				path.close();
				c.drawPath(path, p);
				break;
			}
			case REFRESH: {
				RectF r = new RectF(cx - h * 0.6f, cy - h * 0.6f, cx + h * 0.6f, cy + h * 0.6f);
				c.drawArc(r, -60, 300, false, p);
				c.drawLine(cx + h * 0.3f, cy - h * 0.52f, cx + h * 0.62f, cy - h * 0.6f, p);
				c.drawLine(cx + h * 0.3f, cy - h * 0.52f, cx + h * 0.4f, cy - h * 0.2f, p);
				break;
			}
			case MEMSTICK: {
				RectF r = new RectF(cx - h * 0.3f, cy - h * 0.8f, cx + h * 0.3f, cy + h * 0.8f);
				c.drawRoundRect(r, h * 0.1f, h * 0.1f, p);
				for (int i = -1; i <= 1; i++) c.drawLine(cx + i * h * 0.14f, cy - h * 0.6f, cx + i * h * 0.14f, cy - h * 0.35f, p);
				break;
			}
			case INFO: {
				c.drawCircle(cx, cy, h * 0.8f, p);
				c.drawLine(cx, cy - h * 0.05f, cx, cy + h * 0.45f, p);
				c.drawCircle(cx, cy - h * 0.35f, sw * 0.6f, p);
				break;
			}
			case AI: {
				// Four-point spark.
				path.moveTo(cx, cy - h * 0.85f);
				path.quadTo(cx + h * 0.1f, cy - h * 0.1f, cx + h * 0.85f, cy);
				path.quadTo(cx + h * 0.1f, cy + h * 0.1f, cx, cy + h * 0.85f);
				path.quadTo(cx - h * 0.1f, cy + h * 0.1f, cx - h * 0.85f, cy);
				path.quadTo(cx - h * 0.1f, cy - h * 0.1f, cx, cy - h * 0.85f);
				c.drawPath(path, p);
				break;
			}
			case TOUCH: {
				c.drawCircle(cx, cy, h * 0.25f, p);
				c.drawCircle(cx, cy, h * 0.6f, p);
				break;
			}
			case VITA: {
				// Wide handheld with a big screen and two sticks.
				RectF body = new RectF(cx - h * 0.95f, cy - h * 0.42f, cx + h * 0.95f, cy + h * 0.42f);
				c.drawRoundRect(body, h * 0.42f, h * 0.42f, p);
				c.drawRect(cx - h * 0.42f, cy - h * 0.26f, cx + h * 0.42f, cy + h * 0.26f, p);
				c.drawCircle(cx - h * 0.68f, cy + h * 0.12f, sw * 1.2f, p);
				c.drawCircle(cx + h * 0.68f, cy + h * 0.12f, sw * 1.2f, p);
				break;
			}
			case MODS: {
				// A cube with an open lid: add-ons.
				path.moveTo(cx, cy - h * 0.75f);
				path.lineTo(cx + h * 0.7f, cy - h * 0.38f);
				path.lineTo(cx + h * 0.7f, cy + h * 0.42f);
				path.lineTo(cx, cy + h * 0.8f);
				path.lineTo(cx - h * 0.7f, cy + h * 0.42f);
				path.lineTo(cx - h * 0.7f, cy - h * 0.38f);
				path.close();
				path.moveTo(cx - h * 0.7f, cy - h * 0.38f);
				path.lineTo(cx, cy);
				path.lineTo(cx + h * 0.7f, cy - h * 0.38f);
				path.moveTo(cx, cy);
				path.lineTo(cx, cy + h * 0.8f);
				c.drawPath(path, p);
				break;
			}
			case PS2: {
				// A tall console standing on its side, with the disc tray line.
				RectF body = new RectF(cx - h * 0.32f, cy - h * 0.8f, cx + h * 0.32f, cy + h * 0.8f);
				c.drawRoundRect(body, h * 0.08f, h * 0.08f, p);
				c.drawLine(cx - h * 0.32f, cy - h * 0.45f, cx + h * 0.32f, cy - h * 0.45f, p);
				c.drawCircle(cx, cy + h * 0.3f, h * 0.16f, p);
				break;
			}
			case PS3: {
				// A disc with its centre hole and a play mark.
				c.drawCircle(cx, cy, h * 0.75f, p);
				c.drawCircle(cx, cy, h * 0.14f, p);
				path.moveTo(cx + h * 0.32f, cy - h * 0.2f);
				path.lineTo(cx + h * 0.58f, cy);
				path.lineTo(cx + h * 0.32f, cy + h * 0.2f);
				path.close();
				c.drawPath(path, p);
				break;
			}
			default:
				c.drawCircle(cx, cy, h * 0.6f, p);
		}
	}
}
