package com.egehew.emtra.data;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Per-siding advanced train muffler settings. Stored on MTR's {@code Siding} (world save) and mirrored onto
 * each vehicle's {@code VehicleExtraData} so clients always have the active siding's acoustic rules even far
 * from the depot or on multiplayer servers.
 * <p>
 * Supports per-sound-ID muffle percentages ({@code 0..100%}) for actual sounds from the selected vehicle's
 * resource pack (e.g. {@code mtr:abb_sgp_motor0}, {@code mtr:abb_sgp_run}, {@code mtr:abb_sgp_dooropn}) plus
 * percentages for other trains, world/ambient sounds, and any unlisted own-train sounds.
 * <p>
 * Pure Java with no Minecraft/OpenAL dependencies so dedicated servers can serialize and sync it safely.
 */
public final class SidingMufflerConfig {

	public static final int CATEGORY_MOTOR = 0;
	public static final int CATEGORY_RUNNING = 1;
	public static final int CATEGORY_BRAKE_AIR = 2;
	public static final int CATEGORY_DOOR = 3;
	public static final int CATEGORY_CABIN = 4;
	public static final int CATEGORY_OTHER_TRAINS = 5;
	public static final int CATEGORY_WORLD = 6;

	public static final int MAX_SOUND_OVERRIDES = 128;

	public static final SidingMufflerConfig DEFAULT = new SidingMufflerConfig(
			false,
			true,
			100,
			55,
			25,
			85,
			500,
			300,
			100,
			100,
			15,
			Collections.emptyMap()
	);

	public final boolean enabled;
	public final boolean muffleActive;
	public final int strength;
	public final int volume;
	public final int treble;
	public final int doorOpen;
	public final int fadeMs;
	public final int doorFadeMs;
	public final int otherTrainsPercent;
	public final int worldPercent;
	public final int unlistedTrainPercent;
	public final Map<String, Integer> soundOverrides;

	public SidingMufflerConfig(
			boolean enabled,
			boolean muffleActive,
			int strength,
			int volume,
			int treble,
			int doorOpen,
			int fadeMs,
			int doorFadeMs,
			int otherTrainsPercent,
			int worldPercent,
			int unlistedTrainPercent,
			Map<String, Integer> soundOverrides
	) {
		this.enabled = enabled;
		this.muffleActive = muffleActive;
		this.strength = clamp(strength, 0, 100);
		this.volume = clamp(volume, 0, 100);
		this.treble = clamp(treble, 0, 100);
		this.doorOpen = clamp(doorOpen, 0, 100);
		this.fadeMs = clamp(fadeMs, 0, 2500);
		this.doorFadeMs = clamp(doorFadeMs, 0, 1000);
		this.otherTrainsPercent = clamp(otherTrainsPercent, 0, 100);
		this.worldPercent = clamp(worldPercent, 0, 100);
		this.unlistedTrainPercent = clamp(unlistedTrainPercent, 0, 100);

		if (soundOverrides == null || soundOverrides.isEmpty()) {
			this.soundOverrides = Collections.emptyMap();
		} else {
			final LinkedHashMap<String, Integer> copy = new LinkedHashMap<>();
			for (final Map.Entry<String, Integer> entry : soundOverrides.entrySet()) {
				if (copy.size() >= MAX_SOUND_OVERRIDES) {
					break;
				}
				final String key = sanitizeSoundKey(entry.getKey());
				if (key != null && entry.getValue() != null) {
					copy.put(key, clamp(entry.getValue(), 0, 100));
				}
			}
			this.soundOverrides = copy.isEmpty() ? Collections.emptyMap() : Collections.unmodifiableMap(copy);
		}
	}

	public boolean active(boolean globalActive) {
		return enabled ? muffleActive : globalActive;
	}

	public int strengthPercent(int globalStrength) {
		return enabled ? strength : globalStrength;
	}

	public SidingMufflerConfig withEnabled(boolean newEnabled) {
		if (newEnabled == enabled) {
			return this;
		}
		return new SidingMufflerConfig(
				newEnabled, muffleActive, strength, volume, treble, doorOpen, fadeMs, doorFadeMs,
				otherTrainsPercent, worldPercent, unlistedTrainPercent, soundOverrides
		);
	}

	/** Default muffle percentage (0..100) for an own-train sound when not explicitly overridden. */
	public int defaultPercentForCategory(int category) {
		return switch (category) {
			case CATEGORY_MOTOR, CATEGORY_RUNNING, CATEGORY_BRAKE_AIR -> 100;
			case CATEGORY_OTHER_TRAINS -> otherTrainsPercent;
			case CATEGORY_WORLD -> worldPercent;
			case CATEGORY_DOOR, CATEGORY_CABIN -> unlistedTrainPercent;
			default -> unlistedTrainPercent;
		};
	}

	/**
	 * Resolves the muffle scale ({@code 0.0 .. 1.0}) for a specific own-train sound ID.
	 * Checks exact per-sound-ID override first, then falls back to the sound's default category percentage.
	 */
	public float scaleForOwnSound(String soundId, int fallbackCategory) {
		if (enabled && soundId != null && !soundOverrides.isEmpty()) {
			final String normalized = sanitizeSoundKey(soundId);
			if (normalized != null) {
				Integer pct = soundOverrides.get(normalized);
				if (pct == null) {
					final int colon = normalized.indexOf(':');
					if (colon >= 0 && colon < normalized.length() - 1) {
						pct = soundOverrides.get(normalized.substring(colon + 1));
					}
				}
				if (pct != null) {
					return pct / 100F;
				}
			}
		}
		return defaultPercentForCategory(fallbackCategory) / 100F;
	}

	public float scaleForOtherTrains() {
		return (enabled ? otherTrainsPercent : 100) / 100F;
	}

	public float scaleForWorld() {
		return (enabled ? worldPercent : 100) / 100F;
	}

	/** Compact key=value string saved in MTR siding JSON; empty string when using global defaults. */
	public String encode() {
		if (!enabled) {
			return "";
		}
		final StringBuilder sb = new StringBuilder(160);
		sb.append("v2")
				.append(";en=1")
				.append(";act=").append(muffleActive ? 1 : 0)
				.append(";strength=").append(strength)
				.append(";vol=").append(volume)
				.append(";trb=").append(treble)
				.append(";dop=").append(doorOpen)
				.append(";fms=").append(fadeMs)
				.append(";dms=").append(doorFadeMs)
				.append(";othp=").append(otherTrainsPercent)
				.append(";wldp=").append(worldPercent)
				.append(";unlp=").append(unlistedTrainPercent);
		if (!soundOverrides.isEmpty()) {
			sb.append(";snd=");
			boolean first = true;
			for (final Map.Entry<String, Integer> entry : soundOverrides.entrySet()) {
				if (!first) {
					sb.append(',');
				}
				first = false;
				sb.append(entry.getKey()).append('@').append(entry.getValue());
			}
		}
		return sb.toString();
	}

	public static SidingMufflerConfig decode(String raw) {
		if (raw == null || raw.isBlank()) {
			return DEFAULT;
		}
		boolean enabled = false;
		boolean muffleActive = DEFAULT.muffleActive;
		int strength = DEFAULT.strength;
		int volume = DEFAULT.volume;
		int treble = DEFAULT.treble;
		int doorOpen = DEFAULT.doorOpen;
		int fadeMs = DEFAULT.fadeMs;
		int doorFadeMs = DEFAULT.doorFadeMs;
		int otherTrainsPercent = DEFAULT.otherTrainsPercent;
		int worldPercent = DEFAULT.worldPercent;
		int unlistedTrainPercent = DEFAULT.unlistedTrainPercent;
		final LinkedHashMap<String, Integer> overrides = new LinkedHashMap<>();

		final String[] parts = raw.split(";");
		for (final String part : parts) {
			final int eq = part.indexOf('=');
			if (eq <= 0 || eq >= part.length() - 1) {
				continue;
			}
			final String key = part.substring(0, eq).trim();
			final String val = part.substring(eq + 1).trim();
			if ("snd".equals(key)) {
				parseSoundOverrides(val, overrides);
				continue;
			}
			final Integer parsed = tryParseInt(val);
			if (parsed == null) {
				continue;
			}
			final int n = parsed;
			switch (key) {
				case "en" -> enabled = n != 0;
				case "act" -> muffleActive = n != 0;
				case "strength" -> strength = n;
				case "vol" -> volume = n;
				case "trb" -> treble = n;
				case "dop" -> doorOpen = n;
				case "fms" -> fadeMs = n;
				case "dms" -> doorFadeMs = n;
				case "othp" -> otherTrainsPercent = n;
				case "wldp" -> worldPercent = n;
				case "unlp", "cab" -> unlistedTrainPercent = n;
				// Backward compatibility with v1 0/1/2 mode tokens
				case "oth" -> otherTrainsPercent = legacyModeToPercent(n, unlistedTrainPercent);
				case "wld" -> worldPercent = legacyModeToPercent(n, unlistedTrainPercent);
				default -> {
				}
			}
		}
		if (!enabled) {
			return DEFAULT;
		}
		return new SidingMufflerConfig(
				true, muffleActive, strength, volume, treble, doorOpen, fadeMs, doorFadeMs,
				otherTrainsPercent, worldPercent, unlistedTrainPercent, overrides
		);
	}

	private static void parseSoundOverrides(String encoded, Map<String, Integer> out) {
		if (encoded == null || encoded.isEmpty()) {
			return;
		}
		final String[] entries = encoded.split(",");
		for (final String entry : entries) {
			if (out.size() >= MAX_SOUND_OVERRIDES) {
				break;
			}
			final int at = entry.lastIndexOf('@');
			if (at <= 0 || at >= entry.length() - 1) {
				continue;
			}
			final String key = sanitizeSoundKey(entry.substring(0, at));
			final Integer pct = tryParseInt(entry.substring(at + 1).trim());
			if (key != null && pct != null) {
				out.put(key, clamp(pct, 0, 100));
			}
		}
	}

	private static int legacyModeToPercent(int modeId, int mildPercent) {
		return switch (modeId) {
			case 0 -> 0;
			case 1 -> clamp(mildPercent, 0, 100);
			default -> 100;
		};
	}

	public static String sanitizeSoundKey(String raw) {
		if (raw == null) {
			return null;
		}
		final String trimmed = raw.trim().toLowerCase(Locale.ROOT);
		if (trimmed.isEmpty()) {
			return null;
		}
		// Reject delimiter characters so serialization stays unambiguous.
		if (trimmed.indexOf(';') >= 0 || trimmed.indexOf(',') >= 0 || trimmed.indexOf('@') >= 0 || trimmed.indexOf('=') >= 0) {
			return null;
		}
		return trimmed;
	}

	private static Integer tryParseInt(String s) {
		try {
			return Integer.parseInt(s);
		} catch (NumberFormatException ignored) {
			return null;
		}
	}

	private static int clamp(int value, int min, int max) {
		return Math.max(min, Math.min(max, value));
	}

	@Override
	public boolean equals(Object o) {
		if (this == o) return true;
		if (!(o instanceof SidingMufflerConfig that)) return false;
		return enabled == that.enabled
				&& muffleActive == that.muffleActive
				&& strength == that.strength
				&& volume == that.volume
				&& treble == that.treble
				&& doorOpen == that.doorOpen
				&& fadeMs == that.fadeMs
				&& doorFadeMs == that.doorFadeMs
				&& otherTrainsPercent == that.otherTrainsPercent
				&& worldPercent == that.worldPercent
				&& unlistedTrainPercent == that.unlistedTrainPercent
				&& Objects.equals(soundOverrides, that.soundOverrides);
	}

	@Override
	public int hashCode() {
		return Objects.hash(enabled, muffleActive, strength, volume, treble, doorOpen, fadeMs, doorFadeMs,
				otherTrainsPercent, worldPercent, unlistedTrainPercent, soundOverrides);
	}
}
