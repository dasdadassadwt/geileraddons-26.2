package geiler.addons.client.farming

import geiler.addons.client.tree.ChatText
import geiler.addons.client.utility.JavaStringSemantics
import java.util.EnumMap
import java.util.EnumSet
import java.util.Locale
import kotlin.collections.Collection
import kotlin.jvm.JvmRecord

/** Java API facade over the pure Kotlin Slayer alert rules. */
object SlayerAlertRules {
    enum class BossType(private val displayName: String, private val settingName: String) {
        REVENANT_HORROR("Revenant Horror", "Revenant Horror"),
        ATONED_HORROR("Atoned Horror", "Atoned Horror"),
        TARANTULA_BROODFATHER("Tarantula Broodfather", "Tarantula Broodfather"),
        SVEN_PACKMASTER("Sven Packmaster", "Sven Packmaster"),
        VOIDGLOOM_SERAPH("Voidgloom Seraph", "Voidgloom Seraph"),
        INFERNO_DEMONLORD("Inferno Demonlord", "Inferno Demonlord"),
        RIFTSTALKER_BLOODFIEND("Riftstalker Bloodfiend", "Riftstalker Bloodfiend");

        fun displayName(): String = displayName

        fun settingName(): String = settingName
    }

    /** A null type with ambiguous=false means no recognized boss name was observed. */
    @JvmRecord
    data class BossObservation(val type: BossType?, val ambiguous: Boolean) {
        fun recognized(): Boolean = type != null && !ambiguous

        override fun toString(): String = "BossObservation[type=$type, ambiguous=$ambiguous]"
    }

    @JvmRecord
    data class Presentation(
        val showChat: Boolean,
        val showTitle: Boolean,
        val playSound: Boolean,
        val durationTicks: Int,
        val message: String?,
    ) {
        override fun toString(): String =
            "Presentation[showChat=$showChat, showTitle=$showTitle, playSound=$playSound, durationTicks=$durationTicks, message=$message]"
    }

    const val DEFAULT_BOSS_ALERT: Boolean = false
    const val DEFAULT_MINIBOSS_ALERT: Boolean = false
    const val DEFAULT_BOSS_TYPE_FILTER: Boolean = true
    const val DEFAULT_UNCLASSIFIED_BOSS_ALERT: Boolean = true
    const val DEFAULT_CHAT_ALERT: Boolean = true
    const val DEFAULT_TITLE_ALERT: Boolean = false
    const val DEFAULT_SOUND_ALERT: Boolean = false
    const val DEFAULT_TITLE_DURATION_TICKS: Int = 40
    const val DEFAULT_BOSS_TEXT: String = "Slayer boss spawned."
    const val DEFAULT_MINIBOSS_TEXT: String = "Slayer miniboss: {miniboss}."
    const val MIN_TITLE_DURATION_TICKS: Int = 1
    const val MAX_TITLE_DURATION_TICKS: Int = 600

    /** Returns a type only when observations resolve to exactly one distinct Slayer boss. */
    @JvmStatic
    fun observeBossNames(rawNames: Collection<String?>?): SlayerAlertRules.BossObservation {
        val observed = EnumSet.noneOf(SlayerAlertRules.BossType::class.java)
        if (rawNames != null) {
            for (rawName in rawNames) {
                val type = classifyBossName(rawName)
                if (type != null) observed.add(type)
            }
        }
        if (observed.size > 1) return SlayerAlertRules.BossObservation(null, true)
        return SlayerAlertRules.BossObservation(if (observed.isEmpty()) null else observed.iterator().next(), false)
    }

    @JvmStatic
    fun classifyBossName(rawName: String?): SlayerAlertRules.BossType? {
        val name = ChatText.stripForMatch(rawName ?: "").lowercase(Locale.ROOT)
        for (type in SlayerAlertRules.BossType.values()) {
            if (name.contains(type.displayName().lowercase(Locale.ROOT))) return type
        }
        return null
    }

    /** The fallback preserves the old generic boss alert if an entity name is not observable yet. */
    @JvmStatic
    fun bossFilterAllows(
        observation: SlayerAlertRules.BossObservation?,
        enabledTypes: Map<SlayerAlertRules.BossType, Boolean>?,
        unclassifiedEnabled: Boolean,
    ): Boolean {
        if (observation == null || observation.ambiguous) return false
        val type = observation.type
        if (type == null) return unclassifiedEnabled
        if (enabledTypes == null || !enabledTypes.containsKey(type)) return true
        return enabledTypes[type]!!
    }

    @JvmStatic
    fun presentation(
        chat: Boolean,
        title: Boolean,
        sound: Boolean,
        durationTicks: Int,
        template: String?,
        bossType: SlayerAlertRules.BossType?,
        bossName: String?,
        minibossName: String?,
    ): SlayerAlertRules.Presentation {
        val boss = safeName(bossName, bossType?.displayName() ?: "Slayer boss")
        val miniboss = safeName(minibossName, "Slayer miniboss")
        var message = if (template == null) "" else JavaStringSemantics.strip(template)
        if (message.isEmpty()) {
            message = if (minibossName == null) SlayerAlertRules.DEFAULT_BOSS_TEXT
            else SlayerAlertRules.DEFAULT_MINIBOSS_TEXT
        }
        message = message.replace("{boss}", boss).replace("{miniboss}", miniboss)
        val clampedDuration = Math.max(
            SlayerAlertRules.MIN_TITLE_DURATION_TICKS,
            Math.min(SlayerAlertRules.MAX_TITLE_DURATION_TICKS, durationTicks),
        )
        return SlayerAlertRules.Presentation(chat, title, sound, clampedDuration, message)
    }

    private fun safeName(candidate: String?, fallback: String): String {
        val clean = ChatText.stripForMatch(candidate ?: "")
        return if (clean.isEmpty()) fallback else clean
    }

    /** Settings are stored independently; this helper builds a value snapshot for filtering. */
    @JvmStatic
    fun allEnabledFilters(): EnumMap<SlayerAlertRules.BossType, Boolean> {
        val filters = EnumMap<SlayerAlertRules.BossType, Boolean>(SlayerAlertRules.BossType::class.java)
        for (type in SlayerAlertRules.BossType.values()) {
            filters[type] = SlayerAlertRules.DEFAULT_BOSS_TYPE_FILTER
        }
        return filters
    }
}
