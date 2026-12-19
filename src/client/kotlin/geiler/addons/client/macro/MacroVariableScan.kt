package geiler.addons.client.macro

/**
 * Finds which local variable names a stack writes and which a block reads, so the editor can warn about a read that
 * nothing ever sets. Pure; order is not tracked, only whether some block in the same stack writes the name.
 */
object MacroVariableScan {
    private val TEMPLATE = Regex("\\$\\{([^}]+)}")

    /** Local names used as `${name}` in [text]; `${global:...}` references are not local. */
    @JvmStatic
    fun templateNames(text: String?): List<String> {
        if (text.isNullOrEmpty()) return emptyList()
        val names = ArrayList<String>()
        for (match in TEMPLATE.findAll(text)) {
            val name = match.groupValues[1].trim()
            if (name.isNotEmpty() && !name.startsWith("global:", ignoreCase = true) && name !in names) names.add(name)
        }
        return names
    }

    /** Every local name some block in [steps] (and below) writes, plus [parameters] the stack was given. */
    @JvmStatic
    fun writtenLocals(steps: List<MacroStep?>?, parameters: Collection<String>): Set<String> {
        val written = LinkedHashSet<String>(parameters)
        MacroTreeRules.walk(steps) { step ->
            when (step) {
                is MacroStep.UpdateVariable -> if (!step.targetsGlobal()) written.add(step.name())
                is MacroStep.ReadValue -> if (!step.targetsGlobal()) written.add(step.name())
                is MacroStep.LookAtMob -> if (step.storeName().isNotEmpty()) written.add(step.storeName())
                is MacroStep.RandomSplit -> if (step.storeIndex().isNotEmpty()) written.add(step.storeIndex())
                else -> Unit
            }
        }
        return written
    }

    /** Local names this one block reads (its own fields and its own condition, not its children). */
    @JvmStatic
    fun referencedLocals(step: MacroStep?): List<String> {
        val names = ArrayList<String>()
        fun add(text: String?) { for (name in templateNames(text)) if (name !in names) names.add(name) }
        fun addCondition(condition: MacroCondition?) {
            when (condition) {
                is MacroCondition.Variable -> if (!condition.comparesGlobal() && condition.name() !in names) names.add(condition.name())
                is MacroCondition.All -> condition.children().forEach { addCondition(it) }
                is MacroCondition.Any -> condition.children().forEach { addCondition(it) }
                is MacroCondition.Not -> addCondition(condition.child())
                else -> Unit
            }
        }
        when (step) {
            is MacroStep.Chat -> add(step.message())
            is MacroStep.Command -> add(step.command())
            is MacroStep.Title -> add(step.text())
            is MacroStep.Log -> add(step.text())
            is MacroStep.Sound -> add(step.soundId())
            is MacroStep.HotbarItem -> add(step.name())
            is MacroStep.TypeText -> add(step.text())
            is MacroStep.InventoryClick -> add(step.name())
            is MacroStep.Switch -> if (!step.targetsGlobal() && step.name() !in names) names.add(step.name())
            is MacroStep.IfElse -> addCondition(step.condition())
            is MacroStep.WaitUntil -> addCondition(step.condition())
            is MacroStep.RepeatUntil -> addCondition(step.condition())
            is MacroStep.MacroCall -> addCondition(step.condition())
            is MacroStep.Wait -> if (step.mode() == MacroStep.Wait.Mode.CONDITION) addCondition(step.condition())
            is MacroStep.Repeat -> if (step.mode() == MacroStep.Repeat.Mode.UNTIL) addCondition(step.condition())
            else -> Unit
        }
        return names
    }

    /** The names [step] reads that no block of the same stack writes. */
    @JvmStatic
    fun unsetLocals(step: MacroStep?, written: Set<String>): List<String> =
        referencedLocals(step).filter { it !in written }
}
