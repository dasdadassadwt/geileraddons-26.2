package geiler.addons.client.chat;

import geiler.addons.client.module.Category;
import geiler.addons.client.module.impl.ChatChannelsModule;

import java.lang.reflect.Modifier;
import java.util.List;

import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;

/** Focused pure checks for chat classification, custom-route precedence, filters, and send routing. */
public final class ChatChannelsChecks {
	private ChatChannelsChecks() { }

	public static void main(String[] args) { run(); }

	public static void run() {
		moduleIdentityAndJavaCompatibility();
		chatHelperJavaCompatibility();
		nullSanitizedDataAndCollectionsKeepJavaBehavior();
		chatModelValuesKeepJavaAbiAndNormalization();
		ChatChannelMixinRegistrationChecks.run();
		ChatReplyCommandChecks.run();
		ChatTpsTrackerChecks.run();
		ChatWindowLayoutChecks.run();
		builtInTabsAndClassification();
		tabPrefixesAndInputRouting();
		channelFilterRules();
		replyConfigKeepsJavaTrimSemantics();
		helpRouting();
		messageComponentInteractionStylesRemainAvailable();
	}

	private static void nullSanitizedDataAndCollectionsKeepJavaBehavior() {
		java.nio.file.Path file = null;
		java.nio.file.Path nullDataFile = null;
		try {
			var nullableRecord = new ChatChannelsLocalStore.SanitizedLoad(null, false, true, null);
			check(nullableRecord.data() == null,
				"Java callers can construct and read a sanitized record with null data");
			nullDataFile = java.nio.file.Files.createTempFile("geiler-chat-null-data-", ".json");
			check(ChatChannelsLocalStore.writeSanitized(nullDataFile, nullableRecord).get(),
				"writeSanitized preserves the Java behavior for a writable null-data record");
			equals("null", java.nio.file.Files.readString(nullDataFile).trim(),
				"writeSanitized serializes the null data component as JSON null");

			file = java.nio.file.Files.createTempFile("geiler-chat-null-collections-", ".json");
			java.nio.file.Files.writeString(file, """
				{ "chatReplyConfigVersion": 8, "rules": null, "chatReplies": null,
				  "replyFolders": null, "replyAllowlist": null, "replyBlocklist": null }
				""");
			ChatChannelsLocalStore.SanitizedLoad loaded = ChatChannelsLocalStore.readSanitized(file);
			check(loaded.persistenceAllowed() && !loaded.needsRewrite(),
				"current local settings with null collections remain readable and writable");
			check(loaded.data().chatReplies != null && loaded.data().chatReplies.isEmpty()
				&& loaded.data().replyFolders != null && loaded.data().replyFolders.isEmpty()
				&& loaded.data().replyAllowlist != null && loaded.data().replyAllowlist.isEmpty()
				&& loaded.data().replyBlocklist != null && loaded.data().replyBlocklist.isEmpty(),
				"null persisted collections sanitize to their original empty defaults");
		} catch (Exception failure) {
			throw new AssertionError("null local chat data and collections retain Java behavior", failure);
		} finally {
			try { if (file != null) java.nio.file.Files.deleteIfExists(file); }
			catch (Exception ignored) { }
			try { if (nullDataFile != null) java.nio.file.Files.deleteIfExists(nullDataFile); }
			catch (Exception ignored) { }
		}
	}

	private static void chatHelperJavaCompatibility() {
		try {
			assertPublicStatic(ChatChannelFilterRules.class, "isVisible", boolean.class,
				String.class, String.class);
			assertPublicStatic(ChatChannelTabs.class, "selected", ChatChannelTabs.Tab.class);
			assertPublicStatic(ChatChannelTabs.class, "tabs", List.class);
			assertPublicStatic(ChatChannelTabs.class, "select", boolean.class, ChatChannelTabs.Tab.class);
			assertPublicStatic(ChatChannelTabs.class, "routeInput", String.class,
				ChatChannelTabs.Tab.class, String.class);
			assertPublicStatic(ChatChannelTabs.class, "reset", void.class);
			ChatChannelTabs.Tab.class.getMethod("channelId");
			ChatChannelTabs.Tab.class.getMethod("label");
			ChatChannelTabs.Tab.class.getMethod("messagePrefix");
			assertPublicStatic(ChatChannelClassifier.class, "classify", ChatChannel.class, String.class);
			assertPublicStatic(ChatChannelClassifier.class, "sender", String.class, String.class);
			assertUnmodifiable(ChatChannelTabs.tabs(), "tab catalog remains immutable to Java callers");
			assertPublicStatic(ChatChannelHelpRouting.class, "localOriginId", String.class,
				boolean.class, String.class);
			assertPublicStatic(ChatNativeCopyRules.class, "lineIndexFromBottom", int.class,
				int.class, int.class, int.class);
			assertPublicStatic(ChatNativeSizeRules.class, "effectiveWidth", int.class,
				int.class, int.class, int.class);
			assertPublicStatic(ChatNativeSizeRules.class, "availableWidth", int.class,
				int.class, double.class);
			assertPublicStatic(ChatNativeSizeRules.class, "effectiveHeight", int.class,
				int.class, int.class, int.class, double.class);
			assertPublicStatic(ChatNativeSizeRules.class, "migrateLegacyWidthExtra", int.class,
				int.class, int.class);
			assertPublicStatic(ChatNativeSizeRules.class, "migrateLegacyHeightExtra", int.class,
				int.class, int.class, double.class);
			assertPublicStatic(ChatNativeSizeRules.class, "scaledHeight", int.class,
				int.class, double.class);
			assertPublicStatic(ChatNativeSizeRules.class, "clampExtra", int.class, int.class);
			var extraPixels = ChatNativeSizeRules.class.getField("MAX_EXTRA_PIXELS");
			check(Modifier.isPublic(extraPixels.getModifiers()) && Modifier.isStatic(extraPixels.getModifiers())
				&& Modifier.isFinal(extraPixels.getModifiers()), "chat size limit remains a public static constant");

			assertPublicStaticSynchronized(ChatChannelsBackend.class, "onIncoming", void.class,
				net.minecraft.network.chat.Component.class, net.minecraft.network.chat.MessageSignature.class,
				net.minecraft.client.multiplayer.chat.GuiMessageSource.class);
			assertPublicStaticSynchronized(ChatChannelsBackend.class, "capturedMessageCount", int.class);
			assertPublicStaticSynchronized(ChatChannelsBackend.class, "channels", List.class);
			assertPublicStaticSynchronized(ChatChannelsBackend.class, "channel", ChatChannel.class, String.class);
			assertPublicStaticSynchronized(ChatChannelsBackend.class, "selectedChannel", ChatChannel.class);
			assertPublicStaticSynchronized(ChatChannelsBackend.class, "selectChannel", void.class, String.class);
			assertPublicStatic(ChatChannelsBackend.class, "isActive", boolean.class);
			assertPublicStaticSynchronized(ChatChannelsBackend.class, "refreshVisibleMessageFilter", void.class,
				net.minecraft.client.gui.components.ChatComponent.class);
			assertPublicStaticSynchronized(ChatChannelsBackend.class, "nativeFilterRevision", long.class);
			assertPublicStaticSynchronized(ChatChannelsBackend.class, "shouldShowVanillaMessage", boolean.class,
				net.minecraft.client.multiplayer.chat.GuiMessage.class);
			assertPublicStaticSynchronized(ChatChannelsBackend.class, "beginNativeMessageInsertion", void.class,
				net.minecraft.client.gui.components.ChatComponent.class);
			assertPublicStaticSynchronized(ChatChannelsBackend.class, "finishNativeMessageInsertion", void.class,
				net.minecraft.client.gui.components.ChatComponent.class);
			assertPublicStaticSynchronized(ChatChannelsBackend.class, "routeLocalMessage", void.class,
				net.minecraft.network.chat.Component.class, String.class);
			assertPublicStaticSynchronized(ChatChannelsBackend.class, "showHelp", void.class);
			assertPublicStaticSynchronized(ChatChannelsBackend.class, "clearForDisconnect", void.class);

			assertPublicStatic(ChatChannelsLocalStore.class, "instance", ChatChannelsLocalStore.class);
			var maxReplies = ChatChannelsLocalStore.class.getField("MAX_CHAT_REPLIES");
			check(Modifier.isPublic(maxReplies.getModifiers()) && Modifier.isStatic(maxReplies.getModifiers())
				&& Modifier.isFinal(maxReplies.getModifiers()), "chat reply limit remains a public Java constant");
			var sanitizedLoad = ChatChannelsLocalStore.SanitizedLoad.class;
			check(sanitizedLoad.isRecord(), "sanitized load keeps its Java record contract");
			equals(List.of("data", "needsRewrite", "persistenceAllowed", "warning"),
				java.util.Arrays.stream(sanitizedLoad.getRecordComponents())
					.map(java.lang.reflect.RecordComponent::getName).toList(),
				"sanitized load keeps its record component order and names");
			sanitizedLoad.getDeclaredConstructor(ChatChannelsLocalStore.Data.class, boolean.class);
			assertPublicSynchronized(ChatChannelsLocalStore.class, "chatReplies", List.class);
			assertPublicSynchronized(ChatChannelsLocalStore.class, "enabledChatReplies", List.class);
			assertPublicSynchronized(ChatChannelsLocalStore.class, "isChatReplyEnabled", boolean.class,
				ChatReplyEntry.class);
			assertPublicSynchronized(ChatChannelsLocalStore.class, "addChatReply", boolean.class,
				ChatReplyEntry.class);
			assertPublicSynchronized(ChatChannelsLocalStore.class, "replaceChatReplies", boolean.class, List.class);
			assertPublicSynchronized(ChatChannelsLocalStore.class, "setChatReplyEnabled", boolean.class,
				String.class, boolean.class);
			assertPublicSynchronized(ChatChannelsLocalStore.class, "setChatReplyFolder", boolean.class,
				String.class, String.class);
			assertPublicSynchronized(ChatChannelsLocalStore.class, "removeChatReplyById", boolean.class,
				String.class);
			assertPublicSynchronized(ChatChannelsLocalStore.class, "replyFolders",
				geiler.addons.client.collections.FolderTree.class);
			assertPublicSynchronized(ChatChannelsLocalStore.class, "replyFolderEnabled", boolean.class, String.class);
			assertPublicSynchronized(ChatChannelsLocalStore.class, "setReplyFolderEnabled", boolean.class,
				String.class, boolean.class);
			assertPublicSynchronized(ChatChannelsLocalStore.class, "persistReplyFolders", void.class);
			assertPublicSynchronized(ChatChannelsLocalStore.class, "replyAllowlist", List.class);
			assertPublicSynchronized(ChatChannelsLocalStore.class, "replyBlocklist", List.class);
			assertPublicSynchronized(ChatChannelsLocalStore.class, "replyAllowlistEnabled", boolean.class);
			assertPublicSynchronized(ChatChannelsLocalStore.class, "replyBlocklistEnabled", boolean.class);
			assertPublicSynchronized(ChatChannelsLocalStore.class, "setReplyFilters", boolean.class,
				List.class, boolean.class, List.class, boolean.class);
			assertPublicSynchronized(ChatChannelsLocalStore.class, "migrateLegacyHudBounds",
				ChatWindowLayoutRules.Settings.class);
		} catch (ReflectiveOperationException exception) {
			throw new AssertionError("chat helper Java entrypoint changed", exception);
		}
	}

	private static void assertPublicStatic(Class<?> owner, String name, Class<?> result, Class<?>... parameters)
		throws ReflectiveOperationException {
		var method = owner.getMethod(name, parameters);
		check(Modifier.isPublic(method.getModifiers()) && Modifier.isStatic(method.getModifiers())
			&& method.getReturnType() == result,
			owner.getSimpleName() + "." + name + " keeps its public static Java signature");
	}

	private static void assertPublicStaticSynchronized(Class<?> owner, String name, Class<?> result,
		Class<?>... parameters) throws ReflectiveOperationException {
		var method = owner.getMethod(name, parameters);
		check(Modifier.isPublic(method.getModifiers()) && Modifier.isStatic(method.getModifiers())
			&& Modifier.isSynchronized(method.getModifiers()) && method.getReturnType() == result,
			owner.getSimpleName() + "." + name + " keeps its synchronized static Java signature");
	}

	private static void assertPublicSynchronized(Class<?> owner, String name, Class<?> result,
		Class<?>... parameters) throws ReflectiveOperationException {
		var method = owner.getMethod(name, parameters);
		check(Modifier.isPublic(method.getModifiers()) && Modifier.isSynchronized(method.getModifiers())
			&& !Modifier.isStatic(method.getModifiers()) && method.getReturnType() == result,
			owner.getSimpleName() + "." + name + " keeps its synchronized Java signature");
	}

	private static void assertPublicInstance(Class<?> owner, String name, Class<?> result, Class<?>... parameters)
		throws ReflectiveOperationException {
		var method = owner.getMethod(name, parameters);
		check(Modifier.isPublic(method.getModifiers()) && !Modifier.isStatic(method.getModifiers())
			&& method.getReturnType() == result,
			owner.getSimpleName() + "." + name + " keeps its public Java signature");
	}

	@SuppressWarnings({"rawtypes", "unchecked"})
	private static void assertUnmodifiable(List<?> values, String message) {
		try {
			((List) values).add("unexpected");
		} catch (UnsupportedOperationException expected) {
			return;
		}
		throw new AssertionError(message);
	}

	private static void moduleIdentityAndJavaCompatibility() {
		ChatChannelsModule module = ChatChannelsModule.INSTANCE;
		equals("Chat Channels", module.name(), "module display name");
		equals("Chat Channels", module.configName(), "persisted module config ID");
		equals("Captures channel history and adds clickable tabs above vanilla chat.",
			module.description(), "module description");
		equals(Category.MISCELLANEOUS, module.category(), "module category");
		check(!module.defaultEnabled(), "module remains disabled by default");

		ChatChannelTabs.reset();
		equals(ChatChannelTabs.Tab.NONE, ChatChannelsModule.selectedTab(), "public static selected-tab entrypoint");
		check(publicJavaEntrypointsRemainStable(module),
			"singleton field and public static selected-tab entrypoint remain Java-visible");
		ChatChannelTabs.reset();
	}

	private static void chatModelValuesKeepJavaAbiAndNormalization() {
		check(Modifier.isFinal(ChatChannel.class.getModifiers()) && !ChatChannel.class.isRecord()
			&& hasKotlinMetadata(ChatChannel.class),
			"chat channel model remains a Kotlin class without Java record metadata");
		try {
			assertPublicStatic(ChatChannel.class, "of", ChatChannel.class, String.class, String.class, String.class,
				boolean.class);
			assertPublicInstance(ChatChannel.class, "id", String.class);
			assertPublicInstance(ChatChannel.class, "name", String.class);
			assertPublicInstance(ChatChannel.class, "commandPrefix", String.class);
			assertPublicInstance(ChatChannel.class, "custom", boolean.class);
			assertPublicStatic(ChatChannel.class, "builtIns", List.class);
		} catch (ReflectiveOperationException failure) {
			throw new AssertionError("chat models retain their public Java constructors and accessors", failure);
		}

		ChatChannel channel = ChatChannel.of(null, " \u2003 ", " \u2003 ", true);
		equals("", channel.id(), "channel constructor normalizes a null id");
		equals("", channel.name(), "channel constructor falls back to the normalized id for blank names");
		equals(null, channel.commandPrefix(), "channel constructor clears a blank command prefix");
		check(channel.custom(), "channel constructor preserves its custom component");
		ChatChannel sameChannel = ChatChannel.of("", "", null, true);
		equals(sameChannel, channel, "channel values retain component-based equality");
		equals(sameChannel.hashCode(), channel.hashCode(), "equal channel values retain matching hashes");
	}

	private static boolean publicJavaEntrypointsRemainStable(ChatChannelsModule module) {
		try {
			var instance = ChatChannelsModule.class.getField("INSTANCE");
			var selectedTab = ChatChannelsModule.class.getMethod("selectedTab");
			return Modifier.isPublic(instance.getModifiers())
				&& Modifier.isStatic(instance.getModifiers())
				&& instance.get(null) == module
				&& Modifier.isPublic(selectedTab.getModifiers())
				&& Modifier.isStatic(selectedTab.getModifiers())
				&& selectedTab.getReturnType() == ChatChannelTabs.Tab.class;
		} catch (ReflectiveOperationException exception) {
			return false;
		}
	}

	private static void builtInTabsAndClassification() {
		equals(List.of("all", "party", "guild", "coop", "private", "vanilla"),
			ChatChannel.builtIns().stream().map(ChatChannel::id).toList(), "built-in tabs and no Officer tab");
		equals(ChatChannel.PARTY, ChatChannelClassifier.classify("Party > [MVP+] Alice: hello"), "party route");
		equals(ChatChannel.GUILD, ChatChannelClassifier.classify("Guild > Alice: hello"), "guild route");
		equals(ChatChannel.VANILLA_SYSTEM, ChatChannelClassifier.classify("Officer > Alice: hello"),
			"officer lines use Vanilla/System instead of Guild");
		equals(ChatChannel.COOP, ChatChannelClassifier.classify("Co-op > Alice: hello"), "co-op route");
		equals(ChatChannel.PRIVATE, ChatChannelClassifier.classify("From [VIP] Alice: hello"), "private reply route");
		equals(ChatChannel.VANILLA_SYSTEM, ChatChannelClassifier.classify("A server announcement"), "system fallback");
	}

	private static void tabPrefixesAndInputRouting() {
		equals(List.of(ChatChannelTabs.Tab.NONE, ChatChannelTabs.Tab.ALL, ChatChannelTabs.Tab.PARTY,
			ChatChannelTabs.Tab.GUILD, ChatChannelTabs.Tab.COOP, ChatChannelTabs.Tab.PRIVATE),
			ChatChannelTabs.tabs(), "chat-entry row starts with None and omits the System tab");
		equals("None", ChatChannelTabs.Tab.NONE.label(), "None tab label");
		equals("all", ChatChannelTabs.Tab.NONE.channelId(), "None keeps all messages visible");
		equals(null, ChatChannelTabs.Tab.NONE.messagePrefix(), "None sends ordinary text without a prefix");
		equals("/ac", ChatChannelTabs.Tab.ALL.messagePrefix(), "All message prefix");
		equals("/pc", ChatChannelTabs.Tab.PARTY.messagePrefix(), "Party message prefix");
		equals("all", ChatChannelTabs.Tab.ALL.channelId(), "All channel ID");
		equals("party", ChatChannelTabs.Tab.PARTY.channelId(), "Party channel ID");
		equals("/gc", ChatChannelTabs.Tab.GUILD.messagePrefix(), "Guild message prefix");
		equals("/cc", ChatChannelTabs.Tab.COOP.messagePrefix(), "Co-op message prefix");
		ChatChannelTabs.reset();
		check(!ChatChannelTabs.select(null), "null tab selection is rejected");
		equals(ChatChannelTabs.Tab.NONE, ChatChannelTabs.selected(), "null selection preserves the active tab");
		check(ChatChannelTabs.select(ChatChannelTabs.Tab.PARTY), "first channel selection succeeds");
		check(ChatChannelTabs.select(ChatChannelTabs.Tab.GUILD), "rapid tab selection remains local and succeeds");
		equals("/pc hello", ChatChannelTabs.routeInput(ChatChannelTabs.Tab.PARTY, " hello "),
			"Party input uses /pc");
		equals("/pc hello", ChatChannelTabs.routeInput(ChatChannelTabs.Tab.PARTY, "\u2003hello\u2003"),
			"Party input strips Unicode whitespace with Java String.strip semantics");
		equals("/ac hello", ChatChannelTabs.routeInput(ChatChannelTabs.Tab.ALL, " hello "),
			"All input uses /ac");
		equals(" hello ", ChatChannelTabs.routeInput(ChatChannelTabs.Tab.NONE, " hello "),
			"None preserves ordinary chat without adding or stripping a prefix");
		equals("/gc hello", ChatChannelTabs.routeInput(ChatChannelTabs.Tab.GUILD, "hello"),
			"Guild input uses /gc");
		equals("/cc hello", ChatChannelTabs.routeInput(ChatChannelTabs.Tab.COOP, "hello"),
			"Co-op input uses /cc");
		equals("/r hello", ChatChannelTabs.routeInput(ChatChannelTabs.Tab.PRIVATE, " hello "),
			"Private input uses /r");
		equals("/warp home", ChatChannelTabs.routeInput(ChatChannelTabs.Tab.PRIVATE, "/warp home"),
			"Private leaves slash commands unchanged");
		equals(" /warp home", ChatChannelTabs.routeInput(ChatChannelTabs.Tab.PARTY, " /warp home"),
			"all channel tabs preserve slash command input unchanged");
		equals("\u2003/warp home", ChatChannelTabs.routeInput(ChatChannelTabs.Tab.PARTY, "\u2003/warp home"),
			"Unicode leading whitespace before slash commands remains unchanged");
		equals(null, ChatChannelTabs.routeInput(null, null), "missing tab and text remain null");
		ChatChannelTabs.reset();
	}

	private static void channelFilterRules() {
		check(ChatChannelFilterRules.isVisible(ChatChannel.ALL.id(), ChatChannel.PARTY.id()),
			"All keeps Party lines in native history");
		check(ChatChannelFilterRules.isVisible(null, ChatChannel.PARTY.id()),
			"missing filter selection keeps every channel visible");
		check(ChatChannelFilterRules.isVisible("  ", ChatChannel.PARTY.id()),
			"blank filter selection keeps every channel visible");
		check(!ChatChannelFilterRules.isVisible("\u00a0", ChatChannel.PARTY.id()),
			"NBSP filter ids retain Java String.isBlank semantics");
		check(ChatChannelFilterRules.isVisible(ChatChannel.VANILLA_SYSTEM.id(),
			ChatChannelClassifier.classify("Officer > Alice: hello").id()),
			"System keeps Officer lines in native history");
		check(!ChatChannelFilterRules.isVisible(ChatChannel.VANILLA_SYSTEM.id(), ChatChannel.PARTY.id()),
			"System excludes Party lines from native history");
	}

	private static void replyConfigKeepsJavaTrimSemantics() {
		equals("", ChatReplyConfigRules.normalizeCommand("\u2003help"),
			"reply command normalization retains Java String.trim semantics");
		check(ChatReplyConfigRules.validResponse("\u2003"),
			"reply response validation retains Java String.trim semantics");
	}

	private static void helpRouting() {
		equals("party", ChatChannelHelpRouting.localOriginId(true, "party"),
			"help with channel tabs enabled follows the selected filter");
		equals("\u00a0", ChatChannelHelpRouting.localOriginId(true, "\u00a0"),
			"NBSP help origins retain Java String.isBlank semantics");
		equals("all", ChatChannelHelpRouting.localOriginId(false, "party"),
			"help with channel tabs disabled stays in All despite a stale selection");
	}

	private static void messageComponentInteractionStylesRemainAvailable() {
		Component message = Component.empty()
			.append(Component.literal("run").withStyle(style -> style
				.withClickEvent(new ClickEvent.RunCommand("/party list"))
				.withHoverEvent(new HoverEvent.ShowText(Component.literal("Run the party command")))))
			.append(Component.literal(" suggest").withStyle(style -> style
				.withClickEvent(new ClickEvent.SuggestCommand("/party invite "))))
			.append(Component.literal(" copy").withStyle(style -> style
				.withClickEvent(new ClickEvent.CopyToClipboard("copied value"))));
		List<Component> segments = message.toFlatList();
		check(segments.stream().anyMatch(segment -> segment.getStyle().getClickEvent()
			instanceof ClickEvent.RunCommand run && run.command().equals("/party list")),
			"message components retain run-command click events");
		check(segments.stream().anyMatch(segment -> segment.getStyle().getClickEvent()
			instanceof ClickEvent.SuggestCommand suggest && suggest.command().equals("/party invite ")),
			"message components retain suggest-command click events");
		check(segments.stream().anyMatch(segment -> segment.getStyle().getClickEvent()
			instanceof ClickEvent.CopyToClipboard copy && copy.value().equals("copied value")),
			"message components retain clipboard click events");
		check(segments.stream().anyMatch(segment -> segment.getStyle().getHoverEvent()
			instanceof HoverEvent.ShowText hover && hover.value().getString().equals("Run the party command")),
			"message components retain hover text events");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}

	private static boolean hasKotlinMetadata(Class<?> type) {
		return java.util.Arrays.stream(type.getDeclaredAnnotations()).anyMatch(annotation ->
			annotation.annotationType().getName().equals("kotlin.Metadata"));
	}

	private static void equals(Object expected, Object actual, String message) {
		if (expected == null ? actual != null : !expected.equals(actual)) {
			throw new AssertionError(message + ": expected " + expected + ", got " + actual);
		}
	}
}
