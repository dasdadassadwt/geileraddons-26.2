package geiler.addons.client.dungeon.secretroutes

import geiler.addons.client.gui.GuiTheme
import geiler.addons.client.render.EspRenderer
import geiler.addons.client.render.GeilerAddonsRenderTypes
import geiler.addons.client.render.ProjectedLabelRenderer
import geiler.addons.client.render.WorldRenderBuffer
import geiler.addons.client.render.WorldTracer
import geiler.addons.client.utility.ClientChunks
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleOptions
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.Vec3
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Renders active Secret Routes geometry (boxes, lever selection shapes, path lines/particles,
 * ender pearl aim rays, tracers) through [EspRenderer] and [WorldTracer], and projects world
 * text labels exclusively through [ProjectedLabelRenderer.drawFloatingText].
 */
class SecretRouteRenderer {
    data class CategoryStyle(
        val enabled: Boolean,
        val filled: Boolean,
        val lineWidth: Float,
        val primaryArgb: Int,
        val nextStepArgb: Int,
        val textEnabled: Boolean,
        val numbered: Boolean,
        val textArgb: Int,
        val textScale: Float,
    )

    data class RenderStyle(
        val wholeRoute: Boolean,
        val visibleSteps: Int,
        val allSteps: Boolean,
        val allSecrets: Boolean,
        val lineType: String,
        val lineColorArgb: Int,
        val lineWidth: Float,
        val throughWalls: Boolean,
        val particleType: String,
        val particleDensity: Double,
        val particleTickInterval: Int,
        val filledBoxAlpha: Float,
        /** One switch for both tracers (to the current secret and the etherwarp target); color follows the target type. */
        val tracers: Boolean,
        val tracerWidth: Float,
        val etherwarps: CategoryStyle,
        val mines: CategoryStyle,
        val levers: CategoryStyle,
        val superbooms: CategoryStyle,
        val bonzoStaffs: CategoryStyle,
        val pearls: CategoryStyle,
        val pearlLineArgb: Int,
        val pearlLineWidth: Float,
        val secretInteract: CategoryStyle,
        val secretItem: CategoryStyle,
        val secretBat: CategoryStyle,
        val startTextEnabled: Boolean,
        val startTextArgb: Int,
        val startTextScale: Float,
        val exitTextEnabled: Boolean,
        val exitTextArgb: Int,
        val exitTextScale: Float,
    )

    /** The secret tracer takes the color of the secret it points at. */
    private fun secretTracerArgb(style: RenderStyle, type: SecretRouteCatalog.SecretType?): Int = when (type) {
        SecretRouteCatalog.SecretType.ITEM -> style.secretItem.primaryArgb
        SecretRouteCatalog.SecretType.BAT -> style.secretBat.primaryArgb
        SecretRouteCatalog.SecretType.EXITROUTE -> style.exitTextArgb
        else -> style.secretInteract.primaryArgb
    }

    private data class WorldLabel(val pos: Vec3, val text: String, val argb: Int, val scale: Float)

    private val pendingLabels = ArrayList<WorldLabel>(64)
    private var particleTickCounter = 0

    var lastBoxesDrawn = 0
        private set
    var lastLinesDrawn = 0
        private set
    var lastLabelsDrawn = 0
        private set

    fun tickParticles(client: Minecraft, session: SecretRouteSession, style: RenderStyle) {
        if (style.lineType != "PARTICLES") return
        val level = client.level ?: return
        val room = session.activeRoom() ?: return
        val step = session.currentStep() ?: return
        if (step.locations.size < 2) return
        val interval = style.particleTickInterval.coerceAtLeast(1)
        if (++particleTickCounter < interval) return
        particleTickCounter = 0

        val particle = resolveParticle(style.particleType)
        val density = style.particleDensity.coerceIn(0.5, 6.0)
        val worldPoints = step.locations.map { room.toWorld(it) }
        var emitted = 0
        for (i in 0 until worldPoints.size - 1) {
            if (emitted >= MAX_PARTICLES_PER_INTERVAL) break
            val a = worldPoints[i]
            val b = worldPoints[i + 1]
            val dx = (b.x - a.x).toDouble()
            val dy = (b.y - a.y).toDouble()
            val dz = (b.z - a.z).toDouble()
            val dist = sqrt(dx * dx + dy * dy + dz * dz)
            val count = max(1, ceil(dist * density).toInt()).coerceAtMost(96)
            for (p in 0..count) {
                if (emitted++ >= MAX_PARTICLES_PER_INTERVAL) break
                val t = p.toDouble() / count.toDouble()
                level.addParticle(
                    particle, true, true,
                    a.x + 0.5 + dx * t, a.y + 0.5 + dy * t, a.z + 0.5 + dz * t,
                    0.0, 0.0, 0.0,
                )
            }
        }
    }

    fun renderWorld(context: LevelRenderContext, session: SecretRouteSession, style: RenderStyle) {
        pendingLabels.clear()
        lastBoxesDrawn = 0
        lastLinesDrawn = 0
        val client = Minecraft.getInstance()
        val level = client.level ?: return
        val room = session.activeRoom() ?: return
        val camera = client.gameRenderer.mainCamera().position()
        val pose = context.poseStack()
        val buffers = WorldRenderBuffer.current()
        val depthTested = !style.throughWalls
        val fillAlpha = (style.filledBoxAlpha.coerceIn(0f, 1f) * 255f).toInt()

        var drew = false

        fun drawBox(pos: BlockPos, argb: Int, filled: Boolean, lineWidth: Float, label: String?, textArgb: Int, textScale: Float, shiftLabelCenter: Boolean) {
            val fill = if (filled) GuiTheme.withAlpha(argb, fillAlpha) else 0
            val outline = if (filled) 0 else argb
            EspRenderer.renderBox(
                pose, buffers,
                pos.x - camera.x, pos.y - camera.y, pos.z - camera.z,
                1.0, 1.0, 1.0,
                fill, outline, lineWidth, depthTested,
            )
            lastBoxesDrawn++
            drew = true
            if (label != null) {
                val lp = if (shiftLabelCenter) Vec3(pos.x + 0.5, pos.y + 0.5, pos.z + 0.5) else Vec3(pos.x + 0.5, pos.y + 1.05, pos.z + 0.5)
                pendingLabels.add(WorldLabel(lp, label, textArgb, textScale))
            }
        }

        fun drawLever(pos: BlockPos, argb: Int, filled: Boolean, lineWidth: Float, label: String?, textArgb: Int, textScale: Float) {
            if (!ClientChunks.isLoaded(level, pos)) return
            val state = level.getBlockState(pos)
            if (!state.`is`(Blocks.LEVER)) return
            val shape = state.getShape(level, pos)
            val bounds = if (shape.isEmpty) net.minecraft.world.phys.AABB(pos) else shape.bounds().move(pos)
            val fill = if (filled) GuiTheme.withAlpha(argb, fillAlpha) else 0
            val outline = if (filled) 0 else argb
            EspRenderer.renderBox(
                pose, buffers,
                bounds.minX - camera.x, bounds.minY - camera.y, bounds.minZ - camera.z,
                bounds.xsize, bounds.ysize, bounds.zsize,
                fill, outline, lineWidth, depthTested,
            )
            lastBoxesDrawn++
            drew = true
            if (label != null) {
                pendingLabels.add(
                    WorldLabel(Vec3((bounds.minX + bounds.maxX) * 0.5, bounds.maxY + 0.15, (bounds.minZ + bounds.maxZ) * 0.5), label, textArgb, textScale),
                )
            }
        }

        // 1. All Secrets mode (from secretlocations.json)
        if (style.allSecrets && !room.isBossPredev) {
            for (entry in SecretRouteCatalog.secretLocationsFor(room.srmName)) {
                if (session.collectedAllSecrets.contains(entry.pos)) continue
                val world = room.toWorld(entry.pos)
                val name = entry.secretName
                val (s, label, lever) = when {
                    name.contains("Chest", ignoreCase = true) || name.contains("Wither Essence", ignoreCase = true) -> Triple(style.secretInteract, "Interact", false)
                    name.contains("Bat", ignoreCase = true) -> Triple(style.secretBat, "Bat", false)
                    name.contains("Lever", ignoreCase = true) -> Triple(style.levers, "Lever", true)
                    name.contains("Item", ignoreCase = true) -> Triple(style.secretItem, "Item", false)
                    else -> continue
                }
                if (!s.enabled) continue
                val text = if (s.textEnabled) label else null
                if (lever) drawLever(world, s.primaryArgb, s.filled, s.lineWidth, text, s.textArgb, s.textScale)
                else drawBox(world, s.primaryArgb, s.filled, s.lineWidth, text, s.textArgb, s.textScale, true)
            }
        }

        // 2. Active route steps
        val steps = session.currentSteps()
        val currentIdx = session.currentStepIndex
        if (steps.isNotEmpty() && currentIdx in steps.indices) {
            val endExclusive = if (style.wholeRoute || style.allSteps) steps.size
            else (currentIdx + style.visibleSteps.coerceIn(1, 5)).coerceAtMost(steps.size)

            // Player-to-Secret tracer (drawn once for active step)
            if (style.tracers) {
                val target = session.currentSecretWorldPos()
                if (target != null) {
                    WorldTracer.draw(
                        pose, buffers,
                        Vec3(target.x + 0.5, target.y + 0.5, target.z + 0.5),
                        secretTracerArgb(style, steps[currentIdx].secretType), style.tracerWidth, depthTested,
                    )
                    lastLinesDrawn++
                    drew = true
                }
            }

            for (stepIndex in currentIdx until endExclusive) {
                val step = steps[stepIndex]
                val isPrimary = stepIndex == currentIdx

                fun pickColor(cat: CategoryStyle) = if (isPrimary) cat.primaryArgb else cat.nextStepArgb

                // Etherwarps
                if (style.etherwarps.enabled) {
                    val cat = style.etherwarps
                    val color = pickColor(cat)
                    step.etherwarps.forEachIndexed { idx, rel ->
                        val world = room.toWorld(rel)
                        if (session.brokenBlocks.contains(world)) return@forEachIndexed
                        if (isPrimary && !style.wholeRoute && style.tracers && world == session.currentEtherwarpTarget) {
                            WorldTracer.draw(
                                pose, buffers,
                                Vec3(world.x + 0.5, world.y + 0.5, world.z + 0.5),
                                cat.primaryArgb, style.tracerWidth, depthTested,
                            )
                            lastLinesDrawn++
                        }
                        val label = if (cat.textEnabled) (if (cat.numbered) "etherwarp ${idx + 1}" else "etherwarp") else null
                        drawBox(world, color, cat.filled, cat.lineWidth, label, cat.textArgb, cat.textScale, false)
                    }
                }

                /** One marker category of this step: skips broken blocks, optionally more, and numbers the labels. */
                fun drawCategory(cat: CategoryStyle, positions: List<SecretRouteCatalog.Vec3i>, name: String, lever: Boolean = false, skipAir: Boolean = false) {
                    if (!cat.enabled) return
                    val color = pickColor(cat)
                    positions.forEachIndexed { idx, rel ->
                        val world = room.toWorld(rel)
                        if (session.brokenBlocks.contains(world)) return@forEachIndexed
                        if (skipAir && ClientChunks.isLoaded(level, world) && level.getBlockState(world).isAir) return@forEachIndexed
                        val label = if (cat.textEnabled) (if (cat.numbered) "$name ${idx + 1}" else name) else null
                        if (lever) drawLever(world, color, cat.filled, cat.lineWidth, label, cat.textArgb, cat.textScale)
                        else drawBox(world, color, cat.filled, cat.lineWidth, label, cat.textArgb, cat.textScale, false)
                    }
                }
                drawCategory(style.mines, step.mines, "mine", skipAir = true)
                drawCategory(style.levers, step.interacts, "Lever", lever = true)
                drawCategory(style.superbooms, step.tnts, "superboom")
                drawCategory(style.bonzoStaffs, step.bonzoStaffs, "bonzo staff")

                // Connecting path lines
                if (style.lineType == "LINES" && step.locations.size >= 2) {
                    var prev = room.toWorldDouble(step.locations[0].x.toDouble(), step.locations[0].y.toDouble(), step.locations[0].z.toDouble())
                    for (i in 1 until step.locations.size) {
                        val next = room.toWorldDouble(step.locations[i].x.toDouble(), step.locations[i].y.toDouble(), step.locations[i].z.toDouble())
                        EspRenderer.renderLine(
                            pose, buffers,
                            prev[0] + 0.5 - camera.x, prev[1] + 0.5 - camera.y, prev[2] + 0.5 - camera.z,
                            next[0] + 0.5 - camera.x, next[1] + 0.5 - camera.y, next[2] + 0.5 - camera.z,
                            style.lineColorArgb, style.lineWidth, depthTested,
                        )
                        lastLinesDrawn++
                        drew = true
                        prev = next
                    }
                }

                // Ender Pearls + 10-block aim rays
                if (style.pearls.enabled && step.pearls.isNotEmpty()) {
                    val cat = style.pearls
                    val color = pickColor(cat)
                    val fill = if (cat.filled) GuiTheme.withAlpha(color, fillAlpha) else 0
                    val outline = if (cat.filled) 0 else color
                    step.pearls.forEachIndexed { idx, pearl ->
                        val world = room.toWorldDouble(pearl.x, pearl.y, pearl.z)
                        val bx = world[0] - 0.25
                        val by = world[1]
                        val bz = world[2] - 0.25
                        EspRenderer.renderBox(
                            pose, buffers,
                            bx - camera.x, by - camera.y, bz - camera.z,
                            0.5, 1.0, 0.5,
                            fill, outline, cat.lineWidth, depthTested,
                        )
                        lastBoxesDrawn++
                        if (cat.textEnabled) {
                            val label = if (cat.numbered) "ender pearl ${idx + 1}" else "ender pearl"
                            pendingLabels.add(WorldLabel(Vec3(world[0], by + 1.15, world[2]), label, cat.textArgb, cat.textScale))
                        }
                        val yawDeg = room.relativeToActualYaw(pearl.yaw.toFloat()).toDouble() + 90.0
                        val yawRad = Math.toRadians(yawDeg)
                        val pitchRad = Math.toRadians(pearl.pitch)
                        val dx = -sin(yawRad) * cos(pitchRad)
                        val dy = -sin(pitchRad)
                        val dz = cos(yawRad) * cos(pitchRad)
                        val len = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-6)
                        val rayLen = 10.0
                        val sx = world[0]
                        val sy = by + 1.62
                        val sz = world[2]
                        EspRenderer.renderLine(
                            pose, buffers,
                            sx - camera.x, sy - camera.y, sz - camera.z,
                            sx + (dx / len) * rayLen - camera.x,
                            sy + (dy / len) * rayLen - camera.y,
                            sz + (dz / len) * rayLen - camera.z,
                            style.pearlLineArgb, style.pearlLineWidth, false,
                        )
                        lastLinesDrawn++
                        drew = true
                    }
                }

                // Current step secret box
                val secretLoc = step.secretLocation
                if (secretLoc != null) {
                    val world = room.toWorld(secretLoc)
                    when (step.secretType) {
                        SecretRouteCatalog.SecretType.INTERACT -> {
                            val cat = style.secretInteract
                            if (cat.enabled) drawBox(world, pickColor(cat), cat.filled, cat.lineWidth, if (cat.textEnabled) "Interact" else null, cat.textArgb, cat.textScale, true)
                        }
                        SecretRouteCatalog.SecretType.ITEM -> {
                            val cat = style.secretItem
                            if (cat.enabled) drawBox(world, pickColor(cat), cat.filled, cat.lineWidth, if (cat.textEnabled) "Item" else null, cat.textArgb, cat.textScale, true)
                        }
                        SecretRouteCatalog.SecretType.BAT -> {
                            val cat = style.secretBat
                            if (cat.enabled) drawBox(world, pickColor(cat), cat.filled, cat.lineWidth, if (cat.textEnabled) "Bat" else null, cat.textArgb, cat.textScale, true)
                        }
                        SecretRouteCatalog.SecretType.EXITROUTE -> {
                            if (stepIndex == steps.size - 1 && style.exitTextEnabled) {
                                pendingLabels.add(WorldLabel(Vec3(world.x + 0.5, world.y + 0.5, world.z + 0.5), "Exit", style.exitTextArgb, style.exitTextScale))
                            }
                        }
                        null -> Unit
                    }
                }

                // Start label on step 0's first location
                if (stepIndex == 0 && style.startTextEnabled && step.locations.isNotEmpty()) {
                    val startWorld = room.toWorld(step.locations[0])
                    pendingLabels.add(WorldLabel(Vec3(startWorld.x + 0.5, startWorld.y + 0.5, startWorld.z + 0.5), "Start", style.startTextArgb, style.startTextScale))
                }
            }
        }

        // 3. Locked chest lever highlight
        val lockedLever = session.lockedLeverWorldPos
        if (lockedLever != null && style.levers.enabled) {
            drawLever(
                lockedLever, style.levers.primaryArgb, style.levers.filled, style.levers.lineWidth,
                if (style.levers.textEnabled) (session.lockedLeverLabel ?: "Locked chest lever") else null,
                style.levers.textArgb, style.levers.textScale,
            )
        }

        if (drew) GeilerAddonsRenderTypes.endBatches(buffers)
    }

    fun renderLabels(graphics: GuiGraphicsExtractor) {
        lastLabelsDrawn = 0
        if (pendingLabels.isEmpty()) return
        val client = Minecraft.getInstance()
        val camera = client.gameRenderer.mainCamera()
        val font = client.font
        for (label in pendingLabels) {
            ProjectedLabelRenderer.drawFloatingText(graphics, camera, font, label.pos, label.text, label.argb, label.scale)
            lastLabelsDrawn++
        }
    }

    fun clear() {
        pendingLabels.clear()
        lastBoxesDrawn = 0
        lastLinesDrawn = 0
        lastLabelsDrawn = 0
        particleTickCounter = 0
    }

    companion object {
        /** One interval emits at most this many particles over all segments of the step (L-102). */
        private const val MAX_PARTICLES_PER_INTERVAL = 600

        /** Later route steps use the category color pulled 45% toward gray; alpha is kept. */
        @JvmStatic
        fun nextStepArgb(argb: Int): Int {
            fun dim(channel: Int) = (channel * 0.55f + 110 * 0.45f).toInt().coerceIn(0, 255)
            val a = argb ushr 24
            val r = dim((argb shr 16) and 0xFF)
            val g = dim((argb shr 8) and 0xFF)
            val b = dim(argb and 0xFF)
            return (a shl 24) or (r shl 16) or (g shl 8) or b
        }

        @JvmStatic
        fun resolveParticle(name: String?): ParticleOptions = when (name?.trim()?.uppercase(Locale.ROOT)) {
            "EXPLOSION" -> ParticleTypes.EXPLOSION
            "FIREWORK" -> ParticleTypes.FIREWORK
            "CRIT" -> ParticleTypes.CRIT
            "ENCHANTED_HIT" -> ParticleTypes.ENCHANTED_HIT
            "SMOKE" -> ParticleTypes.SMOKE
            "WITCH" -> ParticleTypes.WITCH
            "HAPPY_VILLAGER" -> ParticleTypes.HAPPY_VILLAGER
            "NOTE" -> ParticleTypes.NOTE
            "PORTAL" -> ParticleTypes.PORTAL
            "ENCHANT" -> ParticleTypes.ENCHANT
            "LAVA" -> ParticleTypes.LAVA
            "CLOUD" -> ParticleTypes.CLOUD
            "HEART" -> ParticleTypes.HEART
            else -> ParticleTypes.FLAME
        }
    }
}
