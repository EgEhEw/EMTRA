package com.egehew.emtra.signal.mc;

import com.egehew.emtra.duck.IMtrSignalLink;
import org.mtr.core.tool.Utilities;
import org.mtr.mapping.holder.ActionResult;
import org.mtr.mapping.holder.BlockEntity;
import org.mtr.mapping.holder.BlockPos;
import org.mtr.mapping.holder.BlockState;
import org.mtr.mapping.holder.CompoundTag;
import org.mtr.mapping.holder.Entity;
import org.mtr.mapping.holder.Hand;
import org.mtr.mapping.holder.ItemSettings;
import org.mtr.mapping.holder.ItemStack;
import org.mtr.mapping.holder.ItemUsageContext;
import org.mtr.mapping.holder.MutableText;
import org.mtr.mapping.holder.PlayerEntity;
import org.mtr.mapping.holder.Style;
import org.mtr.mapping.holder.Text;
import org.mtr.mapping.holder.TextFormatting;
import org.mtr.mapping.holder.TooltipContext;
import org.mtr.mapping.holder.World;
import org.mtr.mapping.mapper.EntityHelper;
import org.mtr.mapping.mapper.ItemExtension;
import org.mtr.mapping.mapper.TextHelper;
import org.mtr.mod.block.BlockSignalBase;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;

/**
 * Links an EMTRA {@link BlockSignalBox} to any number of MTR signal lamps / semaphores ({@link BlockSignalBase}).
 */
public final class ItemSignalLinker extends ItemExtension {

	public static final double MAX_LINK_DISTANCE = 64.0D;
	public static final String KEY_BOX_POS = "emtra_linker_box";

	public ItemSignalLinker(ItemSettings itemSettings) {
		super(itemSettings);
	}

	public static boolean hasSelectedBox(ItemStack stack) {
		final CompoundTag tag = stack.getTag();
		return tag != null && tag.contains(KEY_BOX_POS);
	}

	@Nullable
	public static BlockPos getSelectedBox(ItemStack stack) {
		final CompoundTag tag = stack.getTag();
		return (tag != null && tag.contains(KEY_BOX_POS)) ? BlockPos.fromLong(tag.getLong(KEY_BOX_POS)) : null;
	}

	@Override
	public void useWithoutResult(World world, PlayerEntity user, Hand hand) {
		final ItemStack stack = user.getStackInHand(hand);
		if (user.isSneaking() && hasSelectedBox(stack)) {
			if (!world.isClient()) {
				stack.getOrCreateTag().remove(KEY_BOX_POS);
				user.sendMessage(Text.cast(TextHelper.setStyle(
						TextHelper.translatable("message.emtra.signal_linker.cleared"),
						Style.getEmptyMapped().withColor(TextFormatting.YELLOW)
				)), true);
			}
		}
	}

	@Nonnull
	@Override
	public ActionResult useOnBlock2(ItemUsageContext context) {
		final World world = context.getWorld();
		final PlayerEntity player = context.getPlayer();
		if (player == null) {
			return ActionResult.FAIL;
		}
		final BlockPos pos = context.getBlockPos();
		final BlockState state = world.getBlockState(pos);
		final ItemStack stack = context.getStack();

		// 1. Right-click an EMTRA Signal Box -> select it as link source.
		if (state.getBlock().data instanceof BlockSignalBox) {
			if (!world.isClient()) {
				stack.getOrCreateTag().putLong(KEY_BOX_POS, pos.asLong());
				player.sendMessage(Text.cast(TextHelper.setStyle(
						TextHelper.translatable("message.emtra.signal_linker.box_selected", pos.getX(), pos.getY(), pos.getZ()),
						Style.getEmptyMapped().withColor(TextFormatting.AQUA)
				)), true);
			}
			return ActionResult.SUCCESS;
		}

		// 2. Right-click an MTR Signal Light / Semaphore -> link or unlink!
		if (state.getBlock().data instanceof BlockSignalBase) {
			if (world.isClient()) {
				return ActionResult.SUCCESS;
			}
			final BlockEntity rawBe = world.getBlockEntity(pos);
			if (rawBe == null || !(rawBe.data instanceof BlockSignalBase.BlockEntityBase)
					|| !(rawBe.data instanceof IMtrSignalLink)) {
				return ActionResult.FAIL;
			}
			final BlockSignalBase.BlockEntityBase signalBe = (BlockSignalBase.BlockEntityBase) rawBe.data;
			final IMtrSignalLink link = (IMtrSignalLink) rawBe.data;

			final float signalAngle = BlockSignalBase.getAngle(state);
			final float playerYaw = EntityHelper.getYaw(Entity.cast(player));
			final boolean isBackSide = signalBe.isDoubleSided
					&& Math.abs(Utilities.circularDifference(Math.round(playerYaw), Math.round(signalAngle), 360L)) > 90L;

			if (player.isSneaking()) {
				link.emtra$setLinkedSignalBox(isBackSide, IMtrSignalLink.NO_LINK);
				signalBe.markDirty2();
				world.updateListeners(pos, state, state, 3);
				player.sendMessage(Text.cast(TextHelper.setStyle(
						TextHelper.translatable("message.emtra.signal_linker.unlinked"),
						Style.getEmptyMapped().withColor(TextFormatting.YELLOW)
				)), true);
				return ActionResult.SUCCESS;
			}

			final BlockPos selectedBox = getSelectedBox(stack);
			if (selectedBox == null) {
				player.sendMessage(Text.cast(TextHelper.setStyle(
						TextHelper.translatable("message.emtra.signal_linker.select_box_first"),
						Style.getEmptyMapped().withColor(TextFormatting.RED)
				)), true);
				return ActionResult.FAIL;
			}

			final long selectedLong = selectedBox.asLong();
			if (link.emtra$getLinkedSignalBox(isBackSide) == selectedLong) {
				link.emtra$setLinkedSignalBox(isBackSide, IMtrSignalLink.NO_LINK);
				signalBe.markDirty2();
				world.updateListeners(pos, state, state, 3);
				player.sendMessage(Text.cast(TextHelper.setStyle(
						TextHelper.translatable("message.emtra.signal_linker.unlinked"),
						Style.getEmptyMapped().withColor(TextFormatting.YELLOW)
				)), true);
				return ActionResult.SUCCESS;
			}

			final double dx = pos.getX() - selectedBox.getX();
			final double dy = pos.getY() - selectedBox.getY();
			final double dz = pos.getZ() - selectedBox.getZ();
			if (dx * dx + dy * dy + dz * dz > MAX_LINK_DISTANCE * MAX_LINK_DISTANCE) {
				player.sendMessage(Text.cast(TextHelper.setStyle(
						TextHelper.translatable("message.emtra.signal_linker.too_far"),
						Style.getEmptyMapped().withColor(TextFormatting.RED)
				)), true);
				return ActionResult.FAIL;
			}

			link.emtra$setLinkedSignalBox(isBackSide, selectedLong);
			signalBe.markDirty2();
			world.updateListeners(pos, state, state, 3);
			player.sendMessage(Text.cast(TextHelper.setStyle(
					TextHelper.translatable("message.emtra.signal_linker.linked", selectedBox.getX(), selectedBox.getY(), selectedBox.getZ()),
					Style.getEmptyMapped().withColor(TextFormatting.GREEN)
			)), true);
			return ActionResult.SUCCESS;
		}

		if (player.isSneaking() && hasSelectedBox(stack)) {
			if (!world.isClient()) {
				stack.getOrCreateTag().remove(KEY_BOX_POS);
				player.sendMessage(Text.cast(TextHelper.setStyle(
						TextHelper.translatable("message.emtra.signal_linker.cleared"),
						Style.getEmptyMapped().withColor(TextFormatting.YELLOW)
				)), true);
			}
			return ActionResult.SUCCESS;
		}

		return ActionResult.PASS;
	}

	@Override
	public void addTooltips(ItemStack stack, @Nullable World world, List<MutableText> tooltip, TooltipContext options) {
		tooltip.add(TextHelper.setStyle(
				TextHelper.translatable("tooltip.emtra.signal_linker.1"),
				Style.getEmptyMapped().withColor(TextFormatting.GRAY)
		));
		tooltip.add(TextHelper.setStyle(
				TextHelper.translatable("tooltip.emtra.signal_linker.2"),
				Style.getEmptyMapped().withColor(TextFormatting.DARK_GRAY)
		));
		final BlockPos selected = getSelectedBox(stack);
		if (selected != null) {
			tooltip.add(TextHelper.setStyle(
					TextHelper.translatable("tooltip.emtra.signal_linker.selected", selected.getX(), selected.getY(), selected.getZ()),
					Style.getEmptyMapped().withColor(TextFormatting.AQUA)
			));
		}
	}
}
