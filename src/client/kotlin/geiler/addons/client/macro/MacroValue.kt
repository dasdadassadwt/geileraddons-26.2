package geiler.addons.client.macro

import geiler.addons.client.utility.JavaStringSemantics

/** A typed literal, inventory value, or reference to a local or globally shared macro variable. */
@ConsistentCopyVisibility
data class MacroValue private constructor(
    private val typeValue: Type,
    private val variableReferenceValue: Boolean,
    private val valueValue: String,
    private val scopeValue: Scope,
    private val skyblockItemIdValue: String,
    private val vanillaItemIdValue: String,
) {
    enum class Type { NUMBER, TEXT, BOOLEAN, ITEM_COUNT }

    enum class Scope { NONE, LOCAL, GLOBAL }

    fun type(): Type = typeValue
    fun variableReference(): Boolean = variableReferenceValue
    fun value(): String = valueValue
    fun scope(): Scope = scopeValue
    fun skyblockItemId(): String = skyblockItemIdValue
    fun vanillaItemId(): String = vanillaItemIdValue
    fun resolve(variables: Map<String, Any?>?): Any = resolve(this, variables, null)

    fun resolve(variables: Map<String, Any?>?, globals: MacroVariableStore?): Any =
        resolve(this, variables, globals)

    companion object {
        @JvmStatic
        fun of(
            type: Type?,
            variableReference: Boolean,
            value: String?,
            scope: Scope?,
            skyblockItemId: String?,
            vanillaItemId: String?,
        ): MacroValue = MacroValue(
            normalizeType(type),
            variableReference,
            normalizeValue(value),
            normalizeScope(variableReference, scope),
            cleanItemId(skyblockItemId),
            cleanItemId(vanillaItemId),
        )

        @JvmStatic
        fun of(type: Type?, variableReference: Boolean, value: String?): MacroValue =
            of(type, variableReference, value, if (variableReference) Scope.LOCAL else Scope.NONE, "", "")

        @JvmStatic
        fun of(type: Type?, variableReference: Boolean, value: String?, scope: Scope?): MacroValue =
            of(type, variableReference, value, scope, "", "")

        @JvmStatic
        fun normalizeType(type: MacroValue.Type?): MacroValue.Type = type ?: MacroValue.Type.TEXT

        @JvmStatic
        fun normalizeValue(value: String?): String = value?.substring(0, minOf(256, value.length)) ?: ""

        @JvmStatic
        fun normalizeScope(variableReference: Boolean, scope: MacroValue.Scope?): MacroValue.Scope = when {
            !variableReference -> MacroValue.Scope.NONE
            scope == null || scope == MacroValue.Scope.NONE -> MacroValue.Scope.LOCAL
            else -> scope
        }

        @JvmStatic
        fun cleanItemId(value: String?): String {
            val clean = JavaStringSemantics.stripOrNull(value) ?: return ""
            return clean.substring(0, minOf(128, clean.length))
        }

        @JvmStatic
        fun literal(type: MacroValue.Type?, value: String?): MacroValue = MacroValue.of(type, false, value)

        @JvmStatic
        fun variable(type: MacroValue.Type?, name: String?): MacroValue = MacroValue.of(type, true, name)

        /** References a global variable by stable id, so renaming it cannot break saved blocks. */
        @JvmStatic
        fun globalVariable(type: MacroValue.Type?, id: String?): MacroValue =
            MacroValue.of(type, true, id, MacroValue.Scope.GLOBAL)

        /** A live count of the matching item in the carried player inventory. */
        @JvmStatic
        fun itemCount(skyblockItemId: String?, vanillaItemId: String?): MacroValue =
            MacroValue.of(MacroValue.Type.ITEM_COUNT, false, "", MacroValue.Scope.NONE, skyblockItemId, vanillaItemId)

        @JvmStatic
        fun defaultValue(type: MacroValue.Type?): Any = when (normalizeType(type)) {
            MacroValue.Type.NUMBER -> 0.0
            MacroValue.Type.BOOLEAN -> false
            MacroValue.Type.TEXT -> ""
            MacroValue.Type.ITEM_COUNT -> 0.0
        }

        @JvmStatic
        fun resolve(value: MacroValue, variables: Map<String, Any?>?, globals: MacroVariableStore?): Any {
            var raw = value.value()
            if (value.variableReference()) {
                val found = if (value.scope() == MacroValue.Scope.GLOBAL) globals?.value(raw)
                else variables?.get(raw)
                if (found == null) return defaultValue(value.type())
                raw = found.toString()
        }
        return when (value.type()) {
            MacroValue.Type.NUMBER -> parseNumber(raw)
            MacroValue.Type.BOOLEAN -> raw.toBoolean()
            MacroValue.Type.TEXT -> raw
            // The runtime resolves literal ITEM_COUNT values against the current carried inventory.
            MacroValue.Type.ITEM_COUNT -> if (value.variableReference()) parseNumber(raw) else 0.0
        }
        }

        private fun parseNumber(value: String?): Double {
            return try {
                val parsed = java.lang.Double.parseDouble(JavaStringSemantics.trimOrNull(value) ?: "")
                if (parsed.isFinite()) parsed else 0.0
            } catch (_: NumberFormatException) {
                0.0
        }
        }
    }
}
