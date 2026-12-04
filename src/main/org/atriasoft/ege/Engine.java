package org.atriasoft.ege;

import org.atriasoft.ege.camera.Camera;
import org.atriasoft.ege.render.ScenePasses;
import org.atriasoft.ege.render.Step;

public abstract class Engine {
	protected Environement env;
	public Engine(Environement env) {
		this.env = env;
	}
	/**
	 * An Entity component has been removed ==> need remove it in local if needed
	 * @param ref Referrence on the component
	 */
	public abstract void componentRemove(Component ref);
	/**
	 * An Entity component has been added ==> need add it in local if needed
	 * @param ref Referrence on the component
	 */
	public abstract void componentAdd(Component ref);
	/**
	 * Global game engine main cycle of update internal parameters
	 * @param deltaMili time from the last update
	 */
	public abstract void update(long deltaMili);
	/**
	 * Global game engine main cycle of draw
	 * @param deltaMili time from the last render
	 * @param camera Camera property to render the engine properties ...
	 */
	public abstract void render(long deltaMili, Camera camera);
	/**
	 * Globalgame engine main cycle of draw
	 * @param deltaMili time from the last render
	 * @param camera Camera property to render the engine properties ...
	 */
	public abstract void renderDebug(long deltaMili, Camera camera);
	public abstract String getType();

	/**
	 * Declare the passes this engine draws with, once, when the passes of the environment are built (gale/doc/RENDER_R4.md
	 * section 3.1); the order of the engines is the order of declaration. The default declares {@link #render} as a legacy step of
	 * the view, last ({@link Step#OVERLAY}): an engine that draws overrides it with the step it belongs to, or with nothing.
	 * @param builder the declaration of the passes of the environment
	 */
	public void declare(final ScenePasses.Builder builder) {
		declareLegacy(builder, Step.OVERLAY);
	}

	/**
	 * Declare {@link #render(long, Camera)} as a step of the view, as it is: the engine draws as before, at its step.
	 * @param builder the declaration of the passes
	 * @param step where the draws of the engine go among those of the view
	 */
	protected final void declareLegacy(final ScenePasses.Builder builder, final Step step) {
		builder.view(getType(), step, context -> render(context.deltaMilli(), context.camera()));
	}
}

