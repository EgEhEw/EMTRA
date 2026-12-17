package com.egehew.emtra.mixin;

import com.egehew.emtra.duck.IMtrSignalLink;
import com.egehew.emtra.signal.mc.BlockSignalBox;
import org.mtr.mapping.holder.ActionResult;
import org.mtr.mapping.holder.BlockEntity;
import org.mtr.mapping.holder.BlockPos;
import org.mtr.mapping.holder.ItemUsageContext;
import org.mtr.mapping.holder.PlayerEntity;
import org.mtr.mapping.holder.World;
import org.mtr.mod.block.BlockSignalBase;
import org.mtr.mod.item.ItemBrush;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import javax.annotation.Nullable;

/**
 * Intercepts Shift + Right-click with MTR's Brush on {@link BlockSignalBox} — and on classic MTR
 * signal heads or signal poles mounted above / linked to a {@link BlockSignalBox} — because Minecraft
 * skips {@code Block.onUse} while sneaking with an item in hand and delegates directly to {@code Item.useOnBlock}.
 * Allows one-click Entry &lt;-&gt; Chain (Yellow) mode switching with Shift + MTR Brush!
 */
@Mixin(value = ItemBrush.class, remap = false)
public abstract class ItemBrushSignalMixin {

	@Inject(method = "useOnBlock2", at = @At("HEAD"), cancellable = true)
	private void emtra$shiftBrushToggleSignalBox(ItemUsageContext ctx, CallbackInfoReturnable<ActionResult> cir) {
		final World world = ctx.getWorld();
		final PlayerEntity player = ctx.getPlayer();
		if (world == null || player == null || !player.isSneaking()) {
			return;
		}
		final BlockPos boxPos = emtra$findTargetSignalBox(world, ctx.getBlockPos());
		if (boxPos != null) {
			cir.setReturnValue(BlockSignalBox.handleBrushToggle(world, boxPos, player));
		}
	}

	@Unique
	@Nullable
	private static BlockPos emtra$findTargetSignalBox(World world, BlockPos clickedPos) {
		final Object clickedBlock = world.getBlockState(clickedPos).getBlock().data;
		if (clickedBlock instanceof BlockSignalBox) {
			return clickedPos;
		}
		final boolean isSignalHead = clickedBlock instanceof BlockSignalBase;
		final boolean isPole = emtra$isPoleBlock(clickedBlock);
		if (!isSignalHead && !isPole) {
			return null;
		}
		if (isSignalHead) {
			final BlockEntity rawBe = world.getBlockEntity(clickedPos);
			if (rawBe != null && rawBe.data instanceof IMtrSignalLink) {
				final IMtrSignalLink link = (IMtrSignalLink) rawBe.data;
				final long explicit = link.emtra$getLinkedSignalBox(false);
				if (explicit != IMtrSignalLink.NO_LINK) {
					final BlockPos explicitPos = BlockPos.fromLong(explicit);
					if (world.getBlockState(explicitPos).getBlock().data instanceof BlockSignalBox) {
						return explicitPos;
					}
				}
			}
		}
		for (int dy = 1; dy <= 8; dy++) {
			final BlockPos below = clickedPos.down(dy);
			final Object belowBlock = world.getBlockState(below).getBlock().data;
			if (belowBlock instanceof BlockSignalBox) {
				return below;
			}
			if (!(belowBlock instanceof BlockSignalBase) && !emtra$isPoleBlock(belowBlock)) {
				break;
			}
		}
		return null;
	}

	@Unique
	private static boolean emtra$isPoleBlock(@Nullable Object block) {
		if (block == null) {
			return false;
		}
		final String name = block.getClass().getSimpleName();
		return name.contains("SignalPole") || name.contains("Pole");
	}
}
