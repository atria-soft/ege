package org.atriasoft.ege.render;

import org.atriasoft.ege.camera.Camera;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.RenderTarget;

/**
 * What a pass of {@link ScenePasses} gets to record itself.
 *
 * @param passes the graph, to look a target up
 * @param device the device of the frame, null outside a frame
 * @param frame the frame being drawn, null outside one (a legacy engine still runs there, the render API draws nothing)
 * @param view the view being drawn
 * @param viewPass the open pass of the view for the passes of {@link Phase#VIEW} and {@link Phase#AFTER}, null in
 *            {@link Phase#AHEAD}
 * @param deltaMilli the time since the last render, in milliseconds (what the engines' {@code render} takes)
 */
public record PassContext(ScenePasses passes, RenderDevice device, Frame frame, SceneView view, ViewPass viewPass, long deltaMilli) {
	/**
	 * The camera of the view.
	 * @return the camera
	 */
	public Camera camera() {
		return this.view.camera();
	}

	/**
	 * A target of the pool for this view.
	 * @param name the name given by a pass of {@link TargetSpec}
	 * @return the target, null when it was not made (a pass that is not wanted, a size of nothing)
	 */
	public RenderTarget target(final String name) {
		return this.passes.target(name, this.view);
	}
}
