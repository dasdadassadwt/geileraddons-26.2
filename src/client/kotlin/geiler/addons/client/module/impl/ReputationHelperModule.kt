package geiler.addons.client.module.impl

import geiler.addons.client.crimson.CrimsonGraph
import geiler.addons.client.crimson.RescueGuide
import geiler.addons.client.crimson.ReputationRules
import geiler.addons.client.crimson.ReputationStore
import geiler.addons.client.farming.PestWidgetReader
import geiler.addons.client.hud.HudElement
import geiler.addons.client.hud.HudLine
import geiler.addons.client.hud.TextLinesPanel
import geiler.addons.client.inventory.EquipmentRules
import geiler.addons.client.kuudra.KuudraRules
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.location.Island
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleAction
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.module.SettingGroup
import geiler.addons.client.presentation.PlayerTabNameSource
import geiler.addons.client.profit.DropLists
import geiler.addons.client.render.EspRenderer
import geiler.addons.client.render.GeilerAddonsRenderTypes
import geiler.addons.client.render.ProjectedLabelRenderer
import geiler.addons.client.render.WorldRenderBuffer
import geiler.addons.client.slayer.SlayerSidebar
import geiler.addons.client.tabwidget.TabWidgetRules
import geiler.addons.client.tree.ChatText
import geiler.addons.client.utility.ChatNotice
import geiler.addons.client.utility.SkyblockItems
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.gui.screens.inventory.InventoryScreen
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.inventory.Slot
import net.minecraft.world.phys.Vec3

/** Crimson Isle daily quests: a list on the HUD, markers in the world and help with the rescue mission. */
class ReputationHelperModule private constructor(private val spec: ModuleSettingsSpec.Spec, reset: ModuleAction) : Module(
    "Reputation Helper",
    "Tracks your Crimson Isle daily quests, minibosses and Kuudra runs, and guides the rescue mission.",
    Category.MISCELLANEOUS,
    false,
    *spec.settings.toTypedArray(),
    reset,
) {
    private val hideCompleted = spec.toggle("hideCompleted")
    private val useHotkey = spec.toggle("useHotkey")
    private val hotkey = spec.text("hotkey")
    private val showLocations = spec.choice("showLocations")
    private val agentPath = spec.toggle("agentPath")
    private val hostagePath = spec.toggle("hostagePath")
    private val variant = spec.choice("variant")
    private val lookAhead = spec.slider("lookAhead")
    private val rainbow = spec.toggle("rainbow")
    private val solidColor = spec.color("solidColor")
    private val background = spec.toggle("background")

    private val diagnostics = moduleDiagnostics(Category.MISCELLANEOUS, 8, 100L, 300)
    private val rescue = RescueGuide { diagnostics.event(it) }

    /** A world spot to mark; minibosses are not marked from close by. */
    private class Marker(val label: String, val x: Double, val y: Double, val z: Double, val nearHidden: Boolean)

    private var markers = emptyList<Marker>()
    private var lines = emptyList<HudLine>()
    private var factionSeen = false
    private var questsSeen = false
    private var seenProfile: String? = null
    private var pendingBoss: Pair<String, Long>? = null
    private var lastLevel: ClientLevel? = null
    private var ticks = 0L
    private var highlighted = -1

    val panel: HudElement = TextLinesPanel(
        "reputation_helper", "Reputation Helper", this, { isActive() && listShown() }, { lines },
        listOf(HudLine("§e§lReputation Helper", -1), HudLine("§7Daily Quests (§e0§8/§e5 collected§7)", -1)),
        setOf(Island.CRIMSON_ISLE),
        background = { background.value() },
    )

    init {
        group(*spec.groups.toTypedArray(), SettingGroup("Data", null, false, listOf(reset), emptyList()))
    }

    override fun isActive(): Boolean = isEnabled() && HypixelModApi.currentIsland() == Island.CRIMSON_ISLE

    override fun inactiveReason(): String? {
        if (!isEnabled() || isActive()) return null
        return HypixelModApi.reasonNotOn(Island.CRIMSON_ISLE)
    }

    override fun onEnable() {
        clearView()
        diagnostics.enable(
            "background=${background.value()} hideCompleted=${hideCompleted.value()} useHotkey=${useHotkey.value()} hotkeyBound=${hotkey.value().isNotBlank()} " +
                "locations=${showLocations.value()} agentPath=${agentPath.value()} hostagePath=${hostagePath.value()} " +
                "variant=${variant.value()} lookAhead=${lookAhead.value().toInt()}",
        )
    }

    override fun onDisable() {
        clearView()
        diagnostics.disable()
    }

    override fun onWorldChanged() = clearView()

    private fun clearView() {
        markers = emptyList()
        lines = emptyList()
        factionSeen = false
        questsSeen = false
        pendingBoss = null
        rescue.reset()
        ticks = 0L
        highlighted = -1
    }

    private fun resetDay() {
        ReputationStore.current().clearDay()
        ReputationStore.save()
        clearView()
        diagnostics.event("RESET")
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val client = Minecraft.getInstance()
        val level = client.level
        val player = client.player
        if (level !== lastLevel) {
            lastLevel = level
            clearView()
        }
        if (level == null || player == null || !isActive()) return
        seenProfile?.let { ReputationStore.useProfile(it) }
        val data = DropLists.get(REPUTATION)
        rescue.prefetch()
        rescue.follow(player.x, player.y, player.z, player.onGround())
        val now = ticks++
        if (now % PATH_TICKS == 0L) rescue.replan(player.x, player.y, player.z)
        if (now % MENU_TICKS == 0L) readMenu(level)
        if (now % REFRESH_TICKS == 0L) {
            readTab()
            if (now % FETCH_TICKS == 0L) countItems(player, data)
            checkBoss()
            lines = buildLines(data)
            markers = buildMarkers(data)
            ReputationStore.save()
        }
        diagnostics.status {
            val day = ReputationStore.current()
            "faction=${day.faction.ifEmpty { "unknown" }} factionWidget=$factionSeen questWidget=$questsSeen " +
                "quests=${day.quests.size} bosses=${day.bosses.size} kuudra=${day.kuudra.size} markers=${markers.size} " +
                "repo=${data != null} graph=${CrimsonGraph.get()?.size() ?: 0} rescueTier=${rescue.tier} " +
                "course=${rescue.course?.current ?: "none"} pathTarget=${rescue.targetName} pathPoints=${rescue.path.size} suppressedEvents=$it"
        }
    }

    private fun readTab() {
        val rows = PestWidgetReader.currentTabInfos().map { TabWidgetRules.clean(PlayerTabNameSource.rawLine(it)) }
        val blocks = TabWidgetRules.parseIndices(rows)
        val day = ReputationStore.current()
        val faction = blocks["reputation"]?.firstNotNullOfOrNull { ReputationRules.faction(rows[it]) }
        factionSeen = faction != null
        if (faction != null && faction != day.faction) {
            day.faction = faction
            diagnostics.event("FACTION $faction")
        }
        val quests = blocks["factionquests"]
        questsSeen = quests != null
        for (index in quests.orEmpty()) {
            val row = ReputationRules.tabQuest(rows[index]) ?: continue
            val before = day.quests.size
            if (ReputationRules.accept(day.quests, row)) {
                day.clearDay()
                diagnostics.event("NEW_DAY")
                break
            }
            if (day.quests.size != before) diagnostics.event("QUEST ${row.name} need=${row.amount} done=${row.done}")
        }
    }

    private fun countItems(player: LocalPlayer, data: com.google.gson.JsonObject?) {
        val wanted = ReputationStore.current().quests.filter {
            it.state != ReputationRules.State.COLLECTED && ReputationRules.describe(it.name, data).kind == ReputationRules.Kind.FETCH
        }
        if (wanted.isEmpty()) return
        val inventory = player.inventory
        for (quest in wanted) {
            var count = 0
            for (slot in 0 until inventory.containerSize) {
                val stack = inventory.getItem(slot)
                if (!stack.isEmpty && ChatText.plain(stack.hoverName.string).trim() == quest.name) count += stack.count
            }
            advance(quest, count)
        }
    }

    private fun advance(quest: ReputationRules.Quest, count: Int) {
        if (!ReputationRules.progress(quest, count)) return
        ChatNotice.send("${quest.name} progress: ${quest.have}/${quest.need}")
        diagnostics.event("PROGRESS ${quest.name} ${quest.have}/${quest.need}")
    }

    private fun checkBoss() {
        val (name, due) = pendingBoss ?: return
        if (System.currentTimeMillis() < due) return
        pendingBoss = null
        val quest = ReputationStore.current().quests.firstOrNull { it.name == name } ?: return
        if (quest.state != ReputationRules.State.ACCEPTED || quest.need != 1) return
        quest.need = 2
        quest.have = 1
        ChatNotice.send("Fixed a wrong miniboss amount from the tab widget: $name needs 2.")
        diagnostics.event("MINIBOSS_AMOUNT $name 2")
    }

    private fun readMenu(level: ClientLevel) {
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return
        val title = ChatText.plain(screen.title.string).trim()
        val stack = screen.menu.slots.getOrNull(STATUS_SLOT)?.takeIf { it.hasItem() }?.item ?: return
        val sidebar = SlayerSidebar.read(level.scoreboard)
        if (BOARD_AREAS.none { it in sidebar }) return
        val day = ReputationStore.current()
        if (title == "Rescue") {
            ReputationRules.rescueTier(ChatText.plain(stack.hoverName.string))
                ?.let { rescue.readTier(it, day.faction, agentPath.value()) }
        }
        val kind = ReputationRules.Kind.entries.firstOrNull { it.menu.equals(title, ignoreCase = true) } ?: return
        val lore = SkyblockItems.loreLines(stack).map { ChatText.plain(it).trim() }
        val data = DropLists.get(REPUTATION)
        for (quest in day.quests) {
            if (ReputationRules.describe(quest.name, data).kind != kind) continue
            if (kind == ReputationRules.Kind.MINIBOSS && quest.need == 1) {
                val amount = ReputationRules.minibossAmount(lore.joinToString(" "))
                if (amount != null && amount > 1) {
                    quest.need = amount
                    diagnostics.event("MINIBOSS_AMOUNT ${quest.name} $amount")
                }
            }
            if (lore.any { it == "COMPLETE" } && quest.state != ReputationRules.State.COLLECTED) {
                quest.state = ReputationRules.State.COLLECTED
                quest.have = quest.need
                diagnostics.event("COLLECTED ${quest.name}")
            }
        }
    }

    fun onChatMessage(plain: String) {
        EquipmentRules.profileId(plain)?.let { seenProfile = it }
        if (!isActive()) return
        val day = ReputationStore.current()
        val data = DropLists.get(REPUTATION)
        rescue.onChat(plain, day.faction, agentPath.value(), hostagePath.value(), variant.value())
        fun quests(kind: ReputationRules.Kind) = day.quests.filter { ReputationRules.describe(it.name, data).kind == kind }
        ReputationRules.completedKind(plain)?.let { done ->
            val kind = if (done == "dojo") ReputationRules.Kind.DOJO else if (done == "rescue") ReputationRules.Kind.RESCUE else null
            if (kind != null) quests(kind).filter { it.state == ReputationRules.State.ACCEPTED }.forEach {
                it.state = ReputationRules.State.READY
                diagnostics.event("READY ${it.name}")
            }
        }
        ReputationRules.downedBoss(plain, ReputationRules.minibossNames(data))?.let { boss ->
            day.bosses.add(boss)
            diagnostics.event("BOSS_DOWN $boss")
            val quest = day.quests.firstOrNull { it.name == boss && it.state == ReputationRules.State.ACCEPTED } ?: return@let
            advance(quest, quest.have + 1)
            // The tab sometimes says one kill when two are asked: wait for it to confirm the quest.
            if (quest.need == 1) {
                quest.state = ReputationRules.State.ACCEPTED
                pendingBoss = quest.name to System.currentTimeMillis() + BOSS_CONFIRM_MS
            }
        }
        if (plain.trim() == "KUUDRA DOWN!") {
            val tier = Minecraft.getInstance().level?.let { KuudraRules.tierFrom(SlayerSidebar.read(it.scoreboard)) }
            diagnostics.event("KUUDRA_DOWN tier=$tier")
            if (tier != null && tier in 1..ReputationRules.KUUDRA_TIERS.size) {
                day.kuudra.add(tier)
                quests(ReputationRules.Kind.KUUDRA)
                    .filter { ReputationRules.describe(it.name, data).tier == tier && it.state == ReputationRules.State.ACCEPTED }
                    .forEach { it.state = ReputationRules.State.READY }
            }
        }
        ReputationRules.trophy(plain)?.let { fish ->
            day.quests.filter { it.name == fish }.forEach { advance(it, it.have + 1) }
        }
    }

    /** In the Dojo's Challenges menu, fills the test an accepted quest asks for; called before the slots draw. */
    fun drawSlotHighlights(graphics: GuiGraphicsExtractor, slots: List<Slot>) {
        if (!isActive()) return
        val client = Minecraft.getInstance()
        val screen = client.gui.screen() as? AbstractContainerScreen<*> ?: return
        if (ChatText.plain(screen.title.string).trim() != "Challenges") return
        val level = client.level ?: return
        if ("Dojo" !in SlayerSidebar.read(level.scoreboard)) return
        val data = DropLists.get(REPUTATION)
        val tests = ReputationStore.current().quests.filter { it.state == ReputationRules.State.ACCEPTED }
            .mapNotNull { ReputationRules.describe(it.name, data).dojo }
        if (tests.isEmpty()) return
        var filled = 0
        for (slot in slots) {
            if (slot.container is Inventory || !slot.hasItem()) continue
            val name = ChatText.plain(slot.item.hoverName.string)
            if (tests.none { it in name }) continue
            graphics.fill(slot.x, slot.y, slot.x + 16, slot.y + 16, DOJO_FILL)
            filled++
        }
        if (filled != highlighted) {
            highlighted = filled
            diagnostics.event("MENU_HIGHLIGHT dojo=$filled")
        }
    }

    private fun hotkeyHeld(): Boolean = AutoClickerModule.ClickKeys.key(hotkey.value())?.let { AutoClickerModule.ClickKeys.held(it) } == true

    private fun listShown(): Boolean {
        if (!useHotkey.value()) return true
        val screen = Minecraft.getInstance().gui.screen()
        return (screen == null || screen is InventoryScreen) && hotkeyHeld()
    }

    private fun locationsShown(): Boolean = when (showLocations.value()) {
        ALWAYS -> true
        WITH_HOTKEY -> Minecraft.getInstance().gui.screen() == null && hotkeyHeld()
        else -> false
    }

    private fun buildLines(data: com.google.gson.JsonObject?): List<HudLine> {
        val day = ReputationStore.current()
        val out = ArrayList<String>()
        out.add("§e§lReputation Helper")
        if (day.faction.isEmpty()) {
            out.add("§cFaction not found!")
            out.add("§7Enable the Reputation widget in §e/tab§7.")
        } else if (!questsSeen) {
            out.add("§cFaction Quests Widget not found!")
            out.add("§7Open §e/tab §7and enable it!")
        }
        if (data == null) out.add("§7Loading quest data...")
        if (day.quests.isNotEmpty()) {
            val collected = day.quests.count { it.state == ReputationRules.State.COLLECTED }
            out.add("§7Daily Quests (§e$collected§8/§e${ReputationRules.MAX_QUESTS} collected§7)")
            if (collected < ReputationRules.MAX_QUESTS) {
                for (quest in day.quests) {
                    if (hideCompleted.value() && quest.state == ReputationRules.State.COLLECTED) continue
                    val info = ReputationRules.describe(quest.name, data)
                    val state = if (quest.state == ReputationRules.State.ACCEPTED || info.kind == ReputationRules.Kind.UNKNOWN) "" else {
                        "§7[${quest.state.color}${quest.state.label}§7] "
                    }
                    val count = if (info.kind.counted && quest.state != ReputationRules.State.COLLECTED) " §e${quest.have}§8/§e${quest.need}" else ""
                    out.add("  $state§7${info.kind.label}: §f${info.display}$count")
                }
            }
        }
        val bosses = ReputationRules.minibossNames(data)
        if (bosses.isNotEmpty()) {
            val killed = bosses.count { it in day.bosses }
            out.add("§7Daily Bosses (§e$killed§8/§e${bosses.size} killed§7)")
            if (killed < bosses.size) {
                for (boss in bosses) {
                    if (hideCompleted.value() && boss in day.bosses) continue
                    out.add("  §5$boss§7: " + if (boss in day.bosses) "§aDone" else "§bTodo")
                }
            }
        }
        val tiers = ReputationRules.KUUDRA_TIERS.size
        out.add("§7Daily Kuudra (§e${day.kuudra.size}§8/§e$tiers killed§7)")
        if (day.kuudra.size < tiers) {
            for (tier in 1..tiers) {
                if (hideCompleted.value() && tier in day.kuudra) continue
                out.add("  §c${ReputationRules.kuudraName(tier)}§7: " + if (tier in day.kuudra) "§aDone" else "§bTodo")
            }
        }
        return out.map { HudLine(it, -1) }
    }

    private fun buildMarkers(data: com.google.gson.JsonObject?): List<Marker> {
        val day = ReputationStore.current()
        val out = ArrayList<Marker>()
        fun add(label: String, at: DoubleArray?, nearHidden: Boolean = false) {
            if (at != null) out.add(Marker(label, at[0], at[1], at[2], nearHidden))
        }
        val open = day.quests.filter { it.state == ReputationRules.State.ACCEPTED }
        val infos = open.map { ReputationRules.describe(it.name, data) }
        for (info in infos) {
            if (info.kind != ReputationRules.Kind.MINIBOSS && info.kind != ReputationRules.Kind.KUUDRA) add(info.display, info.location)
        }
        val board = day.quests.any { it.state == ReputationRules.State.READY } ||
            infos.any { it.kind == ReputationRules.Kind.FETCH || it.kind == ReputationRules.Kind.RESCUE }
        if (board && day.faction.isNotEmpty()) {
            CrimsonGraph.get()?.named("Quest Board (${day.faction})")?.firstOrNull()
                ?.let { out.add(Marker("Town Board", it.x, it.y, it.z, false)) }
        }
        for (boss in ReputationRules.minibossNames(data)) {
            if (boss in day.bosses && open.none { it.name == boss }) continue
            add(boss, ReputationRules.describe(boss, data).location, nearHidden = true)
        }
        if (day.kuudra.size < ReputationRules.KUUDRA_TIERS.size) {
            add("Kuudra", ReputationRules.describe("Kill Kuudra ${ReputationRules.KUUDRA_TIERS[0]} Tier", data).location)
        }
        return out
    }

    private fun visibleMarkers(player: LocalPlayer): List<Marker> =
        if (!locationsShown()) emptyList() else markers.filter {
            !it.nearHidden || player.distanceToSqr(it.x, it.y, it.z) > BOSS_HIDE * BOSS_HIDE
        }

    fun render(context: LevelRenderContext) {
        if (!isActive()) return
        val client = Minecraft.getInstance()
        val player = client.player ?: return
        val cam = client.gameRenderer.mainCamera().position()
        val pose = context.poseStack()
        val buffer = WorldRenderBuffer.current()
        fun box(x: Double, y: Double, z: Double, argb: Int) = EspRenderer.renderBox(
            pose, buffer, x - cam.x, y - cam.y, z - cam.z, 1.0, 1.0, 1.0, argb and FILL_MASK or FILL_ALPHA, argb, LINE_WIDTH, true,
        )
        fun line(a: Vec3, b: Vec3, argb: Int) = EspRenderer.renderLine(
            pose, buffer, a.x - cam.x, a.y - cam.y, a.z - cam.z, b.x - cam.x, b.y - cam.y, b.z - cam.z, argb, PATH_WIDTH, true,
        )
        for (marker in visibleMarkers(player)) box(marker.x, marker.y, marker.z, MARKER_COLOR)
        if (rescue.path.isNotEmpty()) {
            var previous = player.getEyePosition(client.deltaTracker.getGameTimeDeltaPartialTick(true)).add(0.0, -LINE_DROP, 0.0)
            for (point in rescue.path) {
                val next = Vec3(point.x, point.y, point.z)
                line(previous, next, courseColor(0))
                previous = next
            }
        }
        val course = rescue.course
        if (course != null && course.current >= 0) {
            val last = minOf(course.current + lookAhead.value().toInt(), course.points.size - 1)
            for (index in course.current..last) {
                val at = course.points[index]
                val color = courseColor(index)
                box(at[0], at[1], at[2], color)
                if (index < last) {
                    val to = course.points[index + 1]
                    line(Vec3(at[0] + 0.5, at[1] + 1.0, at[2] + 0.5), Vec3(to[0] + 0.5, to[1] + 1.0, to[2] + 0.5), color)
                }
            }
        }
        GeilerAddonsRenderTypes.endBatches(buffer)
    }

    private fun courseColor(index: Int): Int {
        if (!rainbow.value()) return solidColor.opaqueArgb()
        val cycle = (System.currentTimeMillis() % RAINBOW_MS) / RAINBOW_MS.toFloat()
        return java.awt.Color.HSBtoRGB(cycle - index / 12f, 1.0f, 0.7f)
    }

    fun renderHud(graphics: GuiGraphicsExtractor) {
        if (!isActive()) return
        val client = Minecraft.getInstance()
        val player = client.player ?: return
        if (client.gui.hud.isHidden()) return
        val camera = client.gameRenderer.mainCamera()
        for (marker in visibleMarkers(player)) {
            ProjectedLabelRenderer.drawFloatingText(
                graphics, camera, client.font, Vec3(marker.x + 0.5, marker.y + 1.5, marker.z + 0.5), marker.label, -1, 1.0f,
            )
        }
    }

    companion object {
        private const val REPUTATION = "CrimsonIsleReputation"
        private const val ALWAYS = "Always"
        private const val WITH_HOTKEY = "Only With Hotkey"
        private const val REFRESH_TICKS = 20L
        private const val FETCH_TICKS = 60L
        private const val MENU_TICKS = 5L
        private const val PATH_TICKS = 10L
        private const val STATUS_SLOT = 22
        private const val BOSS_CONFIRM_MS = 5_000L
        private const val BOSS_HIDE = 40.0
        private const val RAINBOW_MS = 4_000L
        private const val LINE_WIDTH = 2.0f
        private const val PATH_WIDTH = 5.0f
        private const val LINE_DROP = 0.2
        private const val MARKER_COLOR = -1
        private const val FILL_MASK = 0xFFFFFF
        private const val FILL_ALPHA = 40 shl 24
        private const val DOJO_FILL = 0x9955FFFF.toInt()
        private val BOARD_AREAS = listOf("Community Center", "Dragontail")

        @JvmField
        val INSTANCE: ReputationHelperModule = ReputationHelperModule(
            ModuleSettingsSpec.of("Reputation Helper"),
            ModuleAction("Reset Daily Data", "Forget today's quests, minibosses and Kuudra runs.") { INSTANCE.resetDay() },
        )
    }
}
