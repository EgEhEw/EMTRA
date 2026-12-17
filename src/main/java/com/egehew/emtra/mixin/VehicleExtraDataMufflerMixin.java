package com.egehew.emtra.mixin;

import com.egehew.emtra.data.SidingMufflerConfig;
import com.egehew.emtra.duck.ISidingMufflerConfig;
import org.mtr.core.generated.data.VehicleExtraDataSchema;
import org.mtr.core.serializer.ReaderBase;
import org.mtr.core.serializer.WriterBase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Carries the siding's muffler settings on {@code VehicleExtraData} so clients always receive them with the vehicle. */
@Mixin(value = VehicleExtraDataSchema.class, remap = false)
public abstract class VehicleExtraDataMufflerMixin implements ISidingMufflerConfig {

	@Unique
	private static final String KEY_MUFFLER_CONFIG = "emtraMufflerConfig";

	@Unique
	private SidingMufflerConfig emtra$mufflerConfig = SidingMufflerConfig.DEFAULT;
	@Unique
	private boolean emtra$mufflerDirty;

	@Override
	public SidingMufflerConfig emtra$getMufflerConfig() {
		return emtra$mufflerConfig;
	}

	@Override
	public void emtra$setMufflerConfig(SidingMufflerConfig config) {
		final SidingMufflerConfig normalized = config == null ? SidingMufflerConfig.DEFAULT : config;
		if (!emtra$mufflerConfig.equals(normalized)) {
			emtra$mufflerConfig = normalized;
			emtra$mufflerDirty = true;
		}
	}

	@Override
	public boolean emtra$consumeMufflerDirty() {
		if (emtra$mufflerDirty) {
			emtra$mufflerDirty = false;
			return true;
		}
		return false;
	}

	@Inject(method = "updateData", at = @At("TAIL"))
	private void emtra$onUpdateVehicleMuffler(ReaderBase readerBase, CallbackInfo ci) {
		readerBase.unpackString(KEY_MUFFLER_CONFIG, raw -> emtra$mufflerConfig = SidingMufflerConfig.decode(raw));
	}

	@Inject(method = "serializeData", at = @At("TAIL"))
	private void emtra$onSerializeVehicleMuffler(WriterBase writerBase, CallbackInfo ci) {
		writerBase.writeString(KEY_MUFFLER_CONFIG, emtra$mufflerConfig.encode());
	}
}
