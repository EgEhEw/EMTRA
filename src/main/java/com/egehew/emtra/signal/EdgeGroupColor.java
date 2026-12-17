package com.egehew.emtra.signal;

/** Mirrors Create's {@code EdgeGroupColor} palette and adjacent-color bitmask solver. */
public enum EdgeGroupColor {
	YELLOW(0xEBC255),
	GREEN(0x51C054),
	BLUE(0x5392E1),
	ORANGE(0xE36C26),
	LAVENDER(0xCB8FEA),
	RED(0xA43538),
	CYAN(0x6ED9F9),
	BROWN(0xA17B48),
	WHITE(0xE5DFCC);

	public final int rgb;
	public final int mask;

	EdgeGroupColor(int rgb) {
		this.rgb = rgb;
		this.mask = 1 << ordinal();
	}

	public int strikeFrom(int usedMask) {
		return this == WHITE ? usedMask : usedMask | mask;
	}

	public static EdgeGroupColor findNextAvailable(int usedMask) {
		for (final EdgeGroupColor color : values()) {
			if ((usedMask & 1) == 0) {
				return color;
			}
			usedMask >>= 1;
		}
		return WHITE;
	}

	public static EdgeGroupColor fromOrdinal(int ordinal) {
		final EdgeGroupColor[] values = values();
		return ordinal >= 0 && ordinal < values.length ? values[ordinal] : WHITE;
	}
}
