package com.egehew.emtra.data;

import org.mtr.core.data.Data;
import org.mtr.core.data.PathData;
import org.mtr.core.data.TransportMode;
import org.mtr.core.serializer.ReaderBase;
import org.mtr.core.serializer.WriterBase;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectList;

import javax.annotation.Nullable;

/**
 * Disk-persisted spliced alternate path for a diverted vehicle inside MTR's {@code Siding.serializeFullData}.
 * Prevents diverted trains from snapping back onto the primary platform track (and overlapping trains already
 * occupying that primary platform) when exiting and re-entering a save.
 */
public final class DivertedVehicleState {

	public static final String KEY_ARRAY = "emtraDivertedVehicles";

	public final long vehicleId;
	public final long repeatIndex1;
	public final long repeatIndex2;
	public final double totalDistance;
	public final ObjectArrayList<PathData> path;

	public DivertedVehicleState(long vehicleId, long repeatIndex1, long repeatIndex2, double totalDistance, ObjectArrayList<PathData> path) {
		this.vehicleId = vehicleId;
		this.repeatIndex1 = repeatIndex1;
		this.repeatIndex2 = repeatIndex2;
		this.totalDistance = totalDistance;
		this.path = path;
	}

	public static void writeEntry(WriterBase writer, long vehicleId, long repeatIndex1, long repeatIndex2, double totalDistance, ObjectList<PathData> path) {
		writer.writeLong("vehicleId", vehicleId);
		writer.writeLong("repeatIndex1", repeatIndex1);
		writer.writeLong("repeatIndex2", repeatIndex2);
		writer.writeDouble("totalDistance", totalDistance);
		writer.writeDataset(path, "path");
	}

	@Nullable
	public static DivertedVehicleState readEntry(ReaderBase reader) {
		final long vehicleId = reader.getLong("vehicleId", 0L);
		if (vehicleId == 0L) {
			return null;
		}
		final long repeatIndex1 = reader.getLong("repeatIndex1", -1L);
		final long repeatIndex2 = reader.getLong("repeatIndex2", -1L);
		final double totalDistance = reader.getDouble("totalDistance", -1.0D);
		final ObjectArrayList<PathData> path = new ObjectArrayList<>();
		reader.iterateReaderArray("path", path::clear, pathReader -> path.add(new PathData(pathReader)));
		if (path.isEmpty()) {
			return null;
		}
		return new DivertedVehicleState(vehicleId, repeatIndex1, repeatIndex2, totalDistance, path);
	}

	/**
	 * True for MTR's synthetic infinite-repeat sentinel appended at {@code path.size() - 1} by
	 * {@code VehicleExtraData.createPathData} / {@code RoutingPathData.spliceAlternatePath}:
	 * {@code startPosition == endPosition == (0,0,0)} and {@code endDistance == Double.MAX_VALUE}.
	 * That sentinel never maps to a physical rail in {@code data.positionsToRail}.
	 */
	public static boolean isRepeatSentinel(PathData pd, int index, int pathSize, long repeatIndex2) {
		return pd != null
				&& index == pathSize - 1
				&& (repeatIndex2 > 0L || pd.getEndDistance() >= Double.MAX_VALUE * 0.5D)
				&& pd.getOrderedPosition1().equals(pd.getOrderedPosition2());
	}

	/** Populates transient rail references and validates every real rail in the saved path still exists in the world. */
	public boolean resolveAndValidate(Data data, TransportMode transportMode) {
		if (path.isEmpty() || data == null || data.positionsToRail == null) {
			return false;
		}
		final int size = path.size();
		for (int i = 0; i < size; i++) {
			final PathData pd = path.get(i);
			if (pd == null) {
				return false;
			}
			if (isRepeatSentinel(pd, i, size, repeatIndex2)) {
				continue;
			}
			var rail = Data.tryGet(data.positionsToRail, pd.getOrderedPosition1(), pd.getOrderedPosition2());
			if (rail == null) {
				rail = Data.tryGet(data.positionsToRail, pd.getOrderedPosition2(), pd.getOrderedPosition1());
			}
			if (rail == null) {
				return false;
			}
		}
		PathData.writePathCache(path, data, transportMode);
		for (final PathData pd : path) {
			if (pd.getRail() == null) {
				return false;
			}
		}
		return true;
	}
}
