package geiler.addons.client.module.impl

import geiler.addons.client.render.ProjectedLabelRenderer
import geiler.addons.client.render.WorldTracer
import geiler.addons.client.entity.Nameplates
import geiler.addons.client.mining.MiningConditions
import geiler.addons.client.mining.MiningContext
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.ColorSetting
import geiler.addons.client.module.Module
import geiler.addons.client.module.SettingGroup
import geiler.addons.client.render.EspRenderer
import geiler.addons.client.render.GeilerAddonsRenderTypes
import geiler.addons.client.render.WorldRenderBuffer
import geiler.addons.client.utility.SkullTextures
import geiler.addons.client.utility.SkyblockEligibility
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.entity.EntityTypeTest
import java.util.Locale
import java.util.UUID

/**
 * Highlights the rare goblins that spawn for you, after SkyHanni's Golden Goblin Highlight: a Golden or Diamond
 * Goblin label that appears within ten seconds of your own spawn message is yours and gets a box (and an optional
 * line). Goblin Raid Superprotectrons are boxed too. Each label is paired to its body with the shared nameplate rule.
 */
class GoblinHighlighterModule private constructor(settings: Settings) : Module(
    "Goblin Highlighter",
    "Boxes your own Golden and Diamond Goblin and Goblin Raid Superprotectrons.",
    Category.MINING,
    false,
    settings.ownGoblin, settings.lineToGoblin, settings.goblinColor, settings.superprotectron, settings.superprotectronColor,
) {
    private val ownGoblin = settings.ownGoblin
    private val lineToGoblin = settings.lineToGoblin
    private val goblinColor = settings.goblinColor
    private val superprotectron = settings.superprotectron
    private val superprotectronColor = settings.superprotectronColor

    private class Marked(val bodyId: Int, val raid: Boolean)

    /** Pure bounded body latch for claimed Golden/Diamond Goblins and Superprotectrons. */
    class GoblinLatch(maxEntries: Int = MAX_LATCHED) {
        class Entry(val bodyUuid: UUID, val labelId: Int, val raid: Boolean)

        private val entries = BoundedIntMap<Entry>(maxEntries)

        fun size(): Int = entries.size

        fun containsBody(bodyId: Int): Boolean = bodyId in entries

        fun latch(bodyId: Int, bodyUuid: UUID, labelId: Int, raid: Boolean) =
            entries.put(bodyId, Entry(bodyUuid, labelId, raid))

        fun prune(keep: (Int, Entry) -> Boolean) = entries.prune(keep)

        fun clear() = entries.clear()

        fun entries(): Set<Map.Entry<Int, Entry>> = entries.entries()
    }

    private val diagnostics = moduleDiagnostics(Category.MINING, 8, 100L, 400)
    private var marked: List<Marked> = emptyList()
    private val latchedBodies = GoblinLatch(MAX_LATCHED)
    private var lastLevel: Any? = null
    private val ownLabelIds = HashSet<Int>()
    private val seenLabelIds = HashSet<Int>()
    private val unresolvedLogged = HashSet<Int>()
    private var spawnMessageNanos = Long.MIN_VALUE / 2
    private var tick = 0L
    private var spawnMessages = 0L
    private var claimed = 0L

    init {
        group(SettingGroup("Rare Goblins", ownGoblin, lineToGoblin, goblinColor), SettingGroup("Goblin Raid", superprotectron, superprotectronColor))
    }

    private fun settingsText(): String =
        "own=${ownGoblin.value()};line=${lineToGoblin.value()};superprotectron=${superprotectron.value()}"

    override fun onEnable() {
        reset()
        diagnostics.enable(settingsText())
    }

    override fun onDisable() {
        reset()
        diagnostics.disable()
    }

    override fun onWorldChanged() = reset()

    private fun reset() {
        marked = emptyList()
        latchedBodies.clear()
        ownLabelIds.clear()
        seenLabelIds.clear()
        unresolvedLogged.clear()
        spawnMessageNanos = Long.MIN_VALUE / 2
    }

    fun onChatMessage(plain: String) {
        if (!isEnabled()) return
        if (!MiningConditions.isGoldenGoblinSpawn(plain) && !MiningConditions.isDiamondGoblinSpawn(plain)) return
        spawnMessageNanos = System.nanoTime()
        spawnMessages++
        diagnostics.event("SPAWN_MESSAGE count=$spawnMessages")
    }

    fun tick() {
        if (!isEnabled()) return
        val mc = Minecraft.getInstance()
        diagnostics.advance()
        tick++
        val level = mc.level
        if (level !== lastLevel) {
            lastLevel = level
            reset()
        }
        if (level == null || mc.player == null || !MiningContext.inMiningIsland()) {
            reset()
            return
        }
        if (tick % SCAN_TICKS != 0L) return
        val now = System.nanoTime()
        val latchedLabels = HashSet<Int>(latchedBodies.size())
        latchedBodies.prune { bodyId, entry ->
            if ((entry.raid && !superprotectron.value()) || (!entry.raid && !ownGoblin.value())) {
                false
            } else {
                val body = level.getEntity(bodyId)
                val label = level.getEntity(entry.labelId)
                val valid = body != null && !body.isRemoved && body.isAlive && body.uuid == entry.bodyUuid &&
                    label != null && !label.isRemoved && label.isAlive &&
                    isUnderLabel(label.x - body.x, label.y - body.y, label.z - body.z)
                if (valid) latchedLabels.add(entry.labelId)
                valid
            }
        }
        val live = HashSet<Int>()
        for (entity in level.entitiesForRendering()) {
            if (entity !is ArmorStand) continue
            val name = entity.customName?.string ?: continue
            live.add(entity.id)
            val rare = ownGoblin.value() && MiningConditions.isGoblinLabel(name)
            val raid = superprotectron.value() && MiningConditions.isSuperprotectronLabel(name)
            if (!rare && !raid) continue
            if (rare && seenLabelIds.add(entity.id) && now - spawnMessageNanos <= CLAIM_WINDOW_NANOS) {
                ownLabelIds.add(entity.id)
                claimed++
                diagnostics.event("GOBLIN_CLAIMED label=\"${name.take(40)}\" claimed=$claimed")
            } else if (rare) {
                seenLabelIds.add(entity.id)
            }
            if (rare && entity.id !in ownLabelIds) continue
            if (entity.id in latchedLabels) continue
            val body = bodyFor(level, entity, mc.player) ?: run {
                if (unresolvedLogged.add(entity.id)) {
                    diagnostics.event("BODY_UNRESOLVED label=\"${name.take(40)}\" nearby=${nearbyTypes(level, entity)}")
                }
                null
            } ?: continue
            latchedBodies.latch(body.id, body.uuid, entity.id, raid)
            // The skin hash is evidence for a future texture allow-list; no verified goblin hashes are known yet.
            if (body is Player) diagnostics.event("BODY_LATCHED label=\"${name.take(40)}\" skin=${skinHash(body)}")
            latchedLabels.add(entity.id)
        }
        ownLabelIds.retainAll { it in live || it in latchedLabels }
        seenLabelIds.retainAll { it in live || it in latchedLabels }
        unresolvedLogged.retainAll(live)
        marked = latchedBodies.entries().map { (bodyId, entry) -> Marked(bodyId, entry.raid) }
        diagnostics.statusOnChange {
            "marked=${marked.size} own=${ownLabelIds.size} spawnMessages=$spawnMessages claimed=$claimed"
        }
    }

    /**
     * Goblins are player-model NPCs, so NPC players count as bodies, never real players or the local player. The body
     * must stand right under its label (see [isUnderLabel]); a merely nearby mob or NPC is never boxed.
     */
    private fun bodyFor(level: ClientLevel, label: ArmorStand, self: Entity?): Entity? {
        val nearby = level.getEntities(
            EntityTypeTest.forClass(LivingEntity::class.java),
            label.boundingBox.inflate(BODY_SEARCH),
        ) {
            isEligibleBody(
                isArmorStand = it is ArmorStand,
                isSelf = it === self,
                isPlayer = it is Player,
                uuid = it.uuid,
                alreadyLatched = latchedBodies.containsBody(it.id),
            ) && isUnderLabel(label.x - it.x, label.y - it.y, label.z - it.z) && Nameplates.hasBody(it)
        }
        return nearby.minByOrNull { (label.x - it.x) * (label.x - it.x) + (label.z - it.z) * (label.z - it.z) }
    }

    private fun skinHash(player: Player): String {
        val value = player.gameProfile.properties().get("textures").firstOrNull()?.value()
        return SkullTextures.textureHash(value) ?: "none"
    }

    private fun nearbyTypes(level: ClientLevel, label: ArmorStand): String =
        level.getEntities(
            EntityTypeTest.forClass(Entity::class.java),
            label.boundingBox.inflate(BODY_SEARCH),
        ) { it !== label }.take(6).joinToString(",") {
            "${it.type}@${"%.1f".format(Locale.ROOT, it.position().distanceTo(label.position()))}"
        }

    fun render(context: LevelRenderContext) {
        if (!isEnabled() || marked.isEmpty()) return
        val client = Minecraft.getInstance()
        val level = client.level ?: return
        val camera = client.gameRenderer.mainCamera()
        val cam = camera.position()
        val buffer = WorldRenderBuffer.current()
        val pose = context.poseStack()
        for (mark in marked) {
            val entity = level.getEntity(mark.bodyId)?.takeIf { !it.isRemoved && it.isAlive } ?: continue
            val box = ProjectedLabelRenderer.entityBox(entity)
            val color = if (mark.raid) superprotectronColor.opaqueArgb() else goblinColor.opaqueArgb()
            EspRenderer.renderBox(
                pose, buffer, box.minX - cam.x, box.minY - cam.y, box.minZ - cam.z,
                box.xsize, box.ysize, box.zsize, (color and 0x00FFFFFF) or FILL_ALPHA, color, LINE_WIDTH,
            )
            if (!mark.raid && lineToGoblin.value()) {
                WorldTracer.draw(pose, buffer, box.center, color, LINE_WIDTH)
            }
        }
        GeilerAddonsRenderTypes.endBatches(buffer)
    }

    private class Settings {
        val ownGoblin = BooleanSetting("Highlight Your Goblin", true)
        val lineToGoblin = BooleanSetting("Line To Goblin", false)
        val goblinColor = ColorSetting("Goblin Color", 85, 255, 85, 255)
        val superprotectron = BooleanSetting("Highlight Superprotectron", true)
        val superprotectronColor = ColorSetting("Superprotectron Color", 255, 85, 85, 255)
    }

    companion object {
        private const val SCAN_TICKS = 5L
        private const val BODY_SEARCH = 3.0
        private const val CLAIM_WINDOW_NANOS = 10_000_000_000L
        const val MAX_LATCHED = 512
        private const val FILL_ALPHA = 0x40000000
        private const val LINE_WIDTH = 3.0f

        /** A label floats 1 to 4 blocks over its body's feet and within a block of it sideways; offsets are label minus body. */
        @JvmStatic
        fun isUnderLabel(dx: Double, dy: Double, dz: Double): Boolean =
            dx * dx + dz * dz <= 1.0 && dy in 0.5..4.0

        @JvmStatic
        fun isEligibleBody(
            isArmorStand: Boolean,
            isSelf: Boolean,
            isPlayer: Boolean,
            uuid: UUID?,
            alreadyLatched: Boolean,
        ): Boolean {
            if (isArmorStand || isSelf || alreadyLatched) return false
            if (isPlayer && SkyblockEligibility.isRealPlayer(uuid)) return false
            return true
        }

        @JvmField
        val INSTANCE = GoblinHighlighterModule(Settings())
    }
}
