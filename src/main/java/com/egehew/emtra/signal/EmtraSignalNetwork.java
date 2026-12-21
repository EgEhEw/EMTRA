package com.egehew.emtra.signal;

import com.egehew.emtra.EmtraMod;
import com.egehew.emtra.duck.IRailEndpoints;
import com.egehew.emtra.duck.ISignalSiding;
import com.egehew.emtra.duck.ISignalVehicle;
import com.egehew.emtra.duck.ISignalVehicleExtraData;
import org.mtr.core.data.Data;
import org.mtr.core.data.PathData;
import org.mtr.core.data.Position;
import org.mtr.core.data.Rail;
import org.mtr.core.data.Siding;
import org.mtr.core.data.TransportMode;
import org.mtr.core.data.Vehicle;
import org.mtr.core.data.VehicleExtraData;
import org.mtr.core.tool.Angle;
import org.mtr.core.tool.Utilities;
import org.mtr.core.tool.Vector;
import org.mtr.libraries.com.google.gson.Gson;
import org.mtr.libraries.com.google.gson.GsonBuilder;
import org.mtr.libraries.com.google.gson.JsonArray;
import org.mtr.libraries.com.google.gson.JsonElement;
import org.mtr.libraries.com.google.gson.JsonObject;
import org.mtr.libraries.com.google.gson.JsonParser;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArraySet;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectImmutableList;

import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Create-style block signalling engine running per MTR {@code Simulator} (dimension).
 *
 * <p>All mutations and tick operations execute on the simulator thread; an immutable {@link SignalSnapshot}
 * is published at the end of each tick for lock-free reading by the Minecraft server thread.
 */
public final class EmtraSignalNetwork {

	/** Boundaries placed within this distance on the same rail merge into a single (dual or shared) boundary. */
	public static final double MERGE_DISTANCE = 0.6D;

	/** Nose stop margin before a signal boundary so a waiting train never leaks into the guarded block. */
	public static final double STOP_MARGIN = 0.5D;

	/** Lookahead when stopped at a platform or red signal (matches Create's {@code preDepartureLookAhead = 4.5}). */
	public static final double PRE_DEPARTURE_LOOKAHEAD = 4.5D;

	/**
	 * Maximum distance ahead of a train's front bumper at which it reserves the next block.
	 * Keeps fast MTR trains braking smoothly using their full {@code safeStoppingDistance}
	 * without prematurely locking blocks / flipping signals 60-150 blocks before the train arrives.
	 */
	private static final double MAX_ENTRY_RESERVE_DISTANCE = 6.0D;
	private static final double MAX_CHAIN_RESERVE_DISTANCE = 12.0D;

	/** Create-style alternate-platform branch signal penalties. */
	public static final int BRANCH_PENALTY_CLEAR = 0;
	public static final int BRANCH_PENALTY_YELLOW = 500;
	public static final int BRANCH_PENALTY_BLOCKED = 2000;

	private static final double EPS = 1.0E-3D;
	private static final double CROSSING_MAX_DY = 1.5D;
	private static final double NEARBY_COLOR_XZ_DIST = 18.0D;
	private static final double NEARBY_COLOR_Y_DIST = 6.0D;
	private static final double ANGLE_MATCH_TOLERANCE_DEG = 1.0D;
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	private final Map<UUID, SignalBoundary> boundaries = new LinkedHashMap<>();
	private final Map<Long, UUID> boxPosToBoundary = new HashMap<>();
	private final Map<String, List<SignalBoundary>> railBoundaries = new HashMap<>();
	private final Map<UUID, SignalGroup> groups = new LinkedHashMap<>();
	private final Map<String, UUID> railSingleGroup = new HashMap<>();

	/** Persistent chain reservations per vehicle: {@code vehicleId -> (groupId -> boundaryId)}. */
	private final Map<Long, Map<UUID, UUID>> vehicleChainReservations = new HashMap<>();

	/** Transient braking-distance reservations per vehicle: {@code vehicleId -> (groupId -> boundaryId)}. */
	private final Map<Long, Map<UUID, UUID>> vehicleBrakingReservations = new HashMap<>();

	/** Vehicles that were active during the latest {@link #beginTick(Data, long)} pass (for pruning dead reservations). */
	private final Set<Long> activeVehiclesThisTick = new HashSet<>();

	/** Chain reservations loaded from disk, resolved once {@link #rebuildGroups(Data)} builds the signal graph. */
	private final List<SavedChainReservation> pendingLoadedChainReservations = new ArrayList<>();

	private long currentTickMillis = 50L;
	private boolean topologyDirty = true;
	private boolean firstTickAfterLoad = true;
	private boolean saveDirty = false;
	private long topologyRevision = 0L;
	private long stateRevision = 0L;
	private int lastStateHash = 0;

	@Nullable
	private Path saveFile;

	private volatile SignalSnapshot latestSnapshot = SignalSnapshot.EMPTY;

	public EmtraSignalNetwork(@Nullable Path saveFile) {
		this.saveFile = saveFile;
	}

	public void setSaveFile(@Nullable Path saveFile) {
		this.saveFile = saveFile;
	}

	public boolean hasAnySignals() {
		return !boundaries.isEmpty();
	}

	public int getBoundaryCount() {
		return boundaries.size();
	}

	public int getGroupCount() {
		return groups.size();
	}

	public int getActiveReservationCount() {
		int total = 0;
		for (final Map<UUID, UUID> map : vehicleChainReservations.values()) {
			total += map.size();
		}
		for (final Map<UUID, UUID> map : vehicleBrakingReservations.values()) {
			total += map.size();
		}
		return total;
	}

	public SignalSnapshot getSnapshot() {
		return latestSnapshot;
	}

	public void markRailGraphDirty() {
		topologyDirty = true;
	}

	public void clearAllReservations() {
		vehicleChainReservations.clear();
		vehicleBrakingReservations.clear();
		for (final SignalGroup group : groups.values()) {
			group.clearTickState();
		}
		lastStateHash = 0;
	}

	public void clearVehicleReservations(long vehicleId) {
		final Map<UUID, UUID> chain = vehicleChainReservations.remove(vehicleId);
		final Map<UUID, UUID> braking = vehicleBrakingReservations.remove(vehicleId);
		if (chain != null) {
			for (final UUID groupId : chain.keySet()) {
				final SignalGroup g = groups.get(groupId);
				if (g != null && g.reservedByVehicleId == vehicleId) {
					g.reservedByVehicleId = 0L;
					g.reservedByBoundaryId = null;
				}
			}
		}
		if (braking != null) {
			for (final UUID groupId : braking.keySet()) {
				final SignalGroup g = groups.get(groupId);
				if (g != null && g.reservedByVehicleId == vehicleId) {
					g.reservedByVehicleId = 0L;
					g.reservedByBoundaryId = null;
				}
			}
		}
	}

	/**
	 * True if any {@link SignalGroup} covering {@code path[startIdx..endIdx]} is physically occupied
	 * or reserved by a vehicle other than {@code vehicleId}.
	 */
	public boolean isPathRangeBlocked(List<PathData> path, int startIdx, int endIdx, long vehicleId) {
		if (boundaries.isEmpty() || path == null || path.isEmpty()) {
			return false;
		}
		final int loIdx = Math.max(0, startIdx);
		final int hiIdx = Math.min(path.size() - 1, endIdx);
		for (int i = loIdx; i <= hiIdx; i++) {
			final PathData pd = path.get(i);
			final Rail rail = pd == null ? null : pd.getRail();
			if (rail == null) {
				continue;
			}
			final String hexId = rail.getHexId();
			final List<SignalBoundary> list = railBoundaries.get(hexId);
			if (list == null || list.isEmpty()) {
				final UUID groupId = railSingleGroup.get(hexId);
				final SignalGroup g = groupId == null ? null : groups.get(groupId);
				if (g != null && !g.atoZone && g.isOccupiedUnlessVehicle(vehicleId)) {
					return true;
				}
			} else {
				// Check every non-degenerate sub-segment on switch/approach rails (i < hiIdx).
				// On the final rail (i == hiIdx), stop at a facing exit signal in the exit half so a train
				// already past the platform's exit signal does not falsely block entering the empty platform.
				final double len = pd.getRailLength();
				final boolean trimAtExitSignal = (i == hiIdx);
				if (!pd.reversePositions) {
					final SignalBoundary first = list.get(0);
					if (first.position > EPS && isGroupBlockedUnless(first.getGroup(false), vehicleId)) {
						return true;
					}
					boolean stopped = trimAtExitSignal && first.hasBoxes(true) && first.position >= len * 0.5D;
					for (int b = 0; !stopped && b < list.size() - 1; b++) {
						final SignalBoundary curr = list.get(b);
						final SignalBoundary next = list.get(b + 1);
						if (next.position - curr.position > EPS && isGroupBlockedUnless(curr.getGroup(true), vehicleId)) {
							return true;
						}
						if (trimAtExitSignal && next.hasBoxes(true) && next.position >= len * 0.5D) {
							stopped = true;
						}
					}
					if (!stopped) {
						final SignalBoundary last = list.get(list.size() - 1);
						if (len - last.position > EPS && isGroupBlockedUnless(last.getGroup(true), vehicleId)) {
							return true;
						}
					}
				} else {
					final SignalBoundary last = list.get(list.size() - 1);
					if (len - last.position > EPS && isGroupBlockedUnless(last.getGroup(true), vehicleId)) {
						return true;
					}
					boolean stopped = trimAtExitSignal && last.hasBoxes(false) && last.position <= len * 0.5D;
					for (int b = list.size() - 1; !stopped && b > 0; b--) {
						final SignalBoundary curr = list.get(b);
						final SignalBoundary prev = list.get(b - 1);
						if (curr.position - prev.position > EPS && isGroupBlockedUnless(prev.getGroup(true), vehicleId)) {
							return true;
						}
						if (trimAtExitSignal && prev.hasBoxes(false) && prev.position <= len * 0.5D) {
							stopped = true;
						}
					}
					if (!stopped) {
						final SignalBoundary first = list.get(0);
						if (first.position > EPS && isGroupBlockedUnless(first.getGroup(false), vehicleId)) {
							return true;
						}
					}
				}
			}
		}
		return false;
	}

	private boolean isGroupBlockedUnless(@Nullable UUID groupId, long vehicleId) {
		final SignalGroup g = groupId == null ? null : groups.get(groupId);
		return g != null && !g.atoZone && g.isOccupiedUnlessVehicle(vehicleId);
	}

	/**
	 * Evaluates a candidate path branch {@code path[startIdx..endIdx]} using Create-style signalling penalties:
	 * <ul>
	 *   <li>{@link #BRANCH_PENALTY_BLOCKED} (2000): any non-ATO block (or intersecting crossing) is occupied/reserved
	 *       by another vehicle, or a facing entry/chain signal strictly before the platform exit is redstone-forced
	 *       {@code RED} or currently {@code RED} (unless solely held by {@code vehicleId}).</li>
	 *   <li>{@link #BRANCH_PENALTY_YELLOW} (500): a facing {@code CROSS_SIGNAL} strictly before the platform exit
	 *       shows {@code YELLOW} (partial downstream block).</li>
	 *   <li>{@link #BRANCH_PENALTY_CLEAR} (0): path is clear and green/ATO.</li>
	 * </ul>
	 */
	public int evaluateBranchSignalPenalty(List<PathData> path, int startIdx, int endIdx, long vehicleId) {
		if (boundaries.isEmpty() || path == null || path.isEmpty()) {
			return BRANCH_PENALTY_CLEAR;
		}
		if (isPathRangeBlocked(path, startIdx, endIdx, vehicleId)) {
			return BRANCH_PENALTY_BLOCKED;
		}
		int penalty = BRANCH_PENALTY_CLEAR;
		final int loIdx = Math.max(0, startIdx);
		final int hiIdx = Math.min(path.size() - 1, endIdx);
		for (int i = loIdx; i <= hiIdx; i++) {
			final PathData pd = path.get(i);
			final Rail rail = pd == null ? null : pd.getRail();
			if (rail == null) {
				continue;
			}
			final List<SignalBoundary> list = railBoundaries.get(rail.getHexId());
			if (list == null || list.isEmpty()) {
				continue;
			}
			final double len = pd.getRailLength();
			final boolean enteringForward = !pd.reversePositions;
			final boolean trimAtExitSignal = (i == hiIdx);
			for (final SignalBoundary boundary : list) {
				if (!boundary.hasBoxes(enteringForward)) {
					continue;
				}
				// On the final platform rail, ignore exit signals in the exit half (they guard leaving, not entering).
				if (trimAtExitSignal) {
					if (enteringForward && boundary.position >= len * 0.5D) {
						continue;
					}
					if (!enteringForward && boundary.position <= len * 0.5D) {
						continue;
					}
				}
				if (boundary.isForcedRed(enteringForward)) {
					return BRANCH_PENALTY_BLOCKED;
				}
				final SignalType type = boundary.getType(enteringForward);
				if (type == SignalType.ATO_SIGNAL) {
					continue;
				}
				final SignalState state = boundary.getState(enteringForward);
				if (state == SignalState.RED) {
					final UUID enteringGroupId = boundary.getGroup(enteringForward);
					final SignalGroup g = enteringGroupId == null ? null : groups.get(enteringGroupId);
					final boolean heldOnlyBySelf = g != null
							&& !g.isOccupiedUnlessVehicle(vehicleId)
							&& (g.occupyingVehicles.contains(vehicleId) || g.reservedByVehicleId == vehicleId);
					if (!heldOnlyBySelf) {
						return BRANCH_PENALTY_BLOCKED;
					}
				} else if (state == SignalState.YELLOW && type == SignalType.CROSS_SIGNAL) {
					penalty = Math.max(penalty, BRANCH_PENALTY_YELLOW);
				}
			}
		}
		return penalty;
	}

	/**
	 * Registers or updates a Signal Box at {@code boxPosLong} targeting {@code (pos1, pos2, distance, forward)}.
	 * If another boundary already exists within {@link #MERGE_DISTANCE} on the same rail, merges with it
	 * (enabling dual-sided or multi-box signals at the exact same point, matching Create).
	 */
	public SignalBoundary upsertSignalBox(
			long boxPosLong,
			Position rawPos1,
			Position rawPos2,
			double distance,
			boolean forward,
			SignalType type,
			boolean forcedRed
	) {
		return upsertSignalBox(boxPosLong, rawPos1, rawPos2, distance, forward, type, SignalModelIds.NONE_ID, forcedRed);
	}

	public SignalBoundary upsertSignalBox(
			long boxPosLong,
			Position rawPos1,
			Position rawPos2,
			double distance,
			boolean forward,
			SignalType type,
			@Nullable String modelId,
			boolean forcedRed
	) {
		return upsertSignalBox(boxPosLong, rawPos1, rawPos2, distance, forward, type, modelId, "", forcedRed);
	}

	public SignalBoundary upsertSignalBox(
			long boxPosLong,
			Position rawPos1,
			Position rawPos2,
			double distance,
			boolean forward,
			SignalType type,
			@Nullable String modelId,
			@Nullable String aspectConfig,
			boolean forcedRed
	) {
		final String safeModel = SignalModelIds.normalize(modelId);
		final String safeAspect = SignalAspectConfig.normalize(aspectConfig);
		// Remove previous binding if this block pos was already registered elsewhere.
		final UUID existingId = boxPosToBoundary.get(boxPosLong);
		if (existingId != null) {
			final SignalBoundary existing = boundaries.get(existingId);
			if (existing != null) {
				final Boolean prevSide = existing.findSideOfBox(boxPosLong);
				final Position ord1 = rawPos1.compareTo(rawPos2) <= 0 ? rawPos1 : rawPos2;
				final Position ord2 = rawPos1.compareTo(rawPos2) <= 0 ? rawPos2 : rawPos1;
				if (existing.pos1.equals(ord1) && existing.pos2.equals(ord2)
						&& Math.abs(existing.position - distance) <= MERGE_DISTANCE
						&& prevSide != null && prevSide == forward) {
					boolean changed = existing.setBoxPower(boxPosLong, forcedRed);
					if (existing.getType(forward) != type) {
						existing.setType(forward, type);
						changed = true;
						topologyDirty = true;
					}
					if (!safeModel.isEmpty() && !existing.getModelId(forward).equals(safeModel)) {
						existing.setModelId(forward, safeModel);
						changed = true;
					}
					if (!safeAspect.isEmpty() && !existing.getAspectConfig(forward).equals(safeAspect)) {
						existing.setAspectConfig(forward, safeAspect);
						changed = true;
					}
					if (changed) {
						saveDirty = true;
						lastStateHash = 0;
					}
					return existing;
				}
				removeSignalBox(boxPosLong);
			}
		}

		final Position ord1 = rawPos1.compareTo(rawPos2) <= 0 ? rawPos1 : rawPos2;
		final Position ord2 = rawPos1.compareTo(rawPos2) <= 0 ? rawPos2 : rawPos1;
		final String railId = org.mtr.core.data.TwoPositionsBase.getHexIdRaw(ord1, ord2);

		SignalBoundary target = null;
		double bestDist = Double.MAX_VALUE;
		for (final SignalBoundary candidate : boundaries.values()) {
			if (candidate.railId.equals(railId)) {
				final double diff = Math.abs(candidate.position - distance);
				if (diff <= MERGE_DISTANCE && diff < bestDist) {
					bestDist = diff;
					target = candidate;
				}
			}
		}

		if (target == null) {
			target = new SignalBoundary(UUID.randomUUID(), ord1, ord2, distance);
			boundaries.put(target.id, target);
		}
		target.putBox(boxPosLong, forward, type, safeModel, safeAspect, forcedRed);
		boxPosToBoundary.put(boxPosLong, target.id);
		topologyDirty = true;
		saveDirty = true;
		return target;
	}

	public boolean removeSignalBox(long boxPosLong) {
		final UUID boundaryId = boxPosToBoundary.remove(boxPosLong);
		if (boundaryId == null) {
			return false;
		}
		final SignalBoundary boundary = boundaries.get(boundaryId);
		if (boundary == null) {
			return false;
		}
		boundary.removeBox(boxPosLong);
		if (!boundary.hasAnyBoxes()) {
			boundaries.remove(boundaryId);
		}
		topologyDirty = true;
		saveDirty = true;
		return true;
	}

	@Nullable
	public SignalType cycleSignalType(long boxPosLong) {
		final UUID boundaryId = boxPosToBoundary.get(boxPosLong);
		if (boundaryId == null) {
			return null;
		}
		final SignalBoundary boundary = boundaries.get(boundaryId);
		if (boundary == null) {
			return null;
		}
		final SignalType next = boundary.cycleTypeForBox(boxPosLong);
		if (next != null) {
			topologyDirty = true;
			saveDirty = true;
		}
		return next;
	}

	public boolean updateSignalBoxSettings(long boxPosLong, SignalType type, @Nullable String modelId) {
		return updateSignalBoxSettings(boxPosLong, type, modelId, null);
	}

	public boolean updateSignalBoxSettings(long boxPosLong, SignalType type, @Nullable String modelId, @Nullable String aspectConfig) {
		final UUID boundaryId = boxPosToBoundary.get(boxPosLong);
		if (boundaryId == null) {
			return false;
		}
		final SignalBoundary boundary = boundaries.get(boundaryId);
		if (boundary == null) {
			return false;
		}
		final Boolean side = boundary.findSideOfBox(boxPosLong);
		if (side == null) {
			return false;
		}
		boolean changed = false;
		final SignalType safeType = type == null ? SignalType.ENTRY_SIGNAL : type;
		final String safeModel = SignalModelIds.normalize(modelId);
		if (boundary.getType(side) != safeType) {
			boundary.setType(side, safeType);
			topologyDirty = true;
			changed = true;
		}
		if (!boundary.getModelId(side).equals(safeModel)) {
			boundary.setModelId(side, safeModel);
			changed = true;
		}
		if (aspectConfig != null) {
			final String safeAspect = SignalAspectConfig.normalize(aspectConfig);
			if (!boundary.getAspectConfig(side).equals(safeAspect)) {
				boundary.setAspectConfig(side, safeAspect);
				changed = true;
			}
		}
		if (changed) {
			saveDirty = true;
			lastStateHash = 0;
		}
		return changed;
	}

	public void setSignalBoxPower(long boxPosLong, boolean powered) {
		final UUID boundaryId = boxPosToBoundary.get(boxPosLong);
		if (boundaryId == null) {
			return;
		}
		final SignalBoundary boundary = boundaries.get(boundaryId);
		if (boundary != null && boundary.setBoxPower(boxPosLong, powered)) {
			saveDirty = true;
		}
	}

	@Nullable
	public SignalBoundary getBoundaryForBox(long boxPosLong) {
		final UUID id = boxPosToBoundary.get(boxPosLong);
		return id == null ? null : boundaries.get(id);
	}

	@Nullable
	public SignalGroup getGroup(UUID groupId) {
		return groups.get(groupId);
	}

	public Map<UUID, SignalBoundary> getBoundariesView() {
		return Collections.unmodifiableMap(boundaries);
	}

	public Map<UUID, SignalGroup> getGroupsView() {
		return Collections.unmodifiableMap(groups);
	}

	@Nullable
	public UUID getGroupAt(String railId, double canonicalDist) {
		final List<SignalBoundary> list = railBoundaries.get(railId);
		if (list == null || list.isEmpty()) {
			return railSingleGroup.get(railId);
		}
		for (final SignalBoundary boundary : list) {
			if (canonicalDist < boundary.position) {
				return boundary.getGroup(false);
			}
		}
		return list.get(list.size() - 1).getGroup(true);
	}

	/**
	 * Rebuilds all {@link SignalGroup}s, diamond-crossing intersections, graph colors, and
	 * {@link SignalType#CROSS_SIGNAL} chained exits from current rails and boundaries.
	 */
	public void rebuildGroups(Data data) {
		topologyDirty = false;
		railBoundaries.clear();
		groups.clear();
		railSingleGroup.clear();
		vehicleChainReservations.clear();
		vehicleBrakingReservations.clear();

		// 1. Index boundaries onto existing rails and clamp positions.
		final List<SignalBoundary> validBoundaries = new ArrayList<>();
		for (final SignalBoundary boundary : boundaries.values()) {
			boundary.resetGraphData();
			final Rail rail = data.railIdMap.get(boundary.railId);
			if (rail == null || rail.getTransportMode().continuousMovement) {
				boundary.setState(true, SignalState.INVALID);
				boundary.setState(false, SignalState.INVALID);
				continue;
			}
			final double len = rail.railMath.getLength();
			if (boundary.position < 0.0D) {
				boundary.position = 0.0D;
			} else if (boundary.position > len) {
				boundary.position = len;
			}
			railBoundaries.computeIfAbsent(boundary.railId, ignored -> new ArrayList<>()).add(boundary);
			validBoundaries.add(boundary);
		}

		for (final List<SignalBoundary> list : railBoundaries.values()) {
			list.sort(Comparator.comparingDouble(b -> b.position));
		}

		// 2. Flood-fill from every unassigned side of every valid boundary.
		for (final SignalBoundary startBoundary : validBoundaries) {
			for (int side = 0; side < 2; side++) {
				final boolean forward = side == SignalBoundary.FORWARD;
				if (startBoundary.getGroup(forward) != null) {
					continue;
				}
				final SignalGroup group = new SignalGroup(UUID.randomUUID());
				groups.put(group.id, group);
				startBoundary.setGroup(forward, group.id);
				floodFillGroup(data, startBoundary, forward, group.id);
			}
		}

		// 3. Record boundary adjacencies for graph coloring.
		for (final SignalBoundary boundary : validBoundaries) {
			final UUID gf = boundary.getGroup(true);
			final UUID gb = boundary.getGroup(false);
			if (gf != null && gb != null && !gf.equals(gb)) {
				final SignalGroup groupF = groups.get(gf);
				final SignalGroup groupB = groups.get(gb);
				if (groupF != null && groupB != null) {
					groupF.adjacent.add(gb);
					groupB.adjacent.add(gf);
				}
			}
		}

		// 4. Detect non-node geometric rail crossings (diamond crossings) and link intersecting groups.
		detectRailCrossings(data);
		resolveAllIntersections();

		// 5. Assign Create-style non-adjacent (plus non-overlapping nearby parallel) block colors.
		resolveColors(data);

		// 6. Precompute reachable exit branches for every CROSS_SIGNAL side and mark ATO moving-block zones.
		for (final SignalBoundary boundary : validBoundaries) {
			for (int side = 0; side < 2; side++) {
				final boolean forward = side == SignalBoundary.FORWARD;
				if (!boundary.hasBoxes(forward)) {
					continue;
				}
				final SignalType type = boundary.getType(forward);
				if (type == SignalType.CROSS_SIGNAL) {
					boundary.chainedBranches[side] = collectChainedBranches(data, boundary, forward);
				} else if (type == SignalType.ATO_SIGNAL) {
					final UUID enteringId = boundary.getGroup(forward);
					final SignalGroup entering = enteringId == null ? null : groups.get(enteringId);
					if (entering != null) {
						entering.atoZone = true;
					}
					for (final SignalBoundary.ChainedBranch branch : collectChainedBranches(data, boundary, forward)) {
						for (final UUID midGroupId : branch.intermediateGroups) {
							final SignalGroup midGroup = groups.get(midGroupId);
							if (midGroup != null) {
								midGroup.atoZone = true;
							}
						}
					}
				}
			}
		}

		topologyRevision++;
		lastStateHash = 0;
	}

	private void floodFillGroup(Data data, SignalBoundary startBoundary, boolean forward, UUID groupId) {
		final Rail startRail = data.railIdMap.get(startBoundary.railId);
		if (startRail == null) {
			return;
		}
		final List<SignalBoundary> onStartRail = railBoundaries.get(startBoundary.railId);
		final int indexOnRail = onStartRail == null ? -1 : onStartRail.indexOf(startBoundary);

		final ArrayDeque<NodeEntry> frontier = new ArrayDeque<>();
		if (forward) {
			if (onStartRail != null && indexOnRail >= 0 && indexOnRail + 1 < onStartRail.size()) {
				// Next boundary on the exact same rail closes this sub-segment immediately.
				onStartRail.get(indexOnRail + 1).setGroup(false, groupId);
				return;
			}
			frontier.add(new NodeEntry(startBoundary.pos2, startRail));
		} else {
			if (onStartRail != null && indexOnRail > 0) {
				// Previous boundary on the exact same rail closes this sub-segment immediately.
				onStartRail.get(indexOnRail - 1).setGroup(true, groupId);
				return;
			}
			frontier.add(new NodeEntry(startBoundary.pos1, startRail));
		}

		final Set<String> visitedFullRails = new HashSet<>();
		while (!frontier.isEmpty()) {
			final NodeEntry entry = frontier.poll();
			final Object2ObjectOpenHashMap<Position, Rail> connected = data.positionsToRail.get(entry.node);
			if (connected == null) {
				continue;
			}
			for (final Map.Entry<Position, Rail> conn : connected.entrySet()) {
				final Rail nextRail = conn.getValue();
				if (nextRail == entry.fromRail || nextRail.getTransportMode().continuousMovement) {
					continue;
				}
				final String nextRailId = nextRail.getHexId();
				final Position[] endpoints = getOrderedEndpoints(nextRail);
				final boolean enteringFromPos1 = entry.node.equals(endpoints[0]);
				final List<SignalBoundary> nextBoundaries = railBoundaries.get(nextRailId);

				if (nextBoundaries != null && !nextBoundaries.isEmpty()) {
					if (enteringFromPos1) {
						nextBoundaries.get(0).setGroup(false, groupId);
					} else {
						nextBoundaries.get(nextBoundaries.size() - 1).setGroup(true, groupId);
					}
				} else if (visitedFullRails.add(nextRailId)) {
					railSingleGroup.put(nextRailId, groupId);
					final Position otherNode = enteringFromPos1 ? endpoints[1] : endpoints[0];
					frontier.add(new NodeEntry(otherNode, nextRail));
				}
			}
		}
	}

	private void detectRailCrossings(Data data) {
		if (groups.isEmpty() || data.rails.size() < 2) {
			return;
		}
		final List<RailEntry> candidates = new ArrayList<>();
		for (final Rail rail : data.rails) {
			if (rail.getTransportMode().continuousMovement) {
				continue;
			}
			final String hexId = rail.getHexId();
			if (!railSingleGroup.containsKey(hexId) && !railBoundaries.containsKey(hexId)) {
				continue;
			}
			final Position[] endpoints = getOrderedEndpoints(rail);
			candidates.add(new RailEntry(rail, hexId, endpoints[0], endpoints[1]));
		}

		final int count = candidates.size();
		for (int i = 0; i < count; i++) {
			final RailEntry a = candidates.get(i);
			for (int j = i + 1; j < count; j++) {
				final RailEntry b = candidates.get(j);
				// Shared endpoints already share a node and flood-fill together.
				if (a.pos1.equals(b.pos1) || a.pos1.equals(b.pos2) || a.pos2.equals(b.pos1) || a.pos2.equals(b.pos2)) {
					continue;
				}
				if (!aabbOverlap(a.rail, b.rail)) {
					continue;
				}
				findAndLinkCrossing(a, b);
			}
		}
	}

	private static boolean aabbOverlap(Rail a, Rail b) {
		return a.railMath.minX <= b.railMath.maxX + 1 && a.railMath.maxX + 1 >= b.railMath.minX
				&& a.railMath.minZ <= b.railMath.maxZ + 1 && a.railMath.maxZ + 1 >= b.railMath.minZ
				&& a.railMath.minY <= b.railMath.maxY + 2 && a.railMath.maxY + 2 >= b.railMath.minY;
	}

	private void findAndLinkCrossing(RailEntry a, RailEntry b) {
		final double[] distsA = sampleRailDistances(a.rail);
		final Vector[] ptsA = sampleRailPoints(a.rail, distsA);
		final double[] distsB = sampleRailDistances(b.rail);
		final Vector[] ptsB = sampleRailPoints(b.rail, distsB);

		for (int i = 0; i < ptsA.length - 1; i++) {
			final Vector a1 = ptsA[i];
			final Vector a2 = ptsA[i + 1];
			final double minAx = Math.min(a1.x(), a2.x());
			final double maxAx = Math.max(a1.x(), a2.x());
			final double minAz = Math.min(a1.z(), a2.z());
			final double maxAz = Math.max(a1.z(), a2.z());
			for (int j = 0; j < ptsB.length - 1; j++) {
				final Vector b1 = ptsB[j];
				final Vector b2 = ptsB[j + 1];
				if (maxAx < Math.min(b1.x(), b2.x()) || minAx > Math.max(b1.x(), b2.x())
						|| maxAz < Math.min(b1.z(), b2.z()) || minAz > Math.max(b1.z(), b2.z())) {
					continue;
				}
				final double[] t = intersectSegments2D(a1.x(), a1.z(), a2.x(), a2.z(), b1.x(), b1.z(), b2.x(), b2.z());
				if (t == null) {
					continue;
				}
				final double yA = a1.y() + t[0] * (a2.y() - a1.y());
				final double yB = b1.y() + t[1] * (b2.y() - b1.y());
				if (Math.abs(yA - yB) > CROSSING_MAX_DY) {
					continue;
				}
				final double distA = distsA[i] + t[0] * (distsA[i + 1] - distsA[i]);
				final double distB = distsB[j] + t[1] * (distsB[j + 1] - distsB[j]);
				final UUID groupIdA = getGroupAt(a.hexId, distA);
				final UUID groupIdB = getGroupAt(b.hexId, distB);
				if (groupIdA != null && groupIdB != null && !groupIdA.equals(groupIdB)) {
					final SignalGroup groupA = groups.get(groupIdA);
					final SignalGroup groupB = groups.get(groupIdB);
					if (groupA != null && groupB != null) {
						groupA.intersecting.add(groupIdB);
						groupB.intersecting.add(groupIdA);
					}
				}
			}
		}
	}

	private static boolean anglesMatch(@Nullable Angle a, @Nullable Angle b) {
		if (a == b) {
			return true;
		}
		if (a == null || b == null) {
			return false;
		}
		return Math.abs(Math.IEEEremainder(a.angleDegrees - b.angleDegrees, 360.0D)) <= ANGLE_MATCH_TOLERANCE_DEG;
	}

	private static double[] sampleRailDistances(Rail rail) {
		final double len = rail.railMath.getLength();
		final int steps = Math.max(2, (int) Math.ceil(len / 1.5D));
		final double[] dists = new double[steps + 1];
		for (int i = 0; i <= steps; i++) {
			dists[i] = len * i / steps;
		}
		return dists;
	}

	private static Vector[] sampleRailPoints(Rail rail, double[] dists) {
		final Vector[] pts = new Vector[dists.length];
		for (int i = 0; i < dists.length; i++) {
			pts[i] = rail.railMath.getPosition(dists[i], false);
		}
		return pts;
	}

	@Nullable
	private static double[] intersectSegments2D(
			double ax1, double az1, double ax2, double az2,
			double bx1, double bz1, double bx2, double bz2
	) {
		final double dax = ax2 - ax1;
		final double daz = az2 - az1;
		final double dbx = bx2 - bx1;
		final double dbz = bz2 - bz1;
		final double denom = dax * dbz - daz * dbx;
		if (Math.abs(denom) < 1.0E-8D) {
			return null;
		}
		final double qpx = bx1 - ax1;
		final double qpz = bz1 - az1;
		final double t = (qpx * dbz - qpz * dbx) / denom;
		final double u = (qpx * daz - qpz * dax) / denom;
		if (t >= 0.0D && t <= 1.0D && u >= 0.0D && u <= 1.0D) {
			return new double[]{t, u};
		}
		return null;
	}

	private void resolveAllIntersections() {
		for (final SignalGroup group : groups.values()) {
			group.intersectingResolved.clear();
		}
		for (final SignalGroup group : groups.values()) {
			if (!group.intersectingResolved.isEmpty()) {
				continue;
			}
			final Set<SignalGroup> cluster = new HashSet<>();
			final ArrayDeque<SignalGroup> queue = new ArrayDeque<>();
			cluster.add(group);
			queue.add(group);
			while (!queue.isEmpty()) {
				final SignalGroup current = queue.poll();
				for (final UUID otherId : current.intersecting) {
					final SignalGroup other = groups.get(otherId);
					if (other != null && cluster.add(other)) {
						queue.add(other);
					}
				}
			}
			for (final SignalGroup member : cluster) {
				member.intersectingResolved.addAll(cluster);
			}
		}
	}

	private void resolveColors(Data data) {
		final Map<UUID, List<double[]>> groupBoxes = new HashMap<>();
		for (final Rail rail : data.rails) {
			if (rail == null || rail.getTransportMode().continuousMovement) {
				continue;
			}
			final String hexId = rail.getHexId();
			final double[] box = new double[]{
					rail.railMath.minX, rail.railMath.minY, rail.railMath.minZ,
					rail.railMath.maxX + 1.0D, rail.railMath.maxY + 1.0D, rail.railMath.maxZ + 1.0D
			};
			final List<SignalBoundary> list = railBoundaries.get(hexId);
			if (list == null || list.isEmpty()) {
				final UUID gid = railSingleGroup.get(hexId);
				if (gid != null) {
					groupBoxes.computeIfAbsent(gid, ignored -> new ArrayList<>()).add(box);
				}
			} else {
				final Set<UUID> addedForRail = new HashSet<>();
				for (final SignalBoundary boundary : list) {
					final UUID gf = boundary.getGroup(true);
					if (gf != null && addedForRail.add(gf)) {
						groupBoxes.computeIfAbsent(gf, ignored -> new ArrayList<>()).add(box);
					}
					final UUID gb = boundary.getGroup(false);
					if (gb != null && addedForRail.add(gb)) {
						groupBoxes.computeIfAbsent(gb, ignored -> new ArrayList<>()).add(box);
					}
				}
			}
		}

		final Set<SignalGroup> colored = new HashSet<>();
		final List<ColorCluster> coloredClusters = new ArrayList<>();
		final EdgeGroupColor[] palette = EdgeGroupColor.values();
		for (final SignalGroup group : groups.values()) {
			if (colored.contains(group)) {
				continue;
			}
			final Set<SignalGroup> cluster = group.intersectingResolved;
			final List<double[]> clusterBoxes = new ArrayList<>();
			for (final SignalGroup member : cluster) {
				final List<double[]> boxes = groupBoxes.get(member.id);
				if (boxes != null) {
					clusterBoxes.addAll(boxes);
				}
			}

			int hardUsedMask = 0;
			final int[] softConflicts = new int[palette.length];
			final Set<SignalGroup> oneHop = new HashSet<>();
			for (final SignalGroup member : cluster) {
				for (final UUID adjId : member.adjacent) {
					final SignalGroup adj = groups.get(adjId);
					if (adj != null && !cluster.contains(adj)) {
						oneHop.add(adj);
						if (colored.contains(adj)) {
							hardUsedMask = adj.color.strikeFrom(hardUsedMask);
						}
					}
				}
			}
			// Also discourage matching 2-hop neighbors (e.g. parallel tracks across a shared crossing).
			for (final SignalGroup hop1 : oneHop) {
				for (final UUID hop2Id : hop1.adjacent) {
					final SignalGroup hop2 = groups.get(hop2Id);
					if (hop2 != null && colored.contains(hop2) && !cluster.contains(hop2) && !oneHop.contains(hop2)) {
						softConflicts[hop2.color.ordinal()] += 2;
					}
				}
			}
			// Discourage giving unconnected nearby parallel tracks the exact same color.
			if (!clusterBoxes.isEmpty()) {
				for (final ColorCluster other : coloredClusters) {
					if (other.color != EdgeGroupColor.WHITE && anyBoxNear(clusterBoxes, other.boxes)) {
						softConflicts[other.color.ordinal()] += 1;
					}
				}
			}

			EdgeGroupColor chosen = EdgeGroupColor.WHITE;
			int bestScore = Integer.MAX_VALUE;
			for (final EdgeGroupColor color : palette) {
				if (color == EdgeGroupColor.WHITE) {
					continue;
				}
				if ((hardUsedMask & color.mask) != 0) {
					continue;
				}
				final int score = softConflicts[color.ordinal()];
				if (score == 0) {
					chosen = color;
					break;
				}
				if (score < bestScore) {
					bestScore = score;
					chosen = color;
				}
			}
			for (final SignalGroup member : cluster) {
				member.color = chosen;
				colored.add(member);
			}
			coloredClusters.add(new ColorCluster(chosen, clusterBoxes));
		}
	}

	private static boolean anyBoxNear(List<double[]> aList, List<double[]> bList) {
		for (final double[] a : aList) {
			for (final double[] b : bList) {
				if (a[0] <= b[3] + NEARBY_COLOR_XZ_DIST && a[3] + NEARBY_COLOR_XZ_DIST >= b[0]
						&& a[2] <= b[5] + NEARBY_COLOR_XZ_DIST && a[5] + NEARBY_COLOR_XZ_DIST >= b[2]
						&& a[1] <= b[4] + NEARBY_COLOR_Y_DIST && a[4] + NEARBY_COLOR_Y_DIST >= b[1]) {
					return true;
				}
			}
		}
		return false;
	}

	private static final class ColorCluster {
		final EdgeGroupColor color;
		final List<double[]> boxes;

		ColorCluster(EdgeGroupColor color, List<double[]> boxes) {
			this.color = color;
			this.boxes = boxes;
		}
	}

	/**
	 * Collects all downstream exit branches reachable from {@code (startBoundary, forward)},
	 * respecting MTR rail travel angles and one-way speed limits (mirrors Create's {@code collectChainedSignals}).
	 *
	 * <p>Back-facing opposite-direction one-way boundaries ({@code !nb.hasBoxes(dir)}) are walked through
	 * while recording their intermediate {@link SignalGroup}s so chained aspect resolution and block
	 * occupancy checks match Create even when opposite-direction signals are staggered on shared rails.
	 */
	private List<SignalBoundary.ChainedBranch> collectChainedBranches(Data data, SignalBoundary startBoundary, boolean forward) {
		final List<SignalBoundary.ChainedBranch> result = new ArrayList<>();
		final Rail startRail = data.railIdMap.get(startBoundary.railId);
		if (startRail == null) {
			return result;
		}
		final List<SignalBoundary> onStartRail = railBoundaries.get(startBoundary.railId);
		final int indexOnRail = onStartRail == null ? -1 : onStartRail.indexOf(startBoundary);

		final List<UUID> startIntermediates = new ArrayList<>();
		SignalBoundary startFallback = null;
		boolean startFallbackForward = forward;
		List<UUID> startFallbackIntermediates = Collections.emptyList();

		final Position endNode;
		if (forward) {
			if (onStartRail != null && indexOnRail >= 0) {
				for (int k = indexOnRail + 1; k < onStartRail.size(); k++) {
					final SignalBoundary nb = onStartRail.get(k);
					if (nb.hasBoxes(true)) {
						result.add(new SignalBoundary.ChainedBranch(nb.id, true, new ArrayList<>(startIntermediates)));
						return result;
					}
					startFallback = nb;
					startFallbackForward = true;
					startFallbackIntermediates = new ArrayList<>(startIntermediates);
					final UUID midGroup = nb.getGroup(true);
					if (midGroup != null) {
						startIntermediates.add(midGroup);
					}
				}
			}
			endNode = startBoundary.pos2;
		} else {
			if (onStartRail != null && indexOnRail > 0) {
				for (int k = indexOnRail - 1; k >= 0; k--) {
					final SignalBoundary nb = onStartRail.get(k);
					if (nb.hasBoxes(false)) {
						result.add(new SignalBoundary.ChainedBranch(nb.id, false, new ArrayList<>(startIntermediates)));
						return result;
					}
					startFallback = nb;
					startFallbackForward = false;
					startFallbackIntermediates = new ArrayList<>(startIntermediates);
					final UUID midGroup = nb.getGroup(false);
					if (midGroup != null) {
						startIntermediates.add(midGroup);
					}
				}
			}
			endNode = startBoundary.pos1;
		}

		final ArrayDeque<ChainNodeEntry> frontier = new ArrayDeque<>();
		final Set<String> visitedDirectedEdges = new HashSet<>();
		final Angle initialExitAngle = startRail.getStartAngle(endNode).getOpposite();
		frontier.add(new ChainNodeEntry(
				endNode, startRail, initialExitAngle,
				startIntermediates, startFallback, startFallbackForward, startFallbackIntermediates
		));

		while (!frontier.isEmpty()) {
			final ChainNodeEntry current = frontier.poll();
			final Object2ObjectOpenHashMap<Position, Rail> connected = data.positionsToRail.get(current.node);
			boolean expandedAny = false;
			boolean blockedByOncomingOneWay = false;
			if (connected != null) {
				for (final Map.Entry<Position, Rail> conn : connected.entrySet()) {
					final Rail nextRail = conn.getValue();
					if (nextRail == current.fromRail || nextRail.getTransportMode().continuousMovement) {
						continue;
					}
					if (!anglesMatch(nextRail.getStartAngle(current.node), current.expectedAngle)) {
						continue;
					}
					// Respect one-way rail direction (same rule as MTR SidingPathFinder).
					// An aligned rail with speedLimit <= 0 is an oncoming one-way track, NOT a terminus buffer stop.
					if (nextRail.getSpeedLimitMetersPerMillisecond(current.node) <= 0.0D) {
						blockedByOncomingOneWay = true;
						continue;
					}

					final String nextRailId = nextRail.getHexId();
					final Position[] endpoints = getOrderedEndpoints(nextRail);
					final boolean enteringFromPos1 = current.node.equals(endpoints[0]);
					final String directedKey = nextRailId + (enteringFromPos1 ? ":F" : ":B");
					expandedAny = true;
					if (!visitedDirectedEdges.add(directedKey)) {
						continue;
					}

					final List<UUID> branchIntermediates = new ArrayList<>(current.intermediateGroups);
					SignalBoundary branchFallback = current.fallbackBoundary;
					boolean branchFallbackForward = current.fallbackForward;
					List<UUID> branchFallbackIntermediates = current.fallbackIntermediates;

					final List<SignalBoundary> nextBoundaries = railBoundaries.get(nextRailId);
					boolean hitFacingBoundary = false;
					if (nextBoundaries != null && !nextBoundaries.isEmpty()) {
						final int count = nextBoundaries.size();
						for (int step = 0; step < count; step++) {
							final SignalBoundary nb = enteringFromPos1 ? nextBoundaries.get(step) : nextBoundaries.get(count - 1 - step);
							if (nb == startBoundary && enteringFromPos1 == forward) {
								hitFacingBoundary = true;
								break;
							}
							if (nb.hasBoxes(enteringFromPos1)) {
								result.add(new SignalBoundary.ChainedBranch(nb.id, enteringFromPos1, branchIntermediates));
								hitFacingBoundary = true;
								break;
							}
							branchFallback = nb;
							branchFallbackForward = enteringFromPos1;
							branchFallbackIntermediates = new ArrayList<>(branchIntermediates);
							final UUID midGroup = nb.getGroup(enteringFromPos1);
							if (midGroup != null) {
								branchIntermediates.add(midGroup);
							}
						}
					}
					if (!hitFacingBoundary) {
						final Position otherNode = enteringFromPos1 ? endpoints[1] : endpoints[0];
						final Angle nextExitAngle = nextRail.getStartAngle(otherNode).getOpposite();
						frontier.add(new ChainNodeEntry(
								otherNode, nextRail, nextExitAngle,
								branchIntermediates, branchFallback, branchFallbackForward, branchFallbackIntermediates
						));
					}
				}
			}
			// True terminus buffer-stop dead-end (e.g. platform with only an exit-facing box): fall back to its last unboxed boundary.
			// Do NOT fall back when stopped by an oncoming one-way rail (no train can route into an oncoming one-way track).
			if (!expandedAny && !blockedByOncomingOneWay && current.fallbackBoundary != null) {
				result.add(new SignalBoundary.ChainedBranch(
						current.fallbackBoundary.id,
						current.fallbackForward,
						current.fallbackIntermediates
				));
			}
		}

		return result;
	}

	/**
	 * Runs at the beginning of each simulator tick BEFORE any vehicle simulates.
	 * Mirrors Create's {@code GlobalRailwayManager.tick} clear + {@code Train.earlyTick}.
	 */
	public void beginTick(Data data) {
		beginTick(data, 50L);
	}

	public void beginTick(Data data, long millisElapsed) {
		this.currentTickMillis = Math.max(0L, millisElapsed);
		if (topologyDirty) {
			rebuildGroups(data);
		}
		if (!pendingLoadedChainReservations.isEmpty()) {
			restoreLoadedChainReservations();
		}
		for (final SignalGroup group : groups.values()) {
			group.clearTickState();
		}
		if (boundaries.isEmpty()) {
			vehicleChainReservations.clear();
			vehicleBrakingReservations.clear();
			return;
		}

		activeVehiclesThisTick.clear();

		// Pass 1: physical occupancy for ALL active vehicles.
		for (final Siding siding : data.sidings) {
			if (!((Object) siding instanceof ISignalSiding)) {
				continue;
			}
			for (final Vehicle vehicle : ((ISignalSiding) (Object) siding).emtra$sigGetVehicles()) {
				if (vehicle == null || !vehicle.getIsOnRoute() || vehicle.vehicleExtraData == null) {
					continue;
				}
				if (!((Object) vehicle instanceof ISignalVehicle)) {
					continue;
				}
				final ISignalVehicle sigVehicle = (ISignalVehicle) (Object) vehicle;
				final TransportMode mode = sigVehicle.emtra$sigGetTransportMode();
				if (mode != null && mode.continuousMovement) {
					continue;
				}
				final long vehicleId = vehicle.getId();
				activeVehiclesThisTick.add(vehicleId);
				final Set<UUID> occupied = markVehicleOccupiedGroups(vehicle, sigVehicle.emtra$sigGetRailProgress());

				// A vehicle stopped with doors open is dwelling (scout() does not run during dwell);
				// never carry stale forward chain/braking reservations across a platform dwell.
				if (sigVehicle.emtra$sigGetSpeed() <= 0.0D && vehicle.vehicleExtraData.getDoorMultiplier() > 0) {
					vehicleChainReservations.remove(vehicleId);
					vehicleBrakingReservations.remove(vehicleId);
				} else {
					// Once a vehicle enters a reserved group, the reservation converts to physical occupancy.
					final Map<UUID, UUID> chain = vehicleChainReservations.get(vehicleId);
					if (chain != null) {
						chain.keySet().removeAll(occupied);
						if (chain.isEmpty()) {
							vehicleChainReservations.remove(vehicleId);
						}
					}
					final Map<UUID, UUID> braking = vehicleBrakingReservations.get(vehicleId);
					if (braking != null) {
						braking.keySet().removeAll(occupied);
						if (braking.isEmpty()) {
							vehicleBrakingReservations.remove(vehicleId);
						}
					}
				}
			}
		}

		// Prune reservations of despawned or depot-parked vehicles.
		vehicleChainReservations.keySet().retainAll(activeVehiclesThisTick);
		vehicleBrakingReservations.keySet().retainAll(activeVehiclesThisTick);

		// Pass 2: re-apply active chain & braking reservations (after all physical occupancies are recorded).
		reapplyReservations(vehicleChainReservations);
		reapplyReservations(vehicleBrakingReservations);

		// On the first tick after world load, pre-reserve signals for already-moving trains BEFORE any
		// stopped train simulates, preventing stopped trains from stealing a junction from an approaching train.
		if (firstTickAfterLoad) {
			firstTickAfterLoad = false;
			for (final Siding siding : data.sidings) {
				if (!((Object) siding instanceof ISignalSiding)) {
					continue;
				}
				for (final Vehicle vehicle : ((ISignalSiding) (Object) siding).emtra$sigGetVehicles()) {
					if (vehicle == null || !vehicle.getIsOnRoute() || vehicle.vehicleExtraData == null) {
						continue;
					}
					if (!((Object) vehicle instanceof ISignalVehicle sigVehicle)) {
						continue;
					}
					final TransportMode mode = sigVehicle.emtra$sigGetTransportMode();
					if ((mode != null && mode.continuousMovement) || sigVehicle.emtra$sigIsCurrentlyManual()) {
						continue;
					}
					final double spd = sigVehicle.emtra$sigGetSpeed();
					if (spd <= 0.0D) {
						continue;
					}
					final double decel = vehicle.vehicleExtraData.getDeceleration();
					final double safeStop = decel > 0.0D ? (0.5D * spd * spd / decel) : 0.0D;
					scout(vehicle, sigVehicle.emtra$sigGetRailProgress(), safeStop, sigVehicle.emtra$sigGetPathStoppingPoint(), true, false);
				}
			}
		}
	}

	/** Explicit vehicle occupancy entry point for headless testing without SidingMixin. */
	public void beginTickExplicit(Data data, Iterable<Vehicle> vehicles, java.util.function.ToDoubleFunction<Vehicle> progressGetter) {
		if (topologyDirty) {
			rebuildGroups(data);
		}
		if (!pendingLoadedChainReservations.isEmpty()) {
			restoreLoadedChainReservations();
		}
		for (final SignalGroup group : groups.values()) {
			group.clearTickState();
		}
		if (boundaries.isEmpty()) {
			return;
		}
		activeVehiclesThisTick.clear();
		for (final Vehicle vehicle : vehicles) {
			if (vehicle == null || !vehicle.getIsOnRoute() || vehicle.vehicleExtraData == null) {
				continue;
			}
			final long vehicleId = vehicle.getId();
			activeVehiclesThisTick.add(vehicleId);
			final Set<UUID> occupied = markVehicleOccupiedGroups(vehicle, progressGetter.applyAsDouble(vehicle));
			final Map<UUID, UUID> chain = vehicleChainReservations.get(vehicleId);
			if (chain != null) {
				chain.keySet().removeAll(occupied);
				if (chain.isEmpty()) {
					vehicleChainReservations.remove(vehicleId);
				}
			}
			final Map<UUID, UUID> braking = vehicleBrakingReservations.get(vehicleId);
			if (braking != null) {
				braking.keySet().removeAll(occupied);
				if (braking.isEmpty()) {
					vehicleBrakingReservations.remove(vehicleId);
				}
			}
		}
		vehicleChainReservations.keySet().retainAll(activeVehiclesThisTick);
		vehicleBrakingReservations.keySet().retainAll(activeVehiclesThisTick);
		reapplyReservations(vehicleChainReservations);
		reapplyReservations(vehicleBrakingReservations);
	}

	private void reapplyReservations(Map<Long, Map<UUID, UUID>> reservationMap) {
		final Iterator<Map.Entry<Long, Map<UUID, UUID>>> vehicleIter = reservationMap.entrySet().iterator();
		while (vehicleIter.hasNext()) {
			final Map.Entry<Long, Map<UUID, UUID>> entry = vehicleIter.next();
			final long vehicleId = entry.getKey();
			final Map<UUID, UUID> groupToBoundary = entry.getValue();
			boolean valid = true;
			for (final Map.Entry<UUID, UUID> res : groupToBoundary.entrySet()) {
				final SignalGroup group = groups.get(res.getKey());
				final SignalBoundary boundary = boundaries.get(res.getValue());
				if (group == null || boundary == null) {
					valid = false;
					break;
				}
				final boolean enteringForward = res.getKey().equals(boundary.getGroup(true));
				if (boundary.isForcedRed(enteringForward) || group.isOccupiedUnlessVehicle(vehicleId)) {
					valid = false;
					break;
				}
			}
			if (!valid) {
				vehicleIter.remove();
				continue;
			}
			for (final Map.Entry<UUID, UUID> res : groupToBoundary.entrySet()) {
				final SignalGroup group = groups.get(res.getKey());
				if (group != null) {
					group.reserve(vehicleId, res.getValue());
				}
			}
		}
	}

	private Set<UUID> markVehicleOccupiedGroups(Vehicle vehicle, double railProgress) {
		final Set<UUID> occupied = new HashSet<>();
		final ObjectImmutableList<PathData> path = vehicle.vehicleExtraData.immutablePath;
		if (path.isEmpty()) {
			return occupied;
		}
		final double totalLength = vehicle.vehicleExtraData.getTotalVehicleLength();
		final double head = railProgress;
		final double tail = railProgress - totalLength;

		collectIntervalGroups(path, Math.max(0.0D, tail), head, vehicle.getId(), occupied);

		// Handle wrap-around tail on circular routes (repeatIndex2 > 0).
		final int repeat1 = getRepeatIndex1(vehicle.vehicleExtraData);
		final int repeat2 = getRepeatIndex2(vehicle.vehicleExtraData);
		if (repeat2 > 0 && repeat1 >= 0 && repeat1 < path.size()) {
			final double repeatStart = path.get(repeat1).getStartDistance();
			if (head >= repeatStart && tail < repeatStart) {
				final double wrapOverflow = repeatStart - tail;
				final double totalDist = getTotalDistance(vehicle.vehicleExtraData, path);
				collectIntervalGroups(path, Math.max(repeatStart, totalDist - wrapOverflow), totalDist, vehicle.getId(), occupied);
			}
		}

		return occupied;
	}

	private static int getRepeatIndex1(VehicleExtraData extra) {
		return ((Object) extra instanceof ISignalVehicleExtraData) ? ((ISignalVehicleExtraData) (Object) extra).emtra$sigGetRepeatIndex1() : 0;
	}

	private static int getRepeatIndex2(VehicleExtraData extra) {
		return ((Object) extra instanceof ISignalVehicleExtraData) ? ((ISignalVehicleExtraData) (Object) extra).emtra$sigGetRepeatIndex2() : 0;
	}

	private static double getTotalDistance(VehicleExtraData extra, ObjectImmutableList<PathData> path) {
		if ((Object) extra instanceof ISignalVehicleExtraData) {
			return ((ISignalVehicleExtraData) (Object) extra).emtra$sigGetTotalDistance();
		}
		return path.isEmpty() ? 0.0D : path.get(path.size() - 1).getEndDistance();
	}

	private void collectIntervalGroups(ObjectImmutableList<PathData> path, double intervalStart, double intervalEnd, long vehicleId, Set<UUID> occupied) {
		if (intervalEnd - intervalStart <= EPS) {
			return;
		}
		final int headIndex = Utilities.getIndexFromConditionalList(path, intervalEnd);
		for (int i = Math.min(headIndex, path.size() - 1); i >= 0; i--) {
			final PathData pd = path.get(i);
			if (pd.getEndDistance() < intervalStart - EPS) {
				break;
			}
			if (pd.getStartDistance() > intervalEnd + EPS) {
				continue;
			}
			final double segStart = Math.max(intervalStart, pd.getStartDistance()) - pd.getStartDistance();
			final double segEnd = Math.min(intervalEnd, pd.getEndDistance()) - pd.getStartDistance();
			if (segEnd - segStart <= EPS) {
				continue;
			}
			final double railLen = pd.getRailLength();
			final double canonStart = Math.max(0.0D, Math.min(railLen, pd.reversePositions ? (railLen - segEnd) : segStart));
			final double canonEnd = Math.max(0.0D, Math.min(railLen, pd.reversePositions ? (railLen - segStart) : segEnd));
			final double lo = Math.min(canonStart, canonEnd);
			final double hi = Math.max(canonStart, canonEnd);
			if (hi - lo <= EPS) {
				continue;
			}

			final String hexId = pd.getRail().getHexId();
			final List<SignalBoundary> list = railBoundaries.get(hexId);
			if (list == null || list.isEmpty()) {
				final UUID groupId = railSingleGroup.get(hexId);
				if (groupId != null) {
					markOccupied(groupId, vehicleId, occupied);
				}
			} else {
				if (lo < list.get(0).position - EPS) {
					markOccupied(list.get(0).getGroup(false), vehicleId, occupied);
				}
				for (int b = 0; b < list.size() - 1; b++) {
					final double p1 = list.get(b).position;
					final double p2 = list.get(b + 1).position;
					if (hi > p1 + EPS && lo < p2 - EPS) {
						markOccupied(list.get(b).getGroup(true), vehicleId, occupied);
					}
				}
				if (hi > list.get(list.size() - 1).position + EPS) {
					markOccupied(list.get(list.size() - 1).getGroup(true), vehicleId, occupied);
				}
			}
		}
	}

	private void markOccupied(@Nullable UUID groupId, long vehicleId, Set<UUID> occupied) {
		if (groupId == null) {
			return;
		}
		final SignalGroup group = groups.get(groupId);
		if (group != null) {
			group.occupyingVehicles.add(vehicleId);
			occupied.add(groupId);
		}
	}

	public static boolean shouldReserveOnScout(boolean reserveRail, boolean isDeparting, long doorCooldown, int doorMultiplier) {
		return shouldReserveOnScout(reserveRail, isDeparting, doorCooldown, doorMultiplier, false);
	}

	/** Only a real departure check can claim a switch while the doors are still open. */
	public static boolean shouldReserveOnScout(boolean reserveRail, boolean isDeparting, long doorCooldown, int doorMultiplier, boolean closingNow) {
		return reserveRail && (!isDeparting || doorCooldown <= 0L || closingNow
				|| (doorMultiplier <= 0 && doorCooldown < 4200L));
	}

	/**
	 * Minimum forward scan &amp; reservation distance required so a vehicle can never cross a signal boundary
	 * inside a single large simulation tick (e.g. MTR's 1000ms catch-up ticks or server lag spikes) without
	 * first checking and reserving the block it is about to enter.
	 */
	public static double computeStepGuardDistance(double speed, double acceleration, long tickMillis) {
		if (tickMillis <= 0L) {
			return 0.0D;
		}
		final double dt = tickMillis;
		final double safeSpeed = Math.max(0.0D, speed);
		final double safeAccel = Math.max(0.0D, acceleration);
		final double maxStepDist = safeSpeed * dt + 0.5D * safeAccel * dt * dt;
		return maxStepDist > 0.0D ? (maxStepDist + STOP_MARGIN + 2.0D) : 0.0D;
	}

	/**
	 * Scans forward along a vehicle's path for signals, mirroring Create's {@code Navigation.tick} signal scout.
	 *
	 * @return distance from {@code checkRailProgress} to the stop point before a blocking signal (>= 0),
	 *         or {@code -1.0} if the path ahead is clear.
	 */
	public double scout(
			Vehicle vehicle,
			double checkRailProgress,
			double safeStoppingDistance,
			double pathStoppingPoint,
			boolean reserveRail,
			boolean isDeparting
	) {
		if (boundaries.isEmpty() || vehicle.vehicleExtraData == null) {
			return -1.0D;
		}
		final ObjectImmutableList<PathData> path = vehicle.vehicleExtraData.immutablePath;
		if (path.isEmpty()) {
			return -1.0D;
		}

		final long vehicleId = vehicle.getId();
		// Full braking lookahead so fast MTR trains always start decelerating in time for RED signals,
		// while actual block reservation is capped near the signal at normal 50ms ticks AND expanded
		// automatically to cover the full step distance during large ticks (1000ms catch-up / lag spikes).
		final double vehicleSpeed = ((Object) vehicle instanceof ISignalVehicle sv) ? Math.max(0.0D, sv.emtra$sigGetSpeed()) : 0.0D;
		final double stepGuard = computeStepGuardDistance(vehicleSpeed, vehicle.vehicleExtraData.getAcceleration(), currentTickMillis);
		final int repeat1 = getRepeatIndex1(vehicle.vehicleExtraData);
		final int repeat2 = getRepeatIndex2(vehicle.vehicleExtraData);
		int index = Math.max(0, Utilities.getIndexFromConditionalList(path, checkRailProgress));

		// At a reversing terminus the new nose is one train length from the buffer.
		// Count the empty platform ahead of a short consist before applying normal
		// exit lookahead. Keep this protection while rolling out of the platform.
		final int previous = index == repeat1 && repeat2 > 0 ? repeat2 - 1 : index - 1;
		double exitLookahead = 0.0D;
		if (index < path.size() && previous >= 0 && previous < path.size()
				&& path.get(previous).getDwellTime() > 0L && path.get(previous).isOppositeRail(path.get(index))) {
			exitLookahead = Math.max(0.0D, path.get(index).getEndDistance() - checkRailProgress) + PRE_DEPARTURE_LOOKAHEAD;
		}
		final double baseBraking = isDeparting
				? PRE_DEPARTURE_LOOKAHEAD
				: Math.max(3.0D, safeStoppingDistance + 3.0D - (safeStoppingDistance % 3.0D));
		final double brakingNoFlicker = Math.max(Math.max(baseBraking, stepGuard), exitLookahead);
		final double reserveFloor = Math.max(stepGuard, exitLookahead);
		final double entryReserveDist = Math.max(MAX_ENTRY_RESERVE_DISTANCE, reserveFloor);
		final double chainReserveDist = Math.max(MAX_CHAIN_RESERVE_DISTANCE, reserveFloor);
		final double entryReserveLimit = checkRailProgress + Math.min(brakingNoFlicker, entryReserveDist) + STOP_MARGIN;
		final double chainReserveLimit = checkRailProgress + Math.min(brakingNoFlicker, chainReserveDist) + STOP_MARGIN;

		final double repeatLength = (repeat2 > 0 && repeat1 >= 0 && repeat1 < path.size())
				? (getTotalDistance(vehicle.vehicleExtraData, path) - path.get(repeat1).getStartDistance())
				: 0.0D;

		final double effectivePathStop = pathStoppingPoint > checkRailProgress + EPS
				? pathStoppingPoint
				: findNextStationStop(path, checkRailProgress, repeat1, repeat2, repeatLength);
		final double scanLimit = Math.min(checkRailProgress + brakingNoFlicker + STOP_MARGIN, effectivePathStop + 0.01D);

		double distanceOffset = 0.0D;
		boolean wrappedOnce = false;

		boolean trackingCross = false;
		double crossStartBoundaryProgress = -1.0D;
		UUID lastFacingCrossBoundaryId = null;
		final Map<UUID, UUID> pendingChain = new LinkedHashMap<>();
		final Map<UUID, UUID> stagedChains = new LinkedHashMap<>();
		final Map<UUID, UUID> newBrakingReservations = new LinkedHashMap<>();
		final Set<UUID> groupsBeforeBlock = new HashSet<>();

		int steps = 0;
		final int maxSteps = path.size() + 8;

		while (steps++ < maxSteps) {
			if (repeat2 > 0 && index >= repeat2) {
				if (wrappedOnce || repeatLength <= EPS || repeat1 < 0 || repeat1 >= repeat2) {
					break;
				}
				wrappedOnce = true;
				distanceOffset += repeatLength;
				index = repeat1;
			}
			if (index >= path.size()) {
				break;
			}

			final PathData pd = path.get(index);
			final double segStartProgress = pd.getStartDistance() + distanceOffset;
			final double segEndProgress = pd.getEndDistance() + distanceOffset;

			if (!trackingCross && segStartProgress > scanLimit) {
				break;
			}
			if (trackingCross && segStartProgress > effectivePathStop + 0.01D) {
				break;
			}

			final List<SignalBoundary> list = railBoundaries.get(pd.getRail().getHexId());
			if (list != null && !list.isEmpty()) {
				final double railLen = pd.getRailLength();
				final int count = list.size();
				for (int step = 0; step < count; step++) {
					final SignalBoundary boundary = pd.reversePositions ? list.get(count - 1 - step) : list.get(step);
					final double localPos = pd.reversePositions ? (railLen - boundary.position) : boundary.position;
					final double boundaryProgress = segStartProgress + localPos;

					if (boundaryProgress <= checkRailProgress + 0.01D) {
						continue;
					}
					if (!trackingCross && boundaryProgress > scanLimit) {
						break;
					}
					if (trackingCross && boundaryProgress > effectivePathStop + 0.01D) {
						// Reached platform stop before next ENTRY signal -> stage the clear chain.
						if (reserveRail && crossStartBoundaryProgress <= chainReserveLimit) {
							stagedChains.putAll(pendingChain);
						}
						groupsBeforeBlock.addAll(pendingChain.keySet());
						trackingCross = false;
						crossStartBoundaryProgress = -1.0D;
						lastFacingCrossBoundaryId = null;
						pendingChain.clear();
						break;
					}

					final boolean enteringForward = !pd.reversePositions;
					final UUID enteringGroupId = boundary.getGroup(enteringForward);
					final SignalGroup enteringGroup = enteringGroupId == null ? null : groups.get(enteringGroupId);
					if (enteringGroup == null) {
						continue;
					}

					final boolean hasFacingBox = boundary.hasBoxes(enteringForward);
					final boolean isFacingCross = hasFacingBox
							&& boundary.getType(enteringForward) == SignalType.CROSS_SIGNAL;
					final boolean isFacingEntry = hasFacingBox
							&& boundary.getType(enteringForward) == SignalType.ENTRY_SIGNAL;
					final boolean isFacingAto = hasFacingBox
							&& boundary.getType(enteringForward) == SignalType.ATO_SIGNAL;
					final boolean forcedRed = hasFacingBox && boundary.isForcedRed(enteringForward);
					final boolean occupied = forcedRed
							|| enteringGroup.isOccupiedUnlessVehicle(vehicleId);

					if (!trackingCross) {
						if (isFacingAto) {
							// ATO transition: allow trains through in MTR moving-block mode unless redstone-forced RED.
							// Do not reserve enteringGroup so following trains can also enter behind us.
							if (forcedRed) {
								finishBlockedScout(vehicleId, reserveRail, isDeparting, stagedChains, newBrakingReservations, groupsBeforeBlock);
								return Math.max(0.0D, boundaryProgress - STOP_MARGIN - checkRailProgress);
							}
						} else if (!hasFacingBox && enteringGroup.atoZone) {
							// Back-facing opposite-direction boundary inside an ATO zone: pass smoothly in MTR moving-block
							// mode until reaching the next facing fixed-block signal ahead.
						} else if (isFacingCross) {
							if (occupied) {
								finishBlockedScout(vehicleId, reserveRail, isDeparting, stagedChains, newBrakingReservations, groupsBeforeBlock);
								return Math.max(0.0D, boundaryProgress - STOP_MARGIN - checkRailProgress);
							}
							trackingCross = true;
							crossStartBoundaryProgress = boundaryProgress;
							lastFacingCrossBoundaryId = boundary.id;
							pendingChain.clear();
							pendingChain.put(enteringGroupId, boundary.id);
						} else {
							if (occupied) {
								finishBlockedScout(vehicleId, reserveRail, isDeparting, stagedChains, newBrakingReservations, groupsBeforeBlock);
								return Math.max(0.0D, boundaryProgress - STOP_MARGIN - checkRailProgress);
							}
							groupsBeforeBlock.add(enteringGroupId);
							if (reserveRail && boundaryProgress <= entryReserveLimit) {
								newBrakingReservations.put(enteringGroupId, boundary.id);
							}
						}
					} else {
						if (isFacingAto) {
							// Chain exits into an ATO moving-block zone: stop before chain signal only if ATO is forced RED.
							if (forcedRed) {
								pendingChain.clear();
								finishBlockedScout(vehicleId, reserveRail, isDeparting, stagedChains, newBrakingReservations, groupsBeforeBlock);
								return Math.max(0.0D, crossStartBoundaryProgress - STOP_MARGIN - checkRailProgress);
							}
							// Reserve only the pre-ATO junction blocks in pendingChain (never exclusively lock the ATO zone!).
							if (reserveRail && crossStartBoundaryProgress <= chainReserveLimit) {
								stagedChains.putAll(pendingChain);
							}
							groupsBeforeBlock.addAll(pendingChain.keySet());
							trackingCross = false;
							crossStartBoundaryProgress = -1.0D;
							lastFacingCrossBoundaryId = null;
							pendingChain.clear();
							if (boundaryProgress > scanLimit) {
								break;
							}
						} else {
							pendingChain.put(enteringGroupId, hasFacingBox ? boundary.id : lastFacingCrossBoundaryId);
							if (isFacingCross) {
								lastFacingCrossBoundaryId = boundary.id;
							}
							if (occupied) {
								// Entire chain is blocked -> stop BEFORE the chain entry signal and reserve NOTHING in the chain!
								pendingChain.clear();
								finishBlockedScout(vehicleId, reserveRail, isDeparting, stagedChains, newBrakingReservations, groupsBeforeBlock);
								return Math.max(0.0D, crossStartBoundaryProgress - STOP_MARGIN - checkRailProgress);
							}
							if (isFacingEntry) {
								// Reached real facing exit ENTRY signal and every block in chain is free -> stage chain!
								if (reserveRail && crossStartBoundaryProgress <= chainReserveLimit) {
									stagedChains.putAll(pendingChain);
								}
								groupsBeforeBlock.addAll(pendingChain.keySet());
								trackingCross = false;
								crossStartBoundaryProgress = -1.0D;
								lastFacingCrossBoundaryId = null;
								pendingChain.clear();
								if (boundaryProgress > scanLimit) {
									break;
								}
							}
							// Otherwise (another facing CROSS_SIGNAL or back-facing opposite-direction boundary): keep tracking chain!
						}
					}
				}
			}

			// Stop at platform destination if reached inside this segment.
			if (segEndProgress >= effectivePathStop - EPS) {
				break;
			}
			index++;
		}

		if (trackingCross && !pendingChain.isEmpty()) {
			if (reserveRail && crossStartBoundaryProgress <= chainReserveLimit) {
				stagedChains.putAll(pendingChain);
			}
			pendingChain.clear();
		}

		if (isDeparting && !reserveRail) {
			// Train is stopped (e.g. doors closing at terminus) and cannot move yet: hold zero forward reservations.
			clearVehicleReservations(vehicleId);
		} else {
			if (reserveRail && !stagedChains.isEmpty()) {
				commitChainReservations(vehicleId, stagedChains);
			}
			updateBrakingReservations(vehicleId, reserveRail ? newBrakingReservations : Collections.emptyMap());
		}
		return -1.0D;
	}

	private static double findNextStationStop(
			ObjectImmutableList<PathData> path,
			double checkRailProgress,
			int repeat1,
			int repeat2,
			double repeatLength
	) {
		int idx = Math.max(0, Utilities.getIndexFromConditionalList(path, checkRailProgress));
		double offset = 0.0D;
		boolean wrapped = false;
		int steps = 0;
		final int maxSteps = path.size() + 4;
		while (steps++ < maxSteps) {
			if (repeat2 > 0 && idx >= repeat2) {
				if (wrapped || repeatLength <= EPS || repeat1 < 0 || repeat1 >= repeat2) {
					break;
				}
				wrapped = true;
				offset += repeatLength;
				idx = repeat1;
			}
			if (idx >= path.size()) {
				break;
			}
			final PathData pd = path.get(idx);
			final double end = pd.getEndDistance() + offset;
			if (end > checkRailProgress + EPS && pd.getDwellTime() > 0L) {
				return end;
			}
			idx++;
		}
		return Double.MAX_VALUE;
	}

	private void finishBlockedScout(
			long vehicleId,
			boolean reserveRail,
			boolean isDeparting,
			Map<UUID, UUID> stagedChainsBeforeBlock,
			Map<UUID, UUID> brakingBeforeBlock,
			Set<UUID> groupsBeforeBlock
	) {
		if (isDeparting || !reserveRail || groupsBeforeBlock.isEmpty()) {
			clearVehicleReservations(vehicleId);
			return;
		}
		// Retain only previously committed chain reservations strictly BEFORE the blocking point.
		final Map<UUID, UUID> existingChain = vehicleChainReservations.get(vehicleId);
		if (existingChain != null) {
			final Iterator<UUID> iter = existingChain.keySet().iterator();
			while (iter.hasNext()) {
				final UUID groupId = iter.next();
				if (!groupsBeforeBlock.contains(groupId)) {
					iter.remove();
					final SignalGroup g = groups.get(groupId);
					if (g != null && g.reservedByVehicleId == vehicleId) {
						g.reservedByVehicleId = 0L;
						g.reservedByBoundaryId = null;
					}
				}
			}
			if (existingChain.isEmpty()) {
				vehicleChainReservations.remove(vehicleId);
			}
		}
		if (!stagedChainsBeforeBlock.isEmpty()) {
			commitChainReservations(vehicleId, stagedChainsBeforeBlock);
		}
		updateBrakingReservations(vehicleId, brakingBeforeBlock);
	}

	private void commitChainReservations(long vehicleId, Map<UUID, UUID> chain) {
		final Map<UUID, UUID> stored = vehicleChainReservations.computeIfAbsent(vehicleId, ignored -> new LinkedHashMap<>());
		for (final Map.Entry<UUID, UUID> entry : chain.entrySet()) {
			final SignalGroup group = groups.get(entry.getKey());
			if (group != null) {
				group.reserve(vehicleId, entry.getValue());
			}
			stored.put(entry.getKey(), entry.getValue());
		}
	}

	private void updateBrakingReservations(long vehicleId, Map<UUID, UUID> fresh) {
		final Map<UUID, UUID> prev = vehicleBrakingReservations.get(vehicleId);
		if (prev != null) {
			final Map<UUID, UUID> chain = vehicleChainReservations.get(vehicleId);
			for (final UUID oldGroupId : prev.keySet()) {
				if (!fresh.containsKey(oldGroupId) && (chain == null || !chain.containsKey(oldGroupId))) {
					final SignalGroup g = groups.get(oldGroupId);
					if (g != null && g.reservedByVehicleId == vehicleId) {
						g.reservedByVehicleId = 0L;
						g.reservedByBoundaryId = null;
					}
				}
			}
		}
		if (fresh.isEmpty()) {
			vehicleBrakingReservations.remove(vehicleId);
		} else {
			for (final Map.Entry<UUID, UUID> entry : fresh.entrySet()) {
				final SignalGroup g = groups.get(entry.getKey());
				if (g != null) {
					g.reserve(vehicleId, entry.getValue());
				}
			}
			vehicleBrakingReservations.put(vehicleId, new LinkedHashMap<>(fresh));
		}
	}

	/**
	 * Runs at the end of each simulator tick AFTER all vehicles have moved.
	 * Computes RED / YELLOW / GREEN / INVALID states for all signal boxes and publishes {@link SignalSnapshot}.
	 */
	public void endTick(Data data) {
		if (topologyDirty) {
			rebuildGroups(data);
		}

		// Pass 1: base states for ENTRY signals (and occupied/invalid detection for all signals).
		for (final SignalBoundary boundary : boundaries.values()) {
			for (int side = 0; side < 2; side++) {
				final boolean forward = side == SignalBoundary.FORWARD;
				if (!boundary.hasBoxes(forward)) {
					boundary.setState(forward, SignalState.INVALID);
					continue;
				}
				final UUID enteringGroupId = boundary.getGroup(forward);
				final UUID oppositeGroupId = boundary.getGroup(!forward);
				final SignalGroup group = enteringGroupId == null ? null : groups.get(enteringGroupId);
				final SignalType type = boundary.getType(forward);
				if (type == SignalType.ATO_SIGNAL) {
					if (group == null) {
						boundary.setState(forward, SignalState.INVALID);
					} else if (boundary.isForcedRed(forward)) {
						boundary.setState(forward, SignalState.RED);
					} else {
						boundary.setState(forward, SignalState.GREEN);
					}
					continue;
				}
				if (enteringGroupId == null || Objects.equals(enteringGroupId, oppositeGroupId)) {
					boundary.setState(forward, SignalState.INVALID);
					continue;
				}
				if (group == null) {
					boundary.setState(forward, SignalState.INVALID);
					continue;
				}
				if (boundary.isForcedRed(forward) || group.isOccupiedUnlessBoundary(boundary.id)) {
					boundary.setState(forward, SignalState.RED);
				} else if (type == SignalType.ENTRY_SIGNAL) {
					boundary.setState(forward, SignalState.GREEN);
				} else {
					// Provisional GREEN for CROSS until Pass 2 resolves exits.
					boundary.setState(forward, SignalState.GREEN);
				}
			}
		}

		// Pass 2: resolve CROSS_SIGNAL (Chain) states; iterate up to 8 times so deep CROSS->...->ENTRY chains settle same tick.
		for (int pass = 0; pass < 8; pass++) {
			boolean anyChanged = false;
			for (final SignalBoundary boundary : boundaries.values()) {
				for (int side = 0; side < 2; side++) {
					final boolean forward = side == SignalBoundary.FORWARD;
					if (!boundary.hasBoxes(forward) || boundary.getType(forward) != SignalType.CROSS_SIGNAL) {
						continue;
					}
					final UUID enteringGroupId = boundary.getGroup(forward);
					final UUID oppositeGroupId = boundary.getGroup(!forward);
					if (enteringGroupId == null || Objects.equals(enteringGroupId, oppositeGroupId)) {
						continue;
					}
					final SignalGroup group = groups.get(enteringGroupId);
					if (group == null || boundary.isForcedRed(forward) || group.isOccupiedUnlessBoundary(boundary.id)) {
						continue;
					}
					final SignalState resolved = resolveCrossSignalState(boundary, forward);
					if (resolved != boundary.getState(forward)) {
						boundary.setState(forward, resolved);
						anyChanged = true;
					}
				}
			}
			if (!anyChanged) {
				break;
			}
		}

		publishSnapshotIfChanged();
	}

	/** Mirrors Create's {@code SignalBoundary.resolveSignalChain}: ALL free -> GREEN, NONE free -> RED, MIX -> YELLOW. */
	private SignalState resolveCrossSignalState(SignalBoundary boundary, boolean forward) {
		final List<SignalBoundary.ChainedBranch> branches = boundary.getChainedBranches(forward);
		boolean allPathsFree = true;
		boolean noPathsFree = true;
		boolean checkedAny = false;

		for (final SignalBoundary.ChainedBranch branch : branches) {
			boolean intermediateBlocked = false;
			for (final UUID midGroupId : branch.intermediateGroups) {
				final SignalGroup midGroup = groups.get(midGroupId);
				if (midGroup != null && midGroup.isOccupiedUnlessBoundary(boundary.id)) {
					intermediateBlocked = true;
					break;
				}
			}
			if (intermediateBlocked) {
				checkedAny = true;
				allPathsFree = false;
				continue;
			}

			final SignalBoundary other = boundaries.get(branch.exitBoundaryId);
			if (other == null) {
				return SignalState.INVALID;
			}
			final boolean otherForward = branch.exitForward;
			if (other.hasBoxes(otherForward)) {
				checkedAny = true;
				final SignalState otherState = other.getState(otherForward);
				allPathsFree &= (otherState == SignalState.GREEN || otherState == SignalState.INVALID);
				noPathsFree &= (otherState == SignalState.RED);
			} else {
				// Dead-end fallback (e.g. terminus platform with only an exit-facing box): check entering block's live occupancy.
				final UUID exitGroupId = other.getGroup(otherForward);
				final UUID oppositeGroupId = other.getGroup(!otherForward);
				if (exitGroupId != null && !Objects.equals(exitGroupId, oppositeGroupId)) {
					final SignalGroup exitGroup = groups.get(exitGroupId);
					if (exitGroup != null) {
						checkedAny = true;
						final boolean exitBlocked = exitGroup.isOccupiedUnlessBoundary(boundary.id);
						allPathsFree &= !exitBlocked;
						noPathsFree &= exitBlocked;
					}
				}
			}
		}

		if (allPathsFree) {
			return SignalState.GREEN;
		}
		return (noPathsFree && checkedAny) ? SignalState.RED : SignalState.YELLOW;
	}

	private void publishSnapshotIfChanged() {
		int hash = (int) (topologyRevision * 31L);
		for (final SignalBoundary boundary : boundaries.values()) {
			hash = hash * 31 + boundary.getState(true).ordinal();
			hash = hash * 31 + boundary.getState(false).ordinal();
			hash = hash * 31 + boundary.getType(true).ordinal();
			hash = hash * 31 + boundary.getType(false).ordinal();
			hash = hash * 31 + boundary.getModelId(true).hashCode();
			hash = hash * 31 + boundary.getModelId(false).hashCode();
			hash = hash * 31 + boundary.getAspectConfig(true).hashCode();
			hash = hash * 31 + boundary.getAspectConfig(false).hashCode();
		}
		for (final SignalGroup group : groups.values()) {
			hash = hash * 31 + (group.isAnyOccupied() ? 1 : 0) + (group.isAnyReserved() ? 2 : 0) + (group.atoZone ? 4 : 0);
		}
		if (hash == lastStateHash && latestSnapshot.topologyRevision == topologyRevision) {
			return;
		}
		lastStateHash = hash;
		stateRevision++;

		final Map<Long, SignalSnapshot.BoxState> boxStates = new HashMap<>(boxPosToBoundary.size() * 2);
		final List<SignalSnapshot.BoundaryView> boundaryViews = new ArrayList<>(boundaries.size());
		for (final SignalBoundary boundary : boundaries.values()) {
			final boolean dual = boundary.isDual();
			final long[] fBoxes = toLongArray(boundary.boxes[SignalBoundary.FORWARD].keySet());
			final long[] bBoxes = toLongArray(boundary.boxes[SignalBoundary.BACKWARD].keySet());
			for (final long pos : fBoxes) {
				boxStates.put(pos, new SignalSnapshot.BoxState(
						boundary.id, boundary.railId, boundary.pos1, boundary.pos2, boundary.position,
						true, boundary.getType(true), boundary.getState(true), boundary.getModelId(true), boundary.getAspectConfig(true), dual
				));
			}
			for (final long pos : bBoxes) {
				boxStates.put(pos, new SignalSnapshot.BoxState(
						boundary.id, boundary.railId, boundary.pos1, boundary.pos2, boundary.position,
						false, boundary.getType(false), boundary.getState(false), boundary.getModelId(false), boundary.getAspectConfig(false), dual
				));
			}
			boundaryViews.add(new SignalSnapshot.BoundaryView(
					boundary.id, boundary.railId, boundary.pos1, boundary.pos2, boundary.position,
					boundary.hasBoxes(true), boundary.getType(true), boundary.getState(true), boundary.getModelId(true), boundary.getAspectConfig(true), boundary.getGroup(true),
					boundary.hasBoxes(false), boundary.getType(false), boundary.getState(false), boundary.getModelId(false), boundary.getAspectConfig(false), boundary.getGroup(false),
					fBoxes, bBoxes
			));
		}

		final List<SignalSnapshot.GroupView> groupViews = new ArrayList<>(groups.size());
		for (final SignalGroup group : groups.values()) {
			groupViews.add(new SignalSnapshot.GroupView(group.id, group.color, group.isAnyOccupied(), group.isAnyReserved(), group.atoZone));
		}

		final Map<String, UUID> singleGroupsCopy = new HashMap<>(railSingleGroup);
		latestSnapshot = new SignalSnapshot(
				topologyRevision,
				stateRevision,
				Collections.unmodifiableMap(boxStates),
				Collections.unmodifiableList(boundaryViews),
				Collections.unmodifiableList(groupViews),
				Collections.unmodifiableMap(singleGroupsCopy)
		);
	}

	private static long[] toLongArray(Set<Long> set) {
		final long[] arr = new long[set.size()];
		int i = 0;
		for (final Long v : set) {
			arr[i++] = v;
		}
		return arr;
	}

	public static Position[] getOrderedEndpoints(Rail rail) {
		if ((Object) rail instanceof IRailEndpoints) {
			final IRailEndpoints endpoints = (IRailEndpoints) (Object) rail;
			return new Position[]{endpoints.emtra$getOrderedPos1(), endpoints.emtra$getOrderedPos2()};
		}
		final ObjectArraySet<Position> set = new ObjectArraySet<>(2);
		rail.writePositions(set);
		Position p1 = null;
		Position p2 = null;
		for (final Position p : set) {
			if (p1 == null) {
				p1 = p;
			} else {
				p2 = p;
			}
		}
		if (p1 == null) {
			p1 = new Position(0, 0, 0);
		}
		if (p2 == null) {
			p2 = p1;
		}
		return p1.compareTo(p2) <= 0 ? new Position[]{p1, p2} : new Position[]{p2, p1};
	}

	public void load() {
		if (saveFile == null || Files.notExists(saveFile)) {
			return;
		}
		try {
			final String raw = Files.readString(saveFile, StandardCharsets.UTF_8);
			final JsonElement parsed = JsonParser.parseString(raw);
			if (!parsed.isJsonObject()) {
				return;
			}
			final JsonObject root = parsed.getAsJsonObject();
			boundaries.clear();
			boxPosToBoundary.clear();
			pendingLoadedChainReservations.clear();
			if (root.has("boundaries") && root.get("boundaries").isJsonArray()) {
				for (final JsonElement elem : root.getAsJsonArray("boundaries")) {
					if (elem.isJsonObject()) {
						final SignalBoundary boundary = SignalBoundary.fromJson(elem.getAsJsonObject());
						if (boundary != null) {
							boundaries.put(boundary.id, boundary);
							for (final Long boxPos : boundary.boxes[SignalBoundary.FORWARD].keySet()) {
								boxPosToBoundary.put(boxPos, boundary.id);
							}
							for (final Long boxPos : boundary.boxes[SignalBoundary.BACKWARD].keySet()) {
								boxPosToBoundary.put(boxPos, boundary.id);
							}
						}
					}
				}
			}
			if (root.has("chainReservations") && root.get("chainReservations").isJsonArray()) {
				for (final JsonElement elem : root.getAsJsonArray("chainReservations")) {
					if (!elem.isJsonObject()) {
						continue;
					}
					final JsonObject obj = elem.getAsJsonObject();
					try {
						final long vehicleId = obj.get("vehicleId").getAsLong();
						final UUID groupBoundaryId = UUID.fromString(obj.get("groupBoundaryId").getAsString());
						final boolean groupForward = obj.get("groupForward").getAsBoolean();
						final UUID guardBoundaryId = UUID.fromString(obj.get("guardBoundaryId").getAsString());
						if (vehicleId != 0L) {
							pendingLoadedChainReservations.add(new SavedChainReservation(vehicleId, groupBoundaryId, groupForward, guardBoundaryId));
						}
					} catch (Exception ignored) {
					}
				}
			}
			topologyDirty = true;
			saveDirty = false;
			EmtraMod.LOGGER.info("Loaded {} EMTRA signal boundaries from {}", boundaries.size(), saveFile);
		} catch (Exception exception) {
			EmtraMod.LOGGER.warn("Could not load EMTRA signal boundaries from {}", saveFile, exception);
		}
	}

	private void restoreLoadedChainReservations() {
		for (final SavedChainReservation saved : pendingLoadedChainReservations) {
			final SignalBoundary groupBoundary = boundaries.get(saved.groupBoundaryId);
			final SignalBoundary guardBoundary = boundaries.get(saved.guardBoundaryId);
			if (groupBoundary == null || guardBoundary == null) {
				continue;
			}
			final UUID groupId = groupBoundary.getGroup(saved.groupForward);
			if (groupId == null || !groups.containsKey(groupId)) {
				continue;
			}
			vehicleChainReservations
					.computeIfAbsent(saved.vehicleId, ignored -> new LinkedHashMap<>())
					.put(groupId, guardBoundary.id);
		}
		pendingLoadedChainReservations.clear();
	}

	public void saveIfDirty(boolean force) {
		if (saveFile == null || (!force && !saveDirty)) {
			return;
		}
		try {
			final Path parent = saveFile.toAbsolutePath().getParent();
			if (parent != null) {
				Files.createDirectories(parent);
			}
			final JsonObject root = new JsonObject();
			root.addProperty("version", 1);
			final JsonArray array = new JsonArray();
			for (final SignalBoundary boundary : boundaries.values()) {
				array.add(boundary.toJson());
			}
			root.add("boundaries", array);
			if (!vehicleChainReservations.isEmpty()) {
				final Map<UUID, SavedGroupAnchor> groupAnchors = new HashMap<>();
				for (final SignalBoundary boundary : boundaries.values()) {
					final UUID gf = boundary.getGroup(true);
					if (gf != null) {
						groupAnchors.putIfAbsent(gf, new SavedGroupAnchor(boundary.id, true));
					}
					final UUID gb = boundary.getGroup(false);
					if (gb != null) {
						groupAnchors.putIfAbsent(gb, new SavedGroupAnchor(boundary.id, false));
					}
				}
				final JsonArray resArray = new JsonArray();
				for (final Map.Entry<Long, Map<UUID, UUID>> entry : vehicleChainReservations.entrySet()) {
					final long vehicleId = entry.getKey();
					for (final Map.Entry<UUID, UUID> res : entry.getValue().entrySet()) {
						final SavedGroupAnchor anchor = groupAnchors.get(res.getKey());
						if (anchor == null || res.getValue() == null) {
							continue;
						}
						final JsonObject obj = new JsonObject();
						obj.addProperty("vehicleId", vehicleId);
						obj.addProperty("groupBoundaryId", anchor.boundaryId.toString());
						obj.addProperty("groupForward", anchor.forward);
						obj.addProperty("guardBoundaryId", res.getValue().toString());
						resArray.add(obj);
					}
				}
				if (!resArray.isEmpty()) {
					root.add("chainReservations", resArray);
				}
			}
			final Path temp = Files.createTempFile(parent, "emtra-signals-", ".tmp");
			try {
				Files.writeString(temp, GSON.toJson(root), StandardCharsets.UTF_8);
				try {
					Files.move(temp, saveFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
				} catch (AtomicMoveNotSupportedException ignored) {
					Files.move(temp, saveFile, StandardCopyOption.REPLACE_EXISTING);
				}
			} finally {
				Files.deleteIfExists(temp);
			}
			saveDirty = false;
		} catch (IOException exception) {
			EmtraMod.LOGGER.warn("Could not save EMTRA signal boundaries to {}", saveFile, exception);
		}
	}

	private static final class SavedGroupAnchor {
		final UUID boundaryId;
		final boolean forward;

		SavedGroupAnchor(UUID boundaryId, boolean forward) {
			this.boundaryId = boundaryId;
			this.forward = forward;
		}
	}

	private static final class SavedChainReservation {
		final long vehicleId;
		final UUID groupBoundaryId;
		final boolean groupForward;
		final UUID guardBoundaryId;

		SavedChainReservation(long vehicleId, UUID groupBoundaryId, boolean groupForward, UUID guardBoundaryId) {
			this.vehicleId = vehicleId;
			this.groupBoundaryId = groupBoundaryId;
			this.groupForward = groupForward;
			this.guardBoundaryId = guardBoundaryId;
		}
	}

	private static final class NodeEntry {
		final Position node;
		final Rail fromRail;

		NodeEntry(Position node, Rail fromRail) {
			this.node = node;
			this.fromRail = fromRail;
		}
	}

	private static final class ChainNodeEntry {
		final Position node;
		final Rail fromRail;
		final Angle expectedAngle;
		final List<UUID> intermediateGroups;
		@Nullable
		final SignalBoundary fallbackBoundary;
		final boolean fallbackForward;
		final List<UUID> fallbackIntermediates;

		ChainNodeEntry(
				Position node,
				Rail fromRail,
				Angle expectedAngle,
				List<UUID> intermediateGroups,
				@Nullable SignalBoundary fallbackBoundary,
				boolean fallbackForward,
				List<UUID> fallbackIntermediates
		) {
			this.node = node;
			this.fromRail = fromRail;
			this.expectedAngle = expectedAngle;
			this.intermediateGroups = intermediateGroups;
			this.fallbackBoundary = fallbackBoundary;
			this.fallbackForward = fallbackForward;
			this.fallbackIntermediates = fallbackIntermediates;
		}
	}

	private static final class RailEntry {
		final Rail rail;
		final String hexId;
		final Position pos1;
		final Position pos2;

		RailEntry(Rail rail, String hexId, Position pos1, Position pos2) {
			this.rail = rail;
			this.hexId = hexId;
			this.pos1 = pos1;
			this.pos2 = pos2;
		}
	}
}
