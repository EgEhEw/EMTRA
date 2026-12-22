package com.egehew.emtra.render.mixin;

import com.egehew.emtra.passenger.PassengerSurfaces;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectObjectImmutablePair;
import org.mtr.mapping.holder.Vector3d;
import com.egehew.emtra.render.RailRenderCache;
import org.mtr.mod.data.VehicleExtension;
import org.mtr.mod.render.*;
import org.mtr.mod.resource.VehicleResource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = RenderVehicles.class, remap = false)
public abstract class PassengerRenderMixin {
	@Inject(method = "lambda$render$12", at = @At("HEAD"))
	private static void emtra$panels(StoredMatrixTransformations pose, VehicleExtension vehicle, int car, int[] doors,
			PositionAndRotation position, ObjectArrayList<?> openings, boolean reversed, ObjectArrayList<?> front,
			ObjectArrayList<?> back, VehicleResource resource, PositionAndRotation adjusted, Vector3d offset,
			ObjectObjectImmutablePair<?,?> details, double roll, int index, DynamicVehicleModel model, CallbackInfo ci) {
		if (index==0 && !RailRenderCache.isShadowPass())
			PassengerSurfaces.render(resource.getId(),car,pose,vehicle,position.position,model.modelProperties.getModelYOffset());
	}
}
