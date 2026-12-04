package org.atriasoft.ege.postprocess;

/**
 * A single post-process effect applied on an entity's screen-space silhouette.
 * <p>
 * Effects are recorded as full-screen quads into the pass of the view (step {@link org.atriasoft.ege.render.Step#OVERLAY}),
 * sampling the silhouette of the entity as a pixel mask. The engine draws each silhouette once, ahead of the view, into a target
 * of its own for the entity (lot R4.3e of gale/doc/RENDER_R4.md: no framebuffer of the facade, the pass of the view is never
 * interrupted); then each effect in order draws its contribution. The pipeline of an effect carries its blending and its depth
 * state, so an effect has nothing to restore.
 * <p>
 * Built-in effects:
 * <ul>
 *   <li>{@link OutlineEffect} — screen-space outline around the silhouette</li>
 *   <li>{@link TintOverlayEffect} — transparent color overlay (alpha blend)</li>
 *   <li>{@link AdditiveOverlayEffect} — additive color overlay (brightens)</li>
 * </ul>
 *
 * @see PostProcessResources
 * @see org.atriasoft.ege.components.ComponentPostProcess
 */
public interface PostProcessEffect {
	/**
	 * Record this effect into the pass of the view, over what is already drawn.
	 * <p>
	 * Called by the engine once the pass of the view has drawn its opaque and transparent steps. {@code resources} draws the
	 * full-screen quad of the built-in effects ({@link PostProcessResources#outline}, {@link PostProcessResources#overlay}); an
	 * effect of another kind records its own draws into {@code mask.pass().encoder()}.
	 *
	 * @param resources Shared post-process resources (programs, quad, pipelines)
	 * @param mask      The pass of the view and the silhouette of the entity
	 */
	void render(PostProcessResources resources, PostProcessMask mask);
}
