package org.atriasoft.ege.render;

import org.atriasoft.ege.camera.Camera;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.gale.backend3d.FacadeMode;
import org.atriasoft.gale.backend3d.OpenGL;
import org.atriasoft.gale.render.PixelRect;

/**
 * What a view of a scene needs, without the facade's matrix stack: its name (one set of per-view targets of
 * {@link ScenePasses} per name), its camera, its projection and its rectangle in the target it is drawn into
 * (gale/doc/RENDER_R4.md section 3.1).
 * <p>
 * The projection is the one of etk and of the CPU side of ege, in [-1, 1] (picking, cascades, frustum: nothing there
 * changes): the one conversion point to the [0, 1] depth of the render API is {@link ClipSpace#zeroToOne}, applied where a
 * draw of the API receives the matrix ({@link #projectionZeroToOne()}, {@link ViewSet0}).
 *
 * @param name the name of the view: the key of its per-view targets, the name of its camera for {@code Environement}
 * @param camera the camera of the view
 * @param projection the projection in [-1, 1]; null for the view of the legacy overloads, whose engines read the facade's
 *            matrix stack (until the callers pass their own, lots R4.4 to R4.6)
 * @param viewport the rectangle of the view in its target, pixels of the framebuffer, origin at the bottom left; null when
 *            it is not known (the legacy overloads)
 */
public record SceneView(String name, Camera camera, Matrix4f projection, PixelRect viewport) {
	/**
	 * The view of the legacy overloads ({@code Environement.render(delta, name[, view])}): the projection and the rectangle
	 * are the facade's, read by the engines that draw through it.
	 * @param name the name of the camera
	 * @param camera the camera
	 * @return a view without projection nor rectangle
	 */
	public static SceneView legacy(final String name, final Camera camera) {
		return new SceneView(name, camera, null, null);
	}

	/**
	 * The view of a caller that gives its projection to the facade (the matrix stack, as ewol's widgets and dementia do): the
	 * projection is the facade's current matrix, in [-1, 1], the camera is the given one. The rectangle is not known here (null).
	 * OpenGL only: on another backend the facade's stack is not the caller's. Goes with the facade (lots R4.5 and R4.6: the
	 * callers give a {@code SceneView} of their own).
	 * @param name the name of the view
	 * @param camera the camera
	 * @return a view with the facade's projection
	 * @deprecated give a {@code SceneView} with its own projection
	 */
	@Deprecated
	public static SceneView fromFacade(final String name, final Camera camera) {
		// under an API the facade cannot run on, its stack throws: the view has no projection and nothing draws through it (the
		// callers give theirs there: Environement.render(delta, SceneView, pass), lot R4.3h)
		return new SceneView(name, camera, facadeUsable() ? OpenGL.getMatrix() : null, null);
	}

	/**
	 * Whether the facade may be called: under OpenGL (it draws) and under the null backend (it does nothing). Under an API it
	 * cannot run on (Vulkan) every entry of the facade throws: nothing of ege may fall back to it there.
	 * @return false when the facade throws
	 * @deprecated goes with the facade (lot R4.6)
	 */
	@Deprecated
	public static boolean facadeUsable() {
		return FacadeMode.isUsable();
	}

	/**
	 * The projection for a draw of the render API: depth in [0, 1].
	 * @return {@link ClipSpace#zeroToOne} of the projection, null without a projection
	 */
	public Matrix4f projectionZeroToOne() {
		return this.projection == null ? null : ClipSpace.zeroToOne(this.projection);
	}
}
