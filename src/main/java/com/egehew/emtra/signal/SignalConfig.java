package com.egehew.emtra.signal;

import com.egehew.emtra.compat.AlternatePlatformConfig;

/**
 * Runtime gate for EMTRA's Create-style block signalling.
 * Combines the per-world decision (protection for worlds with vanilla MTR signals) with the global default,
 * and can be toggled live without restarting via the popup, config screen, or {@code /emtra signals}.
 */
public final class SignalConfig {

	private SignalConfig() {
	}

	public static boolean isCreateSignalsEnabled() {
		return EmtraSignals.isEffectiveCreateSignalsEnabled(AlternatePlatformConfig.isCreateStyleSignalsEnabled());
	}

	public static void setCreateSignalsEnabled(boolean enabled) {
		final boolean previous = isCreateSignalsEnabled();
		AlternatePlatformConfig.setCreateStyleSignalsEnabled(enabled);
		if (EmtraSignals.hasActiveWorld()) {
			EmtraSignals.setWorldSignalMode(enabled ? EmtraSignals.WorldSignalMode.EMTRA : EmtraSignals.WorldSignalMode.MTR);
		} else if (previous != enabled) {
			EmtraSignals.onModeChanged(enabled);
		}
	}
}
