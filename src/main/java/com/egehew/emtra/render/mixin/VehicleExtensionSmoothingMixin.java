package com.egehew.emtra.render.mixin;

import com.egehew.emtra.duck.IPersistentVehicleData;
import com.egehew.emtra.render.VehicleStopSmoothing;
import org.mtr.mod.data.PersistentVehicleData;
import org.mtr.mod.data.VehicleExtension;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Replaces MTR's single-frame {@code 2.147483647E9} snap at {@code speed == 0} with smooth station-stop settling. */
@Mixin(value = VehicleExtension.class, remap = false)
public abstract class VehicleExtensionSmoothingMixin {

	@Redirect(
			method = "getSmoothedVehicleCarsAndPositions",
			at = @At(value = "INVOKE", target = "Lorg/mtr/mod/data/PersistentVehicleData;getSmoothedRailProgress(DD)D", remap = false),
			require = 0,
			remap = false
	)
	private double emtra$smoothStationStop(PersistentVehicleData pvd, double railProgress, double ignoredOriginalStep, long millisElapsed) {
		if ((Object) pvd instanceof IPersistentVehicleData) {
			final double adjustment = ((IPersistentVehicleData) (Object) pvd).emtra$getRailProgressSmoothingAdjustment();
			final double speed = ((VehicleExtension) (Object) this).getSpeed();
			final double smoothStep = VehicleStopSmoothing.computeSmoothStep(millisElapsed, speed, pvd.getDoorValue(), adjustment);
			return pvd.getSmoothedRailProgress(railProgress, smoothStep);
		}
		return pvd.getSmoothedRailProgress(railProgress, ignoredOriginalStep);
	}
}
