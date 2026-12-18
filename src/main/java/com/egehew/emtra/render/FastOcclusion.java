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
import org.mtr.mapping.mapper.OptimizedRenderer;
import org.mtr.mod.Init;
import org.mtr.mod.client.MinecraftClientData;
import org.mtr.mod.render.WorkerThread;

import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;

/**
 * Zero-pop-in, high-throughput occlusion culling coordinator for MTR's {@link WorkerThread} and {@link org.mtr.mod.render.RenderRails}.
 * <p>
 * Eliminates late rail pop-in after stepping out from behind a block:
 * <ul>
 *   <li>Dedicated daemon thread for MTR dynamic textures so route maps/signs never stall occlusion.</li>
 *   <li>Lock-free latest-wins {@link AtomicReference} slots (no stale FIFO(2) drop-newest backlog) and instant
 *       {@link LockSupport#unpark} wakeup when camera or world changes.</li>
 *   <li>O(1) 1 ns {@link SparseOcclusionCache} reset before every queue slot and a 256-slot chunk cache.</li>
 *   <li>1D curve-sampled DDA via {@link FastOcclusionMath} for MTR rails instead of Logisticscraft's O(W*H*D) 3D AABB scan.</li>
 *   <li>Strictly time-budgeted (&lt;= 0.5 ms) Frame-0 synchronous un-cull of hidden in-front rails at {@code RenderRails.render()} HEAD,
 *       with epoch protection so older in-flight async passes cannot blink freshly revealed rails back off.</li>
 * </ul>
 */
public final class FastOcclusion {

	private static final int MAX_OCCLUSION_CHUNK_DISTANCE = 32;
	private static final long IDLE_PARK_NANOS = 20_000_000L; // 20 ms when camera & world are idle
	private static final long SYNC_UNCULL_BUDGET_NANOS = 500_000L; // 0.5 ms hard cap on render thread
	private static final double CAMERA_MOVE_EPSILON_SQ = 0.0004D; // 0.02 blocks
	private static final double NEAR_PRIORITY_DIST = 96.0D;

	private static final class RailPassTask {
		final MinecraftClientData.RailWrapper[] wrappers;
		final double camX, camY, camZ;
		final long epoch;
		final MinecraftClient client;

		RailPassTask(MinecraftClientData.RailWrapper[] wrappers, double camX, double camY, double camZ, long epoch, MinecraftClient client) {
			this.wrappers = wrappers;
			this.camX = camX;
			this.camY = camY;
			this.camZ = camZ;
			this.epoch = epoch;
			this.client = client;
		}
	}

	// ---- Latest-wins lock-free worker state ----
	private static final AtomicReference<Consumer<OcclusionCullingInstance>> LATEST_VEHICLE = new AtomicReference<>();
	private static final AtomicReference<Consumer<OcclusionCullingInstance>> LATEST_LIFT = new AtomicReference<>();
	private static final AtomicReference<Consumer<OcclusionCullingInstance>> LATEST_MISC = new AtomicReference<>();
	private static final AtomicReference<Consumer<OcclusionCullingInstance>> LATEST_RAIL_LEGACY = new AtomicReference<>();
	private static final AtomicReference<RailPassTask> LATEST_RAIL_FAST = new AtomicReference<>();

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

	// ---- Render-thread-only state for Frame-0 sync un-cull & stale-epoch protection ----
	private static ClientWorld lastClientWorld;
	private static double lastCamX = Double.NaN, lastCamY = Double.NaN, lastCamZ = Double.NaN;
	private static long lastLightEpoch = Long.MIN_VALUE;
	private static int lastRailCount = -1;
	private static int syncReach = -1;
	private static SparseOcclusionCache syncOpacityCache;
	private static final FastCullingDataProvider SYNC_DATA_PROVIDER = new FastCullingDataProvider();
	private static final IdentityHashMap<MinecraftClientData.RailWrapper, Long> RECENTLY_UNCULLED = new IdentityHashMap<>();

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
		if (COMPLETED_RAIL_EPOCH.get() < DIRTY_EPOCH.get()
				|| System.nanoTime() - lastWorkerRunNanos >= IDLE_PARK_NANOS) {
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
		if (COMPLETED_RAIL_EPOCH.get() >= DIRTY_EPOCH.get() && now - lastWorkerRunNanos < IDLE_PARK_NANOS) {
			if (vehicle != null) LATEST_VEHICLE.compareAndSet(null, vehicle);
			if (lift != null) LATEST_LIFT.compareAndSet(null, lift);
			if (fastRail != null) LATEST_RAIL_FAST.compareAndSet(null, fastRail);
			if (legacyRail != null) LATEST_RAIL_LEGACY.compareAndSet(null, legacyRail);
			if (misc != null) LATEST_MISC.compareAndSet(null, misc);
			LockSupport.parkNanos(Math.max(1_000_000L, IDLE_PARK_NANOS - (now - lastWorkerRunNanos)));
			return;
		}

		final ClientWorld world = MinecraftClient.getInstance().getWorldMapped();
		if (world == null) {
			if (workerInstance != null) {
				workerInstance.getDataProvider().cleanup();
			}
			LockSupport.parkNanos(IDLE_PARK_NANOS);
			return;
		}

		final FastOcclusionCullingInstance instance = ensureWorkerInstance();
		instance.preparePass(world);

		if (fastRail != null) {
			runAsyncRailPass(fastRail, instance);
		}
		if (legacyRail != null) {
			instance.resetCache();
			runConsumerSafe(legacyRail, instance);
		}
		if (misc != null) {
			instance.resetCache();
			runConsumerSafe(misc, instance);
		}
		if (vehicle != null) {
			instance.resetCache();
			runConsumerSafe(vehicle, instance);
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
			results[i] = FastOcclusionMath.isRailVisible(getOrComputeRailSamples(wrapper, rail), cx, cy, cz, reach, opacityCache, provider);
		}

		final long taskEpoch = task.epoch;
		task.client.execute(() -> applyAsyncRailResults(wrappers, results, taskEpoch));
	}

	private static void applyAsyncRailResults(MinecraftClientData.RailWrapper[] wrappers, boolean[] results, long taskEpoch) {
		for (int i = 0, n = wrappers.length; i < n; i++) {
			final MinecraftClientData.RailWrapper wrapper = wrappers[i];
			if (wrapper == null) {
				continue;
			}
			final boolean visible = results[i];
			if (!visible && !RECENTLY_UNCULLED.isEmpty()) {
				final Long uncullEpoch = RECENTLY_UNCULLED.get(wrapper);
				if (uncullEpoch != null && uncullEpoch > taskEpoch) {
					continue;
				}
			}
			wrapper.shouldRender = visible;
		}
		if (!RECENTLY_UNCULLED.isEmpty()) {
			final Iterator<Map.Entry<MinecraftClientData.RailWrapper, Long>> it = RECENTLY_UNCULLED.entrySet().iterator();
			while (it.hasNext()) {
				if (it.next().getValue() <= taskEpoch) {
					it.remove();
				}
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
		if (OptimizedRenderer.renderingShadows()) {
			return;
		}
		final MinecraftClient client = MinecraftClient.getInstance();
		final ClientWorld world = client.getWorldMapped();
		if (world == null) {
			if (lastClientWorld != null) {
				lastClientWorld = null;
				RECENTLY_UNCULLED.clear();
				SYNC_DATA_PROVIDER.cleanup();
			}
			return;
		}

		final Collection<MinecraftClientData.RailWrapper> wrappers = MinecraftClientData.getInstance().railWrapperList.values();
		final int railCount = wrappers.size();
		if (world != lastClientWorld) {
			lastClientWorld = world;
			RECENTLY_UNCULLED.clear();
			lastCamX = lastCamY = lastCamZ = Double.NaN;
			lastLightEpoch = Long.MIN_VALUE;
			lastRailCount = -1;
		}

		final Camera camera = client.getGameRendererMapped().getCamera();
		final Vector3d camPos = camera.getPos();
		final double cx = camPos.getXMapped();
		final double cy = camPos.getYMapped();
		final double cz = camPos.getZMapped();

		final long lightEpoch = LightEvents.current();
		boolean changed = false;
		if (Double.isNaN(lastCamX)) {
			changed = true;
		} else {
			final double dx = cx - lastCamX;
			final double dy = cy - lastCamY;
			final double dz = cz - lastCamZ;
			if (dx * dx + dy * dy + dz * dz >= CAMERA_MOVE_EPSILON_SQ) {
				changed = true;
			}
		}
		if (lightEpoch != lastLightEpoch || railCount != lastRailCount) {
			changed = true;
		}
		if (changed) {
			lastCamX = cx;
			lastCamY = cy;
			lastCamZ = cz;
			lastLightEpoch = lightEpoch;
			lastRailCount = railCount;
			DIRTY_EPOCH.incrementAndGet();
		}

		final long dirtyEpoch = DIRTY_EPOCH.get();
		if (railCount == 0 || COMPLETED_RAIL_EPOCH.get() >= dirtyEpoch) {
			return;
		}

		final int reach = Math.max(1, Math.min(MinecraftClientHelper.getRenderDistance(), MAX_OCCLUSION_CHUNK_DISTANCE)) * 16;
		if (syncOpacityCache == null || syncReach != reach) {
			syncReach = reach;
			syncOpacityCache = new SparseOcclusionCache(reach);
		} else {
			syncOpacityCache.resetCache();
		}
		SYNC_DATA_PROVIDER.beginPass(world);

		final float yawRad = (float) Math.toRadians(camera.getYaw());
		final float pitchRad = (float) Math.toRadians(camera.getPitch());
		final double fwdX = -Math.sin(yawRad) * Math.cos(pitchRad);
		final double fwdY = -Math.sin(pitchRad);
		final double fwdZ = Math.cos(yawRad) * Math.cos(pitchRad);

		final long deadline = System.nanoTime() + SYNC_UNCULL_BUDGET_NANOS;
		final List<MinecraftClientData.RailWrapper> farHidden = new ArrayList<>();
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
			final double maxDist = reach + 16.0D;
			if (nearDistSq > maxDist * maxDist) {
				continue;
			}
			if (nearDistSq > 256.0D && !FastOcclusionMath.isAabbInFront(samples.minX, samples.minY, samples.minZ, samples.maxX, samples.maxY, samples.maxZ, cx, cy, cz, fwdX, fwdY, fwdZ)) {
				continue;
			}
			if (nearDistSq > NEAR_PRIORITY_DIST * NEAR_PRIORITY_DIST) {
				farHidden.add(wrapper);
				continue;
			}
			if ((checked++ & 3) == 3 && System.nanoTime() >= deadline) {
				return;
			}
			if (FastOcclusionMath.isRailVisible(samples, cx, cy, cz, reach, syncOpacityCache, SYNC_DATA_PROVIDER)) {
				wrapper.shouldRender = true;
				RECENTLY_UNCULLED.put(wrapper, dirtyEpoch);
			}
		}

		for (int i = 0, n = farHidden.size(); i < n; i++) {
			if ((checked++ & 3) == 3 && System.nanoTime() >= deadline) {
				return;
			}
			final MinecraftClientData.RailWrapper wrapper = farHidden.get(i);
			final Rail rail = wrapper.getRail();
			if (rail == null) {
				continue;
			}
			final RailSamples samples = getOrComputeRailSamples(wrapper, rail);
			if (FastOcclusionMath.isRailVisible(samples, cx, cy, cz, reach, syncOpacityCache, SYNC_DATA_PROVIDER)) {
				wrapper.shouldRender = true;
				RECENTLY_UNCULLED.put(wrapper, dirtyEpoch);
			}
		}
	}

	public static void scheduleFastRailPass(WorkerThread worker) {
		workerThreadRef = worker;
		final MinecraftClient client = MinecraftClient.getInstance();
		final ClientWorld world = client.getWorldMapped();
		if (world == null) {
			return;
		}
		final Collection<MinecraftClientData.RailWrapper> values = MinecraftClientData.getInstance().railWrapperList.values();
		final MinecraftClientData.RailWrapper[] snapshot = values.toArray(new MinecraftClientData.RailWrapper[0]);
		final Vector3d camPos = client.getGameRendererMapped().getCamera().getPos();
		final long epoch = DIRTY_EPOCH.get();
		LATEST_RAIL_FAST.set(new RailPassTask(snapshot, camPos.getXMapped(), camPos.getYMapped(), camPos.getZMapped(), epoch, client));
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
}
