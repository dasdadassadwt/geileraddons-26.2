package geiler.addons.client.macros.tiki

import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.location.TorrhusPresence
import geiler.addons.client.scoreboard.ScoreboardSnapshotCapture
import geiler.addons.client.tree.ChatText
import geiler.addons.client.utility.PlayerAlerts
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.util.Util
import java.util.Locale
import java.util.concurrent.ThreadLocalRandom

/**
 * Pure lobby-hop rules: island warp commands, `/warp torrhus` return target, scoreboard server ID extraction
 * (e.g. `12/06/26 m14DB` -> `m14DB`), and same-lobby comparison.
 */
object TikiLobbyHopperRules {
    @JvmField
    val TORRHUS_WARP_TARGET = "torrhus"

    const val MIN_RETURN_WARP_WAIT_MS = 4_000

    /** Enforces at least [MIN_RETURN_WARP_WAIT_MS] wait before sending `/warp torrhus`, even with older saved configs. */
    @JvmStatic
    fun effectiveReturnWaitBounds(minMs: Int, maxMs: Int): IntArray {
        val lo = maxOf(MIN_RETURN_WARP_WAIT_MS, minMs)
        val hi = maxOf(lo, maxMs)
        return intArrayOf(lo, hi)
    }

    /** Extra pause on some hops: a person looks away now and then. [roll] and [size] are drawn from 0..1. */
    @JvmStatic
    fun pauseTailMs(roll: Double, size: Double): Long = if (roll < 0.12) (1_500.0 + size * 6_500.0).toLong() else 0L

    enum class IslandOption(val id: String, val label: String, val command: String) {
        HUB("HUB", "Hub (/hub)", "hub"),
        PRIVATE_ISLAND("PRIVATE_ISLAND", "Private Island (/warp home)", "warp home"),
        GARDEN("GARDEN", "Garden (/warp garden)", "warp garden"),
        PARK("PARK", "Park (/warp park)", "warp park"),
        GALATEA("GALATEA", "Galatea (/warp galatea)", "warp galatea"),
        DUNGEON_HUB("DUNGEON_HUB", "Dungeon Hub (/warp dhub)", "warp dhub"),
        CRIMSON_ISLE("CRIMSON_ISLE", "Crimson Isle (/warp isle)", "warp isle"),
        THE_END("THE_END", "The End (/warp end)", "warp end"),
        CUSTOM("CUSTOM", "Custom Command", ""),
    }

    private val SERVER_ID_PATTERN = Regex("""\b((?:mini|mega|[mM])[0-9]{1,3}[A-Za-z]{1,3})\b""")
    private val MINI_PREFIX = Regex("""^mini(?=\d)""", RegexOption.IGNORE_CASE)
    private val MEGA_PREFIX = Regex("""^mega(?=\d)""", RegexOption.IGNORE_CASE)

    /** Returns the slashless command to send via [PlayerAlerts.command] for the selected intermediate island. */
    @JvmStatic
    fun warpCommand(islandChoice: String?, customCmd: String?): String {
        val key = islandChoice?.trim()?.uppercase(Locale.ROOT).orEmpty()
        if (key == IslandOption.CUSTOM.id) {
            val cleaned = customCmd.orEmpty().trim().removePrefix("/").trim()
            return cleaned.ifEmpty { IslandOption.HUB.command }
        }
        return IslandOption.entries.firstOrNull { it.id == key }?.command ?: IslandOption.HUB.command
    }

    /** Extracts a Hypixel SkyBlock server token such as `m14DB` or `mini14DB` from sidebar rows. */
    @JvmStatic
    fun extractScoreboardServerId(rows: List<String>): String {
        for (raw in rows) {
            val plain = ChatText.plain(raw)
            val match = SERVER_ID_PATTERN.find(plain) ?: continue
            return match.groupValues[1]
        }
        return ""
    }

    /** True when both IDs are present and denote the same SkyBlock lobby instance (`mini14DB` == `m14DB`). */
    @JvmStatic
    fun isSameLobby(previous: String?, current: String?): Boolean {
        val a = normalizeId(previous)
        val b = normalizeId(current)
        return a.isNotEmpty() && b.isNotEmpty() && a == b
    }

    private fun normalizeId(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        val collapsed = when {
            MINI_PREFIX.containsMatchIn(trimmed) -> MINI_PREFIX.replace(trimmed, "m")
            MEGA_PREFIX.containsMatchIn(trimmed) -> MEGA_PREFIX.replace(trimmed, "M")
            else -> trimmed
        }
        return collapsed.lowercase(Locale.ROOT)
    }
}

/**
 * Client-thread lobby-hop state machine:
 * 1. Captures the current Torrhus server ID.
 * 2. Warps to the configured intermediate island (default `/hub`).
 * 3. Waits for island leave + a humanized pause (`waitBetweenMinMs..waitBetweenMaxMs`).
 * 4. Sends `/warp torrhus` and waits for Torrhus Canyon arrival + chunk/scoreboard settle.
 * 5. Compares server IDs; if Hypixel put us back into the same lobby, backs off and retries up to [Params.maxAttempts].
 */
class TikiLobbyHopper(private val log: (String) -> Unit) {
    enum class Phase {
        IDLE,
        SEND_ESCAPE,
        WAIT_LEAVE_TORRHUS,
        WAIT_BETWEEN_WARPS,
        SEND_TORRHUS,
        WAIT_ARRIVE_TORRHUS,
        SETTLE_CHUNKS,
    }

    enum class Status {
        RUNNING,
        ARRIVED_NEW_LOBBY,
        FAILED,
    }

    data class Params(
        val islandChoice: String,
        val customCommand: String,
        val waitBetweenMinMs: Int,
        val waitBetweenMaxMs: Int,
        val maxAttempts: Int = 5,
    )

    private var phase = Phase.IDLE
    private var previousServerId = ""
    private var levelBeforeWarp: ClientLevel? = null
    private var phaseSinceMs = 0L
    private var waitUntilMs = 0L
    private var attempts = 0
    private var refusals = 0
    private var reason = ""

    fun isActive(): Boolean = phase != Phase.IDLE

    fun phaseLabel(): String = when (phase) {
        Phase.IDLE -> "Idle"
        Phase.SEND_ESCAPE, Phase.WAIT_LEAVE_TORRHUS -> "Warping out ($attempts)"
        Phase.WAIT_BETWEEN_WARPS -> "Lobby hop pause ($attempts)"
        Phase.SEND_TORRHUS, Phase.WAIT_ARRIVE_TORRHUS -> "Warping to Torrhus ($attempts)"
        Phase.SETTLE_CHUNKS -> "Loading Torrhus ($attempts)"
    }

    fun start(client: Minecraft, why: String) {
        previousServerId = readServerId(client)
        levelBeforeWarp = client.level
        attempts = 0
        reason = why
        phase = Phase.SEND_ESCAPE
        phaseSinceMs = Util.getMillis()
        waitUntilMs = 0L
        log("lobby hop start reason='$why' prevServer='$previousServerId'")
    }

    /** A refused /warp is sent again after a short pause instead of after the whole warp timeout. */
    fun onChatMessage(plain: String) {
        if (phase != Phase.WAIT_LEAVE_TORRHUS && phase != Phase.WAIT_ARRIVE_TORRHUS) return
        if (refusals >= MAX_REFUSALS || !TikiGuardRules.isWarpRefusal(plain)) return
        refusals++
        val now = Util.getMillis()
        val delay = ThreadLocalRandom.current().nextLong(2_200L, 4_800L)
        waitUntilMs = now + delay
        phaseSinceMs = now
        if (phase == Phase.WAIT_LEAVE_TORRHUS) {
            attempts--
            phase = Phase.SEND_ESCAPE
        } else {
            phase = Phase.SEND_TORRHUS
        }
        log("lobby hop warp refused #$refusals; again in ${delay}ms")
    }

    fun clear() {
        phase = Phase.IDLE
        refusals = 0
        levelBeforeWarp = null
        attempts = 0
    }

    fun tick(client: Minecraft, params: Params): Status {
        if (phase == Phase.IDLE) return Status.FAILED
        val now = Util.getMillis()

        when (phase) {
            Phase.SEND_ESCAPE -> {
                if (now < waitUntilMs) return Status.RUNNING
                attempts++
                if (attempts > params.maxAttempts.coerceAtLeast(1)) {
                    log("lobby hop exhausted attempts=${attempts - 1}")
                    clear()
                    return Status.FAILED
                }
                val cmd = TikiLobbyHopperRules.warpCommand(params.islandChoice, params.customCommand)
                levelBeforeWarp = client.level
                PlayerAlerts.command(cmd)
                log("lobby hop attempt=$attempts sent='/$cmd'")
                phase = Phase.WAIT_LEAVE_TORRHUS
                phaseSinceMs = now
            }

            Phase.WAIT_LEAVE_TORRHUS -> {
                val left = !TorrhusPresence.isPresent() || (client.level != null && client.level !== levelBeforeWarp)
                if (left && client.player != null) {
                    val backoff = (attempts - 1) * ThreadLocalRandom.current().nextLong(1_000L, 2_600L)
                    val delay = drawRange(params.waitBetweenMinMs, params.waitBetweenMaxMs) + backoff +
                        TikiLobbyHopperRules.pauseTailMs(ThreadLocalRandom.current().nextDouble(), ThreadLocalRandom.current().nextDouble())
                    waitUntilMs = now + delay
                    phase = Phase.WAIT_BETWEEN_WARPS
                    phaseSinceMs = now
                    log("lobby hop left Torrhus; waiting ${delay}ms before /warp ${TikiLobbyHopperRules.TORRHUS_WARP_TARGET}")
                } else if (now - phaseSinceMs > WARP_TIMEOUT_MS) {
                    log("lobby hop timeout waiting to leave Torrhus; retrying")
                    phase = Phase.SEND_ESCAPE
                    phaseSinceMs = now
                }
            }

            Phase.WAIT_BETWEEN_WARPS -> {
                if (now >= waitUntilMs) {
                    phase = Phase.SEND_TORRHUS
                    phaseSinceMs = now
                }
            }

            Phase.SEND_TORRHUS -> {
                if (now < waitUntilMs) return Status.RUNNING
                levelBeforeWarp = client.level
                val cmd = "warp ${TikiLobbyHopperRules.TORRHUS_WARP_TARGET}"
                PlayerAlerts.command(cmd)
                log("lobby hop sent='/$cmd'")
                phase = Phase.WAIT_ARRIVE_TORRHUS
                phaseSinceMs = now
            }

            Phase.WAIT_ARRIVE_TORRHUS -> {
                if (TorrhusPresence.isPresent() && client.player != null && client.level != null) {
                    waitUntilMs = now + ThreadLocalRandom.current().nextLong(SETTLE_MIN_MS, SETTLE_MAX_MS)
                    phase = Phase.SETTLE_CHUNKS
                    phaseSinceMs = now
                    log("lobby hop arrived at Torrhus; settling chunks")
                } else if (now - phaseSinceMs > WARP_TIMEOUT_MS) {
                    log("lobby hop timeout waiting for Torrhus arrival; retrying")
                    phase = Phase.SEND_ESCAPE
                    phaseSinceMs = now
                }
            }

            Phase.SETTLE_CHUNKS -> {
                if (now < waitUntilMs) return Status.RUNNING
                val currentServerId = readServerId(client)
                // The sidebar can load late; without an ID the old lobby would pass for a new one.
                if (currentServerId.isBlank() && previousServerId.isNotBlank() && now - phaseSinceMs < SERVER_ID_WAIT_MS) {
                    return Status.RUNNING
                }
                if (TikiLobbyHopperRules.isSameLobby(previousServerId, currentServerId)) {
                    log("lobby hop landed in same lobby '$currentServerId'; retrying with backoff")
                    phase = Phase.SEND_ESCAPE
                    phaseSinceMs = now
                    return Status.RUNNING
                }
                log("lobby hop complete prev='$previousServerId' now='$currentServerId' attempts=$attempts")
                clear()
                return Status.ARRIVED_NEW_LOBBY
            }

            Phase.IDLE -> return Status.FAILED
        }
        return Status.RUNNING
    }

    private fun readServerId(client: Minecraft): String {
        val api = HypixelModApi.serverName()
        if (api.isNotBlank()) return api
        val scoreboard = client.level?.scoreboard ?: return ""
        return TikiLobbyHopperRules.extractScoreboardServerId(ScoreboardSnapshotCapture.sidebarRows(scoreboard))
    }

    private fun drawRange(low: Int, high: Int): Long {
        val bounds = TikiLobbyHopperRules.effectiveReturnWaitBounds(low, high)
        val lo = bounds[0]
        val hi = bounds[1]
        return lo.toLong() + (ThreadLocalRandom.current().nextDouble() * (hi - lo)).toLong()
    }

    companion object {
        private const val WARP_TIMEOUT_MS = 15_000L
        private const val SETTLE_MIN_MS = 1_100L
        private const val SETTLE_MAX_MS = 2_700L
        private const val SERVER_ID_WAIT_MS = 6_000L
        private const val MAX_REFUSALS = 8
    }
}
