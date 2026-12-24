package com.egehew.emtra.render.mixin;

import com.egehew.emtra.render.VehicleSeatPart;
import org.mtr.core.serializer.ReaderBase;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArraySet;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.mtr.mapping.holder.Box;
import org.mtr.mapping.holder.Identifier;
import org.mtr.mod.MutableBox;
import org.mtr.mod.generated.resource.ModelPropertiesPartSchema;
import org.mtr.mod.resource.ModelPropertiesPart;
import org.mtr.mod.resource.OptimizedModelWrapper;
import org.mtr.mod.resource.PartCondition;
import org.mtr.mod.resource.PartPosition;
import org.mtr.mod.resource.PartType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.function.Supplier;

@Mixin(value = ModelPropertiesPart.class, remap = false)
public abstract class ModelPropertiesPartSeatsMixin extends ModelPropertiesPartSchema implements VehicleSeatPart {
	@Unique private ObjectArraySet<Box> emtra$seats;

	protected ModelPropertiesPartSeatsMixin(ReaderBase reader) {
		super(reader);
	}

	@Shadow
	private static Box addBox(Box bounds, double x, double y, double z, boolean flipped) {
		throw new AssertionError();
	}

	@Inject(method = "lambda$writeCache$8", at = @At("HEAD"), require = 1, cancellable = true)
	private void emtra$cacheBlockbenchSeats(Identifier texture, ObjectArrayList<?> cubes,
			Object2ObjectOpenHashMap<?, ?> materials, Object2ObjectOpenHashMap<?, ?> closedMaterials,
			OptimizedModelWrapper doorModel, MutableBox bounds, ObjectArrayList<?> displays,
			ObjectArraySet<Box> floors, ObjectArraySet<Box> doors, ObjectArrayList<PartPosition> normal,
			ObjectArrayList<PartPosition> flipped, CallbackInfo ci) {
		if (type == PartType.NORMAL && com.egehew.emtra.passenger.PassengerSurfaces.capture(texture,names,positionDefinitions,normal,flipped)) {
			ci.cancel();
			return;
		}
		emtra$cacheSeats(bounds, normal, flipped, 0, false);
	}

	@Inject(method = "lambda$writeCache$13", at = @At("HEAD"), require = 1, cancellable = true)
	private void emtra$cacheObjSeats(ObjectArrayList<?> models, Object2ObjectOpenHashMap<?, ?> materials,
			double modelYOffset, Object2ObjectOpenHashMap<?, ?> closedMaterials, Supplier<?> doorModel,
			MutableBox bounds, ObjectArrayList<PartPosition> normal, ObjectArrayList<PartPosition> flipped,
			CallbackInfo ci) {
		if (type == PartType.NORMAL && com.egehew.emtra.passenger.PassengerSurfaces.capture(
				com.egehew.emtra.passenger.PassengerSurfaces.captureTexture(), names, positionDefinitions, normal, flipped)) {
			ci.cancel();
			return;
		}
		emtra$cacheSeats(bounds, normal, flipped, modelYOffset * 16, true);
	}

	@Unique
	private void emtra$cacheSeats(MutableBox bounds, List<PartPosition> normal, List<PartPosition> flipped,
			double yOffset, boolean obj) {
		if (type != PartType.SEAT || bounds.getAll().isEmpty()) return;
		if (emtra$seats == null) emtra$seats = new ObjectArraySet<>();

		for (PartPosition position : normal) emtra$addSeats(bounds, position, yOffset, false, obj);
		for (PartPosition position : flipped) emtra$addSeats(bounds, position, yOffset, true, obj);
	}

	@Unique
	private void emtra$addSeats(MutableBox bounds, PartPosition position, double yOffset, boolean flipped, boolean obj) {
		PartPositionAccessor coordinates = (PartPositionAccessor) (Object) position;
		// OBJ translates in model space before flipping. Blockbench follows MTR's floor-box convention.
		double x = obj || flipped ? -coordinates.emtra$x() : coordinates.emtra$x();
		double y = (obj ? -coordinates.emtra$y() : coordinates.emtra$y()) + yOffset;
		double z = obj && flipped ? -coordinates.emtra$z() : coordinates.emtra$z();
		for (Box box : bounds.getAll()) emtra$seats.add(addBox(box, x, y, z, flipped));
	}

	@Override
	public List<Box> emtra$seatBoxes() {
		return emtra$seats == null ? List.of() : List.copyOf(emtra$seats);
	}

	@Override
	public PartCondition emtra$seatCondition() {
		return condition;
	}
}
