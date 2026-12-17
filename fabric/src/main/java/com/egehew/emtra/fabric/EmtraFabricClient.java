package com.egehew.emtra.fabric;

import com.egehew.emtra.signal.mc.client.EmtraSignalClient;
import net.fabricmc.api.ClientModInitializer;

public class EmtraFabricClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		EmtraSignalClient.init();
	}
}
