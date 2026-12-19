package geiler.addons.client.macro

import com.mojang.blaze3d.platform.InputConstants
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.macro.MacroRunner.Run
import geiler.addons.client.macro.MacroRunner.WorldTriggerState
import geiler.addons.client.module.impl.MacrosModule
import geiler.addons.client.render.EspRenderer
import geiler.addons.client.render.WorldRenderBuffer
import geiler.addons.client.utility.JavaStringSemantics
import java.util.HashSet
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.KeyMapping
import net.minecraft.client.Minecraft
import net.minecraft.world.phys.Vec3

internal fun MacroRunner.start(macro: MacroDefinition?) {
    if (macro == null) return
    for (script in macro.scripts()) if (script.trigger() == MacroScript.Trigger.KEY_PRESS && script === macro.primaryKeyScript()) {
        start(macro, script)
        return
    }
}

internal fun MacroRunner.start(macro: MacroDefinition?, script: MacroScript?): Boolean {
    if (macro == null || !macro.enabled() || script == null) return false
    if (script.steps().isEmpty()) {
        message(Minecraft.getInstance(), "Macro '" + macro.name() + "' has no blocks in this event stack.")
        return false
    }
    if (!MacroRuntimeRules.canStart(isScriptRunning(script.id()), activeRuns.size, MAX_ACTIVE_RUNS)) {
        if (activeRuns.size >= MAX_ACTIVE_RUNS) {
            message(Minecraft.getInstance(), "Macro runner is at its 64-stack safety limit; this trigger was ignored.")
        }
        return false
    }
    finishedScripts.remove(script.id())
    activeRuns.add(Run(macro, script))
    log(macro, "START trigger=" + script.trigger() + " activeRuns=" + activeRuns.size)
    return true
}

/** Runs a stack as a dry run: blocks that touch the game are reported in chat instead; [stepMode] pauses before each. */
internal fun MacroRunner.startDry(macro: MacroDefinition?, script: MacroScript?, stepMode: Boolean): Boolean {
    if (macro == null || script == null || script.steps().isEmpty()) return false
    if (isScriptRunning(script.id()) || activeRuns.size >= MAX_ACTIVE_RUNS) return false
    val run = Run(macro, script)
    run.dryRun = true
    run.stepMode = stepMode
    finishedScripts.remove(script.id())
    activeRuns.add(run)
    message(Minecraft.getInstance(), "[dry run] '" + macro.name() + "' started" +
        if (stepMode) " · press Step Dry Run in the Macros settings for each block" else " · nothing will be sent or clicked")
    log(macro, "START dry stepMode=$stepMode")
    return true
}

internal fun MacroRunner.finishRun(run: Run?, reason: String?, completed: Boolean) {
    if (run == null || !activeRuns.remove(run)) return
    run.releaseAllInputs()
    // Parallel branches belong to the stack that started them; stopping it stops them, finishing it does not.
    if (!completed) for (child in java.util.List.copyOf(activeRuns)) if (child.parentRun === run) finishRun(child, "parent run ended", false)
    if (completed) finishedScripts[run.script.id()] = System.nanoTime()
    if (run.script.trigger() == MacroScript.Trigger.WORLD_REGION) {
        worldTriggerStates[run.script.id()]?.lastCompletedNanos = System.nanoTime()
    }
    val durationMillis = maxOf(0L, System.nanoTime() - run.startedNanos) / 1_000_000L
    log(run.macro, (if (completed) "COMPLETE" else "STOP") + " durationMs=" + durationMillis +
        (if (JavaStringSemantics.isBlank(reason)) "" else " reason=" + reason))
}

internal fun MacroRunner.acquireHeldKey(owner: Run?, key: InputConstants.Key?) {
    if (owner == null || key == null || key == InputConstants.UNKNOWN) return
    val owners = heldKeyOwners.getOrPut(key.value) { HashSet() }
    if (owners.add(owner)) setKeyDown(key, true)
}

internal fun MacroRunner.releaseHeldKey(owner: Run?, key: InputConstants.Key?) {
    if (owner == null || key == null) return
    val owners = heldKeyOwners[key.value] ?: return
    owners.remove(owner)
    if (owners.isEmpty()) {
        heldKeyOwners.remove(key.value)
        setKeyDown(key, false)
    }
}

internal fun MacroRunner.setKeyDown(key: InputConstants.Key, down: Boolean) {
    val previous = applyingSyntheticInput
    applyingSyntheticInput = true
    try { KeyMapping.set(key, down) } finally { applyingSyntheticInput = previous }
}

internal fun MacroRunner.clickSyntheticKey(key: InputConstants.Key) {
    val previous = applyingSyntheticInput
    applyingSyntheticInput = true
    try { KeyMapping.click(key) } finally { applyingSyntheticInput = previous }
}

internal fun MacroRunner.clearPhysicalGameInputs() {
    val minecraft = Minecraft.getInstance()
    if (minecraft.gui.screen() != null) return
    val names = arrayOf(
        "key.forward", "key.back", "key.left", "key.right", "key.jump", "key.sneak", "key.sprint",
        "key.attack", "key.use", "key.pickItem", "key.hotbar.1", "key.hotbar.2", "key.hotbar.3",
        "key.hotbar.4", "key.hotbar.5", "key.hotbar.6", "key.hotbar.7", "key.hotbar.8", "key.hotbar.9",
    )
    for (name in names) KeyMapping.get(name)?.setDown(false)
}

internal fun MacroRunner.tickWorldTriggers(minecraft: Minecraft?) {
    if (!MacrosModule.INSTANCE.isActive() || minecraft == null || minecraft.level == null || minecraft.player == null) {
        if (triggerLevel != null) {
            triggerLevel = null
            triggerWorldKey = ""
            worldTriggerStates.clear()
        }
        return
    }
    val level = minecraft.level ?: return
    val player = minecraft.player ?: return
    val worldKey = currentWorldKey(minecraft)
    if (triggerLevel !== level || triggerWorldKey != worldKey) {
        triggerLevel = level
        triggerWorldKey = worldKey
        worldTriggerStates.clear()
    }
    if (minecraft.gui.screen() != null) return
    val now = System.nanoTime()
    val island = HypixelModApi.currentIsland()
    for (macro in MacrosModule.INSTANCE.macros()) {
        if (!macro.enabled() || !macro.allowsIsland(island)) continue
        for (script in macro.scripts()) {
            if (script.trigger() != MacroScript.Trigger.WORLD_REGION) continue
            val region = script.worldRegion()
            val state = worldTriggerStates.getOrPut(script.id()) { WorldTriggerState() }
            val inside = region.contains(worldKey, player.x, player.y, player.z)
            if (!inside) {
                state.inside = false
                continue
            }
            val entered = !state.inside
            state.inside = true
            val shouldStart = MacroRuntimeRules.shouldStartWorldRun(true, entered, isScriptRunning(script.id()),
                region.oncePerWorld(), state.firedThisWorld, state.lastCompletedNanos, now,
                region.repeatDelayMillis() * 1_000_000L)
            if (shouldStart && start(macro, script) && region.oncePerWorld()) state.firedThisWorld = true
        }
    }
}

internal fun MacroRunner.currentWorldKey(minecraft: Minecraft?): String {
    if (minecraft == null) return ""
    val level = minecraft.level ?: return ""
    val owner = when {
        minecraft.currentServer != null -> minecraft.currentServer!!.ip
        minecraft.singleplayerServer != null -> "singleplayer:" + minecraft.singleplayerServer!!.worldData.levelName
        else -> "singleplayer"
    }
    return owner + "|" + level.dimension().identifier()
}

internal fun MacroRunner.renderWorldRegion(context: LevelRenderContext, camera: Vec3, region: MacroWorldRegion) {
    if (region.fillOpacity() > 0) {
        val innerRadius = if (region.shape() == MacroWorldRegion.Shape.RING) region.innerSize() else 0.0
        EspRenderer.renderFlatArea(context.poseStack(), WorldRenderBuffer.current(),
            region.x() - camera.x, region.y() + 0.008 - camera.y, region.z() - camera.z,
            region.size(), innerRadius, region.shape() == MacroWorldRegion.Shape.SQUARE,
            MacroRuntimeRules.colorWithOpacity(region.color(), region.fillOpacity()), true)
    }
    val y = region.y() + 0.015
    val half = region.size()
    if (region.shape() == MacroWorldRegion.Shape.SQUARE) {
        val x0 = region.x() - half
        val x1 = region.x() + half
        val z0 = region.z() - half
        val z1 = region.z() + half
        worldLine(context, camera, x0, y, z0, x1, y, z0, region)
        worldLine(context, camera, x1, y, z0, x1, y, z1, region)
        worldLine(context, camera, x1, y, z1, x0, y, z1, region)
        worldLine(context, camera, x0, y, z1, x0, y, z0, region)
        return
    }
    drawCircle(context, camera, region, half)
    if (region.shape() == MacroWorldRegion.Shape.RING) drawCircle(context, camera, region, region.innerSize())
}

internal fun MacroRunner.drawCircle(context: LevelRenderContext, camera: Vec3, region: MacroWorldRegion, radius: Double) {
    if (radius <= 0) return
    val segments = 64
    for (index in 0 until segments) {
        val a = Math.PI * 2 * index / segments
        val b = Math.PI * 2 * (index + 1) / segments
        worldLine(context, camera, region.x() + Math.cos(a) * radius, region.y() + 0.015,
            region.z() + Math.sin(a) * radius, region.x() + Math.cos(b) * radius,
            region.y() + 0.015, region.z() + Math.sin(b) * radius, region)
    }
}

internal fun MacroRunner.worldLine(context: LevelRenderContext, camera: Vec3, x0: Double, y0: Double, z0: Double,
    x1: Double, y1: Double, z1: Double, region: MacroWorldRegion) {
    EspRenderer.renderLine(context.poseStack(), WorldRenderBuffer.current(), x0 - camera.x, y0 - camera.y,
        z0 - camera.z, x1 - camera.x, y1 - camera.y, z1 - camera.z, region.color(), region.lineWidth(), true)
}
