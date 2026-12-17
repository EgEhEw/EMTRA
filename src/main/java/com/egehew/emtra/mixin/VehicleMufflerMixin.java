package com.egehew.emtra.mixin;

import com.egehew.emtra.duck.ISidingMufflerConfig;
import org.mtr.core.data.Data;
import org.mtr.core.data.Siding;
import org.mtr.core.data.TransportMode;
import org.mtr.core.data.Vehicle;
import org.mtr.core.data.VehicleExtraData;
import org.mtr.core.serializer.ReaderBase;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Stamps the siding's muffler settings onto each newly created/restored server vehicle's extra data. */
@Mixin(value = Vehicle.class, remap = false)
public abstract class VehicleMufflerMixin {

	@Shadow
	@Final
	public VehicleExtraData vehicleExtraData;

	@Inject(method = "<init>(Lorg/mtr/core/data/VehicleExtraData;Lorg/mtr/core/data/Siding;Lorg/mtr/core/data/TransportMode;Lorg/mtr/core/data/Data;)V", at = @At("TAIL"))
	private void emtra$initMufflerNew(VehicleExtraData extraData, Siding siding, TransportMode transportMode, Data data, CallbackInfo ci) {
		emtra$copySidingMuffler(siding);
	}

	@Inject(method = "<init>(Lorg/mtr/core/data/VehicleExtraData;Lorg/mtr/core/data/Siding;Lorg/mtr/core/serializer/ReaderBase;Lorg/mtr/core/data/Data;)V", at = @At("TAIL"))
	private void emtra$initMufflerLoaded(VehicleExtraData extraData, Siding siding, ReaderBase readerBase, Data data, CallbackInfo ci) {
		emtra$copySidingMuffler(siding);
	}

	@Unique
	private void emtra$copySidingMuffler(Siding siding) {
		if (siding != null && (Object) siding instanceof ISidingMufflerConfig sidingConfig
				&& (Object) vehicleExtraData instanceof ISidingMufflerConfig extraConfig) {
			extraConfig.emtra$setMufflerConfig(sidingConfig.emtra$getMufflerConfig());
		}
	}
}
