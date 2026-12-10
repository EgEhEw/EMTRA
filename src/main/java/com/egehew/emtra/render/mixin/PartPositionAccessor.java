package com.egehew.emtra.render.mixin;

import org.mtr.mod.generated.resource.PartPositionSchema;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = PartPositionSchema.class, remap = false)
public interface PartPositionAccessor {
	@Accessor("x")
	double emtra$x();

	@Accessor("y")
	double emtra$y();

	@Accessor("z")
	double emtra$z();
}
