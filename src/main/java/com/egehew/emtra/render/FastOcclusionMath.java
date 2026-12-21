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
		/** Distance {@code d} along {@code rail.railMath} for each entry in {@link #centerPts}. */
		public final float[] centerDists;
		/** Flat (x, y, z) triplets for tunnel/bridge clearance (+2.5 up, +/-1.8 sideways), tested only if non-opaque. */
		public final float[] envelopePts;

		RailSamples(Rail rail, double minX, double minY, double minZ, double maxX, double maxY, double maxZ,
					float[] centerPts, float[] centerDists, float[] envelopePts) {
			this.rail = rail;
			this.minX = minX;
			this.minY = minY;
			this.minZ = minZ;
			this.maxX = maxX;
			this.maxY = maxY;
			this.maxZ = maxZ;
			this.centerPts = centerPts;
			this.centerDists = centerDists;
			this.envelopePts = envelopePts;
		}
	}

	private static final double FINE_RAIL_FALLBACK_DIST = 32.0D;
	private static final double FINE_RAIL_FALLBACK_DIST_SQ = FINE_RAIL_FALLBACK_DIST * FINE_RAIL_FALLBACK_DIST;
	private static final double FINE_RAIL_LOCAL_WINDOW = 18.0D;
	private static final double FINE_RAIL_STEP = 0.65D;
	private static final int MAX_FINE_RAIL_PROBES = 56;
	private static final double FINE_AABB_FALLBACK_DIST = 32.0D;
	private static final double FINE_AABB_FALLBACK_DIST_SQ = FINE_AABB_FALLBACK_DIST * FINE_AABB_FALLBACK_DIST;
	private static final int MAX_FINE_AABB_RAYS = 36;
	private static final double LAST_AIR_REUSE_DIST_SQ = 3.5D * 3.5D;
	private static final int AIR_SEARCH_MAX_RADIUS = 3;
	/** Default temporal grace window before hiding a previously visible rail or vehicle behind a narrow pillar. */
	public static final long DEFAULT_CULL_HYSTERESIS_NANOS = 250_000_000L;

	private FastOcclusionMath() {
	}

	/** True when the camera's own voxel is a solid opaque full cube (Spectator/noclip/wall clip). */
	public static boolean isCameraInsideOpaque(double cx, double cy, double cz, VoxelOpaqueSampler sampler) {
		return sampler.isOpaque(floor(cx), floor(cy), floor(cz));
	}

	/**
	 * Resolves a non-opaque raycast origin into {@code out[0..2]} without ever triggering a full-world un-cull:
	 * <ul>
	 *   <li>If {@code (cx, cy, cz)} is in air, writes {@code (cx, cy, cz)} and returns {@code true}.</li>
	 *   <li>If inside a solid block (flying through a pillar or noclipping through a tunnel roof), first reuses
	 *       {@code (lastAirX, lastAirY, lastAirZ)} if it is still air and within 3.5 m (zero work &amp; zero state
	 *       churn when brushing through a pillar), then probes 0.5..4.0 m along the camera's forward look vector
	 *       {@code (fwdX, fwdY, fwdZ)} so looking down from a ceiling enters the tunnel air rather than snapping
	 *       up to the street above, and finally searches concentric shells {@code r = 1..3}.</li>
	 *   <li>If completely buried (&gt; 3 blocks deep with no nearby air), returns {@code false} so callers freeze
	 *       existing visibility instead of un-culling hundreds of hidden city rails/trains.</li>
	 * </ul>
	 */
	public static boolean resolveAirOrigin(
			double cx, double cy, double cz,
			double fwdX, double fwdY, double fwdZ,
			double lastAirX, double lastAirY, double lastAirZ,
			VoxelOpaqueSampler sampler,
			double[] out
	) {
		final int bx = floor(cx);
		final int by = floor(cy);
		final int bz = floor(cz);
		if (!sampler.isOpaque(bx, by, bz)) {
			out[0] = cx;
			out[1] = cy;
			out[2] = cz;
			return true;
		}
		if (!Double.isNaN(lastAirX)) {
			final double dx = cx - lastAirX;
			final double dy = cy - lastAirY;
			final double dz = cz - lastAirZ;
			if (dx * dx + dy * dy + dz * dz <= LAST_AIR_REUSE_DIST_SQ
					&& !sampler.isOpaque(floor(lastAirX), floor(lastAirY), floor(lastAirZ))) {
				out[0] = lastAirX;
				out[1] = lastAirY;
				out[2] = lastAirZ;
				return true;
			}
		}
		// Prefer the open air cavity the camera is actually looking into (0.5..4.0 m along forward look ray).
		final double fwdLenSq = fwdX * fwdX + fwdY * fwdY + fwdZ * fwdZ;
		if (fwdLenSq > 1e-4D) {
			final double inv = 1.0D / Math.sqrt(fwdLenSq);
			final double ux = fwdX * inv, uy = fwdY * inv, uz = fwdZ * inv;
			for (double t = 0.5D; t <= 4.0D; t += 0.5D) {
				final double px = cx + ux * t;
				final double py = cy + uy * t;
				final double pz = cz + uz * t;
				if (!sampler.isOpaque(floor(px), floor(py), floor(pz))) {
					out[0] = px;
					out[1] = py;
					out[2] = pz;
					return true;
				}
			}
		}
		// Concentric Chebyshev shells r = 1..3: find closest non-opaque voxel (stops at first shell with air).
		for (int r = 1; r <= AIR_SEARCH_MAX_RADIUS; r++) {
			double bestDistSq = Double.POSITIVE_INFINITY;
			double bestX = 0.0D, bestY = 0.0D, bestZ = 0.0D;
			boolean found = false;
			for (int dy = -r; dy <= r; dy++) {
				for (int dx = -r; dx <= r; dx++) {
					for (int dz = -r; dz <= r; dz++) {
						if (Math.abs(dx) != r && Math.abs(dy) != r && Math.abs(dz) != r) {
							continue;
						}
						final int nx = bx + dx;
						final int ny = by + dy;
						final int nz = bz + dz;
						if (sampler.isOpaque(nx, ny, nz)) {
							continue;
						}
						final double px = nx + 0.5D;
						final double py = ny + 0.5D;
						final double pz = nz + 0.5D;
						final double dSq = (px - cx) * (px - cx) + (py - cy) * (py - cy) + (pz - cz) * (pz - cz);
						if (dSq < bestDistSq) {
							bestDistSq = dSq;
							bestX = px;
							bestY = py;
							bestZ = pz;
							found = true;
						}
					}
				}
			}
			if (found) {
				out[0] = bestX;
				out[1] = bestY;
				out[2] = bestZ;
				return true;
			}
		}
		return false;
	}

	/**
	 * Temporal cull hysteresis: reveals immediately ({@code testedVisible == true}), but requires an object
	 * that was previously visible to stay occluded for {@code graceNanos} before hiding it. Prevents microsecond
	 * flicker and GPU/batch thrashing when sprinting past station pillars while keeping real wall culling intact.
	 */
	public static boolean shouldRenderAfterHysteresis(
			boolean currentlyVisible,
			boolean testedVisible,
			long lastVisibleNanos,
			long nowNanos,
			long graceNanos
	) {
		if (testedVisible) {
			return true;
		}
		if (!currentlyVisible || lastVisibleNanos == 0L || graceNanos <= 0L) {
			return false;
		}
		final long elapsed = nowNanos - lastVisibleNanos;
		return elapsed >= 0L && elapsed < graceNanos;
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
					new float[]{0.0F},
					new float[]{cx, cy + 2.0F, cz});
		}

		// Centerline samples: step every ~2.5m (capped at 36 samples for very long rails), ordered coarse-to-fine.
		final int centerCount = Math.max(2, Math.min(36, (int) Math.ceil(length / 2.5D) + 1));
		final int[] centerOrder = coarseToFineOrder(centerCount);
		final float[] centerPts = new float[centerCount * 3];
		final float[] centerDists = new float[centerCount];
		for (int i = 0; i < centerCount; i++) {
			final double d = (centerCount == 1) ? 0.0D : (length * centerOrder[i] / (centerCount - 1));
			final Vector p = rail.railMath.getPosition(d, false);
			final int base = i * 3;
			centerPts[base] = (float) p.x();
			centerPts[base + 1] = (float) (p.y() + 0.5D);
			centerPts[base + 2] = (float) p.z();
			centerDists[i] = (float) d;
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

		return new RailSamples(rail, minX, minY, minZ, maxX, maxY, maxZ, centerPts, centerDists, envPts);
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
		return isRailVisible(samples, cx, cy, cz, reach, opacityCache, sampler, true);
	}

	/**
	 * Tests whether a rail is visible from camera {@code (cx, cy, cz)}.
	 * Pass {@code allowFineFallback = false} on the render thread so Frame-0 sync un-cull stays strictly
	 * zero-allocation and never calls {@code railMath.getPosition()} synchronously.
	 */
	public static boolean isRailVisible(
			RailSamples samples,
			double cx, double cy, double cz,
			int reach,
			SparseOcclusionCache opacityCache,
			VoxelOpaqueSampler sampler,
			boolean allowFineFallback
	) {
		final double maxDist = reach + 16.0D;
		final double horizDistSq = aabbHorizontalDistSq(samples.minX, samples.maxX, samples.minZ, samples.maxZ, cx, cz);
		if (horizDistSq > maxDist * maxDist) {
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

		// 3. Localized worker-thread fine slit fallback for close rails (<= 32 m) about to be culled:
		//    locates the nearest coarse centerline sample dClosest and probes ONLY a tight +/-18 m local window
		//    outward from dClosest at 0.65 m density (testing both rail level y+0.5 and curb-clearing air y+1.15).
		//    Stays dense even on 150-300 m straight tunnel rails so narrow pillar gaps never hide adjacent tracks.
		if (allowFineFallback && horizDistSq <= FINE_RAIL_FALLBACK_DIST_SQ
				&& Math.abs(cy - clamp(cy, samples.minY, samples.maxY)) <= FINE_RAIL_FALLBACK_DIST) {
			final Rail rail = samples.rail;
			final double len = rail == null ? 0.0D : rail.railMath.getLength();
			if (len > 0.5D && !Double.isNaN(len)) {
				double dClosest = len * 0.5D;
				double bestDistSq = Double.POSITIVE_INFINITY;
				final float[] centerDists = samples.centerDists;
				if (centerDists != null && centerDists.length > 0) {
					for (int i = 0, ci = 0; ci < centerDists.length && i + 2 < centerPts.length; ci++, i += 3) {
						final double dx = centerPts[i] - cx;
						final double dy = centerPts[i + 1] - cy;
						final double dz = centerPts[i + 2] - cz;
						final double dSq = dx * dx + dy * dy + dz * dz;
						if (dSq < bestDistSq) {
							bestDistSq = dSq;
							dClosest = centerDists[ci];
						}
					}
				}
				// On very long rails (> 80 m, e.g. 400 m straight tunnels), refine dClosest in 4 steps so the
				// local +/-18 m fine probe window is centered directly beside the camera regardless of total rail length.
				if (len > 80.0D && centerDists != null && centerDists.length > 1) {
					double refineStep = len / (centerDists.length - 1) * 0.5D;
					for (int iter = 0; iter < 4 && refineStep >= 0.5D; iter++, refineStep *= 0.5D) {
						final double dPlus = Math.min(len, dClosest + refineStep);
						final Vector pPlus = rail.railMath.getPosition(dPlus, false);
						final double dpSq = (pPlus.x() - cx) * (pPlus.x() - cx)
								+ (pPlus.y() + 0.5D - cy) * (pPlus.y() + 0.5D - cy)
								+ (pPlus.z() - cz) * (pPlus.z() - cz);
						final double dMinus = Math.max(0.0D, dClosest - refineStep);
						final Vector pMinus = rail.railMath.getPosition(dMinus, false);
						final double dmSq = (pMinus.x() - cx) * (pMinus.x() - cx)
								+ (pMinus.y() + 0.5D - cy) * (pMinus.y() + 0.5D - cy)
								+ (pMinus.z() - cz) * (pMinus.z() - cz);
						if (dpSq < bestDistSq && dpSq <= dmSq) {
							bestDistSq = dpSq;
							dClosest = dPlus;
						} else if (dmSq < bestDistSq) {
							bestDistSq = dmSq;
							dClosest = dMinus;
						}
					}
				}
				final double winStart = Math.max(0.0D, dClosest - FINE_RAIL_LOCAL_WINDOW);
				final double winEnd = Math.min(len, dClosest + FINE_RAIL_LOCAL_WINDOW);
				int probes = 0;
				final int maxHalfSteps = (int) Math.ceil(FINE_RAIL_LOCAL_WINDOW / FINE_RAIL_STEP);
				for (int k = 0; k <= maxHalfSteps && probes < MAX_FINE_RAIL_PROBES; k++) {
					final int dirs = k == 0 ? 1 : 2;
					for (int dir = 0; dir < dirs && probes < MAX_FINE_RAIL_PROBES; dir++) {
						final double d = dir == 0 ? (dClosest + k * FINE_RAIL_STEP) : (dClosest - k * FINE_RAIL_STEP);
						if (d < winStart || d > winEnd) {
							continue;
						}
						final Vector p = rail.railMath.getPosition(d, false);
						final double dx = p.x() - cx;
						final double dy = p.y() + 0.5D - cy;
						final double dz = p.z() - cz;
						if (dx * dx + dy * dy + dz * dz > FINE_RAIL_FALLBACK_DIST_SQ) {
							continue;
						}
						probes++;
						if (isPointVisible(cx, cy, cz, p.x(), p.y() + 0.5D, p.z(),
								false, camBlockX, camBlockY, camBlockZ, reach, opacityCache, sampler)) {
							return true;
						}
						// Curb-clearing tunnel air probe (y + 2.15 clears 1-block curbs above the trackbed from eye level,
						// while requireTargetNonOpaque=true guarantees solid ceilings/underground stone remain strictly occluded).
						if (isPointVisible(cx, cy, cz, p.x(), p.y() + 2.15D, p.z(),
								true, camBlockX, camBlockY, camBlockZ, reach, opacityCache, sampler)) {
							return true;
						}
					}
				}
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

		// 4. Lightweight eye-level slit fallback for close large AABBs (<= 32 m) such as trains behind pillars:
		//    samples a single eye-level strip (<= 36 rays) on the facing X/Z wall(s) to catch 1-block column slits.
		final double nearDistSq = (nearX - cx) * (nearX - cx) + (nearY - cy) * (nearY - cy) + (nearZ - cz) * (nearZ - cz);
		if (nearDistSq <= FINE_AABB_FALLBACK_DIST_SQ) {
			final double fMinX = Math.max(cMinX, cx - FINE_AABB_FALLBACK_DIST), fMaxX = Math.min(cMaxX, cx + FINE_AABB_FALLBACK_DIST);
			final double fMinY = Math.max(cMinY, cy - FINE_AABB_FALLBACK_DIST), fMaxY = Math.min(cMaxY, cy + FINE_AABB_FALLBACK_DIST);
			final double fMinZ = Math.max(cMinZ, cz - FINE_AABB_FALLBACK_DIST), fMaxZ = Math.min(cMaxZ, cz + FINE_AABB_FALLBACK_DIST);
			final double eyeY = clamp(cy, fMinY, fMaxY);
			int budget = MAX_FINE_AABB_RAYS;

			if ((cx < cMinX || cx > cMaxX) && budget > 0) {
				final double fx = cx < cMinX ? cMinX : cMaxX;
				final double spanZ = Math.max(0.0D, fMaxZ - fMinZ);
				final int nZ = Math.min(budget, Math.max(2, (int) Math.ceil(spanZ / 1.0D) + 1));
				for (int iz = 0; iz < nZ && budget > 0; iz++) {
					final double tz = sampleCoord(fMinZ, fMaxZ, iz, nZ);
					budget--;
					if (isPointVisible(cx, cy, cz, fx, eyeY, tz, false, camBlockX, camBlockY, camBlockZ, reach, opacityCache, sampler)) {
						return true;
					}
				}
			}
			if ((cz < cMinZ || cz > cMaxZ) && budget > 0) {
				final double fz = cz < cMinZ ? cMinZ : cMaxZ;
				final double spanX = Math.max(0.0D, fMaxX - fMinX);
				final int nX = Math.min(budget, Math.max(2, (int) Math.ceil(spanX / 1.0D) + 1));
				for (int ix = 0; ix < nX && budget > 0; ix++) {
					final double tx = sampleCoord(fMinX, fMaxX, ix, nX);
					budget--;
					if (isPointVisible(cx, cy, cz, tx, eyeY, fz, false, camBlockX, camBlockY, camBlockZ, reach, opacityCache, sampler)) {
						return true;
					}
				}
			}
		}

		return false;
	}

	/**
	 * Noclip exposes the first cavity along each sight line. Different tracks may be in
	 * different cavities, so a single air origin (especially the last one behind us)
	 * cannot describe this view. Only the worker runs these longer rays.
	 */
	public static boolean isRailVisibleFromSolid(RailSamples samples, double cx, double cy, double cz,
			int reach, SparseOcclusionCache cache, VoxelOpaqueSampler sampler) {
		if (cx + reach < samples.minX || cx - reach > samples.maxX
				|| cy + reach < samples.minY || cy - reach > samples.maxY
				|| cz + reach < samples.minZ || cz - reach > samples.maxZ) {
			return false;
		}
		final int bx = floor(cx), by = floor(cy), bz = floor(cz);
		for (int pass = 0; pass < 2; pass++) {
			final float[] points = pass == 0 ? samples.centerPts : samples.envelopePts;
			for (int i = 0; i < points.length; i += 3) {
				if (tracePoint(cx, cy, cz, points[i], points[i + 1], points[i + 2],
						pass == 1, bx, by, bz, reach, cache, sampler, true)) {
					return true;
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
		return tracePoint(cx, cy, cz, tx, ty, tz, requireTargetNonOpaque,
				camBlockX, camBlockY, camBlockZ, reach, opacityCache, sampler, false);
	}

	private static boolean tracePoint(
			double cx, double cy, double cz, double tx, double ty, double tz,
			boolean requireTargetNonOpaque, int camBlockX, int camBlockY, int camBlockZ,
			int reach, SparseOcclusionCache opacityCache, VoxelOpaqueSampler sampler, boolean insideSolid
	) {
		int x = floor(cx);
		int y = floor(cy);
		int z = floor(cz);
		final int ex = floor(tx);
		final int ey = floor(ty);
		final int ez = floor(tz);

		if (x == ex && y == ey && z == ez) {
			return !insideSolid;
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
				return !insideSolid || !isOpaqueCached(x, y, z, camBlockX, camBlockY, camBlockZ, reach, opacityCache, sampler);
			}
			if (isOpaqueCached(x, y, z, camBlockX, camBlockY, camBlockZ, reach, opacityCache, sampler)) {
				if (!insideSolid) {
					return false;
				}
			} else {
				// Once in air, even a one-block wall must occlude the next tunnel.
				insideSolid = false;
			}
		}
		return !insideSolid;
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
