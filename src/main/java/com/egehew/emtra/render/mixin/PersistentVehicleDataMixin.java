package com.egehew.emtra.render.mixin;

import com.egehew.emtra.duck.IPersistentVehicleData;
import org.mtr.mod.data.PersistentVehicleData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(value = PersistentVehicleData.class, remap = false)
public abstract class PersistentVehicleDataMixin implements IPersistentVehicleData {

	@Shadow
	private double railProgressSmoothingAdjustment;

	@Override
	public double emtra$getRailProgressSmoothingAdjustment() {
		return railProgressSmoothingAdjustment;
	}
}
