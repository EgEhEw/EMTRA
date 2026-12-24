package com.egehew.emtra.render.mixin;

import com.egehew.emtra.render.EmtraClientConfig;
import com.egehew.emtra.render.PoseAccess;
import com.egehew.emtra.render.RailRenderCache;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.mapping.holder.Vector3d;
import org.mtr.mapping.mapper.GraphicsHolder;
import org.mtr.mod.render.StoredMatrixTransformations;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Consumer;

/**
 * A single train car's StoredMatrixTransformations is re-executed by dozens of model parts, displays,
 * JCM scripts, and passenger panels within the same frame. Bake the local pose and normal matrices once
 * per frame (and pass) so subsequent parts multiply by the baked matrices instead of re-evaluating
 * trigonometry and rotation lambdas.
 */
@Mixin(value = StoredMatrixTransformations.class, remap = false)
public abstract class StoredMatrixTransformationsMixin {

	@Shadow @Final public boolean useDefaultOffset;
	@Shadow @Final private ObjectArrayList<Consumer<GraphicsHolder>> transformations;
	@Shadow @Final private double initialTranslateX;
	@Shadow @Final private double initialTranslateY;
	@Shadow @Final private double initialTranslateZ;

	@Unique private static final Matrix4f EMTRA$SAVED_POSE = new Matrix4f();
	@Unique private static final Matrix3f EMTRA$SAVED_NORMAL = new Matrix3f();
	@Unique private static final Matrix4f EMTRA$INV_POSE = new Matrix4f();
	@Unique private static final Matrix3f EMTRA$INV_NORMAL = new Matrix3f();
	@Unique private static boolean emtra$baking;

	@Unique private Matrix4f emtra$bakedPose;
	@Unique private Matrix3f emtra$bakedNormal;
	@Unique private int emtra$bakedCount = -1;
	@Unique private long emtra$bakedFrame = -1;
	@Unique private boolean emtra$bakedShadow;
	@Unique private boolean emtra$unbakeable;

	@Inject(method = "add(Ljava/util/function/Consumer;)V", at = @At("TAIL"), require = 0, remap = false)
	private void emtra$invalidateOnAdd(Consumer<GraphicsHolder> consumer, CallbackInfo ci) {
		emtra$bakedCount = -1;
		emtra$unbakeable = false;
	}

	@Inject(method = "add(Lorg/mtr/mod/render/StoredMatrixTransformations;)V", at = @At("TAIL"), require = 0, remap = false)
	private void emtra$invalidateOnAddAll(StoredMatrixTransformations other, CallbackInfo ci) {
		emtra$bakedCount = -1;
		emtra$unbakeable = false;
	}

	@Inject(method = "transform(Lorg/mtr/mapping/mapper/GraphicsHolder;Lorg/mtr/mapping/holder/Vector3d;)V",
			at = @At("HEAD"), cancellable = true, require = 0, remap = false)
	private void emtra$transformBaked(GraphicsHolder graphicsHolder, Vector3d offset, CallbackInfo ci) {
		if (!EmtraClientConfig.RENDER_OPTIMIZATIONS || emtra$unbakeable) return;
		final int size = transformations.size();
		if (size == 0) return;
		final long frame = RailRenderCache.currentFrameId();
		if (frame == 0) return;
		final boolean shadow = RailRenderCache.isShadowPass();

		if (emtra$bakedFrame == frame && emtra$bakedShadow == shadow && emtra$bakedCount == size && emtra$bakedPose != null) {
			graphicsHolder.push();
			final Object entry = PoseAccess.last(graphicsHolder);
			final Matrix4f pose = PoseAccess.poseOf(entry);
			final Matrix3f normal = PoseAccess.normalOf(entry);
			if (pose != null && normal != null) {
				if (useDefaultOffset) {
					pose.translate(
							(float) (initialTranslateX - offset.getXMapped()),
							(float) (initialTranslateY - offset.getYMapped()),
							(float) (initialTranslateZ - offset.getZMapped()));
				}
				pose.mul(emtra$bakedPose);
				normal.mul(emtra$bakedNormal);
				ci.cancel();
				return;
			}
			graphicsHolder.pop();
			return;
		}

		if (emtra$baking) return;

		graphicsHolder.push();
		final Object entry = PoseAccess.last(graphicsHolder);
		final Matrix4f pose = PoseAccess.poseOf(entry);
		final Matrix3f normal = PoseAccess.normalOf(entry);
		if (pose == null || normal == null) {
			graphicsHolder.pop();
			return;
		}
		if (useDefaultOffset) {
			pose.translate(
					(float) (initialTranslateX - offset.getXMapped()),
					(float) (initialTranslateY - offset.getYMapped()),
					(float) (initialTranslateZ - offset.getZMapped()));
		}
		EMTRA$SAVED_POSE.set(pose);
		EMTRA$SAVED_NORMAL.set(normal);
		emtra$baking = true;
		try {
			for (int i = 0; i < size; i++) {
				transformations.get(i).accept(graphicsHolder);
			}
		} finally {
			emtra$baking = false;
		}

		if (PoseAccess.last(graphicsHolder) == entry) {
			EMTRA$SAVED_POSE.invert(EMTRA$INV_POSE);
			EMTRA$SAVED_NORMAL.invert(EMTRA$INV_NORMAL);
			if (EMTRA$INV_POSE.isFinite() && EMTRA$INV_NORMAL.isFinite()) {
				if (emtra$bakedPose == null) {
					emtra$bakedPose = new Matrix4f();
					emtra$bakedNormal = new Matrix3f();
				}
				EMTRA$INV_POSE.mul(pose, emtra$bakedPose);
				EMTRA$INV_NORMAL.mul(normal, emtra$bakedNormal);
				if (emtra$bakedPose.isFinite() && emtra$bakedNormal.isFinite()) {
					emtra$bakedFrame = frame;
					emtra$bakedShadow = shadow;
					emtra$bakedCount = size;
				} else {
					emtra$unbakeable = true;
				}
			} else {
				emtra$unbakeable = true;
			}
		} else {
			emtra$unbakeable = true;
		}
		ci.cancel();
	}
}
