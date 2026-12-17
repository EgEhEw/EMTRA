package com.egehew.emtra.mixin;

import com.egehew.emtra.data.SidingMufflerConfig;
import com.egehew.emtra.duck.ISidingMufflerConfig;
import org.mtr.core.generated.data.SidingSchema;
import org.mtr.core.serializer.ReaderBase;
import org.mtr.core.serializer.WriterBase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Persists per-siding advanced muffler settings inside MTR's siding JSON and sync packets. */
@Mixin(value = SidingSchema.class, remap = false)
public abstract class SidingMufflerDataMixin implements ISidingMufflerConfig {

	@Unique
	private static final String KEY_MUFFLER_CONFIG = "emtraMufflerConfig";

	@Unique
	private SidingMufflerConfig emtra$mufflerConfig = SidingMufflerConfig.DEFAULT;

	@Override
	public SidingMufflerConfig emtra$getMufflerConfig() {
		return emtra$mufflerConfig;
	}

	@Override
	public void emtra$setMufflerConfig(SidingMufflerConfig config) {
		emtra$mufflerConfig = config == null ? SidingMufflerConfig.DEFAULT : config;
	}

	@Inject(method = "updateData", at = @At("TAIL"))
	private void emtra$onUpdateMufflerData(ReaderBase readerBase, CallbackInfo ci) {
		readerBase.unpackString(KEY_MUFFLER_CONFIG, raw -> emtra$mufflerConfig = SidingMufflerConfig.decode(raw));
	}

	@Inject(method = "serializeData", at = @At("TAIL"))
	private void emtra$onSerializeMufflerData(WriterBase writerBase, CallbackInfo ci) {
		writerBase.writeString(KEY_MUFFLER_CONFIG, emtra$mufflerConfig.encode());
	}
}
