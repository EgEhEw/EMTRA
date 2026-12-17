package com.egehew.emtra.screen;

import com.egehew.emtra.data.SidingMufflerConfig;
import com.egehew.emtra.duck.ISidingMufflerConfig;
import com.egehew.emtra.render.EmtraClientConfig;
import com.egehew.emtra.sound.VehicleSoundInspector;
import com.egehew.emtra.sound.VehicleSoundInspector.InspectionResult;
import com.egehew.emtra.sound.VehicleSoundInspector.SoundEntry;
import org.mtr.core.data.Siding;
import org.mtr.mapping.holder.ClickableWidget;
import org.mtr.mapping.holder.MutableText;
import org.mtr.mapping.holder.Screen;
import org.mtr.mapping.holder.Style;
import org.mtr.mapping.holder.Text;
import org.mtr.mapping.holder.TextFormatting;
import org.mtr.mapping.mapper.ButtonWidgetExtension;
import org.mtr.mapping.mapper.GraphicsHolder;
import org.mtr.mapping.mapper.GuiDrawing;
import org.mtr.mapping.mapper.TextHelper;
import org.mtr.mod.client.IDrawing;
import org.mtr.mod.client.MinecraftClientData;
import org.mtr.mod.data.VehicleExtension;
import org.mtr.mod.screen.MTRScreenBase;
import org.mtr.mod.screen.WidgetShorterSlider;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.IntSupplier;

/**
 * Per-siding advanced muffler editor opened from MTR's {@code SidingScreen}.
 * Inspects the actual resource pack sound files of the vehicle(s) selected on this siding
 * (e.g. {@code motor0.wav}, {@code run.wav}, {@code dooropn.wav}, {@code loop.wav}, and live script sounds)
 * and provides a per-sound On/Off toggle plus a 5%..100% muffle strength slider for every sound.
 */
public class SidingMufflerScreen extends MTRScreenBase {

	private static final int ROW_HEIGHT = 18;
	private static final int TOGGLE_WIDTH = 44;
	private static final int TOGGLE_GAP = 4;
	private static final int SLIDER_BLOCK_WIDTH = 132;
	private static final int TOTAL_CONTROL_WIDTH = TOGGLE_WIDTH + TOGGLE_GAP + SLIDER_BLOCK_WIDTH;
	private static final int TOP = 32;
	private static final int BOTTOM_MARGIN = 34;

	private final Siding siding;
	private final InspectionResult inspection;
	private final List<Row> rows = new ArrayList<>();
	private final ButtonWidgetExtension buttonReset;
	private final ButtonWidgetExtension buttonDone;

	private int volume;
	private int treble;
	private int doorOpen;
	private int fadeMs;
	private int doorFadeMs;

	private final SoundSetting otherTrainsSetting = new SoundSetting(true, 100);
	private final SoundSetting worldSetting = new SoundSetting(true, 100);
	private final SoundSetting unlistedSetting = new SoundSetting(true, 15);
	private final LinkedHashMap<String, SoundSetting> soundSettings = new LinkedHashMap<>();

	private int scroll;
	private int maxScroll;

	public SidingMufflerScreen(@Nullable Screen previousScreen, Siding siding) {
		super(previousScreen);
		this.siding = siding;
		final SidingMufflerConfig current = readCurrentConfig(siding);
		this.inspection = VehicleSoundInspector.inspect(siding, current);
		loadFromConfig(current);

		section("gui.emtra.siding_muffler.section_values");
		filterSlider("options.emtra.train_muffle_volume", 20, 5, v -> v * 5 + "%", () -> volume, value -> volume = value);
		filterSlider("options.emtra.train_muffle_treble", 20, 5, v -> v * 5 + "%", () -> treble, value -> treble = value);
		filterSlider("options.emtra.train_muffle_door_open", 20, 5, v -> v * 5 + "%", () -> doorOpen, value -> doorOpen = value);
		filterSlider("options.emtra.train_muffle_fade", 25, 100, v -> v * 100 + " ms", () -> fadeMs, value -> fadeMs = value);
		filterSlider("options.emtra.train_muffle_door_fade", 20, 50, v -> v * 50 + " ms", () -> doorFadeMs, value -> doorFadeMs = value);

		section("gui.emtra.siding_muffler.section_vehicle_sounds");
		if (inspection.sounds.isEmpty()) {
			note("gui.emtra.siding_muffler.no_vehicle_sounds");
		} else {
			for (final SoundEntry entry : inspection.sounds) {
				final SoundSetting setting = soundSettings.get(entry.soundId);
				if (setting != null) {
					soundToggleSliderRow(null, entry.displayLabel, entry.soundId, setting);
				}
			}
		}

		section("gui.emtra.siding_muffler.section_external");
		soundToggleSliderRow("gui.emtra.siding_muffler.cat_other_trains", null, null, otherTrainsSetting);
		soundToggleSliderRow("gui.emtra.siding_muffler.cat_world", null, null, worldSetting);
		soundToggleSliderRow("gui.emtra.siding_muffler.unlisted_sounds", null, null, unlistedSetting);

		buttonReset = new ButtonWidgetExtension(0, 0, 0, 20, TextHelper.translatable("gui.emtra.siding_muffler.reset"), button -> {
			resetToDefaults();
			refreshAllRows();
		});
		buttonDone = new ButtonWidgetExtension(0, 0, 0, 20, TextHelper.translatable("gui.done"), button -> onClose2());
	}

	private static SidingMufflerConfig readCurrentConfig(Siding siding) {
		if (siding != null && (Object) siding instanceof ISidingMufflerConfig duck) {
			final SidingMufflerConfig cfg = duck.emtra$getMufflerConfig();
			if (cfg != null) {
				return cfg;
			}
		}
		return SidingMufflerConfig.DEFAULT;
	}

	private int defaultPercent(SoundEntry entry) {
		return Math.max(5, SidingMufflerConfig.DEFAULT.defaultPercentForCategory(entry.defaultCategory));
	}

	private void loadFromConfig(SidingMufflerConfig cfg) {
		soundSettings.clear();
		if (cfg.enabled) {
			this.volume = cfg.volume;
			this.treble = cfg.treble;
			this.doorOpen = cfg.doorOpen;
			this.fadeMs = cfg.fadeMs;
			this.doorFadeMs = cfg.doorFadeMs;
			otherTrainsSetting.load(cfg.otherTrainsPercent, 100);
			worldSetting.load(cfg.worldPercent, 100);
			unlistedSetting.load(cfg.unlistedTrainPercent, 15);
			for (final SoundEntry entry : inspection.sounds) {
				final int def = defaultPercent(entry);
				final Integer saved = cfg.soundOverrides.get(entry.soundId);
				final SoundSetting setting = new SoundSetting(true, def);
				setting.load(saved != null ? saved : def, def);
				soundSettings.put(entry.soundId, setting);
			}
		} else {
			resetToDefaults();
		}
	}

	private void resetToDefaults() {
		this.volume = EmtraClientConfig.TRAIN_MUFFLE_VOLUME;
		this.treble = EmtraClientConfig.TRAIN_MUFFLE_TREBLE;
		this.doorOpen = EmtraClientConfig.TRAIN_MUFFLE_DOOR_OPEN;
		this.fadeMs = EmtraClientConfig.TRAIN_MUFFLE_FADE_MS;
		this.doorFadeMs = EmtraClientConfig.TRAIN_MUFFLE_DOOR_FADE_MS;
		otherTrainsSetting.load(100, 100);
		worldSetting.load(100, 100);
		unlistedSetting.load(15, 15);
		for (final SoundEntry entry : inspection.sounds) {
			final int def = defaultPercent(entry);
			final SoundSetting existing = soundSettings.get(entry.soundId);
			if (existing != null) {
				existing.load(def, def);
			} else {
				soundSettings.put(entry.soundId, new SoundSetting(true, def));
			}
		}
	}

	private SidingMufflerConfig buildConfig() {
		final LinkedHashMap<String, Integer> overrides = new LinkedHashMap<>();
		for (final Map.Entry<String, SoundSetting> entry : soundSettings.entrySet()) {
			overrides.put(entry.getKey(), entry.getValue().effectivePercent());
		}
		return new SidingMufflerConfig(
				true,
				true,
				volume,
				treble,
				doorOpen,
				fadeMs,
				doorFadeMs,
				otherTrainsSetting.effectivePercent(),
				worldSetting.effectivePercent(),
				unlistedSetting.effectivePercent(),
				overrides
		);
	}

	private void applyToClientAndSiding() {
		final SidingMufflerConfig result = buildConfig();
		if (siding == null) {
			return;
		}
		if ((Object) siding instanceof ISidingMufflerConfig duck) {
			duck.emtra$setMufflerConfig(result);
		}
		final long sidingId = siding.getId();
		final MinecraftClientData live = MinecraftClientData.getInstance();
		if (live != null) {
			if (live.sidingIdMap != null) {
				final Siding liveSiding = live.sidingIdMap.get(sidingId);
				if (liveSiding != null && (Object) liveSiding instanceof ISidingMufflerConfig duck) {
					duck.emtra$setMufflerConfig(result);
				}
			}
			if (live.vehicles != null) {
				for (final VehicleExtension vehicle : live.vehicles) {
					if (vehicle != null && vehicle.vehicleExtraData != null
							&& vehicle.vehicleExtraData.getSidingId() == sidingId
							&& (Object) vehicle.vehicleExtraData instanceof ISidingMufflerConfig extra) {
						extra.emtra$setMufflerConfig(result);
					}
				}
			}
		}
	}

	@Override
	protected void init2() {
		super.init2();
		final int controlRight = getWidthMapped() - 20;
		final int sliderBlockX = controlRight - SLIDER_BLOCK_WIDTH;
		final int toggleX = sliderBlockX - TOGGLE_GAP - TOGGLE_WIDTH;
		final int filterValueW = GraphicsHolder.getTextWidth("2500 ms");
		final int soundValueW = GraphicsHolder.getTextWidth("100%");
		final int filterSliderWidth = Math.max(48, TOTAL_CONTROL_WIDTH - 6 - filterValueW);
		final int soundSliderWidth = Math.max(48, SLIDER_BLOCK_WIDTH - 6 - soundValueW);

		for (final Row row : rows) {
			if (row.kind == RowKind.FILTER_SLIDER && row.slider != null) {
				row.slider.setHeight(16);
				IDrawing.setPositionAndWidth(row.slider, toggleX, 0, filterSliderWidth);
				addChild(new ClickableWidget(row.slider));
			} else if (row.kind == RowKind.SOUND_CONTROL) {
				if (row.toggleButton != null) {
					IDrawing.setPositionAndWidth(row.toggleButton, toggleX, 0, TOGGLE_WIDTH);
					addChild(new ClickableWidget(row.toggleButton));
				}
				if (row.slider != null) {
					row.slider.setHeight(16);
					IDrawing.setPositionAndWidth(row.slider, sliderBlockX, 0, soundSliderWidth);
					addChild(new ClickableWidget(row.slider));
				}
			}
		}

		final int center = getWidthMapped() / 2;
		final int buttonY = getHeightMapped() - 26;
		IDrawing.setPositionAndWidth(buttonReset, center - 155, buttonY, 145);
		IDrawing.setPositionAndWidth(buttonDone, center + 10, buttonY, 145);
		addChild(new ClickableWidget(buttonReset));
		addChild(new ClickableWidget(buttonDone));
		refreshAllRows();
		layout();
	}

	private void refreshAllRows() {
		for (final Row row : rows) {
			row.refresh();
		}
	}

	private void layout() {
		final int bottom = getHeightMapped() - BOTTOM_MARGIN;
		int contentHeight = 0;
		for (final Row row : rows) {
			contentHeight += row.isHeader() ? ROW_HEIGHT - 2 : ROW_HEIGHT;
		}
		maxScroll = Math.max(0, TOP + contentHeight - bottom);
		scroll = Math.max(0, Math.min(scroll, maxScroll));
		int y = TOP - scroll;
		for (final Row row : rows) {
			row.y = y;
			row.visible = y >= TOP - 2 && y + 16 <= bottom;
			final int widgetY = row.visible ? y : -1000;
			if (row.toggleButton != null) {
				row.toggleButton.setY2(widgetY);
			}
			if (row.slider != null) {
				row.slider.setY2(widgetY);
			}
			y += row.isHeader() ? ROW_HEIGHT - 2 : ROW_HEIGHT;
		}
	}

	@Override
	public boolean mouseScrolled2(double mouseX, double mouseY, double amount) {
		if (maxScroll > 0) {
			scroll -= (int) Math.round(amount * ROW_HEIGHT);
			layout();
			return true;
		}
		return super.mouseScrolled2(mouseX, mouseY, amount);
	}

	@Override
	public void render(GraphicsHolder graphicsHolder, int mouseX, int mouseY, float delta) {
		renderBackground(graphicsHolder);
		graphicsHolder.drawCenteredText(TextHelper.translatable("gui.emtra.siding_muffler.title"), getWidthMapped() / 2, 7, 0xFFFFFFFF);
		final String sidingName = siding == null || siding.getName() == null || siding.getName().isBlank() ? "#" : siding.getName();
		final String subtitleText = inspection.vehicleSummary.isEmpty()
				? TextHelper.translatable("gui.emtra.siding_muffler.subtitle", sidingName).getString()
				: TextHelper.translatable("gui.emtra.siding_muffler.subtitle_vehicle", sidingName, inspection.vehicleSummary).getString();
		graphicsHolder.drawCenteredText(subtitleText, getWidthMapped() / 2, 18, 0xFFAAAAAA);

		final int controlLeft = getWidthMapped() - 20 - TOTAL_CONTROL_WIDTH;
		String hoveredSoundId = null;
		int hoveredY = 0;

		for (final Row row : rows) {
			if (!row.visible) {
				continue;
			}
			if (row.kind == RowKind.HEADER) {
				graphicsHolder.drawText(TextHelper.translatable(row.labelKey), 14, row.y + 4, 0xFFFFAA00, false, GraphicsHolder.getDefaultLight());
			} else if (row.kind == RowKind.NOTE) {
				graphicsHolder.drawText(TextHelper.translatable(row.labelKey), 20, row.y + 4, 0xFF999999, false, GraphicsHolder.getDefaultLight());
			} else {
				final boolean active = row.isSoundEnabled();
				final int color = active ? 0xFFFFFFFF : 0xFF888888;
				if (row.literalLabel != null) {
					final String clipped = clipToWidth(row.literalLabel, Math.max(40, controlLeft - 28));
					graphicsHolder.drawText(clipped, 20, row.y + 4, color, false, GraphicsHolder.getDefaultLight());
					if (row.tooltipSoundId != null
							&& mouseX >= 18 && mouseX < controlLeft - 6
							&& mouseY >= row.y && mouseY < row.y + ROW_HEIGHT) {
						hoveredSoundId = row.tooltipSoundId;
						hoveredY = row.y;
					}
				} else {
					graphicsHolder.drawText(TextHelper.translatable(row.labelKey), 20, row.y + 4, color, false, GraphicsHolder.getDefaultLight());
				}
			}
		}

		if (maxScroll > 0) {
			final int bottom = getHeightMapped() - BOTTOM_MARGIN;
			final int barHeight = Math.max(10, (bottom - TOP) * (bottom - TOP) / (bottom - TOP + maxScroll));
			final int barY = TOP + (bottom - TOP - barHeight) * scroll / maxScroll;
			graphicsHolder.drawText("|", getWidthMapped() - 8, barY, 0xFF888888, false, GraphicsHolder.getDefaultLight());
			graphicsHolder.drawText("|", getWidthMapped() - 8, barY + barHeight - 8, 0xFF888888, false, GraphicsHolder.getDefaultLight());
		}

		super.render(graphicsHolder, mouseX, mouseY, delta);

		// Visually dim sliders whose sound muffle toggle is Off (MTR's WidgetShorterSlider does not tint itself).
		boolean anyDimmed = false;
		for (final Row row : rows) {
			if (row.visible && row.slider != null && !row.isSoundEnabled()) {
				anyDimmed = true;
				break;
			}
		}
		if (anyDimmed) {
			final GuiDrawing drawing = new GuiDrawing(graphicsHolder);
			drawing.beginDrawingRectangle();
			for (final Row row : rows) {
				if (row.visible && row.slider != null && !row.isSoundEnabled()) {
					final ClickableWidget widget = new ClickableWidget(row.slider);
					final int x = row.slider.getX2();
					final int y = row.slider.getY2();
					final int labelW = GraphicsHolder.getTextWidth(row.slider.getMessage2().getString());
					drawing.drawRectangle(x, y, x + widget.getWidth() + 4 + labelW, y + widget.getHeight(), 0x80000000);
				}
			}
			drawing.finishDrawingRectangle();
		}

		if (hoveredSoundId != null) {
			final int textW = GraphicsHolder.getTextWidth(hoveredSoundId);
			final int boxW = textW + 10;
			final int boxH = 14;
			final int boxX = Math.max(8, Math.min(mouseX + 10, getWidthMapped() - boxW - 8));
			final int boxY = Math.max(TOP, Math.min(hoveredY + ROW_HEIGHT, getHeightMapped() - BOTTOM_MARGIN - boxH));
			graphicsHolder.push();
			graphicsHolder.translate(0, 0, 400);
			final GuiDrawing tip = new GuiDrawing(graphicsHolder);
			tip.beginDrawingRectangle();
			tip.drawRectangle(boxX, boxY, boxX + boxW, boxY + boxH, 0xE610121C);
			tip.drawRectangle(boxX - 1, boxY - 1, boxX + boxW + 1, boxY, 0xFF5A78D6);
			tip.drawRectangle(boxX - 1, boxY + boxH, boxX + boxW + 1, boxY + boxH + 1, 0xFF5A78D6);
			tip.drawRectangle(boxX - 1, boxY, boxX, boxY + boxH, 0xFF5A78D6);
			tip.drawRectangle(boxX + boxW, boxY, boxX + boxW + 1, boxY + boxH, 0xFF5A78D6);
			tip.finishDrawingRectangle();
			graphicsHolder.translate(0, 0, 1);
			graphicsHolder.drawText(hoveredSoundId, boxX + 5, boxY + 3, 0xFFDDDDFF, true, GraphicsHolder.getDefaultLight());
			graphicsHolder.pop();
		}
	}

	@Override
	public void onClose2() {
		applyToClientAndSiding();
		super.onClose2();
	}

	@Override
	public boolean isPauseScreen2() {
		return false;
	}

	private void section(String key) {
		rows.add(Row.header(key));
	}

	private void note(String key) {
		rows.add(Row.note(key));
	}

	private void filterSlider(String key, int steps, int stepSize, IntFunction<String> formatter, IntSupplier getter, IntConsumer setter) {
		final ConfigSlider slider = new ConfigSlider(steps, stepSize, 0, formatter, setter);
		rows.add(Row.filterSlider(key, slider, getter, stepSize));
	}

	private void soundToggleSliderRow(@Nullable String labelKey, @Nullable String literalLabel, @Nullable String soundId, SoundSetting setting) {
		final Row[] holder = new Row[1];
		final ButtonWidgetExtension toggle = new ButtonWidgetExtension(0, 0, 0, 16, TextHelper.literal(""), pressed -> {
			setting.enabled = !setting.enabled;
			if (holder[0] != null) {
				holder[0].refresh();
			}
		});
		// Steps 0..19 represent 5%..100% (minValue = 5, stepSize = 5); toggle button turns muffle On/Off cleanly.
		final ConfigSlider slider = new ConfigSlider(19, 5, 5, step -> (5 + step * 5) + "%", value -> setting.percent = value);
		holder[0] = Row.soundControl(labelKey, literalLabel, soundId, toggle, slider, setting);
		rows.add(holder[0]);
	}

	private static String clipToWidth(String text, int maxWidth) {
		if (GraphicsHolder.getTextWidth(text) <= maxWidth) {
			return text;
		}
		int len = text.length();
		while (len > 4 && GraphicsHolder.getTextWidth(text.substring(0, len) + "...") > maxWidth) {
			len--;
		}
		return text.substring(0, len) + "...";
	}

	private static MutableText colored(String translationKey, TextFormatting color) {
		final MutableText text = TextHelper.translatable(translationKey);
		TextHelper.setStyle(text, Style.getEmptyMapped().withColor(color));
		return text;
	}

	private static Text text(MutableText mutableText) {
		return Text.cast(mutableText);
	}

	private static final class SoundSetting {
		private boolean enabled;
		private int percent;

		private SoundSetting(boolean enabled, int percent) {
			this.enabled = enabled;
			this.percent = Math.max(5, Math.min(100, percent));
		}

		private void load(int savedPercent, int fallbackPercent) {
			if (savedPercent <= 0) {
				this.enabled = false;
				this.percent = Math.max(5, Math.min(100, fallbackPercent));
			} else {
				this.enabled = true;
				this.percent = Math.max(5, Math.min(100, savedPercent));
			}
		}

		private int effectivePercent() {
			return enabled ? percent : 0;
		}
	}

	private static final class ConfigSlider extends WidgetShorterSlider {
		private final int stepSize;
		private final int minValue;
		private final IntConsumer setter;

		private ConfigSlider(int steps, int stepSize, int minValue, IntFunction<String> formatter, IntConsumer setter) {
			super(0, 0, steps, formatter, null);
			this.stepSize = stepSize;
			this.minValue = minValue;
			this.setter = setter;
		}

		@Override
		protected void applyValue2() {
			setter.accept(minValue + getIntValue() * stepSize);
		}
	}

	private enum RowKind {
		HEADER,
		NOTE,
		FILTER_SLIDER,
		SOUND_CONTROL
	}

	private static final class Row {
		@Nullable
		private final String labelKey;
		@Nullable
		private final String literalLabel;
		@Nullable
		private final String tooltipSoundId;
		private final RowKind kind;
		@Nullable
		private final ButtonWidgetExtension toggleButton;
		@Nullable
		private final WidgetShorterSlider slider;
		@Nullable
		private final IntSupplier filterGetter;
		@Nullable
		private final SoundSetting soundSetting;
		private final int stepSize;
		private int y;
		private boolean visible = true;

		private Row(@Nullable String labelKey, @Nullable String literalLabel, @Nullable String tooltipSoundId,
					RowKind kind, @Nullable ButtonWidgetExtension toggleButton, @Nullable WidgetShorterSlider slider,
					@Nullable IntSupplier filterGetter, @Nullable SoundSetting soundSetting, int stepSize) {
			this.labelKey = labelKey;
			this.literalLabel = literalLabel;
			this.tooltipSoundId = tooltipSoundId;
			this.kind = kind;
			this.toggleButton = toggleButton;
			this.slider = slider;
			this.filterGetter = filterGetter;
			this.soundSetting = soundSetting;
			this.stepSize = Math.max(1, stepSize);
		}

		private static Row header(String key) {
			return new Row(key, null, null, RowKind.HEADER, null, null, null, null, 1);
		}

		private static Row note(String key) {
			return new Row(key, null, null, RowKind.NOTE, null, null, null, null, 1);
		}

		private static Row filterSlider(String key, WidgetShorterSlider slider, IntSupplier getter, int stepSize) {
			return new Row(key, null, null, RowKind.FILTER_SLIDER, null, slider, getter, null, stepSize);
		}

		private static Row soundControl(@Nullable String key, @Nullable String literalLabel, @Nullable String tooltipSoundId,
										ButtonWidgetExtension toggleButton, WidgetShorterSlider slider, SoundSetting setting) {
			return new Row(key, literalLabel, tooltipSoundId, RowKind.SOUND_CONTROL, toggleButton, slider, null, setting, 5);
		}

		private boolean isHeader() {
			return kind == RowKind.HEADER;
		}

		private boolean isSoundEnabled() {
			return soundSetting == null || soundSetting.enabled;
		}

		private void refresh() {
			if (kind == RowKind.FILTER_SLIDER && slider != null && filterGetter != null) {
				slider.setValue(Math.round((float) filterGetter.getAsInt() / stepSize));
			} else if (kind == RowKind.SOUND_CONTROL && soundSetting != null) {
				if (toggleButton != null) {
					toggleButton.setMessage2(text(colored(
							soundSetting.enabled ? "options.emtra.on" : "options.emtra.off",
							soundSetting.enabled ? TextFormatting.getGreenMapped() : TextFormatting.getRedMapped()
					)));
				}
				if (slider != null) {
					new ClickableWidget(slider).setActiveMapped(soundSetting.enabled);
					slider.setValue(Math.max(0, Math.min(19, Math.round((soundSetting.percent - 5) / 5.0F))));
				}
			}
		}
	}
}
