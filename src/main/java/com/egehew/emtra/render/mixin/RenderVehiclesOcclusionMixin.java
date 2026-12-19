package com.egehew.emtra.render.mixin;

import com.egehew.emtra.duck.IPersistentVehicleData;
import org.mtr.mod.data.VehicleExtension;
import org.mtr.mod.render.RenderVehicles;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Applies temporal cull hysteresis when MTR's async vehicle occlusion callback updates
 * {@code persistentVehicleData.rayTracing[carIndex]} so trains never micro-blink when walking past pillars.
 */
@Mixin(value = RenderVehicles.class, remap = false)
public abstract class RenderVehiclesOcclusionMixin {

	@Inject(method = "lambda$render$2(Lorg/mtr/mod/data/VehicleExtension;IZ)V", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
	private static void emtra$applyVehicleCullHysteresis(VehicleExtension vehicle, int carIndex, boolean visible, CallbackInfo ci) {
		if (vehicle != null && vehicle.persistentVehicleData != null
				&& (Object) vehicle.persistentVehicleData instanceof IPersistentVehicleData pvd) {
			pvd.emtra$applyCarVisibility(carIndex, visible, System.nanoTime());
			ci.cancel();
		}
	}
}
