package com.egehew.emtra.render.mixin;

import com.egehew.emtra.duck.IMtrSignalLink;
import com.egehew.emtra.render.SignalLampResolver;
import com.egehew.emtra.signal.SignalAspectConfig;
import com.egehew.emtra.signal.SignalHead;
import com.egehew.emtra.signal.SignalState;
import com.egehew.emtra.signal.mc.client.EmtraSignalClientCache;
import org.mtr.mapping.holder.BlockPos;
import org.mtr.mapping.holder.World;
import org.mtr.mapping.mapper.GraphicsHolder;
import org.mtr.mod.block.BlockSignalBase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

/** Keep MAGIC's original OBJ housing, mast and lens geometry. Its two lamp loops run synchronously. */
@Pseudo
@Mixin(targets = "org.justnoone.jme.client.render.RenderMagicSignal", remap = false)
public abstract class MagicSignalRendererMixin {
	@Unique private static final String EMTRA_RENDER = "render(Lorg/justnoone/jme/block/BlockMagicSignal$BlockEntity;FLorg/mtr/mapping/mapper/GraphicsHolder;II)V";
	@Unique private static final String EMTRA_LAMP = "Lorg/justnoone/jme/client/render/RenderMagicSignal;renderLamp(Ljava/lang/String;Ljava/lang/String;ZLorg/mtr/mod/render/StoredMatrixTransformations;I)V";
	@Unique private static SignalHead emtra$head;
	@Unique private static SignalAspectConfig.LampColor[] emtra$lamps;
	@Unique private static long emtra$time;
	@Unique private static int emtra$aspect;

	@Inject(method = EMTRA_RENDER, at = @At("HEAD"), require = 0)
	private void emtra$beginSignal(@Coerce Object raw, float delta, GraphicsHolder graphics, int light, int overlay, CallbackInfo ci) {
		emtra$lamps = null;
		if (!EmtraSignalClientCache.isActive() || !(raw instanceof BlockSignalBase.BlockEntityBase entity)) return;
		final World world = entity.getWorld2();
		if (world == null) return;
		final BlockPos pos = entity.getPos2();
		final long box = SignalLampResolver.resolveLinkedBox(world, pos, entity, false);
		if (box == IMtrSignalLink.NO_LINK) return;
		emtra$head = SignalHead.detect(world.getBlockState(pos).getBlock().data);
		if (!emtra$head.magic()) return;
		final SignalState state = SignalLampResolver.resolveBoxState(world, box);
		emtra$time = System.currentTimeMillis();
		emtra$aspect = state.toMtrAspect(emtra$time);
		emtra$lamps = SignalLampResolver.forHead(SignalLampResolver.resolveAspectConfig(world, box), emtra$head).getSlotsFor(state);
	}

	@ModifyArg(method = EMTRA_RENDER, at = @At(value = "INVOKE",
			target = "Lorg/justnoone/jme/block/BlockMagicSignal$BlockEntity;checkForRedstoneUpdate(ILorg/mtr/libraries/it/unimi/dsi/fastutil/objects/ObjectArrayList;Lorg/mtr/libraries/it/unimi/dsi/fastutil/objects/ObjectArrayList;)V"),
			index = 0, require = 0)
	private int emtra$redstone(int original) {
		if (emtra$lamps == null) return original;
		return emtra$aspect > 0 && emtra$aspect < 4 ? (4 - emtra$aspect) * 5 : 0;
	}

	@ModifyArgs(method = EMTRA_RENDER, at = @At(value = "INVOKE", target = EMTRA_LAMP), require = 0)
	private void emtra$pt4(Args args) {
		emtra$applyLamp(args);
	}

	@ModifyArgs(method = "renderGerman", at = @At(value = "INVOKE", target = EMTRA_LAMP), require = 0)
	private static void emtra$german(Args args) {
		emtra$applyLamp(args);
	}

	@Unique
	private static void emtra$applyLamp(Args args) {
		if (emtra$lamps == null) return;
		final int slot = emtra$head.magicSlot(args.get(0), args.get(1));
		if (slot < 0) return;
		final SignalAspectConfig.LampColor lamp = emtra$lamps[slot];
		args.set(2, lamp.isLitAt(emtra$time));
		if (lamp != SignalAspectConfig.LampColor.OFF) args.set(1, lamp.magicTexture());
	}

	@Inject(method = EMTRA_RENDER, at = @At("RETURN"), require = 0)
	private void emtra$endSignal(CallbackInfo ci) {
		emtra$lamps = null;
	}
}
