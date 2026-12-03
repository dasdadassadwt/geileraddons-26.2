package geiler.addons.client.mixin;

import net.fabricmc.loader.api.FabricLoader;

/** Shared fail-closed mod-version lookup for version-gated mixin support classes. */
final class ModVersionGate {
	private ModVersionGate() { }

	static String inspectModVersion(String modId) {
		String version;
		try {
			version = FabricLoader.getInstance().getModContainer(modId)
				.map(container -> container.getMetadata().getVersion().getFriendlyString())
				.orElse("absent");
		} catch (RuntimeException | LinkageError unavailable) {
			version = "unavailable";
		}
		return version == null || version.isBlank() ? "absent" : version;
	}
}
