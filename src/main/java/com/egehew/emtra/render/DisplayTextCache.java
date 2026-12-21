package com.egehew.emtra.render;

import org.mtr.mapping.holder.Identifier;
import org.mtr.mapping.holder.MutableText;
import org.mtr.mapping.mapper.GraphicsHolder;
import org.mtr.mapping.mapper.TextHelper;
import org.mtr.mod.client.IDrawing;
import org.mtr.mod.config.Config;

import java.util.Objects;

/**
 * Render-thread cache for immutable display {@link MutableText} instances and their measured font widths.
 * <p>
 * Both MTR's train LED displays ({@code ModelPropertiesPart.renderDisplay}) and JCM's PIDS text components
 * recreate styled {@link MutableText} objects and re-measure {@link GraphicsHolder#getTextWidth(MutableText)}
 * on every frame (twice per text line in JCM). Caching the styled text objects and keying font widths by
 * {@link MutableText} identity removes redundant style allocation and glyph traversal while remaining
 * 100% visually identical and expiring automatically after a few seconds (for F3+T pack reloads or font toggles).
 * Render thread only.
 */
public final class DisplayTextCache {

	private static final int TABLE_SIZE = 512;
	private static final int TABLE_MASK = TABLE_SIZE - 1;
	private static final long MTR_TTL_NANOS = 5_000_000_000L;
	private static final long JCM_TTL_NANOS = 2_000_000_000L;
	private static final long WIDTH_TTL_NANOS = 5_000_000_000L;

	private static final MtrSlot[] MTR_TABLE = new MtrSlot[TABLE_SIZE];
	private static final JcmSlot[] JCM_TABLE = new JcmSlot[TABLE_SIZE];
	private static final WidthSlot[] WIDTH_TABLE = new WidthSlot[TABLE_SIZE];
	private static MutableText lastMtrText;
	private static final String[] FONT_NAMES = new String[32];
	private static final Identifier[] FONT_IDS = new Identifier[FONT_NAMES.length];

	static {
		for (int i = 0; i < TABLE_SIZE; i++) {
			MTR_TABLE[i] = new MtrSlot();
			JCM_TABLE[i] = new JcmSlot();
			WIDTH_TABLE[i] = new WidthSlot();
		}
	}

	private DisplayTextCache() {
	}

	/** Returns a cached {@link MutableText} with MTR's font already applied (matching {@code IDrawing.withMTRFont(TextHelper.literal(raw))}). */
	public static MutableText getMtrText(String raw) {
		if (raw == null) {
			return TextHelper.literal("");
		}
		final boolean useMtrFont = Config.getClient().getUseMTRFont();
		final long now = System.nanoTime();
		final int h = raw.hashCode() ^ (useMtrFont ? 0x9E3779B9 : 0);
		final MtrSlot slot = MTR_TABLE[(h ^ (h >>> 16)) & TABLE_MASK];
		if (slot.useMtrFont == useMtrFont && now < slot.expiresNanos && raw.equals(slot.raw) && slot.text != null) {
			lastMtrText = slot.text;
			return slot.text;
		}
		final MutableText built = IDrawing.withMTRFont(TextHelper.literal(raw));
		slot.raw = raw;
		slot.useMtrFont = useMtrFont;
		slot.text = built;
		slot.expiresNanos = now + MTR_TTL_NANOS;
		lastMtrText = built;
		return built;
	}

	/** Skips re-applying {@link IDrawing#withMTRFont(MutableText)} when the text came from {@link #getMtrText(String)}. */
	public static MutableText ensureMtrFont(MutableText text) {
		if (text != null && text == lastMtrText) {
			return text;
		}
		return IDrawing.withMTRFont(text);
	}

	/** TextInfo.withFont parses the same resource identifier once per displayed line. */
	public static Identifier fontId(String font) {
		if (!EmtraClientConfig.RENDER_OPTIMIZATIONS || font == null) return new Identifier(font);
		final int i = font.hashCode() & (FONT_NAMES.length - 1);
		if (!font.equals(FONT_NAMES[i])) {
			FONT_IDS[i] = new Identifier(font);
			FONT_NAMES[i] = font;
		}
		return FONT_IDS[i];
	}

	/** Lookup for JCM {@code TextInfo.toMutableText()}, or null on cache miss. */
	public static MutableText tryGetJcmText(String content, Identifier fontId) {
		if (content == null) {
			return null;
		}
		final long now = System.nanoTime();
		final JcmSlot slot = JCM_TABLE[jcmIndex(content, fontId)];
		if (now < slot.expiresNanos && slot.text != null && content.equals(slot.content) && Objects.equals(fontId, slot.fontId)) {
			return slot.text;
		}
		return null;
	}

	/** Stores a freshly built JCM {@code TextInfo.toMutableText()} result. */
	public static void putJcmText(String content, Identifier fontId, MutableText text) {
		if (content == null || text == null) {
			return;
		}
		final long now = System.nanoTime();
		final JcmSlot slot = JCM_TABLE[jcmIndex(content, fontId)];
		slot.content = content;
		slot.fontId = fontId;
		slot.text = text;
		slot.expiresNanos = now + JCM_TTL_NANOS;
	}

	/** Returns {@link GraphicsHolder#getTextWidth(MutableText)} cached by {@link MutableText} object identity. */
	public static int getWidth(MutableText text) {
		if (text == null) {
			return 0;
		}
		final long now = System.nanoTime();
		final int h = System.identityHashCode(text);
		final WidthSlot slot = WIDTH_TABLE[(h ^ (h >>> 16)) & TABLE_MASK];
		if (slot.text == text && now < slot.expiresNanos) {
			return slot.width;
		}
		final int width = GraphicsHolder.getTextWidth(text);
		slot.text = text;
		slot.width = width;
		slot.expiresNanos = now + WIDTH_TTL_NANOS;
		return width;
	}

	/** Clears all cached text and width entries (for tests or reloads). */
	public static void clear() {
		lastMtrText = null;
		java.util.Arrays.fill(FONT_IDS, null);
		java.util.Arrays.fill(FONT_NAMES, null);
		for (int i = 0; i < TABLE_SIZE; i++) {
			MTR_TABLE[i].text = null;
			MTR_TABLE[i].raw = null;
			MTR_TABLE[i].expiresNanos = 0L;
			JCM_TABLE[i].text = null;
			JCM_TABLE[i].content = null;
			JCM_TABLE[i].fontId = null;
			JCM_TABLE[i].expiresNanos = 0L;
			WIDTH_TABLE[i].text = null;
			WIDTH_TABLE[i].expiresNanos = 0L;
		}
	}

	private static int jcmIndex(String content, Identifier fontId) {
		final int h = content.hashCode() * 31 + (fontId == null ? 0 : fontId.hashCode());
		return (h ^ (h >>> 16)) & TABLE_MASK;
	}

	private static final class MtrSlot {
		String raw;
		boolean useMtrFont;
		MutableText text;
		long expiresNanos;
	}

	private static final class JcmSlot {
		String content;
		Identifier fontId;
		MutableText text;
		long expiresNanos;
	}

	private static final class WidthSlot {
		MutableText text;
		int width;
		long expiresNanos;
	}
}
