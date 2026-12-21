package com.egehew.emtra.render;

import org.joml.Matrix4f;
import org.mtr.core.data.Rail;
import org.mtr.core.data.RailMath;
import org.mtr.mapping.holder.Direction;
import org.mtr.mapping.holder.Identifier;
import org.mtr.mapping.holder.Vector3d;
import org.mtr.mapping.mapper.GraphicsHolder;
import org.mtr.mapping.mapper.OptimizedModel;
import org.mtr.mapping.mapper.OptimizedRenderer;
import org.mtr.mapping.render.batch.MaterialProperties;
import org.mtr.mapping.render.model.Face;
import org.mtr.mapping.render.model.RawMesh;
import org.mtr.mapping.render.model.RawModel;
import org.mtr.mapping.render.tool.GlStateTracker;
import org.mtr.mod.render.MainRenderer;
import org.mtr.mod.render.QueuedRenderLayer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * Render-thread only. Run the original segment callbacks, including optional roll
 * transformations, and capture the final vertices just before BufferBuilder.
 * A changed span uses the original path immediately. The GPU model never owns
 * colour or light, so flashing and lighting updates do not require an upload.
 */
public final class RailQuadCache {
	private enum Kind { TRACK, ARROW, SOLID, DASHED }
	private record Key(RailMath curve, Identifier texture, Kind kind, double start, double end) {}
	private static final Map<Key, Batch> CACHE = new HashMap<>();
	private static final int MAX_BATCHES = 512;
	private static long frame;
	private static boolean enabled, broken;
	private static Rail section;
	private static boolean arrows;
	private static Batch scheduling, executing;
	private static int uploads;
	private static final Matrix4f SAVED = new Matrix4f();

	private RailQuadCache() {}

	public static void beginFrame() {
		frame++;
		section = null;
		scheduling = executing = null;
		uploads = 0;
		enabled = !broken && EmtraClientConfig.RENDER_OPTIMIZATIONS && !RailRenderCache.isShadowPass()
				&& OptimizedRenderer.hasOptimizedRendering();
		if (!CACHE.isEmpty()) {
			final Iterator<Batch> it = CACHE.values().iterator();
			while (it.hasNext()) {
				final Batch batch = it.next();
				if (batch.invalid || frame - batch.lastSeen > 180 || broken || !EmtraClientConfig.RENDER_OPTIMIZATIONS) {
					try {
						batch.release();
					} catch (RuntimeException e) {
						enabled = false;
						broken = true;
						System.err.println("[EMTRA] Rail mesh cleanup failed: " + e);
					}
					it.remove();
				}
			}
		}
	}

	public static void beginSection(Rail rail, boolean oneWay) {
		section = enabled && !RailRenderCache.capturingAllSegments() ? rail : null;
		arrows = oneWay;
		scheduling = null;
	}

	public static void endSection() {
		section = null;
		scheduling = null;
	}

	/** Only called for the flat rail and one-way arrow segment lambdas. */
	public static boolean offer(Identifier texture, boolean priority, QueuedRenderLayer layer,
			BiConsumer<GraphicsHolder, Vector3d> consumer) {
		if (section == null || priority || layer != QueuedRenderLayer.EXTERIOR || texture == null) return false;
		if (scheduling == null) {
			scheduling = acquire(new Key(section.railMath, texture, arrows ? Kind.ARROW : Kind.TRACK, 0, 0), layer);
		}
		if (scheduling == null || !scheduling.key.texture.equals(texture)) return false;
		scheduling.calls.add(consumer);
		return true;
	}

	public static void ribbon(Rail rail, double start, double end, boolean dashed, Identifier texture,
			BiConsumer<GraphicsHolder, Vector3d> consumer) {
		final Batch batch = enabled ? acquire(new Key(rail.railMath, texture, dashed ? Kind.DASHED : Kind.SOLID, start, end), QueuedRenderLayer.LIGHT) : null;
		if (batch == null) MainRenderer.scheduleRender(texture, false, QueuedRenderLayer.LIGHT, consumer);
		else batch.calls.add(consumer);
	}

	private static Batch acquire(Key key, QueuedRenderLayer layer) {
		Batch batch = CACHE.get(key);
		if (batch == null) {
			if (CACHE.size() >= MAX_BATCHES) return null;
			batch = new Batch(key);
			CACHE.put(key, batch);
		}
		if (batch.lastSeen == frame) return null;
		batch.lastSeen = frame;
		batch.calls.clear();
		final Rail previous = section;
		section = null;
		try {
			MainRenderer.scheduleRender(key.texture, false, layer, batch);
		} finally {
			section = previous;
		}
		return batch;
	}

	public static boolean capture(GraphicsHolder graphics, float x1, float y1, float z1, float x2, float y2, float z2,
			float x3, float y3, float z3, float x4, float y4, float z4, float u1, float v1, float u2, float v2,
			Direction facing, int color, int light) {
		final Batch batch = executing;
		if (batch == null || batch.graphics != graphics) return false;
		if (facing != Direction.UP) batch.unsupported = true;
		batch.data.add(x1, y1, z1, x2, y2, z2, x3, y3, z3, x4, y4, z4, u1, v1, u2, v2, color, light);
		return batch.model != null;
	}

	private static final class Batch implements BiConsumer<GraphicsHolder, Vector3d> {
		final Key key;
		final RailQuadBuffer data = new RailQuadBuffer();
		final ArrayList<BiConsumer<GraphicsHolder, Vector3d>> calls = new ArrayList<>();
		GraphicsHolder graphics;
		OptimizedModel model;
		long lastSeen;
		double ox, oy, oz;
		boolean anchored, invalid, unsupported;

		Batch(Key key) { this.key = key; }

		private void original(GraphicsHolder gh, Vector3d offset) {
			for (int i = 0; i < calls.size(); i++) calls.get(i).accept(gh, offset);
		}

		@Override
		public void accept(GraphicsHolder gh, Vector3d offset) {
			try {
				if (broken || unsupported || !enabled || PoseAccess.pose(gh) == null) {
					original(gh, offset);
					return;
				}
				if (!anchored) {
					ox = Math.floor(offset.getXMapped());
					oy = Math.floor(offset.getYMapped());
					oz = Math.floor(offset.getZMapped());
					anchored = true;
				}
				data.begin(offset.getXMapped() - ox, offset.getYMapped() - oy, offset.getZMapped() - oz);
				graphics = gh;
				executing = this;
				try {
					original(gh, offset);
				} finally {
					executing = null;
					graphics = null;
				}
				final boolean stable = data.finish() && !unsupported;
				final boolean suppressed = model != null;
				try {
					if (stable) {
						if (suppressed) {
							queue(gh, offset);
							return;
						}
						// Capture frame already drew normally. First use is next frame.
						if (uploads == 0) {
							uploads++;
							upload();
						}
					}
				} catch (Throwable t) {
					broken = true;
					enabled = false;
					System.err.println("[EMTRA] Using original rail quad rendering: " + t);
				}
				if (suppressed) {
					invalid = true; // release next frame, after MTR flushed all queued draws
					original(gh, offset);
				}
			} finally {
				calls.clear();
			}
		}

		private void upload() throws ReflectiveOperationException {
			final OptimizedModel.ShaderType shader = (key.kind == Kind.SOLID || key.kind == Kind.DASHED) ? OptimizedModel.ShaderType.CUTOUT_BRIGHT : OptimizedModel.ShaderType.CUTOUT;
			final RawMesh mesh = new RawMesh(new MaterialProperties(shader, key.texture, null));
			final float[] q = data.values();
			for (int i = 0; i < data.size(); i += RailQuadBuffer.STRIDE) {
				final int b = mesh.vertices.size();
				for (int corner = 0; corner < 4; corner++) {
					final int p = i + 3 * corner;
					mesh.vertices.add(CatenaryCache.vertex(q[p], q[p+1], q[p+2],
							q[i + (corner == 0 || corner == 3 ? 12 : 14)], q[i + (corner < 2 ? 15 : 13)], 0, 1, 0));
				}
				mesh.faces.add(new Face(new int[]{b, b+1, b+2}));
				mesh.faces.add(new Face(new int[]{b, b+2, b+3}));
			}
			final RawModel raw = new RawModel();
			raw.append(mesh);
			final boolean protect = !CatenaryCache.GlStateTracker_isCaptured();
			if (protect) GlStateTracker.capture();
			try {
				final var parts = raw.upload(CatenaryCache.modelMapping());
				if (parts.isEmpty()) unsupported = true;
				else model = new OptimizedModel(parts);
			} finally {
				if (protect) GlStateTracker.restore();
			}
		}

		private void queue(GraphicsHolder gh, Vector3d offset) throws ReflectiveOperationException {
			final Matrix4f pose = PoseAccess.pose(gh);
			SAVED.set(pose);
			try {
				pose.translate((float) (ox - offset.getXMapped()), (float) (oy - offset.getYMapped()), (float) (oz - offset.getZMapped()));
				CatenaryCache.modelRenderer().queue(model, gh, data.modelRgba(), data.light());
			} finally {
				pose.set(SAVED);
			}
		}

		private void release() {
			if (model == null) return;
			final boolean protect = !CatenaryCache.GlStateTracker_isCaptured();
			if (protect) GlStateTracker.capture();
			try {
				model.close();
			} finally {
				if (protect) GlStateTracker.restore();
			}
		}
	}
}
