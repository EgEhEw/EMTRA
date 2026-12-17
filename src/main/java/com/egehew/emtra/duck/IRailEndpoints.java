package com.egehew.emtra.duck;

import org.mtr.core.data.Position;

/** Exposes canonical ordered endpoints of an MTR {@code Rail} (pos1 <= pos2). */
public interface IRailEndpoints {
	Position emtra$getOrderedPos1();
	Position emtra$getOrderedPos2();
}
