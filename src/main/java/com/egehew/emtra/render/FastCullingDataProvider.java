package com.egehew.emtra.render;

import org.mtr.libraries.com.logisticscraft.occlusionculling.DataProvider;
import org.mtr.mapping.holder.BlockPos;
import org.mtr.mapping.holder.BlockState;
import org.mtr.mapping.holder.BlockView;
import org.mtr.mapping.holder.ClientChunkManager;
import org.mtr.mapping.holder.ClientWorld;
import org.mtr.mapping.holder.MinecraftClient;
import org.mtr.mapping.holder.WorldChunk;

import java.util.Arrays;

/**
 * Chunk-cached {@link DataProvider} and {@link FastOcclusion.VoxelOpaqueSampler} using only MTR mapping holders.
 * <p>
 * MTR's stock {@code WorkerThread$CullingDataProvider} calls {@code ClientWorld.getBlockState} and allocates
 * a new {@code BlockView} on every single voxel raymarch step. Caching the {@link BlockView},
 * {@link ClientChunkManager}, and a 256-slot (16x16) direct-mapped {@link WorldChunk} table cuts out
 * repeated chunk map lookups and wrapper allocations while remaining safe across concurrent chunk unloads.
 */
public final class FastCullingDataProvider implements DataProvider, FastOcclusionMath.VoxelOpaqueSampler {

	private static final int CHUNK_CACHE_SIDE = 16;
	private static final int CHUNK_CACHE_MASK = CHUNK_CACHE_SIDE - 1;
	private static final int CHUNK_CACHE_SIZE = CHUNK_CACHE_SIDE * CHUNK_CACHE_SIDE;

	private final int[] slotX = new int[CHUNK_CACHE_SIZE];
	private final int[] slotZ = new int[CHUNK_CACHE_SIZE];
	private final int[] slotEpoch = new int[CHUNK_CACHE_SIZE];
	private final WorldChunk[] slotChunk = new WorldChunk[CHUNK_CACHE_SIZE];
	private final boolean[] slotEmpty = new boolean[CHUNK_CACHE_SIZE];

	private int cacheEpoch = 1;
	private ClientWorld world;
	private BlockView worldView;
	private ClientChunkManager chunkManager;

	private int curChunkX = Integer.MIN_VALUE;
	private int curChunkZ = Integer.MIN_VALUE;
	private WorldChunk curChunk;
	private boolean curChunkEmpty = true;
	private int curSecY = Integer.MIN_VALUE;
	private boolean curSecEmpty = false;

	public void beginPass(ClientWorld currentWorld) {
		this.world = currentWorld;
		if (currentWorld != null) {
			this.worldView = BlockView.cast(currentWorld);
			this.chunkManager = currentWorld.getChunkManager();
		} else {
			this.worldView = null;
			this.chunkManager = null;
		}
		this.cacheEpoch++;
		if (this.cacheEpoch == Integer.MAX_VALUE) {
			Arrays.fill(this.slotEpoch, 0);
			this.cacheEpoch = 1;
		}
		this.curChunkX = Integer.MIN_VALUE;
		this.curChunkZ = Integer.MIN_VALUE;
		this.curChunk = null;
		this.curChunkEmpty = true;
		this.curSecY = Integer.MIN_VALUE;
		this.curSecEmpty = false;
	}

	@Override
	public boolean prepareChunk(int chunkX, int chunkZ) {
		if (world == null) {
			final ClientWorld live = MinecraftClient.getInstance().getWorldMapped();
			if (live == null) {
				return false;
			}
			beginPass(live);
		}
		if (chunkX == curChunkX && chunkZ == curChunkZ) {
			return true;
		}
		final int idx = ((chunkX & CHUNK_CACHE_MASK) << 4) | (chunkZ & CHUNK_CACHE_MASK);
		if (slotEpoch[idx] == cacheEpoch && slotX[idx] == chunkX && slotZ[idx] == chunkZ) {
			curChunkX = chunkX;
			curChunkZ = chunkZ;
			curChunk = slotChunk[idx];
			curChunkEmpty = slotEmpty[idx];
			curSecY = Integer.MIN_VALUE;
			curSecEmpty = false;
			return true;
		}
		WorldChunk chunk = null;
		boolean empty = true;
		if (chunkManager != null) {
			try {
				chunk = chunkManager.getWorldChunk(chunkX, chunkZ, false);
				empty = chunk == null || chunk.isEmpty();
			} catch (Throwable ignored) {
				chunk = null;
				empty = true;
			}
		}
		slotX[idx] = chunkX;
		slotZ[idx] = chunkZ;
		slotChunk[idx] = chunk;
		slotEmpty[idx] = empty;
		slotEpoch[idx] = cacheEpoch;
		curChunkX = chunkX;
		curChunkZ = chunkZ;
		curChunk = chunk;
		curChunkEmpty = empty;
		curSecY = Integer.MIN_VALUE;
		curSecEmpty = false;
		// Match MTR's original behavior: unloaded chunks are treated as transparent (never falsely occluding).
		return true;
	}

	@Override
	public boolean isOpaqueFullCube(int x, int y, int z) {
		if (world == null || worldView == null) {
			return false;
		}
		final int cx = x >> 4;
		final int cz = z >> 4;
		if (cx != curChunkX || cz != curChunkZ) {
			if (!prepareChunk(cx, cz)) {
				return false;
			}
		}
		final WorldChunk chunk = curChunk;
		if (chunk == null || curChunkEmpty) {
			return false;
		}
		final int secY = y >> 4;
		if (secY != curSecY) {
			curSecY = secY;
			try {
				final int baseY = secY << 4;
				curSecEmpty = chunk.areSectionsEmptyBetween(baseY, baseY + 15);
			} catch (Throwable ignored) {
				curSecEmpty = false;
			}
		}
		if (curSecEmpty) {
			return false;
		}
		try {
			final BlockPos pos = new BlockPos(x, y, z);
			final BlockState state = chunk.getBlockState(pos);
			if (state == null || state.isAir()) {
				return false;
			}
			return state.isOpaqueFullCube(worldView, pos);
		} catch (Throwable ignored) {
			return false;
		}
	}

	@Override
	public boolean isOpaque(int x, int y, int z) {
		return isOpaqueFullCube(x, y, z);
	}

	@Override
	public void cleanup() {
		world = null;
		worldView = null;
		chunkManager = null;
		curChunk = null;
		curChunkEmpty = true;
		curChunkX = Integer.MIN_VALUE;
		curChunkZ = Integer.MIN_VALUE;
		curSecY = Integer.MIN_VALUE;
		curSecEmpty = false;
		Arrays.fill(slotChunk, null);
		Arrays.fill(slotEpoch, 0);
	}
}
