package geiler.addons.client.lod

import com.mojang.blaze3d.PrimitiveTopology
import com.mojang.blaze3d.buffers.GpuBuffer
import com.mojang.blaze3d.buffers.GpuBufferSlice
import com.mojang.blaze3d.buffers.Std140Builder
import com.mojang.blaze3d.pipeline.ColorTargetState
import com.mojang.blaze3d.pipeline.BlendFunction
import com.mojang.blaze3d.pipeline.DepthStencilState
import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.textures.FilterMode
import com.mojang.blaze3d.textures.GpuTextureView
import geiler.addons.client.mixin.LevelRendererChunkSamplerAccessor
import geiler.addons.client.render.GpuPassTimer
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelTerrainRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.DynamicUniforms
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.renderer.chunk.ChunkSectionLayerGroup
import net.minecraft.client.renderer.chunk.CompiledSectionMesh
import net.minecraft.core.BlockPos
import net.minecraft.util.Util
import net.minecraft.client.renderer.fog.FogRenderer
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.level.material.FogType
import net.minecraft.world.phys.AABB
import org.lwjgl.system.MemoryStack
import java.util.Optional
import java.util.OptionalDouble
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Draws the island's cached far terrain (plan section 8) in its own render pass after vanilla's opaque terrain (solid
 * and cutout) and before its translucent terrain (water), with vanilla's terrain pipelines, block atlas and lightmap.
 * Culling: frustum per region, chunks vanilla already draws, back-facing direction ranges; regions near to far.
 * A failure latches and stops drawing until the module is re-enabled. Render thread only, except [offer] and [reset].
 */
object FarTerrainRenderer {
    /** Margin beyond the farthest visible region for the far plane and the fog end. */
    private const val EDGE_MARGIN = 32.0
    private const val FOG_JUMP_BLOCKS = 64.0

    private class Region(
        val mesh: FarMesher.RegionMesh,
        val buffers: Array<GpuBuffer?>,
        val appearedAt: Long,
        val box: AABB,
        /** Vertex bytes held on the GPU, for the status line. */
        val bytes: Long,
    ) {
        var distance = 0.0
        var section: GpuBufferSlice? = null
        /** Per chunk slot: vanilla fully shows this chunk, so its far terrain is hidden (set once per frame). */
        val vanillaSlots = BooleanArray(RegionGrid.REGION_CHUNKS * RegionGrid.REGION_CHUNKS)
        /** Per chunk slot: [FarTerrainRules.handoff] state, kept across remeshes of the region. */
        var handoff = LongArray(RegionGrid.REGION_CHUNKS * RegionGrid.REGION_CHUNKS)
        /** Per chunk slot: compiled vanilla sections last frame, for [FarTerrainRules.holdWhileGrowing]. */
        var drawnSections = IntArray(RegionGrid.REGION_CHUNKS * RegionGrid.REGION_CHUNKS)
        var inView = false

        fun close() {
            for (buffer in buffers) buffer?.close()
        }
    }

    private class Incoming(val generation: Int, val mesh: FarMesher.RegionMesh?)

    private val incoming = ConcurrentLinkedQueue<Incoming>()

    /** Bumped by the worker on every island open or close; meshes of an older generation are dropped. */
    @Volatile
    private var generation = 0
    private var drawnGeneration = -1
    /** Meshes of this generation or older belong to a world already left: never drawn again. */
    private var blockedGeneration = -1
    private var drawnLevel: Any? = null
    private val probe = BlockPos.MutableBlockPos()
    private val regions = Long2ObjectOpenHashMap<Region>()
    private val visible = ArrayList<Region>()
    private var fogBuffer: GpuBuffer? = null
    private val timer = GpuPassTimer()
    private val hidden = BooleanArray(FarMesher.RANGES)
    private val firstIndex = IntArray(FarMesher.RANGES)
    private val indexCount = IntArray(FarMesher.RANGES)
    private val ranges = IntArray(FarMesher.RANGES * 2)
    private var lastAtlas: GpuTextureView? = null

    @Volatile var failure: String? = null
        private set

    // Diagnostics (render thread writes, client thread reads; values only).
    @Volatile var regionsResident = 0
    @Volatile var regionsDrawn = 0
    @Volatile var regionsCulled = 0
    @Volatile var chunksHidden = 0
    @Volatile var drawCalls = 0
    @Volatile var quadsDrawn = 0
    @Volatile var uploads = 0
    @Volatile var residentBytes = 0L
    @Volatile var farthest = 0.0
    @Volatile var passMicros = 0L
    @Volatile var chunksWaiting = 0
    /** Handed-off chunks whose vanilla terrain stopped drawing and went back to far terrain; counted per session. */
    @Volatile var handbacks = 0
    /** Chunks vanilla shows that keep their far terrain until the handoff hold ends. */
    @Volatile var chunksHeld = 0
    /** Frames where the far plane and fog end moved more than [FOG_JUMP_BLOCKS]; the module logs each new one. */
    @Volatile var fogJumps = 0
    @Volatile var lastFogJump = ""
    @Volatile var atlasChanged = false
    val gpuMillis: Double get() = timer.gpuMillis

    /** Worker: a fresh mesh for one region of [forGeneration]. */
    fun offer(forGeneration: Int, mesh: FarMesher.RegionMesh) {
        incoming.add(Incoming(forGeneration, mesh))
    }

    /** Worker: the island changed; drop everything older than [newGeneration]. */
    fun reset(newGeneration: Int) {
        generation = newGeneration
        incoming.add(Incoming(newGeneration, null))
    }

    fun onOpaque(context: LevelTerrainRenderContext) = draw(context, ChunkSectionLayerGroup.OPAQUE)

    fun onTranslucent(context: LevelTerrainRenderContext) = draw(context, ChunkSectionLayerGroup.TRANSLUCENT)

    private fun draw(context: LevelTerrainRenderContext, group: ChunkSectionLayerGroup) {
        if (failure != null) {
            // Latched: drop what the worker still sends so direct buffers do not pile up until the module is toggled.
            incoming.clear()
            return
        }
        if (!IslandLodModule.INSTANCE.isEnabled()) {
            if (regions.isNotEmpty()) release()
            return
        }
        try {
            val opaque = group == ChunkSectionLayerGroup.OPAQUE
            val started = System.nanoTime()
            if (opaque) {
                dropOnLevelChange()
                applyIncoming()
                cull(context)
            }
            if (visible.isEmpty()) {
                if (opaque) passMicros = 0
                return
            }
            val atlas = context.sectionsToRender()?.textureView() ?: return
            if (opaque && lastAtlas !== atlas) {
                if (lastAtlas != null) atlasChanged = true
                lastAtlas = atlas
            }
            val layers = if (opaque) OPAQUE_LAYERS else TRANSLUCENT_LAYERS
            pass(context, group, atlas, layers, opaque)
            val micros = (System.nanoTime() - started) / 1000
            if (opaque) passMicros = micros else passMicros += micros
        } catch (error: RuntimeException) {
            failure = "${error.javaClass.simpleName}: ${error.message}".take(200)
            release()
        }
    }

    /**
     * A new world (island switch) drops the old island at once: the worker only resets after writing the cache,
     * about a second later, and until then the old island would be drawn into the new world.
     */
    private fun dropOnLevelChange() {
        val level = Minecraft.getInstance().level
        if (level === drawnLevel) return
        if (drawnLevel != null) {
            closeRegions()
            blockedGeneration = generation
        }
        drawnLevel = level
    }

    private fun applyIncoming() {
        var uploaded = 0
        var bytes = 0L
        while (FarTerrainRules.uploadMore(uploaded, bytes)) {
            val next = incoming.peek() ?: break
            incoming.poll()
            if (next.generation <= blockedGeneration) continue
            if (next.mesh == null) {
                if (next.generation != drawnGeneration) closeRegions()
                drawnGeneration = next.generation
                continue
            }
            if (next.generation != generation) continue
            drawnGeneration = next.generation
            bytes += upload(next.mesh)
            uploaded++
        }
        regionsResident = regions.size
    }

    /** Returns the bytes uploaded. */
    private fun upload(mesh: FarMesher.RegionMesh): Long {
        val key = pack(mesh.regionX, mesh.regionZ)
        val old = regions.get(key)
        if (mesh.quadCount() == 0) {
            old?.let {
                it.close()
                residentBytes -= it.bytes
            }
            regions.remove(key)
            return 0L
        }
        val device = RenderSystem.getDevice()
        val buffers = arrayOfNulls<GpuBuffer>(FarMesher.LAYERS)
        var bytes = 0L
        try {
            for (layer in 0 until FarMesher.LAYERS) {
                val data = mesh.layers[layer] ?: continue
                val vertices = data.vertices ?: continue
                bytes += vertices.remaining()
                buffers[layer] = device.createBuffer(
                    { "GeilerAddons far terrain ${mesh.regionX},${mesh.regionZ} layer $layer" }, GpuBuffer.USAGE_VERTEX, vertices,
                )
            }
        } catch (error: RuntimeException) {
            for (buffer in buffers) buffer?.close()
            throw error
        }
        // The GPU holds the vertices now; only the ranges stay on the CPU (a region is several MB of direct memory).
        for (layer in mesh.layers) layer?.vertices = null
        val x = RegionGrid.originBlock(mesh.regionX).toDouble()
        val z = RegionGrid.originBlock(mesh.regionZ).toDouble()
        val box = AABB(x, mesh.minY.toDouble(), z, x + 64.0, mesh.maxY.toDouble(), z + 64.0)
        // A remesh of a region already shown keeps its fade; a new one fades in.
        val appeared = old?.appearedAt ?: System.currentTimeMillis()
        old?.let {
            it.close()
            residentBytes -= it.bytes
        }
        val region = Region(mesh, buffers, appeared, box, bytes)
        old?.let {
            region.handoff = it.handoff
            region.drawnSections = it.drawnSections
        }
        regions.put(key, region)
        residentBytes += bytes
        uploads++
        return bytes
    }

    /**
     * Range and frustum culling and near-to-far order; also sets the far plane request for the next frame. The far
     * plane and fog end come from every region in range, not only the ones in view: taken from the frustum they
     * jumped whenever the camera turned, and the fog band slid over the far terrain.
     */
    private fun cull(context: LevelTerrainRenderContext) {
        visible.clear()
        val camera = context.levelState().cameraRenderState
        val frustum = camera.cullFrustum
        val cam = camera.pos
        var culled = 0
        var far = 0.0
        var any = false
        for (region in regions.values) {
            val dx = maxOf(region.box.minX - cam.x, 0.0, cam.x - region.box.maxX)
            val dz = maxOf(region.box.minZ - cam.z, 0.0, cam.z - region.box.maxZ)
            region.distance = dx * dx + dz * dz
            any = true
            val farX = maxOf(Math.abs(region.box.minX - cam.x), Math.abs(region.box.maxX - cam.x))
            val farZ = maxOf(Math.abs(region.box.minZ - cam.z), Math.abs(region.box.maxZ - cam.z))
            far = maxOf(far, Math.sqrt(farX * farX + farZ * farZ))
            region.inView = frustum.isVisible(region.box)
            if (!region.inView) {
                culled++
                continue
            }
            visible.add(region)
        }
        visible.sortBy { it.distance }
        markVanillaChunks(context, cam.x, cam.z)
        regionsCulled = culled
        if (farthest > 0.0 && far > 0.0 && Math.abs(far - farthest) > FOG_JUMP_BLOCKS) {
            fogJumps++
            lastFogJump = "${farthest.toInt()}->${far.toInt()}"
        }
        farthest = far
        FarTerrainDepth.requested = if (!any) 0f else (far + EDGE_MARGIN).toFloat()
    }

    /** Only Render LODs: vanilla terrain is skipped (mixin) while far terrain is ready to stand in for it. */
    @JvmStatic
    fun hidesVanillaTerrain(): Boolean {
        val module = IslandLodModule.INSTANCE
        return failure == null && module.isEnabled() && module.lodOnly() && regions.isNotEmpty()
    }

    /**
     * Whether far terrain covers the chunk holding block column [blockX], [blockZ]. Vanilla then skips its fade-in
     * there (mixin): the fade starts in fog colour in front of the far terrain and flashed white. Render thread only.
     */
    @JvmStatic
    fun coversSection(blockX: Int, blockZ: Int): Boolean {
        if (failure != null || regions.isEmpty() || !IslandLodModule.INSTANCE.isEnabled()) return false
        val chunkX = blockX shr 4
        val chunkZ = blockZ shr 4
        val region = regions.get(pack(RegionGrid.regionOf(chunkX), RegionGrid.regionOf(chunkZ))) ?: return false
        val slot = RegionGrid.slotOf(chunkX, chunkZ)
        for (layer in region.mesh.layers) if (layer != null && layer.counts.sliceSum(slot) > 0) return true
        return false
    }

    /**
     * Rule 4: hide a chunk's far terrain only where vanilla really shows it: loaded, inside the render distance, and
     * vanilla has drawn sections there with none still fading in ([FarTerrainRules.chunkShown]). Chunks at the edge of
     * what the server sent are often loaded but never compiled (a neighbour is missing), and a fresh one fades in from
     * fog colour; both keep their far terrain.
     */
    private fun markVanillaChunks(context: LevelTerrainRenderContext, camX: Double, camZ: Double) {
        val client = Minecraft.getInstance()
        val source = client.level?.chunkSource
        val viewArea = context.levelRenderer().viewArea()
        val cameraChunkX = Math.floorDiv(camX.toInt(), 16)
        val cameraChunkZ = Math.floorDiv(camZ.toInt(), 16)
        val renderDistance = client.options.effectiveRenderDistance
        val now = Util.getMillis()
        var waiting = 0
        var held = 0
        if (IslandLodModule.INSTANCE.lodOnly()) {
            // Vanilla terrain is not drawn: far terrain stands in on every chunk.
            for (region in regions.values) {
                region.vanillaSlots.fill(false)
                region.handoff.fill(0L)
            }
            chunksWaiting = 0
            chunksHeld = 0
            return
        }
        for (region in regions.values) {
            val minSection = maxOf(Math.floorDiv(region.box.minY.toInt(), 16), viewArea?.minSectionY() ?: 0)
            val maxSection = minOf(Math.floorDiv(region.box.maxY.toInt() - 1, 16), viewArea?.maxSectionY() ?: -1)
            for (slot in region.vanillaSlots.indices) {
                val chunkX = region.mesh.regionX * RegionGrid.REGION_CHUNKS + slot % RegionGrid.REGION_CHUNKS
                val chunkZ = region.mesh.regionZ * RegionGrid.REGION_CHUNKS + slot / RegionGrid.REGION_CHUNKS
                val inRange = source != null && viewArea != null &&
                    RegionGrid.vanillaDraws(chunkX, chunkZ, cameraChunkX, cameraChunkZ, renderDistance, source.hasChunk(chunkX, chunkZ))
                var shown = false
                var drawn = 0
                if (inRange) {
                    var fading = 0
                    for (sy in minSection..maxSection) {
                        probe.set(chunkX * 16, sy * 16, chunkZ * 16)
                        val section = viewArea!!.getRenderSectionAt(probe) ?: continue
                        val origin = section.renderOrigin
                        if (origin.x != probe.x || origin.y != probe.y || origin.z != probe.z) continue
                        val mesh = section.getSectionMesh()
                        if (mesh === CompiledSectionMesh.UNCOMPILED || mesh === CompiledSectionMesh.EMPTY) continue
                        drawn++
                        if (section.getVisibility(now) < 1f) fading++
                    }
                    shown = FarTerrainRules.chunkShown(drawn, fading)
                }
                val drawnBefore = region.drawnSections[slot]
                region.drawnSections[slot] = drawn
                if (!region.inView) {
                    region.handoff[slot] = FarTerrainRules.outOfView(region.handoff[slot], shown)
                    continue
                }
                if (inRange && !shown) waiting++
                val before = FarTerrainRules.holdWhileGrowing(region.handoff[slot], drawnBefore, drawn)
                val state = FarTerrainRules.handoff(before, inRange, shown, now)
                if (before < 0L && state == 0L && inRange) handbacks++
                region.handoff[slot] = state
                val handedOff = FarTerrainRules.handedOff(state)
                if (shown && !handedOff) held++
                region.vanillaSlots[slot] = handedOff
            }
        }
        chunksWaiting = waiting
        chunksHeld = held
    }

    private fun pass(
        context: LevelTerrainRenderContext,
        group: ChunkSectionLayerGroup,
        atlas: GpuTextureView,
        layers: IntArray,
        opaque: Boolean,
    ) {
        val client = Minecraft.getInstance()
        val level = client.level ?: return
        val camera = context.levelState().cameraRenderState
        val cam = camera.pos
        val device = RenderSystem.getDevice()
        val encoder = device.createCommandEncoder()
        val fog = writeFog(encoder, camera.fogData, client)

        val now = System.currentTimeMillis()
        val fadeIn = IslandLodModule.INSTANCE.fadeIn()
        val infos = Array(visible.size) { i ->
            val region = visible[i]
            DynamicUniforms.ChunkSectionInfo(
                camera.viewRotationMatrix,
                RegionGrid.originBlock(region.mesh.regionX), 0, RegionGrid.originBlock(region.mesh.regionZ),
                FarTerrainRules.fadeVisibility(now - region.appearedAt, fadeIn), atlas.getWidth(0), atlas.getHeight(0),
            )
        }
        val sections = RenderSystem.getDynamicUniforms().writeChunkSections(*infos)
        for (i in visible.indices) visible[i].section = sections[i]

        var maxQuads = 0
        for (region in visible) for (layer in layers) maxQuads = maxOf(maxQuads, region.mesh.layers[layer]?.quadCount ?: 0)
        if (maxQuads == 0) return
        val indices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS)
        val indexBuffer = indices.getBuffer(maxQuads * 6)
        val sampler = (context.levelRenderer() as LevelRendererChunkSamplerAccessor).`geileraddons$chunkLayerSampler`()
            ?: RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR, true)
        var calls = 0
        var quads = 0
        var hiddenChunks = 0
        var drawnRegions = 0
        val target = group.outputTarget()
        val timing = if (opaque) timer.start() else null
        encoder.createRenderPass(
            { "GeilerAddons far terrain ${group.label()}" },
            target.getColorTextureView()!!, Optional.empty(),
            target.getDepthTextureView(), OptionalDouble.empty(),
        ).use { pass ->
            if (timing != null) pass.writeTimestamp(timing, 0)
            RenderSystem.bindDefaultUniforms(pass)
            pass.bindTexture("Sampler0", atlas, sampler)
            pass.bindTexture("Sampler2", client.gameRenderer.lightmap(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR))
            pass.setUniform("Fog", fog)
            for (layer in layers) {
                pass.setPipeline(PIPELINES[layer])
                pass.setIndexBuffer(indexBuffer, indices.type())
                for (region in visible) {
                    val mesh = region.mesh.layers[layer] ?: continue
                    val buffer = region.buffers[layer] ?: continue
                    val box = region.box
                    val directions = FarTerrainRules.visibleDirections(cam.x, cam.y, cam.z, box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ)
                    for (slot in 0 until 16) {
                        val vanilla = region.vanillaSlots[slot]
                        if (vanilla && layer == layers[0] && mesh.counts.sliceSum(slot) > 0) hiddenChunks++
                        for (dir in 0 until 6) {
                            val index = slot * 6 + dir
                            hidden[index] = vanilla || (directions and (1 shl dir)) == 0
                            firstIndex[index] = mesh.firsts[index] * 6
                            indexCount[index] = mesh.counts[index] * 6
                        }
                    }
                    val pairs = RegionGrid.visibleRanges(firstIndex, indexCount, hidden, ranges)
                    if (pairs == 0) continue
                    pass.setUniform("ChunkSection", region.section!!)
                    pass.setVertexBuffer(0, buffer.slice())
                    for (p in 0 until pairs) {
                        pass.drawIndexed(ranges[p * 2 + 1], 1, ranges[p * 2], 0, 0)
                        quads += ranges[p * 2 + 1] / 6
                    }
                    calls += pairs
                    drawnRegions++
                }
            }
            if (timing != null) pass.writeTimestamp(timing, 1)
        }
        if (opaque) {
            drawCalls = calls
            quadsDrawn = quads
            chunksHidden = hiddenChunks
            regionsDrawn = drawnRegions
        } else {
            drawCalls += calls
            quadsDrawn += quads
        }
    }

    private fun IntArray.sliceSum(slot: Int): Int {
        var sum = 0
        for (dir in 0 until 6) sum += this[slot * 6 + dir]
        return sum
    }

    /** Vanilla's fog with the render-distance term pushed out to the island edge, and air haze stretched to it; or the Custom Fog band. */
    private fun writeFog(
        encoder: com.mojang.blaze3d.systems.CommandEncoder,
        data: net.minecraft.client.renderer.fog.FogData,
        client: Minecraft,
    ): GpuBuffer {
        val fog = fogBuffer ?: RenderSystem.getDevice().createBuffer(
            { "GeilerAddons far terrain fog" }, GpuBuffer.USAGE_UNIFORM or GpuBuffer.USAGE_COPY_DST,
            FogRenderer.FOG_UBO_SIZE.toLong(),
        ).also { fogBuffer = it }
        // Extended Fog off: vanilla fog unchanged, so far terrain past the render distance fades into it.
        val wanted = if (IslandLodModule.INSTANCE.extendedFog()) (farthest + EDGE_MARGIN).toFloat() else 0f
        val module = IslandLodModule.INSTANCE
        // Custom Fog: the player's band in blocks replaces the render-distance fog and the air haze of the far pass.
        val custom = if (module.customFog()) FarTerrainRules.customFog(module.fogStart(), module.fogEnd()) else null
        val range = custom ?: FarTerrainRules.renderDistanceFog(data.renderDistanceStart, data.renderDistanceEnd, wanted)
        val player = client.player
        val inAir = client.gameRenderer.mainCamera().getFluidInCamera().let { it == FogType.ATMOSPHERIC || it == FogType.NONE } &&
            player != null && !player.hasEffect(MobEffects.BLINDNESS) && !player.hasEffect(MobEffects.DARKNESS)
        val env = if (inAir) custom ?: FarTerrainRules.atmosphericFog(data.environmentalStart, data.environmentalEnd, wanted)
        else floatArrayOf(data.environmentalStart, data.environmentalEnd)
        MemoryStack.stackPush().use { stack ->
            encoder.writeToBuffer(
                fog.slice(),
                Std140Builder.onStack(stack, FogRenderer.FOG_UBO_SIZE)
                    .putVec4(data.color)
                    .putFloat(env[0])
                    .putFloat(env[1])
                    .putFloat(range[0])
                    .putFloat(range[1])
                    .putFloat(data.skyEnd)
                    .putFloat(data.cloudEnd)
                    .get(),
            )
        }
        return fog
    }

    /** Takes and clears the "atlas changed" flag (resource reload): the worker then remeshes every region. */
    fun takeAtlasChanged(): Boolean {
        if (!atlasChanged) return false
        atlasChanged = false
        return true
    }

    private fun closeRegions() {
        for (region in regions.values) region.close()
        regions.clear()
        visible.clear()
        residentBytes = 0L
        regionsResident = 0
        regionsDrawn = 0
        FarTerrainDepth.requested = 0f
    }

    /** Frees every GPU buffer. Meshes come back from the worker on the next island open. */
    fun release() {
        closeRegions()
        incoming.clear()
        fogBuffer?.close()
        fogBuffer = null
        timer.close()
        drawnGeneration = -1
    }

    fun clearFailure() {
        failure = null
    }

    private fun pack(x: Int, z: Int): Long = (x.toLong() shl 32) or (z.toLong() and 0xFFFFFFFFL)

    /**
     * Vanilla's solid, cutout and translucent terrain pipelines (same snippet, shaders and defines as
     * `RenderPipelines`) with a depth bias that pushes far terrain behind real blocks at the same spot: while a chunk
     * waits for its handoff both are drawn, and without the bias they z-fight. Reverse-Z (26.2): a negative bias
     * pushes back. Constant only, no slope term: see [FarTerrainRules.FAR_DEPTH_BIAS_SLOPE].
     */
    private val PIPELINES: Array<RenderPipeline> = arrayOf(
        farPipeline("solid", RenderPipeline.builder(RenderPipelines.TERRAIN_SNIPPET)),
        farPipeline("cutout", RenderPipeline.builder(RenderPipelines.TERRAIN_SNIPPET).withShaderDefine("ALPHA_CUTOUT", 0.5f)),
        farPipeline(
            "translucent",
            RenderPipeline.builder(RenderPipelines.TERRAIN_SNIPPET)
                .withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT))
                .withShaderDefine("ALPHA_CUTOUT", 0.1f),
        ),
    )

    private fun farPipeline(name: String, builder: RenderPipeline.Builder): RenderPipeline = RenderPipelines.register(
        builder.withLocation("pipeline/geileraddons_far_terrain_$name")
            .withDepthStencilState(DepthStencilState(
                DepthStencilState.DEFAULT.depthTest(), true,
                FarTerrainRules.FAR_DEPTH_BIAS_SLOPE, FarTerrainRules.FAR_DEPTH_BIAS_CONSTANT,
            ))
            .build(),
    )
    private val OPAQUE_LAYERS = intArrayOf(FarMesher.LAYER_SOLID, FarMesher.LAYER_CUTOUT)
    private val TRANSLUCENT_LAYERS = intArrayOf(FarMesher.LAYER_TRANSLUCENT)
}
