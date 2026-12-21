package com.egehew.emtra.mixin;

import com.egehew.emtra.duck.ISignalVehicle;
import com.egehew.emtra.duck.ISignalVehicleExtraData;
import com.egehew.emtra.signal.EmtraSignalNetwork;
import com.egehew.emtra.signal.EmtraSignals;
import com.egehew.emtra.signal.SignalConfig;
import org.mtr.core.data.Data;
import org.mtr.core.data.Position;
import org.mtr.core.data.TransportMode;
import org.mtr.core.data.Vehicle;
import org.mtr.core.data.VehicleExtraData;
import org.mtr.core.data.VehiclePosition;
import org.mtr.core.generated.data.VehicleSchema;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.Object2ObjectAVLTreeMap;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import javax.annotation.Nullable;

/**
 * Always-applied vehicle hook for EMTRA's Create-style block signalling.
 * Runtime-gated by {@link SignalConfig#isCreateSignalsEnabled()}.
 */
@Mixin(value = Vehicle.class, remap = false)
public abstract class VehicleSignalMixin extends VehicleSchema implements ISignalVehicle {

	protected VehicleSignalMixin(TransportMode transportMode, Data data) {
		super(transportMode, data);
	}

	@Shadow
	public VehicleExtraData vehicleExtraData;

	@Shadow
	private boolean isClientside;

	@Shadow
	private long stoppingCooldown;

	@Shadow
	private long doorCooldown;

	@Shadow
	private boolean isCurrentlyManual() {
		return false;
	}

	@Shadow
	private double getPathStoppingPoint() {
		return 0.0D;
	}

	@Override
	public double emtra$sigGetRailProgress() {
		return railProgress;
	}

	@Override
	public double emtra$sigGetSpeed() {
		return speed;
	}

	@Override
	public TransportMode emtra$sigGetTransportMode() {
		return transportMode;
	}

	@Override
	public boolean emtra$sigIsCurrentlyManual() {
		return !isClientside && isCurrentlyManual();
	}

	@Override
	public double emtra$sigGetPathStoppingPoint() {
		return getPathStoppingPoint();
	}

	@Override
	public void emtra$sigClearStoppingCooldown() {
		this.stoppingCooldown = 0L;
	}

	/** Disables MTR's color-based signal reservation when Create-style signalling is active. */
	@Inject(method = "checkAndBlockSignal", at = @At("HEAD"), cancellable = true)
	private void emtra$disableMtrColorSignals(
			int currentIndex,
			ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> vehiclePositions,
			boolean reserveRail,
			boolean secondPass,
			CallbackInfoReturnable<Boolean> cir
	) {
		if (SignalConfig.isCreateSignalsEnabled()) {
			cir.setReturnValue(false);
		}
	}

	/** Applies Create-style signal scout on top of MTR's physical vehicle collision check. */
	@Inject(method = "railBlockedDistance", at = @At("RETURN"), cancellable = true)
	private void emtra$applyCreateSignals(
			int currentIndex,
			double checkRailProgress,
			double checkDistance,
			@Nullable ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> vehiclePositions,
			boolean reserveRail,
			boolean secondPass,
			CallbackInfoReturnable<Double> cir
	) {
		if (!SignalConfig.isCreateSignalsEnabled() || secondPass || isClientside || transportMode.continuousMovement || vehiclePositions == null) {
			return;
		}
		// Manual driving leaves obeying signals up to the driver (matches Create).
		if (isCurrentlyManual()) {
			return;
		}
		final EmtraSignalNetwork network = EmtraSignals.getNetwork(this.data);
		if (network == null || !network.hasAnySignals()) {
			return;
		}
		final boolean isDeparting = speed <= 0.0D;
		// MTR only scouts a stopped automatic train once dwell is over. On that first call
		// startUp() has not closed the doors yet. Lock the exit in this same simulation tick.
		final int doors = vehicleExtraData.getDoorMultiplier();
		final boolean closingNow = isDeparting && doors > 0 && doorCooldown == 4200L
				&& !((ISignalVehicleExtraData) (Object) vehicleExtraData).emtra$sigDoorOverride();
		final boolean effectiveReserve = EmtraSignalNetwork.shouldReserveOnScout(
				reserveRail && (!isDeparting || cir.getReturnValue() < 0.0D),
				isDeparting, doorCooldown, doors, closingNow
		);
		final double deceleration = vehicleExtraData.getDeceleration();
		final double safeStoppingDistance = (!isDeparting && deceleration > 0.0D)
				? (0.5D * speed * speed / deceleration)
				: 0.0D;
		final double signalDist = network.scout(
				(Vehicle) (Object) this,
				checkRailProgress,
				safeStoppingDistance,
				getPathStoppingPoint(),
				effectiveReserve,
				isDeparting
		);
		if (signalDist >= 0.0D) {
			this.stoppingCooldown = 0L;
			final double physicalDist = cir.getReturnValue();
			cir.setReturnValue(physicalDist < 0.0D ? signalDist : Math.min(physicalDist, signalDist));
		}
	}

	/** Keeps automatic trains immediately responsive once a Create-style signal clears. */
	@Inject(method = "simulateMoving", at = @At("TAIL"))
	private void emtra$clearSignalCooldown(
			long millisElapsed,
			@Nullable ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> vehiclePositions,
			int currentIndex,
			CallbackInfo ci
	) {
		if (!isClientside && SignalConfig.isCreateSignalsEnabled()) {
			this.stoppingCooldown = 0L;
		}
	}

	@Inject(method = "simulateInDepot", at = @At("HEAD"))
	private void emtra$clearReservationsInDepot(CallbackInfo ci) {
		if (!isClientside) {
			EmtraSignals.clearVehicleReservations(this.data, this.id);
		}
	}
}
