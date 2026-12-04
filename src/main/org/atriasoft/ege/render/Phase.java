package org.atriasoft.ege.render;

/** When a pass of {@link ScenePasses} runs in the frame of a view. */
public enum Phase {
	/** Off screen, before the view opens: shadow maps, silhouettes. Their targets are sized by {@link ScenePasses#renderAhead}. */
	AHEAD,
	/** Into the one pass of the view ({@link ViewPass}), in the order of {@link Step}. */
	VIEW,
	/** What reads the finished view (dementia's fog, lot R4.5): run by {@link ScenePasses#renderAfter}, which the owner of the view calls after its own draws. */
	AFTER
}
