package com.egehew.emtra.render.mixin;

import com.egehew.emtra.duck.IPersistentVehicleData;
import com.egehew.emtra.render.FastOcclusionMath;
import org.mtr.mod.data.PersistentVehicleData;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

@Mixin(value = PersistentVehicleData.class, remap = false)
public abstract class PersistentVehicleDataMixin implements IPersistentVehicleData {

	@Shadow
	private double railProgressSmoothingAdjustment;

	@Shadow
	private double doorValue;

	@Shadow
	private double oldDoorValue;

	@Shadow
	@Final
	public boolean[] rayTracing;

	@Unique
	private long[] emtra$carLastVisibleNanos;

	@Override
	public double emtra$getRailProgressSmoothingAdjustment() {
		return railProgressSmoothingAdjustment;
	}

	@Override
	public boolean emtra$isDoorChanging() {
		return doorValue != oldDoorValue;
	}

	@Override
	public void emtra$applyCarVisibility(int carIndex, boolean testedVisible, long nowNanos) {
		if (rayTracing == null || carIndex < 0 || carIndex >= rayTracing.length) {
			return;
		}
		if (emtra$carLastVisibleNanos == null || emtra$carLastVisibleNanos.length != rayTracing.length) {
			emtra$carLastVisibleNanos = new long[rayTracing.length];
		}
		if (testedVisible) {
			emtra$carLastVisibleNanos[carIndex] = nowNanos;
			rayTracing[carIndex] = true;
			return;
		}
		final boolean keepVisible = FastOcclusionMath.shouldRenderAfterHysteresis(
				rayTracing[carIndex],
				false,
				emtra$carLastVisibleNanos[carIndex],
				nowNanos,
				FastOcclusionMath.DEFAULT_CULL_HYSTERESIS_NANOS
		);
		rayTracing[carIndex] = keepVisible;
		if (!keepVisible) {
			emtra$carLastVisibleNanos[carIndex] = 0L;
		}
	}
}
