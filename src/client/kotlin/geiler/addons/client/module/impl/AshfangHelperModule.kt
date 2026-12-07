package geiler.addons.client.module.impl

import geiler.addons.client.crimson.AshfangRules
import geiler.addons.client.hud.HudElement
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.location.Island
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.render.EspRenderer
import geiler.addons.client.render.GeilerAddonsRenderTypes
import geiler.addons.client.render.ProjectedLabelRenderer
import geiler.addons.client.render.WorldRenderBuffer
import geiler.addons.client.tree.ChatText
import geiler.addons.client.utility.SkullTextures
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.level.entity.EntityTypeTest
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.Locale
import java.util.UUID

/** Ashfang fight helpers: blaze boxes, gravity orbs, blazing souls, hiding clutter and two timers. */
class AshfangHelperModule private constructor(private val spec: ModuleSettingsSpec.Spec) : Module(
    "Ashfang Helper",
    "Helps with the Ashfang fight on the Crimson Isle.",
    Category.COMBAT,
    false,
    *spec.settings.toTypedArray(),
) {
    private val highlightBlazes = spec.toggle("highlightBlazes")
    private val freezeCooldown = spec.toggle("freezeCooldown")
    private val resetTime = spec.toggle("resetTime")
    private val gravityOrbs = spec.toggle("gravityOrbs")
    private val gravityColor = spec.color("gravityColor")
    private val blazingSouls = spec.toggle("blazingSouls")
    private val soulColor = spec.color("soulColor")
    private val hideParticles = spec.toggle("hideParticles")
    private val hideFullNames = spec.toggle("hideFullNames")
    private val hideDamageSplash = spec.toggle("hideDamageSplash")

    private val diagnostics = moduleDiagnostics(Category.COMBAT, 8, 100L, 300)
    private val tracker = LabeledMobTracker { name -> AshfangRules.tag(ChatText.plain(name.string)) }
    private val orbs = ArrayList<ArmorStand>()
    private val souls = ArrayList<ArmorStand>()
    private val hiddenLabels = HashSet<Int>()
    private val seenBlazes = HashSet<Int>()
    private val standCache = StandHeadCache(MAX_SEEN)
    private val hideCache = HideDecisionCache(MAX_HIDE_CACHE)
    private val bossLatch = BossLatch()
    private val clock = AshfangRules.ResetClock()
    private var boss: Entity? = null
    private var lastLevel: ClientLevel? = null
    private var frozenUntilMs = 0L
    private var ticks = 0
    private var freezes = 0
    private var hidden = 0L

    val freezeHud: HudElement = Timer("ashfang_freeze", "Ashfang Freeze Cooldown", freezeCooldown, "§cAshfang Freeze: §a3.0s") {
        val left = frozenUntilMs - System.currentTimeMillis()
        if (left > 0) "§cAshfang Freeze: §a${seconds(left)}" else null
    }

    val resetHud: HudElement = Timer("ashfang_reset", "Ashfang Reset Time", resetTime, "§cAshfang next reset in: §b46.1s") {
        clock.remainingMs(System.currentTimeMillis())?.let {
            "§cAshfang next reset in: " + if (it == 0L) "§aNow!" else "§b${seconds(it)}"
        }
    }

    init {
        group(*spec.groups.toTypedArray())
    }

    /** The fight helpers only act while Ashfang is loaded and alive. */
    private val fighting: Boolean get() = isActive() && boss != null

    override fun isActive(): Boolean = isEnabled() && HypixelModApi.currentIsland() == Island.CRIMSON_ISLE

    override fun inactiveReason(): String? {
        if (!isEnabled() || isActive()) return null
        return HypixelModApi.reasonNotOn(Island.CRIMSON_ISLE)
    }

    override fun onEnable() {
        reset()
        diagnostics.enable(
            "blazes=${highlightBlazes.value()} freeze=${freezeCooldown.value()} reset=${resetTime.value()} " +
                "orbs=${gravityOrbs.value()} souls=${blazingSouls.value()} hideParticles=${hideParticles.value()} " +
                "hideNames=${hideFullNames.value()} hideDamage=${hideDamageSplash.value()}",
        )
    }

    override fun onDisable() {
        reset()
        diagnostics.disable()
    }

    override fun onWorldChanged() = reset()

    private fun reset() {
        tracker.clear()
        orbs.clear()
        souls.clear()
        hiddenLabels.clear()
        seenBlazes.clear()
        standCache.clear()
        hideCache.clear()
        bossLatch.clear()
        clock.clear()
        boss = null
        frozenUntilMs = 0L
        ticks = 0
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val client = Minecraft.getInstance()
        val level = client.level
        val player = client.player
        if (level !== lastLevel) {
            lastLevel = level
            reset()
        }
        if (level == null || player == null || !isActive()) {
            if (boss != null || standCache.size() > 0 || hideCache.size() > 0) reset()
            return
        }
        if (++ticks >= SCAN_TICKS) {
            ticks = 0
            scan(level, player.position())
        }
        diagnostics.status {
            "active=true boss=${boss != null} blazes=${tracker.sightings.size} orbs=${orbs.size} souls=${souls.size} " +
                "freezes=$freezes hiddenFrames=$hidden scan=${tracker.lastScan} suppressedEvents=$it"
        }
    }

    private fun scan(level: ClientLevel, at: Vec3) {
        val player = Minecraft.getInstance().player ?: return
        tracker.scan(level, player, SCAN_RANGE)
        val trackerBoss = tracker.sightings.firstOrNull { it.tag.blaze == null }?.body
        val previous = boss
        val found = if (trackerBoss != null) {
            bossLatch.latch(trackerBoss.id, trackerBoss.uuid)
            trackerBoss
        } else {
            bossLatch.resolve { id, uuid ->
                level.getEntity(id)?.takeIf { !it.isRemoved && it.isAlive && it.uuid == uuid }
            }
        }
        if (found == null && previous != null) {
            // A boss that vanished next to the player died; one that left the loaded area keeps the clock.
            if (previous.position().distanceTo(at) < SCAN_RANGE / 2) clock.clear()
            diagnostics.event("BOSS_LOST")
        } else if (found != null && previous == null) {
            diagnostics.event("BOSS_FOUND distance=${found.position().distanceTo(at).toInt()}")
        }
        boss = found
        hiddenLabels.clear()
        orbs.clear()
        souls.clear()
        if (found == null) {
            standCache.clear()
            return
        }
        for (sighting in tracker.sightings) {
            if (sighting.tag.blaze == null) continue
            if (sighting.tag.fullHealth) hiddenLabels.add(sighting.label.id)
            if (seenBlazes.size < MAX_SEEN && seenBlazes.add(sighting.body.id)) {
                clock.blazeSeen(System.currentTimeMillis())
                diagnostics.event("BLAZE ${sighting.tag.blaze} resetMs=${clock.remainingMs(System.currentTimeMillis())}")
            }
        }
        standCache.prune { standId, uuid ->
            level.getEntity(standId)?.let { !it.isRemoved && it.isAlive && it.uuid == uuid } == true
        }
        val area = AABB.ofSize(at, SCAN_RANGE, SCAN_RANGE, SCAN_RANGE)
        for (stand in level.getEntities(EntityTypeTest.forClass(ArmorStand::class.java), area) { true }) {
            val head = stand.getItemBySlot(EquipmentSlot.HEAD)
            when (standCache.classify(stand.id, stand.uuid, head) {
                when (SkullTextures.textureHash(head)) {
                    ORB_TEXTURE -> StandHeadCache.Kind.ORB
                    SOUL_TEXTURE -> StandHeadCache.Kind.SOUL
                    else -> StandHeadCache.Kind.NONE
                }
            }) {
                StandHeadCache.Kind.ORB -> orbs.add(stand)
                StandHeadCache.Kind.SOUL -> souls.add(stand)
                StandHeadCache.Kind.NONE -> {}
            }
        }
    }

    fun onChatMessage(plain: String) {
        if (!fighting || !AshfangRules.isFreeze(plain)) return
        frozenUntilMs = System.currentTimeMillis() + AshfangRules.FREEZE_MS
        freezes++
        diagnostics.event("FREEZE count=$freezes")
    }

    /** Server particles, dropped for the whole fight. */
    fun hidesParticles(): Boolean = fighting && hideParticles.value()

    /** Entities left out of the visible set: damage numbers, glowstone effect stands and full-health blaze names. */
    fun shouldHide(entity: Entity): Boolean {
        if (entity !is ArmorStand || !fighting) return false
        val nameRef = entity.customName
        val headRef = entity.getItemBySlot(EquipmentSlot.HEAD)
        val fullName = entity.id in hiddenLabels
        val settingsBits = (if (hideFullNames.value()) 1 else 0) or
            (if (hideDamageSplash.value()) 2 else 0) or
            (if (hideParticles.value()) 4 else 0)
        val hide = hideCache.getOrCompute(entity.id, entity.uuid, nameRef, headRef, fullName, settingsBits) {
            (hideFullNames.value() && fullName) ||
                (hideDamageSplash.value() && nameRef?.let { geiler.addons.client.combat.DamageSplash.matches(ChatText.plain(it.string)) } == true) ||
                (hideParticles.value() && EquipmentSlot.entries.any { entity.getItemBySlot(it).hoverName.string == "Glowstone" })
        }
        if (hide) hidden++
        return hide
    }

    fun render(context: LevelRenderContext) {
        if (!fighting) return
        val cam = Minecraft.getInstance().gameRenderer.mainCamera().position()
        val pose = context.poseStack()
        val buffer = WorldRenderBuffer.current()
        if (highlightBlazes.value()) {
            for (sighting in tracker.sightings) {
                val blaze = sighting.tag.blaze ?: continue
                if (sighting.body.isRemoved) continue
                val box = ProjectedLabelRenderer.entityBox(sighting.body)
                EspRenderer.renderBox(
                    pose, buffer, box.minX - cam.x, box.minY - cam.y, box.minZ - cam.z, box.xsize, box.ysize, box.zsize,
                    (BLAZE_ALPHA shl 24) or blaze.color, (0xFF shl 24) or blaze.color, LINE_WIDTH, true,
                )
            }
        }
        if (blazingSouls.value()) {
            for (soul in souls) {
                if (soul.isRemoved) continue
                val at = ProjectedLabelRenderer.entityBox(soul)
                EspRenderer.renderBox(
                    pose, buffer, at.center.x - SOUL_SIZE / 2 - cam.x, at.minY + SOUL_LIFT - cam.y,
                    at.center.z - SOUL_SIZE / 2 - cam.z, SOUL_SIZE, SOUL_SIZE, SOUL_SIZE,
                    soulColor.argb(), soulColor.opaqueArgb(), LINE_WIDTH,
                )
            }
        }
        if (gravityOrbs.value()) {
            for (orb in orbs) {
                if (orb.isRemoved) continue
                val at = ProjectedLabelRenderer.entityBox(orb)
                val x = at.center.x - cam.x
                val z = at.center.z - cam.z
                val bottom = at.minY - ORB_DEPTH - cam.y
                EspRenderer.renderFlatArea(pose, buffer, x, bottom, z, ORB_RADIUS, 0.0, false, gravityColor.argb(), false)
                for (ring in 0..ORB_RINGS) {
                    EspRenderer.renderRing(
                        pose, buffer, x, bottom + ORB_HEIGHT * ring / ORB_RINGS, z, ORB_RADIUS.toFloat(),
                        gravityColor.opaqueArgb(), LINE_WIDTH, false,
                    )
                }
            }
        }
        GeilerAddonsRenderTypes.endBatches(buffer)
    }

    fun renderHud(graphics: GuiGraphicsExtractor) {
        if (!fighting) return
        val client = Minecraft.getInstance()
        val player = client.player ?: return
        if (client.gui.hud.isHidden()) return
        val camera = client.gameRenderer.mainCamera()
        fun label(entity: ArmorStand, text: String) {
            if (entity.isRemoved) return
            val distance = player.distanceTo(entity).toDouble()
            if (distance >= AshfangRules.LABEL_RANGE) return
            val at = ProjectedLabelRenderer.entityBox(entity)
            ProjectedLabelRenderer.drawFloatingText(
                graphics, camera, client.font, Vec3(at.center.x, at.minY + LABEL_LIFT, at.center.z), text,
                AshfangRules.distanceColor(distance), 1.0f,
            )
        }
        if (blazingSouls.value()) souls.forEach { label(it, "Blazing Soul") }
        if (gravityOrbs.value()) orbs.forEach { label(it, "Gravity Orb") }
    }

    private fun seconds(ms: Long): String = String.format(Locale.ROOT, "%.1fs", ms / 1000.0)

    private inner class Timer(
        private val key: String,
        private val title: String,
        private val toggle: BooleanSetting,
        private val sample: String,
        private val line: () -> String?,
    ) : HudElement {
        override fun id(): String = key

        override fun displayName(): String = title

        override fun module(): Module = this@AshfangHelperModule

        override fun hudIslands(): Set<Island> = setOf(Island.CRIMSON_ISLE)

        override fun editorListed(): Boolean = toggle.value()

        override fun visible(): Boolean = toggle.value() && fighting && line() != null

        override fun width(font: Font?): Int = font!!.width(line() ?: sample)

        override fun height(font: Font?): Int = font!!.lineHeight

        override fun render(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int) =
            graphics.text(font, line() ?: sample, x, y, -1)

        override fun renderPreview(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int) =
            graphics.text(font, line() ?: sample, x, y, -1)
    }

    /** Latches the Ashfang boss by entity ID and UUID across brief nameplate blips. */
    class BossLatch {
        var entityId: Int = -1
            private set
        var entityUuid: UUID? = null
            private set

        fun latch(id: Int, uuid: UUID) {
            entityId = id
            entityUuid = uuid
        }

        fun <E : Any> resolve(lookup: (Int, UUID) -> E?): E? {
            val uuid = entityUuid ?: return null
            if (entityId < 0) return null
            val resolved = lookup(entityId, uuid)
            if (resolved == null) clear()
            return resolved
        }

        fun clear() {
            entityId = -1
            entityUuid = null
        }
    }

    /** Bounded skull-head cache for Ashfang orbs, souls, and negative-cached non-matching stands. */
    class StandHeadCache(maxEntries: Int = MAX_SEEN) {
        enum class Kind { ORB, SOUL, NONE }
        private class Entry(val uuid: UUID, val headRef: Any?, val kind: Kind)

        private val entries = BoundedIntMap<Entry>(maxEntries)

        fun size(): Int = entries.size

        fun clear() = entries.clear()

        fun prune(keep: (Int, UUID) -> Boolean) = entries.prune { id, e -> keep(id, e.uuid) }

        fun classify(entityId: Int, uuid: UUID, headRef: Any?, compute: () -> Kind): Kind {
            val cached = entries[entityId]
            if (cached != null && cached.uuid == uuid && cached.headRef === headRef) return cached.kind
            val kind = compute()
            entries.put(entityId, Entry(uuid, headRef, kind))
            return kind
        }
    }

    /** Bounded `shouldHide` cache keyed by entity identity, name reference, head reference, and settings state. */
    class HideDecisionCache(maxEntries: Int = MAX_HIDE_CACHE) {
        private class Entry(
            val uuid: UUID,
            val nameRef: Any?,
            val headRef: Any?,
            val fullName: Boolean,
            val settingsMask: Int,
            val hide: Boolean,
        )

        private val entries = BoundedIntMap<Entry>(maxEntries)

        fun size(): Int = entries.size

        fun clear() = entries.clear()

        fun getOrCompute(
            entityId: Int,
            uuid: UUID,
            nameRef: Any?,
            headRef: Any?,
            fullName: Boolean,
            settingsMask: Int,
            compute: () -> Boolean,
        ): Boolean {
            val cached = entries[entityId]
            if (cached != null && cached.uuid == uuid && cached.nameRef === nameRef &&
                cached.headRef === headRef && cached.fullName == fullName && cached.settingsMask == settingsMask
            ) {
                return cached.hide
            }
            val result = compute()
            entries.put(entityId, Entry(uuid, nameRef, headRef, fullName, settingsMask, result))
            return result
        }
    }

    companion object {
        private const val SCAN_TICKS = 4
        private const val SCAN_RANGE = 64.0
        const val MAX_SEEN = 512
        const val MAX_HIDE_CACHE = 1024
        private const val LINE_WIDTH = 2.0f
        private const val BLAZE_ALPHA = 40
        private const val SOUL_SIZE = 0.7
        private const val SOUL_LIFT = 1.4
        private const val ORB_RADIUS = 3.5
        private const val ORB_HEIGHT = 4.5
        private const val ORB_DEPTH = 2.0
        private const val ORB_RINGS = 3
        private const val LABEL_LIFT = 2.5

        /** SkyHanni-REPO `constants/Skulls.json` (MIT) `ASHFANG_*` heads, as skin hashes. */
        private const val SOUL_TEXTURE = "8287b397daf9516a0bd76f5f1b7bf979515df3d5d833e0635fa68b37ee082212"
        private const val ORB_TEXTURE = "6de3564d5f2056a7e17e96419218b4213848a2f4d2b5fe035b7460c986e6f48c"

        @JvmField
        val INSTANCE = AshfangHelperModule(ModuleSettingsSpec.of("Ashfang Helper"))
    }
}
