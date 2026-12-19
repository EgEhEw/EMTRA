package com.egehew.emtra.mixin;

import com.egehew.emtra.data.AlternatePath;
import com.egehew.emtra.compat.MagicMtrCompat;
import com.egehew.emtra.data.RoutingPathData;
import com.egehew.emtra.duck.IDepotAlternatePaths;
import com.egehew.emtra.duck.ISidingVehicles;
import com.egehew.emtra.duck.IVehicle;
import com.egehew.emtra.duck.IVehicleExtraData;
import com.egehew.emtra.signal.EmtraSignalNetwork;
import com.egehew.emtra.signal.EmtraSignals;
import com.egehew.emtra.signal.SignalConfig;
import org.mtr.core.Main;
import org.mtr.core.data.*;
import org.mtr.core.generated.data.VehicleSchema;
import org.mtr.core.tool.Utilities;
import org.mtr.libraries.it.unimi.dsi.fastutil.longs.Long2LongAVLTreeMap;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.Object2ObjectAVLTreeMap;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectImmutableList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import javax.annotation.Nullable;
import java.util.List;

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
	private boolean emtra$isVehiclePhysicallyOverlapping(
			Vehicle otherVehicle,
			@Nullable List<PathData> branchPath,
			int branchStartIdx,
			int branchEndIdx,
			long targetPlatformId
	) {
		if (otherVehicle == null || otherVehicle.getId() == this.id || !otherVehicle.getIsOnRoute()
				|| otherVehicle.vehicleExtraData == null || !((Object) otherVehicle instanceof IVehicle)) {
			return false;
		}
		final ObjectImmutableList<PathData> otherPath = otherVehicle.vehicleExtraData.immutablePath;
		if (otherPath.isEmpty()) {
			return false;
		}
		final double otherHead = ((IVehicle) (Object) otherVehicle).emtra$getRailProgress();
		final double otherTail = Math.max(0.0D, otherHead - otherVehicle.vehicleExtraData.getTotalVehicleLength());
		if (emtra$intervalOverlapsBranch(otherPath, otherTail, otherHead, branchPath, branchStartIdx, branchEndIdx, targetPlatformId)) {
			return true;
		}
		if ((Object) otherVehicle.vehicleExtraData instanceof IVehicleExtraData) {
			final IVehicleExtraData otherExtra = (IVehicleExtraData) (Object) otherVehicle.vehicleExtraData;
			final int r1 = (int) otherExtra.emtra$getRepeatIndex1();
			final int r2 = (int) otherExtra.emtra$getRepeatIndex2();
			if (r2 > 0 && r1 >= 0 && r1 < otherPath.size()) {
				final double repeatStart = otherPath.get(r1).getStartDistance();
				if (otherHead >= repeatStart && otherTail < repeatStart) {
					final double totalDist = otherExtra.emtra$getTotalDistance();
					final double wrapStart = Math.max(repeatStart, totalDist - (repeatStart - otherTail));
					return emtra$intervalOverlapsBranch(otherPath, wrapStart, totalDist, branchPath, branchStartIdx, branchEndIdx, targetPlatformId);
				}
			}
		}
		return false;
	}

	@Unique
	private static boolean emtra$intervalOverlapsBranch(
			ObjectImmutableList<PathData> otherPath,
			double intervalStart,
			double intervalEnd,
			@Nullable List<PathData> branchPath,
			int branchStartIdx,
			int branchEndIdx,
			long targetPlatformId
	) {
		if (intervalEnd - intervalStart <= 1.0E-3D) {
			return false;
		}
		final int headIdx = Utilities.getIndexFromConditionalList(otherPath, intervalEnd);
		for (int i = Math.min(headIdx, otherPath.size() - 1); i >= 0; i--) {
			final PathData opd = otherPath.get(i);
			if (opd.getEndDistance() < intervalStart - 0.01D) {
				break;
			}
			if (opd.getStartDistance() > intervalEnd + 0.01D) {
				continue;
			}
			if (targetPlatformId != 0L && opd.getSavedRailBaseId() == targetPlatformId) {
				return true;
			}
			if (branchPath != null) {
				final Position op1 = opd.getOrderedPosition1();
				final Position op2 = opd.getOrderedPosition2();
				final int hi = Math.min(branchEndIdx, branchPath.size() - 1);
				for (int j = Math.max(0, branchStartIdx); j <= hi; j++) {
					final PathData bpd = branchPath.get(j);
					if (op1.equals(bpd.getOrderedPosition1()) && op2.equals(bpd.getOrderedPosition2())) {
						return true;
					}
				}
			}
		}
		return false;
	}

	@Unique
	private boolean emtra$isBranchPhysicallyOccupied(
			List<PathData> branchPath,
			int startIdx,
			int endIdx,
			long targetPlatformId,
			@Nullable ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> vehiclePositions
	) {
		final int lo = Math.max(0, startIdx);
		final int hi = Math.min(endIdx, branchPath.size() - 1);
		if (vehiclePositions != null) {
			for (int i = lo; i <= hi; i++) {
				final PathData pd = branchPath.get(i);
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
		if (data != null && data.sidings != null) {
			for (final Siding s : data.sidings) {
				if ((Object) s instanceof ISidingVehicles) {
					for (final Vehicle otherVehicle : ((ISidingVehicles) (Object) s).emtra$getVehicles()) {
						if (emtra$isVehiclePhysicallyOverlapping(otherVehicle, branchPath, lo, hi, targetPlatformId)) {
							return true;
						}
					}
				}
			}
		}
		return false;
	}

	/**
	 * True if another vehicle is already physically on {@code platformId} or strictly AHEAD of this vehicle
	 * heading into {@code platformId}. Never triggers diversion because of a vehicle BEHIND us.
	 */
	@Unique
	private boolean emtra$isCurrentPlatformClaimedAhead(long platformId, double ourDistance) {
		if (data == null || data.sidings == null) {
			return false;
		}
		for (final Siding s : data.sidings) {
			if ((Object) s instanceof ISidingVehicles) {
				for (final Vehicle otherVehicle : ((ISidingVehicles) (Object) s).emtra$getVehicles()) {
					if (otherVehicle != null && otherVehicle.getId() != this.id && otherVehicle.getIsOnRoute()
							&& (Object) otherVehicle instanceof IVehicle) {
						if (emtra$isVehiclePhysicallyOverlapping(otherVehicle, null, 0, -1, platformId)) {
							return true;
						}
						final IVehicle duckOther = (IVehicle) (Object) otherVehicle;
						if (duckOther.emtra$getUpcomingPlatformId() == platformId) {
							final double otherDist = duckOther.emtra$getDistanceToUpcomingPlatform();
							if (otherDist < ourDistance - 1.0D || (Math.abs(otherDist - ourDistance) <= 1.0D && otherVehicle.getId() < this.id)) {
								return true;
							}
						}
					}
				}
			}
		}
		return false;
	}

	/**
	 * True if ANY other vehicle is physically on {@code platformId} or already claiming {@code platformId}
	 * within the station approach window, preventing two vehicles from diverting into the same alternate platform.
	 */
	@Unique
	private boolean emtra$isAlternatePlatformClaimed(long platformId, double ourDistance) {
		if (data == null || data.sidings == null) {
			return false;
		}
		final double claimWindow = Math.max(ourDistance + 100.0D, 500.0D);
		for (final Siding s : data.sidings) {
			if ((Object) s instanceof ISidingVehicles) {
				for (final Vehicle otherVehicle : ((ISidingVehicles) (Object) s).emtra$getVehicles()) {
					if (otherVehicle != null && otherVehicle.getId() != this.id && otherVehicle.getIsOnRoute()
							&& (Object) otherVehicle instanceof IVehicle) {
						if (emtra$isVehiclePhysicallyOverlapping(otherVehicle, null, 0, -1, platformId)) {
							return true;
						}
						final IVehicle duckOther = (IVehicle) (Object) otherVehicle;
						if (duckOther.emtra$getUpcomingPlatformId() == platformId) {
							final double otherDist = duckOther.emtra$getDistanceToUpcomingPlatform();
							if (otherDist <= claimWindow) {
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
	private long emtra$lastDiversionSimMillis = Long.MIN_VALUE;

	/**
	 * Auto-heals any repeating vehicle whose persisted {@code railProgress} exceeded {@code totalDistance}
	 * (e.g. from older saves after wrap-around path bloat) before MTR indexes {@code immutablePath}.
	 */
	@Inject(method = "simulate", at = @At("HEAD"))
	private void emtra$healOutOfRangeProgress(
			long millisElapsed,
			@Nullable ObjectArrayList<Object2ObjectAVLTreeMap<Position, Object2ObjectAVLTreeMap<Position, VehiclePosition>>> vehiclePositions,
			@Nullable Long2LongAVLTreeMap vehicleTimesAlongRoute,
			CallbackInfo ci
	) {
		if (isClientside || vehicleExtraData == null || !((Object) vehicleExtraData instanceof IVehicleExtraData)) {
			return;
		}
		if (!((Vehicle) (Object) this).getIsOnRoute()) {
			return;
		}
		final IVehicleExtraData extra = (IVehicleExtraData) (Object) vehicleExtraData;
		final double repaired = RoutingPathData.wrapCorruptedProgress(
				vehicleExtraData.immutablePath,
				railProgress,
				extra.emtra$getRepeatIndex1(),
				extra.emtra$getRepeatIndex2(),
				extra.emtra$getTotalDistance()
		);
		if (repaired >= 0.0D) {
			Main.LOGGER.warn("Auto-healed out-of-range railProgress {} -> {} for vehicle {}", railProgress, repaired, id);
			railProgress = repaired;
			setNextStoppingIndex();
			stoppingCooldown = 0;
		}
	}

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
		return emtra$isBranchPhysicallyOccupied(vehicleExtraData.immutablePath, currentIndex, maxIndex, targetPlatformId, vehiclePositions);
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

		final long simNow = data.getCurrentMillis();
		if (emtra$lastDiversionSimMillis != Long.MIN_VALUE && simNow >= emtra$lastDiversionSimMillis && simNow - emtra$lastDiversionSimMillis < 2000L) {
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

		final double deceleration = vehicleExtraData.getDeceleration();
		final double safeStoppingDistance = (speed > 0.0D && deceleration > 0.0D)
				? (0.5D * speed * speed / deceleration)
				: 0.0D;

		// Create-style best-candidate selection: evaluate ALL valid alternate paths and pick the lowest-cost
		// (clearest signal state, then shortest branch) option strictly better than staying on the current branch.
		AlternatePath bestAltPath = null;
		int bestDivCurrentIndex = -1;
		int bestDivAltIndex = -1;
		int bestAltPlatformStartIndex = -1;
		int bestMergeCurrentIndex = -1;
		int bestMergeAltIndex = -1;
		boolean bestIsWrapAroundMerge = false;
		int bestAltPenalty = Integer.MAX_VALUE;
		double bestAltCost = Double.MAX_VALUE;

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

			// Never divert once the vehicle's front has reached or passed the switch divergence point.
			if (railProgress >= divergenceDistance - 0.1D) {
				continue;
			}
			// Never divert a moving train past its safe braking point before the switch:
			// clearing reservations mid-throat would let an opposing train enter the switch simultaneously.
			if (speed > 0.0D && distanceToDivergence < safeStoppingDistance + 2.0D) {
				continue;
			}

			// Active in the station approach area (within 500m of the divergence point)
			if (distanceToDivergence > 500.0) {
				continue;
			}

			final int upcomingPlatformEndIndex = RoutingPathData.findPlatformEnd(vehicleExtraData.immutablePath, upcomingPlatformIndex);

			int currentPenalty = EmtraSignalNetwork.BRANCH_PENALTY_CLEAR;
			if (emtra$isBranchPhysicallyOccupied(vehicleExtraData.immutablePath, divCurrentIndex, upcomingPlatformEndIndex, upcomingPlatformId, vehiclePositions)
					|| emtra$isCurrentPlatformClaimedAhead(upcomingPlatformId, distanceToDivergence)) {
				currentPenalty = EmtraSignalNetwork.BRANCH_PENALTY_BLOCKED;
			} else {
				currentPenalty = EmtraSignals.evaluateBranchSignalPenalty(data, vehicleExtraData.immutablePath, divCurrentIndex, upcomingPlatformEndIndex, id);
			}

			// Stay on primary whenever its track and leading signals are clear/green!
			if (currentPenalty <= EmtraSignalNetwork.BRANCH_PENALTY_CLEAR) {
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
			final long oldRepeat1 = duckExtraData.emtra$getRepeatIndex1();
			final long oldRepeat2 = duckExtraData.emtra$getRepeatIndex2();
			final int loopEndLimit = oldRepeat2 > 0
					? Math.min((int) oldRepeat2, vehicleExtraData.immutablePath.size())
					: vehicleExtraData.immutablePath.size();

			for (int i = upcomingPlatformEndIndex + 1; i < loopEndLimit; i++) {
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

			if (mergeCurrentIndex < 0 && oldRepeat2 > 0) {
				// Restrict wrap-around merge strictly inside the repeating loop [oldRepeat1 .. divCurrentIndex - 1]
				// so mergeCurrentIndex is guaranteed to exist in newPath without duplicating the route!
				final int wrapStart = Math.max(0, Math.min((int) oldRepeat1, divCurrentIndex));
				for (int i = wrapStart; i < divCurrentIndex; i++) {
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

				if (!hasSubsequentPlatforms && oldRepeat2 == 0) {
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

			// For a wrap-around merge on a repeating route, require a scheduled dwell stop in [mergeCurrentIndex..divCurrentIndex-1]
			// so the loop never closes at a mid-track switch (which would cause a phantom stop and sideways car teleport).
			final double vehicleLength = vehicleExtraData.getTotalVehicleLength();
			if (isWrapAroundMerge && RoutingPathData.findWrapCloseIndex(vehicleExtraData.immutablePath, mergeCurrentIndex, divCurrentIndex, vehicleLength) < 0) {
				continue;
			}

			if (emtra$isBranchPhysicallyOccupied(altPath.alternatePath, divAltIndex, altPlatformEndIndex, altPath.alternatePlatformId, vehiclePositions)) {
				continue;
			}

			if (emtra$isAlternatePlatformClaimed(altPath.alternatePlatformId, distanceToDivergence)) {
				continue;
			}

			// Create-style signal check across the entire switch/throat AND alternate platform (including forced-RED & crossing locks).
			final int altSignalPenalty = EmtraSignals.evaluateBranchSignalPenalty(data, altPath.alternatePath, divAltIndex, altPlatformEndIndex, id);
			if (altSignalPenalty >= EmtraSignalNetwork.BRANCH_PENALTY_BLOCKED || altSignalPenalty >= currentPenalty) {
				continue;
			}

			final double altBranchLen = Math.max(0.0D,
					altPath.alternatePath.get(altPlatformEndIndex).getEndDistance()
							- altPath.alternatePath.get(divAltIndex).getStartDistance());
			final double altCost = altSignalPenalty + altBranchLen * 0.01D;
			if (altPenaltyBetter(altSignalPenalty, altCost, bestAltPenalty, bestAltCost)) {
				bestAltPath = altPath;
				bestDivCurrentIndex = divCurrentIndex;
				bestDivAltIndex = divAltIndex;
				bestAltPlatformStartIndex = altPlatformStartIndex;
				bestMergeCurrentIndex = mergeCurrentIndex;
				bestMergeAltIndex = mergeAltIndex;
				bestIsWrapAroundMerge = isWrapAroundMerge;
				bestAltPenalty = altSignalPenalty;
				bestAltCost = altCost;
			}
		}

		if (bestAltPath == null) {
			return;
		}

		final IVehicleExtraData duckExtraData = (IVehicleExtraData) (Object) vehicleExtraData;
		final long oldRepeat1 = duckExtraData.emtra$getRepeatIndex1();
		final long oldRepeat2 = duckExtraData.emtra$getRepeatIndex2();
		final double vehicleLength = vehicleExtraData.getTotalVehicleLength();
		final RoutingPathData.SpliceResult spliced = RoutingPathData.spliceAlternatePath(
				vehicleExtraData.immutablePath,
				bestAltPath.alternatePath,
				bestDivCurrentIndex,
				bestDivAltIndex,
				bestAltPlatformStartIndex,
				bestMergeCurrentIndex,
				bestMergeAltIndex,
				bestIsWrapAroundMerge,
				oldRepeat1,
				oldRepeat2,
				vehicleLength,
				data
		);

		// Never shrink immutablePath below the caller's live currentIndex (prevents writeVehiclePositions OOB).
		if (spliced.path.size() <= currentIndex) {
			return;
		}

		PathData.writePathCache(spliced.path, data, transportMode);
		final var oldPath = vehicleExtraData.immutablePath;
		duckExtraData.emtra$setPath(spliced.path, spliced.repeatIndex1, spliced.repeatIndex2, spliced.totalDistance);
		MagicMtrCompat.alignTimetable((Vehicle) (Object) this, oldPath, vehicleExtraData.immutablePath, bestDivCurrentIndex);
		setNextStoppingIndex();
		stoppingCooldown = 0;
		EmtraSignals.clearVehicleReservations(data, id);
		emtra$lastDiversionSimMillis = simNow;
		Main.LOGGER.info("Vehicle {} diverted to alternate platform {} at stop {} (signalPenalty={})", id, bestAltPath.alternatePlatformId, bestAltPath.stopIndex, bestAltPenalty);
	}

	@Unique
	private static boolean altPenaltyBetter(int penalty, double cost, int bestPenalty, double bestCost) {
		return penalty < bestPenalty || (penalty == bestPenalty && cost < bestCost);
	}
}
