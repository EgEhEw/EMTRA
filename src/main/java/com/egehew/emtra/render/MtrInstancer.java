package com.egehew.emtra.render;

import com.egehew.emtra.render.mixin.RenderCallAccessor;
import com.egehew.emtra.render.mixin.VertexArrayAccessor;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.lwjgl.opengl.GL33;
import org.lwjgl.system.MemoryUtil;
import org.mtr.mapping.holder.Identifier;
import org.mtr.mapping.render.batch.MaterialProperties;
import org.mtr.mapping.render.object.IndexBuffer;
import org.mtr.mapping.render.object.VertexArray;
import org.mtr.mapping.render.tool.GlStateTracker;
import org.mtr.mapping.render.tool.Utilities;
import org.mtr.mapping.render.vertex.VertexAttributeMapping;
import org.mtr.mapping.render.vertex.VertexAttributeSource;
import org.mtr.mapping.render.vertex.VertexAttributeState;
import org.mtr.mapping.render.vertex.VertexAttributeType;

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

	// Keep first-seen order and look up each vertex array only once per call.
	private static final IdentityHashMap<IndexBuffer, Group> GROUPS = new IdentityHashMap<>(32);
	private static final ArrayList<Group> ORDER = new ArrayList<>(32);
	private static int usedGroups;

	private static final class Group {
		VertexArray array;
		RenderCallAccessor first;
		ArrayList<RenderCallAccessor> calls;
		Layout layout;
		int offset;

		void append(RenderCallAccessor next) {
			if (calls == null) calls = new ArrayList<>(8);
			if (calls.isEmpty()) calls.add(first);
			calls.add(next);
		}
	}

	private static final int COLOR = 1, LIGHT = 2, OVERLAY = 4;
	private static final Layout[] LAYOUTS = new Layout[8];
	private static final IdentityHashMap<VertexAttributeMapping, Integer> GLOBAL_MASK = new IdentityHashMap<>();
	static {
		for (int mask = 0; mask < LAYOUTS.length; mask++) LAYOUTS[mask] = new Layout(mask);
	}

	private static ByteBuffer buf;
	private static boolean broken;
	private static long statCalls, statDraws, statSingles, statUnsupported, statMixed, statMerged, statReused, lastLog;
	private static final Map<Identifier, long[]> FALLBACKS = new HashMap<>();
	private static boolean logging;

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
		final boolean stats = EmtraClientConfig.RENDER_STATS;
		if (logging != stats) {
			logging = stats;
			resetStats(System.nanoTime());
		}
		ringIndex = (ringIndex + 1) & (RING_SIZE - 1);
		RING_POS[ringIndex] = 0;
	}

	/** @return true if the whole list was drawn; false to let the original loop run. */
	public static boolean drawAll(List<?> calls) {
		if (!EmtraClientConfig.RENDER_OPTIMIZATIONS || broken || calls == null || calls.size() < 2) return false;
		try {
			if (!Utilities.canUseCustomShader() || GlStateTracker.isGl4ES() || !GlStateTracker.supportVertexAttributeDivisor()) return false;
			Object first = calls.get(0);
			if (!(first instanceof RenderCallAccessor)) return false;
			MaterialProperties mp0 = ((RenderCallAccessor) first).emtra$vertexArray().materialProperties;
			if (mp0 == null || mp0.translucent) return false; // draw order matters for translucent batches
			for (int i = 0, n = calls.size(); i < n; i++) {
				RenderCallAccessor c = (RenderCallAccessor) calls.get(i);
				VertexArray va = c.emtra$vertexArray();
				Group group = GROUPS.get(va.indexBuffer);
				if (group == null) {
					if (usedGroups == ORDER.size()) ORDER.add(new Group());
					group = ORDER.get(usedGroups++);
					group.array = va;
					group.first = c;
					GROUPS.put(va.indexBuffer, group);
				} else {
					if (va != group.array) {
						if (!sameGeometry(group.array, va)) {
							recycle();
							return false;
						}
						if (logging) statMerged++;
					}
					group.append(c);
				}
			}
			ByteBuffer b = null;
			for (int i = 0; i < usedGroups; i++) {
				Group group = ORDER.get(i);
				if (group.calls == null || group.calls.isEmpty()) continue;
				Layout layout = layout(group.array, group.first.emtra$state());
				if (layout != null) {
					if (b == null) b = ensure(0);
					b = grow(b, layout.stride * group.calls.size());
					group.offset = b.position();
					if (write(b, layout, group.calls)) group.layout = layout;
					else {
						if (logging) statMixed += group.calls.size();
						b.position(group.offset);
					}
				}
			}
			int activeVbo = 0;
			if (b != null && b.position() > 0) {
				b.flip();
				activeVbo = uploadBuffer(b);
			}
			Group lastSingle = null;
			for (int i = 0; i < usedGroups; i++) {
				Group group = ORDER.get(i);
				if (group.layout != null) {
					lastSingle = null;
					draw(group.array, group.layout, group.offset, group.calls.size(), activeVbo);
					statDraws++;
				} else if (group.calls == null || group.calls.isEmpty()) {
					// Multiple parts of one model can share all constants even when their meshes differ.
					if (lastSingle != null && lastSingle.array.mapping == group.array.mapping
							&& Objects.equals(lastSingle.array.materialProperties.vertexAttributeState, group.array.materialProperties.vertexAttributeState)
							&& Objects.equals(lastSingle.first.emtra$state(), group.first.emtra$state())) {
						group.array.bind();
						group.array.draw();
						if (logging) statReused++;
					} else {
						group.first.emtra$draw();
					}
					lastSingle = group;
					if (logging) fallback(group.array, 1, true);
					statDraws++;
				} else {
					lastSingle = null;
					if (logging) fallback(group.array, group.calls.size(), false);
					for (int j = 0, n = group.calls.size(); j < n; j++) group.calls.get(j).emtra$draw();
					statDraws += group.calls.size();
				}
			}
			statCalls += calls.size();
			recycle();
			if (logging) log();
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

	private static boolean sameGeometry(VertexArray a, VertexArray b) {
		if (a.indexBuffer != b.indexBuffer || a.mapping != b.mapping || !a.materialProperties.equals(b.materialProperties)) return false;
		if (!((Object) a instanceof VertexArrayAccessor first) || !((Object) b instanceof VertexArrayAccessor second)) return false;
		int id = first.emtra$vaoId();
		return id != 0 && id == second.emtra$vaoId();
	}

	private static void recycle() {
		for (int i = 0; i < usedGroups; i++) {
			Group group = ORDER.get(i);
			GROUPS.remove(group.array.indexBuffer);
			group.array = null;
			group.first = null;
			if (group.calls != null) group.calls.clear();
			group.layout = null;
		}
		usedGroups = 0;
	}

	private static final class BufferSlot {
		int vbo;
		int capacity;
	}

	/** Only the eight packed shapes are shared. Offsets and material overrides belong to the current group. */
	private static final class Layout {
		final boolean col, lit, ovl;
		final int stride;

		Layout(int mask) {
			col = (mask & COLOR) != 0;
			lit = (mask & LIGHT) != 0;
			ovl = (mask & OVERLAY) != 0;
			stride = 64 + Integer.bitCount(mask) * 4;
		}
	}

	private static int attributes(VertexAttributeState s) {
		return (s.color != null ? COLOR : 0) | (s.lightmapUV != null ? LIGHT : 0) | (s.overlayUV != null ? OVERLAY : 0);
	}

	private static Layout layout(VertexArray va, VertexAttributeState first) {
		if (first == null) return null;
		VertexAttributeState material = va.materialProperties.vertexAttributeState;
		if (material != null && material.matrix4f != null) return null;
		int mask = attributes(first) & ~(material == null ? 0 : attributes(material));
		// MTR sets up the VAO from its mapping once at upload. Cache the supported global attributes only.
		Integer supported = GLOBAL_MASK.get(va.mapping);
		if (supported == null) {
			Map<VertexAttributeType, VertexAttributeSource> src = va.mapping.sources;
			supported = !global(src, VertexAttributeType.MATRIX_MODEL) ? -1
					: (global(src, VertexAttributeType.COLOR) ? COLOR : 0)
					| (global(src, VertexAttributeType.UV_LIGHTMAP) ? LIGHT : 0)
					| (global(src, VertexAttributeType.UV_OVERLAY) ? OVERLAY : 0);
			if (GLOBAL_MASK.size() >= 128) GLOBAL_MASK.clear();
			GLOBAL_MASK.put(va.mapping, supported);
		}
		return supported >= 0 && (mask & ~supported) == 0 ? LAYOUTS[mask] : null;
	}

	private static boolean write(ByteBuffer b, Layout layout, List<RenderCallAccessor> g) {
		int expected = attributes(g.get(0).emtra$state());
		for (int i = 0, n = g.size(); i < n; i++) {
			VertexAttributeState s = g.get(i).emtra$state();
			if (s == null || s.matrix4f == null || s.position != null || s.normal != null
					|| s.textureU != null || s.textureV != null || attributes(s) != expected) return false;
			// Same column-major order as Utilities.store (m00, m01, ... m33), written straight into the direct buffer.
			int pos = b.position();
			s.matrix4f.data.get(pos, b);
			b.position(pos + 64);
			// GL normalizes the original RGBA bytes and sign-extends each UV short.
			if (layout.col) b.putInt(b.order() == ByteOrder.LITTLE_ENDIAN ? Integer.reverseBytes(s.color) : s.color);
			if (layout.lit) b.putShort((short) (s.lightmapUV >>> 16)).putShort((short) (int) s.lightmapUV);
			if (layout.ovl) b.putShort((short) (s.overlayUV >>> 16)).putShort((short) (int) s.overlayUV);
		}
		return true;
	}

	private static void draw(VertexArray va, Layout layout, int offset, int n, int activeVbo) {
		final int stride = layout.stride;
		long off = offset;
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
			GL33.glVertexAttribPointer(cloc, 4, GL33.GL_UNSIGNED_BYTE, true, stride, off);
			GL33.glVertexAttribDivisor(cloc, 1);
			off += 4;
		}
		if (layout.lit) {
			GL33.glEnableVertexAttribArray(lloc);
			GL33.glVertexAttribIPointer(lloc, 2, GL33.GL_SHORT, stride, off);
			GL33.glVertexAttribDivisor(lloc, 1);
			off += 4;
		}
		if (layout.ovl) {
			GL33.glEnableVertexAttribArray(oloc);
			GL33.glVertexAttribIPointer(oloc, 2, GL33.GL_SHORT, stride, off);
			GL33.glVertexAttribDivisor(oloc, 1);
		}
		VertexAttributeState material = va.materialProperties.vertexAttributeState;
		if (material != null) material.apply(); // material constants (attributes that are not instanced)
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

	private static void fallback(VertexArray array, int count, boolean single) {
		if (single) statSingles += count;
		else statUnsupported += count;
		Identifier texture = array.materialProperties.getTexture();
		if (texture == null || (FALLBACKS.size() >= 512 && !FALLBACKS.containsKey(texture))) return;
		FALLBACKS.computeIfAbsent(texture, ignored -> new long[2])[single ? 0 : 1] += count;
	}

	private static void resetStats(long now) {
		lastLog = now;
		statCalls = statDraws = statSingles = statUnsupported = statMixed = statMerged = statReused = 0;
		FALLBACKS.clear();
	}

	private static void log() {
		long now = System.nanoTime();
		if (now - lastLog < 10_000_000_000L) return;
		StringBuilder top = new StringBuilder();
		FALLBACKS.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue()[0] + b.getValue()[1],
				a.getValue()[0] + a.getValue()[1])).limit(3).forEach(entry -> top.append(' ')
				.append(entry.getKey().getNamespace()).append(':').append(entry.getKey().getPath())
				.append('=').append(entry.getValue()[0]).append('/').append(entry.getValue()[1]));
		System.out.println("[EMTRA] Instanced rendering (10 s): model calls=" + statCalls + ", draw calls=" + statDraws
				+ ", singles=" + statSingles + ", incompatible layout=" + (statUnsupported - statMixed) + ", incompatible state=" + statMixed + ", merged wrappers=" + statMerged
				+ ", reused states=" + statReused + ", top textures (single/unsupported):" + top);
		resetStats(now);
	}

	private MtrInstancer() {}
}
