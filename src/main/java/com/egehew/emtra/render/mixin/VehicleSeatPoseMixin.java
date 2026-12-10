package com.egehew.emtra.render.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

@Pseudo
@Mixin(targets = {"net.minecraft.client.model.HumanoidModel", "net.minecraft.client.render.entity.model.BipedEntityModel",
		"net.minecraft.class_572"}, remap = false)
public abstract class VehicleSeatPoseMixin {
}
