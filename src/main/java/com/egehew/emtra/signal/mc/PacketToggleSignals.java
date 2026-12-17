package com.egehew.emtra.signal.mc;

import com.egehew.emtra.signal.SignalConfig;
import org.mtr.mapping.holder.MinecraftServer;
import org.mtr.mapping.holder.ServerPlayerEntity;
import org.mtr.mapping.registry.PacketHandler;
import org.mtr.mapping.tool.PacketBufferReceiver;
import org.mtr.mapping.tool.PacketBufferSender;

/** C2S packet allowing singleplayer hosts or server operators to toggle Create-style signals from the Config screen. */
public final class PacketToggleSignals extends PacketHandler {

	private final boolean enabled;

	public PacketToggleSignals(PacketBufferReceiver receiver) {
		this.enabled = receiver.readBoolean();
	}

	public PacketToggleSignals(boolean enabled) {
		this.enabled = enabled;
	}

	@Override
	public void write(PacketBufferSender sender) {
		sender.writeBoolean(enabled);
	}

	@Override
	public void runServer(MinecraftServer server, ServerPlayerEntity player) {
		if (player.hasPermissionLevel(2) || server.isHost(player.getGameProfile())) {
			SignalConfig.setCreateSignalsEnabled(enabled);
			EmtraSignalServerSync.markAllDirty();
		}
	}
}
