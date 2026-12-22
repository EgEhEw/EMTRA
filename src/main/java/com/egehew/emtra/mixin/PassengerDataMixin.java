package com.egehew.emtra.mixin;

import com.egehew.emtra.passenger.PassengerData;
import org.mtr.core.generated.data.DepotSchema;
import org.mtr.core.generated.data.VehicleExtraDataSchema;
import org.mtr.core.serializer.ReaderBase;
import org.mtr.core.serializer.WriterBase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = {DepotSchema.class, VehicleExtraDataSchema.class}, remap = false)
public abstract class PassengerDataMixin implements PassengerData.Holder {
	@Unique private PassengerData emtra$info;

	@Override
	public PassengerData emtra$passengers() {
		if (emtra$info == null) emtra$info = new PassengerData();
		return emtra$info;
	}

	@Inject(method = "updateData", at = @At("TAIL"))
	private void emtra$readInfo(ReaderBase reader, CallbackInfo ci) {
		emtra$passengers().read(reader);
	}

	@Inject(method = "serializeData", at = @At("TAIL"))
	private void emtra$writeInfo(WriterBase writer, CallbackInfo ci) {
		emtra$passengers().write(writer);
	}
}
