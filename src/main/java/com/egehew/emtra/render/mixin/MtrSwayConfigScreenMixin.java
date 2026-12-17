package com.egehew.emtra.render.mixin;

import com.egehew.emtra.compat.AlternatePlatformConfig;
import com.egehew.emtra.render.EmtraClientConfig;
import com.egehew.emtra.screen.EmtraConfigScreen;
import org.mtr.mapping.holder.ClickableWidget;
import org.mtr.mapping.holder.Identifier;
import org.mtr.mapping.holder.MinecraftClient;
import org.mtr.mapping.holder.MutableText;
import org.mtr.mapping.holder.Screen;
import org.mtr.mapping.mapper.ButtonWidgetExtension;
import org.mtr.mapping.mapper.GraphicsHolder;
import org.mtr.mapping.mapper.GuiDrawing;
import org.mtr.mapping.mapper.ScreenExtension;
import org.mtr.mapping.mapper.TextHelper;
import org.mtr.mod.client.IDrawing;
import org.mtr.mod.config.Client;
import org.mtr.mod.data.IGui;
import org.mtr.mod.screen.ConfigScreen;
import org.mtr.mod.screen.WidgetShorterSlider;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

@Mixin(value = ConfigScreen.class, remap = false)
public abstract class MtrSwayConfigScreenMixin extends ScreenExtension {
	@Unique
	private static final Identifier EMTRA_ICON_TEXTURE = new Identifier("emtra", "textures/item/tab_icon.png");
	@Unique
	private static final int EMTRA_BUTTON_SIZE = 20;
	@Unique
	private static final int EMTRA_BUTTON_MARGIN = 6;
	@Unique
	private static final int EMTRA_BUTTON_GAP = 4;

	@Shadow @Final private WidgetShorterSlider sliderTrainOscillationMultiplier;

	@Unique
	private ButtonWidgetExtension emtra$settingsButton;
	@Unique
	private ClickableWidget emtra$settingsButtonWidget;

	@Inject(method = "init2", at = @At("TAIL"))
	private void emtra$setStockSwaySliderActive(CallbackInfo ci) {
		new ClickableWidget(sliderTrainOscillationMultiplier).setActiveMapped(!EmtraClientConfig.ADVANCED_SWAY);

		if (emtra$settingsButton == null) {
			emtra$settingsButton = new ButtonWidgetExtension(0, 0, 0, EMTRA_BUTTON_SIZE, TextHelper.literal(""), button -> emtra$openSettings());
			emtra$settingsButtonWidget = new ClickableWidget(emtra$settingsButton);
		}
		final int rightOffset = AlternatePlatformConfig.isMagicConfigButtonPresent()
				? (EMTRA_BUTTON_MARGIN + EMTRA_BUTTON_SIZE + EMTRA_BUTTON_GAP + EMTRA_BUTTON_SIZE)
				: (EMTRA_BUTTON_MARGIN + EMTRA_BUTTON_SIZE);
		IDrawing.setPositionAndWidth(emtra$settingsButton, getWidthMapped() - rightOffset, EMTRA_BUTTON_MARGIN, EMTRA_BUTTON_SIZE);
		addChild(emtra$settingsButtonWidget);
	}

	@ModifyArgs(method = "render", at = @At(value = "INVOKE", ordinal = 5, target =
			"Lorg/mtr/mapping/mapper/GraphicsHolder;drawText(Lorg/mtr/mapping/holder/MutableText;IIIZI)V"))
	private void emtra$labelLockedSway(Args args) {
		if (EmtraClientConfig.ADVANCED_SWAY) {
			args.set(0, TextHelper.translatable("options.emtra.mtr_sway_locked"));
			args.set(3, 0xFFA0A0A0);
		}
	}

	@Inject(method = "render", at = @At("TAIL"))
	private void emtra$dimStockSwaySlider(GraphicsHolder graphics, int mouseX, int mouseY, float delta, CallbackInfo ci) {
		if (EmtraClientConfig.ADVANCED_SWAY) {
			// MTR draws its own slider texture and does not tint it when the widget is inactive.
			ClickableWidget widget = new ClickableWidget(sliderTrainOscillationMultiplier);
			int x = sliderTrainOscillationMultiplier.getX2();
			int y = sliderTrainOscillationMultiplier.getY2();
			int labelWidth = GraphicsHolder.getTextWidth(sliderTrainOscillationMultiplier.getMessage2().getString());
			GuiDrawing drawing = new GuiDrawing(graphics);
			drawing.beginDrawingRectangle();
			drawing.drawRectangle(x, y, x + widget.getWidth() + 4 + labelWidth, y + widget.getHeight(), 0x80000000);
			drawing.finishDrawingRectangle();
		}

		if (emtra$settingsButton != null) {
			final int bx = emtra$settingsButton.getX2();
			final int by = emtra$settingsButton.getY2();
			final int iconX = bx + 3;
			final int iconY = by + 3;
			graphics.push();
			graphics.translate(0, 0, 650);
			final GuiDrawing iconDrawing = new GuiDrawing(graphics);
			iconDrawing.beginDrawingTexture(EMTRA_ICON_TEXTURE);
			IGui.drawTexture(iconDrawing, iconX, iconY, iconX + 14, iconY + 14, 0F, 0F, 1F, 1F);
			iconDrawing.finishDrawingTexture();

			if (mouseX >= bx && mouseX < bx + EMTRA_BUTTON_SIZE && mouseY >= by && mouseY < by + EMTRA_BUTTON_SIZE) {
				final MutableText tooltip = TextHelper.translatable("options.emtra.title");
				final int textWidth = GraphicsHolder.getTextWidth(tooltip);
				final int padX = 5;
				final int padY = 3;
				final int boxW = textWidth + padX * 2;
				final int boxH = 8 + padY * 2;
				final int boxX = Math.max(4, Math.min(bx + EMTRA_BUTTON_SIZE - boxW, getWidthMapped() - boxW - 4));
				final int boxY = by + EMTRA_BUTTON_SIZE + 4;
				graphics.translate(0, 0, 10);
				iconDrawing.beginDrawingRectangle();
				iconDrawing.drawRectangle(boxX, boxY, boxX + boxW, boxY + boxH, 0xE610121C);
				iconDrawing.drawRectangle(boxX - 1, boxY - 1, boxX + boxW + 1, boxY, 0xFF5A78D6);
				iconDrawing.drawRectangle(boxX - 1, boxY + boxH, boxX + boxW + 1, boxY + boxH + 1, 0xFF5A78D6);
				iconDrawing.drawRectangle(boxX - 1, boxY, boxX, boxY + boxH, 0xFF5A78D6);
				iconDrawing.drawRectangle(boxX + boxW, boxY, boxX + boxW + 1, boxY + boxH, 0xFF5A78D6);
				iconDrawing.finishDrawingRectangle();
				graphics.translate(0, 0, 1);
				graphics.drawText(tooltip, boxX + padX, boxY + padY, 0xFFFFFFFF, true, GraphicsHolder.getDefaultLight());
			}
			graphics.pop();
		}
	}

	@Redirect(method = "onClose2", at = @At(value = "INVOKE",
			target = "Lorg/mtr/mod/config/Client;setVehicleOscillationMultiplier(D)V"))
	private void emtra$preserveStockSway(Client client, double value) {
		if (!EmtraClientConfig.ADVANCED_SWAY) client.setVehicleOscillationMultiplier(value);
	}

	@Unique
	private void emtra$openSettings() {
		final MinecraftClient client = MinecraftClient.getInstance();
		if (client != null) {
			client.openScreen(new Screen(new EmtraConfigScreen(client.getCurrentScreenMapped())));
		}
	}
}
