package geiler.addons.client.module.impl

import geiler.addons.client.dungeon.DungeonContextTracker
import geiler.addons.client.dungeon.DungeonStatsService
import geiler.addons.client.dungeon.helpers.DungeonPlayerRoster
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.utility.ChatNotice
import geiler.addons.client.utility.PlayerAlerts
import net.minecraft.network.chat.Component

/** A run's secrets per member: how far each lifetime total moved between its start and its end. */
internal object SecretCountRules {
    const val RUN_START = "[NPC] Mort: Good luck."
    const val RUN_END = "> EXTRA STATS <"

    /** [secrets] is null when the start or the end total could not be read. */
    data class Row(val name: String, val dungeonClass: String, val secrets: Long?)

    /** Most secrets first, unknown last; [party] maps name to class. */
    @JvmStatic
    fun rows(party: Map<String, String>, before: Map<String, Long>, after: Map<String, Long>): List<Row> =
        party.map { (name, dungeonClass) ->
            val start = before[name]
            val end = after[name]
            Row(name, dungeonClass, if (start == null || end == null) null else maxOf(0L, end - start))
        }.sortedByDescending { it.secrets ?: -1L }

    @JvmStatic
    fun amount(secrets: Long?): String = when (secrets) {
        null -> "unknown"
        1L -> "1 secret"
        else -> "$secrets secrets"
    }
}

/**
 * Prints each party member's secrets when a run ends, names in the Spirit Leap Menu class colors.
 * Hypixel shows no per-player count, so the lifetime total is read at the start and again at the end.
 */
class SecretCountModule internal constructor() : Module(
    "Secret Count",
    "Shows how many secrets each party member found when a run ends.",
    Category.F7,
    false,
) {
    private class Run(val party: Map<String, String>) {
        var before: Map<String, Long> = emptyMap()
    }

    private var run: Run? = null
    private var finished: Run? = null
    private var startTicks = 0
    private var reportTicks = 0
    private val diagnostics = moduleDiagnostics(Category.F7)

    override fun onEnable() {
        diagnostics.enable("startDelayTicks=$START_DELAY_TICKS reportDelayTicks=$REPORT_DELAY_TICKS")
    }

    override fun onDisable() {
        diagnostics.disable()
        clear()
    }

    /** A finished run still reports after leaving the dungeon, so [finished] survives a world change. */
    override fun onWorldChanged() {
        run = null
        startTicks = 0
    }

    override fun onDisconnect() = clear()

    private fun clear() {
        run = null
        finished = null
        startTicks = 0
        reportTicks = 0
    }

    fun onChatMessage(line: String) {
        if (!isEnabled()) return
        if (line == SecretCountRules.RUN_START) {
            // The tab list fills in the classes shortly after the run begins.
            startTicks = START_DELAY_TICKS
        } else if (line == SecretCountRules.RUN_END && DungeonContextTracker.inDungeon()) {
            finished = run
            run = null
            if (finished == null) {
                diagnostics.event("END baseline=missing")
                ChatNotice.send("Secret Count: no starting count for this run.")
            } else {
                // Hypixel needs a moment to add the last secrets to the totals.
                reportTicks = REPORT_DELAY_TICKS
            }
        }
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        if (startTicks > 0 && --startTicks == 0) start()
        if (reportTicks > 0 && --reportTicks == 0) report()
    }

    private fun start() {
        val party = DungeonPlayerRoster.snapshot().associate { it.name() to it.dungeonClass() }
        diagnostics.event("START players=${party.size}")
        if (party.isEmpty()) return
        val started = Run(party)
        run = started
        DungeonStatsService.fetchSecretTotals(party.keys.toList()) { totals ->
            started.before = totals
            diagnostics.event("BASELINE known=${totals.size}/${party.size}")
        }
    }

    private fun report() {
        val ended = finished ?: return
        finished = null
        DungeonStatsService.fetchSecretTotals(ended.party.keys.toList()) { after ->
            if (!isEnabled()) return@fetchSecretTotals
            val rows = SecretCountRules.rows(ended.party, ended.before, after)
            diagnostics.event("REPORT known=${rows.count { it.secrets != null }}/${rows.size}")
            ChatNotice.send("Secrets this run:")
            for (row in rows) {
                val color = SpiritLeapMenuModule.classColorArgb(row.dungeonClass) and 0xFFFFFF
                PlayerAlerts.chat(
                    Component.literal(row.name).withColor(color)
                        .append(Component.literal(": ${SecretCountRules.amount(row.secrets)}").withColor(0xFFFFFF)),
                )
            }
        }
    }

    companion object {
        private const val START_DELAY_TICKS = 40
        private const val REPORT_DELAY_TICKS = 40

        @JvmField
        val INSTANCE = SecretCountModule()
    }
}
