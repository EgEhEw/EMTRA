package com.egehew.emtra.render.mixin;

import com.egehew.emtra.render.DoorCheckCache;
import org.mtr.mapping.holder.Box;
import org.mtr.mod.render.PositionAndRotation;
import org.mtr.mod.render.RenderVehicleHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = RenderVehicleHelper.class, priority = 2000, remap = false)
public abstract class RenderVehicleHelperMixin {

	@Inject(method = "canOpenDoors", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
	private static void emtra$cacheCanOpenDoorsHead(Box doorway, PositionAndRotation positionAndRotation, double doorValue, CallbackInfoReturnable<Boolean> cir) {
		final int cached = DoorCheckCache.tryBegin(doorway, positionAndRotation, doorValue, false);
		if (cached >= 0) {
			cir.setReturnValue(cached != 0);
		}
	}

	/** Mixin priority 2000 runs after addons (e.g. Metropolis) that inject at RETURN. */
	@Inject(method = "canOpenDoors", at = @At("RETURN"), require = 0, remap = false)
	private static void emtra$cacheCanOpenDoorsReturn(Box doorway, PositionAndRotation positionAndRotation, double doorValue, CallbackInfoReturnable<Boolean> cir) {
		DoorCheckCache.finish(doorValue, cir.getReturnValueZ());
	}
}
