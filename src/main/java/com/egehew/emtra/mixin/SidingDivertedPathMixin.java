package com.egehew.emtra.mixin;

import com.egehew.emtra.EmtraMod;
import com.egehew.emtra.compat.MagicMtrCompat;
import com.egehew.emtra.data.DivertedVehicleState;
import com.egehew.emtra.duck.IVehicleExtraData;
import org.mtr.core.data.Data;
import org.mtr.core.data.PathData;
import org.mtr.core.data.Position;
import org.mtr.core.data.Siding;
import org.mtr.core.data.TransportMode;
import org.mtr.core.data.Vehicle;
import org.mtr.core.generated.data.SidingSchema;
import org.mtr.core.serializer.ReaderBase;
import org.mtr.core.serializer.WriterBase;
import org.mtr.libraries.it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArraySet;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * Persists and restores EMTRA-diverted vehicle paths inside {@link Siding#serializeFullData} / {@link Siding#init}.
 * Only touches disk saves (never network vehicle update packets), preventing diverted trains from collapsing
 * onto the primary platform track on save/reload.
 */
@Mixin(value = Siding.class, remap = false)
public abstract class SidingDivertedPathMixin extends SidingSchema {

	protected SidingDivertedPathMixin(double railLength, Position position1, Position position2, TransportMode transportMode, Data data) {
		super(railLength, position1, position2, transportMode, data);
	}

	@Shadow
	@Final
	private ObjectArraySet<Vehicle> vehicles;

	@Unique
	private final Long2ObjectOpenHashMap<DivertedVehicleState> emtra$savedDivertedPaths = new Long2ObjectOpenHashMap<>();

	@Inject(method = "<init>(Lorg/mtr/core/serializer/ReaderBase;Lorg/mtr/core/data/Data;)V", at = @At("TAIL"))
	private void emtra$readDivertedVehicles(ReaderBase readerBase, Data data, CallbackInfo ci) {
		readerBase.iterateReaderArray(DivertedVehicleState.KEY_ARRAY, emtra$savedDivertedPaths::clear, child -> {
			final DivertedVehicleState state = DivertedVehicleState.readEntry(child);
			if (state != null) {
				emtra$savedDivertedPaths.put(state.vehicleId, state);
			}
		});
	}

	@Inject(method = "serializeFullData", at = @At("TAIL"))
	private void emtra$writeDivertedVehicles(WriterBase writerBase, CallbackInfo ci) {
		if (vehicles == null || vehicles.isEmpty()) {
			return;
		}
		final List<Vehicle> diverted = new ArrayList<>();
		for (final Vehicle vehicle : vehicles) {
			if (vehicle != null
					&& vehicle.vehicleExtraData != null
					&& !vehicle.vehicleExtraData.immutablePath.isEmpty()
					&& (Object) vehicle.vehicleExtraData instanceof IVehicleExtraData extra
					&& extra.emtra$hasCustomPath()) {
				diverted.add(vehicle);
			}
		}
		if (diverted.isEmpty()) {
			return;
		}
		final WriterBase.Array array = writerBase.writeArray(DivertedVehicleState.KEY_ARRAY);
		for (final Vehicle vehicle : diverted) {
			final IVehicleExtraData extra = (IVehicleExtraData) (Object) vehicle.vehicleExtraData;
			DivertedVehicleState.writeEntry(
					array.writeChild(),
					vehicle.getId(),
					extra.emtra$getDynamicRepeatIndex1(),
					extra.emtra$getDynamicRepeatIndex2(),
					extra.emtra$getDynamicTotalDistance(),
					vehicle.vehicleExtraData.immutablePath
			);
		}
	}

	@Inject(method = "init", at = @At("TAIL"))
	private void emtra$restoreDivertedVehicles(CallbackInfo ci) {
		if (emtra$savedDivertedPaths.isEmpty() || vehicles == null) {
			return;
		}
		int restored = 0;
		for (final Vehicle vehicle : vehicles) {
			if (vehicle == null || vehicle.vehicleExtraData == null || !((Object) vehicle.vehicleExtraData instanceof IVehicleExtraData extra)) {
				continue;
			}
			final DivertedVehicleState saved = emtra$savedDivertedPaths.get(vehicle.getId());
			if (saved == null) {
				continue;
			}
			if (saved.resolveAndValidate(data, transportMode)) {
				final var oldPath = vehicle.vehicleExtraData.immutablePath;
				final int firstDiff = emtra$firstDiffIndex(oldPath, saved.path);
				extra.emtra$setPath(saved.path, saved.repeatIndex1, saved.repeatIndex2, saved.totalDistance);
				MagicMtrCompat.alignTimetable(vehicle, oldPath, vehicle.vehicleExtraData.immutablePath, firstDiff);
				restored++;
			} else {
				EmtraMod.LOGGER.warn("Skipped restoring diverted path for vehicle {} on siding {} because one or more rails no longer exist", vehicle.getId(), id);
			}
		}
		if (restored > 0) {
			EmtraMod.LOGGER.info("Restored {} diverted vehicle path(s) on siding {}", restored, id);
		}
		emtra$savedDivertedPaths.clear();
	}

	@Unique
	private static int emtra$firstDiffIndex(List<PathData> oldPath, List<PathData> newPath) {
		final int limit = Math.min(oldPath.size(), newPath.size());
		for (int i = 0; i < limit; i++) {
			if (!oldPath.get(i).isSameRail(newPath.get(i))) {
				return i;
			}
		}
		return limit;
	}
}
