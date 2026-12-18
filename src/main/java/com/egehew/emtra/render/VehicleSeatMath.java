package com.egehew.emtra.render;

/**
 * Pure geometry safeguard for MTR vehicle {@code SEAT} boxes.
 * <p>
 * Several community MTR 4 packs (e.g., R160, R68) place flat 0-thickness {@code SEAT} plates directly at
 * {@code FLOOR} height instead of on top of the cushion, which would sink the seated player {@code 0.72}
 * blocks into the floor. When a seat's top surface is at or within {@link #FLOOR_LEVEL_TOLERANCE} blocks
 * of its adjacent car floor, we lift the seating surface to {@code floorY + 0.4} blocks while leaving
 * properly elevated seats (e.g., ABB, SD160) completely untouched.
 */
public final class VehicleSeatMath {

	/** Fallback seat cushion height above the floor when a pack places flat SEAT markers on the floor. */
	public static final double FLOOR_SEAT_OFFSET = 0.4D;
	/** Maximum height above (or below) the matching floor still treated as a floor-level SEAT marker. */
	public static final double FLOOR_LEVEL_TOLERANCE = 0.15D;
	/** Horizontal search radius (squared, 3.0 blocks) to match the seat's own deck on low-floor / split-level cars. */
	private static final double NEARBY_FLOOR_MAX_DIST_SQ = 9.0D;

	private VehicleSeatMath() {
	}

	/**
	 * Resolves the effective seat surface Y coordinate in car-local space.
	 *
	 * @param seatCenterX seat box center X
	 * @param seatMaxY    seat box top Y
	 * @param seatCenterZ seat box center Z
	 * @param floorBoxes  flat array of floor boxes as {@code [minX, maxY, minZ, maxX, maxZ]} (5 doubles per floor)
	 * @return {@code floorY + 0.4} if the seat lies at floor level, otherwise {@code seatMaxY} unchanged
	 */
	public static double resolveSeatTopY(double seatCenterX, double seatMaxY, double seatCenterZ, double[] floorBoxes) {
		if (floorBoxes == null || floorBoxes.length < 5) {
			return seatMaxY;
		}
		final double maxCandidateFloorY = seatMaxY + FLOOR_LEVEL_TOLERANCE;
		double bestNearbyFloorY = Double.NEGATIVE_INFINITY;
		double bestAnyFloorY = Double.NEGATIVE_INFINITY;

		for (int i = 0; i + 4 < floorBoxes.length; i += 5) {
			final double minX = floorBoxes[i];
			final double floorMaxY = floorBoxes[i + 1];
			final double minZ = floorBoxes[i + 2];
			final double maxX = floorBoxes[i + 3];
			final double maxZ = floorBoxes[i + 4];
			if (floorMaxY > maxCandidateFloorY) {
				continue;
			}
			if (floorMaxY > bestAnyFloorY) {
				bestAnyFloorY = floorMaxY;
			}
			final double dx = Math.max(0.0D, Math.max(minX - seatCenterX, seatCenterX - maxX));
			final double dz = Math.max(0.0D, Math.max(minZ - seatCenterZ, seatCenterZ - maxZ));
			if (dx * dx + dz * dz <= NEARBY_FLOOR_MAX_DIST_SQ && floorMaxY > bestNearbyFloorY) {
				bestNearbyFloorY = floorMaxY;
			}
		}

		final double floorY = bestNearbyFloorY != Double.NEGATIVE_INFINITY ? bestNearbyFloorY : bestAnyFloorY;
		if (floorY == Double.NEGATIVE_INFINITY) {
			return seatMaxY;
		}
		if (seatMaxY <= floorY + FLOOR_LEVEL_TOLERANCE) {
			return floorY + FLOOR_SEAT_OFFSET;
		}
		return seatMaxY;
	}
}
