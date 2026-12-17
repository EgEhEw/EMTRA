package com.egehew.emtra.signal;

/** Mirrors Create's {@code SignalBlockEntity.SignalState}. */
public enum SignalState {
	GREEN,
	YELLOW,
	RED,
	INVALID;

	public static SignalState fromOrdinal(int ordinal) {
		final SignalState[] values = values();
		return ordinal >= 0 && ordinal < values.length ? values[ordinal] : INVALID;
	}

	/** Maps directly to MTR's {@code RenderSignalBase} aspect index (0=green, 1=red, 2=yellow). */
	public int toMtrAspect(long currentTimeMillis) {
		switch (this) {
			case RED:
				return 1;
			case YELLOW:
				return 2;
			case GREEN:
				return 0;
			case INVALID:
			default:
				return (currentTimeMillis % 2000L) < 250L ? 1 : 0;
		}
	}

	public int toArgb(long currentTimeMillis) {
		switch (this) {
			case GREEN:
				return 0xFF19E64C;
			case YELLOW:
				return 0xFFFFB400;
			case RED:
				return 0xFFFF2424;
			case INVALID:
			default:
				return (currentTimeMillis % 2000L) < 250L ? 0xFFFF2424 : 0xFF3A3A3A;
		}
	}
}
