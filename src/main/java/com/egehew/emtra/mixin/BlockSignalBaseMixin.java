package com.egehew.emtra.mixin;

import com.egehew.emtra.signal.mc.LinkedSignalHeads;
import com.egehew.emtra.duck.IMtrSignalLink;
import org.mtr.mapping.holder.CompoundTag;
import org.mtr.mod.block.BlockSignalBase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Persists linked EMTRA Signal Box coordinates on MTR's signal lamp / semaphore block entities. */
@Mixin(value = BlockSignalBase.BlockEntityBase.class, remap = false)
public abstract class BlockSignalBaseMixin implements IMtrSignalLink {

	@Unique
	private static final String EMTRA_KEY_BOX_1 = "emtra_signal_box_1";
	@Unique
	private static final String EMTRA_KEY_BOX_2 = "emtra_signal_box_2";

	@Unique
	private long emtra$linkedBox1 = IMtrSignalLink.NO_LINK;
	@Unique
	private long emtra$linkedBox2 = IMtrSignalLink.NO_LINK;

	@Override
	public long emtra$getLinkedSignalBox(boolean isBackSide) {
		return isBackSide ? emtra$linkedBox2 : emtra$linkedBox1;
	}

	@Override
	public void emtra$setLinkedSignalBox(boolean isBackSide, long blockPosLong) {
		if (isBackSide) {
			emtra$linkedBox2 = blockPosLong;
		} else {
			emtra$linkedBox1 = blockPosLong;
		}
		LinkedSignalHeads.update(this);
	}

	@Inject(method = "readCompoundTag", at = @At("TAIL"))
	private void emtra$readLinkedBoxes(CompoundTag compoundTag, CallbackInfo ci) {
		emtra$linkedBox1 = compoundTag.contains(EMTRA_KEY_BOX_1) ? compoundTag.getLong(EMTRA_KEY_BOX_1) : IMtrSignalLink.NO_LINK;
		emtra$linkedBox2 = compoundTag.contains(EMTRA_KEY_BOX_2) ? compoundTag.getLong(EMTRA_KEY_BOX_2) : IMtrSignalLink.NO_LINK;
		LinkedSignalHeads.update(this);
	}

	@Inject(method = "writeCompoundTag", at = @At("TAIL"))
	private void emtra$writeLinkedBoxes(CompoundTag compoundTag, CallbackInfo ci) {
		if (emtra$linkedBox1 != IMtrSignalLink.NO_LINK) {
			compoundTag.putLong(EMTRA_KEY_BOX_1, emtra$linkedBox1);
		}
		if (emtra$linkedBox2 != IMtrSignalLink.NO_LINK) {
			compoundTag.putLong(EMTRA_KEY_BOX_2, emtra$linkedBox2);
		}
	}
}
