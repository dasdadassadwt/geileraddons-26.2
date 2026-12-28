package geiler.addons.client.module.impl

import geiler.addons.client.chat.OutgoingChat
import geiler.addons.client.hud.TitleAlertStack
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.location.Island
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.profit.DianaMessages
import geiler.addons.client.profit.DianaRules
import geiler.addons.client.profit.ProfitItems
import geiler.addons.client.utility.ChatNotice
import geiler.addons.client.utility.CoinFormat
import geiler.addons.client.utility.PlayerAlerts
import net.minecraft.network.chat.Component

private val announcerSpec = ModuleSettingsSpec.of("Diana Drop Announcer")

/**
 * Diana Drop Announcer: your rare Diana drops in chat, as a title and in party chat with your own message, and how many
 * mobs a rare mob took. Counts come from the Diana Profit Tracker; behavior after SBO (Apache-2.0, behavior only).
 */
object DianaDropAnnouncerModule : Module(
    "Diana Drop Announcer",
    "Announces your rare Diana drops with your own message. Placeholders: {mf} {amount} {since} {price} {percentage} {lstext}; colours with &.",
    Category.EVENTS,
    false,
    *announcerSpec.settings.toTypedArray(),
) {
    private val diagnostics = moduleDiagnostics(Category.EVENTS, 8, 100L, 300)
    private val chat = announcerSpec.toggle("chat")
    private val title = announcerSpec.toggle("title")
    private val party = announcerSpec.toggle("party")
    private val mobsSince = announcerSpec.toggle("mobsSince")
    private val announced = DianaMessages.DROPS.associate { it.key to announcerSpec.toggle(it.key) }
    private val messages = DianaMessages.DROPS.associate { it.key to announcerSpec.text(it.key + "Message") }
    private var lootshareUntilMs = 0L

    init {
        group(*announcerSpec.groups.toTypedArray())
    }

    override fun onEnable() = diagnostics.enable(
        "chat=${chat.value()} title=${title.value()} party=${party.value()} mobsSince=${mobsSince.value()} " +
            "drops=${announced.filterValues { it.value() }.keys}",
    )

    override fun onDisable() {
        lootshareUntilMs = 0L
        diagnostics.disable()
    }

    override fun onWorldChanged() {
        lootshareUntilMs = 0L
        super.onWorldChanged()
    }

    /** A chat line; runs before the Diana Profit Tracker sees it, so its since stats are still the old ones. */
    fun onChat(line: String) {
        if (!isEnabled() || HypixelModApi.currentIsland() != Island.HUB) return
        val now = System.currentTimeMillis()
        if (DianaRules.isLootShare(line)) {
            lootshareUntilMs = now + DianaRules.LOOTSHARE_MS
            return
        }
        DianaRules.dugMob(line)?.let { return onMob(it) }
        val parsed = DianaMessages.parseDrop(line) ?: return
        val drop = parsed.drop
        if (announced[drop.key]?.value() != true) return
        val lootshare = now < lootshareUntilMs
        // shortcut: no tracker or a lootshare (no lootshare since stats are kept) shows "?".
        val counts = DianaProfitModule.beforeDrop(drop.id, now)
        val amount = counts?.let { (it.first + 1).toString() } ?: "?"
        val since = counts?.second?.takeIf { !lootshare }?.toString() ?: "?"
        val price = ProfitItems.price(drop.id, DianaProfitModule.common.price.value())?.let(CoinFormat::coins)
        val text = DianaMessages.fill(
            messages[drop.key]?.value().orEmpty(), parsed.magicFind, amount, since, price ?: "?", parsed.percentage, lootshare,
        )
        diagnostics.event("DROP id=${drop.id} mf=${parsed.magicFind} ls=$lootshare amount=$amount since=$since price=${price ?: "none"}")
        if (text.isNotBlank() && chat.value()) PlayerAlerts.chat(text)
        if (title.value()) {
            TitleAlertStack.show(
                Component.literal("${drop.color}§l${drop.name}${if (lootshare) " (LS)" else ""}!"),
                price?.let { Component.literal("§6$it coins") }, 25, 0, 35,
            )
        }
        if (text.isNotBlank() && party.value()) OutgoingChat.party(DianaMessages.partyText(text))
    }

    private fun onMob(mob: String) {
        if (!mobsSince.value()) return
        val key = DianaMessages.rareMobSince(mob) ?: return
        // The tracker restarts the stat on this same line, after this; the rare mob itself counts too.
        val before = DianaProfitModule.since(key) ?: return
        diagnostics.event("MOB mob=$mob since=$before")
        ChatNotice.sendGold(DianaMessages.mobsSinceText(mob, before + 1))
    }
}
