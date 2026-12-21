package com.egehew.emtra.render;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import org.objectweb.asm.tree.*;

import static org.objectweb.asm.Opcodes.*;

/** Optional Metropolis 0.7.3 return hook. Only inspect methods already merged by Mixin. */
public final class MetropolisDoorPatch {
	private static final String CACHE = "com/egehew/emtra/render/DoorCheckCache";
	private static final String CALLBACK = "org/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable";
	private static final String ARGS = "(Lorg/mtr/mapping/holder/Box;Lorg/mtr/mod/render/PositionAndRotation;D";
	private static final String FAST = "emtra$metropolisDoors";

	private MetropolisDoorPatch() {}

	public static boolean apply(ClassNode owner) {
		MethodNode handler = null, scan = null;
		for (MethodNode m : owner.methods) {
			if (m.name.equals(FAST)) return false;
			if ((m.access & ACC_STATIC) == 0) continue;
			if (m.name.equals("canOpenDoors") && m.desc.equals(ARGS + ")Z")) scan = m;
			if (m.name.endsWith("$met$InjectPlatformDetection") && m.desc.equals(ARGS + "L" + CALLBACK + ";)V")) {
				if (handler != null) return false;
				handler = m;
			}
		}
		if (handler == null || scan == null || !handler.tryCatchBlocks.isEmpty()) return false;
		if (!"team.dovecotmc.old.metropolis.mixins.MixinRenderVehicleHelper".equals(MixinOrigin.of(handler))) return false;
		if (!radius(owner, "CHECK_DOOR_RADIUS_XZ", 1) || !radius(owner, "CHECK_DOOR_RADIUS_Y", 2)) return false;
		MethodNode direct = copyScan(handler);
		if (direct == null) return false;

		// Only bypass a final, isolated cancellable RETURN injection. Keep the original path
		// for disabled optimizations and leave all earlier return hooks in their original order.
		List<AbstractInsnNode> code = instructions(scan);
		int i = code.size() - 21;
		if (!matches(code, i, DUP, ISTORE, NEW, DUP, LDC, ICONST_1, ILOAD, INVOKESPECIAL, ASTORE,
				ALOAD, ALOAD, DLOAD, ALOAD, INVOKESTATIC, ALOAD, INVOKEVIRTUAL, IFEQ, ALOAD, INVOKEVIRTUAL, IRETURN, IRETURN)
				|| !((TypeInsnNode) code.get(i + 2)).desc.equals(CALLBACK)
				|| !call(code, i + 7, CALLBACK, "<init>", "(Ljava/lang/String;ZZ)V")
				|| !call(code, i + 13, owner.name, handler.name, handler.desc)
				|| !call(code, i + 15, CALLBACK, "isCancelled", "()Z")
				|| !call(code, i + 18, CALLBACK, "getReturnValueZ", "()Z")
				|| target(code, i + 16) != code.get(i + 20)) return false;
		int local = var(code, i + 1);
		for (int k : new int[]{6, 8, 12, 14, 17}) if (var(code, i + k) != local) return false;
		if (var(code, i + 9) != 0 || var(code, i + 10) != 1 || var(code, i + 11) != 2) return false;

		InsnList fast = new InsnList();
		LabelNode original = new LabelNode();
		fast.add(new FieldInsnNode(GETSTATIC, "com/egehew/emtra/render/EmtraClientConfig", "RENDER_OPTIMIZATIONS", "Z"));
		fast.add(new JumpInsnNode(IFEQ, original));
		fast.add(new VarInsnNode(ISTORE, local));
		fast.add(new VarInsnNode(ALOAD, 0));
		fast.add(new VarInsnNode(ALOAD, 1));
		fast.add(new VarInsnNode(DLOAD, 2));
		fast.add(new VarInsnNode(ILOAD, local));
		fast.add(new MethodInsnNode(INVOKESTATIC, owner.name, FAST, direct.desc, false));
		fast.add(new InsnNode(IRETURN));
		fast.add(original);
		scan.instructions.insertBefore(code.get(i), fast);
		owner.methods.add(direct);
		System.out.println("[EMTRA] Metropolis platform cache and direct door check enabled");
		return true;
	}

	/** Preserve the add-on's own transforms, platform detection and every setOpenState call.
	 * Replace only the callback argument and its final Boolean OR with primitive booleans. */
	private static MethodNode copyScan(MethodNode handler) {
		List<AbstractInsnNode> c = instructions(handler);
		int end = c.size() - 14;
		if (end < 7 || !matches(c, 0, INVOKESTATIC, INVOKEVIRTUAL, ASTORE, ALOAD, IFNONNULL, RETURN)
				|| var(c, 2) != 5 || var(c, 3) != 5 || target(c, 4) != c.get(6)
				|| !matches(c, end, ALOAD, ILOAD, IFNE, ALOAD, INVOKEVIRTUAL, CHECKCAST, INVOKEVIRTUAL,
						IFEQ, ICONST_1, GOTO, ICONST_0, INVOKESTATIC, INVOKEVIRTUAL, RETURN)
				|| var(c, end) != 4 || var(c, end + 1) != 22 || var(c, end + 3) != 4
				|| target(c, end + 2) != c.get(end + 8) || target(c, end + 7) != c.get(end + 10)
				|| target(c, end + 9) != c.get(end + 11)
				|| !call(c, end + 4, CALLBACK, "getReturnValue", "()Ljava/lang/Object;")
				|| !call(c, end + 6, "java/lang/Boolean", "booleanValue", "()Z")
				|| !call(c, end + 11, "java/lang/Boolean", "valueOf", "(Z)Ljava/lang/Boolean;")
				|| !call(c, end + 12, CALLBACK, "setReturnValue", "(Ljava/lang/Object;)V")) return null;

		int start = -1, writes = 0, bounds = 0;
		for (int i = 6; i < end; i++) {
			AbstractInsnNode n = c.get(i);
			if (n instanceof VarInsnNode v && v.var == 4 || n.getOpcode() == RETURN) return null;
			if (n instanceof JumpInsnNode) {
				int dest = c.indexOf(target(c, i));
				if (dest < 6 || dest > end) return null;
			}
			if (n instanceof TableSwitchInsnNode || n instanceof LookupSwitchInsnNode) return null;
			if (n instanceof MethodInsnNode m && m.name.equals("setOpenState")
					&& m.owner.equals("team/dovecotmc/old/metropolis/block/interfaces/IBlockMTRPlatformDoor")) writes++;
			if (n.getOpcode() == DSTORE && var(c, i) == 10 + 2 * bounds && bounds < 6) bounds++;
			if (matches(c, i, ICONST_0, ISTORE, DLOAD) && var(c, i + 1) == 22) start = i + 2;
		}
		if (start < 0 || writes != 1 || bounds != 6 || !matches(c, end - 5, DLOAD, DCONST_1, DADD, DSTORE, GOTO)) return null;
		for (int axis = 0; axis < 3; axis++) {
			int i = start + axis * 12;
			if (!matches(c, i, DLOAD, GETSTATIC, I2D, DSUB, DSTORE, DLOAD, DLOAD, GETSTATIC, I2D, DADD, DCMPG, IFGT)
					|| var(c, i) != 10 + axis * 4 || var(c, i + 6) != 12 + axis * 4
					|| var(c, i + 4) != 23 + axis * 2 || var(c, i + 5) != 23 + axis * 2) return null;
			String field = axis == 1 ? "CHECK_DOOR_RADIUS_Y" : "CHECK_DOOR_RADIUS_XZ";
			for (int k : new int[]{1, 7}) if (!((FieldInsnNode) c.get(i + k)).name.equals(field)) return null;
			int step = end - 5 * (axis + 1);
			if (!matches(c, step, DLOAD, DCONST_1, DADD, DSTORE, GOTO) || var(c, step) != 23 + axis * 2
					|| var(c, step + 3) != var(c, step) || target(c, step + 4) != c.get(i + 5)
					|| target(c, i + 11) != c.get(step + 5)) return null;
		}

		MethodNode copy = new MethodNode(ACC_PRIVATE | ACC_STATIC | ACC_SYNTHETIC, FAST, ARGS + "Z)Z", null, null);
		InsnList out = copy.instructions;
		var labels = new IdentityHashMap<LabelNode, LabelNode>();
		for (AbstractInsnNode n : handler.instructions) if (n instanceof LabelNode label) labels.put(label, new LabelNode());
		for (AbstractInsnNode n : handler.instructions) {
			if (n == c.get(end)) break;
			if (n == c.get(start)) {
				LabelNode miss = new LabelNode();
				out.add(new VarInsnNode(ALOAD, 5));
				for (int slot = 10; slot <= 20; slot += 2) out.add(new VarInsnNode(DLOAD, slot));
				out.add(new MethodInsnNode(INVOKESTATIC, CACHE, "metroEmpty", "(Lorg/mtr/mapping/holder/ClientWorld;DDDDDD)Z", false));
				out.add(new JumpInsnNode(IFEQ, miss));
				out.add(new VarInsnNode(ILOAD, 4));
				out.add(new InsnNode(IRETURN));
				out.add(miss);
			}
			if (n == c.get(5)) {
				out.add(new VarInsnNode(ILOAD, 4));
				out.add(new InsnNode(IRETURN));
			} else if (n.getOpcode() >= 0 || n instanceof LabelNode) out.add(n.clone(labels));
		}
		out.add(new VarInsnNode(ILOAD, 22));
		out.add(new InsnNode(DUP));
		out.add(new MethodInsnNode(INVOKESTATIC, CACHE, "finishMetro", "(Z)V", false));
		out.add(new VarInsnNode(ILOAD, 4));
		out.add(new InsnNode(IOR));
		out.add(new InsnNode(IRETURN));
		copy.maxLocals = handler.maxLocals;
		copy.maxStack = Math.max(13, handler.maxStack);
		return copy;
	}

	private static boolean radius(ClassNode owner, String name, int value) {
		return owner.fields.stream().anyMatch(f -> f.name.equals(name) && Integer.valueOf(value).equals(f.value)
				&& (f.access & (ACC_STATIC | ACC_FINAL)) == (ACC_STATIC | ACC_FINAL));
	}

	private static List<AbstractInsnNode> instructions(MethodNode m) {
		List<AbstractInsnNode> result = new ArrayList<>();
		for (AbstractInsnNode n : m.instructions) if (n.getOpcode() >= 0) result.add(n);
		return result;
	}

	private static boolean matches(List<AbstractInsnNode> c, int i, int... ops) {
		if (i < 0 || i + ops.length > c.size()) return false;
		for (int op : ops) if (c.get(i++).getOpcode() != op) return false;
		return true;
	}

	private static int var(List<AbstractInsnNode> c, int i) {
		return ((VarInsnNode) c.get(i)).var;
	}

	private static AbstractInsnNode target(List<AbstractInsnNode> c, int i) {
		AbstractInsnNode n = ((JumpInsnNode) c.get(i)).label;
		while (n != null && n.getOpcode() < 0) n = n.getNext();
		return n;
	}

	private static boolean call(List<AbstractInsnNode> c, int i, String owner, String name, String desc) {
		return c.get(i) instanceof MethodInsnNode m && m.owner.equals(owner) && m.name.equals(name) && m.desc.equals(desc);
	}
}
