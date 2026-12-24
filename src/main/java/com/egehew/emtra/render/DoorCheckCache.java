package com.egehew.emtra.render;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.Arrays;

import org.mtr.mapping.holder.BlockEntity;
import org.mtr.mapping.holder.BlockPos;
import org.mtr.mapping.holder.BlockState;
import org.mtr.mapping.holder.Box;
import org.mtr.mapping.holder.ClientWorld;
import org.mtr.mapping.holder.MinecraftClient;
import org.mtr.mapping.holder.Vector3d;
import org.mtr.mod.block.BlockPSDAPGDoorBase;
import org.mtr.mod.render.PositionAndRotation;

/**
 * Cache the scanned platform and unlocked door entities for one client tick. MTR still
 * writes the current animation value on every hit. JCM has a separate, read-only scan.
 * Render thread only.
 */
public final class DoorCheckCache {

	private static final long TTL_NANOS = 150_000_000L;
	private static final Vector3d UNIT_Z = new Vector3d(0, 0, 1);
	private static final int TABLE_SIZE = 4096;
	private static final int TABLE_MASK = TABLE_SIZE - 1;
	private static final Slot[] TABLE = new Slot[TABLE_SIZE];

	private enum Scan { MTR, JCM, METROPOLIS, FANGSU }
	private static Slot pendingMtr, pendingJcm, pendingMetro, pendingFangsu;
	private static BlockEntity lastFangsuEntity;
	private static Class<?> fangsuDoorClass;
	private static MethodHandle fangsuIsLocked;
	private static MethodHandle fangsuSetDoorValue;
	private static boolean fangsuLookupDone;
	private static final ArrayList<Slot> WITH_DOORS = new ArrayList<>();

	private static FangsuReads fangsu;
	private static Thread renderThread;
	private static boolean frameActive;
	private static long frameNanos;
	private static Object frameWorldData;
	private static PositionAndRotation lastPose;
	private static double lastCp, lastSp, lastCy, lastSy, lastPx, lastPy, lastPz;

	static {
		for (int i = 0; i < TABLE_SIZE; i++) {
			TABLE[i] = new Slot();
		}
	}

	public static void beginFrame() {
		pendingMtr = pendingJcm = pendingMetro = pendingFangsu = null;
		lastFangsuEntity = null;
		frameActive = EmtraClientConfig.RENDER_OPTIMIZATIONS;
		renderThread = frameActive ? Thread.currentThread() : null;
		if (!frameActive) {
			if (frameWorldData != null) {
				clearDoors();
				for (Slot slot : TABLE) slot.worldData = null;
				frameWorldData = null;
			}
			return;
		}
		frameNanos = System.nanoTime();
		final ClientWorld world = MinecraftClient.getInstance().getWorldMapped();
		final Object current = world == null ? null : world.data;
		if (frameWorldData != current) {
			clearDoors();
			for (Slot slot : TABLE) slot.worldData = null;
			frameWorldData = current;
		}
		lastPose = null;
	}

	public static void endFrame() {
		frameActive = false;
		renderThread = null;
		pendingMtr = pendingJcm = pendingMetro = pendingFangsu = null;
		lastFangsuEntity = null;
		lastPose = null;
	}

	/** 1 or 0 on a cache hit, -1 to let the original implementation run. */
	public static int beginJcm(Box doorway, PositionAndRotation pose) {
		pendingJcm = null;
		if (!frameActive || doorway == null || pose == null || frameWorldData == null) return -1;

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
			// Use the same float trig table as MTR's Vector3d rotations, even at grid edges.
			final Vector3d pitched = UNIT_Z.rotateX((float) pose.pitch);
			final Vector3d yawed = UNIT_Z.rotateY((float) pose.yaw);
			cp = pitched.getZMapped();
			sp = pitched.getYMapped();
			cy = yawed.getZMapped();
			sy = yawed.getXMapped();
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

		return lookup(minX, maxX, minY, maxY, minZ, maxZ, 0, Scan.JCM);
	}

	public static int beginMtr(double minX, double maxX, double minY, double maxY, double minZ, double maxZ, double value) {
		pendingMtr = null;
		if (!frameActive || frameWorldData == null) return -1;
		return lookup(minX, maxX, minY, maxY, minZ, maxZ, 1, 2, value, Scan.MTR);
	}

	public static int beginFangsu(double minX, double maxX, double minY, double maxY, double minZ, double maxZ,
			int radiusXZ, int radiusY, double value) {
		pendingFangsu = null;
		lastFangsuEntity = null;
		if (!frameActive || frameWorldData == null || renderThread != Thread.currentThread()) return -1;
		return lookup(minX, maxX, minY, maxY, minZ, maxZ, radiusXZ, radiusY, value, Scan.FANGSU);
	}

	/** Only negative scans are reusable. A platform may have a door with a live setOpenState call. */
	public static boolean metroEmpty(ClientWorld world, double minX, double maxX, double minY, double maxY, double minZ, double maxZ) {
		if (Thread.currentThread() != renderThread) return false;
		pendingMetro = null;
		return frameWorldData != null && world.data == frameWorldData
				&& lookup(minX, maxX, minY, maxY, minZ, maxZ, 1, 2, 0, Scan.METROPOLIS) == 0;
	}

	public static void finishMetro(boolean platform) {
		if (Thread.currentThread() != renderThread) return;
		if (!platform) publish(pendingMetro, false);
		pendingMetro = null;
	}

	private static int lookup(double minX, double maxX, double minY, double maxY, double minZ, double maxZ, double value, Scan scan) {
		return lookup(minX, maxX, minY, maxY, minZ, maxZ, 1, 2, value, scan);
	}

	private static int lookup(double minX, double maxX, double minY, double maxY, double minZ, double maxZ,
			int radiusXZ, int radiusY, double value, Scan scan) {
		final Object worldData = frameWorldData;
		final double sx0 = minX - radiusXZ, sy0 = minY - radiusY, sz0 = minZ - radiusXZ;
		final double sx1 = maxX + radiusXZ, sy1 = maxY + radiusY, sz1 = maxZ + radiusXZ;
		// Level trains have an exactly four-block Y span. Simulate the inclusive
		// step instead of discarding every such query as a rounding edge case.
		final int bx0 = (int) Math.floor(sx0);
		final int by0 = (int) Math.floor(sy0);
		final int bz0 = (int) Math.floor(sz0);
		final int bx1 = DoorScan.lastBlock(sx0, sx1);
		final int by1 = DoorScan.lastBlock(sy0, sy1);
		final int bz1 = DoorScan.lastBlock(sz0, sz1);
		if (bx1 == DoorScan.BYPASS || by1 == DoorScan.BYPASS || bz1 == DoorScan.BYPASS) return -1;

		final int idx = hash(worldData, scan, bx0, by0, bz0, bx1, by1, bz1) & TABLE_MASK;
		final Slot slot = TABLE[idx];
		if (slot.worldData == worldData && slot.scan == scan && frameNanos < slot.expiresNanos
				&& slot.bx0 == bx0 && slot.by0 == by0 && slot.bz0 == bz0
				&& slot.bx1 == bx1 && slot.by1 == by1 && slot.bz1 == bz1) {
			if (replay(slot, value)) return slot.result ? 1 : 0;
		}

		slot.worldData = null; // publish only once the original loop completes
		if (slot.doors != null) slot.doors.clear();
		if (slot.fangsuDoors != null) slot.fangsuDoors.clear();
		slot.scan = scan;
		slot.bx0 = bx0;
		slot.by0 = by0;
		slot.bz0 = bz0;
		slot.bx1 = bx1;
		slot.by1 = by1;
		slot.bz1 = bz1;
		if (scan == Scan.FANGSU) pendingFangsu = slot;
		else if (scan == Scan.METROPOLIS) pendingMetro = slot;
		else if (scan == Scan.JCM) pendingJcm = slot;
		else pendingMtr = slot;
		return -1;
	}

	private static boolean replay(Slot slot, double value) {
		final boolean hasMtr = slot.doors != null && !slot.doors.isEmpty();
		final boolean hasFangsu = slot.fangsuDoors != null && !slot.fangsuDoors.isEmpty();
		if (!hasMtr && !hasFangsu) return true;
		if (hasMtr) {
			for (int i = 0, n = slot.doors.size(); i < n; i++) {
				if (slot.doors.get(i).isRemoved()) return false;
			}
		}
		if (hasFangsu) {
			if (fangsuIsLocked == null || fangsuSetDoorValue == null) return false;
			for (int i = 0, n = slot.fangsuDoors.size(); i < n; i++) {
				final FangsuDoor door = slot.fangsuDoors.get(i);
				if (door.entity.isRemoved()) return false;
				try {
					final boolean locked = (boolean) fangsuIsLocked.invokeExact(door.entity.data);
					if (locked != door.locked) return false;
				} catch (Throwable ignored) {
					return false;
				}
			}
		}
		if (hasMtr) {
			for (int i = 0, n = slot.doors.size(); i < n; i++) {
				((BlockPSDAPGDoorBase.BlockEntityBase) slot.doors.get(i).data).setDoorValue(value);
			}
		}
		if (hasFangsu) {
			final float fValue = (float) value;
			for (int i = 0, n = slot.fangsuDoors.size(); i < n; i++) {
				final FangsuDoor door = slot.fangsuDoors.get(i);
				if (!door.locked && door.animated) {
					try {
						fangsuSetDoorValue.invokeExact(door.entity.data, fValue);
					} catch (Throwable ignored) {
						return false;
					}
				}
			}
		}
		return true;
	}

	private static boolean ensureFangsuHandles(Object data) {
		if (fangsuLookupDone) return fangsuDoorClass != null && fangsuDoorClass.isInstance(data);
		fangsuLookupDone = true;
		try {
			final Class<?> iface = Class.forName("com.fangsu.blockEntities.IPlatformDoor", false, data.getClass().getClassLoader());
			final MethodHandles.Lookup lookup = MethodHandles.publicLookup();
			fangsuIsLocked = lookup.findVirtual(iface, "isLocked", MethodType.methodType(boolean.class))
					.asType(MethodType.methodType(boolean.class, Object.class));
			fangsuSetDoorValue = lookup.findVirtual(iface, "setDoorValue", MethodType.methodType(void.class, float.class))
					.asType(MethodType.methodType(void.class, Object.class, float.class));
			fangsuDoorClass = iface;
			return iface.isInstance(data);
		} catch (Throwable ignored) {
			fangsuDoorClass = null;
			fangsuIsLocked = null;
			fangsuSetDoorValue = null;
			return false;
		}
	}

	public static void rememberDoor(BlockEntity entity) {
		final Slot slot = pendingMtr;
		if (slot == null) return;
		if (entity == null || !(entity.data instanceof BlockPSDAPGDoorBase.BlockEntityBase)) {
			pendingMtr = null; // chunk or block entity still loading
			return;
		}
		if (slot.doors == null) slot.doors = new ArrayList<>(4);
		if (!slot.tracked) {
			WITH_DOORS.add(slot);
			slot.tracked = true;
		}
		slot.doors.add(entity);
	}

	public static void rememberFangsuMtrDoor(BlockEntity entity) {
		final Slot slot = pendingFangsu;
		if (slot == null) return;
		if (entity == null || !(entity.data instanceof BlockPSDAPGDoorBase.BlockEntityBase)) {
			pendingFangsu = null;
			return;
		}
		if (slot.doors == null) slot.doors = new ArrayList<>(4);
		if (!slot.tracked) {
			WITH_DOORS.add(slot);
			slot.tracked = true;
		}
		slot.doors.add(entity);
	}

	public static void rememberFangsuLock(boolean locked) {
		final Slot slot = pendingFangsu;
		if (slot == null) return;
		final BlockEntity entity = lastFangsuEntity;
		if (entity == null || entity.data == null || !ensureFangsuHandles(entity.data)) {
			pendingFangsu = null;
			return;
		}
		if (slot.fangsuDoors == null) slot.fangsuDoors = new ArrayList<>(4);
		if (!slot.tracked) {
			WITH_DOORS.add(slot);
			slot.tracked = true;
		}
		slot.fangsuDoors.add(new FangsuDoor(entity, locked, false));
	}

	public static void rememberFangsuAnim(BlockEntity entity) {
		final Slot slot = pendingFangsu;
		if (slot == null) return;
		if (entity == null || entity.data == null) {
			pendingFangsu = null;
			return;
		}
		if (!ensureFangsuHandles(entity.data)) return;
		if (slot.fangsuDoors != null) {
			for (int i = slot.fangsuDoors.size() - 1; i >= 0; i--) {
				final FangsuDoor door = slot.fangsuDoors.get(i);
				if (door.entity.data == entity.data) {
					door.animated = true;
					return;
				}
			}
		} else {
			slot.fangsuDoors = new ArrayList<>(4);
		}
		if (!slot.tracked) {
			WITH_DOORS.add(slot);
			slot.tracked = true;
		}
		slot.fangsuDoors.add(new FangsuDoor(entity, false, true));
	}

	public static void abortFangsu() {
		pendingFangsu = null;
	}

	public static boolean finishFangsu(boolean result) {
		publish(pendingFangsu, result);
		pendingFangsu = null;
		lastFangsuEntity = null;
		return result;
	}

	/**
	 * FangSu checks every position for IPlatformDoor before testing the block. Reuse a state
	 * only after that position returned a null entity. A live entity may be locked, replaced,
	 * or animated between two calls in the same tick and always follows the original path.
	 */
	public static BlockState fangsuState(ClientWorld world, BlockPos pos) {
		if (renderThread != Thread.currentThread() || world.data != frameWorldData) return world.getBlockState(pos);
		if (fangsu == null) fangsu = new FangsuReads();
		return fangsu.state(world, pos);
	}

	public static BlockEntity fangsuEntity(ClientWorld world, BlockPos pos) {
		if (renderThread != Thread.currentThread() || world.data != frameWorldData || fangsu == null
				|| fangsu.probe != pos) {
			final BlockEntity entity = world.getBlockEntity(pos);
			lastFangsuEntity = entity;
			return entity;
		}
		final BlockEntity entity = fangsu.entity(world, pos);
		lastFangsuEntity = entity;
		return entity;
	}

	private static final class FangsuReads {
		private static final int SIZE = 16384;
		private final BlockPos[] empty = new BlockPos[SIZE];
		private final BlockState[] states = new BlockState[SIZE];
		private long expires = frameNanos + TTL_NANOS;
		private BlockPos probe;
		private BlockState pending;
		private int index;

		BlockState state(ClientWorld world, BlockPos pos) {
			if (frameNanos >= expires) clear();
			// MTR creates an immutable BlockPos per iteration. Verify coordinates on hash collisions.
			int hash = pos.hashCode() * 0x9e3779b9;
			final int slot = (hash ^ (hash >>> 16)) & (SIZE - 1);
			final boolean hit = pos.equals(empty[slot]);
			final BlockState state = hit ? states[slot] : world.getBlockState(pos);
			probe = pos;
			index = slot;
			pending = hit ? null : state;
			return state;
		}

		BlockEntity entity(ClientWorld world, BlockPos pos) {
			probe = null;
			if (pending == null) return null;
			final int slot = index;
			final BlockState state = pending;
			pending = null;
			final BlockEntity current = world.getBlockEntity(pos);
			if (current == null) {
				empty[slot] = pos;
				states[slot] = state;
			}
			return current;
		}

		void clear() {
			expires = frameNanos + TTL_NANOS;
			Arrays.fill(empty, null);
			Arrays.fill(states, null);
			probe = null;
			pending = null;
		}
	}

	private static void clearDoors() {
		if (fangsu != null) fangsu.clear();
		for (int i = 0; i < WITH_DOORS.size(); i++) {
			final Slot slot = WITH_DOORS.get(i);
			slot.worldData = null;
			if (slot.doors != null) slot.doors.clear();
			if (slot.fangsuDoors != null) slot.fangsuDoors.clear();
			slot.tracked = false;
		}
		WITH_DOORS.clear();
	}

	public static boolean finishMtr(boolean result) {
		publish(pendingMtr, result);
		pendingMtr = null;
		return result;
	}

	public static void finishJcm(boolean result) {
		publish(pendingJcm, result);
		pendingJcm = null;
	}

	private static void publish(Slot slot, boolean result) {
		if (slot == null) return;
		slot.worldData = frameWorldData;
		slot.result = result;
		slot.expiresNanos = frameNanos + TTL_NANOS;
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

	private static int hash(Object worldData, Scan scan, int bx0, int by0, int bz0, int bx1, int by1, int bz1) {
		int h = System.identityHashCode(worldData) ^ (scan.ordinal() * 0x9E3779B9);
		h = h * 31 + bx0;
		h = h * 31 + by0;
		h = h * 31 + bz0;
		h = h * 31 + bx1;
		h = h * 31 + by1;
		h = h * 31 + bz1;
		return h ^ (h >>> 16);
	}

	private static final class FangsuDoor {
		final BlockEntity entity;
		final boolean locked;
		boolean animated;

		FangsuDoor(BlockEntity entity, boolean locked, boolean animated) {
			this.entity = entity;
			this.locked = locked;
			this.animated = animated;
		}
	}

	private static final class Slot {
		Object worldData;
		Scan scan;
		int bx0, by0, bz0, bx1, by1, bz1;
		boolean result;
		long expiresNanos;
		ArrayList<BlockEntity> doors;
		ArrayList<FangsuDoor> fangsuDoors;
		boolean tracked;
	}

	private DoorCheckCache() {
	}
}
