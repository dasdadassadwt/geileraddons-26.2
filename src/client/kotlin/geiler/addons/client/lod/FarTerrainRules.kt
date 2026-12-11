package geiler.addons.client.lod

/** Pure far-plane and fog arithmetic for the far terrain pass (plan section 8). */
object FarTerrainRules {
    /** Far plane cap: an island diagonal is about 700 blocks, so 4096 leaves room without wrecking depth precision. */
    const val MAX_DEPTH_FAR = 4096f

    /**
     * Far terrain depth bias (reverse-Z, pushes back so real blocks win where both draw). No slope term: far away a
     * grazing face's depth slope spans blocks per pixel, so a slope bias let hidden faces flicker through as the camera
     * moved. The constant alone is 2^-23 of the depth per step, so -1000 pushes back about distance / 8400 blocks.
     */
    const val FAR_DEPTH_BIAS_SLOPE = 0f
    const val FAR_DEPTH_BIAS_CONSTANT = -1000f

    /** Vanilla's [vanilla] far plane, raised to [wanted] when that is farther and valid; never lowered. */
    @JvmStatic
    fun extendDepthFar(vanilla: Float, wanted: Float): Float {
        if (!wanted.isFinite() || wanted <= vanilla) return vanilla
        return minOf(wanted, MAX_DEPTH_FAR)
    }

    /**
     * Render-distance fog `[start, end]` for the far pass: vanilla's when it already reaches [wantedEnd], otherwise
     * ending at [wantedEnd] with vanilla's fade width. Environmental fog (water, lava, blindness) is not touched here.
     */
    @JvmStatic
    fun renderDistanceFog(vanillaStart: Float, vanillaEnd: Float, wantedEnd: Float): FloatArray {
        if (!wantedEnd.isFinite() || wantedEnd <= vanillaEnd) return floatArrayOf(vanillaStart, vanillaEnd)
        val width = (vanillaEnd - vanillaStart).coerceAtLeast(0f)
        return floatArrayOf(wantedEnd - width, wantedEnd)
    }

    /**
     * Air haze `[start, end]` (vanilla's atmospheric environmental fog, 0..1024 in clear weather) stretched with its
     * shape kept so it ends at [wantedEnd] instead of fully fogging farther terrain. Only for air: water, lava,
     * blindness and darkness keep vanilla's environmental fog.
     */
    @JvmStatic
    fun atmosphericFog(start: Float, end: Float, wantedEnd: Float): FloatArray {
        if (!wantedEnd.isFinite() || end <= 0f || wantedEnd <= end) return floatArrayOf(start, end)
        return floatArrayOf(start * (wantedEnd / end), wantedEnd)
    }

    /**
     * Directions ([FarMesher] order, as a bit mask) whose faces can face the camera somewhere in the box: a face
     * pointing up is only seen from above the box's lowest point, one pointing east only from east of its west edge.
     */
    @JvmStatic
    fun visibleDirections(
        camX: Double, camY: Double, camZ: Double,
        minX: Double, minY: Double, minZ: Double, maxX: Double, maxY: Double, maxZ: Double,
    ): Int {
        var mask = FarMesher.ALL_DIRECTIONS
        if (camY < minY) mask = mask and (1 shl FarMesher.DIR_UP).inv()
        if (camY > maxY) mask = mask and (1 shl FarMesher.DIR_DOWN).inv()
        if (camZ > maxZ) mask = mask and (1 shl FarMesher.DIR_NORTH).inv()
        if (camZ < minZ) mask = mask and (1 shl FarMesher.DIR_SOUTH).inv()
        if (camX > maxX) mask = mask and (1 shl FarMesher.DIR_WEST).inv()
        if (camX < minX) mask = mask and (1 shl FarMesher.DIR_EAST).inv()
        return mask
    }

    const val FADE_MS = 400L

    /** `ChunkVisibility` for a region whose mesh appeared [ageMs] ago: vanilla's fade-in, over [FADE_MS]. */
    @JvmStatic
    @JvmOverloads
    fun fadeVisibility(ageMs: Long, fadeIn: Boolean = true): Float =
        if (!fadeIn) 1f else (ageMs.toFloat() / FADE_MS).coerceIn(0f, 1f)

    /** How long vanilla must show a chunk without a break before its far terrain hides. */
    const val HANDOFF_HOLD_MS = 1000L
    /** [handoff] state of a chunk whose far terrain is hidden until it leaves the render distance or unloads. */
    const val HANDED_OFF = -1L

    /**
     * Per-chunk handoff from far terrain to vanilla. [since] is 0 (vanilla not showing), the time vanilla started
     * showing it ([shownNow] from [chunkShown]), or [HANDED_OFF]. A chunk's sections compile over several frames when
     * you move fast, so one shown frame must not hide the far terrain (gap); once handed off it stays hidden, so
     * recompiles and fades do not flip it back and forth (flicker). Out of range or unloaded resets it at once.
     */
    @JvmStatic
    fun handoff(since: Long, inRange: Boolean, shownNow: Boolean, now: Long): Long = when {
        !inRange -> 0L
        since == HANDED_OFF -> HANDED_OFF
        !shownNow -> 0L
        since == 0L -> now
        now - since >= HANDOFF_HOLD_MS -> HANDED_OFF
        else -> since
    }

    @JvmStatic
    fun handedOff(state: Long): Boolean = state == HANDED_OFF

    /** Max Distance setting: a region is drawn when its squared horizontal distance is within [maxChunks] chunks. */
    @JvmStatic
    fun withinRange(distanceSq: Double, maxChunks: Int): Boolean {
        val blocks = maxChunks * 16.0
        return distanceSq <= blocks * blocks
    }

    /**
     * Whether vanilla covers a chunk's far terrain, from its compiled non-empty sections ([drawn]) and how many of
     * those still fade in from fog colour ([fading]). No drawn section: an edge chunk vanilla has not compiled, keep
     * the far terrain (else a gap). Uncompiled sections are ignored: vanilla never compiles sections its occlusion
     * graph does not reach (buried or out of view), and waiting for them left far terrain on real blocks.
     */
    @JvmStatic
    fun chunkShown(drawn: Int, fading: Int): Boolean = drawn > 0 && fading == 0

    const val UPLOADS_PER_FRAME = 4
    /** A big region is several MB of vertices: more than this per frame stutters. */
    const val UPLOAD_BYTES_PER_FRAME = 2L * 1024 * 1024

    /** Upload another region this frame after [uploaded] regions and [bytes] bytes? The first always goes. */
    @JvmStatic
    fun uploadMore(uploaded: Int, bytes: Long): Boolean =
        uploaded == 0 || (uploaded < UPLOADS_PER_FRAME && bytes < UPLOAD_BYTES_PER_FRAME)
}
