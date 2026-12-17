package com.egehew.emtra.signal.mc.client;

import org.mtr.mapping.holder.ClickableWidget;
import org.mtr.mapping.holder.MutableText;
import org.mtr.mapping.holder.OrderedText;
import org.mtr.mapping.mapper.ButtonWidgetExtension;
import org.mtr.mapping.mapper.GraphicsHolder;
import org.mtr.mapping.mapper.GuiDrawing;
import org.mtr.mapping.mapper.TextHelper;
import org.mtr.mod.client.IDrawing;
import org.mtr.mod.screen.MTRScreenBase;

import java.util.List;

/**
 * Protection modal popup opened when vanilla MTR signal colors are detected anywhere in the current save.
 * Uses standard Minecraft buttons and a darkened translucent background so the player can cleanly choose
 * between EMTRA's Create-style block signals and vanilla MTR signalling for this save.
 */
public final class EmtraSignalConflictScreen extends MTRScreenBase {

	private static final int BUTTON_WIDTH = 152;
	private static final int BUTTON_GAP = 12;
	private static final int MAX_TEXT_WIDTH = 316;

	private final int mtrSignaledRailCount;
	private final int emtraBoundaryCount;
	private final ButtonWidgetExtension buttonUseEmtra;
	private final ButtonWidgetExtension buttonUseMtr;

	public EmtraSignalConflictScreen(int mtrSignaledRailCount, int emtraBoundaryCount) {
		super();
		this.mtrSignaledRailCount = mtrSignaledRailCount;
		this.emtraBoundaryCount = emtraBoundaryCount;
		this.buttonUseEmtra = new ButtonWidgetExtension(
				0, 0, BUTTON_WIDTH, 20,
				TextHelper.translatable("gui.emtra.signal_conflict.use_emtra"),
				button -> choose(true)
		);
		this.buttonUseMtr = new ButtonWidgetExtension(
				0, 0, BUTTON_WIDTH, 20,
				TextHelper.translatable("gui.emtra.signal_conflict.use_mtr"),
				button -> choose(false)
		);
	}

	private void choose(boolean useEmtra) {
		EmtraSignalClient.sendConflictDecisionToServer(useEmtra);
		onClose2();
	}

	@Override
	protected void init2() {
		super.init2();
		final int centerX = getWidthMapped() / 2;
		final int buttonY = getHeightMapped() / 2 + 34;
		IDrawing.setPositionAndWidth(buttonUseEmtra, centerX - BUTTON_WIDTH - BUTTON_GAP / 2, buttonY, BUTTON_WIDTH);
		IDrawing.setPositionAndWidth(buttonUseMtr, centerX + BUTTON_GAP / 2, buttonY, BUTTON_WIDTH);
		addChild(new ClickableWidget(buttonUseEmtra));
		addChild(new ClickableWidget(buttonUseMtr));
	}

	@Override
	public void render(GraphicsHolder graphicsHolder, int mouseX, int mouseY, float delta) {
		// Darken the full world background cleanly like Minecraft's native confirmation screens.
		renderBackground(graphicsHolder);

		final int width = getWidthMapped();
		final int height = getHeightMapped();
		final int centerX = width / 2;
		final int centerY = height / 2;

		// Subtle extra darkening backdrop + clean framed panel behind the prompt.
		final int panelW = Math.min(width - 24, 356);
		final int panelH = 152;
		final int panelX = centerX - panelW / 2;
		final int panelY = centerY - panelH / 2 - 4;

		final GuiDrawing gui = new GuiDrawing(graphicsHolder);
		gui.beginDrawingRectangle();
		gui.drawRectangle(0, 0, width, height, 0x70000000);
		gui.drawRectangle(panelX - 1, panelY - 1, panelX + panelW + 1, panelY + panelH + 1, 0xCC555555);
		gui.drawRectangle(panelX, panelY, panelX + panelW, panelY + panelH, 0xDD14161A);
		gui.drawRectangle(panelX, panelY, panelX + panelW, panelY + 2, 0xFFFFB020);
		gui.finishDrawingRectangle();

		final int textWidth = Math.min(MAX_TEXT_WIDTH, panelW - 28);
		int y = panelY + 14;

		graphicsHolder.drawCenteredText(
				TextHelper.translatable("gui.emtra.signal_conflict.title"),
				centerX, y, 0xFFFFC83D
		);
		y += 18;

		final MutableText body = emtraBoundaryCount > 0
				? TextHelper.translatable("gui.emtra.signal_conflict.body_both", mtrSignaledRailCount, emtraBoundaryCount)
				: TextHelper.translatable("gui.emtra.signal_conflict.body", mtrSignaledRailCount);
		final List<OrderedText> bodyLines = GraphicsHolder.wrapLines(body, textWidth);
		for (final OrderedText line : bodyLines) {
			final int lw = GraphicsHolder.getTextWidth(line);
			graphicsHolder.drawText(line, centerX - lw / 2, y, 0xFFFFFFFF, true, GraphicsHolder.getDefaultLight());
			y += 11;
		}

		y += 6;
		final MutableText hint = TextHelper.translatable("gui.emtra.signal_conflict.hint");
		final List<OrderedText> hintLines = GraphicsHolder.wrapLines(hint, textWidth);
		for (final OrderedText line : hintLines) {
			final int lw = GraphicsHolder.getTextWidth(line);
			graphicsHolder.drawText(line, centerX - lw / 2, y, 0xFFAAAAAA, false, GraphicsHolder.getDefaultLight());
			y += 10;
		}

		super.render(graphicsHolder, mouseX, mouseY, delta);
	}

	@Override
	public boolean isPauseScreen2() {
		return true;
	}
}
