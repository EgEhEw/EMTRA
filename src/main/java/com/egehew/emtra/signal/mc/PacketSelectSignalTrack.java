package com.egehew.emtra.signal.mc;

import org.mtr.core.data.Position;
import org.mtr.mapping.holder.Hand;
import org.mtr.mapping.holder.ItemStack;
import org.mtr.mapping.holder.MinecraftServer;
import org.mtr.mapping.holder.ServerPlayerEntity;
import org.mtr.mapping.holder.Style;
import org.mtr.mapping.holder.Text;
import org.mtr.mapping.holder.TextFormatting;
import org.mtr.mapping.mapper.TextHelper;
import org.mtr.mapping.registry.PacketHandler;
import org.mtr.mapping.tool.PacketBufferReceiver;
import org.mtr.mapping.tool.PacketBufferSender;

/** C2S packet sent when a player right-clicks an MTR rail (mid-rail or node) with {@link ItemSignalBox}. */
public final class PacketSelectSignalTrack extends PacketHandler {

	private final boolean mainHand;
	private final long x1, y1, z1;
	private final long x2, y2, z2;
	private final double distance;
	private final boolean forward;
	private final double pointX, pointY, pointZ;

	public PacketSelectSignalTrack(PacketBufferReceiver receiver) {
		this.mainHand = receiver.readBoolean();
		this.x1 = receiver.readLong();
		this.y1 = receiver.readLong();
		this.z1 = receiver.readLong();
		this.x2 = receiver.readLong();
		this.y2 = receiver.readLong();
		this.z2 = receiver.readLong();
		this.distance = receiver.readDouble();
		this.forward = receiver.readBoolean();
		this.pointX = receiver.readDouble();
		this.pointY = receiver.readDouble();
		this.pointZ = receiver.readDouble();
	}

	public PacketSelectSignalTrack(
			Hand hand,
			Position pos1,
			Position pos2,
			double distance,
			boolean forward,
			double pointX,
			double pointY,
			double pointZ
	) {
		this.mainHand = hand == Hand.getMainHandMapped();
		this.x1 = pos1.getX();
		this.y1 = pos1.getY();
		this.z1 = pos1.getZ();
		this.x2 = pos2.getX();
		this.y2 = pos2.getY();
		this.z2 = pos2.getZ();
		this.distance = distance;
		this.forward = forward;
		this.pointX = pointX;
		this.pointY = pointY;
		this.pointZ = pointZ;
	}

	@Override
	public void write(PacketBufferSender sender) {
		sender.writeBoolean(mainHand);
		sender.writeLong(x1);
		sender.writeLong(y1);
		sender.writeLong(z1);
		sender.writeLong(x2);
		sender.writeLong(y2);
		sender.writeLong(z2);
		sender.writeDouble(distance);
		sender.writeBoolean(forward);
		sender.writeDouble(pointX);
		sender.writeDouble(pointY);
		sender.writeDouble(pointZ);
	}

	@Override
	public void runServer(MinecraftServer minecraftServer, ServerPlayerEntity player) {
		final Hand hand = mainHand ? Hand.getMainHandMapped() : Hand.getOffHandMapped();
		final ItemStack stack = player.getStackInHand(hand);
		if (stack.isEmpty() || !(stack.getItem().data instanceof ItemSignalBox)) {
			return;
		}
		if (!Double.isFinite(distance) || distance < 0.0D || !Double.isFinite(pointX) || !Double.isFinite(pointY) || !Double.isFinite(pointZ)) {
			return;
		}
		final Position pos1 = new Position(x1, y1, z1);
		final Position pos2 = new Position(x2, y2, z2);
		ItemSignalBox.writeSelection(stack, pos1, pos2, distance, forward, pointX, pointY, pointZ);
		ItemSignalBox.markServerSelected(player.getUuid());
		player.sendMessage(Text.cast(TextHelper.setStyle(
				TextHelper.translatable("message.emtra.signal_box.target_set"),
				Style.getEmptyMapped().withColor(TextFormatting.AQUA)
		)), true);
	}
}
