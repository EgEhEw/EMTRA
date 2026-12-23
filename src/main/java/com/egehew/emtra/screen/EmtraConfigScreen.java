package com.egehew.emtra.screen;

import com.egehew.emtra.compat.AlternatePlatformConfig;
import com.egehew.emtra.compat.AlternatePlatformConfig.Provider;
import com.egehew.emtra.render.EmtraClientConfig;
import com.egehew.emtra.passenger.MultimediaScript;
import com.egehew.emtra.passenger.PassengerSurfaces;
import com.egehew.emtra.passenger.TrustedScript;
import org.mtr.mapping.holder.MinecraftClient;
import com.egehew.emtra.signal.SignalConfig;
import com.egehew.emtra.signal.mc.client.EmtraSignalClient;
import org.mtr.mapping.holder.ClickableWidget;
import org.mtr.mapping.holder.MutableText;
import org.mtr.mapping.holder.Screen;
import org.mtr.mapping.holder.Text;
import org.mtr.mapping.mapper.ButtonWidgetExtension;
import org.mtr.mapping.mapper.GraphicsHolder;
import org.mtr.mapping.mapper.TextHelper;
import org.mtr.mod.client.IDrawing;
import org.mtr.mod.screen.MTRScreenBase;
import org.mtr.mod.screen.WidgetShorterSlider;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

/**
 * EMTRA client options. Opened from the mod list (Forge "Config" button, Mod Menu on Fabric).
 * Built from MTR's loader-independent widgets, like MTR's own config screen. Changes apply immediately and are
 * saved when the screen closes.
 */
public class EmtraConfigScreen extends MTRScreenBase {

	private static final int ROW_HEIGHT = 16;
	private static final int CONTROL_WIDTH = 130;
	private static final int TOP = 44;
	private static final int BOTTOM_MARGIN = 30;

	private int scroll;
	private int maxScroll;

	private final List<Row> rows = new ArrayList<>();
	private final ButtonWidgetExtension buttonDone;
	private final ButtonWidgetExtension generalTab;
	private final ButtonWidgetExtension debuggingTab;
	private final int debugStart;
	private boolean debugging;
	private int generalScroll;

	public EmtraConfigScreen(@Nullable Screen previousScreen) {
		super(previousScreen);
		if (AlternatePlatformConfig.isMagicPresent()) {
			section("options.emtra.section_routing");
			final ButtonWidgetExtension provider = new ButtonWidgetExtension(0, 0, 0, 16,
					AlternatePlatformConfig.getConfiguredProvider().name(), pressed -> {
				AlternatePlatformConfig.setConfiguredProvider(AlternatePlatformConfig.getConfiguredProvider() == Provider.EMTRA ? Provider.MAGIC : Provider.EMTRA);
				pressed.setMessage(text(TextHelper.literal(AlternatePlatformConfig.getConfiguredProvider().name())));
			});
			rows.add(new Row("options.emtra.alternate_platform_system", provider, null, null, 1));
		}
		section("options.emtra.section_signals");
		toggle("options.emtra.create_style_signals", SignalConfig::isCreateSignalsEnabled, value -> {
			SignalConfig.setCreateSignalsEnabled(value);
			EmtraSignalClient.sendToggleToServer(value);
		});
		toggle("options.emtra.signal_block_overlay", () -> EmtraClientConfig.SIGNAL_BLOCK_OVERLAY, value -> EmtraClientConfig.SIGNAL_BLOCK_OVERLAY = value);
		section("options.emtra.section_sandbox");
		List<String> scripts=new ArrayList<>(PassengerSurfaces.assets(MultimediaScript.FOLDER));
		scripts.addAll(PassengerSurfaces.assets(MultimediaScript.ROUTES));
		if (scripts.isEmpty()) section("options.emtra.no_scripts");
		for (String id:scripts) sandboxRow(id);
		section("options.emtra.section_render");
		toggle("options.emtra.render_optimizations", () -> EmtraClientConfig.RENDER_OPTIMIZATIONS, value -> EmtraClientConfig.RENDER_OPTIMIZATIONS = value);
		toggle("options.emtra.advanced_sway", () -> EmtraClientConfig.ADVANCED_SWAY, value -> EmtraClientConfig.ADVANCED_SWAY = value);
		slider("options.emtra.sway_horizontal", EmtraClientConfig.SWAY_MAX_PERCENT, 1, "%", () -> EmtraClientConfig.SWAY_HORIZONTAL, value -> EmtraClientConfig.SWAY_HORIZONTAL = value);
		slider("options.emtra.sway_vertical", EmtraClientConfig.SWAY_MAX_PERCENT, 1, "%", () -> EmtraClientConfig.SWAY_VERTICAL, value -> EmtraClientConfig.SWAY_VERTICAL = value);
		slider("options.emtra.sway_brake_pitch", EmtraClientConfig.SWAY_MAX_PERCENT, 1, "%", () -> EmtraClientConfig.SWAY_BRAKE_PITCH, value -> EmtraClientConfig.SWAY_BRAKE_PITCH = value);
		section("options.emtra.section_sound");
		toggle("options.emtra.train_muffle", () -> EmtraClientConfig.TRAIN_MUFFLE, value -> EmtraClientConfig.TRAIN_MUFFLE = value);
		slider("options.emtra.train_muffle_volume", 20, 5, "%", () -> EmtraClientConfig.TRAIN_MUFFLE_VOLUME, value -> EmtraClientConfig.TRAIN_MUFFLE_VOLUME = value);
		slider("options.emtra.train_muffle_treble", 20, 5, "%", () -> EmtraClientConfig.TRAIN_MUFFLE_TREBLE, value -> EmtraClientConfig.TRAIN_MUFFLE_TREBLE = value);
		slider("options.emtra.train_muffle_door_open", 20, 5, "%", () -> EmtraClientConfig.TRAIN_MUFFLE_DOOR_OPEN, value -> EmtraClientConfig.TRAIN_MUFFLE_DOOR_OPEN = value);
		slider("options.emtra.train_muffle_fade", 25, 100, " ms", () -> EmtraClientConfig.TRAIN_MUFFLE_FADE_MS, value -> EmtraClientConfig.TRAIN_MUFFLE_FADE_MS = value);
		slider("options.emtra.train_muffle_door_fade", 20, 50, " ms", () -> EmtraClientConfig.TRAIN_MUFFLE_DOOR_FADE_MS, value -> EmtraClientConfig.TRAIN_MUFFLE_DOOR_FADE_MS = value);

		debugStart = rows.size();
		toggle("options.emtra.render_stats", () -> EmtraClientConfig.RENDER_STATS, value -> EmtraClientConfig.RENDER_STATS = value);
		toggle("options.emtra.sway_debug", () -> EmtraClientConfig.SWAY_DEBUG, value -> EmtraClientConfig.SWAY_DEBUG = value);
		toggle("options.emtra.sound_debug", () -> EmtraClientConfig.SOUND_DEBUG, value -> EmtraClientConfig.SOUND_DEBUG = value);
		generalTab = new ButtonWidgetExtension(0, 0, 0, 18, TextHelper.translatable("options.emtra.general"), button -> selectTab(false));
		debuggingTab = new ButtonWidgetExtension(0, 0, 0, 18, TextHelper.translatable("options.emtra.debugging"), button -> selectTab(true));
		buttonDone = new ButtonWidgetExtension(0, 0, 0, 20, TextHelper.translatable("gui.done"), button -> onClose2());
	}

	@Override
	protected void init2() {
		super.init2();
		final int tabWidth = Math.min(130, getWidthMapped() / 2 - 12);
		IDrawing.setPositionAndWidth(generalTab, getWidthMapped() / 2 - tabWidth - 2, 20, tabWidth);
		IDrawing.setPositionAndWidth(debuggingTab, getWidthMapped() / 2 + 2, 20, tabWidth);
		addChild(new ClickableWidget(generalTab));
		addChild(new ClickableWidget(debuggingTab));
		final int controlX = getWidthMapped() - 20 - CONTROL_WIDTH;
		for (final Row row : rows) {
			if (row.button != null) {
				IDrawing.setPositionAndWidth(row.button, controlX, 0, CONTROL_WIDTH);
				row.refresh();
				addChild(new ClickableWidget(row.button));
			} else if (row.slider != null) {
				row.slider.setHeight(16);
				IDrawing.setPositionAndWidth(row.slider, controlX, 0, Math.max(40, CONTROL_WIDTH - 6 - GraphicsHolder.getTextWidth("2500 ms")));
				row.slider.setValue(row.getCurrentSliderStep());
				addChild(new ClickableWidget(row.slider));
			}
		}
		IDrawing.setPositionAndWidth(buttonDone, getWidthMapped() / 2 - 75, getHeightMapped() - 24, 150);
		addChild(new ClickableWidget(buttonDone));
		layout();
	}

	private void selectTab(boolean showDebugging) {
		if (!debugging) generalScroll = scroll;
		debugging = showDebugging;
		scroll = debugging ? 0 : generalScroll;
		layout();
	}

	/** Places the rows for the current scroll position; rows outside the list area are moved off screen. */
	private void layout() {
		final int bottom = getHeightMapped() - BOTTOM_MARGIN;
		generalTab.setActiveMapped(debugging);
		debuggingTab.setActiveMapped(!debugging);
		int contentHeight = 0;
		final int start = debugging ? debugStart : 0;
		final int end = debugging ? rows.size() : debugStart;
		for (int i = start; i < end; i++) {
			final Row row = rows.get(i);
			contentHeight += row.button == null && row.slider == null ? ROW_HEIGHT - 3 : ROW_HEIGHT;
		}
		maxScroll = Math.max(0, TOP + contentHeight - bottom);
		scroll = Math.max(0, Math.min(scroll, maxScroll));
		int y = TOP - scroll;
		for (int i = 0; i < rows.size(); i++) {
			final Row row = rows.get(i);
			final boolean selected = i >= start && i < end;
			row.y = y;
			row.visible = selected && y >= TOP - 2 && y + 16 <= bottom;
			final int widgetY = row.visible ? y : -1000;
			if (row.button != null) {
				row.button.setVisibleMapped(row.visible);
				row.button.setY2(widgetY);
			} else if (row.slider != null) {
				new ClickableWidget(row.slider).setVisibleMapped(row.visible);
				row.slider.setY2(widgetY);
			}
			if (selected) y += row.button == null && row.slider == null ? ROW_HEIGHT - 3 : ROW_HEIGHT;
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
		graphicsHolder.drawCenteredText(TextHelper.translatable("options.emtra.title"), getWidthMapped() / 2, 8, 0xFFFFFFFF);
		for (final Row row : rows) {
			if (!row.visible) {
				continue;
			}
			if (row.button == null && row.slider == null) {
				graphicsHolder.drawText(TextHelper.translatable(row.key), 14, row.y + 4, 0xFFFFAA00, false, GraphicsHolder.getDefaultLight());
			} else {
				graphicsHolder.drawText(row.scriptId==null ? TextHelper.translatable(row.key) : TextHelper.literal(row.scriptLabel(getWidthMapped()-CONTROL_WIDTH-46)), 20, row.y + 4, 0xFFFFFFFF, false, GraphicsHolder.getDefaultLight());
			}
		}
		if (maxScroll > 0) {
			// Scroll position hint on the right edge.
			final int bottom = getHeightMapped() - BOTTOM_MARGIN;
			final int barHeight = Math.max(10, (bottom - TOP) * (bottom - TOP) / (bottom - TOP + maxScroll));
			final int barY = TOP + (bottom - TOP - barHeight) * scroll / maxScroll;
			graphicsHolder.drawText("|", getWidthMapped() - 8, barY, 0xFF888888, false, GraphicsHolder.getDefaultLight());
			graphicsHolder.drawText("|", getWidthMapped() - 8, barY + barHeight - 8, 0xFF888888, false, GraphicsHolder.getDefaultLight());
		}
		super.render(graphicsHolder, mouseX, mouseY, delta);
	}

	@Override
	public void onClose2() {
		EmtraClientConfig.save();
		super.onClose2();
	}

	private void sandboxRow(String id) {
		boolean available=TrustedScript.available();
		ButtonWidgetExtension button=new ButtonWidgetExtension(0,0,0,16,TextHelper.literal(""),pressed->{
			MultimediaScript script=PassengerSurfaces.script(id);
			if (script==null) return;
			if (script.trusted()) {
				script.setTrusted(false);
				pressed.setMessage(text(TextHelper.translatable("options.emtra.on")));
			} else if (available) {
				MinecraftClient.getInstance().openScreen(new Screen(new ConfirmScript(new Screen(this),script)));
			}
		});
		button.setActiveMapped(available);
		var row=new Row("",button,null,null,1);
		row.scriptId=id;
		row.getter=()->{
			var current=PassengerSurfaces.script(id);
			return current==null || !current.trusted();
		};
		rows.add(row);
	}

	private static final class ConfirmScript extends MTRScreenBase {
		private final MultimediaScript script;
		ConfirmScript(Screen parent,MultimediaScript script) {
			super(parent);
			this.script=script;
		}
		@Override protected void init2() {
			super.init2();
			int x=getWidthMapped()/2, y=getHeightMapped()/2+24;
			int w=Math.min(145,x-8);
			addChild(new ClickableWidget(new ButtonWidgetExtension(x-w-2,y,w,20,TextHelper.translatable("gui.cancel"),b->onClose2())));
			addChild(new ClickableWidget(new ButtonWidgetExtension(x+2,y,w,20,TextHelper.translatable("options.emtra.allow_java"),b->{
				if (script==PassengerSurfaces.script(script.id)) script.setTrusted(true);
				onClose2();
			})));
		}
		@Override public void render(GraphicsHolder g,int mouseX,int mouseY,float delta) {
			renderBackground(g);
			int x=getWidthMapped()/2,y=getHeightMapped()/2;
			g.drawCenteredText(TextHelper.translatable("options.emtra.allow_warning"),x,y-56,0xffff8080);
			g.drawCenteredText(TextHelper.translatable("options.emtra.allow_duration"),x,y-41,-1);
			g.drawCenteredText(script.id,x,y-17,-1);
			g.drawCenteredText("SHA-256  "+script.hash.substring(0,16),x,y-3,0xffcccccc);
			super.render(g,mouseX,mouseY,delta);
		}
	}

	private void section(String key) {
		rows.add(new Row(key, null, null, null, 1));
	}

	private void toggle(String key, BooleanSupplier getter, Consumer<Boolean> setter) {
		final Row[] holder = new Row[1];
		final ButtonWidgetExtension button = new ButtonWidgetExtension(0, 0, 0, 16, TextHelper.literal(""), pressed -> {
			setter.accept(!getter.getAsBoolean());
			holder[0].refresh();
		});
		holder[0] = new Row(key, button, null, null, 1);
		holder[0].getter = getter;
		rows.add(holder[0]);
	}

	private void slider(String key, int steps, int stepSize, String unit, IntSupplier getter, IntConsumer setter) {
		final ConfigSlider slider = new ConfigSlider(steps, stepSize, unit, setter);
		rows.add(new Row(key, null, slider, getter, stepSize));
	}

	/**
	 * {@link WidgetShorterSlider}'s 5th constructor arg is only a Shift-click hook, while normal clicks/drags call
	 * {@link #applyValue2()} (a no-op on the base class). Overriding {@code applyValue2()} ensures every slider
	 * updates {@link EmtraClientConfig} immediately as it is moved.
	 */
	private static final class ConfigSlider extends WidgetShorterSlider {
		private final int stepSize;
		private final IntConsumer setter;

		private ConfigSlider(int steps, int stepSize, String unit, IntConsumer setter) {
			super(0, 0, steps, value -> value * stepSize + unit, null);
			this.stepSize = stepSize;
			this.setter = setter;
		}

		@Override
		protected void applyValue2() {
			setter.accept(getIntValue() * stepSize);
		}
	}

	private static Text text(MutableText mutableText) {
		return Text.cast(mutableText);
	}

	private static final class Row {
		private final String key;
		@Nullable
		private final ButtonWidgetExtension button;
		@Nullable
		private final WidgetShorterSlider slider;
		@Nullable
		private final IntSupplier sliderGetter;
		private final int sliderStepSize;
		private String scriptId;
		private BooleanSupplier getter;

		private String scriptLabel(int width) {
			String label=scriptId.replace(":multimedia/scripts/"," / ").replace(":route_maps/scripts/"," / ");
			if (GraphicsHolder.getTextWidth(label)<=width) return label;
			while (label.length()>1 && GraphicsHolder.getTextWidth(label)>width-8) label=label.substring(1);
			return "…"+label;
		}
		private int y;
		private boolean visible = true;

		private Row(String key, @Nullable ButtonWidgetExtension button, @Nullable WidgetShorterSlider slider,
					@Nullable IntSupplier sliderGetter, int sliderStepSize) {
			this.key = key;
			this.button = button;
			this.slider = slider;
			this.sliderGetter = sliderGetter;
			this.sliderStepSize = Math.max(1, sliderStepSize);
		}

		private int getCurrentSliderStep() {
			return sliderGetter == null ? 0 : Math.round((float) sliderGetter.getAsInt() / sliderStepSize);
		}

		private void refresh() {
			if (button != null && getter != null) {
				button.setMessage2(text(TextHelper.translatable(getter.getAsBoolean() ? "options.emtra.on" : "options.emtra.off")));
			}
		}
	}
}
