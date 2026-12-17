package com.egehew.emtra.signal.mc.client;

import com.egehew.emtra.EmtraMod;
import com.egehew.emtra.signal.SignalModelIds;
import com.egehew.emtra.signal.SignalState;
import org.mtr.libraries.com.google.gson.JsonArray;
import org.mtr.libraries.com.google.gson.JsonElement;
import org.mtr.libraries.com.google.gson.JsonObject;
import org.mtr.libraries.com.google.gson.JsonParser;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectObjectImmutablePair;
import org.mtr.mapping.holder.Identifier;
import org.mtr.mapping.mapper.ResourceManagerHelper;
import org.mtr.mod.render.DynamicVehicleModel;
import org.mtr.mod.render.StoredMatrixTransformations;
import org.mtr.mod.resource.CachedResource;
import org.mtr.mod.resource.CustomResourceTools;
import org.mtr.mod.resource.OptimizedModelWrapper;
import org.mtr.mod.resource.ResourceProvider;
import org.mtr.mod.resource.StoredModelResourceBase;

import javax.annotation.Nullable;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Open client-side registry for community track-mounted signal models loaded from resource packs.
 *
 * <p>EMTRA ships with only {@code None} (empty) by default. Resource packs can add custom
 * <b>Blockbench ({@code .bbmodel})</b>, <b>Wavefront ({@code .obj} + {@code .mtl})</b>, or
 * <b>Metasequoia ({@code .mqo}/{@code .mqoz})</b> track signal models in any of three ways:
 * <ul>
 *   <li>{@code assets/emtra/emtra_signal_models.json}</li>
 *   <li>{@code assets/mtr/emtra_signal_models.json}</li>
 *   <li>{@code assets/<any_namespace>/emtra_signal_models/*.json}</li>
 *   <li>Or drop a {@code .bbmodel}/{@code .obj}/{@code .mqo} directly into
 *       {@code assets/<any_namespace>/emtra_signal_models/} for zero-config auto-registration!</li>
 * </ul>
 */
public final class EmtraSignalModelRegistry {

	private static final long MODEL_CACHE_LIFESPAN_MS = 120_000L;
	private static final String DEFAULT_TEXTURE = "mtr:textures/block/white.png";

	private static final ResourceProvider RESOURCE_PROVIDER = new ResourceProvider() {
		@Override
		public String get(Identifier identifier) {
			return ResourceManagerHelper.readResource(identifier);
		}

		@Override
		public byte[] getBytes(Identifier identifier) {
			final byte[][] holder = new byte[][]{new byte[0]};
			ResourceManagerHelper.readResource(identifier, inputStream -> holder[0] = readAllBytesQuietly(inputStream));
			return holder[0];
		}
	};

	private static volatile List<CustomSignalModel> loadedModels = Collections.emptyList();
	private static volatile Map<String, CustomSignalModel> modelsById = Collections.emptyMap();

	private EmtraSignalModelRegistry() {
	}

	public static List<CustomSignalModel> getModels() {
		return loadedModels;
	}

	@Nullable
	public static CustomSignalModel getModel(@Nullable String modelId) {
		final String normalized = SignalModelIds.normalize(modelId);
		return normalized.isEmpty() ? null : modelsById.get(normalized);
	}

	/** Reloads all community signal models from active resource packs (called from {@code CustomResourceLoader.reload}). */
	public static void reload() {
		final Map<String, CustomSignalModel> discovered = new LinkedHashMap<>();
		final Set<String> referencedModelPaths = new HashSet<>();
		final List<Identifier> looseModelFiles = new ArrayList<>();
		final Set<String> existingPngPaths = new HashSet<>();

		// 1. Standard stacked manifests in emtra: and mtr: namespaces
		ResourceManagerHelper.readAllResources(
				new Identifier(EmtraMod.MOD_ID, "emtra_signal_models.json"),
				stream -> parseManifestStream("emtra:emtra_signal_models.json", stream, discovered, referencedModelPaths)
		);
		ResourceManagerHelper.readAllResources(
				new Identifier("mtr", "emtra_signal_models.json"),
				stream -> parseManifestStream("mtr:emtra_signal_models.json", stream, discovered, referencedModelPaths)
		);

		// 2. Scan assets/<any_namespace>/emtra_signal_models/* across ALL loaded resource packs!
		ResourceManagerHelper.readDirectory("emtra_signal_models", (id, stream) -> {
			final String full = id.getNamespace() + ":" + id.getPath();
			final String lower = id.getPath().toLowerCase(Locale.ROOT);
			if (lower.endsWith(".json")) {
				parseManifestStream(full, stream, discovered, referencedModelPaths);
			} else if (isSupportedModelPath(lower)) {
				looseModelFiles.add(id);
			} else if (lower.endsWith(".png")) {
				existingPngPaths.add(full.toLowerCase(Locale.ROOT));
			}
		});

		// 3. Zero-config auto-discovery for loose .bbmodel / .obj / .mqo files not already referenced by a JSON manifest
		for (final Identifier modelId : looseModelFiles) {
			final String fullModel = modelId.getNamespace() + ":" + modelId.getPath();
			if (referencedModelPaths.contains(fullModel.toLowerCase(Locale.ROOT))) {
				continue;
			}
			final String path = modelId.getPath();
			final int dot = path.lastIndexOf('.');
			final String withoutExt = dot > 0 ? path.substring(0, dot) : path;
			final String relName = withoutExt.startsWith("emtra_signal_models/")
					? withoutExt.substring("emtra_signal_models/".length())
					: withoutExt;
			final String entryId = SignalModelIds.normalize(modelId.getNamespace() + ":" + relName);
			if (entryId.isEmpty() || discovered.containsKey(entryId)) {
				continue;
			}
			final String candidatePng = modelId.getNamespace() + ":" + withoutExt + ".png";
			final String textureRes = existingPngPaths.contains(candidatePng.toLowerCase(Locale.ROOT))
					? candidatePng
					: DEFAULT_TEXTURE;
			final String displayName = prettifyName(relName);
			discovered.put(entryId, new CustomSignalModel(
					entryId, displayName, "", 0xFF3CB8FF,
					fullModel, textureRes,
					null, null, null, null,
					null, null, null, null,
					0.0D, 0.0D, 0.0D,
					0.0F, 0.0F, 0.0F,
					1.0F, 1.0F, 1.0F,
					false
			));
		}

		final List<CustomSignalModel> sorted = new ArrayList<>(discovered.values());
		sorted.sort(Comparator.comparing(m -> m.name.toLowerCase(Locale.ROOT)));

		loadedModels = Collections.unmodifiableList(sorted);
		modelsById = Collections.unmodifiableMap(discovered);
		EmtraMod.LOGGER.info("Loaded {} community EMTRA track signal model(s) from resource packs.", sorted.size());
	}

	private static boolean isSupportedModelPath(String lowerPath) {
		return lowerPath.endsWith(".bbmodel")
				|| lowerPath.endsWith(".obj")
				|| lowerPath.endsWith(".mqo")
				|| lowerPath.endsWith(".mqoz");
	}

	private static void parseManifestStream(
			String sourceLabel,
			InputStream stream,
			Map<String, CustomSignalModel> discovered,
			Set<String> referencedModelPaths
	) {
		try {
			final String raw = new String(readAllBytesQuietly(stream), StandardCharsets.UTF_8);
			if (raw.trim().isEmpty()) {
				return;
			}
			final JsonElement parsed = JsonParser.parseString(raw);
			if (parsed.isJsonArray()) {
				parseModelArray(parsed.getAsJsonArray(), sourceLabel, discovered, referencedModelPaths);
			} else if (parsed.isJsonObject()) {
				final JsonObject obj = parsed.getAsJsonObject();
				if (obj.has("models") && obj.get("models").isJsonArray()) {
					parseModelArray(obj.getAsJsonArray("models"), sourceLabel, discovered, referencedModelPaths);
				} else if (obj.has("signal_models") && obj.get("signal_models").isJsonArray()) {
					parseModelArray(obj.getAsJsonArray("signal_models"), sourceLabel, discovered, referencedModelPaths);
				} else if (obj.has("id")) {
					parseModelObject(obj, sourceLabel, discovered, referencedModelPaths);
				}
			}
		} catch (Exception exception) {
			EmtraMod.LOGGER.warn("Could not parse EMTRA signal model manifest {}: {}", sourceLabel, exception.getMessage());
		}
	}

	private static void parseModelArray(
			JsonArray array,
			String sourceLabel,
			Map<String, CustomSignalModel> discovered,
			Set<String> referencedModelPaths
	) {
		for (final JsonElement elem : array) {
			if (elem.isJsonObject()) {
				parseModelObject(elem.getAsJsonObject(), sourceLabel, discovered, referencedModelPaths);
			}
		}
	}

	private static void parseModelObject(
			JsonObject obj,
			String sourceLabel,
			Map<String, CustomSignalModel> discovered,
			Set<String> referencedModelPaths
	) {
		final String id = SignalModelIds.normalize(getString(obj, "id", ""));
		if (id.isEmpty()) {
			return;
		}
		final String defaultModel = getString(obj, "modelResource", getString(obj, "model", ""));
		final String modelGreen = getNullableString(obj, "modelGreen");
		final String modelYellow = getNullableString(obj, "modelYellow");
		final String modelRed = getNullableString(obj, "modelRed");
		final String modelInvalid = getNullableString(obj, "modelInvalid");
		if (defaultModel.isEmpty() && modelGreen == null && modelYellow == null && modelRed == null && modelInvalid == null) {
			EmtraMod.LOGGER.warn("Skipping EMTRA signal model '{}' in {} (no modelResource specified)", id, sourceLabel);
			return;
		}

		final String defaultTex = getString(obj, "textureResource", getString(obj, "texture", DEFAULT_TEXTURE));
		final String texGreen = getNullableString(obj, "textureGreen");
		final String texYellow = getNullableString(obj, "textureYellow");
		final String texRed = getNullableString(obj, "textureRed");
		final String texInvalid = getNullableString(obj, "textureInvalid");

		final String name = getString(obj, "name", prettifyName(id));
		final String description = getString(obj, "description", "");
		final int color = parseColor(obj);

		final double ox = getDouble(obj, "offsetX", 0.0D);
		final double oy = getDouble(obj, "offsetY", 0.0D);
		final double oz = getDouble(obj, "offsetZ", 0.0D);
		final float rx = (float) getDouble(obj, "rotateX", 0.0D);
		final float ry = (float) getDouble(obj, "rotateY", 0.0D);
		final float rz = (float) getDouble(obj, "rotateZ", 0.0D);
		final float uniformScale = (float) getDouble(obj, "scale", 1.0D);
		final float sx = (float) getDouble(obj, "scaleX", uniformScale);
		final float sy = (float) getDouble(obj, "scaleY", uniformScale);
		final float sz = (float) getDouble(obj, "scaleZ", uniformScale);
		final boolean flipTextureV = obj.has("flipTextureV") && obj.get("flipTextureV").getAsBoolean();

		trackReferenced(defaultModel, referencedModelPaths);
		trackReferenced(modelGreen, referencedModelPaths);
		trackReferenced(modelYellow, referencedModelPaths);
		trackReferenced(modelRed, referencedModelPaths);
		trackReferenced(modelInvalid, referencedModelPaths);

		discovered.put(id, new CustomSignalModel(
				id, name, description, color,
				defaultModel, defaultTex,
				modelGreen, modelYellow, modelRed, modelInvalid,
				texGreen, texYellow, texRed, texInvalid,
				ox, oy, oz, rx, ry, rz, sx, sy, sz, flipTextureV
		));
	}

	private static void trackReferenced(@Nullable String res, Set<String> out) {
		if (res != null && !res.trim().isEmpty()) {
			out.add(res.trim().toLowerCase(Locale.ROOT));
		}
	}

	private static int parseColor(JsonObject obj) {
		if (!obj.has("color")) {
			return 0xFF3CB8FF;
		}
		try {
			final JsonElement elem = obj.get("color");
			if (elem.isJsonPrimitive() && elem.getAsJsonPrimitive().isNumber()) {
				return 0xFF000000 | (elem.getAsInt() & 0xFFFFFF);
			}
			final String raw = elem.getAsString().trim();
			return 0xFF000000 | (CustomResourceTools.colorStringToInt(raw) & 0xFFFFFF);
		} catch (Exception ignored) {
			return 0xFF3CB8FF;
		}
	}

	private static String getString(JsonObject obj, String key, String fallback) {
		if (obj.has(key) && obj.get(key).isJsonPrimitive()) {
			final String s = obj.get(key).getAsString();
			return s == null ? fallback : s.trim();
		}
		return fallback;
	}

	@Nullable
	private static String getNullableString(JsonObject obj, String key) {
		if (obj.has(key) && obj.get(key).isJsonPrimitive()) {
			final String s = obj.get(key).getAsString();
			if (s != null && !s.trim().isEmpty()) {
				return s.trim();
			}
		}
		return null;
	}

	private static double getDouble(JsonObject obj, String key, double fallback) {
		try {
			return obj.has(key) ? obj.get(key).getAsDouble() : fallback;
		} catch (Exception ignored) {
			return fallback;
		}
	}

	private static String prettifyName(String raw) {
		String base = raw;
		final int colon = base.lastIndexOf(':');
		if (colon >= 0) {
			base = base.substring(colon + 1);
		}
		final int slash = base.lastIndexOf('/');
		if (slash >= 0) {
			base = base.substring(slash + 1);
		}
		final String[] parts = base.split("[_\\-]+");
		final StringBuilder sb = new StringBuilder();
		for (final String p : parts) {
			if (p.isEmpty()) {
				continue;
			}
			if (sb.length() > 0) {
				sb.append(' ');
			}
			sb.append(Character.toUpperCase(p.charAt(0))).append(p.substring(1));
		}
		return sb.length() > 0 ? sb.toString() : raw;
	}

	private static byte[] readAllBytesQuietly(InputStream in) {
		try {
			final ByteArrayOutputStream out = new ByteArrayOutputStream();
			final byte[] buf = new byte[4096];
			int n;
			while ((n = in.read(buf)) >= 0) {
				if (n > 0) {
					out.write(buf, 0, n);
				}
			}
			return out.toByteArray();
		} catch (Exception ignored) {
			return new byte[0];
		}
	}

	/**
	 * One community-supplied track signal model (supporting {@code .bbmodel}, {@code .obj}, and {@code .mqo}/{@code .mqoz}),
	 * with optional per-{@link SignalState} mesh & texture variants.
	 */
	public static final class CustomSignalModel {

		public final String id;
		public final String name;
		public final String description;
		public final int accentColor;

		public final double offsetX, offsetY, offsetZ;
		public final float rotateX, rotateY, rotateZ;
		public final float scaleX, scaleY, scaleZ;

		private final ModelSlot slotDefault;
		private final ModelSlot slotGreen;
		private final ModelSlot slotYellow;
		private final ModelSlot slotRed;
		private final ModelSlot slotInvalid;

		CustomSignalModel(
				String id, String name, String description, int accentColor,
				String defaultModel, String defaultTexture,
				@Nullable String modelGreen, @Nullable String modelYellow, @Nullable String modelRed, @Nullable String modelInvalid,
				@Nullable String texGreen, @Nullable String texYellow, @Nullable String texRed, @Nullable String texInvalid,
				double offsetX, double offsetY, double offsetZ,
				float rotateX, float rotateY, float rotateZ,
				float scaleX, float scaleY, float scaleZ,
				boolean flipTextureV
		) {
			this.id = id;
			this.name = name;
			this.description = description;
			this.accentColor = accentColor;
			this.offsetX = offsetX;
			this.offsetY = offsetY;
			this.offsetZ = offsetZ;
			this.rotateX = rotateX;
			this.rotateY = rotateY;
			this.rotateZ = rotateZ;
			this.scaleX = scaleX;
			this.scaleY = scaleY;
			this.scaleZ = scaleZ;

			this.slotDefault = !defaultModel.isEmpty() ? new ModelSlot(defaultModel, defaultTexture, flipTextureV) : null;
			this.slotGreen = createStateSlot(modelGreen, texGreen, defaultModel, defaultTexture, flipTextureV, slotDefault);
			this.slotYellow = createStateSlot(modelYellow, texYellow, defaultModel, defaultTexture, flipTextureV, slotDefault);
			this.slotRed = createStateSlot(modelRed, texRed, defaultModel, defaultTexture, flipTextureV, slotDefault);
			this.slotInvalid = createStateSlot(modelInvalid, texInvalid, defaultModel, defaultTexture, flipTextureV, slotDefault);
		}

		@Nullable
		private static ModelSlot createStateSlot(
				@Nullable String stateModel,
				@Nullable String stateTex,
				String defaultModel,
				String defaultTex,
				boolean flipTextureV,
				@Nullable ModelSlot fallback
		) {
			if (stateModel == null && stateTex == null) {
				return fallback;
			}
			final String resolvedModel = stateModel != null ? stateModel : defaultModel;
			if (resolvedModel.isEmpty()) {
				return fallback;
			}
			final String resolvedTex = stateTex != null ? stateTex : defaultTex;
			return new ModelSlot(resolvedModel, resolvedTex, flipTextureV);
		}

		public void render(StoredMatrixTransformations railAlignedTransform, SignalState state, int worldLight) {
			final ModelSlot slot;
			switch (state) {
				case GREEN:
					slot = slotGreen;
					break;
				case YELLOW:
					slot = slotYellow;
					break;
				case RED:
					slot = slotRed;
					break;
				case INVALID:
				default:
					slot = slotInvalid;
					break;
			}
			final ModelSlot active = slot != null ? slot : slotDefault;
			if (active == null) {
				return;
			}
			final StoredMatrixTransformations finalTransform = railAlignedTransform.copy();
			if (offsetX != 0.0D || offsetY != 0.0D || offsetZ != 0.0D
					|| rotateX != 0.0F || rotateY != 0.0F || rotateZ != 0.0F
					|| scaleX != 1.0F || scaleY != 1.0F || scaleZ != 1.0F) {
				finalTransform.add(gh -> {
					if (offsetX != 0.0D || offsetY != 0.0D || offsetZ != 0.0D) {
						gh.translate(offsetX, offsetY, offsetZ);
					}
					if (rotateY != 0.0F) {
						gh.rotateYDegrees(rotateY);
					}
					if (rotateX != 0.0F) {
						gh.rotateXDegrees(rotateX);
					}
					if (rotateZ != 0.0F) {
						gh.rotateZDegrees(rotateZ);
					}
					if (scaleX != 1.0F || scaleY != 1.0F || scaleZ != 1.0F) {
						gh.scale(scaleX, scaleY, scaleZ);
					}
				});
			}
			active.render(finalTransform, worldLight);
		}
	}

	/** Lazily loads and caches a single {@code .bbmodel} / {@code .obj} / {@code .mqo} via MTR's {@link StoredModelResourceBase}. */
	private static final class ModelSlot implements StoredModelResourceBase {

		private final CachedResource<ObjectObjectImmutablePair<OptimizedModelWrapper, DynamicVehicleModel>> cached;

		ModelSlot(String modelResource, String textureResource, boolean flipTextureV) {
			this.cached = new CachedResource<>(
					() -> load(modelResource, textureResource, flipTextureV, 0.0D, RESOURCE_PROVIDER),
					MODEL_CACHE_LIFESPAN_MS
			);
		}

		@Override
		@Nullable
		public OptimizedModelWrapper getOptimizedModel() {
			final ObjectObjectImmutablePair<OptimizedModelWrapper, DynamicVehicleModel> pair = cached.getData(false);
			return pair == null ? null : pair.left();
		}

		@Override
		@Nullable
		public DynamicVehicleModel getDynamicVehicleModel() {
			final ObjectObjectImmutablePair<OptimizedModelWrapper, DynamicVehicleModel> pair = cached.getData(false);
			return pair == null ? null : pair.right();
		}

		@Override
		public void preload() {
			cached.getData(true);
		}
	}
}
