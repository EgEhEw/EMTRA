package com.egehew.emtra.render.mixin;

import com.egehew.emtra.screen.PassengerScreen;
import org.mtr.core.data.Depot;
import org.mtr.core.data.Siding;
import org.mtr.core.data.TransportMode;
import org.mtr.mapping.holder.ClickableWidget;
import org.mtr.mapping.holder.MinecraftClient;
import org.mtr.mapping.holder.MutableText;
import org.mtr.mapping.holder.Screen;
import org.mtr.mapping.mapper.ButtonWidgetExtension;
import org.mtr.mapping.mapper.CheckboxWidgetExtension;
import org.mtr.mapping.mapper.ScreenExtension;
import org.mtr.mapping.mapper.TextFieldWidgetExtension;
import org.mtr.mapping.mapper.TextHelper;
import org.mtr.mod.client.IDrawing;
import org.mtr.mod.screen.SavedRailScreenBase;
import org.mtr.mod.screen.SidingScreen;
import org.mtr.mod.screen.WidgetShorterSlider;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = SidingScreen.class, remap = false)
public abstract class PassengerSidingScreenMixin extends SavedRailScreenBase<Siding, Depot> {
	@Shadow @Final private ButtonWidgetExtension buttonSelectTrain;
	@Shadow @Final private CheckboxWidgetExtension buttonUnlimitedTrains;
	@Shadow @Final private CheckboxWidgetExtension buttonIsManual;
	@Shadow @Final private CheckboxWidgetExtension buttonEarlyVehicleIncreaseDwellTime;
	@Shadow @Final private TextFieldWidgetExtension textFieldMaxTrains;
	@Shadow @Final private WidgetShorterSlider sliderAccelerationConstant;
	@Shadow @Final private WidgetShorterSlider sliderDecelerationConstant;
	@Shadow @Final private WidgetShorterSlider sliderDelayedVehicleSpeedIncreasePercentage;
	@Shadow @Final private WidgetShorterSlider sliderDelayedVehicleReduceDwellTimePercentage;
	@Shadow @Final private WidgetShorterSlider sliderMaxManualSpeed;
	@Unique private Runnable emtra$restoreDraft;

	protected PassengerSidingScreenMixin(Siding siding, TransportMode mode, ScreenExtension parent, MutableText... labels) {
		super(siding, mode, parent, labels);
	}

	@Inject(method = "init2", at = @At("TAIL"))
	private void emtra$passengerButton(CallbackInfo ci) {
		if (emtra$restoreDraft != null) {
			emtra$restoreDraft.run();
			emtra$restoreDraft = null;
		}
		if (savedRailBase.area == null) return;
		int x = buttonSelectTrain.getX2();
		int y = buttonSelectTrain.getY2();
		int width = buttonSelectTrain.getWidth2();
		int w = Math.min(138, Math.max(30, width - 60));
		String label = w >= 126 ? "Passenger Information" : w >= 68 ? "Passengers" : "PIS";
		IDrawing.setPositionAndWidth(buttonSelectTrain, x, y, width - w - 2);
		addChild(new ClickableWidget(new ButtonWidgetExtension(x + width - w, y, w, 20,
				TextHelper.literal(label), button -> emtra$editPassengers())));
	}

	@Unique
	private void emtra$editPassengers() {
		Depot depot = savedRailBase.area;
		if (depot == null) return;
		// MTR reinitializes the sliders from saved values on return from a child screen.
		WidgetShorterSlider[] sliders = {sliderAccelerationConstant, sliderDecelerationConstant,
				sliderDelayedVehicleSpeedIncreasePercentage, sliderDelayedVehicleReduceDwellTimePercentage,
				sliderMaxManualSpeed, sliderDwellTimeMin, sliderDwellTimeSec};
		int[] values = new int[sliders.length];
		for (int i = 0; i < sliders.length; i++) values[i] = sliders[i].getIntValue();
		boolean manual = buttonIsManual.isChecked2();
		boolean unlimited = buttonUnlimitedTrains.isChecked2();
		boolean early = buttonEarlyVehicleIncreaseDwellTime.isChecked2();
		String max = textFieldMaxTrains.getText2();
		emtra$restoreDraft = () -> {
			buttonIsManual.setChecked(manual);
			buttonUnlimitedTrains.setChecked(unlimited);
			buttonEarlyVehicleIncreaseDwellTime.setChecked(early);
			textFieldMaxTrains.setText2(max);
			for (int i = 0; i < sliders.length; i++) sliders[i].setValue(values[i]);
		};
		MinecraftClient.getInstance().openScreen(new Screen(new PassengerScreen(this, depot, savedRailBase)));
	}
}
