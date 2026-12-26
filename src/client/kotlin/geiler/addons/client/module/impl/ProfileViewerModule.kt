package geiler.addons.client.module.impl

import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.config.ModConfig
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.module.ReorderableSettings
import geiler.addons.client.module.Setting
import geiler.addons.client.profileviewer.ProfileViewerScreen
import geiler.addons.client.profileviewer.ProfileViewerTabs
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component

/** `/pv [name]` opens the Profile Viewer while on; off sends `/pv` on to the server. `/ga pv` always opens it. */
class ProfileViewerModule private constructor() : Module(
    "Profile Viewer",
    "/pv [player] (or /ga pv) shows a player's SkyBlock profiles: skills, dungeons, inventories, collections, pets, mining and slayers.",
    Category.MISCELLANEOUS,
    false,
    *spec.settings.toTypedArray(),
), ReorderableSettings {
    /** Garden and Museum tabs and the online status sign in to the SkyBlockPV backend (Mojang server-join check; the token stays with Mojang). */
    val gardenAndMuseum: BooleanSetting = spec.toggle("gardenAndMuseum")
    private val defaultTab = spec.choice("defaultTab")
    private val tabOrder = spec.text("tabOrder")
    private val tabToggles = spec.settings.filterIsInstance<BooleanSetting>()
        .filter { it.name().startsWith(TAB_PREFIX) }.associateBy { it.name().removePrefix(TAB_PREFIX) }

    // Logs counts and outcomes only: no player names and no profile numbers.
    private val diagnostics = moduleDiagnostics(Category.MISCELLANEOUS, 8, 100L, 200)
    private var lookups = 0
    private var failures = 0

    init {
        group(*spec.groups.toTypedArray())
    }

    /** The saved order is edited with the move buttons on the Tabs rows (or a right-click in the viewer), so its text box stays off the page. */
    override fun isSettingVisible(setting: Setting): Boolean = setting !== tabOrder && super.isSettingVisible(setting)

    /** The tab ids to show, in the saved order; [all] are the viewer's tabs in their default order. */
    fun tabsShown(all: List<String>): List<String> =
        ProfileViewerTabs.shown(ProfileViewerTabs.ordered(tabOrder.value(), all)) { tabToggles[it]?.value() ?: true }

    /** The tab that opens first: the chosen default when it is shown, else the first shown tab. */
    fun startTab(shown: List<String>): String = defaultTab.value().takeIf { it in shown } ?: shown.first()

    /** Moves [id] one place left or right among the shown tabs ([hidden] true: among all tabs) and saves the new order. */
    fun moveTab(id: String, delta: Int, all: List<String>, hidden: Boolean = false) {
        val order = ProfileViewerTabs.ordered(tabOrder.value(), all)
        val moved = ProfileViewerTabs.moved(order, id, delta) { hidden || (tabToggles[it]?.value() ?: true) }
        if (moved == order) return
        tabOrder.setValue(moved.joinToString(","))
        ModConfig.markDirty()
    }

    private fun tabId(setting: Setting): String? = (setting as? BooleanSetting)?.let { s ->
        s.name().removePrefix(TAB_PREFIX).takeIf { tabToggles[it] === s }
    }

    private fun allTabs(): List<String> = tabToggles.keys.toList()

    override fun reorderable(setting: Setting): Boolean = tabId(setting) != null

    override fun order(settings: List<Setting>): List<Setting> {
        val position = ProfileViewerTabs.ordered(tabOrder.value(), allTabs()).withIndex().associate { it.value to it.index }
        val sorted = settings.filter { tabId(it) != null }.sortedBy { position[tabId(it)] ?: Int.MAX_VALUE }
        var next = 0
        return settings.map { if (tabId(it) != null) sorted[next++] else it }
    }

    override fun canMove(setting: Setting, delta: Int): Boolean {
        val id = tabId(setting) ?: return false
        return ProfileViewerTabs.ordered(tabOrder.value(), allTabs()).indexOf(id) + delta in 0 until tabToggles.size
    }

    override fun move(setting: Setting, delta: Int) {
        tabId(setting)?.let { moveTab(it, delta, allTabs(), hidden = true) }
    }

    override fun onEnable() {
        diagnostics.enable("command=/pv gardenAndMuseum=${gardenAndMuseum.value()}")
    }

    override fun onDisable() {
        diagnostics.event("COUNTS lookups=$lookups failures=$failures")
        diagnostics.disable()
    }

    /** Runs `/pv`; [player] null means yourself. */
    fun command(player: String?, always: Boolean): Int {
        val mc = Minecraft.getInstance()
        if (!always && !isEnabled()) {
            // Raw packet: sendCommand would run this client /pv again and recurse until StackOverflowError.
            mc.player?.connection?.send(
                net.minecraft.network.protocol.game.ServerboundChatCommandPacket(if (player == null) "pv" else "pv $player"))
            return 1
        }
        val name = player ?: mc.player?.gameProfile?.name()
        if (name == null) {
            mc.gui.hud.chat.addClientSystemMessage(Component.literal("§c[Profile Viewer] No local player. Use /pv <name>."))
            return 0
        }
        diagnostics.event("OPEN self=${player == null}")
        mc.execute { mc.gui.setScreen(ProfileViewerScreen(mc.gui.screen(), name)) }
        return 1
    }

    fun onLookup() {
        lookups++
        diagnostics.event("LOOKUP n=$lookups")
    }

    fun onResult(ok: Boolean, profiles: Int, error: String?, millis: Long, timing: String) {
        if (!ok) failures++
        diagnostics.event("RESULT ok=$ok profiles=$profiles ms=$millis $timing error=${error ?: "-"}")
    }

    /** A lookup served from the 30 s cache. */
    fun onCached(profiles: Int) {
        diagnostics.event("CACHE_HIT profiles=$profiles")
    }

    /** An item whose vanilla tooltip threw; shown with name and lore instead (bounded by the diagnostics rate limit). */
    fun onTooltipFallback(error: String) {
        diagnostics.event("TOOLTIP_FALLBACK error=$error")
    }

    /** SkyBlockPV backend sign-in and Garden or Museum results; no names, ids or tokens. */
    /** Networth counted for the viewed profile: total, per category and whether the museum was in it. */
    fun onNetworth(total: Double, categories: Map<String, Long>, museum: Boolean, millis: Long) {
        diagnostics.event("NETWORTH total=${total.toLong()} museum=$museum ms=$millis " + categories.entries.joinToString(" ") { "${it.key.replace(' ', '_')}=${it.value}" })
    }

    /** A Dungeons-page cata answer: the target level and whether the mayor bonus was readable; no names. */
    fun onCata(target: Int, mayorKnown: Boolean) {
        diagnostics.event("CATA target=$target mayorKnown=$mayorKnown")
    }

    fun onBackend(text: String) {
        diagnostics.event(text)
    }

    /** Off-thread item build result: stacks built and how many fell back from the legacy fixer. */
    fun onItems(container: String, items: Int, fallbacks: Int) {
        Minecraft.getInstance().execute { diagnostics.event("ITEMS container=$container items=$items fallbacks=$fallbacks") }
    }

    companion object {
        private const val TAB_PREFIX = "Tab "
        private val spec = ModuleSettingsSpec.of("Profile Viewer")

        @JvmField
        val INSTANCE = ProfileViewerModule()
    }
}
