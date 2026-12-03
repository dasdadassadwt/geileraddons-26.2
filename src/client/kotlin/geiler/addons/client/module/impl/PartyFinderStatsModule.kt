package geiler.addons.client.module.impl

import com.google.gson.JsonParser
import com.mojang.serialization.JsonOps
import geiler.addons.GeilerAddons
import geiler.addons.client.config.GeilerAddonsLog
import geiler.addons.client.config.ModConfig
import geiler.addons.client.chat.ChatStringSemantics
import geiler.addons.client.dungeon.DungeonClass
import geiler.addons.client.dungeon.DungeonContextTracker
import geiler.addons.client.dungeon.DungeonFloor
import geiler.addons.client.dungeon.DungeonQueueFloorTracker
import geiler.addons.client.dungeon.DungeonStats
import geiler.addons.client.dungeon.DungeonStatsService
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.location.Island
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModulePreview
import geiler.addons.client.module.Setting
import geiler.addons.client.module.SettingGroup
import geiler.addons.client.party.PartyListBackend
import geiler.addons.client.party.PartyListRequestGate
import geiler.addons.client.party.PartyLookupAttempts
import geiler.addons.client.party.PartyMember
import geiler.addons.client.party.PartySnapshot
import geiler.addons.client.tree.ChatText
import geiler.addons.client.utility.CoinFormat
import geiler.addons.client.utility.JavaStringSemantics
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.components.ChatComponent
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.ComponentSerialization
import net.minecraft.network.chat.HoverEvent
import net.minecraft.network.chat.MutableComponent
import net.minecraft.network.chat.Style
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.inventory.Slot
import java.util.ArrayDeque
import java.util.ArrayList
import java.util.HashMap
import java.util.LinkedHashMap
import java.util.Locale
import java.util.Objects
import java.util.UUID
import java.util.regex.Pattern

/** Displays cached profile statistics when a Party Finder player joins. */
class PartyFinderStatsModule private constructor(internal val settings: Settings = Settings()) :
    Module(
        "Party Finder Stats",
        "Shows dungeon statistics for Party Finder members.",
        Category.F7,
        *settings.allSettings().toTypedArray(),
    ),
    ModulePreview {

    companion object {
        @JvmField
        val INSTANCE = PartyFinderStatsModule()

        internal val DUNGEON_JOIN = Pattern.compile(
            "^Party Finder > (?:\\[[^]]*]\\s*)?([A-Za-z0-9_]{1,16}) joined the dungeon group! \\(([^)]+) Level \\d+\\)$",
        )
        internal val PARTY_MEMBER_JOINED = Pattern.compile(
            "^.*?([A-Za-z0-9_]{1,16}) joined the party\\.$",
        )
        internal val QUEUE_SUCCESS = Pattern.compile(
            "^Party Finder\\s*>\\s*Your party has been queued in the dungeon finder!$",
        )
        internal const val LIST_FALLBACK_TICKS = 20
        internal const val CHAT_CARD_GAP_TICKS = 5
        internal const val MAX_QUEUED_CHAT_CARDS = 16
        internal const val MAX_REDISPLAY_STATS_CARDS = MAX_QUEUED_CHAT_CARDS - 1
        internal const val MAX_DIAGNOSTIC_EVENTS_PER_TICK = 16
        internal const val MAX_AUTOMATIC_DIAGNOSTIC_LINE_CHARS = 512
        internal const val DSTATS_DIAGNOSTIC_SOURCE = "DStats"
        internal const val MAX_DSTATS_DIAGNOSTIC_EVENTS_PER_WINDOW = 16

        @JvmStatic
        fun laterJoinDisposition(
            requestedEpoch: Long,
            currentEpoch: Long,
            displayEnabled: Boolean,
            autoKickEnabled: Boolean,
        ): LaterJoinDisposition {
            if (requestedEpoch == currentEpoch && displayEnabled) return LaterJoinDisposition.DISPLAY
            return if (autoKickEnabled) LaterJoinDisposition.AUTO_KICK_ONLY else LaterJoinDisposition.IGNORE
        }

        @JvmStatic
        fun retryCommand(name: String): String = "/ga pfretry $name"

        /** Null when the card gets a Kick action; otherwise why not. Profile completeness does not matter. */
        @JvmStatic
        fun kickHiddenReason(inParty: Boolean, leaderName: String?, localName: String?, memberPresent: Boolean): String? =
            when {
                !inParty -> "not_in_party"
                leaderName == null || localName == null -> "leader_unknown"
                !leaderName.equals(localName, ignoreCase = true) -> "not_leader"
                !memberPresent -> "not_member"
                else -> null
            }

        @JvmStatic
        fun showStatsCommand(): String = "/ga pfstats"

        @JvmStatic
        fun apiUnavailableStatus(name: String, error: String?): String {
            val reason = if (JavaStringSemantics.isBlank(error)) "unavailable" else error
            return "Dungeon stats API unavailable: $name ($reason)"
        }

        internal fun partyFinderJoinContext(): String {
            val island = HypixelModApi.currentIsland()
            if (island == Island.DUNGEON_HUB) return "dungeon_hub"
            if (island == Island.CATACOMBS || DungeonContextTracker.inDungeon()) return "catacombs"
            return "other"
        }

        internal fun localName(): String? =
            Minecraft.getInstance().player?.getGameProfile()?.name()

        internal fun findMember(snapshot: PartySnapshot, name: String): PartyMember? =
            snapshot.members().firstOrNull { it.name().equals(name, ignoreCase = true) }

        internal fun identityCompatible(requested: PartyMember?, current: PartyMember?): Boolean {
            if (requested == null || current == null || !requested.name().equals(current.name(), true)) return false
            return requested.uuid() == null || current.uuid() == null || requested.uuid() == current.uuid()
        }

        internal fun allPbs(stats: DungeonStats, master: Boolean): String {
            val lines = ArrayList<String>()
            for (floor in DungeonFloor.values()) {
                if (floor.number() == 0) continue
                if (floor.master() == master) {
                    lines.add(floor.displayName() + ": " + DungeonStatsService.formatTime(stats.fastestSPlusSeconds(floor)))
                }
            }
            return lines.joinToString("\n")
        }

        internal fun isPartyLifecycleReset(message: String): Boolean {
            val lower = message.lowercase(Locale.ROOT)
            return lower == "you left the party."
                || lower.contains("the party was disbanded")
                || lower.contains("you have been kicked from the party")
                || lower.contains("you removed your group from the party finder")
                || lower.contains("you are not currently in a party")
                || lower == "you are not in a party."
        }

        internal fun formatBank(value: Long): String = String.format(Locale.ROOT, "%,d", value)

        internal fun classColor(dungeonClass: DungeonClass?): ChatFormatting {
            if (dungeonClass == null) return ChatFormatting.YELLOW
            return when (dungeonClass) {
                DungeonClass.TANK -> ChatFormatting.GREEN
                DungeonClass.HEALER -> ChatFormatting.LIGHT_PURPLE
                DungeonClass.MAGE -> ChatFormatting.AQUA
                DungeonClass.BERSERK -> ChatFormatting.RED
                DungeonClass.ARCHER -> ChatFormatting.GOLD
            }
        }

        internal fun mark(known: Boolean, present: Boolean): Component {
            val marker = Component.literal(if (!known) "?" else if (present) "✓" else "X")
                .withStyle(if (known && present) ChatFormatting.GREEN else if (known) ChatFormatting.RED else ChatFormatting.YELLOW)
            return if (known) marker else hover(marker, "Inventory API data unavailable")
        }

        internal fun pvAction(name: String): Component =
            Component.literal("PV").withStyle { style ->
                style.withColor(ChatFormatting.GREEN)
                    .withUnderlined(true)
                    .withClickEvent(ClickEvent.RunCommand("/pv $name"))
                    .withHoverEvent(HoverEvent.ShowText(Component.literal("Run /pv $name")))
            }

        internal fun kickAction(name: String): Component =
            Component.literal("[Kick]").withStyle { style ->
                style.withColor(ChatFormatting.RED)
                    .withUnderlined(true)
                    .withClickEvent(ClickEvent.RunCommand("/party kick $name"))
                    .withHoverEvent(HoverEvent.ShowText(Component.literal("/party kick $name")))
            }

        internal fun hover(component: Component, text: String): Component =
            hover(component, Component.literal(text))

        internal fun hover(component: Component, text: Component): Component =
            component.copy().withStyle { style -> style.withHoverEvent(HoverEvent.ShowText(text)) }

        internal fun joinParts(parts: List<Component>): Component {
            val joined = Component.empty()
            for (index in parts.indices) {
                if (index > 0) joined.append(separator())
                joined.append(parts[index])
            }
            return joined
        }

        internal fun joinLines(lines: List<Component>): Component {
            val joined = Component.empty()
            for (index in lines.indices) {
                if (index > 0) joined.append("\n")
                joined.append(lines[index])
            }
            return joined
        }

        internal fun cardTop(font: Font?, width: Int, label: String): Component {
            val title = Component.literal(label).withStyle { style ->
                style.withColor(ChatFormatting.AQUA).withBold(true)
            }
            val available = maxOf(0, width - textWidth(font, "╭╮") - textWidth(font, title.string))
            val dashCount = available / maxOf(1, textWidth(font, "━"))
            val left = dashCount / 2
            val right = dashCount - left
            return Component.literal("╭" + "━".repeat(left)).withStyle(ChatFormatting.DARK_AQUA)
                .append(title)
                .append(Component.literal("━".repeat(right) + "╮").withStyle(ChatFormatting.DARK_AQUA))
        }

        internal fun cardBottom(font: Font?, width: Int): Component {
            val available = maxOf(0, width - textWidth(font, "╰╯"))
            val dashCount = available / maxOf(1, textWidth(font, "━"))
            return Component.literal("╰" + "━".repeat(dashCount) + "╯").withStyle(ChatFormatting.DARK_AQUA)
        }

        internal fun textWidth(font: Font?, text: String): Int = font?.width(text) ?: text.length

        internal fun chatTextWidth(mc: Minecraft): Int {
            val scale = maxOf(0.01, mc.options.chatScale().get())
            return maxOf(
                20,
                kotlin.math.floor(ChatComponent.getWidth(mc.options.chatWidth().get()) / scale).toInt() - 8,
            )
        }

        internal fun separator(): Component = Component.literal(" │ ").withStyle(ChatFormatting.DARK_GRAY)
    }

    enum class LaterJoinDisposition {
        DISPLAY,
        AUTO_KICK_ONLY,
        IGNORE,
    }

    internal class Settings {
        val compact = BooleanSetting("Compact", false)
        val showCata = BooleanSetting("Cata", true)
        val showOverflowCata = BooleanSetting("Show overflow Cata", true)
        val showClass = BooleanSetting("Class", true)
        val showClassAverage = BooleanSetting("CA", true)
        val showMagicalPower = BooleanSetting("MP", true)
        val showSecretAverage = BooleanSetting("SA", true)
        val showPersonalBest = BooleanSetting("PB", true)
        val showTerminator = BooleanSetting("Terminator", true)
        val showHyperion = BooleanSetting("Hyperion", true)
        val showGoldenDragon = BooleanSetting("GDrag", true)
        val showBank = BooleanSetting("Bank", true)
        val debug = BooleanSetting.debug("Debug", false)

        fun allSettings(): List<Setting> = listOf(
            compact,
            showCata,
            showOverflowCata,
            showClass,
            showClassAverage,
            showMagicalPower,
            showSecretAverage,
            showPersonalBest,
            showTerminator,
            showHyperion,
            showGoldenDragon,
            showBank,
            debug,
        )
    }

    internal val compact = settings.compact
    internal val debug = settings.debug
    internal val showCata = settings.showCata
    internal val showOverflowCata = settings.showOverflowCata
    internal val showClass = settings.showClass
    internal val showClassAverage = settings.showClassAverage
    internal val showMagicalPower = settings.showMagicalPower
    internal val showSecretAverage = settings.showSecretAverage
    internal val showPersonalBest = settings.showPersonalBest
    internal val showTerminator = settings.showTerminator
    internal val showHyperion = settings.showHyperion
    internal val showGoldenDragon = settings.showGoldenDragon
    internal val showBank = settings.showBank
    internal val lookupAttempts = PartyLookupAttempts()
    internal val partyListRequestGate = PartyListRequestGate()
    internal var requestedFloor: DungeonFloor? = null
    internal var fetchRequested = false
    internal var cycleStarted = false
    internal var ticksSinceRequest = 0
    internal var cycleTargetName: String? = null
    internal var pendingResults = 0
    internal var initialDispatching = false
    internal var initialScanFinished = false
    internal var localJoinedThroughFinder = false
    internal var reminderShownForPartySession = false
    internal var suppressInitialScanCards = false
    internal var suppressedInitialScanCards = 0
    internal var chatCardCooldown = 0
    internal var scanSequence = 0L
    internal var activeScanToken = -1L
    internal var partySessionGeneration = Long.MIN_VALUE
    internal var clientTick = 0L
    internal val diagnostics = moduleDiagnostics(Category.F7, MAX_DIAGNOSTIC_EVENTS_PER_TICK, 100L, MAX_AUTOMATIC_DIAGNOSTIC_LINE_CHARS,
    )
    internal var dStatsTraceRequests = 0
    internal var dStatsTraceSequence = 0L
    internal var dStatsDiagnosticWindow = Long.MIN_VALUE
    internal var dStatsDiagnosticEvents = 0
    internal var suppressedDStatsDiagnostics = 0
    /** Invalidates display-owned later-join callbacks when the module is disabled. */
    internal var displayLifecycleEpoch = 0L
    internal val cycleStats = HashMap<String, DungeonStats>()
    /** UUID captured with each result so a late callback cannot be applied to a replacement name. */
    internal val cycleStatUuids = HashMap<String, UUID?>()
    internal val deferredJoins = LinkedHashMap<String, DungeonClass?>()
    internal val scanPending = HashMap<Long, ScanState>()
    internal val pendingChatCards = ArrayDeque<Component>()

    init {
        group(
            SettingGroup(
                "Display",
                settings.compact,
                settings.showCata,
                settings.showOverflowCata,
                settings.showClass,
                settings.showClassAverage,
                settings.showMagicalPower,
                settings.showSecretAverage,
                settings.showPersonalBest,
                settings.showTerminator,
                settings.showHyperion,
                settings.showGoldenDragon,
                settings.showBank,
            ),
            SettingGroup.debug("Diagnostics", settings.debug),
        )
    }

    fun onChatMessage(message: String?) {
        val normalized = JavaStringSemantics.trim(ChatText.plain(message ?: ""))
        if (QUEUE_SUCCESS.matcher(normalized).matches()) {
            val floor = DungeonQueueFloorTracker.confirmQueued()
            requestedFloor = floor
            if (floor == null) {
                debug("Queue confirmed, but no fresh Group Builder floor was captured")
            } else {
                debug("Queue confirmed; activated Group Builder floor %s", floor.displayName())
            }
            return
        }
        if (isPartyLifecycleReset(normalized)) {
            pendingChatCards.clear()
            reminderShownForPartySession = false
            suppressInitialScanCards = false
            suppressedInitialScanCards = 0
            if (DungeonQueueFloorTracker.clear()) debug("Cleared queued floor after party lifecycle reset")
        }
        syncPartySession(PartyListBackend.snapshot().generation())
        val departedMember = PartyListBackend.departedMemberName(normalized)
        if (departedMember != null) {
            clearDepartedMemberLookup(departedMember)
            return
        }
        val partyJoin = PARTY_MEMBER_JOINED.matcher(normalized)
        if (partyJoin.matches()) {
            val currentParty = PartyListBackend.snapshot()
            val joinedName = partyJoin.group(1)
            if (!wantsData() || !cycleStarted || !currentParty.inParty()
                || joinedName.equals(localName(), ignoreCase = true)
            ) return
            var effectiveFloor = DungeonQueueFloorTracker.currentFloor()
            if (effectiveFloor == null) effectiveFloor = requestedFloor
            if (fetchRequested || !initialScanFinished) {
                deferredJoins[joinedName.lowercase(Locale.ROOT)] = null
                debug("Queued chat-joined member %s for the active initial party scan", joinedName)
            } else {
                debug("Detected chat-joined party member %s; fetching only that player", joinedName)
                fetchJoinedPlayer(effectiveFloor, joinedName, null)
            }
            return
        }
        val matcher = DUNGEON_JOIN.matcher(normalized)
        if (!matcher.matches()) {
            if (debug.value() && normalized.startsWith("Party Finder >")) {
                debug("Ignored Party Finder line: %s", normalized)
            }
            return
        }
        val name = matcher.group(1)
        val classOrFloor = matcher.group(2)
        val localJoin = name.equals(localName(), ignoreCase = true)
        if (localJoin) {
            val joinedFloor = DungeonQueueFloorTracker.confirmJoinedListing()
            if (joinedFloor == null) {
                debug("Local Party Finder join had no fresh clicked-listing floor")
            } else {
                debug("Local Party Finder join activated clicked listing floor %s", joinedFloor.displayName())
            }
        }
        val joinContext = if (localJoin) partyFinderJoinContext() else "other"
        val remindToCheckStats = localJoin && isEnabled()
            && (joinContext == "catacombs" || joinContext == "dungeon_hub")
        if (remindToCheckStats) showPartyStatsReminder()
        if (localJoin) {
            diagnostics.event(
                "local_pf_join context=$joinContext reminder=$remindToCheckStats reminderShown=$reminderShownForPartySession",
            )
        }
        val floor = DungeonQueueFloorTracker.currentFloor()
        val joinedClass = DungeonClass.parse(classOrFloor)
        if (!wantsData()) {
            debug("Join detected for %s (%s), but both dungeon modules are disabled", name, classOrFloor)
            return
        }
        if (joinedClass != null) {
            PartyListBackend.setClass(name, joinedClass)
            recheckRetainedAutoKickStats(floor ?: requestedFloor, PartyListBackend.snapshot().generation())
        }
        val currentParty = PartyListBackend.snapshot()
        if (cycleStarted && currentParty.inParty()) {
            val effectiveFloor = floor ?: requestedFloor
            if (floor != null) requestedFloor = floor
            if (fetchRequested || !initialScanFinished) {
                if (remindToCheckStats) suppressActiveInitialScanCards()
                deferredJoins[name.lowercase(Locale.ROOT)] = joinedClass
                debug("Queued %s for the active initial party scan", name)
            } else {
                debug("Detected later join for %s as %s; fetching that player", name, classOrFloor)
                fetchJoinedPlayer(effectiveFloor, name, joinedClass, remindToCheckStats)
            }
            return
        }

        requestedFloor = floor
        cycleTargetName = name
        localJoinedThroughFinder = localJoin
        suppressInitialScanCards = remindToCheckStats
        suppressedInitialScanCards = 0
        if (suppressInitialScanCards) diagnostics.event("initial_scan_card_suppression enabled=true")
        scanPending.clear()
        activeScanToken = -1L
        deferredJoins.clear()
        fetchRequested = true
        cycleStarted = true
        initialScanFinished = false
        ticksSinceRequest = 0
        debug(
            "Detected %s joining as %s; queued floor=%s; bootstrapping party roster",
            name,
            classOrFloor,
            floor?.displayName() ?: "unknown",
        )
        if (!requestPartyList(currentParty) && PartyListBackend.hasStableList()) {
            // A complete roster is already available; do not wait for a list response that was not requested.
            ticksSinceRequest = LIST_FALLBACK_TICKS
        }
    }

    fun tick() {
        clientTick++
        tickAutomaticDiagnostics()
        tickChatCards()
        if (DungeonQueueFloorTracker.tick(Minecraft.getInstance())) {
            pendingChatCards.clear()
            debug("Cleared queued floor after a client-level change")
        }
        val stableList = PartyListBackend.consumeStableListResponse()
        val currentParty = PartyListBackend.snapshot()
        syncPartySession(currentParty.generation())
        if (!fetchRequested) {
            if (stableList && cycleStarted && initialScanFinished) reconcileStableList()
            if (cycleStarted && currentParty.inParty() && wantsData() && !PartyListBackend.hasStableList()) {
                requestPartyList(currentParty)
            }
            if (!currentParty.inParty()) {
                cycleStarted = false
                pendingResults = 0
                initialDispatching = false
                initialScanFinished = false
                localJoinedThroughFinder = false
                reminderShownForPartySession = false
                suppressInitialScanCards = false
                suppressedInitialScanCards = 0
                activeScanToken = -1L
                scanPending.clear()
                deferredJoins.clear()
            }
            return
        }
        ticksSinceRequest++
        if (!stableList && ticksSinceRequest < LIST_FALLBACK_TICKS) return
        fetchRequested = false
        val snapshot = currentParty
        if (!snapshot.inParty()) {
            debug("Party scan stopped: the party list is empty")
            return
        }
        val generation = snapshot.generation()
        val scanToken = ++scanSequence
        activeScanToken = scanToken
        val suppressCardsForScan = suppressInitialScanCards
        val queuedFloor = requestedFloor
        val targetName = cycleTargetName
        for ((memberName, dungeonClass) in deferredJoins) {
            if (dungeonClass != null) PartyListBackend.setClass(memberName, dungeonClass)
        }
        val local = localName()
        val membersToFetch = ArrayList<LookupWork>()
        for (member in snapshot.members()) {
            if (local != null && member.name().equals(local, ignoreCase = true)) {
                debug("Skipping local player %s during party scan", member.name())
                continue
            }
            val begin = lookupAttempts.beginAutomatic(generation, member)
            if (begin.started()) {
                membersToFetch.add(LookupWork(member, begin.handle!!))
            } else {
                val attempt = begin.attempt
                if (attempt != null) {
                    if (attempt.state == PartyLookupAttempts.State.SUCCESS && attempt.stats != null) {
                        putCycleStats(attempt.stats, member)
                    } else if (attempt.state == PartyLookupAttempts.State.UNAVAILABLE
                        && (isEnabled() || AutoKickModule.INSTANCE.wantsData())
                        && lookupAttempts.markUnavailableReported(generation, member)
                    ) {
                        if (suppressCardsForScan) recordSuppressedInitialScanCard("unavailable")
                        else member.name()?.let { showUnavailable(it, attempt.error) }
                    }
                }
            }
        }
        pendingResults = membersToFetch.size
        scanPending[scanToken] = ScanState(generation, pendingResults, suppressCardsForScan)
        debug(
            "Starting stats scan for %d party member(s), floor=%s, trigger=%s, list=%s",
            pendingResults,
            queuedFloor?.displayName() ?: "unknown",
            targetName,
            if (stableList) "stable" else "fallback",
        )
        diagnostics.event(
            "initial_scan_start generation=$generation roster=" + snapshot.members().size
                + " members=$pendingResults floor=" + (queuedFloor?.name ?: "unknown")
                + " triggerPresent=" + (targetName != null)
                + " stableList=$stableList suppressedDisplay=$suppressCardsForScan",
        )
        initialDispatching = true
        for (work in membersToFetch) {
            diagnostics.event(
                "lookup_dispatch source=initial generation=" + generation
                    + " scan=" + scanToken + " attempt=" + work.handle.token
                    + " uuidKnown=" + (work.member.uuid() != null),
            )
            DungeonStatsService.fetch(work.member.name()) { result ->
                onResult(scanToken, generation, work.handle, queuedFloor, targetName, work.member, result)
            }
        }
        initialDispatching = false
        if (pendingResults == 0) finishInitialScan(scanToken, queuedFloor, generation, targetName)
    }

    /** Called by the container click mixin before Hypixel closes Group Builder. */
    fun onContainerSlotClick(
        screen: AbstractContainerScreen<*>?,
        slot: Slot?,
        button: Int,
        input: ContainerInput?,
    ) {
        if (!wantsData()) return
        var result = DungeonQueueFloorTracker.captureConfirmation(screen, slot, button, input)
        if (result.attempted) {
            if (result.floor == null) {
                debug("Group Builder confirmation detected, but floor capture failed: %s", result.error)
            } else {
                debug(
                    "Captured Group Builder floor candidate %s; waiting for queue confirmation",
                    result.floor.displayName(),
                )
            }
            return
        }
        result = DungeonQueueFloorTracker.captureJoinedListing(screen, slot, button, input)
        if (!result.attempted) return
        if (result.floor == null) {
            debug("Party Finder listing click detected, but floor capture failed: %s", result.error)
        } else {
            debug("Captured clicked Party Finder listing floor candidate %s", result.floor.displayName())
        }
    }

    /** Manually retries an unavailable or incomplete lookup for a current party member. */
    fun retryPlayer(name: String?) {
        if (name == null || !ChatStringSemantics.isMinecraftUsername(name)) {
            showRetryFeedback("Usage: /ga pfretry <player-name>")
            return
        }
        val snapshot = PartyListBackend.snapshot()
        syncPartySession(snapshot.generation())
        val member = if (snapshot.inParty()) findMember(snapshot, name) else null
        if (member == null) {
            showRetryFeedback("$name is not in the currently tracked party.")
            diagnostics.event("manual_retry outcome=member_not_found")
            return
        }
        val retry = lookupAttempts.beginManualRetry(snapshot.generation(), member, clientTick)
        if (!retry.started()) {
            val reason = when (retry.blockReason) {
                PartyLookupAttempts.RetryBlockReason.NOT_TRACKED -> "No failed or incomplete stats attempt is recorded for $name."
                PartyLookupAttempts.RetryBlockReason.PENDING -> "Stats are already being checked for $name."
                PartyLookupAttempts.RetryBlockReason.NOT_RETRYABLE -> "Stats for $name are already available."
                PartyLookupAttempts.RetryBlockReason.COOLDOWN -> {
                    val seconds = maxOf(1, (retry.cooldownTicksRemaining + 19) / 20)
                    "Retry for $name is on cooldown for " + seconds + "s."
                }
                else -> "Could not retry stats for $name."
            }
            diagnostics.event(
                "manual_retry outcome=blocked reason=" + retry.blockReason
                    + " cooldownTicks=" + retry.cooldownTicksRemaining,
            )
            showRetryFeedback(reason)
            return
        }
        val floor = requestedFloor
        val displayEpoch = displayLifecycleEpoch
        AutoKickModule.INSTANCE.onExplicitStatsRetryStarted(snapshot.generation(), name)
        diagnostics.event(
            "lookup_dispatch source=retry generation=" + snapshot.generation()
                + " attempt=" + retry.handle!!.token + " uuidKnown=" + (member.uuid() != null),
        )
        DungeonStatsService.fetchFresh(name) { result ->
            onLaterJoinResult(
                displayEpoch,
                retry.handle!!,
                floor,
                name,
                member.dungeonClass(),
                member,
                snapshot.generation(),
                false,
                true,
                result,
            )
        }
        showRetryFeedback("Retrying dungeon stats for $name.")
    }

    internal data class ScanState(val generation: Long, val remaining: Int, val suppressDisplay: Boolean) {
        fun generation() = generation
        fun remaining() = remaining
        fun suppressDisplay() = suppressDisplay

        fun withSuppressedDisplay(suppress: Boolean) =
            ScanState(generation, remaining, suppressDisplay || suppress)
    }

    internal data class LookupWork(val member: PartyMember, val handle: PartyLookupAttempts.RequestHandle) {
        fun member() = member
        fun handle() = handle
    }

    /** Requeues only stats already retained for the active roster; this action performs no lookups. */
    fun showLoadedPartyStats(): Int {
        val client = Minecraft.getInstance()
        if (!client.isSameThread) {
            client.execute { showLoadedPartyStats() }
            return 1
        }
        val snapshot = PartyListBackend.snapshot()
        if (client.gui == null || !snapshot.inParty() || !PartyListBackend.hasFreshSnapshot()) {
            showRetryFeedback("No current party is available to show stats for.")
            diagnostics.event("party_stats_redisplay outcome=no_fresh_party")
            return 0
        }
        syncPartySession(snapshot.generation())
        val local = localName()
        var queued = 0
        var missing = 0
        var omitted = 0
        for (member in snapshot.members()) {
            val memberName = member.name() ?: continue
            if (local != null && memberName.equals(local, ignoreCase = true)) continue
            val stats = statsFor(member)
            if (stats == null) {
                missing++
                continue
            }
            if (queued >= MAX_REDISPLAY_STATS_CARDS) {
                omitted++
                continue
            }
            showStats(requestedFloor, member, stats)
            queued++
        }
        if (queued == 0) {
            showRetryFeedback("No cached party stats are loaded yet.")
            diagnostics.event("party_stats_redisplay outcome=no_cached_stats missing=$missing")
            return 0
        }
        val detail = buildString {
            append("Re-showing ").append(queued).append(" cached stats card(s)")
            if (missing > 0) append(" · ").append(missing).append(" member(s) not loaded")
            if (omitted > 0) append(" · ").append(omitted).append(" more omitted by output cap")
        }
        queueChatCard(Component.literal("[PF] $detail.").withStyle(ChatFormatting.GRAY))
        diagnostics.event("party_stats_redisplay outcome=queued cards=$queued missing=$missing omitted=$omitted")
        return 1
    }

    /** Performs a one-off profile lookup for /ga dstats, without requiring either display module to be enabled. */
    fun lookupStats(name: String) {
        val requestId = beginDStatsTrace(name)
        val startedAtNanos = System.nanoTime()
        DungeonStatsService.fetch(name) { result ->
            var outcome = "failed"
            var partyMemberFound = false
            try {
                if (!result.available()) {
                    outcome = "unavailable"
                    showLookupUnavailable(name, result.error)
                    return@fetch
                }
                val mc = Minecraft.getInstance()
                if (mc.gui == null) {
                    outcome = "no_gui"
                    return@fetch
                }
                val stats = result.stats!!
                val snapshot = PartyListBackend.snapshot()
                var member = if (snapshot.inParty()) findMember(snapshot, stats.name()) else null
                partyMemberFound = member != null
                val dungeonClass = member?.dungeonClass() ?: stats.selectedClass()
                if (member == null) member = PartyMember(stats.name(), stats.uuid(), dungeonClass)
                val view = StatsView.from(null, member, stats, dungeonClass)
                queueChatCard(joinLines(formatCard(mc.font, view, chatTextWidth(mc), true, true, stats.cacheable())))
                outcome = "card_queued"
            } finally {
                finishDStatsTrace(
                    requestId,
                    outcome,
                    result.available(),
                    result.stats?.cacheable() == true,
                    partyMemberFound,
                    (System.nanoTime() - startedAtNanos).coerceAtLeast(0L) / 1_000_000L,
                )
            }
        }
    }

    override fun previewLines(font: Font, width: Int): List<Component> =
        formatCard(font, StatsView.preview(), maxOf(40, width), false)

    class DisplayOptions(
        private val compactValue: Boolean,
        private val showCataValue: Boolean,
        private val showOverflowCataValue: Boolean,
        private val showClassValue: Boolean,
        private val showClassAverageValue: Boolean,
        private val showMagicalPowerValue: Boolean,
        private val showSecretAverageValue: Boolean,
        private val showPersonalBestValue: Boolean,
        private val showTerminatorValue: Boolean,
        private val showHyperionValue: Boolean,
        private val showGoldenDragonValue: Boolean,
        private val showBankValue: Boolean,
    ) {
        fun compact() = compactValue
        fun showCata() = showCataValue
        fun showOverflowCata() = showOverflowCataValue
        fun showClass() = showClassValue
        fun showClassAverage() = showClassAverageValue
        fun showMagicalPower() = showMagicalPowerValue
        fun showSecretAverage() = showSecretAverageValue
        fun showPersonalBest() = showPersonalBestValue
        fun showTerminator() = showTerminatorValue
        fun showHyperion() = showHyperionValue
        fun showGoldenDragon() = showGoldenDragonValue
        fun showBank() = showBankValue
    }

    /** Pure card construction shared by chat output and the side-effect-free Click GUI preview. */
    class CardFormatter private constructor() {
        companion object {
            @JvmStatic
            fun format(
                font: Font?,
                view: StatsView,
                options: DisplayOptions,
                width: Int,
                actions: List<Component>,
            ): List<Component> = format(font, view, options, width, actions, false, false)

            @JvmStatic
            fun format(
                font: Font?,
                view: StatsView,
                options: DisplayOptions,
                width: Int,
                actions: List<Component>,
                manualLookup: Boolean,
                islandApiOff: Boolean,
            ): List<Component> {
                val header = Component.literal("✦ ").withStyle(ChatFormatting.AQUA)
                    .append(
                        Component.literal(view.name()).withStyle { style ->
                            style.withColor(ChatFormatting.WHITE).withBold(true)
                        },
                    )
                if (!manualLookup) header.append(Component.literal(" joined").withStyle(ChatFormatting.GRAY))
                if (view.floor() != null) {
                    header.append(Component.literal("  ").withStyle(ChatFormatting.DARK_GRAY))
                        .append(
                            PartyFinderStatsModule.hover(
                                Component.literal("[" + view.floor()!!.displayName() + "]")
                                    .withStyle(if (view.floor()!!.master()) ChatFormatting.RED else ChatFormatting.GOLD),
                                (if (view.floor()!!.master()) "Master mode" else "Normal mode") + " dungeon floor",
                            ),
                        )
                }

                val overviewParts = ArrayList<Component>()
                if (options.showCata()) {
                    val cata = Component.literal("Cata ").withStyle(ChatFormatting.GRAY)
                        .append(
                            Component.literal(
                                if (view.catacombsKnown()) DungeonStatsService.formatCatacombsLevel(
                                    view.catacombsExperience(),
                                    options.showOverflowCata(),
                                ) else "?",
                            ).withStyle(ChatFormatting.GOLD),
                        )
                    overviewParts.add(
                        PartyFinderStatsModule.hover(
                            cata,
                            ComponentFormatting.catacombsTooltip(view, options.showOverflowCata()),
                        ),
                    )
                }
                if (options.showClass()) {
                    val selectedClass = view.selectedClass()
                    val classValue = if (selectedClass == null) "Class ?"
                        else selectedClass.displayName() + " " + if (view.selectedClassKnown()) view.selectedClassLevel() else "?"
                    val classPart = PartyFinderStatsModule.hover(
                        Component.literal(classValue).withStyle(PartyFinderStatsModule.classColor(selectedClass)),
                        Component.literal(
                            (if (selectedClass == null) "Selected dungeon class unavailable in profile\n" else "Dungeon class levels\n")
                                + view.allClassLevels(),
                        ),
                    )
                    overviewParts.add(classPart)
                }
                if (options.showClassAverage()) {
                    val classAverage = Component.literal("CA ").withStyle(ChatFormatting.GRAY)
                        .append(
                        Component.literal(if (view.classAverageKnown()) CoinFormat.fixed(view.classAverage()) else "?")
                                .withStyle(ChatFormatting.AQUA),
                        )
                    overviewParts.add(
                        PartyFinderStatsModule.hover(
                            classAverage,
                            if (view.classAverageKnown()) "Class average: " + CoinFormat.fixed(view.classAverage())
                                + "\n" + view.allClassLevels()
                            else "Class level data unavailable in profile",
                        ),
                    )
                }
                if (options.showMagicalPower()) {
                    val magicalPower = Component.literal("MP ").withStyle(ChatFormatting.GRAY)
                        .append(
                            Component.literal(
                                if (view.magicalPowerKnown()) String.format(Locale.ROOT, "%,d", view.magicalPower()) else "?",
                            ).withStyle(ChatFormatting.LIGHT_PURPLE),
                        )
                    overviewParts.add(
                        PartyFinderStatsModule.hover(
                            magicalPower,
                            if (view.magicalPowerKnown()) "Magical Power: "
                                + String.format(Locale.ROOT, "%,d", view.magicalPower()) + "\nProfile value"
                            else "Magical Power data unavailable in profile",
                        ),
                    )
                }
                if (options.showSecretAverage()) {
                    val secretPart = Component.literal("SA ").withStyle(ChatFormatting.GRAY)
                        .append(
                            Component.literal(
                                if (view.secretsKnown() && view.runsKnown()) CoinFormat.fixed(view.secretAverage()) else "?",
                            ).withStyle(ChatFormatting.AQUA),
                        )
                    val secrets = if (view.secretsKnown()) String.format(Locale.ROOT, "%,d", view.totalSecrets())
                        else "unavailable in profile"
                    val runs = if (view.runsKnown()) String.format(Locale.ROOT, "%,d", view.totalRuns())
                        else "unavailable in profile"
                    overviewParts.add(PartyFinderStatsModule.hover(secretPart, "Total secrets: $secrets\nRuns: $runs"))
                }
                if (options.showPersonalBest()) {
                    if (!manualLookup) {
                        val personalBest = view.personalBest()
                        val pbPart = Component.literal("PB ").withStyle(ChatFormatting.GRAY)
                            .append(
                                Component.literal(personalBest).withStyle(
                                    if (personalBest == "-") ChatFormatting.YELLOW else ChatFormatting.GREEN,
                                ),
                            )
                        val pbHover = if (!view.personalBestsKnown()) "Personal best data unavailable in profile"
                            else (if (view.floor() == null) "Queued-floor personal best: "
                                else view.floor()!!.displayName() + " personal best: ") + personalBest +
                                (if (personalBest == "-") {
                                    if (view.floor() == null) "\nNo queued dungeon floor was captured"
                                    else "\nNo personal best recorded for this floor"
                                } else "")
                        overviewParts.add(PartyFinderStatsModule.hover(pbPart, pbHover))
                    }
                    overviewParts.add(
                        PartyFinderStatsModule.hover(
                            Component.literal("Normal PBs").withStyle(ChatFormatting.GREEN),
                            if (view.personalBestsKnown()) "Normal mode personal bests\n" + view.normalPbs()
                            else "Normal mode personal best data unavailable in profile",
                        ),
                    )
                    overviewParts.add(
                        PartyFinderStatsModule.hover(
                            Component.literal("Master PBs").withStyle(ChatFormatting.RED),
                            if (view.personalBestsKnown()) "Master mode personal bests\n" + view.masterPbs()
                            else "Master mode personal best data unavailable in profile",
                        ),
                    )
                }

                val gearParts = ArrayList<Component>()
                if (options.showTerminator()) {
                    gearParts.add(
                        ComponentFormatting.gearPart(
                            "Term ",
                            view.terminatorKnown(),
                            view.terminator(),
                            ComponentFormatting.itemTooltip("Terminator", DungeonStats.Gear.TERMINATOR, view.terminatorKnown(), view.terminator(), view.itemDetails()),
                        ),
                    )
                }
                if (options.showHyperion()) {
                    gearParts.add(
                        ComponentFormatting.gearPart(
                            "Hype ",
                            view.hyperionKnown(),
                            view.hyperion(),
                            ComponentFormatting.itemTooltip("Hyperion", DungeonStats.Gear.HYPERION, view.hyperionKnown(), view.hyperion(), view.itemDetails()),
                        ),
                    )
                }
                if (options.showGoldenDragon()) {
                    gearParts.add(ComponentFormatting.gearPart("GDrag ", view.goldenDragonKnown(), view.goldenDragon(), ComponentFormatting.goldenDragonTooltip(view)))
                }
                if (options.showBank()) {
                    val bankPart = if (view.bankKnown()) Component.literal(PartyFinderStatsModule.formatBank(view.bank())).withStyle(ChatFormatting.GOLD)
                        else Component.literal("?").withStyle(ChatFormatting.YELLOW)
                    val bankLine = Component.literal("Bank ").withStyle(ChatFormatting.GRAY).append(bankPart)
                    gearParts.add(
                        PartyFinderStatsModule.hover(
                            bankLine,
                            if (view.bankKnown()) "Bank balance: " + PartyFinderStatsModule.formatBank(view.bank()) else "Bank API data unavailable",
                        ),
                    )
                }
                gearParts.addAll(actions)

                val segments = ArrayList<Component>()
                segments.add(header)
                if (overviewParts.isNotEmpty()) segments.add(PartyFinderStatsModule.joinParts(overviewParts))
                if (gearParts.isNotEmpty()) segments.add(PartyFinderStatsModule.joinParts(gearParts))
                if (islandApiOff) {
                    segments.add(Component.literal("Island detection API is off").withStyle(ChatFormatting.YELLOW))
                }
                if (options.compact()) {
                    val compactLine = Component.literal(if (manualLookup) "[✦ DStats] " else "[✦ PF] ")
                        .withStyle { style -> style.withColor(ChatFormatting.AQUA).withBold(true) }
                    return listOf(compactLine.append(PartyFinderStatsModule.joinParts(segments)))
                }

                val lines = ArrayList<Component>()
                lines.add(PartyFinderStatsModule.cardTop(font, width, if (manualLookup) " ✦ DUNGEON STATS ✦ " else " ✦ PARTY FINDER ✦ "))
                for (segment in segments) {
                    lines.add(Component.literal("┃ ").withStyle(ChatFormatting.DARK_AQUA).append(segment))
                }
                lines.add(PartyFinderStatsModule.cardBottom(font, width))
                return lines
            }
        }
    }

    class StatsView(
        private val nameValue: String,
        private val floorValue: DungeonFloor?,
        private val selectedClassValue: DungeonClass?,
        private val selectedClassLevelValue: Int,
        private val catacombsLevelValue: Int,
        private val classAverageValue: Double,
        private val totalSecretsValue: Long,
        private val totalRunsValue: Long,
        private val secretAverageValue: Double,
        private val magicalPowerValue: Int,
        private val bankValue: Long,
        private val bankKnownValue: Boolean,
        private val gearKnownValue: Boolean,
        private val terminatorKnownValue: Boolean,
        private val hyperionKnownValue: Boolean,
        private val goldenDragonKnownValue: Boolean,
        private val terminatorValue: Boolean,
        private val hyperionValue: Boolean,
        private val goldenDragonValue: Boolean,
        private val personalBestValue: String,
        private val allClassLevelsValue: String,
        private val normalPbsValue: String,
        private val masterPbsValue: String,
        private val catacombsKnownValue: Boolean,
        private val catacombsExperienceValue: Long,
        private val selectedClassKnownValue: Boolean,
        private val classAverageKnownValue: Boolean,
        private val magicalPowerKnownValue: Boolean,
        private val secretsKnownValue: Boolean,
        private val runsKnownValue: Boolean,
        private val personalBestsKnownValue: Boolean,
        itemDetails: List<DungeonStats.ItemDetails>?,
        goldenDragonPets: List<DungeonStats.GoldenDragonPet>?,
    ) {
        private val itemDetailsValue: List<DungeonStats.ItemDetails> =
            if (itemDetails == null) emptyList() else java.util.List.copyOf(itemDetails)
        private val goldenDragonPetsValue: List<DungeonStats.GoldenDragonPet> =
            if (goldenDragonPets == null) emptyList() else java.util.List.copyOf(goldenDragonPets)

        fun name() = nameValue
        fun floor() = floorValue
        fun selectedClass() = selectedClassValue
        fun selectedClassLevel() = selectedClassLevelValue
        fun catacombsLevel() = catacombsLevelValue
        fun classAverage() = classAverageValue
        fun totalSecrets() = totalSecretsValue
        fun totalRuns() = totalRunsValue
        fun secretAverage() = secretAverageValue
        fun magicalPower() = magicalPowerValue
        fun bank() = bankValue
        fun bankKnown() = bankKnownValue
        fun gearKnown() = gearKnownValue
        fun terminatorKnown() = terminatorKnownValue
        fun hyperionKnown() = hyperionKnownValue
        fun goldenDragonKnown() = goldenDragonKnownValue
        fun terminator() = terminatorValue
        fun hyperion() = hyperionValue
        fun goldenDragon() = goldenDragonValue
        fun personalBest() = personalBestValue
        fun allClassLevels() = allClassLevelsValue
        fun normalPbs() = normalPbsValue
        fun masterPbs() = masterPbsValue
        fun catacombsKnown() = catacombsKnownValue
        fun catacombsExperience() = catacombsExperienceValue
        fun selectedClassKnown() = selectedClassKnownValue
        fun classAverageKnown() = classAverageKnownValue
        fun magicalPowerKnown() = magicalPowerKnownValue
        fun secretsKnown() = secretsKnownValue
        fun runsKnown() = runsKnownValue
        fun personalBestsKnown() = personalBestsKnownValue
        fun itemDetails() = itemDetailsValue
        fun goldenDragonPets() = goldenDragonPetsValue

        fun withCatacombsExperience(experience: Long): StatsView {
            val progress = DungeonStatsService.catacombsProgress(experience)
            return StatsView(
                nameValue,
                floorValue,
                selectedClassValue,
                selectedClassLevelValue,
                progress.level,
                classAverageValue,
                totalSecretsValue,
                totalRunsValue,
                secretAverageValue,
                magicalPowerValue,
                bankValue,
                bankKnownValue,
                gearKnownValue,
                terminatorKnownValue,
                hyperionKnownValue,
                goldenDragonKnownValue,
                terminatorValue,
                hyperionValue,
                goldenDragonValue,
                personalBestValue,
                allClassLevelsValue,
                normalPbsValue,
                masterPbsValue,
                catacombsKnownValue,
                progress.totalExperience,
                selectedClassKnownValue,
                classAverageKnownValue,
                magicalPowerKnownValue,
                secretsKnownValue,
                runsKnownValue,
                personalBestsKnownValue,
                itemDetailsValue,
                goldenDragonPetsValue,
            )
        }

        companion object {
            @JvmStatic
            fun from(
                floor: DungeonFloor?,
                member: PartyMember,
                stats: DungeonStats,
                selectedClass: DungeonClass?,
            ): StatsView {
                val personalBest = if (floor == null) "-" else DungeonStatsService.formatTime(stats.fastestSPlusSeconds(floor))
                return StatsView(
                    stats.name(),
                    floor,
                    selectedClass,
                    if (selectedClass == null) 0 else stats.classLevel(selectedClass),
                    stats.catacombsLevel(),
                    stats.classAverage(),
                    stats.totalSecrets(),
                    stats.totalRuns(),
                    stats.secretAverage(),
                    stats.magicalPower(),
                    stats.bank(),
                    stats.bankKnown(),
                    stats.gearKnown(),
                    stats.hasGearData(DungeonStats.Gear.TERMINATOR),
                    stats.hasGearData(DungeonStats.Gear.HYPERION),
                    stats.hasGearData(DungeonStats.Gear.GOLDEN_DRAGON),
                    stats.has(DungeonStats.Gear.TERMINATOR),
                    stats.has(DungeonStats.Gear.HYPERION),
                    stats.has(DungeonStats.Gear.GOLDEN_DRAGON),
                    personalBest,
                    stats.allClassLevels(),
                    PartyFinderStatsModule.allPbs(stats, false),
                    PartyFinderStatsModule.allPbs(stats, true),
                    stats.catacombsExperienceKnown(),
                    stats.catacombsExperience(),
                    selectedClass != null && stats.hasClassLevel(selectedClass),
                    stats.has(DungeonStats.DataField.CLASS_AVERAGE),
                    stats.has(DungeonStats.DataField.MAGICAL_POWER),
                    stats.has(DungeonStats.DataField.SECRETS),
                    stats.has(DungeonStats.DataField.RUNS),
                    stats.has(DungeonStats.DataField.PERSONAL_BESTS),
                    stats.allItemDetails(),
                    stats.goldenDragonPets(),
                )
            }

            @JvmStatic
            fun preview(): StatsView = StatsView(
                "ExamplePlayer",
                DungeonFloor.F7,
                DungeonClass.MAGE,
                45,
                42,
                46.25,
                12_480,
                1_120,
                11.14,
                720,
                125_000_000L,
                true,
                true,
                true,
                true,
                true,
                true,
                true,
                true,
                "6:42",
                "Tank 38\nHealer 29\nMage 45\nBerserk 41\nArcher 40",
                "F1: 2:10\nF2: 2:32\nF3: 3:01\nF4: 3:44\nF5: 4:18\nF6: 5:31\nF7: 6:42",
                "M1: 2:30\nM2: 3:02\nM3: 4:01\nM4: 5:10\nM5: 6:22\nM6: 8:14\nM7: 10:42",
                true,
                100_000_000L,
                true,
                true,
                true,
                true,
                true,
                true,
                listOf(
                    DungeonStats.ItemDetails.of(
                        DungeonStats.Gear.TERMINATOR,
                        "TERMINATOR",
                        "§6Terminator",
                        "Inventory",
                        listOf("§7Shortbow: Instantly shoots!"),
                    ),
                    DungeonStats.ItemDetails.of(
                        DungeonStats.Gear.HYPERION,
                        "HYPERION",
                        "§dHyperion",
                        "Ender Chest",
                        listOf("§7Wither Impact"),
                    ),
                ),
                listOf(
                    DungeonStats.GoldenDragonPet.of(
                        "LEGENDARY",
                        "200",
                        "1,000,000,000",
                        "PET_ITEM_TIER_BOOST",
                        "",
                        true,
                    ),
                ),
            )
        }
    }

    override fun onEnable() {
        diagnostics.enable("automaticDiagnostics=true eventLimit=$MAX_DIAGNOSTIC_EVENTS_PER_TICK statusSampleTicks=20")
    }

    override fun onDisable() {
        diagnostics.disable()
        displayLifecycleEpoch++
        pendingChatCards.clear()
        chatCardCooldown = 0
        reminderShownForPartySession = false
        suppressInitialScanCards = false
        suppressedInitialScanCards = 0
        // Auto Kick reads the same scan cycle: keep it running while Auto Kick still wants the data (M-45).
        if (AutoKickModule.INSTANCE.wantsData()) return
        fetchRequested = false
        cycleStarted = false
        ticksSinceRequest = 0
        cycleTargetName = null
        pendingResults = 0
        initialDispatching = false
        initialScanFinished = false
        localJoinedThroughFinder = false
        activeScanToken = -1L
        scanPending.clear()
        cycleStats.clear()
        cycleStatUuids.clear()
        deferredJoins.clear()
    }

    internal object ComponentFormatting {
        fun gearPart(label: String, known: Boolean, present: Boolean, tooltip: Component): Component {
            val indicator = Component.literal(if (!known) "?" else if (present) "✓" else "X")
                .withStyle(if (known && present) ChatFormatting.GREEN else if (known) ChatFormatting.RED else ChatFormatting.YELLOW)
            return PartyFinderStatsModule.hover(
                Component.literal(label).withStyle(ChatFormatting.GRAY).copy().append(indicator),
                tooltip,
            )
        }

        fun itemTooltip(
            label: String,
            gear: DungeonStats.Gear,
            known: Boolean,
            present: Boolean,
            allDetails: List<DungeonStats.ItemDetails>,
        ): Component {
            val details = allDetails.filter { it.gear() == gear }
            if (!known && details.isEmpty()) return Component.literal("Inventory API data unavailable")
            if (!present && details.isEmpty()) {
                return Component.literal("No $label found in the available profile inventories")
            }
            if (details.isEmpty()) {
                return Component.literal("$label detected, but item tooltip details were not included in the profile response")
            }

            val tooltip = Component.empty()
            for (index in details.indices) {
                val item = details[index]
                if (index > 0) tooltip.append("\n\n")
                tooltip.append(
                    Component.literal(label + if (details.size > 1) " " + (index + 1) else "")
                        .withStyle(ChatFormatting.GOLD),
                )
                tooltip.append("\n").append(profileTooltipText(item.displayName()))
                if (!JavaStringSemantics.isBlank(item.identifier())) {
                    tooltip.append("\n").append(
                        Component.literal("Item ID: " + item.identifier()).withStyle(ChatFormatting.DARK_GRAY),
                    )
                }
                if (!JavaStringSemantics.isBlank(item.source())) {
                    tooltip.append("\n").append(
                        Component.literal("From: " + item.source()).withStyle(ChatFormatting.DARK_GRAY),
                    )
                }
                for (line in item.lore()) tooltip.append("\n").append(profileTooltipText(line))
            }
            return tooltip
        }

        fun goldenDragonTooltip(view: StatsView): Component {
            val pets = view.goldenDragonPets()
            val items = view.itemDetails().filter { it.gear() == DungeonStats.Gear.GOLDEN_DRAGON }
            if (!view.goldenDragonKnown() && pets.isEmpty() && items.isEmpty()) {
                return Component.literal("Pet API data unavailable")
            }
            if (!view.goldenDragon() && pets.isEmpty() && items.isEmpty()) {
                return Component.literal("No Golden Dragon found in the available profile data")
            }
            val tooltip = Component.empty()
            for (index in pets.indices) {
                val pet = pets[index]
                if (tooltip.string.length > 0) tooltip.append("\n\n")
                val title = "Golden Dragon" +
                    (if (pets.size > 1) " " + (index + 1) else "") +
                    (if (JavaStringSemantics.isBlank(pet.rarity())) "" else " · " + pet.rarity())
                tooltip.append(Component.literal(title).withStyle(ChatFormatting.GOLD))
                appendTooltipField(tooltip, "Level", pet.level())
                appendTooltipField(tooltip, "Experience", pet.experience())
                appendTooltipField(tooltip, "Held item", pet.heldItem())
                appendTooltipField(tooltip, "Skin", pet.skin())
                val active = pet.active()
                if (active != null) appendTooltipField(tooltip, "Active", if (active) "Yes" else "No")
            }
            if (items.isNotEmpty()) {
                if (tooltip.getString().length > 0) tooltip.append("\n\n")
                tooltip.append(itemTooltip("Golden Dragon item", DungeonStats.Gear.GOLDEN_DRAGON, true, true, items))
            }
            if (JavaStringSemantics.isBlank(tooltip.getString())) {
                return Component.literal("Golden Dragon found; detailed pet data was not included in the profile response")
            }
            return tooltip
        }

        fun appendTooltipField(tooltip: MutableComponent, label: String, value: String?) {
            if (JavaStringSemantics.isBlank(value)) return
            tooltip.append("\n").append(Component.literal("$label: ").withStyle(ChatFormatting.GRAY))
                .append(profileTooltipText(value))
        }

        fun catacombsTooltip(view: StatsView, showOverflow: Boolean): Component {
            if (!view.catacombsKnown()) return Component.literal("Catacombs XP data unavailable in profile")
            val progress = DungeonStatsService.catacombsProgress(view.catacombsExperience())
            val tooltip = Component.literal(
                "Catacombs Level " + DungeonStatsService.formatCatacombsLevel(view.catacombsExperience(), showOverflow),
            )
                .withStyle(ChatFormatting.GOLD)
                .append("\nTotal Catacombs XP: ")
                .append(
                    Component.literal(String.format(Locale.ROOT, "%,d", progress.totalExperience))
                        .withStyle(ChatFormatting.WHITE),
                )
            if (progress.capped) {
                tooltip.append("\nOverflow XP: ")
                    .append(
                        Component.literal(String.format(Locale.ROOT, "%,d", progress.overflowExperience))
                            .withStyle(ChatFormatting.AQUA),
                    )
            } else {
                val remaining = maxOf(0L, progress.experienceForLevel - progress.experienceIntoLevel)
                val percentage = if (progress.experienceForLevel == 0L) 0.0
                    else 100.0 * progress.experienceIntoLevel / progress.experienceForLevel
                tooltip.append("\nXP in current level: ")
                    .append(
                        Component.literal(
                            String.format(
                                Locale.ROOT,
                                "%,d / %,d",
                                progress.experienceIntoLevel,
                                progress.experienceForLevel,
                            ),
                        ).withStyle(ChatFormatting.WHITE),
                    )
                tooltip.append("\nXP to next level: ")
                    .append(Component.literal(String.format(Locale.ROOT, "%,d", remaining)).withStyle(ChatFormatting.AQUA))
                tooltip.append("\nProgress: ")
                    .append(Component.literal(String.format(Locale.ROOT, "%.1f%%", percentage)).withStyle(ChatFormatting.GREEN))
            }
            return tooltip
        }

        fun profileTooltipText(text: String?): Component {
            if (text.isNullOrEmpty()) return Component.empty()
            val trimmed = JavaStringSemantics.trim(text)
            if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
                try {
                    val component = ComponentSerialization.CODEC
                        .parse(JsonOps.INSTANCE, JsonParser.parseString(trimmed)).result().orElse(null)
                    if (component != null) return component
                } catch (_: RuntimeException) {
                    // Fall back to the profile string if an optional custom component is malformed.
                }
            }
            val output = Component.empty()
            val segment = StringBuilder()
            var style = Style.EMPTY
            var index = 0
            while (index < text.length) {
                val character = text[index]
                if (character != '§' || index + 1 >= text.length) {
                    segment.append(character)
                    index++
                    continue
                }
                val formatting = ChatFormatting.getByCode(text[index + 1])
                if (formatting == null) {
                    segment.append(character)
                    index++
                    continue
                }
                if (segment.length > 0) {
                    output.append(Component.literal(segment.toString()).withStyle(style))
                    segment.setLength(0)
                }
                style = if (formatting == ChatFormatting.RESET) Style.EMPTY else style.applyLegacyFormat(formatting)
                index += 2
            }
            if (segment.length > 0) output.append(Component.literal(segment.toString()).withStyle(style))
            return if (output.getString().isEmpty() && text.isEmpty()) Component.empty() else output
        }
    }


    @JvmName("partyStatsCompletionAction")
    internal fun partyStatsCompletionAction(): Component =
        Component.literal("[PF] ").withStyle { style ->
            style.withColor(ChatFormatting.AQUA).withBold(true)
        }
            .append(Component.literal("Finished loading this party  ").withStyle(ChatFormatting.GRAY))
            .append(
                Component.literal("[Show Stats]").withStyle { style ->
                    style.withColor(ChatFormatting.GREEN)
                        .withBold(true)
                        .withUnderlined(true)
                        .withClickEvent(ClickEvent.RunCommand(showStatsCommand()))
                        .withHoverEvent(HoverEvent.ShowText(Component.literal("Re-show loaded party stats")))
                },
            )
            .append(Component.literal("  "))
            .append(
                Component.literal("[Leave Party]").withStyle { style ->
                    style.withColor(ChatFormatting.RED)
                        .withBold(true)
                        .withUnderlined(true)
                        .withClickEvent(ClickEvent.RunCommand("/party leave"))
                        .withHoverEvent(HoverEvent.ShowText(Component.literal("Run /party leave")))
                },
            )
}
