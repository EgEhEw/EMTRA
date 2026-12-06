package com.egehew.emtra.render.mixin;

import org.mtr.mapping.render.shader.ModShaderHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.lang.reflect.Method;

/**
 * Replaces ModShaderHandler.renderingShadows() stack-trace walk with an O(1) Iris/Oculus API check.
 * Falls back to MTR's stack walk only if a non-Iris shader loader (e.g. OptiFine) is active.
 */
@Mixin(value = ModShaderHandler.class, remap = false)
public abstract class ModShaderHandlerMixin {

	@Unique
	private static volatile boolean emtra$irisChecked;
	@Unique
	private static Object emtra$irisApi;
	@Unique
	private static Method emtra$isRenderingShadowPass;

	@Inject(method = "renderingShadows", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
	private static void emtra$fastRenderingShadows(CallbackInfoReturnable<Boolean> cir) {
		if (ModShaderHandler.getInternalHandler().noShaderPackInUse()) {
			cir.setReturnValue(false);
			return;
		}
		if (!emtra$irisChecked) {
			try {
				final Class<?> apiClass = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
				emtra$irisApi = apiClass.getMethod("getInstance").invoke(null);
				emtra$isRenderingShadowPass = apiClass.getMethod("isRenderingShadowPass");
			} catch (Throwable ignored) {
				emtra$irisApi = null;
				emtra$isRenderingShadowPass = null;
			} finally {
				emtra$irisChecked = true;
			}
		}
		if (emtra$irisApi != null && emtra$isRenderingShadowPass != null) {
			try {
				cir.setReturnValue((Boolean) emtra$isRenderingShadowPass.invoke(emtra$irisApi));
			} catch (Throwable ignored) {
			}
		}
	}
}
