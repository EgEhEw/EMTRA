package com.egehew.emtra.sound;

import com.egehew.emtra.duck.IPersistentVehicleData;
import com.egehew.emtra.render.RailRenderCache;
import org.mtr.core.data.VehicleCar;
import org.mtr.core.tool.Vector;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectObjectImmutablePair;
import org.mtr.mapping.holder.MinecraftClient;
import org.mtr.mapping.holder.Vector3d;
import org.mtr.mod.client.CustomResourceLoader;
import org.mtr.mod.client.MinecraftClientData;
import org.mtr.mod.client.VehicleRidingMovement;
import org.mtr.mod.data.VehicleExtension;

/**
 * MTR updates a car's sounds (BVE motor/run loops, doors) only while the car is drawn: a car behind a tunnel bend or
 * a wall kept its loops at their last volume and position, frozen. After MTR's vehicle rendering, the sounds of
 * cars within hearing range that were not drawn are updated:
 * <ul>
 *   <li>Motor/run loops are updated at Minecraft's 20 Hz audio tick cadence (50 ms) instead of 200+ Hz render FPS,
 *       and skipped during shader shadow passes.</li>
 *   <li>Door open/close sounds are checked immediately on any frame where {@code doorValue != oldDoorValue} so
 *       single-frame door edges are never missed.</li>
 * </ul>
 * Whether they are heard is then up to {@link SoundPaths} (through the tunnel, yes; through the ground, no).
 */
public final class HiddenVehicleSounds {

	private static final double RANGE = 192;
	private static final double RANGE_SQ = RANGE * RANGE;
	private static final long MOTOR_UPDATE_INTERVAL_NANOS = 50_000_000L; // 20 Hz (matches Minecraft SoundEngine tick)
	private static long lastMotorUpdateNanos;
	private static boolean broken;

	private HiddenVehicleSounds() {
	}

	/** Used by {@link com.egehew.emtra.render.JcmCulledSoundPatch} so JCM does not duplicate culled motor sound updates. */
	public static boolean handlesCulledMotorSounds() {
		return !broken;
	}

	public static void afterRenderVehicles() {
		if (broken || RailRenderCache.isShadowPass()) {
			return;
		}
		try {
			final MinecraftClientData data = MinecraftClientData.getInstance();
			if (data == null || data.vehicles == null || data.vehicles.isEmpty()) {
				return;
			}
			final long now = System.nanoTime();
			final boolean updateMotor = lastMotorUpdateNanos == 0L || (now - lastMotorUpdateNanos) >= MOTOR_UPDATE_INTERVAL_NANOS;
			Vector3d camera = null;
			double cameraX = 0, cameraY = 0, cameraZ = 0;

			for (final VehicleExtension vehicle : data.vehicles) {
				if (VehicleRidingMovement.isRiding(vehicle.getId())) {
					continue; // MTR updates every car of the vehicle being ridden
				}
				final boolean doorChanging = !((Object) vehicle.persistentVehicleData instanceof IPersistentVehicleData pvd)
						|| pvd.emtra$isDoorChanging();
				if (!updateMotor && !doorChanging) {
					continue;
				}
				final boolean[] drawn = vehicle.persistentVehicleData.rayTracing;
				if (drawn == null) {
					continue;
				}
				final ObjectArrayList<ObjectObjectImmutablePair<VehicleCar, ObjectArrayList<ObjectObjectImmutablePair<Vector, Vector>>>> cars = vehicle.getVehicleCarsAndPositions();
				for (int carNumber = 0, carCount = cars.size(); carNumber < carCount; carNumber++) {
					if (carNumber >= drawn.length || drawn[carNumber]) {
						continue;
					}
					if (camera == null) {
						camera = MinecraftClient.getInstance().getGameRendererMapped().getCamera().getPos();
						cameraX = camera.getXMapped();
						cameraY = camera.getYMapped();
						cameraZ = camera.getZMapped();
					}
					final ObjectObjectImmutablePair<VehicleCar, ObjectArrayList<ObjectObjectImmutablePair<Vector, Vector>>> car = cars.get(carNumber);
					final Vector position = center(car.right());
					if (position == null) {
						continue;
					}
					final double dx = position.x - cameraX, dy = position.y - cameraY, dz = position.z - cameraZ;
					if (dx * dx + dy * dy + dz * dz > RANGE_SQ) {
						continue;
					}
					final int finalCarNumber = carNumber;
					final boolean runMotor = updateMotor;
					final boolean runDoor = doorChanging;
					CustomResourceLoader.getVehicleById(vehicle.getTransportMode(), car.left().getVehicleId(), resourceDetails -> {
						if (runMotor) {
							vehicle.playMotorSound(resourceDetails.left(), finalCarNumber, position);
						}
						if (runDoor) {
							vehicle.playDoorSound(resourceDetails.left(), finalCarNumber, position);
						}
					});
				}
			}
			if (updateMotor) {
				lastMotorUpdateNanos = now;
			}
		} catch (Throwable t) {
			broken = true;
			com.egehew.emtra.EmtraMod.LOGGER.warn("Sounds of hidden train cars are no longer updated: {}", t.toString());
		}
	}

	private static Vector center(ObjectArrayList<ObjectObjectImmutablePair<Vector, Vector>> bogies) {
		if (bogies.isEmpty()) {
			return null;
		}
		double x = 0, y = 0, z = 0;
		for (int i = 0, n = bogies.size(); i < n; i++) {
			final ObjectObjectImmutablePair<Vector, Vector> bogie = bogies.get(i);
			x += bogie.left().x + bogie.right().x;
			y += bogie.left().y + bogie.right().y;
			z += bogie.left().z + bogie.right().z;
		}
		final int count = bogies.size() * 2;
		return new Vector(x / count, y / count, z / count);
	}
}
