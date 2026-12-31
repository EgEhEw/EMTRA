import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;

import java.io.IOException;
import java.util.List;

/** Check the compiled redirect against the supplied JCM without launching Minecraft. */
public final class JcmTextChecks {
    private static ClassNode read(String name) throws IOException {
        var node = new ClassNode();
        new ClassReader(name).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return node;
    }

    private static Object value(AnnotationNode node, String key) {
        for (int i = 0; i < node.values.size(); i += 2) {
            if (key.equals(node.values.get(i))) return node.values.get(i + 1);
        }
        throw new AssertionError("Missing annotation field " + key);
    }

    public static void main(String[] args) throws IOException {
        var mixin = read("com.egehew.emtra.render.mixin.JcmTextComponentMixin");
        var handler = mixin.methods.stream().filter(m -> m.name.equals("emtra$cachedTextWidth")).findFirst().orElseThrow();
        var redirect = handler.visibleAnnotations.stream().filter(a -> a.desc.endsWith("/Redirect;")).findFirst().orElseThrow();
        var selectors = (List<?>) value(redirect, "method");
        var target = value((AnnotationNode) value(redirect, "at"), "target");
        var component = read("com.lx862.jcm.mod.data.pids.preset.components.base.TextComponent");
        int matches = 0;
        for (var method : component.methods) {
            if (!selectors.contains(method.name + method.desc)) continue;
            for (var instruction : method.instructions) {
                if (instruction instanceof MethodInsnNode call && call.getOpcode() == Opcodes.INVOKESTATIC
                        && target.equals("L" + call.owner + ";" + call.name + call.desc)
                        && handler.desc.equals(call.desc)) matches++;
            }
        }
        if (matches != 1) throw new AssertionError("Expected one JCM text width call, found " + matches);
        System.out.println("JCM PIDS text width redirect matched one call");
    }
}
