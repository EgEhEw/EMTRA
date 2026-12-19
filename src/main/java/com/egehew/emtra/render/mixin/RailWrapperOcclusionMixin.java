package com.egehew.emtra.render.mixin;

import com.egehew.emtra.duck.IRailOcclusionCache;
import org.mtr.mod.client.MinecraftClientData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** Stores precomputed 1D rail curve occlusion samples directly on MTR's {@code RailWrapper}. */
@Mixin(value = MinecraftClientData.RailWrapper.class, remap = false)
public abstract class RailWrapperOcclusionMixin implements IRailOcclusionCache {

	@Unique
	private volatile Object emtra$occlusionSamples;
	@Unique
	private volatile long emtra$uncullEpoch;
	@Unique
	private long emtra$lastVisibleNanos;

	@Override
	public Object emtra$getOcclusionSamples() {
		return emtra$occlusionSamples;
	}

	@Override
	public void emtra$setOcclusionSamples(Object samples) {
		emtra$occlusionSamples = samples;
	}

	@Override
	public long emtra$getUncullEpoch() {
		return emtra$uncullEpoch;
	}

	@Override
	public void emtra$setUncullEpoch(long epoch) {
		emtra$uncullEpoch = epoch;
	}

	@Override
	public long emtra$getLastVisibleNanos() {
		return emtra$lastVisibleNanos;
	}

	@Override
	public void emtra$setLastVisibleNanos(long nanos) {
		emtra$lastVisibleNanos = nanos;
	}
}
