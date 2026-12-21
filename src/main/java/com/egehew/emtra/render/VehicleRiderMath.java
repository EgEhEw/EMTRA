package com.egehew.emtra.render;

/**
 * Pure car-local motion and remote seat matching math for passengers riding MTR vehicles.
 */
public final class VehicleRiderMath {
	/** Squared car-local distance tolerance (~0.15 blocks) for matching a remote rider to a seat base. */
	public static final double REMOTE_SEAT_MATCH_DIST_SQ = 0.0225D;
	/** Smooth walking step per tick when crossing a gangway between cars. */
	public static final float GANGWAY_STEP_DISTANCE = 0.18F;
	/** Minimum car-local horizontal movement per tick treated as walking. */
	public static final double IDLE_EPSILON = 1.0E-3D;
	/** Maximum per-tick car-local step fed to walkAnimation (prevents teleport spikes). */
	public static final double MAX_STEP_DISTANCE = 0.5D;

	private VehicleRiderMath() {
	}

	public static final class TickSample {
		public boolean initialized;
		public int car;
		public double x;
		public double z;
	}

	/** Matches a remote rider's car-local coordinates against a resolved seat base. */
	public static boolean matchesSeatBase(
			double riderX, double riderY, double riderZ,
			double seatBaseX, double seatBaseY, double seatBaseZ) {
		double dx = riderX - seatBaseX;
		double dy = riderY - seatBaseY;
		double dz = riderZ - seatBaseZ;
		return dx * dx + dy * dy + dz * dz <= REMOTE_SEAT_MATCH_DIST_SQ;
	}

	/**
	 * Advances a remote rider's per-tick car-local sample and returns the horizontal distance
	 * to feed into {@code LivingEntity.updateWalkAnimation(float)}.
	 */
	public static float computeRemoteTickStep(TickSample sample, int car, double localX, double localZ, boolean seated) {
		boolean hadPrevious = sample.initialized;
		int prevCar = sample.car;
		double prevX = sample.x;
		double prevZ = sample.z;

		sample.initialized = true;
		sample.car = car;
		sample.x = localX;
		sample.z = localZ;

		if (seated || !hadPrevious) {
			return 0.0F;
		}
		if (car != prevCar) {
			return GANGWAY_STEP_DISTANCE;
		}
		double dist = Math.hypot(localX - prevX, localZ - prevZ);
		if (dist < IDLE_EPSILON) {
			return 0.0F;
		}
		return (float) Math.min(dist, MAX_STEP_DISTANCE);
	}
}
