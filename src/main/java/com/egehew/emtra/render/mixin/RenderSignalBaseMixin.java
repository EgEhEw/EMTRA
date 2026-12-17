package com.egehew.emtra.render.mixin;

import com.egehew.emtra.duck.IMtrSignalLink;
import com.egehew.emtra.signal.SignalAspectConfig;
import com.egehew.emtra.signal.SignalState;
import com.egehew.emtra.signal.mc.BlockSignalBox;
import com.egehew.emtra.signal.mc.client.EmtraSignalClientCache;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.mapping.holder.BlockEntity;
import org.mtr.mapping.holder.BlockPos;
import org.mtr.mapping.holder.BlockState;
import org.mtr.mapping.holder.Direction;
import org.mtr.mapping.holder.Identifier;
import org.mtr.mapping.holder.World;
import org.mtr.mapping.mapper.GraphicsHolder;
import org.mtr.mod.block.BlockSignalBase;
import org.mtr.mod.client.IDrawing;
import org.mtr.mod.render.MainRenderer;
import org.mtr.mod.render.QueuedRenderLayer;
import org.mtr.mod.render.RenderSignalBase;
import org.mtr.mod.render.RenderSignalSemaphore;
import org.mtr.mod.render.StoredMatrixTransformations;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Drives linked MTR signal lamps / semaphores directly from EMTRA {@link BlockSignalBox} live states,
 * working anywhere along any rail (even mid-rail far from any MTR BlockNode) and showing true Create
 * GREEN / YELLOW / RED aspects without MTR's fake timed yellow cooldown.
 */
@Mixin(value = RenderSignalBase.class, remap = false)
public abstract class RenderSignalBaseMixin<T extends BlockSignalBase.BlockEntityBase> {

	@Unique
	private static final Identifier EMTRA_WHITE_TEXTURE = new Identifier("mtr", "textures/block/white.png");

	@Shadow
	protected int aspects;

	@Shadow
	protected abstract void render(StoredMatrixTransformations storedMatrixTransformations, T entity, float tickDelta, int occupiedAspect, boolean isBackSide);

	@Inject(
			method = "render(Lorg/mtr/mod/block/BlockSignalBase$BlockEntityBase;FLorg/mtr/mapping/mapper/GraphicsHolder;II)V",
			at = @At("HEAD"),
			cancellable = true,
			require = 0,
			remap = false
	)
	private void emtra$renderLinkedSignal(T entity, float tickDelta, GraphicsHolder graphicsHolder, int light, int overlay, CallbackInfo ci) {
		if (!EmtraSignalClientCache.isActive()) {
			return;
		}
		final World world = entity.getWorld2();
		if (world == null) {
			return;
		}
		final BlockPos pos = entity.getPos2();
		final BlockState state = world.getBlockState(pos);
		if (!(state.getBlock().data instanceof BlockSignalBase)) {
			return;
		}

		final long frontBox = emtra$resolveLinkedBox(world, pos, entity, false);
		final long backBox = entity.isDoubleSided ? emtra$resolveLinkedBox(world, pos, entity, true) : IMtrSignalLink.NO_LINK;
		if (frontBox == IMtrSignalLink.NO_LINK && backBox == IMtrSignalLink.NO_LINK) {
			return;
		}

		final float angle = BlockSignalBase.getAngle(state);
		final StoredMatrixTransformations baseTransform = new StoredMatrixTransformations(
				0.5D + pos.getX(),
				pos.getY(),
				0.5D + pos.getZ()
		);
		final long now = System.currentTimeMillis();
		int redstoneLevel = 0;

		final boolean isSemaphore = (Object) this instanceof RenderSignalSemaphore;
		final int sides = entity.isDoubleSided ? 2 : 1;
		for (int i = 0; i < sides; i++) {
			final boolean isBackSide = i == 1;
			final long linkedBox = isBackSide ? backBox : frontBox;
			final float newAngle = angle + i * 180.0F;
			final StoredMatrixTransformations sideTransform = baseTransform.copy();
			sideTransform.add(gh -> gh.rotateYDegrees(-newAngle));

			final SignalState signalState;
			final SignalAspectConfig aspectConfig;
			final int occupiedAspect;
			if (linkedBox != IMtrSignalLink.NO_LINK) {
				signalState = emtra$resolveBoxState(world, linkedBox);
				aspectConfig = emtra$resolveAspectConfig(world, linkedBox);
				occupiedAspect = signalState.toMtrAspect(now);
			} else {
				signalState = SignalState.GREEN;
				aspectConfig = SignalAspectConfig.DEFAULT;
				occupiedAspect = 0;
			}

			if (aspectConfig.customEnabled && !isSemaphore) {
				emtra$renderCustomLamps(sideTransform, aspectConfig, signalState, this.aspects, now);
			} else {
				this.render(sideTransform, entity, tickDelta, occupiedAspect, isBackSide);
			}
			if (occupiedAspect > 0 && occupiedAspect < this.aspects) {
				redstoneLevel = Math.max(redstoneLevel, (4 - occupiedAspect) * 5);
			}
		}

		final ObjectArrayList<String> empty = new ObjectArrayList<>();
		entity.checkForRedstoneUpdate(redstoneLevel, empty, empty);
		ci.cancel();
	}

	@Unique
	private static long emtra$resolveLinkedBox(World world, BlockPos signalPos, BlockSignalBase.BlockEntityBase entity, boolean isBackSide) {
		if ((Object) entity instanceof IMtrSignalLink) {
			final long explicit = ((IMtrSignalLink) (Object) entity).emtra$getLinkedSignalBox(isBackSide);
			if (explicit != IMtrSignalLink.NO_LINK) {
				return explicit;
			}
		}
		// Direct Create-style mounting: any classic MTR signal placed on top of a Signal Box
		// (directly or up to 8 blocks up a signal pole / stacked signal post) follows that Signal Box automatically!
		for (int dy = 1; dy <= 8; dy++) {
			final BlockPos below = signalPos.down(dy);
			final Object belowBlock = world.getBlockState(below).getBlock().data;
			if (belowBlock instanceof BlockSignalBox) {
				return below.asLong();
			}
			if (!(belowBlock instanceof BlockSignalBase)
					&& !belowBlock.getClass().getSimpleName().contains("SignalPole")
					&& !belowBlock.getClass().getSimpleName().contains("Pole")) {
				break;
			}
		}
		return IMtrSignalLink.NO_LINK;
	}

	@Unique
	private static SignalState emtra$resolveBoxState(World world, long boxPosLong) {
		final EmtraSignalClientCache.BoxClientState cached = EmtraSignalClientCache.getBoxState(boxPosLong);
		if (cached != null) {
			return cached.state;
		}
		final BlockEntity rawBe = world.getBlockEntity(BlockPos.fromLong(boxPosLong));
		if (rawBe != null && rawBe.data instanceof BlockSignalBox.BlockEntity) {
			return ((BlockSignalBox.BlockEntity) rawBe.data).getSignalState();
		}
		return SignalState.INVALID;
	}

	@Unique
	private static SignalAspectConfig emtra$resolveAspectConfig(World world, long boxPosLong) {
		final EmtraSignalClientCache.BoxClientState cached = EmtraSignalClientCache.getBoxState(boxPosLong);
		if (cached != null && cached.parsedAspectConfig != null) {
			return cached.parsedAspectConfig;
		}
		final BlockEntity rawBe = world.getBlockEntity(BlockPos.fromLong(boxPosLong));
		if (rawBe != null && rawBe.data instanceof BlockSignalBox.BlockEntity) {
			return ((BlockSignalBox.BlockEntity) rawBe.data).getParsedAspectConfig();
		}
		return SignalAspectConfig.DEFAULT;
	}

	@Unique
	private static void emtra$renderCustomLamps(
			StoredMatrixTransformations sideTransform,
			SignalAspectConfig config,
			SignalState signalState,
			int blockAspects,
			long nowMillis
	) {
		final SignalAspectConfig.LampColor[] slots = config.getSlotsFor(signalState);
		final int maxSlots = config.posOverride
				? SignalAspectConfig.MAX_SLOTS
				: SignalAspectConfig.clampAspects(blockAspects);

		boolean anyLit = false;
		for (int s = 0; s < maxSlots; s++) {
			if (slots[s] != null && slots[s].isLitAt(nowMillis)) {
				anyLit = true;
				break;
			}
		}
		if (!anyLit) {
			return;
		}

		final int mtrAspects = SignalAspectConfig.clampAspects(blockAspects);
		MainRenderer.scheduleRender(EMTRA_WHITE_TEXTURE, false, QueuedRenderLayer.LIGHT, (gh, offset) -> {
			sideTransform.transform(gh, offset);
			final int fullLight = GraphicsHolder.getDefaultLight();
			if (config.posOverride) {
				final float sizeBlocks = config.sizePx / 16.0F;
				final float halfW = sizeBlocks * 0.5F;
				final float z = SignalAspectConfig.MTR_BASE_Z - (config.zOffsetPx / 16.0F);
				for (int s = 0; s < maxSlots; s++) {
					final SignalAspectConfig.LampColor color = slots[s];
					if (color == null || !color.isLitAt(nowMillis)) {
						continue;
					}
					// Viewed from -Z looking toward +Z: right (+X in UI preview) is local -X.
					final float cx = -config.slotXPx[s] / 16.0F;
					final float x1 = cx - halfW;
					final float x2 = cx + halfW;
					final float y1 = config.slotYPx[s] / 16.0F;
					final float y2 = y1 + sizeBlocks;
					IDrawing.drawTexture(gh, x1, y1, z, x2, y2, z, Direction.UP, color.argb, fullLight);
				}
			} else {
				final float sizeBlocks = SignalAspectConfig.getMtrDefaultSizePx(mtrAspects) / 16.0F;
				final float halfW = sizeBlocks * 0.5F;
				final float z = SignalAspectConfig.MTR_BASE_Z;
				for (int s = 0; s < maxSlots; s++) {
					final SignalAspectConfig.LampColor color = slots[s];
					if (color == null || !color.isLitAt(nowMillis)) {
						continue;
					}
					final float y1 = SignalAspectConfig.getMtrDefaultSlotYPx(mtrAspects, s) / 16.0F;
					final float y2 = y1 + sizeBlocks;
					IDrawing.drawTexture(gh, -halfW, y1, z, halfW, y2, z, Direction.UP, color.argb, fullLight);
				}
			}
			gh.pop();
		});
	}
}
