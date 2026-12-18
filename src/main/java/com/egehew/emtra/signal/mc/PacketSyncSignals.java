package com.egehew.emtra.signal.mc;

import com.egehew.emtra.signal.SignalAspectConfig;
import com.egehew.emtra.signal.SignalModelIds;
import com.egehew.emtra.signal.SignalSnapshot;
import com.egehew.emtra.signal.SignalState;
import com.egehew.emtra.signal.SignalType;
import org.mtr.core.data.Position;
import org.mtr.mapping.registry.PacketHandler;
import org.mtr.mapping.tool.PacketBufferReceiver;
import org.mtr.mapping.tool.PacketBufferSender;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** S2C packet syncing EMTRA signal enabled flag, signal blocks/colors/occupancy, and boundary states to clients. */
public final class PacketSyncSignals extends PacketHandler {

	private final boolean enabled;
	private final boolean fullTopology;
	private final List<EmtraSignalClientHooks.SyncedBoundary> boundaries;
	private final List<EmtraSignalClientHooks.SyncedGroup> groups;
	private final Map<String, UUID> railSingleGroups;

	public PacketSyncSignals(PacketBufferReceiver receiver) {
		this.enabled = receiver.readBoolean();
		this.fullTopology = receiver.readBoolean();
		final int boundaryCount = receiver.readInt();
		this.boundaries = new ArrayList<>(Math.max(0, boundaryCount));
		for (int i = 0; i < boundaryCount; i++) {
			final UUID id = readUuid(receiver);
			final String railId = receiver.readString();
			final Position p1 = new Position(receiver.readLong(), receiver.readLong(), receiver.readLong());
			final Position p2 = new Position(receiver.readLong(), receiver.readLong(), receiver.readLong());
			final double pos = receiver.readDouble();
			final boolean hasF = receiver.readBoolean();
			final SignalType typeF = SignalType.fromOrdinal(receiver.readInt());
			final SignalState stateF = SignalState.fromOrdinal(receiver.readInt());
			final String modelF = SignalModelIds.normalize(receiver.readString());
			final String aspectF = SignalAspectConfig.normalize(receiver.readString());
			final UUID groupF = readNullableUuid(receiver);
			final boolean hasB = receiver.readBoolean();
			final SignalType typeB = SignalType.fromOrdinal(receiver.readInt());
			final SignalState stateB = SignalState.fromOrdinal(receiver.readInt());
			final String modelB = SignalModelIds.normalize(receiver.readString());
			final String aspectB = SignalAspectConfig.normalize(receiver.readString());
			final UUID groupB = readNullableUuid(receiver);
			final long[] fBoxes = readLongArray(receiver);
			final long[] bBoxes = readLongArray(receiver);
			boundaries.add(new EmtraSignalClientHooks.SyncedBoundary(
					id, railId, p1, p2, pos,
					hasF, typeF, stateF, modelF, aspectF, groupF,
					hasB, typeB, stateB, modelB, aspectB, groupB,
					fBoxes, bBoxes
			));
		}

		final int groupCount = receiver.readInt();
		this.groups = new ArrayList<>(Math.max(0, groupCount));
		for (int i = 0; i < groupCount; i++) {
			final UUID id = readUuid(receiver);
			final int colorOrd = receiver.readInt();
			final boolean occ = receiver.readBoolean();
			final boolean res = receiver.readBoolean();
			final boolean ato = receiver.readBoolean();
			groups.add(new EmtraSignalClientHooks.SyncedGroup(id, colorOrd, occ, res, ato));
		}

		final int railCount = receiver.readInt();
		this.railSingleGroups = new HashMap<>(Math.max(0, railCount * 2));
		for (int i = 0; i < railCount; i++) {
			final String railId = receiver.readString();
			final UUID groupId = readUuid(receiver);
			railSingleGroups.put(railId, groupId);
		}
	}

	public PacketSyncSignals(boolean enabled, boolean fullTopology, SignalSnapshot snapshot) {
		this.enabled = enabled;
		this.fullTopology = fullTopology;
		this.boundaries = new ArrayList<>(snapshot.boundaries.size());
		for (final SignalSnapshot.BoundaryView view : snapshot.boundaries) {
			this.boundaries.add(new EmtraSignalClientHooks.SyncedBoundary(
					view.id, view.railId, view.pos1, view.pos2, view.position,
					view.hasForward, view.typeForward, view.stateForward, view.modelIdForward, view.aspectConfigForward, view.groupForward,
					view.hasBackward, view.typeBackward, view.stateBackward, view.modelIdBackward, view.aspectConfigBackward, view.groupBackward,
					view.forwardBoxPositions, view.backwardBoxPositions
			));
		}
		this.groups = new ArrayList<>(snapshot.groups.size());
		for (final SignalSnapshot.GroupView gv : snapshot.groups) {
			this.groups.add(new EmtraSignalClientHooks.SyncedGroup(gv.id, gv.color.ordinal(), gv.occupied, gv.reserved, gv.atoZone));
		}
		this.railSingleGroups = fullTopology ? new HashMap<>(snapshot.railSingleGroups) : new HashMap<>();
	}

	@Override
	public void write(PacketBufferSender sender) {
		sender.writeBoolean(enabled);
		sender.writeBoolean(fullTopology);
		sender.writeInt(boundaries.size());
		for (final EmtraSignalClientHooks.SyncedBoundary b : boundaries) {
			writeUuid(sender, b.id);
			sender.writeString(b.railId);
			sender.writeLong(b.pos1.getX());
			sender.writeLong(b.pos1.getY());
			sender.writeLong(b.pos1.getZ());
			sender.writeLong(b.pos2.getX());
			sender.writeLong(b.pos2.getY());
			sender.writeLong(b.pos2.getZ());
			sender.writeDouble(b.position);
			sender.writeBoolean(b.hasForward);
			sender.writeInt(b.typeForward.ordinal());
			sender.writeInt(b.stateForward.ordinal());
			sender.writeString(b.modelIdForward);
			sender.writeString(b.aspectConfigForward);
			writeNullableUuid(sender, b.groupForward);
			sender.writeBoolean(b.hasBackward);
			sender.writeInt(b.typeBackward.ordinal());
			sender.writeInt(b.stateBackward.ordinal());
			sender.writeString(b.modelIdBackward);
			sender.writeString(b.aspectConfigBackward);
			writeNullableUuid(sender, b.groupBackward);
			writeLongArray(sender, b.forwardBoxPositions);
			writeLongArray(sender, b.backwardBoxPositions);
		}

		sender.writeInt(groups.size());
		for (final EmtraSignalClientHooks.SyncedGroup g : groups) {
			writeUuid(sender, g.id);
			sender.writeInt(g.colorOrdinal);
			sender.writeBoolean(g.occupied);
			sender.writeBoolean(g.reserved);
			sender.writeBoolean(g.atoZone);
		}

		sender.writeInt(railSingleGroups.size());
		for (final Map.Entry<String, UUID> entry : railSingleGroups.entrySet()) {
			sender.writeString(entry.getKey());
			writeUuid(sender, entry.getValue());
		}
	}

	@Override
	public void runClient() {
		final EmtraSignalClientHooks.SyncHandler handler = EmtraSignalClientHooks.syncHandler;
		if (handler != null) {
			handler.onSync(enabled, fullTopology, boundaries, groups, railSingleGroups);
		}
	}

	private static void writeUuid(PacketBufferSender sender, UUID uuid) {
		sender.writeLong(uuid.getMostSignificantBits());
		sender.writeLong(uuid.getLeastSignificantBits());
	}

	private static UUID readUuid(PacketBufferReceiver receiver) {
		return new UUID(receiver.readLong(), receiver.readLong());
	}

	private static void writeNullableUuid(PacketBufferSender sender, @Nullable UUID uuid) {
		sender.writeBoolean(uuid != null);
		if (uuid != null) {
			writeUuid(sender, uuid);
		}
	}

	@Nullable
	private static UUID readNullableUuid(PacketBufferReceiver receiver) {
		return receiver.readBoolean() ? readUuid(receiver) : null;
	}

	private static void writeLongArray(PacketBufferSender sender, long[] arr) {
		sender.writeInt(arr.length);
		for (final long v : arr) {
			sender.writeLong(v);
		}
	}

	private static long[] readLongArray(PacketBufferReceiver receiver) {
		final int len = receiver.readInt();
		final long[] arr = new long[Math.max(0, len)];
		for (int i = 0; i < arr.length; i++) {
			arr[i] = receiver.readLong();
		}
		return arr;
	}
}
