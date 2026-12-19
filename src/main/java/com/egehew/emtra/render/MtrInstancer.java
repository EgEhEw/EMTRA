package com.egehew.emtra.render;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import org.lwjgl.opengl.GL33;
import org.lwjgl.system.MemoryUtil;
import org.mtr.mapping.render.batch.MaterialProperties;
import org.mtr.mapping.render.object.VertexArray;
import org.mtr.mapping.render.tool.GlStateTracker;
import org.mtr.mapping.render.tool.Utilities;
import org.mtr.mapping.render.vertex.VertexAttributeSource;
import org.mtr.mapping.render.vertex.VertexAttributeState;
import org.mtr.mapping.render.vertex.VertexAttributeType;


import com.egehew.emtra.render.mixin.RenderCallAccessor;

/**
 * MTR's OptimizedRenderer draws every model instance separately:
 *   vao.bind(); state.apply() (matrix as 4x glVertexAttrib4f + color + light); material.apply(); glDrawElements.
 * For instances that share a vertex array, the constant (GLOBAL) attributes are written to an
 * instance buffer with divisor 1 and drawn with a single glDrawElementsInstanced call.
 * The encoding matches VertexAttributeState.apply(): color (c>>>24..c)/255 as vec4, light/overlay as
 * ivec2((short)(v>>>16), (short)v), matrix columns in four consecutive locations.
 * Render thread only.
 */
public final class MtrInstancer {
	private static final int RING_SIZE = 4;
	private static final List<BufferSlot>[] RINGS = createRings();
	private static final int[] RING_POS = new int[RING_SIZE];
	private static int ringIndex;
	private static boolean frameHook;
	private static int fallbackVbo;

	/** Single-call buckets store RenderCallAccessor directly; promoted to a pooled ArrayList on the 2nd call. */
	private static final IdentityHashMap<VertexArray, Object> GROUPS = new IdentityHashMap<>(32);
	private static final ArrayList<VertexArray> ORDER = new ArrayList<>(32);
	private static final ArrayList<Layout> LAYOUTS = new ArrayList<>(32);
	private static final ArrayList<ArrayList<RenderCallAccessor>> LIST_POOL = new ArrayList<>(32);
	private static final ArrayList<Layout> LAYOUT_POOL = new ArrayList<>(32);
	private static final int INDIVIDUAL_REMOVE_LIMIT = 64;

	private static ByteBuffer buf;
	private static boolean broken;
	private static long statCalls, statDraws, lastLog = System.nanoTime();

	@SuppressWarnings("unchecked")
	private static List<BufferSlot>[] createRings() {
		List<BufferSlot>[] rings = new List[RING_SIZE];
		for (int i = 0; i < RING_SIZE; i++) {
			rings[i] = new ArrayList<>(16);
		}
		return rings;
	}

	/** Called at the start of MainRenderer.render so each pass gets a fresh VBO ring slice. */
	public static void beginFrame() {
		frameHook = true;
		ringIndex = (ringIndex + 1) & (RING_SIZE - 1);
		RING_POS[ringIndex] = 0;
	}

	/** @return true if the whole list was drawn; false to let the original loop run. */
	public static boolean drawAll(List<?> calls) {
		if (!EmtraClientConfig.RENDER_INSTANCING || broken || calls == null || calls.size() < 2) return false;
		try {
			if (!Utilities.canUseCustomShader() || GlStateTracker.isGl4ES() || !GlStateTracker.supportVertexAttributeDivisor()) return false;
			Object first = calls.get(0);
			if (!(first instanceof RenderCallAccessor)) return false;
			MaterialProperties mp0 = ((RenderCallAccessor) first).emtra$vertexArray().materialProperties;
			if (mp0 == null || mp0.translucent) return false; // draw order matters for translucent batches
			// GROUPS, ORDER, LAYOUTS are always cleaned by recycle() after every call.
			for (int i = 0, n = calls.size(); i < n; i++) {
				RenderCallAccessor c = (RenderCallAccessor) calls.get(i);
				VertexArray va = c.emtra$vertexArray();
				Object existing = GROUPS.get(va);
				if (existing == null) {
					GROUPS.put(va, c);
					ORDER.add(va);
				} else if (existing instanceof RenderCallAccessor firstCall) {
					ArrayList<RenderCallAccessor> g = borrowList();
					g.add(firstCall);
					g.add(c);
					GROUPS.put(va, g);
				} else {
					@SuppressWarnings("unchecked")
					ArrayList<RenderCallAccessor> g = (ArrayList<RenderCallAccessor>) existing;
					g.add(c);
				}
			}
			// Pass 1: write the per-instance data of every instanceable group into one buffer.
			ByteBuffer b = ensure(0);
			for (int i = 0, n = ORDER.size(); i < n; i++) {
				VertexArray va = ORDER.get(i);
				Object entry = GROUPS.get(va);
				if (entry instanceof RenderCallAccessor) {
					LAYOUTS.add(null);
					continue;
				}
				@SuppressWarnings("unchecked")
				ArrayList<RenderCallAccessor> g = (ArrayList<RenderCallAccessor>) entry;
				Layout layout = layout(va, g);
				if (layout != null) {
					b = grow(b, layout.stride * g.size());
					layout.offset = b.position();
					write(b, layout, g);
				}
				LAYOUTS.add(layout);
			}
			// Pass 2: one upload into a ring slot (or fallback VBO), then draw in the original order.
			int activeVbo = 0;
			if (b.position() > 0) {
				b.flip();
				activeVbo = uploadBuffer(b);
			}
			for (int i = 0, n = ORDER.size(); i < n; i++) {
				VertexArray va = ORDER.get(i);
				Object entry = GROUPS.get(va);
				if (entry instanceof RenderCallAccessor single) {
					single.emtra$draw();
					statDraws++;
					statCalls++;
					continue;
				}
				@SuppressWarnings("unchecked")
				ArrayList<RenderCallAccessor> g = (ArrayList<RenderCallAccessor>) entry;
				Layout layout = LAYOUTS.get(i);
				if (layout == null) {
					for (int j = 0, gn = g.size(); j < gn; j++) g.get(j).emtra$draw();
					statDraws += g.size();
				} else {
					draw(va, layout, g.size(), activeVbo);
					statDraws++;
				}
				statCalls += g.size();
			}
			recycle();
			log();
			return true;
		} catch (Throwable t) {
			recycle();
			broken = true; // never retry, fall back to MTR's own path
			System.err.println("[EMTRA] Instanced rendering disabled after an error: " + t);
			t.printStackTrace();
			return false;
		}
	}

	private static int uploadBuffer(ByteBuffer b) {
		int bytes = b.remaining();
		if (!frameHook) {
			if (fallbackVbo == 0) fallbackVbo = GL33.glGenBuffers();
			GL33.glBindBuffer(GL33.GL_ARRAY_BUFFER, fallbackVbo);
			GL33.glBufferData(GL33.GL_ARRAY_BUFFER, b, GL33.GL_STREAM_DRAW);
			GL33.glBindBuffer(GL33.GL_ARRAY_BUFFER, 0);
			return fallbackVbo;
		}
		List<BufferSlot> ring = RINGS[ringIndex];
		int pos = RING_POS[ringIndex]++;
		BufferSlot slot;
		if (pos < ring.size()) {
			slot = ring.get(pos);
		} else {
			slot = new BufferSlot();
			ring.add(slot);
		}
		if (slot.vbo == 0) slot.vbo = GL33.glGenBuffers();
		GL33.glBindBuffer(GL33.GL_ARRAY_BUFFER, slot.vbo);
		if (slot.capacity < bytes) {
			slot.capacity = Math.max(bytes, 1 << 16) * 3 / 2;
			GL33.glBufferData(GL33.GL_ARRAY_BUFFER, slot.capacity, GL33.GL_STREAM_DRAW);
		}
		GL33.glBufferSubData(GL33.GL_ARRAY_BUFFER, 0L, b);
		GL33.glBindBuffer(GL33.GL_ARRAY_BUFFER, 0);
		return slot.vbo;
	}

	private static ArrayList<RenderCallAccessor> borrowList() {
		int n = LIST_POOL.size();
		return n > 0 ? LIST_POOL.remove(n - 1) : new ArrayList<>(16);
	}

	private static Layout borrowLayout(VertexAttributeState material, boolean col, boolean lit, boolean ovl) {
		int n = LAYOUT_POOL.size();
		Layout l = n > 0 ? LAYOUT_POOL.remove(n - 1) : new Layout();
		l.init(material, col, lit, ovl);
		return l;
	}

	private static void recycle() {
		final int orderSize = ORDER.size();
		final boolean removeIndividually = orderSize < INDIVIDUAL_REMOVE_LIMIT;
		for (int i = 0; i < orderSize; i++) {
			final VertexArray va = ORDER.get(i);
			final Object entry = removeIndividually ? GROUPS.remove(va) : GROUPS.get(va);
			if (entry instanceof ArrayList<?> list) {
				@SuppressWarnings("unchecked")
				ArrayList<RenderCallAccessor> g = (ArrayList<RenderCallAccessor>) list;
				g.clear();
				if (LIST_POOL.size() < 256) LIST_POOL.add(g);
			}
		}
		if (!removeIndividually) {
			GROUPS.clear();
		}
		for (int i = 0, n = LAYOUTS.size(); i < n; i++) {
			Layout l = LAYOUTS.get(i);
			if (l != null) {
				l.material = null;
				if (LAYOUT_POOL.size() < 256) LAYOUT_POOL.add(l);
			}
		}
		ORDER.clear();
		LAYOUTS.clear();
	}

	private static final class BufferSlot {
		int vbo;
		int capacity;
	}

	/** Attribute layout of one instanceable group, or null from layout() if MTR's own path must draw it. */
	private static final class Layout {
		VertexAttributeState material;
		boolean col, lit, ovl;
		int stride;
		int offset;

		void init(VertexAttributeState material, boolean col, boolean lit, boolean ovl) {
			this.material = material;
			this.col = col;
			this.lit = lit;
			this.ovl = ovl;
			this.stride = 64 + (col ? 16 : 0) + (lit ? 8 : 0) + (ovl ? 8 : 0);
			this.offset = 0;
		}
	}

	private static Layout layout(VertexArray va, List<RenderCallAccessor> g) {
		MaterialProperties mp = va.materialProperties;
		VertexAttributeState ms = mp == null ? null : mp.vertexAttributeState;
		VertexAttributeState s0 = g.get(0).emtra$state();
		if (s0 == null || s0.position != null || s0.normal != null || s0.textureU != null || s0.textureV != null) return null;
		boolean mat = s0.matrix4f != null && (ms == null || ms.matrix4f == null);
		boolean col = s0.color != null && (ms == null || ms.color == null);
		boolean lit = s0.lightmapUV != null && (ms == null || ms.lightmapUV == null);
		boolean ovl = s0.overlayUV != null && (ms == null || ms.overlayUV == null);
		if (!mat) return null;
		Map<VertexAttributeType, VertexAttributeSource> src = va.mapping.sources;
		if (!global(src, VertexAttributeType.MATRIX_MODEL) || (col && !global(src, VertexAttributeType.COLOR))
				|| (lit && !global(src, VertexAttributeType.UV_LIGHTMAP)) || (ovl && !global(src, VertexAttributeType.UV_OVERLAY))) {
			return null;
		}
		int n = g.size();
		for (int i = 1; i < n; i++) { // all states must use the same attribute layout
			VertexAttributeState s = g.get(i).emtra$state();
			if (s == null || s.position != null || s.normal != null || s.textureU != null || s.textureV != null
					|| (s.matrix4f != null) != (s0.matrix4f != null) || (s.color != null) != (s0.color != null)
					|| (s.lightmapUV != null) != (s0.lightmapUV != null) || (s.overlayUV != null) != (s0.overlayUV != null)) {
				return null;
			}
		}
		return borrowLayout(ms, col, lit, ovl);
	}

	private static void write(ByteBuffer b, Layout layout, List<RenderCallAccessor> g) {
		for (int i = 0, n = g.size(); i < n; i++) {
			VertexAttributeState s = g.get(i).emtra$state();
			// Same column-major order as Utilities.store (m00, m01, ... m33), written straight into the direct buffer.
			int pos = b.position();
			s.matrix4f.data.get(pos, b);
			b.position(pos + 64);
			if (layout.col) {
				int c = s.color;
				b.putFloat(((c >>> 24) & 255) / 255f).putFloat(((c >>> 16) & 255) / 255f)
						.putFloat(((c >>> 8) & 255) / 255f).putFloat((c & 255) / 255f);
			}
			if (layout.lit) {
				int v = s.lightmapUV;
				b.putInt((short) (v >>> 16)).putInt((short) v);
			}
			if (layout.ovl) {
				int v = s.overlayUV;
				b.putInt((short) (v >>> 16)).putInt((short) v);
			}
		}
	}

	private static void draw(VertexArray va, Layout layout, int n, int activeVbo) {
		final int stride = layout.stride;
		long off = layout.offset;
		va.bind();
		GL33.glBindBuffer(GL33.GL_ARRAY_BUFFER, activeVbo);
		int mloc = VertexAttributeType.MATRIX_MODEL.location;
		for (int k = 0; k < 4; k++) {
			GL33.glEnableVertexAttribArray(mloc + k);
			GL33.glVertexAttribPointer(mloc + k, 4, GL33.GL_FLOAT, false, stride, off + 16L * k);
			GL33.glVertexAttribDivisor(mloc + k, 1);
		}
		off += 64;
		int cloc = VertexAttributeType.COLOR.location, lloc = VertexAttributeType.UV_LIGHTMAP.location,
				oloc = VertexAttributeType.UV_OVERLAY.location;
		if (layout.col) {
			GL33.glEnableVertexAttribArray(cloc);
			GL33.glVertexAttribPointer(cloc, 4, GL33.GL_FLOAT, false, stride, off);
			GL33.glVertexAttribDivisor(cloc, 1);
			off += 16;
		}
		if (layout.lit) {
			GL33.glEnableVertexAttribArray(lloc);
			GL33.glVertexAttribIPointer(lloc, 2, GL33.GL_INT, stride, off);
			GL33.glVertexAttribDivisor(lloc, 1);
			off += 8;
		}
		if (layout.ovl) {
			GL33.glEnableVertexAttribArray(oloc);
			GL33.glVertexAttribIPointer(oloc, 2, GL33.GL_INT, stride, off);
			GL33.glVertexAttribDivisor(oloc, 1);
		}
		if (layout.material != null) layout.material.apply(); // material constants (attributes that are not instanced)
		GL33.glDrawElementsInstanced(GL33.GL_TRIANGLES, va.indexBuffer.getVertexCount(), va.indexBuffer.indexType, 0L, n);
		// restore VAO state: these locations are normally constant (GLOBAL)
		for (int k = 0; k < 4; k++) {
			GL33.glVertexAttribDivisor(mloc + k, 0);
			GL33.glDisableVertexAttribArray(mloc + k);
		}
		if (layout.col) { GL33.glVertexAttribDivisor(cloc, 0); GL33.glDisableVertexAttribArray(cloc); }
		if (layout.lit) { GL33.glVertexAttribDivisor(lloc, 0); GL33.glDisableVertexAttribArray(lloc); }
		if (layout.ovl) { GL33.glVertexAttribDivisor(oloc, 0); GL33.glDisableVertexAttribArray(oloc); }
		GL33.glBindBuffer(GL33.GL_ARRAY_BUFFER, 0);
	}

	private static boolean global(Map<VertexAttributeType, VertexAttributeSource> src, VertexAttributeType t) {
		VertexAttributeSource s = src == null ? null : src.get(t);
		return s == VertexAttributeSource.GLOBAL;
	}

	/** Makes room for more bytes after the current position, keeping what was written. */
	private static ByteBuffer grow(ByteBuffer b, int more) {
		if (b.remaining() >= more) return b;
		ByteBuffer bigger = MemoryUtil.memAlloc(Math.max(b.capacity() * 2, b.position() + more) * 3 / 2);
		b.flip();
		bigger.put(b);
		MemoryUtil.memFree(b);
		buf = bigger;
		return bigger;
	}

	private static ByteBuffer ensure(int bytes) {
		if (buf == null || buf.capacity() < bytes) {
			if (buf != null) MemoryUtil.memFree(buf);
			buf = MemoryUtil.memAlloc(Math.max(bytes, 1 << 16) * 3 / 2);
		}
		buf.clear();
		return buf;
	}

	private static void log() {
		long now = System.nanoTime();
		if (!EmtraClientConfig.RENDER_STATS || now - lastLog < 10_000_000_000L) return;
		lastLog = now;
		System.out.println("[EMTRA] Instanced rendering (10 s): model calls=" + statCalls + ", draw calls=" + statDraws);
		statCalls = statDraws = 0;
	}

	private MtrInstancer() {}
}
