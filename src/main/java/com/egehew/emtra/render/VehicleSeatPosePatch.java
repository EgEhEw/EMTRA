package com.egehew.emtra.render;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.Set;

public final class VehicleSeatPosePatch {
	private static final Set<String> ANIMATE = Set.of("setupAnim", "m_6973_", "setAngles", "method_17087");
	private static final Set<String> RIDING = Set.of("riding", "f_102609_", "field_3449");

	private VehicleSeatPosePatch() {
	}

	public static boolean apply(ClassNode model) {
		for (var method : model.methods) {
			if (!ANIMATE.contains(method.name) || !method.desc.endsWith(";FFFFF)V")) continue;
			for (var instruction : method.instructions) {
				if (!(instruction instanceof FieldInsnNode field) || field.getOpcode() != Opcodes.GETFIELD
						|| !field.desc.equals("Z") || !RIDING.contains(field.name)) continue;

				// Use the vanilla mounted leg animation for EMTRA riders as well as vanilla passengers.
				InsnList seated = new InsnList();
				seated.add(new VarInsnNode(Opcodes.ALOAD, 1));
				seated.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "com/egehew/emtra/render/VehicleSeats",
						"isSeatedPlayer", "(Ljava/lang/Object;)Z", false));
				seated.add(new InsnNode(Opcodes.IOR));
				method.instructions.insert(field, seated);
				method.maxStack = Math.max(method.maxStack, 2);
				return true;
			}
		}
		return false;
	}
}
