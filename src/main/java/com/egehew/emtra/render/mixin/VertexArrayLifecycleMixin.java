package com.egehew.emtra.render.mixin;

import com.egehew.emtra.render.MtrInstancer;
import com.egehew.emtra.render.VertexArrayExt;
import org.mtr.mapping.render.batch.MaterialProperties;
import org.mtr.mapping.render.model.Mesh;
import org.mtr.mapping.render.object.VertexArray;
import org.mtr.mapping.render.object.VertexBuffer;
import org.mtr.mapping.render.vertex.VertexAttributeMapping;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Retains a mesh's VertexBuffer reference so MtrInstancer can build cached instanced VAOs and delete them on close. */
@Mixin(value = VertexArray.class, remap = false)
public abstract class VertexArrayLifecycleMixin implements VertexArrayExt {

	@Shadow private int id;
	@Unique private VertexBuffer emtra$vertexBuffer;

	@Inject(method = "<init>(Lorg/mtr/mapping/render/model/Mesh;Lorg/mtr/mapping/render/vertex/VertexAttributeMapping;)V",
			at = @At("TAIL"), require = 0, remap = false)
	private void emtra$captureMeshBuffer(Mesh mesh, VertexAttributeMapping mapping, CallbackInfo ci) {
		this.emtra$vertexBuffer = mesh == null ? null : mesh.vertexBuffer;
	}

	@Inject(method = "<init>(Lorg/mtr/mapping/render/object/VertexArray;Lorg/mtr/mapping/render/batch/MaterialProperties;)V",
			at = @At("TAIL"), require = 0, remap = false)
	private void emtra$copyMeshBuffer(VertexArray other, MaterialProperties materialProperties, CallbackInfo ci) {
		if ((Object) other instanceof VertexArrayExt ext) {
			this.emtra$vertexBuffer = ext.emtra$vertexBuffer();
		}
	}

	@Inject(method = "close()V",
			at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/GL33;glDeleteVertexArrays(I)V", remap = false),
			require = 0, remap = false)
	private void emtra$deleteCachedInstancedVaos(CallbackInfo ci) {
		if (this.id != 0) {
			MtrInstancer.onVaoDeleted(this.id);
		}
	}

	@Override
	public VertexBuffer emtra$vertexBuffer() {
		return this.emtra$vertexBuffer;
	}
}
