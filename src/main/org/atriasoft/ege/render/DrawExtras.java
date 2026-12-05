package org.atriasoft.ege.render;

import java.util.Set;

/**
 * Values a caller writes into the {@code Draw} block of the programs it gives to ege (lot R4.4a of gale/doc/RENDER_R4_GAME.md): the
 * "Surface light" block of dementia's shaders, the suns and the ambient light of eMapRender's terrain. ege writes what it knows
 * (the transformation, the lights, the material, the shadows of a legacy program); the caller writes the rest, by name, and says
 * which names those are so that {@link MeshDrawer} accepts a program that declares them instead of leaving it to the facade.
 * <p>
 * Under OpenGL a legacy program has all its loose uniforms in the {@code Draw} block (gale/doc/RENDER_R4.md section 3.3), so the
 * same code serves both dialects. The {@code Draw} block of a draw is copied into the ring of the frame whole, so everything the
 * caller writes goes there, at the offsets of the reflection of the program.
 * <p>
 * Rendering thread only. An object may be given to several components and drawers: it is written into each drawer's block
 * whenever the drawer last wrote another object, or another {@link #version()} of this one.
 */
public interface DrawExtras {
	/**
	 * The uniforms this caller writes: a program whose uniforms other than ege's are all among these is accepted. A member of an
	 * array or a structure is named by the member of the block that holds it ({@code in_dynamic} for {@code in_dynamic[2].color}).
	 * @return the names, constant for the life of the object
	 */
	Set<String> names();

	/**
	 * A value that changes whenever one of the values changes: the block is written again only then. A caller whose values change
	 * for each draw (a body, a held light) returns a new version for each.
	 * @return the version, compared by equality
	 */
	long version();

	/**
	 * Write the values by name. A name the program does not declare is skipped (the writer resolves each name once through the
	 * reflection, as {@link DrawBinder} does); a name that is not in {@link #names()} is refused.
	 * @param writer the writer of the program being drawn
	 */
	void write(DrawWriter writer);
}
