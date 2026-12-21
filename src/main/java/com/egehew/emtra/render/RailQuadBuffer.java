package com.egehew.emtra.render;

import java.util.Arrays;

/** One rail span, in a fixed local coordinate system. Compare against the uploaded
 * geometry, never against the previous frame (small edits must not accumulate). */
public final class RailQuadBuffer {
	static final int STRIDE = 16;
	private static final int MAX_QUADS = 2048;
	private float[] values = new float[128];
	private int size, cursor;
	private boolean changed, uniform;
	private int argb, light;
	private double dx, dy, dz;

	public void begin(double dx, double dy, double dz) {
		this.dx = dx;
		this.dy = dy;
		this.dz = dz;
		cursor = 0;
		changed = false;
		uniform = true;
	}

	public void add(float x1, float y1, float z1, float x2, float y2, float z2,
			float x3, float y3, float z3, float x4, float y4, float z4,
			float u1, float v1, float u2, float v2, int tint, int brightness) {
		if (cursor == 0) {
			argb = tint;
			light = brightness;
		}
		if (argb != tint || light != brightness || cursor >= MAX_QUADS * STRIDE) {
			uniform = false;
			return;
		}
		if (cursor == values.length) values = Arrays.copyOf(values, values.length * 2);
		point(x1, y1, z1);
		point(x2, y2, z2);
		point(x3, y3, z3);
		point(x4, y4, z4);
		put(u1, 0);
		put(v1, 0);
		put(u2, 0);
		put(v2, 0);
	}

	private void point(float x, float y, float z) {
		// Undo camera subtraction with tolerance for a float ULP at long view distances.
		put((float) (x + dx), 0.000125F);
		put((float) (y + dy), 0.000125F);
		put((float) (z + dz), 0.000125F);
	}

	private void put(float value, float tolerance) {
		if (!Float.isFinite(value)) uniform = false;
		if (cursor >= size || Math.abs(values[cursor] - value) > tolerance) {
			changed = true;
			values[cursor] = value;
		}
		cursor++;
	}

	public boolean finish() {
		final boolean stable = uniform && !changed && cursor == size && cursor >= 4 * STRIDE;
		size = uniform ? cursor : 0;
		return stable;
	}

	int size() { return size; }

	/** GraphicsHolder takes AARRGGBB, but VertexAttributeState.apply reads RRGGBBAA. */
	public int modelRgba() {
		return Integer.rotateLeft(argb, 8);
	}

	int light() { return light; }
	float[] values() { return values; }
}
