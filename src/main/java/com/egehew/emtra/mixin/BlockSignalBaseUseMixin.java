package com.egehew.emtra.mixin;

import com.egehew.emtra.duck.IMtrSignalLink;
import com.egehew.emtra.signal.SignalConfig;
import com.egehew.emtra.signal.mc.BlockSignalBox;
import com.egehew.emtra.signal.mc.ItemSignalLinker;
import org.mtr.core.tool.Utilities;
import org.mtr.mapping.holder.ActionResult;
import org.mtr.mapping.holder.BlockEntity;
import org.mtr.mapping.holder.BlockHitResult;
import org.mtr.mapping.holder.BlockPos;
import org.mtr.mapping.holder.BlockState;
import org.mtr.mapping.holder.Entity;
import org.mtr.mapping.holder.Hand;
import org.mtr.mapping.holder.ItemStack;
import org.mtr.mapping.holder.PlayerEntity;
import org.mtr.mapping.holder.World;
import org.mtr.mapping.mapper.EntityHelper;
import org.mtr.mod.Items;
import org.mtr.mod.block.BlockSignalBase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import javax.annotation.Nullable;

/**
 * Allows {@link ItemSignalLinker} to right-click MTR signal lights, and redirects MTR Brush right-clicks
 * on EMTRA-linked/mounted signal lights straight to EMTRA's MTR Lamp Aspect Settings screen.
 */
@Mixin(value = BlockSignalBase.class, remap = false)
public abstract class BlockSignalBaseUseMixin {

	@Inject(method = "onUse2", at = @At("HEAD"), cancellable = true)
	private void emtra$allowSignalLinker(BlockState state, World world, BlockPos pos, PlayerEntity player, Hand hand, BlockHitResult hit, CallbackInfoReturnable<ActionResult> cir) {
		final ItemStack stack = player.getStackInHand(hand);
		if (stack.isEmpty()) {
			return;
		}
		if (stack.getItem().data instanceof ItemSignalLinker) {
			cir.setReturnValue(ActionResult.PASS);
			return;
		}
		if (stack.getItem().equals(Items.BRUSH.get()) && !player.isSneaking() && SignalConfig.isCreateSignalsEnabled()) {
			final BlockPos linkedBox = emtra$findLinkedBox(world, state, pos, player);
			if (linkedBox != null) {
				if (world.isClient()) {
					cir.setReturnValue(ActionResult.SUCCESS);
					return;
				}
				final int aspects = BlockSignalBox.detectAspectsOfBlock(state.getBlock().data);
				final boolean openAspectDirectly = aspects >= 2;
				cir.setReturnValue(BlockSignalBox.openScreenForBox(world, linkedBox, player, aspects, openAspectDirectly));
			}
		}
	}

	@Unique
	@Nullable
	private static BlockPos emtra$findLinkedBox(World world, BlockState state, BlockPos signalPos, PlayerEntity player) {
		final BlockEntity rawBe = world.getBlockEntity(signalPos);
		if (rawBe != null && rawBe.data instanceof BlockSignalBase.BlockEntityBase && rawBe.data instanceof IMtrSignalLink) {
			final BlockSignalBase.BlockEntityBase signalBe = (BlockSignalBase.BlockEntityBase) rawBe.data;
			final IMtrSignalLink link = (IMtrSignalLink) rawBe.data;
			final float signalAngle = BlockSignalBase.getAngle(state);
			final float playerYaw = EntityHelper.getYaw(Entity.cast(player));
			final boolean isBackSide = signalBe.isDoubleSided
					&& Math.abs(Utilities.circularDifference(Math.round(playerYaw), Math.round(signalAngle), 360L)) > 90L;
			final long explicit = link.emtra$getLinkedSignalBox(isBackSide);
			if (explicit != IMtrSignalLink.NO_LINK) {
				final BlockPos explicitPos = BlockPos.fromLong(explicit);
				if (world.getBlockState(explicitPos).getBlock().data instanceof BlockSignalBox) {
					return explicitPos;
				}
			}
		}
		for (int dy = 1; dy <= 8; dy++) {
			final BlockPos below = signalPos.down(dy);
			final Object belowBlock = world.getBlockState(below).getBlock().data;
			if (belowBlock instanceof BlockSignalBox) {
				return below;
			}
			if (!(belowBlock instanceof BlockSignalBase) && !BlockSignalBox.isPoleBlock(belowBlock)) {
				break;
			}
		}
		return null;
	}
}
