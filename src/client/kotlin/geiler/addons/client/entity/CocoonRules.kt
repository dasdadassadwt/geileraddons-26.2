package geiler.addons.client.entity

import geiler.addons.client.slayer.SlayerHudText
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Rules of Cocoon Alert: the chat lines, which mob a new cocoon holds and its hatch countdown. Behavior follows SkyHanni's
 * cocoon features (LGPL-2.1); the code is local. No Minecraft types, so it is covered by offline checks.
 */
object CocoonRules {
    /** Texture of the larva heads a cocoon is built from. */
    const val SKULL_HASH = "4ceb0ed8fc2272b3d3d820676d52a38e7b2e8da8c687a233e0dabaa16c0e96df"

    /** Average time from a cocoon appearing to its mob hatching. */
    const val HATCH_MS = 6_400L

    /** A cocoon's label is drawn once the cocoon was in plain sight within this many blocks. */
    const val SIGHT_DISTANCE = 32.0

    private const val KEEP_MS = 8_000L
    private const val LABEL_MEMORY_MS = 1_000L
    private const val GROUP_DISTANCE_SQ = 0.5
    private const val MOB_DISTANCE_SQ = 4.0
    private const val LABEL_HEIGHT = 5.0
    private const val MAX_IDS = 1024
    private const val JAWBUS = "Lord Jawbus"
    private const val JAWBUS_MIN_HEALTH = 10_000_000L

    private val CAUGHT = Regex("""CAUGHT! You cocooned an? ([\w ]+)!""")
    private val LEVEL = Regex("""^.*?\[Lv\d+]\s*""")
    private val HEALTH = Regex("""\s*[\d.,]+[kKmMbB]?(?:/[\d.,]+[kKmMbB]?)?❤.*$""")

    /** The mob a clean chat line says you cocooned, or null. */
    @JvmStatic
    fun cocoonedMob(clean: String): String? = CAUGHT.matchEntire(clean.trim())?.groupValues?.get(1)

    @JvmStatic
    fun isSlayerBoss(clean: String): Boolean = clean.trim() == "YOU COCOONED YOUR SLAYER BOSS"

    /** The mob name in a tag like `[Lv600] Lord Jawbus 100M/100M❤`; null for text without health. */
    @JvmStatic
    fun mobName(label: String): String? {
        if (!HEALTH.containsMatchIn(label)) return null
        return label.replace(LEVEL, "").replace(HEALTH, "").trim().trimStart { !it.isLetter() }.ifEmpty { null }
    }

    /** Opaque red on a fresh cocoon, green when it is about to hatch. */
    @JvmStatic
    fun timerColor(leftMs: Long): Int {
        val t = (leftMs.toDouble() / HATCH_MS).coerceIn(0.0, 1.0)
        fun mix(from: Int, to: Int) = (from + (to - from) * t).roundToInt()
        return (0xFF shl 24) or (mix(0x55, 0xFF) shl 16) or (mix(0xFF, 0x55) shl 8) or 0x55
    }

    class Cocoon(val id: Int, val mob: String, val x: Double, val y: Double, val z: Double, private val bornMs: Long) {
        /** Set once the cocoon was in plain sight; from then on its label also shows through walls. */
        var seen = false

        fun leftMs(nowMs: Long): Long = maxOf(0L, bornMs + HATCH_MS - nowMs)
        fun expired(nowMs: Long): Boolean = nowMs - bornMs >= KEEP_MS
    }

    private class Label(val name: String, val health: Long, val x: Double, val y: Double, val z: Double, val seenMs: Long)

    /** Live cocoons. Feed it the mob name tags of a scan first, then the stands that wear the cocoon skull. */
    class Tracker {
        private val labels = HashMap<Int, Label>()
        private val handled = LinkedHashSet<Int>()
        private val live = ArrayList<Cocoon>()

        val cocoons: List<Cocoon> get() = live

        /** Remembers a name tag for a moment: the mob's tag can go in the same tick its cocoon appears. */
        fun label(id: Int, text: String, x: Double, y: Double, z: Double, nowMs: Long) {
            val name = mobName(text) ?: return
            labels[id] = Label(name, SlayerHudText.parseHealth(text) ?: 0L, x, y, z, nowMs)
        }

        /** Returns the new cocoon when stand [id] starts one. Each stand is judged once, so a larva head used as decoration never counts. */
        fun stand(id: Int, x: Double, y: Double, z: Double, nowMs: Long): Cocoon? {
            if (!handled.add(id)) return null
            while (handled.size > MAX_IDS) handled.remove(handled.first())
            if (live.any { flat(it.x - x, it.z - z) < GROUP_DISTANCE_SQ }) return null
            val mob = labels.values
                // Jawbus Followers often die before their own tag loads; their cocoon must not pass for a Lord Jawbus.
                .filter { !(it.name == JAWBUS && it.health < JAWBUS_MIN_HEALTH) }
                .filter { flat(it.x - x, it.z - z) < MOB_DISTANCE_SQ && abs(it.y - y) <= LABEL_HEIGHT }
                .minByOrNull { flat(it.x - x, it.z - z) } ?: return null
            return Cocoon(id, mob.name, x, y, z, nowMs).also(live::add)
        }

        /** Drops old cocoons, the ones whose stand is gone, and name tags not seen for a second. */
        fun prune(nowMs: Long, present: (Int) -> Boolean) {
            live.removeIf { it.expired(nowMs) || !present(it.id) }
            labels.values.removeIf { nowMs - it.seenMs > LABEL_MEMORY_MS }
        }

        fun clear() {
            labels.clear()
            handled.clear()
            live.clear()
        }

        private fun flat(dx: Double, dz: Double) = dx * dx + dz * dz
    }
}
