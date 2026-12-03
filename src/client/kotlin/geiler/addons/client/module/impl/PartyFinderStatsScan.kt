package geiler.addons.client.module.impl

import geiler.addons.client.dungeon.DungeonClass
import geiler.addons.client.dungeon.DungeonFloor
import geiler.addons.client.dungeon.DungeonStatsService
import geiler.addons.client.module.impl.PartyFinderStatsModule.Companion.INSTANCE
import geiler.addons.client.module.impl.PartyFinderStatsModule.Companion.findMember
import geiler.addons.client.module.impl.PartyFinderStatsModule.Companion.identityCompatible
import geiler.addons.client.module.impl.PartyFinderStatsModule.Companion.laterJoinDisposition
import geiler.addons.client.module.impl.PartyFinderStatsModule.Companion.localName
import geiler.addons.client.module.impl.PartyFinderStatsModule.Companion.partyFinderJoinContext
import geiler.addons.client.module.impl.PartyFinderStatsModule.LaterJoinDisposition
import geiler.addons.client.module.impl.PartyFinderStatsModule.ScanState
import geiler.addons.client.party.PartyListBackend
import geiler.addons.client.party.PartyLookupAttempts
import geiler.addons.client.party.PartyMember
import geiler.addons.client.party.PartySnapshot
import java.util.Locale
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component

internal fun PartyFinderStatsModule.onResult(
    scanToken: Long,
    requestedGeneration: Long,
    handle: PartyLookupAttempts.RequestHandle,
    floor: DungeonFloor?,
    targetName: String?,
    requestedMember: PartyMember,
    result: DungeonStatsService.Result,
) {
    val requestedName = requestedMember.name()
    val snapshot = PartyListBackend.snapshot()
    syncPartySession(snapshot.generation())
    val attemptAccepted = lookupAttempts.complete(
        handle,
        snapshot.generation(),
        if (result.available()) result.stats else null,
        result.error,
    )
    val scan = scanPending[scanToken] ?: return
    val sameGeneration = snapshot.generation() == scan.generation()
        && requestedGeneration == scan.generation()
    var member = if (snapshot.inParty() && requestedName != null) {
        findMember(snapshot, requestedName)
    } else {
        null
    }
    val sameIdentity = sameGeneration && member != null && identityCompatible(requestedMember, member)
    diagnostics.event(
        "lookup_result source=initial generation=" + snapshot.generation()
            + " requestedGeneration=" + requestedGeneration + " scan=" + scanToken
            + " attempt=" + handle.token + " available=" + result.available()
            + " accepted=" + attemptAccepted + " sameGeneration=" + sameGeneration
            + " memberPresent=" + (member != null) + " sameIdentity=$sameIdentity"
            + " suppressedDisplay=" + scan.suppressDisplay()
            + " errorType=" + (result.error?.let { it.substringBefore(':').take(48) } ?: "none"),
    )
    if (sameGeneration && !result.available()) {
        debug("Stats unavailable for %s: %s", requestedName, result.error)
        val rosterTemporarilyIncomplete = member == null && snapshot.inParty()
            && !PartyListBackend.hasStableList()
        if (attemptAccepted && (sameIdentity || rosterTemporarilyIncomplete)
            && (isEnabled() || AutoKickModule.INSTANCE.wantsData())
            && lookupAttempts.markUnavailableReported(snapshot.generation(), requestedMember)
        ) {
            if (scan.suppressDisplay()) recordSuppressedInitialScanCard("unavailable")
            else requestedName?.let { showUnavailable(it, result.error) }
        } else if (member != null && !sameIdentity) {
            debug("Ignored unavailable result for replaced member %s", requestedName)
        }
    } else if (sameGeneration && result.available()) {
        val stats = result.stats!!
        debug(
            "Stats loaded for %s: cata=%d, class=%s, secrets=%d, mp=%d",
            stats.name(),
            stats.catacombsLevel(),
            stats.selectedClass()?.displayName() ?: "unknown",
            stats.totalSecrets(),
            stats.magicalPower(),
        )
        if (attemptAccepted && (member == null || sameIdentity)) {
            putCycleStats(stats, member ?: requestedMember)
        }
        if (attemptAccepted && sameIdentity) {
            PartyListBackend.setUuid(stats.name(), stats.uuid())
            PartyListBackend.setClassIfUnknown(stats.name(), stats.selectedClass())
            member = findMember(PartyListBackend.snapshot(), stats.name())
            if (member != null) putCycleStats(stats, member)
            if (member != null && isEnabled()) {
                if (scan.suppressDisplay()) recordSuppressedInitialScanCard("stats")
                else showStats(floor, member, stats)
            }
            AutoKickModule.INSTANCE.onStats(floor, PartyListBackend.snapshot().generation(), stats)
            recheckRetainedAutoKickStats(floor, snapshot.generation())
        } else if (member != null && !sameIdentity) {
            debug("Ignored stale stats result for replaced member %s", requestedName)
        }
    }

    val next = scan.remaining() - 1
    if (next <= 0) {
        scanPending.remove(scanToken)
        if (scanToken == activeScanToken) {
            pendingResults = 0
            if (!sameGeneration) {
                // A disband/rejoin creates a new backend generation. Retire the old callbacks, but do
                // not leave the state machine waiting forever for results that are being discarded.
                activeScanToken = -1L
                initialScanFinished = false
                cycleStarted = false
                cycleTargetName = null
                cycleStats.clear()
                cycleStatUuids.clear()
                deferredJoins.clear()
                debug("Retired stale party scan %d after generation changed", scanToken)
            } else {
                debug("Stats result received for %s (0 remaining)", requestedName)
                if (!initialDispatching) finishInitialScan(scanToken, floor, scan.generation(), targetName)
            }
        }
        return
    }
    scanPending[scanToken] = ScanState(scan.generation(), next, scan.suppressDisplay())
    if (scanToken == activeScanToken) pendingResults = next
    debug("Stats result received for %s (%d remaining)", requestedName, next)
}

internal fun PartyFinderStatsModule.finishInitialScan(
    scanToken: Long,
    floor: DungeonFloor?,
    generation: Long,
    targetName: String?,
) {
    if (scanToken != activeScanToken) return
    if (PartyListBackend.snapshot().generation() != generation) {
        activeScanToken = -1L
        pendingResults = 0
        initialScanFinished = false
        cycleStarted = false
        return
    }
    if (initialScanFinished) {
        debug("Ignored duplicate completion for party scan generation %d", generation)
        return
    }
    initialScanFinished = true
    val suppressDeferredDisplay = suppressInitialScanCards
    val deferredCount = deferredJoins.size
    val currentParty = PartyListBackend.snapshot()
    val targetMember = if (targetName == null) null else findMember(currentParty, targetName)
    val target = statsFor(targetMember)
    debug("Stats scan finished; target=%s; auto-kick evaluation floor=%s", targetName, floor?.displayName() ?: "unknown")
    if (target != null) AutoKickModule.INSTANCE.onStats(floor, PartyListBackend.snapshot().generation(), target)
    // A /p list refresh can briefly hide a member while its callback arrives. The result is
    // retained above; replay every retained result against the now-stable active party so that
    // transient list timing cannot permanently skip an enforcement decision.
    val activeParty = PartyListBackend.snapshot()
    for (stats in cycleStats.values) {
        val member = findMember(activeParty, stats.name())
        if (member != null && statsFor(member) === stats) {
            AutoKickModule.INSTANCE.onStats(floor, activeParty.generation(), stats)
        }
    }
    for ((name, dungeonClass) in deferredJoins) {
        val member = findMember(PartyListBackend.snapshot(), name)
        val stats = statsFor(member)
        if (stats != null) {
            AutoKickModule.INSTANCE.onStats(floor, PartyListBackend.snapshot().generation(), stats)
        } else {
            fetchJoinedPlayer(floor, name, dungeonClass, suppressDeferredDisplay)
        }
    }
    deferredJoins.clear()
    suppressInitialScanCards = false
    diagnostics.event(
        "initial_scan_complete generation=$generation deferred=$deferredCount suppressedDisplay=$suppressDeferredDisplay suppressedCards=$suppressedInitialScanCards",
    )
    val snapshot = PartyListBackend.snapshot()
    if (localJoinedThroughFinder && snapshot.inParty() && !snapshot.isLeader(localName()) && isEnabled()) {
        queueChatCard(partyStatsCompletionAction())
        debug("Queued one Leave Party action after the joined-party stats scan")
    }
}

internal fun PartyFinderStatsModule.fetchJoinedPlayer(floor: DungeonFloor?, name: String, joinedClass: DungeonClass?) {
    fetchJoinedPlayer(floor, name, joinedClass, false)
}

internal fun PartyFinderStatsModule.fetchJoinedPlayer(
    floor: DungeonFloor?,
    name: String,
    joinedClass: DungeonClass?,
    suppressDisplay: Boolean,
) {
    val local = localName()
    if (local != null && name.equals(local, ignoreCase = true)) {
        debug("Skipping local player %s", name)
        return
    }
    val snapshot = PartyListBackend.snapshot()
    val currentMember = findMember(snapshot, name) ?: return
    val begin = lookupAttempts.beginAutomatic(snapshot.generation(), currentMember)
    if (!begin.started()) {
        val attempt = begin.attempt
        if (attempt != null && attempt.state == PartyLookupAttempts.State.SUCCESS && attempt.stats != null) {
            putCycleStats(attempt.stats, currentMember)
            if (isEnabled()) {
                if (suppressDisplay) recordSuppressedInitialScanCard("stats")
                else showStats(floor, currentMember, attempt.stats)
            }
            AutoKickModule.INSTANCE.onStats(floor, snapshot.generation(), attempt.stats)
        } else if (attempt != null && attempt.state == PartyLookupAttempts.State.UNAVAILABLE
            && (isEnabled() || AutoKickModule.INSTANCE.wantsData())
            && lookupAttempts.markUnavailableReported(snapshot.generation(), currentMember)
        ) {
            if (suppressDisplay) recordSuppressedInitialScanCard("unavailable")
            else showUnavailable(currentMember.name() ?: name, attempt.error)
        }
        debug("Reused %s stats attempt for %s", attempt?.state ?: "unknown", name)
        return
    }
    val requestedMember = currentMember
    val requestedGeneration = snapshot.generation()
    val requestedDisplayEpoch = displayLifecycleEpoch
    diagnostics.event(
        "lookup_dispatch source=later generation=$requestedGeneration attempt=" + begin.handle!!.token
            + " uuidKnown=" + (requestedMember.uuid() != null)
            + " suppressDisplay=$suppressDisplay",
    )
    DungeonStatsService.fetch(name) { result ->
        onLaterJoinResult(
            requestedDisplayEpoch,
            begin.handle!!,
            floor,
            name,
            joinedClass,
            requestedMember,
            requestedGeneration,
            suppressDisplay,
            false,
            result,
        )
    }
}

internal fun PartyFinderStatsModule.onLaterJoinResult(
    requestedDisplayEpoch: Long,
    handle: PartyLookupAttempts.RequestHandle,
    floor: DungeonFloor?,
    name: String,
    joinedClass: DungeonClass?,
    requestedMember: PartyMember,
    requestedGeneration: Long,
    suppressDisplay: Boolean,
    explicitRetry: Boolean,
    result: DungeonStatsService.Result,
) {
    val snapshot = PartyListBackend.snapshot()
    syncPartySession(snapshot.generation())
    val attemptAccepted = lookupAttempts.complete(
        handle,
        snapshot.generation(),
        if (result.available()) result.stats else null,
        result.error,
    )
    val autoKickActive = AutoKickModule.INSTANCE.wantsData()
    val disposition = if (explicitRetry) LaterJoinDisposition.DISPLAY
        else laterJoinDisposition(requestedDisplayEpoch, displayLifecycleEpoch, isEnabled(), autoKickActive)
    // If neither consumer remains active, a callback from before disablement must not recreate
    // chat cards or repopulate the display's party caches after onDisable cleared them.
    if (disposition == LaterJoinDisposition.IGNORE) {
        diagnostics.event(
            "lookup_result source=later generation=" + snapshot.generation()
                + " requestedGeneration=$requestedGeneration attempt=" + handle.token
                + " available=" + result.available() + " accepted=$attemptAccepted disposition=ignore",
        )
        return
    }
    val displayCurrent = disposition == LaterJoinDisposition.DISPLAY
    val sameGeneration = snapshot.generation() == requestedGeneration
    var member = if (snapshot.inParty()) findMember(snapshot, name) else null
    val sameIdentity = sameGeneration && member != null && identityCompatible(requestedMember, member)
    diagnostics.event(
        "lookup_result source=" + (if (explicitRetry) "retry" else "later")
            + " generation=" + snapshot.generation() + " requestedGeneration=" + requestedGeneration
            + " attempt=" + handle.token + " available=" + result.available()
            + " accepted=$attemptAccepted disposition=" + disposition.name.lowercase(Locale.ROOT)
            + " sameGeneration=$sameGeneration memberPresent=" + (member != null)
            + " sameIdentity=$sameIdentity suppressDisplay=$suppressDisplay"
            + " errorType=" + (result.error?.substringBefore(':')?.take(48) ?: "none"),
    )
    if (!sameGeneration) {
        debug("Discarded stale later-join result for %s after party generation changed", name)
        return
    }
    if (member == null) {
        if (displayCurrent && attemptAccepted && result.available()) {
            putCycleStats(result.stats, requestedMember)
        } else if (displayCurrent && attemptAccepted && snapshot.inParty()
            && !PartyListBackend.hasStableList()
            && lookupAttempts.markUnavailableReported(snapshot.generation(), requestedMember)
        ) {
            if (suppressDisplay) recordSuppressedInitialScanCard("unavailable")
            else showUnavailable(name, result.error)
        }
        debug("Discarded stale stats result for %s", name)
        return
    }
    if (!attemptAccepted || !identityCompatible(requestedMember, member)) {
        debug("Ignored stale later-join result for replaced member %s", name)
        return
    }
    if (!result.available()) {
        debug("Stats unavailable for later join %s: %s", name, result.error)
        val rosterTemporarilyIncomplete = snapshot.inParty() && !PartyListBackend.hasStableList()
        if ((displayCurrent || autoKickActive) && (member != null || rosterTemporarilyIncomplete)
            && lookupAttempts.markUnavailableReported(snapshot.generation(), requestedMember)
        ) {
            if (suppressDisplay) recordSuppressedInitialScanCard("unavailable")
            else showUnavailable(name, result.error)
        }
        return
    }
    val stats = result.stats!!
    // Auto Kick may still need the shared party identity enrichment after the display module was
    // disabled, but display-owned maps are only updated by a current display request.
    PartyListBackend.setUuid(stats.name(), stats.uuid())
    PartyListBackend.setClassIfUnknown(stats.name(), joinedClass)
    PartyListBackend.setClassIfUnknown(stats.name(), stats.selectedClass())
    member = findMember(PartyListBackend.snapshot(), stats.name())
    if (displayCurrent && member != null) putCycleStats(stats, member)
    debug(
        "Later-join stats loaded for %s: cata=%d, mp=%d, class=%s",
        stats.name(),
        stats.catacombsLevel(),
        stats.magicalPower(),
        member?.dungeonClass()?.displayName() ?: "unknown",
    )
    if (displayCurrent && member != null) {
        if (suppressDisplay) recordSuppressedInitialScanCard("stats")
        else showStats(floor, member, stats)
    }
    if (autoKickActive) {
        AutoKickModule.INSTANCE.onStats(floor, PartyListBackend.snapshot().generation(), stats)
        recheckRetainedAutoKickStats(floor, snapshot.generation())
    }
}

/** Re-evaluates cached member stats after a roster class becomes available, without another request. */
internal fun PartyFinderStatsModule.recheckRetainedAutoKickStats(floor: DungeonFloor?, generation: Long) {
    if (floor == null || !AutoKickModule.INSTANCE.wantsData()) return
    val snapshot = PartyListBackend.snapshot()
    if (!snapshot.inParty() || snapshot.generation() != generation) return
    for (member in snapshot.members()) {
        val attempt = lookupAttempts.get(generation, member)
        if (attempt != null && attempt.state == PartyLookupAttempts.State.SUCCESS && attempt.stats != null) {
            AutoKickModule.INSTANCE.onStats(floor, generation, attempt.stats)
        }
    }
}

internal fun PartyFinderStatsModule.wantsData(): Boolean = isEnabled() || AutoKickModule.INSTANCE.wantsData()

internal fun PartyFinderStatsModule.showPartyStatsReminder() {
    if (reminderShownForPartySession) return
    val mc = Minecraft.getInstance()
    if (mc.gui == null) return
    mc.gui.hud.getChat().addClientSystemMessage(
        Component.literal("[PF] Check party stats.").withStyle(ChatFormatting.GRAY),
    )
    reminderShownForPartySession = true
    diagnostics.event("party_stats_reminder displayed=true")
}

internal fun PartyFinderStatsModule.suppressActiveInitialScanCards() {
    suppressInitialScanCards = true
    scanPending.replaceAll { _, scan -> scan.withSuppressedDisplay(true) }
    diagnostics.event("initial_scan_card_suppression enabled=true")
}

internal fun PartyFinderStatsModule.recordSuppressedInitialScanCard(kind: String) {
    if (suppressedInitialScanCards < Int.MAX_VALUE) suppressedInitialScanCards++
    diagnostics.event("initial_scan_card_suppressed kind=$kind total=$suppressedInitialScanCards")
}

internal fun PartyFinderStatsModule.tickAutomaticDiagnostics() {
    if (!isEnabled()) return
    diagnostics.advance()
    diagnostics.statusOnChange(20L) { "${automaticDiagnosticStatus()} sampleTicks=20 heartbeatTicks=100" }
}

internal fun PartyFinderStatsModule.automaticDiagnosticStatus(): String {
    val party = PartyListBackend.snapshot()
    return "enabled=true context=" + partyFinderJoinContext() +
        " inParty=" + party.inParty() + " generation=" + party.generation() +
        " stableList=" + PartyListBackend.hasStableList() + " members=" + party.members().size +
        " floor=" + (requestedFloor?.name ?: "unknown") +
        " cycleStarted=$cycleStarted fetchRequested=$fetchRequested" +
        " initialDispatching=$initialDispatching initialScanFinished=$initialScanFinished" +
        " scanToken=$activeScanToken pending=$pendingResults deferred=" + deferredJoins.size +
        " lookupRequests=" + partyListRequestGate.requestCount(party.generation()) +
        " queuedCards=" + pendingChatCards.size + " reminderShown=$reminderShownForPartySession" +
        " suppressInitialCards=$suppressInitialScanCards suppressedCards=$suppressedInitialScanCards"
}

internal fun PartyFinderStatsModule.syncPartySession(generation: Long) {
    if (partySessionGeneration == generation) return
    partySessionGeneration = generation
    lookupAttempts.reset(generation)
    cycleStats.clear()
    cycleStatUuids.clear()
    fetchRequested = false
    cycleStarted = false
    ticksSinceRequest = 0
    cycleTargetName = null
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
    debug("Started party lookup session %d", generation)
    diagnostics.event("party_session generation=$generation")
}

internal fun PartyFinderStatsModule.clearDepartedMemberLookup(name: String) {
    AutoKickModule.INSTANCE.onMemberDeparted(name)
    val snapshot = PartyListBackend.snapshot()
    syncPartySession(snapshot.generation())
    val attemptCleared = lookupAttempts.forgetMember(snapshot.generation(), name)
    val key = name.lowercase(Locale.ROOT)
    cycleStats.remove(key)
    cycleStatUuids.remove(key)
    deferredJoins.remove(key)
    debug(
        "Observed confirmed departure for %s; cleared per-membership lookup state (attempt=%s)",
        name,
        attemptCleared,
    )
    diagnostics.event("member_departure attemptCleared=$attemptCleared")
}

internal fun PartyFinderStatsModule.requestPartyList(snapshot: PartySnapshot?): Boolean {
    if (snapshot == null || !snapshot.inParty() || PartyListBackend.hasStableList()) return false
    if (PartyListBackend.listResponsePending()) {
        diagnostics.statusOnChange(20L) { "party_list_request outcome=waiting_for_open_response generation=${snapshot.generation()}" }
        return false
    }
    val mc = Minecraft.getInstance()
    val connection = mc.player?.connection
    if (connection == null) {
        debug("Could not request a party-list bootstrap/recovery because the client connection is unavailable")
        diagnostics.event("party_list_request outcome=no_connection")
        return false
    }
    if (!partyListRequestGate.shouldRequest(snapshot.generation(), clientTick, PartyListBackend.hasStableList())) {
        return false
    }
    connection.sendCommand("p list")
    debug(
        "Requested /p list for roster bootstrap/recovery (%d request(s) this party session)",
        partyListRequestGate.requestCount(snapshot.generation()),
    )
    diagnostics.event(
        "party_list_request outcome=sent generation=" + snapshot.generation()
            + " count=" + partyListRequestGate.requestCount(snapshot.generation()),
    )
    return true
}
