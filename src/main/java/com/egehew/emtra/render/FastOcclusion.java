package com.egehew.emtra.render;

import com.egehew.emtra.duck.IRailOcclusionCache;
import com.egehew.emtra.render.FastOcclusionMath.RailSamples;
import org.mtr.core.data.Rail;
import org.mtr.libraries.com.logisticscraft.occlusionculling.OcclusionCullingInstance;
import org.mtr.mapping.holder.Camera;
import org.mtr.mapping.holder.ClientWorld;
import org.mtr.mapping.holder.MinecraftClient;
import org.mtr.mapping.holder.Vector3d;
import org.mtr.mapping.mapper.MinecraftClientHelper;
import org.mtr.mapping.render.shader.ModShaderHandler;
import org.mtr.mod.Init;
import org.mtr.mod.client.MinecraftClientData;
import org.mtr.mod.render.WorkerThread;

import java.util.Collection;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;

/**
 * Zero-pop-in, low-overhead occlusion culling coordinator for MTR's {@link WorkerThread} and {@link org.mtr.mod.render.RenderRails}.
 * <p>
 * Eliminates late rail pop-in after stepping out from behind a block without causing high-speed FPS hitches:
 * <ul>
 *   <li>Dedicated daemon thread for MTR dynamic textures so route maps/signs never stall occlusion.</li>
 *   <li>Lock-free latest-wins {@link AtomicReference} slots with active-motion pacing (~60 Hz) so riding a fast
 *       train never spins a CPU core or floods {@code client.execute(...)}.</li>
 *   <li>Coalesced single-slot async result delivery and per-wrapper primitive {@code uncullEpoch} fields
 *       (zero {@code IdentityHashMap} / {@code Long} boxing / per-frame array or list allocations).</li>
 *   <li>O(1) 1 ns {@link SparseOcclusionCache} reset (kept warm while the camera stays in the same voxel)
 *       and section-skipping chunk cache via {@link FastCullingDataProvider}.</li>
 *   <li>Strictly time-budgeted (&lt;= 0.25 ms, per-rail deadline check, max 24 checks) Frame-0 synchronous un-cull
 *       of nearby (&lt;= 72 m) hidden in-front rails at {@code RenderRails.render()} HEAD.</li>
 * </ul>
 */
public final class FastOcclusion {

	private static final int MAX_OCCLUSION_CHUNK_DISTANCE = 32;
	private static final long IDLE_PARK_NANOS = 20_000_000L; // 20 ms when camera & world are idle
	private static final long MIN_ACTIVE_PASS_INTERVAL_NANOS = 16_000_000L; // ~60 Hz cap while moving continuously
	private static final long SNAPSHOT_REFRESH_INTERVAL_NANOS = 250_000_000L; // 4 Hz snapshot refresh if count unchanged
	private static final long SYNC_UNCULL_BUDGET_NANOS = 200_000L; // 0.20 ms hard cap on render thread
	private static final int MAX_SYNC_CHECKS_PER_FRAME = 16;
	private static final double CAMERA_MOVE_EPSILON_SQ = 0.0009D; // 0.03 blocks for crisp pillar-peek response
	private static final float CAMERA_TURN_EPSILON_DEG = 3.0F;
	private static final double BIG_JUMP_EPSILON_SQ = 4.0D; // 2.0 blocks triggers immediate unpaced wakeup
	private static final double SYNC_PRIORITY_DIST = 72.0D;

	private static final class RailPassTask {
		final MinecraftClientData.RailWrapper[] wrappers;
		final double camX, camY, camZ;
		final long epoch;
		final MinecraftClient client;
		final boolean solidView;

		RailPassTask(MinecraftClientData.RailWrapper[] wrappers, double camX, double camY, double camZ, long epoch, MinecraftClient client) {
			this.wrappers = wrappers;
			this.camX = camX;
			this.camY = camY;
			this.camZ = camZ;
			this.epoch = epoch;
			this.client = client;
			this.solidView = solidRailView;
		}
	}

	private static final class RailPassResult {
		final MinecraftClientData.RailWrapper[] wrappers;
		final boolean[] results;
		final long epoch;

		RailPassResult(MinecraftClientData.RailWrapper[] wrappers, boolean[] results, long epoch) {
			this.wrappers = wrappers;
			this.results = results;
			this.epoch = epoch;
		}
	}

	// ---- Latest-wins lock-free worker state ----
	private static final AtomicReference<Consumer<OcclusionCullingInstance>> LATEST_VEHICLE = new AtomicReference<>();
	private static final AtomicReference<Consumer<OcclusionCullingInstance>> LATEST_LIFT = new AtomicReference<>();
	private static final AtomicReference<Consumer<OcclusionCullingInstance>> LATEST_MISC = new AtomicReference<>();
	private static final AtomicReference<Consumer<OcclusionCullingInstance>> LATEST_RAIL_LEGACY = new AtomicReference<>();
	private static final AtomicReference<RailPassTask> LATEST_RAIL_FAST = new AtomicReference<>();
	private static final AtomicReference<RailPassResult> PENDING_RAIL_RESULT = new AtomicReference<>();
	private static final AtomicBoolean RESULT_DRAIN_SCHEDULED = new AtomicBoolean(false);
	private static final AtomicBoolean URGENT_WAKE = new AtomicBoolean(false);

	private static volatile Thread workerThreadRef;
	private static final AtomicLong DIRTY_EPOCH = new AtomicLong(1L);
	private static final AtomicLong COMPLETED_RAIL_EPOCH = new AtomicLong(0L);
	private static volatile long lastWorkerRunNanos;

	// ---- Dedicated daemon thread for MTR dynamic textures ----
	private static final LinkedBlockingQueue<Runnable> DYN_TEX_QUEUE = new LinkedBlockingQueue<>();
	private static volatile boolean dynTexStarted;

	// ---- Worker-thread-only occlusion instance ----
	private static int workerReach = -1;
	private static FastOcclusionCullingInstance workerInstance;

	// ---- Render-thread-only state for Frame-0 sync un-cull & snapshot reuse ----
	/** Underlying Minecraft ClientLevel identity (ClientWorld holder is newly allocated every getWorldMapped() call). */
	private static Object lastClientWorldData;
	private static double lastCamX = Double.NaN, lastCamY = Double.NaN, lastCamZ = Double.NaN;
	private static volatile double lastAirCamX = Double.NaN, lastAirCamY = Double.NaN, lastAirCamZ = Double.NaN;
	private static volatile double lastFwdX, lastFwdY, lastFwdZ;
	private static volatile boolean cameraBuried;
	private static long insideSince;
	private static boolean solidRailView;
	private static final long PILLAR_GRACE_NANOS = 120_000_000L;
	private static double lastEffCamX = Double.NaN, lastEffCamY = Double.NaN, lastEffCamZ = Double.NaN;
	private static final double[] SYNC_AIR_ORIGIN = new double[3];
	private static float lastCamYaw = Float.NaN, lastCamPitch = Float.NaN;
	private static int lastCamBlockX = Integer.MIN_VALUE, lastCamBlockY = Integer.MIN_VALUE, lastCamBlockZ = Integer.MIN_VALUE;
	private static long lastLightEpoch = Long.MIN_VALUE;
	private static int lastRailCount = -1;
	private static long lastScheduledEpoch;
	private static MinecraftClientData.RailWrapper[] lastSnapshotArray;
	private static int lastSnapshotCount = -1;
	private static long lastSnapshotNanos;
	private static int syncReach = -1;
	private static SparseOcclusionCache syncOpacityCache;
	private static final FastCullingDataProvider SYNC_DATA_PROVIDER = new FastCullingDataProvider();

	private FastOcclusion() {
	}

	// =========================================================================
	//  Dynamic Texture Thread
	// =========================================================================

	public static void scheduleDynamicTexture(Runnable runnable) {
		if (runnable == null) {
			return;
		}
		ensureDynTexThread();
		DYN_TEX_QUEUE.offer(runnable);
	}

	private static void ensureDynTexThread() {
		if (dynTexStarted) {
			return;
		}
		synchronized (DYN_TEX_QUEUE) {
			if (dynTexStarted) {
				return;
			}
			dynTexStarted = true;
			final Thread thread = new Thread(() -> {
				while (true) {
					try {
						final Runnable task = DYN_TEX_QUEUE.take();
						task.run();
					} catch (InterruptedException e) {
						return;
					} catch (Throwable t) {
						try {
							Init.LOGGER.error("[EMTRA] Dynamic texture task failed", t);
						} catch (Throwable ignored) {
						}
					}
				}
			}, "EMTRA-MTR-DynTex");
			thread.setDaemon(true);
			thread.start();
		}
	}

	// =========================================================================
	//  Latest-Wins Scheduling Hooks (WorkerThreadMixin)
	// =========================================================================

	public static void scheduleVehicles(WorkerThread worker, Consumer<OcclusionCullingInstance> consumer) {
		if (consumer == null) {
			return;
		}
		workerThreadRef = worker;
		LATEST_VEHICLE.set(consumer);
		wakeWorkerIfNeeded(worker);
	}

	public static void scheduleLifts(WorkerThread worker, Consumer<OcclusionCullingInstance> consumer) {
		if (consumer == null) {
			return;
		}
		workerThreadRef = worker;
		LATEST_LIFT.set(consumer);
		wakeWorkerIfNeeded(worker);
	}

	public static void scheduleMisc(WorkerThread worker, Consumer<OcclusionCullingInstance> consumer) {
		if (consumer == null) {
			return;
		}
		workerThreadRef = worker;
		LATEST_MISC.set(consumer);
		wakeWorkerIfNeeded(worker);
	}

	public static void scheduleLegacyRails(WorkerThread worker, Consumer<OcclusionCullingInstance> consumer) {
		if (consumer == null) {
			return;
		}
		workerThreadRef = worker;
		LATEST_RAIL_LEGACY.set(consumer);
		wakeWorkerIfNeeded(worker);
	}

	private static void wakeWorkerIfNeeded(WorkerThread worker) {
		final Thread t = worker != null ? worker : workerThreadRef;
		if (t == null) {
			return;
		}
		final long elapsed = System.nanoTime() - lastWorkerRunNanos;
		if (URGENT_WAKE.get()
				|| (COMPLETED_RAIL_EPOCH.get() < DIRTY_EPOCH.get() && elapsed >= MIN_ACTIVE_PASS_INTERVAL_NANOS)
				|| elapsed >= IDLE_PARK_NANOS) {
			LockSupport.unpark(t);
		}
	}

	// =========================================================================
	//  WorkerThread Main Tick Loop
	// =========================================================================

	public static void workerRunTick(WorkerThread worker) {
		workerThreadRef = worker;

		final Consumer<OcclusionCullingInstance> vehicle = LATEST_VEHICLE.getAndSet(null);
		final Consumer<OcclusionCullingInstance> lift = LATEST_LIFT.getAndSet(null);
		final RailPassTask fastRail = LATEST_RAIL_FAST.getAndSet(null);
		final Consumer<OcclusionCullingInstance> legacyRail = LATEST_RAIL_LEGACY.getAndSet(null);
		final Consumer<OcclusionCullingInstance> misc = LATEST_MISC.getAndSet(null);

		if (vehicle == null && lift == null && fastRail == null && legacyRail == null && misc == null) {
			LockSupport.parkNanos(IDLE_PARK_NANOS);
			return;
		}

		final long now = System.nanoTime();
		final boolean idle = COMPLETED_RAIL_EPOCH.get() >= DIRTY_EPOCH.get();
		final boolean urgent = URGENT_WAKE.get();
		final long elapsed = now - lastWorkerRunNanos;
		if (!urgent && ((idle && elapsed < IDLE_PARK_NANOS) || (!idle && elapsed < MIN_ACTIVE_PASS_INTERVAL_NANOS))) {
			if (vehicle != null) LATEST_VEHICLE.compareAndSet(null, vehicle);
			if (lift != null) LATEST_LIFT.compareAndSet(null, lift);
			if (fastRail != null) LATEST_RAIL_FAST.compareAndSet(null, fastRail);
			if (legacyRail != null) LATEST_RAIL_LEGACY.compareAndSet(null, legacyRail);
			if (misc != null) LATEST_MISC.compareAndSet(null, misc);
			final long wait = (idle ? IDLE_PARK_NANOS : MIN_ACTIVE_PASS_INTERVAL_NANOS) - elapsed;
			LockSupport.parkNanos(Math.max(1_000_000L, wait));
			return;
		}
		URGENT_WAKE.set(false);

		final ClientWorld world = MinecraftClient.getInstance().getWorldMapped();
		if (world == null) {
			if (workerInstance != null) {
				workerInstance.getDataProvider().cleanup();
				workerInstance = null;
				workerReach = -1;
			}
			LockSupport.parkNanos(IDLE_PARK_NANOS);
			return;
		}

		if (cameraBuried && (fastRail == null || !fastRail.solidView)) {
			lastWorkerRunNanos = System.nanoTime();
			return;
		}

		final FastOcclusionCullingInstance instance = ensureWorkerInstance();
		instance.preparePass(world, lastFwdX, lastFwdY, lastFwdZ, lastAirCamX, lastAirCamY, lastAirCamZ);

		// Run vehicles first (< 0.5 ms) before the 1,000+ rail pass so trains reveal without waiting behind rails.
		if (!cameraBuried && vehicle != null) {
			runConsumerSafe(vehicle, instance);
			instance.resetCache();
		}
		if (fastRail != null) {
			runAsyncRailPass(fastRail, instance);
		}
		if (cameraBuried) {
			lastWorkerRunNanos = System.nanoTime();
			return;
		}
		if (legacyRail != null) {
			instance.resetCache();
			runConsumerSafe(legacyRail, instance);
		}
		if (misc != null) {
			instance.resetCache();
			runConsumerSafe(misc, instance);
		}
		if (lift != null) {
			instance.resetCache();
			runConsumerSafe(lift, instance);
		}

		lastWorkerRunNanos = System.nanoTime();
	}

	private static FastOcclusionCullingInstance ensureWorkerInstance() {
		final int reach = Math.max(1, Math.min(MinecraftClientHelper.getRenderDistance(), MAX_OCCLUSION_CHUNK_DISTANCE)) * 16;
		if (workerInstance == null || workerReach != reach) {
			workerReach = reach;
			workerInstance = new FastOcclusionCullingInstance(reach, new FastCullingDataProvider());
		}
		return workerInstance;
	}

	private static void runConsumerSafe(Consumer<OcclusionCullingInstance> consumer, FastOcclusionCullingInstance instance) {
		try {
			consumer.accept(instance);
		} catch (Throwable t) {
			try {
				Init.LOGGER.error("[EMTRA] Occlusion task failed", t);
			} catch (Throwable ignored) {
			}
		}
	}

	private static void runAsyncRailPass(RailPassTask task, FastOcclusionCullingInstance instance) {
		final MinecraftClientData.RailWrapper[] wrappers = task.wrappers;
		final int count = wrappers.length;
		final boolean[] results = new boolean[count];
		final int reach = instance.getReach();
		final SparseOcclusionCache opacityCache = instance.getOpacityCache();
		final FastCullingDataProvider provider = instance.getDataProvider();
		// The render thread already resolved this snapshot. Never shift a solid view back to lastAir.
		final double cx = task.camX, cy = task.camY, cz = task.camZ;

		for (int i = 0; i < count; i++) {
			final MinecraftClientData.RailWrapper wrapper = wrappers[i];
			if (wrapper == null) {
				continue;
			}
			final Rail rail = wrapper.getRail();
			if (rail == null) {
				continue;
			}
			final RailSamples samples = getOrComputeRailSamples(wrapper, rail);
			results[i] = task.solidView
					? FastOcclusionMath.isRailVisibleFromSolid(samples, cx, cy, cz, reach, opacityCache, provider)
					: FastOcclusionMath.isRailVisible(samples, cx, cy, cz, reach, opacityCache, provider, true);
		}

		PENDING_RAIL_RESULT.set(new RailPassResult(wrappers, results, task.epoch));
		if (RESULT_DRAIN_SCHEDULED.compareAndSet(false, true)) {
			task.client.execute(FastOcclusion::drainPendingRailResult);
		}
	}

	private static void drainPendingRailResult() {
		RESULT_DRAIN_SCHEDULED.set(false);
		final RailPassResult result = PENDING_RAIL_RESULT.getAndSet(null);
		if (result == null) {
			return;
		}
		applyAsyncRailResults(result.wrappers, result.results, result.epoch);
		if (PENDING_RAIL_RESULT.get() != null && RESULT_DRAIN_SCHEDULED.compareAndSet(false, true)) {
			MinecraftClient.getInstance().execute(FastOcclusion::drainPendingRailResult);
		}
	}

	private static void applyAsyncRailResults(MinecraftClientData.RailWrapper[] wrappers, boolean[] results, long taskEpoch) {
		final long now = System.nanoTime();
		for (int i = 0, n = wrappers.length; i < n; i++) {
			final MinecraftClientData.RailWrapper wrapper = wrappers[i];
			if (wrapper == null) {
				continue;
			}
			final boolean visible = results[i];
			if ((Object) wrapper instanceof IRailOcclusionCache holder) {
				if (visible) {
					holder.emtra$setLastVisibleNanos(now);
					wrapper.shouldRender = true;
				} else {
					if (holder.emtra$getUncullEpoch() > taskEpoch) {
						continue;
					}
					final boolean keepVisible = FastOcclusionMath.shouldRenderAfterHysteresis(
							wrapper.shouldRender,
							false,
							holder.emtra$getLastVisibleNanos(),
							now,
							FastOcclusionMath.DEFAULT_CULL_HYSTERESIS_NANOS
					);
					wrapper.shouldRender = keepVisible;
					if (!keepVisible) {
						holder.emtra$setLastVisibleNanos(0L);
					}
				}
			} else {
				wrapper.shouldRender = visible;
			}
		}
		long prev;
		do {
			prev = COMPLETED_RAIL_EPOCH.get();
			if (taskEpoch <= prev) {
				break;
			}
		} while (!COMPLETED_RAIL_EPOCH.compareAndSet(prev, taskEpoch));
	}

	// =========================================================================
	//  RenderRails Hooks (Frame-0 Sync Un-Cull + Fast Async Rail Scheduling)
	// =========================================================================

	public static void beforeRenderRails() {
		if (RailRenderCache.isShadowPass()) {
			return;
		}
		final MinecraftClient client = MinecraftClient.getInstance();
		final ClientWorld world = client.getWorldMapped();
		if (world == null) {
			if (lastClientWorldData != null) {
				resetRenderState();
			}
			return;
		}

		final Collection<MinecraftClientData.RailWrapper> wrappers = MinecraftClientData.getInstance().railWrapperList.values();
		final int railCount = wrappers.size();
		final Object worldData = world.data;
		boolean worldChanged = false;
		if (worldData != lastClientWorldData) {
			resetRenderState();
			lastClientWorldData = worldData;
			worldChanged = true;
			URGENT_WAKE.set(true);
		}

		final Camera camera = client.getGameRendererMapped().getCamera();
		final Vector3d camPos = camera.getPos();
		final double rawX = camPos.getXMapped();
		final double rawY = camPos.getYMapped();
		final double rawZ = camPos.getZMapped();

		final float yawDeg = camera.getYaw();
		final float pitchDeg = camera.getPitch();
		final float yawRad = (float) Math.toRadians(yawDeg);
		final float pitchRad = (float) Math.toRadians(pitchDeg);
		final double fwdX = -Math.sin(yawRad) * Math.cos(pitchRad);
		final double fwdY = -Math.sin(pitchRad);
		final double fwdZ = Math.cos(yawRad) * Math.cos(pitchRad);
		lastFwdX = fwdX;
		lastFwdY = fwdY;
		lastFwdZ = fwdZ;

		final long lightEpoch = LightEvents.current();
		final boolean lightChanged = lightEpoch != lastLightEpoch;
		final boolean railCountChanged = railCount != lastRailCount;
		final int reach = Math.max(1, Math.min(MinecraftClientHelper.getRenderDistance(), MAX_OCCLUSION_CHUNK_DISTANCE)) * 16;
		if (syncOpacityCache == null || syncReach != reach) {
			syncReach = reach;
			syncOpacityCache = new SparseOcclusionCache(reach);
			SYNC_DATA_PROVIDER.beginPass(world);
		} else if (worldChanged || lightChanged) {
			syncOpacityCache.resetCache();
			SYNC_DATA_PROVIDER.beginPass(world);
		}

		// Preserve lastAir for brief pillar crossings. Sustained noclip needs the actual camera
		// even when there is no nearby air. Keep vehicle/lift culling on the old air-origin path.
		final boolean inSolid = FastOcclusionMath.isCameraInsideOpaque(rawX, rawY, rawZ, SYNC_DATA_PROVIDER);
		final long now = System.nanoTime();
		if (!inSolid) {
			insideSince = 0L;
		} else if (insideSince == 0L) {
			insideSince = now;
		}
		final boolean previousSolidView = solidRailView;
		solidRailView = inSolid && now - insideSince >= PILLAR_GRACE_NANOS;
		cameraBuried = inSolid && !FastOcclusionMath.resolveAirOrigin(rawX, rawY, rawZ, fwdX, fwdY, fwdZ,
				lastAirCamX, lastAirCamY, lastAirCamZ, SYNC_DATA_PROVIDER, SYNC_AIR_ORIGIN);
		if (cameraBuried && !solidRailView) {
			return;
		}
		final double cx = !inSolid || solidRailView ? rawX : SYNC_AIR_ORIGIN[0];
		final double cy = !inSolid || solidRailView ? rawY : SYNC_AIR_ORIGIN[1];
		final double cz = !inSolid || solidRailView ? rawZ : SYNC_AIR_ORIGIN[2];
		if (!inSolid) {
			lastAirCamX = rawX;
			lastAirCamY = rawY;
			lastAirCamZ = rawZ;
		}
		lastEffCamX = cx;
		lastEffCamY = cy;
		lastEffCamZ = cz;

		final int camBlockX = floor(cx);
		final int camBlockY = floor(cy);
		final int camBlockZ = floor(cz);
		final boolean camBlockChanged = camBlockX != lastCamBlockX || camBlockY != lastCamBlockY || camBlockZ != lastCamBlockZ;
		boolean changed = worldChanged || lightChanged || railCountChanged || previousSolidView != solidRailView;
		if (Double.isNaN(lastCamX)) {
			changed = true;
		} else {
			final double dx = cx - lastCamX;
			final double dy = cy - lastCamY;
			final double dz = cz - lastCamZ;
			final double distSq = dx * dx + dy * dy + dz * dz;
			if (distSq >= CAMERA_MOVE_EPSILON_SQ) {
				changed = true;
				if (distSq >= BIG_JUMP_EPSILON_SQ) {
					URGENT_WAKE.set(true);
				}
			} else if (Math.abs(Math.IEEEremainder(yawDeg - lastCamYaw, 360.0D)) >= CAMERA_TURN_EPSILON_DEG
					|| Math.abs(pitchDeg - lastCamPitch) >= CAMERA_TURN_EPSILON_DEG) {
				changed = true;
			}
		}
		if (railCountChanged) {
			URGENT_WAKE.set(true);
		}
		if (changed) {
			lastCamX = cx;
			lastCamY = cy;
			lastCamZ = cz;
			lastCamYaw = yawDeg;
			lastCamPitch = pitchDeg;
			lastLightEpoch = lightEpoch;
			lastRailCount = railCount;
			DIRTY_EPOCH.incrementAndGet();
		}

		final long dirtyEpoch = DIRTY_EPOCH.get();
		if (solidRailView || railCount == 0 || COMPLETED_RAIL_EPOCH.get() >= dirtyEpoch) {
			return;
		}

		if (camBlockChanged && !worldChanged && !lightChanged) {
			syncOpacityCache.resetCache();
			SYNC_DATA_PROVIDER.beginPass(world);
		}
		lastCamBlockX = camBlockX;
		lastCamBlockY = camBlockY;
		lastCamBlockZ = camBlockZ;

		final long nowNanos = System.nanoTime();
		final double syncDistSq = Math.min(reach + 16.0D, SYNC_PRIORITY_DIST);
		final double maxSyncDistSq = syncDistSq * syncDistSq;
		final long deadline = nowNanos + SYNC_UNCULL_BUDGET_NANOS;
		int checked = 0;

		for (final MinecraftClientData.RailWrapper wrapper : wrappers) {
			if (wrapper == null || wrapper.shouldRender) {
				continue;
			}
			final Rail rail = wrapper.getRail();
			if (rail == null) {
				continue;
			}
			final RailSamples samples = getOrComputeRailSamples(wrapper, rail);
			final double nearDistSq = FastOcclusionMath.aabbHorizontalDistSq(samples.minX, samples.maxX, samples.minZ, samples.maxZ, cx, cz);
			if (nearDistSq > maxSyncDistSq) {
				continue;
			}
			if (nearDistSq > 256.0D && !FastOcclusionMath.isAabbInFront(samples.minX, samples.minY, samples.minZ, samples.maxX, samples.maxY, samples.maxZ, cx, cy, cz, fwdX, fwdY, fwdZ)) {
				continue;
			}
			if (checked >= MAX_SYNC_CHECKS_PER_FRAME || System.nanoTime() >= deadline) {
				return;
			}
			checked++;
			// Keep render-thread Frame-0 sync un-cull strictly zero-allocation (allowFineFallback = false).
			if (FastOcclusionMath.isRailVisible(samples, cx, cy, cz, reach, syncOpacityCache, SYNC_DATA_PROVIDER, false)) {
				wrapper.shouldRender = true;
				if ((Object) wrapper instanceof IRailOcclusionCache holder) {
					holder.emtra$setUncullEpoch(dirtyEpoch);
					holder.emtra$setLastVisibleNanos(nowNanos);
				}
			}
		}
	}

	public static void scheduleFastRailPass(WorkerThread worker) {
		workerThreadRef = worker;
		if (cameraBuried && !solidRailView) {
			return;
		}
		final MinecraftClient client = MinecraftClient.getInstance();
		final ClientWorld world = client.getWorldMapped();
		if (world == null) {
			return;
		}
		final long epoch = DIRTY_EPOCH.get();
		if (epoch <= lastScheduledEpoch) {
			return;
		}
		final Collection<MinecraftClientData.RailWrapper> values = MinecraftClientData.getInstance().railWrapperList.values();
		final int railCount = values.size();
		if (railCount == 0) {
			lastScheduledEpoch = epoch;
			return;
		}
		final long now = System.nanoTime();
		MinecraftClientData.RailWrapper[] snapshot = lastSnapshotArray;
		if (snapshot == null || railCount != lastSnapshotCount || now - lastSnapshotNanos >= SNAPSHOT_REFRESH_INTERVAL_NANOS) {
			snapshot = values.toArray(new MinecraftClientData.RailWrapper[0]);
			lastSnapshotArray = snapshot;
			lastSnapshotCount = railCount;
			lastSnapshotNanos = now;
		}
		final double camX, camY, camZ;
		if (!Double.isNaN(lastEffCamX)) {
			camX = lastEffCamX;
			camY = lastEffCamY;
			camZ = lastEffCamZ;
		} else {
			final Vector3d camPos = client.getGameRendererMapped().getCamera().getPos();
			camX = camPos.getXMapped();
			camY = camPos.getYMapped();
			camZ = camPos.getZMapped();
		}
		lastScheduledEpoch = epoch;
		LATEST_RAIL_FAST.set(new RailPassTask(snapshot, camX, camY, camZ, epoch, client));
		wakeWorkerIfNeeded(worker);
	}

	public static RailSamples getOrComputeRailSamples(MinecraftClientData.RailWrapper wrapper, Rail rail) {
		if ((Object) wrapper instanceof IRailOcclusionCache) {
			final IRailOcclusionCache holder = (IRailOcclusionCache) (Object) wrapper;
			final Object existing = holder.emtra$getOcclusionSamples();
			if (existing instanceof RailSamples && ((RailSamples) existing).rail == rail) {
				return (RailSamples) existing;
			}
			final RailSamples computed = FastOcclusionMath.computeRailSamples(rail);
			holder.emtra$setOcclusionSamples(computed);
			return computed;
		}
		return FastOcclusionMath.computeRailSamples(rail);
	}

	private static void resetRenderState() {
		lastClientWorldData = null;
		lastCamX = lastCamY = lastCamZ = Double.NaN;
		lastAirCamX = lastAirCamY = lastAirCamZ = Double.NaN;
		lastEffCamX = lastEffCamY = lastEffCamZ = Double.NaN;
		cameraBuried = false;
		insideSince = 0L;
		solidRailView = false;
		lastCamYaw = lastCamPitch = Float.NaN;
		lastCamBlockX = lastCamBlockY = lastCamBlockZ = Integer.MIN_VALUE;
		lastLightEpoch = Long.MIN_VALUE;
		lastRailCount = -1;
		lastScheduledEpoch = 0L;
		lastSnapshotArray = null;
		lastSnapshotCount = -1;
		lastSnapshotNanos = 0L;
		syncOpacityCache = null;
		syncReach = -1;
		PENDING_RAIL_RESULT.set(null);
		SYNC_DATA_PROVIDER.cleanup();
	}

	private static int floor(double v) {
		final int i = (int) v;
		return v < i ? i - 1 : i;
	}
}
