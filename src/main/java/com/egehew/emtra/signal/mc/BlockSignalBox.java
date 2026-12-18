package com.egehew.emtra.signal.mc;

import com.egehew.emtra.signal.EmtraSignalNetwork;
import com.egehew.emtra.signal.EmtraSignals;
import com.egehew.emtra.signal.SignalAspectConfig;
import com.egehew.emtra.signal.SignalConfig;
import com.egehew.emtra.signal.SignalModelIds;
import com.egehew.emtra.signal.SignalSnapshot;
import com.egehew.emtra.signal.SignalState;
import com.egehew.emtra.signal.SignalType;
import org.mtr.core.data.Position;
import org.mtr.core.data.TwoPositionsBase;
import org.mtr.mapping.holder.ActionResult;
import org.mtr.mapping.holder.BlockHitResult;
import org.mtr.mapping.holder.BlockPos;
import org.mtr.mapping.holder.BlockSettings;
import org.mtr.mapping.holder.BlockState;
import org.mtr.mapping.holder.BlockView;
import org.mtr.mapping.holder.BooleanProperty;
import org.mtr.mapping.holder.CompoundTag;
import org.mtr.mapping.holder.Direction;
import org.mtr.mapping.holder.Hand;
import org.mtr.mapping.holder.IntegerProperty;
import org.mtr.mapping.holder.ItemPlacementContext;
import org.mtr.mapping.holder.ItemStack;
import org.mtr.mapping.holder.MutableText;
import org.mtr.mapping.holder.PlayerEntity;
import org.mtr.mapping.holder.Property;
import org.mtr.mapping.holder.ServerPlayerEntity;
import org.mtr.mapping.holder.Style;
import org.mtr.mapping.holder.Text;
import org.mtr.mapping.holder.TextFormatting;
import org.mtr.mapping.holder.TooltipContext;
import org.mtr.mapping.holder.World;
import org.mtr.mapping.mapper.BlockEntityExtension;
import org.mtr.mapping.mapper.BlockExtension;
import org.mtr.mapping.mapper.BlockWithEntity;
import org.mtr.mapping.mapper.DirectionHelper;
import org.mtr.mapping.mapper.TextHelper;
import org.mtr.mapping.tool.HolderBase;
import org.mtr.mod.Init;
import org.mtr.mod.Items;
import org.mtr.mod.block.BlockSignalBase;
import org.mtr.mod.block.IBlock;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;

/**
 * EMTRA's Create-style Track Signal Box block.
 *
 * <ul>
 *   <li>Right-click (empty hand / brush / non-linker): toggle Entry Signal &lt;-&gt; Chain (Cross) Signal.</li>
 *   <li>Redstone input: forces this signal to RED.</li>
 *   <li>Comparator output: 15 when RED, 0 otherwise.</li>
 *   <li>Link to any MTR signal lamp / semaphore with {@link ItemSignalLinker}.</li>
 * </ul>
 */
public final class BlockSignalBox extends BlockExtension implements DirectionHelper, BlockWithEntity {

	public static final BooleanProperty CHAIN = BooleanProperty.of("chain");
	public static final IntegerProperty SIGNAL_STATE = IntegerProperty.of("signal_state", 0, 3);

	public BlockSignalBox(BlockSettings blockSettings) {
		super(blockSettings);
	}

	@Override
	public void addBlockProperties(List<HolderBase<?>> properties) {
		properties.add(FACING);
		properties.add(CHAIN);
		properties.add(SIGNAL_STATE);
	}

	@Override
	public BlockState getPlacementState2(ItemPlacementContext ctx) {
		return getDefaultState2()
				.with(Property.cast(FACING), ctx.getPlayerFacing().getOpposite().data)
				.with(Property.cast(CHAIN), false)
				.with(Property.cast(SIGNAL_STATE), SignalState.INVALID.ordinal());
	}

	@Nonnull
	@Override
	public ActionResult onUse2(BlockState state, World world, BlockPos pos, PlayerEntity player, Hand hand, BlockHitResult hit) {
		final ItemStack held = player.getStackInHand(hand);
		// Strictly MTR Brush only for Signal Box configuration (both track model selection and Entry/Chain mode)!
		if (held.isEmpty() || !held.getItem().equals(Items.BRUSH.get())) {
			return ActionResult.PASS;
		}
		if (world.isClient()) {
			return ActionResult.SUCCESS;
		}

		final org.mtr.mapping.holder.BlockEntity rawBe = world.getBlockEntity(pos);
		if (rawBe == null || !(rawBe.data instanceof BlockEntity)) {
			return ActionResult.PASS;
		}
		final BlockEntity be = (BlockEntity) rawBe.data;

		if (player.isSneaking()) {
			return handleBrushToggle(world, pos, player);
		}

		return openScreenForBox(world, pos, player, 0, false);
	}

	/**
	 * Opens the Signal Box config screen (or directly its MTR Lamp Aspect settings screen) for {@code boxPos}.
	 */
	public static ActionResult openScreenForBox(
			World world,
			BlockPos boxPos,
			PlayerEntity player,
			int detectedAspectsHint,
			boolean openAspectDirectly
	) {
		if (world.isClient()) {
			return ActionResult.SUCCESS;
		}
		final org.mtr.mapping.holder.BlockEntity rawBe = world.getBlockEntity(boxPos);
		if (rawBe == null || !(rawBe.data instanceof BlockEntity)) {
			return ActionResult.PASS;
		}
		final BlockEntity be = (BlockEntity) rawBe.data;
		final int aspects = (detectedAspectsHint >= 2 && detectedAspectsHint <= 4)
				? detectedAspectsHint
				: detectMountedAspects(world, boxPos);
		EmtraRegistry.REGISTRY.sendPacketToClient(
				ServerPlayerEntity.cast(player),
				new PacketOpenSignalBoxScreen(
						boxPos,
						be.getSignalType(),
						be.getTrackModelId(),
						be.getAspectConfig(),
						aspects,
						openAspectDirectly,
						be.hasTarget(),
						be.isForward(),
						be.getSignalState()
				)
		);
		return ActionResult.SUCCESS;
	}

	/** Detects 2, 3, or 4 aspects from an MTR signal light block class name, or 0 for non-lamp blocks. */
	public static int detectAspectsOfBlock(@Nullable Object block) {
		if (block == null) {
			return 0;
		}
		final String name = block.getClass().getSimpleName();
		if (name.contains("2Aspect")) {
			return 2;
		}
		if (name.contains("3Aspect")) {
			return 3;
		}
		if (name.contains("4Aspect")) {
			return 4;
		}
		return 0;
	}

	/** Scans directly above a Signal Box (through signal poles/stacked heads) to auto-detect mounted lamp aspects. */
	public static int detectMountedAspects(World world, BlockPos boxPos) {
		for (int dy = 1; dy <= 8; dy++) {
			final BlockPos above = boxPos.up(dy);
			final Object aboveBlock = world.getBlockState(above).getBlock().data;
			final int detected = detectAspectsOfBlock(aboveBlock);
			if (detected >= 2) {
				return detected;
			}
			if (!(aboveBlock instanceof BlockSignalBase) && !isPoleBlock(aboveBlock)) {
				break;
			}
		}
		return 3;
	}

	public static boolean isPoleBlock(@Nullable Object block) {
		if (block == null) {
			return false;
		}
		final String name = block.getClass().getSimpleName();
		return name.contains("SignalPole") || name.contains("Pole");
	}

	/** Toggles Entry &lt;-&gt; Chain (Yellow) mode on Shift + Right-click with MTR's Brush. */
	public static ActionResult handleBrushToggle(World world, BlockPos pos, PlayerEntity player) {
		if (world.isClient()) {
			return ActionResult.SUCCESS;
		}
		final org.mtr.mapping.holder.BlockEntity rawBe = world.getBlockEntity(pos);
		if (rawBe == null || !(rawBe.data instanceof BlockEntity)) {
			return ActionResult.PASS;
		}
		final BlockEntity be = (BlockEntity) rawBe.data;
		if (!be.hasTarget()) {
			player.sendMessage(Text.cast(TextHelper.setStyle(
					TextHelper.translatable("message.emtra.signal_box.no_target"),
					Style.getEmptyMapped().withColor(TextFormatting.RED)
			)), true);
			return ActionResult.SUCCESS;
		}
		final SignalType nextType = be.toggleSignalType(world);
		final String key;
		final TextFormatting color;
		switch (nextType) {
			case CROSS_SIGNAL:
				key = "message.emtra.signal_box.mode_chain";
				color = TextFormatting.GOLD;
				break;
			case ATO_SIGNAL:
				key = "message.emtra.signal_box.mode_ato";
				color = TextFormatting.AQUA;
				break;
			case ENTRY_SIGNAL:
			default:
				key = "message.emtra.signal_box.mode_entry";
				color = TextFormatting.GREEN;
				break;
		}
		player.sendMessage(Text.cast(TextHelper.setStyle(
				TextHelper.translatable(key),
				Style.getEmptyMapped().withColor(color)
		)), true);
		return ActionResult.SUCCESS;
	}

	@Override
	public void onStateReplaced2(BlockState state, World world, BlockPos pos, BlockState newState, boolean moved) {
		if (!world.isClient() && !state.getBlock().equals(newState.getBlock())) {
			final String dimension = Init.getWorldId(world);
			final long posLong = pos.asLong();
			EmtraSignals.runOnSimulator(dimension, network -> network.removeSignalBox(posLong));
		}
		super.onStateReplaced2(state, world, pos, newState, moved);
	}

	@Override
	public boolean hasComparatorOutput2(BlockState state) {
		return true;
	}

	@Override
	public int getComparatorOutput2(BlockState state, World world, BlockPos pos) {
		return IBlock.getStatePropertySafe(state, SIGNAL_STATE) == SignalState.RED.ordinal() ? 15 : 0;
	}

	@Override
	public void addTooltips(ItemStack stack, @Nullable BlockView world, List<MutableText> tooltip, TooltipContext options) {
		tooltip.add(TextHelper.setStyle(
				TextHelper.translatable("tooltip.emtra.signal_box.1"),
				Style.getEmptyMapped().withColor(TextFormatting.GRAY)
		));
		tooltip.add(TextHelper.setStyle(
				TextHelper.translatable("tooltip.emtra.signal_box.2"),
				Style.getEmptyMapped().withColor(TextFormatting.DARK_GRAY)
		));
		final CompoundTag tag = stack.getTag();
		if (tag != null && tag.contains(ItemSignalBox.KEY_SELECTED_DIST)) {
			tooltip.add(TextHelper.setStyle(
					TextHelper.translatable("tooltip.emtra.signal_box.selected"),
					Style.getEmptyMapped().withColor(TextFormatting.GREEN)
			));
		}
	}

	@Override
	public BlockEntityExtension createBlockEntity(BlockPos pos, BlockState state) {
		return new BlockEntity(pos, state);
	}

	public static boolean isReceivingPower(World world, BlockPos pos) {
		for (final Direction direction : Direction.values()) {
			if (world.isEmittingRedstonePower(pos.offset(direction.getOpposite()), direction)) {
				return true;
			}
		}
		return false;
	}

	public static final class BlockEntity extends BlockEntityExtension {

		private static final String KEY_HAS_TARGET = "emtra_has_target";
		private static final String KEY_X1 = "emtra_x1";
		private static final String KEY_Y1 = "emtra_y1";
		private static final String KEY_Z1 = "emtra_z1";
		private static final String KEY_X2 = "emtra_x2";
		private static final String KEY_Y2 = "emtra_y2";
		private static final String KEY_Z2 = "emtra_z2";
		private static final String KEY_DIST = "emtra_dist";
		private static final String KEY_FORWARD = "emtra_forward";
		private static final String KEY_TYPE = "emtra_type";
		private static final String KEY_STATE = "emtra_state";
		private static final String KEY_MODEL = "emtra_track_model";
		private static final String KEY_ASPECT_CONFIG = "emtra_aspect_config";
		private static final String KEY_DUAL = "emtra_dual";

		private boolean hasTarget = false;
		private Position pos1 = new Position(0, 0, 0);
		private Position pos2 = new Position(0, 0, 0);
		private String railId = "";
		private double distance = 0.0D;
		private boolean forward = true;
		private SignalType signalType = SignalType.ENTRY_SIGNAL;
		private SignalState signalState = SignalState.INVALID;
		private String trackModelId = SignalModelIds.NONE_ID;
		private String aspectConfig = "";
		private SignalAspectConfig parsedAspectConfig = SignalAspectConfig.DEFAULT;
		private boolean dual = false;
		private boolean lastPowered = false;
		private boolean registeredInSimulator = false;
		private int syncTickCounter = 0;
		private int settingsSyncGraceTicks = 0;

		public BlockEntity(BlockPos pos, BlockState state) {
			super(EmtraRegistry.SIGNAL_BOX_ENTITY.get(), pos, state);
		}

		public boolean hasTarget() {
			return hasTarget;
		}

		public Position getRailPos1() {
			return pos1;
		}

		public Position getRailPos2() {
			return pos2;
		}

		public String getRailId() {
			return railId;
		}

		public double getDistance() {
			return distance;
		}

		public boolean isForward() {
			return forward;
		}

		public SignalType getSignalType() {
			return signalType;
		}

		public SignalState getSignalState() {
			return signalState;
		}

		public String getTrackModelId() {
			return trackModelId;
		}

		public String getAspectConfig() {
			return aspectConfig;
		}

		public SignalAspectConfig getParsedAspectConfig() {
			return parsedAspectConfig;
		}

		public boolean isDual() {
			return dual;
		}

		public void applySettings(World world, SignalType type, @Nullable String modelId) {
			applySettings(world, type, modelId, this.aspectConfig);
		}

		public void applySettings(World world, SignalType type, @Nullable String modelId, @Nullable String newAspectConfig) {
			this.signalType = type == null ? SignalType.ENTRY_SIGNAL : type;
			this.trackModelId = SignalModelIds.normalize(modelId);
			this.aspectConfig = SignalAspectConfig.normalize(newAspectConfig);
			this.parsedAspectConfig = SignalAspectConfig.fromCompactString(this.aspectConfig);
			this.settingsSyncGraceTicks = 20;
			if (hasTarget && !world.isClient()) {
				final String dimension = Init.getWorldId(world);
				final long posLong = getPos2().asLong();
				final Position p1 = this.pos1;
				final Position p2 = this.pos2;
				final double dist = this.distance;
				final boolean fwd = this.forward;
				final SignalType safeType = this.signalType;
				final String safeModel = this.trackModelId;
				final String safeAspect = this.aspectConfig;
				final boolean powered = this.lastPowered;
				EmtraSignals.runOnSimulator(dimension, network -> {
					if (network.getBoundaryForBox(posLong) == null) {
						network.upsertSignalBox(posLong, p1, p2, dist, fwd, safeType, safeModel, safeAspect, powered);
					} else {
						network.updateSignalBoxSettings(posLong, safeType, safeModel, safeAspect);
					}
				});
			}
			syncBlockStateAndClients(world);
		}

		public void configureTarget(World world, Position rawPos1, Position rawPos2, double dist, boolean forward, SignalType type) {
			if (rawPos1.compareTo(rawPos2) <= 0) {
				this.pos1 = rawPos1;
				this.pos2 = rawPos2;
			} else {
				this.pos1 = rawPos2;
				this.pos2 = rawPos1;
			}
			this.railId = TwoPositionsBase.getHexIdRaw(this.pos1, this.pos2);
			this.distance = Math.max(0.0D, dist);
			this.forward = forward;
			this.signalType = type;
			this.hasTarget = true;
			this.registeredInSimulator = false;
			this.lastPowered = isReceivingPower(world, getPos2());
			pushRegistrationToSimulator(world);
			syncBlockStateAndClients(world);
		}

		public SignalType toggleSignalType(World world) {
			this.signalType = this.signalType.next();
			this.settingsSyncGraceTicks = 20;
			final String dimension = Init.getWorldId(world);
			final long posLong = getPos2().asLong();
			final SignalType targetType = this.signalType;
			final String safeModel = this.trackModelId;
			final String safeAspect = this.aspectConfig;
			final Position p1 = this.pos1;
			final Position p2 = this.pos2;
			final double dist = this.distance;
			final boolean fwd = this.forward;
			final boolean powered = this.lastPowered;
			EmtraSignals.runOnSimulator(dimension, network -> {
				if (network.getBoundaryForBox(posLong) == null) {
					network.upsertSignalBox(posLong, p1, p2, dist, fwd, targetType, safeModel, safeAspect, powered);
				} else {
					network.updateSignalBoxSettings(posLong, targetType, safeModel, safeAspect);
				}
			});
			syncBlockStateAndClients(world);
			return this.signalType;
		}

		private void pushRegistrationToSimulator(World world) {
			if (!hasTarget || world.isClient()) {
				return;
			}
			// Guard against distant Axiom / WorldEdit copies carrying stale rail NBT from across the map.
			if (!isWithinRailBounds(getPos2(), pos1, pos2)) {
				return;
			}
			final String dimension = Init.getWorldId(world);
			if (EmtraSignals.getSimulator(dimension) == null) {
				return;
			}
			final long posLong = getPos2().asLong();
			final Position p1 = this.pos1;
			final Position p2 = this.pos2;
			final double dist = this.distance;
			final boolean fwd = this.forward;
			final SignalType type = this.signalType;
			final String model = this.trackModelId;
			final String aspect = this.aspectConfig;
			final boolean powered = this.lastPowered;
			EmtraSignals.runOnSimulator(dimension, network -> network.upsertSignalBox(posLong, p1, p2, dist, fwd, type, model, aspect, powered));
			registeredInSimulator = true;
		}

		private static boolean isWithinRailBounds(BlockPos boxPos, Position p1, Position p2) {
			final double margin = ItemSignalBox.MAX_PLACEMENT_DISTANCE + 16.0D;
			final double minX = Math.min(p1.getX(), p2.getX()) - margin;
			final double maxX = Math.max(p1.getX(), p2.getX()) + margin;
			final double minY = Math.min(p1.getY(), p2.getY()) - margin;
			final double maxY = Math.max(p1.getY(), p2.getY()) + margin;
			final double minZ = Math.min(p1.getZ(), p2.getZ()) - margin;
			final double maxZ = Math.max(p1.getZ(), p2.getZ()) + margin;
			return boxPos.getX() >= minX && boxPos.getX() <= maxX
					&& boxPos.getY() >= minY && boxPos.getY() <= maxY
					&& boxPos.getZ() >= minZ && boxPos.getZ() <= maxZ;
		}

		@Override
		public void blockEntityTick() {
			final World world = getWorld2();
			if (world == null || world.isClient() || !hasTarget) {
				return;
			}
			syncTickCounter++;

			final String dimension = Init.getWorldId(world);
			final EmtraSignalNetwork network = EmtraSignals.getNetwork(dimension);
			if (network == null) {
				return;
			}

			// Self-heal registration after world load or simulator restart.
			final long posLong = getPos2().asLong();
			final SignalSnapshot.BoxState live = network.getSnapshot().getBoxState(posLong);
			if (!registeredInSimulator || (live == null && (syncTickCounter % 20 == 0))) {
				pushRegistrationToSimulator(world);
			}

			final boolean powered = isReceivingPower(world, getPos2());
			if (powered != lastPowered) {
				lastPowered = powered;
				EmtraSignals.runOnSimulator(dimension, net -> net.setSignalBoxPower(posLong, powered));
			}

			if (!SignalConfig.isCreateSignalsEnabled()) {
				if (signalState != SignalState.INVALID) {
					signalState = SignalState.INVALID;
					syncBlockStateAndClients(world);
				}
				return;
			}

			if (live != null) {
				if (settingsSyncGraceTicks > 0) {
					settingsSyncGraceTicks--;
				}
				boolean changed = false;
				if (live.state != signalState) {
					signalState = live.state;
					changed = true;
				}
				if (settingsSyncGraceTicks == 0) {
					if (live.type != signalType) {
						signalType = live.type;
						changed = true;
					}
					if (!live.modelId.equals(trackModelId)) {
						trackModelId = live.modelId;
						changed = true;
					}
					if (!live.aspectConfig.equals(aspectConfig)) {
						aspectConfig = live.aspectConfig;
						parsedAspectConfig = SignalAspectConfig.fromCompactString(aspectConfig);
						changed = true;
					}
				}
				if (live.dual != dual) {
					dual = live.dual;
					changed = true;
				}
				if (Math.abs(live.distance - distance) > 0.01D) {
					distance = live.distance;
					changed = true;
				}
				if (changed) {
					syncBlockStateAndClients(world);
				}
			}
		}

		private void syncBlockStateAndClients(World world) {
			final BlockPos pos = getPos2();
			final BlockState current = world.getBlockState(pos);
			if (current.getBlock().data instanceof BlockSignalBox) {
				final boolean chainProp = signalType == SignalType.CROSS_SIGNAL;
				final int stateProp = signalState.ordinal();
				if (IBlock.getStatePropertySafe(current, CHAIN) != chainProp
						|| IBlock.getStatePropertySafe(current, SIGNAL_STATE) != stateProp) {
					final BlockState updated = current
							.with(Property.cast(CHAIN), chainProp)
							.with(Property.cast(SIGNAL_STATE), stateProp);
					world.setBlockState(pos, updated, 3);
				}
				markDirty2();
				world.updateListeners(pos, current, world.getBlockState(pos), 3);
			} else {
				markDirty2();
			}
		}

		@Override
		public void readCompoundTag(CompoundTag tag) {
			hasTarget = tag.getBoolean(KEY_HAS_TARGET);
			if (hasTarget) {
				pos1 = new Position(tag.getLong(KEY_X1), tag.getLong(KEY_Y1), tag.getLong(KEY_Z1));
				pos2 = new Position(tag.getLong(KEY_X2), tag.getLong(KEY_Y2), tag.getLong(KEY_Z2));
				railId = TwoPositionsBase.getHexIdRaw(pos1, pos2);
				distance = tag.getDouble(KEY_DIST);
				forward = tag.getBoolean(KEY_FORWARD);
			} else {
				railId = "";
			}
			signalType = SignalType.fromOrdinal(tag.getInt(KEY_TYPE));
			signalState = tag.contains(KEY_STATE) ? SignalState.fromOrdinal(tag.getInt(KEY_STATE)) : SignalState.INVALID;
			trackModelId = tag.contains(KEY_MODEL) ? SignalModelIds.normalize(tag.getString(KEY_MODEL)) : SignalModelIds.NONE_ID;
			aspectConfig = tag.contains(KEY_ASPECT_CONFIG) ? SignalAspectConfig.normalize(tag.getString(KEY_ASPECT_CONFIG)) : "";
			parsedAspectConfig = SignalAspectConfig.fromCompactString(aspectConfig);
			dual = tag.getBoolean(KEY_DUAL);
			registeredInSimulator = false;
			super.readCompoundTag(tag);
		}

		@Override
		public void writeCompoundTag(CompoundTag tag) {
			tag.putBoolean(KEY_HAS_TARGET, hasTarget);
			if (hasTarget) {
				tag.putLong(KEY_X1, pos1.getX());
				tag.putLong(KEY_Y1, pos1.getY());
				tag.putLong(KEY_Z1, pos1.getZ());
				tag.putLong(KEY_X2, pos2.getX());
				tag.putLong(KEY_Y2, pos2.getY());
				tag.putLong(KEY_Z2, pos2.getZ());
				tag.putDouble(KEY_DIST, distance);
				tag.putBoolean(KEY_FORWARD, forward);
			}
			tag.putInt(KEY_TYPE, signalType.ordinal());
			tag.putInt(KEY_STATE, signalState.ordinal());
			tag.putString(KEY_MODEL, trackModelId);
			tag.putString(KEY_ASPECT_CONFIG, aspectConfig);
			tag.putBoolean(KEY_DUAL, dual);
			super.writeCompoundTag(tag);
		}

		@Override
		public double getRenderDistance2() {
			return 128.0D;
		}
	}
}
