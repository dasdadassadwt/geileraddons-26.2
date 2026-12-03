package geiler.addons.client.cosmetics

import org.joml.Matrix4f
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * Placement and animation for all 12 flat-plane textured wings. Preserves each wing's distinct motion
 * character (graceful beat, rapid fairy flutter, phoenix flame flicker & embers, neon pulse, constellation
 * twinkle, electric lightning crackle, and smooth HSV rainbow cycle for Chroma Wings).
 */
object FlatWingRig {
    private const val TAU = (2.0 * PI).toFloat()

    private fun fract(v: Float): Float = RigMath.fract(v)

    private fun seedPhase(seed: Int): Float = RigMath.seedPhase(seed)

    /** Returns the current RGB chroma color for [CosmeticStyle.CHROMA_WINGS] (cycles when style colors are used). */
    @JvmStatic
    fun chromaColor(piece: CosmeticPiece, motion: CosmeticRig.Motion): Int {
        // If the player customized the color away from the style default, keep their chosen color;
        // otherwise smoothly cycle through the full HSV spectrum.
        if (piece.color != CosmeticStyle.CHROMA_WINGS.color) return piece.color
        val hue = fract(motion.seconds * piece.speed * 0.28f + (motion.seed and 0xFF) / 255f)
        return TexturedMesh.hsvToRgb(hue, 0.92f, 1.0f)
    }

    @JvmStatic
    fun place(piece: CosmeticPiece, motion: CosmeticRig.Motion, out: MutableList<CosmeticRig.Placement>) {
        val style = piece.style
        val panels = FlatWingModels.panels(style)
        val clock = motion.seconds * piece.speed
        val sPhase = seedPhase(motion.seed)

        // Per-style beat feel
        val spec = WING_SPECS[style] ?: DEFAULT_WING
        val beat = if (spec.beatFrequency == 0f) {
            CosmeticRig.wingBeat(motion, piece.speed)
        } else {
            sin(motion.wingPhase * piece.speed * spec.beatFrequency + if (spec.seeded) sPhase else 0f)
        }
        val amp = spec.ampBase + motion.air * spec.ampAir
        val sweepMul = spec.sweepMul
        val baseYaw = spec.baseYaw
        val baseRoll = spec.baseRoll
        val swing = beat * amp
        val sweep = motion.moving * sweepMul
        val chromaRgb = if (style == CosmeticStyle.CHROMA_WINGS) chromaColor(piece, motion) else -1
        val mysticTint = if (style == CosmeticStyle.MYSTIC_FEATHER_WINGS && piece.color != style.color) piece.color else -1

        for (side in intArrayOf(1, -1)) {
            val m = Matrix4f()
                .translate(side * 1.0f, 1.5f - piece.up, 2.3f + piece.back)
                .scale(piece.size)
                .scale(side.toFloat(), 1f, 1f)
                .rotateY(-(baseYaw + sweep + swing * 0.85f))
                .rotateZ(baseRoll + sweep * 0.22f - swing * 0.35f)
                .rotateX(0.10f + sweep * 0.25f + swing * 0.12f)

            val tintOverride = when {
                chromaRgb >= 0 -> chromaRgb
                mysticTint >= 0 -> mysticTint
                else -> -1
            }

            out.add(
                CosmeticRig.Placement(
                    CosmeticRig.Anchor.BODY, VoxelMesh.EMPTY, Matrix4f(m),
                    piece.color, piece.color2, panels.baseKind, panels.baseAlpha, panels.base, tintOverride,
                ),
            )

            // Animated emissive glow overlays
            val glow = panels.glow
            if (glow != null) {
                val glowAlpha = when (style) {
                    CosmeticStyle.PHOENIX_WINGS -> {
                        val flicker = 0.62f * sin(clock * 9f + side) + 0.38f * sin(clock * 21.3f + side * 2f)
                        (200 + 55 * flicker).toInt().coerceIn(135, 255)
                    }
                    CosmeticStyle.GREEN_NEON_DRAGON_WINGS -> {
                        val pulse = 0.5f + 0.5f * sin(clock * 3.0f + sPhase)
                        (185 + 70 * pulse).toInt().coerceIn(160, 255)
                    }
                    CosmeticStyle.CONSTELLATION_WINGS -> {
                        val tw = 0.5f + 0.5f * sin(clock * 2.6f + sPhase)
                        (120 + 135 * tw).toInt().coerceIn(95, 255)
                    }
                    CosmeticStyle.PURPLE_LIGHTNING_WINGS -> {
                        val crackle = 0.55f * sin(clock * 14f + side * 1.7f) + 0.45f * sin(clock * 31f + sPhase)
                        (195 + 60 * crackle).toInt().coerceIn(145, 255)
                    }
                    CosmeticStyle.CRYSTAL_WINGS -> {
                        val pulse = 0.5f + 0.5f * sin(clock * 2.4f + sPhase)
                        (160 + 85 * pulse).toInt().coerceIn(130, 255)
                    }
                    else -> 215
                }
                out.add(
                    CosmeticRig.Placement(
                        CosmeticRig.Anchor.BODY, VoxelMesh.EMPTY, Matrix4f(m),
                        piece.color, piece.color2, CosmeticRig.Kind.GLOW, glowAlpha, glow, -1,
                    ),
                )
            }
            val glowB = panels.glowB
            if (glowB != null) {
                val twB = 0.5f + 0.5f * sin(clock * 2.6f + sPhase + 2.4f)
                val alphaB = (120 + 135 * twB).toInt().coerceIn(95, 255)
                out.add(
                    CosmeticRig.Placement(
                        CosmeticRig.Anchor.BODY, VoxelMesh.EMPTY, Matrix4f(m),
                        piece.color, piece.color2, CosmeticRig.Kind.GLOW, alphaB, glowB, -1,
                    ),
                )
            }

            // Ambient drifting sparks/embers for Fairy, Phoenix, and Purple Lightning wings
            when (style) {
                CosmeticStyle.FAIRY_WINGS -> emitParticles(piece, motion, m, side, 3, 0xFFFFFF, 0.42f, 3.6f, true, out)
                CosmeticStyle.PHOENIX_WINGS -> emitParticles(piece, motion, m, side, 4, piece.color2, 0.35f, 5.2f, false, out)
                CosmeticStyle.PURPLE_LIGHTNING_WINGS -> emitParticles(piece, motion, m, side, 3, 0xE9D5FF, 0.65f, 3.2f, true, out)
                else -> Unit
            }
        }
    }

    private fun emitParticles(
        piece: CosmeticPiece,
        motion: CosmeticRig.Motion,
        wingMatrix: Matrix4f,
        side: Int,
        count: Int,
        color: Int,
        rate: Float,
        drift: Float,
        star: Boolean,
        out: MutableList<CosmeticRig.Placement>,
    ) {
        if (piece.speed <= 0f) return
        val tmp = Vector3f()
        val clock = motion.seconds * piece.speed
        for (i in 0 until count) {
            val t = fract(clock * rate + i / count.toFloat() + side * 0.11f + (motion.seed and 7) * 0.09f)
            val fade = sin(t * PI.toFloat())
            if (fade < 0.06f) continue
            val cycle = floor(clock * rate + i / count.toFloat()).toInt()
            val u = 12f + (i % 3) * 4.5f
            val v = -4f + ((i * 5) % 4) * 4.5f
            wingMatrix.transformPosition(u, v, 1.5f, tmp)
            val angle = VoxelKit.hash01(cycle, i, motion.seed) * TAU
            val size = (0.5f + 0.55f * fade) * piece.size
            val dirY = if (star || i % 2 == 0) 1f else -0.65f
            val s = Matrix4f()
                .translate(
                    tmp.x + cos(angle) * t * 1.8f * piece.size * side,
                    tmp.y + dirY * t * drift * piece.size,
                    tmp.z + sin(angle) * t * 1.4f * piece.size + t,
                )
                .rotateZ(t * 2.5f)
                .scale(size)
                .translate(-0.5f, -0.5f, -0.5f)
            val mesh = if (star) CosmeticModelsA.SPARK else CosmeticModels.CUBE
            out.add(CosmeticRig.Placement(CosmeticRig.Anchor.BODY, mesh, s, color, piece.color, CosmeticRig.Kind.GLOW, (235 * fade).toInt()))
        }
    }

    /** Beat character of one wing style; a zero [beatFrequency] uses the shared vanilla-style wing beat. */
    private class WingSpec(
        val beatFrequency: Float,
        val seeded: Boolean,
        val ampBase: Float,
        val ampAir: Float,
        val sweepMul: Float,
        val baseYaw: Float,
        val baseRoll: Float,
    )

    private val DEFAULT_WING = WingSpec(0f, false, 0.30f, 0.45f, 0.35f, 0.44f, -0.08f)
    private val WING_SPECS = mapOf(
        CosmeticStyle.FAIRY_WINGS to WingSpec(3.4f, true, 0.30f, 0.12f, 0.22f, 0.42f, -0.06f),
        CosmeticStyle.CONSTELLATION_WINGS to WingSpec(0.85f, true, 0.22f, 0.35f, 0.26f, 0.38f, -0.04f),
        CosmeticStyle.CRYSTAL_WINGS to WingSpec(0.75f, true, 0.16f, 0.28f, 0.28f, 0.35f, -0.02f),
        CosmeticStyle.MECHANICAL_WINGS to WingSpec(0.9f, false, 0.20f, 0.35f, 0.25f, 0.34f, -0.05f),
        CosmeticStyle.PURPLE_LIGHTNING_WINGS to WingSpec(1.15f, true, 0.24f, 0.38f, 0.30f, 0.38f, -0.05f),
        CosmeticStyle.CHROMA_WINGS to WingSpec(1.0f, true, 0.26f, 0.42f, 0.32f, 0.40f, -0.08f),
    )
}
