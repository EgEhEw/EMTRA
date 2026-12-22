package com.egehew.emtra.render.mixin;

import com.egehew.emtra.signal.mc.client.EmtraSignalModelRegistry;
import org.mtr.mod.client.CustomResourceLoader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Reloads community EMTRA track signal models whenever MTR reloads custom resource packs (launch / F3+T / reload button). */
@Mixin(value = CustomResourceLoader.class, remap = false)
public abstract class CustomResourceLoaderSignalMixin {
	@Inject(method = "reload", at = @At("HEAD"))
	private static void emtra$loadPassengerSurfaces(CallbackInfo ci) {
		com.egehew.emtra.passenger.PassengerSurfaces.reload();
	}


	@Inject(method = "reload", at = @At("TAIL"), require = 0, remap = false)
	private static void emtra$reloadCustomSignalModels(CallbackInfo ci) {
		com.egehew.emtra.render.DisplayTextCache.clear();
		com.egehew.emtra.render.JcmPidsCache.clear();
		com.egehew.emtra.render.RolledQuadCache.clear();
		EmtraSignalModelRegistry.reload();
	}
}
