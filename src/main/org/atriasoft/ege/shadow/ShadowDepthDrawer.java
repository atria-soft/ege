package org.atriasoft.ege.shadow;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.CullMode;
import org.atriasoft.gale.render.DepthBias;
import org.atriasoft.gale.render.DepthState;
import org.atriasoft.gale.render.FrontFace;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.IndexType;
import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.PolygonMode;
import org.atriasoft.gale.render.RasterState;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.UniformData;
import org.atriasoft.gale.render.UniformRef;
import org.atriasoft.gale.render.VertexAttribute;
import org.atriasoft.gale.render.VertexBinding;
import org.atriasoft.gale.render.VertexLayout;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The device objects the casters of the render API draw the shadow maps with (lot R4.3b of gale/doc/RENDER_R4.md): the
 * native depth program ({@code shadow/depthPassNative}, the light matrix and the transformation as push constants, 128
 * bytes) and a pipeline per vertex layout and topology. One per shadow engine, shared by the passes of its cascades; made
 * on the device of the first draw and made again on another one; given back by {@link #release()}.
 * <p>
 * The state of the pipelines is the one the facade gives the depth passes: depth test {@code LESS} with write, no culling,
 * filled polygons, no colour, and a depth bias of one unit and one slope ({@code DepthBias(1, 1, 0)}, which the facade
 * writes {@code glPolygonOffset(1, 1)}: the factor is the slope, the units the constant, so the two are equal and the order
 * of the arguments does not matter). The program reads the position, attribute 0, of the layout of the caster alone: the
 * pipeline binds nothing else.
 * <p>
 * Rendering thread only.
 */
public final class ShadowDepthDrawer {
	private static final Logger LOGGER = LoggerFactory.getLogger(ShadowDepthDrawer.class);
	/** The bias of the facade's {@code polygonOffset(1, 1)}: against shadow acne, kept low so that shadows do not detach. */
	static final DepthBias BIAS = new DepthBias(1f, 1f, 0f);
	/** The state of the rasterizer of every depth pass: what the facade's depth passes draw with. */
	static final RasterState RASTER = new RasterState(CullMode.NONE, FrontFace.CCW, PolygonMode.FILL, ShadowDepthDrawer.BIAS, 1f);
	/** The shader stages, in the data folder of ege. */
	private static final Uri VERTEX = new Uri("DATA", "shadow/depthPassNative.vert", "ege");
	private static final Uri FRAGMENT = new Uri("DATA", "shadow/depthPassNative.frag", "ege");

	/** What a pipeline is made for: the layout of the caster and how its vertices are assembled. */
	private record Key(VertexLayout layout, Topology topology) {
	}

	/** The device the objects below belong to, null before the first draw. */
	private RenderDevice device;
	/** The program cannot be drawn on {@link #device} (reported once). */
	private boolean unusable;
	private ShaderProgram program;
	private UniformData push;
	private UniformRef lightRef;
	private UniformRef transformRef;
	private final Map<Key, Pipeline> pipelines = new HashMap<>();
	/** The layouts and topologies the device refused a pipeline for (each reported once): only their casters are skipped. */
	private final Set<Key> failedKeys = new HashSet<>();
	/** The layout of the caster and the layout of the pipeline made from it, by identity (a mesh always gives the same one). */
	private VertexLayout lastFull;
	private VertexLayout lastDepth;
	private boolean warnedLayout;

	/**
	 * Make the objects on the device of a pass, or make them again when it is not the one they were made on.
	 * @param current the device of the frame
	 * @return false when the program cannot be drawn there (nothing is drawn then, the shadow casters of the facade apart)
	 */
	public boolean ready(final RenderDevice current) {
		if (current == null) {
			return false;
		}
		if (this.device == current && (this.unusable || this.program != null && !this.program.isDestroyed())) {
			return !this.unusable;
		}
		release();
		try {
			this.program = current.loadProgram(ShadowDepthDrawer.VERTEX, ShadowDepthDrawer.FRAGMENT);
			if (this.program.reflection().pushConstants() == null) {
				throw new RenderException(this.program.label(), "no push constants: the program reads the light matrix and the transformation there", "");
			}
			this.push = UniformData.forPushConstants(this.program.reflection().pushConstants());
			this.lightRef = this.program.uniform("in_lightSpaceMatrix");
			this.transformRef = this.program.uniform("in_matrixTransformation");
			this.device = current;
			this.unusable = false;
			return true;
		} catch (final RuntimeException e) {
			LOGGER.warn("The depth program of the shadows cannot be drawn through the render API (a build without the native shaders?): the casters of the render API are not drawn; the meshes of the entities fall back to the facade on OpenGL, and under Vulkan, which has no facade, they cast no shadow: {}", e.getMessage());
			final ShaderProgram made = this.program;
			release();
			if (made != null && !made.isDestroyed()) {
				current.destroyLater(made);
			}
			this.device = current;
			this.unusable = true;
			return false;
		}
	}

	/**
	 * Record the depth of one mesh: the pipeline of its layout, the position stream, the push constants and the draw.
	 * @param encoder the open pass of a shadow map
	 * @param lightSpace the matrix of the light with a depth in [-1, 1] (the depth program converts it to [0, 1])
	 * @param transform the place of the mesh in the world
	 * @param layout the layout of the streams
	 * @param streams the buffer of each binding of the layout, null for a stream the mesh does not have
	 * @param indices the index buffer, null to draw by vertex count
	 * @param indexType the width of the indices
	 * @param count indices to draw (vertices without indices)
	 * @param topology how the vertices are assembled
	 */
	void draw(final RenderPassEncoder encoder, final Matrix4f lightSpace, final Matrix4f transform, final VertexLayout layout,
			final List<GpuBuffer> streams, final GpuBuffer indices, final IndexType indexType, final int count, final Topology topology) {
		if (count <= 0 || this.unusable || this.program == null) {
			return;
		}
		final VertexLayout depthLayout = depthLayout(layout);
		if (depthLayout == null) {
			return;
		}
		final VertexBinding binding = depthLayout.bindings().get(0);
		final GpuBuffer positions = binding.binding() < streams.size() ? streams.get(binding.binding()) : null;
		if (positions == null) {
			return;
		}
		int drawn = count;
		if (indices == null) {
			// no more vertices than the stream holds (the count of data set since may be above the buffer)
			drawn = (int) Math.min(count, positions.desc().size() / binding.stride());
			if (drawn <= 0) {
				return;
			}
		}
		final Pipeline pipeline = pipeline(layout, depthLayout, topology);
		if (pipeline == null) {
			return;
		}
		this.push.set(this.lightRef, lightSpace);
		this.push.set(this.transformRef, transform);
		encoder.setPipeline(pipeline);
		encoder.setVertexBuffer(binding.binding(), positions, 0);
		encoder.pushConstants(this.push);
		if (indices != null) {
			encoder.setIndexBuffer(indices, 0, indexType);
			encoder.drawIndexed(drawn, 0, 0);
		} else {
			encoder.draw(drawn, 0);
		}
	}

	/** The layout of the pipeline: the position, attribute 0, of the layout of the caster alone; null for a layout without one. */
	private VertexLayout depthLayout(final VertexLayout layout) {
		if (layout == this.lastFull) {
			return this.lastDepth;
		}
		final VertexAttribute position = layout.attribute(0);
		VertexLayout made = null;
		if (position != null) {
			made = new VertexLayout(List.of(layout.binding(position.binding())), List.of(position));
		} else if (!this.warnedLayout) {
			this.warnedLayout = true;
			LOGGER.warn("A shadow caster whose vertex layout has no position at location 0 is not drawn");
		}
		this.lastFull = layout;
		this.lastDepth = made;
		return made;
	}

	private Pipeline pipeline(final VertexLayout full, final VertexLayout depthLayout, final Topology topology) {
		final Key key = new Key(full, topology);
		Pipeline found = this.pipelines.get(key);
		if (found == null) {
			if (this.failedKeys.contains(key)) {
				return null;
			}
			try {
				found = this.device.pipeline(new PipelineState(this.program, depthLayout, topology, ShadowDepthDrawer.RASTER,
						DepthState.LESS_WRITE, BlendState.OPAQUE), "ege.shadowDepth");
			} catch (final RuntimeException e) {
				LOGGER.error("No pipeline for the depth of the shadows on this device for the layout {} as {}: its casters are not drawn, the others are", full, topology, e);
				this.failedKeys.add(key);
				return null;
			}
			this.pipelines.put(key, found);
		}
		return found;
	}

	/** Give the program (and its pipelines) back to its device, and forget the objects. */
	public void release() {
		if (this.device != null && this.program != null && !this.program.isDestroyed()) {
			this.device.destroyLater(this.program);
		}
		this.device = null;
		this.program = null;
		this.push = null;
		this.lightRef = null;
		this.transformRef = null;
		this.pipelines.clear();
		this.failedKeys.clear();
		this.lastFull = null;
		this.lastDepth = null;
		this.unusable = false;
	}
}
