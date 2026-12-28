package geiler.addons.client.module.impl

import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleAction
import geiler.addons.client.module.NumberSetting
import geiler.addons.client.module.SettingGroup
import geiler.addons.client.module.TextSetting
import geiler.addons.client.update.ProjectLinks
import geiler.addons.client.utility.TimerCompletionPresentation
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.ConfirmLinkScreen

/** Mod-wide switches that belong to no single overlay. */
class GeneralModule private constructor(private val settings: Settings) : Module(
    "General",
    "Mod-wide settings for macros, island detection, updates, and the utility timer.",
    Category.MISCELLANEOUS,
    settings.chatTriggersInTextScreens,
    settings.checkForUpdates,
    settings.autoUpdate,
    settings.islandDetectionApi,
    settings.availabilityNotices, settings.subcategoryTiles,
    settings.supplyMessages,
    settings.showTimerHud,
    settings.timerCompletionAlert,
    settings.timerCompletionChat,
    settings.timerCompletionTitle,
    settings.timerCompletionSound,
    settings.timerCompletionText,
    settings.timerTitleDurationTicks,
    settings.customWindowIcon,
    settings.noPause,
    settings.friendsAutofill,
    settings.clearFriends,
    settings.enterConfirmsSigns,
    settings.petCandyNumber,
    settings.skillLevelNumber,
    settings.callAutofill,
    settings.marketAutofill,
    settings.syncIntervalMinutes,
    settings.shareCosmetics,
    settings.shareNames,
    settings.shareSize,
    settings.sharePrefix,
    settings.shareShitter,
    settings.clearShared,
    settings.showCosmetics,
    settings.showNames,
    settings.showSize,
    settings.modUserIcon,
    settings.showShitter,
    settings.openDiscord,
) {
    /** Chat feedback for /ga ep and /ga sb; the withdrawal itself is unaffected. */
    fun supplyMessagesEnabled(): Boolean = settings.supplyMessages.value()

    companion object {
        @JvmField
        val INSTANCE = GeneralModule(Settings())
    }

    init {
        group(
            SettingGroup("Macros", settings.chatTriggersInTextScreens),
            SettingGroup("Island Detection", settings.islandDetectionApi),
            SettingGroup("Updates", settings.checkForUpdates, settings.autoUpdate),
            SettingGroup("Click GUI", settings.subcategoryTiles, settings.availabilityNotices, settings.supplyMessages),
            SettingGroup.folded(
                "Timer Settings",
                settings.showTimerHud,
                settings.timerCompletionAlert,
                settings.timerCompletionChat,
                settings.timerCompletionTitle,
                settings.timerCompletionSound,
                settings.timerCompletionText,
                settings.timerTitleDurationTicks,
            ),
            SettingGroup("Window", settings.customWindowIcon, settings.noPause),
            SettingGroup("Autofill", settings.friendsAutofill, settings.clearFriends, settings.callAutofill, settings.marketAutofill),
            SettingGroup("Menus", settings.enterConfirmsSigns, settings.petCandyNumber, settings.skillLevelNumber),
            SettingGroup(
                "Share My Data",
                settings.syncIntervalMinutes,
                settings.shareCosmetics,
                settings.shareNames,
                settings.shareSize,
                settings.sharePrefix,
                settings.shareShitter,
                settings.clearShared,
            ),
            SettingGroup(
                "Show Other Players' Data",
                settings.showCosmetics,
                settings.showNames,
                settings.showSize,
                settings.modUserIcon,
                settings.showShitter,
            ),
            SettingGroup("Community", settings.openDiscord),
        )
    }

    /** Carrier keeps the module and its setting groups tied to the same setting instances. */
    private class Settings {
        /**
         * Off by default: a macro firing from chat while the player is typing would inject inputs
         * into whatever has the keyboard. Turning it on is the player's explicit choice.
         */
        val chatTriggersInTextScreens = BooleanSetting("Chat Triggers In Text Screens", false)
        val supplyMessages = BooleanSetting("Supply Command Messages", true)
        val checkForUpdates = BooleanSetting("Check for Updates", true)

        /** Off by default: it downloads and installs a new jar, so it only runs when the player turns it on. */
        val autoUpdate = BooleanSetting("Auto Update", false)

        /**
         * On by default. Every island-gated module depends on it, so turning it off makes those
         * modules inert; they now say so in chat rather than doing nothing in silence.
         */
        val islandDetectionApi = BooleanSetting("Island Detection API", true)
        val availabilityNotices = BooleanSetting("Show Availability Notices", true)
        val subcategoryTiles = BooleanSetting("Subcategory Tiles", true)
        val showTimerHud = BooleanSetting("Show Timer HUD", true)
        val timerCompletionAlert =
            BooleanSetting("Completion Alert", TimerCompletionPresentation.DEFAULT_MASTER_ALERT)
        val timerCompletionChat =
            BooleanSetting("Chat Alert", TimerCompletionPresentation.DEFAULT_CHAT_ENABLED)
        val timerCompletionTitle =
            BooleanSetting("Title Alert", TimerCompletionPresentation.DEFAULT_TITLE_ENABLED)
        val timerCompletionSound =
            BooleanSetting("Sound Alert", TimerCompletionPresentation.DEFAULT_SOUND_ENABLED)
        val timerCompletionText =
            TextSetting("Completion Text", TimerCompletionPresentation.DEFAULT_MESSAGE, 128)
        val customWindowIcon = BooleanSetting("Custom Window Icon", false)
        val noPause = BooleanSetting("No Pause", false)

        /** On by default: it only reads `/fl` and friend chat and adds Tab suggestions; nothing is sent. */
        val friendsAutofill = BooleanSetting("Friends Autofill", true)
        val clearFriends = ModuleAction(
            "Clear Friends",
            "Forget every remembered friend name.",
            Runnable { geiler.addons.client.friends.FriendsAutofill.clear() },
        )
        // Label renamed; the saved key stays "Enter Confirms Signs" so existing configs keep the value.
        val enterConfirmsSigns = BooleanSetting("Enter Confirms Signs", "Enter Confirms Menus", true)
        val petCandyNumber = BooleanSetting("Pet Candy Number", false)
        val skillLevelNumber = BooleanSetting("Skill Level Number", false)
        val callAutofill = BooleanSetting("Call Autofill", false)
        val marketAutofill = BooleanSetting("BZ & AH Autofill", false)
        /**
         * Ten sync switches, all off by default (see `sync/SyncService`): Share uploads your own data on the periodic
         * sync timer (and on clean exit if unpushed), Show applies other players' data. Turning any switch on starts
         * syncing right away. The icon's saved key stays "Mod User Icon"; it is the Show switch for the prefix.
         */
        val syncIntervalMinutes = NumberSetting(
            "Sync Interval (min)",
            geiler.addons.client.sync.SyncRules.MIN_INTERVAL_MINUTES.toFloat(),
            geiler.addons.client.sync.SyncRules.MAX_INTERVAL_MINUTES.toFloat(),
            geiler.addons.client.sync.SyncRules.DEFAULT_INTERVAL_MINUTES.toFloat(),
            true,
        )
        val shareCosmetics = BooleanSetting("Share Cosmetics", false)
        val shareNames = BooleanSetting("Share Player Names", false)
        val shareSize = BooleanSetting("Share Player Size", false)
        val sharePrefix = BooleanSetting("Share Mod User Icon", false)
        val shareShitter = BooleanSetting("Share Shitter List", false)
        val clearShared = ModuleAction(
            "Clear My Shared Data",
            "Switches every Share switch off and removes your cosmetics, name, size, icon and shitter reports from the shared list on the next sync (or when the game closes).",
            Runnable {
                geiler.addons.client.sync.SyncService.requestClear()
                geiler.addons.client.utility.ChatNotice.sendGold("§aYour shared data will be removed on the next sync (or when the game closes). All Share switches are off.")
            },
        )
        val showCosmetics = BooleanSetting("Show Cosmetics", false)
        val showNames = BooleanSetting("Show Player Names", false)
        val showSize = BooleanSetting("Show Player Size", false)
        val modUserIcon = BooleanSetting("Mod User Icon", "Show Mod User Icon", false)
        val showShitter = BooleanSetting("Show Shitter List", false)
        val openDiscord = ModuleAction(
            "Open Discord",
            "Open the official GeilerAddons Discord server.",
            Runnable { Minecraft.getInstance().gui.screen()?.let { ConfirmLinkScreen.confirmLinkNow(it, ProjectLinks.DISCORD_URL) } },
        )
        val timerTitleDurationTicks = NumberSetting(
            "Title Duration (ticks)",
            1f,
            600f,
            TimerCompletionPresentation.DEFAULT_TITLE_DURATION_TICKS.toFloat(),
            true,
        )
    }

    fun islandDetectionApi(): BooleanSetting = settings.islandDetectionApi

    /** Turns every Share switch off (used by "Clear My Shared Data"). */
    fun disableSharing() {
        for (setting in listOf(settings.shareCosmetics, settings.shareNames, settings.shareSize, settings.sharePrefix, settings.shareShitter)) {
            setting.setValue(false)
        }
        geiler.addons.client.config.ModConfig.markDirty()
    }

    /** Periodic read/write sync delay in minutes (3..60, default 3). */
    fun syncIntervalMinutes(): Int =
        geiler.addons.client.sync.SyncRules.clampIntervalMinutes(settings.syncIntervalMinutes.intValue())

    /** Categories whose own data is uploaded when changed. */
    fun shareToggles(): geiler.addons.client.sync.SyncRules.Toggles = geiler.addons.client.sync.SyncRules.Toggles(
        settings.shareCosmetics.value(),
        settings.shareNames.value(),
        settings.shareSize.value(),
        settings.sharePrefix.value(),
        settings.shareShitter.value(),
    )

    /** Categories whose other-player data is applied after the game-start read. */
    fun showToggles(): geiler.addons.client.sync.SyncRules.Toggles = geiler.addons.client.sync.SyncRules.Toggles(
        settings.showCosmetics.value(),
        settings.showNames.value(),
        settings.showSize.value(),
        settings.modUserIcon.value(),
        settings.showShitter.value(),
    )

    fun chatTriggersInTextScreens(): BooleanSetting = settings.chatTriggersInTextScreens

    fun checkForUpdates(): BooleanSetting = settings.checkForUpdates

    fun autoUpdate(): BooleanSetting = settings.autoUpdate

    fun availabilityNotices(): BooleanSetting = settings.availabilityNotices

    fun showTimerHud(): BooleanSetting = settings.showTimerHud

    fun timerCompletionAlert(): BooleanSetting = settings.timerCompletionAlert

    fun timerCompletionChat(): BooleanSetting = settings.timerCompletionChat

    fun timerCompletionTitle(): BooleanSetting = settings.timerCompletionTitle

    fun timerCompletionSound(): BooleanSetting = settings.timerCompletionSound

    fun timerCompletionText(): TextSetting = settings.timerCompletionText

    fun timerTitleDurationTicks(): NumberSetting = settings.timerTitleDurationTicks

    /** Click GUI categories open on their subcategories; off lists every module under section headings. */
    fun subcategoryTiles(): BooleanSetting = settings.subcategoryTiles

    /** Swaps the game window and taskbar icon for the GeilerAddons logo. */
    fun customWindowIcon(): BooleanSetting = settings.customWindowIcon

    /** Keeps the pause menu closed while the window is unfocused; see `MinecraftMacroMixin` and `MouseHandlerMixin`. */
    fun noPause(): BooleanSetting = settings.noPause

    /** Tab-completes remembered friend names in player commands; see `friends/FriendsAutofill`. */
    fun friendsAutofill(): BooleanSetting = settings.friendsAutofill

    fun enterConfirmsSigns(): BooleanSetting = settings.enterConfirmsSigns

    fun petCandyNumber(): BooleanSetting = settings.petCandyNumber

    fun skillLevelNumber(): BooleanSetting = settings.skillLevelNumber

    fun callAutofill(): BooleanSetting = settings.callAutofill

    fun marketAutofill(): BooleanSetting = settings.marketAutofill

    fun modUserIcon(): BooleanSetting = settings.modUserIcon

    override fun settingTooltip(setting: geiler.addons.client.module.Setting): String? = when {
        setting === settings.modUserIcon ->
            "Show the GeilerAddons icon before mod users' names in nametags, tab list, and chat."
        setting === settings.syncIntervalMinutes ->
            "Minutes between background sync checks (minimum 3 min). Writes only happen when your shared data changed."
        setting === settings.subcategoryTiles ->
            "Categories in the Modern Click GUI open on their subcategories. Off: all modules show at once under headings."
        setting === settings.noPause ->
            "Alt-tabbing or minimizing does not open the pause menu. The game ignores your mouse and keys until you return."
        setting === settings.marketAutofill ->
            "Tab-completes Bazaar items for /bz and /bazaar, and Auction House items for /ah and /ahs."
        else -> null
    }

    override fun showsToggleControl(): Boolean = false

    override fun showsKeybindControl(): Boolean = false
}
