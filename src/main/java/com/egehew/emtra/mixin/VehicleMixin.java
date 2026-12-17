package com.egehew.emtra.mixin;

import com.egehew.emtra.data.AlternatePath;
import com.egehew.emtra.compat.MagicMtrCompat;
import com.egehew.emtra.data.RoutingPathData;
import com.egehew.emtra.duck.IDepotAlternatePaths;
import com.egehew.emtra.duck.ISidingVehicles;
import com.egehew.emtra.duck.IVehicle;
import com.egehew.emtra.duck.IVehicleExtraData;
import com.egehew.emtra.signal.EmtraSignals;
import com.egehew.emtra.signal.SignalConfig;
import org.mtr.core.Main;
import org.mtr.core.data.*;
import org.mtr.core.generated.data.VehicleSchema;
import org.mtr.core.serializer.JsonReader;
import org.mtr.core.tool.Utilities;
import org.mtr.libraries.com.google.gson.JsonObject;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.Object2ObjectAVLTreeMap;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import javax.annotation.Nullable;

@Mixin(value = Vehicle.class, remap = false)
public abstract class VehicleMixin extends VehicleSchema implements IVehicle {

	protected VehicleMixin(TransportMode transportMode, Data data) {
		super(transportMode, data);
	}

	@Shadow
	public VehicleExtraData vehicleExtraData;

	@Shadow
	public Siding siding;

	@Shadow
	public boolean isClientside;

	@Shadow
	private long stoppingCooldown;

	@Shadow
	abstract void setNextStoppingIndex();

	@Shadow
	abstract double getPathStoppingPoint();

	@Shadow
	abstract double railBlockedDistance(int currentIndex, double railProgress, double checkDistance, @Nullable ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> vehiclePositions, boolean checkSignals, boolean isOccupied);

	@Override
	public double emtra$getRailProgress() {
		return railProgress;
	}

	@Override
	public double emtra$getSpeed() {
		return speed;
	}

	@Override
	public long emtra$getElapsedDwellTime() {
		return elapsedDwellTime;
	}

	@Override
	public long emtra$getUpcomingPlatformId() {
		if (vehicleExtraData == null || departureIndex < 0) {
			return 0;
		}
		final int curIndex = Utilities.getIndexFromConditionalList(vehicleExtraData.immutablePath, railProgress);
		for (int i = curIndex; i < vehicleExtraData.immutablePath.size(); i++) {
			final PathData pd = vehicleExtraData.immutablePath.get(i);
			if (data.platformIdMap.containsKey(pd.getSavedRailBaseId())) {
				if (pd.getEndDistance() <= railProgress + 0.01) {
					continue;
				}
				return pd.getSavedRailBaseId();
			}
		}
		return 0;
	}

	@Override
	public double emtra$getDistanceToUpcomingPlatform() {
		if (vehicleExtraData == null || departureIndex < 0) {
			return Double.MAX_VALUE;
		}
		final int curIndex = Utilities.getIndexFromConditionalList(vehicleExtraData.immutablePath, railProgress);
		for (int i = curIndex; i < vehicleExtraData.immutablePath.size(); i++) {
			final PathData pd = vehicleExtraData.immutablePath.get(i);
			if (data.platformIdMap.containsKey(pd.getSavedRailBaseId())) {
				if (pd.getEndDistance() <= railProgress + 0.01) {
					continue;
				}
				return Math.max(0.0, pd.getStartDistance() - railProgress);
			}
		}
		return Double.MAX_VALUE;
	}

	@Unique
	private boolean emtra$isPlatformClaimedByAnotherVehicle(long platformId, double ourDistance) {
		if (data == null || data.sidings == null) {
			return false;
		}
		for (final Siding s : data.sidings) {
			if ((Object) s instanceof ISidingVehicles) {
				for (final Vehicle otherVehicle : ((ISidingVehicles) (Object) s).emtra$getVehicles()) {
					if (otherVehicle != null && otherVehicle.getId() != this.id && (Object) otherVehicle instanceof IVehicle) {
						final IVehicle duckOther = (IVehicle) (Object) otherVehicle;
						if (duckOther.emtra$getUpcomingPlatformId() == platformId) {
							final double otherDist = duckOther.emtra$getDistanceToUpcomingPlatform();
							if (otherDist <= ourDistance || otherDist <= 300.0) {
								return true;
							}
						}
					}
				}
			}
		}
		return false;
	}

	@Unique
	private long emtra$lastDiversionTime = 0;

	@Unique
	private boolean emtra$isTargetPlatformOccupied(
			int currentIndex,
			@Nullable ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> vehiclePositions
	) {
		if (vehicleExtraData == null) {
			return false;
		}

		PathData upcomingPlatformPathData = null;
		int upcomingPlatformIndex = -1;
		for (int i = currentIndex; i < vehicleExtraData.immutablePath.size(); i++) {
			final PathData pd = vehicleExtraData.immutablePath.get(i);
			if (data.platformIdMap.containsKey(pd.getSavedRailBaseId()) && pd.getEndDistance() > railProgress + 0.01) {
				upcomingPlatformPathData = pd;
				upcomingPlatformIndex = i;
				break;
			}
		}

		if (upcomingPlatformPathData == null || upcomingPlatformIndex < 0) {
			return false;
		}

		final long targetPlatformId = upcomingPlatformPathData.getSavedRailBaseId();
		int platformEndIndex = upcomingPlatformIndex;
		for (int i = upcomingPlatformIndex + 1; i < vehicleExtraData.immutablePath.size(); i++) {
			final PathData pd = vehicleExtraData.immutablePath.get(i);
			if (pd.getSavedRailBaseId() == targetPlatformId || pd.getDwellTime() > 0) {
				platformEndIndex = i;
			} else {
				break;
			}
		}

		final int maxIndex = Math.min(platformEndIndex, vehicleExtraData.immutablePath.size() - 1);
		for (int i = currentIndex; i <= maxIndex; i++) {
			final PathData pd = vehicleExtraData.immutablePath.get(i);

			if (vehiclePositions != null) {
				for (int p = 0; p < 2; p++) {
					VehiclePosition vp = Data.tryGet(vehiclePositions.get(p), pd.getOrderedPosition1(), pd.getOrderedPosition2());
					if (vp == null) {
						vp = Data.tryGet(vehiclePositions.get(p), pd.getOrderedPosition2(), pd.getOrderedPosition1());
					}
					if (vp != null && vp.getClosestOverlap(0, pd.getRailLength(), pd.reversePositions, id) >= 0) {
						return true;
					}
				}
			}
		}

		return false;
	}

	@Redirect(method = "simulateMoving", at = @At(value = "INVOKE", target = "Lorg/mtr/core/data/Vehicle;railBlockedDistance(IDDLorg/mtr/libraries/it/unimi/dsi/fastutil/objects/ObjectArrayList;ZZ)D"))
	private double emtra$getSafeBlockedDistance(
			Vehicle vehicle,
			int currentIndex,
			double railProgress,
			double checkDistance,
			@Nullable ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> vehiclePositions,
			boolean checkSignals,
			boolean isOccupied
	) {
		if (SignalConfig.isCreateSignalsEnabled()) {
			stoppingCooldown = 0;
			return railBlockedDistance(currentIndex, railProgress, checkDistance, vehiclePositions, checkSignals, isOccupied);
		}
		final double pathStoppingPoint = getPathStoppingPoint();
		final int stopIndex = (int) nextStoppingIndexAto;
		final PathData stoppingPathData = (vehicleExtraData != null && stopIndex >= 0 && stopIndex < vehicleExtraData.immutablePath.size())
				? vehicleExtraData.immutablePath.get(stopIndex) : null;
		final boolean isApproachingPlatform = stoppingPathData != null && stoppingPathData.getDwellTime() > 0 && railProgress < pathStoppingPoint - 0.01;

		final double effectiveCheckDistance = isApproachingPlatform
				? Math.min(checkDistance, Math.max(0.0, pathStoppingPoint - railProgress))
				: checkDistance;

		final double mtrBlockedDistance = railBlockedDistance(currentIndex, railProgress, effectiveCheckDistance, vehiclePositions, checkSignals, isOccupied);

		if (isApproachingPlatform) {
			if (mtrBlockedDistance < 0) {
				stoppingCooldown = 0;
				return -1.0;
			}

			final double obstructionProgress = railProgress + mtrBlockedDistance;
			if (obstructionProgress >= pathStoppingPoint - 0.5) {
				stoppingCooldown = 0;
				return -1.0;
			}

			if (emtra$isTargetPlatformOccupied(currentIndex, vehiclePositions)) {
				return mtrBlockedDistance;
			}

			// Target platform track is 100% empty of any physical vehicle.
			// The obstacle reported by MTR is a signal lock/conflict on the exit switch or from a neighbor platform.
			// Allow the train to glide into the empty platform smoothly without phantom braking!
			stoppingCooldown = 0;
			return -1.0;
		}

		return mtrBlockedDistance;
	}

	@Inject(method = "simulateMoving", at = @At("HEAD"))
	private void emtra$onSimulateMoving(long millisElapsed, @Nullable ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> vehiclePositions, int currentIndex, CallbackInfo ci) {
		emtra$checkAlternatePlatformDiversion(currentIndex, vehiclePositions);

		if (!SignalConfig.isCreateSignalsEnabled() && stoppingCooldown > 0) {
			final double pathStoppingPoint = getPathStoppingPoint();
			final int stopIndex = (int) nextStoppingIndexAto;
			final PathData stoppingPathData = (vehicleExtraData != null && stopIndex >= 0 && stopIndex < vehicleExtraData.immutablePath.size())
					? vehicleExtraData.immutablePath.get(stopIndex) : null;
			final boolean isApproachingPlatform = stoppingPathData != null && stoppingPathData.getDwellTime() > 0 && railProgress < pathStoppingPoint - 0.01;
			if (isApproachingPlatform && !emtra$isTargetPlatformOccupied(currentIndex, vehiclePositions)) {
				stoppingCooldown = 0;
			}
		}
	}

	@Inject(method = "simulateStopped", at = @At("HEAD"))
	private void emtra$onSimulateStopped(long millisElapsed, @Nullable ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> vehiclePositions, int currentIndex, CallbackInfo ci) {
		emtra$checkAlternatePlatformDiversion(currentIndex, vehiclePositions);
	}

	@Unique
	private void emtra$checkAlternatePlatformDiversion(int currentIndex, @Nullable ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> vehiclePositions) {
		if (vehicleExtraData == null || currentIndex < 0 || siding == null || siding.area == null || isClientside || transportMode.continuousMovement || vehiclePositions == null) {
			return;
		}

		if (System.currentTimeMillis() - emtra$lastDiversionTime < 2000L) {
			return;
		}

		PathData upcomingPlatformPathData = null;
		int upcomingPlatformIndex = -1;
		for (int i = currentIndex; i < vehicleExtraData.immutablePath.size(); i++) {
			final PathData pd = vehicleExtraData.immutablePath.get(i);
			if (data.platformIdMap.containsKey(pd.getSavedRailBaseId())) {
				if (pd.getEndDistance() <= railProgress + 0.01) {
					continue;
				}
				if (railProgress >= pd.getStartDistance() && i == currentIndex) {
					continue;
				}
				upcomingPlatformPathData = pd;
				upcomingPlatformIndex = i;
				break;
			}
		}

		if (upcomingPlatformPathData == null || upcomingPlatformIndex < 0) {
			return;
		}

		final long upcomingPlatformId = upcomingPlatformPathData.getSavedRailBaseId();
		if (!((Object) siding.area instanceof IDepotAlternatePaths)) {
			return;
		}

		final ObjectArrayList<AlternatePath> alternatePaths = ((IDepotAlternatePaths) (Object) siding.area).emtra$getAlternatePathsForPlatform(upcomingPlatformId);
		if (alternatePaths.isEmpty()) {
			return;
		}

		for (final AlternatePath altPath : alternatePaths) {
			if (altPath.alternatePath.isEmpty() || altPath.stopIndex != upcomingPlatformPathData.getStopIndex() || altPath.alternatePlatformId == upcomingPlatformId) {
				continue;
			}

			int divCurrentIndex = -1;
			int divAltIndex = -1;
			final int searchStart = Math.max(0, currentIndex - 4);
			for (int i = searchStart; i <= upcomingPlatformIndex; i++) {
				final PathData curPd = vehicleExtraData.immutablePath.get(i);
				for (int j = 0; j < altPath.alternatePath.size(); j++) {
					final PathData altPd = altPath.alternatePath.get(j);
					if (curPd.isSameRail(altPd)) {
						if (i + 1 < vehicleExtraData.immutablePath.size() && j + 1 < altPath.alternatePath.size()) {
							final PathData nextCur = vehicleExtraData.immutablePath.get(i + 1);
							final PathData nextAlt = altPath.alternatePath.get(j + 1);
							if (!nextCur.isSameRail(nextAlt)) {
								divCurrentIndex = i + 1;
								divAltIndex = j + 1;
								break;
							}
						}
					}
				}
				if (divCurrentIndex >= 0) {
					break;
				}
			}

			if (divCurrentIndex < 0 || divAltIndex < 0 || divCurrentIndex > upcomingPlatformIndex) {
				continue;
			}

			final double divergenceDistance = vehicleExtraData.immutablePath.get(divCurrentIndex).getStartDistance();
			final double distanceToDivergence = divergenceDistance - railProgress;

			final double maxAllowedProgress = (speed != 0) ? (divergenceDistance + 0.01) : (divergenceDistance + 2.0);
			if (railProgress > maxAllowedProgress) {
				continue;
			}

			// Active in the station approach area (within 500m of the divergence point)
			if (distanceToDivergence > 500.0) {
				continue;
			}

			final int upcomingPlatformEndIndex = RoutingPathData.findPlatformEnd(vehicleExtraData.immutablePath, upcomingPlatformIndex);

			boolean currentBranchOccupied = false;
			for (int i = divCurrentIndex; i <= upcomingPlatformEndIndex; i++) {
				final PathData curPd = vehicleExtraData.immutablePath.get(i);
				for (int p = 0; p < 2; p++) {
					VehiclePosition vp = Data.tryGet(vehiclePositions.get(p), curPd.getOrderedPosition1(), curPd.getOrderedPosition2());
					if (vp == null) {
						vp = Data.tryGet(vehiclePositions.get(p), curPd.getOrderedPosition2(), curPd.getOrderedPosition1());
					}
					if (vp != null && vp.getClosestOverlap(0, curPd.getRailLength(), curPd.reversePositions, id) >= 0) {
						currentBranchOccupied = true;
						break;
					}
				}
				if (currentBranchOccupied) {
					break;
				}
			}

			// If current branch is not physically occupied, check if another vehicle is claiming this platform
			if (!currentBranchOccupied && emtra$isPlatformClaimedByAnotherVehicle(upcomingPlatformId, distanceToDivergence)) {
				currentBranchOccupied = true;
			}

			// If current platform track is physically free and not claimed, stay on it!
			if (!currentBranchOccupied) {
				continue;
			}

			final int altPlatformStartIndex = RoutingPathData.findPlatformIndex(altPath.alternatePath, divAltIndex, altPath.alternatePlatformId);
			// A turnback marker is not a platform; reject incomplete candidate paths.
			if (altPlatformStartIndex < 0) {
				continue;
			}
			final int altPlatformEndIndex = RoutingPathData.findPlatformEnd(altPath.alternatePath, altPlatformStartIndex);

			int mergeCurrentIndex = -1;
			int mergeAltIndex = -1;
			boolean isWrapAroundMerge = false;
			final int searchAltStart = altPlatformEndIndex + 1;

			final IVehicleExtraData duckExtraData = (IVehicleExtraData) (Object) vehicleExtraData;

			for (int i = upcomingPlatformEndIndex + 1; i < vehicleExtraData.immutablePath.size(); i++) {
				final PathData curPd = vehicleExtraData.immutablePath.get(i);
				for (int j = searchAltStart; j < altPath.alternatePath.size(); j++) {
					final PathData altPd = altPath.alternatePath.get(j);
					if (curPd.isSameRail(altPd)) {
						mergeCurrentIndex = i;
						mergeAltIndex = j;
						break;
					}
				}
				if (mergeCurrentIndex >= 0) {
					break;
				}
			}

			if (mergeCurrentIndex < 0 && duckExtraData.emtra$getRepeatIndex2() > 0) {
				for (int i = 0; i <= upcomingPlatformIndex; i++) {
					final PathData curPd = vehicleExtraData.immutablePath.get(i);
					for (int j = searchAltStart; j < altPath.alternatePath.size(); j++) {
						final PathData altPd = altPath.alternatePath.get(j);
						if (curPd.isSameRail(altPd)) {
							mergeCurrentIndex = i;
							mergeAltIndex = j;
							isWrapAroundMerge = true;
							break;
						}
					}
					if (mergeCurrentIndex >= 0) {
						break;
					}
				}
			}

			if (mergeCurrentIndex < 0) {
				final boolean hasSubsequentPlatforms = RoutingPathData.hasPlatformAfter(vehicleExtraData.immutablePath, upcomingPlatformEndIndex, data);

				if (!hasSubsequentPlatforms && duckExtraData.emtra$getRepeatIndex2() == 0) {
					// Only a complete return to THIS vehicle's siding may replace the tail.
					if (altPath.alternatePath.size() > altPlatformEndIndex + 1
							&& Utilities.getElement(altPath.alternatePath, -1).getSavedRailBaseId() == siding.getId()
							&& Utilities.getElement(vehicleExtraData.immutablePath, -1).getSavedRailBaseId() == siding.getId()) {
						mergeCurrentIndex = vehicleExtraData.immutablePath.size();
						mergeAltIndex = altPath.alternatePath.size();
					}
				}
			}

			if (mergeCurrentIndex < 0 || mergeAltIndex < 0) {
				continue;
			}

			final int checkAltEnd = altPlatformEndIndex;
			boolean altBlocked = false;
			for (int j = divAltIndex; j <= checkAltEnd; j++) {
				final PathData altPd = altPath.alternatePath.get(j);
				for (int p = 0; p < 2; p++) {
					VehiclePosition vp = Data.tryGet(vehiclePositions.get(p), altPd.getOrderedPosition1(), altPd.getOrderedPosition2());
					if (vp == null) {
						vp = Data.tryGet(vehiclePositions.get(p), altPd.getOrderedPosition2(), altPd.getOrderedPosition1());
					}
					if (vp != null && vp.getClosestOverlap(0, altPd.getRailLength(), altPd.reversePositions, id) >= 0) {
						altBlocked = true;
						break;
					}
				}
				if (altBlocked) {
					break;
				}
			}

			if (altBlocked) {
				continue;
			}

			if (emtra$isPlatformClaimedByAnotherVehicle(altPath.alternatePlatformId, distanceToDivergence)) {
				continue;
			}

			final ObjectArrayList<PathData> newPath = new ObjectArrayList<>();
			for (int i = 0; i < divCurrentIndex; i++) {
				newPath.add(vehicleExtraData.immutablePath.get(i));
			}

			double currentDist = newPath.isEmpty() ? 0 : Utilities.getElement(newPath, -1).getEndDistance();
			for (int j = divAltIndex; j < mergeAltIndex; j++) {
				final PathData orig = altPath.alternatePath.get(j);
				final double start = currentDist;
				final double end = start + orig.getRailLength();
				// Preserve this service's dwell times, including Magic's skipped stops.
				newPath.add(RoutingPathData.copyForService(orig, start, end, vehicleExtraData.immutablePath, data));
				currentDist = end;
			}

			final long oldRepeat1 = duckExtraData.emtra$getRepeatIndex1();
			final long oldRepeat2 = duckExtraData.emtra$getRepeatIndex2();
			long newRepeatIndex1 = oldRepeat1;
			long newRepeatIndex2 = 0;
			double newTotalDistance;

			if (isWrapAroundMerge) {
				final int loopEnd = oldRepeat2 > 0 ? (int) oldRepeat2 : vehicleExtraData.immutablePath.size();
				for (int i = mergeCurrentIndex; i < loopEnd; i++) {
					final PathData orig = vehicleExtraData.immutablePath.get(i);
					final double start = currentDist;
					final double end = start + orig.getRailLength();
					newPath.add(new PathData(orig, start, end));
					currentDist = end;
				}

				newRepeatIndex1 = divCurrentIndex;
				newRepeatIndex2 = newPath.size();
				newTotalDistance = currentDist;

				if (oldRepeat2 > 0) {
					newPath.add(new PathData(new PathData(new JsonReader(new JsonObject())), currentDist, Double.MAX_VALUE));
				}
			} else {
				final int delta = (mergeAltIndex - divAltIndex) - (mergeCurrentIndex - divCurrentIndex);
				for (int i = mergeCurrentIndex; i < vehicleExtraData.immutablePath.size(); i++) {
					final PathData orig = vehicleExtraData.immutablePath.get(i);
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
					newRepeatIndex2 = oldRepeat2 + delta;
					newTotalDistance = newRepeatIndex2 < newPath.size() ? Utilities.getElement(newPath, (int) newRepeatIndex2).getStartDistance() : Utilities.getElement(newPath, -1).getEndDistance();
				} else {
					newRepeatIndex2 = 0;
					newTotalDistance = Utilities.getElement(newPath, -1).getEndDistance();
				}
			}

			PathData.writePathCache(newPath, data, transportMode);
			final var oldPath = vehicleExtraData.immutablePath;
			duckExtraData.emtra$setPath(newPath, newRepeatIndex1, newRepeatIndex2, newTotalDistance);
			MagicMtrCompat.alignTimetable((Vehicle) (Object) this, oldPath, vehicleExtraData.immutablePath, divCurrentIndex);
			setNextStoppingIndex();
			stoppingCooldown = 0;
			EmtraSignals.clearVehicleReservations(data, id);
			emtra$lastDiversionTime = System.currentTimeMillis();
			Main.LOGGER.info("Vehicle {} diverted to alternate platform {} at stop {}", id, altPath.alternatePlatformId, altPath.stopIndex);
			break;
		}
	}
}
