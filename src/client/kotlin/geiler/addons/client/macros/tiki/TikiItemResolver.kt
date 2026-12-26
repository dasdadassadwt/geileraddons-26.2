package geiler.addons.client.macros.tiki

import geiler.addons.client.macros.input.TeleportDetect
import geiler.addons.client.tiki.TikiTargetRules
import geiler.addons.client.utility.SkyblockItems
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.item.ItemStack

/** Resolves hotbar slots (Huntaxe, Pocket Black Hole, AOTV/Etherwarp, safe empty slot) and travel params for [TikiMacro]. */
internal object TikiItemResolver {
    data class ResolvedItems(
        val huntaxeSlot: Int,
        val blackHoleSlot: Int,
        val safeEmptySlot: Int,
        val travel: TikiCurveRunner.TravelParams,
        /** The item the macro needs and did not find, or null. */
        val missing: String? = null,
    )

    /** What one stack is; read once per stack, like [TeleportDetect], since this runs every tick. */
    private class Kind(val axe: Boolean, val blackHole: Boolean, val rightClickAbility: String)

    private val stacks = arrayOfNulls<ItemStack>(9)
    private val kinds = arrayOfNulls<Kind>(9)

    /** A new world brings new stack objects. */
    fun clear() {
        stacks.fill(null)
        kinds.fill(null)
    }

    private fun kindOf(slot: Int, stack: ItemStack): Kind {
        val known = kinds[slot]
        if (known != null && stacks[slot] === stack) return known
        val name = SkyblockItems.realName(stack)
        val id = SkyblockItems.skyBlockId(stack)
        val kind = Kind(
            TikiTargetRules.isHuntaxeItem(name, id), TikiTargetRules.isBlackHoleItem(name, id), SkyblockItems.rightClickAbility(stack),
        )
        stacks[slot] = stack
        kinds[slot] = kind
        return kind
    }

    fun resolve(player: LocalPlayer, cfg: TikiMacro.Settings): ResolvedItems {
        var huntaxe = (cfg.huntaxeSlot() - 1).coerceIn(0, 8)
        var blackHole = (cfg.blackHoleSlot() - 1).coerceIn(0, 8)
        var tpSlot = (cfg.teleportSlot() - 1).coerceIn(0, 8)
        var empty = (cfg.emptySlot() - 1).coerceIn(0, 8)
        var instantReach = cfg.instantReach()
        var etherReach = cfg.etherReach()
        var canInstant = true
        var canEther = true
        fun filled(slot: Int) = !player.inventory.getItem(slot).isEmpty
        var hasAxe = filled(huntaxe)
        var hasBlackHole = filled(blackHole)
        var hasTeleport = filled(tpSlot)

        if (cfg.autoDetectItems()) {
            val foundTp = TeleportDetect.find(player)
            hasTeleport = foundTp != null
            if (foundTp != null) {
                tpSlot = foundTp.slot
                canInstant = foundTp.info.instant
                canEther = foundTp.info.ether
                if (canInstant) instantReach = foundTp.info.instantReach
                if (canEther) etherReach = foundTp.info.etherReach
            }

            var detectedAxe = -1
            var detectedBh = -1
            var detectedEmpty = -1
            var detectedSafeFallback = -1
            for (slot in 0..8) {
                val stack = player.inventory.getItem(slot)
                if (stack.isEmpty) {
                    if (detectedEmpty < 0) detectedEmpty = slot
                    continue
                }
                val kind = kindOf(slot, stack)
                val isAxe = kind.axe
                val isBh = kind.blackHole
                val isTp = foundTp != null && foundTp.slot == slot
                if (isAxe && detectedAxe < 0) detectedAxe = slot
                if (isBh && detectedBh < 0) detectedBh = slot
                if (detectedSafeFallback < 0 && TikiTargetRules.isSafeEmptySlot(false, kind.rightClickAbility, isAxe, isBh, isTp)) {
                    detectedSafeFallback = slot
                }
            }
            hasAxe = detectedAxe >= 0
            hasBlackHole = detectedBh >= 0
            if (detectedAxe >= 0) huntaxe = detectedAxe
            if (detectedBh >= 0) blackHole = detectedBh
            if (detectedEmpty >= 0) empty = detectedEmpty else if (detectedSafeFallback >= 0) empty = detectedSafeFallback
        }

        val travel = TikiCurveRunner.TravelParams(
            teleportSlot = tpSlot,
            instantReach = instantReach,
            etherReach = etherReach,
            canInstant = canInstant,
            canEther = canEther,
            spamGapMinMs = cfg.spamGapMinMs(),
            spamGapMaxMs = cfg.spamGapMaxMs(),
            curveAimToleranceDeg = cfg.curveAimToleranceDeg(),
            etherGapTicks = cfg.etherGapTicks(),
            varyEtherPad = cfg.varyEtherPad(),
            switchMinMs = cfg.fastSwapMinMs(),
            switchMaxMs = cfg.fastSwapMaxMs(),
            blackHoleSlot = blackHole,
            puzzleMode = cfg.rightClickMode(),
        )
        return ResolvedItems(huntaxe, blackHole, empty, travel, TikiGuardRules.missingItem(hasAxe, hasBlackHole, hasTeleport))
    }
}
