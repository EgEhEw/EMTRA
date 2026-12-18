package com.egehew.emtra.signal.mc;

import com.egehew.emtra.signal.SignalAspectConfig;
import com.egehew.emtra.signal.SignalBoundary;
import com.egehew.emtra.signal.SignalModelIds;
import com.egehew.emtra.signal.SignalState;
import com.egehew.emtra.signal.SignalType;
import org.mtr.core.data.Position;
import org.mtr.mapping.holder.BlockPos;
import org.mtr.mapping.holder.Hand;
import org.mtr.mapping.holder.PlayerEntity;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Safe bridge from common classes ({@link ItemSignalBox}, {@link PacketSyncSignals}) into client-only code,
 * preventing dedicated servers from ever loading client classes.
 */
public final class EmtraSignalClientHooks {

	@FunctionalInterface
	public interface TrackSelectTrigger {
		boolean trySendSelection(PlayerEntity player, Hand hand);
	}

	@FunctionalInterface
	public interface SyncHandler {
		void onSync(boolean enabled, boolean fullTopology,
					List<SyncedBoundary> boundaries,
					List<SyncedGroup> groups,
					Map<String, UUID> railSingleGroups);
	}

	@FunctionalInterface
	public interface SignalBoxScreenOpener {
		void open(BlockPos boxPos, SignalType type, String modelId, String aspectConfig, int detectedAspects,
				  boolean openAspectDirectly, boolean hasTarget, boolean forward, SignalState state);
	}

	@FunctionalInterface
	public interface ConflictPromptOpener {
		void open(int mtrSignaledRailCount, int emtraBoundaryCount);
	}

	@Nullable
	public static volatile TrackSelectTrigger trackSelectTrigger;

	@Nullable
	public static volatile SyncHandler syncHandler;

	@Nullable
	public static volatile SignalBoxScreenOpener signalBoxScreenOpener;

	@Nullable
	public static volatile ConflictPromptOpener conflictPromptOpener;

	private EmtraSignalClientHooks() {
	}

	public static final class SyncedBoundary {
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

		public SyncedBoundary(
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

	public static final class SyncedGroup {
		public final UUID id;
		public final int colorOrdinal;
		public final boolean occupied;
		public final boolean reserved;
		public final boolean atoZone;

		public SyncedGroup(UUID id, int colorOrdinal, boolean occupied, boolean reserved, boolean atoZone) {
			this.id = id;
			this.colorOrdinal = colorOrdinal;
			this.occupied = occupied;
			this.reserved = reserved;
			this.atoZone = atoZone;
		}
	}
}
