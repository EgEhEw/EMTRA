package com.egehew.emtra.render.mixin;

import com.egehew.emtra.render.DoorCheckCache;
import com.egehew.emtra.render.JcmPidsCache;
import org.mtr.core.operation.ArrivalResponse;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/** Caches immutable JCM {@code JsonPIDSPreset.getComponents} lists and uses allocation-free CJK detection. */
@Pseudo
@Mixin(targets = "com.lx862.jcm.mod.data.pids.preset.JsonPIDSPreset", remap = false)
public abstract class JcmJsonPidsPresetMixin {

	@Inject(
			method = "getComponents(Lorg/mtr/libraries/it/unimi/dsi/fastutil/objects/ObjectArrayList;[Ljava/lang/String;[ZIIIIIZ)Ljava/util/List;",
			at = @At("HEAD"),
			cancellable = true,
			require = 0,
			remap = false
	)
	private void emtra$cacheGetComponentsHead(ObjectArrayList<ArrivalResponse> arrivals, String[] customMessages, boolean[] rowHidden,
											  int x, int y, int width, int height, int rowAmount, boolean hidePlatform,
											  CallbackInfoReturnable<List<?>> cir) {
		final List<?> cached = JcmPidsCache.get(this, arrivals, customMessages, rowHidden, x, y, width, height, rowAmount, hidePlatform);
		if (cached != null) {
			cir.setReturnValue(cached);
		}
	}

	@Inject(
			method = "getComponents(Lorg/mtr/libraries/it/unimi/dsi/fastutil/objects/ObjectArrayList;[Ljava/lang/String;[ZIIIIIZ)Ljava/util/List;",
			at = @At("RETURN"),
			require = 0,
			remap = false
	)
	private void emtra$cacheGetComponentsReturn(ObjectArrayList<ArrivalResponse> arrivals, String[] customMessages, boolean[] rowHidden,
												int x, int y, int width, int height, int rowAmount, boolean hidePlatform,
												CallbackInfoReturnable<List<?>> cir) {
		JcmPidsCache.put(this, arrivals, customMessages, rowHidden, x, y, width, height, rowAmount, hidePlatform, cir.getReturnValue());
	}

	@Redirect(
			method = "getComponents(Lorg/mtr/libraries/it/unimi/dsi/fastutil/objects/ObjectArrayList;[Ljava/lang/String;[ZIIIIIZ)Ljava/util/List;",
			at = @At(value = "INVOKE", target = "Lorg/mtr/mod/data/IGui;isCjk(Ljava/lang/String;)Z", remap = false),
			require = 0,
			remap = false
	)
	private boolean emtra$fastIsCjk(String text) {
		return DoorCheckCache.isCjk(text);
	}
}
