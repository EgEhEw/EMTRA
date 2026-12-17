package com.egehew.emtra.signal;

/** Mirrors Create's {@code SignalBlock.SignalType}. */
public enum SignalType {
	ENTRY_SIGNAL,
	CROSS_SIGNAL;

	public SignalType next() {
		return this == ENTRY_SIGNAL ? CROSS_SIGNAL : ENTRY_SIGNAL;
	}

	public static SignalType fromOrdinal(int ordinal) {
		return ordinal == CROSS_SIGNAL.ordinal() ? CROSS_SIGNAL : ENTRY_SIGNAL;
	}
}
