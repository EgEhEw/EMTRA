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
	 * Finds the index {@code closeIndex} inside {@code [mergeCurrentIndex .. divCurrentIndex - 1]} at which a
	 * wrap-around repeating loop can cleanly close ({@code newRepeatIndex1 = closeIndex + 1}) so that:
	 * <ol>
	 *   <li>{@code currentPath[closeIndex]} has {@code dwellTime > 0} — preventing MTR's {@code setNextStoppingIndex()}
	 *       from inserting a phantom stop at a mid-track switch ({@code totalDistance}) with {@code dwellTime == 0}.</li>
	 *   <li>The shared track suffix {@code currentPath[mergeCurrentIndex .. closeIndex]} is at least
	 *       {@code minSharedLength} (the full vehicle length) whenever possible — guaranteeing that every car of the
	 *       train sits on identical physical rails immediately before {@code newRepeatIndex2} and immediately before
	 *       {@code newRepeatIndex1}, eliminating sideways car teleports on loop wrap.</li>
	 * </ol>
	 * Returns {@code -1} if no dwell stop exists inside {@code [mergeCurrentIndex .. divCurrentIndex - 1]}.
	 */
	public static int findWrapCloseIndex(List<PathData> currentPath, int mergeCurrentIndex, int divCurrentIndex, double minSharedLength) {
		final int limit = Math.min(divCurrentIndex - 1, currentPath.size() - 1);
		if (mergeCurrentIndex < 0 || mergeCurrentIndex > limit) {
			return -1;
		}
		double sharedLength = 0.0D;
		int firstDwellIndex = -1;
		for (int i = mergeCurrentIndex; i <= limit; i++) {
			final PathData pd = currentPath.get(i);
			sharedLength += pd.getRailLength();
			if (pd.getDwellTime() > 0) {
				if (firstDwellIndex < 0) {
					firstDwellIndex = i;
				}
				if (sharedLength >= minSharedLength) {
					return i;
				}
			}
		}
		return firstDwellIndex;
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
		return spliceAlternatePath(
				currentPath, altPath, divCurrentIndex, divAltIndex, altPlatformStartIndex,
				mergeCurrentIndex, mergeAltIndex, isWrapAroundMerge, oldRepeat1, oldRepeat2, 0.0D, data
		);
	}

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
			double minSharedWrapLength,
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
			// Extend the wrapped tail along shared rails [mergeCurrentIndex .. closeIndex] to a scheduled dwell stop
			// with at least minSharedWrapLength (totalVehicleLength) of identical shared track so MTR neither stops
			// at the switch nor teleports trailing cars sideways when wrapping from repeatIndex2 back to repeatIndex1.
			final int closeIndex = findWrapCloseIndex(currentPath, mergeCurrentIndex, divCurrentIndex, Math.max(0.0D, minSharedWrapLength));
			if (closeIndex >= mergeCurrentIndex) {
				for (int i = mergeCurrentIndex; i <= closeIndex; i++) {
					final PathData orig = currentPath.get(i);
					final double start = currentDist;
					final double end = start + orig.getRailLength();
					newPath.add(new PathData(orig, start, end));
					currentDist = end;
				}
				newRepeatIndex1 = closeIndex + 1;
			} else {
				newRepeatIndex1 = mergeCurrentIndex;
			}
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
	 * Auto-heals a repeating vehicle whose {@code railProgress} was persisted strictly beyond {@code totalDistance}
	 * (e.g. from an earlier wrap-around bloated path) by wrapping it back into {@code [repeat1Start, totalDistance)}.
	 *
	 * <p>Note: {@code railProgress == totalDistance} is a 100% normal vanilla MTR state while a repeating train is
	 * dwelling / reversing at the last platform before {@code simulateStopped} wraps it to {@code repeatIndex1},
	 * so this only fires when {@code railProgress > totalDistance + 1.0}.
	 * Returns {@code -1.0} if no repair is needed.
	 */
	public static double wrapCorruptedProgress(List<PathData> path, double railProgress, long repeatIndex1, long repeatIndex2, double totalDistance) {
		if (repeatIndex2 <= 0 || repeatIndex1 < 0 || repeatIndex1 >= path.size() || railProgress <= totalDistance + 1.0D) {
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
