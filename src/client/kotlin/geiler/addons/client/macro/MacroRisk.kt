package geiler.addons.client.macro

import geiler.addons.client.module.Risk

/**
 * Grades a macro for the warning triangle. Red: it aims for you (look at a mob or block, set the view, etherwarp).
 * Yellow: one run can do two or more real actions; actions in different branches of an if / switch / pick-one split
 * never run together, so they do not add up.
 */
object MacroRisk {
    private const val CAP = 2

    @JvmStatic
    fun of(macro: MacroDefinition): Risk {
        var actions = 0
        var aims = false
        for (script in macro.scripts()) {
            actions = maxOf(actions, runActions(script.steps()))
            if (aimsAnywhere(script.steps())) aims = true
        }
        return if (aims) Risk.RED else if (actions >= CAP) Risk.YELLOW else Risk.NONE
    }

    /** The highest risk among [macros] that are switched on. */
    @JvmStatic
    fun highest(macros: Iterable<MacroDefinition>): Risk =
        macros.filter { it.enabled() }.map(::of).maxByOrNull { it.ordinal } ?: Risk.NONE

    /** Actions on the longest single run through [steps], counted up to [CAP]. */
    @JvmStatic
    fun runActions(steps: List<MacroStep?>): Int {
        var total = 0
        for (step in steps) {
            total = minOf(CAP, total + stepActions(step))
            if (total >= CAP) break
        }
        return total
    }

    private var cachedFor: MacroDefinition? = null
    private var cachedRisk = Risk.NONE
    private var cachedAt = 0L

    /** [of] for the editor, which asks every frame: the grade is kept for a second. */
    @JvmStatic
    fun cached(macro: MacroDefinition): Risk {
        val now = System.currentTimeMillis()
        if (cachedFor !== macro || now - cachedAt > 1000L) {
            cachedFor = macro
            cachedRisk = of(macro)
            cachedAt = now
        }
        return cachedRisk
    }

    /** The triangle on one block: red for aiming blocks; yellow on action blocks when [macro] as a whole is yellow. */
    @JvmStatic
    fun node(step: MacroStep, macro: Risk): Risk = when {
        step is MacroStep.LookAtMob || step is MacroStep.LookAtBlock || step is MacroStep.Etherwarp || step is MacroStep.SetView -> Risk.RED
        macro != Risk.NONE && isAction(step) -> Risk.YELLOW
        else -> Risk.NONE
    }

    private fun stepActions(step: MacroStep?): Int = when (step) {
        null -> 0
        is MacroStep.IfElse -> maxOf(runActions(step.thenSteps()), runActions(step.elseSteps()))
        is MacroStep.Switch -> maxOf(step.cases().maxOfOrNull { runActions(it.steps()) } ?: 0, runActions(step.defaultSteps()))
        is MacroStep.RandomSplit -> {
            val branches = step.branches().map { runActions(it.steps()) }
            if (step.mode() == MacroStep.RandomSplit.Mode.SHUFFLE_ALL || step.mode() == MacroStep.RandomSplit.Mode.PARALLEL) {
                minOf(CAP, branches.sum())
            } else branches.maxOrNull() ?: 0
        }
        is MacroStep.Repeat -> loop(runActions(step.steps()), step.forever() || step.mode() != MacroStep.Repeat.Mode.COUNT || step.count() > 1)
        is MacroStep.RepeatUntil -> loop(runActions(step.steps()), true)
        else -> if (isAction(step)) 1 else 0
    }

    private fun loop(body: Int, repeats: Boolean): Int = if (repeats && body > 0) CAP else body

    private fun aimsAnywhere(steps: List<MacroStep?>): Boolean {
        var found = false
        MacroTreeRules.walk(steps) { if (it is MacroStep.LookAtMob || it is MacroStep.LookAtBlock || it is MacroStep.Etherwarp || it is MacroStep.SetView) found = true }
        return found
    }

    /** Blocks that press, click, type, move the view or call other macro code; waits, logs and variables do not count. */
    private fun isAction(step: MacroStep): Boolean = when (step) {
        is MacroStep.Command, is MacroStep.Chat, is MacroStep.Key, is MacroStep.MouseButton, is MacroStep.InventoryClick,
        is MacroStep.Scroll, is MacroStep.SelectHotbarSlot, is MacroStep.CloseScreen, is MacroStep.SetView, is MacroStep.Etherwarp,
        is MacroStep.TypeText, is MacroStep.HotbarItem, is MacroStep.LookAtMob, is MacroStep.LookAtBlock, is MacroStep.WorldSwitch,
        is MacroStep.FunctionCall, is MacroStep.MacroCall -> true
        else -> false
    }
}
