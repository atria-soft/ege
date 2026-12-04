package org.atriasoft.ege.postprocess;

import org.atriasoft.ege.render.ViewPass;
import org.atriasoft.gale.render.GpuTexture;

/**
 * What an effect draws from for one entity of one view (lot R4.3e of gale/doc/RENDER_R4.md): the pass of the view the effects are
 * recorded into and the silhouette of the entity, the R8 texture its target of the pool of the scene passes holds (white where the
 * mesh is, drawn ahead of the view). Valid for the one frame, one effect after the other.
 *
 * @param pass the open pass of the view, with pixels
 * @param silhouette the silhouette texture of the entity for this view
 * @param generation the generation of its target in the pool: it changes when the texture was made again (a resize), so that the
 *            set that samples it is made again too
 * @param width the width of the silhouette in pixels, the one of the view
 * @param height the height of the silhouette in pixels
 */
public record PostProcessMask(ViewPass pass, GpuTexture silhouette, long generation, int width, int height) {
}
