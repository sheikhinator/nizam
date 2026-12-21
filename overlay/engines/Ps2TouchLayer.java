package com.izzy2lost.psx2;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.hardware.input.InputManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

/**
 * PSP 2.0's touch layer for PS2 mode. Sits under PSX2's own buttons and over the game picture:
 * the phone's shoulder triggers (mapped to tap the top corners) press L2 and R2, slim L1 and R1
 * strips sit beside them, and each half of the screen is an invisible floating stick that starts
 * wherever the thumb lands. It fades when untouched and steps aside while a controller is connected.
 */
public final class Ps2TouchLayer extends View implements InputManager.InputDeviceListener {
	private static final String PREFS = "app_prefs";
	static final String PREF_ON = "psp2_touch_layer";

	private static final int NONE = 0, L2 = 1, L1 = 2, R1 = 3, R2 = 4, LSTICK = 5, RSTICK = 6;

	private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
	private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
	private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
	private final int[] pointerZone = new int[16];
	private final float[] originX = new float[16], originY = new float[16];
	private final float[] knobX = new float[2], knobY = new float[2], baseX = new float[2], baseY = new float[2];
	private final boolean[] stickOn = new boolean[2];
	private final Handler handler = new Handler(Looper.getMainLooper());
	private long lastTouch;
	private boolean controller;

	private Ps2TouchLayer(Context c) {
		super(c);
		line.setStyle(Paint.Style.STROKE);
		line.setColor(Color.WHITE);
		fill.setColor(Color.WHITE);
		text.setColor(Color.WHITE);
		text.setTextAlign(Paint.Align.CENTER);
		text.setFakeBoldText(true);
		lastTouch = SystemClock.uptimeMillis();
	}

	/** Adds the layer to PSX2's screen, between the game picture and the on-screen buttons. */
	static void install(Activity a) {
		if (!a.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(PREF_ON, true)) return;
		View root = a.findViewById(R.id.drawer_layout);
		if (!(root instanceof ViewGroup)) return;
		ViewGroup g = (ViewGroup) root;
		Ps2TouchLayer layer = new Ps2TouchLayer(a);
		layer.setId(View.generateViewId());
		ViewGroup.LayoutParams lp = new androidx.drawerlayout.widget.DrawerLayout.LayoutParams(
				ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
		g.addView(layer, Math.min(1, g.getChildCount()), lp);
		layer.setTag("psp2-touch");
	}

	/** Hides the buttons and sticks this layer replaces, so the screen stays clean. */
	static void tidy(Activity a) {
		if (!a.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(PREF_ON, true)) return;
		int[] ids = {R.id.btn_pad_l1, R.id.btn_pad_l2, R.id.btn_pad_r1, R.id.btn_pad_r2, R.id.ll_pad_joy, R.id.ll_pad_rjoy};
		for (int id : ids) {
			View v = a.findViewById(id);
			if (v != null) v.setVisibility(View.GONE);
		}
	}

	@Override protected void onAttachedToWindow() {
		super.onAttachedToWindow();
		InputManager im = (InputManager) getContext().getSystemService(Context.INPUT_SERVICE);
		if (im != null) im.registerInputDeviceListener(this, handler);
		checkController();
		handler.postDelayed(fader, 1000);
	}

	@Override protected void onDetachedFromWindow() {
		InputManager im = (InputManager) getContext().getSystemService(Context.INPUT_SERVICE);
		if (im != null) im.unregisterInputDeviceListener(this);
		handler.removeCallbacksAndMessages(null);
		releaseAll();
		super.onDetachedFromWindow();
	}

	@Override public void onInputDeviceAdded(int id) { checkController(); }
	@Override public void onInputDeviceRemoved(int id) { checkController(); }
	@Override public void onInputDeviceChanged(int id) { checkController(); }

	private void checkController() {
		boolean found = false;
		for (int id : InputDevice.getDeviceIds()) {
			InputDevice d = InputDevice.getDevice(id);
			if (d == null || d.isVirtual()) continue;
			int s = d.getSources();
			if ((s & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
					|| (s & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK) {
				if (d.getVendorId() != 0 || d.getProductId() != 0) { found = true; break; }
			}
		}
		controller = found;
		if (found) releaseAll();
		setVisibility(found ? View.GONE : View.VISIBLE);
	}

	private final Runnable fader = new Runnable() {
		@Override public void run() {
			invalidate();
			handler.postDelayed(this, 500);
		}
	};

	private float alpha() {
		long idle = SystemClock.uptimeMillis() - lastTouch;
		if (idle < 3000) return 1f;
		if (idle > 4000) return 0.25f;
		return 1f - 0.75f * (idle - 3000) / 1000f;
	}

	private RectF zoneRect(int zone) {
		float w = getWidth(), h = getHeight();
		// The very corners hold PSX2's menu and pause buttons, so L2/R2 sit just under them.
		switch (zone) {
			case L2: return new RectF(0, h * 0.17f, w * 0.14f, h * 0.42f);
			case L1: return new RectF(w * 0.10f, 0, w * 0.30f, h * 0.11f);
			case R1: return new RectF(w * 0.70f, 0, w * 0.90f, h * 0.11f);
			case R2: return new RectF(w * 0.86f, h * 0.17f, w, h * 0.42f);
		}
		return null;
	}

	private int zoneAt(float x, float y) {
		for (int z = L2; z <= R2; z++) if (zoneRect(z).contains(x, y)) return z;
		return x < getWidth() / 2f ? LSTICK : RSTICK;
	}

	private static int keyOf(int zone) {
		switch (zone) {
			case L2: return ControllerInputHandler.PAD_L2;
			case L1: return ControllerInputHandler.PAD_L1;
			case R1: return ControllerInputHandler.PAD_R1;
			case R2: return ControllerInputHandler.PAD_R2;
		}
		return 0;
	}

	@Override public boolean onTouchEvent(MotionEvent e) {
		if (controller) return false;
		lastTouch = SystemClock.uptimeMillis();
		int action = e.getActionMasked();
		int idx = e.getActionIndex();
		switch (action) {
			case MotionEvent.ACTION_DOWN:
			case MotionEvent.ACTION_POINTER_DOWN: {
				int pid = e.getPointerId(idx);
				if (pid >= pointerZone.length) return true;
				float x = e.getX(idx), y = e.getY(idx);
				int z = zoneAt(x, y);
				pointerZone[pid] = z;
				if (z == LSTICK || z == RSTICK) {
					int s = z == LSTICK ? 0 : 1;
					if (stickOn[s]) { pointerZone[pid] = NONE; break; }
					stickOn[s] = true;
					baseX[s] = knobX[s] = originX[pid] = x;
					baseY[s] = knobY[s] = originY[pid] = y;
				} else {
					press(keyOf(z), 255, true);
					performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
				}
				break;
			}
			case MotionEvent.ACTION_MOVE:
				for (int i = 0; i < e.getPointerCount(); i++) {
					int pid = e.getPointerId(i);
					if (pid >= pointerZone.length) continue;
					int z = pointerZone[pid];
					if (z == LSTICK || z == RSTICK) stick(z == LSTICK ? 0 : 1, e.getX(i), e.getY(i));
				}
				break;
			case MotionEvent.ACTION_UP:
			case MotionEvent.ACTION_POINTER_UP:
			case MotionEvent.ACTION_CANCEL: {
				if (action == MotionEvent.ACTION_CANCEL) { releaseAll(); break; }
				int pid = e.getPointerId(idx);
				if (pid >= pointerZone.length) break;
				int z = pointerZone[pid];
				pointerZone[pid] = NONE;
				if (z == LSTICK || z == RSTICK) {
					int s = z == LSTICK ? 0 : 1;
					stickOn[s] = false;
					sendStick(s, 0, 0);
				} else if (z != NONE) {
					press(keyOf(z), 0, false);
				}
				break;
			}
		}
		invalidate();
		return true;
	}

	private void stick(int s, float x, float y) {
		float radius = getHeight() * 0.13f;
		float dx = (x - baseX[s]) / radius, dy = (y - baseY[s]) / radius;
		float len = (float) Math.hypot(dx, dy);
		if (len > 1f) { dx /= len; dy /= len; }
		knobX[s] = baseX[s] + dx * radius;
		knobY[s] = baseY[s] + dy * radius;
		sendStick(s, dx, dy);
	}

	private static void sendStick(int s, float dx, float dy) {
		int up = s == 0 ? ControllerInputHandler.PAD_L_UP : ControllerInputHandler.PAD_R_UP;
		int right = s == 0 ? ControllerInputHandler.PAD_L_RIGHT : ControllerInputHandler.PAD_R_RIGHT;
		int down = s == 0 ? ControllerInputHandler.PAD_L_DOWN : ControllerInputHandler.PAD_R_DOWN;
		int left = s == 0 ? ControllerInputHandler.PAD_L_LEFT : ControllerInputHandler.PAD_R_LEFT;
		axis(right, Math.max(dx, 0));
		axis(left, Math.max(-dx, 0));
		axis(down, Math.max(dy, 0));
		axis(up, Math.max(-dy, 0));
	}

	private static void axis(int code, float v) {
		press(code, Math.round(v * 255), v > 0.08f);
	}

	private static void press(int code, int range, boolean down) {
		if (code == 0) return;
		try { NativeApp.setPadButton(code, range, down); } catch (Throwable ignored) { }
	}

	private void releaseAll() {
		for (int i = 0; i < pointerZone.length; i++) {
			int z = pointerZone[i];
			if (z >= L2 && z <= R2) press(keyOf(z), 0, false);
			pointerZone[i] = NONE;
		}
		for (int s = 0; s < 2; s++) { if (stickOn[s]) sendStick(s, 0, 0); stickOn[s] = false; }
		invalidate();
	}

	@Override protected void onDraw(Canvas c) {
		float a = alpha();
		float h = getHeight();
		line.setStrokeWidth(Math.max(2f, h * 0.004f));
		text.setTextSize(h * 0.035f);
		String[] names = {"", "L2", "L1", "R1", "R2"};
		for (int z = L2; z <= R2; z++) {
			RectF r = zoneRect(z);
			boolean held = false;
			for (int pz : pointerZone) if (pz == z) { held = true; break; }
			line.setAlpha((int) (255 * a * (held ? 0.9f : 0.35f)));
			text.setAlpha((int) (255 * a * 0.6f));
			float inset = h * 0.012f;
			RectF in = new RectF(r.left + inset, r.top + inset, r.right - inset, r.bottom - inset);
			c.drawRoundRect(in, h * 0.03f, h * 0.03f, line);
			c.drawText(names[z], in.centerX(), in.centerY() + text.getTextSize() / 3f, text);
		}
		for (int s = 0; s < 2; s++) {
			if (!stickOn[s]) continue;
			float radius = h * 0.13f;
			line.setAlpha(110);
			c.drawCircle(baseX[s], baseY[s], radius, line);
			fill.setAlpha(120);
			c.drawCircle(knobX[s], knobY[s], radius * 0.38f, fill);
		}
	}

	@Override public boolean onGenericMotionEvent(MotionEvent event) { return false; }
	@Override public boolean onKeyDown(int keyCode, KeyEvent event) { return false; }
}
