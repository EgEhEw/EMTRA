package com.egehew.emtra.signal.mc.client;

import com.egehew.emtra.signal.SignalState;
import com.egehew.emtra.signal.SignalType;
import com.egehew.emtra.signal.mc.BlockSignalBox;
import org.mtr.mapping.holder.BlockPos;
import org.mtr.mapping.holder.BlockState;
import org.mtr.mapping.holder.BlockView;
import org.mtr.mapping.holder.Camera;
import org.mtr.mapping.holder.Direction;
import org.mtr.mapping.holder.Identifier;
import org.mtr.mapping.holder.MinecraftClient;
import org.mtr.mapping.holder.Vector3d;
import org.mtr.mapping.holder.World;
import org.mtr.mapping.mapper.BlockEntityRenderer;
import org.mtr.mapping.mapper.GraphicsHolder;
import org.mtr.mod.client.IDrawing;
import org.mtr.mod.render.MainRenderer;
import org.mtr.mod.render.QueuedRenderLayer;
import org.mtr.mod.render.StoredMatrixTransformations;

/**
 * Renders live glowing Red / Yellow / Green / flashing-Invalid indicator panels flush on the visible vertical
 * faces of the full-cube {@link BlockSignalBox} (leaving the top flat so classic MTR signals sit cleanly on top).
 *
 * <p>Faces occluded by adjacent solid/opaque blocks (e.g. when embedded in walls or buried under platforms) and
 * faces turned away from the camera are skipped completely before scheduling any render pass.
 */
public final class RenderSignalBox extends BlockEntityRenderer<BlockSignalBox.BlockEntity> {

	private static final Identifier WHITE_TEXTURE = new Identifier("mtr", "textures/block/white.png");
	/** Matches {@code gh.rotateYDegrees(i * 90.0F)} applied to the {@code +Z} ({@link Direction#SOUTH}) base quad. */
	private static final Direction[] HORIZONTAL_FACES = new Direction[]{
			Direction.SOUTH, // i = 0 -> 0 deg   -> +Z
			Direction.EAST,  // i = 1 -> 90 deg  -> +X
			Direction.NORTH, // i = 2 -> 180 deg -> -Z
			Direction.WEST   // i = 3 -> 270 deg -> -X
	};

	public RenderSignalBox(Argument dispatcher) {
		super(dispatcher);
	}

	@Override
	public void render(BlockSignalBox.BlockEntity entity, float tickDelta, GraphicsHolder graphicsHolder, int light, int overlay) {
		final World world = entity.getWorld2();
		if (world == null) {
			return;
		}
		final BlockPos pos = entity.getPos2();
		final BlockState state = world.getBlockState(pos);
		if (!(state.getBlock().data instanceof BlockSignalBox)) {
			return;
		}

		final double centerX = pos.getX() + 0.5D;
		final double centerZ = pos.getZ() + 0.5D;
		double camX = Double.NaN;
		double camZ = Double.NaN;
		final MinecraftClient client = MinecraftClient.getInstance();
		if (client != null && client.getGameRendererMapped() != null) {
			final Camera camera = client.getGameRendererMapped().getCamera();
			if (camera != null) {
				final Vector3d camPos = camera.getPos();
				camX = camPos.getXMapped();
				camZ = camPos.getZMapped();
			}
		}
		final boolean hasCam = !Double.isNaN(camX);

		final BlockView blockView = BlockView.cast(world);
		int visibleMask = 0;
		for (int i = 0; i < 4; i++) {
			final Direction face = HORIZONTAL_FACES[i];
			if (hasCam && !isCameraOnFrontSide(face, camX, camZ, centerX, centerZ)) {
				continue;
			}
			if (!isFaceOccluded(world, blockView, pos.offset(face), face)) {
				visibleMask |= (1 << i);
			}
		}
		if (visibleMask == 0) {
			return;
		}

		final EmtraSignalClientCache.BoxClientState cached = EmtraSignalClientCache.getBoxState(pos.asLong());
		final SignalState signalState = !EmtraSignalClientCache.isActive()
				? SignalState.INVALID
				: (cached != null ? cached.state : entity.getSignalState());
		final SignalType signalType = cached != null ? cached.type : entity.getSignalType();

		final int argb = (signalType == SignalType.ATO_SIGNAL && signalState == SignalState.GREEN)
				? 0xFF00D4FF
				: signalState.toArgb(System.currentTimeMillis());
		final int drawMask = visibleMask;
		final StoredMatrixTransformations base = new StoredMatrixTransformations(
				centerX,
				pos.getY(),
				centerZ
		);

		// Draw glowing 6x6 indicator lens only on unoccluded, camera-facing vertical sides (y = 5/16..11/16, ±0.5015).
		MainRenderer.scheduleRender(WHITE_TEXTURE, false, QueuedRenderLayer.LIGHT, (gh, offset) -> {
			base.transform(gh, offset);
			for (int i = 0; i < 4; i++) {
				if ((drawMask & (1 << i)) == 0) {
					continue;
				}
				gh.push();
				if (i != 0) {
					gh.rotateYDegrees(i * 90.0F);
				}
				// Outward-facing quad on +Z face (x1 > x2 faces +Z in MTR's IDrawing winding).
				IDrawing.drawTexture(
						gh,
						0.1875F, 0.3125F, 0.5015F,
						-0.1875F, 0.6875F, 0.5015F,
						Direction.UP, argb, GraphicsHolder.getDefaultLight()
				);
				gh.pop();
			}
			gh.pop();
		});
	}

	private static boolean isCameraOnFrontSide(Direction face, double camX, double camZ, double centerX, double centerZ) {
		switch (face) {
			case SOUTH:
				return camZ >= centerZ;
			case EAST:
				return camX >= centerX;
			case NORTH:
				return camZ <= centerZ;
			case WEST:
				return camX <= centerX;
			default:
				return true;
		}
	}

	private static boolean isFaceOccluded(World world, BlockView blockView, BlockPos neighborPos, Direction faceOutward) {
		final BlockState neighbor = world.getBlockState(neighborPos);
		if (neighbor.isAir()) {
			return false;
		}
		if (neighbor.isOpaqueFullCube(blockView, neighborPos)) {
			return true;
		}
		return neighbor.isOpaque() && neighbor.isSideSolidFullSquare(blockView, neighborPos, faceOutward.getOpposite());
	}
}
