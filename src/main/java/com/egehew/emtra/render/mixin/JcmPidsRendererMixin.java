package com.egehew.emtra.render.mixin;

import org.mtr.mapping.render.shader.ModShaderHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Skips JCM PIDS overlay scheduling during shader shadow passes (the PIDS block model itself already casts shadows).
 * Runs outside {@code MainRenderer.render}, so uses {@link ModShaderHandler#renderingShadows()} directly.
 */
@Pseudo
@Mixin(targets = "com.lx862.jcm.mod.render.block.PIDSRenderer", remap = false)
public abstract class JcmPidsRendererMixin {

	@Inject(
			method = "renderCurated(Lcom/lx862/jcm/mod/block/entity/PIDSBlockEntity;Lorg/mtr/mapping/mapper/GraphicsHolder;Lorg/mtr/mapping/holder/World;Lorg/mtr/mapping/holder/BlockState;Lorg/mtr/mapping/holder/BlockPos;FII)V",
			at = @At("HEAD"),
			cancellable = true,
			require = 0,
			remap = false
	)
	private void emtra$skipPidsInShadowPass(CallbackInfo ci) {
		if (ModShaderHandler.renderingShadows()) {
			ci.cancel();
		}
	}
}
