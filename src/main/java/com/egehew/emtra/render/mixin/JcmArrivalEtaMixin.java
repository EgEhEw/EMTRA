package com.egehew.emtra.render.mixin;

import com.egehew.emtra.render.EmtraClientConfig;
import org.mtr.mapping.holder.MutableText;
import org.mtr.mapping.mapper.TextHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.text.SimpleDateFormat;
import java.util.Date;

/** JCM still selects the live arrival, language and unit. TextInfo only reads getString() from the result. */
@Pseudo
@Mixin(targets = "com.lx862.jcm.mod.data.pids.preset.components.ArrivalETAComponent", remap = false)
public abstract class JcmArrivalEtaMixin {
	@Unique private String emtra$key;
	@Unique private int emtra$value;
	@Unique private MutableText emtra$text;
	@Unique private long emtra$time;
	@Unique private String emtra$formatted;

	@Redirect(method = "render", at = @At(value = "INVOKE",
			target = "Lcom/lx862/jcm/mod/util/TextUtil;translatable(Ljava/lang/String;[Ljava/lang/Object;)Lorg/mtr/mapping/holder/MutableText;"),
			require = 0, remap = false)
	private MutableText emtra$eta(String key, Object[] args) {
		if (!EmtraClientConfig.RENDER_OPTIMIZATIONS || args.length != 1 || !(args[0] instanceof Integer value)) {
			return TextHelper.translatable(key, args);
		}
		if (emtra$text == null || value != emtra$value || !key.equals(emtra$key)) {
			emtra$text = TextHelper.translatable(key, args);
			emtra$key = key;
			emtra$value = value;
		}
		return emtra$text;
	}

	@Redirect(method = "render", at = @At(value = "INVOKE",
			target = "Ljava/text/SimpleDateFormat;format(Ljava/util/Date;)Ljava/lang/String;"), require = 0, remap = false)
	private String emtra$absoluteEta(SimpleDateFormat format, Date date) {
		if (!EmtraClientConfig.RENDER_OPTIMIZATIONS) return format.format(date);
		if (emtra$formatted == null || date.getTime() != emtra$time) {
			emtra$formatted = format.format(date);
			emtra$time = date.getTime();
		}
		return emtra$formatted;
	}
}
