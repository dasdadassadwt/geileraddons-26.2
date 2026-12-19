package geiler.addons.client.macros.failsafe

import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

/** One nearby real-player observation for [WatcherTracker]. Pure primitives so offline checks need no Minecraft classes. */
data class WatcherSample @JvmOverloads constructor(
    val id: String,
    val name: String,
    val distance: Double,
    val lookAngleDeg: Double,
    val hasLineOfSight: Boolean,
    val playerX: Double = 0.0,
    val playerY: Double = 0.0,
    val playerZ: Double = 0.0,
    val observerX: Double = 0.0,
    val observerY: Double = 0.0,
    val observerZ: Double = 0.0,
    val observerOnGround: Boolean = true,
    val observerVy: Double = 0.0,
    val heightAboveGround: Double = 0.0,
    val activeSpotKey: Long = 0L,
    val inSpawnBox: Boolean = false,
)

/**
 * Tracks nearby real players across five independent behavioral signals while keeping brief passers-by and AFK
 * bystanders silent:
 * 1. Sustained staring (with optional prolonged-stare escalation).
 * 2. Multi-spot following (2+ distinct spots >= 18 m apart within rolling window).
 * 3. Trajectory shadowing (player travels >= 25 m over >= 12 s while observer stays within 20 m).
 * 4. Sudden pop-in / unvanish (< 10 m outside spawn box & world-load grace without approaching from > 15 m).
 * 5. Hovering / floating observer (airborne, |vy| < 0.08, >= 2.5 m above ground for >= 3 s).
 *
 * All initial watcher/stalker alerts emit [FailsafeVerdict.WARN] with the dedicated anvil sound override
 * (`minecraft:block.anvil.land`) + prominent title so the user is alerted immediately without false stops.
 */
class WatcherTracker {
    private data class SpotSighting(
        val x: Double,
        val y: Double,
        val z: Double,
        val spotKey: Long,
        val seenMs: Long,
    )

    private data class ShadowState(
        val sinceMs: Long,
        var lastPlayerX: Double,
        var lastPlayerY: Double,
        var lastPlayerZ: Double,
        var cumulativeTravel: Double,
    )

    private data class SeenHistory(
        var lastSeenMs: Long,
        var lastDistance: Double,
    )

    private val stareSinceMs = HashMap<String, Long>()
    private val hoverSinceMs = HashMap<String, Long>()
    private val spotSightings = HashMap<String, ArrayList<SpotSighting>>()
    private val shadowStates = HashMap<String, ShadowState>()
    private val seenHistory = HashMap<String, SeenHistory>()
    private val lastAlertMs = HashMap<String, Long>()
    private var worldLoadedMs = 0L
    private var initialized = false

    @JvmOverloads
    fun reset(nowMs: Long = 0L) {
        stareSinceMs.clear()
        hoverSinceMs.clear()
        spotSightings.clear()
        shadowStates.clear()
        seenHistory.clear()
        lastAlertMs.clear()
        worldLoadedMs = nowMs
        initialized = false
    }

    fun sample(nowMs: Long, observers: List<WatcherSample>, config: FailsafeConfig): FailsafeEvent? {
        if (!config.enabled) {
            stareSinceMs.clear()
            hoverSinceMs.clear()
            shadowStates.clear()
            return null
        }

        val anyEnabled = config.watcherAlert || config.stalkerAlert || config.shadowingAlert ||
            config.popInAlert || config.hoverWatcherAlert
        if (!anyEnabled) {
            stareSinceMs.clear()
            hoverSinceMs.clear()
            shadowStates.clear()
            return null
        }

        val firstScan = !initialized
        initialized = true

        val stillWatching = HashSet<String>()
        val stillHovering = HashSet<String>()
        val stillShadowing = HashSet<String>()
        val needStareMs = (config.watcherSeconds * 1000.0).toLong().coerceAtLeast(500L)
        val stopStareMs = if (config.watcherStopSeconds > 0.0) (config.watcherStopSeconds * 1000.0).toLong() else 0L
        val cooldownMs = (config.watcherCooldownSeconds * 1000.0).toLong().coerceAtLeast(1_000L)
        val stalkerWindowMs = (config.stalkerWindowSeconds * 1000.0).toLong().coerceAtLeast(15_000L)
        val inWorldLoadGrace = worldLoadedMs > 0L && nowMs - worldLoadedMs < WORLD_LOAD_GRACE_MS
        val sound = if (config.watcherAnvilAlert) FailsafeConfig.WATCHER_ANVIL_SOUND else null

        var fired: FailsafeEvent? = null

        fun consider(candidate: FailsafeEvent) {
            val prev = fired
            if (prev == null || severityRank(candidate.verdict) > severityRank(prev.verdict)) {
                fired = candidate
            }
        }

        for (obs in observers) {
            // 4. Sudden pop-in / unvanish check (evaluated before updating seenHistory).
            val prevSeen = seenHistory[obs.id]
            if (config.popInAlert && !firstScan && !inWorldLoadGrace && !obs.inSpawnBox && obs.distance < POP_IN_RADIUS) {
                val sudden = prevSeen == null ||
                    prevSeen.lastDistance > POP_IN_APPROACH_RADIUS ||
                    (nowMs - prevSeen.lastSeenMs) >= POP_IN_ABSENT_MS
                if (sudden && cooldownReady(obs.id, "pop_in", nowMs, cooldownMs)) {
                    markAlert(obs.id, "pop_in", nowMs)
                    consider(
                        FailsafeEvent(
                            FailsafeVerdict.WARN,
                            "player_pop_in",
                            String.format(
                                Locale.ROOT,
                                "%s suddenly appeared %.1f m away",
                                obs.name, obs.distance,
                            ),
                            sound,
                        ),
                    )
                }
            }
            if (prevSeen == null) {
                seenHistory[obs.id] = SeenHistory(nowMs, obs.distance)
            } else {
                prevSeen.lastSeenMs = nowMs
                prevSeen.lastDistance = obs.distance
            }

            // 1. Sustained stare (with optional prolonged-stare escalation).
            if (config.watcherAlert) {
                val staring = obs.distance <= config.watcherRadius &&
                    obs.hasLineOfSight &&
                    obs.lookAngleDeg <= config.watcherConeDegrees
                if (staring) {
                    stillWatching.add(obs.id)
                    val since = stareSinceMs.getOrPut(obs.id) { nowMs }
                    val elapsed = nowMs - since
                    if (stopStareMs > 0L && elapsed >= stopStareMs) {
                        val escalated = if (config.stalkerEscalation == "LOBBY_HOP") {
                            FailsafeVerdict.LOBBY_HOP
                        } else {
                            FailsafeVerdict.STOP
                        }
                        if (cooldownReady(obs.id, "stare_escalate", nowMs, cooldownMs)) {
                            markAlert(obs.id, "stare_escalate", nowMs)
                            consider(
                                FailsafeEvent(
                                    escalated,
                                    "player_watching_prolonged",
                                    String.format(
                                        Locale.ROOT,
                                        "%s stared continuously for %.1f s (%.1f m away)",
                                        obs.name, elapsed / 1000.0, obs.distance,
                                    ),
                                    sound,
                                ),
                            )
                        }
                    } else if (elapsed >= needStareMs && cooldownReady(obs.id, "stare", nowMs, cooldownMs)) {
                        markAlert(obs.id, "stare", nowMs)
                        consider(
                            FailsafeEvent(
                                FailsafeVerdict.WARN,
                                "player_watching",
                                String.format(
                                    Locale.ROOT,
                                    "%s has been watching you for %.1f s (%.1f m away)",
                                    obs.name, elapsed / 1000.0, obs.distance,
                                ),
                                sound,
                            ),
                        )
                    }
                }
            }

            // 2. Multi-spot follower / stalker (2+ distinct spots >= 18 m apart in rolling window).
            val hasCoords = obs.playerX != 0.0 || obs.playerY != 0.0 || obs.playerZ != 0.0 || obs.activeSpotKey != 0L
            if (config.stalkerAlert && hasCoords && obs.distance <= config.stalkerRadius) {
                val list = spotSightings.getOrPut(obs.id) { ArrayList(4) }
                list.removeAll { nowMs - it.seenMs > stalkerWindowMs }
                val distinctFromAll = list.all { s ->
                    val farEnough = dist3(obs.playerX, obs.playerY, obs.playerZ, s.x, s.y, s.z) >= STALKER_MIN_SPOT_SEPARATION
                    farEnough
                }
                if (distinctFromAll) {
                    list.add(SpotSighting(obs.playerX, obs.playerY, obs.playerZ, obs.activeSpotKey, nowMs))
                }
                val spots = list.size
                if (spots >= config.stalkerSpotsToEscalate) {
                    val verdict = escalationVerdict(config)
                    if (cooldownReady(obs.id, "stalker_escalate", nowMs, cooldownMs)) {
                        markAlert(obs.id, "stalker_escalate", nowMs)
                        markAlert(obs.id, "stalker_warn", nowMs)
                        consider(
                            FailsafeEvent(
                                verdict,
                                "player_stalking",
                                String.format(
                                    Locale.ROOT,
                                    "%s followed you across %d spots (%.1f m away)",
                                    obs.name, spots, obs.distance,
                                ),
                                sound,
                            ),
                        )
                    }
                } else if (spots >= config.stalkerSpotsToWarn && cooldownReady(obs.id, "stalker_warn", nowMs, cooldownMs)) {
                    markAlert(obs.id, "stalker_warn", nowMs)
                    consider(
                        FailsafeEvent(
                            FailsafeVerdict.WARN,
                            "player_following",
                            String.format(
                                Locale.ROOT,
                                "%s followed you across %d spots (%.1f m away)",
                                obs.name, spots, obs.distance,
                            ),
                            sound,
                        ),
                    )
                }
            }

            // 3. Trajectory shadowing (player travels >= 25 m over >= 12 s while observer stays within 20 m).
            if (config.shadowingAlert && hasCoords && obs.distance <= SHADOW_RADIUS) {
                stillShadowing.add(obs.id)
                val state = shadowStates[obs.id]
                if (state == null) {
                    shadowStates[obs.id] = ShadowState(nowMs, obs.playerX, obs.playerY, obs.playerZ, 0.0)
                } else {
                    val step = dist3(obs.playerX, obs.playerY, obs.playerZ, state.lastPlayerX, state.lastPlayerY, state.lastPlayerZ)
                    state.cumulativeTravel += step
                    state.lastPlayerX = obs.playerX
                    state.lastPlayerY = obs.playerY
                    state.lastPlayerZ = obs.playerZ
                    val elapsed = nowMs - state.sinceMs
                    if (elapsed >= SHADOW_MIN_MS && state.cumulativeTravel >= SHADOW_MIN_TRAVEL_BLOCKS &&
                        cooldownReady(obs.id, "shadow", nowMs, cooldownMs)
                    ) {
                        markAlert(obs.id, "shadow", nowMs)
                        consider(
                            FailsafeEvent(
                                FailsafeVerdict.WARN,
                                "player_shadowing",
                                String.format(
                                    Locale.ROOT,
                                    "%s shadowed you for %.1f m over %.1f s (%.1f m away)",
                                    obs.name, state.cumulativeTravel, elapsed / 1000.0, obs.distance,
                                ),
                                sound,
                            ),
                        )
                    }
                }
            }

            // 5. Hovering / floating observer (off-ground, near-zero vertical velocity, >= 2.5 m above ground for >= 3 s).
            if (config.hoverWatcherAlert) {
                val hovering = obs.distance <= config.watcherRadius &&
                    !obs.observerOnGround &&
                    abs(obs.observerVy) < HOVER_MAX_VY &&
                    obs.heightAboveGround >= HOVER_MIN_HEIGHT
                if (hovering) {
                    stillHovering.add(obs.id)
                    val since = hoverSinceMs.getOrPut(obs.id) { nowMs }
                    val elapsed = nowMs - since
                    if (elapsed >= HOVER_MIN_MS && cooldownReady(obs.id, "hover", nowMs, cooldownMs)) {
                        markAlert(obs.id, "hover", nowMs)
                        consider(
                            FailsafeEvent(
                                FailsafeVerdict.WARN,
                                "hovering_observer",
                                String.format(
                                    Locale.ROOT,
                                    "%s hovering %.1f m above ground for %.1f s (%.1f m away)",
                                    obs.name, obs.heightAboveGround, elapsed / 1000.0, obs.distance,
                                ),
                                sound,
                            ),
                        )
                    }
                }
            }
        }

        stareSinceMs.keys.retainAll(stillWatching)
        hoverSinceMs.keys.retainAll(stillHovering)
        shadowStates.keys.retainAll(stillShadowing)
        seenHistory.entries.removeAll { (_, h) -> nowMs - h.lastSeenMs > SEEN_HISTORY_TTL_MS }
        spotSightings.entries.removeAll { (_, list) ->
            list.removeAll { nowMs - it.seenMs > stalkerWindowMs }
            list.isEmpty()
        }
        return fired
    }

    private fun cooldownReady(playerId: String, category: String, nowMs: Long, cooldownMs: Long): Boolean {
        val last = lastAlertMs["$playerId:$category"] ?: return true
        return nowMs - last >= cooldownMs
    }

    private fun markAlert(playerId: String, category: String, nowMs: Long) {
        lastAlertMs["$playerId:$category"] = nowMs
    }

    private fun escalationVerdict(config: FailsafeConfig): FailsafeVerdict =
        when (config.stalkerEscalation.trim().uppercase(Locale.ROOT)) {
            "LOBBY_HOP", "LOBBY HOP", "HOP" -> FailsafeVerdict.LOBBY_HOP
            "STOP" -> FailsafeVerdict.STOP
            else -> FailsafeVerdict.WARN
        }

    private fun severityRank(v: FailsafeVerdict): Int = when (v) {
        FailsafeVerdict.NONE -> 0
        FailsafeVerdict.PAUSE -> 1
        FailsafeVerdict.WARN -> 2
        FailsafeVerdict.LOBBY_HOP -> 3
        FailsafeVerdict.STOP -> 4
    }

    private fun dist3(x1: Double, y1: Double, z1: Double, x2: Double, y2: Double, z2: Double): Double {
        val dx = x1 - x2
        val dy = y1 - y2
        val dz = z1 - z2
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    companion object {
        const val STALKER_MIN_SPOT_SEPARATION = 18.0
        const val SHADOW_RADIUS = 20.0
        const val SHADOW_MIN_TRAVEL_BLOCKS = 25.0
        const val SHADOW_MIN_MS = 12_000L
        const val POP_IN_RADIUS = 10.0
        const val POP_IN_APPROACH_RADIUS = 15.0
        const val POP_IN_ABSENT_MS = 4_000L
        const val WORLD_LOAD_GRACE_MS = 5_000L
        const val HOVER_MAX_VY = 0.08
        const val HOVER_MIN_HEIGHT = 2.5
        const val HOVER_MIN_MS = 3_000L
        private const val SEEN_HISTORY_TTL_MS = 120_000L
    }
}
