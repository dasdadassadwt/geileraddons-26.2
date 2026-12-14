package geiler.addons.client.slayer

import geiler.addons.client.entity.ClientEntitySnapshot
import geiler.addons.client.farming.SlayerScoreboardParser
import geiler.addons.client.entity.Nameplates
import geiler.addons.client.tree.ChatText
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import java.util.UUID

/**
 * One bounded scan per two client ticks that every Slayer module reads: the live boss labels and the mob body each
 * belongs to, which boss is the local player's, minibosses, and the labelled or headed armor stands near them.
 * Runs only while a Slayer module asks for it ([tick] is called by the client tick hook when one is enabled).
 * A boss counts as the player's own only through its "Spawned by" label, or, when no label is in range, as the lone
 * boss while the sidebar says the player's own boss is active; otherwise other players' bosses stay `own = false`.
 *
 * Confirmed bosses and minibosses are latched onto their mob body (`bodyId` + `uuid`) until dead, removed, or
 * UUID-mismatched so teleports or transient label/owner separation never drop `ownBoss` or flicker.
 *
 * Reference behaviour: Skyblocker's SlayerManager pairs a boss label stand with the nearest mob body and finds the
 * owner from a nearby stand that holds the player's name. All caps below bound the work and the log output.
 */
object SlayerBossTracker {
    const val MAX_RANGE = 64.0
    const val MAX_LATCHED_BOSSES = 64
    const val MAX_LATCHED_MINIS = 128
    const val MAX_STAND_KINDS = 512
    const val MAX_PAIRS = 512
    private const val SCAN_INTERVAL_TICKS = 2
    private const val BODY_PAIR_RADIUS_SQ = 3.5 * 3.5
    private const val OWNER_XZ_SQ = 1.2 * 1.2
    private const val OWNER_DY = 3.0
    private const val MAX_LABELS = 160
    private const val MAX_BODIES = 96
    private const val MAX_SKULLS = 32
    private const val MAX_GLYPHS = 16
    private const val MAX_BOSSES = 8
    private const val MAX_MINIBOSSES = 16
    private const val SIDEBAR_INTERVAL_TICKS = 10

    enum class StandKind { NUKEKUBI, BLOOD_ICHOR, KILLER_SPRING, NONE }

    class CachedStandKind(val headRef: Any?, val kind: StandKind)

    class LatchedBoss(val uuid: UUID, val family: SlayerRules.Family, val own: Boolean, val labelId: Int)

    class LatchedMini(val uuid: UUID, val name: String, val labelId: Int)

    /** Bounded LRU cache mapping armor stand id to classified skull kind by head `ItemStack` identity (`===`). */
    class StandKindCache(private val capacity: Int = MAX_STAND_KINDS) {
        private val entries = object : LinkedHashMap<Int, CachedStandKind>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, CachedStandKind>): Boolean =
                size > capacity
        }

        fun getOrCompute(standId: Int, headRef: Any?, classify: () -> StandKind): StandKind {
            val cached = entries[standId]
            if (cached != null && cached.headRef === headRef) return cached.kind
            val kind = classify()
            entries[standId] = CachedStandKind(headRef, kind)
            return kind
        }

        fun get(standId: Int): CachedStandKind? = entries[standId]
        fun size(): Int = entries.size
        fun clear() = entries.clear()
    }

    /** Bounded LRU latch of confirmed Slayer boss bodies until dead, removed, or UUID-mismatched. */
    class BossLatchCache(private val capacity: Int = MAX_LATCHED_BOSSES) {
        private val entries = object : LinkedHashMap<Int, LatchedBoss>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, LatchedBoss>): Boolean =
                size > capacity
        }

        fun latch(bodyId: Int, uuid: UUID, family: SlayerRules.Family, own: Boolean, labelId: Int): LatchedBoss {
            val existing = entries[bodyId]
            val merged = if (existing != null && existing.uuid == uuid) {
                LatchedBoss(uuid, existing.family, existing.own || own, labelId)
            } else {
                LatchedBoss(uuid, family, own, labelId)
            }
            entries.entries.removeAll { it.key != bodyId && it.value.labelId == labelId }
            entries[bodyId] = merged
            return merged
        }

        fun get(bodyId: Int): LatchedBoss? = entries[bodyId]
        fun contains(bodyId: Int): Boolean = entries.containsKey(bodyId)

        fun prune(keep: (Int, LatchedBoss) -> Boolean) {
            val it = entries.entries.iterator()
            while (it.hasNext()) {
                val entry = it.next()
                if (!keep(entry.key, entry.value)) it.remove()
            }
        }

        fun entriesSnapshot(): List<Pair<Int, LatchedBoss>> = entries.entries.map { it.key to it.value }
        fun size(): Int = entries.size
        fun clear() = entries.clear()
    }

    /** Bounded LRU latch of confirmed Slayer miniboss bodies until dead, removed, or UUID-mismatched. */
    class MiniLatchCache(private val capacity: Int = MAX_LATCHED_MINIS) {
        private val entries = object : LinkedHashMap<Int, LatchedMini>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, LatchedMini>): Boolean =
                size > capacity
        }

        fun latch(bodyId: Int, uuid: UUID, name: String, labelId: Int): LatchedMini {
            val existing = entries[bodyId]
            val updated = if (existing != null && existing.uuid == uuid) {
                LatchedMini(uuid, name.ifEmpty { existing.name }, labelId)
            } else {
                LatchedMini(uuid, name, labelId)
            }
            entries.entries.removeAll { it.key != bodyId && it.value.labelId == labelId }
            entries[bodyId] = updated
            return updated
        }

        fun get(bodyId: Int): LatchedMini? = entries[bodyId]
        fun contains(bodyId: Int): Boolean = entries.containsKey(bodyId)

        fun prune(keep: (Int, LatchedMini) -> Boolean) {
            val it = entries.entries.iterator()
            while (it.hasNext()) {
                val entry = it.next()
                if (!keep(entry.key, entry.value)) it.remove()
            }
        }

        fun entriesSnapshot(): List<Pair<Int, LatchedMini>> = entries.entries.map { it.key to it.value }
        fun size(): Int = entries.size
        fun clear() = entries.clear()
    }

    /** Bounded sticky label-to-body pairing memory pruned by live entity existence rather than wiped on missed scans. */
    class PairCache(private val capacity: Int = MAX_PAIRS) {
        private val entries = object : LinkedHashMap<Int, Int>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Int>): Boolean =
                size > capacity
        }

        fun get(labelId: Int): Int = entries[labelId] ?: -1
        fun put(labelId: Int, bodyId: Int) {
            entries[labelId] = bodyId
        }

        /** Forgets pairings whose stand is gone. A dead body is kept, so its stand cannot move to a bystander. */
        fun prune(labelAlive: (Int) -> Boolean) {
            entries.keys.removeAll { !labelAlive(it) }
        }

        fun size(): Int = entries.size
        fun clear() = entries.clear()
    }

    class Label(val entity: ArmorStand, val text: String)

    class Boss(val family: SlayerRules.Family, val body: LivingEntity, val label: ArmorStand, val own: Boolean)

    class Mini(val body: LivingEntity, val label: ArmorStand, val name: String)

    /** A Blaze Slayer attunement label and the demon body it is paired with. */
    class Attuned(val body: LivingEntity, val attunement: SlayerRules.Attunement)

    class Snapshot(
        val scanTick: Long,
        val ownBoss: Boss?,
        val bosses: List<Boss>,
        val minibosses: List<Mini>,
        val labels: List<Label>,
        val bodies: List<LivingEntity>,
        val glyphStands: Map<Int, DoubleArray>,
        val skulls: List<ArmorStand>,
        val ichors: List<ArmorStand>,
        val springs: List<ArmorStand>,
        /** True while the sidebar says the player's own Slayer boss is alive. */
        val bossActive: Boolean,
        /** True while the player has a Slayer quest but the boss has not spawned yet. */
        val questActive: Boolean,
        val ownerLabelsSeen: Int,
        /** True when no owner label was found at all and the only boss in range was taken as the player's. */
        val ownerUnverified: Boolean,
        /** True while the sidebar says "Boss slain!". */
        val bossSlain: Boolean = false,
        /** Attunement labels paired to their demon body, through the same sticky pairing as the boss labels. */
        val attunements: List<Attuned> = emptyList(),
    ) {
        /** Plain texts of the labels within [radius] blocks of [around]. */
        fun labelTextsNear(around: Entity, radius: Double): List<String> {
            val limit = radius * radius
            val pos = around.position()
            return labels.filter { it.entity.position().distanceToSqr(pos) <= limit }.map { it.text }
        }
    }

    private val EMPTY = Snapshot(0L, null, emptyList(), emptyList(), emptyList(), emptyList(), emptyMap(), emptyList(), emptyList(), emptyList(), false, false, 0, false)

    @Volatile
    var snapshot: Snapshot = EMPTY
        private set

    private var sidebarState = SlayerScoreboardParser.State.INCOMPLETE
    private var sinceSidebar = SIDEBAR_INTERVAL_TICKS
    private var lastLevel: ClientLevel? = null
    private var tickCounter = 0L
    private var sinceScan = SCAN_INTERVAL_TICKS
    /** Label stand id to the body id it was paired with ([SlayerPairingRules]), pruned by live entity existence. */
    private val pairs = PairCache()
    private val latchedBosses = BossLatchCache()
    private val latchedMinis = MiniLatchCache()
    private val latchedStandKinds = StandKindCache()
    private val bossLabelStands = HashMap<Int, ArmorStand>()
    private val miniLabelStands = HashMap<Int, ArmorStand>()
    var scans = 0L
        private set

    /** Set by Slayer Boss Highlight while it is enabled, so each new or changed pairing reaches its log. */
    var onPair: ((String) -> Unit)? = null

    /** Slayer bosses are fought on SkyBlock islands; dungeons and Kuudra reuse boss-like labels and are excluded. */
    fun eligible(): Boolean = geiler.addons.client.utility.SkyblockEligibility.isOpenWorldSkyblock()

    fun reset() {
        snapshot = EMPTY
        pairs.clear()
        latchedBosses.clear()
        latchedMinis.clear()
        latchedStandKinds.clear()
        bossLabelStands.clear()
        miniLabelStands.clear()
        sinceScan = SCAN_INTERVAL_TICKS
        sidebarState = SlayerScoreboardParser.State.INCOMPLETE
        sinceSidebar = SIDEBAR_INTERVAL_TICKS
    }

    private fun hasLatchedState(): Boolean =
        pairs.size() > 0 || latchedBosses.size() > 0 || latchedMinis.size() > 0 ||
            latchedStandKinds.size() > 0 || bossLabelStands.isNotEmpty() || miniLabelStands.isNotEmpty()

    /** The client tick count the tracker has seen; modules use it as their shared clock. */
    fun clock(): Long = tickCounter

    fun tick(range: Double) {
        tickCounter++
        val client = Minecraft.getInstance()
        val level = client.level
        val player = client.player
        if (level == null || player == null) {
            if (snapshot !== EMPTY || hasLatchedState()) reset()
            lastLevel = null
            return
        }
        if (level !== lastLevel) {
            lastLevel = level
            reset()
        }
        if (++sinceSidebar >= SIDEBAR_INTERVAL_TICKS) {
            sinceSidebar = 0
            val state = SlayerScoreboardParser.parse(SlayerSidebar.read(level.scoreboard))
            // A half-drawn sidebar says nothing; keep the last real state instead of flickering.
            if (state != SlayerScoreboardParser.State.INCOMPLETE) sidebarState = state
        }
        if (++sinceScan < SCAN_INTERVAL_TICKS) return
        sinceScan = 0
        scans++
        val bounded = range.coerceIn(8.0, MAX_RANGE)
        val nearby = ClientEntitySnapshot.nearby(level, player, bounded)
        val limit = bounded * bounded
        val labels = ArrayList<Label>()
        val bodies = ArrayList<LivingEntity>()
        val skulls = ArrayList<ArmorStand>()
        val ichors = ArrayList<ArmorStand>()
        val springs = ArrayList<ArmorStand>()
        val glyphs = HashMap<Int, DoubleArray>()
        // Nearest first, so the body and label caps drop far crowd entities, never the boss at hand (M-59).
        for (entity in nearby.sortedBy { it.distanceToSqr(player) }) {
            if (entity === player || entity.isRemoved || entity.distanceToSqr(player) > limit) continue
            if (entity is ArmorStand) {
                collectStand(entity, labels, skulls, ichors, springs, glyphs)
            } else if (entity is LivingEntity && bodies.size < MAX_BODIES && Nameplates.hasBody(entity)) {
                bodies.add(entity)
            }
        }
        snapshot = resolve(level, tickCounter, player.gameProfile.name, labels, bodies, skulls, ichors, springs, glyphs)
    }

    private fun collectStand(
        stand: ArmorStand,
        labels: MutableList<Label>,
        skulls: MutableList<ArmorStand>,
        ichors: MutableList<ArmorStand>,
        springs: MutableList<ArmorStand>,
        glyphs: MutableMap<Int, DoubleArray>,
    ) {
        val name = stand.customName
        if (name != null && labels.size < MAX_LABELS) {
            val text = ChatText.plain(name.string)
            if (text.isNotBlank()) labels.add(Label(stand, text))
        }
        if (!stand.hasItemInSlot(EquipmentSlot.HEAD)) return
        val head = stand.getItemBySlot(EquipmentSlot.HEAD)
        if (head.`is`(Items.BEACON) && glyphs.size < MAX_GLYPHS) {
            glyphs[stand.id] = doubleArrayOf(stand.x, stand.y, stand.z)
        } else if (head.`is`(Items.PLAYER_HEAD)) {
            when (latchedStandKinds.getOrCompute(stand.id, head) { classifyHead(head) }) {
                StandKind.NUKEKUBI -> if (skulls.size < MAX_SKULLS) skulls.add(stand)
                StandKind.BLOOD_ICHOR -> if (ichors.size < MAX_SKULLS) ichors.add(stand)
                StandKind.KILLER_SPRING -> if (springs.size < MAX_SKULLS) springs.add(stand)
                StandKind.NONE -> Unit
            }
        }
    }

    private fun classifyHead(head: ItemStack): StandKind {
        val texture = headTexture(head)
        return when {
            SlayerRules.isNukekubiTexture(texture) -> StandKind.NUKEKUBI
            SlayerRules.isBloodIchorTexture(texture) -> StandKind.BLOOD_ICHOR
            SlayerRules.isKillerSpringTexture(texture) -> StandKind.KILLER_SPRING
            else -> StandKind.NONE
        }
    }

    private fun resolve(
        level: ClientLevel,
        tick: Long,
        playerName: String,
        labels: List<Label>,
        bodies: List<LivingEntity>,
        skulls: List<ArmorStand>,
        ichors: List<ArmorStand>,
        springs: List<ArmorStand>,
        glyphs: Map<Int, DoubleArray>,
    ): Snapshot {
        val bossActive = sidebarState == SlayerScoreboardParser.State.BOSS_ACTIVE
        val owners = labels.filter { SlayerRules.isSpawnedByLabel(it.text, playerName) }
        val found = ArrayList<Boss>()
        val seenBossBodies = HashSet<Int>()
        val deadBossBodies = HashSet<Int>()
        for (label in labels) {
            val family = SlayerRules.bossFamily(label.text) ?: continue
            if (!SlayerRules.isLiveBossLabel(label.text)) {
                val deadId = pairs.get(label.entity.id)
                if (deadId >= 0) deadBossBodies.add(deadId)
                continue
            }
            if (found.size >= MAX_BOSSES) continue
            val body = pairedBody(level, label.entity, bodies, bySize = true) { matchesFamily(family, it.type) } ?: continue
            if (!seenBossBodies.add(body.id)) continue
            val own = owners.any { isOwnerOf(it.entity, label.entity) }
            val latched = latchedBosses.latch(body.id, body.uuid, family, own, label.entity.id)
            bossLabelStands[body.id] = label.entity
            found.add(Boss(latched.family, body, label.entity, latched.own))
        }
        latchedBosses.prune { bodyId, latched ->
            if (bodyId in deadBossBodies) return@prune false
            val entity = level.getEntity(bodyId)
            entity is LivingEntity && entity.isAlive && !entity.isRemoved && entity.uuid == latched.uuid
        }
        bossLabelStands.keys.retainAll { latchedBosses.contains(it) }
        for ((bodyId, latched) in latchedBosses.entriesSnapshot()) {
            if (found.size >= MAX_BOSSES) break
            if (bodyId in seenBossBodies) continue
            val body = level.getEntity(bodyId) as? LivingEntity ?: continue
            if (!body.isAlive || body.isRemoved || body.uuid != latched.uuid) continue
            val liveLabel = level.getEntity(latched.labelId) as? ArmorStand
            val labelStand = liveLabel ?: bossLabelStands[bodyId] ?: continue
            if (liveLabel != null) bossLabelStands[bodyId] = liveLabel
            seenBossBodies.add(bodyId)
            found.add(Boss(latched.family, body, labelStand, latched.own))
        }

        var unverified = false
        if (bossActive && owners.isEmpty() && found.size == 1 && !found[0].own) {
            // No owner label exists in range, but the sidebar says my boss is alive: a lone boss is mine.
            found[0] = Boss(found[0].family, found[0].body, found[0].label, true)
            unverified = true
        }
        val minis = ArrayList<Mini>()
        val seenMiniBodies = HashSet<Int>()
        for (label in labels) {
            if (minis.size >= MAX_MINIBOSSES) break
            if (!SlayerRules.isMinibossName(label.text, null)) continue
            val body = pairedBody(level, label.entity, bodies) { it !is net.minecraft.world.entity.player.Player } ?: continue
            if (body.id in seenBossBodies) continue
            if (!seenMiniBodies.add(body.id)) continue
            val latched = latchedMinis.latch(body.id, body.uuid, label.text, label.entity.id)
            miniLabelStands[body.id] = label.entity
            minis.add(Mini(body, label.entity, latched.name))
        }
        latchedMinis.prune { bodyId, latched ->
            if (bodyId in seenBossBodies) return@prune false
            val entity = level.getEntity(bodyId)
            entity is LivingEntity && entity.isAlive && !entity.isRemoved && entity.uuid == latched.uuid
        }
        miniLabelStands.keys.retainAll { latchedMinis.contains(it) }
        for ((bodyId, latched) in latchedMinis.entriesSnapshot()) {
            if (minis.size >= MAX_MINIBOSSES) break
            if (bodyId in seenMiniBodies) continue
            val body = level.getEntity(bodyId) as? LivingEntity ?: continue
            if (!body.isAlive || body.isRemoved || body.uuid != latched.uuid) continue
            val liveLabel = level.getEntity(latched.labelId) as? ArmorStand
            val labelStand = liveLabel ?: miniLabelStands[bodyId] ?: continue
            if (liveLabel != null) miniLabelStands[bodyId] = liveLabel
            seenMiniBodies.add(bodyId)
            minis.add(Mini(body, labelStand, latched.name))
        }

        val attuned = ArrayList<Attuned>()
        for (label in labels) {
            if (attuned.size >= MAX_BOSSES) break
            val attunement = SlayerRules.attunement(label.text) ?: continue
            val body = pairedBody(level, label.entity, bodies) { isDemonType(it.type) } ?: continue
            if (attuned.none { it.body === body }) attuned.add(Attuned(body, attunement))
        }
        pairs.prune { labelId ->
            val e = level.getEntity(labelId)
            e != null && !e.isRemoved
        }
        return Snapshot(
            tick, found.firstOrNull { it.own }, java.util.List.copyOf(found), java.util.List.copyOf(minis),
            java.util.List.copyOf(labels), java.util.List.copyOf(bodies), java.util.Map.copyOf(glyphs),
            java.util.List.copyOf(skulls), java.util.List.copyOf(ichors), java.util.List.copyOf(springs), bossActive,
            sidebarState == SlayerScoreboardParser.State.QUEST_ACTIVE, owners.size, unverified,
            sidebarState == SlayerScoreboardParser.State.BOSS_SLAIN, java.util.List.copyOf(attuned),
        )
    }

    private fun isOwnerOf(owner: ArmorStand, bossLabel: ArmorStand): Boolean {
        val dx = owner.x - bossLabel.x
        val dz = owner.z - bossLabel.z
        return dx * dx + dz * dz <= OWNER_XZ_SQ && Math.abs(owner.y - bossLabel.y) <= OWNER_DY
    }

    /** The body [label] belongs to ([SlayerPairingRules]), or null when that body is gone; updates [pairs]. */
    private fun pairedBody(
        level: ClientLevel, label: Entity, bodies: List<LivingEntity>, bySize: Boolean = false,
        accept: (LivingEntity) -> Boolean,
    ): LivingEntity? {
        val candidates = ArrayList<SlayerPairingRules.Candidate>()
        for (body in bodies) {
            if (!body.isAlive || !accept(body)) continue
            val distance = Nameplates.labelDistanceSqr(body.x, body.y, body.z, body.bbHeight.toDouble(), label.x, label.y, label.z)
            if (distance <= BODY_PAIR_RADIUS_SQ) {
                val size = if (bySize) body.bbWidth.toDouble() * body.bbHeight else 0.0
                candidates.add(SlayerPairingRules.Candidate(body.id, distance, size))
            }
        }
        val previous = pairs.get(label.id)
        val id = SlayerPairingRules.pick(label.id, previous, candidates)
        if (id < 0) return null
        // A permanent pairing can point at a body that is out of this scan (teleported) or dead.
        val body = (level.getEntity(id) as? LivingEntity)?.takeIf { it.isAlive && !it.isRemoved }
        if (id != previous) {
            pairs.put(label.id, id)
            onPair?.invoke("PAIR label=${label.id} body=$id gap=${label.id - id} type=${body?.type?.toShortString()}")
        }
        return body
    }

    /** Inferno Demonlord and its demons, the bodies an attunement label can sit on. */
    fun isDemonType(type: EntityType<*>): Boolean =
        type === EntityTypes.BLAZE || type === EntityTypes.WITHER_SKELETON || type === EntityTypes.ZOMBIFIED_PIGLIN

    private fun matchesFamily(family: SlayerRules.Family, type: EntityType<*>): Boolean = when (family) {
        SlayerRules.Family.REVENANT -> type === EntityTypes.ZOMBIE
        SlayerRules.Family.TARANTULA -> type === EntityTypes.SPIDER
        SlayerRules.Family.SVEN -> type === EntityTypes.WOLF
        SlayerRules.Family.VOIDGLOOM -> type === EntityTypes.ENDERMAN
        SlayerRules.Family.DEMONLORD -> type === EntityTypes.BLAZE
        SlayerRules.Family.VAMPIRE -> type === EntityTypes.PLAYER
    }

    private fun headTexture(stack: ItemStack): String =
        geiler.addons.client.utility.SkullTextures.headTexture(stack)
}
