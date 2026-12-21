package com.egehew.emtra.render;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * Prevents JCM's {@code RenderVehiclesMixin.jsblock$playCulledVehicleMotorSound} from duplicating
 * culled vehicle motor sound updates at full render FPS across the entire map while EMTRA's
 * {@link com.egehew.emtra.sound.HiddenVehicleSounds} is active (which updates both motor and door
 * sounds for culled cars within hearing range at Minecraft's 20 Hz audio cadence).
 * <p>
 * If {@code HiddenVehicleSounds} ever disables itself, the inserted guard falls straight through
 * to JCM's original handler.
 */
public final class JcmCulledSoundPatch {

	private static final String JCM_MIXIN = "com.lx862.jcm.mixin.mtrpatch.RenderVehiclesMixin";
	private static final String JCM_CALLBACK_SUFFIX = "jsblock$playCulledVehicleMotorSound";
	private static final String GUARD_OWNER = "com/egehew/emtra/sound/HiddenVehicleSounds";
	private static final String GUARD_METHOD = "handlesCulledMotorSounds";

	private JcmCulledSoundPatch() {
	}

	/** @return true if JCM's duplicate culled motor sound handler was found and guarded */
	public static boolean apply(ClassNode targetClass) {
		if (targetClass == null || targetClass.methods == null) {
			return false;
		}
		boolean patched = false;
		for (final MethodNode method : targetClass.methods) {
			if (!method.name.endsWith(JCM_CALLBACK_SUFFIX) || !method.desc.endsWith(")V")) {
				continue;
			}
			if (!JCM_MIXIN.equals(MixinOrigin.of(method))) {
				continue;
			}
			if (alreadyPatched(method)) {
				patched = true;
				continue;
			}
			final InsnList guard = new InsnList();
			final LabelNode proceed = new LabelNode();
			guard.add(new MethodInsnNode(Opcodes.INVOKESTATIC, GUARD_OWNER, GUARD_METHOD, "()Z", false));
			guard.add(new JumpInsnNode(Opcodes.IFEQ, proceed));
			guard.add(new InsnNode(Opcodes.RETURN));
			guard.add(proceed);
			guard.add(new FrameNode(Opcodes.F_SAME, 0, null, 0, null));
			method.instructions.insert(guard);
			method.maxStack = Math.max(method.maxStack, 1);
			patched = true;
		}
		return patched;
	}

	private static boolean alreadyPatched(MethodNode method) {
		for (final AbstractInsnNode insn : method.instructions) {
			if (insn instanceof MethodInsnNode call
					&& GUARD_OWNER.equals(call.owner)
					&& GUARD_METHOD.equals(call.name)) {
				return true;
			}
		}
		return false;
	}
}
