package com.egehew.emtra.signal.mc.client;

import com.egehew.emtra.signal.SignalHead;
import com.egehew.emtra.signal.SignalAspectConfig;
import com.egehew.emtra.signal.SignalModelIds;
import com.egehew.emtra.signal.SignalState;
import com.egehew.emtra.signal.SignalType;
import com.egehew.emtra.signal.mc.client.EmtraSignalModelRegistry.CustomSignalModel;
import org.mtr.mapping.holder.BlockPos;
import org.mtr.mapping.holder.ClickableWidget;
import org.mtr.mapping.holder.MinecraftClient;
import org.mtr.mapping.holder.MutableText;
import org.mtr.mapping.holder.OrderedText;
import org.mtr.mapping.holder.Screen;
import org.mtr.mapping.holder.Text;
import org.mtr.mapping.mapper.ButtonWidgetExtension;
import org.mtr.mapping.mapper.GraphicsHolder;
import org.mtr.mapping.mapper.GuiDrawing;
import org.mtr.mapping.mapper.TextFieldWidgetExtension;
import org.mtr.mapping.mapper.TextHelper;
import org.mtr.mapping.tool.TextCase;
import org.mtr.mod.client.IDrawing;
import org.mtr.mod.screen.MTRScreenBase;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * MTR-style Signal Box configuration screen opened by right-clicking a {@code BlockSignalBox} with MTR's Brush.
 * Lists the built-in {@code None} (empty) option plus all community resource-pack {@code .bbmodel}/{@code .obj}/{@code .mqo}
 * track signal models discovered by {@link EmtraSignalModelRegistry}, and lets the player toggle Entry / Chain mode.
 */
public final class EmtraSignalBoxScreen extends MTRScreenBase {

	private static final int ROW_HEIGHT = 20;
	private static final int LIST_WIDTH = 196;
	private static final int INFO_WIDTH = 176;
	private static final int PANEL_GAP = 14;

	private final BlockPos boxPos;
	private final int headCode;
	private final boolean hasTarget;
	private final boolean forward;
	private final SignalState initialState;

	private SignalType selectedType;
	private String selectedModelId;
	private String selectedAspectConfig;
	private String searchQuery = "";
	private final List<ListEntry> allEntries = new ArrayList<>();
	private final List<ListEntry> filteredEntries = new ArrayList<>();
	private int scrollPixels = 0;
	private int maxScrollPixels = 0;

	private int listX, listY, listHeight;
	private int infoX, infoY, infoHeight;

	private final TextFieldWidgetExtension searchField;
	private final ButtonWidgetExtension buttonAspectConfig;
	private final ButtonWidgetExtension buttonSignalMode;
	private final ButtonWidgetExtension buttonClearModel;
	private final ButtonWidgetExtension buttonDone;

	public EmtraSignalBoxScreen(
			BlockPos boxPos,
			SignalType initialType,
			@Nullable String initialModelId,
			@Nullable String initialAspectConfig,
			int headCode,
			boolean hasTarget,
			boolean forward,
			SignalState initialState
	) {
		super();
		this.boxPos = boxPos;
		this.headCode = SignalHead.fromCode(headCode).code;
		this.selectedType = initialType == null ? SignalType.ENTRY_SIGNAL : initialType;
		this.selectedModelId = SignalModelIds.normalize(initialModelId);
		this.selectedAspectConfig = SignalAspectConfig.normalize(initialAspectConfig);
		this.hasTarget = hasTarget;
		this.forward = forward;
		this.initialState = initialState == null ? SignalState.INVALID : initialState;

		this.searchField = new TextFieldWidgetExtension(
				0, 0, LIST_WIDTH, 20, 64, TextCase.DEFAULT, null,
				TextHelper.translatable("gui.emtra.signal_box.search").getString()
		);
		this.searchField.setChangedListener2(value -> {
			searchQuery = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
			rebuildFilteredList();
		});

		this.buttonAspectConfig = new ButtonWidgetExtension(0, 0, INFO_WIDTH - 16, 20, TextHelper.literal(""), button -> {
			MinecraftClient.getInstance().openScreen(new Screen(new EmtraSignalAspectScreen(
					this,
					boxPos,
					selectedType,
					selectedModelId,
					selectedAspectConfig,
					this.headCode,
					updatedConfig -> {
						selectedAspectConfig = SignalAspectConfig.normalize(updatedConfig);
						refreshButtons();
					}
			)));
		});

		this.buttonSignalMode = new ButtonWidgetExtension(0, 0, INFO_WIDTH - 16, 20, TextHelper.literal(""), button -> {
			selectedType = selectedType.next();
			refreshButtons();
			pushChangesToServer();
		});

		this.buttonClearModel = new ButtonWidgetExtension(
				0, 0, INFO_WIDTH - 16, 20,
				TextHelper.translatable("gui.emtra.signal_box.reset_model"),
				button -> selectModel(SignalModelIds.NONE_ID)
		);

		this.buttonDone = new ButtonWidgetExtension(
				0, 0, 140, 20,
				TextHelper.translatable("gui.done"),
				button -> onClose2()
		);

		rebuildAllEntries();
		rebuildFilteredList();
	}

	private void rebuildAllEntries() {
		allEntries.clear();
		// Built-in default option: None (empty)
		allEntries.add(new ListEntry(
				SignalModelIds.NONE_ID,
				TextHelper.translatable("emtra.signal_model.none").getString(),
				TextHelper.translatable("emtra.signal_model.none.desc").getString(),
				0xFF888888,
				false
		));
		// Community resource-pack models (.bbmodel / .obj / .mqo)
		boolean foundSelected = selectedModelId.isEmpty();
		for (final CustomSignalModel model : EmtraSignalModelRegistry.getModels()) {
			final String desc = model.description.isEmpty()
					? TextHelper.translatable("gui.emtra.signal_box.custom_model_id", model.id).getString()
					: model.description;
			allEntries.add(new ListEntry(model.id, model.name, desc, model.accentColor, false));
			if (model.id.equals(selectedModelId)) {
				foundSelected = true;
			}
		}
		// If the Signal Box references a resource-pack model that isn't currently loaded, still show it gracefully.
		if (!foundSelected) {
			allEntries.add(new ListEntry(
					selectedModelId,
					selectedModelId,
					TextHelper.translatable("gui.emtra.signal_box.missing_pack_model", selectedModelId).getString(),
					0xFFFF6644,
					true
			));
		}
	}

	private void selectModel(String modelId) {
		selectedModelId = SignalModelIds.normalize(modelId);
		refreshButtons();
		pushChangesToServer();
	}

	private void pushChangesToServer() {
		EmtraSignalClient.sendSignalBoxUpdate(boxPos, selectedType, selectedModelId, selectedAspectConfig);
	}

	private void rebuildFilteredList() {
		filteredEntries.clear();
		for (final ListEntry entry : allEntries) {
			if (searchQuery.isEmpty()
					|| entry.name.toLowerCase(Locale.ROOT).contains(searchQuery)
					|| entry.description.toLowerCase(Locale.ROOT).contains(searchQuery)
					|| entry.id.toLowerCase(Locale.ROOT).contains(searchQuery)) {
				filteredEntries.add(entry);
			}
		}
		updateScrollBounds();
	}

	private ListEntry getSelectedEntry() {
		for (final ListEntry entry : allEntries) {
			if (entry.id.equals(selectedModelId)) {
				return entry;
			}
		}
		return allEntries.get(0);
	}

	private void updateScrollBounds() {
		final int contentH = filteredEntries.size() * ROW_HEIGHT;
		maxScrollPixels = Math.max(0, contentH - Math.max(ROW_HEIGHT, listHeight));
		scrollPixels = Math.max(0, Math.min(scrollPixels, maxScrollPixels));
	}

	private void refreshButtons() {
		final String aspectKey = selectedAspectConfig.isEmpty()
				? "gui.emtra.signal_box.mtr_lights_default"
				: "gui.emtra.signal_box.mtr_lights_custom";
		buttonAspectConfig.setMessage2(Text.cast(TextHelper.translatable(aspectKey)));

		final String modeKey;
		switch (selectedType) {
			case CROSS_SIGNAL:
				modeKey = "gui.emtra.signal_box.mode_chain";
				break;
			case ATO_SIGNAL:
				modeKey = "gui.emtra.signal_box.mode_ato";
				break;
			case ENTRY_SIGNAL:
			default:
				modeKey = "gui.emtra.signal_box.mode_entry";
				break;
		}
		buttonSignalMode.setMessage2(Text.cast(TextHelper.translatable(modeKey)));
		buttonSignalMode.setActiveMapped(hasTarget);
		buttonClearModel.setActiveMapped(!selectedModelId.isEmpty());
	}

	@Override
	protected void init2() {
		super.init2();
		final int width = getWidthMapped();
		final int height = getHeightMapped();

		final int totalW = LIST_WIDTH + PANEL_GAP + INFO_WIDTH;
		final int startX = Math.max(12, (width - totalW) / 2);

		listX = startX;
		listY = 56;
		listHeight = Math.max(80, height - 96);

		infoX = startX + LIST_WIDTH + PANEL_GAP;
		infoY = 30;
		infoHeight = Math.max(132, height - 70);

		IDrawing.setPositionAndWidth(searchField, listX, 30, LIST_WIDTH);
		addChild(new ClickableWidget(searchField));

		IDrawing.setPositionAndWidth(buttonAspectConfig, infoX + 8, infoY + infoHeight - 74, INFO_WIDTH - 16);
		addChild(new ClickableWidget(buttonAspectConfig));

		IDrawing.setPositionAndWidth(buttonSignalMode, infoX + 8, infoY + infoHeight - 50, INFO_WIDTH - 16);
		addChild(new ClickableWidget(buttonSignalMode));

		IDrawing.setPositionAndWidth(buttonClearModel, infoX + 8, infoY + infoHeight - 26, INFO_WIDTH - 16);
		addChild(new ClickableWidget(buttonClearModel));

		IDrawing.setPositionAndWidth(buttonDone, width / 2 - 70, height - 28, 140);
		addChild(new ClickableWidget(buttonDone));

		refreshButtons();
		updateScrollBounds();
	}

	@Override
	public void tick2() {
		super.tick2();
		searchField.tick2();
	}

	@Override
	public boolean mouseScrolled2(double mouseX, double mouseY, double amount) {
		if (mouseX >= listX && mouseX <= listX + LIST_WIDTH && mouseY >= listY && mouseY <= listY + listHeight) {
			if (maxScrollPixels > 0) {
				scrollPixels -= (int) Math.round(amount * ROW_HEIGHT * 1.5D);
				scrollPixels = Math.max(0, Math.min(scrollPixels, maxScrollPixels));
				return true;
			}
		}
		return super.mouseScrolled2(mouseX, mouseY, amount);
	}

	@Override
	public boolean mouseClicked2(double mouseX, double mouseY, int button) {
		if (button == 0 && mouseX >= listX && mouseX <= listX + LIST_WIDTH && mouseY >= listY && mouseY < listY + listHeight) {
			final int index = (int) Math.floor((mouseY - listY + scrollPixels) / ROW_HEIGHT);
			if (index >= 0 && index < filteredEntries.size()) {
				selectModel(filteredEntries.get(index).id);
				return true;
			}
		}
		return super.mouseClicked2(mouseX, mouseY, button);
	}

	@Override
	public void render(GraphicsHolder graphicsHolder, int mouseX, int mouseY, float delta) {
		renderBackground(graphicsHolder);

		final int width = getWidthMapped();
		final ListEntry selectedEntry = getSelectedEntry();
		final GuiDrawing gui = new GuiDrawing(graphicsHolder);
		gui.beginDrawingRectangle();
		gui.drawRectangle(0, 0, width, getHeightMapped(), 0x55000000);
		gui.drawRectangle(listX - 1, listY - 1, listX + LIST_WIDTH + 1, listY + listHeight + 1, 0xCC484C54);
		gui.drawRectangle(listX, listY, listX + LIST_WIDTH, listY + listHeight, 0xCC121418);

		gui.drawRectangle(infoX - 1, infoY - 1, infoX + INFO_WIDTH + 1, infoY + infoHeight + 1, 0xCC484C54);
		gui.drawRectangle(infoX, infoY, infoX + INFO_WIDTH, infoY + infoHeight, 0xCC121418);
		gui.drawRectangle(infoX, infoY, infoX + INFO_WIDTH, infoY + 2, selectedEntry.accentColor);

		for (int i = 0; i < filteredEntries.size(); i++) {
			final int rowTop = listY + i * ROW_HEIGHT - scrollPixels;
			final int rowBottom = rowTop + ROW_HEIGHT;
			if (rowBottom <= listY || rowTop >= listY + listHeight) {
				continue;
			}
			final int clampedTop = Math.max(listY, rowTop);
			final int clampedBottom = Math.min(listY + listHeight, rowBottom);
			final ListEntry entry = filteredEntries.get(i);
			final boolean isSelected = entry.id.equals(selectedModelId);
			final boolean isHovered = mouseX >= listX && mouseX <= listX + LIST_WIDTH
					&& mouseY >= clampedTop && mouseY < clampedBottom;

			if (isSelected) {
				gui.drawRectangle(listX + 1, clampedTop, listX + LIST_WIDTH - 1, clampedBottom - 1, 0xCC264838);
				gui.drawRectangle(listX + 1, clampedTop, listX + 5, clampedBottom - 1, entry.accentColor);
			} else if (isHovered) {
				gui.drawRectangle(listX + 1, clampedTop, listX + LIST_WIDTH - 1, clampedBottom - 1, 0x882A2E38);
				gui.drawRectangle(listX + 1, clampedTop, listX + 4, clampedBottom - 1, entry.accentColor);
			} else {
				gui.drawRectangle(listX + 1, clampedTop, listX + 4, clampedBottom - 1, entry.accentColor);
			}
		}

		if (maxScrollPixels > 0) {
			final int trackH = listHeight - 4;
			final int thumbH = Math.max(16, trackH * listHeight / (listHeight + maxScrollPixels));
			final int thumbY = listY + 2 + (trackH - thumbH) * scrollPixels / maxScrollPixels;
			gui.drawRectangle(listX + LIST_WIDTH - 4, listY + 2, listX + LIST_WIDTH - 1, listY + listHeight - 2, 0x66000000);
			gui.drawRectangle(listX + LIST_WIDTH - 4, thumbY, listX + LIST_WIDTH - 1, thumbY + thumbH, 0xCC9EA4B0);
		}
		gui.finishDrawingRectangle();

		graphicsHolder.drawCenteredText(
				TextHelper.translatable("gui.emtra.signal_box.title"),
				width / 2, 10, 0xFFFFFFFF
		);

		for (int i = 0; i < filteredEntries.size(); i++) {
			final int rowTop = listY + i * ROW_HEIGHT - scrollPixels;
			if (rowTop < listY - 2 || rowTop + ROW_HEIGHT > listY + listHeight + 2) {
				continue;
			}
			final ListEntry entry = filteredEntries.get(i);
			final boolean isSelected = entry.id.equals(selectedModelId);
			final String prefix = isSelected ? "✔ " : "";
			final String trimmed = trimToWidth(prefix + entry.name, LIST_WIDTH - 18);
			final int color = entry.missing ? 0xFFFF8866 : (isSelected ? 0xFF7CFF9B : 0xFFE6E8EC);
			graphicsHolder.drawText(trimmed, listX + 9, rowTop + 6, color, false, GraphicsHolder.getDefaultLight());
		}

		final int textX = infoX + 8;
		final int maxW = INFO_WIDTH - 16;
		int y = infoY + 10;

		graphicsHolder.drawText(
				TextHelper.translatable("gui.emtra.signal_box.selected_model"),
				textX, y, 0xFF9EA6B2, false, GraphicsHolder.getDefaultLight()
		);
		y += 12;

		final List<OrderedText> nameLines = GraphicsHolder.wrapLines(TextHelper.literal(selectedEntry.name), maxW);
		for (final OrderedText line : nameLines) {
			graphicsHolder.drawText(line, textX, y, 0xFFFFFFFF, true, GraphicsHolder.getDefaultLight());
			y += 11;
		}
		y += 4;

		final int descLimitY = infoY + infoHeight - 110;
		final List<OrderedText> descLines = GraphicsHolder.wrapLines(TextHelper.literal(selectedEntry.description), maxW);
		for (final OrderedText line : descLines) {
			if (y + 10 > descLimitY) {
				break;
			}
			graphicsHolder.drawText(line, textX, y, 0xFFB8C0CC, false, GraphicsHolder.getDefaultLight());
			y += 10;
		}

		// Helpful resource-pack hint when no community packs are installed yet.
		if (EmtraSignalModelRegistry.getModels().isEmpty() && y + 20 <= descLimitY) {
			y += 6;
			final List<OrderedText> packHint = GraphicsHolder.wrapLines(
					TextHelper.translatable("gui.emtra.signal_box.community_hint"), maxW
			);
			for (final OrderedText line : packHint) {
				if (y + 10 > descLimitY) {
					break;
				}
				graphicsHolder.drawText(line, textX, y, 0xFF88AACC, false, GraphicsHolder.getDefaultLight());
				y += 10;
			}
		}

		final EmtraSignalClientCache.BoxClientState live = EmtraSignalClientCache.getBoxState(boxPos.asLong());
		final SignalState stateNow = live != null ? live.state : initialState;
		final int statusY = infoY + infoHeight - 102;
		final MutableText dirText = TextHelper.translatable(
				hasTarget
						? (forward ? "gui.emtra.signal_box.dir_forward" : "gui.emtra.signal_box.dir_backward")
						: "gui.emtra.signal_box.dir_unlinked"
		);
		graphicsHolder.drawText(dirText, textX, statusY, 0xFFD0D6E0, false, GraphicsHolder.getDefaultLight());

		final String stateKey;
		final int stateColor;
		switch (stateNow) {
			case GREEN:
				if (selectedType == SignalType.ATO_SIGNAL) {
					stateKey = "gui.emtra.signal_box.state_ato";
					stateColor = 0xFF00D4FF;
				} else {
					stateKey = "gui.emtra.signal_box.state_green";
					stateColor = 0xFF32F068;
				}
				break;
			case YELLOW:
				stateKey = "gui.emtra.signal_box.state_yellow";
				stateColor = 0xFFFFC826;
				break;
			case RED:
				stateKey = "gui.emtra.signal_box.state_red";
				stateColor = 0xFFFF4545;
				break;
			case INVALID:
			default:
				stateKey = "gui.emtra.signal_box.state_invalid";
				stateColor = 0xFFFF7850;
				break;
		}
		graphicsHolder.drawText(
				TextHelper.translatable(stateKey),
				textX, statusY + 12, stateColor, true, GraphicsHolder.getDefaultLight()
		);

		super.render(graphicsHolder, mouseX, mouseY, delta);
	}

	private static String trimToWidth(String text, int maxWidth) {
		if (GraphicsHolder.getTextWidth(text) <= maxWidth) {
			return text;
		}
		String current = text;
		while (current.length() > 3 && GraphicsHolder.getTextWidth(current + "...") > maxWidth) {
			current = current.substring(0, current.length() - 1);
		}
		return current + "...";
	}

	@Override
	public boolean isPauseScreen2() {
		return false;
	}

	private static final class ListEntry {
		final String id;
		final String name;
		final String description;
		final int accentColor;
		final boolean missing;

		ListEntry(String id, String name, String description, int accentColor, boolean missing) {
			this.id = id;
			this.name = name;
			this.description = description;
			this.accentColor = accentColor;
			this.missing = missing;
		}
	}
}
