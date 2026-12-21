package com.egehew.emtra.render.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

@Pseudo
@Mixin(targets = {"net.minecraft.client.player.RemotePlayer", "net.minecraft.client.network.OtherClientPlayerEntity",
		"net.minecraft.class_745"}, remap = false)
public abstract class RemotePlayerRideMixin {
}
