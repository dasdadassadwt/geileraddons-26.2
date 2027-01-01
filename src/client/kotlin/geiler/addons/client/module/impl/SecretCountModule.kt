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
    private val EXTRA_STATS_SECRETS = Regex("""^\s*Secrets Found:\s*(\d+)\s*$""")

    /** [secrets] is null when the start or the end total could not be read. */
    data class Row(val name: String, val dungeonClass: String, val secrets: Long?)

    /** Parses the exact local player count from Hypixel's Extra Stats chat line, or null. */
    @JvmStatic
    fun parseExtraStatsSecrets(line: String): Long? =
        EXTRA_STATS_SECRETS.matchEntire(line)?.groupValues?.get(1)?.toLongOrNull()

    /** Most secrets first, unknown last; [party] maps name to class. [exactOverrides] wins over API diffs (e.g. local Extra Stats). */
    @JvmStatic
    @JvmOverloads
    fun rows(
        party: Map<String, String>,
        before: Map<String, Long>,
        after: Map<String, Long>,
        exactOverrides: Map<String, Long> = emptyMap(),
    ): List<Row> =
        party.map { (name, dungeonClass) ->
            val exact = exactOverrides[name]
            val delta = if (exact != null) {
                exact
            } else {
                val start = before[name]
                val end = after[name]
                if (start == null || end == null) null else maxOf(0L, end - start)
            }
            Row(name, dungeonClass, delta)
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
 * Hypixel shows no per-player count for teammates, so lifetime totals are read in parallel right as the run starts
 * and again after Extra Stats; the local player uses the exact Extra Stats count when available.
 */
class SecretCountModule internal constructor() : Module(
    "Secret Count",
    "Shows how many secrets each party member found when a run ends.",
    Category.F7,
    false,
) {
    private class Run(val party: Map<String, String>) {
        var before: Map<String, Long> = emptyMap()
        val exactOverrides = HashMap<String, Long>()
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
            // Capture the baseline quickly before teammates grab early secrets.
            startTicks = START_DELAY_TICKS
        } else if (line == SecretCountRules.RUN_END && DungeonContextTracker.inDungeon()) {
            finished = run
            run = null
            if (finished == null) {
                diagnostics.event("END baseline=missing")
                ChatNotice.send("Secret Count: no starting count for this run.")
            } else {
                // Give Hypixel a moment to flush the final secrets to the API.
                reportTicks = REPORT_DELAY_TICKS
            }
        } else {
            val extra = SecretCountRules.parseExtraStatsSecrets(line)
            if (extra != null) {
                val localName = net.minecraft.client.Minecraft.getInstance().player?.gameProfile?.name
                val target = finished ?: run
                if (localName != null && target != null) {
                    val matched = target.party.keys.firstOrNull { it.equals(localName, ignoreCase = true) }
                    if (matched != null) target.exactOverrides[matched] = extra
                }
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
            val rows = SecretCountRules.rows(ended.party, ended.before, after, ended.exactOverrides)
            diagnostics.event("REPORT known=${rows.count { it.secrets != null }}/${rows.size} exact=${ended.exactOverrides.size}")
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
        private const val START_DELAY_TICKS = 15
        private const val REPORT_DELAY_TICKS = 60

        @JvmField
        val INSTANCE = SecretCountModule()
    }
}
