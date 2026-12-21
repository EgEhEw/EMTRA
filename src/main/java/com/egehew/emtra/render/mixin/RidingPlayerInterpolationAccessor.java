package com.egehew.emtra.render.mixin;

import org.mtr.mod.render.RenderVehicles;
import org.mtr.mod.resource.Interpolation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = RenderVehicles.RidingPlayerInterpolation.class, remap = false)
public interface RidingPlayerInterpolationAccessor {
	@Accessor("ridingCar")
	int emtra$getRidingCar();

	@Accessor("interpolationX")
	Interpolation emtra$getInterpolationX();

	@Accessor("interpolationZ")
	Interpolation emtra$getInterpolationZ();
}
