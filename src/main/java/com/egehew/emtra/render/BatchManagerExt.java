package com.egehew.emtra.render;

import org.mtr.mapping.render.batch.MaterialProperties;
import org.mtr.mapping.render.object.VertexArray;
import org.mtr.mapping.render.vertex.VertexAttributeState;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Constructor;
import java.util.List;

public interface BatchManagerExt {
	@SuppressWarnings("rawtypes")
	List emtra$batchList(MaterialProperties materialProperties);

	final class RenderCalls {
		private static MethodHandle ctor;
		private static boolean failed;

		public static Object create(VertexArray va, VertexAttributeState state) {
			if (failed) return null;
			try {
				if (ctor == null) {
					Class<?> cls = Class.forName("org.mtr.mapping.render.batch.BatchManager$RenderCall");
					Constructor<?> c = cls.getDeclaredConstructor(VertexArray.class, VertexAttributeState.class);
					c.setAccessible(true);
					ctor = MethodHandles.lookup().unreflectConstructor(c);
				}
				return ctor.invoke(va, state);
			} catch (Throwable ignored) {
				failed = true;
				return null;
			}
		}

		private RenderCalls() {}
	}
}
