package com.egehew.emtra.mixin;

import com.egehew.emtra.signal.EmtraPauseState;
import com.egehew.emtra.signal.EmtraSignalNetwork;
import com.egehew.emtra.signal.EmtraSignals;
import com.egehew.emtra.signal.SignalConfig;
import org.mtr.core.data.Data;
import org.mtr.core.servlet.MessageQueue;
import org.mtr.core.servlet.OperationProcessor;
import org.mtr.core.servlet.QueueObject;
import org.mtr.core.simulation.Simulator;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.file.Path;

@Mixin(value = Simulator.class, remap = false)
public abstract class SimulatorSignalMixin extends Data {

	@Shadow
	private boolean autoSave;

	@Shadow
	@Final
	private MessageQueue<Runnable> queuedRuns;

	@Shadow
	@Final
	private MessageQueue<QueueObject> messageQueueC2S;

	@Shadow
	private void save(boolean useReducedHash) {
	}

	/**
	 * Freezes MTR train/lift/rail simulation while singleplayer is paused ({@code ESC} or {@code F3+ESC}),
	 * while still draining queued server operations &amp; autosaves so shutdown and heartbeats never block.
	 */
	@Inject(method = "tick()V", at = @At("HEAD"), cancellable = true)
	private void emtra$freezeWhileSingleplayerPaused(CallbackInfo ci) {
		if (!EmtraPauseState.isSingleplayerPaused()) {
			return;
		}
		final Simulator self = (Simulator) (Object) this;
		if (autoSave) {
			save(true);
			autoSave = false;
		}
		queuedRuns.process(Runnable::run);
		messageQueueC2S.process(queueObject -> queueObject.runCallback(OperationProcessor.process(queueObject.key, queueObject.data, self)));
		ci.cancel();
	}

	/** Uses the pause-adjusted virtual clock so resuming after a long pause never causes catch-up jumps. */
	@Redirect(
			method = {"tick()V", "tickUntilCaughtUp()I"},
			at = @At(value = "INVOKE", target = "Ljava/lang/System;currentTimeMillis()J")
	)
	private long emtra$pauseAdjustedClock() {
		return EmtraPauseState.getEffectiveNowMillis();
	}

	/** Never allow a negative elapsed step if the wall clock shifts backward. */
	@ModifyVariable(method = "tick(J)V", at = @At("HEAD"), argsOnly = true)
	private long emtra$clampElapsedMillis(long millisElapsed) {
		return Math.max(0L, millisElapsed);
	}

	@Inject(method = "<init>", at = @At("TAIL"))
	private void emtra$onSimulatorInit(String dimension, String[] dimensions, Path rootPath, boolean threadedFileLoading, CallbackInfo ci) {
		final long overrideMillis = EmtraSignals.onSimulatorCreated((Simulator) (Object) this, rootPath, rootPath.resolve(dimension));
		if (overrideMillis > 0L) {
			setCurrentMillis(overrideMillis);
		}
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
			network.beginTick(self, millisElapsed);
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
		EmtraSignals.onSimulatorSave((Simulator) (Object) this, useReducedHash);
	}

	@Inject(method = "stop", at = @At("TAIL"))
	private void emtra$onSimulatorStop(CallbackInfo ci) {
		EmtraSignals.onSimulatorStopped((Simulator) (Object) this);
	}
}
