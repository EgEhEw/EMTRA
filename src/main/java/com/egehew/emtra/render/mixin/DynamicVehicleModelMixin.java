package com.egehew.emtra.render.mixin;

import com.egehew.emtra.passenger.PassengerSurfaces;
import com.egehew.emtra.render.DoorMapping;
import org.mtr.mapping.holder.Identifier;
import org.mtr.mod.render.DynamicVehicleModel;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = DynamicVehicleModel.class, remap = false)
public abstract class DynamicVehicleModelMixin implements DoorMapping {
	@Shadow @Final private Identifier texture;

	@Unique
	private Object emtra$mappedDoorways;

	@Inject(method = "<init>", at = @At(value = "FIELD", target = "Lorg/mtr/mod/render/DynamicVehicleModel;texture:Lorg/mtr/mapping/holder/Identifier;", opcode = 181, shift = At.Shift.AFTER))
	private void emtra$beginPassengerCapture(CallbackInfo ci) {
		PassengerSurfaces.captureTexture(texture);
	}

	@Inject(method = "<init>", at = @At("RETURN"))
	private void emtra$endPassengerCapture(CallbackInfo ci) {
		PassengerSurfaces.captureTexture(null);
	}

	@Override
	public Object emtra$getMappedDoorways() {
		return emtra$mappedDoorways;
	}

	@Override
	public void emtra$setMappedDoorways(Object doorways) {
		emtra$mappedDoorways = doorways;
	}
}
