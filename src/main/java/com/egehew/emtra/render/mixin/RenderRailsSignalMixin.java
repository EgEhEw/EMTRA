package com.egehew.emtra.render.mixin;

import com.egehew.emtra.signal.mc.ItemSignalBox;
import com.egehew.emtra.signal.mc.ItemSignalLinker;
import com.egehew.emtra.signal.mc.client.EmtraSignalClientCache;
import com.egehew.emtra.signal.mc.client.EmtraSignalOverlayRenderer;
import org.mtr.core.data.Rail;
import org.mtr.mapping.holder.ClientPlayerEntity;
import org.mtr.mapping.holder.ClientWorld;
import org.mtr.mapping.holder.ItemStack;
import org.mtr.mod.Items;
import org.mtr.mod.render.RenderRails;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Hooks EMTRA's Create-style signal track visualization and targeting overlays into MTR's {@link RenderRails}. */
@Mixin(value = RenderRails.class, remap = false)
public abstract class RenderRailsSignalMixin {

	@Inject(method = "isHoldingRailRelated", at = @At("RETURN"), cancellable = true, require = 0, remap = false)
	private static void emtra$holdingSignalTool(ClientPlayerEntity player, CallbackInfoReturnable<Boolean> cir) {
		if (cir.getReturnValue() || player == null) {
			return;
		}
		final ItemStack main = player.getMainHandStack();
		final ItemStack off = player.getOffHandStack();
		if (main.getItem().data instanceof ItemSignalBox
				|| main.getItem().data instanceof ItemSignalLinker
				|| main.getItem().equals(Items.BRUSH.get())
				|| off.getItem().data instanceof ItemSignalBox
				|| off.getItem().data instanceof ItemSignalLinker
				|| off.getItem().equals(Items.BRUSH.get())) {
			cir.setReturnValue(true);
		}
	}

	@Inject(method = "renderSignalsStandard", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
	private static void emtra$hideOldMtrSignalStripes(ClientWorld clientWorld, Rail rail, CallbackInfo ci) {
		if (EmtraSignalClientCache.isActive()) {
			ci.cancel();
		}
	}

	@Inject(method = "render", at = @At("TAIL"), require = 0, remap = false)
	private static void emtra$renderCreateSignalOverlay(CallbackInfo ci) {
		EmtraSignalOverlayRenderer.render();
	}
}
