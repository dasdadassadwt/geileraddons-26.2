package geiler.addons.client.slayer

import geiler.addons.client.macros.record.RecordLines
import geiler.addons.client.tree.ChatText
import java.util.Locale

/**
 * What the Wolf Slayer Recorder writes, with no Minecraft dependency so it is checked offline: which sidebar counts as a
 * Sven Packmaster quest, and the JSON line for one sample of the mobs around the player.
 */
object WolfFightRecorderRules {
    /** One entity near the player, as the module read it from the client. `hp`/`maxHp` are NaN when it has no health. */
    class Mob(
        @JvmField val id: Int,
        @JvmField val type: String,
        @JvmField val name: String,
        @JvmField val dist: Double,
        @JvmField val x: Double,
        @JvmField val y: Double,
        @JvmField val z: Double,
        @JvmField val yaw: Float,
        @JvmField val pitch: Float,
        @JvmField val vx: Double,
        @JvmField val vy: Double,
        @JvmField val vz: Double,
        @JvmField val hp: Float,
        @JvmField val maxHp: Float,
        /** Short flags: invisible, glow, fire, crouch, sprint, ground, baby ... */
        @JvmField val flags: String,
        /** Non-default synched entity data, `index=value` pairs: the state the client was told about. */
        @JvmField val data: String,
        /** Worn and held items, `slot=item` pairs. */
        @JvmField val gear: String,
        @JvmField val vehicle: Int,
        /** Passenger entity ids, comma separated. */
        @JvmField val passengers: String,
    )

    @JvmStatic
    fun isWolfQuest(sidebar: String?): Boolean =
        sidebar != null && ChatText.stripForMatch(sidebar).lowercase(Locale.ROOT).contains("sven packmaster")

    /** One `s` line: the nearest [maxMobs] mobs, nearest first, and how many more were left out. */
    @JvmStatic
    fun sampleLine(t: Long, tick: Long, mobs: List<Mob>, maxMobs: Int): String {
        val sorted = mobs.sortedBy { it.dist }
        val shown = sorted.take(maxMobs)
        val sb = StringBuilder(96 + shown.size * 320)
        sb.append("{\"k\":\"s\",\"t\":").append(t).append(",\"tick\":").append(tick)
            .append(",\"dropped\":").append(sorted.size - shown.size).append(",\"mobs\":[")
        for ((i, m) in shown.withIndex()) {
            if (i > 0) sb.append(',')
            sb.append("{\"id\":").append(m.id)
                .append(",\"type\":").append(RecordLines.quote(m.type))
                .append(",\"name\":").append(RecordLines.quote(m.name))
                .append(String.format(Locale.ROOT, ",\"dist\":%.2f,\"x\":%.3f,\"y\":%.3f,\"z\":%.3f", m.dist, m.x, m.y, m.z))
                .append(String.format(Locale.ROOT, ",\"yaw\":%.1f,\"pitch\":%.1f", m.yaw, m.pitch))
                .append(String.format(Locale.ROOT, ",\"v\":[%.3f,%.3f,%.3f]", m.vx, m.vy, m.vz))
                .append(",\"hp\":").append(number(m.hp)).append(",\"maxHp\":").append(number(m.maxHp))
                .append(",\"flags\":").append(RecordLines.quote(m.flags))
                .append(",\"data\":").append(RecordLines.quote(m.data))
                .append(",\"gear\":").append(RecordLines.quote(m.gear))
                .append(",\"vehicle\":").append(m.vehicle)
                .append(",\"pass\":").append(RecordLines.quote(m.passengers))
                .append('}')
        }
        return sb.append("]}").toString()
    }

    private fun number(value: Float): String = if (value.isNaN() || value.isInfinite()) "null" else value.toString()
}
