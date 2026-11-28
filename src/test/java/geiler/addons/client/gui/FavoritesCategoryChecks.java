package geiler.addons.client.gui;

import geiler.addons.client.config.ClickGuiState;
import geiler.addons.client.module.Category;
import geiler.addons.client.module.Workspace;

public final class FavoritesCategoryChecks {
	private FavoritesCategoryChecks() { }

	public static void run() {
		check(Category.FAVORITES.getWorkspace() == Workspace.NORMAL && "Favorites".equals(Category.FAVORITES.displayName()),
			"the Favorites rail entry belongs to the normal workspace");
		check(Category.values()[0] != Category.FAVORITES && Category.of(Workspace.NORMAL).get(0) != Category.FAVORITES,
			"the default selected category is unchanged");
		var ordered = ClickGuiScreenCategoryBehavior.orderFavoriteCategories(
			Category.of(Workspace.NORMAL).toArray(new Category[0]));
		check(ordered.get(0) == Category.FAVORITES, "Favorites is always the first rail entry");
		boolean before = ClickGuiState.isFavorite(Category.FAVORITES);
		ClickGuiState.toggleFavorite(Category.FAVORITES);
		check(!before && !ClickGuiState.isFavorite(Category.FAVORITES), "the Favorites entry cannot itself be hearted");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError("FavoritesCategoryChecks: " + message);
	}
}
