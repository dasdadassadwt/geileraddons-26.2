package geiler.addons.client.cosmetics

import kotlin.math.abs

/**
 * Half-pixel voxel sculptures for the 4 Badlion-inspired companion pets:
 * - [KITSUNE]: multi-tailed neon/blossom fox-wolf with glowing forehead rune, cheek whiskers, paws and 3 fanned tails
 * - [WITHER]: miniature 3-headed floating Wither with skeletal spine, ribcage and glowing eyes
 * - [ENDERMAN]: slender miniature Enderman with glowing purple eyes and long limbs
 * - [CREEPER]: classic miniature Creeper with mottled camo shading, recessed face and 4 articulated feet
 *
 * Frame matches [CosmeticModelsD]: +x is the pet's left, y grows down, z grows backward (faces -z); 1 voxel = 0.5 px.
 */
object CosmeticModelsD2 {
    private const val DARK = 0x16141B
    private const val WHITE = 0xFFFFFF

    // ---- Kitsune --------------------------------------------------------------------------------

    class KitsuneParts(
        @JvmField val body: VoxelMesh,
        @JvmField val head: VoxelMesh,
        @JvmField val headGlow: VoxelMesh,
        @JvmField val leg: VoxelMesh,
        @JvmField val legGlow: VoxelMesh,
        @JvmField val tailBase: VoxelMesh,
        @JvmField val tailTip: VoxelMesh,
        @JvmField val tailTipGlow: VoxelMesh,
        @JvmField val eye: CosmeticModelsD.Eye,
    )

    val KITSUNE: KitsuneParts by lazy { kitsune() }

    private fun kitsune(): KitsuneParts {
        // Compact Minecraft wolf/fox torso
        val body = Sculpt()
        body.rbox(-4f, -3f, -5.5f, 4f, 3f, 6.5f, 0.8f, 0, 1f)
        // Subtle fur tuft along chest & back
        body.rbox(-4.4f, -3.4f, -6f, 4.4f, 2.5f, -1.5f, 0.9f, 0, 1.03f)
        body.tone { _, y, z -> (if (y < -1) 0.05f else 0f) + (if (z > 3) -0.04f else 0f) }

        // Head: boxy wolf/fox head + snout + tall pointy ears
        val head = Sculpt()
        val headGlow = Sculpt()
        head.rbox(-4.2f, -4.5f, -7.5f, 4.2f, 2.5f, 0.5f, 0.8f, 0, 1f)
        // Snout
        head.rbox(-2.2f, -0.5f, -11f, 2.2f, 2.3f, -7f, 0.5f, 0, 1.04f)
        // Cute nose tip
        val dark = head.fixed(DARK)
        head.box(-1, -1, -11, 1, 0, -10, dark, 0.95f)
        // Tall pointy ears (outer fur ch 0, glowing inner ear runes ch 1)
        for (side in intArrayOf(1, -1)) {
            val ex0 = if (side > 0) 1 else -4
            val ex1 = if (side > 0) 4 else -1
            head.box(ex0, -8, -4, ex1, -4, -1, 0, 1f)
            head.box(ex0 + (if (side > 0) 0 else 1), -9, -3, ex1 - (if (side > 0) 1 else 0), -8, -1, 0, 1.02f)
            // Inner ear neon stripe
            val gx = if (side > 0) 2 else -3
            head.box(gx, -7, -4, gx + 1, -5, -3, 1, 1.1f)
            headGlow.box(gx, -7, -4, gx + 1, -5, -3, 1, 1.15f)
            // Cheek neon whisker bars (2 glowing dashes per cheek like the Badlion Kitsune!)
            val cx = if (side > 0) 3 else -4
            head.set(cx, 0, -7, 1, 1.1f)
            head.set(cx, 1, -7, 1, 1.1f)
            headGlow.set(cx, 0, -8, 1, 1.15f)
            headGlow.set(cx, 1, -8, 1, 1.15f)
        }
        // Glowing mystic forehead crest/rune (U-shaped emblem from Badlion Kitsune ref!)
        for (x in -1..0) {
            head.set(x, -2, -8, 1, 1.12f)
            headGlow.set(x, -2, -8, 1, 1.2f)
        }
        for (y in -4..-2) {
            head.set(-2, y, -8, 1, 1.1f); head.set(1, y, -8, 1, 1.1f)
            headGlow.set(-2, y, -8, 1, 1.18f); headGlow.set(1, y, -8, 1, 1.18f)
        }
        // Subtle glowing snout highlight
        headGlow.set(-1, 1, -11, 1, 1.05f); headGlow.set(0, 1, -11, 1, 1.05f)

        // Articulated leg with glowing neon paw gradient
        val leg = Sculpt()
        val legGlow = Sculpt()
        leg.box(-1, 0, -1, 2, 6, 2, 0, 1f)
        leg.paint { _, y, _ -> if (y >= 4) 1 else -1 }
        legGlow.box(-1, 4, -1, 2, 6, 2, 1, 1.12f)

        // Multi-tailed Kitsune: base tail segment (ch 0) + fluffy glowing tip segment (ch 1)
        val tailBase = Sculpt()
        tailBase.rbox(-1.6f, -1.6f, 0f, 1.6f, 1.6f, 5.5f, 0.7f, 0, 1f)
        val tailTip = Sculpt()
        val tailTipGlow = Sculpt()
        tailTip.rbox(-1.9f, -1.9f, 0f, 1.9f, 1.9f, 5.2f, 0.9f, 1, 1.05f)
        tailTip.rbox(-1.2f, -1.2f, 4.5f, 1.2f, 1.2f, 6.5f, 0.6f, 1, 1.12f)
        tailTipGlow.rbox(-1.9f, -1.9f, 1.2f, 1.9f, 1.9f, 5.2f, 0.9f, 1, 1.15f)
        tailTipGlow.rbox(-1.2f, -1.2f, 4.5f, 1.2f, 1.2f, 6.5f, 0.6f, 1, 1.2f)

        val eye = eyeSlab(2, 2, DARK)
        return KitsuneParts(
            body.bake(smooth = false),
            head.bake(smooth = false),
            headGlow.bake(jitter = 0f),
            leg.bake(smooth = false),
            legGlow.bake(jitter = 0f),
            tailBase.bake(smooth = true),
            tailTip.bake(smooth = true),
            tailTipGlow.bake(jitter = 0f),
            CosmeticModelsD.Eye(eye, 2.3f, -1.2f, -7.5f),
        )
    }

    // ---- Wither ---------------------------------------------------------------------------------

    class WitherParts(
        @JvmField val mainHead: VoxelMesh,
        @JvmField val sideHead: VoxelMesh,
        @JvmField val spine: VoxelMesh,
        @JvmField val tail: VoxelMesh,
        @JvmField val eyeGlow: VoxelMesh,
    )

    val WITHER: WitherParts by lazy { wither() }

    private fun wither(): WitherParts {
        val mainHead = witherSkull(4, true)
        val sideHead = witherSkull(3, false)

        // Upper shoulder crossbar + central dark vertical spine + 3 pairs of ribcage bars (channel 1)
        val spine = Sculpt()
        spine.box(-8, -1, -2, 8, 2, 2, 0, 0.98f) // crossbar supporting the 3 heads
        spine.box(-2, 1, -2, 2, 12, 2, 0, 0.92f) // spine column
        for (ry in intArrayOf(3, 6, 9)) {
            spine.box(-6, ry, -1, -2, ry + 2, 1, 1, 1.0f)
            spine.box(2, ry, -1, 6, ry + 2, 1, 1, 1.0f)
        }

        // Lower angled bone tail
        val tail = Sculpt()
        tail.box(-2, 0, -1, 2, 6, 2, 0, 0.90f)
        tail.box(-1, 5, 0, 1, 8, 2, 1, 0.95f)

        val eyeGlow = Sculpt()
        val white = eyeGlow.fixed(0xEEF6FF)
        eyeGlow.box(-1, 0, -1, 1, 1, 0, white, 1.2f)

        return WitherParts(
            mainHead.bake(jitter = 0.04f),
            sideHead.bake(jitter = 0.04f),
            spine.bake(jitter = 0.03f),
            tail.bake(jitter = 0.03f),
            eyeGlow.bake(jitter = 0f),
        )
    }

    private fun witherSkull(half: Int, main: Boolean): Sculpt {
        val s = Sculpt()
        s.box(-half, -half * 2, -half, half, 0, half, 0, 1f)
        // Grey skeletal brow & jaw band in channel 1
        s.paint { x, y, z ->
            if (z == -half && (y == -half * 2 + 1 || y == -2)) 1
            else if (abs(x) == half - 1 && y == -half) 1
            else -1
        }
        // Classic pale grimacing mouth & dark eye sockets on front face
        val pale = s.fixed(0xD8DCE6)
        val dark = s.fixed(0x111116)
        val mouthY = -2
        for (x in -(half - 1) until (half - 1)) s.set(x, mouthY, -half, pale, 0.95f)
        val ey = if (main) -5 else -4
        s.set(-half + 1, ey, -half, dark, 0.9f)
        s.set(half - 2, ey, -half, dark, 0.9f)
        return s
    }

    // ---- Enderman -------------------------------------------------------------------------------

    class EndermanParts(
        @JvmField val head: VoxelMesh,
        @JvmField val eyesGlow: VoxelMesh,
        @JvmField val body: VoxelMesh,
        @JvmField val arm: VoxelMesh,
        @JvmField val leg: VoxelMesh,
    )

    val ENDERMAN: EndermanParts by lazy { enderman() }

    private fun enderman(): EndermanParts {
        // Scaled to ~18 px total height (36 half-px voxels) so it reads tall & iconic while fitting pet bounds.
        val head = Sculpt()
        head.box(-4, -8, -4, 4, 0, 4, 0, 1f)
        head.tone { x, y, z -> CosmeticModels.jitter(x, y, z, 0.10f) }
        // Dark purple-tinted obsidian mottling on channel 1
        head.paint { x, y, z -> if (((x * 13 + y * 29 + z * 7) and 7) == 0) 1 else -1 }

        // Iconic wide glowing magenta/purple Enderman eyes
        val eyes = Sculpt()
        val bright = eyes.fixed(0xF8CCFF)
        for (side in intArrayOf(1, -1)) {
            val outer = if (side > 0) 3 else -4
            val mid = if (side > 0) 2 else -3
            val inner = if (side > 0) 1 else -2
            eyes.set(outer, -4, -5, 1, 1.0f)
            eyes.set(mid, -4, -5, bright, 1.2f)
            eyes.set(inner, -4, -5, 1, 1.0f)
        }

        val body = Sculpt()
        body.box(-3, 0, -2, 3, 9, 2, 0, 0.98f)
        body.paint { x, y, z -> if (((x * 11 + y * 17 + z * 5) and 7) == 0) 1 else -1 }

        val arm = Sculpt()
        arm.box(-1, 0, -1, 1, 17, 1, 0, 0.95f)
        arm.paint { _, y, _ -> if (y % 5 == 0) 1 else -1 }

        val leg = Sculpt()
        leg.box(-1, 0, -1, 1, 17, 1, 0, 0.92f)
        leg.paint { _, y, _ -> if (y % 6 == 0) 1 else -1 }

        return EndermanParts(
            head.bake(jitter = 0.04f),
            eyes.bake(jitter = 0f),
            body.bake(jitter = 0.04f),
            arm.bake(jitter = 0.03f),
            leg.bake(jitter = 0.03f),
        )
    }

    // ---- Creeper --------------------------------------------------------------------------------

    class CreeperParts(
        @JvmField val head: VoxelMesh,
        @JvmField val body: VoxelMesh,
        @JvmField val foot: VoxelMesh,
    )

    val CREEPER: CreeperParts by lazy { creeper() }

    private fun creeper(): CreeperParts {
        // Classic Minecraft Creeper silhouette: 8x8x8 head, 8x12x4 body, 4 stubby 4x5x4 feet (in half-px voxels)
        val head = Sculpt()
        head.box(-4, -8, -4, 4, 0, 4, 0, 1f)
        camo(head)
        // Iconic Creeper face on front (z = -4) in channel 1 (deep dark green/black)
        head.box(-3, -6, -4, -1, -4, -3, 1, 0.85f) // right eye
        head.box(1, -6, -4, 3, -4, -3, 1, 0.85f)   // left eye
        head.box(-1, -4, -4, 1, -2, -3, 1, 0.85f)  // nose bridge
        head.box(-2, -3, -4, 2, -1, -3, 1, 0.85f)  // upper mouth
        head.box(-2, -1, -4, -1, 0, -3, 1, 0.85f)  // left frown corner
        head.box(1, -1, -4, 2, 0, -3, 1, 0.85f)    // right frown corner

        val body = Sculpt()
        body.box(-4, 0, -2, 4, 11, 2, 0, 1f)
        camo(body)

        val foot = Sculpt()
        foot.box(-2, 0, -2, 2, 5, 2, 0, 0.96f)
        camo(foot)
        // Classic dark Creeper toe patches on the bottom front
        foot.set(-2, 4, -2, 1, 0.85f)
        foot.set(0, 4, -2, 1, 0.85f)

        return CreeperParts(
            head.bake(jitter = 0.05f),
            body.bake(jitter = 0.05f),
            foot.bake(jitter = 0.05f),
        )
    }

    /** Classic dappled Minecraft Creeper pixel-camo shading. */
    private fun camo(s: Sculpt) {
        s.tone { x, y, z ->
            val h = ((x * 73856093) xor (y * 19349663) xor (z * 83492791)) and 15
            when {
                h < 3 -> 0.16f
                h < 6 -> -0.15f
                else -> 0f
            }
        }
        s.paint { x, y, z ->
            val h = ((x * 374761393) xor (y * 668265263) xor (z * 1442695041)) and 15
            if (h == 0) 1 else -1
        }
    }

    private fun eyeSlab(w: Int, h: Int, rgb: Int): VoxelMesh {
        val s = Sculpt()
        val dark = s.fixed(rgb)
        val white = s.fixed(WHITE)
        for (x in 0 until w) for (y in 0 until h) s.set(x - w / 2, y - h / 2, -1, dark, 1f)
        if (w >= 2 && h >= 2) s.set(-w / 2, -h / 2, -1, white, 1.0f)
        return s.bake(jitter = 0f)
    }
}
