package com.egehew.emtra.signal;

/**
 * EMTRA signal box modes:
 * <ul>
 *   <li>{@link #ENTRY_SIGNAL}: Standard Create-style fixed-block signal (Green when next block is free, Red when occupied).</li>
 *   <li>{@link #CROSS_SIGNAL}: Chain signal checking exit signals ahead (Green / Yellow / Red).</li>
 *   <li>{@link #ATO_SIGNAL}: ATO / moving-block transition — trains pass through in MTR-style moving-block mode
 *       until reaching the next facing fixed-block signal ahead (still respects redstone forced-red).</li>
 * </ul>
 */
public enum SignalType {
	ENTRY_SIGNAL,
	CROSS_SIGNAL,
	ATO_SIGNAL;

	public SignalType next() {
		return switch (this) {
			case ENTRY_SIGNAL -> CROSS_SIGNAL;
			case CROSS_SIGNAL -> ATO_SIGNAL;
			case ATO_SIGNAL -> ENTRY_SIGNAL;
		};
	}

	public static SignalType fromOrdinal(int ordinal) {
		final SignalType[] values = values();
		return ordinal >= 0 && ordinal < values.length ? values[ordinal] : ENTRY_SIGNAL;
	}
}
