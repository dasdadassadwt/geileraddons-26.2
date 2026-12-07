package geiler.addons.client.module.impl

import geiler.addons.client.render.TracerGeometry
import com.mojang.authlib.GameProfile
import com.mojang.blaze3d.vertex.PoseStack
import geiler.addons.GeilerAddons
import geiler.addons.client.config.GeilerAddonsLog
import geiler.addons.client.dungeon.DungeonContextTracker
import geiler.addons.client.dungeon.DungeonMapRoomDetector
import geiler.addons.client.dungeon.DungeonRoomTracker
import geiler.addons.client.farming.PestAnimation
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.ChoiceSetting
import geiler.addons.client.module.ColorSetting
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleAction
import geiler.addons.client.module.NumberSetting
import geiler.addons.client.module.Setting
import geiler.addons.client.module.SettingGroup
import geiler.addons.client.module.TextSetting
import geiler.addons.client.party.PartyListBackend
import geiler.addons.client.render.EspRenderer
import geiler.addons.client.render.GeilerAddonsRenderTypes
import geiler.addons.client.render.WorldRenderBuffer
import geiler.addons.client.utility.JavaStringSemantics
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.EntityHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import org.joml.Vector3fc
import java.util.Collections
import java.util.HashMap
import java.util.HashSet
import java.util.IdentityHashMap
import java.util.Locale
import java.util.UUID

/** Pure readiness gate for manual capture; inputs are snapshots, not Minecraft client objects. */
object DungeonMobEspCaptureReadiness {
    @JvmStatic
    fun isReady(levelPresent: Boolean, playerPresent: Boolean, inDungeon: Boolean): Boolean =
        levelPresent && playerPresent && inDungeon
}

/** Independent starred-mob and miniboss highlights collected under one dungeon module. */
class DungeonMobEspModule private constructor(
    internal val settings: Settings,
) : Module(
    "Dungeon Mob ESP",
    "Highlights starred dungeon mobs, minibosses, and Fels.",
    Category.F7,
    false,
    settings.starredEnabled,
    settings.starredOnlyRoom,
    settings.starredRange,
    settings.depthCheck,
    settings.starredStyle,
    settings.starredOutline,
    settings.starredFill,
    settings.starredLineWidth,
    settings.starredRingCount,
    settings.starredRingHeight,
    settings.starredRingRadius,
    settings.starredRingSpeed,
    settings.starredRingLineWidth,
    settings.minibossEnabled,
    settings.minibossRange,
    settings.minibossOnlyRoom,
    settings.minibossStyle,
    settings.minibossOnlyStarred,
    settings.minibossOutline,
    settings.minibossFill,
    settings.minibossLineWidth,
    settings.minibossTracer,
    settings.minibossTracerColor,
    settings.minibossTracerWidth,
    settings.minibossRingCount,
    settings.minibossRingHeight,
    settings.minibossRingRadius,
    settings.minibossRingSpeed,
    settings.minibossRingLineWidth,
    settings.appearanceCapture,
    settings.manualAppearanceLabel,
    settings.captureCrosshairAppearance,
    settings.felsEnabled,
    settings.felOnlyRoom,
    settings.highlightFels,
    settings.highlightFelSkulls,
    settings.felStyle,
    settings.felOutline,
    settings.felFill,
    settings.felLineWidth,
    settings.felRingCount,
    settings.felRingHeight,
    settings.felRingRadius,
    settings.felRingSpeed,
    settings.felRingLineWidth,
    settings.felSkullTracer,
    settings.felTracerColor,
    settings.felTracerWidth,
    settings.debug,
) {
    companion object {
        @JvmField
        val INSTANCE = DungeonMobEspModule(Settings())

        internal const val STARRED_DEFAULT_LINE_WIDTH = 2.0f
        internal const val MINIBOSS_DEFAULT_LINE_WIDTH = 2.0f
    }

    internal val debug = settings.debug

    /** The settings one mob group renders with, so the world and HUD renderers take one argument. */
    internal class GroupStyle(
        val style: ChoiceSetting,
        val depth: BooleanSetting,
        val outline: ColorSetting,
        val fill: ColorSetting,
        val lineWidth: NumberSetting,
        val ringCount: NumberSetting,
        val ringHeight: NumberSetting,
        val ringRadius: NumberSetting,
        val ringSpeed: NumberSetting,
        val ringLineWidth: NumberSetting,
        val defaultLineWidth: Float,
        val tracer: BooleanSetting? = null,
        val tracerColor: ColorSetting? = null,
        val tracerWidth: NumberSetting? = null,
    )

    internal val starredLook = GroupStyle(
        settings.starredStyle, settings.depthCheck, settings.starredOutline, settings.starredFill,
        settings.starredLineWidth, settings.starredRingCount, settings.starredRingHeight,
        settings.starredRingRadius, settings.starredRingSpeed, settings.starredRingLineWidth,
        STARRED_DEFAULT_LINE_WIDTH,
    )
    internal val minibossLook = GroupStyle(
        settings.minibossStyle, settings.depthCheck, settings.minibossOutline, settings.minibossFill,
        settings.minibossLineWidth, settings.minibossRingCount, settings.minibossRingHeight,
        settings.minibossRingRadius, settings.minibossRingSpeed, settings.minibossRingLineWidth,
        MINIBOSS_DEFAULT_LINE_WIDTH, settings.minibossTracer, settings.minibossTracerColor,
        settings.minibossTracerWidth,
    )
    internal val felLook = GroupStyle(
        settings.felStyle, settings.depthCheck, settings.felOutline, settings.felFill,
        settings.felLineWidth, settings.felRingCount, settings.felRingHeight,
        settings.felRingRadius, settings.felRingSpeed, settings.felRingLineWidth,
        STARRED_DEFAULT_LINE_WIDTH,
    )

    @Volatile internal var starredMatches: List<LivingEntity> = emptyList()
    @Volatile internal var minibossMatches: List<LivingEntity> = emptyList()
    @Volatile internal var shadowAssassinMatches: List<LivingEntity> = emptyList()
    @Volatile internal var stationaryFelSkulls: List<LivingEntity> = emptyList()
    @Volatile internal var movingFelMatches: List<LivingEntity> = emptyList()
    @Volatile internal var rememberedTargets: List<DungeonMobTargetMemory.Target> = emptyList()
    internal val mobHighlights = DungeonMobHighlightRegistry()
    internal val targetMemory = DungeonMobTargetMemory()
    internal val minibossProfileTracker = DungeonMinibossProfileTracker()
    internal val devonianMobTracker = DungeonStarredMobTracker()
    internal val appearanceCapture = MinibossAppearanceCapture()
    internal var appearanceCatalog = MinibossAppearanceCatalog.empty()
    internal var appearanceCatalogLoaded = false
    internal var activeRoomFootprint: DungeonRoomTracker.MapRoomFootprint? = null
    internal var lastLevel: ClientLevel? = null
    internal var lastRoomKey: String? = null
    internal var lastClearedRoomKey: String? = null
    internal var lastFelScanTick = Long.MIN_VALUE
    internal var lastFelSkullCandidates: List<LivingEntity> = emptyList()
    internal var packetDungeonWasActive = false
    internal var lastDiagnostic = ""
    internal var lastDiagnosticTick = Long.MIN_VALUE
    internal var lastTracerDiagnostic = ""
    internal var lastTracerDiagnosticTick = Long.MIN_VALUE
    internal var lastHudDiagnostic = ""
    internal var lastHudDiagnosticTick = Long.MIN_VALUE
    internal var lastEntityCensusSummary = "not-sampled"
    internal var lastEntityCensusTick = Long.MIN_VALUE
    internal var appearanceCaptureFailureReported = false

    init {
        group(
            SettingGroup(null, settings.depthCheck, settings.debug),
            SettingGroup.switched(
                "Fels", settings.felsEnabled, settings.felOnlyRoom,
                settings.highlightFels, settings.highlightFelSkulls, settings.felStyle,
                settings.felOutline, settings.felFill, settings.felLineWidth, settings.felRingCount,
                settings.felRingHeight, settings.felRingRadius, settings.felRingSpeed,
                settings.felRingLineWidth, settings.felSkullTracer, settings.felTracerColor,
                settings.felTracerWidth,
            ),
            SettingGroup.switched(
                "Starred Mobs", settings.starredEnabled, settings.starredOnlyRoom,
                settings.starredRange, settings.starredStyle, settings.starredOutline,
                settings.starredFill, settings.starredLineWidth, settings.starredRingCount,
                settings.starredRingHeight, settings.starredRingRadius, settings.starredRingSpeed,
                settings.starredRingLineWidth,
            ),
            SettingGroup.switched(
                "Minibosses", settings.minibossEnabled, settings.minibossRange,
                settings.minibossOnlyRoom, settings.minibossOnlyStarred, settings.minibossStyle,
                settings.minibossOutline, settings.minibossFill, settings.minibossLineWidth,
                settings.minibossTracer, settings.minibossTracerColor, settings.minibossTracerWidth,
                settings.minibossRingCount, settings.minibossRingHeight, settings.minibossRingRadius,
                settings.minibossRingSpeed, settings.minibossRingLineWidth,
            ),
            SettingGroup.switched(
                "Automatic miniboss appearance capture", settings.appearanceCapture,
                settings.manualAppearanceLabel, settings.captureCrosshairAppearance,
            ),
        )
    }

    override fun isSettingVisible(setting: Setting): Boolean {
        if (setting === settings.starredRingCount || setting === settings.starredRingHeight ||
            setting === settings.starredRingRadius || setting === settings.starredRingSpeed ||
            setting === settings.starredRingLineWidth
        ) return settings.starredStyle.value() == "Ring"
        if (setting === settings.minibossRingCount || setting === settings.minibossRingHeight ||
            setting === settings.minibossRingRadius || setting === settings.minibossRingSpeed ||
            setting === settings.minibossRingLineWidth
        ) return settings.minibossStyle.value() == "Ring"
        if (setting === settings.felRingCount || setting === settings.felRingHeight ||
            setting === settings.felRingRadius || setting === settings.felRingSpeed ||
            setting === settings.felRingLineWidth
        ) return settings.felStyle.value() == "Ring"
        if (setting === settings.starredLineWidth) return settings.starredStyle.value() != "Ring"
        if (setting === settings.minibossLineWidth) return settings.minibossStyle.value() != "Ring"
        if (setting === settings.felLineWidth) return settings.felStyle.value() != "Ring"
        if (setting === settings.minibossTracerColor || setting === settings.minibossTracerWidth) {
            return settings.minibossTracer.value()
        }
        if (setting === settings.felSkullTracer) return settings.highlightFelSkulls.value()
        if (setting === settings.felTracerColor || setting === settings.felTracerWidth) {
            return settings.highlightFelSkulls.value() && settings.felSkullTracer.value()
        }
        if (setting === settings.manualAppearanceLabel || setting === settings.captureCrosshairAppearance) {
            return settings.appearanceCapture.value()
        }
        return true
    }

    override fun isActive(): Boolean {
        return isEnabled() && DungeonContextTracker.inDungeon() && DungeonContextTracker.isMobEspPhase()
    }

    override fun inactiveReason(): String? =
        if (isEnabled() && !DungeonContextTracker.inDungeon()) {
            "Waiting for a dungeon entry"
        } else if (isEnabled() && !DungeonContextTracker.isMobEspPhase()) {
            if (DungeonContextTracker.inDungeon()) "ESP is unavailable after boss entry" else "Waiting for a dungeon entry"
        } else {
            null
        }

    fun tick() {
        GeilerAddonsLog.setModuleDiagnosticsEnabled(Category.F7, name(), isEnabled())
        val client = Minecraft.getInstance()
        val level = client.level
        val player = client.player
        val dungeonPresent = DungeonContextTracker.inDungeon()
        if (packetDungeonWasActive && !dungeonPresent) {
            minibossProfileTracker.clear()
            devonianMobTracker.clear()
            mobHighlights.clear()
        }
        packetDungeonWasActive = dungeonPresent
        if (level == null || !dungeonPresent) {
            starredMatches = emptyList()
            minibossMatches = emptyList()
            shadowAssassinMatches = emptyList()
            stationaryFelSkulls = emptyList()
            movingFelMatches = emptyList()
            rememberedTargets = emptyList()
            lastFelSkullCandidates = emptyList()
            lastFelScanTick = Long.MIN_VALUE
            mobHighlights.clear()
            targetMemory.clear()
            lastRoomKey = null
            lastClearedRoomKey = null
            activeRoomFootprint = null
            if (level == null) {
                minibossProfileTracker.clear()
                devonianMobTracker.clear()
            }
            lastLevel = level
            reportDebug {
                "inactive; enabled=" + isEnabled() + ", dungeon=" + DungeonContextTracker.inDungeon() +
                    ", mobEspPhase=" + DungeonContextTracker.isMobEspPhase()
            }
            return
        }
        if (lastLevel !== level) {
            lastLevel = level
            minibossProfileTracker.onWorld(level)
            devonianMobTracker.onWorld(level)
            mobHighlights.clear()
            starredMatches = emptyList()
            minibossMatches = emptyList()
            shadowAssassinMatches = emptyList()
            stationaryFelSkulls = emptyList()
            movingFelMatches = emptyList()
            lastFelSkullCandidates = emptyList()
            lastFelScanTick = Long.MIN_VALUE
            targetMemory.clear()
            rememberedTargets = emptyList()
            lastRoomKey = null
            lastClearedRoomKey = null
            activeRoomFootprint = null
            lastTracerDiagnostic = ""
            lastTracerDiagnosticTick = Long.MIN_VALUE
            lastHudDiagnostic = ""
            lastHudDiagnosticTick = Long.MIN_VALUE
            lastEntityCensusSummary = "not-sampled"
            lastEntityCensusTick = Long.MIN_VALUE
        }
        if (player == null || !isEnabled()) {
            starredMatches = emptyList()
            minibossMatches = emptyList()
            shadowAssassinMatches = emptyList()
            stationaryFelSkulls = emptyList()
            movingFelMatches = emptyList()
            reportDebug { "inactive; enabled=" + isEnabled() + ", player=" + (player != null) }
            return
        }
        devonianMobTracker.reconcileLoadedNameplates(level)
        if (!DungeonContextTracker.isMobEspPhase()) {
            starredMatches = emptyList()
            minibossMatches = emptyList()
            shadowAssassinMatches = emptyList()
            stationaryFelSkulls = emptyList()
            movingFelMatches = emptyList()
            lastFelSkullCandidates = emptyList()
            rememberedTargets = emptyList()
            reportDebug {
                "inactive; enabled=true, dungeon=true, mobEspPhase=false, trackedNameplates=" +
                    devonianMobTracker.trackedNameplates() + ", latched{" + mobHighlights.diagnostics() + "}"
            }
            return
        }
        val gameTick = level.getGameTime()
        activeRoomFootprint = updateRoomFootprint(client)
        val roomKey = currentRoomKey(client)
        val roomChanged = roomKey != lastRoomKey
        if (roomChanged) {
            if (roomKey != null) lastFelScanTick = Long.MIN_VALUE
            lastRoomKey = roomKey
        }
        val roomCleared = DungeonMapRoomDetector.currentRoomCleared()
        if (roomCleared) {
            if (roomKey != null && roomKey != lastClearedRoomKey) {
                lastFelSkullCandidates = emptyList()
                lastClearedRoomKey = roomKey
            }
        } else {
            lastClearedRoomKey = null
        }

        // O(latched) liveness check: keep every latched mob until the mob body itself dies or despawns.
        mobHighlights.prune { entry ->
            val loaded = level.getEntity(entry.entityId)
            when {
                loaded !is LivingEntity || loaded is ArmorStand || loaded === player ->
                    DungeonMobHighlightRegistry.LiveStatus.MISSING_OR_MISMATCH
                loaded.getUUID() != entry.uuid ->
                    DungeonMobHighlightRegistry.LiveStatus.MISSING_OR_MISMATCH
                loaded.isRemoved() || !loaded.isAlive() ->
                    DungeonMobHighlightRegistry.LiveStatus.DEAD
                else -> DungeonMobHighlightRegistry.LiveStatus.ALIVE
            }
        }

        val captureIdentities = currentMinibossIdentitySnapshot(client)
        val isEligibleBody = java.util.function.IntPredicate { entityId ->
            val entity = level.getEntity(entityId)
            entity is LivingEntity && entity !is ArmorStand &&
                entity !== player && !entity.isRemoved() && entity.isAlive()
        }
        // Only allocate spatial fallback candidates when an unlatched nameplate actually failed ID-offset.
        val spatialBodyCandidates = if (devonianMobTracker.hasUnresolvedNameplates(isEligibleBody)) {
            val candidates = ArrayList<DungeonStarredMobTracker.BodyCandidate>()
            for (entity in level.entitiesForRendering()) {
                if (entity !is LivingEntity || entity is ArmorStand || entity === player ||
                    entity.isRemoved() || !entity.isAlive()
                ) continue
                if (entity is Player && captureIdentities.identifies(entity.getUUID(), entity.getGameProfile().name())) {
                    continue
                }
                if (mobHighlights.isLatched(entity.getId())) continue
                candidates.add(
                    DungeonStarredMobTracker.BodyCandidate(entity.getId(), entity.getX(), entity.getY(), entity.getZ()),
                )
            }
            candidates
        } else {
            emptyList()
        }
        val packetMobLabels = devonianMobTracker.resolveLoadedBodies(
            isEligibleBody,
            { entityId ->
                val entity = level.getEntity(entityId)
                if (entity is ArmorStand) {
                    DungeonStarredMobTracker.LabelPosition(entity.getX(), entity.getY(), entity.getZ())
                } else {
                    null
                }
            },
            spatialBodyCandidates,
            { entityId -> (level.getEntity(entityId) as? LivingEntity)?.getBbHeight()?.toDouble() ?: 0.0 },
        )
        var shadowAssassinNameplateCandidates = 0
        var shadowAssassinIdentityRejected = 0
        var packetResolvedMinibosses = 0
        for (association in packetMobLabels) {
            val body = level.getEntity(association.bodyId()) as? LivingEntity ?: continue
            val mobClass = association.mobClass()
            if (body is Player && captureIdentities.identifies(body.getUUID(), body.getGameProfile().name())) {
                if (mobClass.isShadowAssassin()) shadowAssassinIdentityRejected++
                continue
            }
            val kind = when {
                mobClass.isShadowAssassin() -> {
                    shadowAssassinNameplateCandidates++
                    packetResolvedMinibosses++
                    DungeonMobHighlightRegistry.Kind.SHADOW_ASSASSIN
                }
                mobClass.isMinibossNameplate() -> {
                    packetResolvedMinibosses++
                    DungeonMobHighlightRegistry.Kind.MINIBOSS
                }
                mobClass.isFel() -> DungeonMobHighlightRegistry.Kind.FEL
                else -> DungeonMobHighlightRegistry.Kind.STARRED
            }
            mobHighlights.latch(body.getId(), body.getUUID(), kind, association.starred(), mobClass.label())
        }

        // Periodic nearby fallback for Fel skull markers and un-packet-matched Fels (every 5 ticks).
        val felFallbackDue = lastFelScanTick == Long.MIN_VALUE ||
            gameTick < lastFelScanTick || gameTick - lastFelScanTick >= 5L
        if (felFallbackDue) {
            lastFelScanTick = gameTick
            val scanForFelBodies = DungeonMobEspSupport.shouldClassifyFelsForStarFilter(
                settings.starredEnabled.value(), settings.felsEnabled.value(),
            )
            if (scanForFelBodies) {
                val scannedFels = DungeonMobEspSupport.findFels(
                    client, settings.starredRange.intValue(), false, activeRoomFootprint,
                )
                for (candidate in scannedFels) {
                    val entity = candidate.entity()
                    mobHighlights.latch(
                        entity.getId(), entity.getUUID(),
                        DungeonMobHighlightRegistry.Kind.FEL, candidate.starred(), "Fels",
                    )
                }
            }
            lastFelSkullCandidates = if (!roomCleared && settings.felsEnabled.value() && settings.highlightFelSkulls.value()) {
                DungeonMobEspSupport.findFelSkullMarkers(
                    client, settings.starredRange.intValue(), false, activeRoomFootprint,
                ).map { marker -> marker as LivingEntity }
            } else {
                emptyList()
            }
        }
        stationaryFelSkulls = if (!roomCleared && settings.felsEnabled.value() && settings.highlightFelSkulls.value()) {
            val felRangeSq = settings.starredRange.intValue().toDouble() * settings.starredRange.intValue()
            lastFelSkullCandidates.filter { marker ->
                marker is ArmorStand && !marker.isRemoved() && marker.isAlive() &&
                    DungeonMobEspSupport.isFelSkullMarker(marker) &&
                    marker.distanceToSqr(player) <= felRangeSq &&
                    (!settings.felOnlyRoom.value() || isInCurrentRoom(client, marker))
            }
        } else {
            emptyList()
        }

        if (settings.minibossEnabled.value() || settings.appearanceCapture.value()) {
            val profileRange = if (settings.appearanceCapture.value()) 128 else settings.minibossRange.intValue()
            for (candidate in minibossProfileTracker.resolve(
                client, profileRange, activeRoomFootprint, false, captureIdentities,
            )) {
                val profileLabel = minibossProfileTracker.minibossLabel(candidate.getId()) ?: continue
                if (profileLabel == "Shadow Assassin" && candidate is Player &&
                    captureIdentities.identifies(candidate.getUUID(), candidate.getGameProfile().name())
                ) {
                    shadowAssassinIdentityRejected++
                    continue
                }
                if (settings.appearanceCapture.value() && candidate is Player &&
                    minibossProfileTracker.shouldCaptureKnownAppearance(candidate.getId())
                ) {
                    captureKnownAppearance(candidate, profileLabel, gameTick, captureIdentities)
                }
                if (!settings.minibossEnabled.value()) continue
                val kind = if (profileLabel == "Shadow Assassin") {
                    DungeonMobHighlightRegistry.Kind.SHADOW_ASSASSIN
                } else {
                    DungeonMobHighlightRegistry.Kind.MINIBOSS
                }
                mobHighlights.latch(candidate.getId(), candidate.getUUID(), kind, false, profileLabel)
                packetResolvedMinibosses++
            }
        }

        var equipmentShadowAssassinCandidates = 0
        var equipmentShadowAssassinAdded = 0
        if (settings.minibossEnabled.value()) {
            // Check level.players() (~5-15 entries) instead of scanning all world entities every tick.
            for (playerBody in level.players()) {
                if (playerBody === player || playerBody.isRemoved() || !playerBody.isAlive()) continue
                if (mobHighlights.isLatchedWithKindAtLeast(
                        playerBody.getId(), DungeonMobHighlightRegistry.Kind.SHADOW_ASSASSIN,
                    )
                ) continue
                if (!DungeonMobEspSupport.hasShadowAssassinEquipment(playerBody)) continue
                equipmentShadowAssassinCandidates++
                if (!MinibossProfileMatchPolicy.allowsShadowAssassinEquipmentFallback(
                        playerBody.getUUID(), playerBody.getGameProfile().name(), captureIdentities,
                    )
                ) {
                    shadowAssassinIdentityRejected++
                    continue
                }
                mobHighlights.latch(
                    playerBody.getId(), playerBody.getUUID(),
                    DungeonMobHighlightRegistry.Kind.SHADOW_ASSASSIN, false, "Shadow Assassin",
                )
                equipmentShadowAssassinAdded++
            }
        }

        val minibossScan = if (settings.appearanceCapture.value()) {
            DungeonMobEspSupport.scan(
                client, settings.minibossRange.intValue(), false, { false }, false,
                debug.value(), activeRoomFootprint, null, true,
            )
        } else {
            DungeonMobEspSupport.ScanResult.empty("appearance capture disabled")
        }
        if (settings.appearanceCapture.value()) {
            captureConfirmedNameplateAppearances(
                minibossScan.confirmedMinibossNameplates(), captureIdentities, gameTick,
            )
        }

        // Single-pass view filtering over the latched registry: every mob enters at most one render group.
        val starred = ArrayList<LivingEntity>()
        val minibosses = ArrayList<LivingEntity>()
        val shadowAssassins = ArrayList<LivingEntity>()
        val movingFels = ArrayList<LivingEntity>()
        val starredIdentityForCensus = Collections.newSetFromMap(IdentityHashMap<LivingEntity, Boolean>())
        var shadowAssassinStarFilterBypassed = 0
        var shadowAssassinRoomFilterRejected = 0
        val felRangeSq = settings.starredRange.intValue().toDouble() * settings.starredRange.intValue()
        val felsActive = !roomCleared && settings.felsEnabled.value()
        for (entry in mobHighlights.entries()) {
            val body = level.getEntity(entry.entityId) as? LivingEntity ?: continue
            if (body.isRemoved() || !body.isAlive()) continue
            if (entry.starred) starredIdentityForCensus.add(body)
            val group = DungeonMobHighlightRegistry.resolveRenderGroup(
                entry.kind,
                entry.starred,
                settings.starredEnabled.value(),
                settings.minibossEnabled.value(),
                settings.minibossOnlyStarred.value(),
                felsActive,
                settings.highlightFels.value(),
            ) ?: continue
            when (group) {
                DungeonMobHighlightRegistry.RenderGroup.STARRED -> {
                    if (settings.starredOnlyRoom.value() &&
                        !DungeonMobEspSupport.isAllowedByRoomFilter(true, activeRoomFootprint, body.blockPosition())
                    ) continue
                    starred.add(body)
                }
                DungeonMobHighlightRegistry.RenderGroup.MINIBOSS -> {
                    if (entry.fullShadowAssassin() && settings.minibossOnlyStarred.value() && !entry.starred) {
                        shadowAssassinStarFilterBypassed++
                    }
                    if (settings.minibossOnlyRoom.value() &&
                        !DungeonMobEspSupport.isAllowedByRoomFilter(true, activeRoomFootprint, body.blockPosition())
                    ) {
                        if (entry.fullShadowAssassin()) shadowAssassinRoomFilterRejected++
                        continue
                    }
                    minibosses.add(body)
                    if (entry.fullShadowAssassin()) shadowAssassins.add(body)
                }
                DungeonMobHighlightRegistry.RenderGroup.FEL -> {
                    if (body.distanceToSqr(player) > felRangeSq) continue
                    if (settings.felOnlyRoom.value() && !isInCurrentRoom(client, body)) continue
                    movingFels.add(body)
                }
            }
        }
        starredMatches = starred.toList()
        minibossMatches = minibosses.toList()
        shadowAssassinMatches = shadowAssassins.toList()
        movingFelMatches = movingFels.toList()
        rememberedTargets = emptyList()

        reportDebug {
            val entityCensus = entityCensusSummary(
                client, packetMobLabels, shadowAssassinMatches, starredIdentityForCensus, captureIdentities,
            )
            "latched{" + mobHighlights.diagnostics() + "}" +
                "; starredPacket{" + devonianMobTracker.packetDiagnostics() + "}; minibossPacket=" +
                minibosses.size + "; appearanceScan{" + minibossScan.summary() + "}" +
                "; fullShadowAssassins=" + shadowAssassinMatches.size +
                " (nameplateCandidates=" + shadowAssassinNameplateCandidates +
                ", packet-label/profile-associated=" + packetResolvedMinibosses +
                ", equipmentCandidates=" + equipmentShadowAssassinCandidates +
                ", equipmentAdded=" + equipmentShadowAssassinAdded +
                ", identityRejected=" + shadowAssassinIdentityRejected +
                ", onlyStarredBypassed=" + shadowAssassinStarFilterBypassed +
                ", roomRejected=" + shadowAssassinRoomFilterRejected + ")" +
                "; minibossSettings{enabled=" + settings.minibossEnabled.value() +
                ",onlyStarred=" + settings.minibossOnlyStarred.value() +
                ",onlyRoom=" + settings.minibossOnlyRoom.value() +
                ",range=" + settings.minibossRange.intValue() +
                ",style=" + settings.minibossStyle.value() +
                ",tracer=" + settings.minibossTracer.value() +
                ",depth=" + settings.depthCheck.value() + "}" +
                "; exact miniboss profiles{" + minibossProfileTracker.packetDiagnostics() + "}" +
                "; profile resolve{" + minibossProfileTracker.resolveDiagnostics() + "}" +
                "; starredFels=" + movingFels.size + ", felHeadMarkers=" + stationaryFelSkulls.size +
                "; depth=" + settings.depthCheck.value() + ", minibossTracer=" +
                settings.minibossTracer.value() + ", minibossStyle=" + settings.minibossStyle.value() +
                "; " + entityCensus
        }
    }

    override fun onDisable() {
        starredMatches = emptyList()
        minibossMatches = emptyList()
        shadowAssassinMatches = emptyList()
        stationaryFelSkulls = emptyList()
        movingFelMatches = emptyList()
        lastFelSkullCandidates = emptyList()
        lastFelScanTick = Long.MIN_VALUE
        mobHighlights.clear()
        targetMemory.clear()
        rememberedTargets = emptyList()
        minibossProfileTracker.clear()
        devonianMobTracker.clear()
        lastRoomKey = null
        lastClearedRoomKey = null
        activeRoomFootprint = null
        GeilerAddonsLog.setModuleDiagnosticsEnabled(Category.F7, name(), false)
    }

    /** Called by the client packet mixin after Vanilla handles each player-info update. */
    fun onPlayerInfoUpdate(packet: ClientboundPlayerInfoUpdatePacket?) {
        if (packet == null || !isEnabled()) return
        GeilerAddonsLog.setModuleDiagnosticsEnabled(Category.F7, name(), isEnabled())
        minibossProfileTracker.onWorld(Minecraft.getInstance().level)
        val addPlayerAction = packet.actions().contains(ClientboundPlayerInfoUpdatePacket.Action.ADD_PLAYER)
        minibossProfileTracker.onPlayerInfoUpdate(addPlayerAction, packet.entries().size)
        if (!addPlayerAction) return
        val catalog = appearanceCatalog()
        val identities = currentMinibossIdentitySnapshot(Minecraft.getInstance())
        for (entry in packet.entries()) {
            val profile = entry.profile()
            val appearance = MinibossAppearanceCapture.appearanceIdentity(profile)
            minibossProfileTracker.onPlayerInfo(
                entry.profileId(), if (profile == null) null else profile.name(),
                appearance, catalog, identities,
            )
        }
    }

    /** Called after Vanilla inserts the entity so resolution can be retried if it is not available yet. */
    fun onEntitySpawn(packet: ClientboundAddEntityPacket?) {
        if (packet == null || !isEnabled()) return
        val client = Minecraft.getInstance()
        if (!client.isSameThread()) return
        val level = client.level
        minibossProfileTracker.onWorld(level)
        devonianMobTracker.onWorld(level)
        if (EntityTypes.ARMOR_STAND.equals(packet.getType())) {
            devonianMobTracker.onArmorStandSpawn(level, packet.getId())
            val spawned = level?.getEntity(packet.getId())
            if (spawned is ArmorStand && spawned.hasCustomName()) {
                devonianMobTracker.onNameplateMetadata(
                    level, spawned.getId(), DungeonMobEspSupport.plainName(spawned),
                )
            }
        } else {
            mobHighlights.onEntitySpawn(packet.getId(), packet.getUUID())
        }
        minibossProfileTracker.onPlayerSpawn(
            packet.getUUID(), packet.getId(), EntityTypes.PLAYER.equals(packet.getType()),
        )
    }

    /** Captures ArmorStand custom-name updates after Vanilla applies the metadata packet. */
    fun onEntityMetadataUpdated(entityId: Int) {
        if (!isEnabled()) return
        val client = Minecraft.getInstance()
        if (!client.isSameThread()) return
        val level = client.level ?: return
        val entity = level.getEntity(entityId)
        if (entity !is ArmorStand) return
        devonianMobTracker.onWorld(level)
        devonianMobTracker.onNameplateMetadata(level, entityId, DungeonMobEspSupport.plainName(entity))
    }

    /** Despawn packets are authoritative for bodies; removing a nameplate ArmorStand never evicts a living mob. */
    fun onEntitiesRemoved(packet: ClientboundRemoveEntitiesPacket?) {
        if (packet == null || !isEnabled()) return
        val client = Minecraft.getInstance()
        if (!client.isSameThread()) return
        minibossProfileTracker.onWorld(client.level)
        devonianMobTracker.onWorld(client.level)
        val removedIds = HashSet<Int>()
        for (entityId in packet.getEntityIds()) {
            minibossProfileTracker.onEntityRemoved(entityId)
            val wasTrackedNameplate = devonianMobTracker.isTrackedNameplate(entityId)
            val affectedBodies = devonianMobTracker.onEntityRemoved(entityId)
            if (wasTrackedNameplate && !mobHighlights.isLatched(entityId)) {
                mobHighlights.recordNameplateRemovalIgnored()
                continue
            }
            mobHighlights.onBodyRemoved(entityId, false)
            removedIds.add(entityId)
            removedIds.addAll(affectedBodies)
        }
        if (removedIds.isEmpty()) return
        for (entityId in removedIds) targetMemory.removeEntityId(entityId)
        starredMatches = starredMatches.filter { entity -> !removedIds.contains(entity.getId()) }
        minibossMatches = minibossMatches.filter { entity -> !removedIds.contains(entity.getId()) }
        shadowAssassinMatches = shadowAssassinMatches.filter { entity -> !removedIds.contains(entity.getId()) }
        movingFelMatches = movingFelMatches.filter { entity -> !removedIds.contains(entity.getId()) }
        stationaryFelSkulls = stationaryFelSkulls.filter { entity -> !removedIds.contains(entity.getId()) }
        lastFelSkullCandidates = lastFelSkullCandidates.filter { entity -> !removedIds.contains(entity.getId()) }
        rememberedTargets = rememberedTargets.filter { target -> !removedIds.contains(target.entityId()) }
    }

    fun clearDungeonMinibossProfiles() {
        minibossProfileTracker.clear()
    }

    fun render(context: LevelRenderContext) {
        if (!isActive()) return
        if (starredMatches.isEmpty() && minibossMatches.isEmpty() && movingFelMatches.isEmpty() &&
            stationaryFelSkulls.isEmpty() && rememberedTargets.isEmpty()
        ) {
            reportTracerDiagnostic(
                TracerRenderDiagnostics(
                    settings.minibossTracer.value(), settings.minibossTracerColor.argb(),
                    settings.minibossTracerColor.alpha(), settings.minibossTracerWidth.value(),
                    settings.minibossStyle.value(), settings.minibossRange.intValue(),
                    settings.minibossOnlyRoom.value(), settings.minibossOnlyStarred.value(),
                    settings.depthCheck.value(), shadowAssassinMatches.size,
                ),
                false,
            )
            return
        }
        val client = Minecraft.getInstance()
        val player = client.player ?: return
        val gameRenderer = client.gameRenderer ?: return
        val level = client.level ?: return
        val camera = gameRenderer.mainCamera().position()
        val partialTick = client.getDeltaTracker().getGameTimeDeltaPartialTick(true)
        val elapsedTicks = level.getGameTime().toDouble() + partialTick.toDouble()
        val pose = context.poseStack()
        val buffers = WorldRenderBuffer.current()
        var drew = renderWorldGroup(
            client, pose, buffers, camera, elapsedTicks, partialTick, starredMatches, starredLook, null, emptyList(),
        )
        val felRoomClear = DungeonMapRoomDetector.currentRoomCleared()
        if (!felRoomClear && settings.felsEnabled.value() && settings.highlightFels.value()) {
            drew = drew or renderWorldGroup(
                client, pose, buffers, camera, elapsedTicks, partialTick, currentRoomFels(client), felLook, null,
                emptyList(),
            )
        }
        val tracerDiagnostics = TracerRenderDiagnostics(
            settings.minibossTracer.value(), settings.minibossTracerColor.argb(),
            settings.minibossTracerColor.alpha(), settings.minibossTracerWidth.value(),
            settings.minibossStyle.value(), settings.minibossRange.intValue(),
            settings.minibossOnlyRoom.value(), settings.minibossOnlyStarred.value(),
            settings.depthCheck.value(), shadowAssassinMatches.size,
        )
        drew = drew or renderWorldGroup(
            client, pose, buffers, camera, elapsedTicks, partialTick, minibossMatches, minibossLook,
            tracerDiagnostics, shadowAssassinMatches,
        )
        drew = drew or renderRememberedGroup(
            client, pose, buffers, camera, elapsedTicks, partialTick, DungeonMobTargetMemory.Group.STARRED, starredLook,
        )
        drew = drew or renderRememberedGroup(
            client, pose, buffers, camera, elapsedTicks, partialTick, DungeonMobTargetMemory.Group.MINIBOSS, minibossLook,
        )
        if (!felRoomClear && settings.felsEnabled.value() && settings.highlightFels.value()) {
            drew = drew or renderRememberedGroup(
                client, pose, buffers, camera, elapsedTicks, partialTick, DungeonMobTargetMemory.Group.FEL_MOVING, felLook,
            )
        }
        if (drew) GeilerAddonsRenderTypes.endBatches(buffers)
        reportTracerDiagnostic(tracerDiagnostics, drew)
        if (!felRoomClear && stationaryFelSkulls.isNotEmpty()) {
            val forward = client.gameRenderer.mainCamera().forwardVector()
            for (entity in stationaryFelSkulls) {
                if (entity.isRemoved() || !entity.isAlive() ||
                    settings.felOnlyRoom.value() && !isInCurrentRoom(client, entity) ||
                    entity.distanceToSqr(player) >
                    settings.starredRange.intValue().toDouble() * settings.starredRange.intValue()
                ) continue
                renderFelSkullMarker(
                    pose, buffers, camera, forward, FelSkullMarkerGeometry.bounds(entity), elapsedTicks,
                )
            }
            GeilerAddonsRenderTypes.endBatches(buffers)
        }
        if (!felRoomClear && settings.felsEnabled.value() && settings.highlightFelSkulls.value()) {
            var drewFelGhost = false
            val forward = client.gameRenderer.mainCamera().forwardVector()
            val currentRoom = currentRoomKey(client)
            val felRangeSquared = settings.starredRange.intValue().toDouble() * settings.starredRange.intValue()
            for (target in rememberedTargets) {
                if (target.group() != DungeonMobTargetMemory.Group.FEL_SKULL ||
                    !java.util.Objects.equals(currentRoom, target.roomKey())
                ) continue
                val bounds = target.bounds()
                if (player.distanceToSqr(bounds.centerX(), bounds.centerY(), bounds.centerZ()) > felRangeSquared) {
                    continue
                }
                renderFelSkullMarker(pose, buffers, camera, forward, bounds, elapsedTicks)
                drewFelGhost = true
            }
            if (drewFelGhost) GeilerAddonsRenderTypes.endBatches(buffers)
        }
    }

    fun renderHud(graphics: GuiGraphicsExtractor) {
        if (!isActive()) return
        val client = Minecraft.getInstance()
        val player = client.player
        val felRoomClear = DungeonMapRoomDetector.currentRoomCleared()
        val camera = client.gameRenderer.mainCamera()
        val partialTick = client.getDeltaTracker().getGameTimeDeltaPartialTick(true)
        val hudDiagnostics = HudRenderDiagnostics(
            settings.minibossEnabled.value(), settings.minibossOnlyStarred.value(),
            settings.minibossOnlyRoom.value(), settings.minibossRange.intValue(),
            settings.minibossStyle.value(), settings.depthCheck.value(),
        )
        renderHudGroup(client, graphics, camera, partialTick, starredMatches, starredLook, emptyList(), null)
        if (!felRoomClear && settings.felsEnabled.value() && settings.highlightFels.value()) {
            renderHudGroup(client, graphics, camera, partialTick, currentRoomFels(client), felLook, emptyList(), null)
        }
        if (!felRoomClear && settings.felsEnabled.value() && settings.highlightFelSkulls.value() &&
            settings.felStyle.value() == "2D Box"
        ) {
            for (entity in stationaryFelSkulls) {
                if (entity.isRemoved() || !entity.isAlive() ||
                    settings.depthCheck.value() && !DungeonMobEspSupport.visibleFromPlayer(
                        client, Vec3(entity.getX(), FelSkullMarkerGeometry.bounds(entity).centerY(), entity.getZ()),
                    )
                ) continue
                val bounds = FelSkullMarkerGeometry.bounds(entity)
                val box = AABB(bounds.minX(), bounds.minY(), bounds.minZ(), bounds.maxX(), bounds.maxY(), bounds.maxZ())
                DungeonMobEspSupport.draw2dBox(
                    graphics, camera, entity, box, settings.felFill.argb(), settings.felOutline.argb(),
                    maxOf(1, Math.round(settings.felLineWidth.value())),
                )
            }
        }
        renderHudGroup(
            client, graphics, camera, partialTick, minibossMatches, minibossLook, shadowAssassinMatches, hudDiagnostics,
        )
        renderRememberedHudGroup(
            client, graphics, camera, DungeonMobTargetMemory.Group.STARRED, partialTick, starredLook, null,
        )
        renderRememberedHudGroup(
            client, graphics, camera, DungeonMobTargetMemory.Group.MINIBOSS, partialTick, minibossLook, hudDiagnostics,
        )
        renderRememberedHudGroup(
            client, graphics, camera, DungeonMobTargetMemory.Group.FEL_MOVING, partialTick, felLook, null,
        )
        if (player != null && !felRoomClear && settings.felsEnabled.value() && settings.highlightFelSkulls.value() &&
            settings.felStyle.value() == "2D Box"
        ) {
            val roomKey = currentRoomKey(client)
            val maxRangeSquared =
                settings.starredRange.intValue().toDouble() * settings.starredRange.intValue()
            for (target in rememberedTargets) {
                if (target.group() != DungeonMobTargetMemory.Group.FEL_SKULL ||
                    !java.util.Objects.equals(roomKey, target.roomKey())
                ) continue
                val bounds = target.bounds()
                if (player.distanceToSqr(bounds.centerX(), bounds.centerY(), bounds.centerZ()) > maxRangeSquared ||
                    settings.depthCheck.value() && !DungeonMobEspSupport.visibleFromPlayer(
                        client, Vec3(bounds.centerX(), bounds.centerY(), bounds.centerZ()),
                    )
                ) continue
                val box = AABB(bounds.minX(), bounds.minY(), bounds.minZ(), bounds.maxX(), bounds.maxY(), bounds.maxZ())
                DungeonMobEspSupport.draw2dBox(
                    graphics, camera, null, box, settings.felFill.argb(), settings.felOutline.argb(),
                    maxOf(1, Math.round(settings.felLineWidth.value())),
                )
            }
        }
        reportHudDiagnostic(hudDiagnostics)
    }

    /** Restores both old module groups once; saved settings on this module always win. */
    fun restoreLegacySettings(
        numbers: Map<String, Float>,
        toggles: Map<String, Boolean>,
        choices: Map<String, String>,
        colors: Map<String, IntArray>,
    ) {
        restoreNumber(numbers, "Starred Mob ESP.Range", settings.starredRange)
        val depthKey = configName() + "." + settings.depthCheck.name()
        if (!toggles.containsKey(depthKey)) {
            val legacyDepth = toggles["Starred Mob ESP.Depth Check"] ?: toggles["Miniboss ESP.Depth Check"]
            if (legacyDepth != null) settings.depthCheck.setValue(legacyDepth)
        }
        restoreChoice(choices, "Starred Mob ESP.Style", settings.starredStyle)
        restoreColor(colors, "Starred Mob ESP.Outline Color", settings.starredOutline)
        restoreColor(colors, "Starred Mob ESP.Fill Color", settings.starredFill)
        restoreNumber(numbers, "Miniboss ESP.Range", settings.minibossRange)
        restoreToggle(toggles, "Miniboss ESP.Only Current Room", settings.minibossOnlyRoom)
        restoreChoice(choices, "Miniboss ESP.Style", settings.minibossStyle)
        restoreToggle(toggles, "Miniboss ESP.Only Starred Minibosses", settings.minibossOnlyStarred)
        restoreColor(colors, "Miniboss ESP.Outline Color", settings.minibossOutline)
        restoreColor(colors, "Miniboss ESP.Fill Color", settings.minibossFill)
        restoreToggle(toggles, "Miniboss ESP.Tracer", settings.minibossTracer)
        restoreColor(colors, "Miniboss ESP.Tracer Color", settings.minibossTracerColor)
        restoreNumber(numbers, "Miniboss ESP.Tracer Width", settings.minibossTracerWidth)
        restoreNumber(numbers, "Dungeon Mob ESP.Starred Line Width", settings.starredLineWidth)
        restoreNumber(numbers, "Dungeon Mob ESP.Miniboss Line Width", settings.minibossLineWidth)
    }

    internal class Settings {
        val starredEnabled = BooleanSetting("Starred Group Enabled", true)
        val starredOnlyRoom = BooleanSetting("Starred Only Current Room", false)
        val starredRange = NumberSetting("Starred Range", 8f, 128f, 128f, true)
        val depthCheck = BooleanSetting("Depth Check", false)
        val starredStyle = ChoiceSetting("Starred Style", "Chams", "Chams", "3D Box", "2D Box", "Ring")
        val starredOutline = ColorSetting("Starred Outline Color", 255, 255, 255, 255)
        val starredFill = ColorSetting("Starred Fill Color", 0, 0, 0, 255)
        val starredLineWidth = NumberSetting("Starred Outline Width", 0.5f, 25.0f, 5.0f)
        val starredRingCount = NumberSetting("Starred Ring Count", 1f, 8f, 3f, true)
        val starredRingHeight = NumberSetting("Starred Ring Height", 0.4f, 6.0f, 2.0f)
        val starredRingRadius = NumberSetting("Starred Ring Radius", 0.1f, 3.5f, 0.65f)
        val starredRingSpeed = NumberSetting("Starred Ring Speed", 0.1f, 5.0f, 0.8f)
        val starredRingLineWidth = NumberSetting("Starred Ring Line Width", 0.5f, 5.0f, 1.5f)
        val minibossEnabled = BooleanSetting("Minibosses Enabled", true)
        val minibossRange = NumberSetting("Miniboss Range", 8f, 128f, 64f, true)
        val minibossOnlyRoom = BooleanSetting("Miniboss Only Current Room", false)
        val minibossStyle = ChoiceSetting("Miniboss Style", "Chams", "Chams", "3D Box", "2D Box", "Ring")
        val minibossOnlyStarred = BooleanSetting("Only Starred Minibosses", false)
        val minibossOutline = ColorSetting("Miniboss Outline Color", 0, 0, 0, 255)
        val minibossFill = ColorSetting("Miniboss Fill Color", 255, 255, 255, 255)
        val minibossLineWidth = NumberSetting("Miniboss Outline Width", 0.5f, 25.0f, 5.0f)
        val minibossTracer = BooleanSetting("Miniboss Tracer", true)
        val minibossTracerColor = ColorSetting("Miniboss Tracer Color", 255, 255, 255, 220)
        val minibossTracerWidth = NumberSetting("Miniboss Tracer Width", 0.5f, 5.0f, 1.5f)
        val minibossRingCount = NumberSetting("Miniboss Ring Count", 1f, 8f, 3f, true)
        val minibossRingHeight = NumberSetting("Miniboss Ring Height", 0.4f, 6.0f, 2.0f)
        val minibossRingRadius = NumberSetting("Miniboss Ring Radius", 0.1f, 3.5f, 0.8f)
        val minibossRingSpeed = NumberSetting("Miniboss Ring Speed", 0.1f, 5.0f, 0.8f)
        val minibossRingLineWidth = NumberSetting("Miniboss Ring Line Width", 0.5f, 5.0f, 1.5f)
        val appearanceCapture = BooleanSetting("Capture Miniboss Appearances", false)
        val manualAppearanceLabel = TextSetting("Optional Manual Appearance Label", "", 80)
        val captureCrosshairAppearance = ModuleAction(
            "Capture Crosshair Player Profile",
            "Optional manual fallback. Automatic capture does not require a crosshair or entered label.",
            Runnable { INSTANCE.captureCrosshairAppearance() },
        )
        val debug = BooleanSetting("Debug Target Matching", false)
        val felsEnabled = BooleanSetting("Fels Enabled", true)
        val felOnlyRoom = BooleanSetting("Fels Only Current Room", false)
        val highlightFels = BooleanSetting("Highlight Starred Fels", true)
        val highlightFelSkulls = BooleanSetting(
            "Highlight Hidden Fel Skulls", "Highlight Stationary Fels", true,
        )
        val felStyle = ChoiceSetting("Fel Style", "Chams", "Chams", "3D Box", "2D Box", "Ring")
        val felOutline = ColorSetting("Fel Outline Color", 255, 255, 255, 255)
        val felFill = ColorSetting("Fel Fill Color", 255, 255, 255, 255)
        val felLineWidth = NumberSetting("Fel Outline Width", 0.5f, 25.0f, 5.0f)
        val felRingCount = NumberSetting("Fel Ring Count", 1f, 8f, 3f, true)
        val felRingHeight = NumberSetting("Fel Ring Height", 0.4f, 6.0f, 2.0f)
        val felRingRadius = NumberSetting("Fel Ring Radius", 0.1f, 3.5f, 0.65f)
        val felRingSpeed = NumberSetting("Fel Ring Speed", 0.1f, 5.0f, 0.8f)
        val felRingLineWidth = NumberSetting("Fel Ring Line Width", 0.5f, 5.0f, 1.5f)
        val felSkullTracer = BooleanSetting("Fel Skull Tracer", true)
        val felTracerColor = ColorSetting("Fel Tracer Color", 255, 255, 255, 220)
        val felTracerWidth = NumberSetting("Fel Tracer Width", 0.5f, 5.0f, 1.5f)
    }

    internal class TracerRenderDiagnostics(
        private val enabled: Boolean,
        private val colorArgb: Int,
        private val alpha: Int,
        private val width: Float,
        style: String?,
        range: Int,
        private val onlyCurrentRoom: Boolean,
        private val onlyStarred: Boolean,
        private val depthTested: Boolean,
        private val shadowAssassinCandidates: Int,
    ) {
        private val style = style ?: ""
        private var snapshotCandidates = 0
        private var liveEligible = 0
        private var removed = 0
        private var notAlive = 0
        private var renderLineCalls = 0
        private var vertexSubmissions = 0
        private var shadowAssassinSnapshotCandidates = 0
        private var shadowAssassinLiveEligible = 0
        private var shadowAssassinWorldBoxSubmissions = 0
        private var shadowAssassinWorldRingSubmissions = 0
        private var shadowAssassinLineCalls = 0
        private var shadowAssassinVertexSubmissions = 0
        private var sampleIsShadowAssassin = false
        private var sampleStart: Vec3? = null
        private var sampleEndpoint: Vec3? = null
        private var sampleEntity = "none"
        private val configuredRange = range

        fun consider(isRemoved: Boolean, alive: Boolean, shadowAssassin: Boolean) {
            snapshotCandidates++
            if (isRemoved) removed++
            if (!alive) notAlive++
            if (!isRemoved && alive) liveEligible++
            if (shadowAssassin) {
                shadowAssassinSnapshotCandidates++
                if (!isRemoved && alive) shadowAssassinLiveEligible++
            }
        }

        fun shadowAssassinWorldSubmission(kind: String) {
            if (kind == "ring") shadowAssassinWorldRingSubmissions++ else shadowAssassinWorldBoxSubmissions++
        }

        fun submit(entity: LivingEntity, start: Vec3, endpoint: Vec3, verticesWritten: Boolean, shadowAssassin: Boolean) {
            renderLineCalls++
            if (verticesWritten) vertexSubmissions++
            if (shadowAssassin) {
                shadowAssassinLineCalls++
                if (verticesWritten) shadowAssassinVertexSubmissions++
            }
            if (sampleEndpoint == null || shadowAssassin && !sampleIsShadowAssassin) {
                sampleStart = start
                sampleEndpoint = endpoint
                sampleEntity = entity.javaClass.simpleName + "#" + entity.getId()
                sampleIsShadowAssassin = shadowAssassin
            }
        }

        fun describe(batchesFlushed: Boolean): String {
            val endpoints = if (sampleEndpoint == null) "none" else String.format(
                Locale.ROOT, "(%.2f,%.2f,%.2f)->(%.2f,%.2f,%.2f)",
                sampleStart!!.x, sampleStart!!.y, sampleStart!!.z,
                sampleEndpoint!!.x, sampleEndpoint!!.y, sampleEndpoint!!.z,
            )
            return String.format(
                Locale.ROOT,
                "enabled=%s, color=0x%08X, alpha=%d, width=%.2f, style=%s, configuredRangeIgnored=%d, " +
                    "onlyCurrentRoom=%s, onlyStarred=%s, depthTested=%s, " +
                    "pipeline=%s, candidates=%d, eligible=%d, removed=%d, notAlive=%d, " +
                    "renderLineCalls=%d, vertexSubmissions=%d, SAList=%d, SACandidates=%d, SAEligible=%d, " +
                    "SAWorldBoxes=%d, SAWorldRings=%d, SALineCalls=%d, SAVertexSubmissions=%d, " +
                    "sampleEntity=%s, endpoints=%s, targetDistance=%.2f, batchesFlushed=%s",
                enabled, colorArgb, alpha, width, style, configuredRange, onlyCurrentRoom, onlyStarred, depthTested,
                if (depthTested) "DEPTH_LINES" else "ESP_LINES", snapshotCandidates, liveEligible,
                removed, notAlive, renderLineCalls, vertexSubmissions, shadowAssassinCandidates,
                shadowAssassinSnapshotCandidates, shadowAssassinLiveEligible,
                shadowAssassinWorldBoxSubmissions, shadowAssassinWorldRingSubmissions,
                shadowAssassinLineCalls, shadowAssassinVertexSubmissions, sampleEntity, endpoints,
                if (sampleEndpoint == null || sampleStart == null) -1.0 else sampleEndpoint!!.distanceTo(sampleStart!!),
                batchesFlushed,
            )
        }
    }

    internal class HudRenderDiagnostics(
        private val minibossEnabled: Boolean,
        private val onlyStarred: Boolean,
        private val onlyCurrentRoom: Boolean,
        private val configuredRange: Int,
        style: String?,
        private val depthTested: Boolean,
    ) {
        private val style = style ?: ""
        private var liveCandidates = 0
        private var liveShadowAssassinCandidates = 0
        private var liveRemoved = 0
        private var liveNotAlive = 0
        private var liveDepthRejected = 0
        private var liveBoxAttempts = 0
        private var liveBoxGeometrySubmissions = 0
        private var liveShadowAssassinGeometrySubmissions = 0
        private var liveProjectionRejected = 0
        private var liveOutsideViewport = 0
        private var liveTransparent = 0
        private var liveNoDrawableArea = 0
        private var liveInputUnavailable = 0
        private var rememberedCandidates = 0
        private var rememberedShadowAssassinCandidates = 0
        private var rememberedRoomRejected = 0
        private var rememberedRangeRejected = 0
        private var rememberedDepthRejected = 0
        private var rememberedBoxAttempts = 0
        private var rememberedBoxGeometrySubmissions = 0
        private var rememberedShadowAssassinGeometrySubmissions = 0
        private var rememberedProjectionRejected = 0
        private var rememberedOutsideViewport = 0
        private var rememberedTransparent = 0
        private var rememberedNoDrawableArea = 0
        private var rememberedInputUnavailable = 0

        fun liveCandidates(candidates: Int, shadowAssassins: Int) {
            liveCandidates += candidates
            liveShadowAssassinCandidates += shadowAssassins
        }

        fun liveRemoved() {
            liveRemoved++
        }

        fun liveNotAlive() {
            liveNotAlive++
        }

        fun liveDepthRejected() {
            liveDepthRejected++
        }

        fun liveBoxResult(result: DungeonMobEspSupport.HudBoxSubmission, shadowAssassin: Boolean) {
            liveBoxAttempts++
            when (result) {
                DungeonMobEspSupport.HudBoxSubmission.SUBMITTED -> {
                    liveBoxGeometrySubmissions++
                    if (shadowAssassin) liveShadowAssassinGeometrySubmissions++
                }
                DungeonMobEspSupport.HudBoxSubmission.PROJECTION_REJECTED -> liveProjectionRejected++
                DungeonMobEspSupport.HudBoxSubmission.OUTSIDE_VIEWPORT -> liveOutsideViewport++
                DungeonMobEspSupport.HudBoxSubmission.TRANSPARENT -> liveTransparent++
                DungeonMobEspSupport.HudBoxSubmission.NO_DRAWABLE_AREA -> liveNoDrawableArea++
                DungeonMobEspSupport.HudBoxSubmission.INPUT_UNAVAILABLE -> liveInputUnavailable++
            }
        }

        fun rememberedCandidate(shadowAssassin: Boolean) {
            rememberedCandidates++
            if (shadowAssassin) rememberedShadowAssassinCandidates++
        }

        fun rememberedRoomRejected() {
            rememberedRoomRejected++
        }

        fun rememberedRangeRejected() {
            rememberedRangeRejected++
        }

        fun rememberedDepthRejected() {
            rememberedDepthRejected++
        }

        fun rememberedBoxResult(result: DungeonMobEspSupport.HudBoxSubmission, shadowAssassin: Boolean) {
            rememberedBoxAttempts++
            when (result) {
                DungeonMobEspSupport.HudBoxSubmission.SUBMITTED -> {
                    rememberedBoxGeometrySubmissions++
                    if (shadowAssassin) rememberedShadowAssassinGeometrySubmissions++
                }
                DungeonMobEspSupport.HudBoxSubmission.PROJECTION_REJECTED -> rememberedProjectionRejected++
                DungeonMobEspSupport.HudBoxSubmission.OUTSIDE_VIEWPORT -> rememberedOutsideViewport++
                DungeonMobEspSupport.HudBoxSubmission.TRANSPARENT -> rememberedTransparent++
                DungeonMobEspSupport.HudBoxSubmission.NO_DRAWABLE_AREA -> rememberedNoDrawableArea++
                DungeonMobEspSupport.HudBoxSubmission.INPUT_UNAVAILABLE -> rememberedInputUnavailable++
            }
        }

        fun describe(): String =
            "enabled=$minibossEnabled, style=$style, configuredRange=$configuredRange" +
                ", onlyStarred=$onlyStarred, onlyCurrentRoom=$onlyCurrentRoom" +
                ", depthTested=$depthTested, liveCandidates=$liveCandidates" +
                ", liveShadowAssassinCandidates=$liveShadowAssassinCandidates" +
                ", liveRemoved=$liveRemoved, liveNotAlive=$liveNotAlive" +
                ", liveDepthRejected=$liveDepthRejected, liveBoxAttempts=$liveBoxAttempts" +
                ", liveBoxGeometrySubmissions=$liveBoxGeometrySubmissions" +
                ", liveShadowAssassinGeometrySubmissions=$liveShadowAssassinGeometrySubmissions" +
                ", liveProjectionRejected=$liveProjectionRejected" +
                ", liveOutsideViewport=$liveOutsideViewport, liveTransparent=$liveTransparent" +
                ", liveNoDrawableArea=$liveNoDrawableArea, liveInputUnavailable=$liveInputUnavailable" +
                ", rememberedCandidates=$rememberedCandidates" +
                ", rememberedShadowAssassinCandidates=$rememberedShadowAssassinCandidates" +
                ", rememberedRoomRejected=$rememberedRoomRejected" +
                ", rememberedRangeRejected=$rememberedRangeRejected" +
                ", rememberedDepthRejected=$rememberedDepthRejected" +
                ", rememberedBoxAttempts=$rememberedBoxAttempts" +
                ", rememberedBoxGeometrySubmissions=$rememberedBoxGeometrySubmissions" +
                ", rememberedShadowAssassinGeometrySubmissions=$rememberedShadowAssassinGeometrySubmissions" +
                ", rememberedProjectionRejected=$rememberedProjectionRejected" +
                ", rememberedOutsideViewport=$rememberedOutsideViewport" +
                ", rememberedTransparent=$rememberedTransparent" +
                ", rememberedNoDrawableArea=$rememberedNoDrawableArea" +
                ", rememberedInputUnavailable=$rememberedInputUnavailable"
    }
}
