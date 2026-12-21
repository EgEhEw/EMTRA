package com.egehew.emtra.render;

import java.util.List;
import java.util.function.Predicate;

public final class PassengerStops {
	private PassengerStops() {}

	/** Keep FangSu's original predicate and short circuit. Stop data can change between calls. */
	public static <T> boolean allMatch(List<T> stops, Predicate<T> normal) {
		if (!EmtraClientConfig.RENDER_OPTIMIZATIONS) return stops.stream().allMatch(normal);
		for (int i = 0, n = stops.size(); i < n; i++) {
			if (!normal.test(stops.get(i))) return false;
		}
		return true;
	}
}
