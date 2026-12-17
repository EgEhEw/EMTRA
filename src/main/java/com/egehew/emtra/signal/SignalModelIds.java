package com.egehew.emtra.signal;

import javax.annotation.Nullable;

/**
 * Helper for EMTRA track-mounted signal model identifiers.
 * Built-in default is empty ({@link #NONE_ID}) so rails stay completely clean;
 * community resource packs can register custom {@code .bbmodel}, {@code .obj}, or {@code .mqo} models
 * under any string ID (e.g. {@code "mypack:eurobalise"}).
 */
public final class SignalModelIds {

	public static final String NONE_ID = "";
	public static final String NONE_ALIAS = "none";

	private SignalModelIds() {
	}

	public static String normalize(@Nullable String raw) {
		if (raw == null) {
			return NONE_ID;
		}
		final String trimmed = raw.trim();
		if (trimmed.isEmpty() || NONE_ALIAS.equalsIgnoreCase(trimmed)) {
			return NONE_ID;
		}
		return trimmed;
	}

	public static boolean isNone(@Nullable String raw) {
		return normalize(raw).isEmpty();
	}
}
