package com.egehew.emtra.render;

import com.egehew.emtra.render.mixin.RidingPlayerInterpolationAccessor;
import org.mtr.mapping.mapper.EntityHelper;
import org.mtr.mod.render.RenderVehicles;
import org.mtr.mod.resource.Interpolation;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Runtime state connecting remote MTR vehicle passengers to {@link VehicleRiderMath}.
 */
public final class VehicleRiderMotion {
	private static final Map<UUID, VehicleRiderMath.TickSample> TICK_SAMPLES = new HashMap<>();

	private VehicleRiderMotion() {
	}

	/** Returns true if the player UUID is currently listed by MTR as riding a vehicle. */
	public static boolean isRiding(UUID uuid) {
		if (uuid == null) return false;
		List<UUID> hidden = EntityHelper.HIDDEN_PLAYERS;
		for (int i = 0, n = hidden.size(); i < n; i++) {
			if (uuid.equals(hidden.get(i))) return true;
		}
		return false;
	}

	/**
	 * Computes the walk-animation step for a ticking {@code RemotePlayer}.
	 * Returns {@code -1.0F} when the player is not riding an MTR vehicle so vanilla logic runs unchanged.
	 */
	public static float tickRemotePlayer(Object player, UUID uuid) {
		if (uuid == null || !isRiding(uuid)) {
			if (uuid != null && !TICK_SAMPLES.isEmpty()) {
				TICK_SAMPLES.remove(uuid);
			}
			return -1.0F;
		}

		boolean seated = VehicleSeats.isSeatedPlayer(player);
		var interpolations = RenderVehicles.RIDING_PLAYER_INTERPOLATIONS;
		for (int i = 0, n = interpolations.size(); i < n; i++) {
			RenderVehicles.RidingPlayerInterpolation interp = interpolations.get(i);
			if (interp == null || !uuid.equals(interp.uuid)) continue;
			RidingPlayerInterpolationAccessor access = (RidingPlayerInterpolationAccessor) (Object) interp;
			Interpolation ix = access.emtra$getInterpolationX();
			Interpolation iz = access.emtra$getInterpolationZ();
			if (ix == null || iz == null) return 0.0F;
			VehicleRiderMath.TickSample sample = TICK_SAMPLES.computeIfAbsent(uuid, ignored -> new VehicleRiderMath.TickSample());
			return VehicleRiderMath.computeRemoteTickStep(sample, access.emtra$getRidingCar(), ix.getValue(), iz.getValue(), seated);
		}
		// Riding packet arrived before first render sample; keep stationary rather than sprinting in air.
		return 0.0F;
	}

	/** Removes tracked motion and remote seat entries for players no longer riding a vehicle. */
	public static void pruneInactive() {
		if (!TICK_SAMPLES.isEmpty()) {
			Iterator<UUID> it = TICK_SAMPLES.keySet().iterator();
			while (it.hasNext()) {
				if (!isRiding(it.next())) {
					it.remove();
				}
			}
		}
		VehicleSeats.pruneRemoteSeatedPlayers();
	}
}
