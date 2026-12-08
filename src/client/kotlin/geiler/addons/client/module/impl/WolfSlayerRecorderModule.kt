package geiler.addons.client.module.impl

import geiler.addons.client.macros.record.RecordLines
import geiler.addons.client.macros.record.RecordingStore
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.dungeon.record.DungeonRunDraft
import geiler.addons.client.farming.SlayerScoreboardParser
import geiler.addons.client.slayer.SlayerBossTracker
import geiler.addons.client.slayer.SlayerSidebar
import geiler.addons.client.slayer.WolfFightRecorderRules
import geiler.addons.client.utility.ChatNotice
import geiler.addons.client.utility.ModPaths
import geiler.addons.client.utility.SkullTextures
import net.minecraft.client.Minecraft
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Research recorder for the Sven Packmaster Tier V fight: while your Wolf Slayer quest is active it writes, every five ticks,
 * every entity within ten blocks of you (type, name, position, motion, health, flags, the synched entity data the server
 * sent, worn items, riders), plus the sidebar, chat and your boss's entity id. Read-only and local: nothing is sent anywhere.
 * Files: `<config>/geileraddons/slayer-recordings/<date>-wolf.N.jsonl`, the newest [KEEP_RUNS] fights, at most [MAX_BYTES] each.
 */
class WolfSlayerRecorderModule private constructor(private val s: Settings) : Module(
    "Wolf Slayer Recorder",
    "While a Sven Packmaster quest is active, records the mobs within 10 blocks every 5 ticks to a local file, with the " +
        "sidebar and chat, so the Tier V fight can be studied. Nothing is sent anywhere.",
    Category.SLAYER,
    false,
    *s.spec.settings.toTypedArray(),
) {
    private val diagnostics = moduleDiagnostics(Category.SLAYER)

    private var store: RecordingStore? = null
    private var startNanos = 0L
    private var ticks = 0L
    private var samples = 0L
    private var mobLines = 0L
    private var lastSidebar = ""
    private var lastBossId = Int.MIN_VALUE
    private var sinceSidebar = SIDEBAR_TICKS
    private var wanted = false
    private var graceTicks = 0L
    private var failed = false

    init {
        group(*s.spec.groups.toTypedArray())
    }

    private val dir: Path get() = ModPaths.dir().resolve("slayer-recordings")

    override fun onEnable() {
        diagnostics.enable("anySlayer=${s.anySlayer.value()} limitMB=${MAX_BYTES / 1024 / 1024} keepRuns=$KEEP_RUNS localOnly=true")
    }

    override fun onDisable() {
        stop("disabled")
        failed = false
        diagnostics.disable()
    }

    override fun onWorldChanged() {
        stop("world-changed")
        failed = false
    }

    override fun isActive(): Boolean = store != null

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val client = Minecraft.getInstance()
        val player = client.player
        val level = client.level
        if (player == null || level == null || !SlayerBossTracker.eligible()) {
            stop("left-world")
            return
        }
        if (++sinceSidebar >= SIDEBAR_TICKS) {
            sinceSidebar = 0
            val text = SlayerSidebar.read(level.scoreboard)
            val state = SlayerScoreboardParser.parse(text)
            val slayer = state == SlayerScoreboardParser.State.QUEST_ACTIVE || state == SlayerScoreboardParser.State.BOSS_ACTIVE
            val ours = slayer && (s.anySlayer.value() || WolfFightRecorderRules.isWolfQuest(text))
            if (ours) {
                wanted = true
                graceTicks = 0L
            } else if (state == SlayerScoreboardParser.State.BOSS_SLAIN && store != null) {
                graceTicks = 0L // keep recording through the kill and the loot
            } else if (wanted) {
                wanted = false
                graceTicks = 0L
            }
            if (text != lastSidebar && store != null) {
                lastSidebar = text
                append(RecordLines.event(elapsed(), "sidebar", text.take(MAX_TEXT)))
            }
            if (!wanted && state != SlayerScoreboardParser.State.BOSS_SLAIN) stopAfterGrace()
        }
        if (wanted && store == null && !failed) start()
        val open = store ?: return
        ticks++
        if (ticks % SAMPLE_TICKS == 0L) sample(player, level.getEntities(player, player.boundingBox.inflate(RADIUS)))
        if (ticks % FLUSH_TICKS == 0L) {
            try {
                open.flush()
            } catch (e: IOException) {
                fail(e)
            }
        }
        diagnostics.statusOnChangeBy(100L, { "rec" }) {
            "recording=true ticks=$ticks samples=$samples mobLines=$mobLines bytes=${open.bytes()} ownBoss=${lastBossId != Int.MIN_VALUE}"
        }
    }

    /** Chat and action-bar lines while recording; the possession and stun lines of the fight are the point. */
    fun onChatMessage(content: String, overlay: Boolean) {
        if (store == null) return
        append(RecordLines.event(elapsed(), if (overlay) "actionbar" else "chat", content.take(MAX_TEXT)))
    }

    private fun sample(player: Player, found: List<Entity>) {
        val boss = SlayerBossTracker.snapshot.ownBoss
        val bossId = boss?.body?.id ?: Int.MIN_VALUE
        if (bossId != lastBossId) {
            lastBossId = bossId
            append(RecordLines.event(elapsed(), "boss", if (boss == null) "none" else "body=$bossId family=${boss.family} label=${boss.label.id}"))
            diagnostics.event("BOSS body=${if (boss == null) "none" else bossId}")
        }
        val limit = RADIUS * RADIUS
        val mobs = ArrayList<WolfFightRecorderRules.Mob>(found.size)
        for (entity in found) {
            if (entity is Player || entity.isRemoved || entity.type === net.minecraft.world.entity.EntityTypes.ITEM) continue
            val d2 = entity.distanceToSqr(player)
            if (d2 > limit) continue
            mobs.add(read(entity, Math.sqrt(d2)))
        }
        samples++
        mobLines += mobs.size
        val t = elapsed()
        append(
            String.format(
                Locale.ROOT, "{\"k\":\"p\",\"t\":%d,\"x\":%.3f,\"y\":%.3f,\"z\":%.3f,\"yaw\":%.1f,\"pitch\":%.1f,\"hp\":%.1f}",
                t, player.x, player.y, player.z, player.yRot, player.xRot, player.health,
            ),
        )
        append(WolfFightRecorderRules.sampleLine(t, ticks, mobs, MAX_MOBS))
    }

    private fun read(entity: Entity, dist: Double): WolfFightRecorderRules.Mob {
        val living = entity as? LivingEntity
        val flags = StringBuilder()
        if (entity.isInvisible) flags.append("invisible ")
        if (entity.isCurrentlyGlowing) flags.append("glow ")
        if (entity.isOnFire) flags.append("fire ")
        if (entity.isCrouching) flags.append("crouch ")
        if (entity.isSprinting) flags.append("sprint ")
        if (entity.onGround()) flags.append("ground ")
        if (entity.isNoGravity) flags.append("nogravity ")
        flags.append("pose=").append(entity.pose.name.lowercase(Locale.ROOT))
        if (living != null) {
            flags.append(" age=").append(entity.tickCount)
            if (living.isBaby) flags.append(" baby")
            if (living.isUsingItem) flags.append(" using")
            if (living.hurtTime > 0) flags.append(" hurt=").append(living.hurtTime)
            if (living.deathTime > 0) flags.append(" dead=").append(living.deathTime)
        }
        val velocity = entity.deltaMovement
        return WolfFightRecorderRules.Mob(
            entity.id,
            BuiltInRegistries.ENTITY_TYPE.getKey(entity.type).toString(),
            entity.customName?.string ?: "",
            dist, entity.x, entity.y, entity.z, entity.yRot, entity.xRot, velocity.x, velocity.y, velocity.z,
            living?.health ?: Float.NaN, living?.maxHealth ?: Float.NaN,
            flags.toString(), entityData(entity), if (living == null) "" else gear(living),
            entity.vehicle?.id ?: -1, entity.passengers.joinToString(",") { it.id.toString() },
        )
    }

    /** The synched data the server changed from its default: this is where "what it is doing" shows up. */
    private fun entityData(entity: Entity): String {
        val values = entity.entityData.nonDefaultValues ?: return ""
        val sb = StringBuilder()
        for (value in values) {
            if (sb.isNotEmpty()) sb.append(' ')
            sb.append(value.id()).append('=').append(value.value())
            if (sb.length >= MAX_DATA) break
        }
        return sb.take(MAX_DATA).toString()
    }

    private fun gear(living: LivingEntity): String {
        val sb = StringBuilder()
        for (slot in EquipmentSlot.entries) {
            val stack = living.getItemBySlot(slot)
            if (stack.isEmpty) continue
            if (sb.isNotEmpty()) sb.append(' ')
            sb.append(slot.getName()).append('=').append(BuiltInRegistries.ITEM.getKey(stack.item))
            val texture = SkullTextures.headTexture(stack)
            if (texture.isNotEmpty()) sb.append('#').append(Integer.toHexString(texture.hashCode()))
        }
        return sb.toString()
    }

    private fun elapsed(): Long = (System.nanoTime() - startNanos) / 1_000_000L

    private fun start() {
        try {
            Files.createDirectories(dir)
            for (name in DungeonRunDraft.sessionsToDelete(fileNames(), KEEP_RUNS - 1)) Files.deleteIfExists(dir.resolve(name))
            val session = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + "-wolf"
            store = RecordingStore(
                dir, session, MAX_BYTES,
                RecordLines.event(0L, "meta", "format=1 radius=${RADIUS.toInt()} sampleTicks=$SAMPLE_TICKS maxMobs=$MAX_MOBS"),
            )
            startNanos = System.nanoTime()
            ticks = 0L
            samples = 0L
            mobLines = 0L
            lastSidebar = ""
            lastBossId = Int.MIN_VALUE
            diagnostics.event("RECORD_START session=$session")
            ChatNotice.send("Recording the Wolf Slayer fight.")
        } catch (e: IOException) {
            fail(e)
        }
    }

    private fun stopAfterGrace() {
        if (store == null) return
        graceTicks += SIDEBAR_TICKS
        if (graceTicks >= GRACE_TICKS) stop("quest-ended")
    }

    private fun stop(reason: String) {
        wanted = false
        val open = store ?: return
        store = null
        try {
            open.append(RecordLines.event(elapsed(), "stop", reason))
            open.close()
        } catch (e: IOException) {
            diagnostics.event("RECORD_CLOSE_FAILED type=${e.javaClass.simpleName}")
        }
        diagnostics.event("RECORD_STOP reason=$reason ticks=$ticks samples=$samples mobLines=$mobLines")
        ChatNotice.send("Wolf Slayer recording saved (${dir.fileName}).")
    }

    private fun append(line: String) {
        try {
            store?.append(line)
        } catch (e: IOException) {
            fail(e)
        }
    }

    private fun fail(e: IOException) {
        try {
            store?.close()
        } catch (_: IOException) {
            // The write failure is the one reported.
        }
        store = null
        failed = true
        diagnostics.event("RECORD_FAILED type=${e.javaClass.simpleName}")
        ChatNotice.send("Could not write the Wolf Slayer recording.")
    }

    private fun fileNames(): List<String> =
        if (!Files.isDirectory(dir)) emptyList() else Files.list(dir).use { files -> files.map { it.fileName.toString() }.toList() }

    /** Declared in `module-settings.json`; this module only binds behaviour to the setting ids. */
    private class Settings {
        val spec = ModuleSettingsSpec.of("Wolf Slayer Recorder")
        val anySlayer = spec.toggle("anySlayer")
    }

    companion object {
        private const val RADIUS = 10.0
        private const val SAMPLE_TICKS = 5L
        private const val FLUSH_TICKS = 20L
        private const val SIDEBAR_TICKS = 10L
        private const val GRACE_TICKS = 200L
        private const val MAX_MOBS = 40
        private const val MAX_TEXT = 600
        private const val MAX_DATA = 300
        private const val MAX_BYTES = 40L * 1024L * 1024L
        private const val KEEP_RUNS = 6

        @JvmField
        val INSTANCE = WolfSlayerRecorderModule(Settings())
    }
}
