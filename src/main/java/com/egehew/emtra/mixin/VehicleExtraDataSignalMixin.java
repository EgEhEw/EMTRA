package com.egehew.emtra.mixin;

import com.egehew.emtra.duck.ISignalVehicleExtraData;
import org.mtr.core.data.VehicleExtraData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(value = VehicleExtraData.class, remap = false)
public abstract class VehicleExtraDataSignalMixin implements ISignalVehicleExtraData {

	@Shadow
	protected abstract int getRepeatIndex1();

	@Shadow
	protected abstract int getRepeatIndex2();

	@Shadow
	protected abstract double getTotalDistance();

	@Override
	public int emtra$sigGetRepeatIndex1() {
		return getRepeatIndex1();
	}

	@Override
	public int emtra$sigGetRepeatIndex2() {
		return getRepeatIndex2();
	}

	@Override
	public double emtra$sigGetTotalDistance() {
		return getTotalDistance();
	}
}
