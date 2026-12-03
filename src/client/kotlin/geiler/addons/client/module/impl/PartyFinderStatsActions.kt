package geiler.addons.client.module.impl

import geiler.addons.GeilerAddons
import geiler.addons.client.config.GeilerAddonsLog
import geiler.addons.client.config.ModConfig
import geiler.addons.client.dungeon.DungeonFloor
import geiler.addons.client.dungeon.DungeonStats
import geiler.addons.client.location.Island
import geiler.addons.client.module.Category
import geiler.addons.client.module.impl.PartyFinderStatsModule.CardFormatter
import geiler.addons.client.module.impl.PartyFinderStatsModule.Companion.CHAT_CARD_GAP_TICKS
import geiler.addons.client.module.impl.PartyFinderStatsModule.Companion.DSTATS_DIAGNOSTIC_SOURCE
import geiler.addons.client.module.impl.PartyFinderStatsModule.Companion.INSTANCE
import geiler.addons.client.module.impl.PartyFinderStatsModule.Companion.MAX_AUTOMATIC_DIAGNOSTIC_LINE_CHARS
import geiler.addons.client.module.impl.PartyFinderStatsModule.Companion.MAX_DSTATS_DIAGNOSTIC_EVENTS_PER_WINDOW
import geiler.addons.client.module.impl.PartyFinderStatsModule.Companion.MAX_QUEUED_CHAT_CARDS
import geiler.addons.client.module.impl.PartyFinderStatsModule.Companion.apiUnavailableStatus
import geiler.addons.client.module.impl.PartyFinderStatsModule.Companion.chatTextWidth
import geiler.addons.client.module.impl.PartyFinderStatsModule.Companion.findMember
import geiler.addons.client.module.impl.PartyFinderStatsModule.Companion.joinLines
import geiler.addons.client.module.impl.PartyFinderStatsModule.Companion.kickAction
import geiler.addons.client.module.impl.PartyFinderStatsModule.Companion.kickHiddenReason
import geiler.addons.client.module.impl.PartyFinderStatsModule.Companion.localName
import geiler.addons.client.module.impl.PartyFinderStatsModule.Companion.pvAction
import geiler.addons.client.module.impl.PartyFinderStatsModule.Companion.retryCommand
import geiler.addons.client.module.impl.PartyFinderStatsModule.Companion.showStatsCommand
import geiler.addons.client.module.impl.PartyFinderStatsModule.DisplayOptions
import geiler.addons.client.module.impl.PartyFinderStatsModule.StatsView
import geiler.addons.client.party.PartyListBackend
import geiler.addons.client.party.PartyLookupAttempts
import geiler.addons.client.party.PartyMember
import java.util.ArrayList
import java.util.Locale
import java.util.Objects
import java.util.UUID
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent

internal fun PartyFinderStatsModule.showRetryFeedback(text: String) {
    val mc = Minecraft.getInstance()
    if (mc.gui != null) {
        mc.gui.hud.getChat().addClientSystemMessage(
            Component.literal("[PF] $text").withStyle(ChatFormatting.GRAY),
        )
    }
}

internal fun PartyFinderStatsModule.retryAction(name: String): Component {
    val command = retryCommand(name)
    return Component.literal("[Retry]").withStyle { style ->
        style.withColor(ChatFormatting.YELLOW)
            .withUnderlined(true)
            .withClickEvent(ClickEvent.RunCommand(command))
            .withHoverEvent(HoverEvent.ShowText(Component.literal("Retry dungeon stats for $name")))
    }
}

/**
 * A repeated /p list is only a view refresh, not a new party session. Keep the results already
 * shown, but pick up members that appeared while the original asynchronous scan was running.
 */
internal fun PartyFinderStatsModule.reconcileStableList() {
    val snapshot = PartyListBackend.snapshot()
    if (!snapshot.inParty()) return
    val local = localName()
    for (member in snapshot.members()) {
        val memberName = member.name() ?: continue
        if (local != null && memberName.equals(local, ignoreCase = true)) continue
        val stats = statsFor(member)
        val attempt = lookupAttempts.get(snapshot.generation(), member)
        if (stats != null) {
            putCycleStats(stats, member)
            // Re-apply retained results to the current party view. AutoKick's handled key keeps
            // completed actions idempotent, while a changed class/UUID gets a fresh evaluation.
            AutoKickModule.INSTANCE.onStats(requestedFloor, snapshot.generation(), stats)
        } else if (attempt == null) {
            fetchJoinedPlayer(requestedFloor, memberName, member.dungeonClass())
        } else if (attempt.state == PartyLookupAttempts.State.UNAVAILABLE) {
            // Report a failure that arrived during a list rebuild once the member reappears.
            if ((isEnabled() || AutoKickModule.INSTANCE.wantsData())
                && lookupAttempts.markUnavailableReported(snapshot.generation(), member)
            ) {
                showUnavailable(memberName, attempt.error)
            }
        }
    }
}

internal fun PartyFinderStatsModule.putCycleStats(stats: DungeonStats?, member: PartyMember?) {
    if (stats == null || member == null) return
    val key = member.name()?.lowercase(Locale.ROOT) ?: return
    cycleStats[key] = stats
    cycleStatUuids[key] = member.uuid()
}

internal fun PartyFinderStatsModule.statsFor(member: PartyMember?): DungeonStats? {
    if (member == null) return null
    val memberName = member.name() ?: return null
    val generation = PartyListBackend.snapshot().generation()
    val attempt = lookupAttempts.get(generation, member)
    if (attempt != null) return if (attempt.state == PartyLookupAttempts.State.SUCCESS) attempt.stats else null
    val key = memberName.lowercase(Locale.ROOT)
    val stats = cycleStats[key] ?: return null
    val storedUuid = cycleStatUuids[key]
    if ((storedUuid != null || member.uuid() != null) && !Objects.equals(storedUuid, member.uuid())) return null
    return stats
}

internal fun PartyFinderStatsModule.showUnavailable(name: String, error: String?) {
    val message = Component.literal("[PF] ").withStyle(ChatFormatting.YELLOW)
        .append(Component.literal(apiUnavailableStatus(name, error) + " ").withStyle(ChatFormatting.GRAY))
        .append(pvAction(name))
        .append(Component.literal(" "))
        .append(retryAction(name))
    if (!ModConfig.hypixelModApi()) {
        message.append("\n").append(
            Component.literal("[PF] Island detection API is off").withStyle(ChatFormatting.YELLOW),
        )
    }
    queueChatCard(message)
}

internal fun PartyFinderStatsModule.showStats(floor: DungeonFloor?, member: PartyMember, stats: DungeonStats) {
    val mc = Minecraft.getInstance()
    if (mc.gui == null) return
    val dungeonClass = member.dungeonClass() ?: stats.selectedClass()
    val view = StatsView.from(floor, member, stats, dungeonClass)
    queueChatCard(joinLines(formatCard(mc.font, view, chatTextWidth(mc), true, false, stats.cacheable())))
}

internal fun PartyFinderStatsModule.beginDStatsTrace(name: String): Long {
    if (dStatsTraceRequests == 0) {
        GeilerAddonsLog.setModuleDiagnosticsEnabled(Category.F7, DSTATS_DIAGNOSTIC_SOURCE, true)
    }
    dStatsTraceRequests++
    dStatsTraceSequence = if (dStatsTraceSequence == Long.MAX_VALUE) 1L else dStatsTraceSequence + 1L
    val requestId = dStatsTraceSequence
    recordDStatsDiagnostic(
        dStatsDiagnosticTick(),
        "REQUEST id=$requestId command=dstats nameLength=${name.length}",
    )
    return requestId
}

internal fun PartyFinderStatsModule.finishDStatsTrace(
    requestId: Long,
    outcome: String,
    available: Boolean,
    cached: Boolean,
    partyMemberFound: Boolean,
    elapsedMillis: Long,
) {
    recordDStatsDiagnostic(
        dStatsDiagnosticTick(),
        "RESULT id=$requestId outcome=$outcome available=$available cached=$cached " +
            "partyMemberFound=$partyMemberFound elapsedMs=$elapsedMillis",
    )
    dStatsTraceRequests = (dStatsTraceRequests - 1).coerceAtLeast(0)
    if (dStatsTraceRequests == 0) {
        GeilerAddonsLog.setModuleDiagnosticsEnabled(Category.F7, DSTATS_DIAGNOSTIC_SOURCE, false)
    }
}

internal fun PartyFinderStatsModule.recordDStatsDiagnostic(window: Long, payload: String) {
    if (dStatsDiagnosticWindow != window) {
        if (dStatsDiagnosticWindow != Long.MIN_VALUE && suppressedDStatsDiagnostics > 0) {
            GeilerAddonsLog.write(
                Category.F7,
                DSTATS_DIAGNOSTIC_SOURCE,
                dStatsDiagnosticWindow,
                "EVENTS_SUPPRESSED count=$suppressedDStatsDiagnostics " +
                    "limit=$MAX_DSTATS_DIAGNOSTIC_EVENTS_PER_WINDOW",
            )
        }
        dStatsDiagnosticWindow = window
        dStatsDiagnosticEvents = 0
        suppressedDStatsDiagnostics = 0
    }
    if (dStatsDiagnosticEvents >= MAX_DSTATS_DIAGNOSTIC_EVENTS_PER_WINDOW) {
        if (suppressedDStatsDiagnostics < Int.MAX_VALUE) suppressedDStatsDiagnostics++
        return
    }
    GeilerAddonsLog.write(
        Category.F7,
        DSTATS_DIAGNOSTIC_SOURCE,
        window,
        payload.take(MAX_AUTOMATIC_DIAGNOSTIC_LINE_CHARS),
    )
    dStatsDiagnosticEvents++
}

internal fun PartyFinderStatsModule.dStatsDiagnosticTick(): Long = System.nanoTime() / 50_000_000L

internal fun PartyFinderStatsModule.showLookupUnavailable(name: String, error: String?) {
    val message = Component.literal("[DStats] ").withStyle(ChatFormatting.YELLOW)
        .append(Component.literal(apiUnavailableStatus(name, error) + " ").withStyle(ChatFormatting.GRAY))
        .append(pvAction(name))
    if (!ModConfig.hypixelModApi()) {
        message.append("\n").append(
            Component.literal("[DStats] Island detection API is off").withStyle(ChatFormatting.YELLOW),
        )
    }
    queueChatCard(message)
}

internal fun PartyFinderStatsModule.formatCard(font: Font?, view: StatsView, width: Int, includeActions: Boolean): List<Component> =
    formatCard(font, view, width, includeActions, false)

internal fun PartyFinderStatsModule.formatCard(
    font: Font?,
    view: StatsView,
    width: Int,
    includeActions: Boolean,
    manualLookup: Boolean,
): List<Component> = formatCard(font, view, width, includeActions, manualLookup, false)

internal fun PartyFinderStatsModule.formatCard(
    font: Font?,
    view: StatsView,
    width: Int,
    includeActions: Boolean,
    manualLookup: Boolean,
    completeStats: Boolean,
): List<Component> {
    val actions = if (includeActions) liveActions(view, completeStats) else emptyList()
    return CardFormatter.format(font, view, displayOptions(), width, actions, manualLookup, !ModConfig.hypixelModApi())
}

internal fun PartyFinderStatsModule.displayOptions() = DisplayOptions(
    compact.value(),
    showCata.value(),
    showOverflowCata.value(),
    showClass.value(),
    showClassAverage.value(),
    showMagicalPower.value(),
    showSecretAverage.value(),
    showPersonalBest.value(),
    showTerminator.value(),
    showHyperion.value(),
    showGoldenDragon.value(),
    showBank.value(),
)

internal fun PartyFinderStatsModule.liveActions(view: StatsView, completeStats: Boolean): List<Component> {
    val actions = ArrayList<Component>()
    val party = PartyListBackend.snapshot()
    val kickHidden = kickHiddenReason(party.inParty(), party.leaderName(), localName(), findMember(party, view.name()) != null)
    if (kickHidden == null) actions.add(kickAction(view.name()))
    diagnostics.event("card_actions kick=${kickHidden == null} kickHidden=${kickHidden ?: "none"} completeStats=$completeStats")
    if (!view.gearKnown() || !view.bankKnown()) actions.add(pvAction(view.name()))
    return actions
}

internal fun PartyFinderStatsModule.queueChatCard(card: Component?) {
    if (card == null) return
    if (pendingChatCards.size >= MAX_QUEUED_CHAT_CARDS) {
        pendingChatCards.removeFirst()
        GeilerAddons.LOGGER.debug("[Party Finder Stats] Dropped oldest queued chat card to keep output bounded")
    }
    pendingChatCards.addLast(card)
}

internal fun PartyFinderStatsModule.tickChatCards() {
    if (chatCardCooldown > 0) chatCardCooldown--
    if (chatCardCooldown > 0 || pendingChatCards.isEmpty()) return
    val mc = Minecraft.getInstance()
    if (mc.gui == null) return
    mc.gui.hud.getChat().addClientSystemMessage(pendingChatCards.removeFirst())
    chatCardCooldown = CHAT_CARD_GAP_TICKS
}

internal fun PartyFinderStatsModule.debug(format: String, vararg arguments: Any?) {
    val message = String.format(Locale.ROOT, format, *arguments)
    GeilerAddons.LOGGER.debug("[Party Finder Stats] {}", message)
    if (!debug.value()) return
    val mc = Minecraft.getInstance()
    if (mc.gui != null) {
        mc.gui.hud.getChat().addClientSystemMessage(
            Component.literal("[PF Debug] ").withStyle(ChatFormatting.AQUA)
                .append(Component.literal(message).withStyle(ChatFormatting.GRAY)),
        )
    }
}
