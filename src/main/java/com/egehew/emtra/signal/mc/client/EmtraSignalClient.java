package com.egehew.emtra.signal.mc.client;

import com.egehew.emtra.EmtraMod;
import com.egehew.emtra.signal.EmtraPauseState;
import com.egehew.emtra.signal.EmtraSignals;
import com.egehew.emtra.signal.SignalAspectConfig;
import com.egehew.emtra.signal.SignalModelIds;
import com.egehew.emtra.signal.SignalType;
import com.egehew.emtra.signal.mc.EmtraRegistry;
import com.egehew.emtra.signal.mc.EmtraSignalClientHooks;
import com.egehew.emtra.signal.mc.PacketResolveSignalConflict;
import com.egehew.emtra.signal.mc.PacketToggleSignals;
import com.egehew.emtra.signal.mc.PacketUpdateSignalBox;
import org.mtr.mapping.holder.BlockPos;
import org.mtr.mapping.holder.Identifier;
import org.mtr.mapping.holder.MinecraftClient;
import org.mtr.mapping.holder.Screen;
import org.mtr.mapping.registry.RegistryClient;

/** Cross-loader client initialization for EMTRA's Signal Box renderer, track targeting, screens, and sync cache. */
public final class EmtraSignalClient {

	public static final RegistryClient REGISTRY_CLIENT = new RegistryClient(EmtraRegistry.REGISTRY);
	private static boolean initialized = false;

	private EmtraSignalClient() {
	}

	public static void init() {
		if (initialized) {
			return;
		}
		initialized = true;
		EmtraPauseState.markClientEnvironment();

		EmtraSignalClientHooks.trackSelectTrigger = EmtraSignalTargetingClient::trySendSelection;
		EmtraSignalClientHooks.syncHandler = EmtraSignalClientCache::applySync;
		EmtraSignalClientHooks.signalBoxScreenOpener = (boxPos, type, model, aspectConfig, detectedAspects, openAspectDirectly, hasTarget, forward, state) -> {
			final MinecraftClient client = MinecraftClient.getInstance();
			if (openAspectDirectly) {
				client.openScreen(new Screen(new EmtraSignalAspectScreen(
						null, boxPos, type, model, aspectConfig, detectedAspects, null
				)));
			} else {
				client.openScreen(new Screen(new EmtraSignalBoxScreen(
						boxPos, type, model, aspectConfig, detectedAspects, hasTarget, forward, state
				)));
			}
		};
		EmtraSignalClientHooks.conflictPromptOpener = (mtrRails, emtraBoundaries) -> {
			final MinecraftClient client = MinecraftClient.getInstance();
			if (client.getCurrentScreenMapped() == null) {
				client.openScreen(new Screen(new EmtraSignalConflictScreen(mtrRails, emtraBoundaries)));
			}
		};

		REGISTRY_CLIENT.setupPackets(new Identifier(EmtraMod.MOD_ID, "packet"));
		REGISTRY_CLIENT.registerBlockEntityRenderer(EmtraRegistry.SIGNAL_BOX_ENTITY, RenderSignalBox::new);
		REGISTRY_CLIENT.eventRegistryClient.registerEndClientTick(() -> {
			final MinecraftClient client = MinecraftClient.getInstance();
			if (client.getWorldMapped() != null) {
				EmtraPauseState.pollClientPaused(client.isPaused());
			}
			EmtraSignalTargetingClient.tick();
		});
		REGISTRY_CLIENT.eventRegistryClient.registerClientDisconnect(() -> {
			if (!EmtraSignals.hasActiveSimulators()) {
				EmtraPauseState.reset();
			}
			EmtraSignalClientCache.clear();
		});
		REGISTRY_CLIENT.init();
	}

	public static void sendToggleToServer(boolean enabled) {
		EmtraSignalClientCache.setLocalEnabledHint(enabled);
		if (MinecraftClient.getInstance().getWorldMapped() != null) {
			REGISTRY_CLIENT.sendPacketToServer(new PacketToggleSignals(enabled));
		}
	}

	public static void sendSignalBoxUpdate(BlockPos boxPos, SignalType type, String modelId, String aspectConfig) {
		final String safeModel = SignalModelIds.normalize(modelId);
		final String safeAspect = SignalAspectConfig.normalize(aspectConfig);
		EmtraSignalClientCache.updateLocalBoxSettings(boxPos.asLong(), type, safeModel, safeAspect);
		if (MinecraftClient.getInstance().getWorldMapped() != null) {
			REGISTRY_CLIENT.sendPacketToServer(new PacketUpdateSignalBox(boxPos, type, safeModel, safeAspect));
		}
	}

	public static void sendConflictDecisionToServer(boolean useEmtra) {
		EmtraSignalClientCache.setLocalEnabledHint(useEmtra);
		if (MinecraftClient.getInstance().getWorldMapped() != null) {
			REGISTRY_CLIENT.sendPacketToServer(new PacketResolveSignalConflict(useEmtra));
		}
	}
}
