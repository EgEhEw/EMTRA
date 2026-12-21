package com.egehew.emtra.render;

import java.util.Arrays;

/** FangSu computes world-space vertices from an immutable RailGeometryCore and direction.
 * Its caller only reads the result. Camera offsets, light, UVs and tint are applied afterwards. */
public final class RolledQuadCache {
	public interface Frame {
		Object emtra$core();
		boolean emtra$forward();
	}

	private static final Entry[] TABLE = new Entry[4096];
	private static Entry pending;

	private RolledQuadCache() {}

	public static double[] lookup(Object frame, double x1, double y1, double z1, double x2, double y2, double z2,
			double x3, double y3, double z3, double x4, double y4, double z4) {
		pending = null;
		if (!(frame instanceof Frame f) || f.emtra$core() == null) return null;
		final Object core = f.emtra$core();
		int hash = 31 * System.identityHashCode(core) + Double.hashCode(x1);
		hash = 31 * hash + Double.hashCode(z1);
		final int index = (hash ^ (hash >>> 16)) & (TABLE.length - 1);
		Entry entry = TABLE[index];
		if (entry == null) TABLE[index] = entry = new Entry();
		if (entry.core == core && entry.forward == f.emtra$forward()
				&& entry.x1 == x1 && entry.y1 == y1 && entry.z1 == z1
				&& entry.x2 == x2 && entry.y2 == y2 && entry.z2 == z2
				&& entry.x3 == x3 && entry.y3 == y3 && entry.z3 == z3
				&& entry.x4 == x4 && entry.y4 == y4 && entry.z4 == z4 && entry.vertices != null) {
			return entry.vertices;
		}
		entry.vertices = null;
		entry.core = core;
		entry.forward = f.emtra$forward();
		entry.x1 = x1; entry.y1 = y1; entry.z1 = z1;
		entry.x2 = x2; entry.y2 = y2; entry.z2 = z2;
		entry.x3 = x3; entry.y3 = y3; entry.z3 = z3;
		entry.x4 = x4; entry.y4 = y4; entry.z4 = z4;
		pending = entry;
		return null;
	}

	public static void save(double[] vertices) {
		if (pending != null && vertices != null && vertices.length == 12) pending.vertices = vertices;
		pending = null;
	}

	public static void clear() {
		pending = null;
		Arrays.fill(TABLE, null);
	}

	private static final class Entry {
		Object core;
		boolean forward;
		double x1, y1, z1, x2, y2, z2, x3, y3, z3, x4, y4, z4;
		double[] vertices;
	}
}
