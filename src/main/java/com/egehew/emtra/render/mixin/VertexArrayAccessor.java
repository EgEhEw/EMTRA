package com.egehew.emtra.render.mixin;

import org.mtr.mapping.render.object.VertexArray;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** MTR's texture variants wrap the same OpenGL vertex array in different Java objects. */
@Mixin(value = VertexArray.class, remap = false)
public interface VertexArrayAccessor {
	@Accessor(value = "id", remap = false)
	int emtra$vaoId();
}
