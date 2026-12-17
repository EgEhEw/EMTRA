package com.egehew.emtra.mixin;

import com.egehew.emtra.duck.ISignalSiding;
import org.mtr.core.data.Siding;
import org.mtr.core.data.Vehicle;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArraySet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(value = Siding.class, remap = false)
public abstract class SidingSignalMixin implements ISignalSiding {

	@Shadow
	private ObjectArraySet<Vehicle> vehicles;

	@Override
	public ObjectArraySet<Vehicle> emtra$sigGetVehicles() {
		return vehicles;
	}
}
