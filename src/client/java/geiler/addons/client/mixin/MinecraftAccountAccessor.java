package geiler.addons.client.mixin;

import com.mojang.authlib.minecraft.UserApiService;
import com.mojang.authlib.yggdrasil.ProfileResult;
import com.mojang.realmsclient.gui.RealmsDataFetcher;
import java.net.Proxy;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.minecraft.client.gui.screens.social.PlayerSocialManager;
import net.minecraft.client.gui.screens.social.RemoteFriendListUpdateHandler;
import net.minecraft.client.multiplayer.ProfileKeyPairManager;
import net.minecraft.client.multiplayer.chat.report.ReportingContext;
import net.minecraft.client.telemetry.ClientTelemetryManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Everything {@code Minecraft} derives from the signed-in player, for the Account Switcher. */
@Mixin(Minecraft.class)
public interface MinecraftAccountAccessor {
	@Accessor("proxy")
	Proxy geileraddons$getProxy();

	@Mutable
	@Accessor("user")
	void geileraddons$setUser(User user);

	@Mutable
	@Accessor("userApiService")
	void geileraddons$setUserApiService(UserApiService service);

	@Mutable
	@Accessor("profileFuture")
	void geileraddons$setProfileFuture(CompletableFuture<ProfileResult> future);

	@Mutable
	@Accessor("userPropertiesFuture")
	void geileraddons$setUserPropertiesFuture(CompletableFuture<UserApiService.UserProperties> future);

	@Accessor("remoteFriendListUpdateHandler")
	RemoteFriendListUpdateHandler geileraddons$getRemoteFriendListUpdateHandler();

	@Mutable
	@Accessor("remoteFriendListUpdateHandler")
	void geileraddons$setRemoteFriendListUpdateHandler(RemoteFriendListUpdateHandler handler);

	@Mutable
	@Accessor("playerSocialManager")
	void geileraddons$setPlayerSocialManager(PlayerSocialManager manager);

	@Mutable
	@Accessor("telemetryManager")
	void geileraddons$setTelemetryManager(ClientTelemetryManager manager);

	@Mutable
	@Accessor("profileKeyPairManager")
	void geileraddons$setProfileKeyPairManager(ProfileKeyPairManager manager);

	@Mutable
	@Accessor("reportingContext")
	void geileraddons$setReportingContext(ReportingContext context);

	@Mutable
	@Accessor("realmsDataFetcher")
	void geileraddons$setRealmsDataFetcher(RealmsDataFetcher fetcher);
}
