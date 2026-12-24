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

import org.joml.Matrix4f;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.system.MemoryUtil;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.mtr.mapping.holder.Identifier;
import org.mtr.mapping.render.batch.MaterialProperties;
import org.mtr.mapping.render.object.IndexBuffer;
import org.mtr.mapping.render.object.VertexArray;
import org.mtr.mapping.render.object.VertexBuffer;
import org.mtr.mapping.render.tool.GlStateTracker;
import org.mtr.mapping.render.tool.Utilities;
import org.mtr.mapping.render.vertex.VertexAttributeMapping;
import org.mtr.mapping.render.vertex.VertexAttributeSource;
import org.mtr.mapping.render.vertex.VertexAttributeState;
import org.mtr.mapping.render.vertex.VertexAttributeType;

/**
 * MTR's OptimizedRenderer draws every model instance separately:
 *   vao.bind(); state.apply() (matrix as 4x glVertexAttrib4f + color + light); material.apply(); glDrawElements.
 * For instances that share a vertex array, the constant (GLOBAL) attributes are written to a per-frame
 * ring-buffered streaming VBO with divisor 1 and drawn with a single instanced draw call.
 * When OpenGL 4.2+ (glDrawElementsInstancedBaseInstance) is available, dedicated instanced VAOs are cached
 * per (mesh VAO, attribute layout, ring slice) so per-draw VAO attribute pointer/divisor churn is eliminated.
 * Render thread only.
 */
public final class MtrInstancer {
	private static final int RING_SIZE = 8;
	private static final int INITIAL_RING_BYTES = 1 << 20; // 1 MiB per ring slice
	private static final boolean IS_LITTLE_ENDIAN = ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN;

	private static final int[] RING_VBO = new int[RING_SIZE];
	private static final int[] RING_CAP = new int[RING_SIZE];
	private static int ringIndex;
	private static int ringOffset;
	private static boolean frameHook;
	private static boolean frameCanInstance;
	private static int fallbackVbo;

	private static boolean capsChecked;
	private static boolean canBaseInstance;

	/** originalVaoId -> [layoutMask 0..7][ringIndex 0..RING_SIZE-1] -> cached instanced VAO id. */
	private static final Int2ObjectOpenHashMap<int[][]> INSTANCED_VAOS = new Int2ObjectOpenHashMap<>(256);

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
		int baseInstance;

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

	/** Called at the start of MainRenderer.render so each frame gets a fresh VBO ring slice. */
	public static void beginFrame() {
		frameHook = true;
		final boolean stats = EmtraClientConfig.RENDER_STATS;
		if (logging != stats) {
			logging = stats;
			resetStats(System.nanoTime());
		}
		ringIndex = (ringIndex + 1) & (RING_SIZE - 1);
		ringOffset = 0;
		frameCanInstance = Utilities.canUseCustomShader()
				&& !GlStateTracker.isGl4ES()
				&& GlStateTracker.supportVertexAttributeDivisor();
	}

	/** Called on the render thread right before MTR deletes a VertexArray's GL VAO. */
	public static void onVaoDeleted(int originalVaoId) {
		final int[][] byLayout = INSTANCED_VAOS.remove(originalVaoId);
		if (byLayout == null) return;
		for (int m = 0; m < byLayout.length; m++) {
			final int[] perRing = byLayout[m];
			if (perRing == null) continue;
			for (int r = 0; r < perRing.length; r++) {
				if (perRing[r] != 0) {
					GL33.glDeleteVertexArrays(perRing[r]);
				}
			}
		}
	}

	private static void checkCaps() {
		if (capsChecked) return;
		capsChecked = true;
		try {
			final GLCapabilities caps = GL.getCapabilities();
			canBaseInstance = caps != null && caps.OpenGL42;
		} catch (Throwable ignored) {
			canBaseInstance = false;
		}
	}

	/** @return true if the whole list was drawn; false to let the original loop run. */
	public static boolean drawAll(List<?> calls) {
		if (!EmtraClientConfig.RENDER_OPTIMIZATIONS || broken || calls == null || calls.size() < 2) return false;
		try {
			if (frameHook ? !frameCanInstance
					: (!Utilities.canUseCustomShader() || GlStateTracker.isGl4ES() || !GlStateTracker.supportVertexAttributeDivisor())) return false;
			Object first = calls.get(0);
			if (!(first instanceof RenderCallAccessor)) return false;
			MaterialProperties mp0 = ((RenderCallAccessor) first).emtra$vertexArray().materialProperties;
			if (mp0 == null || mp0.translucent) return false; // draw order matters for translucent batches
			checkCaps();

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

			int instancedGroups = 0;
			for (int i = 0; i < usedGroups; i++) {
				Group group = ORDER.get(i);
				if (group.calls == null || group.calls.isEmpty()) continue;
				Layout layout = layout(group.array, group.first.emtra$state());
				if (layout != null) {
					group.layout = layout;
					instancedGroups++;
				}
			}

			int activeVbo = 0;
			boolean useRing = frameHook;
			if (instancedGroups > 0) {
				if (useRing) {
					activeVbo = uploadRing();
				} else {
					activeVbo = uploadFallback();
				}
			}

			boolean boundCachedVao = false;
			Group lastSingle = null;
			for (int i = 0; i < usedGroups; i++) {
				Group group = ORDER.get(i);
				if (group.layout != null) {
					lastSingle = null;
					if (useRing && canBaseInstance && drawCached(group.array, group.layout, group.baseInstance, group.calls.size(), activeVbo)) {
						boundCachedVao = true;
					} else {
						drawDynamic(group.array, group.layout, group.offset, group.calls.size(), activeVbo);
					}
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
			if (boundCachedVao) {
				VertexArray.unbind();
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

	private static int computeOffsets(int startOffset) {
		int cursor = startOffset;
		for (int i = 0; i < usedGroups; i++) {
			Group group = ORDER.get(i);
			Layout layout = group.layout;
			if (layout == null) continue;
			int stride = layout.stride;
			if (canBaseInstance) {
				int rem = cursor % stride;
				if (rem != 0) cursor += stride - rem;
				group.baseInstance = cursor / stride;
			} else {
				cursor = (cursor + 15) & ~15;
				group.baseInstance = 0;
			}
			group.offset = cursor;
			cursor += stride * group.calls.size();
		}
		return cursor;
	}

	private static int uploadRing() {
		int slice = ringIndex;
		int vbo = RING_VBO[slice];
		if (vbo == 0) {
			vbo = GL33.glGenBuffers();
			RING_VBO[slice] = vbo;
		}

		int start = ringOffset;
		int end = computeOffsets(start);
		int totalBytes = end - start;
		if (totalBytes <= 0) return vbo;

		GL33.glBindBuffer(GL33.GL_ARRAY_BUFFER, vbo);
		if (end > RING_CAP[slice]) {
			// Orphan / grow the ring slice VBO so already-queued draws keep reading the old store.
			int needed = computeOffsets(0);
			int newCap = Math.max(Math.max(RING_CAP[slice] * 2, needed * 3 / 2), INITIAL_RING_BYTES);
			GL33.glBufferData(GL33.GL_ARRAY_BUFFER, newCap, GL33.GL_STREAM_DRAW);
			RING_CAP[slice] = newCap;
			start = 0;
			end = needed;
			totalBytes = needed;
		}

		ByteBuffer mapped = GL33.glMapBufferRange(GL33.GL_ARRAY_BUFFER, start, totalBytes,
				GL33.GL_MAP_WRITE_BIT | GL33.GL_MAP_UNSYNCHRONIZED_BIT);
		boolean uploaded = false;
		if (mapped != null) {
			long baseAddr = MemoryUtil.memAddress(mapped);
			writeAllGroups(baseAddr, start);
			uploaded = GL33.glUnmapBuffer(GL33.GL_ARRAY_BUFFER);
		}
		if (!uploaded) {
			ByteBuffer b = ensure(totalBytes);
			long baseAddr = MemoryUtil.memAddress(b);
			writeAllGroups(baseAddr, start);
			b.position(0).limit(totalBytes);
			GL33.glBufferSubData(GL33.GL_ARRAY_BUFFER, start, b);
		}
		GL33.glBindBuffer(GL33.GL_ARRAY_BUFFER, 0);
		ringOffset = end;
		return vbo;
	}

	private static int uploadFallback() {
		int totalBytes = computeOffsets(0);
		if (totalBytes <= 0) return fallbackVbo;
		ByteBuffer b = ensure(totalBytes);
		writeAllGroups(MemoryUtil.memAddress(b), 0);
		b.position(0).limit(totalBytes);
		if (fallbackVbo == 0) fallbackVbo = GL33.glGenBuffers();
		GL33.glBindBuffer(GL33.GL_ARRAY_BUFFER, fallbackVbo);
		GL33.glBufferData(GL33.GL_ARRAY_BUFFER, b, GL33.GL_STREAM_DRAW);
		GL33.glBindBuffer(GL33.GL_ARRAY_BUFFER, 0);
		return fallbackVbo;
	}

	private static void writeAllGroups(long baseAddr, int baseOffset) {
		for (int i = 0; i < usedGroups; i++) {
			Group group = ORDER.get(i);
			Layout layout = group.layout;
			if (layout == null) continue;
			if (!write(baseAddr + (group.offset - baseOffset), layout, group.calls)) {
				if (logging) statMixed += group.calls.size();
				group.layout = null;
			}
		}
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

	/** Only the eight packed shapes are shared. Offsets and material overrides belong to the current group. */
	private static final class Layout {
		final int mask;
		final boolean col, lit, ovl;
		final int stride;

		Layout(int mask) {
			this.mask = mask;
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

	private static boolean write(long ptr, Layout layout, List<RenderCallAccessor> g) {
		int expected = attributes(g.get(0).emtra$state());
		final boolean col = layout.col, lit = layout.lit, ovl = layout.ovl;
		for (int i = 0, n = g.size(); i < n; i++) {
			VertexAttributeState s = g.get(i).emtra$state();
			if (s == null || s.matrix4f == null || s.position != null || s.normal != null
					|| s.textureU != null || s.textureV != null || attributes(s) != expected) return false;
			// Same column-major order as Utilities.store (m00, m01, ... m33), written straight to native memory.
			Matrix4f m = s.matrix4f.data;
			MemoryUtil.memPutFloat(ptr, m.m00());
			MemoryUtil.memPutFloat(ptr + 4, m.m01());
			MemoryUtil.memPutFloat(ptr + 8, m.m02());
			MemoryUtil.memPutFloat(ptr + 12, m.m03());
			MemoryUtil.memPutFloat(ptr + 16, m.m10());
			MemoryUtil.memPutFloat(ptr + 20, m.m11());
			MemoryUtil.memPutFloat(ptr + 24, m.m12());
			MemoryUtil.memPutFloat(ptr + 28, m.m13());
			MemoryUtil.memPutFloat(ptr + 32, m.m20());
			MemoryUtil.memPutFloat(ptr + 36, m.m21());
			MemoryUtil.memPutFloat(ptr + 40, m.m22());
			MemoryUtil.memPutFloat(ptr + 44, m.m23());
			MemoryUtil.memPutFloat(ptr + 48, m.m30());
			MemoryUtil.memPutFloat(ptr + 52, m.m31());
			MemoryUtil.memPutFloat(ptr + 56, m.m32());
			MemoryUtil.memPutFloat(ptr + 60, m.m33());
			ptr += 64;
			// GL normalizes the original RGBA bytes and sign-extends each UV short.
			if (col) {
				int c = s.color;
				MemoryUtil.memPutInt(ptr, IS_LITTLE_ENDIAN ? Integer.reverseBytes(c) : c);
				ptr += 4;
			}
			if (lit) {
				int l = s.lightmapUV;
				MemoryUtil.memPutShort(ptr, (short) (l >>> 16));
				MemoryUtil.memPutShort(ptr + 2, (short) l);
				ptr += 4;
			}
			if (ovl) {
				int o = s.overlayUV;
				MemoryUtil.memPutShort(ptr, (short) (o >>> 16));
				MemoryUtil.memPutShort(ptr + 2, (short) o);
				ptr += 4;
			}
		}
		return true;
	}

	private static boolean drawCached(VertexArray va, Layout layout, int baseInstance, int n, int activeVbo) {
		if (!((Object) va instanceof VertexArrayAccessor acc) || !((Object) va instanceof VertexArrayExt ext)) return false;
		int origId = acc.emtra$vaoId();
		VertexBuffer vb = ext.emtra$vertexBuffer();
		if (origId == 0 || vb == null) return false;

		int[][] byLayout = INSTANCED_VAOS.get(origId);
		if (byLayout == null) {
			byLayout = new int[LAYOUTS.length][];
			INSTANCED_VAOS.put(origId, byLayout);
		}
		int[] perRing = byLayout[layout.mask];
		if (perRing == null) {
			perRing = new int[RING_SIZE];
			byLayout[layout.mask] = perRing;
		}
		int vao = perRing[ringIndex];
		GlStateTracker.assertProtected();
		if (vao == 0) {
			vao = GL33.glGenVertexArrays();
			GL33.glBindVertexArray(vao);
			va.mapping.setupAttributesToVao(vb);
			va.indexBuffer.bind(GL33.GL_ELEMENT_ARRAY_BUFFER);
			GL33.glBindBuffer(GL33.GL_ARRAY_BUFFER, activeVbo);
			setupInstancePointers(layout, 0L);
			GL33.glBindBuffer(GL33.GL_ARRAY_BUFFER, 0);
			perRing[ringIndex] = vao;
		} else {
			GL33.glBindVertexArray(vao);
		}
		VertexAttributeState material = va.materialProperties.vertexAttributeState;
		if (material != null) material.apply();
		GL42.glDrawElementsInstancedBaseInstance(GL33.GL_TRIANGLES, va.indexBuffer.getVertexCount(),
				va.indexBuffer.indexType, 0L, n, baseInstance);
		return true;
	}

	private static void setupInstancePointers(Layout layout, long off) {
		final int stride = layout.stride;
		int mloc = VertexAttributeType.MATRIX_MODEL.location;
		for (int k = 0; k < 4; k++) {
			GL33.glEnableVertexAttribArray(mloc + k);
			GL33.glVertexAttribPointer(mloc + k, 4, GL33.GL_FLOAT, false, stride, off + 16L * k);
			GL33.glVertexAttribDivisor(mloc + k, 1);
		}
		off += 64;
		if (layout.col) {
			int cloc = VertexAttributeType.COLOR.location;
			GL33.glEnableVertexAttribArray(cloc);
			GL33.glVertexAttribPointer(cloc, 4, GL33.GL_UNSIGNED_BYTE, true, stride, off);
			GL33.glVertexAttribDivisor(cloc, 1);
			off += 4;
		}
		if (layout.lit) {
			int lloc = VertexAttributeType.UV_LIGHTMAP.location;
			GL33.glEnableVertexAttribArray(lloc);
			GL33.glVertexAttribIPointer(lloc, 2, GL33.GL_SHORT, stride, off);
			GL33.glVertexAttribDivisor(lloc, 1);
			off += 4;
		}
		if (layout.ovl) {
			int oloc = VertexAttributeType.UV_OVERLAY.location;
			GL33.glEnableVertexAttribArray(oloc);
			GL33.glVertexAttribIPointer(oloc, 2, GL33.GL_SHORT, stride, off);
			GL33.glVertexAttribDivisor(oloc, 1);
		}
	}

	private static void drawDynamic(VertexArray va, Layout layout, int offset, int n, int activeVbo) {
		va.bind();
		GL33.glBindBuffer(GL33.GL_ARRAY_BUFFER, activeVbo);
		setupInstancePointers(layout, offset);
		VertexAttributeState material = va.materialProperties.vertexAttributeState;
		if (material != null) material.apply(); // material constants (attributes that are not instanced)
		GL33.glDrawElementsInstanced(GL33.GL_TRIANGLES, va.indexBuffer.getVertexCount(), va.indexBuffer.indexType, 0L, n);
		// restore VAO state: these locations are normally constant (GLOBAL)
		int mloc = VertexAttributeType.MATRIX_MODEL.location;
		for (int k = 0; k < 4; k++) {
			GL33.glVertexAttribDivisor(mloc + k, 0);
			GL33.glDisableVertexAttribArray(mloc + k);
		}
		if (layout.col) {
			int cloc = VertexAttributeType.COLOR.location;
			GL33.glVertexAttribDivisor(cloc, 0);
			GL33.glDisableVertexAttribArray(cloc);
		}
		if (layout.lit) {
			int lloc = VertexAttributeType.UV_LIGHTMAP.location;
			GL33.glVertexAttribDivisor(lloc, 0);
			GL33.glDisableVertexAttribArray(lloc);
		}
		if (layout.ovl) {
			int oloc = VertexAttributeType.UV_OVERLAY.location;
			GL33.glVertexAttribDivisor(oloc, 0);
			GL33.glDisableVertexAttribArray(oloc);
		}
		GL33.glBindBuffer(GL33.GL_ARRAY_BUFFER, 0);
	}

	private static boolean global(Map<VertexAttributeType, VertexAttributeSource> src, VertexAttributeType t) {
		VertexAttributeSource s = src == null ? null : src.get(t);
		return s == VertexAttributeSource.GLOBAL;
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
