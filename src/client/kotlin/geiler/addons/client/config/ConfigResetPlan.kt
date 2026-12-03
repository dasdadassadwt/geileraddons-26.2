package geiler.addons.client.config

/** Immutable reset-scope snapshot and Java-style static API. */
class ConfigResetPlan private constructor() {
    @ConsistentCopyVisibility
    data class Plan private constructor(
        val resetAllModules: Boolean,
        private val excludedSnapshot: Set<String>,
        private val namedSnapshot: Set<String>,
        val resetMacros: Boolean,
        val resetMobEsp: Boolean,
        val resetScoreboard: Boolean,
    ) {
        fun resetAllModules(): Boolean = resetAllModules
        fun excludedModules(): Set<String> = excludedSnapshot
        fun namedModules(): Set<String> = namedSnapshot
        fun resetMacros(): Boolean = resetMacros
        fun resetMobEsp(): Boolean = resetMobEsp
        fun resetScoreboard(): Boolean = resetScoreboard

        companion object {
            /** Snapshots both module sets so later caller mutation cannot change the plan. */
            @JvmStatic
            fun of(
                resetAllModules: Boolean,
                excludedModules: Set<String>,
                namedModules: Set<String>,
                resetMacros: Boolean,
                resetMobEsp: Boolean,
                resetScoreboard: Boolean,
            ): Plan = Plan(
                resetAllModules,
                java.util.Set.copyOf(excludedModules),
                java.util.Set.copyOf(namedModules),
                resetMacros,
                resetMobEsp,
                resetScoreboard,
            )
        }
    }

    companion object {
        @JvmStatic
        fun create(
            resetModules: Boolean,
            resetMacros: Boolean,
            resetMobEsp: Boolean,
            resetScoreboard: Boolean,
            macroModule: String?,
            mobEspModules: Set<String>?,
        ): Plan {
            val esp: Set<String> = if (mobEspModules == null) emptySet() else java.util.Set.copyOf(mobEspModules)
            val excluded = HashSet<String>()
            val named = HashSet<String>()
            if (resetModules) {
                if (!resetMacros && macroModule != null) excluded.add(macroModule)
                if (!resetMobEsp) excluded.addAll(esp)
            } else {
                if (resetMacros && macroModule != null) named.add(macroModule)
                if (resetMobEsp) named.addAll(esp)
            }
            return Plan.of(resetModules, excluded, named, resetMacros, resetMobEsp, resetScoreboard)
        }
    }
}
