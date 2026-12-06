package com.egehew.emtra.render.mixin;

import org.mtr.mapping.mapper.OptimizedModel;
import org.mtr.mapping.render.object.VertexArray;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;

@Mixin(value = OptimizedModel.class, remap = false)
public interface OptimizedModelAccessor {

	@Accessor(value = "uploadedParts", remap = false)
	List<VertexArray> emtra$uploadedParts();
}
