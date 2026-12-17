package com.egehew.emtra.fabric;

import com.egehew.emtra.EmtraMod;
import com.egehew.emtra.signal.mc.EmtraRegistry;
import net.fabricmc.api.ModInitializer;

public class EmtraFabric implements ModInitializer {
	@Override
	public void onInitialize() {
		EmtraMod.init();
		EmtraRegistry.init();
	}
}
