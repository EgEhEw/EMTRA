package com.egehew.emtra.mixin;

import com.egehew.emtra.signal.EmtraSignalNetwork;
import com.egehew.emtra.signal.EmtraSignals;
import com.egehew.emtra.signal.SignalConfig;
import org.mtr.core.simulation.Simulator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.file.Path;

@Mixin(value = Simulator.class, remap = false)
public abstract class SimulatorSignalMixin {

	@Inject(method = "<init>", at = @At("TAIL"))
	private void emtra$onSimulatorInit(String dimension, String[] dimensions, Path rootPath, boolean threadedFileLoading, CallbackInfo ci) {
		EmtraSignals.onSimulatorCreated((Simulator) (Object) this, rootPath, rootPath.resolve(dimension));
	}

	@Inject(method = "instantDeployDepots", at = @At("TAIL"))
	private void emtra$afterInstantDeploy(CallbackInfo ci) {
		final Simulator self = (Simulator) (Object) this;
		final EmtraSignalNetwork network = EmtraSignals.getNetwork(self);
		if (network != null) {
			network.clearAllReservations();
		}
	}

	@Inject(
			method = "tick(J)V",
			at = @At(
					value = "FIELD",
					target = "Lorg/mtr/core/simulation/Simulator;sidings:Lorg/mtr/libraries/it/unimi/dsi/fastutil/objects/ObjectArraySet;",
					ordinal = 1
			)
	)
	private void emtra$beforeSimulateTrains(long millisElapsed, CallbackInfo ci) {
		if (!SignalConfig.isCreateSignalsEnabled()) {
			return;
		}
		final Simulator self = (Simulator) (Object) this;
		final EmtraSignalNetwork network = EmtraSignals.getNetwork(self);
		if (network != null) {
			network.beginTick(self);
		}
	}

	@Inject(
			method = "tick(J)V",
			at = @At(
					value = "FIELD",
					target = "Lorg/mtr/core/simulation/Simulator;clients:Lorg/mtr/libraries/it/unimi/dsi/fastutil/objects/ObjectArraySet;",
					ordinal = 0
			)
	)
	private void emtra$afterSimulateTrains(long millisElapsed, CallbackInfo ci) {
		if (!SignalConfig.isCreateSignalsEnabled()) {
			return;
		}
		final Simulator self = (Simulator) (Object) this;
		final EmtraSignalNetwork network = EmtraSignals.getNetwork(self);
		if (network != null) {
			network.endTick(self);
		}
	}

	@Inject(method = "save(Z)V", at = @At("TAIL"))
	private void emtra$onSimulatorSave(boolean useReducedHash, CallbackInfo ci) {
		EmtraSignals.onSimulatorSave((Simulator) (Object) this);
	}

	@Inject(method = "stop", at = @At("TAIL"))
	private void emtra$onSimulatorStop(CallbackInfo ci) {
		EmtraSignals.onSimulatorStopped((Simulator) (Object) this);
	}
}
