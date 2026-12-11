package geiler.addons.client.module.impl

import geiler.addons.GeilerAddons
import geiler.addons.client.config.GeilerAddonsLog
import geiler.addons.client.dungeon.DungeonContextTracker
import geiler.addons.client.dungeon.DungeonMapRoomDetector
import geiler.addons.client.module.Category
import geiler.addons.client.utility.ModPaths
import geiler.addons.client.utility.SkullTextures
import net.minecraft.client.Minecraft
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.CompletableFuture

/** Pure text rules for entity capture files; no Minecraft types so offline checks can load it. */
object EntityCaptureText {
    const val MAX_LOOK_DISTANCE = 64.0
    const val MAX_ENTITIES = 256
    const val MAX_VALUE_CHARS = 240

    /** One `key=value` field: newlines flattened, `|` escaped, long values cut, null shown as `-`. */
    @JvmStatic
    fun field(key: String, value: Any?): String {
        var text = value?.toString() ?: "-"
        text = text.replace('\r', ' ').replace('\n', ' ').replace("|", "\\|")
        if (text.length > MAX_VALUE_CHARS) text = text.substring(0, MAX_VALUE_CHARS - 3) + "..."
        return "$key=$text"
    }

    @JvmStatic
    fun insideSphere(dx: Double, dy: Double, dz: Double, radius: Double): Boolean =
        dx * dx + dy * dy + dz * dz <= radius * radius

    @JvmStatic
    fun line(fields: List<String>): String = fields.joinToString(" | ")
}

private val CAPTURE_FILE_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS", Locale.ROOT)

/**
 * Raycasts to the block the player looks at (up to 64 blocks), then writes every entity within
 * Capture Radius of that point to `config/geileraddons/entity-captures/`. Used to learn what Fels
 * and other dungeon mobs look like before wiring them into the ESP.
 */
internal fun DungeonMobEspModule.captureLookTarget() {
    val client = Minecraft.getInstance()
    val level = client.level
    val player = client.player
    if (level == null || player == null) {
        showCaptureMessage("Entity capture needs a loaded world.")
        return
    }
    val partialTick = client.getDeltaTracker().getGameTimeDeltaPartialTick(true)
    val hit = player.pick(EntityCaptureText.MAX_LOOK_DISTANCE, partialTick, false)
    val center = hit.getLocation()
    val radius = settings.captureRadius.intValue().coerceIn(1, 8).toDouble()
    val nearby = level.getEntities(null as Entity?, AABB(center, center).inflate(radius)) { entity ->
        EntityCaptureText.insideSphere(entity.getX() - center.x, entity.getY() - center.y, entity.getZ() - center.z, radius)
    }.sortedBy { it.getId() }
    val tick = level.getGameTime()
    val room = activeRoomFootprint
    val lines = ArrayList<String>()
    lines.add(
        EntityCaptureText.line(
            listOf(
                EntityCaptureText.field("capture", LocalDateTime.now()),
                EntityCaptureText.field("tick", tick),
                EntityCaptureText.field("hitType", hit.getType()),
                EntityCaptureText.field("hitBlock", (hit as? BlockHitResult)?.takeIf { hit.getType() == HitResult.Type.BLOCK }?.getBlockPos()),
                EntityCaptureText.field("center", fmt(center.x, center.y, center.z)),
                EntityCaptureText.field("radius", radius),
                EntityCaptureText.field("player", fmt(player.getX(), player.getY(), player.getZ())),
                EntityCaptureText.field("inDungeon", DungeonContextTracker.inDungeon()),
                EntityCaptureText.field("room", room?.footprintKey()),
                EntityCaptureText.field("roomCleared", DungeonMapRoomDetector.currentRoomCleared()),
                EntityCaptureText.field("entities", nearby.size),
            ),
        ),
    )
    for (entity in nearby.take(EntityCaptureText.MAX_ENTITIES)) {
        lines.add(EntityCaptureText.line(describeEntity(client, entity, room)))
    }
    if (nearby.size > EntityCaptureText.MAX_ENTITIES) {
        lines.add("truncated=" + (nearby.size - EntityCaptureText.MAX_ENTITIES))
    }
    val summary = "entity capture: " + nearby.size + " entities within " + radius.toInt() +
        " of " + fmt(center.x, center.y, center.z)
    GeilerAddonsLog.write(Category.F7, name(), tick, summary)
    val dir = ModPaths.dir().resolve("entity-captures")
    val file = dir.resolve("capture-" + LocalDateTime.now().format(CAPTURE_FILE_STAMP) + ".txt")
    val text = lines.joinToString(System.lineSeparator()) + System.lineSeparator()
    CompletableFuture.runAsync {
        try {
            Files.createDirectories(dir)
            Files.writeString(file, text, StandardCharsets.UTF_8)
            client.execute { showCaptureMessage("Captured " + nearby.size + " entities. File: " + file) }
        } catch (error: Exception) {
            GeilerAddons.LOGGER.warn("Entity capture could not be written to {}", file, error)
            client.execute { showCaptureMessage("Entity capture could not be written: " + error.javaClass.simpleName) }
        }
    }
}

private fun describeEntity(
    client: Minecraft,
    entity: Entity,
    room: geiler.addons.client.dungeon.DungeonRoomTracker.MapRoomFootprint?,
): List<String> {
    val level = client.level
    val box = entity.getBoundingBox()
    val fields = ArrayList<String>()
    fun add(key: String, value: Any?) = fields.add(EntityCaptureText.field(key, value))
    add("id", entity.getId())
    add("uuid", entity.getUUID())
    add("uuidVersion", entity.getUUID().version())
    add("type", BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()))
    add("class", entity.javaClass.simpleName)
    add("pos", fmt(entity.getX(), entity.getY(), entity.getZ()))
    add("box", fmt(box.minX, box.minY, box.minZ) + ".." + fmt(box.maxX, box.maxY, box.maxZ))
    add("size", String.format(Locale.ROOT, "%.2fx%.2f", entity.getBbWidth(), entity.getBbHeight()))
    add("rot", String.format(Locale.ROOT, "yaw=%.1f,pitch=%.1f,head=%.1f", entity.getYRot(), entity.getXRot(), entity.getYHeadRot()))
    add("motion", entity.getDeltaMovement().let { fmt(it.x, it.y, it.z) })
    add("customName", entity.getCustomName()?.getString())
    add("plainName", DungeonMobEspSupport.plainName(entity))
    add("nameVisible", entity.isCustomNameVisible())
    add("displayName", entity.getDisplayName().getString())
    add("starred", DungeonMobEspSupport.isStarred(DungeonMobEspSupport.plainName(entity)))
    add("starClass", DungeonStarredMobTracker.classifyNameplate(entity.getCustomName()?.getString()))
    add("invisible", entity.isInvisible())
    add("glowing", entity.isCurrentlyGlowing())
    add("silent", entity.isSilent())
    add("noGravity", entity.isNoGravity())
    add("alive", entity.isAlive())
    add("removed", entity.isRemoved())
    add("age", entity.tickCount)
    add("tags", entity.entityTags())
    add("vehicle", entity.getVehicle()?.getId())
    add("passengers", entity.getPassengers().map { it.getId() })
    add("inRoom", room?.contains(entity.blockPosition()))
    // Hypixel spawns a mob's nameplate stands right after its body, so nearby ids show the pairing.
    add("idNeighbors", (-3..3).filter { it != 0 }.joinToString(",") { offset ->
        val neighbor = level?.getEntity(entity.getId() + offset)
        "$offset:" + (neighbor?.let { BuiltInRegistries.ENTITY_TYPE.getKey(it.getType()).getPath() + "'" + DungeonMobEspSupport.plainName(it) + "'" } ?: "none")
    })
    if (entity is LivingEntity) {
        add("health", String.format(Locale.ROOT, "%.1f/%.1f", entity.getHealth(), entity.getMaxHealth()))
        add("armor", entity.getArmorValue())
        add("baby", entity.isBaby())
        for (slot in EquipmentSlot.VALUES) {
            val stack = entity.getItemBySlot(slot)
            if (!stack.isEmpty) add("slot." + slot.getName(), describeStack(stack))
        }
    }
    if (entity is ArmorStand) {
        add("marker", entity.isMarker())
        add("small", entity.isSmall())
        add("arms", entity.showArms())
        add("basePlate", entity.showBasePlate())
    }
    if (entity is Player) {
        val profile = entity.getGameProfile()
        add("profileName", profile.name())
        add("profileId", profile.id())
        add("tabListed", client.getConnection()?.getPlayerInfo(entity.getUUID()) != null)
        add("skin", MinibossAppearanceCapture.appearanceIdentity(profile)?.let { it.textureSignature + "/" + it.model })
    }
    return fields
}

private fun describeStack(stack: ItemStack): String {
    val parts = ArrayList<String>()
    parts.add(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString())
    parts.add("'" + stack.getHoverName().getString() + "'")
    val skyblockId = geiler.addons.client.utility.SkyblockItems.readTag(stack)
        ?.let { geiler.addons.client.pricing.SkyblockItemIds.id(it) }
    if (!skyblockId.isNullOrEmpty()) parts.add("sb=$skyblockId")
    val texture = SkullTextures.headTexture(stack)
    if (texture.isNotEmpty()) {
        val identity = MinibossAppearanceCapture.appearanceIdentityFromTexturePropertyValue(texture)
        parts.add("head=" + (identity?.textureSignature ?: "unparsed"))
    }
    return parts.joinToString(" ")
}

private fun fmt(x: Double, y: Double, z: Double): String = String.format(Locale.ROOT, "(%.2f,%.2f,%.2f)", x, y, z)
