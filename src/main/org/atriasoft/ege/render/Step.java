package org.atriasoft.ege.render;

/**
 * The order of the draws of the {@link Phase#VIEW} phase, inside the one pass of the view; the passes of a step keep the
 * order they were declared in. Nothing is sorted by cost or by state: re-ordering opaque draws changes pixels as soon as a
 * fragment has an alpha under 1 (gale/doc/RENDER_R4.md section 3.4).
 */
public enum Step {
	/** The sky, drawn first. */
	BACKGROUND,
	/** The components of the scene. */
	OPAQUE,
	/** What blends over the scene (combat effects of dementia, lot R4.5). */
	TRANSPARENT,
	/** Debug drawing, post-process effects. */
	OVERLAY,
	/** What the caller of the view draws itself (the tools of the editors). */
	CALLER
}
