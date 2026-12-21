package com.egehew.emtra.render.mixin;

import com.egehew.emtra.render.SwayDebug;
import com.egehew.emtra.render.VehicleMotion;
import com.egehew.emtra.render.VehicleRiderMotion;
import com.egehew.emtra.render.VehicleSeats;
import org.mtr.libraries.it.unimi.dsi.fastutil.ints.IntObjectImmutablePair;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectObjectImmutablePair;
import org.mtr.mapping.holder.Box;
import org.mtr.mapping.holder.ClientPlayerEntity;
import org.mtr.mapping.holder.Entity;
import org.mtr.mapping.holder.MinecraftClient;
import org.mtr.mapping.holder.Vector3d;
import org.mtr.mapping.mapper.EntityHelper;
import org.mtr.mapping.mapper.OptimizedRenderer;
import org.mtr.mod.client.GangwayMovementPositions;
import org.mtr.mod.client.VehicleRidingMovement;
import org.mtr.mod.render.PositionAndRotation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = VehicleRidingMovement.class, remap = false)
public abstract class VehicleRideFrameMixin {
	@Shadow private static long ridingVehicleId;
	@Shadow private static int ridingVehicleCarNumber;
	@Shadow private static double ridingVehicleX;
	@Shadow private static double ridingVehicleY;
	@Shadow private static double ridingVehicleZ;
	@Shadow private static boolean isOnGangway;
	@Shadow private static int ridingVehicleCooldown;
	@Shadow private static int ridingVehicleCarNumberCacheOld;
	@Shadow private static Vector3d ridingPositionCacheOld;
	@Shadow private static Vector3d ridingPositionCache;
	@Shadow private static Double ridingYawDifference;
	@Shadow private static double previousVehicleYaw;
	@Shadow private static long sendPositionUpdateTime;
	@Unique private static long emtra$headingVehicle;
	@Unique private static double emtra$previousTrackYaw;
	@Unique private static VehicleSeats.Seat emtra$seat;
	@Unique private static Vector3d emtra$standingPosition;
	@Unique private static long emtra$seatedVehicle;

	@Shadow
	private static void movePlayer(double x, double y, double z) {
		throw new AssertionError();
	}

	@Unique
	private static final String EMTRA_MOVE_PLAYER = "movePlayer(JJILorg/mtr/libraries/it/unimi/dsi/fastutil/objects/ObjectArrayList;"
			+ "Lorg/mtr/mod/client/GangwayMovementPositions;Lorg/mtr/mod/client/GangwayMovementPositions;"
			+ "Lorg/mtr/mod/client/GangwayMovementPositions;Lorg/mtr/mod/render/PositionAndRotation;)V";

	@Inject(method = "startRiding", at = @At("HEAD"), cancellable = true)
	private static void emtra$keepRideAcrossFrames(ObjectArrayList<Box> floors, long depot, long siding, long vehicle, int car,
			double x, double y, double z, double yaw, CallbackInfo ci) {
		if (emtra$seat != null && emtra$seatedVehicle == vehicle && emtra$isAlreadyRiding(vehicle)) {
			ci.cancel();
			return;
		}
		if (!emtra$advancedRideFrame()) return;
		if (OptimizedRenderer.renderingShadows() || emtra$isAlreadyRiding(vehicle)) {
			// startRiding clears MTR's current and previous camera offsets even for a passenger
			// stepping inside an open doorway. movePlayer handles an existing rider's floor transitions.
			ci.cancel();
		} else if (ridingVehicleId == 0 && !floors.isEmpty()) {
			emtra$headingVehicle = 0;
		}
	}

	@Inject(method = EMTRA_MOVE_PLAYER, at = @At("HEAD"), cancellable = true)
	private static void emtra$moveRiderOnlyInMainPass(CallbackInfo ci) {
		if ((emtra$advancedRideFrame() || emtra$seat != null) && OptimizedRenderer.renderingShadows()) ci.cancel();
	}

	@Inject(method = EMTRA_MOVE_PLAYER, at = @At("HEAD"), cancellable = true, require = 1)
	private static void emtra$moveSeatedRider(long elapsed, long vehicle, int car, ObjectArrayList<?> floors,
			GangwayMovementPositions previous, GangwayMovementPositions front, GangwayMovementPositions rear,
			PositionAndRotation body, CallbackInfo ci) {
		VehicleSeats.Car seatCar = VehicleSeats.currentCar;
		if (seatCar == null || !emtra$isAlreadyRiding(vehicle) || ridingVehicleCarNumber != car) return;

		ClientPlayerEntity player = seatCar.player();
		boolean canUseSeat = VehicleSeats.canUseSeat(player);
		VehicleSeats.SeatClick click = VehicleSeats.updateClickTarget(canUseSeat && !isOnGangway ? seatCar : null);
		if (!canUseSeat) return;
		if (emtra$seat != null) {
			if ((click != null && click.stand()) || player.isSneaking() || emtra$seat.resource() != seatCar.resource()
					|| !seatCar.matches(emtra$seat.condition())) {
				emtra$setCoordinates(emtra$standingPosition);
				emtra$clearSeat();
				sendPositionUpdateTime = 1;
				return;
			}
		} else {
			if (click == null || click.stand() || player.isSneaking() || !seatCar.matches(click.seat().condition())) return;
			emtra$standingPosition = new Vector3d(ridingVehicleX, ridingVehicleY, ridingVehicleZ);
			emtra$seat = click.seat();
			emtra$seatedVehicle = vehicle;
			VehicleSeats.setSeatedPlayer(player);
			sendPositionUpdateTime = 1;
		}

		// Keep MTR's usual player position, camera and network fields in car-local coordinates.
		emtra$setCoordinates(emtra$seat.base());
		ridingVehicleCooldown = 0;
		Vector3d position = body.transformForwards(ridingPositionCache, Vector3d::rotateX, Vector3d::rotateY, Vector3d::add);
		movePlayer(position.getXMapped(), position.getYMapped(), position.getZMapped());
		Entity entity = new Entity(player.data);
		double yaw = EntityHelper.getYaw(entity);
		double turn = emtra$shortestArc(previousVehicleYaw - body.yaw);
		EntityHelper.setYaw(entity, (float) (yaw + Math.toDegrees(turn)));
		ridingYawDifference = Math.abs(turn) > 0.001 ? previousVehicleYaw + Math.toRadians(yaw) : null;
		previousVehicleYaw = body.yaw;
		ci.cancel();
	}

	@Inject(method = "tick", at = @At("TAIL"), require = 1)
	private static void emtra$clearSeatAfterLeavingVehicle(CallbackInfo ci) {
		VehicleRiderMotion.pruneInactive();
		if (ridingVehicleId == 0) VehicleSeats.updateClickTarget(null);
		if (emtra$seat == null) return;
		ClientPlayerEntity player = MinecraftClient.getInstance().getPlayerMapped();
		if (ridingVehicleId != emtra$seatedVehicle || !VehicleSeats.canUseSeat(player)
				|| !VehicleSeats.isSeatedPlayer(player.data)) emtra$clearSeat();
	}

	@Unique
	private static void emtra$setCoordinates(Vector3d position) {
		ridingVehicleX = position.getXMapped();
		ridingVehicleY = position.getYMapped();
		ridingVehicleZ = position.getZMapped();
		ridingPositionCache = position;
		ridingPositionCacheOld = position;
		ridingVehicleCarNumberCacheOld = ridingVehicleCarNumber;
	}

	@Unique
	private static void emtra$clearSeat() {
		emtra$seat = null;
		emtra$standingPosition = null;
		emtra$seatedVehicle = 0;
		VehicleSeats.setSeatedPlayer(null);
	}

	@Inject(method = EMTRA_MOVE_PLAYER, at = @At("HEAD"))
	private static void emtra$logRiderFrame(long elapsed, long vehicle, int car, ObjectArrayList<?> floors,
			GangwayMovementPositions previous, GangwayMovementPositions front, GangwayMovementPositions rear,
			PositionAndRotation body, CallbackInfo ci) {
		if (SwayDebug.enabled() && !OptimizedRenderer.renderingShadows() && emtra$isAlreadyRiding(vehicle)
				&& ridingVehicleCarNumber == car) {
			SwayDebug.frame(vehicle, car, body, isOnGangway);
		}
	}

	@Redirect(method = EMTRA_MOVE_PLAYER, at = @At(value = "INVOKE", target = "Ljava/lang/Math;toDegrees(D)D"))
	private static double emtra$turnRiderAlongShortestArc(double yawDelta) {
		return Math.toDegrees(emtra$advancedRideFrame() ? emtra$shortestArc(yawDelta) : yawDelta);
	}

	// MTR's final absolute delta decides whether to use its turning-camera path.
	// The visual sway may cross this threshold on straight track, and atan2 can wrap at either side of pi.
	@Redirect(method = EMTRA_MOVE_PLAYER, at = @At(value = "INVOKE", ordinal = 4, target = "Ljava/lang/Math;abs(D)D"))
	private static double emtra$cameraTurnFromTrack(double yawDelta, long elapsed, long vehicle, int car, ObjectArrayList<?> floors,
			GangwayMovementPositions previous, GangwayMovementPositions front, GangwayMovementPositions rear,
			PositionAndRotation body) {
		VehicleMotion.Frame frame = VehicleMotion.currentFrame();
		if (frame == null || !frame.usesAdvancedSway()) {
			emtra$headingVehicle = 0;
			return Math.abs(yawDelta);
		}

		double trackYaw = frame.trackYaw(car);
		double trackDelta = emtra$headingVehicle == vehicle ? emtra$shortestArc(trackYaw - emtra$previousTrackYaw) : 0;
		emtra$headingVehicle = vehicle;
		emtra$previousTrackYaw = trackYaw;
		return Math.abs(trackDelta);
	}

	@Unique
	private static double emtra$shortestArc(double radians) {
		return Math.IEEEremainder(radians, 2 * Math.PI);
	}

	@Inject(method = "getRidingVehicleCarNumberAndOffset", at = @At("RETURN"), cancellable = true)
	private static void emtra$keepRiderRelativeRender(long vehicle,
			CallbackInfoReturnable<IntObjectImmutablePair<ObjectObjectImmutablePair<Vector3d, Double>>> ci) {
		if (!emtra$advancedRideFrame() || !emtra$isAlreadyRiding(vehicle)) return;

		var stock = ci.getReturnValue();
		Vector3d offset = ridingPositionCache;
		if (offset == null) {
			// A gangway transition briefly clears the live cache. Its stored coordinates
			// are percentages at that point, so keep MTR's last real camera offset.
			if (isOnGangway || (stock != null && stock.right().left() != null)) return;
			offset = new Vector3d(ridingVehicleX, ridingVehicleY, ridingVehicleZ);
		}
		ci.setReturnValue(new IntObjectImmutablePair<>(ridingVehicleCarNumber,
				new ObjectObjectImmutablePair<>(offset, ridingYawDifference)));
	}

	@Unique
	private static boolean emtra$isAlreadyRiding(long vehicle) {
		return ridingVehicleId != 0 && ridingVehicleId == vehicle;
	}

	@Unique
	private static boolean emtra$advancedRideFrame() {
		VehicleMotion.Frame frame = VehicleMotion.currentFrame();
		return frame != null && frame.usesAdvancedSway();
	}
}
