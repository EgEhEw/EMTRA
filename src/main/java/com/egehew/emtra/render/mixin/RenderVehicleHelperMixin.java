package com.egehew.emtra.render.mixin;

import org.mtr.mod.render.RenderVehicleHelper;
import org.spongepowered.asm.mixin.Mixin;

/** Marker for DoorLoopPatch. Cancelling at HEAD would also skip other mods' return hooks. */
@Mixin(value = RenderVehicleHelper.class, remap = false)
public abstract class RenderVehicleHelperMixin {
}
