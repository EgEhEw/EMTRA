package com.egehew.emtra.data;

import org.mtr.core.data.Data;
import org.mtr.core.data.PathData;
import org.mtr.core.serializer.JsonReader;
import org.mtr.libraries.com.google.gson.JsonObject;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;

import java.util.List;

/** Copies and splices generated alternate-platform detours without corrupting repeating loops or stopping patterns. */
public final class RoutingPathData {

	private RoutingPathData() {
	}

	public static final class SpliceResult {
		public final ObjectArrayList<PathData> path;
		public final long repeatIndex1;
		public final long repeatIndex2;
		public final double totalDistance;

		public SpliceResult(ObjectArrayList<PathData> path, long repeatIndex1, long repeatIndex2, double totalDistance) {
			this.path = path;
			this.repeatIndex1 = repeatIndex1;
			this.repeatIndex2 = repeatIndex2;
			this.totalDistance = totalDistance;
		}
	}

	public static int findPlatformIndex(List<PathData> path, int fromIndex, long platformId) {
		for (int i = fromIndex; i < path.size(); i++) {
			if (path.get(i).getSavedRailBaseId() == platformId) {
				return i;
			}
		}
		return -1;
	}

	public static int findPlatformEnd(List<PathData> path, int platformIndex) {
		int endIndex = platformIndex;
		while (endIndex + 1 < path.size() && path.get(endIndex + 1).getSavedRailBaseId() == path.get(platformIndex).getSavedRailBaseId()) {
			endIndex++;
		}
		return endIndex;
	}

	public static boolean hasPlatformAfter(List<PathData> path, int index, Data data) {
		for (int i = index + 1; i < path.size(); i++) {
			if (data.platformIdMap.containsKey(path.get(i).getSavedRailBaseId())) {
				return true;
			}
		}
		return false;
	}

	public static PathData copyForService(PathData original, double start, double end, List<PathData> servicePath, Data data) {
		if (data.platformIdMap.containsKey(original.getSavedRailBaseId())) {
			for (final PathData scheduled : servicePath) {
				if (scheduled.getStopIndex() == original.getStopIndex() && data.platformIdMap.containsKey(scheduled.getSavedRailBaseId())) {
					return new PathData(original.getRail(), original.getSavedRailBaseId(), scheduled.getDwellTime(), original.getStopIndex(), start, end,
							original.reversePositions ? original.getOrderedPosition2() : original.getOrderedPosition1(), original.getRail().getStartAngle(original.reversePositions),
							original.reversePositions ? original.getOrderedPosition1() : original.getOrderedPosition2(), original.getRail().getStartAngle(!original.reversePositions));
				}
			}
		}
		return new PathData(original, start, end);
	}

	/**
	 * Splices {@code altPath[divAltIndex..mergeAltIndex)} into {@code currentPath} starting at {@code divCurrentIndex},
	 * preserving MTR's {@code Double.MAX_VALUE} repeating sentinel and keeping wrap-around loops bounded to a single lap
	 * (never duplicating the route on each lap).
	 */
	public static SpliceResult spliceAlternatePath(
			List<PathData> currentPath,
			List<PathData> altPath,
			int divCurrentIndex,
			int divAltIndex,
			int altPlatformStartIndex,
			int mergeCurrentIndex,
			int mergeAltIndex,
			boolean isWrapAroundMerge,
			long oldRepeat1,
			long oldRepeat2,
			Data data
	) {
		final ObjectArrayList<PathData> newPath = new ObjectArrayList<>();
		for (int i = 0; i < divCurrentIndex; i++) {
			newPath.add(currentPath.get(i));
		}

		double currentDist = newPath.isEmpty() ? 0.0D : newPath.get(newPath.size() - 1).getEndDistance();
		for (int j = divAltIndex; j < mergeAltIndex; j++) {
			final PathData orig = altPath.get(j);
			final double start = currentDist;
			final double end = start + orig.getRailLength();
			// Preserve this service's dwell times, including Magic's skipped stops.
			newPath.add(copyForService(orig, start, end, currentPath, data));
			currentDist = end;
		}

		final long newRepeatIndex1;
		final long newRepeatIndex2;
		final double newTotalDistance;

		if (isWrapAroundMerge) {
			// mergeCurrentIndex lies strictly inside [oldRepeat1 .. divCurrentIndex - 1], which is ALREADY
			// present at the exact same index in newPath. Closing the loop directly back to mergeCurrentIndex
			// keeps path length and totalDistance bounded to 1 lap instead of duplicating the whole route!
			newRepeatIndex1 = mergeCurrentIndex;
			newRepeatIndex2 = newPath.size();
			newTotalDistance = currentDist;
			if (oldRepeat2 > 0) {
				newPath.add(createRepeatingSentinel(currentDist));
			}
		} else {
			final int loopEnd = oldRepeat2 > 0
					? Math.min((int) oldRepeat2, currentPath.size())
					: currentPath.size();
			final int delta = (mergeAltIndex - divAltIndex) - (mergeCurrentIndex - divCurrentIndex);
			for (int i = mergeCurrentIndex; i < loopEnd; i++) {
				final PathData orig = currentPath.get(i);
				final double start = currentDist;
				final double end = start + orig.getRailLength();
				newPath.add(new PathData(orig, start, end));
				currentDist = end;
			}

			if (oldRepeat1 <= divCurrentIndex) {
				newRepeatIndex1 = oldRepeat1;
			} else if (divCurrentIndex < oldRepeat1 && mergeCurrentIndex <= oldRepeat1) {
				newRepeatIndex1 = oldRepeat1 + delta;
			} else {
				newRepeatIndex1 = divCurrentIndex + (altPlatformStartIndex - divAltIndex);
			}

			if (oldRepeat2 > 0) {
				newRepeatIndex2 = newPath.size();
				newTotalDistance = currentDist;
				// Always re-emit MTR's Double.MAX_VALUE sentinel so repeating loops remain intact
				// (and companion mods like MAGIC DepotRecall still recognize the vehicle as looping).
				newPath.add(createRepeatingSentinel(currentDist));
			} else {
				newRepeatIndex2 = 0;
				newTotalDistance = newPath.isEmpty() ? 0.0D : newPath.get(newPath.size() - 1).getEndDistance();
			}
		}

		return new SpliceResult(newPath, newRepeatIndex1, newRepeatIndex2, newTotalDistance);
	}

	/**
	 * Auto-heals a repeating vehicle whose {@code railProgress} was persisted beyond {@code totalDistance}
	 * (e.g. from an earlier wrap-around bloated path) by wrapping it back into {@code [repeat1Start, totalDistance)}.
	 * Returns {@code -1.0} if no repair is needed.
	 */
	public static double wrapCorruptedProgress(List<PathData> path, double railProgress, long repeatIndex1, long repeatIndex2, double totalDistance) {
		if (repeatIndex2 <= 0 || repeatIndex1 < 0 || repeatIndex1 >= path.size() || railProgress < totalDistance) {
			return -1.0D;
		}
		final double repeatStart = path.get((int) repeatIndex1).getStartDistance();
		final double loopLen = totalDistance - repeatStart;
		if (loopLen <= 1.0D) {
			return -1.0D;
		}
		final double wrapped = repeatStart + ((railProgress - repeatStart) % loopLen);
		return Math.max(repeatStart, Math.min(totalDistance - 0.1D, wrapped));
	}

	public static PathData createRepeatingSentinel(double startDistance) {
		return new PathData(new PathData(new JsonReader(new JsonObject())), startDistance, Double.MAX_VALUE);
	}
}
