package geiler.addons.client.macro

import geiler.addons.client.utility.JavaStringSemantics
import java.util.Locale

/** Immutable condition tree used by If/Else and Wait-Until steps. */
sealed interface MacroCondition {
    data class Always(private val expectedValue: Boolean) : MacroCondition {
        fun expected(): Boolean = expectedValue

        override fun toString(): String = macroRecordString("Always", "expected" to expected())
    }

    data class Screen(
        private val titleValue: String?,
        private val mustBeOpenValue: Boolean,
        private val containsValue: Boolean,
    ) : MacroCondition {
        fun title(): String? = titleValue
        fun mustBeOpen(): Boolean = mustBeOpenValue
        fun contains(): Boolean = containsValue

        override fun toString(): String = macroRecordString(
            "Screen", "title" to title(), "mustBeOpen" to mustBeOpen(), "contains" to contains(),
        )
    }

    data class Slot @JvmOverloads constructor(
        private val slotIdValue: Int,
        private val mustExistValue: Boolean,
        private val requireItemValue: Boolean = false,
    ) : MacroCondition {
        fun slotId(): Int = slotIdValue
        fun mustExist(): Boolean = mustExistValue
        /** When true the slot must also hold an item, so a menu that is still loading reads as "not there yet". */
        fun requireItem(): Boolean = requireItemValue

        override fun toString(): String = macroRecordString("Slot", "slotId" to slotId(), "mustExist" to mustExist())
    }

    enum class ItemScope {
        CONTAINER,
        PLAYER_INVENTORY,
        CONTAINER_AND_PLAYER;

        fun serializedName(): String = itemScopeSerializedName(this)

        fun includesPlayerSlot(playerSlot: Boolean): Boolean =
            includesPlayerSlot(this, playerSlot)

        companion object {
            @JvmStatic
            fun fromSerialized(value: String?, fallback: ItemScope?): ItemScope? =
                itemScopeFromSerialized(value, fallback)

            @JvmStatic
            fun fromLegacy(includePlayerInventory: Boolean): ItemScope =
                itemScopeFromLegacy(includePlayerInventory)
        }
    }

    @ConsistentCopyVisibility
    data class Item private constructor(
        private val nameValue: String?,
        private val mustExistValue: Boolean,
        private val containsValue: Boolean,
        private val scopeValue: ItemScope,
        @Suppress("unused") private val normalizedMarker: Unit,
    ) : MacroCondition {
        constructor(name: String?, mustExist: Boolean, contains: Boolean, scope: ItemScope?) : this(
            name, mustExist, contains, itemScope(scope), Unit,
        )

        /** Keeps source callers using the former boolean option compatible. */
        constructor(name: String?, mustExist: Boolean, contains: Boolean, includePlayerInventory: Boolean) : this(
            name, mustExist, contains, itemScopeFromLegacy(includePlayerInventory), Unit,
        )

        fun name(): String? = nameValue
        fun mustExist(): Boolean = mustExistValue
        fun contains(): Boolean = containsValue
        fun scope(): ItemScope = scopeValue
        fun matches(found: Boolean): Boolean = itemMatches(mustExist(), found)

        override fun toString(): String = macroRecordString(
            "Item", "name" to name(), "mustExist" to mustExist(), "contains" to contains(), "scope" to scope(),
        )
    }

    /** Compares a live count from carried inventory slots against a numeric threshold. */
    @ConsistentCopyVisibility
    data class InventoryCount private constructor(
        private val skyBlockItemIdValue: String,
        private val vanillaItemIdValue: String,
        private val operatorValue: Variable.Operator,
        private val thresholdValue: Int,
        @Suppress("unused") private val normalizedMarker: Unit,
    ) : MacroCondition {
        constructor(
            skyBlockItemId: String?,
            vanillaItemId: String?,
            operator: Variable.Operator?,
            threshold: Int,
        ) : this(
            cleanId(skyBlockItemId),
            cleanId(vanillaItemId),
            inventoryOperator(operator),
            inventoryThreshold(threshold),
            Unit,
        )

        fun skyBlockItemId(): String = skyBlockItemIdValue
        fun vanillaItemId(): String = vanillaItemIdValue
        fun operator(): Variable.Operator = operatorValue
        fun threshold(): Int = thresholdValue

        override fun toString(): String = macroRecordString(
            "InventoryCount", "skyBlockItemId" to skyBlockItemId(), "vanillaItemId" to vanillaItemId(),
            "operator" to operator(), "threshold" to threshold(),
        )
    }

    data class Chat(private val textValue: String?, private val containsValue: Boolean) : MacroCondition {
        fun text(): String? = textValue
        fun contains(): Boolean = containsValue

        override fun toString(): String = macroRecordString("Chat", "text" to text(), "contains" to contains())
    }

    data class World(private val mustBeInWorldValue: Boolean) : MacroCondition {
        fun mustBeInWorld(): Boolean = mustBeInWorldValue

        override fun toString(): String = macroRecordString("World", "mustBeInWorld" to mustBeInWorld())
    }

    @ConsistentCopyVisibility
    data class Variable private constructor(
        private val nameValue: String,
        private val operatorValue: Operator,
        private val valueValue: MacroValue,
        private val globalVariableIdValue: String?,
        @Suppress("unused") private val normalizedMarker: Unit,
    ) : MacroCondition {
        enum class Operator { EQUALS, NOT_EQUALS, GREATER_THAN, GREATER_OR_EQUAL, LESS_THAN, LESS_OR_EQUAL, CONTAINS, STARTS_WITH }

        constructor(name: String?, operator: Operator?, value: MacroValue?) : this(name, operator, value, null)

        constructor(name: String?, operator: Operator?, value: MacroValue?, globalVariableId: String?) : this(
            variableName(name),
            variableOperator(operator),
            variableValue(value),
            globalVariableId(globalVariableId),
            Unit,
        )

        fun name(): String = nameValue
        fun operator(): Operator = operatorValue
        fun value(): MacroValue = valueValue
        fun globalVariableId(): String? = globalVariableIdValue
        fun comparesGlobal(): Boolean = comparesGlobal(globalVariableId())

        override fun toString(): String = macroRecordString(
            "Variable", "name" to name(), "operator" to operator(), "value" to value(),
            "globalVariableId" to globalVariableId(),
        )
    }

    @ConsistentCopyVisibility
    data class Hypixel private constructor(
        private val fieldValue: Field,
        private val operatorValue: Operator,
        private val expectedValue: String,
        private val argumentValue: String,
        private val plotIdValue: Int,
        @Suppress("unused") private val normalizedMarker: Unit,
    ) : MacroCondition {
        enum class Field {
            ISLAND, DUNGEON_FLOOR, PARTY_MEMBER, PARTY_HAS_MEMBER, PARTY_SIZE, PARTY_LEADER,
            GARDEN_PEST_STATUS, GARDEN_PEST_COUNT,
        }

        enum class Operator { EQUALS, NOT_EQUALS, CONTAINS, GREATER_THAN, GREATER_OR_EQUAL, LESS_THAN, LESS_OR_EQUAL }

        constructor(field: Field?, operator: Operator?, expected: String?) : this(field, operator, expected, "", -1)

        constructor(field: Field?, operator: Operator?, expected: String?, argument: String?, plotId: Int) : this(
            hypixelField(field),
            hypixelOperator(operator),
            hypixelExpected(expected),
            hypixelArgument(argument),
            hypixelPlotId(plotId),
            Unit,
        )

        fun field(): Field = fieldValue
        fun operator(): Operator = operatorValue
        fun expected(): String = expectedValue
        fun argument(): String = argumentValue
        fun plotId(): Int = plotIdValue

        override fun toString(): String = macroRecordString(
            "Hypixel", "field" to field(), "operator" to operator(), "expected" to expected(),
            "argument" to argument(), "plotId" to plotId(),
        )
    }

    /**
     * Facts about the local player: where the view points, which block the player is in, and which block is where.
     * [argument] is the angle tolerance (YAW, PITCH) or the `x y z` position (BLOCK_AT).
     */
    @ConsistentCopyVisibility
    data class Player private constructor(
        private val fieldValue: Field,
        private val operatorValue: Hypixel.Operator,
        private val expectedValue: String,
        private val argumentValue: String,
        @Suppress("unused") private val normalizedMarker: Unit,
    ) : MacroCondition {
        enum class Field { YAW, PITCH, X, Y, Z, STANDING_BLOCK, BLOCK_AT }

        constructor(field: Field?, operator: Hypixel.Operator?, expected: String?, argument: String?) : this(
            field ?: Field.YAW,
            operator ?: Hypixel.Operator.EQUALS,
            hypixelExpected(expected),
            playerArgument(argument),
            Unit,
        )

        fun field(): Field = fieldValue
        fun operator(): Hypixel.Operator = operatorValue
        fun expected(): String = expectedValue
        fun argument(): String = argumentValue

        override fun toString(): String = macroRecordString(
            "Player", "field" to field(), "operator" to operator(), "expected" to expected(),
            "argument" to argument(),
        )
    }

    @ConsistentCopyVisibility
    data class All private constructor(
        private val childrenValue: List<MacroCondition>,
        @Suppress("unused") private val normalizedMarker: Unit,
    ) : MacroCondition {
        constructor(children: List<MacroCondition>?) : this(immutableChildren(children), Unit)

        fun children(): List<MacroCondition> = childrenValue

        override fun toString(): String = macroRecordString("All", "children" to children())
    }

    @ConsistentCopyVisibility
    data class Any private constructor(
        private val childrenValue: List<MacroCondition>,
        @Suppress("unused") private val normalizedMarker: Unit,
    ) : MacroCondition {
        constructor(children: List<MacroCondition>?) : this(immutableChildren(children), Unit)

        fun children(): List<MacroCondition> = childrenValue

        override fun toString(): String = macroRecordString("Any", "children" to children())
    }

    data class Not(private val childValue: MacroCondition?) : MacroCondition {
        fun child(): MacroCondition? = childValue

        override fun toString(): String = macroRecordString("Not", "child" to child())
    }

    companion object {
        fun itemScope(scope: MacroCondition.ItemScope?): MacroCondition.ItemScope =
            scope ?: MacroCondition.ItemScope.CONTAINER

        fun includesPlayerSlot(scope: MacroCondition.ItemScope, playerSlot: Boolean): Boolean = when (scope) {
            MacroCondition.ItemScope.CONTAINER -> !playerSlot
            MacroCondition.ItemScope.PLAYER_INVENTORY -> playerSlot
            MacroCondition.ItemScope.CONTAINER_AND_PLAYER -> true
        }

        fun itemScopeSerializedName(scope: MacroCondition.ItemScope): String = when (scope) {
            MacroCondition.ItemScope.CONTAINER -> "container"
            MacroCondition.ItemScope.PLAYER_INVENTORY -> "player"
            MacroCondition.ItemScope.CONTAINER_AND_PLAYER -> "all"
        }

        fun itemScopeFromSerialized(value: String?, fallback: MacroCondition.ItemScope?): MacroCondition.ItemScope? {
            if (value == null) return fallback
            val normalized = value.lowercase(Locale.ROOT)
            return MacroCondition.ItemScope.values().firstOrNull { it.serializedName() == normalized } ?: fallback
        }

        fun itemScopeFromLegacy(includePlayerInventory: Boolean): MacroCondition.ItemScope =
            if (includePlayerInventory) MacroCondition.ItemScope.CONTAINER_AND_PLAYER else MacroCondition.ItemScope.CONTAINER

        fun itemMatches(mustExist: Boolean, found: Boolean): Boolean = found == mustExist

        fun cleanId(value: String?): String {
            val clean = JavaStringSemantics.stripOrNull(value) ?: return ""
            return clean.substring(0, minOf(128, clean.length))
        }

        fun inventoryOperator(value: MacroCondition.Variable.Operator?): MacroCondition.Variable.Operator =
            value ?: MacroCondition.Variable.Operator.GREATER_OR_EQUAL

        fun inventoryThreshold(value: Int): Int = value.coerceIn(0, 999_999)

        fun variableName(value: String?): String {
            val stripped = if (value == null) "" else JavaStringSemantics.stripOrNull(value) ?: ""
            if (stripped.isEmpty()) return "value"
            return if (stripped.length > 32) stripped.substring(0, 32) else stripped
        }

        fun variableOperator(value: MacroCondition.Variable.Operator?): MacroCondition.Variable.Operator =
            value ?: MacroCondition.Variable.Operator.EQUALS

        fun variableValue(value: MacroValue?): MacroValue = value ?: MacroValue.literal(MacroValue.Type.TEXT, "")

        fun globalVariableId(value: String?): String? = if (JavaStringSemantics.isBlank(value)) null
            else value!!.substring(0, minOf(64, value.length))

        fun comparesGlobal(id: String?): Boolean = id != null

        fun hypixelField(value: MacroCondition.Hypixel.Field?): MacroCondition.Hypixel.Field =
            value ?: MacroCondition.Hypixel.Field.ISLAND

        fun hypixelOperator(value: MacroCondition.Hypixel.Operator?): MacroCondition.Hypixel.Operator =
            value ?: MacroCondition.Hypixel.Operator.EQUALS

        fun hypixelExpected(value: String?): String = value?.substring(0, minOf(128, value.length)) ?: ""

        fun hypixelArgument(value: String?): String = value?.substring(0, minOf(32, value.length)) ?: ""

        fun playerArgument(value: String?): String = value?.substring(0, minOf(64, value.length)) ?: ""

        fun hypixelPlotId(value: Int): Int = if (value < -1 || value > 24) -1 else value

        fun immutableChildren(children: List<MacroCondition>?): List<MacroCondition> =
            java.util.List.copyOf(children ?: emptyList())
    }
}
