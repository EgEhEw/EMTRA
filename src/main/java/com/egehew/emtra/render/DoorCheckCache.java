package com.egehew.emtra.render;

import org.mtr.mapping.holder.Box;
import org.mtr.mapping.holder.ClientWorld;
import org.mtr.mapping.holder.MinecraftClient;
import org.mtr.mod.render.PositionAndRotation;

/**
 * 1-tick (50 ms) spatial cache for closed-door RenderVehicleHelper.canOpenDoors and JCM MTRUtil.canOpenDoors.
 * Only caches exact interior block-loop keys when doorValue <= 0 and separates MTR vs JCM keys so
 * active door animations (doorValue > 0) and Metropolis hooks never read stale or cross-mod results.
 * Render thread only.
 */
public final class DoorCheckCache {

	private static final long TTL_NANOS = 50_000_000L;
	private static final double EDGE_EPS = 1e-4;
	private static final int TABLE_SIZE = 2048;
	private static final int TABLE_MASK = TABLE_SIZE - 1;
	private static final Slot[] TABLE = new Slot[TABLE_SIZE];

	private static final int MAX_DEPTH = 8;
	private static final Pending[] STACK = new Pending[MAX_DEPTH];
	private static int depth;

	private static boolean frameActive;
	private static long frameNanos;
	private static Object frameWorldData;
	private static PositionAndRotation lastPose;
	private static double lastCp, lastSp, lastCy, lastSy, lastPx, lastPy, lastPz;

	static {
		for (int i = 0; i < TABLE_SIZE; i++) {
			TABLE[i] = new Slot();
		}
		for (int i = 0; i < MAX_DEPTH; i++) {
			STACK[i] = new Pending();
		}
	}

	public static void beginFrame() {
		depth = 0;
		frameActive = true;
		frameNanos = System.nanoTime();
		final ClientWorld world = MinecraftClient.getInstance().getWorldMapped();
		frameWorldData = world == null ? null : world.data;
		lastPose = null;
	}

	/**
	 * @return 1 (true), 0 (false) on cache hit; -1 on cache miss without pushing (bypass) or after pushing (must call {@link #finish(boolean)}).
	 */
	public static int tryBegin(Box doorway, PositionAndRotation pose, double doorValue, boolean jcm) {
		if (doorValue > 0.0) {
			return -1;
		}
		if (doorway == null || pose == null) {
			return 0;
		}
		final Object worldData;
		final long now;
		if (frameActive) {
			worldData = frameWorldData;
			if (worldData == null) {
				return 0;
			}
			now = frameNanos;
		} else {
			final ClientWorld world = MinecraftClient.getInstance().getWorldMapped();
			if (world == null) {
				return 0;
			}
			worldData = world.data;
			now = System.nanoTime();
		}

		final double dMinX = doorway.getMinXMapped();
		final double dMaxX = doorway.getMaxXMapped();
		final double dMaxY = doorway.getMaxYMapped();
		final double dMinZ = doorway.getMinZMapped();
		final double dMaxZ = doorway.getMaxZMapped();

		final double cp, sp, cy, sy, px, py, pz;
		if (pose == lastPose) {
			cp = lastCp;
			sp = lastSp;
			cy = lastCy;
			sy = lastSy;
			px = lastPx;
			py = lastPy;
			pz = lastPz;
		} else {
			final float pitch = (float) pose.pitch;
			final float yaw = (float) pose.yaw;
			cp = Math.cos(pitch);
			sp = Math.sin(pitch);
			cy = Math.cos(yaw);
			sy = Math.sin(yaw);
			px = pose.position.x;
			py = pose.position.y;
			pz = pose.position.z;
			lastPose = pose;
			lastCp = cp;
			lastSp = sp;
			lastCy = cy;
			lastSy = sy;
			lastPx = px;
			lastPy = py;
			lastPz = pz;
		}

		// Corner 1: (dMinX, dMaxY, dMinZ)
		double y1 = dMaxY * cp + dMinZ * sp;
		double z1 = dMinZ * cp - dMaxY * sp;
		double x = dMinX * cy + z1 * sy + px;
		double y = y1 + py;
		double z = z1 * cy - dMinX * sy + pz;
		double minX = x, maxX = x, minY = y, maxY = y, minZ = z, maxZ = z;

		// Corner 2: (dMaxX, dMaxY, dMinZ)
		x = dMaxX * cy + z1 * sy + px;
		z = z1 * cy - dMaxX * sy + pz;
		if (x < minX) minX = x;
		if (x > maxX) maxX = x;
		if (z < minZ) minZ = z;
		if (z > maxZ) maxZ = z;

		// Corner 3: (dMaxX, dMaxY, dMaxZ)
		y1 = dMaxY * cp + dMaxZ * sp;
		z1 = dMaxZ * cp - dMaxY * sp;
		x = dMaxX * cy + z1 * sy + px;
		y = y1 + py;
		z = z1 * cy - dMaxX * sy + pz;
		if (x < minX) minX = x;
		if (x > maxX) maxX = x;
		if (y < minY) minY = y;
		if (y > maxY) maxY = y;
		if (z < minZ) minZ = z;
		if (z > maxZ) maxZ = z;

		// Corner 4: (dMinX, dMaxY, dMaxZ)
		x = dMinX * cy + z1 * sy + px;
		z = z1 * cy - dMinX * sy + pz;
		if (x < minX) minX = x;
		if (x > maxX) maxX = x;
		if (z < minZ) minZ = z;
		if (z > maxZ) maxZ = z;

		final double sx0 = minX - 1.0, sy0 = minY - 2.0, sz0 = minZ - 1.0;
		final double sx1 = maxX + 1.0, sy1 = maxY + 2.0, sz1 = maxZ + 1.0;
		final double dx = sx1 - sx0, dy = sy1 - sy0, dz = sz1 - sz0;
		final double cx = Math.floor(dx), cySteps = Math.floor(dy), cz = Math.floor(dz);
		final double ex = sx0 + cx, ey = sy0 + cySteps, ez = sz0 + cz;
		// Near integer boundaries, floating-point loop accumulation can visit +/- 1 block; bypass cache there.
		if (nearInt(sx0) || nearInt(sy0) || nearInt(sz0) || nearInt(dx) || nearInt(dy) || nearInt(dz) || nearInt(ex) || nearInt(ey) || nearInt(ez)) {
			return -1;
		}

		final int bx0 = (int) Math.floor(sx0);
		final int by0 = (int) Math.floor(sy0);
		final int bz0 = (int) Math.floor(sz0);
		final int bx1 = (int) Math.floor(ex);
		final int by1 = (int) Math.floor(ey);
		final int bz1 = (int) Math.floor(ez);

		final int idx = hash(worldData, jcm, bx0, by0, bz0, bx1, by1, bz1) & TABLE_MASK;
		final Slot slot = TABLE[idx];
		if (slot.worldData == worldData && slot.jcm == jcm && now < slot.expiresNanos
				&& slot.bx0 == bx0 && slot.by0 == by0 && slot.bz0 == bz0
				&& slot.bx1 == bx1 && slot.by1 == by1 && slot.bz1 == bz1) {
			return slot.result ? 1 : 0;
		}

		if (depth < MAX_DEPTH) {
			final Pending p = STACK[depth++];
			p.slot = slot;
			p.worldData = worldData;
			p.jcm = jcm;
			p.bx0 = bx0;
			p.by0 = by0;
			p.bz0 = bz0;
			p.bx1 = bx1;
			p.by1 = by1;
			p.bz1 = bz1;
			p.now = now;
		}
		return -1;
	}

	public static void finish(double doorValue, boolean result) {
		if (doorValue > 0.0 || depth <= 0) {
			return;
		}
		final Pending p = STACK[--depth];
		final Slot slot = p.slot;
		if (slot == null) {
			return;
		}
		slot.worldData = p.worldData;
		slot.jcm = p.jcm;
		slot.bx0 = p.bx0;
		slot.by0 = p.by0;
		slot.bz0 = p.bz0;
		slot.bx1 = p.bx1;
		slot.by1 = p.by1;
		slot.bz1 = p.bz1;
		slot.result = result;
		slot.expiresNanos = p.now + TTL_NANOS;
	}

	private static boolean nearInt(double v) {
		return Math.abs(v - Math.rint(v)) < EDGE_EPS;
	}

	/** Fast allocation-free CJK check matching MTR's IGui.isCjk(String). */
	public static boolean isCjk(String text) {
		if (text == null || text.isEmpty()) {
			return false;
		}
		for (int i = 0, len = text.length(); i < len; ) {
			final int cp = text.codePointAt(i);
			i += Character.charCount(cp);
			// All CJK, Hiragana, Katakana, Bopomofo, Hangul, Kanbun, and ideograph blocks are >= U+1100.
			if (cp < 0x1100) {
				continue;
			}
			if (Character.isIdeographic(cp)) {
				return true;
			}
			final Character.UnicodeBlock block = Character.UnicodeBlock.of(cp);
			if (block == Character.UnicodeBlock.CJK_COMPATIBILITY
					|| block == Character.UnicodeBlock.CJK_COMPATIBILITY_FORMS
					|| block == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS
					|| block == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS_SUPPLEMENT
					|| block == Character.UnicodeBlock.CJK_RADICALS_SUPPLEMENT
					|| block == Character.UnicodeBlock.CJK_STROKES
					|| block == Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION
					|| block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
					|| block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A
					|| block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_B
					|| block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_C
					|| block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_D
					|| block == Character.UnicodeBlock.ENCLOSED_CJK_LETTERS_AND_MONTHS
					|| block == Character.UnicodeBlock.BOPOMOFO
					|| block == Character.UnicodeBlock.BOPOMOFO_EXTENDED
					|| block == Character.UnicodeBlock.HIRAGANA
					|| block == Character.UnicodeBlock.KATAKANA
					|| block == Character.UnicodeBlock.KATAKANA_PHONETIC_EXTENSIONS
					|| block == Character.UnicodeBlock.KANA_SUPPLEMENT
					|| block == Character.UnicodeBlock.KANBUN
					|| block == Character.UnicodeBlock.HANGUL_JAMO
					|| block == Character.UnicodeBlock.HANGUL_JAMO_EXTENDED_A
					|| block == Character.UnicodeBlock.HANGUL_JAMO_EXTENDED_B
					|| block == Character.UnicodeBlock.HANGUL_SYLLABLES
					|| block == Character.UnicodeBlock.HANGUL_COMPATIBILITY_JAMO
					|| block == Character.UnicodeBlock.KANGXI_RADICALS
					|| block == Character.UnicodeBlock.TAI_XUAN_JING_SYMBOLS
					|| block == Character.UnicodeBlock.IDEOGRAPHIC_DESCRIPTION_CHARACTERS) {
				return true;
			}
		}
		return false;
	}

	private static int hash(Object worldData, boolean jcm, int bx0, int by0, int bz0, int bx1, int by1, int bz1) {
		int h = System.identityHashCode(worldData) ^ (jcm ? 0x9E3779B9 : 0);
		h = h * 31 + bx0;
		h = h * 31 + by0;
		h = h * 31 + bz0;
		h = h * 31 + bx1;
		h = h * 31 + by1;
		h = h * 31 + bz1;
		return h ^ (h >>> 16);
	}

	private static final class Slot {
		Object worldData;
		boolean jcm;
		int bx0, by0, bz0, bx1, by1, bz1;
		boolean result;
		long expiresNanos;
	}

	private static final class Pending {
		Slot slot;
		Object worldData;
		boolean jcm;
		int bx0, by0, bz0, bx1, by1, bz1;
		long now;
	}

	private DoorCheckCache() {
	}
}
