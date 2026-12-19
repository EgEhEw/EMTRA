package com.egehew.emtra.render;

import org.mtr.libraries.com.logisticscraft.occlusionculling.OcclusionCullingInstance;
import org.mtr.libraries.com.logisticscraft.occlusionculling.util.Vec3d;
import org.mtr.mapping.holder.ClientWorld;

/**
 * Drop-in replacement for MTR's {@link OcclusionCullingInstance} backed by {@link SparseOcclusionCache}
 * (O(1) 1 ns reset instead of 33-268 MB {@code Arrays.fill}) and {@link FastCullingDataProvider}
 * (256-slot direct-mapped chunk cache).
 * <p>
 * For small AABBs (lifts, compact blocks, volume &lt;= 128 voxels), delegates to Logisticscraft's exact
 * per-voxel check. For large AABBs (long vehicles, curved MSD catenaries / rigid catenaries, etc.),
 * replaces the O(W*H*D) full-volume voxel scan with bounded adaptive surface DDA raycasting so large
 * hidden structures never stall the occlusion thread.
 */
public final class FastOcclusionCullingInstance extends OcclusionCullingInstance {

	private static final long SMALL_AABB_VOLUME_LIMIT = 128L;

	private final int reach;
	private final FastCullingDataProvider dataProvider;
	private final SparseOcclusionCache opacityCache;
	private final double[] resolvedViewer = new double[3];
	private int cachedCamX = Integer.MIN_VALUE;
	private int cachedCamY = Integer.MIN_VALUE;
	private int cachedCamZ = Integer.MIN_VALUE;
	private boolean cachedViewerValid;
	private boolean cachedViewerShifted;
	private double hintAirX = Double.NaN, hintAirY = Double.NaN, hintAirZ = Double.NaN;
	private double hintFwdX, hintFwdY, hintFwdZ;
	private final Vec3d shiftedViewerVec = new Vec3d(0.0D, 0.0D, 0.0D);

	public FastOcclusionCullingInstance(int reach, FastCullingDataProvider dataProvider) {
		super(reach, dataProvider, new SparseOcclusionCache(reach), 0.5D);
		this.reach = reach;
		this.dataProvider = dataProvider;
		this.opacityCache = new SparseOcclusionCache(reach);
	}

	public int getReach() {
		return reach;
	}

	public FastCullingDataProvider getDataProvider() {
		return dataProvider;
	}

	public SparseOcclusionCache getOpacityCache() {
		return opacityCache;
	}

	public void preparePass(ClientWorld world) {
		preparePass(world, 0.0D, 0.0D, 0.0D, Double.NaN, Double.NaN, Double.NaN);
	}

	public void preparePass(ClientWorld world, double fwdX, double fwdY, double fwdZ, double lastAirX, double lastAirY, double lastAirZ) {
		dataProvider.beginPass(world);
		super.resetCache();
		opacityCache.resetCache();
		cachedCamX = Integer.MIN_VALUE;
		cachedCamY = Integer.MIN_VALUE;
		cachedCamZ = Integer.MIN_VALUE;
		cachedViewerValid = false;
		cachedViewerShifted = false;
		hintFwdX = fwdX;
		hintFwdY = fwdY;
		hintFwdZ = fwdZ;
		hintAirX = lastAirX;
		hintAirY = lastAirY;
		hintAirZ = lastAirZ;
	}

	@Override
	public void resetCache() {
		super.resetCache();
		opacityCache.resetCache();
	}

	private boolean resolveEffectiveViewer(Vec3d viewerPosition) {
		final int vx = (int) Math.floor(viewerPosition.x);
		final int vy = (int) Math.floor(viewerPosition.y);
		final int vz = (int) Math.floor(viewerPosition.z);
		if (vx != cachedCamX || vy != cachedCamY || vz != cachedCamZ) {
			cachedCamX = vx;
			cachedCamY = vy;
			cachedCamZ = vz;
			cachedViewerValid = FastOcclusionMath.resolveAirOrigin(
					viewerPosition.x, viewerPosition.y, viewerPosition.z,
					hintFwdX, hintFwdY, hintFwdZ,
					hintAirX, hintAirY, hintAirZ,
					dataProvider, resolvedViewer
			);
			cachedViewerShifted = cachedViewerValid
					&& (resolvedViewer[0] != viewerPosition.x || resolvedViewer[1] != viewerPosition.y || resolvedViewer[2] != viewerPosition.z);
			if (cachedViewerShifted) {
				shiftedViewerVec.x = resolvedViewer[0];
				shiftedViewerVec.y = resolvedViewer[1];
				shiftedViewerVec.z = resolvedViewer[2];
			}
		}
		return cachedViewerValid;
	}

	@Override
	public boolean isAABBVisible(Vec3d aabbMin, Vec3d aabbMax, Vec3d viewerPosition) {
		if (aabbMin == null || aabbMax == null || viewerPosition == null) {
			return true;
		}
		// When camera clips into a solid pillar or tunnel roof, raycast from the nearest air pocket (never un-cull 360°!).
		if (!resolveEffectiveViewer(viewerPosition)) {
			return false;
		}
		final Vec3d effectiveViewer = cachedViewerShifted ? shiftedViewerVec : viewerPosition;
		final long spanX = Math.max(1L, (long) Math.floor(aabbMax.x + 0.5D) - (long) Math.floor(aabbMin.x - 0.5D) + 1L);
		final long spanY = Math.max(1L, (long) Math.floor(aabbMax.y + 0.5D) - (long) Math.floor(aabbMin.y - 0.5D) + 1L);
		final long spanZ = Math.max(1L, (long) Math.floor(aabbMax.z + 0.5D) - (long) Math.floor(aabbMin.z - 0.5D) + 1L);
		if (spanX <= 16L && spanY <= 16L && spanZ <= 16L && (spanX * spanY * spanZ) <= SMALL_AABB_VOLUME_LIMIT) {
			return super.isAABBVisible(aabbMin, aabbMax, effectiveViewer);
		}
		return FastOcclusionMath.isLargeAABBVisible(
				aabbMin.x, aabbMin.y, aabbMin.z,
				aabbMax.x, aabbMax.y, aabbMax.z,
				effectiveViewer.x, effectiveViewer.y, effectiveViewer.z,
				reach, opacityCache, dataProvider
		);
	}
}
