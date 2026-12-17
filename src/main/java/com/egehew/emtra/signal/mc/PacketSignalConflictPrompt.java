package com.egehew.emtra.signal.mc;

import org.mtr.mapping.registry.PacketHandler;
import org.mtr.mapping.tool.PacketBufferReceiver;
import org.mtr.mapping.tool.PacketBufferSender;

/** S2C packet prompting the player when vanilla MTR signals are detected in the current save. */
public final class PacketSignalConflictPrompt extends PacketHandler {

	private final int mtrSignaledRailCount;
	private final int emtraBoundaryCount;

	public PacketSignalConflictPrompt(PacketBufferReceiver receiver) {
		this.mtrSignaledRailCount = receiver.readInt();
		this.emtraBoundaryCount = receiver.readInt();
	}

	public PacketSignalConflictPrompt(int mtrSignaledRailCount, int emtraBoundaryCount) {
		this.mtrSignaledRailCount = mtrSignaledRailCount;
		this.emtraBoundaryCount = emtraBoundaryCount;
	}

	@Override
	public void write(PacketBufferSender sender) {
		sender.writeInt(mtrSignaledRailCount);
		sender.writeInt(emtraBoundaryCount);
	}

	@Override
	public void runClient() {
		final EmtraSignalClientHooks.ConflictPromptOpener opener = EmtraSignalClientHooks.conflictPromptOpener;
		if (opener != null) {
			opener.open(mtrSignaledRailCount, emtraBoundaryCount);
		}
	}
}
