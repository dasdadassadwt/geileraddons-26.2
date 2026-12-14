package geiler.addons.client.module

/**
 * A module whose switch settings can be reordered from its Click GUI page: the page draws move-up and move-down
 * buttons on each [reorderable] switch row and lists the settings of a section in [order].
 */
interface ReorderableSettings {
    fun reorderable(setting: Setting): Boolean

    /** [settings] of one section in the saved order; settings that are not reorderable keep their places. */
    fun order(settings: List<Setting>): List<Setting>

    fun canMove(setting: Setting, delta: Int): Boolean

    /** Moves [setting] one place up (-1) or down (+1) and saves. */
    fun move(setting: Setting, delta: Int)
}
