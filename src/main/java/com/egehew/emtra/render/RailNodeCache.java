package com.egehew.emtra.render;

import org.mtr.mapping.holder.BlockPos;
import org.mtr.mapping.holder.BlockState;
import org.mtr.mapping.holder.ClientChunkManager;
import org.mtr.mapping.holder.ClientPlayerEntity;
import org.mtr.mapping.holder.WorldChunk;
import org.mtr.mapping.holder.ClientWorld;
import org.mtr.mapping.holder.MinecraftClient;
import org.mtr.mod.block.BlockNode;
import org.mtr.mod.render.MainRenderer;
import org.mtr.mod.render.RenderRails;

import java.lang.ref.WeakReference;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.function.BooleanSupplier;

/** Spatial index for MTR's 33^3 rail-tool node preview. Never cache connectivity or flashing light. */
public final class RailNodeCache {
	private static final Cell[] cells = new Cell[512];
	private static WeakReference<Object> level = new WeakReference<>(null);
	private static MethodHandle render, visible;
	private static boolean disabled;

	private static final class Cell {
		final ArrayList<BlockPos> nodes = new ArrayList<>();
		int x, y, z;
		long epoch, expires;
		boolean valid;

		void update(ClientChunkManager manager, int x, int y, int z, long now, long current, int slot) {
			if (valid && this.x == x && this.y == y && this.z == z && now < expires
					&& (current == epoch || !LightEvents.changedSince(LightEvents.blockSectionKey(x, y, z), epoch))) {
				epoch = current;
				return;
			}
			nodes.clear();
			// An aligned 8x8x8 cell never crosses a chunk or section boundary.
			final WorldChunk chunk = manager.getWorldChunk(x >> 4, z >> 4, false);
			if (chunk != null && !chunk.isEmpty() && !chunk.areSectionsEmptyBetween(y, y + 7)) {
				for (int dx = 0; dx < 8; dx++) {
					for (int dy = 0; dy < 8; dy++) {
						for (int dz = 0; dz < 8; dz++) {
							final BlockPos pos = new BlockPos(x + dx, y + dy, z + dz);
							if (isNode(chunk.getBlockState(pos))) {
								nodes.add(pos);
							}
						}
					}
				}
			}
			this.x = x;
			this.y = y;
			this.z = z;
			epoch = current;
			// Placements with no light event are still discovered. Stagger the fallback across frames.
			expires = now + 100_000_000L + (slot * 73 % 151) * 1_000_000L;
			valid = true;
		}
	}

	private RailNodeCache() {}

	private static boolean isNode(BlockState state) {
		return state != null && !state.isAir() && state.getBlock().data instanceof BlockNode;
	}

	public static boolean draw() {
		if (disabled || !EmtraClientConfig.RENDER_OPTIMIZATIONS) return false;
		try {
			if (render == null) {
				// Keep MTR's own connected-node predicate. A different MTR layout uses its original scan.
				final MethodHandles.Lookup lookup = MethodHandles.privateLookupIn(RenderRails.class, MethodHandles.lookup());
				visible = lookup.findStatic(RenderRails.class, "lambda$render$8",
						MethodType.methodType(boolean.class, BlockState.class, BlockPos.class));
				render = lookup.findStatic(RenderRails.class, "renderNode",
						MethodType.methodType(void.class, BlockState.class, BlockPos.class, BooleanSupplier.class, int.class));
			}
			final MinecraftClient client = MinecraftClient.getInstance();
			final ClientWorld world = client.getWorldMapped();
			final ClientPlayerEntity player = client.getPlayerMapped();
			if (world == null || player == null) return false;
			if (level.get() != world.data) {
				level = new WeakReference<>(world.data);
				Arrays.fill(cells, null);
			}
			final ClientChunkManager manager = world.getChunkManager();
			final BlockPos center = player.getBlockPos();
			final int cx = center.getX(), cy = center.getY(), cz = center.getZ();
			final int light = MainRenderer.getFlashingLight();
			final long now = System.nanoTime(), epoch = LightEvents.epoch();
			for (int x = (cx - 16) & ~7; x <= cx + 16; x += 8) {
				for (int y = (cy - 16) & ~7; y <= cy + 16; y += 8) {
					for (int z = (cz - 16) & ~7; z <= cz + 16; z += 8) {
						final int slot = ((x >> 3 & 7) << 6) | ((y >> 3 & 7) << 3) | (z >> 3 & 7);
						Cell cell = cells[slot];
						if (cell == null) cells[slot] = cell = new Cell();
						cell.update(manager, x, y, z, now, epoch, slot);
						for (int i = 0; i < cell.nodes.size(); i++) {
							final BlockPos pos = cell.nodes.get(i);
							if (Math.abs(pos.getX() - cx) > 16 || Math.abs(pos.getY() - cy) > 16 || Math.abs(pos.getZ() - cz) > 16) continue;
							final BlockState state = world.getBlockState(pos);
							if (isNode(state) && (boolean) visible.invokeExact(state, pos)) {
								render.invokeExact(state, pos, (BooleanSupplier) () -> true, light);
							}
						}
					}
				}
			}
			return true;
		} catch (Throwable t) {
			disabled = true;
			System.err.println("[EMTRA] Using original rail node scan: " + t);
			return false;
		}
	}
}
