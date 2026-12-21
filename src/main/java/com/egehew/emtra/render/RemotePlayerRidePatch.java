package com.egehew.emtra.render;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.ArrayList;
import java.util.List;

/**
 * Cross-loader ASM patch for Minecraft's {@code RemotePlayer} / {@code OtherClientPlayerEntity}.
 * <p>
 * When a remote player rides a moving MTR vehicle:
 * <ol>
 *   <li>Syncs {@code xo/yo/zo} to {@code getX()/getY()/getZ()} at the end of {@code aiStep()} so
 *       {@code LivingEntity.tick()} does not twist {@code yBodyRot} along the train's travel vector.</li>
 *   <li>Replaces {@code calculateEntityAnimation(false)} in {@code tick()} with
 *       {@code updateWalkAnimation(localStep)} driven by car-local motion (or {@code 0} when standing/seated)
 *       instead of world-space train speed.</li>
 * </ol>
 */
public final class RemotePlayerRidePatch {
	private static final String MOTION = "com/egehew/emtra/render/VehicleRiderMotion";

	private RemotePlayerRidePatch() {
	}

	private record Names(
			String tick, String aiStep,
			String getUuid, String getX, String getY, String getZ,
			String xo, String yo, String zo,
			String calcAnim, String updateWalk) {
	}

	public static boolean apply(ClassNode target) {
		Names names = resolveNames(target);
		if (names == null) return false;

		MethodNode aiStep = findMethod(target, names.aiStep, "()V");
		MethodNode tick = findMethod(target, names.tick, "()V");
		if (aiStep == null || tick == null) return false;

		// Idempotency guard
		if (alreadyPatched(tick)) return true;

		MethodInsnNode calcCall = findCalcAnimCall(tick, names.calcAnim);
		if (calcCall == null) return false;

		patchAiStep(target.name, aiStep, names);
		patchTick(target.name, tick, calcCall, names);
		return true;
	}

	private static Names resolveNames(ClassNode target) {
		if ("net/minecraft/class_745".equals(target.name)) {
			// Fabric Intermediary (1.20.1 & 1.20.4)
			return new Names("method_5773", "method_6007",
					"method_5667", "method_23317", "method_23318", "method_23321",
					"field_6014", "field_6036", "field_5969",
					"method_29242", "method_48565");
		}
		if ("net/minecraft/client/network/OtherClientPlayerEntity".equals(target.name)) {
			// Fabric Yarn (dev)
			return new Names("tick", "tickMovement",
					"getUuid", "getX", "getY", "getZ",
					"prevX", "prevY", "prevZ",
					"updateLimbs", "updateLimbs");
		}
		if ("net/minecraft/client/player/RemotePlayer".equals(target.name)) {
			if (findMethod(target, "m_8119_", "()V") != null) {
				// Forge SRG (1.20.1 & 1.20.4)
				return new Names("m_8119_", "m_8107_",
						"m_20148_", "m_20185_", "m_20186_", "m_20189_",
						"f_19854_", "f_19855_", "f_19856_",
						"m_267651_", "m_267689_");
			}
			// Mojmap (dev / NeoForge)
			return new Names("tick", "aiStep",
					"getUUID", "getX", "getY", "getZ",
					"xo", "yo", "zo",
					"calculateEntityAnimation", "updateWalkAnimation");
		}
		return null;
	}

	private static MethodNode findMethod(ClassNode owner, String name, String desc) {
		for (MethodNode m : owner.methods) {
			if (name.equals(m.name) && desc.equals(m.desc)) return m;
		}
		return null;
	}

	private static boolean alreadyPatched(MethodNode tick) {
		for (AbstractInsnNode insn : tick.instructions) {
			if (insn instanceof MethodInsnNode call && MOTION.equals(call.owner)) return true;
		}
		return false;
	}

	private static MethodInsnNode findCalcAnimCall(MethodNode tick, String calcAnim) {
		for (AbstractInsnNode insn : tick.instructions) {
			if (insn instanceof MethodInsnNode call
					&& call.getOpcode() == Opcodes.INVOKEVIRTUAL
					&& calcAnim.equals(call.name)
					&& "(Z)V".equals(call.desc)) {
				return call;
			}
		}
		return null;
	}

	private static void patchAiStep(String owner, MethodNode aiStep, Names n) {
		List<AbstractInsnNode> returns = new ArrayList<>();
		for (AbstractInsnNode insn : aiStep.instructions) {
			if (insn.getOpcode() == Opcodes.RETURN) returns.add(insn);
		}
		for (AbstractInsnNode ret : returns) {
			LabelNode skip = new LabelNode();
			InsnList sync = new InsnList();
			sync.add(new VarInsnNode(Opcodes.ALOAD, 0));
			sync.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, owner, n.getUuid, "()Ljava/util/UUID;", false));
			sync.add(new MethodInsnNode(Opcodes.INVOKESTATIC, MOTION, "isRiding", "(Ljava/util/UUID;)Z", false));
			sync.add(new JumpInsnNode(Opcodes.IFEQ, skip));

			sync.add(new VarInsnNode(Opcodes.ALOAD, 0));
			sync.add(new VarInsnNode(Opcodes.ALOAD, 0));
			sync.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, owner, n.getX, "()D", false));
			sync.add(new FieldInsnNode(Opcodes.PUTFIELD, owner, n.xo, "D"));

			sync.add(new VarInsnNode(Opcodes.ALOAD, 0));
			sync.add(new VarInsnNode(Opcodes.ALOAD, 0));
			sync.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, owner, n.getY, "()D", false));
			sync.add(new FieldInsnNode(Opcodes.PUTFIELD, owner, n.yo, "D"));

			sync.add(new VarInsnNode(Opcodes.ALOAD, 0));
			sync.add(new VarInsnNode(Opcodes.ALOAD, 0));
			sync.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, owner, n.getZ, "()D", false));
			sync.add(new FieldInsnNode(Opcodes.PUTFIELD, owner, n.zo, "D"));

			sync.add(skip);
			aiStep.instructions.insertBefore(ret, sync);
		}
		aiStep.maxStack = Math.max(aiStep.maxStack, 3);
	}

	private static void patchTick(String owner, MethodNode tick, MethodInsnNode calcCall, Names n) {
		int flagSlot = Math.max(tick.maxLocals, 1);
		LabelNode vanilla = new LabelNode();
		LabelNode done = new LabelNode();

		// Stack before calcCall: [RemotePlayer, boolean]
		InsnList before = new InsnList();
		before.add(new VarInsnNode(Opcodes.ISTORE, flagSlot));
		before.add(new InsnNode(Opcodes.DUP));
		before.add(new InsnNode(Opcodes.DUP));
		before.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, owner, n.getUuid, "()Ljava/util/UUID;", false));
		before.add(new MethodInsnNode(Opcodes.INVOKESTATIC, MOTION, "tickRemotePlayer",
				"(Ljava/lang/Object;Ljava/util/UUID;)F", false));
		before.add(new InsnNode(Opcodes.DUP));
		before.add(new InsnNode(Opcodes.FCONST_0));
		before.add(new InsnNode(Opcodes.FCMPL));
		before.add(new JumpInsnNode(Opcodes.IFLT, vanilla));
		before.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, owner, n.updateWalk, "(F)V", false));
		before.add(new JumpInsnNode(Opcodes.GOTO, done));
		before.add(vanilla);
		before.add(new InsnNode(Opcodes.POP));
		before.add(new VarInsnNode(Opcodes.ILOAD, flagSlot));

		tick.instructions.insertBefore(calcCall, before);
		tick.instructions.insert(calcCall, done);
		tick.maxStack = Math.max(tick.maxStack, 4);
		tick.maxLocals = Math.max(tick.maxLocals, flagSlot + 1);
	}
}
