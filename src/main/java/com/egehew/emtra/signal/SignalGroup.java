package com.egehew.emtra.signal;

import javax.annotation.Nullable;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * A contiguous section of track bounded by {@link SignalBoundary} points, mirroring Create's {@code SignalEdgeGroup}.
 */
public final class SignalGroup {

	public final UUID id;
	public EdgeGroupColor color = EdgeGroupColor.YELLOW;

	/** True if this block is entered via an {@link SignalType#ATO_SIGNAL} (MTR moving-block territory). */
	public boolean atoZone = false;

	/** Vehicles whose physical body currently overlaps this group (rebuilt every simulator tick). */
	public final Set<Long> occupyingVehicles = new HashSet<>();

	/** Vehicle currently reserving this group (0 if unreserved). */
	public long reservedByVehicleId = 0L;

	/** Boundary through which the reserving vehicle is entering this group (null if unreserved). */
	@Nullable
	public UUID reservedByBoundaryId = null;

	/** Direct intersecting groups (e.g. diamond rail crossings without a shared node). */
	public final Set<UUID> intersecting = new HashSet<>();

	/** Transitive closure of intersecting groups including {@code this}. */
	public final Set<SignalGroup> intersectingResolved = new HashSet<>();

	/** Groups separated from this group by a SignalBoundary (used for graph coloring). */
	public final Set<UUID> adjacent = new HashSet<>();

	public SignalGroup(UUID id) {
		this.id = id;
		this.intersectingResolved.add(this);
	}

	public void clearTickState() {
		occupyingVehicles.clear();
		reservedByVehicleId = 0L;
		reservedByBoundaryId = null;
	}

	public void reserve(long vehicleId, UUID boundaryId) {
		reservedByVehicleId = vehicleId;
		reservedByBoundaryId = boundaryId;
	}

	/**
	 * True if any group in the intersecting cluster is physically occupied or reserved by another vehicle.
	 * Matches Create's {@code SignalEdgeGroup.isOccupiedUnless(Train)}.
	 */
	public boolean isOccupiedUnlessVehicle(long vehicleId) {
		for (final SignalGroup group : intersectingResolved) {
			if (group.isThisOccupiedUnlessVehicle(vehicleId)) {
				return true;
			}
		}
		return false;
	}

	private boolean isThisOccupiedUnlessVehicle(long vehicleId) {
		if (reservedByVehicleId != 0L && reservedByVehicleId != vehicleId) {
			return true;
		}
		if (occupyingVehicles.size() > 1) {
			return true;
		}
		return !occupyingVehicles.isEmpty() && !occupyingVehicles.contains(vehicleId);
	}

	/**
	 * True if any group in the intersecting cluster is physically occupied by any vehicle,
	 * or reserved through a different boundary.
	 * Matches Create's {@code SignalEdgeGroup.isOccupiedUnless(SignalBoundary)}.
	 */
	public boolean isOccupiedUnlessBoundary(UUID boundaryId) {
		for (final SignalGroup group : intersectingResolved) {
			if (group.isThisOccupiedUnlessBoundary(boundaryId)) {
				return true;
			}
		}
		return false;
	}

	private boolean isThisOccupiedUnlessBoundary(UUID boundaryId) {
		return !occupyingVehicles.isEmpty()
				|| (reservedByBoundaryId != null && !reservedByBoundaryId.equals(boundaryId));
	}

	public boolean isAnyOccupied() {
		for (final SignalGroup group : intersectingResolved) {
			if (!group.occupyingVehicles.isEmpty()) {
				return true;
			}
		}
		return false;
	}

	public boolean isAnyReserved() {
		for (final SignalGroup group : intersectingResolved) {
			if (group.reservedByVehicleId != 0L) {
				return true;
			}
		}
		return false;
	}
}
