package com.egehew.emtra.mixin;

import com.egehew.emtra.passenger.PassengerData;
import org.mtr.core.data.Siding;
import org.mtr.core.data.Vehicle;
import org.mtr.core.data.VehicleExtraData;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = Vehicle.class, remap = false)
public abstract class PassengerVehicleMixin {
	@Shadow @Final private Siding siding;
	@Shadow @Final public VehicleExtraData vehicleExtraData;
	@Shadow public abstract boolean getIsOnRoute();
	@Shadow @Final private boolean isClientside;

	@Inject(method = "simulate", at = @At("HEAD"))
	private void emtra$syncPassengers(CallbackInfo ci) {
		if (!isClientside && siding != null && siding.area != null) {
			var routes = siding.area.routes;
			var first = routes.isEmpty() ? null : routes.get(0);
			// The depot can have saved IDs before MTR resolves the route objects.
			var ids = siding.area.getRouteIds();
			long routeId = first != null ? first.getId() : ids.isEmpty() ? 0 : ids.getLong(0);
			PassengerData displays = PassengerData.of(vehicleExtraData);
			displays.update(PassengerData.of(siding.area), displays.shouldPower(getIsOnRoute(), vehicleExtraData),
					routeId, first == null ? "" : first.getRouteNumber());
		}
	}
}
