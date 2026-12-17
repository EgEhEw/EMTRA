package com.egehew.emtra.signal.mc;

import com.egehew.emtra.signal.EmtraSignals;
import org.mtr.mapping.holder.MinecraftServer;
import org.mtr.mapping.holder.ServerPlayerEntity;
import org.mtr.mapping.holder.Style;
import org.mtr.mapping.holder.Text;
import org.mtr.mapping.holder.TextFormatting;
import org.mtr.mapping.mapper.TextHelper;
import org.mtr.mapping.registry.PacketHandler;
import org.mtr.mapping.tool.PacketBufferReceiver;
import org.mtr.mapping.tool.PacketBufferSender;

/** C2S packet sent when the player selects EMTRA or Vanilla MTR signalling in the world protection prompt. */
public final class PacketResolveSignalConflict extends PacketHandler {

	private final boolean useEmtraSignals;

	public PacketResolveSignalConflict(PacketBufferReceiver receiver) {
		this.useEmtraSignals = receiver.readBoolean();
	}

	public PacketResolveSignalConflict(boolean useEmtraSignals) {
		this.useEmtraSignals = useEmtraSignals;
	}

	@Override
	public void write(PacketBufferSender sender) {
		sender.writeBoolean(useEmtraSignals);
	}

	@Override
	public void runServer(MinecraftServer server, ServerPlayerEntity player) {
		if (!EmtraSignalServerSync.canPlayerChangeSignalMode(server, player)) {
			return;
		}
		EmtraSignals.setWorldSignalMode(useEmtraSignals
				? EmtraSignals.WorldSignalMode.EMTRA
				: EmtraSignals.WorldSignalMode.MTR);
		EmtraSignalServerSync.markAllDirty();
		final String key = useEmtraSignals
				? "message.emtra.signal_conflict.chose_emtra"
				: "message.emtra.signal_conflict.chose_mtr";
		final TextFormatting color = useEmtraSignals ? TextFormatting.GREEN : TextFormatting.AQUA;
		player.sendMessage(Text.cast(TextHelper.setStyle(
				TextHelper.translatable(key),
				Style.getEmptyMapped().withColor(color)
		)), false);
	}
}
