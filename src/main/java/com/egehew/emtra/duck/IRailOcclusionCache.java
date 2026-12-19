package com.egehew.emtra.duck;

/**
 * Duck interface applied to {@code org.mtr.mod.client.MinecraftClientData$RailWrapper} so precomputed
 * rail curve occlusion samples live directly on the wrapper with zero map lookups and automatic GC.
 */
public interface IRailOcclusionCache {
	Object emtra$getOcclusionSamples();

	void emtra$setOcclusionSamples(Object samples);

	long emtra$getUncullEpoch();

	void emtra$setUncullEpoch(long epoch);

	long emtra$getLastVisibleNanos();

	void emtra$setLastVisibleNanos(long nanos);
}
