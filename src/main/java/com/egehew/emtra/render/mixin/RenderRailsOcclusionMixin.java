package com.egehew.emtra.render.mixin;

import com.egehew.emtra.render.FastOcclusion;
import org.mtr.libraries.com.logisticscraft.occlusionculling.OcclusionCullingInstance;
import org.mtr.mod.render.RenderRails;
import org.mtr.mod.render.WorkerThread;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Consumer;

/**
 * Eliminates rail occlusion pop-in delay when stepping out from behind a block:
 * <ul>
 *   <li>Runs a strictly time-budgeted (&lt;= 0.5 ms) Frame-0 synchronous curve-DDA un-cull at {@code RenderRails.render()} HEAD.</li>
 *   <li>Redirects {@code WORKER_THREAD.scheduleMTRRails(...)} to {@link FastOcclusion#scheduleFastRailPass(WorkerThread)}
 *       so async rail occlusion uses 1D curve DDA instead of Logisticscraft's O(W*H*D) 3D AABB voxel scan.</li>
 * </ul>
 */
@Mixin(value = RenderRails.class, remap = false)
public abstract class RenderRailsOcclusionMixin {

	@Inject(method = "render", at = @At("HEAD"), require = 0, remap = false)
	private static void emtra$syncUncullRails(CallbackInfo ci) {
		FastOcclusion.beforeRenderRails();
	}

	@Redirect(
			method = "render",
			at = @At(value = "INVOKE", target = "Lorg/mtr/mod/render/WorkerThread;scheduleMTRRails(Ljava/util/function/Consumer;)V", remap = false),
			require = 0,
			remap = false
	)
	private static void emtra$scheduleFastRailOcclusion(WorkerThread workerThread, Consumer<OcclusionCullingInstance> ignoredOriginal) {
		FastOcclusion.scheduleFastRailPass(workerThread);
	}
}
