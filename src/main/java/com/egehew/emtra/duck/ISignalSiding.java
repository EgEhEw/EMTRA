package com.egehew.emtra.duck;

import org.mtr.core.data.Vehicle;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArraySet;

/** Always-applied duck interface on {@code Siding} to iterate vehicles (independent of MAGIC routing). */
public interface ISignalSiding {
	ObjectArraySet<Vehicle> emtra$sigGetVehicles();
}
