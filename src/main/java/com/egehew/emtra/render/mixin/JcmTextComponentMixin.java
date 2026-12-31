package com.egehew.emtra.render.mixin;

import com.egehew.emtra.render.DisplayTextCache;
import com.egehew.emtra.render.EmtraClientConfig;

import org.mtr.mapping.holder.MutableText;
import org.mtr.mapping.mapper.GraphicsHolder;
import org.mtr.mod.InitClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Uses {@link DisplayTextCache#getWidth(MutableText)} in JCM's {@code TextComponent.drawText}. */
@Pseudo
@Mixin(targets = "com.lx862.jcm.mod.data.pids.preset.components.base.TextComponent", remap = false)
public abstract class JcmTextComponentMixin {

	// JCM 2.3.1 selects a variant by (int) gameTick / 60 after filtering by the component's fixed mode.
	@Unique private String emtra$input;
	@Unique private boolean emtra$translation;
	@Unique private int emtra$phase;
	@Unique private String emtra$variant;

	@Inject(method = "cycleString(Ljava/lang/String;Z)Ljava/lang/String;", at = @At("HEAD"),
			cancellable = true, require = 0, remap = false)
	private void emtra$readVariant(String text, boolean translation, CallbackInfoReturnable<String> cir) {
		if (EmtraClientConfig.RENDER_OPTIMIZATIONS && emtra$variant != null && translation == emtra$translation
				&& emtra$phase == (int) InitClient.getGameTick() / 60 && emtra$input.equals(text)) {
			cir.setReturnValue(emtra$variant);
		}
	}

	@Inject(method = "cycleString(Ljava/lang/String;Z)Ljava/lang/String;", at = @At("RETURN"), require = 0, remap = false)
	private void emtra$saveVariant(String text, boolean translation, CallbackInfoReturnable<String> cir) {
		if (!EmtraClientConfig.RENDER_OPTIMIZATIONS || text == null) return;
		emtra$input = text;
		emtra$translation = translation;
		emtra$phase = (int) InitClient.getGameTick() / 60;
		emtra$variant = cir.getReturnValue();
	}

	@Redirect(
			// JCM 2.3.2 omits GuiDrawing. Only target the TextInfo overload that measures the text.
			method = {
					"drawText(Lorg/mtr/mapping/mapper/GraphicsHolder;Lorg/mtr/mapping/holder/Direction;Lcom/lx862/jcm/mod/render/text/TextInfo;)V",
					"drawText(Lorg/mtr/mapping/mapper/GraphicsHolder;Lorg/mtr/mapping/mapper/GuiDrawing;Lorg/mtr/mapping/holder/Direction;Lcom/lx862/jcm/mod/render/text/TextInfo;)V"
			},
			at = @At(value = "INVOKE", target = "Lorg/mtr/mapping/mapper/GraphicsHolder;getTextWidth(Lorg/mtr/mapping/holder/MutableText;)I", remap = false),
			require = 0,
			remap = false
	)
	private int emtra$cachedTextWidth(MutableText text) {
		return EmtraClientConfig.RENDER_OPTIMIZATIONS ? DisplayTextCache.getWidth(text) : GraphicsHolder.getTextWidth(text);
	}
}
