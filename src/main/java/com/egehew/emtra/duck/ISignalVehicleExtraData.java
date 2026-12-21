package com.egehew.emtra.duck;

/** Always-applied duck interface on {@code VehicleExtraData} exposing repeat indices and total distance. */
public interface ISignalVehicleExtraData {
	int emtra$sigGetRepeatIndex1();
	int emtra$sigGetRepeatIndex2();
	double emtra$sigGetTotalDistance();
	boolean emtra$sigDoorOverride();
}
