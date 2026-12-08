package org.atriasoft.ege.engines;

import org.atriasoft.ege.shadow.ShadowDepthDraw;

/**
 * Geometry drawn into the shadow maps of {@link EngineShadow} that is not
 * the mesh component of an ege entity (a batch the application draws
 * itself, for instance): registered with
 * {@link EngineShadow#addShadowCaster}, drawn by every depth pass after the
 * meshes of the entities.
 * <p>
 * A caster draws through gale's render API, on the rendering thread:
 * {@link #renderShadowDepth(ShadowDepthDraw)} gives the buffers it casts (a
 * loader3d {@code MeshDraw}, or its own layout); the pass records the
 * pipeline, the push constants and the draw. The shadow maps do not depend on
 * the order of the casters.
 */
@FunctionalInterface
public interface ShadowCaster {

	/**
	 * Cast the vertices into the pass of a cascade.
	 * @param draw what draws into the open pass; valid during this call only
	 */
	void renderShadowDepth(ShadowDepthDraw draw);
}
