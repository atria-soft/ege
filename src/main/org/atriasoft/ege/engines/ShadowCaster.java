package org.atriasoft.ege.engines;

import org.atriasoft.ege.shadow.ShadowDepthDraw;
import org.atriasoft.etk.math.Matrix4f;

/**
 * Geometry drawn into the shadow maps of {@link EngineShadow} that is not
 * the mesh component of an ege entity (a batch the application draws
 * itself, for instance): registered with
 * {@link EngineShadow#addShadowCaster}, drawn by every depth pass after the
 * meshes of the entities.
 * <p>
 * A caster has one of two contracts, both called on the rendering thread:
 * <ul>
 * <li><b>the facade</b> (the default): {@link #renderShadowDepth()}. The depth
 * pass has bound its framebuffer, its viewport and its program, whose
 * {@code in_matrixTransformation} is {@link #getShadowTransform()} and whose
 * vertex positions are read from attribute 0: the caster only binds its
 * vertices, draws its triangles and unbinds them through the OpenGL facade;</li>
 * <li><b>gale's render API</b>: the caster answers true to
 * {@link #drawsThroughRenderApi()} and gets {@link #renderShadowDepth(ShadowDepthDraw)}, where it gives the buffers it
 * casts (a loader3d {@code MeshDraw}, or its own layout); the pass records the
 * pipeline, the push constants and the draw. {@link #renderShadowDepth()} is
 * then not called.</li>
 * </ul>
 * A caster of the render API must still implement {@link #renderShadowDepth()}, as an empty method: it is the one abstract
 * method of the interface, so a lambda can only be a caster of the facade.
 * A pass draws the casters of the render API first, then those of the facade
 * (which cost the facade a state to set, once per pass, only when one comes):
 * the two can be mixed in one engine. The shadow maps do not depend on the
 * order of the casters.
 */
public interface ShadowCaster {

	/** Model matrix of the vertices: the identity for vertices already in world space. Used by the casters of the facade. */
	default Matrix4f getShadowTransform() {
		return Matrix4f.IDENTITY;
	}

	/**
	 * Whether this caster draws through gale's render API ({@link #renderShadowDepth(ShadowDepthDraw)}) instead of the
	 * facade ({@link #renderShadowDepth()}).
	 * @return true for the render API, false (the default) for the facade
	 */
	default boolean drawsThroughRenderApi() {
		return false;
	}

	/**
	 * Bind the vertices, draw the triangles into the bound depth pass, unbind them: the contract of the facade (the
	 * default). A caster of the render API leaves it empty.
	 */
	void renderShadowDepth();

	/**
	 * Cast the vertices through the render API into the pass of a cascade: only called when
	 * {@link #drawsThroughRenderApi()} is true.
	 * @param draw what draws into the open pass; valid during this call only
	 */
	default void renderShadowDepth(final ShadowDepthDraw draw) {
	}
}
