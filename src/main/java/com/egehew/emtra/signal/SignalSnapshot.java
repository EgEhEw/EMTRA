package com.egehew.emtra.signal;

import org.mtr.core.data.Position;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Immutable thread-safe snapshot published by {@link EmtraSignalNetwork} at the end of a simulator tick,
 * consumed by the Minecraft server thread (BlockEntities + client sync packets) without locking.
 */
public final class SignalSnapshot {

	public static final SignalSnapshot EMPTY = new SignalSnapshot(
			0L, 0L,
			Collections.emptyMap(),
			Collections.emptyList(),
			Collections.emptyList(),
			Collections.emptyMap()
	);

	public final long topologyRevision;
	public final long stateRevision;
	public final Map<Long, BoxState> boxStates;
	public final List<BoundaryView> boundaries;
	public final List<GroupView> groups;
	public final Map<String, UUID> railSingleGroups;

	public SignalSnapshot(
			long topologyRevision,
			long stateRevision,
			Map<Long, BoxState> boxStates,
			List<BoundaryView> boundaries,
			List<GroupView> groups,
			Map<String, UUID> railSingleGroups
	) {
		this.topologyRevision = topologyRevision;
		this.stateRevision = stateRevision;
		this.boxStates = boxStates;
		this.boundaries = boundaries;
		this.groups = groups;
		this.railSingleGroups = railSingleGroups;
	}

	@Nullable
	public BoxState getBoxState(long boxPosLong) {
		return boxStates.get(boxPosLong);
	}

	public static final class BoxState {
		public final UUID boundaryId;
		public final String railId;
		public final Position pos1;
		public final Position pos2;
		public final double distance;
		public final boolean forward;
		public final SignalType type;
		public final SignalState state;
		public final String modelId;
		public final String aspectConfig;
		public final boolean dual;

		public BoxState(UUID boundaryId, String railId, Position pos1, Position pos2, double distance,
						boolean forward, SignalType type, SignalState state, @Nullable String modelId,
						@Nullable String aspectConfig, boolean dual) {
			this.boundaryId = boundaryId;
			this.railId = railId;
			this.pos1 = pos1;
			this.pos2 = pos2;
			this.distance = distance;
			this.forward = forward;
			this.type = type;
			this.state = state;
			this.modelId = SignalModelIds.normalize(modelId);
			this.aspectConfig = SignalAspectConfig.normalize(aspectConfig);
			this.dual = dual;
		}
	}

	public static final class BoundaryView {
		public final UUID id;
		public final String railId;
		public final Position pos1;
		public final Position pos2;
		public final double position;
		public final boolean hasForward;
		public final SignalType typeForward;
		public final SignalState stateForward;
		public final String modelIdForward;
		public final String aspectConfigForward;
		@Nullable
		public final UUID groupForward;
		public final boolean hasBackward;
		public final SignalType typeBackward;
		public final SignalState stateBackward;
		public final String modelIdBackward;
		public final String aspectConfigBackward;
		@Nullable
		public final UUID groupBackward;
		public final long[] forwardBoxPositions;
		public final long[] backwardBoxPositions;

		public BoundaryView(
				UUID id, String railId, Position pos1, Position pos2, double position,
				boolean hasForward, SignalType typeForward, SignalState stateForward, @Nullable String modelIdForward, @Nullable String aspectConfigForward, @Nullable UUID groupForward,
				boolean hasBackward, SignalType typeBackward, SignalState stateBackward, @Nullable String modelIdBackward, @Nullable String aspectConfigBackward, @Nullable UUID groupBackward,
				long[] forwardBoxPositions, long[] backwardBoxPositions
		) {
			this.id = id;
			this.railId = railId;
			this.pos1 = pos1;
			this.pos2 = pos2;
			this.position = position;
			this.hasForward = hasForward;
			this.typeForward = typeForward;
			this.stateForward = stateForward;
			this.modelIdForward = SignalModelIds.normalize(modelIdForward);
			this.aspectConfigForward = SignalAspectConfig.normalize(aspectConfigForward);
			this.groupForward = groupForward;
			this.hasBackward = hasBackward;
			this.typeBackward = typeBackward;
			this.stateBackward = stateBackward;
			this.modelIdBackward = SignalModelIds.normalize(modelIdBackward);
			this.aspectConfigBackward = SignalAspectConfig.normalize(aspectConfigBackward);
			this.groupBackward = groupBackward;
			this.forwardBoxPositions = forwardBoxPositions;
			this.backwardBoxPositions = backwardBoxPositions;
		}
	}

	public static final class GroupView {
		public final UUID id;
		public final EdgeGroupColor color;
		public final boolean occupied;
		public final boolean reserved;
		public final boolean atoZone;

		public GroupView(UUID id, EdgeGroupColor color, boolean occupied, boolean reserved, boolean atoZone) {
			this.id = id;
			this.color = color;
			this.occupied = occupied;
			this.reserved = reserved;
			this.atoZone = atoZone;
		}
	}
}
