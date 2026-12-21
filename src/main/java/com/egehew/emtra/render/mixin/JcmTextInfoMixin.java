package com.egehew.emtra.render.mixin;

import com.egehew.emtra.render.DisplayTextCache;
import org.mtr.mapping.holder.Identifier;
import org.mtr.mapping.holder.MutableText;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Caches styled {@link MutableText} instances produced by JCM's {@code TextInfo.toMutableText()}. */
@Pseudo
@Mixin(targets = "com.lx862.jcm.mod.render.text.TextInfo", remap = false)
public abstract class JcmTextInfoMixin {

	@Redirect(method = "withFont(Ljava/lang/String;)Lcom/lx862/jcm/mod/render/text/TextInfo;",
			at = @At(value = "NEW", target = "(Ljava/lang/String;)Lorg/mtr/mapping/holder/Identifier;"), require = 0, remap = false)
	private Identifier emtra$fontId(String font) {
		return DisplayTextCache.fontId(font);
	}

	@Shadow(remap = false)
	private String content;

	@Shadow(remap = false)
	private Identifier fontId;

	@Inject(method = "toMutableText()Lorg/mtr/mapping/holder/MutableText;", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
	private void emtra$cachedMutableTextHead(CallbackInfoReturnable<MutableText> cir) {
		final MutableText cached = DisplayTextCache.tryGetJcmText(content, fontId);
		if (cached != null) {
			cir.setReturnValue(cached);
		}
	}

	@Inject(method = "toMutableText()Lorg/mtr/mapping/holder/MutableText;", at = @At("RETURN"), require = 0, remap = false)
	private void emtra$cachedMutableTextReturn(CallbackInfoReturnable<MutableText> cir) {
		DisplayTextCache.putJcmText(content, fontId, cir.getReturnValue());
	}
}
