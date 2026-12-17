package com.egehew.emtra.mixin;

import com.egehew.emtra.signal.mc.ItemSignalLinker;
import org.mtr.mapping.holder.ActionResult;
import org.mtr.mapping.holder.BlockHitResult;
import org.mtr.mapping.holder.BlockPos;
import org.mtr.mapping.holder.BlockState;
import org.mtr.mapping.holder.Hand;
import org.mtr.mapping.holder.ItemStack;
import org.mtr.mapping.holder.PlayerEntity;
import org.mtr.mapping.holder.World;
import org.mtr.mod.block.BlockSignalBase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Allows {@link ItemSignalLinker} to right-click MTR signal lights instead of MTR's Brush check returning FAIL. */
@Mixin(value = BlockSignalBase.class, remap = false)
public abstract class BlockSignalBaseUseMixin {

	@Inject(method = "onUse2", at = @At("HEAD"), cancellable = true)
	private void emtra$allowSignalLinker(BlockState state, World world, BlockPos pos, PlayerEntity player, Hand hand, BlockHitResult hit, CallbackInfoReturnable<ActionResult> cir) {
		final ItemStack stack = player.getStackInHand(hand);
		if (!stack.isEmpty() && stack.getItem().data instanceof ItemSignalLinker) {
			cir.setReturnValue(ActionResult.PASS);
		}
	}
}
