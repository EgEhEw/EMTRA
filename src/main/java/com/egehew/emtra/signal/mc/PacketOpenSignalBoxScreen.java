package com.egehew.emtra.signal.mc;

import com.egehew.emtra.signal.SignalModelIds;
import com.egehew.emtra.signal.SignalState;
import com.egehew.emtra.signal.SignalType;
import org.mtr.mapping.holder.BlockPos;
import org.mtr.mapping.registry.PacketHandler;
import org.mtr.mapping.tool.PacketBufferReceiver;
import org.mtr.mapping.tool.PacketBufferSender;

import javax.annotation.Nullable;

/** S2C packet sent when a player right-clicks a {@link BlockSignalBox} with MTR's Brush to open its config screen. */
public final class PacketOpenSignalBoxScreen extends PacketHandler {

	private final long boxPosLong;
	private final SignalType signalType;
	private final String modelId;
	private final boolean hasTarget;
	private final boolean forward;
	private final SignalState signalState;

	public PacketOpenSignalBoxScreen(PacketBufferReceiver receiver) {
		this.boxPosLong = receiver.readLong();
		this.signalType = SignalType.fromOrdinal(receiver.readInt());
		this.modelId = SignalModelIds.normalize(receiver.readString());
		this.hasTarget = receiver.readBoolean();
		this.forward = receiver.readBoolean();
		this.signalState = SignalState.fromOrdinal(receiver.readInt());
	}

	public PacketOpenSignalBoxScreen(
			BlockPos boxPos,
			SignalType signalType,
			@Nullable String modelId,
			boolean hasTarget,
			boolean forward,
			SignalState signalState
	) {
		this.boxPosLong = boxPos.asLong();
		this.signalType = signalType == null ? SignalType.ENTRY_SIGNAL : signalType;
		this.modelId = SignalModelIds.normalize(modelId);
		this.hasTarget = hasTarget;
		this.forward = forward;
		this.signalState = signalState == null ? SignalState.INVALID : signalState;
	}

	@Override
	public void write(PacketBufferSender sender) {
		sender.writeLong(boxPosLong);
		sender.writeInt(signalType.ordinal());
		sender.writeString(modelId);
		sender.writeBoolean(hasTarget);
		sender.writeBoolean(forward);
		sender.writeInt(signalState.ordinal());
	}

	@Override
	public void runClient() {
		final EmtraSignalClientHooks.SignalBoxScreenOpener opener = EmtraSignalClientHooks.signalBoxScreenOpener;
		if (opener != null) {
			opener.open(BlockPos.fromLong(boxPosLong), signalType, modelId, hasTarget, forward, signalState);
		}
	}
}
