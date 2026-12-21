package com.egehew.emtra.signal.mc.client;

import com.egehew.emtra.signal.SignalHead;
import com.egehew.emtra.signal.SignalAspectConfig;
import com.egehew.emtra.signal.SignalAspectConfig.LampColor;
import com.egehew.emtra.signal.SignalModelIds;
import com.egehew.emtra.signal.SignalState;
import com.egehew.emtra.signal.SignalType;
import org.mtr.mapping.holder.BlockPos;
import org.mtr.mapping.holder.ClickableWidget;
import org.mtr.mapping.holder.MutableText;
import org.mtr.mapping.holder.Style;
import org.mtr.mapping.holder.Text;
import org.mtr.mapping.holder.TextFormatting;
import org.mtr.mapping.mapper.ButtonWidgetExtension;
import org.mtr.mapping.mapper.GraphicsHolder;
import org.mtr.mapping.mapper.GuiDrawing;
import org.mtr.mapping.mapper.ScreenExtension;
import org.mtr.mapping.mapper.TextHelper;
import org.mtr.mod.client.IDrawing;
import org.mtr.mod.screen.MTRScreenBase;

import javax.annotation.Nullable;
import java.util.function.Consumer;

/**
 * Vanilla Minecraft-style configuration screen for customizing how linked/mounted MTR signal lights
 * illuminate for each EMTRA signal state (GREEN / YELLOW / RED), with optional lamp position and size overrides.
 */
public final class EmtraSignalAspectScreen extends MTRScreenBase {

	private enum Tab {
		GREEN,
		YELLOW,
		RED,
		POSITION
	}

	private static final int CONTENT_WIDTH = 364;
	private static final int LEFT_WIDTH = 256;
	private static final int PREVIEW_WIDTH = 100;
	private static final int PREVIEW_GAP = 8;

	private final BlockPos boxPos;
	private final SignalType signalType;
	private final String modelId;
	@Nullable
	private final Consumer<String> onSaveCallback;

	private final SignalAspectConfig working;
	private Tab activeTab = Tab.GREEN;
	private SignalState previewState = SignalState.GREEN;
	private int selectedPosSlot = 0;

	private int contentX;
	private int topY;
	private int previewX;
	private int previewY;
	private int previewH;

	// Top bar
	private final ButtonWidgetExtension buttonCustomToggle;
	private final SignalHead head;
	private final SignalAspectConfig defaults;

	// 4 Tabs
	private final ButtonWidgetExtension buttonTabGreen;
	private final ButtonWidgetExtension buttonTabYellow;
	private final ButtonWidgetExtension buttonTabRed;
	private final ButtonWidgetExtension buttonTabPosition;

	// Color slot controls (4 slots: [<] [Slot: Color] [>])
	private final ButtonWidgetExtension[] buttonSlotPrev = new ButtonWidgetExtension[SignalAspectConfig.MAX_SLOTS];
	private final ButtonWidgetExtension[] buttonSlotColor = new ButtonWidgetExtension[SignalAspectConfig.MAX_SLOTS];
	private final ButtonWidgetExtension[] buttonSlotNext = new ButtonWidgetExtension[SignalAspectConfig.MAX_SLOTS];

	// Position override controls
	private final ButtonWidgetExtension buttonPosOverride;
	private final ButtonWidgetExtension buttonResetPos;
	private final ButtonWidgetExtension buttonPosSlot;
	private final ButtonWidgetExtension buttonXSub1;
	private final ButtonWidgetExtension buttonXSubHalf;
	private final ButtonWidgetExtension buttonXAddHalf;
	private final ButtonWidgetExtension buttonXAdd1;
	private final ButtonWidgetExtension buttonYSub1;
	private final ButtonWidgetExtension buttonYSubHalf;
	private final ButtonWidgetExtension buttonYAddHalf;
	private final ButtonWidgetExtension buttonYAdd1;
	private final ButtonWidgetExtension buttonZSub;
	private final ButtonWidgetExtension buttonZAdd;
	private final ButtonWidgetExtension buttonSizeSub;
	private final ButtonWidgetExtension buttonSizeAdd;
	private final ButtonWidgetExtension buttonCyclePreview;

	// Bottom vanilla action buttons
	private final ButtonWidgetExtension buttonResetAll;
	private final ButtonWidgetExtension buttonSave;
	private final ButtonWidgetExtension buttonCancel;

	public EmtraSignalAspectScreen(
			@Nullable ScreenExtension parentScreen,
			BlockPos boxPos,
			SignalType signalType,
			@Nullable String modelId,
			@Nullable String initialAspectConfig,
			int headCode,
			@Nullable Consumer<String> onSaveCallback
	) {
		super(parentScreen);
		this.boxPos = boxPos;
		this.signalType = signalType == null ? SignalType.ENTRY_SIGNAL : signalType;
		this.modelId = SignalModelIds.normalize(modelId);
		this.onSaveCallback = onSaveCallback;

		final SignalAspectConfig parsed = SignalAspectConfig.fromCompactString(initialAspectConfig);
		final SignalHead detected = SignalHead.fromCode(headCode);
		this.head = detected == SignalHead.UNKNOWN ? parsed.head() : detected;
		this.working = head.adapt(parsed);
		this.defaults = head.adapt(SignalAspectConfig.DEFAULT);

		// Top bar
		this.buttonCustomToggle = new ButtonWidgetExtension(0, 0, 232, 20, TextHelper.literal(""), btn -> {
			working.customEnabled = !working.customEnabled;
			refreshWidgets();
		});

		// Tabs
		this.buttonTabGreen = new ButtonWidgetExtension(0, 0, 62, 20, TextHelper.translatable("gui.emtra.aspect.tab_green"), btn -> selectTab(Tab.GREEN));
		this.buttonTabYellow = new ButtonWidgetExtension(0, 0, 62, 20, TextHelper.translatable("gui.emtra.aspect.tab_yellow"), btn -> selectTab(Tab.YELLOW));
		this.buttonTabRed = new ButtonWidgetExtension(0, 0, 62, 20, TextHelper.translatable("gui.emtra.aspect.tab_red"), btn -> selectTab(Tab.RED));
		this.buttonTabPosition = new ButtonWidgetExtension(0, 0, 62, 20, TextHelper.translatable("gui.emtra.aspect.tab_position"), btn -> selectTab(Tab.POSITION));

		// Color slot rows
		for (int i = 0; i < SignalAspectConfig.MAX_SLOTS; i++) {
			final int slot = i;
			buttonSlotPrev[i] = new ButtonWidgetExtension(0, 0, 20, 20, TextHelper.literal("<"), btn -> cycleSlotColor(slot, false));
			buttonSlotColor[i] = new ButtonWidgetExtension(0, 0, 212, 20, TextHelper.literal(""), btn -> cycleSlotColor(slot, true));
			buttonSlotNext[i] = new ButtonWidgetExtension(0, 0, 20, 20, TextHelper.literal(">"), btn -> cycleSlotColor(slot, true));
		}

		// Position override controls
		this.buttonPosOverride = new ButtonWidgetExtension(0, 0, 168, 20, TextHelper.literal(""), btn -> {
			working.posOverride = !working.posOverride;
			if (selectedPosSlot >= visibleSlotCount()) {
				selectedPosSlot = 0;
			}
			refreshWidgets();
		});
		this.buttonResetPos = new ButtonWidgetExtension(0, 0, 84, 20, TextHelper.translatable("gui.emtra.aspect.reset_pos"), btn -> {
			working.resetPositionsForAspects(working.layoutAspects);
			refreshWidgets();
		});
		this.buttonPosSlot = new ButtonWidgetExtension(0, 0, LEFT_WIDTH, 20, TextHelper.literal(""), btn -> {
			selectedPosSlot = (selectedPosSlot + 1) % SignalAspectConfig.MAX_SLOTS;
			refreshWidgets();
		});

		this.buttonXSub1 = new ButtonWidgetExtension(0, 0, 24, 20, TextHelper.literal("-1"), btn -> adjustX(-1.0F));
		this.buttonXSubHalf = new ButtonWidgetExtension(0, 0, 24, 20, TextHelper.literal("-"), btn -> adjustX(-0.5F));
		this.buttonXAddHalf = new ButtonWidgetExtension(0, 0, 24, 20, TextHelper.literal("+"), btn -> adjustX(0.5F));
		this.buttonXAdd1 = new ButtonWidgetExtension(0, 0, 24, 20, TextHelper.literal("+1"), btn -> adjustX(1.0F));

		this.buttonYSub1 = new ButtonWidgetExtension(0, 0, 24, 20, TextHelper.literal("-1"), btn -> adjustY(-1.0F));
		this.buttonYSubHalf = new ButtonWidgetExtension(0, 0, 24, 20, TextHelper.literal("-"), btn -> adjustY(-0.5F));
		this.buttonYAddHalf = new ButtonWidgetExtension(0, 0, 24, 20, TextHelper.literal("+"), btn -> adjustY(0.5F));
		this.buttonYAdd1 = new ButtonWidgetExtension(0, 0, 24, 20, TextHelper.literal("+1"), btn -> adjustY(1.0F));

		this.buttonZSub = new ButtonWidgetExtension(0, 0, 22, 20, TextHelper.literal("-"), btn -> adjustZ(-0.5F));
		this.buttonZAdd = new ButtonWidgetExtension(0, 0, 22, 20, TextHelper.literal("+"), btn -> adjustZ(0.5F));
		this.buttonSizeSub = new ButtonWidgetExtension(0, 0, 22, 20, TextHelper.literal("-"), btn -> adjustSize(-0.5F));
		this.buttonSizeAdd = new ButtonWidgetExtension(0, 0, 22, 20, TextHelper.literal("+"), btn -> adjustSize(0.5F));

		this.buttonCyclePreview = new ButtonWidgetExtension(0, 0, PREVIEW_WIDTH - 8, 20, TextHelper.literal(""), btn -> {
			cyclePreviewState();
			refreshWidgets();
		});

		// Bottom buttons
		this.buttonResetAll = new ButtonWidgetExtension(0, 0, 96, 20, TextHelper.translatable("gui.emtra.aspect.reset_all"), btn -> {
			head.resetColors(working);
			working.resetPositionsForAspects(working.layoutAspects);
			working.posOverride = false;
			refreshWidgets();
		});
		this.buttonSave = new ButtonWidgetExtension(0, 0, 132, 20, TextHelper.translatable("gui.emtra.aspect.save"), btn -> saveAndClose());
		this.buttonCancel = new ButtonWidgetExtension(0, 0, 96, 20, TextHelper.translatable("gui.cancel"), btn -> onClose2());
	}

	private void selectTab(Tab tab) {
		this.activeTab = tab;
		if (tab == Tab.GREEN) {
			this.previewState = SignalState.GREEN;
		} else if (tab == Tab.YELLOW) {
			this.previewState = SignalState.YELLOW;
		} else if (tab == Tab.RED) {
			this.previewState = SignalState.RED;
		}
		refreshWidgets();
	}

	private void cyclePreviewState() {
		if (previewState == SignalState.GREEN) {
			previewState = SignalState.YELLOW;
		} else if (previewState == SignalState.YELLOW) {
			previewState = SignalState.RED;
		} else {
			previewState = SignalState.GREEN;
		}
	}

	private LampColor[] getEditingSlots() {
		switch (activeTab) {
			case YELLOW:
				return working.yellowSlots;
			case RED:
				return working.redSlots;
			case GREEN:
			default:
				return working.greenSlots;
		}
	}

	private int visibleSlotCount() {
		return working.posOverride ? SignalAspectConfig.MAX_SLOTS : working.layoutAspects;
	}

	private void cycleSlotColor(int slot, boolean forward) {
		if (!working.customEnabled) {
			return;
		}
		final LampColor[] slots = getEditingSlots();
		final LampColor current = slots[slot] == null ? LampColor.OFF : slots[slot];
		LampColor next = forward ? current.next() : current.prev();
		if (head.magic() && next == LampColor.BLUE) next = forward ? next.next() : next.prev();
		slots[slot] = next;
		refreshWidgets();
	}

	private void adjustX(float delta) {
		if (!working.customEnabled || !working.posOverride) {
			return;
		}
		working.slotXPx[selectedPosSlot] = SignalAspectConfig.roundHalf(
				SignalAspectConfig.clamp(working.slotXPx[selectedPosSlot] + delta, SignalAspectConfig.MIN_X_PX, SignalAspectConfig.MAX_X_PX)
		);
	}

	private void adjustY(float delta) {
		if (!working.customEnabled || !working.posOverride) {
			return;
		}
		working.slotYPx[selectedPosSlot] = SignalAspectConfig.roundHalf(
				SignalAspectConfig.clamp(working.slotYPx[selectedPosSlot] + delta, SignalAspectConfig.MIN_Y_PX, SignalAspectConfig.MAX_Y_PX)
		);
	}

	private void adjustZ(float delta) {
		if (!working.customEnabled || !working.posOverride) {
			return;
		}
		working.zOffsetPx = SignalAspectConfig.roundHalf(
				SignalAspectConfig.clamp(working.zOffsetPx + delta, SignalAspectConfig.MIN_Z_PX, SignalAspectConfig.MAX_Z_PX)
		);
	}

	private void adjustSize(float delta) {
		if (!working.customEnabled || !working.posOverride) {
			return;
		}
		working.sizePx = SignalAspectConfig.roundHalf(
				SignalAspectConfig.clamp(working.sizePx + delta, SignalAspectConfig.MIN_SIZE_PX, SignalAspectConfig.MAX_SIZE_PX)
		);
	}

	private void saveAndClose() {
		final String serialized = working.toCompactString();
		EmtraSignalClient.sendSignalBoxUpdate(boxPos, signalType, modelId, serialized);
		if (onSaveCallback != null) {
			onSaveCallback.accept(serialized);
		}
		onClose2();
	}

	private MutableText getSlotLabel(int slot) {
		if (head == SignalHead.DE_MAIN && (slot == 1 || slot == 2) || head == SignalHead.DE_DISTANT && slot > 0) {
			return TextHelper.translatable(slot == 1 ? "gui.emtra.aspect.slot_left" : "gui.emtra.aspect.slot_right");
		}
		final int a = working.layoutAspects;
		if (a == 2) {
			if (slot == 0) {
				return TextHelper.translatable("gui.emtra.aspect.slot_top");
			}
			if (slot == 1) {
				return TextHelper.translatable("gui.emtra.aspect.slot_bottom");
			}
		} else if (a == 3) {
			if (slot == 0) {
				return TextHelper.translatable("gui.emtra.aspect.slot_top");
			}
			if (slot == 1) {
				return TextHelper.translatable("gui.emtra.aspect.slot_middle");
			}
			if (slot == 2) {
				return TextHelper.translatable("gui.emtra.aspect.slot_bottom");
			}
		} else {
			if (slot == 0) {
				return TextHelper.translatable("gui.emtra.aspect.slot_top");
			}
			if (slot == 1) {
				return TextHelper.translatable("gui.emtra.aspect.slot_upper_mid");
			}
			if (slot == 2) {
				return TextHelper.translatable("gui.emtra.aspect.slot_lower_mid");
			}
			if (slot == 3) {
				return TextHelper.translatable("gui.emtra.aspect.slot_bottom");
			}
		}
		return TextHelper.translatable("gui.emtra.aspect.slot_generic", slot + 1);
	}

	private void refreshWidgets() {
		buttonCustomToggle.setMessage2(Text.cast(TextHelper.translatable(
				working.customEnabled ? "gui.emtra.aspect.custom_on" : "gui.emtra.aspect.custom_off"
		)));
		buttonTabGreen.setActiveMapped(activeTab != Tab.GREEN);
		buttonTabYellow.setActiveMapped(activeTab != Tab.YELLOW);
		buttonTabRed.setActiveMapped(activeTab != Tab.RED);
		buttonTabPosition.setActiveMapped(!head.magic() && activeTab != Tab.POSITION);

		final boolean isColorTab = activeTab != Tab.POSITION;
		final int slotCount = visibleSlotCount();
		final LampColor[] currentSlots = getEditingSlots();
		for (int i = 0; i < SignalAspectConfig.MAX_SLOTS; i++) {
			final boolean show = isColorTab && i < slotCount;
			buttonSlotPrev[i].setVisibleMapped(show);
			buttonSlotColor[i].setVisibleMapped(show);
			buttonSlotNext[i].setVisibleMapped(show);
			buttonSlotPrev[i].setActiveMapped(working.customEnabled);
			buttonSlotColor[i].setActiveMapped(working.customEnabled);
			buttonSlotNext[i].setActiveMapped(working.customEnabled);
			if (show) {
				final LampColor c = currentSlots[i] == null ? LampColor.OFF : currentSlots[i];
				final MutableText slotPrefix = TextHelper.literal(getSlotLabel(i).getString() + ": ");
				final MutableText colorPart = TextHelper.setStyle(
						TextHelper.translatable(c.langKey),
						Style.getEmptyMapped().withColor(getFormattingForLamp(c))
				);
				buttonSlotColor[i].setMessage2(Text.cast(TextHelper.append(slotPrefix, colorPart)));
			}
		}

		final boolean isPosTab = activeTab == Tab.POSITION;
		final boolean posControlsActive = working.customEnabled && working.posOverride;

		buttonPosOverride.setVisibleMapped(isPosTab);
		buttonPosOverride.setActiveMapped(working.customEnabled);
		buttonPosOverride.setMessage2(Text.cast(TextHelper.translatable(
				working.posOverride ? "gui.emtra.aspect.pos_override_on" : "gui.emtra.aspect.pos_override_off"
		)));

		buttonResetPos.setVisibleMapped(isPosTab);
		buttonResetPos.setActiveMapped(posControlsActive);

		buttonPosSlot.setVisibleMapped(isPosTab);
		buttonPosSlot.setActiveMapped(posControlsActive);
		buttonPosSlot.setMessage2(Text.cast(TextHelper.translatable(
				"gui.emtra.aspect.editing_slot", selectedPosSlot + 1, getSlotLabel(selectedPosSlot).getString()
		)));

		setPosButtonState(buttonXSub1, isPosTab, posControlsActive);
		setPosButtonState(buttonXSubHalf, isPosTab, posControlsActive);
		setPosButtonState(buttonXAddHalf, isPosTab, posControlsActive);
		setPosButtonState(buttonXAdd1, isPosTab, posControlsActive);

		setPosButtonState(buttonYSub1, isPosTab, posControlsActive);
		setPosButtonState(buttonYSubHalf, isPosTab, posControlsActive);
		setPosButtonState(buttonYAddHalf, isPosTab, posControlsActive);
		setPosButtonState(buttonYAdd1, isPosTab, posControlsActive);

		setPosButtonState(buttonZSub, isPosTab, posControlsActive);
		setPosButtonState(buttonZAdd, isPosTab, posControlsActive);
		setPosButtonState(buttonSizeSub, isPosTab, posControlsActive);
		setPosButtonState(buttonSizeAdd, isPosTab, posControlsActive);

		buttonCyclePreview.setVisibleMapped(isPosTab);
		buttonCyclePreview.setMessage2(Text.cast(TextHelper.translatable(getPreviewStateKey())));

		buttonResetAll.setActiveMapped(working.customEnabled);
	}

	private static void setPosButtonState(ButtonWidgetExtension button, boolean visible, boolean active) {
		button.setVisibleMapped(visible);
		button.setActiveMapped(active);
	}

	private static TextFormatting getFormattingForLamp(LampColor color) {
		switch (color) {
			case RED:
			case RED_BLINK:
				return TextFormatting.RED;
			case YELLOW:
			case YELLOW_BLINK:
				return TextFormatting.YELLOW;
			case GREEN:
			case GREEN_BLINK:
				return TextFormatting.GREEN;
			case WHITE:
			case WHITE_BLINK:
				return TextFormatting.WHITE;
			case BLUE:
				return TextFormatting.AQUA;
			case OFF:
			default:
				return TextFormatting.GRAY;
		}
	}

	private String getPreviewStateKey() {
		switch (previewState) {
			case GREEN:
				return "gui.emtra.aspect.preview_green";
			case YELLOW:
				return "gui.emtra.aspect.preview_yellow";
			case RED:
			default:
				return "gui.emtra.aspect.preview_red";
		}
	}

	@Override
	protected void init2() {
		super.init2();
		final int width = getWidthMapped();
		final int height = getHeightMapped();

		contentX = Math.max(8, (width - CONTENT_WIDTH) / 2);
		topY = Math.max(6, Math.min(18, (height - 224) / 2));

		final int topRowY = topY + 16;
		IDrawing.setPositionAndWidth(buttonCustomToggle, contentX, topRowY, 232);
		addChild(new ClickableWidget(buttonCustomToggle));

		final int tabY = topY + 42;
		final int tabW = 62;
		final int tabGap = 3;
		IDrawing.setPositionAndWidth(buttonTabGreen, contentX, tabY, tabW);
		IDrawing.setPositionAndWidth(buttonTabYellow, contentX + (tabW + tabGap), tabY, tabW);
		IDrawing.setPositionAndWidth(buttonTabRed, contentX + (tabW + tabGap) * 2, tabY, tabW);
		IDrawing.setPositionAndWidth(buttonTabPosition, contentX + (tabW + tabGap) * 3, tabY, tabW);
		addChild(new ClickableWidget(buttonTabGreen));
		addChild(new ClickableWidget(buttonTabYellow));
		addChild(new ClickableWidget(buttonTabRed));
		addChild(new ClickableWidget(buttonTabPosition));

		// Color slot rows
		final int slotStartY = topY + 80;
		for (int i = 0; i < SignalAspectConfig.MAX_SLOTS; i++) {
			final int rowY = slotStartY + i * 23;
			IDrawing.setPositionAndWidth(buttonSlotPrev[i], contentX, rowY, 20);
			IDrawing.setPositionAndWidth(buttonSlotColor[i], contentX + 22, rowY, 212);
			IDrawing.setPositionAndWidth(buttonSlotNext[i], contentX + 236, rowY, 20);
			addChild(new ClickableWidget(buttonSlotPrev[i]));
			addChild(new ClickableWidget(buttonSlotColor[i]));
			addChild(new ClickableWidget(buttonSlotNext[i]));
		}

		// Position controls
		final int posRow0Y = topY + 68;
		IDrawing.setPositionAndWidth(buttonPosOverride, contentX, posRow0Y, 168);
		IDrawing.setPositionAndWidth(buttonResetPos, contentX + 172, posRow0Y, 84);
		addChild(new ClickableWidget(buttonPosOverride));
		addChild(new ClickableWidget(buttonResetPos));

		final int posRow1Y = topY + 92;
		IDrawing.setPositionAndWidth(buttonPosSlot, contentX, posRow1Y, LEFT_WIDTH);
		addChild(new ClickableWidget(buttonPosSlot));

		final int posRow2Y = topY + 116;
		final int stepBtnX = contentX + LEFT_WIDTH - 102;
		IDrawing.setPositionAndWidth(buttonXSub1, stepBtnX, posRow2Y, 24);
		IDrawing.setPositionAndWidth(buttonXSubHalf, stepBtnX + 26, posRow2Y, 24);
		IDrawing.setPositionAndWidth(buttonXAddHalf, stepBtnX + 52, posRow2Y, 24);
		IDrawing.setPositionAndWidth(buttonXAdd1, stepBtnX + 78, posRow2Y, 24);
		addChild(new ClickableWidget(buttonXSub1));
		addChild(new ClickableWidget(buttonXSubHalf));
		addChild(new ClickableWidget(buttonXAddHalf));
		addChild(new ClickableWidget(buttonXAdd1));

		final int posRow3Y = topY + 139;
		IDrawing.setPositionAndWidth(buttonYSub1, stepBtnX, posRow3Y, 24);
		IDrawing.setPositionAndWidth(buttonYSubHalf, stepBtnX + 26, posRow3Y, 24);
		IDrawing.setPositionAndWidth(buttonYAddHalf, stepBtnX + 52, posRow3Y, 24);
		IDrawing.setPositionAndWidth(buttonYAdd1, stepBtnX + 78, posRow3Y, 24);
		addChild(new ClickableWidget(buttonYSub1));
		addChild(new ClickableWidget(buttonYSubHalf));
		addChild(new ClickableWidget(buttonYAddHalf));
		addChild(new ClickableWidget(buttonYAdd1));

		final int posRow4Y = topY + 162;
		IDrawing.setPositionAndWidth(buttonZSub, contentX + 78, posRow4Y, 22);
		IDrawing.setPositionAndWidth(buttonZAdd, contentX + 102, posRow4Y, 22);
		IDrawing.setPositionAndWidth(buttonSizeSub, contentX + LEFT_WIDTH - 46, posRow4Y, 22);
		IDrawing.setPositionAndWidth(buttonSizeAdd, contentX + LEFT_WIDTH - 22, posRow4Y, 22);
		addChild(new ClickableWidget(buttonZSub));
		addChild(new ClickableWidget(buttonZAdd));
		addChild(new ClickableWidget(buttonSizeSub));
		addChild(new ClickableWidget(buttonSizeAdd));

		// Right preview box
		previewX = contentX + LEFT_WIDTH + PREVIEW_GAP;
		previewY = tabY;
		previewH = 140;
		IDrawing.setPositionAndWidth(buttonCyclePreview, previewX + 4, previewY + previewH - 24, PREVIEW_WIDTH - 8);
		addChild(new ClickableWidget(buttonCyclePreview));

		// Bottom buttons
		final int bottomY = Math.max(topY + 190, height - 28);
		final int bottomTotalW = 96 + 8 + 132 + 8 + 96;
		final int bottomX = Math.max(8, (width - bottomTotalW) / 2);
		IDrawing.setPositionAndWidth(buttonResetAll, bottomX, bottomY, 96);
		IDrawing.setPositionAndWidth(buttonSave, bottomX + 104, bottomY, 132);
		IDrawing.setPositionAndWidth(buttonCancel, bottomX + 244, bottomY, 96);
		addChild(new ClickableWidget(buttonResetAll));
		addChild(new ClickableWidget(buttonSave));
		addChild(new ClickableWidget(buttonCancel));

		refreshWidgets();
	}

	@Override
	public void render(GraphicsHolder graphicsHolder, int mouseX, int mouseY, float delta) {
		// Pure vanilla Minecraft darkened screen background
		renderBackground(graphicsHolder);

		final int width = getWidthMapped();
		final long now = System.currentTimeMillis();

		// Draw recessed vanilla-style preview box + live signal head preview
		renderPreviewBox(graphicsHolder, now);

		// Screen title
		graphicsHolder.drawCenteredText(
				TextHelper.translatable("gui.emtra.aspect.title"),
				width / 2, topY + 2, 0xFFFFFFFF
		);

		graphicsHolder.drawCenteredText(TextHelper.translatable(
				head.magic() ? "gui.emtra.aspect.layout_magic" : "gui.emtra.aspect.layout_aspects",
				working.layoutAspects), contentX + 301, topY + 22, 0xFFB5E6FF);

		// Left panel contextual labels
		if (activeTab != Tab.POSITION) {
			final String headerKey;
			final int headerColor;
			if (!working.customEnabled) {
				headerKey = "gui.emtra.aspect.enable_hint";
				headerColor = 0xFFAAAAAA;
			} else if (activeTab == Tab.GREEN) {
				headerKey = "gui.emtra.aspect.desc_green";
				headerColor = 0xFF55FF55;
			} else if (activeTab == Tab.YELLOW) {
				headerKey = "gui.emtra.aspect.desc_yellow";
				headerColor = 0xFFFFCC33;
			} else {
				headerKey = "gui.emtra.aspect.desc_red";
				headerColor = 0xFFFF5555;
			}
			graphicsHolder.drawText(
					TextHelper.translatable(headerKey),
					contentX + 2, topY + 67, headerColor, true, GraphicsHolder.getDefaultLight()
			);
		} else {
			final int labelColor = (working.customEnabled && working.posOverride) ? 0xFFE0E0E0 : 0xFF888888;
			final String xStr = formatSigned(working.slotXPx[selectedPosSlot]);
			final String yStr = SignalAspectConfig.formatFloat(working.slotYPx[selectedPosSlot]);
			final String zStr = formatSigned(working.zOffsetPx);
			final String sStr = SignalAspectConfig.formatFloat(working.sizePx);

			graphicsHolder.drawText(
					TextHelper.translatable("gui.emtra.aspect.pos_x", xStr),
					contentX + 2, topY + 122, labelColor, true, GraphicsHolder.getDefaultLight()
			);
			graphicsHolder.drawText(
					TextHelper.translatable("gui.emtra.aspect.pos_y", yStr),
					contentX + 2, topY + 145, labelColor, true, GraphicsHolder.getDefaultLight()
			);
			graphicsHolder.drawText(
					TextHelper.translatable("gui.emtra.aspect.pos_z", zStr),
					contentX + 2, topY + 168, labelColor, true, GraphicsHolder.getDefaultLight()
			);
			graphicsHolder.drawText(
					TextHelper.translatable("gui.emtra.aspect.pos_size", sStr),
					contentX + 132, topY + 168, labelColor, true, GraphicsHolder.getDefaultLight()
			);
		}

		super.render(graphicsHolder, mouseX, mouseY, delta);
	}

	private void renderPreviewBox(GraphicsHolder graphicsHolder, long nowMillis) {
		final GuiDrawing gui = new GuiDrawing(graphicsHolder);
		gui.beginDrawingRectangle();

		// Classic vanilla recessed dark container
		gui.drawRectangle(previewX - 1, previewY - 1, previewX + PREVIEW_WIDTH + 1, previewY + previewH + 1, 0xFF808080);
		gui.drawRectangle(previewX, previewY, previewX + PREVIEW_WIDTH, previewY + previewH, 0xAA000000);

		// 16x16 block preview canvas at 4x scale (64x64 px)
		final int canvasSize = 64;
		final int scale = 4;
		final int canvasX = previewX + (PREVIEW_WIDTH - canvasSize) / 2;
		final int canvasY = previewY + 24;
		final int canvasRight = canvasX + canvasSize;
		final int canvasBottom = canvasY + canvasSize;

		// Faint 1-block boundary frame
		gui.drawRectangle(canvasX - 1, canvasY - 1, canvasRight + 1, canvasBottom + 1, 0xFF444444);
		gui.drawRectangle(canvasX, canvasY, canvasRight, canvasBottom, 0xFF141414);

		// MTR signal head dark housing silhouette
		final int aspects = working.layoutAspects;
		final boolean split = head == SignalHead.DE_MAIN || head == SignalHead.DE_DISTANT;
		final int housingW = (split ? 10 : aspects == 2 ? 6 : 5) * scale;
		final int housingH = (aspects == 2 ? 12 : (aspects == 3 ? 15 : 16)) * scale;
		final int housingLeft = canvasX + (canvasSize - housingW) / 2;
		final int housingTop = canvasBottom - housingH;
		gui.drawRectangle(housingLeft - 1, housingTop - 1, housingLeft + housingW + 1, canvasBottom, 0xFF3A3A3A);
		gui.drawRectangle(housingLeft, housingTop, housingLeft + housingW, canvasBottom, 0xFF1E1E1E);

		// Resolve which slots to draw in the preview
		final SignalAspectConfig previewCfg = working.customEnabled
				? working
				: defaults;
		final LampColor[] slots = previewCfg.getSlotsFor(previewState);
		final int drawCount = previewCfg.posOverride ? SignalAspectConfig.MAX_SLOTS : aspects;

		final float sizePx = previewCfg.posOverride
				? previewCfg.sizePx
				: SignalAspectConfig.getMtrDefaultSizePx(aspects);
		final int lampPx = Math.max(2, Math.round(sizePx * scale));

		for (int s = 0; s < drawCount; s++) {
			final boolean paired = split && (s == 1 || s == 2);
			final float cxPx = paired ? (s == 1 ? -2.2F : 2.2F) : previewCfg.posOverride ? previewCfg.slotXPx[s] : 0.0F;
			final float yBottomPx = paired ? (head == SignalHead.DE_MAIN ? 6.5F : 3.5F) : previewCfg.posOverride
					? previewCfg.slotYPx[s]
					: SignalAspectConfig.getMtrDefaultSlotYPx(aspects, s);

			final int lx1 = Math.round(canvasX + (8.0F + cxPx - sizePx * 0.5F) * scale);
			final int ly2 = Math.round(canvasBottom - yBottomPx * scale);
			final int ly1 = ly2 - lampPx;
			final int lx2 = lx1 + lampPx;

			// Clamp drawing to preview box interior so extreme offsets stay neat
			final int cx1 = Math.max(previewX + 2, lx1);
			final int cy1 = Math.max(previewY + 18, ly1);
			final int cx2 = Math.min(previewX + PREVIEW_WIDTH - 2, lx2);
			final int cy2 = Math.min(previewY + previewH - 28, ly2);
			if (cx2 <= cx1 || cy2 <= cy1) {
				continue;
			}

			// Dark unlit socket
			gui.drawRectangle(cx1, cy1, cx2, cy2, 0xFF2B2B2B);

			// Glowing active lamp
			final LampColor color = slots[s];
			if (color != null && color.isLitAt(nowMillis)) {
				gui.drawRectangle(cx1, cy1, cx2, cy2, color.argb);
			}

			// Highlight currently edited slot when in Position tab
			if (activeTab == Tab.POSITION && working.customEnabled && working.posOverride && s == selectedPosSlot) {
				gui.drawRectangle(cx1 - 1, cy1 - 1, cx2 + 1, cy1, 0xFFFFFFFF);
				gui.drawRectangle(cx1 - 1, cy2, cx2 + 1, cy2 + 1, 0xFFFFFFFF);
				gui.drawRectangle(cx1 - 1, cy1, cx1, cy2, 0xFFFFFFFF);
				gui.drawRectangle(cx2, cy1, cx2 + 1, cy2, 0xFFFFFFFF);
			}
		}

		gui.finishDrawingRectangle();

		// Preview header text
		final int titleColor;
		if (previewState == SignalState.GREEN) {
			titleColor = 0xFF55FF55;
		} else if (previewState == SignalState.YELLOW) {
			titleColor = 0xFFFFCC33;
		} else {
			titleColor = 0xFFFF5555;
		}
		graphicsHolder.drawCenteredText(
				TextHelper.translatable(getPreviewStateKey()),
				previewX + PREVIEW_WIDTH / 2, previewY + 8, titleColor
		);

		// Footer info when not showing the cycle preview button
		if (activeTab != Tab.POSITION) {
			final MutableText footer = !working.customEnabled
					? TextHelper.translatable("gui.emtra.aspect.badge_mtr_default")
					: (working.posOverride
					? TextHelper.translatable("gui.emtra.aspect.badge_pos_custom")
					: TextHelper.translatable("gui.emtra.aspect.badge_pos_default"));
			graphicsHolder.drawCenteredText(
					footer,
					previewX + PREVIEW_WIDTH / 2, previewY + previewH - 18,
					working.customEnabled ? 0xFFCCCCCC : 0xFF888888
			);
		}
	}

	private static String formatSigned(float v) {
		final String formatted = SignalAspectConfig.formatFloat(v);
		return v > 0.001F ? ("+" + formatted) : formatted;
	}

	@Override
	public boolean isPauseScreen2() {
		return false;
	}
}
