package geiler.addons.client.cosmetics

/**
 * Flat-plane textured geometry for all 12 wing styles (the 7 redesigned existing wings plus the 5 new
 * Badlion-style wings). Every wing is built once as a sleek curved 5-column double-sided quad plane in
 * model pixels (left side: +x outward, +y down, +z gently bowed backward), with optional emissive glow
 * overlay panels sitting 0.08 px proud of the base plane.
 */
object FlatWingModels {
    /** Base panel plus up to two optional emissive glow overlays (e.g., two twinkle groups on Constellation). */
    class WingPanels(
        @JvmField val base: TexturedMesh,
        @JvmField val glow: TexturedMesh? = null,
        @JvmField val glowB: TexturedMesh? = null,
        @JvmField val baseKind: CosmeticRig.Kind = CosmeticRig.Kind.SOLID,
        @JvmField val baseAlpha: Int = 255,
    )

    private fun panel(
        key: String,
        mode: TexturedMesh.TintMode,
        width: Float = 24f,
        height: Float = 24f,
        rootY: Float = 8f,
        bowZ: Float = 2.6f,
        zOffset: Float = 0f,
    ): TexturedMesh = TexturedMesh.flatWingPanel(key, mode, width, height, rootY, bowZ, zOffset)

    val ANGEL: WingPanels by lazy {
        WingPanels(panel("wings/angel", TexturedMesh.TintMode.COMPOSITE_DUAL, width = 26f, height = 26f, rootY = 9f, bowZ = 3.0f))
    }
    val DEVIL: WingPanels by lazy {
        WingPanels(panel("wings/devil", TexturedMesh.TintMode.COMPOSITE_DUAL, width = 24f, height = 24f, rootY = 8f, bowZ = 3.2f))
    }
    val DRAGON: WingPanels by lazy {
        WingPanels(panel("wings/dragon", TexturedMesh.TintMode.COMPOSITE_DUAL, width = 27f, height = 27f, rootY = 9.5f, bowZ = 3.4f))
    }
    val FAIRY: WingPanels by lazy {
        WingPanels(
            base = panel("wings/fairy", TexturedMesh.TintMode.COMPOSITE_DUAL, width = 24f, height = 24f, rootY = 12f, bowZ = 2.0f),
            glow = panel("wings/fairy_glow", TexturedMesh.TintMode.TINT_C1, width = 24f, height = 24f, rootY = 12f, bowZ = 2.0f, zOffset = -0.08f),
            baseKind = CosmeticRig.Kind.TRANSLUCENT,
            baseAlpha = 235,
        )
    }
    val PHOENIX: WingPanels by lazy {
        WingPanels(
            base = panel("wings/phoenix", TexturedMesh.TintMode.COMPOSITE_DUAL, width = 27f, height = 27f, rootY = 10f, bowZ = 3.0f),
            glow = panel("wings/phoenix_glow", TexturedMesh.TintMode.TINT_C1, width = 27f, height = 27f, rootY = 10f, bowZ = 3.0f, zOffset = -0.08f),
        )
    }
    val MECHANICAL: WingPanels by lazy {
        WingPanels(panel("wings/mechanical", TexturedMesh.TintMode.COMPOSITE_DUAL, width = 25f, height = 25f, rootY = 8f, bowZ = 2.2f))
    }
    val CRYSTAL: WingPanels by lazy {
        WingPanels(
            base = panel("wings/crystal", TexturedMesh.TintMode.COMPOSITE_DUAL, width = 26f, height = 26f, rootY = 12.5f, bowZ = 2.0f),
            glow = panel("wings/crystal_glow", TexturedMesh.TintMode.TINT_C0, width = 26f, height = 26f, rootY = 12.5f, bowZ = 2.0f, zOffset = -0.08f),
            baseKind = CosmeticRig.Kind.TRANSLUCENT,
            baseAlpha = 240,
        )
    }
    val GREEN_NEON_DRAGON: WingPanels by lazy {
        WingPanels(
            base = panel("wings/green_neon_dragon", TexturedMesh.TintMode.COMPOSITE_DUAL, width = 25f, height = 25f, rootY = 7f, bowZ = 2.8f),
            glow = panel("wings/green_neon_dragon_glow", TexturedMesh.TintMode.TINT_C0, width = 25f, height = 25f, rootY = 7f, bowZ = 2.8f, zOffset = -0.08f),
        )
    }
    val MYSTIC_FEATHER: WingPanels by lazy {
        WingPanels(
            base = panel("wings/mystic_feather", TexturedMesh.TintMode.FULL_COLOR, width = 26f, height = 26f, rootY = 10f, bowZ = 2.8f),
            glow = panel("wings/mystic_feather_glow", TexturedMesh.TintMode.FULL_COLOR, width = 26f, height = 26f, rootY = 10f, bowZ = 2.8f, zOffset = -0.08f),
        )
    }
    val CONSTELLATION: WingPanels by lazy {
        WingPanels(
            base = panel("wings/constellation", TexturedMesh.TintMode.COMPOSITE_DUAL, width = 26f, height = 26f, rootY = 12.5f, bowZ = 2.0f),
            glow = panel("wings/constellation_glow", TexturedMesh.TintMode.TINT_C0, width = 26f, height = 26f, rootY = 12.5f, bowZ = 2.0f, zOffset = -0.08f),
            glowB = panel("wings/constellation_glow_b", TexturedMesh.TintMode.TINT_C0, width = 26f, height = 26f, rootY = 12.5f, bowZ = 2.0f, zOffset = -0.10f),
            baseKind = CosmeticRig.Kind.TRANSLUCENT,
            baseAlpha = 235,
        )
    }
    val PURPLE_LIGHTNING: WingPanels by lazy {
        WingPanels(
            base = panel("wings/purple_lightning", TexturedMesh.TintMode.COMPOSITE_DUAL, width = 26f, height = 26f, rootY = 13f, bowZ = 2.2f),
            glow = panel("wings/purple_lightning_glow", TexturedMesh.TintMode.TINT_C0, width = 26f, height = 26f, rootY = 13f, bowZ = 2.2f, zOffset = -0.08f),
            baseKind = CosmeticRig.Kind.TRANSLUCENT,
            baseAlpha = 245,
        )
    }
    val CHROMA: WingPanels by lazy {
        WingPanels(
            base = panel("wings/chroma", TexturedMesh.TintMode.CHROMA, width = 26f, height = 26f, rootY = 11.5f, bowZ = 2.4f),
            baseKind = CosmeticRig.Kind.GLOW,
            baseAlpha = 245,
        )
    }

    @JvmStatic
    fun panels(style: CosmeticStyle): WingPanels = when (style) {
        CosmeticStyle.ANGEL_WINGS -> ANGEL
        CosmeticStyle.DEVIL_WINGS -> DEVIL
        CosmeticStyle.DRAGON_WINGS -> DRAGON
        CosmeticStyle.FAIRY_WINGS -> FAIRY
        CosmeticStyle.PHOENIX_WINGS -> PHOENIX
        CosmeticStyle.MECHANICAL_WINGS -> MECHANICAL
        CosmeticStyle.CRYSTAL_WINGS -> CRYSTAL
        CosmeticStyle.GREEN_NEON_DRAGON_WINGS -> GREEN_NEON_DRAGON
        CosmeticStyle.MYSTIC_FEATHER_WINGS -> MYSTIC_FEATHER
        CosmeticStyle.CONSTELLATION_WINGS -> CONSTELLATION
        CosmeticStyle.PURPLE_LIGHTNING_WINGS -> PURPLE_LIGHTNING
        CosmeticStyle.CHROMA_WINGS -> CHROMA
        else -> ANGEL
    }
}
