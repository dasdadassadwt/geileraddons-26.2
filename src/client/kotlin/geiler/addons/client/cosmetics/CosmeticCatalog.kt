package geiler.addons.client.cosmetics

/**
 * Where a cosmetic sits on the player; a player wears at most one style per slot. The defaults are the
 * owner's tuned placement (size, height and depth in pixels, animation speed), used by the menu and by
 * hosted pieces that leave a field out.
 */
enum class CosmeticSlot(
    val id: String,
    val label: String,
    val defaultSize: Float,
    val defaultUp: Float,
    val defaultBack: Float,
    val defaultSpeed: Float,
) {
    WINGS("wings", "Wings", 0.5f, -0.15f, -2.2f, 0.45f),
    HEAD("head", "Head", 1f, -1.9f, 0f, 1f),
    HALO("halo", "Halo", 1.15f, 0.25f, 0f, 0.7f),
    TAIL("tail", "Tail", 0.95f, 0f, 0f, 0.1f),
    AURA("aura", "Aura", 1.25f, 3.85f, -1.9f, 1f),
    HAT("hat", "Hat", 1f, 0f, 0f, 1f),
    FACE("face", "Face", 1f, 0f, 0f, 1f),
    BACK("back", "Back", 1f, 0f, 0f, 1f),
    PET("pet", "Pet", 1f, 0f, 0f, 1f),
    SKIRT("skirt", "Skirt", 1f, 0f, 0f, 1f),
    /** Effects left behind in the world where the player walks (size scales the sprites, Depth shifts them back). */
    TRAIL("trail", "Trail", 1f, 0f, 0f, 1f),
    /** Replaces the vanilla cape; follows its physics. Size scales it, Height and Depth move the hinge. */
    CAPE("cape", "Cape", 1f, 0f, 0f, 1f),
    ;

    fun styles(): List<CosmeticStyle> = CosmeticStyle.entries.filter { it.slot == this }

    companion object {
        @JvmStatic
        fun byId(id: String?): CosmeticSlot? = entries.firstOrNull { it.id == id }
    }
}

/**
 * Every cosmetic model. Colors are tints: the voxel art is shaded grey, so any color works.
 * [color] tints the main parts, [color2] the second parts (devil wing membrane, inner ear, tail tip...).
 */
enum class CosmeticStyle(
    val slot: CosmeticSlot,
    val id: String,
    val label: String,
    val color: Int,
    val color2: Int,
    /** Mojang texture id of an official Minecraft cape; null for the mod's own cosmetics. */
    val textureHash: String? = null,
    /** The `alias` the Minecraft profile service uses for that cape, or blank. */
    val capeAlias: String = "",
) {
    ANGEL_WINGS(CosmeticSlot.WINGS, "angel", "Angel Wings", 0xFFFFFF, 0xC9D4EA),
    DEVIL_WINGS(CosmeticSlot.WINGS, "devil", "Devil Wings", 0x2B2326, 0xB0202A),
    DRAGON_WINGS(CosmeticSlot.WINGS, "dragon", "Dragon Wings", 0xA3171E, 0x2E2428),
    FAIRY_WINGS(CosmeticSlot.WINGS, "fairy", "Fairy Wings", 0xE8789C, 0xF4EFFA),
    PHOENIX_WINGS(CosmeticSlot.WINGS, "phoenix", "Phoenix Wings", 0xE5481B, 0xFFC83A),
    MECHANICAL_WINGS(CosmeticSlot.WINGS, "mechanical", "Mechanical Wings", 0xC4202A, 0x25232A),
    CRYSTAL_WINGS(CosmeticSlot.WINGS, "crystal", "Crystal Wings", 0xD42A36, 0x1E1A1F),
    GREEN_NEON_DRAGON_WINGS(CosmeticSlot.WINGS, "green_neon_dragon", "Green Neon Dragon Wings", 0x39FF14, 0x07240D),
    MYSTIC_FEATHER_WINGS(CosmeticSlot.WINGS, "mystic_feather", "Mystic Feather Wings", 0x34D1D6, 0xE62E6B),
    CONSTELLATION_WINGS(CosmeticSlot.WINGS, "constellation", "Constellation Wings", 0xE9D5FF, 0x6B21A8),
    PURPLE_LIGHTNING_WINGS(CosmeticSlot.WINGS, "purple_lightning", "Purple Lightning Wings", 0xF5ECFF, 0x9333EA),
    CHROMA_WINGS(CosmeticSlot.WINGS, "chroma", "Chroma Wings", 0xFFD000, 0x101014),
    DEMON_HORNS(CosmeticSlot.HEAD, "demon_horns", "Demon Horns", 0xB0141E, 0x5C0A12),
    CUTE_HORNS(CosmeticSlot.HEAD, "cute_horns", "Cute Horns", 0xEDE7DF, 0xA79D94),
    RAM_HORNS(CosmeticSlot.HEAD, "ram_horns", "Ram Horns", 0xD9C7A3, 0x8C7A5C),
    CAT_EARS(CosmeticSlot.HEAD, "cat_ears", "Cat Ears", 0x1E1C21, 0xF29BB2),
    UNICORN_HORN(CosmeticSlot.HEAD, "unicorn_horn", "Unicorn Horn", 0xC41E2A, 0xE8B84A),
    HALO(CosmeticSlot.HALO, "halo", "Halo", 0xFFD447, 0xC98A12),
    BROKEN_HALO(CosmeticSlot.HALO, "broken_halo", "Broken Halo", 0xFFD84A, 0xE0AE34),
    CYBER_HALO(CosmeticSlot.HALO, "cyber_halo", "Cyber Halo", 0x22E6FF, 0xE040D0),
    SPIKED_HALO(CosmeticSlot.HALO, "spiked_halo", "Spiked Halo", 0x585C68, 0xC0181F),
    ORBITING_RUNES(CosmeticSlot.HALO, "orbiting_runes", "Orbiting Runes", 0x9FF8FF, 0xFFE89A),
    DUAL_HALO(CosmeticSlot.HALO, "dual_halo", "Dual Halo", 0xF5C542, 0xC8102E),
    STRAIGHT_TAIL(CosmeticSlot.TAIL, "straight", "Straight Tail", 0x2C2B31, 0xF3F3F3),
    CURLED_TAIL(CosmeticSlot.TAIL, "curled", "Curled Tail", 0x2C2B31, 0xF3F3F3),
    FLUFFY_TAIL(CosmeticSlot.TAIL, "fluffy", "Fluffy Tail", 0x2C2B31, 0xF3F3F3),
    DRAGON_TAIL(CosmeticSlot.TAIL, "dragon", "Dragon Tail", 0xA3171E, 0x241C20),
    FOX_TAIL(CosmeticSlot.TAIL, "fox", "Fox Tail", 0xE0702A, 0xF6EFE6),
    DEVIL_TAIL(CosmeticSlot.TAIL, "devil", "Devil Tail", 0xC01A22, 0x1B1A1E),
    GLOW_AURA(CosmeticSlot.AURA, "glow", "Glow Aura", 0x7FD8FF, 0xC9A6FF),
    STINK_AURA(CosmeticSlot.AURA, "stink", "Stink Aura", 0x7BC043, 0x1A1A1A),
    BUNNY_EARS(CosmeticSlot.HEAD, "bunny_ears", "Bunny Ears", 0xF2EFEA, 0xF2A7B8),
    FOX_EARS(CosmeticSlot.HEAD, "fox_ears", "Fox Ears", 0xD9622B, 0x1E1A1C),
    DEER_ANTLERS(CosmeticSlot.HEAD, "deer_antlers", "Deer Antlers", 0x8B5A33, 0x2A1B12),
    TOP_HAT(CosmeticSlot.HAT, "top_hat", "Top Hat", 0xA3161E, 0x25252B),
    ROYAL_CROWN(CosmeticSlot.HAT, "royal_crown", "Royal Crown", 0xF0BF2D, 0x9C1B24),
    WITCH_HAT(CosmeticSlot.HAT, "witch_hat", "Witch Hat", 0x8B1C2A, 0x24202B),
    PROPELLER_BEANIE(CosmeticSlot.HAT, "propeller_beanie", "Propeller Beanie", 0xC41E24, 0x1F1B22),
    FLOWER_CROWN(CosmeticSlot.HAT, "flower_crown", "Flower Crown", 0xE04A5A, 0x3E8B3A),
    HEADPHONES(CosmeticSlot.HAT, "headphones", "Over-Ear Headphones", 0xC8222B, 0x1D1C21),
    /** Fixed colors (headband, metal, wood, pizza); the tints are unused. Also poses the arms, see [PizzaRodModelPose]. */
    PIZZA_ROD(CosmeticSlot.HAT, "pizza_rod", "Pizza on a Stick", 0x222226, 0x8D9198),
    SUNGLASSES(CosmeticSlot.FACE, "sunglasses", "Pixel Sunglasses", 0xD1242D, 0x14141A),
    FOX_MASK(CosmeticSlot.FACE, "fox_mask", "Fox Mask", 0xC8202A, 0xF4F1EC),
    PLAGUE_MASK(CosmeticSlot.FACE, "plague_mask", "Plague Doctor Mask", 0xCC2A2A, 0x2A2A30),
    BANDANA_MASK(CosmeticSlot.FACE, "bandana", "Bandana", 0xC8202A, 0x1B1B1F),
    BACKPACK(CosmeticSlot.BACK, "backpack", "Adventure Backpack", 0x9A6238, 0x1B1B1F),
    KATANA(CosmeticSlot.BACK, "katana", "Katana", 0xB3202A, 0x17171B),
    JETPACK(CosmeticSlot.BACK, "jetpack", "Jetpack", 0x8A9099, 0x1F2126),
    TURTLE_SHELL(CosmeticSlot.BACK, "turtle_shell", "Turtle Shell", 0x2F8A3E, 0x14301A),
    ELECTRIC_GUITAR(CosmeticSlot.BACK, "guitar", "Electric Guitar", 0xB3202A, 0x17171B),
    STORM_CLOUD(CosmeticSlot.AURA, "storm_cloud", "Storm Cloud", 0x8E96A3, 0x4A5262),
    FLAME_RING(CosmeticSlot.AURA, "flame_ring", "Flame Ring", 0xFF7A1A, 0xFFD84A),
    HEART_AURA(CosmeticSlot.AURA, "heart_aura", "Heart Aura", 0xFF3B5C, 0xFF9DBB),
    BABY_DRAGON(CosmeticSlot.PET, "baby_dragon", "Baby Dragon", 0xC0392B, 0x2A2024),
    GHOST(CosmeticSlot.PET, "ghost", "Ghost", 0xF2F2F8, 0xF59AB0),
    BEE(CosmeticSlot.PET, "bee", "Bee", 0xF6C324, 0x24201F),
    SLIME_CUBE(CosmeticSlot.PET, "slime_cube", "Slime Cube", 0x6BCF5B, 0x2F8F3A),
    AXOLOTL(CosmeticSlot.PET, "axolotl", "Axolotl", 0xF4A6C8, 0xB5305F),
    OWL(CosmeticSlot.PET, "owl", "Owl", 0x8B5E3C, 0x3B2A1E),
    KITSUNE(CosmeticSlot.PET, "kitsune", "Kitsune", 0x14121B, 0xA83BFF),
    WITHER_PET(CosmeticSlot.PET, "wither", "Wither", 0x26262B, 0x52525C),
    ENDERMAN_PET(CosmeticSlot.PET, "enderman", "Enderman", 0x16161B, 0xD946EF),
    CREEPER_PET(CosmeticSlot.PET, "creeper", "Creeper", 0x4BB840, 0x182B16),
    MUSIC_AURA(CosmeticSlot.AURA, "music_notes", "Music Note Aura", 0xD42A33, 0x1C1B20),
    FROST_AURA(CosmeticSlot.AURA, "frost", "Frost Aura", 0x9FD8F5, 0xFFFFFF),
    BLOSSOM_AURA(CosmeticSlot.AURA, "cherry_blossom", "Cherry Blossom Aura", 0xF7A8C4, 0xDF6F98),
    PLEATED_SKIRT(CosmeticSlot.SKIRT, "pleated", "Pleated Skirt", 0xC21E24, 0x1C1A1F),
    RUFFLED_SKIRT(CosmeticSlot.SKIRT, "ruffled", "Ruffled Tiered Skirt", 0xC21E24, 0x1C1A1F),
    LONG_SKIRT(CosmeticSlot.SKIRT, "long", "Long Flowing Skirt", 0xB3202B, 0x1C1A1F),
    TUTU(CosmeticSlot.SKIRT, "tutu", "Tutu", 0xF28CB8, 0x3A2A4A),
    KILT(CosmeticSlot.SKIRT, "kilt", "Kilt", 0xC21E24, 0x1C1A1F),
    MAID_SKIRT(CosmeticSlot.SKIRT, "maid", "Maid Skirt", 0xC21E24, 0x1C1A1F),
    WEDDING_DRESS(CosmeticSlot.SKIRT, "wedding_dress", "Wedding Dress", 0xF7F5F0, 0xEFECE4),
    FLAME_FOOTPRINTS(CosmeticSlot.TRAIL, "flame_footprints", "Flame Footprints", 0xF2480F, 0xFFC62A),
    FLOWER_STEPS(CosmeticSlot.TRAIL, "flower_steps", "Flower Steps", 0xD8242A, 0x2F7A33),
    SPARKLE_TRAIL(CosmeticSlot.TRAIL, "sparkle_trail", "Sparkle Trail", 0xE8202A, 0xFFFFFF),
    RAINBOW_RIBBON(CosmeticSlot.TRAIL, "rainbow_ribbon", "Rainbow Ribbon", 0xE8262B, 0x9B30E8),
    BUBBLE_TRAIL(CosmeticSlot.TRAIL, "bubble_trail", "Bubble Trail", 0x9FC8F0, 0xEAF5FF),
    ENDER_SPARKS(CosmeticSlot.TRAIL, "ender_sparks", "Ender Sparks", 0xA838E8, 0x1A1220),
    DRAGON_SCALE_CAPE(CosmeticSlot.CAPE, "dragon_scale", "Dragon Scale Cape", 0xC8121C, 0x0D0A0A),
    STARFIELD_CAPE(CosmeticSlot.CAPE, "starfield", "Starfield Cape", 0xE0242E, 0x0C0C12),
    ROYAL_CAPE(CosmeticSlot.CAPE, "royal", "Royal Cape", 0xB5121C, 0x1A1414),
    CHINESE_SAMURAI_CLOAK(CosmeticSlot.CAPE, "chinese_samurai", "Chinese Samurai Cloak", 0xD92B2B, 0xF5B82E),
    CHINESE_PATTERN_CLOAK(CosmeticSlot.CAPE, "chinese_pattern", "Chinese Pattern Cloak", 0x9E1F1F, 0xF0C442),
    ACE_GUILD_CLOAK(CosmeticSlot.CAPE, "ace_guild", "Ace Guild Cloak", 0xE01B24, 0x1A0B0D),
    JAPANESE_TEMPLE_CLOAK(CosmeticSlot.CAPE, "japanese_temple", "Japanese Temple Cloak", 0xF4A6C1, 0xD63B2F),
    JAPANESE_CAT_CLOAK(CosmeticSlot.CAPE, "japanese_cat", "Japanese Cat Cloak", 0x5CC8F2, 0xF58FB7),
    KOI_GLITCH_CLOAK(CosmeticSlot.CAPE, "koi_glitch", "Koi Glitch Cloak", 0x00E5FF, 0xFF1AE6),
    DRAGON_CLOAK(CosmeticSlot.CAPE, "dragon_cloak", "Dragon Cloak", 0x1E162B, 0xA855F7),
    LAVA_CLOAK(CosmeticSlot.CAPE, "lava_cloak", "Lava Cloak", 0xFF6B00, 0x231828),
    CUSTOM_CAPE(CosmeticSlot.CAPE, "custom", "Custom Cape", 0xFFFFFF, 0x18181E),
    // Minecraft's own capes: texture ids and profile aliases from the Minecraft Wiki, downloaded from Mojang when shown.
    MC_15TH_ANNIVERSARY(CosmeticSlot.CAPE, "mc_15th_anniversary", "15th Anniversary Cape", 0xFFFFFF, 0xFFFFFF,
        "cd9d82ab17fd92022dbd4a86cde4c382a7540e117fae7b9a2853658505a80625", "15th Anniversary"),
    MC_AURORA(CosmeticSlot.CAPE, "mc_aurora", "Aurora Cape", 0xFFFFFF, 0xFFFFFF,
        "7c418dfbd37412a55e9f1425c9807a591ad10cf71b1edb576a587be9114c277f", "Aurora"),
    MC_BACON(CosmeticSlot.CAPE, "mc_bacon", "Bacon Cape", 0xFFFFFF, 0xFFFFFF,
        "fd14214cd8073059e93d9c626260f5df85e5a959181537119df56cadaf5002cc"),
    MC_BIRTHDAY(CosmeticSlot.CAPE, "mc_birthday", "Birthday Cape", 0xFFFFFF, 0xFFFFFF,
        "2056f2eebd759cce93460907186ef44e9192954ae12b227d817eb4b55627a7fc", "Birthday"),
    MC_BUILDER(CosmeticSlot.CAPE, "mc_builder", "Builder Cape", 0xFFFFFF, 0xFFFFFF,
        "2c579968c64c1719740fd8c2a451461879b238002574fce48f7d1a7c36a1c7d4", "Builder"),
    MC_CHEAPSH0TS(CosmeticSlot.CAPE, "mc_cheapsh0ts", "Cheapsh0t's Cape", 0xFFFFFF, 0xFFFFFF,
        "ca29f5dd9e94fb1748203b92e36b66fda80750c87ebc18d6eafdb0e28cc1d05f", "cheapsh0t"),
    MC_CHERRY_BLOSSOM(CosmeticSlot.CAPE, "mc_cherry_blossom", "Cherry Blossom Cape", 0xFFFFFF, 0xFFFFFF,
        "afd553b39358a24edfe3b8a9a939fa5fa4faa4d9a9c3d6af8eafb377fa05c2bb", "Cherry Blossom"),
    MC_COBALT(CosmeticSlot.CAPE, "mc_cobalt", "Cobalt Cape", 0xFFFFFF, 0xFFFFFF,
        "ca35c56efe71ed290385f4ab5346a1826b546a54d519e6a3ff01efa01acce81", "Cobalt"),
    MC_COMMON(CosmeticSlot.CAPE, "mc_common", "Common Cape", 0xFFFFFF, 0xFFFFFF,
        "5ec930cdd2629c8771655c60eebeb867b4b6559b0e6d3bc71c40c96347fa03f0", "Common"),
    MC_COPPER(CosmeticSlot.CAPE, "mc_copper", "Copper Cape", 0xFFFFFF, 0xFFFFFF,
        "5e6f3193e74cd16cdd6637d9bae5484e3a37ff2a14c2d157c659a07810b1bdca", "Copper"),
    MC_CRAFTER(CosmeticSlot.CAPE, "mc_crafter", "Crafter Cape", 0xFFFFFF, 0xFFFFFF,
        "479eacefa3cdd7aca94207f36c0dd449653ddf259daf40544a5866baf05eee22", "Crafter"),
    MC_DB(CosmeticSlot.CAPE, "mc_db", "DB Cape", 0xFFFFFF, 0xFFFFFF,
        "bcfbe84c6542a4a5c213c1cacf8979b5e913dcb4ad783a8b80e3c4a7d5c8bdac", "dannyBstyle"),
    MC_FOLLOWERS(CosmeticSlot.CAPE, "mc_followers", "Follower's Cape", 0xFFFFFF, 0xFFFFFF,
        "569b7f2a1d00d26f30efe3f9ab9ac817b1e6d35f4f3cfb0324ef2d328223d350", "Follower's"),
    MC_FOUNDERS(CosmeticSlot.CAPE, "mc_founders", "Founder's Cape", 0xFFFFFF, 0xFFFFFF,
        "99aba02ef05ec6aa4d42db8ee43796d6cd50e4b2954ab29f0caeb85f96bf52a1", "Founder's"),
    MC_HERO(CosmeticSlot.CAPE, "mc_hero", "Hero Cape", 0xFFFFFF, 0xFFFFFF,
        "bb384a1079b9a6f2811520c7991b6e8150d02e5a96457e44509e30822f72f38e", "Hero"),
    MC_HOME(CosmeticSlot.CAPE, "mc_home", "Home Cape", 0xFFFFFF, 0xFFFFFF,
        "1de21419009db483900da6298a1e6cbf9f1bc1523a0dcdc16263fab150693edd", "Home"),
    MC_MCC_15TH_YEAR(CosmeticSlot.CAPE, "mc_mcc_15th_year", "MCC 15th Year Cape", 0xFFFFFF, 0xFFFFFF,
        "56c35628fe1c4d59dd52561a3d03bfa4e1a76d397c8b9c476c2f77cb6aebb1df", "MCC 15th Year"),
    MC_MENACE(CosmeticSlot.CAPE, "mc_menace", "Menace Cape", 0xFFFFFF, 0xFFFFFF,
        "dbc21e222528e30dc88445314f7be6ff12d3aeebc3c192054fba7e3b3f8c77b1", "Menace"),
    MC_MIGRATOR(CosmeticSlot.CAPE, "mc_migrator", "Migrator Cape", 0xFFFFFF, 0xFFFFFF,
        "2340c0e03dd24a11b15a8b33c2a7e9e32abb2051b2481d0ba7defd635ca7a933", "Migrator"),
    MC_MILLIONTH_CUSTOMER(CosmeticSlot.CAPE, "mc_millionth_customer", "Millionth Customer Cape", 0xFFFFFF, 0xFFFFFF,
        "70efffaf86fe5bc089608d3cb297d3e276b9eb7a8f9f2fe6659c23a2d8b18edf", "MillionthSale"),
    MC_MINECON_2011(CosmeticSlot.CAPE, "mc_minecon_2011", "Minecon 2011 Cape", 0xFFFFFF, 0xFFFFFF,
        "953cac8b779fe41383e675ee2b86071a71658f2180f56fbce8aa315ea70e2ed6", "Minecon2011"),
    MC_MINECON_2012(CosmeticSlot.CAPE, "mc_minecon_2012", "Minecon 2012 Cape", 0xFFFFFF, 0xFFFFFF,
        "a2e8d97ec79100e90a75d369d1b3ba81273c4f82bc1b737e934eed4a854be1b6", "Minecon2012"),
    MC_MINECON_2013(CosmeticSlot.CAPE, "mc_minecon_2013", "Minecon 2013 Cape", 0xFFFFFF, 0xFFFFFF,
        "153b1a0dfcbae953cdeb6f2c2bf6bf79943239b1372780da44bcbb29273131da", "Minecon2013"),
    MC_MINECON_2015(CosmeticSlot.CAPE, "mc_minecon_2015", "Minecon 2015 Cape", 0xFFFFFF, 0xFFFFFF,
        "b0cc08840700447322d953a02b965f1d65a13a603bf64b17c803c21446fe1635", "Minecon2015"),
    MC_MINECON_2016(CosmeticSlot.CAPE, "mc_minecon_2016", "Minecon 2016 Cape", 0xFFFFFF, 0xFFFFFF,
        "e7dfea16dc83c97df01a12fabbd1216359c0cd0ea42f9999b6e97c584963e980", "Minecon2016"),
    MC_MINECRAFT_EXPERIENCE(CosmeticSlot.CAPE, "mc_minecraft_experience", "Minecraft Experience Cape", 0xFFFFFF, 0xFFFFFF,
        "7658c5025c77cfac7574aab3af94a46a8886e3b7722a895255fbf22ab8652434", "Minecraft Experience"),
    MC_MODERATOR(CosmeticSlot.CAPE, "mc_moderator", "Moderator Cape", 0xFFFFFF, 0xFFFFFF,
        "ae677f7d98ac70a533713518416df4452fe5700365c09cf45d0d156ea9396551", "Moderator"),
    MC_MOJANG(CosmeticSlot.CAPE, "mc_mojang", "Mojang Cape", 0xFFFFFF, 0xFFFFFF,
        "5786fe99be377dfb6858859f926c4dbc995751e91cee373468c5fbf4865e7151", "Mojang"),
    MC_CLASSIC_MOJANG(CosmeticSlot.CAPE, "mc_classic_mojang", "Classic Mojang Cape", 0xFFFFFF, 0xFFFFFF,
        "8f120319222a9f4a104e2f5cb97b2cda93199a2ee9e1585cb8d09d6f687cb761", "Mojang-old"),
    MC_MOJANG_OFFICE(CosmeticSlot.CAPE, "mc_mojang_office", "Mojang Office Cape", 0xFFFFFF, 0xFFFFFF,
        "5c29410057e32abec02d870ecb52ec25fb45ea81e785a7854ae8429d7236ca26", "Mojang Office"),
    MC_MOJANG_STUDIOS(CosmeticSlot.CAPE, "mc_mojang_studios", "Mojang Studios Cape", 0xFFFFFF, 0xFFFFFF,
        "9e507afc56359978a3eb3e32367042b853cddd0995d17d0da995662913fb00f7", "Mojang-new"),
    MC_MOONLIGHT_TRAIL(CosmeticSlot.CAPE, "mc_moonlight_trail", "Moonlight Trail Cape", 0xFFFFFF, 0xFFFFFF,
        "fe8a02dfe9e390e44ff33d69feef9d3943f76d3901015bbd50f0b67722d288bd", "MoonlightTrail"),
    MC_OXEYE(CosmeticSlot.CAPE, "mc_oxeye", "Oxeye Cape", 0xFFFFFF, 0xFFFFFF,
        "7706b5f5fc90329691e59277dcc66ba20572219fa8e5da472afd5235fad12cc8", "Oxeye"),
    MC_PAN(CosmeticSlot.CAPE, "mc_pan", "Pan Cape", 0xFFFFFF, 0xFFFFFF,
        "28de4a81688ad18b49e735a273e086c18f1e3966956123ccb574034c06f5d336", "Pan"),
    MC_PRISMARINE(CosmeticSlot.CAPE, "mc_prismarine", "Prismarine Cape", 0xFFFFFF, 0xFFFFFF,
        "d8f8d13a1adf9636a16c31d47f3ecc9bb8d8533108aa5ad2a01b13b1a0c55eac", "Prismarine"),
    MC_PURPLE_HEART(CosmeticSlot.CAPE, "mc_purple_heart", "Purple Heart Cape", 0xFFFFFF, 0xFFFFFF,
        "cb40a92e32b57fd732a00fc325e7afb00a7ca74936ad50d8e860152e482cfbde", "Purple Heart"),
    MC_REALMS_MAPMAKER(CosmeticSlot.CAPE, "mc_realms_mapmaker", "Realms MapMaker Cape", 0xFFFFFF, 0xFFFFFF,
        "17912790ff164b93196f08ba71d0e62129304776d0f347334f8a6eae509f8a56", "MapMaker"),
    MC_SCROLLS_CHAMPION(CosmeticSlot.CAPE, "mc_scrolls_champion", "Scrolls Champion Cape", 0xFFFFFF, 0xFFFFFF,
        "3efadf6510961830f9fcc077f19b4daf286d502b5f5aafbd807c7bbffcaca245", "ScrollsChamp"),
    MC_SNOW_GOLEM(CosmeticSlot.CAPE, "mc_snow_golem", "Snow Golem Cape", 0xFFFFFF, 0xFFFFFF,
        "8ceca07cadf7ab8ece2cb9506f440ea3c69c28f6e0aec1c01b7c0e995ab40295", "Snow Golem"),
    MC_SNOWMAN(CosmeticSlot.CAPE, "mc_snowman", "Snowman Cape", 0xFFFFFF, 0xFFFFFF,
        "23ec737f18bfe4b547c95935fc297dd767bb84ee55bfd855144d279ac9bfd9fe", "JulianClark"),
    MC_SPADE(CosmeticSlot.CAPE, "mc_spade", "Spade Cape", 0xFFFFFF, 0xFFFFFF,
        "2e002d5e1758e79ba51d08d92a0f3a95119f2f435ae7704916507b6c565a7da8", "MrMessiah"),
    MC_TRANSLATOR(CosmeticSlot.CAPE, "mc_translator", "Translator Cape", 0xFFFFFF, 0xFFFFFF,
        "1bf91499701404e21bd46b0191d63239a4ef76ebde88d27e4d430ac211df681e", ""),
    MC_TURTLE(CosmeticSlot.CAPE, "mc_turtle", "Turtle Cape", 0xFFFFFF, 0xFFFFFF,
        "5048ea61566353397247d2b7d946034de926b997d5e66c86483dfb1e031aee95", "Turtle"),
    MC_TWISTED(CosmeticSlot.CAPE, "mc_twisted", "Twisted Cape", 0xFFFFFF, 0xFFFFFF,
        "24aafc451aa2cc34ddc7265211678585c0ef4da4d32edb75ecec1bd8b5408381", "Twisted"),
    MC_VALENTINE(CosmeticSlot.CAPE, "mc_valentine", "Valentine Cape", 0xFFFFFF, 0xFFFFFF,
        "e578ef995fabcf0a94768f9651ac3aaba30c59ef85d2438e9b3e0cc1d810652b", "Valentine"),
    MC_VANILLA(CosmeticSlot.CAPE, "mc_vanilla", "Vanilla Cape", 0xFFFFFF, 0xFFFFFF,
        "f9a76537647989f9a0b6d001e320dac591c359e9e61a31f4ce11c88f207f0ad4", "Vanilla"),
    MC_YEARN(CosmeticSlot.CAPE, "mc_yearn", "Yearn Cape", 0xFFFFFF, 0xFFFFFF,
        "308b32a9e303155a0b4262f9e5483ad4a22e3412e84fe8385a0bdd73dc41fa89", "Yearn"),
    MC_ZOMBIE_HORSE(CosmeticSlot.CAPE, "mc_zombie_horse", "Zombie Horse Cape", 0xFFFFFF, 0xFFFFFF,
        "a3f6e4f14801f3ea55e3d95b9b4ef3b5e8802d947f669de93d6ec4b9354a436b", "Zombie Horse"),
    ;

    /** Optional 1-click color presets shown inside the slot settings screen (e.g. Dragon Cloak & Kitsune). */
    @JvmRecord
    data class ColorPreset(val label: String, val color: Int, val color2: Int)

    fun presets(): List<ColorPreset> = when (this) {
        DRAGON_CLOAK -> listOf(
            ColorPreset("Obsidian", 0x1E162B, 0xA855F7),
            ColorPreset("Ice", 0x5E86A8, 0xEAF6FF),
            ColorPreset("Fire", 0x6B2214, 0xFFB72B),
        )
        KITSUNE -> listOf(
            ColorPreset("Purple Neon", 0x14121B, 0xA83BFF),
            ColorPreset("Red Neon", 0x14121B, 0xFF2E2E),
            ColorPreset("Blue Neon", 0x14121B, 0x18E0FF),
            ColorPreset("Blossom", 0xFFF0F6, 0xF44D91),
        )
        GREEN_NEON_DRAGON_WINGS -> listOf(
            ColorPreset("Neon Green", 0x39FF14, 0x07240D),
            ColorPreset("Neon Cyan", 0x00F5FF, 0x062028),
            ColorPreset("Neon Purple", 0xC04DFF, 0x1D0A2B),
            ColorPreset("Neon Red", 0xFF2442, 0x26080E),
        )
        WEDDING_DRESS -> listOf(
            ColorPreset("Ivory Pearl", 0xF7F5F0, 0xEFECE4),
            ColorPreset("Pure Snow", 0xFFFFFF, 0xDCE6F2),
            ColorPreset("Champagne Gold", 0xF7F1E1, 0xE0BE6B),
            ColorPreset("Blush Rose", 0xFCE8EE, 0xE5A3B8),
            ColorPreset("Midnight Silver", 0x1B1A22, 0xCFD6E6),
            ColorPreset("Crimson Gold", 0x8F1622, 0xE5BE63),
        )
        else -> emptyList()
    }

    companion object {
        @JvmStatic
        fun byId(slot: CosmeticSlot, id: String?): CosmeticStyle? =
            entries.firstOrNull { it.slot == slot && it.id == id }

        @JvmStatic
        fun byLabel(label: String?): CosmeticStyle? = entries.firstOrNull { it.label == label }
    }
}

/** One worn cosmetic with its tints (RGB), size multiplier, pixel offsets and animation speed. */
@JvmRecord
data class CosmeticPiece(
    val style: CosmeticStyle,
    val color: Int,
    val color2: Int,
    val size: Float,
    val up: Float,
    val back: Float,
    val speed: Float,
) {
    companion object {
        const val MIN_SIZE = 0.25f
        const val MAX_SIZE = 2.5f
        const val MAX_OFFSET = 12f
        const val MAX_SPEED = 4f

        @JvmStatic
        fun of(style: CosmeticStyle): CosmeticPiece = style.slot.let {
            CosmeticPiece(style, style.color, style.color2, it.defaultSize, it.defaultUp, it.defaultBack, it.defaultSpeed)
        }
    }
}

/**
 * Body shape on the skin itself: [chest] adds a bust (0 = none, 1 = largest), [waist] narrows the waist
 * (0 = straight, 1 = narrowest), [belly] makes the body fat: a round belly, a wider torso and thicker arms and
 * legs (0 = none, 1 = fattest). All are 0..1.
 */
@JvmRecord
data class BodyShape @JvmOverloads constructor(val chest: Float, val waist: Float, val belly: Float = 0f) {
    fun isFlat(): Boolean = chest <= 0.001f && waist <= 0.001f && belly <= 0.001f
}

/** What one player wears: one piece per slot, plus an optional body shape. */
@ConsistentCopyVisibility
data class CosmeticLoadout private constructor(
    private val pieces: Map<CosmeticSlot, CosmeticPiece>,
    private val bodyShape: BodyShape?,
) {
    fun piece(slot: CosmeticSlot): CosmeticPiece? = pieces[slot]

    fun pieces(): Collection<CosmeticPiece> = pieces.values

    /** The body shape, or null when the body is unchanged. */
    fun body(): BodyShape? = bodyShape

    fun isEmpty(): Boolean = pieces.isEmpty() && bodyShape == null

    override fun toString(): String =
        pieces.values.joinToString(",", "[", "]") { it.style.id } + (bodyShape?.let { " body=${it.chest}/${it.waist}/${it.belly}" } ?: "")

    companion object {
        @JvmField
        val EMPTY = CosmeticLoadout(emptyMap(), null)

        @JvmStatic
        @JvmOverloads
        fun of(pieces: Collection<CosmeticPiece>, body: BodyShape? = null): CosmeticLoadout {
            val shape = body?.takeUnless { it.isFlat() }
            if (pieces.isEmpty() && shape == null) return EMPTY
            val map = java.util.EnumMap<CosmeticSlot, CosmeticPiece>(CosmeticSlot::class.java)
            for (piece in pieces) map[piece.style.slot] = piece
            return CosmeticLoadout(map, shape)
        }
    }
}
