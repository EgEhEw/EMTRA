package com.egehew.emtra.duck;

/** Duck accessor exposing {@code PersistentVehicleData} smoothing & occlusion hysteresis state without reflection. */
public interface IPersistentVehicleData {
	double emtra$getRailProgressSmoothingAdjustment();

	void emtra$applyCarVisibility(int carIndex, boolean testedVisible, long nowNanos);

	boolean emtra$isDoorChanging();
}
