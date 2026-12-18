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
		dataProvider.beginPass(world);
		super.resetCache();
		opacityCache.resetCache();
	}

	@Override
	public void resetCache() {
		super.resetCache();
		opacityCache.resetCache();
	}

	@Override
	public boolean isAABBVisible(Vec3d aabbMin, Vec3d aabbMax, Vec3d viewerPosition) {
		if (aabbMin == null || aabbMax == null || viewerPosition == null) {
			return true;
		}
		final long spanX = Math.max(1L, (long) Math.floor(aabbMax.x + 0.5D) - (long) Math.floor(aabbMin.x - 0.5D) + 1L);
		final long spanY = Math.max(1L, (long) Math.floor(aabbMax.y + 0.5D) - (long) Math.floor(aabbMin.y - 0.5D) + 1L);
		final long spanZ = Math.max(1L, (long) Math.floor(aabbMax.z + 0.5D) - (long) Math.floor(aabbMin.z - 0.5D) + 1L);
		if (spanX <= 16L && spanY <= 16L && spanZ <= 16L && (spanX * spanY * spanZ) <= SMALL_AABB_VOLUME_LIMIT) {
			return super.isAABBVisible(aabbMin, aabbMax, viewerPosition);
		}
		return FastOcclusionMath.isLargeAABBVisible(
				aabbMin.x, aabbMin.y, aabbMin.z,
				aabbMax.x, aabbMax.y, aabbMax.z,
				viewerPosition.x, viewerPosition.y, viewerPosition.z,
				reach, opacityCache, dataProvider
		);
	}
}
