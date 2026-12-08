package org.atriasoft.ege.render;

import org.atriasoft.ege.camera.Camera;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.gale.render.PixelRect;

/**
 * What a view of a scene needs: its name (one set of per-view targets of
 * {@link ScenePasses} per name), its camera, its projection and its rectangle in the target it is drawn into
 * (gale/doc/RENDER_R4.md section 3.1).
 * <p>
 * The projection is the one of etk and of the CPU side of ege, in [-1, 1] (picking, cascades, frustum: nothing there
 * changes): the one conversion point to the [0, 1] depth of the render API is {@link ClipSpace#zeroToOne}, applied where a
 * draw of the API receives the matrix ({@link #projectionZeroToOne()}, {@link ViewSet0}).
 *
 * @param name the name of the view: the key of its per-view targets, the name of its camera for {@code Environement}
 * @param camera the camera of the view
 * @param projection the projection in [-1, 1]; null for a view that draws nothing that needs one
 * @param viewport the rectangle of the view in its target, pixels of the framebuffer, origin at the bottom left; null when
 *            it is not known
 */
public record SceneView(String name, Camera camera, Matrix4f projection, PixelRect viewport) {
	/**
	 * The projection for a draw of the render API: depth in [0, 1].
	 * @return {@link ClipSpace#zeroToOne} of the projection, null without a projection
	 */
	public Matrix4f projectionZeroToOne() {
		return this.projection == null ? null : ClipSpace.zeroToOne(this.projection);
	}
}
