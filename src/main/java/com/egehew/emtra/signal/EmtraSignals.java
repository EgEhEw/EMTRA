package com.egehew.emtra.signal;

import com.egehew.emtra.EmtraMod;
import org.mtr.core.data.Data;
import org.mtr.core.data.PathData;
import org.mtr.core.data.Rail;
import org.mtr.core.simulation.Simulator;

import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Coordinates per-dimension {@link EmtraSignalNetwork} instances and per-world signal protection mode
 * for MTR's {@link Simulator}s. Pure MTR-core class (zero Minecraft imports) so it can be exercised headlessly.
 */
public final class EmtraSignals {

	/** Per-save signalling decision stored in {@code <world>/mtr/emtra_signal_world_mode.properties}. */
	public enum WorldSignalMode {
		UNDECIDED,
		EMTRA,
		MTR
	}

	private static final String WORLD_MODE_FILE = "emtra_signal_world_mode.properties";
	private static final String KEY_WORLD_MODE = "worldSignalMode";

	private static final Map<String, Simulator> SIMULATORS_BY_DIMENSION = new ConcurrentHashMap<>();
	private static final Map<Data, EmtraSignalNetwork> NETWORKS_BY_DATA = new ConcurrentHashMap<>();
	private static final Map<String, Integer> MTR_SIGNALED_RAILS_BY_DIM = new ConcurrentHashMap<>();

	@Nullable
	private static volatile Path worldRootPath;
	private static volatile WorldSignalMode worldSignalMode = WorldSignalMode.UNDECIDED;
	@Nullable
	private static volatile Runnable modeChangeListener;

	private EmtraSignals() {
	}

	public static boolean hasActiveSimulators() {
		return !SIMULATORS_BY_DIMENSION.isEmpty();
	}

	public static void setModeChangeListener(@Nullable Runnable listener) {
		modeChangeListener = listener;
	}

	public static void onSimulatorCreated(Simulator simulator, Path dimensionSaveDir) {
		final Path parent = dimensionSaveDir.toAbsolutePath().getParent();
		onSimulatorCreated(simulator, parent != null ? parent : dimensionSaveDir, dimensionSaveDir);
	}

	/**
	 * Initializes EMTRA signalling and singleplayer saved-clock alignment for {@code simulator}.
	 *
	 * @return target {@code currentMillis} to apply to {@code simulator} when a secondary empty dimension
	 *         loaded at {@code 0L} while the world clock is aligned, or {@code 0L} when no override is needed
	 */
	public static long onSimulatorCreated(Simulator simulator, Path rootPath, Path dimensionSaveDir) {
		final Path normalizedRoot = rootPath.toAbsolutePath().normalize();
		final Path prevRoot = worldRootPath;
		if (prevRoot == null || !prevRoot.equals(normalizedRoot)) {
			EmtraPauseState.reset();
			worldRootPath = normalizedRoot;
			MTR_SIGNALED_RAILS_BY_DIM.clear();
			worldSignalMode = loadWorldMode(normalizedRoot.resolve(WORLD_MODE_FILE));
		}

		// In singleplayer (client environment), resume MTR's virtual clock at the exact saved timestamp so reopening
		// a world after minutes or hours never triggers MTR's >1h clearVehicles() wipe or 1000ms catch-up bursts.
		long overrideMillis = 0L;
		if (EmtraPauseState.isClientEnvironment()) {
			final long savedMillis = simulator.getCurrentMillis();
			if (savedMillis > 0L) {
				final long absorbedGap = EmtraPauseState.alignToSavedMillis(savedMillis, System.currentTimeMillis());
				if (absorbedGap != Long.MIN_VALUE && Math.abs(absorbedGap) >= 2_000L) {
					EmtraMod.LOGGER.info(
							"Resuming saved MTR simulation clock for {} (skipped {}s offline catch-up to preserve exact vehicle positions)",
							simulator.dimension, absorbedGap / 1000L
					);
				}
			} else if (EmtraPauseState.isClockAlignedForWorld()) {
				overrideMillis = EmtraPauseState.getEffectiveNowMillis();
			}
		}

		final EmtraSignalNetwork network = new EmtraSignalNetwork(dimensionSaveDir.resolve("emtra_signals.json"));
		network.load();
		SIMULATORS_BY_DIMENSION.put(simulator.dimension, simulator);
		NETWORKS_BY_DATA.put(simulator, network);
		scanMtrSignaledRails(simulator);
		return overrideMillis;
	}

	public static void onSimulatorStopped(Simulator simulator) {
		final EmtraSignalNetwork network = NETWORKS_BY_DATA.remove(simulator);
		SIMULATORS_BY_DIMENSION.remove(simulator.dimension, simulator);
		MTR_SIGNALED_RAILS_BY_DIM.remove(simulator.dimension);
		if (network != null) {
			network.saveIfDirty(true);
		}
		if (SIMULATORS_BY_DIMENSION.isEmpty()) {
			EmtraPauseState.reset();
			worldRootPath = null;
			worldSignalMode = WorldSignalMode.UNDECIDED;
			MTR_SIGNALED_RAILS_BY_DIM.clear();
		}
	}

	public static void resetWorldState() {
		EmtraPauseState.reset();
		for (final EmtraSignalNetwork network : NETWORKS_BY_DATA.values()) {
			network.saveIfDirty(true);
		}
		SIMULATORS_BY_DIMENSION.clear();
		NETWORKS_BY_DATA.clear();
		MTR_SIGNALED_RAILS_BY_DIM.clear();
		worldRootPath = null;
		worldSignalMode = WorldSignalMode.UNDECIDED;
	}

	public static void onSimulatorSave(Simulator simulator, boolean useReducedHash) {
		final EmtraSignalNetwork network = NETWORKS_BY_DATA.get(simulator);
		if (network != null) {
			network.saveIfDirty(!useReducedHash);
		}
	}

	public static void onSimulatorSave(Simulator simulator) {
		onSimulatorSave(simulator, true);
	}

	public static void onDataSync(Data data) {
		final EmtraSignalNetwork network = NETWORKS_BY_DATA.get(data);
		if (network != null) {
			network.markRailGraphDirty();
		}
		if (data instanceof Simulator) {
			scanMtrSignaledRails((Simulator) data);
		}
	}

	private static void scanMtrSignaledRails(Simulator simulator) {
		int count = 0;
		for (final Rail rail : simulator.rails) {
			if (rail != null && !rail.getSignalColors().isEmpty()) {
				count++;
			}
		}
		MTR_SIGNALED_RAILS_BY_DIM.put(simulator.dimension, count);
	}

	/** Total number of rails across ALL dimensions/networks in this save using vanilla MTR signal colors. */
	public static int getTotalMtrSignaledRailCount() {
		int total = 0;
		for (final Integer count : MTR_SIGNALED_RAILS_BY_DIM.values()) {
			if (count != null) {
				total += count;
			}
		}
		return total;
	}

	public static int getTotalEmtraBoundaryCount() {
		int total = 0;
		for (final EmtraSignalNetwork network : NETWORKS_BY_DATA.values()) {
			total += network.getBoundaryCount();
		}
		return total;
	}

	public static boolean hasActiveWorld() {
		return !SIMULATORS_BY_DIMENSION.isEmpty() || worldRootPath != null;
	}

	public static WorldSignalMode getWorldSignalMode() {
		return worldSignalMode;
	}

	/**
	 * True when vanilla MTR signals exist anywhere in this save and the player has not yet decided
	 * whether this save should use EMTRA signals or vanilla MTR signals.
	 */
	public static boolean needsConflictPrompt() {
		return worldSignalMode == WorldSignalMode.UNDECIDED && getTotalMtrSignaledRailCount() > 0;
	}

	/**
	 * Computes the effective signalling mode for the active save:
	 * <ul>
	 *   <li>{@link WorldSignalMode#EMTRA}: EMTRA Create-style signals active.</li>
	 *   <li>{@link WorldSignalMode#MTR}: Vanilla MTR signals active.</li>
	 *   <li>{@link WorldSignalMode#UNDECIDED}: If vanilla MTR signals are detected anywhere in this save,
	 *       safely keeps vanilla MTR signalling active until the player confirms via the popup;
	 *       otherwise uses {@code globalDefault}.</li>
	 * </ul>
	 */
	public static boolean isEffectiveCreateSignalsEnabled(boolean globalDefault) {
		final WorldSignalMode mode = worldSignalMode;
		if (mode == WorldSignalMode.EMTRA) {
			return true;
		}
		if (mode == WorldSignalMode.MTR) {
			return false;
		}
		if (getTotalMtrSignaledRailCount() > 0) {
			return false;
		}
		return globalDefault;
	}

	/** Persists the player's per-world signal choice (EMTRA vs vanilla MTR) and switches live. */
	public static void setWorldSignalMode(WorldSignalMode mode) {
		final WorldSignalMode safeMode = mode == null ? WorldSignalMode.UNDECIDED : mode;
		final boolean prevEffective = SignalConfig.isCreateSignalsEnabled();
		worldSignalMode = safeMode;
		final Path root = worldRootPath;
		if (root != null) {
			saveWorldMode(root.resolve(WORLD_MODE_FILE), safeMode);
		}
		final boolean nextEffective = SignalConfig.isCreateSignalsEnabled();
		if (prevEffective != nextEffective) {
			onModeChanged(nextEffective);
		} else {
			final Runnable listener = modeChangeListener;
			if (listener != null) {
				listener.run();
			}
		}
	}

	private static WorldSignalMode loadWorldMode(Path file) {
		if (Files.notExists(file)) {
			return WorldSignalMode.UNDECIDED;
		}
		try {
			final Properties props = new Properties();
			try (java.io.Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
				props.load(reader);
			}
			final String raw = props.getProperty(KEY_WORLD_MODE, "").trim();
			if ("EMTRA".equalsIgnoreCase(raw)) {
				return WorldSignalMode.EMTRA;
			}
			if ("MTR".equalsIgnoreCase(raw)) {
				return WorldSignalMode.MTR;
			}
		} catch (Exception exception) {
			EmtraMod.LOGGER.warn("Could not read EMTRA world signal mode from {}", file, exception);
		}
		return WorldSignalMode.UNDECIDED;
	}

	private static void saveWorldMode(Path file, WorldSignalMode mode) {
		try {
			final Path parent = file.toAbsolutePath().getParent();
			if (parent != null) {
				Files.createDirectories(parent);
			}
			if (mode == WorldSignalMode.UNDECIDED) {
				Files.deleteIfExists(file);
				return;
			}
			final String content = "# EMTRA per-world signal mode decision (EMTRA or MTR)\n"
					+ KEY_WORLD_MODE + "=" + mode.name() + "\n";
			final Path temp = Files.createTempFile(parent, "emtra-world-mode-", ".tmp");
			try {
				Files.writeString(temp, content, StandardCharsets.UTF_8);
				try {
					Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
				} catch (AtomicMoveNotSupportedException ignored) {
					Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
				}
			} finally {
				Files.deleteIfExists(temp);
			}
		} catch (IOException exception) {
			EmtraMod.LOGGER.warn("Could not save EMTRA world signal mode to {}", file, exception);
		}
	}

	@Nullable
	public static Simulator getSimulator(String dimension) {
		return SIMULATORS_BY_DIMENSION.get(dimension);
	}

	@Nullable
	public static EmtraSignalNetwork getNetwork(Data data) {
		return NETWORKS_BY_DATA.get(data);
	}

	@Nullable
	public static EmtraSignalNetwork getNetwork(String dimension) {
		final Simulator simulator = SIMULATORS_BY_DIMENSION.get(dimension);
		return simulator == null ? null : NETWORKS_BY_DATA.get(simulator);
	}

	public static void runOnSimulator(String dimension, Consumer<EmtraSignalNetwork> action) {
		final Simulator simulator = SIMULATORS_BY_DIMENSION.get(dimension);
		if (simulator == null) {
			return;
		}
		final EmtraSignalNetwork network = NETWORKS_BY_DATA.get(simulator);
		if (network == null) {
			return;
		}
		simulator.run(() -> action.accept(network));
	}

	public static void clearVehicleReservations(Data data, long vehicleId) {
		final EmtraSignalNetwork network = NETWORKS_BY_DATA.get(data);
		if (network != null) {
			network.clearVehicleReservations(vehicleId);
		}
	}

	/**
	 * True when Create-style signalling is active and any signal block covering {@code path[startIdx..endIdx]}
	 * is currently physically occupied or reserved by another vehicle.
	 */
	public static boolean isPathRangeBlocked(Data data, List<PathData> path, int startIdx, int endIdx, long vehicleId) {
		if (!SignalConfig.isCreateSignalsEnabled()) {
			return false;
		}
		final EmtraSignalNetwork network = NETWORKS_BY_DATA.get(data);
		if (network == null || !network.hasAnySignals()) {
			return false;
		}
		return network.isPathRangeBlocked(path, startIdx, endIdx, vehicleId);
	}

	/**
	 * Create-style signal cost for candidate alternate-platform branch {@code path[startIdx..endIdx]}
	 * ({@code 0} = clear/green, {@code 500} = yellow, {@code 2000} = occupied/reserved/red/forced-red).
	 */
	public static int evaluateBranchSignalPenalty(Data data, List<PathData> path, int startIdx, int endIdx, long vehicleId) {
		if (!SignalConfig.isCreateSignalsEnabled()) {
			return EmtraSignalNetwork.BRANCH_PENALTY_CLEAR;
		}
		final EmtraSignalNetwork network = NETWORKS_BY_DATA.get(data);
		if (network == null || !network.hasAnySignals()) {
			return EmtraSignalNetwork.BRANCH_PENALTY_CLEAR;
		}
		return network.evaluateBranchSignalPenalty(path, startIdx, endIdx, vehicleId);
	}

	public static void onModeChanged(boolean enabled) {
		for (final Map.Entry<String, Simulator> entry : SIMULATORS_BY_DIMENSION.entrySet()) {
			final Simulator simulator = entry.getValue();
			final EmtraSignalNetwork network = NETWORKS_BY_DATA.get(simulator);
			if (network != null) {
				simulator.run(() -> {
					network.clearAllReservations();
					if (enabled) {
						network.markRailGraphDirty();
					}
				});
			}
		}
		final Runnable listener = modeChangeListener;
		if (listener != null) {
			listener.run();
		}
	}
}
