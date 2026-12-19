package com.egehew.emtra.render;

/**
 * Pure, headless-testable smoothing step calculation for MTR's client-side {@code VehicleExtension}.
 * <p>
 * MTR's stock {@code getSmoothedVehicleCarsAndPositions} uses {@code speed / 10.0} while moving and
 * switches instantaneously to {@code 2.147483647E9} the moment {@code speed == 0}. During slow station
 * braking the drift barely converges, then collapses in a single frame on stop, producing a visible
 * mini-teleport/slide at platforms. This helper converges drift smoothly during braking (without ever
 * rolling backward while moving forward) and eases any residual offset cleanly to rest at {@code speed == 0},
 * while still snapping genuine warps (&gt; 2.0 blocks) immediately.
 */
public final class VehicleStopSmoothing {

	public static final double SNAP_EPSILON = 0.002D;
	public static final double WARP_SNAP_DISTANCE = 2.0D;
	public static final double EXP_RATE_PER_MS = 0.006D;
	public static final double MIN_CONVERGE_RATE = 0.0002D;
	public static final double MAX_STOP_RATE = 0.0025D;
	public static final double MAX_REVERSE_STOP_RATE = 0.0010D;
	public static final double MOVING_REVERSE_SPEED_RATIO = 0.6D;

	private VehicleStopSmoothing() {
	}

	public static double computeSmoothStep(long millisElapsed, double speed, double doorValue, double adjustment) {
		if (doorValue > 0.0D || millisElapsed <= 0L) {
			return 0.0D;
		}
		final double absAdj = Math.abs(adjustment);
		if (absAdj <= SNAP_EPSILON || absAdj > WARP_SNAP_DISTANCE) {
			return absAdj;
		}
		final double dt = (double) millisElapsed;
		final double baseRate = speed > 0.0D ? (speed / 10.0D) : 0.0D;
		final double maxRate = (speed <= 0.0D && adjustment < 0.0D) ? MAX_REVERSE_STOP_RATE : MAX_STOP_RATE;
		final double adaptiveRate = Math.min(maxRate, Math.max(MIN_CONVERGE_RATE, absAdj * EXP_RATE_PER_MS));
		double rate = Math.max(baseRate, adaptiveRate);
		if (speed > 0.0D && adjustment < 0.0D) {
			// Cap backward adjustment while moving forward so braking trains never visibly roll backward.
			rate = Math.min(rate, speed * MOVING_REVERSE_SPEED_RATIO);
		}
		return dt * rate;
	}
}
