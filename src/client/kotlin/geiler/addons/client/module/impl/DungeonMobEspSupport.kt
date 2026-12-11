package geiler.addons.client.module.impl

import geiler.addons.client.dungeon.DungeonContextTracker
import geiler.addons.client.dungeon.DungeonRoomTracker
import geiler.addons.client.pricing.SkyblockItemIds
import geiler.addons.client.utility.JavaStringSemantics
import geiler.addons.client.utility.SkyblockItems
import geiler.addons.client.render.WorldToScreen
import geiler.addons.client.tree.ChatText
import net.minecraft.client.Camera
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.util.Mth
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.DyedItemColor
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.Locale
import java.util.regex.Pattern

/** Shared client-thread scanning and projected 2D boxes for dungeon mob ESP modules. */
internal object DungeonMobEspSupport {
    private val MINIBOSS_NAMES = listOf(
        "shadow assassin", "lost adventurer", "diamond guy", "angry archaeologist", "frozen adventurer", "king midas",
    )
    private val EARLY_MINIBOSS_PROFILE_NAMES = setOf(
        "Shadow Assassin", "Lost Adventurer", "Diamond Guy", "King Midas",
    )
    private val NON_LETTERS = Regex("[^A-Za-z]+")
    private val WHITESPACE_RUN = Regex("\\s+")
    private val DUNGEON_LEVEL_PREFIX = Pattern.compile("(?i)^\\[\\s*lv\\s*\\d+\\]\\s*")
    private val DUNGEON_ATTRIBUTE_PREFIX = Pattern.compile(
        "(?i)^(?:Flaming|Stormy|Speedy|Fortified|Healthy|Healing|Boomer|Golden|Stealth)\\s+",
    )
    private val DUNGEON_BRACKET_PREFIX = Pattern.compile("^\\[[\\w\\d]+\\]\\s*")
    private val DUNGEON_HEALTH_SUFFIX = Pattern.compile(
        "(?i)\\s+\\d[\\d,]*(?:\\.\\d+)?\\s*[kmbt]?(?:/\\d[\\d,]*(?:\\.\\d+)?\\s*[kmbt]?)?\\s*❤\\s*$",
    )

    @JvmStatic
    fun currentConfirmedRoomFootprint(): DungeonRoomTracker.MapRoomFootprint? =
        if (DungeonContextTracker.inDungeon()) DungeonRoomTracker.currentFootprint() else null

    @JvmStatic fun shouldRetainRoomFootprint(sameLevel: Boolean, playerInside: Boolean): Boolean = sameLevel && playerInside

    @JvmStatic
    fun isShadowAssassinProfile(player: Player?): Boolean =
        player != null && isShadowAssassinProfileName(player.getGameProfile().name())

    @JvmStatic fun isShadowAssassinProfileName(name: String?): Boolean = name == "Shadow Assassin"

    /** Matches the reference Shadow Assassin held-item or dyed-boots signature. */
    @JvmStatic
    fun hasShadowAssassinEquipment(player: Player?): Boolean {
        if (player == null) return false
        val held = player.getItemBySlot(EquipmentSlot.MAINHAND)
        val boots = player.getItemBySlot(EquipmentSlot.FEET)
        return hasShadowAssassinEquipment(skyBlockItemId(held), dyedRgb(boots))
    }

    @JvmStatic
    fun hasShadowAssassinEquipment(mainHandSkyBlockId: String?, bootsDyeRgb: Int): Boolean =
        mainHandSkyBlockId == "SILENT_DEATH" || bootsDyeRgb == 6_029_470

    private fun skyBlockItemId(stack: ItemStack?): String {
        if (stack == null || stack.isEmpty) return ""
        // One reader for the id, from the cached tag: no per-player deep copy and no NBT stringify (S25-13).
        return SkyblockItems.readTag(stack)?.let { SkyblockItemIds.id(it) } ?: ""
    }

    private fun dyedRgb(stack: ItemStack?): Int {
        if (stack == null || stack.isEmpty) return -1
        val dyedColor: DyedItemColor? = stack.get(DataComponents.DYED_COLOR)
        return dyedColor?.rgb() ?: -1
    }

    /** Exact player-profile names confirmed by reference source; this intentionally excludes label-only targets. */
    @JvmStatic fun isExactDungeonMinibossProfileName(name: String?): Boolean = EARLY_MINIBOSS_PROFILE_NAMES.contains(name)

    @JvmStatic
    fun shouldAcceptMinibossProfile(
        onlyStarred: Boolean, hasAssociatedStarredLabel: Boolean, shadowAssassin: Boolean,
    ): Boolean = shadowAssassin || !onlyStarred || hasAssociatedStarredLabel

    /** Starred and miniboss snapshots remain renderable at any distance while retained in memory. */
    @JvmStatic
    fun isOutsideRememberedHudRange(
        group: DungeonMobTargetMemory.Group?, distanceSquared: Double, configuredRange: Double,
    ): Boolean {
        if (group == DungeonMobTargetMemory.Group.STARRED || group == DungeonMobTargetMemory.Group.MINIBOSS) return false
        return distanceSquared > configuredRange * configuredRange
    }

    @JvmStatic
    fun isAllowedByRoomFilter(
        currentRoomOnly: Boolean, footprint: DungeonRoomTracker.MapRoomFootprint?, position: BlockPos?,
    ): Boolean = !currentRoomOnly || footprint != null && position != null && footprint.contains(position)

    @JvmStatic
    fun roomFilterRejection(
        currentRoomOnly: Boolean, footprint: DungeonRoomTracker.MapRoomFootprint?, position: BlockPos?,
    ): String {
        if (!currentRoomOnly) return "room-filter-disabled"
        if (footprint == null) return "confirmed-room-footprint-unavailable"
        if (position == null) return "body-position-unavailable"
        return if (footprint.contains(position)) "inside-confirmed-room" else "outside-confirmed-room"
    }

    @JvmStatic
    fun shadowAssassinAssociationReason(
        name: String?, armorStandId: Int, bodyId: Int, bodyLiving: Boolean, bodyArmorStand: Boolean,
        distanceSquared: Double,
    ): String {
        if (!isShadowAssassin(name)) return "label-name-mismatch"
        if (armorStandId <= 0) return "invalid-label-entity-id"
        if (bodyId < 0) return "body-not-found"
        if (bodyId != armorStandId - 1) return "body-id-not-label-minus-one"
        if (!bodyLiving) return "associated-body-not-living"
        if (bodyArmorStand) return "associated-body-is-armor-stand"
        // Entity ordering is the association; distance is not a second eligibility gate.
        return "associated"
    }

    @JvmRecord data class WorldPosition(val x: Double, val y: Double, val z: Double)

    @JvmStatic
    fun plainName(entity: Entity?): String {
        if (entity == null) return ""
        val custom = entity.getCustomName()
        return JavaStringSemantics.trim(ChatText.plain((custom ?: entity.getName()).getString()))
    }

    @JvmStatic
    fun isStarred(name: String?): Boolean {
        if (JavaStringSemantics.isBlank(name)) return false
        val plain = JavaStringSemantics.trim(ChatText.plain(name!!))
        // Require at least one visible character before the star, matching the packet nameplate rule.
        return plain.indexOf('✯') >= 1
    }

    @JvmStatic fun isNamedMiniboss(name: String?): Boolean = MINIBOSS_NAMES.contains(normalizedMobName(name))

    /** Returns the canonical miniboss label after applying the same exact roster normalization as ESP. */
    @JvmStatic
    fun recognizedMinibossLabel(name: String?): String? = when (normalizedMobName(name)) {
        "shadow assassin" -> "Shadow Assassin"
        "lost adventurer" -> "Lost Adventurer"
        "diamond guy" -> "Diamond Guy"
        "angry archaeologist" -> "Angry Archaeologist"
        "frozen adventurer" -> "Frozen Adventurer"
        "king midas" -> "King Midas"
        else -> null
    }

    @JvmStatic fun isShadowAssassin(name: String?): Boolean = normalizedMobName(name) == "shadow assassin"

    /** Expands the Shadow Assassin target to the full body used by the pinned reference behavior. */
    @JvmStatic
    fun fullShadowAssassinBounds(entity: LivingEntity?): AABB? {
        if (entity == null) return null
        return fullShadowAssassinBounds(entity.getX(), entity.getY(), entity.getZ())
    }

    @JvmStatic
    fun fullShadowAssassinBounds(entity: LivingEntity?, partialTick: Float): AABB? {
        if (entity == null) return null
        return fullShadowAssassinBounds(
            entity.xo, entity.yo, entity.zo, entity.getX(), entity.getY(), entity.getZ(), partialTick,
        )
    }

    @JvmStatic
    fun fullShadowAssassinBounds(
        previousX: Double, previousY: Double, previousZ: Double,
        currentX: Double, currentY: Double, currentZ: Double, partialTick: Float,
    ): AABB = fullShadowAssassinBounds(
        Mth.lerp(partialTick.toDouble(), previousX, currentX),
        Mth.lerp(partialTick.toDouble(), previousY, currentY),
        Mth.lerp(partialTick.toDouble(), previousZ, currentZ),
    )

    @JvmStatic
    fun fullShadowAssassinBounds(x: Double, y: Double, z: Double): AABB = AABB(
        x - 0.4, y, z - 0.4, x + 0.4, y + 2.0, z + 0.4,
    )

    @JvmStatic
    fun normalizedMobName(value: String?): String {
        var plain = JavaStringSemantics.trim(ChatText.plain(value ?: "")).replace("✯", " ")
        plain = JavaStringSemantics.trim(plain)
        // Hypixel prefixes some dungeon attributes with private-use glyphs. Remove those glyphs
        // before the anchored attribute matcher, otherwise "Healthy Fels" becomes an unmatched name.
        plain = stripPrivateUseGlyphs(plain)
        // Port the explicit dungeon-name affixes used before the captured name: optional level,
        // optional dungeon attribute, and the optional bracket token. Keep roster matching exact.
        plain = DUNGEON_LEVEL_PREFIX.matcher(plain).replaceFirst("")
        plain = DUNGEON_ATTRIBUTE_PREFIX.matcher(plain).replaceFirst("")
        plain = DUNGEON_BRACKET_PREFIX.matcher(plain).replaceFirst("")
        // SkyHanni's dungeon grammar treats the final health value as one token, including current/max.
        plain = DUNGEON_HEALTH_SUFFIX.matcher(plain).replaceFirst("")
        plain = plain.replace("ᛤ", " ")
        return JavaStringSemantics.trim(plain.replace(NON_LETTERS, " "))
            .lowercase(Locale.ROOT).replace(WHITESPACE_RUN, " ")
    }

    private fun stripPrivateUseGlyphs(value: String): String {
        if (value.isEmpty()) return ""
        val result = StringBuilder(value.length)
        val iterator = value.codePoints().iterator()
        while (iterator.hasNext()) {
            val codePoint = iterator.nextInt()
            if (Character.getType(codePoint) != Character.PRIVATE_USE.toInt()) result.appendCodePoint(codePoint)
        }
        return JavaStringSemantics.trim(result.toString())
    }

    enum class HudBoxSubmission {
        SUBMITTED, INPUT_UNAVAILABLE, PROJECTION_REJECTED, OUTSIDE_VIEWPORT, TRANSPARENT, NO_DRAWABLE_AREA,
    }

    @JvmStatic
    fun draw2dBox(
        graphics: GuiGraphicsExtractor?, camera: Camera?, entity: LivingEntity?, bounds: AABB?,
        fillColor: Int, outlineColor: Int, outlineWidth: Int,
    ): HudBoxSubmission {
        if (graphics == null || camera == null || bounds == null) return HudBoxSubmission.INPUT_UNAVAILABLE
        val projected = FloatArray(16)
        val out = FloatArray(2)
        var point = 0
        for (y in 0..1) for (z in 0..1) for (x in 0..1) {
            val corner = Vec3(
                if (x == 0) bounds.minX else bounds.maxX,
                if (y == 0) bounds.minY else bounds.maxY,
                if (z == 0) bounds.minZ else bounds.maxZ,
            )
            if (!WorldToScreen.projectInto(camera, corner, out)) return HudBoxSubmission.PROJECTION_REJECTED
            projected[point++] = out[0]
            projected[point++] = out[1]
        }
        var left = Float.POSITIVE_INFINITY
        var top = Float.POSITIVE_INFINITY
        var right = Float.NEGATIVE_INFINITY
        var bottom = Float.NEGATIVE_INFINITY
        var index = 0
        while (index < projected.size) {
            left = minOf(left, projected[index])
            right = maxOf(right, projected[index])
            top = minOf(top, projected[index + 1])
            bottom = maxOf(bottom, projected[index + 1])
            index += 2
        }
        val window = Minecraft.getInstance().window
        val screenWidth = window.guiScaledWidth
        val screenHeight = window.guiScaledHeight
        val x0 = Math.clamp(kotlin.math.floor(left.toDouble()).toInt().toLong(), 0, screenWidth)
        val y0 = Math.clamp(kotlin.math.floor(top.toDouble()).toInt().toLong(), 0, screenHeight)
        val x1 = Math.clamp(kotlin.math.ceil(right.toDouble()).toInt().toLong(), 0, screenWidth)
        val y1 = Math.clamp(kotlin.math.ceil(bottom.toDouble()).toInt().toLong(), 0, screenHeight)
        if (x1 <= x0 || y1 <= y0) return HudBoxSubmission.OUTSIDE_VIEWPORT
        val fillVisible = (fillColor ushr 24) != 0
        val outlineVisible = (outlineColor ushr 24) != 0
        if (!fillVisible && !outlineVisible) return HudBoxSubmission.TRANSPARENT
        var submitted = false
        if (fillVisible) {
            val fillX1 = maxOf(x0 + 1, x1 - 1)
            val fillY1 = maxOf(y0 + 1, y1 - 1)
            if (fillX1 > x0 + 1 && fillY1 > y0 + 1) {
                graphics.fill(x0 + 1, y0 + 1, fillX1, fillY1, fillColor)
                submitted = true
            }
        }
        val line = outlineWidth.coerceIn(1, 6)
        if (outlineVisible) {
            graphics.fill(x0, y0, x1, minOf(y1, y0 + line), outlineColor)
            graphics.fill(x0, maxOf(y0, y1 - line), x1, y1, outlineColor)
            graphics.fill(x0, y0 + line, minOf(x1, x0 + line), maxOf(y0 + line, y1 - line), outlineColor)
            graphics.fill(maxOf(x0, x1 - line), y0 + line, x1, maxOf(y0 + line, y1 - line), outlineColor)
            submitted = true
        }
        return if (submitted) HudBoxSubmission.SUBMITTED else HudBoxSubmission.NO_DRAWABLE_AREA
    }

    @JvmStatic
    fun visibleFromPlayer(client: Minecraft?, entity: LivingEntity?): Boolean {
        if (client == null) return false
        val player = client.player ?: return false
        if (entity == null) return false
        return player.hasLineOfSight(entity)
    }

    @JvmStatic
    fun visibleFromPlayer(client: Minecraft?, target: Vec3?): Boolean {
        if (client == null) return false
        val player = client.player ?: return false
        val level = client.level ?: return false
        if (target == null) return false
        val eye = player.getEyePosition()
        return level.clip(
            ClipContext(eye, target, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player),
        ).type == HitResult.Type.MISS
    }
}

// Keep the module's existing Java-record-style calls source-compatible after these records move to Kotlin.
internal fun DungeonStarredMobTracker.Association.nameplateId() = nameplateId
internal fun DungeonStarredMobTracker.Association.bodyId() = bodyId
internal fun DungeonStarredMobTracker.Association.mobClass() = mobClass
internal fun DungeonStarredMobTracker.Association.starred() = starred
internal fun DungeonStarredMobTracker.Association.source() = source


internal fun MinibossAppearanceCapture.AppearanceIdentity.textureSignature() = textureSignature
internal fun MinibossAppearanceCapture.AppearanceIdentity.model() = model
internal fun MinibossAppearanceCatalogStore.LoadResult.catalog() = catalog
internal fun MinibossAppearanceCatalogStore.LoadResult.status() = status
