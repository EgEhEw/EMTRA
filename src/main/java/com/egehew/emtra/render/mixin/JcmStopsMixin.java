package com.egehew.emtra.render.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

/** Marker for the optional FangSu passenger interchange filter merged into JCM. */
@Pseudo
@Mixin(targets = "com.lx862.mtrscripting.mod.impl.mtr.vehicle.VehicleDataCache", remap = false)
public abstract class JcmStopsMixin {
}
