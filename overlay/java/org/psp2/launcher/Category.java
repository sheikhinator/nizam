package org.psp2.launcher;

import java.util.ArrayList;
import java.util.List;

final class Category {
	final String name;
	final int icon;
	final List<Item> items = new ArrayList<>();
	int selected;

	Category(String name, int icon) { this.name = name; this.icon = icon; }
}
