package com.egehew.emtra.render.mixin;

import com.egehew.emtra.render.PidsTextGraphics;
import org.mtr.mapping.holder.MutableText;
import org.mtr.mapping.holder.OrderedText;
import org.mtr.mapping.mapper.GraphicsHolder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Routes JCM's {@code BatchedTextRenderer} into {@link GraphicsHolder}'s world {@code MultiBufferSource}
 * via {@link PidsTextGraphics} instead of allocating a temporary immediate {@code Tesselator} buffer and
 * flushing the GPU on every single PIDS board per frame. GUI previews fall back untouched to JCM's original path.
 */
@Pseudo
@Mixin(targets = "com.lx862.jcm.mapping.BatchedTextRenderer", remap = false)
public abstract class JcmBatchedTextRendererMixin {

	@Shadow(remap = false)
	static boolean begin;

	@Unique
	private static PidsTextGraphics emtra$worldHolder;

	@Inject(method = "beginBatch(Lorg/mtr/mapping/mapper/GraphicsHolder;)V", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
	private static void emtra$beginWorldBatch(GraphicsHolder graphicsHolder, CallbackInfo ci) {
		if ((Object) graphicsHolder instanceof PidsTextGraphics holder && holder.emtra$canBatchWorldText()) {
			emtra$worldHolder = holder;
			begin = true;
			ci.cancel();
		} else {
			emtra$worldHolder = null;
		}
	}

	@Inject(method = "drawText(Lorg/mtr/mapping/holder/MutableText;IIIZI)V", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
	private static void emtra$drawMutableWorld(MutableText text, int x, int y, int color, boolean shadow, int light, CallbackInfo ci) {
		final PidsTextGraphics holder = emtra$worldHolder;
		if (holder != null) {
			holder.emtra$drawPidsText(text, x, y, color, shadow, light);
			ci.cancel();
		}
	}

	@Inject(method = "drawText(Lorg/mtr/mapping/holder/OrderedText;IIIZI)V", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
	private static void emtra$drawOrderedWorld(OrderedText text, int x, int y, int color, boolean shadow, int light, CallbackInfo ci) {
		final PidsTextGraphics holder = emtra$worldHolder;
		if (holder != null) {
			holder.emtra$drawPidsText(text, x, y, color, shadow, light);
			ci.cancel();
		}
	}

	@Inject(method = "drawText(Ljava/lang/String;IIIZI)V", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
	private static void emtra$drawStringWorld(String text, int x, int y, int color, boolean shadow, int light, CallbackInfo ci) {
		final PidsTextGraphics holder = emtra$worldHolder;
		if (holder != null) {
			holder.emtra$drawPidsText(text, x, y, color, shadow, light);
			ci.cancel();
		}
	}

	@Inject(method = "endBatch()V", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
	private static void emtra$endWorldBatch(CallbackInfo ci) {
		if (emtra$worldHolder != null) {
			emtra$worldHolder = null;
			begin = false;
			ci.cancel();
		}
	}
}
