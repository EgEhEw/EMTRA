package com.egehew.emtra.render.mixin;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.mtr.mapping.render.batch.BatchManager;
import org.mtr.mapping.render.batch.MaterialProperties;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import com.egehew.emtra.render.BatchManagerExt;
import com.egehew.emtra.render.MtrInstancer;

/**
 * BatchManager.drawBatch runs list.forEach(RenderCall::draw) for every material batch.
 * Calls that share a vertex array (the same rail/model part) are collapsed into one instanced draw.
 */
@Mixin(value = BatchManager.class, remap = false)
public abstract class BatchDrawMixin implements BatchManagerExt {

	@Shadow @Final @SuppressWarnings("rawtypes") private Map opaqueBatches;
	@Shadow @Final @SuppressWarnings("rawtypes") private Map cutoutBatches;
	@Shadow @Final @SuppressWarnings("rawtypes") private Map translucentBatches;

	@Override
	@SuppressWarnings({"rawtypes", "unchecked"})
	public List emtra$batchList(MaterialProperties mp) {
		final Map map = mp.translucent ? translucentBatches : mp.cutoutHack ? cutoutBatches : opaqueBatches;
		List list = (List) map.get(mp);
		if (list == null) {
			list = new ArrayList();
			map.put(mp, list);
		}
		return list;
	}

	@Redirect(method = "lambda$drawBatch$2",
			  at = @At(value = "INVOKE", target = "Ljava/util/List;forEach(Ljava/util/function/Consumer;)V", remap = false),
			  require = 0, remap = false)
	@SuppressWarnings({"rawtypes", "unchecked"})
	private static void emtra$instanced(List list, Consumer action) {
		if (!MtrInstancer.drawAll(list)) list.forEach(action);
	}
}
