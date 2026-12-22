package com.egehew.emtra.mixin;

import com.egehew.emtra.duck.ISidingMufflerConfig;
import com.egehew.emtra.passenger.PassengerData;
import org.mtr.core.data.VehicleExtraData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Preserves muffler settings across {@link VehicleExtraData#copy} and triggers client resync when updated. */
@Mixin(value = VehicleExtraData.class, remap = false)
public abstract class VehicleExtraDataMufflerCopyMixin {

	@Inject(method = "copy", at = @At("RETURN"))
	private void emtra$onCopyMuffler(int pathUpdateIndex, CallbackInfoReturnable<VehicleExtraData> cir) {
		final VehicleExtraData copy = cir.getReturnValue();
		if (copy != null) PassengerData.of(copy).copyFrom(PassengerData.of(this));
		if (copy != null && (Object) this instanceof ISidingMufflerConfig self
				&& (Object) copy instanceof ISidingMufflerConfig target) {
			target.emtra$setMufflerConfig(self.emtra$getMufflerConfig());
			target.emtra$consumeMufflerDirty();
		}
	}

	@Inject(method = "checkForUpdate", at = @At("RETURN"), cancellable = true)
	private void emtra$onCheckMufflerUpdate(CallbackInfoReturnable<Boolean> cir) {
		if (PassengerData.of(this).consumeDirty()) cir.setReturnValue(true);
		if ((Object) this instanceof ISidingMufflerConfig self && self.emtra$consumeMufflerDirty()) {
			cir.setReturnValue(true);
		}
	}
}
