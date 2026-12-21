package com.egehew.emtra.signal;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.Locale;

/**
 * Per-Signal-Box configuration describing how linked/mounted MTR signal lights render for each
 * EMTRA signal state ({@link SignalState#GREEN}, {@link SignalState#YELLOW}, {@link SignalState#RED}),
 * with optional lamp position &amp; size overrides (in Minecraft block pixels, 16 px = 1 block).
 *
 * <p>Stored as a compact normalized string ({@code ""} when disabled / vanilla MTR default) so it
 * persists cleanly in {@code emtra_signals.json}, Signal Box NBT, and client sync packets.
 */
public final class SignalAspectConfig {

	public static final int MAX_SLOTS = 4;

	/** Exact Z coordinate (blocks) of MTR's signal light lens plane relative to block center. */
	public static final float MTR_BASE_Z = -0.19375F;

	public static final float MIN_X_PX = -16.0F;
	public static final float MAX_X_PX = 16.0F;
	public static final float MIN_Y_PX = -8.0F;
	public static final float MAX_Y_PX = 24.0F;
	public static final float MIN_Z_PX = -12.0F;
	public static final float MAX_Z_PX = 12.0F;
	public static final float MIN_SIZE_PX = 1.0F;
	public static final float MAX_SIZE_PX = 12.0F;

	public static final SignalAspectConfig DEFAULT = new SignalAspectConfig();

	private static final LampColor[] INVALID_SLOTS = new LampColor[]{
			LampColor.RED_BLINK, LampColor.OFF, LampColor.OFF, LampColor.OFF
	};

	public enum LampColor {
		OFF("O", 0x00000000, false, "gui.emtra.aspect.color.off"),
		RED("R", 0xFFFF0000, false, "gui.emtra.aspect.color.red"),
		YELLOW("Y", 0xFFFFAA00, false, "gui.emtra.aspect.color.yellow"),
		GREEN("G", 0xFF00FF00, false, "gui.emtra.aspect.color.green"),
		WHITE("W", 0xFFFFFFFF, false, "gui.emtra.aspect.color.white"),
		BLUE("B", 0xFF2288FF, false, "gui.emtra.aspect.color.blue"),
		RED_BLINK("RB", 0xFFFF0000, true, "gui.emtra.aspect.color.red_blink"),
		YELLOW_BLINK("YB", 0xFFFFAA00, true, "gui.emtra.aspect.color.yellow_blink"),
		GREEN_BLINK("GB", 0xFF00FF00, true, "gui.emtra.aspect.color.green_blink"),
		WHITE_BLINK("WB", 0xFFFFFFFF, true, "gui.emtra.aspect.color.white_blink");

		public final String code;
		public final int argb;
		public final boolean blinking;
		public final String langKey;

		LampColor(String code, int argb, boolean blinking, String langKey) {
			this.code = code;
			this.argb = argb;
			this.blinking = blinking;
			this.langKey = langKey;
		}

		/** MAGIC provides four lamp textures. Imported blue lamps use white on these models. */
		public String magicTexture() {
			return switch (this) {
				case RED, RED_BLINK -> "red";
				case GREEN, GREEN_BLINK -> "green";
				case YELLOW, YELLOW_BLINK -> "yellow";
				default -> "white";
			};
		}

		public LampColor next() {
			final LampColor[] all = values();
			return all[(ordinal() + 1) % all.length];
		}

		public LampColor prev() {
			final LampColor[] all = values();
			return all[(ordinal() - 1 + all.length) % all.length];
		}

		public boolean isLitAt(long nowMillis) {
			if (this == OFF) {
				return false;
			}
			if (!blinking) {
				return true;
			}
			return ((nowMillis / 500L) & 1L) == 0L;
		}

		public static LampColor fromCode(@Nullable String raw) {
			if (raw == null || raw.isEmpty()) {
				return OFF;
			}
			final String trimmed = raw.trim().toUpperCase(Locale.ROOT);
			for (final LampColor color : values()) {
				if (color.code.equals(trimmed)) {
					return color;
				}
			}
			return OFF;
		}
	}

	public boolean customEnabled = false;
	public int layoutAspects = 3;
	int headCode;

	public SignalHead head() {
		SignalHead saved = SignalHead.fromCode(headCode);
		return saved.count == layoutAspects ? saved : SignalHead.fromCode(clampAspects(layoutAspects));
	}
	public final LampColor[] greenSlots = new LampColor[MAX_SLOTS];
	public final LampColor[] yellowSlots = new LampColor[MAX_SLOTS];
	public final LampColor[] redSlots = new LampColor[MAX_SLOTS];

	public boolean posOverride = false;
	public float zOffsetPx = 0.0F;
	public float sizePx = 3.0F;
	public final float[] slotXPx = new float[MAX_SLOTS];
	public final float[] slotYPx = new float[MAX_SLOTS];

	public SignalAspectConfig() {
		resetColorsForAspects(3);
		resetPositionsForAspects(3);
	}

	public static int clampAspects(int aspects) {
		return Math.max(2, Math.min(4, aspects));
	}

	public static float getMtrDefaultSizePx(int aspects) {
		return aspects == 2 ? 4.0F : 3.0F;
	}

	/**
	 * Exact MTR 4.0.5 bottom Y coordinate (in pixels, 0..16) for each lamp slot (0 = top).
	 */
	public static float getMtrDefaultSlotYPx(int aspects, int slot) {
		final int a = clampAspects(aspects);
		if (a == 2) {
			switch (slot) {
				case 0:
					return 7.0F;   // 0.4375f
				default:
					return 1.0F;   // 0.0625f
			}
		} else if (a == 4) {
			switch (slot) {
				case 0:
					return 12.5F;  // 0.78125f
				case 1:
					return 8.5F;   // 0.53125f
				case 2:
					return 4.5F;   // 0.28125f
				default:
					return 0.5F;   // 0.03125f
			}
		} else {
			// 3-aspect default
			switch (slot) {
				case 0:
					return 11.5F;  // 0.71875f
				case 1:
					return 6.5F;   // 0.40625f
				case 2:
					return 1.5F;   // 0.09375f
				default:
					return 0.5F;
			}
		}
	}

	public static SignalAspectConfig createDefaultsForAspects(int aspects, boolean customEnabled) {
		final SignalAspectConfig cfg = new SignalAspectConfig();
		final int a = clampAspects(aspects);
		cfg.customEnabled = customEnabled;
		cfg.layoutAspects = a;
		cfg.resetColorsForAspects(a);
		cfg.resetPositionsForAspects(a);
		return cfg;
	}

	public void resetColorsForAspects(int aspects) {
		final int a = clampAspects(aspects);
		Arrays.fill(greenSlots, LampColor.OFF);
		Arrays.fill(yellowSlots, LampColor.OFF);
		Arrays.fill(redSlots, LampColor.OFF);
		if (a == 2) {
			greenSlots[1] = LampColor.GREEN;
			yellowSlots[1] = LampColor.YELLOW;
			redSlots[0] = LampColor.RED;
		} else if (a == 4) {
			greenSlots[1] = LampColor.GREEN;
			yellowSlots[2] = LampColor.YELLOW;
			redSlots[3] = LampColor.RED;
		} else {
			greenSlots[0] = LampColor.GREEN;
			yellowSlots[1] = LampColor.YELLOW;
			redSlots[2] = LampColor.RED;
		}
	}

	public void resetPositionsForAspects(int aspects) {
		final int a = clampAspects(aspects);
		this.zOffsetPx = 0.0F;
		this.sizePx = getMtrDefaultSizePx(a);
		for (int i = 0; i < MAX_SLOTS; i++) {
			this.slotXPx[i] = 0.0F;
			this.slotYPx[i] = getMtrDefaultSlotYPx(a, i);
		}
	}

	public boolean isDefault() {
		return !customEnabled;
	}

	public LampColor[] getSlotsFor(SignalState state) {
		if (state == null) {
			return INVALID_SLOTS;
		}
		switch (state) {
			case GREEN:
				return greenSlots;
			case YELLOW:
				return yellowSlots;
			case RED:
				return redSlots;
			case INVALID:
			default:
				return INVALID_SLOTS;
		}
	}

	public SignalAspectConfig copy() {
		final SignalAspectConfig out = new SignalAspectConfig();
		out.customEnabled = this.customEnabled;
		out.layoutAspects = this.layoutAspects;
		out.headCode = this.headCode;
		System.arraycopy(this.greenSlots, 0, out.greenSlots, 0, MAX_SLOTS);
		System.arraycopy(this.yellowSlots, 0, out.yellowSlots, 0, MAX_SLOTS);
		System.arraycopy(this.redSlots, 0, out.redSlots, 0, MAX_SLOTS);
		out.posOverride = this.posOverride;
		out.zOffsetPx = this.zOffsetPx;
		out.sizePx = this.sizePx;
		System.arraycopy(this.slotXPx, 0, out.slotXPx, 0, MAX_SLOTS);
		System.arraycopy(this.slotYPx, 0, out.slotYPx, 0, MAX_SLOTS);
		return out;
	}

	public String toCompactString() {
		if (!customEnabled) {
			return "";
		}
		final StringBuilder sb = new StringBuilder(96);
		sb.append("v1|A:").append(clampAspects(layoutAspects));
		if (head().code != layoutAspects) sb.append("|H:").append(head().code);
		sb.append("|G:");
		appendSlots(sb, greenSlots);
		sb.append("|Y:");
		appendSlots(sb, yellowSlots);
		sb.append("|R:");
		appendSlots(sb, redSlots);
		if (!posOverride) {
			sb.append("|P:0");
		} else {
			sb.append("|P:1,");
			sb.append(formatFloat(clamp(zOffsetPx, MIN_Z_PX, MAX_Z_PX))).append(',');
			sb.append(formatFloat(clamp(sizePx, MIN_SIZE_PX, MAX_SIZE_PX)));
			for (int i = 0; i < MAX_SLOTS; i++) {
				sb.append(',').append(formatFloat(clamp(slotXPx[i], MIN_X_PX, MAX_X_PX)));
				sb.append(',').append(formatFloat(clamp(slotYPx[i], MIN_Y_PX, MAX_Y_PX)));
			}
		}
		return sb.toString();
	}

	public static SignalAspectConfig fromCompactString(@Nullable String raw) {
		if (raw == null || raw.isBlank()) {
			return DEFAULT;
		}
		final String trimmed = raw.trim();
		if (!trimmed.startsWith("v1|")) {
			return DEFAULT;
		}
		final SignalAspectConfig cfg = new SignalAspectConfig();
		cfg.customEnabled = true;
		final String[] parts = trimmed.split("\\|");
		for (int i = 1; i < parts.length; i++) {
			final String part = parts[i];
			final int colon = part.indexOf(':');
			if (colon <= 0) {
				continue;
			}
			final String key = part.substring(0, colon);
			final String val = part.substring(colon + 1);
			switch (key) {
				case "A":
					cfg.layoutAspects = clampAspects(parseInt(val, 3));
					cfg.resetPositionsForAspects(cfg.layoutAspects);
					break;
				case "H":
					cfg.headCode = SignalHead.fromCode(parseInt(val, 0)).code;
					break;
				case "G":
					parseSlots(val, cfg.greenSlots);
					break;
				case "Y":
					parseSlots(val, cfg.yellowSlots);
					break;
				case "R":
					parseSlots(val, cfg.redSlots);
					break;
				case "P":
					parsePositions(val, cfg);
					break;
				default:
					break;
			}
		}
		return cfg;
	}

	public static String normalize(@Nullable String raw) {
		if (raw == null || raw.isBlank()) {
			return "";
		}
		return fromCompactString(raw).toCompactString();
	}

	private static void appendSlots(StringBuilder sb, LampColor[] slots) {
		for (int i = 0; i < MAX_SLOTS; i++) {
			if (i > 0) {
				sb.append(',');
			}
			final LampColor c = slots[i] == null ? LampColor.OFF : slots[i];
			sb.append(c.code);
		}
	}

	private static void parseSlots(String val, LampColor[] target) {
		Arrays.fill(target, LampColor.OFF);
		final String[] tokens = val.split(",");
		final int n = Math.min(MAX_SLOTS, tokens.length);
		for (int i = 0; i < n; i++) {
			target[i] = LampColor.fromCode(tokens[i]);
		}
	}

	private static void parsePositions(String val, SignalAspectConfig cfg) {
		final String[] tokens = val.split(",");
		if (tokens.length == 0 || !"1".equals(tokens[0].trim())) {
			cfg.posOverride = false;
			return;
		}
		cfg.posOverride = true;
		if (tokens.length >= 3) {
			cfg.zOffsetPx = clamp(parseFloat(tokens[1], 0.0F), MIN_Z_PX, MAX_Z_PX);
			cfg.sizePx = clamp(parseFloat(tokens[2], getMtrDefaultSizePx(cfg.layoutAspects)), MIN_SIZE_PX, MAX_SIZE_PX);
		}
		for (int i = 0; i < MAX_SLOTS; i++) {
			final int idx = 3 + i * 2;
			if (idx + 1 < tokens.length) {
				cfg.slotXPx[i] = clamp(parseFloat(tokens[idx], 0.0F), MIN_X_PX, MAX_X_PX);
				cfg.slotYPx[i] = clamp(parseFloat(tokens[idx + 1], getMtrDefaultSlotYPx(cfg.layoutAspects, i)), MIN_Y_PX, MAX_Y_PX);
			}
		}
	}

	public static float clamp(float value, float min, float max) {
		if (Float.isNaN(value) || Float.isInfinite(value)) {
			return min;
		}
		return Math.max(min, Math.min(max, value));
	}

	public static float roundHalf(float value) {
		return Math.round(value * 10.0F) / 10.0F;
	}

	public static String formatFloat(float value) {
		final float rounded = roundHalf(value);
		if (Math.abs(rounded - Math.round(rounded)) < 0.001F) {
			return Integer.toString(Math.round(rounded));
		}
		return String.format(Locale.ROOT, "%.1f", rounded);
	}

	private static int parseInt(String raw, int fallback) {
		try {
			return Integer.parseInt(raw.trim());
		} catch (Exception ignored) {
			return fallback;
		}
	}

	private static float parseFloat(String raw, float fallback) {
		try {
			return Float.parseFloat(raw.trim());
		} catch (Exception ignored) {
			return fallback;
		}
	}
}
