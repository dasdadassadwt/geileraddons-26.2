package geiler.addons.client.scoreboard

import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component

/** Immutable, client-thread snapshot consumed by both the HUD and its preview. */
@ConsistentCopyVisibility
data class ScoreboardSnapshot private constructor(
    private val activeValue: Boolean,
    private val titleValue: Component,
    private val entriesValue: List<Entry>,
) {
    fun active(): Boolean = activeValue
    fun title(): Component = titleValue
    fun entries(): List<Entry> = entriesValue

    /** Java-callable value with the same constructor and accessor names as the frozen record. */
    data class Entry(
        @get:kotlin.jvm.JvmName("owner") val ownerValue: String?,
        @get:kotlin.jvm.JvmName("label") val labelValue: Component?,
        @get:kotlin.jvm.JvmName("value") val valueValue: Component?,
    )

    companion object {
        @JvmStatic
        fun of(
            active: Boolean,
            title: Component?,
            entries: List<Entry>?,
        ): ScoreboardSnapshot = ScoreboardSnapshot(
            active,
            title ?: Component.empty(),
            entries?.let { java.util.List.copyOf(it) } ?: java.util.List.of(),
        )

        private val EMPTY = ScoreboardSnapshot(false, Component.empty(), java.util.List.of())
        private val PREVIEW = ScoreboardSnapshot(
            true,
            Component.literal("Example Server"),
            java.util.List.of(
                Entry("preview-1", Component.literal("Profile"), Component.literal("Level 42")),
                Entry("preview-2", Component.literal("Coins"), Component.literal("1,234,567")),
                Entry("preview-3", Component.literal("Location"), Component.literal("Hub")),
            ),
        )

        @JvmStatic
        fun empty(): ScoreboardSnapshot = EMPTY

        @JvmStatic
        fun preview(): ScoreboardSnapshot = PREVIEW

        /** Called from the client tick only; no world lookup happens during the render callback. */
        @JvmStatic
        fun capture(minecraft: Minecraft?): ScoreboardSnapshot = ScoreboardSnapshotCapture.capture(minecraft)
    }
}

// Captured scoreboard rows always have values; these preserve non-null Kotlin call sites while the
// Java-facing property accessors retain the frozen record's ability to carry null components.
fun ScoreboardSnapshot.Entry.owner(): String = ownerValue!!

fun ScoreboardSnapshot.Entry.label(): Component = labelValue!!

fun ScoreboardSnapshot.Entry.value(): Component = valueValue!!
