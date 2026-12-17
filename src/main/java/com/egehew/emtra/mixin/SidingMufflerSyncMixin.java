package com.egehew.emtra.mixin;

import com.egehew.emtra.data.SidingMufflerConfig;
import com.egehew.emtra.duck.ISidingMufflerConfig;
import org.mtr.core.data.Siding;
import org.mtr.core.data.Vehicle;
import org.mtr.core.serializer.ReaderBase;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArraySet;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Propagates updated per-siding muffler settings to already-running vehicles on that siding. */
@Mixin(value = Siding.class, remap = false)
public abstract class SidingMufflerSyncMixin {

	@Shadow
	@Final
	private ObjectArraySet<Vehicle> vehicles;

	@Inject(method = "updateData", at = @At("TAIL"))
	private void emtra$propagateMufflerConfigToVehicles(ReaderBase readerBase, CallbackInfo ci) {
		if (!((Object) this instanceof ISidingMufflerConfig self) || vehicles == null) {
			return;
		}
		final SidingMufflerConfig config = self.emtra$getMufflerConfig();
		for (final Vehicle vehicle : vehicles) {
			if (vehicle != null && (Object) vehicle.vehicleExtraData instanceof ISidingMufflerConfig extra) {
				extra.emtra$setMufflerConfig(config);
			}
		}
	}
}
