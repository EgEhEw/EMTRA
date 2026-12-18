package com.egehew.emtra.render;

import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectBooleanImmutablePair;
import org.mtr.mapping.holder.Box;
import org.mtr.mapping.holder.ClientPlayerEntity;
import org.mtr.mapping.holder.ClientWorld;
import org.mtr.mapping.holder.HitResult;
import org.mtr.mapping.holder.HitResultType;
import org.mtr.mapping.holder.MinecraftClient;
import org.mtr.mapping.holder.Vector3d;
import org.mtr.mod.client.VehicleRidingMovement;
import org.mtr.mod.data.VehicleExtension;
import org.mtr.mod.render.PositionAndRotation;
import org.mtr.mod.resource.PartCondition;
import org.mtr.mod.resource.VehicleResource;

public final class VehicleSeats {

	private static final double REACH = 2.75;
	private static final double PLAYER_HIP_HEIGHT = 0.72;
	private static Object seatedPlayer;
	private static Car clickTarget;
	private static SeatClick pendingClick;
	private static boolean consumedUse;
	public static Car currentCar;

	private VehicleSeats() {
	}

	public static void resetUseAfterRelease() {
		if (consumedUse && !MinecraftClient.getInstance().getOptionsMapped().getKeyUseMapped().isPressed()) consumedUse = false;
	}

	public static boolean useSeat() {
		// Vanilla repeats the use action while the button is held.
		if (consumedUse) return true;
		Car car = clickTarget;
		if (car == null || !VehicleRidingMovement.isRiding(car.vehicle.getId())) return false;

		MinecraftClient client = MinecraftClient.getInstance();
		ClientPlayerEntity player = client.getPlayerMapped();
		ClientWorld world = client.getWorldMapped();
		if (client.getCurrentScreenMapped() != null || !canUseSeat(player) || player.isSneaking()
				|| player.data != car.player.data || world == null || world.data != car.world.data) return false;

		Seat seat = findSeat(car, client.getCrosshairTargetMapped());
		if (seat == null) return false;
		pendingClick = new SeatClick(car, seat, isSeatedPlayer(player.data));
		consumedUse = true;
		return true;
	}

	public static SeatClick updateClickTarget(Car car) {
		clickTarget = car;
		SeatClick click = pendingClick;
		pendingClick = null;
		if (car == null || click == null) return null;
		Car previous = click.car;
		return previous.vehicle.getId() == car.vehicle.getId() && previous.index == car.index && previous.resource == car.resource
				&& previous.player.data == car.player.data && previous.world.data == car.world.data ? click : null;
	}

	public static boolean canUseSeat(ClientPlayerEntity player) {
		return player != null && player.isAlive() && !player.isSpectator() && player.getVehicle() == null;
	}

	public static boolean isSeatedPlayer(Object player) {
		return seatedPlayer != null && seatedPlayer == player;
	}

	public static void setSeatedPlayer(ClientPlayerEntity player) {
		seatedPlayer = player == null ? null : player.data;
	}

	private static Seat findSeat(Car car, HitResult crosshair) {
		Vector3d worldEye = car.player.getCameraPosVec(1);
		double reach = crosshair == null || crosshair.getType() == HitResultType.MISS
				? REACH : Math.min(REACH, worldEye.distanceTo(crosshair.getPos()));
		Vector3d eye = car.body.transformBackwards(worldEye, Vector3d::rotateX, Vector3d::rotateY, Vector3d::add);
		Vector3d direction = car.body.transformBackwards(car.player.getRotationVec(1), Vector3d::rotateX, Vector3d::rotateY,
				(vector, x, y, z) -> vector);
		Selection selection = new Selection();
		VehicleExtension vehicle = car.vehicle;
		car.resource.iterateModels(car.index, vehicle.vehicleExtraData.immutableVehicleCars.size(), (index, model) ->
				model.modelProperties.iterateParts(part -> {
					if (!((Object) part instanceof VehicleSeatPart seats) || !car.matches(seats.emtra$seatCondition())) return;
					for (Box box : seats.emtra$seatBoxes()) {
						Vector3d center = box.getCenter();
						double seatTopY = VehicleSeatMath.resolveSeatTopY(
								center.getXMapped(), box.getMaxYMapped(), center.getZMapped(), car.floorBoxes());
						double distance = hitDistance(box, seatTopY, eye, direction, reach);
						if (distance >= selection.distance) continue;
						Vector3d base = new Vector3d(center.getXMapped(), seatTopY - PLAYER_HIP_HEIGHT,
								center.getZMapped());
						selection.distance = distance;
						selection.seat = new Seat(base, seats.emtra$seatCondition(), car.resource);
					}
				}));
		return selection.seat == null || occupied(vehicle, car.index, car.player, selection.seat.base) ? null : selection.seat;
	}

	private static boolean occupied(VehicleExtension vehicle, int car, ClientPlayerEntity player, Vector3d base) {
		var localPlayer = player.getUuid();
		boolean[] occupied = {false};
		vehicle.vehicleExtraData.iterateRidingEntities(rider -> {
			if (rider.getRidingCar() == car && !rider.getIsOnGangway() && !localPlayer.equals(rider.uuid)
					&& base.squaredDistanceTo(rider.getX(), rider.getY(), rider.getZ()) < 0.01) occupied[0] = true;
		});
		return occupied[0];
	}

	private static double hitDistance(Box box, double seatTopY, Vector3d eye, Vector3d direction, double reach) {
		// Narrow marker cubes are easier to target with a small margin around their surfaces.
		// When a floor-level SEAT plate was lifted by the safeguard, extend the click volume up to the cushion height too.
		double upperY = Math.max(box.getMaxYMapped(), seatTopY) + 0.18;
		double[] interval = {0, reach};
		if (clip(interval, eye.getXMapped(), direction.getXMapped(), box.getMinXMapped() - 0.05, box.getMaxXMapped() + 0.05)
				&& clip(interval, eye.getYMapped(), direction.getYMapped(), box.getMinYMapped() - 0.05, upperY)
				&& clip(interval, eye.getZMapped(), direction.getZMapped(), box.getMinZMapped() - 0.05, box.getMaxZMapped() + 0.05)) {
			return interval[0];
		}
		return Double.POSITIVE_INFINITY;
	}

	/** Snapshots car-local FLOOR boxes (excluding doorways) as flat [minX, maxY, minZ, maxX, maxZ] entries. */
	public static double[] extractFloorBoxes(ObjectArrayList<ObjectBooleanImmutablePair<Box>> floors) {
		if (floors == null || floors.isEmpty()) return new double[0];
		int count = 0;
		for (int i = 0, n = floors.size(); i < n; i++) {
			ObjectBooleanImmutablePair<Box> pair = floors.get(i);
			if (pair != null && pair.rightBoolean() && pair.left() != null) count++;
		}
		if (count == 0) return new double[0];
		double[] out = new double[count * 5];
		int idx = 0;
		for (int i = 0, n = floors.size(); i < n; i++) {
			ObjectBooleanImmutablePair<Box> pair = floors.get(i);
			if (pair == null || !pair.rightBoolean() || pair.left() == null) continue;
			Box b = pair.left();
			out[idx++] = b.getMinXMapped();
			out[idx++] = b.getMaxYMapped();
			out[idx++] = b.getMinZMapped();
			out[idx++] = b.getMaxXMapped();
			out[idx++] = b.getMaxZMapped();
		}
		return out;
	}

	private static boolean clip(double[] interval, double start, double direction, double min, double max) {
		if (Math.abs(direction) < 1e-7) return start >= min && start <= max;
		double first = (min - start) / direction;
		double last = (max - start) / direction;
		interval[0] = Math.max(interval[0], Math.min(first, last));
		interval[1] = Math.min(interval[1], Math.max(first, last));
		return interval[0] <= interval[1];
	}

	public record Car(VehicleExtension vehicle, VehicleResource resource, boolean fromPackCreator, int index,
			PositionAndRotation body, ClientPlayerEntity player, ClientWorld world, double[] floorBoxes) {
		public boolean matches(PartCondition condition) {
			return VehicleResource.matchesCondition(vehicle, condition, fromPackCreator);
		}
	}

	public record Seat(Vector3d base, PartCondition condition, VehicleResource resource) {
	}

	public record SeatClick(Car car, Seat seat, boolean stand) {
	}

	private static final class Selection {
		private double distance = Double.POSITIVE_INFINITY;
		private Seat seat;
	}
}
