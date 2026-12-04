package geiler.addons.client.account

import com.mojang.authlib.minecraft.UserApiService
import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService
import com.mojang.realmsclient.client.RealmsClient
import com.mojang.realmsclient.gui.RealmsDataFetcher
import geiler.addons.client.mixin.MinecraftAccountAccessor
import geiler.addons.client.mixin.RealmsAvailabilityAccessor
import geiler.addons.client.mixin.RealmsClientAccessor
import net.minecraft.client.Minecraft
import net.minecraft.client.User
import net.minecraft.client.gui.screens.social.PlayerSocialManager
import net.minecraft.client.gui.screens.social.RemoteFriendListUpdateHandler
import net.minecraft.client.multiplayer.ProfileKeyPairManager
import net.minecraft.client.multiplayer.chat.report.ReportEnvironment
import net.minecraft.client.multiplayer.chat.report.ReportingContext
import net.minecraft.client.telemetry.ClientTelemetryManager
import net.minecraft.util.Util
import java.util.Optional
import java.util.concurrent.CompletableFuture
import java.util.function.Supplier

/**
 * Swaps the signed-in player outside any world, rebuilding everything `Minecraft` derived from the old session the way
 * its constructor does. Client thread only.
 */
object SessionSwitcher {
    private var authentication: YggdrasilAuthenticationService? = null

    fun inWorld(): Boolean = Minecraft.getInstance().let { it.level != null || it.connection != null }

    fun switchTo(account: LauncherAccounts.Account) {
        val client = Minecraft.getInstance()
        check(client.isSameThread && !inWorld()) { "Accounts can only be switched outside a world." }
        val access = client as MinecraftAccountAccessor
        val auth = authentication ?: YggdrasilAuthenticationService(access.`geileraddons$getProxy`()).also { authentication = it }
        // Build everything that can fail before anything old is closed.
        val user = User(account.name, account.id, account.token, Optional.empty(), Optional.empty())
        val api = auth.createUserApiService(account.token)
        val friends = auth.createFriendsService(account.token)
        val keys = ProfileKeyPairManager.create(api, user, client.gameDirectory.toPath())
        val telemetry = ClientTelemetryManager(client, api, user)

        access.`geileraddons$getRemoteFriendListUpdateHandler`().close()
        client.telemetryManager.close()

        access.`geileraddons$setUser`(user)
        access.`geileraddons$setUserApiService`(api)
        access.`geileraddons$setProfileFuture`(
            CompletableFuture.supplyAsync(
                Supplier { client.services().sessionService().fetchProfile(user.profileId, true) }, Util.nonCriticalIoPool(),
            ),
        )
        val properties = CompletableFuture.supplyAsync(
            Supplier { runCatching { api.fetchProperties() }.getOrDefault(UserApiService.OFFLINE_PROPERTIES) }, Util.nonCriticalIoPool(),
        )
        access.`geileraddons$setUserPropertiesFuture`(properties)
        val updates = RemoteFriendListUpdateHandler(friends, client)
        access.`geileraddons$setRemoteFriendListUpdateHandler`(updates)
        val social = PlayerSocialManager(client, api, friends, updates)
        access.`geileraddons$setPlayerSocialManager`(social)
        access.`geileraddons$setTelemetryManager`(telemetry)
        access.`geileraddons$setProfileKeyPairManager`(keys)
        access.`geileraddons$setReportingContext`(ReportingContext.create(ReportEnvironment.local(), api))
        // Realms keeps its own client with the old session.
        RealmsClientAccessor.`geileraddons$setInstance`(null)
        RealmsAvailabilityAccessor.`geileraddons$setFuture`(null)
        access.`geileraddons$setRealmsDataFetcher`(RealmsDataFetcher(RealmsClient.getOrCreate(client)))
        properties.thenRunAsync({
            if (client.playerSocialManager === social && social.isFriendListEnabled) updates.start()
        }, client)
        client.prepareForMultiplayer()
    }
}
