package com.egehew.emtra.mixin;

import com.egehew.emtra.signal.EmtraSignals;
import org.mtr.core.data.Data;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = Data.class, remap = false)
public abstract class DataSyncSignalMixin {

	@Inject(method = "sync", at = @At("TAIL"))
	private void emtra$onDataSync(CallbackInfo ci) {
		EmtraSignals.onDataSync((Data) (Object) this);
	}
}
