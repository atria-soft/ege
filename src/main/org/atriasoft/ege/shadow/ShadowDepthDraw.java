package org.atriasoft.ege.shadow;

import java.util.List;

import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.IndexType;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.VertexLayout;
import org.atriasoft.loader3d.resources.MeshDraw;

/**
 * What a {@link org.atriasoft.ege.engines.ShadowCaster} that draws through gale's render API gets for the depth pass of one
 * cascade (lot R4.3b of gale/doc/RENDER_R4.md): the open pass, with the depth program of the shadows. The caster gives the
 * vertices it casts and where they are; the pipeline, the push constants (the light matrix of the cascade, with a depth in
 * [-1, 1] that the depth program converts to [0, 1], and the transformation) and the draw are recorded here, in the order of the calls. The depth bias, the depth test
 * and the culling are those of the facade's depth passes.
 * <p>
 * Valid during the {@code renderShadowDepth(ShadowDepthDraw)} call it is given to: never keep it. Rendering thread only.
 */
public final class ShadowDepthDraw {
	private final ShadowDepthDrawer drawer;
	private final RenderPassEncoder encoder;
	private final Matrix4f lightSpace;

	ShadowDepthDraw(final ShadowDepthDrawer drawer, final RenderPassEncoder encoder, final Matrix4f lightSpace) {
		this.drawer = drawer;
		this.encoder = encoder;
		this.lightSpace = lightSpace;
	}

	/**
	 * Cast a mesh described by loader3d: its position stream, its indices if it has some, its topology.
	 * @param transform the place of the mesh in the world ({@link Matrix4f#IDENTITY} for vertices already in world space)
	 * @param mesh what the mesh gave for this frame ({@code ResourceStaticMesh.drawInfo()}), null for a mesh not sent to the
	 *            device yet (nothing is drawn)
	 */
	public void draw(final Matrix4f transform, final MeshDraw mesh) {
		if (mesh == null) {
			return;
		}
		draw(transform, mesh.layout(), mesh.streams(), mesh.indices(), mesh.indexType(), mesh.count(), mesh.topology());
	}

	/**
	 * Cast vertices of any layout: the program reads the position at location 0 of it.
	 * @param transform the place of the vertices in the world
	 * @param layout the layout of the streams; its attribute 0 is the position
	 * @param streams the buffer of each binding of the layout, null for a stream the vertices do not have
	 * @param indices the index buffer, null to draw by vertex count
	 * @param indexType the width of the indices (read when there is an index buffer)
	 * @param count indices to draw, or vertices without indices
	 * @param topology how the vertices are assembled
	 */
	public void draw(final Matrix4f transform, final VertexLayout layout, final List<GpuBuffer> streams, final GpuBuffer indices,
			final IndexType indexType, final int count, final Topology topology) {
		this.drawer.draw(this.encoder, this.lightSpace, transform, layout, streams, indices, indexType, count, topology);
	}
}
