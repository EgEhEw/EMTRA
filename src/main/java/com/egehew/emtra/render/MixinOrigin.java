package com.egehew.emtra.render;

import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.MethodNode;

final class MixinOrigin {
	private MixinOrigin() {}

	static String of(MethodNode method) {
		if (method.visibleAnnotations != null) {
			for (final AnnotationNode annotation : method.visibleAnnotations) {
				if ("Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;".equals(annotation.desc)
						&& annotation.values != null) {
					for (int i = 0; i + 1 < annotation.values.size(); i += 2) {
						if ("mixin".equals(annotation.values.get(i))) {
							return String.valueOf(annotation.values.get(i + 1));
						}
					}
				}
			}
		}
		return "";
	}
}
