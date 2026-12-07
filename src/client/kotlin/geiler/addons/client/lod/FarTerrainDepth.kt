package geiler.addons.client.lod

/** The far plane the far terrain pass needs this frame; 0 asks for nothing, so vanilla's value stays. */
object FarTerrainDepth {
    @Volatile
    @JvmField
    var requested = 0f

    /** Called by `CameraFarTerrainMixin` with vanilla's far plane. */
    @JvmStatic
    fun extend(vanilla: Float): Float = FarTerrainRules.extendDepthFar(vanilla, requested)
}
