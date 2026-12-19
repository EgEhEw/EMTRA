package com.egehew.emtra.render.mixin;

import com.egehew.emtra.render.DisplayTextCache;
import com.egehew.emtra.render.DoorCheckCache;
import com.egehew.emtra.render.PidsTextGraphics;
import com.egehew.emtra.render.RailRenderCache;
import org.mtr.mapping.holder.MutableText;
import org.mtr.mapping.mapper.GraphicsHolder;
import org.mtr.mod.data.VehicleExtension;
import org.mtr.mod.render.StoredMatrixTransformations;
import org.mtr.mod.resource.ModelPropertiesPart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Optimizes MTR's train LED display rendering ({@code ModelPropertiesPart.renderDisplay}):
 * <ul>
 *   <li>Skips LED text display scheduling during shader shadow passes.</li>
 *   <li>Uses allocation-free {@link DoorCheckCache#isCjk(String)}.</li>
 *   <li>Caches styled {@link MutableText} and glyph widths via {@link DisplayTextCache}.</li>
 *   <li>Routes {@link GraphicsHolder#drawText(MutableText, int, int, int, boolean, int)} through
 *       {@link PidsTextGraphics#emtra$drawPidsText(MutableText, int, int, int, boolean, int)} so all
 *       train display lines batch into the world buffer instead of flushing the GPU per line.</li>
 * </ul>
 */
@Mixin(value = ModelPropertiesPart.class, remap = false)
public abstract class ModelPropertiesPartDisplayMixin {

	@Inject(method = "renderDisplay", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
	private void emtra$skipDisplayInShadowPass(StoredMatrixTransformations storedMatrixTransformations, VehicleExtension vehicle, CallbackInfo ci) {
		if (RailRenderCache.isShadowPass()) {
			ci.cancel();
		}
	}

	@Redirect(
			method = "renderDisplay",
			at = @At(value = "INVOKE", target = "Lorg/mtr/mod/data/IGui;isCjk(Ljava/lang/String;)Z", remap = false),
			require = 0,
			remap = false
	)
	private boolean emtra$fastIsCjk(String text) {
		return DoorCheckCache.isCjk(text);
	}

	@Redirect(
			method = "lambda$renderDisplay$39",
			at = @At(value = "INVOKE", target = "Lorg/mtr/mapping/mapper/TextHelper;literal(Ljava/lang/String;)Lorg/mtr/mapping/holder/MutableText;", remap = false),
			require = 0,
			remap = false
	)
	private MutableText emtra$cachedLiteral(String text) {
		return DisplayTextCache.getMtrText(text);
	}

	@Redirect(
			method = "lambda$renderDisplay$39",
			at = @At(value = "INVOKE", target = "Lorg/mtr/mod/client/IDrawing;withMTRFont(Lorg/mtr/mapping/holder/MutableText;)Lorg/mtr/mapping/holder/MutableText;", remap = false),
			require = 0,
			remap = false
	)
	private MutableText emtra$cachedMtrFont(MutableText text) {
		return DisplayTextCache.ensureMtrFont(text);
	}

	@Redirect(
			method = "lambda$renderDisplay$39",
			at = @At(value = "INVOKE", target = "Lorg/mtr/mapping/mapper/GraphicsHolder;getTextWidth(Lorg/mtr/mapping/holder/MutableText;)I", remap = false),
			require = 0,
			remap = false
	)
	private int emtra$cachedTextWidth(MutableText text) {
		return DisplayTextCache.getWidth(text);
	}

	@Redirect(
			method = "lambda$renderDisplay$39",
			at = @At(value = "INVOKE", target = "Lorg/mtr/mapping/mapper/GraphicsHolder;drawText(Lorg/mtr/mapping/holder/MutableText;IIIZI)V", remap = false),
			require = 0,
			remap = false
	)
	private void emtra$batchedDisplayText(GraphicsHolder graphics, MutableText text, int x, int y, int color, boolean shadow, int light) {
		if ((Object) graphics instanceof PidsTextGraphics batched) {
			batched.emtra$drawPidsText(text, x, y, color, shadow, light);
		} else {
			graphics.drawText(text, x, y, color, shadow, light);
		}
	}
}
