package com.egehew.emtra.forge;

import com.egehew.emtra.screen.EmtraConfigScreen;
import com.egehew.emtra.signal.mc.client.EmtraSignalClient;
import net.minecraftforge.client.ConfigScreenHandler;
import net.minecraftforge.fml.ModLoadingContext;

/** Client-only setup: Signal Box renderer, track targeting, and Forge's "Config" button. */
final class EmtraForgeClient {

	private EmtraForgeClient() {
	}

	static void init() {
		EmtraSignalClient.init();
		ModLoadingContext.get().registerExtensionPoint(ConfigScreenHandler.ConfigScreenFactory.class,
				() -> new ConfigScreenHandler.ConfigScreenFactory((minecraft, parent) -> new EmtraConfigScreen(new org.mtr.mapping.holder.Screen(parent))));
	}
}
