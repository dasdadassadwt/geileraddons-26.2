package geiler.addons.client;

import geiler.addons.client.module.Category;
import geiler.addons.client.module.Module;
import geiler.addons.client.module.ModuleManager;
import geiler.addons.client.module.Setting;
import geiler.addons.client.module.SettingGroup;
import geiler.addons.client.module.impl.ModuleDiagnostics;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Writes the registered module catalog as JSON (one object per module) for tools/gen_module_docs.py.
 * Run with {@code gradlew moduleCatalog}; output goes to build/module-catalog.json.
 */
public final class ModuleCatalogDump {
	private ModuleCatalogDump() { }

	public static void main(String[] args) throws Exception {
		net.minecraft.SharedConstants.tryDetectVersion();
		net.minecraft.server.Bootstrap.bootStrap();
		FabricCheckEnvironment.initializeConfigDirectory();
		GeilerAddonsClient.registerModules();
		StringBuilder out = new StringBuilder("[\n");
		List<Module> modules = ModuleManager.modules();
		for (int i = 0; i < modules.size(); i++) {
			Module module = modules.get(i);
			out.append("{\"cls\":").append(json(module.getClass().getName()))
				.append(",\"name\":").append(json(module.name()))
				.append(",\"configName\":").append(json(module.configName()))
				.append(",\"description\":").append(json(module.description()))
				.append(",\"category\":").append(json(module.category().displayName()))
				.append(",\"workspace\":").append(json(module.category().getWorkspace().name()))
				.append(",\"defaultEnabled\":").append(module.defaultEnabled())
				.append(",\"diagnostics\":").append(jsonList(diagnosticFiles(module)))
				.append(",\"groups\":").append(jsonList(groupNames(groupsOf(module))))
				.append(",\"settings\":").append(jsonList(settingNames(module)))
				.append(",\"actions\":").append(jsonList(module.actions().stream().map(a -> a.name()).toList()))
				.append(i + 1 < modules.size() ? "},\n" : "}\n");
		}
		out.append("]\n");
		Path target = Path.of(args.length > 0 ? args[0] : "build/module-catalog.json");
		Files.createDirectories(target.toAbsolutePath().getParent());
		Files.writeString(target, out, StandardCharsets.UTF_8);
		System.out.println("module catalog: " + modules.size() + " modules -> " + target.toAbsolutePath());
	}

	/** Files the module's own ModuleDiagnostics write to, as `<Category>/<Name>.log` (same rule as GeilerAddonsLog.safe). */
	private static List<String> diagnosticFiles(Module module) throws ReflectiveOperationException {
		Field owned = Module.class.getDeclaredField("ownedDiagnostics");
		owned.setAccessible(true);
		Field category = ModuleDiagnostics.class.getDeclaredField("category");
		category.setAccessible(true);
		Set<String> files = new LinkedHashSet<>();
		for (Object diagnostics : (List<?>) owned.get(module)) {
			Category c = (Category) category.get(diagnostics);
			files.add(safe(c.displayName()) + "/" + safe(module.name()) + ".log");
		}
		return new ArrayList<>(files);
	}

	/** Some modules build groups from live client state; offline they get no groups. */
	private static List<SettingGroup> groupsOf(Module module) {
		try {
			return module.groups();
		} catch (RuntimeException e) {
			return List.of();
		}
	}

	private static List<String> groupNames(List<SettingGroup> groups) {
		List<String> names = new ArrayList<>();
		for (SettingGroup group : groups) {
			if (group.name() != null && !group.name().isBlank()) names.add(group.name());
		}
		return names;
	}

	private static List<String> settingNames(Module module) {
		Set<String> names = new LinkedHashSet<>();
		collect(groupsOf(module), names);
		for (List<? extends Setting> list : List.of(module.booleanSettings(), module.numberSettings(),
			module.choiceSettings(), module.colorSettings(), module.textSettings())) {
			for (Setting s : list) names.add(s.name());
		}
		return new ArrayList<>(names);
	}

	private static void collect(List<SettingGroup> groups, Set<String> into) {
		for (SettingGroup group : groups) {
			if (group.toggle() != null) into.add(group.toggle().name());
			for (Object s : group.settings()) if (s instanceof Setting setting) into.add(setting.name());
			collect(group.children(), into);
		}
	}

	private static String safe(String value) {
		String result = value.replaceAll("[^A-Za-z0-9._-]+", "_").replaceAll("_+", "_");
		return result.isBlank() ? "unknown" : result;
	}

	private static String jsonList(List<String> values) {
		StringBuilder b = new StringBuilder("[");
		for (int i = 0; i < values.size(); i++) b.append(i > 0 ? "," : "").append(json(values.get(i)));
		return b.append(']').toString();
	}

	private static String json(String value) {
		if (value == null) return "null";
		StringBuilder b = new StringBuilder("\"");
		for (char c : value.toCharArray()) {
			switch (c) {
				case '"' -> b.append("\\\"");
				case '\\' -> b.append("\\\\");
				case '\n' -> b.append("\\n");
				case '\r' -> b.append("\\r");
				case '\t' -> b.append("\\t");
				default -> {
					if (c < 0x20) b.append(String.format(java.util.Locale.ROOT, "\\u%04x", (int) c));
					else b.append(c);
				}
			}
		}
		return b.append('"').toString();
	}
}
