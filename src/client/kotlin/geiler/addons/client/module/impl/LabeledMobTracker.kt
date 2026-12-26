package geiler.addons.client.module.impl

import geiler.addons.client.entity.ClientEntitySnapshot
import geiler.addons.client.entity.Nameplates
import geiler.addons.client.render.EspRenderer
import geiler.addons.client.render.GeilerAddonsRenderTypes
import geiler.addons.client.render.ProjectedLabelRenderer
import geiler.addons.client.render.WorldRenderBuffer
import geiler.addons.client.render.WorldTracer
import geiler.addons.client.slayer.SlayerPairingRules
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.UUID

/** Bounded FIFO int-keyed map shared by entity latches and per-stand caches so transient world state stays capped. */
internal class BoundedIntMap<V>(private val maxEntries: Int) {
    private val map = LinkedHashMap<Int, V>(minOf(maxEntries, 64))

    init {
        require(maxEntries >= 1) { "maxEntries must be positive" }
    }

    val size: Int get() = map.size

    operator fun get(key: Int): V? = map[key]

    operator fun contains(key: Int): Boolean = map.containsKey(key)

    fun put(key: Int, value: V) {
        if (!map.containsKey(key) && map.size >= maxEntries) {
            val eldest = map.entries.iterator()
            if (eldest.hasNext()) {
                eldest.next()
                eldest.remove()
            }
        }
        map[key] = value
    }

    fun remove(key: Int): V? = map.remove(key)

    fun clear() = map.clear()

    fun entries(): Set<Map.Entry<Int, V>> = map.entries

    fun prune(keep: (Int, V) -> Boolean) {
        val it = map.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (!keep(entry.key, entry.value)) it.remove()
        }
    }
}

/**
 * Finds mobs by the name tag Hypixel floats above them and draws a box, tracer and world label on each. The label is a
 * separate entity, so each match is paired with the nearest mob body under it (using [SlayerPairingRules] +
 * [Nameplates.labelDistanceSqr]) and latched by body ID/UUID across brief label blips.
 * [classify] turns a label into a tag (or null to skip it).
 */
class LabeledMobTracker<T : Any>(
    /** Also accept Hypixel NPC player models (never real players) as bodies. */
    private val npcBodies: Boolean = false,
    /** How far a label may sit from the body it belongs to. */
    private val labelRadius: Double = LABEL_TO_MOB_RADIUS,
    private val classify: (Component) -> T?,
) {
    class Sighting<T>(val tag: T, val label: Entity, val body: Entity)

    class Latched<T>(val bodyUuid: UUID, var labelId: Int, var tag: T)

    /** Pure latching state separated from [ClientLevel] so offline checks can exercise the exact rules. */
    class LatchState<T : Any>(maxEntries: Int = MAX_LATCHED) {
        private val map = BoundedIntMap<Latched<T>>(maxEntries)

        fun size(): Int = map.size

        operator fun get(bodyId: Int): Latched<T>? = map[bodyId]

        fun contains(bodyId: Int): Boolean = bodyId in map

        fun put(bodyId: Int, bodyUuid: UUID, labelId: Int, tag: T) =
            map.put(bodyId, Latched(bodyUuid, labelId, tag))

        fun remove(bodyId: Int) {
            map.remove(bodyId)
        }

        fun clear() = map.clear()

        fun entries(): Set<Map.Entry<Int, Latched<T>>> = map.entries()

        fun prune(keep: (Int, Latched<T>) -> Boolean) = map.prune(keep)

        /** Pairs an unlatched [labelId] against unlatched (or label-orphaned) [candidates] via [SlayerPairingRules.pick]. */
        fun pickBody(labelId: Int, candidates: List<SlayerPairingRules.Candidate>, orphanedBodies: Set<Int>): Int {
            if (candidates.isEmpty()) return -1
            val eligible = candidates.filter { it.id !in map || it.id in orphanedBodies }
            return SlayerPairingRules.pick(labelId, -1, eligible)
        }
    }

    val sightings = ArrayList<Sighting<T>>()
    private val latched = LatchState<T>(MAX_LATCHED)
    var lastScan = "not-run"
        private set

    /** The last scan's label with no body to pair with, "" for none. */
    var lastUnpaired = ""
        private set

    fun clear() {
        sightings.clear()
        latched.clear()
    }

    fun prune() {
        if (sightings.isEmpty()) {
            latched.clear()
            return
        }
        val kept = HashSet<Int>(sightings.size)
        sightings.removeIf { s ->
            val invalid = s.body.isRemoved || !s.body.isAlive || latched[s.body.id]?.bodyUuid != s.body.uuid
            if (invalid) latched.remove(s.body.id) else kept.add(s.body.id)
            invalid
        }
        latched.prune { bodyId, _ -> bodyId in kept }
    }

    fun scan(level: ClientLevel, player: LocalPlayer, maxRange: Double) {
        val range = minOf(Minecraft.getInstance().options.getEffectiveRenderDistance() * 16.0, maxRange)
        val rangeArea = AABB.ofSize(player.position(), range * 2, range * 2, range * 2)
        val prevLabels = HashMap<Int, Entity>(sightings.size)
        for (s in sightings) prevLabels[s.body.id] = s.label

        val latchedLabels = HashSet<Int>(latched.size())
        val orphanedBodies = HashSet<Int>()
        latched.prune { bodyId, entry ->
            val body = level.getEntity(bodyId)
            if (body == null || body.isRemoved || !body.isAlive || body.uuid != entry.bodyUuid ||
                !rangeArea.intersects(body.boundingBox)
            ) {
                false
            } else {
                val label = level.getEntity(entry.labelId)
                if (label != null && !label.isRemoved && label.isAlive) {
                    latchedLabels.add(entry.labelId)
                    val refreshed = label.customName?.let(classify)
                    if (refreshed != null) entry.tag = refreshed
                } else {
                    orphanedBodies.add(bodyId)
                }
                true
            }
        }

        val nearby = ClientEntitySnapshot.nearby(level, player, range)
        val labels = ArrayList<Pair<Entity, T>>()
        val bodies = ArrayList<Entity>()
        for (entity in nearby) {
            if (entity === player || entity.id in latchedLabels) continue
            val name = entity.customName
            val tag = if (name != null) classify(name) else null
            if (tag != null) {
                labels.add(entity to tag)
            } else if ((!latched.contains(entity.id) || entity.id in orphanedBodies) && isMobLike(entity)) {
                bodies.add(entity)
            }
        }

        lastUnpaired = ""
        for ((label, tag) in labels) {
            val body = pair(bodies, label, orphanedBodies)
            if (body == null) {
                val nearest = bodies.minOfOrNull { it.distanceTo(label) }
                lastUnpaired = "${label.customName?.string} nearest=${nearest?.toInt() ?: "none"}"
                continue
            }
            val existing = latched[body.id]
            if (existing == null) {
                latched.put(body.id, body.uuid, label.id, tag)
            } else if (body.id in orphanedBodies) {
                existing.labelId = label.id
                existing.tag = tag
                orphanedBodies.remove(body.id)
                latchedLabels.add(label.id)
            }
        }

        sightings.clear()
        for ((bodyId, entry) in latched.entries()) {
            val body = level.getEntity(bodyId) ?: continue
            val label = level.getEntity(entry.labelId)?.takeIf { !it.isRemoved && it.isAlive }
                ?: prevLabels[bodyId] ?: body
            sightings.add(Sighting(entry.tag, label, body))
        }
        lastScan = "range=${range.toInt()};nearby=${nearby.size};labels=${labels.size};latched=${latched.size()};paired=${sightings.size}"
    }

    fun render(context: LevelRenderContext, tracer: Boolean, color: (T) -> Int): Int =
        render(context, sightings, tracer, maxRange = Double.POSITIVE_INFINITY, lineWidth = 2.0f, fillColor = color, outlineColor = color)

    fun render(
        context: LevelRenderContext,
        sightings: List<Sighting<T>>,
        tracer: Boolean,
        maxRange: Double = Double.POSITIVE_INFINITY,
        lineWidth: Float = 2.0f,
        fillColor: (T) -> Int,
        outlineColor: (T) -> Int = fillColor,
        tracerWidth: Float = lineWidth,
        boxes: Boolean = true,
    ): Int {
        if (sightings.isEmpty()) return 0
        val mc = Minecraft.getInstance()
        val player = mc.player
        val camera = mc.gameRenderer.mainCamera()
        val cam = camera.position()
        val poseStack = context.poseStack()
        val buffer = WorldRenderBuffer.current()
        var drawn = 0
        for (s in sightings) {
            if (s.body.isRemoved || !s.body.isAlive) continue
            if (maxRange.isFinite() && player != null && player.distanceTo(s.body) > maxRange) continue
            val box = ProjectedLabelRenderer.entityBox(s.body)
            val fill = fillColor(s.tag)
            val outline = outlineColor(s.tag)
            if (boxes) {
                EspRenderer.renderBox(poseStack, buffer, box.minX - cam.x, box.minY - cam.y, box.minZ - cam.z,
                    box.xsize, box.ysize, box.zsize, fill, outline, lineWidth)
            }
            if (tracer) {
                WorldTracer.draw(poseStack, buffer, box.center, outline, tracerWidth)
            }
            drawn++
        }
        if (drawn > 0) GeilerAddonsRenderTypes.endBatches(buffer)
        return drawn
    }

    /** World labels, projected through the one shared projector (26.2 has no reachable world text stage). */
    fun renderLabels(graphics: GuiGraphicsExtractor, text: (Sighting<T>) -> String, color: (T) -> Int): Int =
        renderLabels(graphics, sightings, text, color)

    fun renderLabels(
        graphics: GuiGraphicsExtractor,
        sightings: List<Sighting<T>>,
        text: (Sighting<T>) -> String,
        color: (T) -> Int,
    ): Int {
        val mc = Minecraft.getInstance()
        if (sightings.isEmpty() || mc.level == null || mc.player == null || mc.gui.hud.isHidden()) return 0
        val camera = mc.gameRenderer.mainCamera()
        var drawn = 0
        val eye = camera.position()
        // Far to near, so where labels overlap the closer one is drawn on top.
        for (s in sightings.sortedByDescending { it.body.position().distanceToSqr(eye) }) {
            if (s.body.isRemoved || !s.body.isAlive) continue
            val box = ProjectedLabelRenderer.entityBox(s.body)
            if (ProjectedLabelRenderer.draw(graphics, camera, mc.font, box.center, text(s), color(s.tag), 1.0f)) drawn++
        }
        return drawn
    }

    private fun isMobLike(entity: Entity): Boolean {
        val type = entity.type
        if (type === EntityTypes.PLAYER) return npcBodies && !geiler.addons.client.utility.SkyblockEligibility.isRealPlayer(entity.uuid)
        return type !== EntityTypes.ARMOR_STAND && type !== EntityTypes.INTERACTION && type !== EntityTypes.ITEM_DISPLAY &&
            type !== EntityTypes.BLOCK_DISPLAY && type !== EntityTypes.TEXT_DISPLAY &&
            type !== EntityTypes.ITEM && entity !is Projectile && Nameplates.hasBody(entity)
    }

    private fun pair(bodies: List<Entity>, label: Entity, orphanedBodies: Set<Int>): Entity? {
        if (bodies.isNotEmpty()) {
            val maxDistSq = labelRadius * labelRadius
            val candidates = ArrayList<SlayerPairingRules.Candidate>(bodies.size)
            for (body in bodies) {
                val d = Nameplates.labelDistanceSqr(
                    body.x, body.y, body.z, body.bbHeight.toDouble(), label.x, label.y, label.z,
                )
                if (d < maxDistSq) candidates.add(SlayerPairingRules.Candidate(body.id, d))
            }
            val pickedId = latched.pickBody(label.id, candidates, orphanedBodies)
            if (pickedId >= 0) return bodies.firstOrNull { it.id == pickedId }
        }
        return if (Nameplates.hasBody(label)) label else null
    }

    companion object {
        const val LABEL_TO_MOB_RADIUS = 3.0
        const val MAX_LATCHED = 512
        private const val REAL_PLAYER_UUID = 4
    }
}
