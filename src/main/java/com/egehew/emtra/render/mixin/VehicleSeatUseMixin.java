package com.egehew.emtra.render.mixin;

import com.egehew.emtra.render.VehicleSeats;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = {"net.minecraft.client.Minecraft", "net.minecraft.client.MinecraftClient", "net.minecraft.class_310"}, remap = false)
public abstract class VehicleSeatUseMixin {

	@Inject(method = {"handleKeybinds()V", "m_91279_()V", "handleInputEvents()V", "method_1508()V"}, at = @At("HEAD"), require = 1)
	private void emtra$resetSeatUse(CallbackInfo ci) {
		VehicleSeats.resetUseAfterRelease();
	}

	@Inject(method = {"startUseItem()V", "m_91277_()V", "doItemUse()V", "method_1583()V"}, at = @At("HEAD"), cancellable = true, require = 1)
	private void emtra$useVehicleSeat(CallbackInfo ci) {
		if (VehicleSeats.useSeat()) ci.cancel();
	}
}
