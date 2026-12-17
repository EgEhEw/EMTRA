package com.egehew.emtra.signal.mc;

import com.egehew.emtra.EmtraMod;
import com.egehew.emtra.signal.EmtraSignalNetwork;
import com.egehew.emtra.signal.EmtraSignals;
import com.egehew.emtra.signal.SignalConfig;
import org.mtr.mapping.holder.Block;
import org.mtr.mapping.holder.Identifier;
import org.mtr.mapping.holder.Item;
import org.mtr.mapping.holder.ItemConvertible;
import org.mtr.mapping.holder.ItemStack;
import org.mtr.mapping.mapper.BlockHelper;
import org.mtr.mapping.mapper.ItemExtension;
import org.mtr.mapping.registry.BlockEntityTypeRegistryObject;
import org.mtr.mapping.registry.BlockRegistryObject;
import org.mtr.mapping.registry.CreativeModeTabHolder;
import org.mtr.mapping.registry.ItemRegistryObject;
import org.mtr.mapping.registry.Registry;
import org.mtr.mod.Init;

import java.util.function.Supplier;

/**
 * Cross-loader (Fabric & Forge, MC 1.20.1 & 1.20.4) registration of EMTRA's Signal Box,
 * Signal Linker, packets, commands, and sync hooks via MTR's mapping Registry.
 */
public final class EmtraRegistry {

	public static final Registry REGISTRY = new Registry();

	public static CreativeModeTabHolder SIGNALS_TAB;
	public static ItemRegistryObject TAB_ICON;
	public static BlockRegistryObject SIGNAL_BOX;
	public static BlockEntityTypeRegistryObject<BlockSignalBox.BlockEntity> SIGNAL_BOX_ENTITY;
	public static ItemRegistryObject SIGNAL_LINKER;

	private static boolean initialized = false;

	private EmtraRegistry() {
	}

	@SuppressWarnings("unchecked")
	public static void init() {
		if (initialized) {
			return;
		}
		initialized = true;

		TAB_ICON = REGISTRY.registerItem(
				new Identifier(EmtraMod.MOD_ID, "tab_icon"),
				settings -> new Item(new ItemExtension(settings.maxCount(1)))
		);

		SIGNALS_TAB = REGISTRY.createCreativeModeTabHolder(
				new Identifier(EmtraMod.MOD_ID, "signals"),
				() -> new ItemStack(ItemConvertible.cast(TAB_ICON.get()))
		);

		SIGNAL_BOX = REGISTRY.registerBlockWithBlockItem(
				new Identifier(EmtraMod.MOD_ID, "signal_box"),
				() -> new Block(new BlockSignalBox(BlockHelper.createBlockSettings(true, true).strength(2.5F))),
				ItemSignalBox::new,
				SIGNALS_TAB
		);

		SIGNAL_BOX_ENTITY = REGISTRY.registerBlockEntityType(
				new Identifier(EmtraMod.MOD_ID, "signal_box"),
				BlockSignalBox.BlockEntity::new,
				new Supplier[]{SIGNAL_BOX::get}
		);

		SIGNAL_LINKER = REGISTRY.registerItem(
				new Identifier(EmtraMod.MOD_ID, "signal_linker"),
				settings -> new Item(new ItemSignalLinker(settings.maxCount(1))),
				SIGNALS_TAB
		);

		REGISTRY.setupPackets(new Identifier(EmtraMod.MOD_ID, "packet"));
		REGISTRY.registerPacket(PacketSelectSignalTrack.class, PacketSelectSignalTrack::new);
		REGISTRY.registerPacket(PacketSyncSignals.class, PacketSyncSignals::new);
		REGISTRY.registerPacket(PacketToggleSignals.class, PacketToggleSignals::new);
		REGISTRY.registerPacket(PacketOpenSignalBoxScreen.class, PacketOpenSignalBoxScreen::new);
		REGISTRY.registerPacket(PacketUpdateSignalBox.class, PacketUpdateSignalBox::new);
		REGISTRY.registerPacket(PacketSignalConflictPrompt.class, PacketSignalConflictPrompt::new);
		REGISTRY.registerPacket(PacketResolveSignalConflict.class, PacketResolveSignalConflict::new);

		REGISTRY.registerCommand("emtra", root -> {
			root.then("signals", signals -> {
				signals.then("on", on -> {
					on.permissionLevel(2);
					on.executes(ctx -> {
						SignalConfig.setCreateSignalsEnabled(true);
						EmtraSignalServerSync.markAllDirty();
						ctx.sendSuccess("command.emtra.signals.enabled", true);
						return 1;
					});
				});
				signals.then("off", off -> {
					off.permissionLevel(2);
					off.executes(ctx -> {
						SignalConfig.setCreateSignalsEnabled(false);
						EmtraSignalServerSync.markAllDirty();
						ctx.sendSuccess("command.emtra.signals.disabled", true);
						return 1;
					});
				});
				signals.then("status", status -> status.executes(ctx -> {
					final boolean enabled = SignalConfig.isCreateSignalsEnabled();
					final String dim = Init.getWorldId(ctx.getWorld());
					final EmtraSignalNetwork network = EmtraSignals.getNetwork(dim);
					final int boundaries = network == null ? 0 : network.getBoundaryCount();
					final int groups = network == null ? 0 : network.getGroupCount();
					final int reservations = network == null ? 0 : network.getActiveReservationCount();
					ctx.sendSuccess(
							enabled ? "command.emtra.signals.status_on" : "command.emtra.signals.status_off",
							false,
							boundaries, groups, reservations
					);
					return 1;
				}));
			});
		});

		EmtraSignals.setModeChangeListener(EmtraSignalServerSync::markAllDirty);

		REGISTRY.eventRegistry.registerEndWorldTick(EmtraSignalServerSync::tickWorld);
		REGISTRY.eventRegistry.registerPlayerJoin((server, player) -> EmtraSignalServerSync.onPlayerJoin(player));
		REGISTRY.eventRegistry.registerPlayerDisconnect((server, player) -> EmtraSignalServerSync.onPlayerDisconnect(player));
		REGISTRY.eventRegistry.registerServerStopping(server -> EmtraSignalServerSync.clear());

		REGISTRY.init();
		EmtraMod.LOGGER.info("EMTRA signalling content registered (createStyleSignals={})", SignalConfig.isCreateSignalsEnabled());
	}
}
