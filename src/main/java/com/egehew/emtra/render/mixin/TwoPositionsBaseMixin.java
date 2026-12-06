package com.egehew.emtra.render.mixin;

import org.mtr.core.data.Position;
import org.mtr.core.data.TwoPositionsBase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Replaces TwoPositionsBase.getHexIdRaw's 6x String.format("%16s", Long.toHexString(...)).replace(' ', '0').toUpperCase()
 * + String.format("%s-%s-%s-%s-%s-%s", ...) with a single char[] pass.
 */
@Mixin(value = TwoPositionsBase.class, remap = false)
public abstract class TwoPositionsBaseMixin {

	@Unique
	private static final char[] EMTRA$HEX = "0123456789ABCDEF".toCharArray();

	@Inject(method = "getHexIdRaw", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
	private static void emtra$fastHexIdRaw(Position pos1, Position pos2, CallbackInfoReturnable<String> cir) {
		final char[] out = new char[101]; // 6 * 16 + 5 hyphens
		emtra$writeHex16(pos1.getX(), out, 0);
		out[16] = '-';
		emtra$writeHex16(pos1.getY(), out, 17);
		out[33] = '-';
		emtra$writeHex16(pos1.getZ(), out, 34);
		out[50] = '-';
		emtra$writeHex16(pos2.getX(), out, 51);
		out[67] = '-';
		emtra$writeHex16(pos2.getY(), out, 68);
		out[84] = '-';
		emtra$writeHex16(pos2.getZ(), out, 85);
		cir.setReturnValue(new String(out));
	}

	@Unique
	private static void emtra$writeHex16(long value, char[] out, int offset) {
		for (int i = 15; i >= 0; i--) {
			out[offset + i] = EMTRA$HEX[(int) (value & 0xF)];
			value >>>= 4;
		}
	}
}
