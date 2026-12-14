package geiler.addons.client.module.impl

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import geiler.addons.client.dungeon.DungeonStatsCommand
import geiler.addons.client.hud.TitleAlertStack
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleAction
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.party.PartyListBackend
import geiler.addons.client.party.ShitterListRules
import geiler.addons.client.party.ShitterListService
import geiler.addons.client.utility.ChatNotice
import net.fabricmc.fabric.api.client.command.v2.ClientCommands
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent
import net.minecraft.network.chat.MutableComponent
import java.util.Locale

/**
 * Shared Shitter List: lets players flag bad party teammates with a reason (one entry per reporter per target;
 * repeat adds overwrite). When a flagged player joins the party, displays a title "<Name> is a shitter" and a
 * paginated chat list (max 5 entries per page with clickable Prev/Next scrolling) showing who reported them and why.
 */
class ShitterListModule private constructor() : Module(
    "Shitter List",
    "Shared party warning list for bad teammates: shows a title and scrollable reporter list when they join.",
    Category.F7,
    false,
    *spec.settings.toTypedArray(),
    refreshAction,
) {
    private val showTitle = spec.toggle("showTitle")
    private val playSound = spec.toggle("playSound")
    private val apiUrlOverride = spec.text("apiUrlOverride")

    private val diagnostics = moduleDiagnostics(Category.F7, 8, 100L, 320)
    private val alertedInGeneration = HashSet<String>()
    private var trackedGeneration = Long.MIN_VALUE
    private var tickCount = 0L

    init {
        group(*spec.groups.toTypedArray())
    }

    override fun onEnable() {
        alertedInGeneration.clear()
        trackedGeneration = PartyListBackend.snapshot().generation()
        diagnostics.enable("title=${showTitle.value()} sound=${playSound.value()} shared=${ShitterListService.data().shared.size} local=${ShitterListService.data().local.size}")
        ShitterListService.refreshIfStale(apiUrlOverride.value()) { status ->
            diagnostics.event("SYNC $status")
        }
    }

    override fun onDisable() {
        ShitterListService.persist()
        alertedInGeneration.clear()
        trackedGeneration = Long.MIN_VALUE
        diagnostics.disable()
    }

    override fun onWorldChanged() {
        ShitterListService.persist()
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val snapshot = PartyListBackend.snapshot()
        if (snapshot.generation() != trackedGeneration) {
            trackedGeneration = snapshot.generation()
            alertedInGeneration.clear()
        }
        // Check all currently tracked party members (covers joining an existing party or /p list).
        if (snapshot.inParty()) {
            val local = localPlayerName()
            for (member in snapshot.members()) {
                val name = member.name() ?: continue
                if (name.equals(local, ignoreCase = true)) continue
                val key = "${snapshot.generation()}:${PartyListBackend.membershipIdentity(name)}:${name.lowercase(Locale.ROOT)}"
                if (alertedInGeneration.add(key)) {
                    checkAndAlert(member.uuid()?.toString(), name)
                }
            }
        }
        if (++tickCount % SYNC_POLL_TICKS == 0L) {
            ShitterListService.refreshIfStale(apiUrlOverride.value()) { status ->
                diagnostics.event("SYNC $status")
            }
        }
        diagnostics.statusOnChange {
            "shared=${ShitterListService.data().shared.size} local=${ShitterListService.data().local.size} status=${ShitterListService.lastStatus}"
        }
    }

    fun onChatMessage(plain: String) {
        if (!isEnabled()) return
        val joined = ShitterListRules.joinedPlayerFromChat(plain) ?: return
        if (joined.equals(localPlayerName(), ignoreCase = true)) return
        val snapshot = PartyListBackend.snapshot()
        if (snapshot.generation() != trackedGeneration) {
            trackedGeneration = snapshot.generation()
            alertedInGeneration.clear()
        }
        val key = "${snapshot.generation()}:${PartyListBackend.membershipIdentity(joined)}:${joined.lowercase(Locale.ROOT)}"
        if (alertedInGeneration.add(key)) {
            checkAndAlert(null, joined)
        }
    }

    private fun checkAndAlert(uuid: String?, name: String) {
        val record = ShitterListRules.mergedRecord(ShitterListService.data(), uuid, name) ?: return
        val displayName = name.ifBlank { record.targetName }
        if (showTitle.value()) {
            TitleAlertStack.show(
                Component.literal("$displayName is a shitter").withStyle(ChatFormatting.RED, ChatFormatting.BOLD),
                Component.literal("${record.entries.size} report${if (record.entries.size == 1) "" else "s"} — check chat")
                    .withStyle(ChatFormatting.GRAY),
                TITLE_STAY_TICKS,
                TITLE_FADE_IN_TICKS,
                TITLE_FADE_OUT_TICKS,
            )
        }
        if (playSound.value()) {
            ModuleSounds.play("minecraft:entity.villager.no", 1.0f, 0.9f)
        }
        sendEntriesPage(displayName, record, 1, showKickButton = isLocalPartyLeader())
        diagnostics.event("ALERT player=$displayName reports=${record.entries.size}")
    }

    fun refreshNow() {
        ChatNotice.sendGold("§eRefreshing Shitter List...")
        ShitterListService.refresh(apiUrlOverride.value(), force = true) { status ->
            diagnostics.event("MANUAL_SYNC $status")
            ChatNotice.sendGold("§aShitter List: $status")
        }
    }

    // ---- commands ----

    fun appendCommands(
        gaRoot: LiteralArgumentBuilder<FabricClientCommandSource>,
        dispatcher: CommandDispatcher<FabricClientCommandSource>,
    ) {
        val shitter = buildSubtree("shitter")
        gaRoot.then(shitter)
        gaRoot.then(buildSubtree("sl"))
        dispatcher.register(buildSubtree("gashitter"))
    }

    private fun buildSubtree(literal: String): LiteralArgumentBuilder<FabricClientCommandSource> =
        ClientCommands.literal(literal)
            .executes { showUsage() }
            .then(
                ClientCommands.literal("add")
                    .then(
                        ClientCommands.argument("name", StringArgumentType.word())
                            .suggests { _, builder -> suggestPlayers(builder) }
                            .then(
                                ClientCommands.argument("reason", StringArgumentType.greedyString())
                                    .executes { ctx ->
                                        cmdAdd(
                                            StringArgumentType.getString(ctx, "name"),
                                            StringArgumentType.getString(ctx, "reason"),
                                        )
                                    },
                            ),
                    ),
            )
            .then(
                ClientCommands.literal("remove")
                    .then(
                        ClientCommands.argument("name", StringArgumentType.word())
                            .suggests { _, builder -> suggestPlayers(builder) }
                            .executes { ctx -> cmdRemove(StringArgumentType.getString(ctx, "name")) },
                    ),
            )
            .then(
                ClientCommands.literal("check")
                    .then(
                        ClientCommands.argument("name", StringArgumentType.word())
                            .suggests { _, builder -> suggestPlayers(builder) }
                            .executes { ctx -> cmdView(StringArgumentType.getString(ctx, "name"), 1) }
                            .then(
                                ClientCommands.argument("page", IntegerArgumentType.integer(1))
                                    .executes { ctx ->
                                        cmdView(
                                            StringArgumentType.getString(ctx, "name"),
                                            IntegerArgumentType.getInteger(ctx, "page"),
                                        )
                                    },
                            ),
                    ),
            )
            .then(
                ClientCommands.literal("view")
                    .then(
                        ClientCommands.argument("name", StringArgumentType.word())
                            .executes { ctx -> cmdView(StringArgumentType.getString(ctx, "name"), 1) }
                            .then(
                                ClientCommands.argument("page", IntegerArgumentType.integer(1))
                                    .executes { ctx ->
                                        cmdView(
                                            StringArgumentType.getString(ctx, "name"),
                                            IntegerArgumentType.getInteger(ctx, "page"),
                                        )
                                    },
                            ),
                    ),
            )
            .then(
                ClientCommands.literal("list")
                    .executes { cmdList(1) }
                    .then(
                        ClientCommands.argument("page", IntegerArgumentType.integer(1))
                            .executes { ctx -> cmdList(IntegerArgumentType.getInteger(ctx, "page")) },
                    ),
            )
            .then(
                ClientCommands.literal("refresh")
                    .executes {
                        refreshNow()
                        1
                    },
            )

    private fun suggestPlayers(builder: com.mojang.brigadier.suggestion.SuggestionsBuilder): java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> {
        val names = LinkedHashSet<String>()
        for (member in PartyListBackend.snapshot().members()) member.name()?.let(names::add)
        Minecraft.getInstance().player?.connection?.getListedOnlinePlayers()
            ?.forEach { info -> names.add(info.profile.name) }
        for (suggestion in DungeonStatsCommand.suggestions(names.toList(), builder.remaining)) {
            builder.suggest(suggestion)
        }
        return builder.buildFuture()
    }

    private fun showUsage(): Int {
        ChatNotice.sendGold(
            "§eShitter List commands:\n" +
                "§7/ga shitter add <name> <reason> §8(aliases: /ga sl, /gashitter)\n" +
                "§7/ga shitter remove <name> §8- remove your own report\n" +
                "§7/ga shitter check <name> [page] §8- view reports (5/page)\n" +
                "§7/ga shitter list [page] §8- browse flagged players\n" +
                "§7/ga shitter refresh §8- sync shared list now",
        )
        return 1
    }

    private fun cmdAdd(name: String, reason: String): Int {
        if (!ShitterListRules.isValidIgn(name)) {
            ChatNotice.sendGold("§cInvalid Minecraft username: $name")
            return 0
        }
        val clean = ShitterListRules.sanitizeReason(reason)
        if (clean.isEmpty()) {
            ChatNotice.sendGold("§cPlease enter a reason.")
            return 0
        }
        ShitterListService.addEntry(name, clean, apiUrlOverride.value()) { result ->
            val verb = if (result.overwritten) "Updated your entry for" else "Added"
            val color = if (result.sharedSynced) "§a" else "§e"
            ChatNotice.sendGold("$color$verb §f${result.targetName}§7: §f$clean §8(${result.detail})")
            diagnostics.event("ADD target=${result.targetName} overwrite=${result.overwritten} synced=${result.sharedSynced}")
        }
        return 1
    }

    private fun cmdRemove(name: String): Int {
        ShitterListService.removeOwnEntry(name, apiUrlOverride.value()) { ok, msg ->
            ChatNotice.sendGold((if (ok) "§a" else "§c") + msg)
            diagnostics.event("REMOVE target=$name ok=$ok")
        }
        return 1
    }

    private fun cmdView(name: String, page: Int): Int {
        val record = ShitterListRules.mergedRecord(ShitterListService.data(), null, name)
        if (record == null) {
            ChatNotice.sendGold("§aNo reports found for §f$name§a.")
            return 1
        }
        sendEntriesPage(record.targetName.ifBlank { name }, record, page, showKickButton = isLocalPartyLeader() && isInCurrentParty(name))
        return 1
    }

    private fun cmdList(page: Int): Int {
        val all = ShitterListRules.allMergedPlayers(ShitterListService.data())
        if (all.isEmpty()) {
            ChatNotice.sendGold("§7Shitter List is empty (${ShitterListService.lastStatus}).")
            return 1
        }
        val slice = ShitterListRules.paginate(all, page, ShitterListRules.PAGE_SIZE)
        val out = Component.literal("§c§lShitter List §7(${slice.totalItems} players — Page ${slice.page}/${slice.totalPages})\n")
        for (rec in slice.items) {
            val pname = rec.targetName.ifBlank { rec.targetUuid.take(8) }
            val latest = rec.sortedEntries().firstOrNull()
            val line = Component.literal(" §8• ")
                .append(
                    Component.literal(pname).withStyle { s ->
                        s.withColor(ChatFormatting.RED)
                            .withUnderlined(true)
                            .withClickEvent(ClickEvent.RunCommand("/ga shitter view $pname 1"))
                            .withHoverEvent(HoverEvent.ShowText(Component.literal("Click to view all reports for $pname")))
                    },
                )
                .append(Component.literal(" §7(${rec.entries.size})"))
            if (latest != null) {
                line.append(Component.literal(" §8- §f${latest.reason.take(60)} §7(by ${latest.reporterName})"))
            }
            out.append(line).append(Component.literal("\n"))
        }
        if (slice.totalPages > 1) {
            out.append(paginationBar("/ga shitter list", slice.page, slice.totalPages))
        }
        sendChat(out)
        return 1
    }

    private fun sendEntriesPage(
        displayName: String,
        record: ShitterListRules.PlayerRecord,
        requestedPage: Int,
        showKickButton: Boolean,
    ) {
        val entries = record.sortedEntries()
        val slice = ShitterListRules.paginate(entries, requestedPage, ShitterListRules.PAGE_SIZE)
        val header = Component.literal("§c§l[SHITTER] §f$displayName §7(${slice.totalItems} report${if (slice.totalItems == 1) "" else "s"})")
        if (showKickButton) {
            header.append(Component.literal(" "))
            header.append(
                Component.literal("[Kick]").withStyle { style ->
                    style.withColor(ChatFormatting.RED)
                        .withBold(true)
                        .withUnderlined(true)
                        .withClickEvent(ClickEvent.RunCommand("/party kick $displayName"))
                        .withHoverEvent(HoverEvent.ShowText(Component.literal("Click to run /party kick $displayName")))
                },
            )
        }
        val out = Component.empty().append(header).append(Component.literal("\n"))
        val startIndex = (slice.page - 1) * ShitterListRules.PAGE_SIZE
        for ((idx, entry) in slice.items.withIndex()) {
            out.append(
                Component.literal(" §8${startIndex + idx + 1}. §e${entry.reporterName}§7: §f${entry.reason}\n"),
            )
        }
        if (slice.totalPages > 1) {
            out.append(paginationBar("/ga shitter view $displayName", slice.page, slice.totalPages))
        }
        sendChat(out)
    }

    private fun paginationBar(baseCommand: String, page: Int, totalPages: Int): MutableComponent {
        val bar = Component.literal(" ")
        if (page > 1) {
            bar.append(
                Component.literal("[◀ Prev]").withStyle { s ->
                    s.withColor(ChatFormatting.AQUA)
                        .withUnderlined(true)
                        .withClickEvent(ClickEvent.RunCommand("$baseCommand ${page - 1}"))
                        .withHoverEvent(HoverEvent.ShowText(Component.literal("Previous page (${page - 1}/$totalPages)")))
                },
            )
        } else {
            bar.append(Component.literal("[◀ Prev]").withStyle(ChatFormatting.DARK_GRAY))
        }
        bar.append(Component.literal("  §7Page $page/$totalPages  "))
        if (page < totalPages) {
            bar.append(
                Component.literal("[Next ▶]").withStyle { s ->
                    s.withColor(ChatFormatting.AQUA)
                        .withUnderlined(true)
                        .withClickEvent(ClickEvent.RunCommand("$baseCommand ${page + 1}"))
                        .withHoverEvent(HoverEvent.ShowText(Component.literal("Next page (${page + 1}/$totalPages)")))
                },
            )
        } else {
            bar.append(Component.literal("[Next ▶]").withStyle(ChatFormatting.DARK_GRAY))
        }
        return bar
    }

    private fun sendChat(component: Component) {
        Minecraft.getInstance().gui?.hud?.chat?.addClientSystemMessage(component)
    }

    private fun localPlayerName(): String? = Minecraft.getInstance().player?.gameProfile?.name

    private fun isLocalPartyLeader(): Boolean = PartyListBackend.snapshot().isLeader(localPlayerName())

    private fun isInCurrentParty(name: String): Boolean =
        PartyListBackend.snapshot().members().any { it.name().equals(name, ignoreCase = true) }

    companion object {
        private const val SYNC_POLL_TICKS = 20L * 60L
        private const val TITLE_STAY_TICKS = 60
        private const val TITLE_FADE_IN_TICKS = 5
        private const val TITLE_FADE_OUT_TICKS = 10
        private val spec = ModuleSettingsSpec.of("Shitter List")

        private val refreshAction = ModuleAction(
            "Refresh Shared List",
            "Downloads the latest shared Shitter List from the server right now.",
            Runnable { INSTANCE.refreshNow() },
        )

        @JvmField
        val INSTANCE = ShitterListModule()
    }
}
