package com.egehew.emtra.render.mixin;

import com.egehew.emtra.render.FastOcclusion;
import org.mtr.libraries.com.logisticscraft.occlusionculling.OcclusionCullingInstance;
import org.mtr.mod.render.WorkerThread;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Consumer;

/**
 * Replaces MTR's {@link WorkerThread} FIFO(2) queues, unconditional 10 ms sleep, shared 33-268 MB
 * {@code ArrayOcclusionCache}, and dynamic-texture thread contention with {@link FastOcclusion}.
 */
@Mixin(value = WorkerThread.class, remap = false)
public abstract class WorkerThreadMixin {

	@Inject(method = "runTick", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
	private void emtra$fastRunTick(CallbackInfo ci) {
		FastOcclusion.workerRunTick((WorkerThread) (Object) this);
		ci.cancel();
	}

	@Inject(method = "scheduleVehicles", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
	private void emtra$fastScheduleVehicles(Consumer<OcclusionCullingInstance> consumer, CallbackInfo ci) {
		FastOcclusion.scheduleVehicles((WorkerThread) (Object) this, consumer);
		ci.cancel();
	}

	@Inject(method = "scheduleLifts", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
	private void emtra$fastScheduleLifts(Consumer<OcclusionCullingInstance> consumer, CallbackInfo ci) {
		FastOcclusion.scheduleLifts((WorkerThread) (Object) this, consumer);
		ci.cancel();
	}

	@Inject(method = "scheduleRails", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
	private void emtra$fastScheduleMisc(Consumer<OcclusionCullingInstance> consumer, CallbackInfo ci) {
		FastOcclusion.scheduleMisc((WorkerThread) (Object) this, consumer);
		ci.cancel();
	}

	@Inject(method = "scheduleMTRRails", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
	private void emtra$fastScheduleMtrRails(Consumer<OcclusionCullingInstance> consumer, CallbackInfo ci) {
		FastOcclusion.scheduleLegacyRails((WorkerThread) (Object) this, consumer);
		ci.cancel();
	}

	@Inject(method = "scheduleDynamicTextures", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
	private void emtra$fastScheduleDynamicTextures(Runnable runnable, CallbackInfo ci) {
		FastOcclusion.scheduleDynamicTexture(runnable);
		ci.cancel();
	}
}
