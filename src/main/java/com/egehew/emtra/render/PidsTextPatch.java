package com.egehew.emtra.render;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.Map;

/**
 * Uses the runtime Minecraft names from MTR's text drawing methods ({@code String}, {@code MutableText},
 * and {@code OrderedText}). Each font call and its arguments are preserved while routing world text into
 * {@code GraphicsHolder.vertexConsumerProvider} instead of allocating a temporary immediate buffer and
 * flushing the GPU on every text line or PIDS board.
 */
public final class PidsTextPatch {

	private static final String STRING_DESC = "(Ljava/lang/String;IIIZI)V";
	private static final String MUTABLE_DESC = "(Lorg/mtr/mapping/holder/MutableText;IIIZI)V";
	private static final String ORDERED_DESC = "(Lorg/mtr/mapping/holder/OrderedText;IIIZI)V";
	private static final String BRIDGE = "emtra$drawPidsText";
	private static final String CAN_BATCH = "emtra$canBatchWorldText";
	private static final String CAN_BATCH_DESC = "()Z";

	private PidsTextPatch() {
	}

	public static boolean apply(ClassNode holder) {
		final FieldNode matrix = field(holder, "matrixStack");
		final FieldNode gui = field(holder, "drawContext");
		final FieldNode buffer = field(holder, "vertexConsumerProvider");
		if (matrix == null || gui == null || buffer == null) {
			return false;
		}
		final boolean okString = patchOverload(holder, matrix, gui, buffer, STRING_DESC, true);
		final boolean okMutable = patchOverload(holder, matrix, gui, buffer, MUTABLE_DESC, false);
		final boolean okOrdered = patchOverload(holder, matrix, gui, buffer, ORDERED_DESC, false);
		if (okString && okMutable && okOrdered) {
			patchCanBatch(holder, matrix, gui, buffer);
		}
		return okString || okMutable || okOrdered;
	}

	private static boolean patchOverload(ClassNode holder, FieldNode matrix, FieldNode gui, FieldNode buffer, String desc, boolean stringArg) {
		final MethodNode draw = method(holder, "drawText", desc);
		final MethodNode bridge = method(holder, BRIDGE, desc);
		if (draw == null || bridge == null) {
			return false;
		}

		final MethodInsnNode font = findFontCall(draw, buffer.desc, stringArg);
		if (font == null || font.getNext() == null || font.getNext().getOpcode() != Opcodes.POP) {
			return false;
		}
		final VarInsnNode store = findBufferStore(font);
		if (store == null || store.var != 7) {
			return false;
		}

		final InsnList code = new InsnList();
		final LabelNode fallback = new LabelNode();
		checkField(code, holder, matrix, Opcodes.IFNULL, fallback);
		checkField(code, holder, gui, Opcodes.IFNONNULL, fallback);
		checkField(code, holder, buffer, Opcodes.IFNULL, fallback);
		readField(code, holder, buffer);
		code.add(new VarInsnNode(Opcodes.ASTORE, store.var));

		boolean loadsBuffer = false;
		for (AbstractInsnNode insn = store.getNext(); insn != font.getNext(); insn = insn.getNext()) {
			// Only copy the straight-line font call and its arguments. Preserve the bridge on other layouts.
			if (insn.getOpcode() < 0) {
				continue;
			}
			if (insn instanceof JumpInsnNode) {
				return false;
			}
			if (insn instanceof VarInsnNode local) {
				if (local.getOpcode() < Opcodes.ILOAD || local.getOpcode() > Opcodes.ALOAD || local.var > store.var) {
					return false;
				}
				loadsBuffer |= local.var == store.var && local.getOpcode() == Opcodes.ALOAD;
			}
			code.add(insn.clone(Map.of()));
		}
		if (!loadsBuffer) {
			return false;
		}
		code.add(new InsnNode(Opcodes.POP));
		code.add(new InsnNode(Opcodes.RETURN));

		code.add(fallback);
		code.add(new FrameNode(Opcodes.F_SAME, 0, null, 0, null));
		code.add(new VarInsnNode(Opcodes.ALOAD, 0));
		code.add(new VarInsnNode(Opcodes.ALOAD, 1));
		for (int i = 2; i <= 6; i++) {
			code.add(new VarInsnNode(Opcodes.ILOAD, i));
		}
		code.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, holder.name, draw.name, draw.desc, false));
		code.add(new InsnNode(Opcodes.RETURN));

		bridge.instructions = code;
		bridge.tryCatchBlocks.clear();
		bridge.localVariables = null;
		bridge.maxStack = Math.max(draw.maxStack, 12);
		bridge.maxLocals = store.var + 1;
		return true;
	}

	private static void patchCanBatch(ClassNode holder, FieldNode matrix, FieldNode gui, FieldNode buffer) {
		final MethodNode method = method(holder, CAN_BATCH, CAN_BATCH_DESC);
		if (method == null) {
			return;
		}
		final InsnList code = new InsnList();
		final LabelNode nope = new LabelNode();
		checkField(code, holder, matrix, Opcodes.IFNULL, nope);
		checkField(code, holder, gui, Opcodes.IFNONNULL, nope);
		checkField(code, holder, buffer, Opcodes.IFNULL, nope);
		code.add(new InsnNode(Opcodes.ICONST_1));
		code.add(new InsnNode(Opcodes.IRETURN));
		code.add(nope);
		code.add(new FrameNode(Opcodes.F_SAME, 0, null, 0, null));
		code.add(new InsnNode(Opcodes.ICONST_0));
		code.add(new InsnNode(Opcodes.IRETURN));

		method.instructions = code;
		method.tryCatchBlocks.clear();
		method.localVariables = null;
		method.maxStack = 1;
		method.maxLocals = 1;
	}

	private static MethodInsnNode findFontCall(MethodNode draw, String bufferDesc, boolean stringArg) {
		MethodInsnNode result = null;
		for (final AbstractInsnNode insn : draw.instructions) {
			if (insn instanceof MethodInsnNode call && call.getOpcode() == Opcodes.INVOKEVIRTUAL
					&& Type.getReturnType(call.desc).equals(Type.INT_TYPE)) {
				final Type[] args = Type.getArgumentTypes(call.desc);
				if (args.length < 7 || args[0].getSort() != Type.OBJECT) {
					continue;
				}
				final boolean isString = "Ljava/lang/String;".equals(args[0].getDescriptor());
				if (isString != stringArg) {
					continue;
				}
				if (args[1].equals(Type.FLOAT_TYPE) && args[2].equals(Type.FLOAT_TYPE)
						&& args[3].equals(Type.INT_TYPE) && args[4].equals(Type.BOOLEAN_TYPE)
						&& "Lorg/joml/Matrix4f;".equals(args[5].getDescriptor())
						&& bufferDesc.equals(args[6].getDescriptor())) {
					if (result != null) {
						return null;
					}
					result = call;
				}
			}
		}
		return result;
	}

	private static VarInsnNode findBufferStore(MethodInsnNode font) {
		for (AbstractInsnNode insn = font.getPrevious(); insn != null; insn = insn.getPrevious()) {
			if (insn instanceof VarInsnNode local && local.getOpcode() == Opcodes.ASTORE) {
				return local;
			}
			if (insn instanceof JumpInsnNode) {
				return null;
			}
		}
		return null;
	}

	private static FieldNode field(ClassNode holder, String name) {
		return holder.fields.stream().filter(field -> field.name.equals(name) && field.desc.startsWith("L")).findFirst().orElse(null);
	}

	private static MethodNode method(ClassNode holder, String name, String desc) {
		return holder.methods.stream().filter(method -> method.name.equals(name) && method.desc.equals(desc)).findFirst().orElse(null);
	}

	private static void checkField(InsnList code, ClassNode holder, FieldNode field, int opcode, LabelNode fallback) {
		readField(code, holder, field);
		code.add(new JumpInsnNode(opcode, fallback));
	}

	private static void readField(InsnList code, ClassNode holder, FieldNode field) {
		code.add(new VarInsnNode(Opcodes.ALOAD, 0));
		code.add(new FieldInsnNode(Opcodes.GETFIELD, holder.name, field.name, field.desc));
	}
}
