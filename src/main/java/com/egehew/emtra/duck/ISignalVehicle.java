package com.egehew.emtra.duck;

import org.mtr.core.data.TransportMode;

/** Always-applied duck interface on {@code Vehicle} for EMTRA's signal engine (independent of MAGIC routing). */
public interface ISignalVehicle {
	double emtra$sigGetRailProgress();
	double emtra$sigGetSpeed();
	TransportMode emtra$sigGetTransportMode();
	boolean emtra$sigIsCurrentlyManual();
	double emtra$sigGetPathStoppingPoint();
	void emtra$sigClearStoppingCooldown();
}
