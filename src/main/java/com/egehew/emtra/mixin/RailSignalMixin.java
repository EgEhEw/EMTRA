package com.egehew.emtra.mixin;

import com.egehew.emtra.duck.IRailEndpoints;
import org.mtr.core.data.Position;
import org.mtr.core.data.Rail;
import org.mtr.core.generated.data.RailSchema;
import org.mtr.core.serializer.ReaderBase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(value = Rail.class, remap = false)
public abstract class RailSignalMixin extends RailSchema implements IRailEndpoints {

	protected RailSignalMixin(ReaderBase readerBase) {
		super(readerBase);
	}

	@Shadow
	private boolean reversePositions;

	@Override
	public Position emtra$getOrderedPos1() {
		return reversePositions ? position2 : position1;
	}

	@Override
	public Position emtra$getOrderedPos2() {
		return reversePositions ? position1 : position2;
	}
}
