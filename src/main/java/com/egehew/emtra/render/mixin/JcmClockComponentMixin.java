package com.egehew.emtra.render.mixin;

import com.egehew.emtra.render.JcmClockFormat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Pseudo
@Mixin(targets = "com.lx862.jcm.mod.data.pids.preset.components.ClockComponent", remap = false)
public abstract class JcmClockComponentMixin {
	@Redirect(method = "render", at = @At(value = "INVOKE",
			target = "Ljava/lang/String;format(Ljava/lang/String;[Ljava/lang/Object;)Ljava/lang/String;"),
			require = 0, remap = false)
	private String emtra$formatClock(String pattern, Object[] args) {
		return JcmClockFormat.format(pattern, args);
	}
}
