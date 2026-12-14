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
    settings.availabilityNotices,
    settings.supplyMessages,
    settings.showTimerHud,
    settings.timerCompletionAlert,
    settings.timerCompletionChat,
    settings.timerCompletionTitle,
    settings.timerCompletionSound,
    settings.timerCompletionText,
    settings.timerTitleDurationTicks,
    settings.customWindowIcon,
    settings.friendsAutofill,
    settings.clearFriends,
    settings.enterConfirmsSigns,
    settings.petCandyNumber,
    settings.skillLevelNumber,
    settings.callAutofill,
    settings.modUserIcon,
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
            SettingGroup("Click GUI", settings.availabilityNotices, settings.supplyMessages),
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
            SettingGroup("Window", settings.customWindowIcon),
            SettingGroup("Autofill", settings.friendsAutofill, settings.clearFriends, settings.callAutofill),
            SettingGroup("Menus", settings.enterConfirmsSigns, settings.petCandyNumber, settings.skillLevelNumber),
            SettingGroup("Community", settings.modUserIcon, settings.openDiscord),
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
        val modUserIcon = BooleanSetting("Mod User Icon", true)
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

    /** Swaps the game window and taskbar icon for the GeilerAddons logo. */
    fun customWindowIcon(): BooleanSetting = settings.customWindowIcon

    /** Tab-completes remembered friend names in player commands; see `friends/FriendsAutofill`. */
    fun friendsAutofill(): BooleanSetting = settings.friendsAutofill

    fun enterConfirmsSigns(): BooleanSetting = settings.enterConfirmsSigns

    fun petCandyNumber(): BooleanSetting = settings.petCandyNumber

    fun skillLevelNumber(): BooleanSetting = settings.skillLevelNumber

    fun callAutofill(): BooleanSetting = settings.callAutofill

    fun modUserIcon(): BooleanSetting = settings.modUserIcon

    override fun settingTooltip(setting: geiler.addons.client.module.Setting): String? =
        if (setting === settings.modUserIcon) {
            "Show the GeilerAddons icon before mod users' names in nametags, tab list, and chat."
        } else null

    override fun showsToggleControl(): Boolean = false

    override fun showsKeybindControl(): Boolean = false
}
