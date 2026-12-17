package com.egehew.emtra.sound;

import com.egehew.emtra.data.SidingMufflerConfig;
import com.egehew.emtra.render.mixin.VehicleResourceSchemaAccessor;
import org.mtr.core.data.Siding;
import org.mtr.core.data.TransportMode;
import org.mtr.core.data.VehicleCar;
import org.mtr.libraries.com.google.gson.JsonArray;
import org.mtr.libraries.com.google.gson.JsonElement;
import org.mtr.libraries.com.google.gson.JsonObject;
import org.mtr.libraries.com.google.gson.JsonParser;
import org.mtr.mapping.holder.Identifier;
import org.mtr.mapping.mapper.ResourceManagerHelper;
import org.mtr.mod.client.CustomResourceLoader;
import org.mtr.mod.resource.VehicleResource;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Inspects the actual resource pack sound files (BVE {@code sound.cfg} + {@code sounds.json},
 * Legacy MTR vehicle sound sets, and live-observed script/custom sounds) for all vehicles
 * assigned to a {@link Siding}.
 */
public final class VehicleSoundInspector {

	public static final class SoundEntry {
		public final String soundId;
		public final String displayLabel;
		public final int defaultCategory;

		public SoundEntry(String soundId, String displayLabel, int defaultCategory) {
			this.soundId = soundId;
			this.displayLabel = displayLabel;
			this.defaultCategory = defaultCategory;
		}
	}

	public static final class InspectionResult {
		public final String vehicleSummary;
		public final List<SoundEntry> sounds;

		public InspectionResult(String vehicleSummary, List<SoundEntry> sounds) {
			this.vehicleSummary = vehicleSummary;
			this.sounds = sounds;
		}
	}

	private VehicleSoundInspector() {
	}

	public static InspectionResult inspect(Siding siding, SidingMufflerConfig currentConfig) {
		final LinkedHashMap<String, SoundEntry> entries = new LinkedHashMap<>();
		final LinkedHashSet<String> vehicleNames = new LinkedHashSet<>();
		final Map<String, Map<String, String>> soundsJsonCache = new HashMap<>();

		if (siding != null) {
			final TransportMode mode = resolveTransportMode(siding);
			final LinkedHashSet<String> uniqueVehicleIds = new LinkedHashSet<>();
			for (final VehicleCar car : siding.getVehicleCars()) {
				if (car != null && car.getVehicleId() != null && !car.getVehicleId().isEmpty()) {
					uniqueVehicleIds.add(car.getVehicleId());
				}
			}

			for (final String vehicleId : uniqueVehicleIds) {
				CustomResourceLoader.getVehicleById(mode, vehicleId, pair -> {
					if (pair == null || pair.left() == null) {
						return;
					}
					final VehicleResource resource = pair.left();
					final VehicleResourceSchemaAccessor acc = (VehicleResourceSchemaAccessor) (Object) resource;
					final String name = acc.emtra$name();
					vehicleNames.add(name != null && !name.isBlank() ? name : vehicleId);

					final String bveBase = acc.emtra$bveSoundBaseResource();
					if (bveBase != null && !bveBase.isBlank()) {
						inspectBvePack(bveBase, entries, soundsJsonCache);
					} else {
						inspectLegacyPack(
								acc.emtra$legacySpeedSoundBaseResource(),
								acc.emtra$legacyDoorSoundBaseResource(),
								entries,
								soundsJsonCache
						);
					}
				});
			}

			// Include any extra live sounds observed on this siding (e.g., JCM/FangSu scripts, horns, announcements).
			for (final String observedId : MtrSounds.getObservedSoundsForSiding(siding.getId())) {
				final String key = SidingMufflerConfig.sanitizeSoundKey(observedId);
				if (key != null && !entries.containsKey(key)) {
					final int cat = MtrSounds.classifySoundPath(extractPath(key));
					entries.put(key, new SoundEntry(key, shortLabelFromId(key) + " [Script]", cat));
				}
			}
		}

		// Preserve any previously saved custom sound overrides even if not currently discovered.
		if (currentConfig != null && !currentConfig.soundOverrides.isEmpty()) {
			for (final String savedId : currentConfig.soundOverrides.keySet()) {
				if (!entries.containsKey(savedId)) {
					final int cat = MtrSounds.classifySoundPath(extractPath(savedId));
					entries.put(savedId, new SoundEntry(savedId, shortLabelFromId(savedId), cat));
				}
			}
		}

		final String summary = vehicleNames.isEmpty() ? "" : String.join(", ", vehicleNames);
		return new InspectionResult(summary, new ArrayList<>(entries.values()));
	}

	private static TransportMode resolveTransportMode(Siding siding) {
		final TransportMode[] values = TransportMode.values();
		final int ord = siding.getTransportModeOrdinal();
		return ord >= 0 && ord < values.length ? values[ord] : TransportMode.TRAIN;
	}

	private static void inspectBvePack(
			String bveSoundBaseResource,
			LinkedHashMap<String, SoundEntry> out,
			Map<String, Map<String, String>> soundsJsonCache
	) {
		final Identifier baseId = bveSoundBaseResource.contains(":")
				? new Identifier(bveSoundBaseResource)
				: new Identifier("mtr", bveSoundBaseResource);
		final String namespace = baseId.getNamespace();
		final String folder = baseId.getPath();
		final Map<String, String> registered = loadSoundsJson(namespace, soundsJsonCache);

		final String cfgContent = ResourceManagerHelper.readResource(new Identifier(namespace, "sounds/" + folder + "/sound.cfg"));
		if (cfgContent != null && !cfgContent.isEmpty()) {
			parseSoundCfg(cfgContent, namespace, folder, registered, out);
		}

		// Also pick up any extra sounds in sounds.json belonging to this pack's prefix or folder (e.g. horn/bell/anons).
		final String eventPrefix = folder + "_";
		final String filePrefixFull = namespace + ":" + folder + "/";
		final String filePrefixRel = folder + "/";
		for (final Map.Entry<String, String> entry : registered.entrySet()) {
			final String eventKey = entry.getKey();
			final String audioFile = entry.getValue();
			final boolean matchesEvent = eventKey.startsWith(eventPrefix);
			final boolean matchesFile = audioFile != null && (audioFile.startsWith(filePrefixFull) || audioFile.startsWith(filePrefixRel));
			if (!matchesEvent && !matchesFile) {
				continue;
			}
			final String fullId = namespace + ":" + eventKey;
			if (out.containsKey(fullId)) {
				continue;
			}
			final String fileName = audioFile != null && !audioFile.isEmpty()
					? fileNameFromPath(audioFile) + ".ogg"
					: (matchesEvent ? eventKey.substring(eventPrefix.length()) : eventKey);
			final int cat = MtrSounds.classifySoundPath(eventKey);
			out.put(fullId, new SoundEntry(fullId, fileName + " [Pack]", cat));
		}
	}

	private static void parseSoundCfg(
			String cfgContent,
			String namespace,
			String folder,
			Map<String, String> registered,
			LinkedHashMap<String, SoundEntry> out
	) {
		String section = "";
		final String[] lines = cfgContent.split("[\\r\\n]+");
		for (final String rawLine : lines) {
			String line = rawLine.trim();
			if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) {
				continue;
			}
			if (line.startsWith("[") && line.endsWith("]") && line.length() > 2) {
				section = line.substring(1, line.length() - 1).trim().toLowerCase(Locale.ENGLISH);
				continue;
			}
			if ("mtr".equals(section) || section.isEmpty()) {
				continue;
			}
			final int eq = line.indexOf('=');
			if (eq <= 0 || eq >= line.length() - 1) {
				continue;
			}
			final String key = line.substring(0, eq).trim().toLowerCase(Locale.ENGLISH);
			String val = line.substring(eq + 1).trim();
			final int commentHash = val.indexOf('#');
			if (commentHash >= 0) {
				val = val.substring(0, commentHash).trim();
			}
			final int commentSemi = val.indexOf(';');
			if (commentSemi >= 0) {
				val = val.substring(0, commentSemi).trim();
			}
			if (val.isEmpty()) {
				continue;
			}

			// Exact same filename -> SoundEvent sanitization as MTR's BveConfigFile.
			final String sanitized = val.toLowerCase(Locale.ENGLISH)
					.replace("\\", "/")
					.replaceAll("\\.wav|\\.ogg|\\s|.+/", "");
			if (sanitized.isEmpty()) {
				continue;
			}
			final String eventKey = folder + "_" + sanitized;
			if (!registered.isEmpty() && !registered.containsKey(eventKey)) {
				// Skip placeholder entries in sound.cfg (e.g. motor2..7.wav) that aren't in sounds.json.
				continue;
			}
			final String fullId = SidingMufflerConfig.sanitizeSoundKey(namespace + ":" + eventKey);
			if (fullId == null || out.containsKey(fullId)) {
				continue;
			}
			final String displayFile = fileNameFromPath(val.replace("\\", "/"));
			final String sectionTag = formatSectionTag(section, key);
			final int defaultCategory = categoryForBveSection(section, key);
			out.put(fullId, new SoundEntry(fullId, displayFile + " [" + sectionTag + "]", defaultCategory));
		}
	}

	private static void inspectLegacyPack(
			String speedBase,
			String doorBase,
			LinkedHashMap<String, SoundEntry> out,
			Map<String, Map<String, String>> soundsJsonCache
	) {
		if (speedBase != null && !speedBase.isBlank()) {
			final Identifier baseId = speedBase.contains(":") ? new Identifier(speedBase) : new Identifier("mtr", speedBase);
			final String ns = baseId.getNamespace();
			final String prefix = baseId.getPath();
			final Map<String, String> registered = loadSoundsJson(ns, soundsJsonCache);
			final List<String> matched = new ArrayList<>();
			for (final String key : registered.keySet()) {
				if (key.startsWith(prefix + "_acceleration_") || key.startsWith(prefix + "_deceleration_")) {
					matched.add(key);
				}
			}
			matched.sort(String::compareTo);
			for (final String key : matched) {
				final String fullId = ns + ":" + key;
				if (!out.containsKey(fullId)) {
					final String audio = registered.get(key);
					final String label = audio != null && !audio.isEmpty() ? fileNameFromPath(audio) + ".ogg" : key;
					out.put(fullId, new SoundEntry(fullId, label + " [Motor]", SidingMufflerConfig.CATEGORY_MOTOR));
				}
			}
		}
		if (doorBase != null && !doorBase.isBlank()) {
			final Identifier baseId = doorBase.contains(":") ? new Identifier(doorBase) : new Identifier("mtr", doorBase);
			final String ns = baseId.getNamespace();
			final String prefix = baseId.getPath();
			final Map<String, String> registered = loadSoundsJson(ns, soundsJsonCache);
			for (final String suffix : new String[]{"_door_open", "_door_close"}) {
				final String key = prefix + suffix;
				if (registered.isEmpty() || registered.containsKey(key)) {
					final String fullId = ns + ":" + key;
					if (!out.containsKey(fullId)) {
						final String audio = registered.get(key);
						final String label = audio != null && !audio.isEmpty() ? fileNameFromPath(audio) + ".ogg" : key;
						out.put(fullId, new SoundEntry(fullId, label + " [Door]", SidingMufflerConfig.CATEGORY_DOOR));
					}
				}
			}
		}
	}

	private static Map<String, String> loadSoundsJson(String namespace, Map<String, Map<String, String>> cache) {
		Map<String, String> existing = cache.get(namespace);
		if (existing != null) {
			return existing;
		}
		final LinkedHashMap<String, String> result = new LinkedHashMap<>();
		try {
			ResourceManagerHelper.readAllResources(new Identifier(namespace, "sounds.json"), stream -> {
				try (InputStreamReader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
					final JsonElement root = JsonParser.parseReader(reader);
					if (root != null && root.isJsonObject()) {
						for (final Map.Entry<String, JsonElement> entry : root.getAsJsonObject().entrySet()) {
							final String key = entry.getKey().toLowerCase(Locale.ENGLISH);
							final String audioPath = extractFirstSoundPath(entry.getValue());
							result.put(key, audioPath);
						}
					}
				} catch (Throwable ignored) {
				}
			});
		} catch (Throwable ignored) {
		}
		cache.put(namespace, result);
		return result;
	}

	private static String extractFirstSoundPath(JsonElement eventElement) {
		if (eventElement == null || !eventElement.isJsonObject()) {
			return "";
		}
		final JsonObject obj = eventElement.getAsJsonObject();
		if (!obj.has("sounds") || !obj.get("sounds").isJsonArray()) {
			return "";
		}
		final JsonArray arr = obj.getAsJsonArray("sounds");
		for (final JsonElement elem : arr) {
			if (elem.isJsonPrimitive()) {
				return elem.getAsString();
			}
			if (elem.isJsonObject() && elem.getAsJsonObject().has("name")) {
				return elem.getAsJsonObject().get("name").getAsString();
			}
		}
		return "";
	}

	private static String formatSectionTag(String section, String key) {
		return switch (section) {
			case "motor" -> "Motor";
			case "run" -> "Run";
			case "flange" -> "Flange";
			case "joint" -> "Joint";
			case "brake", "brakehandle" -> "Brake";
			case "door" -> "Door";
			case "compressor" -> "Compressor";
			case "others" -> "shoe".equals(key) ? "Shoe" : "Noise";
			default -> section.isEmpty() ? "Sound" : Character.toUpperCase(section.charAt(0)) + section.substring(1);
		};
	}

	private static int categoryForBveSection(String section, String key) {
		return switch (section) {
			case "motor" -> SidingMufflerConfig.CATEGORY_MOTOR;
			case "run", "flange" -> SidingMufflerConfig.CATEGORY_RUNNING;
			case "brake", "brakehandle", "compressor" -> SidingMufflerConfig.CATEGORY_BRAKE_AIR;
			case "others" -> "shoe".equals(key) ? SidingMufflerConfig.CATEGORY_BRAKE_AIR : SidingMufflerConfig.CATEGORY_RUNNING;
			case "door" -> SidingMufflerConfig.CATEGORY_DOOR;
			default -> SidingMufflerConfig.CATEGORY_CABIN;
		};
	}

	private static String fileNameFromPath(String path) {
		if (path == null) {
			return "";
		}
		final int slash = Math.max(path.lastIndexOf('/'), path.lastIndexOf(':'));
		return slash >= 0 && slash < path.length() - 1 ? path.substring(slash + 1) : path;
	}

	private static String extractPath(String soundId) {
		final int colon = soundId.indexOf(':');
		return colon >= 0 && colon < soundId.length() - 1 ? soundId.substring(colon + 1) : soundId;
	}

	private static String shortLabelFromId(String soundId) {
		final String path = extractPath(soundId);
		final int slash = path.lastIndexOf('/');
		return slash >= 0 && slash < path.length() - 1 ? path.substring(slash + 1) : path;
	}
}
