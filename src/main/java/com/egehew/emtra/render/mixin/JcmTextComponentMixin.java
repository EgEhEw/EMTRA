package com.egehew.emtra.render.mixin;

import com.egehew.emtra.render.DisplayTextCache;
import org.mtr.mapping.holder.MutableText;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Uses {@link DisplayTextCache#getWidth(MutableText)} in JCM's {@code TextComponent.drawText}. */
@Pseudo
@Mixin(targets = "com.lx862.jcm.mod.data.pids.preset.components.base.TextComponent", remap = false)
public abstract class JcmTextComponentMixin {

	@Redirect(
			method = "drawText(Lorg/mtr/mapping/mapper/GraphicsHolder;Lorg/mtr/mapping/mapper/GuiDrawing;Lorg/mtr/mapping/holder/Direction;Lcom/lx862/jcm/mod/render/text/TextInfo;)V",
			at = @At(value = "INVOKE", target = "Lorg/mtr/mapping/mapper/GraphicsHolder;getTextWidth(Lorg/mtr/mapping/holder/MutableText;)I", remap = false),
			require = 0,
			remap = false
	)
	private int emtra$cachedTextWidth(MutableText text) {
		return DisplayTextCache.getWidth(text);
	}
}
