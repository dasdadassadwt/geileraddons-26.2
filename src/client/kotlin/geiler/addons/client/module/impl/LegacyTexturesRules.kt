package geiler.addons.client.module.impl

import java.util.Locale

/** Pure rules for Legacy Textures, kept apart from the module so the offline checks can run them. */
object LegacyTexturesRules {
    /** What an item is, so each kind can be switched on its own. Heads come before armor: a skull is also equippable. */
    enum class Group { WEAPONS, ARMOR, HEADS, OTHER }

    /** Outcome of deciding how a pack-modelled item should be rendered. */
    enum class Action { KEEP_PACK, REMAP, REMAP_ENCHANTED }

    data class Decision(val action: Action, val targetItem: String? = null) {
        companion object {
            val KEEP = Decision(Action.KEEP_PACK, null)
        }
    }

    /**
     * Base items Hypixel uses as a carrier for custom pack models without being a real legacy vanilla look.
     * In SkyBlock 0.26+, most custom-textured items use `minecraft:paper` as their base item.
     */
    private val PLACEHOLDERS = setOf(
        "minecraft:paper",
        "minecraft:barrier",
        "minecraft:structure_void",
        "minecraft:light",
        "minecraft:debug_stick",
    )

    /** Pack model path segments whose items have no clean vanilla equivalent and should inherit Hypixel's pack texture. */
    private val PACK_KEEP_FOLDERS = listOf(
        "/abiphones/",
        "/power_stones/",
        "/reforge_stones/",
        "/furniture/",
        "/boosters/",
        "/talismans/",
        "/accessories/",
        "/pets/",
        "/skins/",
        "/runes/",
        "/shards/",
        "/minions/",
    )

    /** SkyBlock ID suffixes/keywords for items that cannot cleanly map to a specific vanilla item (keep Hypixel texture). */
    private val PACK_KEEP_ID_TOKENS = listOf(
        "ABIPHONE",
        "ABINGOPHONE",
        "TALISMAN",
        "ARTIFACT",
        "RELIC",
        "ACCESSORY",
        "POWER_STONE",
        "REFORGE_STONE",
        "RUNE",
        "SHARD_",
        "_SHARD",
        "PET_SKIN",
        "SKIN_",
    )

    /** First keyword found in the SkyBlock id wins, so more specific words come first. */
    private val FALLBACKS = listOf(
        "HELMET" to "minecraft:iron_helmet",
        "CHESTPLATE" to "minecraft:iron_chestplate",
        "TUNIC" to "minecraft:iron_chestplate",
        "LEGGINGS" to "minecraft:iron_leggings",
        "BOOTS" to "minecraft:iron_boots",
        "PICKAXE" to "minecraft:iron_pickaxe",
        "DRILL" to "minecraft:iron_pickaxe",
        "GAUNTLET" to "minecraft:iron_pickaxe",
        "AXE" to "minecraft:iron_axe",
        "SHOVEL" to "minecraft:iron_shovel",
        "HOE" to "minecraft:iron_hoe",
        "SCYTHE" to "minecraft:diamond_hoe",
        "KATANA" to "minecraft:diamond_sword",
        "CLAYMORE" to "minecraft:stone_sword",
        "DAGGER" to "minecraft:iron_sword",
        "SWORD" to "minecraft:iron_sword",
        "BLADE" to "minecraft:iron_sword",
        "SHORTBOW" to "minecraft:bow",
        "BOW" to "minecraft:bow",
        "ROD" to "minecraft:fishing_rod",
        "WHIP" to "minecraft:fishing_rod",
        "WAND" to "minecraft:stick",
        "STAFF" to "minecraft:stick",
    )

    /** SkyBlock items whose legacy look is a specific enchanted vanilla item rather than a keyword guess. */
    private val ENCHANTED_VANILLA = mapOf(
        "SUPERBOOM_TNT" to "minecraft:tnt",
        "INFINITYBOOM_TNT" to "minecraft:tnt",
    )

    @JvmStatic
    fun isPlaceholder(baseItem: String?): Boolean = baseItem != null && baseItem in PLACEHOLDERS

    /**
     * Pack items that should inherit their Hypixel pack texture instead of being reverted:
     * Abiphones, talismans/accessories, power/reforge stones, furniture, skins, runes, shards, etc.
     */
    @JvmStatic
    @JvmOverloads
    fun keepsPackLook(modelPath: String?, skyblockId: String = ""): Boolean {
        if (modelPath != null) {
            val lower = modelPath.lowercase(Locale.ROOT)
            if (PACK_KEEP_FOLDERS.any { lower.contains(it) }) return true
        }
        if (skyblockId.isNotEmpty()) {
            val id = normalizeId(skyblockId)
            if (PACK_KEEP_ID_TOKENS.any { id.contains(it) }) return true
        }
        return false
    }

    /** The vanilla item (drawn with a glint) a SkyBlock id looks like in the old textures, or null. */
    @JvmStatic
    fun enchantedItem(skyblockId: String): String? = ENCHANTED_VANILLA[normalizeId(skyblockId)]

    /** A pack item: a model outside minecraft and outside this mod, or any custom model data. */
    @JvmStatic
    fun isPackModel(modelNamespace: String?, hasCustomModelData: Boolean): Boolean =
        hasCustomModelData || (modelNamespace != null && modelNamespace != "minecraft" && modelNamespace != "geileraddons")

    /** Hypixel or one of its subdomains; the port is ignored and look-alike hosts do not match. */
    @JvmStatic
    fun isHypixelAddress(address: String?): Boolean {
        val host = address?.trim()?.lowercase(Locale.ROOT)?.substringBefore(':') ?: return false
        return host == "hypixel.net" || host.endsWith(".hypixel.net")
    }

    @JvmStatic
    fun groupOf(equippable: Boolean, playerHead: Boolean, weaponOrTool: Boolean): Group = when {
        playerHead -> Group.HEADS
        equippable -> Group.ARMOR
        weaponOrTool -> Group.WEAPONS
        else -> Group.OTHER
    }

    /**
     * A vanilla look for a SkyBlock item whose base item is a placeholder, or null when the base item is real,
     * the id is empty, or no specific vanilla item matches (never falls back to paper).
     */
    @JvmStatic
    fun fallbackItem(skyblockId: String, baseItem: String): String? {
        if (skyblockId.isEmpty() || baseItem !in PLACEHOLDERS) return null
        val id = normalizeId(skyblockId)
        if (PACK_KEEP_ID_TOKENS.any { id.contains(it) }) return null
        return FALLBACKS.firstOrNull { id.contains(it.first) }?.second
    }

    /**
     * Full decision for a pack-modelled item:
     * 1. Categories without a vanilla equivalent (abiphone, talisman, etc.) keep the Hypixel pack texture.
     * 2. Known enchanted-vanilla overrides remap with glint.
     * 3. Exact pre-0.26 vanilla item from NEU (when non-placeholder and non-player_head) wins.
     * 4. Real non-placeholder base items revert to their vanilla model.
     * 5. Placeholder base items (including `minecraft:paper`) use a specific keyword match when unambiguous,
     *    otherwise keep the Hypixel pack texture instead of turning into paper.
     */
    @JvmStatic
    fun decide(baseItem: String, skyblockId: String, modelPath: String?, neuItem: String?): Decision {
        if (keepsPackLook(modelPath, skyblockId)) return Decision.KEEP
        enchantedItem(skyblockId)?.let { return Decision(Action.REMAP_ENCHANTED, it) }
        if (neuItem != null && !isPlaceholder(neuItem) && neuItem != "minecraft:player_head" && neuItem != "minecraft:air") {
            return Decision(Action.REMAP, neuItem)
        }
        if (!isPlaceholder(baseItem)) return Decision(Action.REMAP, baseItem)
        val fallback = fallbackItem(skyblockId, baseItem)
        return if (fallback != null) Decision(Action.REMAP, fallback) else Decision.KEEP
    }

    private fun normalizeId(skyblockId: String): String =
        skyblockId.uppercase(Locale.ROOT).removePrefix("STARRED_")
}
