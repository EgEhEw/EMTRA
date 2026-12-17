package com.egehew.emtra.signal.mc;

import com.egehew.emtra.signal.SignalType;
import org.mtr.core.data.Position;
import org.mtr.mapping.holder.ActionResult;
import org.mtr.mapping.holder.Block;
import org.mtr.mapping.holder.BlockPos;
import org.mtr.mapping.holder.CompoundTag;
import org.mtr.mapping.holder.Hand;
import org.mtr.mapping.holder.ItemSettings;
import org.mtr.mapping.holder.ItemStack;
import org.mtr.mapping.holder.ItemUsageContext;
import org.mtr.mapping.holder.PlayerEntity;
import org.mtr.mapping.holder.Style;
import org.mtr.mapping.holder.Text;
import org.mtr.mapping.holder.TextFormatting;
import org.mtr.mapping.holder.World;
import org.mtr.mapping.mapper.BlockItemExtension;
import org.mtr.mapping.mapper.TextHelper;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Create-style track-targeting BlockItem for {@link BlockSignalBox}:
 * <ol>
 *   <li>Right-click any MTR rail (including mid-rail / curves!) to lock the exact point &amp; travel direction.</li>
 *   <li>Right-click a nearby block (within 24 blocks) to place the Signal Box linked to that track point.</li>
 *   <li>Sneak + Right-click to clear the selected track target.</li>
 * </ol>
 */
public final class ItemSignalBox extends BlockItemExtension {

	public static final double MAX_PLACEMENT_DISTANCE = 24.0D;

	public static final String KEY_X1 = "emtra_sel_x1";
	public static final String KEY_Y1 = "emtra_sel_y1";
	public static final String KEY_Z1 = "emtra_sel_z1";
	public static final String KEY_X2 = "emtra_sel_x2";
	public static final String KEY_Y2 = "emtra_sel_y2";
	public static final String KEY_Z2 = "emtra_sel_z2";
	public static final String KEY_SELECTED_DIST = "emtra_sel_dist";
	public static final String KEY_SELECTED_FORWARD = "emtra_sel_forward";
	public static final String KEY_POINT_X = "emtra_sel_px";
	public static final String KEY_POINT_Y = "emtra_sel_py";
	public static final String KEY_POINT_Z = "emtra_sel_pz";

	/** Prevents a block click that selected a rail from immediately placing the Signal Box on the same click. */
	private static final Map<UUID, Long> LAST_SERVER_SELECT_MS = new ConcurrentHashMap<>();

	public static void markServerSelected(UUID playerId) {
		LAST_SERVER_SELECT_MS.put(playerId, System.currentTimeMillis());
	}

	private static boolean wasJustSelected(UUID playerId) {
		final Long last = LAST_SERVER_SELECT_MS.get(playerId);
		return last != null && (System.currentTimeMillis() - last) < 250L;
	}

	public ItemSignalBox(Block block, ItemSettings itemSettings) {
		super(block, itemSettings);
	}

	public static boolean hasSelection(ItemStack stack) {
		final CompoundTag tag = stack.getTag();
		return tag != null && tag.contains(KEY_SELECTED_DIST);
	}

	public static void writeSelection(
			ItemStack stack,
			Position pos1,
			Position pos2,
			double dist,
			boolean forward,
			double px,
			double py,
			double pz
	) {
		final CompoundTag tag = stack.getOrCreateTag();
		tag.putLong(KEY_X1, pos1.getX());
		tag.putLong(KEY_Y1, pos1.getY());
		tag.putLong(KEY_Z1, pos1.getZ());
		tag.putLong(KEY_X2, pos2.getX());
		tag.putLong(KEY_Y2, pos2.getY());
		tag.putLong(KEY_Z2, pos2.getZ());
		tag.putDouble(KEY_SELECTED_DIST, dist);
		tag.putBoolean(KEY_SELECTED_FORWARD, forward);
		tag.putDouble(KEY_POINT_X, px);
		tag.putDouble(KEY_POINT_Y, py);
		tag.putDouble(KEY_POINT_Z, pz);
	}

	public static void clearSelection(ItemStack stack) {
		final CompoundTag tag = stack.getTag();
		if (tag == null) {
			return;
		}
		tag.remove(KEY_X1);
		tag.remove(KEY_Y1);
		tag.remove(KEY_Z1);
		tag.remove(KEY_X2);
		tag.remove(KEY_Y2);
		tag.remove(KEY_Z2);
		tag.remove(KEY_SELECTED_DIST);
		tag.remove(KEY_SELECTED_FORWARD);
		tag.remove(KEY_POINT_X);
		tag.remove(KEY_POINT_Y);
		tag.remove(KEY_POINT_Z);
	}

	@Override
	public void useWithoutResult(World world, PlayerEntity user, Hand hand) {
		final ItemStack stack = user.getStackInHand(hand);
		if (user.isSneaking() && hasSelection(stack)) {
			if (!world.isClient()) {
				clearSelection(stack);
				user.sendMessage(Text.cast(TextHelper.setStyle(
						TextHelper.translatable("message.emtra.signal_box.target_cleared"),
						Style.getEmptyMapped().withColor(TextFormatting.YELLOW)
				)), true);
			}
			return;
		}
		if (world.isClient() && !hasSelection(stack)) {
			final EmtraSignalClientHooks.TrackSelectTrigger trigger = EmtraSignalClientHooks.trackSelectTrigger;
			if (trigger != null) {
				trigger.trySendSelection(user, hand);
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
		final Hand hand = context.getHand();
		final ItemStack stack = context.getStack();

		// Sneak + Right-click clears an active rail selection.
		if (player.isSneaking() && hasSelection(stack)) {
			if (!world.isClient()) {
				clearSelection(stack);
				player.sendMessage(Text.cast(TextHelper.setStyle(
						TextHelper.translatable("message.emtra.signal_box.target_cleared"),
						Style.getEmptyMapped().withColor(TextFormatting.YELLOW)
				)), true);
			}
			return ActionResult.SUCCESS;
		}

		// No rail selected yet -> try targeting the hovered MTR rail (works mid-rail and on nodes!).
		if (!hasSelection(stack)) {
			if (world.isClient()) {
				final EmtraSignalClientHooks.TrackSelectTrigger trigger = EmtraSignalClientHooks.trackSelectTrigger;
				if (trigger != null && trigger.trySendSelection(player, hand)) {
					return ActionResult.SUCCESS;
				}
				player.sendMessage(Text.cast(TextHelper.setStyle(
						TextHelper.translatable("message.emtra.signal_box.select_rail_first"),
						Style.getEmptyMapped().withColor(TextFormatting.RED)
				)), true);
			}
			return ActionResult.FAIL;
		}

		// Prevent the same right-click that sent PacketSelectSignalTrack from immediately placing the block.
		if (!world.isClient() && wasJustSelected(player.getUuid())) {
			return ActionResult.SUCCESS;
		}

		// Rail already selected -> validate distance and place the Signal Box block!
		final CompoundTag tag = stack.getTag();
		final BlockPos clickedPos = context.getBlockPos();
		final BlockPos placedPos = clickedPos.offset(context.getSide());
		final double px = tag.getDouble(KEY_POINT_X);
		final double py = tag.getDouble(KEY_POINT_Y);
		final double pz = tag.getDouble(KEY_POINT_Z);
		final double dx = (placedPos.getX() + 0.5D) - px;
		final double dy = (placedPos.getY() + 0.5D) - py;
		final double dz = (placedPos.getZ() + 0.5D) - pz;
		if (dx * dx + dy * dy + dz * dz > MAX_PLACEMENT_DISTANCE * MAX_PLACEMENT_DISTANCE) {
			if (!world.isClient()) {
				player.sendMessage(Text.cast(TextHelper.setStyle(
						TextHelper.translatable("message.emtra.signal_box.too_far"),
						Style.getEmptyMapped().withColor(TextFormatting.RED)
				)), true);
			}
			return ActionResult.FAIL;
		}

		// Snapshot selection before super.useOnBlock2 decrements stack in survival.
		final Position pos1 = new Position(tag.getLong(KEY_X1), tag.getLong(KEY_Y1), tag.getLong(KEY_Z1));
		final Position pos2 = new Position(tag.getLong(KEY_X2), tag.getLong(KEY_Y2), tag.getLong(KEY_Z2));
		final double dist = tag.getDouble(KEY_SELECTED_DIST);
		final boolean forward = tag.getBoolean(KEY_SELECTED_FORWARD);

		final ActionResult result = super.useOnBlock2(context);
		if (!world.isClient() && (result == ActionResult.SUCCESS || result == ActionResult.CONSUME || result == ActionResult.CONSUME_PARTIAL)) {
			// Check both placedPos and clickedPos (if clicked block was replaceable like tall grass/snow).
			BlockPos actualPos = placedPos;
			org.mtr.mapping.holder.BlockEntity be = world.getBlockEntity(actualPos);
			if (be == null || !(be.data instanceof BlockSignalBox.BlockEntity)) {
				actualPos = clickedPos;
				be = world.getBlockEntity(actualPos);
			}
			if (be != null && be.data instanceof BlockSignalBox.BlockEntity) {
				((BlockSignalBox.BlockEntity) be.data).configureTarget(world, pos1, pos2, dist, forward, SignalType.ENTRY_SIGNAL);
			}
			final ItemStack remaining = player.getStackInHand(hand);
			if (!remaining.isEmpty()) {
				clearSelection(remaining);
			}
			player.sendMessage(Text.cast(TextHelper.setStyle(
					TextHelper.translatable("message.emtra.signal_box.placed"),
					Style.getEmptyMapped().withColor(TextFormatting.GREEN)
			)), true);
		}
		return result;
	}
}
