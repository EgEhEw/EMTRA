package com.egehew.emtra.render;

/** Bounds of the inclusive, unit-step loops used by MTR and JCM for platform checks. */
public final class DoorScan {
	public static final int BYPASS = Integer.MIN_VALUE;

	private DoorScan() {}

	public static int lastBlock(double start, double end) {
		if (!(start >= -30000064 && end <= 30000064 && end >= start && end - start <= 64)) return BYPASS;
		int block = (int) Math.floor(start);
		for (double next = start + 1; next <= end; next++) {
			// Bypass non-contiguous scans near a floating-point boundary.
			if ((int) Math.floor(next) != ++block) return BYPASS;
		}
		return block;
	}
}
