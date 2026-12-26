package geiler.addons.client.diana

import geiler.addons.client.entity.CocoonRules
import geiler.addons.client.entity.RareMob
import geiler.addons.client.module.impl.DamageIndicatorModule
import geiler.addons.client.module.impl.DianaMobHighlightModule
import geiler.addons.client.module.impl.DianaMobSharingModule
import geiler.addons.client.module.impl.LabeledMobTracker
import geiler.addons.client.module.impl.RareMobSpawnModule
import geiler.addons.client.profit.DropLists
import geiler.addons.client.render.EntityLabelLines
import geiler.addons.client.tree.ChatText
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.animal.feline.Cat
import net.minecraft.world.phys.AABB
import java.util.UUID
import kotlin.math.hypot

/**
 * The Diana mobs around the player, shared by Diana Mob Highlight, Diana Mob Sharing and Rare Mob Spawn: every mob
 * by its name tag, which ones you dug out or hatched from a cocoon, and the Siamese Lynx that can be hit right now.
 * Scans only on the Hub while one of those modules is on; client thread only.
 */
object DianaMobs {
    const val LYNX = "Siamese Lynxes"
    private const val SCAN_TICKS = 5L
    private const val SCAN_RANGE = 128.0
    private const val OWN_FORGET_MS = 5 * 60_000L

    /** A cat counts as hittable this long after its last Angry Villager particle. */
    private const val LYNX_EXPIRE_MS = 1_000L

    /** A particle on one cat ends the highlight of cats this close to it; farther ones can be another pair. */
    private const val TWIN_RANGE = 8.0
    private const val CAT_SIDEWAYS = 1.5
    private const val CAT_HEIGHT = 3.0
    private const val CAT_MARGIN = 0.2

    private val LEVEL = Regex("""\[Lv\d+]""")
    private val PREFIXES = Regex("""^(?:Runic |.?Corrupted )+""")
    private val KING_HITS = Regex("""^\d+ Hits\b""")
    private val LYNX_NAMES = arrayOf("Lynx", "Bagheera", "Azrael")
    private val DUG_OUT = Regex("""^(?:[A-Za-z ]+! )?You dug out (?:a |an )?(.+?)!$""")
    private val RARES = arrayOf(RareMob.MINOS_INQUISITOR, RareMob.KING_MINOS, RareMob.MANTICORE, RareMob.SPHINX)
    private val FALLBACK_COMMON = setOf(
        "Gaia Construct", "Minotaur", "Minos Champion", "Minos Hunter", "Cretan Bull", "Harpy", "Stranded Nymph",
    )

    /** The Diana mob a plain name tag belongs to (canonical name), or null. Common ones need health on the tag. */
    @JvmStatic
    fun classify(plain: String, common: Collection<String>): String? {
        val hits = KING_HITS.containsMatchIn(plain.trimStart { !it.isLetterOrDigit() })
        if (hits) return RareMob.KING_MINOS.title
        val text = plain.replace(LEVEL, "").trimStart { !it.isLetter() }.replaceFirst(PREFIXES, "")
        // A rare title alone is enough: its health can sit elsewhere. Common mobs need the heart.
        for (mob in RARES) if (text.startsWith(mob.title)) return mob.title
        if ('❤' !in plain) return null
        for (name in LYNX_NAMES) if (name in text) return LYNX
        for (name in common) if (text.startsWith(name)) return name
        return null
    }

    /** The mob a "You dug out …!" line names, null for coins, items and burrows. */
    @JvmStatic
    fun mobFromDigLine(plain: String, common: Collection<String>): String? {
        val name = DUG_OUT.find(plain.trim())?.groupValues?.get(1) ?: return null
        return name.takeIf { it == LYNX || rareOf(it) != null || it in common }
    }

    /** The star Hypixel puts in the name tag once an Extremely Real Shuriken hit the mob. */
    @JvmStatic
    fun hasShuriken(plain: String): Boolean = '✯' in plain

    @JvmStatic
    fun rareOf(name: String): RareMob? = RARES.firstOrNull { it.title == name }

    /** Index of the cat (x, y, z) an Angry Villager particle sits on, -1 for none or two too close to tell apart. */
    @JvmStatic
    fun pickCat(px: Double, py: Double, pz: Double, cats: List<DoubleArray>): Int {
        var best = -1
        var bestD = Double.MAX_VALUE
        var second = Double.MAX_VALUE
        for ((i, c) in cats.withIndex()) {
            val d = hypot(c[0] - px, c[2] - pz)
            if (d > CAT_SIDEWAYS || py - c[1] !in -CAT_HEIGHT..CAT_HEIGHT) continue
            if (d < bestD) {
                second = bestD
                bestD = d
                best = i
            } else if (d < second) second = d
        }
        return if (best >= 0 && second - bestD < CAT_MARGIN) -1 else best
    }

    /**
     * Digs and cocoon hatches of the player, matched to the mobs that show up next to them (SBO's facts): a dig gives
     * its mob within 10 blocks from 1.5 s before to 3 s after the chat line, a cocoon within 20 blocks and 20 s; a
     * lynx dig gives both cats.
     */
    class OwnDigs {
        private class Dig(val name: String, val x: Double, val z: Double, val atMs: Long, val cocoon: Boolean) {
            var left = if (name == LYNX) 2 else 1
        }

        private val digs = ArrayList<Dig>()

        fun onDug(name: String, x: Double, z: Double, nowMs: Long, cocoon: Boolean) {
            digs.add(Dig(name, x, z, nowMs, cocoon))
            if (digs.size > MAX_DIGS) digs.removeAt(0)
        }

        /** True when a mob called [name] first seen at ([x], [z]) at [seenMs] came from a dig; uses that dig up. */
        fun claim(name: String, x: Double, z: Double, seenMs: Long): Boolean {
            for (dig in digs) {
                if (dig.left == 0 || dig.name != name) continue
                val reach = if (dig.cocoon) COCOON_DISTANCE else DIG_DISTANCE
                val window = if (dig.cocoon) 0L..COCOON_WINDOW_MS else -LEAD_MS..DIG_WINDOW_MS
                if (hypot(dig.x - x, dig.z - z) > reach || seenMs - dig.atMs !in window) continue
                dig.left--
                return true
            }
            return false
        }

        fun prune(nowMs: Long) {
            digs.removeIf { it.left == 0 || nowMs - it.atMs > COCOON_WINDOW_MS + LEAD_MS }
        }

        fun clear() = digs.clear()

        private companion object {
            const val MAX_DIGS = 16
            const val DIG_DISTANCE = 10.0
            const val COCOON_DISTANCE = 20.0
            const val LEAD_MS = 1_500L
            const val DIG_WINDOW_MS = 3_000L
            const val COCOON_WINDOW_MS = 20_000L
        }
    }

    private var commonJson: Any? = null
    private var common: Set<String> = FALLBACK_COMMON

    /** Common mob names from the repo's Diana list (rare ones and the lynx pair left out), or the built-in list. */
    internal fun commonNames(): Set<String> {
        val json = DropLists.get("events/Diana") ?: return common
        if (json !== commonJson) {
            commonJson = json
            val names = json.getAsJsonObject("mythological_mobs")?.keySet()?.filter { rareOf(it) == null && it != LYNX }
            if (!names.isNullOrEmpty()) common = names.toSet()
        }
        return common
    }

    /** The last name tag that held a rare title yet was not read as one, for diagnostics. */
    var lastMissedRare = ""
        private set

    val tracker = LabeledMobTracker(npcBodies = true, labelRadius = 5.0) { name ->
        val plain = ChatText.plain(name.string)
        classify(plain, commonNames()).also { if (it == null && RARES.any { mob -> mob.title in plain }) lastMissedRare = plain }
    }

    /** Bodies of mobs you dug out, by uuid, with when they were last seen. */
    private val own = HashMap<UUID, Long>()
    private val known = HashSet<Int>()
    private val digs = OwnDigs()
    private val hittable = HashMap<Int, Long>()
    private var ticks = 0L
    var scans = 0
        private set

    private fun needed(): Boolean = DianaMobHighlightModule.INSTANCE.isEnabled() || DianaMobSharingModule.INSTANCE.isEnabled() ||
        RareMobSpawnModule.INSTANCE.isEnabled()

    fun sightings(): List<LabeledMobTracker.Sighting<String>> = tracker.sightings

    fun isOwn(body: Entity): Boolean = body.uuid in own

    /** Ids of the cats with the Angry Villager particles, the ones that take damage. */
    fun hittableCats(): Set<Int> = hittable.keys

    /** A Siamese Lynx near a hittable one that cannot be hit right now. */
    fun isWrongCat(entity: Entity): Boolean {
        if (hittable.isEmpty() || entity !is Cat || entity.id in hittable) return false
        val level = Minecraft.getInstance().level ?: return false
        return hittable.keys.any { id -> level.getEntity(id)?.let { it.distanceToSqr(entity) <= TWIN_RANGE * TWIN_RANGE } == true }
    }

    fun tick() {
        val client = Minecraft.getInstance()
        val level = client.level
        val player = client.player
        if (level == null || player == null || !DianaCore.inHub() || !needed()) {
            if (tracker.sightings.isNotEmpty() || own.isNotEmpty() || hittable.isNotEmpty()) clear()
            return
        }
        val now = System.currentTimeMillis()
        if (hittable.isNotEmpty()) hittable.entries.removeIf { (id, at) -> now - at > LYNX_EXPIRE_MS || level.getEntity(id)?.isAlive != true }
        if (++ticks % SCAN_TICKS != 0L) return
        tracker.scan(level, player, SCAN_RANGE)
        scans++
        val seen = HashSet<Int>(tracker.sightings.size)
        for (s in tracker.sightings) {
            seen.add(s.body.id)
            if (s.body.uuid in own) own[s.body.uuid] = now
            else if (known.add(s.body.id) && digs.claim(s.tag, s.body.x, s.body.z, now)) own[s.body.uuid] = now
        }
        known.retainAll(seen)
        digs.prune(now)
        own.values.removeIf { now - it > OWN_FORGET_MS }
    }

    /** Game chat, plain text: own digs and cocoon hatches. */
    fun onChat(plain: String) {
        if (!DianaCore.inHub() || !needed()) return
        val player = Minecraft.getInstance().player ?: return
        val dug = mobFromDigLine(plain, commonNames())
        val name = dug ?: CocoonRules.cocoonedMob(plain)?.let { mobName(it) } ?: return
        digs.onDug(name, player.x, player.z, System.currentTimeMillis(), cocoon = dug == null)
    }

    /** The dig line says `Siamese Lynxes`; a name not in the lists is not a Diana mob. */
    private fun mobName(chat: String): String? = when {
        chat == LYNX -> LYNX
        rareOf(chat) != null -> chat
        chat in commonNames() -> chat
        else -> null
    }

    /** Angry Villager particles mark the Siamese Lynx that takes damage; they move after every hit. */
    fun onParticle(packet: ClientboundLevelParticlesPacket) {
        if (packet.particle.type != ParticleTypes.ANGRY_VILLAGER || !DianaMobHighlightModule.INSTANCE.wantsLynx()) return
        val level = Minecraft.getInstance().level ?: return
        val area = AABB(packet.x, packet.y, packet.z, packet.x, packet.y, packet.z).inflate(CAT_HEIGHT + 1.0)
        val cats = level.getEntitiesOfClass(Cat::class.java, area) { it.isAlive }
        if (cats.isEmpty()) return
        val i = pickCat(packet.x, packet.y, packet.z, cats.map { doubleArrayOf(it.x, it.y, it.z) })
        if (i < 0) return
        val cat = cats[i]
        hittable.keys.removeIf { id -> id != cat.id && level.getEntity(id)?.let { it.distanceToSqr(cat) <= TWIN_RANGE * TWIN_RANGE } != false }
        hittable[cat.id] = System.currentTimeMillis()
    }

    private val floating = ArrayList<String>()
    private var labelShown = false
    private val floats: (String) -> Boolean = { it.startsWith("diana") && (!labelShown || !DamageIndicatorModule.INSTANCE.showsLine(it)) }

    /** The Diana label lines Damage Indicator does not show (mob not shown there, or the line switched off), floated on the mob. */
    fun renderFloating(graphics: GuiGraphicsExtractor) {
        if (tracker.sightings.isEmpty() || Minecraft.getInstance().gui.hud.isHidden()) return
        for (s in tracker.sightings) {
            if (s.body.isRemoved || !s.body.isAlive) continue
            labelShown = DamageIndicatorModule.INSTANCE.showsLabelFor(s.body)
            floating.clear()
            EntityLabelLines.collect(s.body, floating, floats)
            if (floating.isNotEmpty()) EntityLabelLines.drawFloating(graphics, s.body, floating)
        }
    }

    fun clear() {
        tracker.clear()
        own.clear()
        known.clear()
        digs.clear()
        hittable.clear()
    }

    fun onWorldChanged() = clear()
}
