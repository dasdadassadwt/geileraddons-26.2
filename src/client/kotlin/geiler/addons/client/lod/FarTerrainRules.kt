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
     * The player's Custom Fog band `[start, end]` in blocks: start 0..4095, end at least one block past it and at most
     * 4096. A non-finite setting gives 0..256 rather than NaN fog.
     */
    @JvmStatic
    fun customFog(start: Float, end: Float): FloatArray {
        if (!start.isFinite() || !end.isFinite()) return floatArrayOf(0f, 256f)
        val safeStart = start.coerceIn(0f, 4095f)
        return floatArrayOf(safeStart, end.coerceIn(safeStart + 1f, 4096f))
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

    /** How long vanilla must show a chunk, with no further section appearing in it, before its far terrain hides. */
    const val HANDOFF_HOLD_MS = 250L
    /** [handoff] state of a chunk whose far terrain is hidden while vanilla keeps drawing it. */
    const val HANDED_OFF = -1L
    /** How long vanilla must stop drawing a handed-off chunk before its far terrain comes back. */
    const val HANDBACK_DELAY_MS = 500L

    /**
     * Per-chunk handoff between far terrain and vanilla. [since] is 0 (vanilla not showing), the time vanilla started
     * showing it ([shownNow] from [chunkShown]), [HANDED_OFF], or `-2 - lostAt` once a handed-off chunk stopped
     * drawing at `lostAt`. A chunk's sections compile over several frames when you move fast, so one shown frame must
     * not hide the far terrain (gap), and a brief recompile or fade must not bring it back (flicker): a handed-off
     * chunk returns to far terrain only after vanilla has not drawn it for [HANDBACK_DELAY_MS], so a chunk vanilla
     * never finishes does not stay empty. Out of range or unloaded resets it at once.
     */
    @JvmStatic
    fun handoff(since: Long, inRange: Boolean, shownNow: Boolean, now: Long): Long = when {
        !inRange -> 0L
        since < 0L -> when {
            shownNow -> HANDED_OFF
            since == HANDED_OFF -> -2L - now
            now - (-2L - since) >= HANDBACK_DELAY_MS -> 0L
            else -> since
        }
        !shownNow -> 0L
        since == 0L -> now
        now - since >= HANDOFF_HOLD_MS -> HANDED_OFF
        else -> since
    }

    /**
     * [since] for a chunk that went from [drawnBefore] to [drawn] compiled sections: a running hold starts over while
     * sections still arrive, so the short hold never hides far terrain in front of a half-built chunk.
     */
    @JvmStatic
    fun holdWhileGrowing(since: Long, drawnBefore: Int, drawn: Int): Long = if (since > 0L && drawn > drawnBefore) 0L else since

    /**
     * [handoff] state of a chunk whose region is out of view: a finished handoff stays while vanilla still has the
     * chunk, so turning around does not bring old far terrain back; an unfinished one starts over once in view.
     */
    @JvmStatic
    fun outOfView(since: Long, shownNow: Boolean): Long = if (handedOff(since) && shownNow) HANDED_OFF else 0L

    /** True while vanilla owns the chunk, including the short wait before far terrain returns. */
    @JvmStatic
    fun handedOff(state: Long): Boolean = state < 0L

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
