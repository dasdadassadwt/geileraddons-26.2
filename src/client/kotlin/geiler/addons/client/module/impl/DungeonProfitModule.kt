package geiler.addons.client.module.impl

import geiler.addons.client.dungeon.DungeonContextTracker
import geiler.addons.client.dungeon.DungeonFloor
import geiler.addons.client.dungeon.DungeonLogImporter
import geiler.addons.client.dungeon.DungeonProfitRules
import geiler.addons.client.dungeon.f7.CroesusRules
import geiler.addons.client.itemlist.ItemListRepository
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.location.Island
import geiler.addons.client.module.Category
import geiler.addons.client.module.ModuleAction
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.profit.ItemGainFeed
import geiler.addons.client.profit.ProfitHud
import geiler.addons.client.profit.ProfitItems
import geiler.addons.client.profit.ProfitRules
import geiler.addons.client.profit.ProfitSettings
import geiler.addons.client.profit.ProfitTrackerModule
import geiler.addons.client.utility.ChatNotice
import geiler.addons.client.utility.ClientJsonFile
import geiler.addons.client.utility.ClientThread
import geiler.addons.client.utility.ModPaths
import geiler.addons.client.utility.SkyblockItems
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import java.nio.file.Path
import java.util.Locale

/**
 * Dungeon Profit Tracker: tracks actually opened dungeon reward chests (in-dungeon and at Croesus) plus Kismet
 * Feather rerolls, grouped automatically by floor with Session and Total views. Shown inside dungeons, in dungeon
 * chest/Croesus menus, and within the configured radius of Croesus in the Dungeon Hub.
 */
class DungeonProfitModule private constructor() : ProfitTrackerModule(
    "Dungeon Profit Tracker",
    "Tracks opened dungeon reward chests and Croesus profit per floor, with background Minecraft log import.",
    Category.F7,
    "dungeon",
    "profit_dungeon",
    ProfitSettings(),
    spec.settings + listOf(importLogsAction, clearImportHistoryAction),
) {
    private val filterMode = spec.choice("filterMode")
    private val filterFloor = spec.choice("filterFloor")
    private val croesusRadius = spec.slider("croesusRadius")
    private val includeEssence = spec.toggle("includeEssence")
    private val estimateLogCosts = spec.toggle("estimateLogCosts")
    private val customLogsFolder = spec.text("customLogsFolder")

    private class PendingOpenedChest(
        val tier: String,
        val floor: DungeonFloor?,
        val coinCost: Long,
        val usesKey: Boolean,
        val seenAtMs: Long,
    )

    private class ActiveCroesusRun(
        val floor: DungeonFloor,
        val approxFinishedAtMs: Long?,
        val alreadyOpened: Boolean,
        val selectedAtMs: Long,
        var matchedRunId: String? = null,
    )

    private val block = DungeonProfitRules.ChestBlock()
    private var activeFloor: DungeonFloor? = null
    private var lastPreviewFloor: DungeonFloor? = null
    private var lastPreviewAtMs = 0L
    private var lastRngMeterFloor: DungeonFloor? = null
    private var lastRngMeterAtMs = 0L
    private var pendingChest: PendingOpenedChest? = null
    private var activeCroesusRun: ActiveCroesusRun? = null
    private var lastInDungeonRunId: String? = null
    private var lastRecordedRunFloor: DungeonFloor? = null
    private var lastRecordedRunAtMs = 0L
    private var runHistoryLoaded: DungeonProfitRules.RunHistory? = null
    private var runHistoryLoadFailed = false
    private var runSeq = 0L
    private var inChestMenu = false
    private var nearCroesus = false

    override val fallbackTitle: String = "All Dungeons"

    override fun islands(): Set<Island> = setOf(Island.CATACOMBS, Island.DUNGEON_HUB)

    override fun wantsGains(): Boolean =
        isEnabled() && (onActivityIsland() || DungeonContextTracker.inDungeon() || inChestMenu)

    override fun fallbackBucket(): String? = activeFloor?.let(DungeonProfitRules::bucketKey) ?: DungeonProfitRules.UNKNOWN_BUCKET

    override fun supportsPause(): Boolean = false

    override fun panelBucket(view: String): ProfitRules.Bucket =
        DungeonProfitRules.aggregateBuckets(ledger.view(view), filterMode.value(), filterFloor.value(), activeFloor)

    override fun panelActiveMs(view: String, bucket: ProfitRules.Bucket, nowMs: Long): Long =
        bucket.counter(DungeonProfitRules.COUNTER_RUN_MS).toLong().coerceAtLeast(0L)

    override fun resetShownSession() {
        val mode = filterMode.value()
        val floorFilter = filterFloor.value()
        val iter = ledger.session.buckets.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (DungeonProfitRules.bucketMatchesFilter(entry.key, mode, floorFilter, activeFloor)) {
                iter.remove()
            }
        }
        ledger.clock.reset()
        diagnostics.event("RESET_SHOWN mode=$mode floor=$floorFilter active=${activeFloor?.name ?: "none"}")
    }

    override fun removeItem(view: String, id: String) {
        val mode = filterMode.value()
        val floorFilter = filterFloor.value()
        var removed = false
        for ((key, bucket) in ledger.session.buckets) {
            if (DungeonProfitRules.bucketMatchesFilter(key, mode, floorFilter, activeFloor)) {
                if (bucket.items.remove(id) != null) removed = true
            }
        }
        if (view == ProfitRules.TOTAL) {
            for ((key, bucket) in ledger.total.buckets) {
                if (DungeonProfitRules.bucketMatchesFilter(key, mode, floorFilter, activeFloor)) {
                    if (bucket.items.remove(id) != null) removed = true
                }
            }
        }
        if (removed) ledger.markChanged()
    }

    override fun extraControlRows(): List<ProfitHud.ControlRow> {
        val (curMode, curFloor) = DungeonProfitRules.normalizeFilter(filterMode.value(), filterFloor.value())
        val modeOptions = DungeonProfitRules.FILTER_MODES.map { mode ->
            val tip = when (mode) {
                DungeonProfitRules.MODE_MASTER -> "Master Mode floors only (M1-M7)"
                DungeonProfitRules.MODE_NORMAL -> "Normal floors only (E, F1-F7)"
                else -> "Both Normal and Master Mode floors"
            }
            ProfitHud.ControlOption(mode, "$ACTION_MODE$mode", curMode == mode, tip)
        }
        val floorOptions = DungeonProfitRules.FILTER_FLOORS.map { floorOpt ->
            val tip = when (floorOpt) {
                DungeonProfitRules.FLOOR_AUTO -> "Follow your current dungeon or Croesus floor"
                DungeonProfitRules.FLOOR_ALL -> "Combine all matching floors"
                DungeonProfitRules.FLOOR_E -> "Entrance only"
                else -> "Floor $floorOpt"
            }
            ProfitHud.ControlOption(floorOpt, "$ACTION_FLOOR$floorOpt", curFloor == floorOpt, tip)
        }
        return listOf(
            ProfitHud.ControlRow("Mode: ", modeOptions),
            ProfitHud.ControlRow("Floor: ", floorOptions),
        )
    }

    override fun onExtraControlClick(action: String): Boolean {
        if (action.startsWith(ACTION_MODE)) {
            val nextMode = action.removePrefix(ACTION_MODE)
            if (nextMode !in DungeonProfitRules.FILTER_MODES) return false
            if (filterFloor.value() == DungeonProfitRules.FLOOR_AUTO && nextMode != DungeonProfitRules.MODE_ALL) {
                filterFloor.setValue(DungeonProfitRules.FLOOR_ALL)
            }
            if (filterFloor.value() == DungeonProfitRules.FLOOR_E && nextMode == DungeonProfitRules.MODE_MASTER) {
                filterFloor.setValue(DungeonProfitRules.FLOOR_ALL)
            }
            filterMode.setValue(nextMode)
            return true
        }
        if (action.startsWith(ACTION_FLOOR)) {
            val nextFloor = action.removePrefix(ACTION_FLOOR)
            if (nextFloor !in DungeonProfitRules.FILTER_FLOORS) return false
            filterFloor.setValue(nextFloor)
            if (nextFloor == DungeonProfitRules.FLOOR_AUTO) {
                filterMode.setValue(DungeonProfitRules.MODE_ALL)
            } else if (nextFloor == DungeonProfitRules.FLOOR_E && filterMode.value() == DungeonProfitRules.MODE_MASTER) {
                filterMode.setValue(DungeonProfitRules.MODE_NORMAL)
            }
            return true
        }
        return false
    }

    private fun runHistory(): DungeonProfitRules.RunHistory {
        runHistoryLoaded?.let { return it }
        val path = runHistoryPath()
        val history = if (path != null) {
            val result = ClientJsonFile.readResult(path, DungeonProfitRules.RunHistory::class.java)
            runHistoryLoadFailed = result.exists && !result.valid()
            result.value ?: DungeonProfitRules.RunHistory()
        } else {
            DungeonProfitRules.RunHistory()
        }
        DungeonProfitRules.pruneRuns(history.runs, System.currentTimeMillis())
        runHistoryLoaded = history
        return history
    }

    private fun persistRunHistory() {
        val history = runHistoryLoaded ?: return
        if (runHistoryLoadFailed) return
        val path = runHistoryPath() ?: return
        ClientJsonFile.writeAsync(path, ClientJsonFile.GSON.toJson(history))
    }

    private fun runHistoryPath(): Path? = ModPaths.fileOrNull(RUN_HISTORY_FILE)

    private fun resetTransient() {
        block.reset()
        pendingChest = null
        activeCroesusRun = null
        lastInDungeonRunId = null
        inChestMenu = false
        nearCroesus = false
    }

    override fun onEnable() {
        resetTransient()
        runHistory()
        ItemListRepository.request()
        super.onEnable()
    }

    override fun onDisable() {
        DungeonLogImporter.cancel()
        persistRunHistory()
        resetTransient()
        super.onDisable()
    }

    override fun onWorldChanged() {
        persistRunHistory()
        resetTransient()
        super.onWorldChanged()
    }

    override fun shown(nowMs: Long): Boolean = DungeonProfitRules.shouldShow(
        enabled = isEnabled(),
        inDungeon = DungeonContextTracker.inDungeon() || HypixelModApi.currentIsland() == Island.CATACOMBS,
        onDungeonHub = HypixelModApi.currentIsland() == Island.DUNGEON_HUB,
        nearCroesus = nearCroesus,
        inChestMenu = inChestMenu,
    )

    override fun update(nowMs: Long) {
        val mc = Minecraft.getInstance()
        val player = mc.player
        val island = HypixelModApi.currentIsland()
        nearCroesus = player != null && island == Island.DUNGEON_HUB &&
            DungeonProfitRules.isNearCroesus(player.x, player.y, player.z, croesusRadius.value().toDouble())

        if (DungeonContextTracker.inDungeon()) {
            DungeonContextTracker.currentFloor()?.let { floor ->
                activeFloor = floor
            }
        }

        val screen = mc.gui.screen() as? AbstractContainerScreen<*>
        val title = screen?.title?.string
        inChestMenu = DungeonProfitRules.isChestScreenTitle(title)
        if (screen == null || title == null) return

        if (CroesusRules.isChestPreview(title)) {
            DungeonProfitRules.floorFromPreviewTitle(title)?.let { floor ->
                lastPreviewFloor = floor
                lastPreviewAtMs = nowMs
                activeFloor = floor
            }
        } else if (CroesusRules.isOpenedChest(title)) {
            captureOpenedChest(screen, title, nowMs)
        }
    }

    /** Called by background Run Splits (even when Run Splits HUD is off) when a dungeon run completes. */
    fun onRunCompleted(floor: DungeonFloor, durationMs: Long, finishedAtMs: Long) {
        if (!isEnabled() || durationMs <= 0L) return
        if (lastRecordedRunFloor == floor && finishedAtMs - lastRecordedRunAtMs <= RUN_DEDUPE_MS) return
        lastRecordedRunFloor = floor
        lastRecordedRunAtMs = finishedAtMs
        val history = runHistory()
        val id = "${finishedAtMs}_${floor.name}_${++runSeq}"
        history.runs.add(DungeonProfitRules.RunRecord(id, floor.name, finishedAtMs, durationMs, false))
        DungeonProfitRules.pruneRuns(history.runs, finishedAtMs)
        lastInDungeonRunId = id
        activeFloor = floor
        persistRunHistory()
        diagnostics.event("RUN_DONE floor=${floor.name} durationMs=$durationMs stored=${history.runs.size}")
    }

    /** Captures the clicked Croesus menu run head (manual clicks). */
    fun onSlotClick(screen: AbstractContainerScreen<*>, slot: Slot?) {
        if (!isEnabled() || slot == null) return
        if (!CroesusRules.isCroesusMenu(screen.title.string)) return
        observeCroesusHead(slot.item, System.currentTimeMillis())
    }

    /** Captures a Croesus run head selected by Auto Croesus. */
    fun onCroesusRunSelected(stack: ItemStack?) {
        if (!isEnabled() || stack == null) return
        observeCroesusHead(stack, System.currentTimeMillis())
    }

    private fun observeCroesusHead(stack: ItemStack, nowMs: Long) {
        if (stack.isEmpty) return
        val meta = DungeonProfitRules.parseCroesusRunHead(stack.hoverName.string, SkyblockItems.loreLines(stack)) ?: return
        activeFloor = meta.floor
        lastPreviewFloor = meta.floor
        lastPreviewAtMs = nowMs
        activeCroesusRun = ActiveCroesusRun(
            floor = meta.floor,
            approxFinishedAtMs = meta.approxAgeMs?.let { nowMs - it },
            alreadyOpened = meta.alreadyOpened,
            selectedAtMs = nowMs,
        )
        diagnostics.event("CROESUS_SELECT floor=${meta.floor.name} ageMs=${meta.approxAgeMs ?: -1L} opened=${meta.alreadyOpened}")
    }

    private fun captureOpenedChest(screen: AbstractContainerScreen<*>, title: String, nowMs: Long) {
        val tier = DungeonProfitRules.chestTierFromOpenedTitle(title) ?: return
        val slots = screen.menu.slots
        val containerCount = (slots.size - PLAYER_SLOTS).coerceAtLeast(0)
        var coinCost = 0L
        var usesKey = false
        var foundClaim = false
        for (i in 0 until minOf(containerCount, MAX_OPENED_SLOT)) {
            val stack = slots[i].item
            if (stack.isEmpty || stack.item != Items.CHEST) continue
            val lore = SkyblockItems.loreLines(stack)
            val parsedCost = DungeonProfitRules.parseCostFromLore(lore)
            if (parsedCost > 0L || lore.any { it.contains("Open Reward Chest", ignoreCase = true) || it.contains("FREE", ignoreCase = true) }) {
                coinCost = parsedCost
                usesKey = DungeonProfitRules.usesKeyFromLore(lore)
                foundClaim = true
                break
            }
        }
        val floor = when {
            DungeonContextTracker.inDungeon() -> DungeonContextTracker.currentFloor() ?: activeFloor
            nowMs - lastPreviewAtMs <= PREVIEW_TTL_MS -> lastPreviewFloor ?: activeFloor
            else -> activeFloor
        }
        if (foundClaim || pendingChest?.tier != tier) {
            pendingChest = PendingOpenedChest(tier, floor, coinCost, usesKey, nowMs)
        }
    }

    /** Raw inventory/sack pickups are ignored; only actually opened dungeon reward chests count. */
    override fun onGain(gain: ItemGainFeed.Gain) = Unit

    override fun onChat(plain: String, message: Component) {
        val now = System.currentTimeMillis()
        DungeonProfitRules.parseFloorBanner(plain)?.let { floor ->
            activeFloor = floor
        }
        DungeonProfitRules.parseRngMeterFloor(plain)?.let { floor ->
            lastRngMeterFloor = floor
            lastRngMeterAtMs = now
            activeFloor = floor
        }
        if (DungeonContextTracker.inDungeon()) {
            DungeonProfitRules.parseBossDefeatDurationMs(plain)?.let { durationMs ->
                val floor = DungeonContextTracker.currentFloor() ?: activeFloor
                if (floor != null) onRunCompleted(floor, durationMs, now)
            }
        }
        if (DungeonProfitRules.isKismetLine(plain)) {
            val floor = resolveCurrentFloor(now)
            val key = DungeonProfitRules.bucketKey(floor)
            val title = DungeonProfitRules.bucketTitle(floor)
            use(key, title, DungeonProfitRules.KISMET_ID, 1L)
            count(key, title, DungeonProfitRules.COUNTER_KISMETS, 1.0)
            return
        }
        block.offer(plain)?.let { chest -> commitOpenedChest(chest, now) }
    }

    private fun resolveCurrentFloor(nowMs: Long): DungeonFloor? = when {
        DungeonContextTracker.inDungeon() -> DungeonContextTracker.currentFloor() ?: activeFloor
        activeCroesusRun != null && nowMs - activeCroesusRun!!.selectedAtMs <= CROESUS_SELECTION_TTL_MS -> activeCroesusRun!!.floor
        nowMs - lastPreviewAtMs <= PREVIEW_TTL_MS && lastPreviewFloor != null -> lastPreviewFloor
        nowMs - lastRngMeterAtMs <= RNG_TTL_MS && lastRngMeterFloor != null -> lastRngMeterFloor
        else -> activeFloor
    }

    private fun commitOpenedChest(chest: DungeonProfitRules.ParsedChest, nowMs: Long) {
        val pending = pendingChest?.takeIf { nowMs - it.seenAtMs <= PENDING_CHEST_TTL_MS && it.tier == chest.tier }
        pendingChest = null

        val activeSel = activeCroesusRun?.takeIf { nowMs - it.selectedAtMs <= CROESUS_SELECTION_TTL_MS }
        val preferMaster = (pending?.floor ?: activeSel?.floor ?: activeFloor)?.master() == true
        val floor = pending?.floor
            ?: (if (DungeonContextTracker.inDungeon()) DungeonContextTracker.currentFloor() else activeSel?.floor)
            ?: (if (nowMs - lastRngMeterAtMs <= RNG_TTL_MS) lastRngMeterFloor else null)
            ?: (if (nowMs - lastPreviewAtMs <= PREVIEW_TTL_MS) lastPreviewFloor else null)
            ?: DungeonProfitRules.inferFloorFromItems(chest.items, preferMaster)
            ?: activeFloor
        if (floor != null) activeFloor = floor

        val key = DungeonProfitRules.bucketKey(floor)
        val title = DungeonProfitRules.bucketTitle(floor)
        for (item in chest.items) {
            if (item.isEssence && !includeEssence.value()) continue
            val id = ProfitItems.id(item.displayName) ?: DungeonProfitRules.fallbackItemId(item.displayName)
            if (id == null) {
                diagnostics.event("UNRESOLVED name=${item.displayName.take(48)} amount=${item.amount}")
                continue
            }
            record(key, title, id, item.amount, "chest_${chest.tier.lowercase(Locale.ROOT)}")
        }
        if (pending != null) {
            if (pending.coinCost > 0L) spend(key, title, pending.coinCost, "chest_${chest.tier.lowercase(Locale.ROOT)}")
            if (pending.usesKey) use(key, title, DungeonProfitRules.CHEST_KEY_ID, 1L)
        }
        count(key, title, DungeonProfitRules.COUNTER_CHESTS, 1.0)
        val matchedRunMs = matchRunForOpenedChest(floor, key, title, pending?.usesKey == true, activeSel, nowMs)
        diagnostics.event(
            "CHEST tier=${chest.tier} floor=$key items=${chest.items.size} cost=${pending?.coinCost ?: 0L} key=${pending?.usesKey == true} matchedRunMs=$matchedRunMs",
        )
    }

    /**
     * Pairs an opened chest with a completed run's duration (at most once per run, so opening a 2nd chest with a
     * Dungeon Chest Key never double-counts run time).
     */
    private fun matchRunForOpenedChest(
        floor: DungeonFloor?,
        key: String,
        title: String,
        usesKey: Boolean,
        activeSel: ActiveCroesusRun?,
        nowMs: Long,
    ): Long {
        if (floor == null) return 0L
        val history = runHistory()
        DungeonProfitRules.pruneRuns(history.runs, nowMs)

        val matched: DungeonProfitRules.RunRecord?
        val source: String
        if (DungeonContextTracker.inDungeon()) {
            val currentRunId = lastInDungeonRunId
            val currentRun = currentRunId?.let { id -> history.runs.firstOrNull { it.id == id } }
            if (currentRun != null) {
                if (currentRun.matched) return 0L
                matched = currentRun
                source = "in_dungeon"
            } else if (!usesKey) {
                matched = DungeonProfitRules.matchRun(history.runs, floor, nowMs)
                    ?.takeIf { nowMs - it.finishedAtMs <= IN_DUNGEON_MATCH_WINDOW_MS }
                source = "in_dungeon_fallback"
            } else {
                return 0L
            }
        } else if (activeSel != null) {
            if (activeSel.alreadyOpened || activeSel.matchedRunId != null) return 0L
            matched = DungeonProfitRules.matchRun(history.runs, floor, activeSel.approxFinishedAtMs)
            if (matched != null) activeSel.matchedRunId = matched.id
            source = "croesus"
        } else if (!usesKey) {
            matched = DungeonProfitRules.matchRun(history.runs, floor, null)
            source = "croesus_fallback"
        } else {
            return 0L
        }

        if (matched == null) return 0L
        matched.matched = true
        persistRunHistory()
        count(key, title, DungeonProfitRules.COUNTER_RUNS, 1.0)
        count(key, title, DungeonProfitRules.COUNTER_RUN_MS, matched.durationMs.toDouble())
        diagnostics.event("RUN_MATCH source=$source floor=$key runId=${matched.id} durationMs=${matched.durationMs}")
        return matched.durationMs
    }

    override fun footer(bucket: ProfitRules.Bucket, summary: ProfitRules.Summary, activeMs: Long, total: Boolean): List<String> {
        val lines = ArrayList<String>(4)
        val runs = bucket.counter(DungeonProfitRules.COUNTER_RUNS).toLong()
        if (runs > 0L) {
            val avg = DungeonProfitRules.formatAvgRunTime(activeMs, runs)
            lines.add("§7Runs: §b${grouped(runs)}" + if (avg.isNotEmpty()) " §7(Avg $avg)" else "")
        }
        lines.add("§7Chests: ${rated(bucket.counter(DungeonProfitRules.COUNTER_CHESTS), activeMs)}")
        val kismets = bucket.counter(DungeonProfitRules.COUNTER_KISMETS)
        if (kismets > 0.0) lines.add("§7Kismets: §d${grouped(kismets.toLong())}")
        if (DungeonLogImporter.isRunning()) {
            lines.add("§e${DungeonLogImporter.statusText}")
        }
        return lines
    }

    override fun diagnosticState(): String =
        "floor=${activeFloor?.name ?: "none"} filter=${filterMode.value()}/${filterFloor.value()} nearCroesus=$nearCroesus menu=$inChestMenu importing=${DungeonLogImporter.isRunning()}"

    fun triggerLogImport() {
        if (DungeonLogImporter.isRunning()) {
            DungeonLogImporter.cancel()
            ChatNotice.sendGold("§eStopping dungeon log import...")
            return
        }
        ItemListRepository.request()
        // Snapshot the immutable compiled item-name index on the client thread for safe background lookups.
        val nameIndex: Map<String, String> = ItemListRepository.compiled?.entries
            ?.associate { it.plainName.lowercase(Locale.ROOT) to it.id }
            ?: emptyMap()
        val resolver: (String) -> String? = { displayName ->
            nameIndex[displayName.trim().lowercase(Locale.ROOT)] ?: DungeonProfitRules.fallbackItemId(displayName)
        }
        val started = DungeonLogImporter.start(
            extraFolder = customLogsFolder.value(),
            includeEssence = includeEssence.value(),
            estimateCosts = estimateLogCosts.value(),
            resolveItemId = resolver,
        ) { result ->
            ClientThread.run { applyImportResult(result) }
        }
        if (started) {
            diagnostics.event("LOG_IMPORT_START extra=${customLogsFolder.value().isNotBlank()} costs=${estimateLogCosts.value()}")
            ChatNotice.sendGold("§aStarted dungeon log import in the background (click again to cancel).")
        }
    }

    private fun applyImportResult(result: DungeonLogImporter.BatchResult) {
        if (result.error != null) {
            diagnostics.event("LOG_IMPORT_ERR error=${result.error.take(120)}")
            ChatNotice.sendGold("§cDungeon log import failed: ${result.error}")
            return
        }
        if (result.buckets.isNotEmpty()) {
            val total = ledger.total
            for ((key, incoming) in result.buckets) {
                val target = total.bucket(key, incoming.name.ifEmpty { DungeonProfitRules.bucketTitleFromKey(key) })
                for ((id, amount) in incoming.items) target.items.merge(id, amount, Long::plus)
                for ((id, amount) in incoming.used) target.used.merge(id, amount, Long::plus)
                for ((counter, amount) in incoming.counters) target.counters.merge(counter, amount, Double::plus)
                target.spent += incoming.spent
            }
            ledger.markChanged()
            persistNow()
        }
        diagnostics.event(
            "LOG_IMPORT_DONE scanned=${result.filesScanned} skipped=${result.filesSkipped} chests=${result.chestsAdded} kismets=${result.kismetsAdded} cancelled=${result.cancelled}",
        )
        val suffix = if (result.cancelled) " (cancelled early)" else ""
        ChatNotice.sendGold(
            "§aDungeon log import$suffix: §e+${result.chestsAdded} chests§a, §d+${result.kismetsAdded} kismets §7" +
                "(scanned ${result.filesScanned}, skipped ${result.filesSkipped} already imported).",
        )
    }

    fun clearImportHistory() {
        if (DungeonLogImporter.clearHistory()) {
            diagnostics.event("LOG_IMPORT_HISTORY_CLEARED")
            ChatNotice.sendGold("§aCleared dungeon log import history. Re-running import will scan all logs again.")
        } else {
            ChatNotice.sendGold("§cWait for the current log import to finish first.")
        }
    }

    companion object {
        private const val RUN_HISTORY_FILE = "dungeon-profit-runs.json"
        private const val ACTION_MODE = "dmode:"
        private const val ACTION_FLOOR = "dfloor:"
        private const val PLAYER_SLOTS = 36
        private const val MAX_OPENED_SLOT = 45
        private const val PREVIEW_TTL_MS = 120_000L
        private const val CROESUS_SELECTION_TTL_MS = 180_000L
        private const val IN_DUNGEON_MATCH_WINDOW_MS = 300_000L
        private const val RUN_DEDUPE_MS = 10_000L
        private const val RNG_TTL_MS = 15_000L
        private const val PENDING_CHEST_TTL_MS = 15_000L
        private val spec = ModuleSettingsSpec.of("Dungeon Profit Tracker")

        private val importLogsAction = ModuleAction(
            "Import From Logs",
            "Scans old Minecraft logs in the background (chunked, no lag) and adds opened dungeon chests to Total.",
            Runnable { INSTANCE.triggerLogImport() },
        )

        private val clearImportHistoryAction = ModuleAction(
            "Reset Log Import History",
            "Forgets which log files were already scanned so you can re-import after resetting Total.",
            Runnable { INSTANCE.clearImportHistory() },
        )

        @JvmField
        val INSTANCE = DungeonProfitModule()
    }
}
