package com.egehew.emtra.render.mixin;

import com.egehew.emtra.render.PoseAccess;
import com.egehew.emtra.render.RailRenderCache;
import org.joml.Matrix4f;
import org.mtr.mapping.mapper.GraphicsHolder;
import org.mtr.mapping.mapper.OptimizedModel;
import org.mtr.mapping.mapper.OptimizedRenderer;
import org.mtr.mapping.render.batch.BatchManager;
import org.mtr.mapping.render.object.VertexArray;
import org.mtr.mapping.render.vertex.VertexAttributeState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Mixin(value = OptimizedRenderer.class, remap = false)
public abstract class OptimizedRendererMixin {

	@Inject(method = "queue(Lorg/mtr/mapping/mapper/OptimizedModel;Lorg/mtr/mapping/mapper/GraphicsHolder;II)V", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
	private void emtra$captureQueue(OptimizedModel model, GraphicsHolder graphicsHolder, int color, int light, CallbackInfo ci) {
		if (RailRenderCache.onQueue((OptimizedRenderer) (Object) this, model, graphicsHolder, color, light)) {
			ci.cancel();
			return;
		}
		final Matrix4f pose = PoseAccess.pose(graphicsHolder);
		if (pose != null && model != null) {
			final BatchManager batchManager = ((OptimizedRendererAccessor) (Object) this).emtra$batchManager();
			final List<VertexArray> parts = ((OptimizedModelAccessor) (Object) model).emtra$uploadedParts();
			final VertexAttributeState state = new VertexAttributeState(color, light, new org.mtr.mapping.holder.Matrix4f(new Matrix4f(pose)));
			for (int i = 0, n = parts.size(); i < n; i++) {
				batchManager.queue(parts.get(i), state);
			}
			ci.cancel();
		}
	}
}
