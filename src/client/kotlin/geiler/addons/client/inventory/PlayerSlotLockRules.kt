package geiler.addons.client.inventory

/** Pure protection policy for inventory-slot clicks, quick moves, swaps, and drops. */
object PlayerSlotLockRules {
    enum class ContainerAction {
        PICKUP,
        QUICK_MOVE,
        SWAP,
        CLONE,
        THROW,
        QUICK_CRAFT,
        PICKUP_ALL,
    }

    /** One slot's state needed to simulate vanilla's ordered moveItemStackTo algorithm. */
    @ConsistentCopyVisibility
    data class QuickMoveDestination private constructor(
        private val lockedValue: Boolean,
        private val emptyValue: Boolean,
        private val sameItemValue: Boolean,
        private val mayPlaceValue: Boolean,
        private val existingCountValue: Int,
        private val maxStackSizeValue: Int,
    ) {
        fun locked(): Boolean = lockedValue
        fun empty(): Boolean = emptyValue
        fun sameItem(): Boolean = sameItemValue
        fun mayPlace(): Boolean = mayPlaceValue
        fun existingCount(): Int = existingCountValue
        fun maxStackSize(): Int = maxStackSizeValue

        companion object {
            @JvmStatic
            fun of(
                locked: Boolean,
                empty: Boolean,
                sameItem: Boolean,
                mayPlace: Boolean,
                existingCount: Int,
                maxStackSize: Int,
            ): QuickMoveDestination = QuickMoveDestination(
                locked,
                empty,
                sameItem,
                mayPlace,
                existingCount.coerceAtLeast(0),
                maxStackSize.coerceAtLeast(0),
            )
        }
    }

    @JvmStatic
    fun blocksSlotClick(
        playerInventorySlot: Boolean,
        inventorySlot: Int,
        settings: PlayerInventoryControlsData?,
    ): Boolean = playerInventorySlot && settings?.isLocked(inventorySlot) == true

    @JvmStatic
    fun blocksWorldDrop(selectedHotbarIndex: Int, settings: PlayerInventoryControlsData?, lockHotbar: Boolean): Boolean =
        selectedHotbarIndex in 0..8 && (lockHotbar || settings?.isLocked(selectedHotbarIndex) == true)

    /** The Storage Overlay does not show locks, so it must not enforce them; they apply again once it closes. */
    @JvmStatic
    fun locksApply(overlayOwnsScreen: Boolean): Boolean = !overlayOwnsScreen

    /** In a started dungeon run the drop key triggers class abilities and the server drops nothing. */
    @JvmStatic
    fun dropProtectionApplies(dungeonRunStarted: Boolean): Boolean = !dungeonRunStarted

    /** Persistent lock/link data only participates while the feature itself is enabled. */
    @JvmStatic
    fun shouldPreflightQuickMove(moduleEnabled: Boolean, hasProtectedSlots: Boolean): Boolean =
        moduleEnabled && hasProtectedSlots

    /** A lock protects movement; selecting and using a hotbar slot stay available. */
    @JvmStatic
    fun allowsHotbarSelect(hotbarIndex: Int): Boolean = hotbarIndex in 0..8

    /** Returns the carried player inventory index targeted by a container SWAP button. */
    @JvmStatic
    fun swapTargetInventorySlot(button: Int): Int = when {
        button in 0..8 -> button
        button == 40 -> 40
        else -> -1
    }

    /** Simulates vanilla's ordered merge and empty-slot phases over the actual destination range. */
    @JvmStatic
    fun quickMoveWouldMutateLockedSlot(
        sourceCount: Int,
        stackable: Boolean,
        orderedDestinations: List<QuickMoveDestination?>?,
    ): Boolean {
        if (sourceCount <= 0 || orderedDestinations.isNullOrEmpty()) return false
        var remaining = sourceCount
        if (stackable) {
            for (destination in orderedDestinations) {
                if (destination == null || destination.empty() || !destination.sameItem()) continue
                val capacity = destination.maxStackSize() - destination.existingCount()
                val moved = minOf(remaining, capacity)
                if (moved <= 0) continue
                if (destination.locked()) return true
                remaining -= moved
                if (remaining == 0) return false
            }
        }
        for (destination in orderedDestinations) {
            if (destination == null || !destination.empty() || !destination.mayPlace()) continue
            val moved = minOf(remaining, destination.maxStackSize())
            return moved > 0 && destination.locked()
        }
        return false
    }

    /** Feature-gated overload used by the runtime and offline checks. */
    @JvmStatic
    fun quickMoveWouldMutateLockedSlot(
        moduleEnabled: Boolean,
        hasProtectedSlots: Boolean,
        sourceCount: Int,
        stackable: Boolean,
        orderedDestinations: List<QuickMoveDestination?>?,
    ): Boolean = shouldPreflightQuickMove(moduleEnabled, hasProtectedSlots) &&
        quickMoveWouldMutateLockedSlot(sourceCount, stackable, orderedDestinations)

    /** Evaluates operations which can move through more than the directly clicked slot. */
    @JvmStatic
    fun blocksContainerAction(
        action: ContainerAction?,
        clickedSlotLocked: Boolean,
        swapTargetLocked: Boolean,
        quickMoveCouldEnterLockedSlot: Boolean,
        pickupAllWouldTakeLockedSlot: Boolean,
    ): Boolean = when (action) {
        null -> false
        ContainerAction.PICKUP,
        ContainerAction.CLONE,
        ContainerAction.THROW,
        ContainerAction.QUICK_CRAFT -> clickedSlotLocked
        ContainerAction.QUICK_MOVE -> clickedSlotLocked || quickMoveCouldEnterLockedSlot
        ContainerAction.SWAP -> clickedSlotLocked || swapTargetLocked
        ContainerAction.PICKUP_ALL -> clickedSlotLocked || pickupAllWouldTakeLockedSlot
    }
}
