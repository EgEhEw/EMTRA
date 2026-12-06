package com.egehew.emtra.render.mixin;

import org.mtr.mapping.render.batch.BatchManager;
import org.mtr.mapping.mapper.OptimizedRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = OptimizedRenderer.class, remap = false)
public interface OptimizedRendererAccessor {

	@Accessor(value = "batchManager", remap = false)
	BatchManager emtra$batchManager();
}
