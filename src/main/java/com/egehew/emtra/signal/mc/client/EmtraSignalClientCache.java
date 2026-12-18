package com.egehew.emtra.signal.mc.client;

import com.egehew.emtra.signal.EdgeGroupColor;
import com.egehew.emtra.signal.SignalAspectConfig;
import com.egehew.emtra.signal.SignalConfig;
import com.egehew.emtra.signal.SignalModelIds;
import com.egehew.emtra.signal.SignalState;
import com.egehew.emtra.signal.SignalType;
import com.egehew.emtra.signal.mc.EmtraSignalClientHooks.SyncedBoundary;
import com.egehew.emtra.signal.mc.EmtraSignalClientHooks.SyncedGroup;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Client-side cache of synced EMTRA signal boundaries, block colors, occupancy, and live box states. */
public final class EmtraSignalClientCache {

	private static volatile boolean serverEnabled = SignalConfig.isCreateSignalsEnabled();
	private static volatile boolean receivedFromServer = false;

	private static volatile List<SyncedBoundary> allBoundaries = Collections.emptyList();
	private static volatile Map<String, List<SyncedBoundary>> boundariesByRail = Collections.emptyMap();
	private static volatile Map<UUID, SyncedGroup> groupsById = Collections.emptyMap();
	private static volatile Map<String, UUID> railSingleGroups = Collections.emptyMap();
	private static volatile Map<Long, BoxClientState> boxStateByPos = Collections.emptyMap();

	private EmtraSignalClientCache() {
	}

	public static boolean isActive() {
		return receivedFromServer ? serverEnabled : SignalConfig.isCreateSignalsEnabled();
	}

	public static void setLocalEnabledHint(boolean enabled) {
		serverEnabled = enabled;
	}

	public static void applySync(
			boolean enabled,
			boolean fullTopology,
			List<SyncedBoundary> boundaries,
			List<SyncedGroup> groups,
			Map<String, UUID> singleGroups
	) {
		serverEnabled = enabled;
		receivedFromServer = true;

		final Map<String, List<SyncedBoundary>> byRail = new HashMap<>();
		final Map<Long, BoxClientState> byBox = new HashMap<>();
		for (final SyncedBoundary b : boundaries) {
			byRail.computeIfAbsent(b.railId, ignored -> new ArrayList<>()).add(b);
			final boolean dual = b.hasForward && b.hasBackward;
			final SignalAspectConfig parsedF = SignalAspectConfig.fromCompactString(b.aspectConfigForward);
			final SignalAspectConfig parsedB = SignalAspectConfig.fromCompactString(b.aspectConfigBackward);
			for (final long boxPos : b.forwardBoxPositions) {
				byBox.put(boxPos, new BoxClientState(b.id, b.stateForward, b.typeForward, b.modelIdForward, b.aspectConfigForward, parsedF, true, dual, b.railId, b.position));
			}
			for (final long boxPos : b.backwardBoxPositions) {
				byBox.put(boxPos, new BoxClientState(b.id, b.stateBackward, b.typeBackward, b.modelIdBackward, b.aspectConfigBackward, parsedB, false, dual, b.railId, b.position));
			}
		}
		for (final List<SyncedBoundary> list : byRail.values()) {
			list.sort(Comparator.comparingDouble(b -> b.position));
		}

		final Map<UUID, SyncedGroup> byGroup = new HashMap<>(groups.size() * 2);
		for (final SyncedGroup g : groups) {
			byGroup.put(g.id, g);
		}

		allBoundaries = Collections.unmodifiableList(new ArrayList<>(boundaries));
		boundariesByRail = byRail;
		groupsById = byGroup;
		boxStateByPos = byBox;
		if (fullTopology) {
			railSingleGroups = new HashMap<>(singleGroups);
		}
	}

	public static void clear() {
		receivedFromServer = false;
		serverEnabled = SignalConfig.isCreateSignalsEnabled();
		allBoundaries = Collections.emptyList();
		boundariesByRail = Collections.emptyMap();
		groupsById = Collections.emptyMap();
		railSingleGroups = Collections.emptyMap();
		boxStateByPos = Collections.emptyMap();
	}

	public static List<SyncedBoundary> getAllBoundaries() {
		return allBoundaries;
	}

	public static List<SyncedBoundary> getBoundariesOnRail(String railId) {
		return boundariesByRail.getOrDefault(railId, Collections.emptyList());
	}

	@Nullable
	public static SyncedGroup getGroup(@Nullable UUID groupId) {
		return groupId == null ? null : groupsById.get(groupId);
	}

	@Nullable
	public static SyncedGroup getSingleGroupForRail(String railId) {
		final UUID id = railSingleGroups.get(railId);
		return id == null ? null : groupsById.get(id);
	}

	@Nullable
	public static BoxClientState getBoxState(long boxPosLong) {
		return boxStateByPos.get(boxPosLong);
	}

	/** Optimistically updates local client cache right after the player saves Signal Box / Aspect settings. */
	public static void updateLocalBoxSettings(long boxPosLong, SignalType type, @Nullable String modelId, @Nullable String aspectConfig) {
		final BoxClientState prev = boxStateByPos.get(boxPosLong);
		if (prev == null) {
			return;
		}
		final String safeAspect = SignalAspectConfig.normalize(aspectConfig);
		final SignalAspectConfig parsed = SignalAspectConfig.fromCompactString(safeAspect);
		final Map<Long, BoxClientState> updated = new HashMap<>(boxStateByPos);
		updated.put(boxPosLong, new BoxClientState(
				prev.boundaryId,
				prev.state,
				type == null ? prev.type : type,
				modelId,
				safeAspect,
				parsed,
				prev.forward,
				prev.dual,
				prev.railId,
				prev.distance
		));
		boxStateByPos = updated;
	}

	public static int getGroupRgb(SyncedGroup group) {
		return group.atoZone ? 0x00C8FF : EdgeGroupColor.fromOrdinal(group.colorOrdinal).rgb;
	}

	public static final class BoxClientState {
		public final UUID boundaryId;
		public final SignalState state;
		public final SignalType type;
		public final String modelId;
		public final String aspectConfig;
		public final SignalAspectConfig parsedAspectConfig;
		public final boolean forward;
		public final boolean dual;
		public final String railId;
		public final double distance;

		public BoxClientState(UUID boundaryId, SignalState state, SignalType type, @Nullable String modelId,
							  @Nullable String aspectConfig, SignalAspectConfig parsedAspectConfig,
							  boolean forward, boolean dual, String railId, double distance) {
			this.boundaryId = boundaryId;
			this.state = state;
			this.type = type;
			this.modelId = SignalModelIds.normalize(modelId);
			this.aspectConfig = SignalAspectConfig.normalize(aspectConfig);
			this.parsedAspectConfig = parsedAspectConfig == null ? SignalAspectConfig.DEFAULT : parsedAspectConfig;
			this.forward = forward;
			this.dual = dual;
			this.railId = railId;
			this.distance = distance;
		}
	}
}
