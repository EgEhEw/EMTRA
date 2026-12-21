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
				if (call.owner.equals(CACHE) && (call.name.equals("beginMtr") || call.name.equals("fangsuState"))) return true;
				if (call.owner.equals("com/fangsu/blockEntities/IPlatformDoor") && call.name.equals("isLocked")
						&& call.desc.equals("()Z")) return patchFangsu(m, call);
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
	 * Cache only the first state/entity probe. The subsequent door reads and all writes stay live.
	 */
	private static boolean patchFangsu(MethodNode method, MethodInsnNode lock) {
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
		// Keep the original operand stack shape, including the ClientWorld receiver.
		method.instructions.set(state, cachedRead(state, "fangsuState"));
		method.instructions.set(entity, cachedRead(entity, "fangsuEntity"));
		System.out.println("[EMTRA] FangSu door block cache enabled, lock and animation checks preserved");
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
