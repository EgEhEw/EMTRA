package com.egehew.emtra.render;

import org.mtr.mapping.holder.Box;
import org.mtr.mod.resource.PartCondition;

import java.util.List;

public interface VehicleSeatPart {

	List<Box> emtra$seatBoxes();

	PartCondition emtra$seatCondition();
}
