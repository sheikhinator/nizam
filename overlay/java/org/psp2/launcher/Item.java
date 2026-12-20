package org.psp2.launcher;

/** One row under a category in the home screen. */
final class Item {
	final String title;
	String sub;
	final Runnable action;
	final Game game;   // Set for games, null for menu items.
	final int icon;    // Icons.* for menu items

	Item(String title, String sub, int icon, Runnable action) {
		this.title = title; this.sub = sub; this.icon = icon; this.action = action; this.game = null;
	}

	Item(Game game, Runnable action) {
		this.title = null; this.sub = null; this.icon = Icons.GAME; this.action = action; this.game = game;
	}

	String title() { return game != null ? game.title : title; }
	String sub() { return game != null ? game.meta() : sub; }
}
