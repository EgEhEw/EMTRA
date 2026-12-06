package com.egehew.emtra.render.mixin;

import com.egehew.emtra.render.DoorCheckCache;
import org.mtr.mapping.holder.Box;
import org.mtr.mod.render.PositionAndRotation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "com.lx862.jcm.mod.util.MTRUtil", priority = 2000, remap = false)
public abstract class JcmUtilCanOpenDoorsMixin {

	@Inject(method = "canOpenDoors(Lorg/mtr/mapping/holder/Box;Lorg/mtr/mod/render/PositionAndRotation;)Z", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
	private static void emtra$cacheJcmCanOpenDoorsHead(Box doorway, PositionAndRotation positionAndRotation, CallbackInfoReturnable<Boolean> cir) {
		final int cached = DoorCheckCache.tryBegin(doorway, positionAndRotation, 0.0, true);
		if (cached >= 0) {
			cir.setReturnValue(cached != 0);
		}
	}

	@Inject(method = "canOpenDoors(Lorg/mtr/mapping/holder/Box;Lorg/mtr/mod/render/PositionAndRotation;)Z", at = @At("RETURN"), require = 0, remap = false)
	private static void emtra$cacheJcmCanOpenDoorsReturn(Box doorway, PositionAndRotation positionAndRotation, CallbackInfoReturnable<Boolean> cir) {
		DoorCheckCache.finish(0.0, cir.getReturnValueZ());
	}
}
