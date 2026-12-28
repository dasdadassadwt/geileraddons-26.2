package geiler.addons.client.module

/** Named module groups: a category's Click GUI page shows one tile for each, and its modules open behind it. */
@ConsistentCopyVisibility
data class ModuleCategoryFilter private constructor(
    private val idValue: String?,
    private val labelValue: String?,
    private val categoryValue: Category?,
    private val includedNamesValue: Set<String>,
    private val excludedNamesValue: Set<String>,
) {
    /** Java record-compatible component accessors retained for GUI and check callers. */
    fun id(): String? = idValue
    fun label(): String? = labelValue
    fun category(): Category? = categoryValue
    fun includedNames(): Set<String> = includedNamesValue
    fun excludedNames(): Set<String> = excludedNamesValue

    fun matches(module: Module?): Boolean {
        if (module == null) return false
        val category = categoryValue ?: return true
        if (module.category() != category) return false
        val name = module.name()
        return if (includedNamesValue.isNotEmpty()) name in includedNamesValue
        else name !in excludedNamesValue
    }

    companion object {
        private val all = ModuleCategoryFilter("all", "All", null, emptySet(), emptySet())

        /** Snapshots both name sets; null sets become empty. */
        @JvmStatic
        fun of(
            id: String?,
            label: String?,
            category: Category?,
            includedNames: Set<String>?,
            excludedNames: Set<String>?,
        ): ModuleCategoryFilter = ModuleCategoryFilter(
            id,
            label,
            category,
            java.util.Set.copyOf(includedNames ?: emptySet()),
            java.util.Set.copyOf(excludedNames ?: emptySet()),
        )

        /** Subcategories per category from `module-layout.json`; first entry of each list is always "All". */
        private val layout: Map<Category, List<ModuleCategoryFilter>> by lazy {
            val resource = ModuleCategoryFilter::class.java.getResourceAsStream("/geileraddons/module-layout.json")
            val parsed = resource?.use { parseLayout(String(it.readAllBytes(), Charsets.UTF_8)) } ?: emptyMap()
            parsed.mapValues { (category, filters) -> java.util.List.copyOf(listOf(all) + withCatchAll(category, filters)) }
        }

        /** Adds "Other" for modules no subcategory lists, unless the data has its own `except` group, so none is unreachable. */
        @JvmStatic
        fun withCatchAll(category: Category, filters: List<ModuleCategoryFilter>): List<ModuleCategoryFilter> =
            if (filters.any { it.includedNamesValue.isEmpty() }) filters
            else filters + of("other", "Other", category, null, filters.flatMapTo(HashSet()) { it.includedNamesValue })

        /** Parses subcategory definitions; unknown categories and malformed data are ignored. Entries keep file order. */
        @JvmStatic
        fun parseLayout(json: String): Map<Category, List<ModuleCategoryFilter>> {
            val result = java.util.EnumMap<Category, MutableList<ModuleCategoryFilter>>(Category::class.java)
            try {
                val entries = com.google.gson.JsonParser.parseString(json).asJsonObject.getAsJsonArray("subcategories")
                for (element in entries) {
                    val entry = element.asJsonObject
                    val categoryName = entry.get("category")?.asString ?: continue
                    val category = Category.values().firstOrNull { it.name == categoryName } ?: continue
                    val id = entry.get("id")?.asString ?: continue
                    val label = entry.get("label")?.asString ?: continue
                    fun names(key: String): Set<String> =
                        entry.getAsJsonArray(key)?.map { it.asString }?.toSet() ?: emptySet()
                    result.getOrPut(category) { ArrayList() }
                        .add(of(id, label, category, names("modules"), names("except")))
                }
            } catch (_: RuntimeException) {
                return emptyMap()
            }
            return result
        }

        @JvmStatic
        fun options(category: Category?): List<ModuleCategoryFilter> =
            if (category == null) java.util.List.of(all) else layout[category] ?: java.util.List.of(all)

        /** Filters shown as children of the category parent; the parent itself uses the all filter. */
        @JvmStatic
        fun children(category: Category?): List<ModuleCategoryFilter> = options(category).drop(1)

        @JvmStatic
        fun resolve(category: Category?, id: String?): ModuleCategoryFilter =
            options(category).firstOrNull { it.id() == id } ?: all
    }
}
