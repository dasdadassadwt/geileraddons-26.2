package geiler.addons.client.mixin;

import com.mojang.realmsclient.RealmsAvailability;
import java.util.concurrent.CompletableFuture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Realms availability is checked once per session. */
@Mixin(RealmsAvailability.class)
public interface RealmsAvailabilityAccessor {
	@Accessor("future")
	static void geileraddons$setFuture(CompletableFuture<?> future) {
		throw new AssertionError();
	}
}
