package com.egehew.emtra.duck;

import com.egehew.emtra.data.SidingMufflerConfig;

/** Duck interface on {@code SidingSchema} and {@code VehicleExtraDataSchema} for per-siding muffler settings. */
public interface ISidingMufflerConfig {

	SidingMufflerConfig emtra$getMufflerConfig();

	void emtra$setMufflerConfig(SidingMufflerConfig config);

	default boolean emtra$consumeMufflerDirty() {
		return false;
	}
}
