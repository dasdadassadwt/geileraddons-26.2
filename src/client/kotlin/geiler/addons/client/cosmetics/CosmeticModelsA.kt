package geiler.addons.client.cosmetics

/** Shared sparkle mesh for batch A cosmetics and flat wings. */
object CosmeticModelsA {
    /** Four-point star for sparkles and embers (glowing, tinted by the rig). */
    val SPARK: VoxelMesh by lazy {
        val g = VoxelGrid()
        g.set(0, 0, 0, 0, 1.15f)
        for (d in intArrayOf(-1, 1)) {
            g.set(d, 0, 0, 0, 0.95f)
            g.set(0, d, 0, 0, 0.95f)
            g.set(0, 0, d, 0, 0.85f)
        }
        g.set(2, 0, 0, 0, 0.7f); g.set(-2, 0, 0, 0, 0.7f); g.set(0, 2, 0, 0, 0.7f); g.set(0, -2, 0, 0, 0.7f)
        g.mesh(0.25f)
    }
}
