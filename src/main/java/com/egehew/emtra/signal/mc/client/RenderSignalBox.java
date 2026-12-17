package com.egehew.emtra.signal.mc.client;

import com.egehew.emtra.signal.SignalState;
import com.egehew.emtra.signal.mc.BlockSignalBox;
import org.mtr.mapping.holder.BlockPos;
import org.mtr.mapping.holder.BlockState;
import org.mtr.mapping.holder.Direction;
import org.mtr.mapping.holder.Identifier;
import org.mtr.mapping.holder.World;
import org.mtr.mapping.mapper.BlockEntityRenderer;
import org.mtr.mapping.mapper.GraphicsHolder;
import org.mtr.mod.client.IDrawing;
import org.mtr.mod.render.MainRenderer;
import org.mtr.mod.render.QueuedRenderLayer;
import org.mtr.mod.render.StoredMatrixTransformations;

/**
 * Renders live glowing Red / Yellow / Green / flashing-Invalid indicator panels flush on all 4 vertical
 * faces of the full-cube {@link BlockSignalBox} (leaving the top flat so classic MTR signals sit cleanly on top).
 */
public final class RenderSignalBox extends BlockEntityRenderer<BlockSignalBox.BlockEntity> {

	private static final Identifier WHITE_TEXTURE = new Identifier("mtr", "textures/block/white.png");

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

		final EmtraSignalClientCache.BoxClientState cached = EmtraSignalClientCache.getBoxState(pos.asLong());
		final SignalState signalState = !EmtraSignalClientCache.isActive()
				? SignalState.INVALID
				: (cached != null ? cached.state : entity.getSignalState());

		final int argb = signalState.toArgb(System.currentTimeMillis());
		final StoredMatrixTransformations base = new StoredMatrixTransformations(
				pos.getX() + 0.5D,
				pos.getY(),
				pos.getZ() + 0.5D
		);

		// Draw glowing 6x6 indicator lens on all 4 side faces of the full 16x16x16 block (y = 5/16..11/16, ±0.503).
		MainRenderer.scheduleRender(WHITE_TEXTURE, false, QueuedRenderLayer.LIGHT, (gh, offset) -> {
			base.transform(gh, offset);
			for (int i = 0; i < 4; i++) {
				gh.push();
				gh.rotateYDegrees(i * 90.0F);
				// Outward-facing quad on +Z face (x1 > x2 faces +Z in MTR's IDrawing winding).
				IDrawing.drawTexture(
						gh,
						0.1875F, 0.3125F, 0.503F,
						-0.1875F, 0.6875F, 0.503F,
						Direction.UP, argb, GraphicsHolder.getDefaultLight()
				);
				gh.pop();
			}
			gh.pop();
		});
	}
}
