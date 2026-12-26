package geiler.addons.client.inventory

/** Resolves a single configured-key gesture over player inventory slots. */
object PlayerInventorySlotGesture {
    const val TAP_LOCK_MAX_NANOS: Long = 250_000_000L

    enum class Action {
        NONE,
        TOGGLE_LOCK,
        BIND,
        CLEAR_LINKS,
    }

    @JvmRecord
    data class Resolution(val action: Action, val inventorySlot: Int, val hotbarSlot: Int) {
        override fun toString(): String =
            "Resolution[action=$action, inventorySlot=$inventorySlot, hotbarSlot=$hotbarSlot]"
    }

    @JvmStatic
    fun resolve(sourceSlot: Int, targetSlot: Int, heldNanos: Long): Resolution =
        resolve(sourceSlot, targetSlot, heldNanos, false)

    /**
     * A tap acts on the slot it started on: with bindings it removes them (like Odin), otherwise it toggles the lock.
     * A longer press does the same on that slot, and binds when released on another.
     */
    @JvmStatic
    fun resolve(sourceSlot: Int, targetSlot: Int, heldNanos: Long, sourceHasLinks: Boolean): Resolution {
        if (!isPlayerSlot(sourceSlot)) return none()
        // The cursor may already be on the next slot when a quick tap is released.
        if (heldNanos < TAP_LOCK_MAX_NANOS || sourceSlot == targetSlot) {
            return Resolution(if (sourceHasLinks) Action.CLEAR_LINKS else Action.TOGGLE_LOCK, sourceSlot, -1)
        }
        if (!isPlayerSlot(targetSlot)) return none()
        if (sourceSlot >= PlayerInventoryControlsData.HOTBAR_SLOT_COUNT && targetSlot < PlayerInventoryControlsData.HOTBAR_SLOT_COUNT) {
            return Resolution(Action.BIND, sourceSlot, targetSlot)
        }
        if (targetSlot >= PlayerInventoryControlsData.HOTBAR_SLOT_COUNT && sourceSlot < PlayerInventoryControlsData.HOTBAR_SLOT_COUNT) {
            return Resolution(Action.BIND, targetSlot, sourceSlot)
        }
        return none()
    }

    /** While binding is suspended (the Storage Overlay owns the screen) only slot locks still change. */
    @JvmStatic
    fun allowedWhileBindingSuspended(action: Action): Boolean = action == Action.TOGGLE_LOCK || action == Action.NONE

    private fun isPlayerSlot(slot: Int): Boolean =
        slot in 0 until PlayerInventoryControlsData.PLAYER_SLOT_COUNT

    private fun none(): Resolution = Resolution(Action.NONE, -1, -1)
}
