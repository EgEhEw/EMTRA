package com.egehew.emtra.signal.mc;

import com.egehew.emtra.signal.EmtraSignalNetwork;
import com.egehew.emtra.signal.EmtraSignals;
import com.egehew.emtra.signal.SignalConfig;
import com.egehew.emtra.signal.SignalSnapshot;
import org.mtr.mapping.holder.BlockPos;
import org.mtr.mapping.holder.MinecraftServer;
import org.mtr.mapping.holder.PlayerEntity;
import org.mtr.mapping.holder.ServerPlayerEntity;
import org.mtr.mapping.holder.ServerWorld;
import org.mtr.mapping.holder.World;
import org.mtr.mapping.mapper.MinecraftServerHelper;
import org.mtr.mod.Init;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks per-player synced revisions, broadcasts {@link PacketSyncSignals} deltas,
 * dispatches the vanilla-MTR signal conflict protection popup, and prunes ghost Signal Boxes
 * left behind by direct chunk editors (Axiom, WorldEdit, /setblock, etc.).
 */
public final class EmtraSignalServerSync {

	private static final Map<UUID, PlayerSyncState> PLAYER_STATES = new ConcurrentHashMap<>();
	private static final Map<UUID, Integer> PLAYER_JOIN_TICKS = new ConcurrentHashMap<>();
	private static final Set<UUID> PROMPTED_PLAYERS = ConcurrentHashMap.newKeySet();
	private static final int PROMPT_DELAY_TICKS = 18;
	private static int tickCounter = 0;

	private EmtraSignalServerSync() {
	}

	public static boolean canPlayerChangeSignalMode(MinecraftServer server, ServerPlayerEntity player) {
		return player.hasPermissionLevel(2) || server.isHost(PlayerEntity.cast(player).getGameProfile());
	}

	public static void onPlayerJoin(ServerPlayerEntity player) {
		final UUID id = player.getUuid();
		PLAYER_STATES.remove(id);
		PROMPTED_PLAYERS.remove(id);
		PLAYER_JOIN_TICKS.put(id, tickCounter);
	}

	public static void onPlayerDisconnect(ServerPlayerEntity player) {
		final UUID id = player.getUuid();
		PLAYER_STATES.remove(id);
		PROMPTED_PLAYERS.remove(id);
		PLAYER_JOIN_TICKS.remove(id);
	}

	public static void markAllDirty() {
		PLAYER_STATES.clear();
	}

	public static void clear() {
		PLAYER_STATES.clear();
		PLAYER_JOIN_TICKS.clear();
		PROMPTED_PLAYERS.clear();
		tickCounter = 0;
		EmtraSignals.resetWorldState();
	}

	public static void tickWorld(ServerWorld serverWorld) {
		tickCounter++;
		// Throttle state delta packets to 10 Hz (every 2 server ticks); topology & mode flips go immediately!
		final boolean allowStateDelta = (tickCounter & 1) == 0;
		final World world = World.cast(serverWorld);
		final String dimension = Init.getWorldId(world);
		final EmtraSignalNetwork network = EmtraSignals.getNetwork(dimension);
		final SignalSnapshot snapshot = network != null ? network.getSnapshot() : SignalSnapshot.EMPTY;
		final boolean enabled = SignalConfig.isCreateSignalsEnabled();

		// Every 20 ticks (~1s), prune ghost Signal Boxes in loaded chunks removed by Axiom / WorldEdit / /fill.
		if (network != null && (tickCounter % 20 == 0) && !snapshot.boxStates.isEmpty()) {
			pruneGhostBoxes(world, dimension, snapshot);
		}

		final boolean needsPrompt = EmtraSignals.needsConflictPrompt();
		final int mtrSignaledRails = needsPrompt ? EmtraSignals.getTotalMtrSignaledRailCount() : 0;
		final int emtraBoundaries = needsPrompt ? EmtraSignals.getTotalEmtraBoundaryCount() : 0;

		MinecraftServerHelper.iteratePlayers(serverWorld, player -> {
			final UUID playerId = player.getUuid();
			PlayerSyncState state = PLAYER_STATES.get(playerId);
			final boolean needsFull = state == null
					|| !dimension.equals(state.dimension)
					|| state.enabled != enabled
					|| state.topologyRevision != snapshot.topologyRevision;

			if (needsFull) {
				EmtraRegistry.REGISTRY.sendPacketToClient(player, new PacketSyncSignals(enabled, true, snapshot));
				PLAYER_STATES.put(playerId, new PlayerSyncState(dimension, enabled, snapshot.topologyRevision, snapshot.stateRevision));
			} else if (allowStateDelta && enabled && state.stateRevision != snapshot.stateRevision) {
				EmtraRegistry.REGISTRY.sendPacketToClient(player, new PacketSyncSignals(true, false, snapshot));
				state.stateRevision = snapshot.stateRevision;
			}

			if (needsPrompt && !PROMPTED_PLAYERS.contains(playerId)) {
				final Integer joinTick = PLAYER_JOIN_TICKS.get(playerId);
				final int waited = joinTick == null ? PROMPT_DELAY_TICKS : (tickCounter - joinTick);
				if (waited >= PROMPT_DELAY_TICKS) {
					final MinecraftServer server = player.getServerMapped();
					if (server != null && canPlayerChangeSignalMode(server, player)) {
						PROMPTED_PLAYERS.add(playerId);
						EmtraRegistry.REGISTRY.sendPacketToClient(
								player,
								new PacketSignalConflictPrompt(mtrSignaledRails, emtraBoundaries)
						);
					}
				}
			}
		});
	}

	/**
	 * Removes Signal Box registrations whose block in a currently loaded chunk is no longer a {@link BlockSignalBox}.
	 * Protects cleanly against bulk chunk-editing tools like Axiom Undo/Bulldozer or WorldEdit that bypass {@code onStateReplaced}.
	 */
	private static void pruneGhostBoxes(World world, String dimension, SignalSnapshot snapshot) {
		List<Long> ghosts = null;
		for (final Long boxPosLong : snapshot.boxStates.keySet()) {
			final BlockPos pos = BlockPos.fromLong(boxPosLong);
			if (!world.isRegionLoaded(pos, pos)) {
				continue;
			}
			if (!(world.getBlockState(pos).getBlock().data instanceof BlockSignalBox)) {
				if (ghosts == null) {
					ghosts = new ArrayList<>();
				}
				ghosts.add(boxPosLong);
			}
		}
		if (ghosts != null && !ghosts.isEmpty()) {
			final List<Long> toRemove = ghosts;
			EmtraSignals.runOnSimulator(dimension, net -> {
				for (final Long posLong : toRemove) {
					net.removeSignalBox(posLong);
				}
			});
		}
	}

	private static final class PlayerSyncState {
		final String dimension;
		final boolean enabled;
		final long topologyRevision;
		long stateRevision;

		PlayerSyncState(String dimension, boolean enabled, long topologyRevision, long stateRevision) {
			this.dimension = dimension;
			this.enabled = enabled;
			this.topologyRevision = topologyRevision;
			this.stateRevision = stateRevision;
		}
	}
}
