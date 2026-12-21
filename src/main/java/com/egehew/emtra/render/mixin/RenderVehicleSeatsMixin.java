package com.egehew.emtra.render.mixin;

import com.egehew.emtra.render.VehicleSeats;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectBooleanImmutablePair;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectObjectImmutablePair;
import org.mtr.mapping.holder.Box;
import org.mtr.mapping.holder.ClientPlayerEntity;
import org.mtr.mapping.holder.ClientWorld;
import org.mtr.mapping.holder.Entity;
import org.mtr.mapping.holder.MinecraftClient;
import org.mtr.mapping.holder.Vector3d;
import org.mtr.mapping.mapper.GraphicsHolder;
import org.mtr.mapping.mapper.OptimizedRenderer;
import org.mtr.mod.client.GangwayMovementPositions;
import org.mtr.mod.client.VehicleRidingMovement;
import org.mtr.mod.data.VehicleExtension;
import org.mtr.mod.render.PositionAndRotation;
import org.mtr.mod.render.RenderVehicles;
import org.mtr.mod.resource.VehicleResource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = RenderVehicles.class, remap = false)
public abstract class RenderVehicleSeatsMixin {
	@Inject(method = "lambda$render$14", at = @At("HEAD"), require = 1)
	private static void emtra$detectRemoteSeatedPlayers(
			VehicleExtension vehicle, ObjectObjectImmutablePair<?, ?> carDetails, Vector3d riderOffset, Double riderRotation,
			PositionAndRotation riderCar, Vector3d shake, int carIndex, ClientPlayerEntity player, int riderCarIndex,
			boolean canRide, ObjectArrayList<?> riders, ObjectArrayList<?> cullingTasks, MinecraftClient client,
			ClientWorld world, long frameTime, @Coerce Object previousCar,
			ObjectBooleanImmutablePair<VehicleResource> resource, CallbackInfo ci) {
		if (!OptimizedRenderer.renderingShadows() && resource != null && resource.left() != null) {
			VehicleSeats.updateRemoteSeatedPlayers(vehicle, resource.left(),
					resource.rightBoolean() && !vehicle.getIsOnRoute(), carIndex, player, world);
		}
	}

	@Redirect(method = "lambda$renderPlayer$22", require = 1, at = @At(value = "INVOKE",
			target = "Lorg/mtr/mapping/mapper/GraphicsHolder;renderEntity(Lorg/mtr/mapping/holder/Entity;DDDFFI)V"))
	private static void emtra$renderRidingPlayerWithTickDelta(
			GraphicsHolder graphicsHolder, Entity entity, double x, double y, double z,
			float yaw, float tickDelta, int light) {
		float smoothTickDelta = MinecraftClient.getInstance().getTickDelta();
		graphicsHolder.renderEntity(entity, x, y, z, yaw, smoothTickDelta, light);
	}

	@Redirect(method = "lambda$render$14", require = 1, at = @At(value = "INVOKE", target =
			"Lorg/mtr/mod/client/VehicleRidingMovement;movePlayer(JJILorg/mtr/libraries/it/unimi/dsi/fastutil/objects/ObjectArrayList;"
			+ "Lorg/mtr/mod/client/GangwayMovementPositions;Lorg/mtr/mod/client/GangwayMovementPositions;"
			+ "Lorg/mtr/mod/client/GangwayMovementPositions;Lorg/mtr/mod/render/PositionAndRotation;)V"))
	private static void emtra$passSeatResource(long elapsed, long vehicleId, int car,
			ObjectArrayList<ObjectBooleanImmutablePair<Box>> floors, GangwayMovementPositions previous,
			GangwayMovementPositions front, GangwayMovementPositions rear, PositionAndRotation body,
			VehicleExtension vehicle, ObjectObjectImmutablePair<?, ?> carDetails, Vector3d riderOffset, Double riderRotation,
			PositionAndRotation riderCar, Vector3d shake, int carIndex, ClientPlayerEntity player, int riderCarIndex,
			boolean canRide, ObjectArrayList<?> riders, ObjectArrayList<?> cullingTasks, MinecraftClient client,
			ClientWorld world, long frameTime, @Coerce Object previousCar, ObjectBooleanImmutablePair<VehicleResource> resource) {
		if (VehicleRidingMovement.isRiding(vehicleId) && car == VehicleRidingMovementAccessor.emtra$getRidingVehicleCarNumber()
				&& !OptimizedRenderer.renderingShadows()) {
			VehicleSeats.currentCar = new VehicleSeats.Car(vehicle, resource.left(), resource.rightBoolean() && !vehicle.getIsOnRoute(),
					car, body, player, world, VehicleSeats.extractFloorBoxes(floors));
		}
		try {
			VehicleRidingMovement.movePlayer(elapsed, vehicleId, car, floors, previous, front, rear, body);
		} finally {
			VehicleSeats.currentCar = null;
		}
	}
}
