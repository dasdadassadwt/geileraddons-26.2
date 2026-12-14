package geiler.addons.client.module.impl

import geiler.addons.client.access.PlayerTabOverlayAccess
import geiler.addons.client.friends.FriendsAutofill
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.location.Island
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.ChoiceSetting
import geiler.addons.client.module.Module
import geiler.addons.client.module.Setting
import geiler.addons.client.module.SettingGroup
import geiler.addons.client.party.PartyListBackend
import geiler.addons.client.tablist.CompactTabList
import geiler.addons.client.tablist.CompactTabList.Line
import geiler.addons.client.tablist.CompactTabList.Type
import geiler.addons.client.utility.SkyblockItems
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.PlayerFaceExtractor
import net.minecraft.network.chat.Component
import kotlin.random.Random

/**
 * SkyHanni's Compact Tab List with its Advanced Player List (LGPL-2.1, behavior ported): on SkyBlock the tab list is
 * redrawn as compact columns of sections, the footer becomes an "Other" column, and the player rows can be sorted and
 * their names restyled. Parsing and layout live in [CompactTabList].
 */
class CompactTabListModule private constructor(private val s: Settings) : Module(
    "Compact Tab List",
    "Compact the tab list to make it look much nicer.",
    Category.VISUAL,
    false,
    *s.all().toTypedArray(),
) {
    private class Settings {
        val toggleTab = BooleanSetting("Toggle Tab", false)
        val hideAdverts = BooleanSetting("Hide Hypixel Adverts", false)
        val hideFireSales = BooleanSetting("Hide Fire Sale Adverts", false)
        val hideBackground = BooleanSetting("Hide Tab Background", false)
        val sort = ChoiceSetting("Player Sort", CompactTabList.Sort.RANK.label, *CompactTabList.Sort.entries.map { it.label }.toTypedArray())
        val reverse = BooleanSetting("Invert Sort", false)
        val hideIcons = BooleanSetting("Hide Player Icons", false)
        val hideRankColor = BooleanSetting("Hide Rank Color", false)
        val hideEmblem = BooleanSetting("Hide Emblems", false)
        val hideLevel = BooleanSetting("Hide Level", false)
        val hideLevelBrackets = BooleanSetting("Hide Level Brackets", false)
        val levelColor = BooleanSetting("Level Color As Name", false)
        val bingoNumber = BooleanSetting("Bingo Rank Number", false)
        val hideFactions = BooleanSetting("Hide Factions", false)
        val markSpecial = BooleanSetting("Mark Special Persons", false)

        val main = listOf<Setting>(toggleTab, hideAdverts, hideFireSales, hideBackground)
        val advanced = listOf<Setting>(
            sort, reverse, hideIcons, hideRankColor, hideEmblem, hideLevel, hideLevelBrackets, levelColor, bingoNumber,
            hideFactions, markSpecial,
        )

        fun all(): List<Setting> = main + advanced
    }

    init {
        group(SettingGroup(null, *s.main.toTypedArray()), SettingGroup.folded("Advanced Player List", *s.advanced.toTypedArray()))
    }

    private val diagnostics = moduleDiagnostics(Category.VISUAL, 8, 200L, 300)
    private var columns: List<List<Line>> = emptyList()
    private var header: List<String> = emptyList()
    private var footer: List<String> = emptyList()
    private var lastInput = 0
    private var ticks = 0
    private var rebuilds = 0
    private var players = 0
    private var draws = 0
    private var wasPressed = false
    private var toggled = false
    private val randomOrder = HashMap<String, Pair<Int, Long>>()

    override fun settingTooltip(setting: Setting): String? = when (setting) {
        s.toggleTab -> "Use the tab key to toggle the tab list, not show tab list while the key is pressed."
        s.hideAdverts -> "Hide text advertising the Hypixel server or store in the tablist."
        s.hideFireSales -> "Hide fire sales from the tablist."
        s.hideBackground -> "Hides the main background in tab."
        s.sort -> "Change the sort order of player names in the tab list."
        s.reverse -> "Flip the player list order on its head (also works with default rank)."
        s.hideIcons -> "Hide the icons/skins of players in the tab list."
        s.hideRankColor -> "Hide the player rank color."
        s.hideEmblem -> "Hide the emblems behind the player name."
        s.hideLevel -> "Hide the SkyBlock level numbers."
        s.hideLevelBrackets -> "Hide the gray brackets in front of and behind the level numbers."
        s.levelColor -> "Use the color of the SkyBlock level for the player color."
        s.bingoNumber -> "Show the number of the bingo rank next to the icon. Useful if you are not so familiar with bingo."
        s.hideFactions -> "Hide the icon of the Crimson Isle Faction in the tab list."
        s.markSpecial -> "Show special icons behind the name of party members and friends."
        else -> null
    }

    override fun onEnable() {
        columns = emptyList()
        lastInput = 0
        toggled = false
        diagnostics.enable("toggleTab=${s.toggleTab.value()} sort=${s.sort.value()} hideAdverts=${s.hideAdverts.value()}")
    }

    override fun onDisable() {
        columns = emptyList()
        diagnostics.disable()
    }

    private fun active(): Boolean = isEnabled() && SkyblockItems.inSkyblock()

    /** Vanilla's tab overlay asks to draw (the key is held): true when this module draws instead. */
    fun replaceVanilla(graphics: GuiGraphicsExtractor): Boolean {
        if (!active()) return false
        if (!s.toggleTab.value()) draw(graphics)
        return true
    }

    /** HUD hook: draws the tab list while Toggle Tab has it switched on. */
    fun renderToggled(graphics: GuiGraphicsExtractor) {
        if (active() && s.toggleTab.value() && toggled && Minecraft.getInstance().gui.screen() == null) draw(graphics)
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val mc = Minecraft.getInstance()
        if (!active() || mc.player == null) {
            columns = emptyList()
            return
        }
        if (s.toggleTab.value() && mc.gui.screen() == null) {
            val pressed = mc.options.keyPlayerList.isDown
            if (pressed && !wasPressed) {
                toggled = !toggled
                diagnostics.event("TOGGLE shown=$toggled")
            }
            wasPressed = pressed
        }
        if (ticks++ % REBUILD_TICKS == 0) rebuild(mc)
        diagnostics.status {
            "columns=${columns.size} lines=${columns.sumOf { it.size }} players=$players footer=${footer.size} " +
                "rebuilds=$rebuilds draws=$draws toggled=$toggled island=${HypixelModApi.currentIsland()} suppressedEvents=$it"
        }
    }

    private fun rebuild(mc: Minecraft) {
        val overlay = mc.gui.hud.getTabList()
        val access = overlay as PlayerTabOverlayAccess
        val tab = access.`geileraddons$getPlayerInfos`().map { CompactTabList.legacy(overlay.getNameForDisplay(it)) }
        val footerLines = access.`geileraddons$getFooter`()?.let { CompactTabList.legacyLines(it) }
        val headerLines = access.`geileraddons$getHeader`()?.let { CompactTabList.legacyLines(it) }.orEmpty()
        val input = listOf(tab, footerLines, headerLines, s.advanced.map { (it as? BooleanSetting)?.value() ?: s.sort.value() }).hashCode()
        if (input == lastInput && columns.isNotEmpty()) return
        lastInput = input
        val island = HypixelModApi.currentIsland()
        val own = mc.player?.gameProfile?.name
        val party = PartyListBackend.snapshot().members().mapNotNull { it.name()?.lowercase(java.util.Locale.ROOT) }.toSet()
        val context = CompactTabList.Context(
            keepOrder = island == Island.CATACOMBS || island == Island.KUUDRA,
            crimsonIsle = island == Island.CRIMSON_ISLE,
            social = { name ->
                when {
                    name == own -> CompactTabList.Social.ME
                    name.lowercase(java.util.Locale.ROOT) in party -> CompactTabList.Social.PARTY
                    FriendsAutofill.isFriend(name) -> CompactTabList.Social.FRIEND
                    else -> CompactTabList.Social.OTHER
                }
            },
            randomOrder = ::random,
        )
        val layout = CompactTabList.layout(tab, footerLines, options(), context)
        columns = layout.columns
        players = layout.players
        header = headerLines
        footer = footerLines.orEmpty()
        rebuilds++
        diagnostics.event("REBUILD tabLines=${tab.size} players=$players columns=${columns.size} footer=${footer.size} keepOrder=${context.keepOrder}")
    }

    /** SkyHanni keeps a random order per name for 20 minutes. */
    private fun random(name: String): Int {
        val now = System.currentTimeMillis()
        val cached = randomOrder[name]
        if (cached != null && now - cached.second < RANDOM_KEEP_MS) return cached.first
        if (randomOrder.size > 500) randomOrder.entries.removeIf { now - it.value.second >= RANDOM_KEEP_MS }
        return (Random.nextDouble() * 500).toInt().also { randomOrder[name] = it to now }
    }

    private fun options() = CompactTabList.Options(
        sort = CompactTabList.Sort.of(s.sort.value()),
        reverse = s.reverse.value(),
        hideRankColor = s.hideRankColor.value(),
        hideEmblem = s.hideEmblem.value(),
        hideLevel = s.hideLevel.value(),
        hideLevelBrackets = s.hideLevelBrackets.value(),
        levelColorAsName = s.levelColor.value(),
        bingoRankNumber = s.bingoNumber.value(),
        hideFactions = s.hideFactions.value(),
        markSpecial = s.markSpecial.value(),
    )

    /** SkyHanni `TabListRenderer.drawTabList`. */
    private fun draw(graphics: GuiGraphicsExtractor) {
        val shown = columns.map { CompactTabList.dropFireSales(it, s.hideFireSales.value()) }.filter { it.isNotEmpty() }
        if (shown.isEmpty()) return
        draws++
        val mc = Minecraft.getInstance()
        val font = mc.font
        fun width(line: Line): Int {
            var w = font.width(lineText(mc, line))
            if (line.type == Type.PLAYER) w += 8 + 2
            if (line.type == Type.TEXT) w += 4
            return w
        }
        fun maxWidth(column: List<Line>) = column.maxOfOrNull(::width) ?: 0
        val maxLines = shown.maxOf { it.size }
        val totalWidth = shown.sumOf { maxWidth(it) + COLUMN_SPACING } - COLUMN_SPACING
        var totalHeight = maxLines * LINE_HEIGHT
        // SkyHanni keeps only the header and footer lines that carry the advert.
        val (head, foot) = listOf(header, footer).map { lines ->
            if (s.hideAdverts.value()) return@map emptyList()
            lines.filter { it.contains(CompactTabList.ADVERT) }.also { totalHeight += it.size * LINE_HEIGHT + TAB_PADDING }
        }
        val screenMiddle = graphics.guiWidth() / 2
        val x = screenMiddle - totalWidth / 2
        val y = 10
        if (!s.hideBackground.value()) {
            graphics.fill(x - COLUMN_SPACING, y - TAB_PADDING, screenMiddle + totalWidth / 2 + COLUMN_SPACING, 10 + totalHeight + TAB_PADDING, BACKGROUND)
        }
        var headerY = y
        for (line in head) {
            graphics.text(font, line, x + totalWidth / 2 - font.width(line) / 2, headerY, -1)
            headerY += LINE_HEIGHT
        }
        drawColumns(graphics, x, headerY, shown, ::maxWidth)
        var footerY = y + totalHeight - foot.size * LINE_HEIGHT + TAB_PADDING / 2 + 1
        for (line in foot) {
            graphics.text(font, line, x + totalWidth / 2 - font.width(line) / 2, footerY, -1)
            footerY += LINE_HEIGHT
        }
    }

    private fun drawColumns(graphics: GuiGraphicsExtractor, x: Int, headerY: Int, shown: List<List<Line>>, maxWidth: (List<Line>) -> Int) {
        val mc = Minecraft.getInstance()
        val font = mc.font
        var middleX = x
        for (column in shown) {
            var middleY = if (s.hideAdverts.value()) headerY else headerY + TAB_PADDING + 2
            val columnWidth = maxWidth(column)
            graphics.fill(
                middleX - TAB_PADDING + 1, middleY - TAB_PADDING + 1,
                middleX + columnWidth + TAB_PADDING - 2, middleY + column.size * LINE_HEIGHT + TAB_PADDING - 2,
                if (s.hideBackground.value()) 0x8F262626.toInt() else 0x20AAAAAA,
            )
            for (line in column) {
                var lineX = middleX
                if (line.type == Type.PLAYER && !s.hideIcons.value()) {
                    line.username()?.let { mc.connection?.getPlayerInfo(it) }?.let { info ->
                        PlayerFaceExtractor.extractRenderState(graphics, info.skin.body().texturePath(), lineX, middleY, 8, info.showHat(), false, -1)
                    }
                    lineX += 8 + 2
                }
                val text = lineText(mc, line)
                val drawX = if (line.type == Type.TITLE) lineX + columnWidth / 2 - font.width(text) / 2 else lineX
                graphics.text(font, text, drawX, middleY, -1)
                middleY += LINE_HEIGHT
            }
            middleX += columnWidth + COLUMN_SPACING
        }
    }

    private fun lineText(mc: Minecraft, line: Line): Component {
        val raw = line.customName ?: line.text
        if (line.type != Type.PLAYER) return Component.literal(raw)
        val username = line.username()
        val uuid = username?.let { mc.connection?.getPlayerInfo(it)?.profile?.id() }
        return geiler.addons.client.presentation.ModUserBadge.decorateCompactTabLine(uuid, username, raw)
    }

    companion object {
        private const val LINE_HEIGHT = 8 + 1
        private const val TAB_PADDING = 3
        private const val COLUMN_SPACING = 6
        private const val BACKGROUND = -0x80000000
        private const val REBUILD_TICKS = 5
        private const val RANDOM_KEEP_MS = 20 * 60_000L

        @JvmField
        val INSTANCE = CompactTabListModule(Settings())
    }
}
