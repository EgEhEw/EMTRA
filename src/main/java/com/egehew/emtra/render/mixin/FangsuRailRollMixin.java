package com.egehew.emtra.render.mixin;

import com.egehew.emtra.render.EmtraClientConfig;
import com.egehew.emtra.render.RolledQuadCache;

import org.mtr.mapping.holder.ClientWorld;
import org.mtr.mapping.holder.MinecraftClient;
import org.mtr.mod.client.MinecraftClientData;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Keep FangSu's frameRolledRails for at most one tick. Always run its car, bogie and camera resets first. */
@Pseudo
@Mixin(targets = "com.fangsu.render.RailRollRenderHelper", remap = false)
public abstract class FangsuRailRollMixin {
	@Unique private static Object emtra$lastWorld;
	@Unique private static MinecraftClientData emtra$lastData;
	@Unique private static int emtra$lastSize;
	@Unique private static long emtra$lastTick;
	@Unique private static long emtra$lastScan;

	private static final String ROTATE = "buildRotatedQuad(Lcom/fangsu/render/RailRollRenderHelper$RollFrame;DDDDDDDDDDDD)[D";

	@Inject(method = ROTATE, at = @At("HEAD"), cancellable = true, require = 0, remap = false)
	private static void emtra$reuseRotation(@Coerce Object frame, double x1, double y1, double z1, double x2, double y2, double z2,
			double x3, double y3, double z3, double x4, double y4, double z4, CallbackInfoReturnable<double[]> cir) {
		if (!EmtraClientConfig.RENDER_OPTIMIZATIONS) return;
		double[] quad = RolledQuadCache.lookup(frame, x1, y1, z1, x2, y2, z2, x3, y3, z3, x4, y4, z4);
		if (quad != null) cir.setReturnValue(quad);
	}

	@Inject(method = ROTATE, at = @At("RETURN"), require = 0, remap = false)
	private static void emtra$saveRotation(CallbackInfoReturnable<double[]> cir) {
		if (EmtraClientConfig.RENDER_OPTIMIZATIONS) RolledQuadCache.save(cir.getReturnValue());
	}

	@Inject(method = "beginVehicleFrame()V", cancellable = true, require = 0, remap = false,
			at = @At(value = "FIELD", opcode = Opcodes.PUTSTATIC, shift = At.Shift.AFTER,
					target = "Lcom/fangsu/render/RailRollRenderHelper;pendingBogieCarPositionAndRotation:Lorg/mtr/mod/render/PositionAndRotation;"))
	private static void emtra$reuseRolledRails(CallbackInfo ci) {
		final MinecraftClientData data = MinecraftClientData.getInstance();
		final ClientWorld world = MinecraftClient.getInstance().getWorldMapped();
		if (!EmtraClientConfig.RENDER_OPTIMIZATIONS || world == null || data == null) {
			emtra$lastData = null;
			emtra$lastWorld = null;
			return;
		}
		final long now = System.nanoTime();
		final long tick = world.getTime();
		final int size = data.railWrapperList.size();
		if (data == emtra$lastData && world.data == emtra$lastWorld && size == emtra$lastSize
				&& tick == emtra$lastTick && now - emtra$lastScan < 50_000_000L) {
			ci.cancel();
			return;
		}
		emtra$lastWorld = world.data;
		emtra$lastData = data;
		emtra$lastSize = size;
		emtra$lastTick = tick;
		emtra$lastScan = now;
	}
}
