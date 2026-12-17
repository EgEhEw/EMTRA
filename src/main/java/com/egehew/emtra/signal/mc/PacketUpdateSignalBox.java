package com.egehew.emtra.signal.mc;

import com.egehew.emtra.signal.SignalModelIds;
import com.egehew.emtra.signal.SignalType;
import org.mtr.mapping.holder.BlockEntity;
import org.mtr.mapping.holder.BlockPos;
import org.mtr.mapping.holder.MinecraftServer;
import org.mtr.mapping.holder.ServerPlayerEntity;
import org.mtr.mapping.holder.World;
import org.mtr.mapping.registry.PacketHandler;
import org.mtr.mapping.tool.PacketBufferReceiver;
import org.mtr.mapping.tool.PacketBufferSender;

import javax.annotation.Nullable;

/** C2S packet sent from {@code EmtraSignalBoxScreen} to update a Signal Box's Entry/Chain mode and custom track model ID. */
public final class PacketUpdateSignalBox extends PacketHandler {

	private final long boxPosLong;
	private final SignalType signalType;
	private final String modelId;

	public PacketUpdateSignalBox(PacketBufferReceiver receiver) {
		this.boxPosLong = receiver.readLong();
		this.signalType = SignalType.fromOrdinal(receiver.readInt());
		this.modelId = SignalModelIds.normalize(receiver.readString());
	}

	public PacketUpdateSignalBox(BlockPos boxPos, SignalType signalType, @Nullable String modelId) {
		this.boxPosLong = boxPos.asLong();
		this.signalType = signalType == null ? SignalType.ENTRY_SIGNAL : signalType;
		this.modelId = SignalModelIds.normalize(modelId);
	}

	@Override
	public void write(PacketBufferSender sender) {
		sender.writeLong(boxPosLong);
		sender.writeInt(signalType.ordinal());
		sender.writeString(modelId);
	}

	@Override
	public void runServer(MinecraftServer server, ServerPlayerEntity player) {
		final World world = World.cast(player.getServerWorld());
		final BlockPos pos = BlockPos.fromLong(boxPosLong);
		if (!world.isRegionLoaded(pos, pos)) {
			return;
		}
		final BlockEntity rawBe = world.getBlockEntity(pos);
		if (rawBe != null && rawBe.data instanceof BlockSignalBox.BlockEntity) {
			((BlockSignalBox.BlockEntity) rawBe.data).applySettings(world, signalType, modelId);
		}
	}
}
