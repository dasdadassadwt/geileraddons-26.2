package geiler.addons.client.mixin;

import com.mojang.realmsclient.client.RealmsClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Realms caches one client for the session it was made with. */
@Mixin(RealmsClient.class)
public interface RealmsClientAccessor {
	@Accessor("realmsClientInstance")
	static void geileraddons$setInstance(RealmsClient client) {
		throw new AssertionError();
	}
}
