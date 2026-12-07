package geiler.addons.client.access;

import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;

import java.util.List;

/** Runtime bridge for vanilla's sorted tab-list accessor. */
public interface PlayerTabOverlayAccess {
	List<PlayerInfo> geileraddons$getPlayerInfos();

	/** The tab list header, or null before the server sent one. */
	Component geileraddons$getHeader();

	/** The tab list footer, or null before the server sent one. */
	Component geileraddons$getFooter();
}
