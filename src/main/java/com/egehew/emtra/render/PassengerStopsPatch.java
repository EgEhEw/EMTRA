package com.egehew.emtra.render;

import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;

public final class PassengerStopsPatch {
	private PassengerStopsPatch() {}

	public static boolean apply(ClassNode target) {
		for (MethodNode method : target.methods) {
			if (!method.name.endsWith("fangsu$alignPassengerInterchanges")) continue;
			for (AbstractInsnNode n : method.instructions) {
				if (!(n instanceof MethodInsnNode stream) || stream.getOpcode() != INVOKEVIRTUAL
						|| !stream.owner.equals("org/mtr/libraries/it/unimi/dsi/fastutil/objects/ObjectArrayList")
						|| !stream.name.equals("stream") || !stream.desc.equals("()Ljava/util/stream/Stream;")) continue;
				if (!(stream.getNext() instanceof InvokeDynamicInsnNode predicate)
						|| !predicate.desc.equals("()Ljava/util/function/Predicate;")
						|| !(predicate.getNext() instanceof MethodInsnNode match) || match.getOpcode() != INVOKEINTERFACE
						|| !match.owner.equals("java/util/stream/Stream") || !match.name.equals("allMatch")
						|| !match.desc.equals("(Ljava/util/function/Predicate;)Z")) continue;
				method.instructions.remove(stream);
				method.instructions.set(match, new MethodInsnNode(INVOKESTATIC, "com/egehew/emtra/render/PassengerStops",
						"allMatch", "(Ljava/util/List;Ljava/util/function/Predicate;)Z", false));
				return true;
			}
		}
		return false;
	}
}
