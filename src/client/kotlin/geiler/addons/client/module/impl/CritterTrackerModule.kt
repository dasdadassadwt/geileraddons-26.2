package geiler.addons.client.module.impl

import geiler.addons.client.hud.HudElement
import geiler.addons.client.hud.HudFrameMemo
import geiler.addons.client.hud.HudLine
import geiler.addons.client.hud.HudManager
import geiler.addons.client.hud.TextLinesPanel
import geiler.addons.client.hunting.BiomeStyle
import geiler.addons.client.hunting.Critter
import geiler.addons.client.hunting.CritterReports
import geiler.addons.client.hunting.CritterSpecies
import geiler.addons.client.hunting.PriceMode
import geiler.addons.client.hunting.SafariRun
import geiler.addons.client.hunting.SafariStats
import geiler.addons.client.hunting.ShardIcons
import geiler.addons.client.hunting.ShardPriceFeed
import geiler.addons.client.hunting.ShardValue
import geiler.addons.client.location.Island
import geiler.addons.client.location.SafariBiome
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.ChoiceSetting
import geiler.addons.client.module.ColorSetting
import geiler.addons.client.module.Module
import geiler.addons.client.utility.CoinFormat
import geiler.addons.client.utility.DurationText
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.ChatScreen
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.item.ItemStack

/**
 * Tracks Critter Safari runs alongside persistent Session/Total shard value and active time.
 * Per-run progress (run timer, caught critters, biome remaining skulls, missing panel, Hunter trades) resets every
 * Safari run; Session and Total stats persist across runs and can be toggled in settings or directly on the HUD.
 * The tracking itself lives in [CritterSafari].
 */
class CritterTrackerModule private constructor(private val settings: Settings) : Module(
    "Critter Tracker",
    "Tracks a Critter Safari run: dex progress, what is missing, Hunter trades, and Session/Total shard value.",
    Category.HUNTING,
    settings.visibility, settings.view, settings.progressPanel, settings.missingPanel, settings.tradePanel, settings.showHotspot,
    settings.showCounts, settings.showNearby, settings.nearbyThroughWalls, settings.uniqueOnly, settings.shardValue, settings.priceMode,
    settings.textColor,
) {
    override fun isActive(): Boolean = isEnabled() && CritterSafari.inSafari()

    override fun inactiveReason(): String? = if (isEnabled() && !isActive()) "Not in the Critter Safari" else null

    fun uniqueOnly(): Boolean = settings.uniqueOnly.value()
    fun shardValueOn(): Boolean = settings.shardValue.value()
    fun countsOn(): Boolean = settings.showCounts.value()
    fun nearbyOn(): Boolean = settings.showNearby.value() && isEnabled()
    fun nearbyThroughWalls(): Boolean = settings.nearbyThroughWalls.value()
    fun viewMode(): String = settings.view.value()

    /** Flips the Progress Panel setting and returns its new value (the `/critters panel` quick toggle). */
    fun toggleProgressPanel(): Boolean {
        settings.progressPanel.toggle()
        return settings.progressPanel.value()
    }

    fun cycleView(): String {
        val next = if (settings.view.value() == SafariStats.TOTAL) SafariStats.SESSION else SafariStats.TOTAL
        settings.view.setValue(next)
        return next
    }

    fun cyclePriceMode(): String {
        val next = when (settings.priceMode.value()) {
            "Instant Sell" -> "Sell Offer"
            "Sell Offer" -> "Both"
            else -> "Instant Sell"
        }
        settings.priceMode.setValue(next)
        return next
    }

    fun priceMode(): PriceMode = when (settings.priceMode.value()) {
        "Sell Offer" -> PriceMode.SELL_OFFER
        "Both" -> PriceMode.BOTH
        else -> PriceMode.INSTANT_SELL
    }

    /** Whether the panels belong on screen right now, given the Visibility setting. */
    fun showsHere(): Boolean = settings.visibility.value() == "Everywhere" || CritterSafari.inSafari()

    fun islands(): Set<Island> = if (settings.visibility.value() == "Everywhere") emptySet() else setOf(Island.SAFARI)

    // ---- value ----

    /** Coins for one run's shards at one price column; the bool is false while no price data has arrived. */
    fun value(run: SafariRun, offers: Boolean): Pair<Double, Boolean> =
        ShardValue.value(run.shardCounts(), ShardPriceFeed.prices(), offers) to ShardPriceFeed.hasPrices()

    /** Coins for Session or Total shards at one price column. */
    fun statsValue(mode: String, offers: Boolean): Pair<Double, Boolean> =
        CritterSafari.stats.value(mode, ShardPriceFeed.prices(), offers) to ShardPriceFeed.hasPrices()

    /** `Value: 1.23M` or `Value: 1.2M / 1.5M` (instant / offers), plus coins per hour for the selected Session/Total view. */
    private fun statsValueLines(viewMode: String, activeMs: Long): List<HudLine> {
        if (!settings.shardValue.value()) return emptyList()
        val color = settings.textColor.argb()
        val (instant, have) = statsValue(viewMode, false)
        val (offers, _) = statsValue(viewMode, true)
        val mode = priceMode()
        val shown = when (mode) {
            PriceMode.INSTANT_SELL -> CritterReports.valueText(instant, have)
            PriceMode.SELL_OFFER -> CritterReports.valueText(offers, have)
            PriceMode.BOTH -> "${CritterReports.valueText(instant, have)} / ${CritterReports.valueText(offers, have)}"
        }
        val perHour = when (mode) {
            PriceMode.SELL_OFFER -> ShardValue.perHour(offers, activeMs)
            else -> ShardValue.perHour(instant, activeMs)
        }
        val rate = if (!have) "-" else if (perHour > 0.0) "${CoinFormat.coins(perHour)}/h" else "-"
        return listOf(HudLine("Value: $shown  Per hour: $rate", color))
    }

    // ---- panels ----

    class MissingIcon(val critter: Critter, val remaining: Int)

    class BiomeRow(val label: String, val argb: Int, val missing: List<MissingIcon>)

    class ProgressModel(
        val header: List<HudLine>,
        val biomes: List<BiomeRow>,
        val footer: List<HudLine>,
    ) {
        fun isEmpty(): Boolean = header.isEmpty() && biomes.isEmpty() && footer.isEmpty()
        fun lineCount(): Int = header.size + biomes.size + footer.size
    }

    fun progressModel(): ProgressModel {
        CritterSafari.ensureStatsLoaded()
        val run = CritterSafari.currentOrLast()
        val viewMode = settings.view.value()
        val data = CritterSafari.stats.view(viewMode)
        if (run == null && data.isEmpty()) return ProgressModel(emptyList(), emptyList(), emptyList())

        val now = System.currentTimeMillis()
        val color = settings.textColor.argb()
        val live = run != null && CritterSafari.run === run

        val header = ArrayList<HudLine>()
        val biomes = ArrayList<BiomeRow>()
        if (run != null) {
            header.add(HudLine("${if (live) "Run" else "Last run"}: ${DurationText.padded(run.elapsedMillis(now), true)}", color))
            header.add(HudLine("Party ${run.partyUnique()}/${CritterSpecies.count()}  You ${run.ownUnique()}/${CritterSpecies.count()}", color))
            for (biome in SafariBiome.values()) {
                val total = CritterSpecies.inBiome(biome).size
                val done = run.partyUnique(biome)
                val missing = run.missing(biome).map { MissingIcon(it, run.remaining(it)) }
                biomes.add(BiomeRow("${biome.displayName()} $done/$total", BiomeStyle.argb(biome), missing))
            }
        }

        val footer = ArrayList<HudLine>()
        val pausedTag = if (viewMode == SafariStats.SESSION && CritterSafari.stats.isTimedOut(CritterSafari.inSafari(), now)) " §7(Idle)" else ""
        val runsText = if (data.runs > 0L) "  Runs: ${data.runs}" else ""
        footer.add(HudLine("$viewMode: ${DurationText.padded(data.activeMs, true)}$pausedTag$runsText", color))
        footer.addAll(statsValueLines(viewMode, data.activeMs))

        if (live && settings.showHotspot.value()) {
            CritterSafari.hotspot?.let { footer.add(HudLine("Hotspot: ${it.displayName()}", BiomeStyle.argb(it))) }
        }
        if (live && settings.showCounts.value()) {
            val w = CritterSafariWorld
            footer.add(HudLine("Walls left: Snooper ${w.snooper.remaining()}/${w.snooper.pos.size}, Troodon ${w.troodon.remaining()}/${w.troodon.pos.size}", color))
            footer.add(HudLine("Mounds: ${w.moundCount()} known, ${CritterSafari.moundsBroken} broken (${CritterSafari.moundRockmites} Rockmite)", color))
        }
        if (live && settings.showNearby.value()) {
            val nearby = CritterSpecies.all().filter { run.nearby(it) > 0 }
            if (nearby.isNotEmpty()) footer.add(HudLine("Nearby: " + nearby.joinToString(", ") { "${it.name} ${run.nearby(it)}" }, color))
        }
        return ProgressModel(header, biomes, footer)
    }

    fun missingLines(): List<HudLine> {
        val run = CritterSafari.run ?: return emptyList()
        val biome = SafariBiome.current() ?: return emptyList()
        val missing = run.missing(biome)
        val head = HudLine("Missing in ${biome.displayName()} (${missing.size})", BiomeStyle.argb(biome))
        if (missing.isEmpty()) return listOf(HudLine("${biome.displayName()} done", BiomeStyle.argb(biome)))
        return listOf(head) + missing.map {
            HudLine(CritterReports.missingName(run, it), it.rarity.argb, icon = ShardIcons.icon(it.bazaarId(), it.name))
        }
    }

    fun tradeLines(): List<HudLine> {
        if (CritterSafari.run == null) return emptyList()
        val player = Minecraft.getInstance().player ?: return emptyList()
        val found = CritterSafari.trades.nearestFirst(player.x, player.y, player.z)
        if (found.isEmpty()) return emptyList()
        val lines = ArrayList<HudLine>()
        lines.add(HudLine("Hunter trades", settings.textColor.argb()))
        for (trade in found) {
            val where = trade.spot?.let { s ->
                val d = Math.sqrt(trade.distanceSqr(player.x, player.y, player.z)).toInt()
                " (${s.biome?.displayName() ?: "?"}, ${d}m)"
            } ?: ""
            lines.add(HudLine("${trade.offer.npc}$where: ${trade.offer.critter.name} Shard for ${trade.offer.item}", trade.offer.critter.rarity.argb))
        }
        return lines
    }

    // ---- diagnostics ----

    private val diagnostics = moduleDiagnostics(Category.HUNTING, 8, 100L, 640)
    private var lastRunOpen = false

    override fun onEnable() {
        lastRunOpen = false
        CritterSafari.ensureStatsLoaded()
        diagnostics.enable(
            "visibility=${settings.visibility.value()} view=${settings.view.value()} value=${settings.shardValue.value()} " +
                "mode=${settings.priceMode.value()} uniqueOnly=${settings.uniqueOnly.value()} counts=${settings.showCounts.value()} " +
                "nearby=${settings.showNearby.value()} throughWalls=${settings.nearbyThroughWalls.value()}",
        )
    }

    override fun onDisable() {
        CritterSafari.persistStats(force = true)
        diagnostics.disable()
    }

    override fun onWorldChanged() {
        CritterSafari.persistStats(force = true)
    }

    /** Writes bounded STATUS/EVENT lines; call every client tick while enabled. Counts and states only, no names or coordinates. */
    fun diagnose() {
        if (!isEnabled()) return
        diagnostics.advance()
        val open = CritterSafari.run != null
        if (open != lastRunOpen) {
            lastRunOpen = open
            diagnostics.event(if (open) "RUN_OPEN ${CritterSafari.summary()}" else "RUN_CLOSE ${CritterSafari.lastRun?.let { CritterReports.summaryLine(it, it.elapsedMillis(System.currentTimeMillis())) } ?: "empty"}")
        }
        diagnostics.statusOnChangeBy(20L, { "$open${CritterSafari.run?.partyTotal()}${CritterSafari.trades.all().size}${settings.view.value()}" }) {
            CritterSafari.summary() + " view=${settings.view.value()} panels=${panelState()}"
        }
    }

    private fun panelState(): String =
        "p${progressModel().lineCount()}m${missingLines().size}t${tradeLines().size}"

    class Settings {
        val visibility = ChoiceSetting("Visibility", "Safari Only", "Safari Only", "Everywhere")
        val view = ChoiceSetting("View", SafariStats.SESSION, SafariStats.SESSION, SafariStats.TOTAL)
        val progressPanel = BooleanSetting("Progress Panel", true)
        val missingPanel = BooleanSetting("Missing Panel", true)
        val tradePanel = BooleanSetting("Hunter Trade Panel", true)
        val showHotspot = BooleanSetting("Show Hotspot", true)
        val showCounts = BooleanSetting("Show Wall And Mound Counts", true)
        val showNearby = BooleanSetting("Show Nearby Counts", false)
        val nearbyThroughWalls = BooleanSetting("Count Through Walls", false)
        val uniqueOnly = BooleanSetting("Unique Catches Only", false)
        val shardValue = BooleanSetting("Track Shard Value", true)
        val priceMode = ChoiceSetting("Price Mode", "Instant Sell", "Instant Sell", "Sell Offer", "Both")
        val textColor = ColorSetting("Text Color", 255, 255, 255)
    }

    /** A movable panel fed by one of this module's line builders, shown only where the Safari visibility setting allows. */
    private fun panel(id: String, title: String, wanted: () -> Boolean, content: () -> List<HudLine>, sample: List<HudLine>) =
        TextLinesPanel(
            id, title, this, { wanted() && showsHere() }, content, sample,
            background = { false }, islandsProvider = ::islands,
        )

    val progressHud: HudElement = CritterProgressHud(this, settings)

    val missingHud = panel(
        "critter_missing", "Critter Missing", { settings.missingPanel.value() }, ::missingLines,
        listOf(
            HudLine("Missing in Cavern (2)", BiomeStyle.argb(SafariBiome.CAVERN)),
            HudLine("Snoozle", 0xFF5555FF.toInt()),
            HudLine("Gemzie x2", 0xFFAA00AA.toInt()),
        ),
    )
    val tradesHud = panel(
        "critter_trades", "Critter Hunter Trades", { settings.tradePanel.value() }, ::tradeLines,
        listOf(
            HudLine("Hunter trades", 0xFFFFFFFF.toInt()),
            HudLine("Hunter Dennis (Icy, 42m): Gimmiegold Shard for Purple Gem", 0xFF5555FF.toInt()),
        ),
    )

    companion object {
        @JvmField
        val INSTANCE = CritterTrackerModule(Settings())
    }
}

/**
 * Custom HUD element for Critter Progress: renders per-biome remaining critters as shard player skulls (hiding done
 * critters), plus Run timer and Session/Total value & time with clickable View/Price/Reset controls when chat or an
 * inventory screen is open (matching [geiler.addons.client.profit.ProfitHud]).
 */
private class CritterProgressHud(
    private val module: CritterTrackerModule,
    private val settings: CritterTrackerModule.Settings,
) : HudElement {
    private class Hit(val x0: Int, val y0: Int, val x1: Int, val y1: Int, val action: String, val tooltip: String)

    private val memo = HudFrameMemo(build = { module.progressModel() })
    private var hits: List<Hit> = emptyList()
    private var confirmUntilMs = 0L

    override fun id(): String = "critter_progress"
    override fun displayName(): String = "Critter Progress"
    override fun module(): Module = module
    override fun hudIslands(): Set<Island> = module.islands()
    override fun drawsOverScreens(): Boolean = true

    override fun visible(): Boolean =
        module.isEnabled() && settings.progressPanel.value() && module.showsHere() && !memo.get().isEmpty()

    override fun previewMode(): String = if (visible()) "live" else "sample"

    private fun shownModel(): CritterTrackerModule.ProgressModel = if (visible()) memo.get() else sample()

    override fun width(font: Font?): Int = measure(font!!, shownModel(), controlsOpen()).first
    override fun height(font: Font?): Int = measure(font!!, shownModel(), controlsOpen()).second
    override fun previewWidth(font: Font?): Int = measure(font!!, shownModel(), false).first
    override fun previewHeight(font: Font?): Int = measure(font!!, shownModel(), false).second
    override fun anchorWidth(font: Font?, preview: Boolean): Int = 0
    override fun anchorHeight(font: Font?, preview: Boolean): Int = 0

    override fun render(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int) {
        draw(graphics, font, x, y, memo.get(), controlsOpen())
    }

    override fun renderPreview(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int) {
        draw(graphics, font, x, y, shownModel(), false)
    }

    private fun controlsOpen(): Boolean {
        val screen = Minecraft.getInstance().gui.screen()
        return screen is ChatScreen || screen is AbstractContainerScreen<*>
    }

    private fun lineStep(font: Font): Int = font.lineHeight + 1

    private fun biomeStep(font: Font, row: CritterTrackerModule.BiomeRow): Int =
        if (row.missing.isNotEmpty()) ICON_STEP else lineStep(font)

    private fun biomeLabelWidth(font: Font, biomes: List<CritterTrackerModule.BiomeRow>): Int =
        biomes.maxOfOrNull { font.width(it.label) } ?: 0

    private fun measure(font: Font, model: CritterTrackerModule.ProgressModel, open: Boolean): Pair<Int, Int> {
        val step = lineStep(font)
        val labelCol = biomeLabelWidth(font, model.biomes)
        var width = 0
        var height = 0

        for (line in model.header) {
            width = maxOf(width, font.width(line.text))
            height += step
        }
        for (row in model.biomes) {
            val iconsWidth = if (row.missing.isEmpty()) 0 else BIOME_GAP + row.missing.size * ICON_STEP
            width = maxOf(width, labelCol + iconsWidth)
            height += biomeStep(font, row)
        }
        for (line in model.footer) {
            width = maxOf(width, font.width(line.text))
            height += step
        }
        if (open) {
            height += CONTROLS_GAP
            val row1 = "View: ${settings.view.value()}  Price: ${settings.priceMode.value()}"
            width = maxOf(width, font.width(row1))
            height += step
            if (settings.view.value() == SafariStats.SESSION) {
                width = maxOf(width, font.width("Click again to reset"))
                height += step
            }
        }
        return width + 2 to height
    }

    private fun draw(
        graphics: GuiGraphicsExtractor,
        font: Font,
        x: Int,
        y: Int,
        model: CritterTrackerModule.ProgressModel,
        open: Boolean,
    ) {
        if (model.isEmpty()) {
            hits = emptyList()
            return
        }
        val step = lineStep(font)
        val labelCol = biomeLabelWidth(font, model.biomes)
        val mouse = if (open) mouseLocal(font) else null
        val found = ArrayList<Hit>()
        var hovered: Hit? = null

        fun hit(x0: Int, y0: Int, x1: Int, y1: Int, action: String, tooltip: String): Boolean {
            val area = Hit(x0, y0, x1, y1, action, tooltip)
            found.add(area)
            val over = mouse != null && mouse.first >= x0 && mouse.first < x1 && mouse.second >= y0 && mouse.second < y1
            if (over) hovered = area
            return over
        }

        var rowY = 0
        for (line in model.header) {
            graphics.text(font, line.text, x, y + rowY, line.argb)
            rowY += step
        }

        for (row in model.biomes) {
            val h = biomeStep(font, row)
            val textY = if (row.missing.isNotEmpty()) rowY + (ICON_STEP - font.lineHeight) / 2 else rowY
            graphics.text(font, row.label, x, y + textY, row.argb)
            var iconX = x + labelCol + BIOME_GAP
            for (icon in row.missing) {
                val stack: ItemStack = ShardIcons.icon(icon.critter.bazaarId(), icon.critter.name)
                graphics.item(stack, iconX, y + rowY)
                if (icon.remaining > 1) {
                    graphics.itemDecorations(font, stack, iconX, y + rowY, icon.remaining.toString())
                }
                iconX += ICON_STEP
            }
            rowY += h
        }

        for (line in model.footer) {
            graphics.text(font, line.text, x, y + rowY, line.argb)
            rowY += step
        }

        fun label(text: String, lx: Int, ly: Int): Int {
            graphics.text(font, text, x + lx, y + ly, GRAY)
            return lx + font.width(text)
        }

        fun link(text: String, lx: Int, ly: Int, argb: Int, action: String, tooltip: String): Int {
            val w = font.width(text)
            val over = hit(lx, ly - 1, lx + w, ly + step, action, tooltip)
            val color = if (over) HOVER else argb
            graphics.text(font, text, x + lx, y + ly, color)
            graphics.fill(x + lx, y + ly + font.lineHeight, x + lx + w, y + ly + font.lineHeight + 1, color)
            return lx + w
        }

        if (open) {
            rowY += CONTROLS_GAP
            val nextView = if (settings.view.value() == SafariStats.TOTAL) SafariStats.SESSION else SafariStats.TOTAL
            val nextPrice = when (settings.priceMode.value()) {
                "Instant Sell" -> "Sell Offer"
                "Sell Offer" -> "Both"
                else -> "Instant Sell"
            }
            var cx = label("View: ", 0, rowY)
            cx = link(settings.view.value(), cx, rowY, WHITE, ACTION_VIEW, "Click for $nextView")
            cx = label("Price: ", cx + 8, rowY)
            link(settings.priceMode.value(), cx, rowY, WHITE, ACTION_PRICE, "Click for $nextPrice")
            rowY += step
            if (settings.view.value() == SafariStats.SESSION) {
                val confirming = System.currentTimeMillis() < confirmUntilMs
                link(
                    if (confirming) "Click again to reset" else "Reset session",
                    0, rowY, RED, ACTION_RESET, "Clears current Session stats (keeps Total)",
                )
            }
        }

        val over = hovered
        if (over != null && over.tooltip.isNotEmpty()) {
            val ty = over.y1 + 3
            val tx = over.x0
            graphics.fill(x + tx - 3, y + ty - 3, x + tx + font.width(over.tooltip) + 3, y + ty + 11, 0xF0170B1F.toInt())
            graphics.text(font, over.tooltip, x + tx, y + ty, WHITE)
        }
        hits = found
    }

    private fun mouseLocal(font: Font): Pair<Double, Double> {
        val mc = Minecraft.getInstance()
        val scale = HudManager.scale(this).toDouble()
        val x = HudManager.x(this, font, mc.window.guiScaledWidth)
        val y = HudManager.y(this, font, mc.window.guiScaledHeight)
        return (mc.mouseHandler.getScaledXPos(mc.window) - x) / scale to (mc.mouseHandler.getScaledYPos(mc.window) - y) / scale
    }

    override fun mouseClicked(localX: Double, localY: Double, button: Int): Boolean {
        if (button != 0 || !controlsOpen()) return false
        val action = hits.lastOrNull { localX >= it.x0 && localX < it.x1 && localY >= it.y0 && localY < it.y1 }?.action ?: return false
        val now = System.currentTimeMillis()
        when (action) {
            ACTION_VIEW -> {
                module.cycleView()
                confirmUntilMs = 0L
            }
            ACTION_PRICE -> module.cyclePriceMode()
            ACTION_RESET -> if (now < confirmUntilMs) {
                CritterSafari.resetSession()
                confirmUntilMs = 0L
            } else {
                confirmUntilMs = now + CONFIRM_MS
            }
            else -> return false
        }
        memo.invalidate()
        return true
    }

    private fun sample(): CritterTrackerModule.ProgressModel {
        val forestMissing = listOfNotNull(CritterSpecies.byName("Parakeet"), CritterSpecies.byName("Macaw"))
            .map { CritterTrackerModule.MissingIcon(it, 1) }
        val cavernMissing = listOfNotNull(
            CritterSpecies.byName("Snoozle")?.let { CritterTrackerModule.MissingIcon(it, 1) },
            CritterSpecies.byName("Gemzie")?.let { CritterTrackerModule.MissingIcon(it, 2) },
        )
        return CritterTrackerModule.ProgressModel(
            header = listOf(
                HudLine("Run: 04m 18s", WHITE),
                HudLine("Party 23/37  You 15/37", WHITE),
            ),
            biomes = listOf(
                CritterTrackerModule.BiomeRow("Forest 7/9", BiomeStyle.argb(SafariBiome.FOREST), forestMissing),
                CritterTrackerModule.BiomeRow("Cavern 7/9", BiomeStyle.argb(SafariBiome.CAVERN), cavernMissing),
                CritterTrackerModule.BiomeRow("Icy 9/9", BiomeStyle.argb(SafariBiome.ICY), emptyList()),
                CritterTrackerModule.BiomeRow("Haunted 10/10", BiomeStyle.argb(SafariBiome.HAUNTED), emptyList()),
            ),
            footer = listOf(
                HudLine("Session: 42m 10s  Runs: 6", WHITE),
                HudLine("Value: 18.4M  Per hour: 26.2M/h", WHITE),
            ),
        )
    }

    private companion object {
        const val ICON_STEP = 17
        const val BIOME_GAP = 4
        const val CONTROLS_GAP = 2
        const val CONFIRM_MS = 3_000L
        const val WHITE = 0xFFFFFFFF.toInt()
        const val GRAY = 0xFFAAAAAA.toInt()
        const val HOVER = 0xFFFFFF80.toInt()
        const val RED = 0xFFFF7B7B.toInt()
        const val ACTION_VIEW = "view"
        const val ACTION_PRICE = "price"
        const val ACTION_RESET = "reset"
    }
}
