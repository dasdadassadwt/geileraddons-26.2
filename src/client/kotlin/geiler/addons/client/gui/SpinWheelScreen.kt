package geiler.addons.client.gui

import com.mojang.blaze3d.platform.NativeImage
import geiler.addons.GeilerAddons
import geiler.addons.client.module.impl.VisualModule
import geiler.addons.client.spin.GamblingRules
import geiler.addons.client.spin.SpinEntry
import geiler.addons.client.spin.SpinWheelRules
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.resources.Identifier
import java.util.Locale
import java.util.concurrent.ThreadLocalRandom
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * `/ga spin`: a lucky wheel with its entry editor. Click the wheel to spin. As `/ga roulette` it is a standard European
 * wheel (0-36, no editor) whose ball circles against it and settles in the winning pocket.
 */
internal class SpinWheelScreen(private val roulette: Boolean = false) : GamblingScreen(if (roulette) "Roulette" else "Lucky Wheel") {
    private val data get() = panel.data
    private val pockets = if (roulette) GamblingRules.roulettePockets() else null
    private val pocketColors = pockets?.map { pocketColor(it.name.toInt()) }?.toIntArray()

    override val entries: MutableList<SpinEntry> get() = pockets ?: panel.entries

    override fun entryColors(): IntArray = pocketColors ?: super.entryColors()

    private var rotation = 0.0
    private var spinFrom = 0.0
    private var spinTo = 0.0
    private var spinStart = 0L
    private var spinPointer = 0.0
    private var spinWindupMs = 0.0
    private var lastFrameNanos = 0L
    private var winner = -1
    private var ballAngle = 0.0
    private var ballRelative = 0.0
    private var ballShown = false

    private var wheelTexture: Identifier? = null
    private var hubTexture: Identifier? = null
    private var dimTexture: Identifier? = null
    private var dimFor = -1
    private var textureKey = ""

    override fun init() {
        diagnostics.enable("entries=${entries.size} style=${data.style} ${fx.flags()}")
    }

    private fun spinning(): Boolean = winner >= 0

    override fun running(): Boolean = spinning()

    // The roulette has no editor: its box sits off screen so no click reaches it.
    override fun panelBox(): IntArray = if (roulette) intArrayOf(-10_000, -10_000, 0) else layout().let { intArrayOf(it.panelX, it.panelY, it.panelH) }

    private fun pastel(): Boolean = panel.pastel()

    /** The Spin Wheel module is on: pointer on top and the toggled effects. */
    private fun fancy(): Boolean = fx.isEnabled()

    private fun pointerDeg(): Double = if (fancy() && !roulette) TOP_POINTER else 0.0

    // ---- layout ----

    private class Layout(val panelX: Int, val panelY: Int, val panelH: Int, val centerX: Int, val centerY: Int, val radius: Int)

    private fun layout(): Layout {
        val panelH = panel.height(height)
        val room = width - GamblingPanel.PANEL_W - 40
        // The fancy wheel needs room for the flapper above and the winner card below.
        val below = if (fancy()) SpinWheelEffects.CARD_HEIGHT + 30 else 50
        val radius = minOf(room / 2 - 8, (height - below - 20) / 2).coerceIn(50, 150)
        val total = GamblingPanel.PANEL_W + 16 + radius * 2 + 16
        val panelX = maxOf(6, (width - total) / 2)
        val centerY = if (fancy()) height / 2 - (below - 30) / 2 else height / 2
        if (roulette) {
            val size = minOf(width / 2 - 20, (height - below - 20) / 2).coerceIn(50, 150)
            return Layout(0, 0, 0, width / 2, centerY, size)
        }
        return Layout(panelX, (height - panelH) / 2, panelH, panelX + GamblingPanel.PANEL_W + 16 + radius, centerY, radius)
    }

    // ---- drawing ----

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        VisualModule.INSTANCE.refreshTheme()
        diagnostics.advance()
        val layout = layout()
        graphics.fill(0, 0, width, height, GuiTheme.DIALOG_SHADE)
        advanceSpin(layout)
        if (!roulette) drawEditor(graphics, mouseX, mouseY)
        drawWheel(graphics, layout)
        effects.drawConfetti(graphics)
    }

    private fun advanceSpin(layout: Layout) {
        val now = System.nanoTime()
        val dtMs = if (lastFrameNanos == 0L) 0f else Math.min(100f, (now - lastFrameNanos) / 1_000_000f)
        lastFrameNanos = now
        val before = rotation
        val beforeBall = ballRelative
        if (spinning()) {
            val elapsed = (System.currentTimeMillis() - spinStart).toDouble()
            rotation = SpinWheelRules.spinRotation(spinFrom, spinTo, elapsed, SPIN_MS.toDouble(), spinWindupMs, WINDUP_DEG)
            if (roulette) {
                val progress = (elapsed / SPIN_MS).coerceIn(0.0, 1.0)
                ballAngle = GamblingRules.rouletteBallAngle(rotation, GamblingRules.pocketCenter(entries, winner), progress, BALL_ORBITS)
                ballRelative = ballAngle - rotation
            }
        }
        if (roulette) {
            // The ball circles against the wheel, so its slice borders pass like a pointer turning the other way.
            effects.advance(dtMs, ballRelative - beforeBall, SpinWheelRules.bordersPassed(entries, -beforeBall, -ballRelative, 0.0))
        } else {
            effects.advance(dtMs, rotation - before, SpinWheelRules.bordersPassed(entries, before, rotation, spinPointer))
        }
        if (!spinning() || rotation < spinTo) return
        result = winner
        winner = -1
        diagnostics.event("LANDED index=$result at=${SpinWheelRules.entryAtPointer(entries, rotation, if (roulette) ballAngle else spinPointer)}")
        if (fancy()) {
            val colors = entryColors()
            effects.landed(colors[result], colors, layout.centerX.toFloat(), (layout.centerY - layout.radius).toFloat())
        }
    }

    private fun drawWheel(graphics: GuiGraphicsExtractor, layout: Layout) {
        val cx = layout.centerX
        val cy = layout.centerY
        val radius = layout.radius
        if (entries.isEmpty()) {
            graphics.centeredText(font, "Add an entry to start", cx, cy, TEXT_WHITE)
            return
        }
        ensureTextures(radius)
        val wheel = wheelTexture ?: return
        effects.drawBulbs(graphics, cx, cy, radius)
        val size = radius * 2
        val pose = graphics.pose()
        pose.pushMatrix()
        pose.translate(cx.toFloat(), cy.toFloat())
        pose.rotate(Math.toRadians(rotation.mod(360.0)).toFloat())
        graphics.blit(RenderPipelines.GUI_TEXTURED, wheel, -radius, -radius, 0f, 0f, size, size, size, size)
        val dim = dimTexture
        if (dim != null && dimFor == result && !spinning() && fx.winnerHighlight()) {
            val fade = (effects.sinceLanding() / DIM_FADE_MS).coerceIn(0.0, 1.0)
            graphics.blit(RenderPipelines.GUI_TEXTURED, dim, -radius, -radius, 0f, 0f, size, size, size, size,
                GuiTheme.withAlpha(WHITE, (255 * fade).toInt()))
        }
        pose.popMatrix()

        val textColor = if (pastel()) PASTEL_TEXT else GuiTheme.TEXT_PRIMARY
        val colors = entryColors()
        val inner = (radius * HUB_SHARE).toInt()
        val labelOuter = if (fx.rimBulbs()) (radius * (1 - RIM_SHARE)).toInt() else radius
        // Names fade toward 30% while the wheel is at top speed, like motion blur.
        val labelAlpha = if (fx.speedBlur()) (255 * (1.0 - 0.7 * Math.min(1.0, effects.speed / BLUR_SPEED))).toInt() else 255
        for ((index, entry) in entries.withIndex()) {
            // A segment too thin for a line of text stays unlabeled.
            if (Math.toRadians(entry.chance * 3.6) * radius * 0.65 < font.lineHeight * 0.75) continue
            val middle = SpinWheelRules.startAngle(entries, index) + entry.chance * 1.8 + rotation
            pose.pushMatrix()
            pose.translate(cx.toFloat(), cy.toFloat())
            pose.rotate(Math.toRadians(middle.mod(360.0)).toFloat())
            val label = GuiTheme.fit(font, entry.name, labelOuter - inner - 10)
            val ink = GuiTheme.withAlpha(GuiTheme.readableOn(textColor, colors[index]), labelAlpha)
            graphics.text(font, label, inner + (labelOuter - inner - font.width(label)) / 2, -font.lineHeight / 2 + 1, ink, false)
            pose.popMatrix()
        }

        hubTexture?.let { graphics.blit(RenderPipelines.GUI_TEXTURED, it, cx - radius, cy - radius, 0f, 0f, size, size, size, size) }
        val below = cy + radius + if (fancy()) 12 else 6
        if (fancy()) {
            drawHubLabel(graphics, cx, cy, inner)
            if (!roulette) effects.drawFlapper(graphics, cx, cy - radius + 4, maxOf(6, radius / 11))
        } else if (!roulette) {
            drawPointer(graphics, cx + radius, cy, maxOf(7, radius / 9))
        }
        if (roulette && ballShown) drawBall(graphics, cx, cy, radius)
        if (spinning()) {
            val under = SpinWheelRules.entryAtPointer(entries, rotation, if (roulette) ballAngle else spinPointer)
            if (under >= 0) graphics.centeredText(font, entries[under].name, cx, below, TEXT_WHITE)
        } else {
            if (!fancy()) drawCurvedHint(graphics, cx, cy, radius + HINT_GAP)
            entries.getOrNull(result)?.let {
                val name = if (roulette) it.name + " " + GamblingRules.rouletteColor(it.name.toInt()).name.lowercase(Locale.ROOT)
                    .replaceFirstChar { c -> c.titlecase(Locale.ROOT) } else it.name
                val carded = fancy() && effects.drawWinnerCard(graphics, font, name, cx, below)
                if (!carded) graphics.centeredText(font, "Winner: $name", cx, below, TEXT_WHITE)
                // Every outside bet the number wins, so friends can settle any bet.
                if (roulette) {
                    val betsY = below + if (carded) SpinWheelEffects.CARD_HEIGHT + 4 else font.lineHeight + 4
                    graphics.centeredText(font, GamblingRules.rouletteBets(it.name.toInt()), cx, betsY, TEXT_WHITE)
                }
            }
        }
    }

    /** "SPIN" on the hub, gently pulsing while the wheel waits. */
    private fun drawHubLabel(graphics: GuiGraphicsExtractor, cx: Int, cy: Int, inner: Int) {
        val pulse = if (spinning()) 1.0 else 1.0 + 0.06 * kotlin.math.sin(System.currentTimeMillis() / 260.0)
        val scale = (Math.min(2.0, inner * 1.3 / font.width("SPIN")) * pulse).toFloat()
        val pose = graphics.pose()
        pose.pushMatrix()
        pose.translate(cx.toFloat(), cy.toFloat())
        pose.scale(scale, scale)
        val hub = if (pastel()) WHITE else GuiTheme.opaque(GuiTheme.PANEL_BOTTOM)
        graphics.centeredText(font, "SPIN", 0, -font.lineHeight / 2 + 1, GuiTheme.readableOn(if (pastel()) PASTEL_TEXT else GuiTheme.TEXT_PRIMARY, hub))
        pose.popMatrix()
    }

    /** The roulette ball, on the wheel's rim at [ballAngle]. */
    private fun drawBall(graphics: GuiGraphicsExtractor, cx: Int, cy: Int, radius: Int) {
        val ring = radius * (if (fx.rimBulbs()) 1 - RIM_SHARE * 1.6 else 0.9)
        val angle = Math.toRadians(ballAngle.mod(360.0))
        val x = (cx + kotlin.math.cos(angle) * ring).roundToInt()
        val y = (cy + kotlin.math.sin(angle) * ring).roundToInt()
        graphics.fill(x - 3, y - 2, x + 5, y + 4, BALL_SHADOW)
        graphics.fill(x - 2, y - 3, x + 3, y + 4, WHITE)
        graphics.fill(x - 3, y - 2, x + 4, y + 3, WHITE)
    }

    /** A triangle on the right, pointing into the wheel. */
    private fun drawPointer(graphics: GuiGraphicsExtractor, edge: Int, cy: Int, size: Int) {
        val color = if (pastel()) POINTER else GuiTheme.opaque(GuiTheme.TEXT_PRIMARY)
        for (dy in -size..size) {
            val half = size - kotlin.math.abs(dy)
            val tip = edge - size + kotlin.math.abs(dy)
            graphics.fill(tip, cy + dy, tip + half + size / 2 + 3, cy + dy + 1, color)
        }
    }

    /** "Tap to spin" along an arc just above the wheel, clear of the entry labels. */
    private fun drawCurvedHint(graphics: GuiGraphicsExtractor, cx: Int, cy: Int, radius: Double) {
        val text = "Tap to spin"
        val halfArc = font.width(text) * HINT_SCALE / 2.0 / radius
        var angle = -Math.PI / 2 - halfArc
        val pose = graphics.pose()
        for (char in text) {
            val letter = char.toString()
            val step = font.width(letter) * HINT_SCALE / radius
            val at = angle + step / 2
            pose.pushMatrix()
            pose.translate((cx + kotlin.math.cos(at) * radius).toFloat(), (cy + kotlin.math.sin(at) * radius).toFloat())
            pose.rotate((at + Math.PI / 2).toFloat())
            pose.scale(HINT_SCALE.toFloat(), HINT_SCALE.toFloat())
            graphics.text(font, letter, -font.width(letter) / 2, -font.lineHeight / 2, TEXT_WHITE, true)
            pose.popMatrix()
            angle += step
        }
    }

    // ---- textures ----

    private var lastTexturePixels = -1
    private var lastTextureHubColor = 0
    private var lastTextureVersion = -1
    private var lastTextureRim = false

    private fun ensureTextures(radius: Int) {
        val guiScale = minecraft.window.guiScale.toDouble()
        val pixels = (radius * 2 * guiScale).roundToInt().coerceIn(64, 1024)
        val hubColor = if (pastel()) WHITE else GuiTheme.opaque(GuiTheme.PANEL_BOTTOM)
        val rim = fx.rimBulbs()
        if (pixels == lastTexturePixels && hubColor == lastTextureHubColor &&
            dataVersion == lastTextureVersion && rim == lastTextureRim && wheelTexture != null
        ) return
        val colors = entryColors()
        releaseTextures()
        lastTexturePixels = pixels
        lastTextureHubColor = hubColor
        lastTextureVersion = dataVersion
        lastTextureRim = rim
        val ends = segmentEnds()
        val outer = pixels / 2.0
        val rimStart = outer * (1 - RIM_SHARE)
        val pegRing = outer * (1 - RIM_SHARE / 2)
        val pegRadius = Math.max(1.5, outer * RIM_SHARE * 0.28)
        wheelTexture = register("spin_wheel", disc(pixels) { dx, dy, distance ->
            if (distance > outer) return@disc 0
            val angle = Math.toDegrees(atan2(dy, dx)).mod(360.0)
            val index = segmentAt(ends, angle)
            if (!rim) return@disc colors[index]
            if (distance >= rimStart) {
                if (distance > outer - 1.5 || distance < rimStart + 1.0) return@disc RIM_EDGE
                for (border in ends) {
                    val b = Math.toRadians(border)
                    if (hypot(dx - kotlin.math.cos(b) * pegRing, dy - kotlin.math.sin(b) * pegRing) <= pegRadius) return@disc PEG
                }
                return@disc mix(RIM_LIGHT, RIM_DARK, (kotlin.math.sin(Math.toRadians(angle) * 3) + 1) / 2)
            }
            // Thin dark divider on every border, and a soft shine toward the rim.
            val gap = ends.minOf { Math.abs(((angle - it + 540.0) % 360.0) - 180.0) }
            if (ends.size > 1 && Math.toRadians(gap) * distance < 0.8) return@disc mix(colors[index], 0xFF000000.toInt(), 0.35)
            mix(colors[index], WHITE, 0.22 * (distance / rimStart) * (distance / rimStart))
        })
        val hubRadius = pixels / 2.0 * HUB_SHARE
        hubTexture = register("spin_hub", disc(pixels) { _, _, distance -> if (distance <= hubRadius) hubColor else 0 })
    }

    /** Each slice's end angle in degrees, in entry order. */
    private fun segmentEnds(): DoubleArray {
        val ends = DoubleArray(entries.size)
        var total = 0.0
        for ((index, entry) in entries.withIndex()) {
            total += entry.chance * 3.6
            ends[index] = total
        }
        return ends
    }

    private fun segmentAt(ends: DoubleArray, angle: Double): Int {
        var index = 0
        while (index < ends.size - 1 && angle >= ends[index]) index++
        return index
    }

    /** A half-resolution shade over every slice but [keep], faded in when the wheel lands. */
    private fun buildDim(keep: Int) {
        dimTexture?.let { minecraft.textureManager.release(it) }
        val pixels = maxOf(32, lastTexturePixels / 2)
        val ends = segmentEnds()
        val inside = pixels / 2.0 * if (fx.rimBulbs()) 1 - RIM_SHARE else 1.0
        dimTexture = register("spin_dim", disc(pixels) { dx, dy, distance ->
            if (distance > inside || segmentAt(ends, Math.toDegrees(atan2(dy, dx)).mod(360.0)) == keep) 0 else DIM
        })
        dimFor = keep
    }

    private fun mix(a: Int, b: Int, t: Double): Int {
        val u = t.coerceIn(0.0, 1.0)
        fun ch(shift: Int) = (((a shr shift) and 0xFF) * (1 - u) + ((b shr shift) and 0xFF) * u).roundToInt()
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** A square image sampled 2x2 per pixel, so circle and segment edges are smooth. */
    private fun disc(size: Int, color: (Double, Double, Double) -> Int): NativeImage {
        val image = NativeImage(size, size, true)
        val half = size / 2.0
        for (y in 0 until size) for (x in 0 until size) {
            var a = 0
            var r = 0
            var g = 0
            var b = 0
            var hits = 0
            for (sample in 0 until 4) {
                val dx = x + 0.25 + 0.5 * (sample % 2) - half
                val dy = y + 0.25 + 0.5 * (sample / 2) - half
                val argb = color(dx, dy, hypot(dx, dy))
                if (argb == 0) continue
                hits++
                a += argb ushr 24
                r += argb shr 16 and 0xFF
                g += argb shr 8 and 0xFF
                b += argb and 0xFF
            }
            if (hits > 0) {
                image.setPixel(x, y, (a / 4 shl 24) or (r / hits shl 16) or (g / hits shl 8) or (b / hits))
            }
        }
        return image
    }

    private fun register(name: String, image: NativeImage): Identifier {
        val id = GeilerAddons.id("dynamic/$name")
        minecraft.textureManager.register(id, DynamicTexture({ "GeilerAddons $name" }, image))
        return id
    }

    private fun releaseTextures() {
        wheelTexture?.let { minecraft.textureManager.release(it) }
        hubTexture?.let { minecraft.textureManager.release(it) }
        dimTexture?.let { minecraft.textureManager.release(it) }
        wheelTexture = null
        hubTexture = null
        dimTexture = null
        dimFor = -1
        textureKey = ""
    }

    // ---- input ----

    override fun play(event: MouseButtonEvent) {
        val layout = layout()
        if (hypot(event.x() - layout.centerX, event.y() - layout.centerY) <= layout.radius) spin()
    }

    /** Middle click on a slice picks the result of the next spin; again on the same slice takes it back. */
    override fun arm(event: MouseButtonEvent) {
        val layout = layout()
        val dx = event.x() - layout.centerX
        val dy = event.y() - layout.centerY
        if (entries.isEmpty() || hypot(dx, dy) > layout.radius) return
        val index = SpinWheelRules.pick(entries, (Math.toDegrees(atan2(dy, dx)) - rotation).mod(360.0) / 360.0)
        armed = if (armed == index) -1 else index
    }

    override fun dataChanged() {
        super.dataChanged()
        ballShown = false
    }

    private fun spin() {
        val random = ThreadLocalRandom.current()
        val picked = GamblingRules.choose(entries, armed, random.nextDouble())
        armed = -1
        if (picked < 0) return
        result = -1
        effects.clear()
        spinPointer = pointerDeg()
        spinWindupMs = if (fx.windup() && !roulette) WINDUP_MS else 0.0
        spinFrom = rotation.mod(360.0)
        rotation = spinFrom
        spinTo = if (roulette) spinFrom + ROULETTE_TURNS * 360.0 + random.nextDouble() * 360.0
        else SpinWheelRules.landingRotation(entries, picked, spinFrom, random.nextDouble(), SPIN_TURNS, spinPointer)
        if (roulette) {
            ballShown = true
            ballAngle = GamblingRules.rouletteBallAngle(rotation, GamblingRules.pocketCenter(entries, picked), 0.0, BALL_ORBITS)
            ballRelative = ballAngle - rotation
        }
        spinStart = System.currentTimeMillis()
        winner = picked
        if (fx.winnerHighlight() && lastTexturePixels > 0) buildDim(picked)
        diagnostics.event("SPIN winner=$picked of=${entries.size} ${fx.flags()}")
    }

    override fun removed() {
        releaseTextures()
        super.removed()
    }

    private companion object {
        fun pocketColor(number: Int): Int = when (GamblingRules.rouletteColor(number)) {
            GamblingRules.RouletteColor.GREEN -> 0xFF0B8A3E.toInt()
            GamblingRules.RouletteColor.RED -> 0xFFC8102E.toInt()
            GamblingRules.RouletteColor.BLACK -> 0xFF1C1C1C.toInt()
        }

        const val TEXT_WHITE = -1
        const val BALL_ORBITS = 6
        const val ROULETTE_TURNS = 3
        const val BALL_SHADOW = 0x66000000
        const val SPIN_MS = 5_000L
        const val SPIN_TURNS = 6
        const val TOP_POINTER = -90.0
        const val WINDUP_MS = 250.0
        const val WINDUP_DEG = 8.0
        const val DIM_FADE_MS = 250.0
        const val BLUR_SPEED = 1.5
        const val RIM_SHARE = 0.1
        const val RIM_LIGHT = 0xFFF2CE6A.toInt()
        const val RIM_DARK = 0xFFB07A22.toInt()
        const val RIM_EDGE = 0xFF6B4A12.toInt()
        const val PEG = 0xFFFFF4D0.toInt()
        const val DIM = 0x99000000.toInt()
        const val HUB_SHARE = 0.24
        const val HINT_SCALE = 1.3
        const val HINT_GAP = 10.0
        const val WHITE = -1
        const val PASTEL_TEXT = 0xFF2B2B38.toInt()
        const val POINTER = 0xFF3A3A4A.toInt()
    }
}
