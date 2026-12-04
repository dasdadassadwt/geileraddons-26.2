package geiler.addons.client.cosmetics

import org.joml.Matrix4f
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/**
 * The cosmetic capes and cloaks: smooth, high-resolution textured 10 x 16 x 1 plates that replace the
 * vanilla cape and follow its exact physics (`capeLean`, `capeFlap`, `capeLean2`).
 *
 * Includes:
 * - 3 upgraded classic capes (`dragon_scale`, `starfield`, `royal`) with dual-channel tinting
 * - 8 Badlion-style cloaks (`chinese_samurai`, `chinese_pattern`, `ace_guild`, `japanese_temple`,
 *   `japanese_cat`, `koi_glitch`, `dragon_cloak`, `lava_cloak`)
 * - `custom` cape backed by [CustomCapeStore] (user-uploaded & framed local image library)
 */
object CapeRig {
    /** Logical reference dimensions (kept for compatibility). */
    const val WIDTH = 20
    const val HEIGHT = 32
    const val PREVIEW_LEAN = 10f

    private const val RAD = 0.017453292f

    class CapeModel(
        @JvmField val base: TexturedMesh,
        @JvmField val glowA: TexturedMesh? = null,
        @JvmField val glowB: TexturedMesh? = null,
        @JvmField val pulseMode: PulseMode = PulseMode.NONE,
    )

    enum class PulseMode { NONE, SHIMMER, TWINKLE, BREATH }

    private val built = java.util.EnumMap<CosmeticStyle, CapeModel>(CosmeticStyle::class.java)

    @JvmStatic
    fun model(style: CosmeticStyle): CapeModel = synchronized(built) {
        built.getOrPut(style) { build(style) }
    }

    private fun build(style: CosmeticStyle): CapeModel = when (style) {
        CosmeticStyle.DRAGON_SCALE_CAPE -> CapeModel(
            base = TexturedMesh.capeBox("capes/dragon_scale", TexturedMesh.TintMode.COMPOSITE_DUAL),
            glowA = TexturedMesh.capeOverlay("capes/dragon_scale_glow", TexturedMesh.TintMode.TINT_C0),
            pulseMode = PulseMode.SHIMMER,
        )
        CosmeticStyle.STARFIELD_CAPE -> CapeModel(
            base = TexturedMesh.capeBox("capes/starfield", TexturedMesh.TintMode.COMPOSITE_DUAL),
            glowA = TexturedMesh.capeOverlay("capes/starfield_glow", TexturedMesh.TintMode.TINT_C0),
            glowB = TexturedMesh.capeOverlay("capes/starfield_glow_b", TexturedMesh.TintMode.FULL_COLOR, zOffset = -1.08f),
            pulseMode = PulseMode.TWINKLE,
        )
        CosmeticStyle.ROYAL_CAPE -> CapeModel(
            base = TexturedMesh.capeBox("capes/royal", TexturedMesh.TintMode.COMPOSITE_DUAL),
        )
        CosmeticStyle.CHINESE_SAMURAI_CLOAK -> CapeModel(
            base = TexturedMesh.capeBox("capes/chinese_samurai", TexturedMesh.TintMode.FULL_COLOR),
        )
        CosmeticStyle.CHINESE_PATTERN_CLOAK -> CapeModel(
            base = TexturedMesh.capeBox("capes/chinese_pattern", TexturedMesh.TintMode.FULL_COLOR),
        )
        CosmeticStyle.ACE_GUILD_CLOAK -> CapeModel(
            base = TexturedMesh.capeBox("capes/ace_guild", TexturedMesh.TintMode.FULL_COLOR),
            glowA = TexturedMesh.capeOverlay("capes/ace_guild_glow", TexturedMesh.TintMode.FULL_COLOR),
            pulseMode = PulseMode.BREATH,
        )
        CosmeticStyle.JAPANESE_TEMPLE_CLOAK -> CapeModel(
            base = TexturedMesh.capeBox("capes/japanese_temple", TexturedMesh.TintMode.FULL_COLOR),
        )
        CosmeticStyle.JAPANESE_CAT_CLOAK -> CapeModel(
            base = TexturedMesh.capeBox("capes/japanese_cat", TexturedMesh.TintMode.FULL_COLOR),
        )
        CosmeticStyle.KOI_GLITCH_CLOAK -> CapeModel(
            base = TexturedMesh.capeBox("capes/koi_glitch", TexturedMesh.TintMode.FULL_COLOR),
            glowA = TexturedMesh.capeOverlay("capes/koi_glitch_glow", TexturedMesh.TintMode.FULL_COLOR),
            pulseMode = PulseMode.BREATH,
        )
        CosmeticStyle.DRAGON_CLOAK -> CapeModel(
            base = TexturedMesh.capeBox("capes/dragon_cloak", TexturedMesh.TintMode.COMPOSITE_DUAL),
            glowA = TexturedMesh.capeOverlay("capes/dragon_cloak_glow", TexturedMesh.TintMode.TINT_C1),
            pulseMode = PulseMode.BREATH,
        )
        CosmeticStyle.LAVA_CLOAK -> CapeModel(
            base = TexturedMesh.capeBox("capes/lava_cloak", TexturedMesh.TintMode.FULL_COLOR),
            glowA = TexturedMesh.capeOverlay("capes/lava_cloak_glow", TexturedMesh.TintMode.FULL_COLOR),
            pulseMode = PulseMode.BREATH,
        )
        CosmeticStyle.CUSTOM_CAPE -> CapeModel(
            base = TexturedMesh.capeBox(CustomCapeStore.ACTIVE_KEY, TexturedMesh.TintMode.CUSTOM_CAPE, stackedLining = true),
        )
        else -> style.textureHash?.let {
            CapeModel(base = TexturedMesh.capeBox(MinecraftCapeRules.KEY_PREFIX + it, TexturedMesh.TintMode.CUSTOM_CAPE, stackedLining = true))
        } ?: CapeModel(base = TexturedMesh.capeBox("capes/royal", TexturedMesh.TintMode.COMPOSITE_DUAL))
    }

    /**
     * The cape's transform in the body's frame (pixels), matching vanilla `PlayerCapeModel`:
     * hinge two pixels behind the body, tilted back by `6 + lean / 2 + flap` degrees, with sideways sway
     * from [lean2]. Size scales the cape about its hinge; Height and Depth move the hinge.
     */
    @JvmStatic
    fun matrix(piece: CosmeticPiece, lean: Float, flap: Float, lean2: Float): Matrix4f =
        Matrix4f().translate(0f, -piece.up, 2f + piece.back).scale(piece.size)
            .rotateX((6f + lean / 2f + flap) * RAD)
            .rotateZ(lean2 / 2f * RAD)
            .rotateY((180f - lean2 / 2f) * RAD)

    /** Adds the textured cape and any animated emissive glow overlays to [out]. */
    @JvmStatic
    fun place(
        piece: CosmeticPiece, motion: CosmeticRig.Motion, lean: Float, flap: Float, lean2: Float,
        anchor: CosmeticRig.Anchor, out: MutableList<CosmeticRig.Placement>,
    ) {
        val m = matrix(piece, lean, flap, lean2)
        val c = model(piece.style)
        // Full-color cloaks render exact art when Use Style Colors is ON (piece.color == style.color),
        // and apply subtle tint modulation if the player explicitly overrides colors.
        val tintOverride = if (c.base.tintMode == TexturedMesh.TintMode.FULL_COLOR && piece.color != piece.style.color) {
            piece.color
        } else {
            -1
        }
        out.add(
            CosmeticRig.Placement(
                anchor, VoxelMesh.EMPTY, m, piece.color, piece.color2,
                CosmeticRig.Kind.SOLID, 255, c.base, tintOverride,
            ),
        )
        val phase = motion.swayPhase * piece.speed + (motion.seed and 0xFF) / 255f * (2f * PI.toFloat())
        val glowA = c.glowA
        if (glowA != null) {
            val alphaA = when (c.pulseMode) {
                PulseMode.TWINKLE -> (255f * (0.20f + 0.80f * (0.5f + 0.5f * sin(phase * 0.6f)))).toInt()
                PulseMode.SHIMMER -> (165f * max(0f, sin(phase * 0.55f)).pow(2)).toInt()
                PulseMode.BREATH -> (135 + 95 * (0.5f + 0.5f * sin(phase * 0.7f))).toInt()
                PulseMode.NONE -> 180
            }.coerceIn(0, 255)
            if (alphaA > 4) {
                out.add(
                    CosmeticRig.Placement(
                        anchor, VoxelMesh.EMPTY, m, piece.color, piece.color2,
                        CosmeticRig.Kind.GLOW, alphaA, glowA, -1,
                    ),
                )
            }
        }
        val glowB = c.glowB
        if (glowB != null) {
            val alphaB = (255f * (0.20f + 0.80f * (0.5f + 0.5f * sin(phase * 0.6f + 2.3f)))).toInt().coerceIn(0, 255)
            if (alphaB > 4) {
                out.add(
                    CosmeticRig.Placement(
                        anchor, VoxelMesh.EMPTY, m, piece.color, piece.color2,
                        CosmeticRig.Kind.GLOW, alphaB, glowB, -1,
                    ),
                )
            }
        }
    }

    /** The cape as the card and the offline previews show it: hanging at rest with a slight swing. */
    @JvmStatic
    fun preview(piece: CosmeticPiece, motion: CosmeticRig.Motion, out: MutableList<CosmeticRig.Placement>) =
        place(piece, motion, PREVIEW_LEAN, 0f, 0f, CosmeticRig.Anchor.CAPE, out)

    /** Samples the rendered cape face color at normalized pixel `(x, y)` in `[0..WIDTH) x [0..HEIGHT)`. */
    @JvmStatic
    fun colorAt(style: CosmeticStyle, inner: Boolean, x: Int, y: Int, color: Int, color2: Int): Int {
        val m = model(style).base
        val surface = CosmeticTextureCache.resolve(m, color, color2) ?: return 0xFF000000.toInt()
        val u = ((if (inner) WIDTH - 1 - x else x) + 0.5f) / WIDTH
        val v = (y + 0.5f) / HEIGHT
        return surface.sampleBilinear(u, v)
    }
}
