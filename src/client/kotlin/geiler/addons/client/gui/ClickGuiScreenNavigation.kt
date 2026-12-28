package geiler.addons.client.gui

import geiler.addons.client.config.ClickGuiState
import geiler.addons.client.config.ModConfig
import geiler.addons.client.gui.ClickGuiScreen.Companion.elapsedMillis
import geiler.addons.client.gui.ClickGuiScreen.Companion.lerp
import geiler.addons.client.gui.ClickGuiScreen.NavigationRequest
import geiler.addons.client.gui.ClickGuiScreen.SettingsLayoutTransition
import geiler.addons.client.gui.ClickGuiScreen.TogglePulse
import geiler.addons.client.gui.ClickGuiScreen.ViewState
import geiler.addons.client.module.ColorSetting
import geiler.addons.client.module.Module
import geiler.addons.client.module.impl.VisualModule
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.sounds.SoundEvents

internal fun ClickGuiScreen.persistView() {
    ClickGuiState.setCategory(selectedCategory)
    ClickGuiState.setOpenModule(openSettingsModule)
    ClickGuiState.setExpandedColor(expandedColorSetting)
    ClickGuiState.setSettingsScroll(settingsScroll)
    ClickGuiState.setCategoryScroll(categoryScroll)
    if (searchQuery.isBlank()) ClickGuiState.setGridScroll(selectedCategory, gridScroll)
    ModConfig.markDirty()
}

internal fun ClickGuiScreen.motion(): ClickGuiMotion = ClickGuiMotion.fromSetting(VisualModule.INSTANCE.clickGuiMotion().value())

/** Advances render-only animation state without putting any of it into the saved GUI state. */
internal fun ClickGuiScreen.updateAnimationState(now: Long, motion: ClickGuiMotion) {
    if (motion == ClickGuiMotion.NONE) {
        while (navigationQueue.isNotEmpty()) applyView(navigationQueue.removeFirst().view)
        transitionFrom = null
        transitionTo = null
    } else if (transitionFrom != null) {
        val elapsed = elapsedMillis(transitionStartedNanos, now)
        if (elapsed >= motion.transitionMillis()) {
            transitionFrom = null
            transitionTo = null
            if (navigationQueue.isNotEmpty()) {
                val next = navigationQueue.removeFirst()
                startNavigation(next.view, next.direction, now, motion)
            }
        }
    }

    val frameMillis = minOf(50L, elapsedMillis(lastFrameNanos, now))
    lastFrameNanos = now
    if (motion == ClickGuiMotion.NONE) {
        gridScrollVisual = gridScroll.toDouble()
        settingsScrollVisual = settingsScroll.toDouble()
    } else {
        gridScrollVisual = motion.settleScrollVisual(gridScrollVisual, gridScroll.toDouble(), frameMillis)
        settingsScrollVisual = motion.settleScrollVisual(settingsScrollVisual, settingsScroll.toDouble(), frameMillis)
    }
    if ((expansionFrom != null || expansionTo != null) &&
        (motion == ClickGuiMotion.NONE || elapsedMillis(expansionStartedNanos, now) >= motion.transitionMillis())
    ) {
        expansionFrom = null
        expansionTo = null
    }
    val layoutTransition = settingsLayoutTransition
    if (layoutTransition != null &&
        (motion == ClickGuiMotion.NONE || elapsedMillis(layoutTransition.startedNanos, now) >= motion.transitionMillis())
    ) settingsLayoutTransition = null
}

internal fun ClickGuiScreen.lifecycleProgress(now: Long, motion: ClickGuiMotion): Float {
    if (motion == ClickGuiMotion.NONE) return 1.0f
    val elapsed = elapsedMillis(lifecycleStartedNanos, now)
    return if (closing) motion.closeProgress(elapsed) else motion.ease(elapsed.toFloat() / motion.lifecycleMillis())
}

internal fun ClickGuiScreen.transitionProgress(now: Long, motion: ClickGuiMotion): Float {
    if (motion == ClickGuiMotion.NONE || transitionFrom == null) return 1.0f
    return motion.ease(elapsedMillis(transitionStartedNanos, now).toFloat() / motion.transitionMillis())
}

internal fun ClickGuiScreen.currentView() = ViewState(selectedCategory, openSettingsModule, gridScroll, settingsScroll, expandedColorSetting)

internal fun ClickGuiScreen.applyView(view: ViewState) {
    if (view.module !== openSettingsModule) {
        // The search box filters whatever is on screen: the module grid, or the open module's settings.
        // Each keeps its own text, so opening a module from search results starts a fresh settings search
        // and going back restores the results.
        if (view.module == null) {
            searchQuery = stashedGridQuery
            stashedGridQuery = ""
        } else {
            if (openSettingsModule == null) stashedGridQuery = searchQuery
            searchQuery = ""
        }
        searchCursor = searchQuery.length
        searchAnchor = -1
    }
    selectedCategory = view.category
    if (ClickGuiState.moduleFilter(view.category) != view.filterId) {
        // Tiles and each subcategory share one scroll slot, so it restarts with the page.
        ClickGuiState.setModuleFilter(view.category, view.filterId)
        ClickGuiState.setGridScroll(view.category, view.gridScroll)
        gridScrollVisual = view.gridScroll.toDouble()
    }
    openSettingsModule = view.module
    gridScroll = view.gridScroll
    settingsScroll = view.settingsScroll
    expandedColorSetting = view.expandedColor
}

internal fun ClickGuiScreen.requestNavigation(target: ViewState, direction: Int) {
    val motion = motion()
    if (currentView() == target) return
    if (transitionFrom != null) {
        if (navigationQueue.isEmpty() || navigationQueue.peekLast().view != target) {
            navigationQueue.addLast(NavigationRequest(target, direction))
        }
        return
    }
    if (currentView() == target) return
    startNavigation(target, direction, System.nanoTime(), motion)
}

internal fun ClickGuiScreen.startNavigation(target: ViewState, direction: Int, now: Long, motion: ClickGuiMotion) {
    val from = currentView()
    if (searchQuery.isBlank()) ClickGuiState.setGridScroll(from.category, from.gridScroll)
    applyView(target)
    viewEnteredNanos = now
    if (from.module !== target.module) {
        expansionFrom = null
        expansionTo = null
    }
    if (!motion.animated()) {
        transitionFrom = null
        transitionTo = null
        return
    }
    transitionFrom = from
    transitionTo = target
    transitionDirection = if (direction == 0) 1 else direction
    transitionStartedNanos = now
}

internal fun ClickGuiScreen.beginClose(next: Screen?) {
    if (closing) return
    pendingScreen = next
    navigationQueue.clear()
    transitionFrom = null
    transitionTo = null
    val motion = motion()
    if (!motion.animated()) {
        mc.gui.setScreen(next)
        return
    }
    closing = true
    lifecycleStartedNanos = System.nanoTime()
}

internal fun ClickGuiScreen.markInteraction(target: Any?) {
    lastInteraction = target
    lastInteractionNanos = System.nanoTime()
}

internal fun ClickGuiScreen.playClick() {
    mc.soundManager.play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f))
}

internal fun ClickGuiScreen.interactionPulse(target: Any?, now: Long, motion: ClickGuiMotion): Float {
    if (target == null || target !== lastInteraction || motion == ClickGuiMotion.NONE) return 0.0f
    return 1.0f - motion.ease(elapsedMillis(lastInteractionNanos, now).toFloat() / 180.0f)
}

internal fun ClickGuiScreen.animateToggle(target: Any, from: Boolean, to: Boolean) {
    if (from == to) {
        togglePulses.remove(target)
        return
    }
    togglePulses[target] = TogglePulse(from, to, System.nanoTime())
}

/** Knob edge positions (0 = off, 1 = on) as [lead, trail]; they differ only while a toggle settles. */
internal fun ClickGuiScreen.toggleEdges(target: Any, on: Boolean, now: Long, motion: ClickGuiMotion): FloatArray {
    val end = if (on) 1.0f else 0.0f
    val pulse = togglePulses[target] ?: return floatArrayOf(end, end)
    val elapsed = elapsedMillis(pulse.startedNanos, now)
    if (elapsed >= motion.liquidMillis()) {
        togglePulses.remove(target)
        return floatArrayOf(end, end)
    }
    val from = if (pulse.from) 1.0f else 0.0f
    val to = if (pulse.to) 1.0f else 0.0f
    return floatArrayOf(lerp(from, to, motion.liquidLead(elapsed)), lerp(from, to, motion.liquidTrail(elapsed)))
}

internal fun ClickGuiScreen.setExpandedColor(target: ColorSetting?) {
    val from = expandedColorSetting
    expandedColorSetting = target
    invalidateSettingsLayout()
    if (from === target || motion() == ClickGuiMotion.NONE) {
        expansionFrom = null
        expansionTo = null
        return
    }
    expansionFrom = from
    expansionTo = target
    expansionStartedNanos = System.nanoTime()
}

internal fun ClickGuiScreen.startSettingsLayoutTransition(module: Module, from: List<Row>, to: List<Row>) {
    if (motion() == ClickGuiMotion.NONE || from == to) {
        settingsLayoutTransition = null
        return
    }
    settingsLayoutTransition = SettingsLayoutTransition.create(module, from, to, System.nanoTime())
}

internal fun ClickGuiScreen.settingsLayoutProgress(now: Long, motion: ClickGuiMotion): Float {
    val transition = settingsLayoutTransition ?: return 1.0f
    if (motion == ClickGuiMotion.NONE) return 1.0f
    return motion.ease(elapsedMillis(transition.startedNanos, now).toFloat() / motion.transitionMillis())
}

internal fun ClickGuiScreen.expansionProgress(now: Long, motion: ClickGuiMotion): Float {
    if (expansionFrom == null && expansionTo == null) return 1.0f
    if (motion == ClickGuiMotion.NONE) return 1.0f
    return motion.ease(elapsedMillis(expansionStartedNanos, now).toFloat() / motion.transitionMillis())
}

/** During collapse the old geometry remains briefly so the picker can reveal away cleanly. */
internal fun ClickGuiScreen.renderedExpandedColor(now: Long, motion: ClickGuiMotion): ColorSetting? {
    if (expansionTo == null && expansionFrom != null && expansionProgress(now, motion) < 1.0f) return expansionFrom
    return expandedColorSetting
}

internal fun ClickGuiScreen.pickerReveal(setting: ColorSetting, now: Long, motion: ClickGuiMotion): Float {
    if (expansionFrom == null && expansionTo == null) return if (setting === expandedColorSetting) 1.0f else 0.0f
    val progress = expansionProgress(now, motion)
    if (setting === expansionTo) return progress
    if (setting === expansionFrom && expansionTo == null) return 1.0f - progress
    return if (setting === expandedColorSetting) 1.0f else 0.0f
}

// ---- layout -------------------------------------------------------------------------
