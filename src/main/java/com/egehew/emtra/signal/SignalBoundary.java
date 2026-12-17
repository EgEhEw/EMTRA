package com.egehew.emtra.signal;

import org.mtr.core.data.Position;
import org.mtr.core.data.TwoPositionsBase;
import org.mtr.libraries.com.google.gson.JsonArray;
import org.mtr.libraries.com.google.gson.JsonElement;
import org.mtr.libraries.com.google.gson.JsonObject;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A directional signal point located at any distance {@code 0..railLength} along an MTR {@code Rail},
 * mirroring Create's {@code SignalBoundary}.
 *
 * <p>Side {@code 0} ({@code forward == true}): guards trains traveling from canonical {@code pos1 -> pos2}
 * (increasing canonical rail distance), entering {@code groups[0]}.
 * <p>Side {@code 1} ({@code forward == false}): guards trains traveling from canonical {@code pos2 -> pos1}
 * (decreasing canonical rail distance), entering {@code groups[1]}.
 */
public final class SignalBoundary {

	public static final int FORWARD = 0;
	public static final int BACKWARD = 1;

	public final UUID id;
	public final String railId;
	public final Position pos1;
	public final Position pos2;
	public double position;

	/** Map of Signal Box {@code BlockPos.asLong()} -> redstone forcedRed state, per side. */
	@SuppressWarnings("unchecked")
	public final Map<Long, Boolean>[] boxes = new Map[]{new HashMap<Long, Boolean>(), new HashMap<Long, Boolean>()};

	public final SignalType[] types = new SignalType[]{SignalType.ENTRY_SIGNAL, SignalType.ENTRY_SIGNAL};

	public final String[] modelIds = new String[]{SignalModelIds.NONE_ID, SignalModelIds.NONE_ID};

	public final String[] aspectConfigs = new String[]{"", ""};

	@Nullable
	public final UUID[] groups = new UUID[]{null, null};

	public final SignalState[] cachedStates = new SignalState[]{SignalState.INVALID, SignalState.INVALID};

	/**
	 * For {@link SignalType#CROSS_SIGNAL}, all reachable downstream branches: each branch ends at a facing
	 * downstream signal (or an unboxed dead-end boundary fallback) and records any intermediate
	 * {@link SignalGroup}s crossed through back-facing one-way boundaries along that branch.
	 */
	@SuppressWarnings("unchecked")
	public final List<ChainedBranch>[] chainedBranches = new List[]{null, null};

	public SignalBoundary(UUID id, Position rawPos1, Position rawPos2, double position) {
		this.id = id;
		if (rawPos1.compareTo(rawPos2) <= 0) {
			this.pos1 = rawPos1;
			this.pos2 = rawPos2;
		} else {
			this.pos1 = rawPos2;
			this.pos2 = rawPos1;
		}
		this.railId = TwoPositionsBase.getHexIdRaw(this.pos1, this.pos2);
		this.position = Math.max(0.0D, position);
	}

	public static int sideIndex(boolean forward) {
		return forward ? FORWARD : BACKWARD;
	}

	public boolean hasBoxes(boolean forward) {
		return !boxes[sideIndex(forward)].isEmpty();
	}

	public boolean hasAnyBoxes() {
		return !boxes[FORWARD].isEmpty() || !boxes[BACKWARD].isEmpty();
	}

	public boolean isDual() {
		return !boxes[FORWARD].isEmpty() && !boxes[BACKWARD].isEmpty();
	}

	public SignalType getType(boolean forward) {
		return types[sideIndex(forward)];
	}

	public void setType(boolean forward, SignalType type) {
		final int idx = sideIndex(forward);
		types[idx] = type;
		chainedBranches[idx] = null;
	}

	public String getModelId(boolean forward) {
		return modelIds[sideIndex(forward)];
	}

	public void setModelId(boolean forward, @Nullable String modelId) {
		modelIds[sideIndex(forward)] = SignalModelIds.normalize(modelId);
	}

	public String getAspectConfig(boolean forward) {
		return aspectConfigs[sideIndex(forward)];
	}

	public void setAspectConfig(boolean forward, @Nullable String aspectConfig) {
		aspectConfigs[sideIndex(forward)] = SignalAspectConfig.normalize(aspectConfig);
	}

	@Nullable
	public String setModelIdForBox(long boxPosLong, @Nullable String modelId) {
		final Boolean side = findSideOfBox(boxPosLong);
		if (side == null) {
			return null;
		}
		final int idx = sideIndex(side);
		modelIds[idx] = SignalModelIds.normalize(modelId);
		return modelIds[idx];
	}

	@Nullable
	public SignalType setTypeForBox(long boxPosLong, SignalType type) {
		final Boolean side = findSideOfBox(boxPosLong);
		if (side == null) {
			return null;
		}
		final int idx = sideIndex(side);
		types[idx] = type == null ? SignalType.ENTRY_SIGNAL : type;
		chainedBranches[idx] = null;
		return types[idx];
	}

	@Nullable
	public UUID getGroup(boolean forward) {
		return groups[sideIndex(forward)];
	}

	public void setGroup(boolean forward, @Nullable UUID groupId) {
		groups[sideIndex(forward)] = groupId;
	}

	public SignalState getState(boolean forward) {
		return cachedStates[sideIndex(forward)];
	}

	public void setState(boolean forward, SignalState state) {
		cachedStates[sideIndex(forward)] = state;
	}

	public boolean isForcedRed(boolean forward) {
		for (final Boolean powered : boxes[sideIndex(forward)].values()) {
			if (Boolean.TRUE.equals(powered)) {
				return true;
			}
		}
		return false;
	}

	/** Returns which side contains {@code boxPosLong}, or {@code null} if not attached here. */
	@Nullable
	public Boolean findSideOfBox(long boxPosLong) {
		if (boxes[FORWARD].containsKey(boxPosLong)) {
			return Boolean.TRUE;
		}
		if (boxes[BACKWARD].containsKey(boxPosLong)) {
			return Boolean.FALSE;
		}
		return null;
	}

	public void putBox(long boxPosLong, boolean forward, SignalType type, boolean forcedRed) {
		putBox(boxPosLong, forward, type, SignalModelIds.NONE_ID, forcedRed);
	}

	public void putBox(long boxPosLong, boolean forward, SignalType type, @Nullable String modelId, boolean forcedRed) {
		putBox(boxPosLong, forward, type, modelId, "", forcedRed);
	}

	public void putBox(long boxPosLong, boolean forward, SignalType type, @Nullable String modelId, @Nullable String aspectConfig, boolean forcedRed) {
		final String normalizedModel = SignalModelIds.normalize(modelId);
		final String normalizedAspect = SignalAspectConfig.normalize(aspectConfig);
		final int idx = sideIndex(forward);
		final boolean wasEmpty = boxes[idx].isEmpty();
		boxes[FORWARD].remove(boxPosLong);
		boxes[BACKWARD].remove(boxPosLong);
		if (wasEmpty) {
			types[idx] = type;
			modelIds[idx] = normalizedModel;
			aspectConfigs[idx] = normalizedAspect;
		} else {
			if (!normalizedModel.isEmpty() && modelIds[idx].isEmpty()) {
				modelIds[idx] = normalizedModel;
			}
			if (!normalizedAspect.isEmpty() && aspectConfigs[idx].isEmpty()) {
				aspectConfigs[idx] = normalizedAspect;
			}
		}
		boxes[idx].put(boxPosLong, forcedRed);
	}

	public boolean removeBox(long boxPosLong) {
		final boolean r1 = boxes[FORWARD].remove(boxPosLong) != null;
		final boolean r2 = boxes[BACKWARD].remove(boxPosLong) != null;
		return r1 || r2;
	}

	public boolean setBoxPower(long boxPosLong, boolean powered) {
		for (int i = 0; i < 2; i++) {
			if (boxes[i].containsKey(boxPosLong)) {
				final Boolean prev = boxes[i].put(boxPosLong, powered);
				return prev == null || prev != powered;
			}
		}
		return false;
	}

	@Nullable
	public SignalType cycleTypeForBox(long boxPosLong) {
		final Boolean side = findSideOfBox(boxPosLong);
		if (side == null) {
			return null;
		}
		final int idx = sideIndex(side);
		types[idx] = types[idx].next();
		chainedBranches[idx] = null;
		return types[idx];
	}

	public List<ChainedBranch> getChainedBranches(boolean forward) {
		final List<ChainedBranch> list = chainedBranches[sideIndex(forward)];
		return list == null ? Collections.emptyList() : list;
	}

	public void resetGraphData() {
		groups[FORWARD] = null;
		groups[BACKWARD] = null;
		chainedBranches[FORWARD] = null;
		chainedBranches[BACKWARD] = null;
	}

	public static final class ChainedBranch {
		public final UUID exitBoundaryId;
		public final boolean exitForward;
		public final List<UUID> intermediateGroups;

		public ChainedBranch(UUID exitBoundaryId, boolean exitForward, List<UUID> intermediateGroups) {
			this.exitBoundaryId = exitBoundaryId;
			this.exitForward = exitForward;
			this.intermediateGroups = intermediateGroups.isEmpty()
					? Collections.emptyList()
					: Collections.unmodifiableList(intermediateGroups);
		}
	}

	public JsonObject toJson() {
		final JsonObject obj = new JsonObject();
		obj.addProperty("id", id.toString());
		obj.addProperty("x1", pos1.getX());
		obj.addProperty("y1", pos1.getY());
		obj.addProperty("z1", pos1.getZ());
		obj.addProperty("x2", pos2.getX());
		obj.addProperty("y2", pos2.getY());
		obj.addProperty("z2", pos2.getZ());
		obj.addProperty("position", position);
		obj.addProperty("typeF", types[FORWARD].name());
		obj.addProperty("typeB", types[BACKWARD].name());
		obj.addProperty("modelF", modelIds[FORWARD].isEmpty() ? SignalModelIds.NONE_ALIAS : modelIds[FORWARD]);
		obj.addProperty("modelB", modelIds[BACKWARD].isEmpty() ? SignalModelIds.NONE_ALIAS : modelIds[BACKWARD]);
		if (!aspectConfigs[FORWARD].isEmpty()) {
			obj.addProperty("aspectF", aspectConfigs[FORWARD]);
		}
		if (!aspectConfigs[BACKWARD].isEmpty()) {
			obj.addProperty("aspectB", aspectConfigs[BACKWARD]);
		}
		obj.add("boxesF", writeBoxesJson(boxes[FORWARD]));
		obj.add("boxesB", writeBoxesJson(boxes[BACKWARD]));
		return obj;
	}

	private static JsonArray writeBoxesJson(Map<Long, Boolean> map) {
		final JsonArray array = new JsonArray();
		for (final Map.Entry<Long, Boolean> entry : map.entrySet()) {
			final JsonObject box = new JsonObject();
			box.addProperty("pos", entry.getKey());
			box.addProperty("power", Boolean.TRUE.equals(entry.getValue()));
			array.add(box);
		}
		return array;
	}

	@Nullable
	public static SignalBoundary fromJson(JsonObject obj) {
		try {
			final UUID id = UUID.fromString(obj.get("id").getAsString());
			final Position p1 = new Position(obj.get("x1").getAsLong(), obj.get("y1").getAsLong(), obj.get("z1").getAsLong());
			final Position p2 = new Position(obj.get("x2").getAsLong(), obj.get("y2").getAsLong(), obj.get("z2").getAsLong());
			final double position = obj.get("position").getAsDouble();
			final SignalBoundary boundary = new SignalBoundary(id, p1, p2, position);
			if (obj.has("typeF")) {
				boundary.types[FORWARD] = parseType(obj.get("typeF").getAsString());
			}
			if (obj.has("typeB")) {
				boundary.types[BACKWARD] = parseType(obj.get("typeB").getAsString());
			}
			if (obj.has("modelF")) {
				boundary.modelIds[FORWARD] = SignalModelIds.normalize(obj.get("modelF").getAsString());
			}
			if (obj.has("modelB")) {
				boundary.modelIds[BACKWARD] = SignalModelIds.normalize(obj.get("modelB").getAsString());
			}
			if (obj.has("aspectF")) {
				boundary.aspectConfigs[FORWARD] = SignalAspectConfig.normalize(obj.get("aspectF").getAsString());
			}
			if (obj.has("aspectB")) {
				boundary.aspectConfigs[BACKWARD] = SignalAspectConfig.normalize(obj.get("aspectB").getAsString());
			}
			if (obj.has("boxesF") && obj.get("boxesF").isJsonArray()) {
				readBoxesJson(obj.getAsJsonArray("boxesF"), boundary.boxes[FORWARD]);
			}
			if (obj.has("boxesB") && obj.get("boxesB").isJsonArray()) {
				readBoxesJson(obj.getAsJsonArray("boxesB"), boundary.boxes[BACKWARD]);
			}
			return boundary.hasAnyBoxes() ? boundary : null;
		} catch (Exception ignored) {
			return null;
		}
	}

	private static void readBoxesJson(JsonArray array, Map<Long, Boolean> target) {
		for (final JsonElement element : array) {
			if (element.isJsonObject()) {
				final JsonObject box = element.getAsJsonObject();
				if (box.has("pos")) {
					target.put(box.get("pos").getAsLong(), box.has("power") && box.get("power").getAsBoolean());
				}
			}
		}
	}

	private static SignalType parseType(String raw) {
		try {
			return SignalType.valueOf(raw);
		} catch (IllegalArgumentException ignored) {
			return SignalType.ENTRY_SIGNAL;
		}
	}
}
