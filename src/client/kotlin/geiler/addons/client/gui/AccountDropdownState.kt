package geiler.addons.client.gui

import java.util.Collections
import java.util.WeakHashMap

/**
 * Pure click-routing and per-screen attachment tracking for [AccountDropdown]. Kept free of Minecraft screen classes
 * so offline checks can verify both widget lifecycle across re-init/resize and mouse routing directly.
 */
object AccountDropdownState {
    /** What the screen's `allowMouseClick` listener should do for a click. */
    enum class ClickAction {
        /** Dispatch directly to the header button and consume the screen click. */
        TOGGLE_SELECTED,
        /** Dispatch to the matched dropdown row and consume the screen click. */
        CLICK_ROW,
        /** Click landed outside the open list: close it and consume the screen click. */
        CLOSE,
        /** Consume the click without toggling or closing (e.g. non-primary button on header while open). */
        CONSUME,
        /** Let the underlying screen handle the click normally. */
        PASS_THROUGH,
    }

    /** Result of [routeClick]: what to do, which row index matched (or -1), and whether to let the screen process it. */
    class ClickDecision(val action: ClickAction, val rowIndex: Int) {
        val allowScreenClick: Boolean get() = action == ClickAction.PASS_THROUGH
    }

    @JvmStatic
    fun routeClick(open: Boolean, overSelected: Boolean, rowIndex: Int, primaryButton: Boolean): ClickDecision {
        if (overSelected) {
            return if (primaryButton) {
                ClickDecision(ClickAction.TOGGLE_SELECTED, -1)
            } else if (open) {
                ClickDecision(ClickAction.CONSUME, -1)
            } else {
                ClickDecision(ClickAction.PASS_THROUGH, -1)
            }
        }
        if (!open) return ClickDecision(ClickAction.PASS_THROUGH, -1)
        return if (rowIndex >= 0) {
            ClickDecision(ClickAction.CLICK_ROW, rowIndex)
        } else {
            ClickDecision(ClickAction.CLOSE, -1)
        }
    }

    /** Result of an `AFTER_INIT` pass on a screen. */
    class AttachOutcome(val attached: Boolean, val replaced: Boolean)

    /**
     * Tracks at most one attached dropdown per screen across `init` and `resize` cycles.
     *
     * Screens that override `repositionElements()` without clearing widgets (such as `JoinMultiplayerScreen`) keep
     * earlier widgets while Fabric's `beforeInit` replaces per-screen mouse/render events. Detaching the prior instance
     * before re-attaching prevents stale duplicate header buttons from stealing clicks from the live dropdown.
     */
    class AttachmentTracker<S : Any, D : Any> {
        private val attached = WeakHashMap<S, D>()
        private val replacedInInit = Collections.newSetFromMap(WeakHashMap<S, Boolean>())

        /** Detaches any previous dropdown on [screen] before `init` or `resize` runs. */
        fun beforeInit(screen: S, detach: (D) -> Unit): Boolean {
            val previous = attached.remove(screen) ?: return false
            detach(previous)
            replacedInInit.add(screen)
            return true
        }

        /**
         * Finishes an `init` or `resize` pass: detaches any leftover dropdown if `beforeInit` did not run, then
         * attaches a fresh one when [shouldAttach] is true.
         */
        fun afterInit(screen: S, shouldAttach: Boolean, detach: (D) -> Unit, attach: () -> D): AttachOutcome {
            var replaced = replacedInInit.remove(screen)
            attached.remove(screen)?.let {
                detach(it)
                replaced = true
            }
            if (!shouldAttach) return AttachOutcome(attached = false, replaced = replaced)
            attached[screen] = attach()
            return AttachOutcome(attached = true, replaced = replaced)
        }

        /** Closes any open list when [screen] is removed while keeping it tracked if the screen is later reopened. */
        fun onRemove(screen: S, close: (D) -> Unit) {
            attached[screen]?.let(close)
        }

        fun current(screen: S): D? = attached[screen]
    }
}
