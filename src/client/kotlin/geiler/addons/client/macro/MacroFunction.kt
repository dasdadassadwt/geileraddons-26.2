package geiler.addons.client.macro

import geiler.addons.client.utility.JavaStringSemantics
import java.util.HashMap
import java.util.UUID

/** User-authored reusable block stack. Each call receives an isolated variable frame. */
class MacroFunction @JvmOverloads constructor(id: String? = null) {
    private val idValue: String = if (JavaStringSemantics.isBlank(id)) UUID.randomUUID().toString() else id!!
    private var nameValue = "My Block"
    private val parametersValue = ArrayList<Parameter?>()
    private val stepsValue = ArrayList<MacroStep>()
    private var canvasXValue = 0.0f
    private var canvasYValue = 0.0f

    fun id(): String = idValue
    fun name(): String = nameValue

    fun setName(value: String?) {
        val clean = JavaStringSemantics.stripOrNull(value) ?: ""
        nameValue = if (clean.isEmpty()) "My Block" else clean.substring(0, minOf(48, clean.length))
    }

    fun parameters(): MutableList<Parameter?> = parametersValue
    fun steps(): MutableList<MacroStep> = stepsValue

    /** Builds isolated, type-coerced locals for one function invocation. */
    fun bindArguments(arguments: List<MacroValue?>?, callerVariables: Map<String, Any?>?): MutableMap<String, Any?> =
        bindArguments(arguments, callerVariables, null)

    /** Builds function locals while allowing arguments to read the shared global-variable store. */
    fun bindArguments(
        arguments: List<MacroValue?>?,
        callerVariables: Map<String, Any?>?,
        globals: MacroVariableStore?,
    ): MutableMap<String, Any?> {
        val locals = HashMap<String, Any?>()
        for (index in parametersValue.indices) {
            val parameter = parametersValue[index] ?: continue
            val argument = arguments?.getOrNull(index) ?: MacroValue.literal(parameter.type(), parameter.defaultValue())
            val typedArgument = MacroValue.of(parameter.type(), argument.variableReference(), argument.value(), argument.scope())
            locals[parameter.name()] = typedArgument.resolve(callerVariables, globals)
        }
        return locals
    }

    fun canvasX(): Float = canvasXValue
    fun canvasY(): Float = canvasYValue

    fun setCanvasPosition(x: Float, y: Float) {
        canvasXValue = if (x.isFinite()) x.coerceIn(-100_000.0f, 100_000.0f) else 0.0f
        canvasYValue = if (y.isFinite()) y.coerceIn(-100_000.0f, 100_000.0f) else 0.0f
    }

    @ConsistentCopyVisibility
    data class Parameter private constructor(
        private val nameValue: String,
        private val typeValue: MacroValue.Type,
        private val defaultValueValue: String,
        @Suppress("unused") private val normalizedMarker: Unit,
    ) {
        constructor(name: String?, type: MacroValue.Type?, defaultValue: String?) : this(
            normalizeParameterName(name),
            normalizeParameterType(type),
            normalizeParameterDefault(defaultValue),
            Unit,
        )

        fun name(): String = nameValue
        fun type(): MacroValue.Type = typeValue
        fun defaultValue(): String = defaultValueValue

        override fun toString(): String = macroRecordString(
            "Parameter", "name" to name(), "type" to type(), "defaultValue" to defaultValue(),
        )
    }

    companion object {
        const val MAX_FUNCTIONS: Int = 256

        private fun normalizeParameterName(name: String?): String {
            val clean = if (name == null) "value" else JavaStringSemantics.stripOrNull(name)!!
            val bounded = clean.substring(0, minOf(32, clean.length))
            return if (bounded.isEmpty()) "value" else bounded
        }

        private fun normalizeParameterType(type: MacroValue.Type?): MacroValue.Type = type ?: MacroValue.Type.TEXT

        private fun normalizeParameterDefault(value: String?): String =
            value?.substring(0, minOf(128, value.length)) ?: ""
    }
}
