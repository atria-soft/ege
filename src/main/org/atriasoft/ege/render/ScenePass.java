package org.atriasoft.ege.render;

import java.util.List;

/**
 * One pass of a scene's views, declared once by an engine ({@link org.atriasoft.ege.Engine#declare}) and recorded in each
 * frame by {@link ScenePasses}. What it reads and writes is declared so that the graph is checked when it is built.
 */
public interface ScenePass {
	/**
	 * The name of the pass, for the messages and the logs.
	 * @return the name
	 */
	String name();

	/**
	 * When the pass runs.
	 * @return the phase
	 */
	Phase phase();

	/**
	 * The order inside the view pass; only for {@link Phase#VIEW} (ignored by the others).
	 * @return the step
	 */
	Step step();

	/**
	 * The targets the pass samples: names written by a pass of an earlier phase or by an earlier {@link Phase#AHEAD} pass;
	 * {@link ScenePasses#VIEW_COLOR} for the finished view, in {@link Phase#AFTER} only.
	 * @return the names
	 */
	List<String> reads();

	/**
	 * The targets the pass writes; a pass of {@link Phase#VIEW} writes the view alone (none here).
	 * @return the targets
	 */
	List<TargetSpec> writes();

	/**
	 * Whether the pass has something to record for this view: nothing declared when there is no caster, no effect...
	 * @param view the view being drawn
	 * @return false to skip the pass (and not to size its targets)
	 */
	boolean wanted(final SceneView view);

	/**
	 * Record the pass.
	 * @param context the frame, the view and the targets
	 */
	void record(final PassContext context);
}
