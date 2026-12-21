package com.egehew.emtra.render.mixin;

import com.egehew.emtra.render.RolledQuadCache;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** FangSu recreates this private wrapper every frame. Keep the underlying immutable geometry as the cache key. */
@Pseudo
@Mixin(targets = "com.fangsu.render.RailRollRenderHelper$RollFrame", remap = false)
public abstract class FangsuRollFrameMixin implements RolledQuadCache.Frame {
	@Unique private Object emtra$core;
	@Unique private boolean emtra$forward;

	@Inject(method = "<init>(Lcom/fangsu/mappings/rail/RailGeometryCore;Z)V", at = @At("RETURN"), require = 0, remap = false)
	private void emtra$rememberGeometry(@Coerce Object core, boolean forward, CallbackInfo ci) {
		emtra$core = core;
		emtra$forward = forward;
	}

	@Override public Object emtra$core() { return emtra$core; }
	@Override public boolean emtra$forward() { return emtra$forward; }
}
