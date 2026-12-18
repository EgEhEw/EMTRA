package com.egehew.emtra.render;

import org.mtr.core.data.Rail;
import org.mtr.core.tool.Vector;

/**
 * Pure, headless-testable occlusion math shared by {@link FastOcclusion} and {@link FastOcclusionCullingInstance}:
 * <ul>
 *   <li>Zero-allocation Amanatides-Woo 3D DDA line-of-sight raycasting backed by {@link SparseOcclusionCache}.</li>
 *   <li>Precomputed coarse-to-fine 1D curve sampling + air-checked tunnel/bridge clearance probes along {@link Rail}.</li>
 *   <li>Bounded adaptive surface DDA for large AABBs (MSD catenaries, long vehicles).</li>
 * </ul>
 */
public final class FastOcclusionMath {

	/** Pure voxel opacity query so DDA & rail visibility logic can be tested headlessly without a live Minecraft world. */
	@FunctionalInterface
	public interface VoxelOpaqueSampler {
		boolean isOpaque(int x, int y, int z);
	}

	/** Precomputed coarse-to-fine 1D curve samples + overhead/lateral air probes for one {@link Rail}. */
	public static final class RailSamples {
		public final Rail rail;
		public final double minX, minY, minZ, maxX, maxY, maxZ;
		/** Flat (x, y, z) triplets along rail centerline (y + 0.5), ordered coarse-to-fine. */
		public final float[] centerPts;
		/** Flat (x, y, z) triplets for tunnel/bridge clearance (+2.5 up, +/-1.8 sideways), tested only if non-opaque. */
		public final float[] envelopePts;

		RailSamples(Rail rail, double minX, double minY, double minZ, double maxX, double maxY, double maxZ,
					float[] centerPts, float[] envelopePts) {
			this.rail = rail;
			this.minX = minX;
			this.minY = minY;
			this.minZ = minZ;
			this.maxX = maxX;
			this.maxY = maxY;
			this.maxZ = maxZ;
			this.centerPts = centerPts;
			this.envelopePts = envelopePts;
		}
	}

	private FastOcclusionMath() {
	}

	public static RailSamples computeRailSamples(Rail rail) {
		final double minX = rail.railMath.minX;
		final double minY = rail.railMath.minY;
		final double minZ = rail.railMath.minZ;
		final double maxX = rail.railMath.maxX;
		final double maxY = rail.railMath.maxY;
		final double maxZ = rail.railMath.maxZ;
		final double length = rail.railMath.getLength();

		if (!(length > 0.05D) || Double.isNaN(length)) {
			final float cx = (float) ((minX + maxX) * 0.5D + 0.5D);
			final float cy = (float) (minY + 0.5D);
			final float cz = (float) ((minZ + maxZ) * 0.5D + 0.5D);
			return new RailSamples(rail, minX, minY, minZ, maxX, maxY, maxZ,
					new float[]{cx, cy, cz},
					new float[]{cx, cy + 2.0F, cz});
		}

		// Centerline samples: step every ~2.5m (capped at 36 samples for very long rails), ordered coarse-to-fine.
		final int centerCount = Math.max(2, Math.min(36, (int) Math.ceil(length / 2.5D) + 1));
		final int[] centerOrder = coarseToFineOrder(centerCount);
		final float[] centerPts = new float[centerCount * 3];
		for (int i = 0; i < centerCount; i++) {
			final double d = (centerCount == 1) ? 0.0D : (length * centerOrder[i] / (centerCount - 1));
			final Vector p = rail.railMath.getPosition(d, false);
			final int base = i * 3;
			centerPts[base] = (float) p.x();
			centerPts[base + 1] = (float) (p.y() + 0.5D);
			centerPts[base + 2] = (float) p.z();
		}

		// Envelope probes (overhead y+2.5 and lateral +/-1.8 at y+1.2) every ~7m (capped at 14 stations = 42 probes).
		// Tested with requireTargetNonOpaque = true so tunnels peeking around pillars stay visible while underground rails stay culled!
		final int envStations = Math.max(2, Math.min(14, (int) Math.ceil(length / 7.0D) + 1));
		final int[] envOrder = coarseToFineOrder(envStations);
		final float[] envPts = new float[envStations * 9];
		final double eps = Math.min(0.5D, length * 0.25D);
		for (int i = 0; i < envStations; i++) {
			final double d = (envStations == 1) ? 0.0D : (length * envOrder[i] / (envStations - 1));
			final Vector p = rail.railMath.getPosition(d, false);
			final Vector pA = rail.railMath.getPosition(Math.max(0.0D, d - eps), false);
			final Vector pB = rail.railMath.getPosition(Math.min(length, d + eps), false);
			final double tx = pB.x() - pA.x();
			final double tz = pB.z() - pA.z();
			final double tLen = Math.sqrt(tx * tx + tz * tz);
			final double rx, rz;
			if (tLen > 1e-4D) {
				rx = (-tz / tLen) * 1.8D;
				rz = (tx / tLen) * 1.8D;
			} else {
				rx = 1.8D;
				rz = 0.0D;
			}
			final int base = i * 9;
			// Overhead (+2.5 above rail base)
			envPts[base] = (float) p.x();
			envPts[base + 1] = (float) (p.y() + 2.5D);
			envPts[base + 2] = (float) p.z();
			// Right (+1.8 lateral, +1.2 height)
			envPts[base + 3] = (float) (p.x() + rx);
			envPts[base + 4] = (float) (p.y() + 1.2D);
			envPts[base + 5] = (float) (p.z() + rz);
			// Left (-1.8 lateral, +1.2 height)
			envPts[base + 6] = (float) (p.x() - rx);
			envPts[base + 7] = (float) (p.y() + 1.2D);
			envPts[base + 8] = (float) (p.z() - rz);
		}

		return new RailSamples(rail, minX, minY, minZ, maxX, maxY, maxZ, centerPts, envPts);
	}

	/**
	 * Tests whether a rail is visible from camera {@code (cx, cy, cz)} using precomputed 1D curve samples.
	 */
	public static boolean isRailVisible(
			RailSamples samples,
			double cx, double cy, double cz,
			int reach,
			SparseOcclusionCache opacityCache,
			VoxelOpaqueSampler sampler
	) {
		final double maxDist = reach + 16.0D;
		if (aabbHorizontalDistSq(samples.minX, samples.maxX, samples.minZ, samples.maxZ, cx, cz) > maxDist * maxDist) {
			return false;
		}
		if (cy < samples.minY - maxDist || cy > samples.maxY + maxDist) {
			return false;
		}
		// Never cull a rail when the camera is right inside/adjacent to its immediate trackbed clearance.
		if (cx >= samples.minX - 2.0D && cx <= samples.maxX + 2.0D
				&& cy >= samples.minY - 1.5D && cy <= samples.maxY + 3.5D
				&& cz >= samples.minZ - 2.0D && cz <= samples.maxZ + 2.0D) {
			return true;
		}

		final int camBlockX = floor(cx);
		final int camBlockY = floor(cy);
		final int camBlockZ = floor(cz);

		// 1. Centerline curve points (allow target voxel so flush street tram rails never self-occlude).
		final float[] centerPts = samples.centerPts;
		for (int i = 0; i < centerPts.length; i += 3) {
			if (isPointVisible(cx, cy, cz, centerPts[i], centerPts[i + 1], centerPts[i + 2],
					false, camBlockX, camBlockY, camBlockZ, reach, opacityCache, sampler)) {
				return true;
			}
		}

		// 2. Envelope probes (+2.5 up, +/-1.8 sideways) — require target voxel itself to be non-opaque
		//    so underground rails never poke through a 2-block roof while open tunnels peeking around pillars stay visible.
		final float[] envPts = samples.envelopePts;
		for (int i = 0; i < envPts.length; i += 3) {
			if (isPointVisible(cx, cy, cz, envPts[i], envPts[i + 1], envPts[i + 2],
					true, camBlockX, camBlockY, camBlockZ, reach, opacityCache, sampler)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Bounded adaptive surface DDA visibility test for large AABBs (MSD catenaries, long vehicles, etc.).
	 * Casts at most ~64 rays instead of Logisticscraft's O(W*H*D) full-volume scan.
	 */
	public static boolean isLargeAABBVisible(
			double minX, double minY, double minZ,
			double maxX, double maxY, double maxZ,
			double cx, double cy, double cz,
			int reach,
			SparseOcclusionCache opacityCache,
			VoxelOpaqueSampler sampler
	) {
		final double eMinX = minX - 0.5D, eMinY = minY - 0.5D, eMinZ = minZ - 0.5D;
		final double eMaxX = maxX + 0.5D, eMaxY = maxY + 0.5D, eMaxZ = maxZ + 0.5D;

		if (cx >= eMinX && cx <= eMaxX && cy >= eMinY && cy <= eMaxY && cz >= eMinZ && cz <= eMaxZ) {
			return true;
		}

		final double nearX = clamp(cx, eMinX, eMaxX);
		final double nearY = clamp(cy, eMinY, eMaxY);
		final double nearZ = clamp(cz, eMinZ, eMaxZ);
		final double limit = reach - 2.0D;
		if (Math.abs(nearX - cx) > limit || Math.abs(nearY - cy) > limit || Math.abs(nearZ - cz) > limit) {
			return false;
		}

		final double cMinX = Math.max(eMinX, cx - limit), cMaxX = Math.min(eMaxX, cx + limit);
		final double cMinY = Math.max(eMinY, cy - limit), cMaxY = Math.min(eMaxY, cy + limit);
		final double cMinZ = Math.max(eMinZ, cz - limit), cMaxZ = Math.min(eMaxZ, cz + limit);
		if (cMinX > cMaxX || cMinY > cMaxY || cMinZ > cMaxZ) {
			return false;
		}

		final int camBlockX = floor(cx);
		final int camBlockY = floor(cy);
		final int camBlockZ = floor(cz);

		// 1. Nearest point and center (fast-path for visible objects).
		if (isPointVisible(cx, cy, cz, nearX, nearY, nearZ, false, camBlockX, camBlockY, camBlockZ, reach, opacityCache, sampler)) {
			return true;
		}
		final double midX = (cMinX + cMaxX) * 0.5D;
		final double midY = (cMinY + cMaxY) * 0.5D;
		final double midZ = (cMinZ + cMaxZ) * 0.5D;
		if (isPointVisible(cx, cy, cz, midX, midY, midZ, false, camBlockX, camBlockY, camBlockZ, reach, opacityCache, sampler)) {
			return true;
		}

		// 2. 8 corners of clamped AABB.
		for (int corner = 0; corner < 8; corner++) {
			final double tx = (corner & 1) == 0 ? cMinX : cMaxX;
			final double ty = (corner & 2) == 0 ? cMinY : cMaxY;
			final double tz = (corner & 4) == 0 ? cMinZ : cMaxZ;
			if (isPointVisible(cx, cy, cz, tx, ty, tz, false, camBlockX, camBlockY, camBlockZ, reach, opacityCache, sampler)) {
				return true;
			}
		}

		// 3. Adaptive strided grid on the up to 3 camera-facing faces.
		final double sx = cMaxX - cMinX;
		final double sy = cMaxY - cMinY;
		final double sz = cMaxZ - cMinZ;

		if (cx < cMinX || cx > cMaxX) {
			final double fx = cx < cMinX ? cMinX : cMaxX;
			final int nY = gridSamples(sy, 4);
			final int nZ = gridSamples(sz, 8);
			for (int iy = 0; iy < nY; iy++) {
				final double ty = sampleCoord(cMinY, cMaxY, iy, nY);
				for (int iz = 0; iz < nZ; iz++) {
					final double tz = sampleCoord(cMinZ, cMaxZ, iz, nZ);
					if (isPointVisible(cx, cy, cz, fx, ty, tz, false, camBlockX, camBlockY, camBlockZ, reach, opacityCache, sampler)) {
						return true;
					}
				}
			}
		}
		if (cz < cMinZ || cz > cMaxZ) {
			final double fz = cz < cMinZ ? cMinZ : cMaxZ;
			final int nY = gridSamples(sy, 4);
			final int nX = gridSamples(sx, 8);
			for (int iy = 0; iy < nY; iy++) {
				final double ty = sampleCoord(cMinY, cMaxY, iy, nY);
				for (int ix = 0; ix < nX; ix++) {
					final double tx = sampleCoord(cMinX, cMaxX, ix, nX);
					if (isPointVisible(cx, cy, cz, tx, ty, fz, false, camBlockX, camBlockY, camBlockZ, reach, opacityCache, sampler)) {
						return true;
					}
				}
			}
		}
		if (cy < cMinY || cy > cMaxY) {
			final double fy = cy < cMinY ? cMinY : cMaxY;
			final int nX = gridSamples(sx, 6);
			final int nZ = gridSamples(sz, 6);
			for (int ix = 0; ix < nX; ix++) {
				final double tx = sampleCoord(cMinX, cMaxX, ix, nX);
				for (int iz = 0; iz < nZ; iz++) {
					final double tz = sampleCoord(cMinZ, cMaxZ, iz, nZ);
					if (isPointVisible(cx, cy, cz, tx, fy, tz, false, camBlockX, camBlockY, camBlockZ, reach, opacityCache, sampler)) {
						return true;
					}
				}
			}
		}

		return false;
	}

	/**
	 * Zero-allocation Amanatides-Woo 3D DDA line-of-sight raycast from {@code (cx, cy, cz)} to {@code (tx, ty, tz)}.
	 * Never rejects the camera's own starting voxel (wall-clipping tolerance); caches voxel opacity in
	 * {@code opacityCache} relative to {@code (camBlockX, camBlockY, camBlockZ)}.
	 */
	public static boolean isPointVisible(
			double cx, double cy, double cz,
			double tx, double ty, double tz,
			boolean requireTargetNonOpaque,
			int camBlockX, int camBlockY, int camBlockZ,
			int reach,
			SparseOcclusionCache opacityCache,
			VoxelOpaqueSampler sampler
	) {
		int x = floor(cx);
		int y = floor(cy);
		int z = floor(cz);
		final int ex = floor(tx);
		final int ey = floor(ty);
		final int ez = floor(tz);

		if (x == ex && y == ey && z == ez) {
			return true;
		}
		if (Math.abs(ex - camBlockX) >= reach || Math.abs(ey - camBlockY) >= reach || Math.abs(ez - camBlockZ) >= reach) {
			return false;
		}
		if (requireTargetNonOpaque && isOpaqueCached(ex, ey, ez, camBlockX, camBlockY, camBlockZ, reach, opacityCache, sampler)) {
			return false;
		}

		final double dx = tx - cx;
		final double dy = ty - cy;
		final double dz = tz - cz;

		final int stepX = dx > 0.0D ? 1 : (dx < 0.0D ? -1 : 0);
		final int stepY = dy > 0.0D ? 1 : (dy < 0.0D ? -1 : 0);
		final int stepZ = dz > 0.0D ? 1 : (dz < 0.0D ? -1 : 0);

		final double tDeltaX = stepX != 0 ? Math.abs(1.0D / dx) : Double.POSITIVE_INFINITY;
		final double tDeltaY = stepY != 0 ? Math.abs(1.0D / dy) : Double.POSITIVE_INFINITY;
		final double tDeltaZ = stepZ != 0 ? Math.abs(1.0D / dz) : Double.POSITIVE_INFINITY;

		double tMaxX = stepX > 0 ? ((x + 1.0D - cx) * tDeltaX) : (stepX < 0 ? ((cx - x) * tDeltaX) : Double.POSITIVE_INFINITY);
		double tMaxY = stepY > 0 ? ((y + 1.0D - cy) * tDeltaY) : (stepY < 0 ? ((cy - y) * tDeltaY) : Double.POSITIVE_INFINITY);
		double tMaxZ = stepZ > 0 ? ((z + 1.0D - cz) * tDeltaZ) : (stepZ < 0 ? ((cz - z) * tDeltaZ) : Double.POSITIVE_INFINITY);

		final int maxSteps = Math.abs(ex - x) + Math.abs(ey - y) + Math.abs(ez - z);
		for (int s = 0; s < maxSteps; s++) {
			if (tMaxX < tMaxY) {
				if (tMaxX < tMaxZ) {
					x += stepX;
					tMaxX += tDeltaX;
				} else {
					z += stepZ;
					tMaxZ += tDeltaZ;
				}
			} else {
				if (tMaxY < tMaxZ) {
					y += stepY;
					tMaxY += tDeltaY;
				} else {
					z += stepZ;
					tMaxZ += tDeltaZ;
				}
			}
			if (x == ex && y == ey && z == ez) {
				return true;
			}
			if (isOpaqueCached(x, y, z, camBlockX, camBlockY, camBlockZ, reach, opacityCache, sampler)) {
				return false;
			}
		}
		return true;
	}

	private static boolean isOpaqueCached(
			int x, int y, int z,
			int camBlockX, int camBlockY, int camBlockZ,
			int reach,
			SparseOcclusionCache opacityCache,
			VoxelOpaqueSampler sampler
	) {
		if (opacityCache != null) {
			final int rx = x - camBlockX + reach;
			final int ry = y - camBlockY + reach;
			final int rz = z - camBlockZ + reach;
			final int cached = opacityCache.getState(rx, ry, rz);
			if (cached == 1) {
				return false;
			}
			if (cached == 2) {
				return true;
			}
			final boolean opaque = sampler.isOpaque(x, y, z);
			if (opaque) {
				opacityCache.setLastHidden();
			} else {
				opacityCache.setLastVisible();
			}
			return opaque;
		}
		return sampler.isOpaque(x, y, z);
	}

	public static int[] coarseToFineOrder(int n) {
		final int[] order = new int[n];
		if (n <= 0) {
			return order;
		}
		final boolean[] used = new boolean[n];
		int pos = 0;
		final int[] seeds = {n / 2, 0, n - 1, n / 4, (3 * n) / 4};
		for (final int s : seeds) {
			if (s >= 0 && s < n && !used[s]) {
				used[s] = true;
				order[pos++] = s;
			}
		}
		for (int stride = Math.max(1, n / 8); stride >= 1 && pos < n; stride >>= 1) {
			for (int i = stride; i < n && pos < n; i += stride) {
				if (!used[i]) {
					used[i] = true;
					order[pos++] = i;
				}
			}
		}
		for (int i = 0; i < n && pos < n; i++) {
			if (!used[i]) {
				order[pos++] = i;
			}
		}
		return order;
	}

	public static double aabbHorizontalDistSq(double minX, double maxX, double minZ, double maxZ, double cx, double cz) {
		final double dx = Math.max(0.0D, Math.max(minX - cx, cx - (maxX + 1.0D)));
		final double dz = Math.max(0.0D, Math.max(minZ - cz, cz - (maxZ + 1.0D)));
		return dx * dx + dz * dz;
	}

	public static boolean isAabbInFront(
			double minX, double minY, double minZ,
			double maxX, double maxY, double maxZ,
			double cx, double cy, double cz,
			double fwdX, double fwdY, double fwdZ
	) {
		final double ax = (minX - cx) * fwdX, bx = (maxX + 1.0D - cx) * fwdX;
		final double ay = (minY - cy) * fwdY, by = (maxY + 3.0D - cy) * fwdY;
		final double az = (minZ - cz) * fwdZ, bz = (maxZ + 1.0D - cz) * fwdZ;
		return Math.max(ax, bx) + Math.max(ay, by) + Math.max(az, bz) > -2.0D;
	}

	private static int gridSamples(double span, int maxSamples) {
		if (span < 1.5D) {
			return 1;
		}
		return Math.max(2, Math.min(maxSamples, (int) Math.ceil(span / 4.0D) + 1));
	}

	private static double sampleCoord(double min, double max, int i, int count) {
		if (count <= 1) {
			return (min + max) * 0.5D;
		}
		return min + (max - min) * ((i + 0.5D) / count);
	}

	private static double clamp(double v, double lo, double hi) {
		return v < lo ? lo : (v > hi ? hi : v);
	}

	private static int floor(double v) {
		final int i = (int) v;
		return v < i ? i - 1 : i;
	}
}
