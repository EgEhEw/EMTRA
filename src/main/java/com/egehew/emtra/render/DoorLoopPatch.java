package com.egehew.emtra.render;

import org.objectweb.asm.tree.*;

import static org.objectweb.asm.Opcodes.*;

/** Skip just MTR 4.0.5's block loop. The original return (including Metropolis's door updates) always runs. */
public final class DoorLoopPatch {
	private static final String CACHE = "com/egehew/emtra/render/DoorCheckCache";
	private static final String WORLD = "org/mtr/mapping/holder/ClientWorld";
	private static final String POS_ARG = "(Lorg/mtr/mapping/holder/BlockPos;)";
	private static final String DESC = "(Lorg/mtr/mapping/holder/Box;Lorg/mtr/mod/render/PositionAndRotation;D)Z";

	private DoorLoopPatch() {}

	public static boolean apply(ClassNode owner) {
		for (MethodNode m : owner.methods) {
			if (!m.name.equals("canOpenDoors") || !m.desc.equals(DESC) || (m.access & ACC_STATIC) == 0) continue;
			for (AbstractInsnNode i : m.instructions) {
				if (!(i instanceof MethodInsnNode call)) continue;
				if (call.owner.equals(CACHE) && (call.name.equals("beginMtr") || call.name.equals("beginFangsu") || call.name.equals("fangsuState"))) return true;
				if (call.owner.equals("com/fangsu/blockEntities/IPlatformDoor") && call.name.equals("isLocked")
						&& call.desc.equals("()Z")) return patchFangsu(owner, m, call);
			}
			// Match false, minX - 1, x <= maxX + 1. Reject different bounds/local layouts.
			AbstractInsnNode start = null;
			JumpInsnNode exit = null;
			MethodInsnNode entity = null;
			int writes = 0;
			for (AbstractInsnNode i : m.instructions) {
				if (i instanceof MethodInsnNode call) {
					if (call.owner.equals("org/mtr/mapping/holder/ClientWorld") && call.name.equals("getBlockEntity")
							&& call.desc.equals("(Lorg/mtr/mapping/holder/BlockPos;)Lorg/mtr/mapping/holder/BlockEntity;")) {
						if (entity != null) return false;
						entity = call;
					}
					if (call.name.equals("setDoorValue") && call.desc.equals("(D)V")) writes++;
				}
				if (!variable(i, ISTORE, 21)) continue;
				AbstractInsnNode n = next(i);
				if (!variable(n, DLOAD, 9) || !op(n = next(n), DCONST_1) || !op(n = next(n), DSUB)
						|| !variable(n = next(n), DSTORE, 22)) continue;
				start = n;
				if (!variable(n = next(n), DLOAD, 22) || !variable(n = next(n), DLOAD, 11)
						|| !op(n = next(n), DCONST_1) || !op(n = next(n), DADD) || !op(n = next(n), DCMPG)
						|| !(next(n) instanceof JumpInsnNode jump) || jump.getOpcode() != IFGT) return false;
				exit = jump;
			}
			if (start == null || exit == null || entity == null || writes != 1
					|| !variable(next(exit.label), ILOAD, 21) || m.instructions.indexOf(entity) <= m.instructions.indexOf(exit)
					|| m.instructions.indexOf(entity) >= m.instructions.indexOf(exit.label)) return false;
			// DLOADs 9..19 are MTR's transformed min/max pairs. Use its actual bounds, including addon transforms.
			for (int local = 9; local <= 19; local += 2) {
				AbstractInsnNode prev = start;
				while (prev != null && !variable(prev, DSTORE, local)) prev = prev.getPrevious();
				if (prev == null) return false;
			}
			InsnList lookup = new InsnList();
			for (int local = 9; local <= 19; local += 2) lookup.add(new VarInsnNode(DLOAD, local));
			lookup.add(new VarInsnNode(DLOAD, 2));
			lookup.add(new MethodInsnNode(INVOKESTATIC, CACHE, "beginMtr", "(DDDDDDD)I", false));
			lookup.add(new VarInsnNode(ISTORE, 21));
			lookup.add(new VarInsnNode(ILOAD, 21));
			lookup.add(new JumpInsnNode(IFGE, exit.label));
			lookup.add(new InsnNode(ICONST_0));
			lookup.add(new VarInsnNode(ISTORE, 21));
			m.instructions.insert(start, lookup);
			InsnList remember = new InsnList();
			remember.add(new InsnNode(DUP));
			remember.add(new MethodInsnNode(INVOKESTATIC, CACHE, "rememberDoor", "(Lorg/mtr/mapping/holder/BlockEntity;)V", false));
			m.instructions.insert(entity, remember);
			m.instructions.insert(next(exit.label), new MethodInsnNode(INVOKESTATIC, CACHE, "finishMtr", "(Z)Z", false));
			m.maxStack = Math.max(14, m.maxStack);
			return true;
		}
		return false;
	}

	/**
	 * FangSu replaces canOpenDoors and performs its own lock and animation updates in the loop.
	 * Cache the full bounding-box scan when its layout matches, keeping live lock checks and animations
	 * on cached door entities (and bypassing cache for Metropolis doors). Always also route the first
	 * state/entity probe through the per-block cache on misses.
	 */
	private static boolean patchFangsu(ClassNode owner, MethodNode method, MethodInsnNode lock) {
		MethodInsnNode state = null, entity = null;
		for (AbstractInsnNode i = method.instructions.getFirst(); i != lock; i = i.getNext()) {
			if (!(i instanceof MethodInsnNode call) || call.getOpcode() != INVOKEVIRTUAL || !call.owner.equals(WORLD)) continue;
			if (call.name.equals("getBlockState") && call.desc.equals(POS_ARG + "Lorg/mtr/mapping/holder/BlockState;")) {
				if (state != null) return false;
				state = call;
			} else if (call.name.equals("getBlockEntity") && call.desc.equals(POS_ARG + "Lorg/mtr/mapping/holder/BlockEntity;")) {
				if (state == null || entity != null) return false;
				entity = call;
			}
		}
		if (state == null || entity == null) return false;

		// Locate FangSu's outer loop bounds (locals 9..19, canOpenDoors in 21, x in 22) and door update hooks.
		AbstractInsnNode start = null;
		JumpInsnNode exit = null;
		FieldInsnNode radiusXZ = null, radiusY = null;
		MethodInsnNode mtrDoorEntity = null, fangsuAnimEntity = null, metroInvoke = null;
		int mtrWrites = 0, fangsuWrites = 0;
		for (AbstractInsnNode i : method.instructions) {
			if (i instanceof FieldInsnNode f && f.getOpcode() == GETSTATIC && f.desc.equals("I")) {
				if (f.name.equals("CHECK_DOOR_RADIUS_XZ") && radiusXZ == null) radiusXZ = f;
				else if (f.name.equals("CHECK_DOOR_RADIUS_Y") && radiusY == null) radiusY = f;
			}
			if (i instanceof MethodInsnNode call) {
				if (call.owner.equals(WORLD) && call.name.equals("getBlockEntity")
						&& call.desc.equals(POS_ARG + "Lorg/mtr/mapping/holder/BlockEntity;") && call != entity) {
					if (mtrDoorEntity == null) mtrDoorEntity = call;
					else if (fangsuAnimEntity == null) fangsuAnimEntity = call;
				} else if (call.name.equals("setDoorValue") && call.desc.equals("(D)V")) {
					mtrWrites++;
				} else if (call.owner.equals("com/fangsu/blockEntities/IPlatformDoor")
						&& call.name.equals("setDoorValue") && call.desc.equals("(F)V")) {
					fangsuWrites++;
				} else if (call.owner.equals("java/lang/reflect/Method") && call.name.equals("invoke")) {
					metroInvoke = call;
				}
			}
			if (!variable(i, ISTORE, 21)) continue;
			AbstractInsnNode n = next(i);
			if (!variable(n, DLOAD, 9)) continue;
			n = next(n);
			if (!(n instanceof FieldInsnNode fx) || fx.getOpcode() != GETSTATIC || !fx.name.equals("CHECK_DOOR_RADIUS_XZ")
					|| !op(n = next(n), I2D) || !op(n = next(n), DSUB) || !variable(n = next(n), DSTORE, 22)) continue;
			start = n;
			if (!variable(n = next(n), DLOAD, 22) || !variable(n = next(n), DLOAD, 11)) continue;
			n = next(n);
			if (!(n instanceof FieldInsnNode fx2) || fx2.getOpcode() != GETSTATIC || !fx2.name.equals("CHECK_DOOR_RADIUS_XZ")
					|| !op(n = next(n), I2D) || !op(n = next(n), DADD) || !op(n = next(n), DCMPG)
					|| !(next(n) instanceof JumpInsnNode jump) || jump.getOpcode() != IFGT) {
				start = null;
				continue;
			}
			exit = jump;
		}

		// Keep the original operand stack shape, including the ClientWorld receiver, for miss reads.
		method.instructions.set(state, cachedRead(state, "fangsuState"));
		method.instructions.set(entity, cachedRead(entity, "fangsuEntity"));

		boolean boxCached = false;
		if (start != null && exit != null && radiusXZ != null && radiusY != null
				&& mtrDoorEntity != null && fangsuAnimEntity != null
				&& mtrWrites == 1 && fangsuWrites == 1
				&& variable(next(exit.label), ILOAD, 21)) {
			boolean hasBounds = true;
			for (int local = 9; local <= 19; local += 2) {
				AbstractInsnNode prev = start;
				while (prev != null && !variable(prev, DSTORE, local)) prev = prev.getPrevious();
				if (prev == null) {
					hasBounds = false;
					break;
				}
			}
			int exitIdx = method.instructions.indexOf(exit);
			int endIdx = method.instructions.indexOf(exit.label);
			int lockIdx = method.instructions.indexOf(lock);
			int mtrIdx = method.instructions.indexOf(mtrDoorEntity);
			int fangsuIdx = method.instructions.indexOf(fangsuAnimEntity);
			if (hasBounds && lockIdx > exitIdx && lockIdx < endIdx
					&& mtrIdx > lockIdx && mtrIdx < endIdx
					&& fangsuIdx > mtrIdx && fangsuIdx < endIdx) {
				InsnList lookup = new InsnList();
				for (int local = 9; local <= 19; local += 2) lookup.add(new VarInsnNode(DLOAD, local));
				lookup.add(new FieldInsnNode(GETSTATIC, radiusXZ.owner, radiusXZ.name, radiusXZ.desc));
				lookup.add(new FieldInsnNode(GETSTATIC, radiusY.owner, radiusY.name, radiusY.desc));
				lookup.add(new VarInsnNode(DLOAD, 2));
				lookup.add(new MethodInsnNode(INVOKESTATIC, CACHE, "beginFangsu", "(DDDDDDIID)I", false));
				lookup.add(new VarInsnNode(ISTORE, 21));
				lookup.add(new VarInsnNode(ILOAD, 21));
				lookup.add(new JumpInsnNode(IFGE, exit.label));
				lookup.add(new InsnNode(ICONST_0));
				lookup.add(new VarInsnNode(ISTORE, 21));
				method.instructions.insert(start, lookup);

				InsnList recLock = new InsnList();
				recLock.add(new InsnNode(DUP));
				recLock.add(new MethodInsnNode(INVOKESTATIC, CACHE, "rememberFangsuLock", "(Z)V", false));
				method.instructions.insert(lock, recLock);

				InsnList recMtr = new InsnList();
				recMtr.add(new InsnNode(DUP));
				recMtr.add(new MethodInsnNode(INVOKESTATIC, CACHE, "rememberFangsuMtrDoor", "(Lorg/mtr/mapping/holder/BlockEntity;)V", false));
				method.instructions.insert(mtrDoorEntity, recMtr);

				InsnList recAnim = new InsnList();
				recAnim.add(new InsnNode(DUP));
				recAnim.add(new MethodInsnNode(INVOKESTATIC, CACHE, "rememberFangsuAnim", "(Lorg/mtr/mapping/holder/BlockEntity;)V", false));
				method.instructions.insert(fangsuAnimEntity, recAnim);

				if (metroInvoke != null) {
					method.instructions.insertBefore(metroInvoke, new MethodInsnNode(INVOKESTATIC, CACHE, "abortFangsu", "()V", false));
				}

				method.instructions.insert(next(exit.label), new MethodInsnNode(INVOKESTATIC, CACHE, "finishFangsu", "(Z)Z", false));
				method.maxStack = Math.max(16, method.maxStack);
				boxCached = true;
			}
		}
		System.out.println(boxCached
				? "[EMTRA] FangSu full doorway box cache enabled, live lock and animation checks preserved"
				: "[EMTRA] FangSu door block cache enabled, lock and animation checks preserved");
		return true;
	}

	private static MethodInsnNode cachedRead(MethodInsnNode call, String name) {
		return new MethodInsnNode(INVOKESTATIC, CACHE, name, "(L" + WORLD + ";" + call.desc.substring(1), false);
	}

	private static AbstractInsnNode next(AbstractInsnNode i) {
		do i = i.getNext(); while (i != null && i.getOpcode() < 0);
		return i;
	}

	private static boolean op(AbstractInsnNode i, int opcode) {
		return i != null && i.getOpcode() == opcode;
	}

	private static boolean variable(AbstractInsnNode i, int opcode, int index) {
		return i instanceof VarInsnNode v && v.getOpcode() == opcode && v.var == index;
	}
}
