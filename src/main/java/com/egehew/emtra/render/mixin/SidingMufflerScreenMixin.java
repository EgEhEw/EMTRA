package com.egehew.emtra.render.mixin;

import com.egehew.emtra.compat.AlternatePlatformConfig;
import com.egehew.emtra.data.SidingMufflerConfig;
import com.egehew.emtra.duck.ISidingMufflerConfig;
import com.egehew.emtra.render.EmtraClientConfig;
import com.egehew.emtra.screen.SidingMufflerScreen;
import org.mtr.core.data.Depot;
import org.mtr.core.data.Siding;
import org.mtr.core.data.TransportMode;
import org.mtr.mapping.holder.ClickableWidget;
import org.mtr.mapping.holder.MinecraftClient;
import org.mtr.mapping.holder.MutableText;
import org.mtr.mapping.holder.Screen;
import org.mtr.mapping.mapper.ButtonWidgetExtension;
import org.mtr.mapping.mapper.CheckboxWidgetExtension;
import org.mtr.mapping.mapper.GraphicsHolder;
import org.mtr.mapping.mapper.ScreenExtension;
import org.mtr.mapping.mapper.TextHelper;
import org.mtr.mod.client.IDrawing;
import org.mtr.mod.client.MinecraftClientData;
import org.mtr.mod.data.VehicleExtension;
import org.mtr.mod.screen.SavedRailScreenBase;
import org.mtr.mod.screen.SidingScreen;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Collections;

/**
 * Adds the "[✓] Advanced Muffler" checkbox and "[Edit]" button to MTR's {@link SidingScreen}.
 * Uses priority 1100 so it lays out cleanly after MAGIC's {@code SidingScreenMixin} (right beside "Cancellations"),
 * and dynamically follows the manual checkbox when MAGIC is not installed.
 */
@Mixin(value = SidingScreen.class, priority = 1100, remap = false)
public abstract class SidingMufflerScreenMixin extends SavedRailScreenBase<Siding, Depot> {

	@Shadow
	@Final
	private CheckboxWidgetExtension buttonIsManual;

	@Unique
	private CheckboxWidgetExtension emtra$mufflerCheckbox;
	@Unique
	private ClickableWidget emtra$mufflerCheckboxWidget;
	@Unique
	private ButtonWidgetExtension emtra$mufflerEditButton;
	@Unique
	private ClickableWidget emtra$mufflerEditButtonWidget;
	@Unique
	private SidingMufflerConfig emtra$lastCustomConfig;

	protected SidingMufflerScreenMixin(Siding savedRailBase, TransportMode transportMode, ScreenExtension previousScreen, MutableText... additionalText) {
		super(savedRailBase, transportMode, previousScreen, additionalText);
	}

	@Inject(method = "init2", at = @At("TAIL"))
	private void emtra$initMufflerControls(CallbackInfo ci) {
		if (emtra$mufflerCheckbox == null) {
			emtra$mufflerCheckbox = new CheckboxWidgetExtension(
					0, 0, 0, 20,
					TextHelper.translatable("gui.emtra.siding_muffler.button"),
					true,
					this::emtra$onMufflerToggled
			);
			emtra$mufflerCheckboxWidget = new ClickableWidget(emtra$mufflerCheckbox);
		}
		if (emtra$mufflerEditButton == null) {
			emtra$mufflerEditButton = new ButtonWidgetExtension(
					0, 0, 0, 20,
					TextHelper.translatable("gui.emtra.siding_muffler.edit"),
					button -> emtra$openMufflerScreen()
			);
			emtra$mufflerEditButtonWidget = new ClickableWidget(emtra$mufflerEditButton);
		}

		final SidingMufflerConfig cfg = emtra$readSidingConfig();
		if (cfg.enabled) {
			emtra$lastCustomConfig = cfg;
		}
		emtra$mufflerCheckbox.setChecked(cfg.enabled);
		emtra$mufflerEditButtonWidget.setActiveMapped(cfg.enabled);

		emtra$positionMufflerControls();
		addChild(emtra$mufflerCheckboxWidget);
		addChild(emtra$mufflerEditButtonWidget);
	}

	@Inject(method = "render", at = @At("HEAD"))
	private void emtra$updateMufflerControlsPosition(GraphicsHolder graphicsHolder, int mouseX, int mouseY, float delta, CallbackInfo ci) {
		if (emtra$mufflerCheckbox != null && !AlternatePlatformConfig.isMagicPresent()) {
			emtra$positionMufflerControls();
		}
	}

	@Unique
	private void emtra$onMufflerToggled(boolean checked) {
		if (savedRailBase == null) {
			return;
		}
		final SidingMufflerConfig updated;
		if (checked) {
			if (emtra$lastCustomConfig != null) {
				updated = emtra$lastCustomConfig.withEnabled(true);
			} else {
				updated = new SidingMufflerConfig(
						true,
						true,
						EmtraClientConfig.TRAIN_MUFFLE_VOLUME,
						EmtraClientConfig.TRAIN_MUFFLE_TREBLE,
						EmtraClientConfig.TRAIN_MUFFLE_DOOR_OPEN,
						EmtraClientConfig.TRAIN_MUFFLE_FADE_MS,
						EmtraClientConfig.TRAIN_MUFFLE_DOOR_FADE_MS,
						100,
						100,
						15,
						Collections.emptyMap()
				);
			}
			emtra$lastCustomConfig = updated;
		} else {
			final SidingMufflerConfig current = emtra$readSidingConfig();
			if (current.enabled) {
				emtra$lastCustomConfig = current;
			}
			updated = SidingMufflerConfig.DEFAULT;
		}
		emtra$applySidingConfigLocally(updated);
		if (emtra$mufflerEditButtonWidget != null) {
			emtra$mufflerEditButtonWidget.setActiveMapped(checked);
		}
	}

	@Unique
	private void emtra$positionMufflerControls() {
		if (emtra$mufflerCheckbox == null || emtra$mufflerEditButton == null) {
			return;
		}
		final int checkboxLabelWidth = GraphicsHolder.getTextWidth(TextHelper.translatable("gui.emtra.siding_muffler.button"));
		final int checkboxWidth = 24 + checkboxLabelWidth + 6;
		final int editLabelWidth = GraphicsHolder.getTextWidth(TextHelper.translatable("gui.emtra.siding_muffler.edit"));
		final int preferredEditWidth = Math.max(54, editLabelWidth + 16);

		final int startX;
		final int y;
		if (AlternatePlatformConfig.isMagicPresent()) {
			// MAGIC places "Cancellations" at x = 20, y = 228, w = 120. Sit neatly right beside it.
			startX = 148;
			y = buttonIsManual.getY2() + 20;
		} else {
			startX = 20;
			y = buttonIsManual.isChecked2() ? sliderDwellTimeSec.getY2() + 34 : buttonIsManual.getY2() + 24;
		}
		final int editX = startX + checkboxWidth + 4;
		final int editWidth = Math.max(44, Math.min(preferredEditWidth, getWidthMapped() - editX - 16));
		IDrawing.setPositionAndWidth(emtra$mufflerCheckbox, startX, y, checkboxWidth);
		IDrawing.setPositionAndWidth(emtra$mufflerEditButton, editX, y, editWidth);
	}

	@Unique
	private SidingMufflerConfig emtra$readSidingConfig() {
		if (savedRailBase != null && (Object) savedRailBase instanceof ISidingMufflerConfig duck) {
			final SidingMufflerConfig cfg = duck.emtra$getMufflerConfig();
			if (cfg != null) {
				return cfg;
			}
		}
		return SidingMufflerConfig.DEFAULT;
	}

	@Unique
	private void emtra$applySidingConfigLocally(SidingMufflerConfig config) {
		if (savedRailBase == null) {
			return;
		}
		if ((Object) savedRailBase instanceof ISidingMufflerConfig duck) {
			duck.emtra$setMufflerConfig(config);
		}
		final long sidingId = savedRailBase.getId();
		final MinecraftClientData live = MinecraftClientData.getInstance();
		if (live != null) {
			if (live.sidingIdMap != null) {
				final Siding liveSiding = live.sidingIdMap.get(sidingId);
				if (liveSiding != null && (Object) liveSiding instanceof ISidingMufflerConfig duck) {
					duck.emtra$setMufflerConfig(config);
				}
			}
			if (live.vehicles != null) {
				for (final VehicleExtension vehicle : live.vehicles) {
					if (vehicle != null && vehicle.vehicleExtraData != null
							&& vehicle.vehicleExtraData.getSidingId() == sidingId
							&& (Object) vehicle.vehicleExtraData instanceof ISidingMufflerConfig extra) {
						extra.emtra$setMufflerConfig(config);
					}
				}
			}
		}
	}

	@Unique
	private void emtra$openMufflerScreen() {
		final MinecraftClient client = MinecraftClient.getInstance();
		if (client != null && savedRailBase != null) {
			client.openScreen(new Screen(new SidingMufflerScreen(client.getCurrentScreenMapped(), savedRailBase)));
		}
	}
}
