package org.atriasoft.ege.render;

import java.util.ArrayList;
import java.util.List;

import org.atriasoft.ege.Light;
import org.atriasoft.etk.Color;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.gale.backend3d.OpenGL.RenderMode;
import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.CullMode;
import org.atriasoft.gale.render.DepthBias;
import org.atriasoft.gale.render.DepthState;
import org.atriasoft.gale.render.FrontFace;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.PolygonMode;
import org.atriasoft.gale.render.RasterState;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.UniformData;
import org.atriasoft.gale.render.UniformRef;
import org.atriasoft.gale.render.VertexAttribute;
import org.atriasoft.gale.render.VertexBinding;
import org.atriasoft.gale.render.VertexInput;
import org.atriasoft.gale.render.VertexLayout;
import org.atriasoft.gale.resource.ResourceVirtualArrayObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Draws the triangles of meshes as lines through gale's render API: a pipeline in {@link PolygonMode#LINE} (pilot 4 of
 * R4, gale/doc/RENDER_API.md section 8: the wireframe of the map editors, which put the facade in {@code glPolygonMode}
 * around its draws). One per program and kind, shared by every mesh it draws (a component per chunk:
 * {@link org.atriasoft.ege.components.ComponentRenderMeshWireframe}).
 * <p>
 * The program is a legacy one of the caller, drawn by the OpenGL device as it is (RENDER_API.md section 5.4): its loose
 * uniforms are the Draw block (set 2), of which this writes {@code in_matrixProjection} (made [0, 1],
 * {@link ClipSpace#zeroToOne}), {@code in_matrixView}, {@code in_matrixTransformation} and, when the program has them,
 * the members of {@code in_lights[8]} as ege's {@code LightRender} does; its vertex inputs read the streams of a
 * {@link ResourceVirtualArrayObject} (0 position, 1 texture coordinate, 2 normal, 3 colour), at their locations.
 * <p>
 * Two kinds:
 * <ul>
 * <li><b>overlay</b>: the lines of a mesh drawn filled just before, pulled toward the eye by a depth bias of -1 (constant
 * and slope: the facade's {@code polygonOffset(-1, -1)}) so that they win the depth test over the fill. On a device
 * without the {@code wireframe} capability (Vulkan without {@code fillModeNonSolid}) it is not drawn (warned once):
 * filled, it would hide the fill;</li>
 * <li><b>lines</b>: the mesh drawn as lines alone. On a device without the {@code wireframe} capability it is drawn
 * filled (warned once): the mesh stays visible.</li>
 * </ul>
 * The rest of the state is the one the editor view gives the facade's draws: depth test {@code LESS} with write, alpha
 * blending (ewol's), no culling, lines of one pixel. Its device objects are made on the device of the view at the first
 * draw, made again on another device, and given back by {@link #release()}. A program the device cannot use (no Draw
 * block, an input outside the four streams) is reported once and never drawn on that device. Rendering thread only.
 */
public final class WireframeRenderer {
	private static final Logger LOGGER = LoggerFactory.getLogger(WireframeRenderer.class);
	/** The streams of a {@link ResourceVirtualArrayObject}: locations 0 to 3. */
	private static final int STREAMS = 4;
	/** The lights of ege's programs ({@code LightRender}). */
	private static final int LIGHTS = 8;
	/** The facade's {@code polygonOffset(-1, -1)}: the lines of the overlay one unit and one slope closer to the eye. */
	static final DepthBias OVERLAY_BIAS = new DepthBias(-1f, -1f, 0f);
	/** What {@code LightRender} gives a light the entity does not have: no colour, an attenuation of 1. */
	private static final Vector3f NO_ATTENUATION = new Vector3f(1, 0, 0);

	private final Uri vertexShader;
	private final Uri fragmentShader;
	private final boolean overlay;
	private final String label;

	/** The device the objects below belong to, null before the first draw. */
	private RenderDevice device;
	/** The program cannot be drawn on {@link #device} (reported once). */
	private boolean unusable;
	private ShaderProgram program;
	private VertexLayout layout;
	private UniformData values;
	private UniformRef projectionRef;
	private UniformRef viewRef;
	private UniformRef transformRef;
	private final UniformRef[] lightColor = new UniformRef[WireframeRenderer.LIGHTS];
	private final UniformRef[] lightPosition = new UniformRef[WireframeRenderer.LIGHTS];
	private final UniformRef[] lightAttenuation = new UniformRef[WireframeRenderer.LIGHTS];
	private final UniformRef[] lightDirection = new UniformRef[WireframeRenderer.LIGHTS];
	private final UniformRef[] lightCutoffCos = new UniformRef[WireframeRenderer.LIGHTS];
	private final UniformRef[] lightCutoffCosInner = new UniformRef[WireframeRenderer.LIGHTS];
	private final UniformRef[] lightRadius = new UniformRef[WireframeRenderer.LIGHTS];
	/** The pipeline of the last draw, with what it was made for. */
	private Pipeline pipeline;
	private Topology pipelineTopology;
	private PolygonMode pipelinePolygonMode;
	private boolean warnedNoWireframe;
	private boolean warnedTopology;
	private boolean warnedStream;

	/**
	 * A renderer of meshes as lines with a legacy program.
	 * @param vertexShader the vertex stage
	 * @param fragmentShader the fragment stage
	 * @param overlay true for the lines over a fill (depth bias toward the eye, not drawn without the wireframe capability),
	 *            false for lines alone (drawn filled without it)
	 */
	public WireframeRenderer(final Uri vertexShader, final Uri fragmentShader, final boolean overlay) {
		this.vertexShader = vertexShader;
		this.fragmentShader = fragmentShader;
		this.overlay = overlay;
		this.label = (overlay ? "wireframe overlay " : "wireframe ") + vertexShader.getPath();
	}

	/**
	 * Whether this renderer draws lines over a fill.
	 * @return true for an overlay
	 */
	public boolean isOverlay() {
		return this.overlay;
	}

	/**
	 * Draw a mesh as lines into the pass of a view. Nothing when the view is empty, the mesh was not sent to the device
	 * yet, its primitives are not points, lines or triangles, or the program cannot be drawn.
	 * @param view the pass of the view being drawn
	 * @param mesh the streams of the mesh (drawn from its first vertex, {@link ResourceVirtualArrayObject#getVertexCount()} of them)
	 * @param mode how the vertices make primitives
	 * @param projection the projection of the view, in [-1, 1] as the facade's
	 * @param camera the view matrix
	 * @param transform the place of the mesh in the world
	 * @param lights the lights near the mesh (8 at most, null entries for none), null for none
	 */
	public void draw(final ViewPass view, final ResourceVirtualArrayObject mesh, final RenderMode mode, final Matrix4f projection,
			final Matrix4f camera, final Matrix4f transform, final Light[] lights) {
		if (mesh == null) {
			return;
		}
		final GpuBuffer[] streams = new GpuBuffer[WireframeRenderer.STREAMS];
		for (int location = 0; location < WireframeRenderer.STREAMS; location++) {
			streams[location] = mesh.getStreamBuffer(location);
		}
		draw(view, streams, mesh.getVertexCount(), mode, projection, camera, transform, lights);
	}

	/**
	 * {@link #draw(ViewPass, ResourceVirtualArrayObject, RenderMode, Matrix4f, Matrix4f, Matrix4f, Light[])} from the
	 * buffers of the streams, by location (null for a stream without data).
	 */
	void draw(final ViewPass view, final GpuBuffer[] streams, final int vertexCount, final RenderMode mode, final Matrix4f projection,
			final Matrix4f camera, final Matrix4f transform, final Light[] lights) {
		if (view == null || vertexCount <= 0 || view.isEmpty()) {
			return;
		}
		final Topology topology = WireframeRenderer.topology(mode);
		if (topology == null) {
			if (!this.warnedTopology) {
				this.warnedTopology = true;
				LOGGER.warn("{}: a mesh of {} is not drawn (points, lines and triangles only)", this.label, mode);
			}
			return;
		}
		final RenderDevice current = view.device();
		if (!ready(current)) {
			return;
		}
		final PolygonMode polygonMode = polygonMode(current);
		if (polygonMode == null) {
			return;
		}
		// every stream the program reads, and no more vertices than the shortest holds (the data of the next frame may be counted already)
		int count = vertexCount;
		for (final VertexBinding binding : this.layout.bindings()) {
			final GpuBuffer stream = streams[binding.binding()];
			if (stream == null) {
				if (!this.warnedStream) {
					this.warnedStream = true;
					LOGGER.warn("{}: a mesh without the stream {} the program reads is not drawn", this.label, binding.binding());
				}
				return;
			}
			count = (int) Math.min(count, stream.desc().size() / binding.stride());
		}
		if (count <= 0) {
			return;
		}
		final Pipeline drawn = pipeline(current, topology, polygonMode);
		if (drawn == null) {
			return;
		}
		this.values.set(this.projectionRef, ClipSpace.zeroToOne(projection));
		this.values.set(this.viewRef, camera);
		this.values.set(this.transformRef, transform);
		writeLights(lights);
		final RenderPassEncoder encoder = view.encoder();
		encoder.setPipeline(drawn);
		for (final VertexBinding binding : this.layout.bindings()) {
			encoder.setVertexBuffer(binding.binding(), streams[binding.binding()], 0);
		}
		encoder.setDrawUniforms(this.values);
		encoder.draw(count, 0);
	}

	/** The polygon mode of the draws on {@code current}: LINE, or without the capability FILL for lines alone and null (no draw) for an overlay. */
	private PolygonMode polygonMode(final RenderDevice current) {
		if (current.capabilities().wireframe()) {
			return PolygonMode.LINE;
		}
		if (!this.warnedNoWireframe) {
			this.warnedNoWireframe = true;
			LOGGER.warn("{}: the device '{}' cannot draw polygons as lines (no wireframe capability): {}", this.label,
					current.capabilities().backend(), this.overlay ? "the overlay is not drawn" : "the mesh is drawn filled");
		}
		return this.overlay ? null : PolygonMode.FILL;
	}

	private Pipeline pipeline(final RenderDevice current, final Topology topology, final PolygonMode polygonMode) {
		if (this.pipeline != null && this.pipelineTopology == topology && this.pipelinePolygonMode == polygonMode) {
			return this.pipeline;
		}
		try {
			final RasterState raster = new RasterState(CullMode.NONE, FrontFace.CCW, polygonMode,
					this.overlay ? WireframeRenderer.OVERLAY_BIAS : DepthBias.NONE, 1f);
			this.pipeline = current.pipeline(
					new PipelineState(this.program, this.layout, topology, raster, DepthState.LESS_WRITE, BlendState.ALPHA), this.label);
			this.pipelineTopology = topology;
			this.pipelinePolygonMode = polygonMode;
			return this.pipeline;
		} catch (final RuntimeException e) {
			LOGGER.error("{}: no pipeline on this device, its meshes are not drawn", this.label, e);
			this.unusable = true;
			this.pipeline = null;
			return null;
		}
	}

	/** The Draw block as the last draw wrote it, for the tests. */
	UniformData lastDrawData() {
		return this.values;
	}

	/** The pipeline of the last draw, for the tests. */
	Pipeline lastPipeline() {
		return this.pipeline;
	}

	private void writeLights(final Light[] lights) {
		for (int i = 0; i < WireframeRenderer.LIGHTS; i++) {
			final Light light = lights != null && i < lights.length ? lights[i] : null;
			if (light != null) {
				this.values.set(this.lightPosition[i], light.getPositionDelta());
				this.values.set(this.lightColor[i], light.getColor());
				this.values.set(this.lightAttenuation[i], light.getAttenuation());
				this.values.set(this.lightDirection[i], light.getDirection());
				this.values.set(this.lightCutoffCos[i], light.getCutoffCos());
				this.values.set(this.lightCutoffCosInner[i], light.getCutoffCosInner());
				this.values.set(this.lightRadius[i], light.getRadius());
			} else {
				this.values.set(this.lightPosition[i], Vector3f.ZERO);
				this.values.set(this.lightColor[i], Color.NONE);
				this.values.set(this.lightAttenuation[i], WireframeRenderer.NO_ATTENUATION);
				this.values.set(this.lightDirection[i], Vector3f.ZERO);
				this.values.set(this.lightCutoffCos[i], 0f);
				this.values.set(this.lightCutoffCosInner[i], 0f);
				this.values.set(this.lightRadius[i], 0f);
			}
		}
	}

	/** The topology of a mode of the facade, null for the ones the render API has not (loop, quads, polygon). */
	static Topology topology(final RenderMode mode) {
		if (mode == null) {
			return null;
		}
		return switch (mode) {
			case POINT -> Topology.POINTS;
			case LINE -> Topology.LINES;
			case LINE_STRIP -> Topology.LINE_STRIP;
			case TRIANGLE -> Topology.TRIANGLES;
			case TRIANGLE_STRIP -> Topology.TRIANGLE_STRIP;
			case TRIANGLE_FAN -> Topology.TRIANGLE_FAN;
			default -> null;
		};
	}

	/** The objects on {@code current}, made again when the device changed; false when the program cannot be drawn there. */
	private boolean ready(final RenderDevice current) {
		if (current == null) {
			return false;
		}
		if (this.device == current && (this.unusable || this.program != null && !this.program.isDestroyed())) {
			return !this.unusable;
		}
		release();
		this.unusable = false;
		try {
			build(current);
			this.device = current;
			return true;
		} catch (final RuntimeException e) {
			LOGGER.error("{}: the program cannot be drawn through the render API, its meshes are not drawn", this.label, e);
			release(current);
			this.device = current;
			this.unusable = true;
			return false;
		}
	}

	private void build(final RenderDevice current) {
		this.program = current.loadProgram(this.vertexShader, this.fragmentShader);
		final SetLayout drawSet = this.program.reflection().set(2);
		if (drawSet == null || !drawSet.hasRingBlock()) {
			throw new RenderException(this.program.label(), "no Draw block (set 2, binding 0): the program has no loose uniform", "");
		}
		for (final SetLayout other : this.program.reflection().sets()) {
			if (other.set() != 2) {
				// a sampler (palette, shadow maps) lives in another set: nothing here binds it, every draw would be refused
				throw new RenderException(this.program.label(), "the program has a set " + other.set()
						+ " (samplers or blocks other than the loose uniforms of set 2): only the loose uniforms are drawn through here", "");
			}
		}
		this.values = UniformData.forBinding(2, drawSet.binding(0));
		this.projectionRef = this.program.uniform("in_matrixProjection");
		this.viewRef = this.program.uniform("in_matrixView");
		this.transformRef = this.program.uniform("in_matrixTransformation");
		for (int i = 0; i < WireframeRenderer.LIGHTS; i++) {
			final String light = "in_lights[" + i + "].";
			this.lightColor[i] = this.program.uniform(light + "color");
			this.lightPosition[i] = this.program.uniform(light + "position");
			this.lightAttenuation[i] = this.program.uniform(light + "attenuation");
			this.lightDirection[i] = this.program.uniform(light + "direction");
			this.lightCutoffCos[i] = this.program.uniform(light + "cutoffCos");
			this.lightCutoffCosInner[i] = this.program.uniform(light + "cutoffCosInner");
			this.lightRadius[i] = this.program.uniform(light + "radius");
		}
		this.layout = WireframeRenderer.layoutOf(this.program);
	}

	/** The streams of a vertex array the program reads, at their locations. */
	static VertexLayout layoutOf(final ShaderProgram program) {
		final List<VertexBinding> bindings = new ArrayList<>();
		final List<VertexAttribute> attributes = new ArrayList<>();
		for (final VertexInput input : program.reflection().inputs()) {
			final VertexAttribute attribute = VertexLayout.SEPARATE_STREAMS.attribute(input.location());
			if (attribute == null) {
				throw new RenderException(program.label(), "the input " + input.name() + " is at location " + input.location()
						+ ": a mesh has its streams at 0 to " + (WireframeRenderer.STREAMS - 1), "");
			}
			bindings.add(VertexLayout.SEPARATE_STREAMS.binding(attribute.binding()));
			attributes.add(attribute);
		}
		return new VertexLayout(bindings, attributes);
	}

	/** Give the program (and its pipelines) back to its device, and forget the objects. */
	public void release() {
		release(this.device);
	}

	private void release(final RenderDevice owner) {
		if (owner != null && this.program != null && !this.program.isDestroyed()) {
			owner.destroyLater(this.program);
		}
		this.device = null;
		this.program = null;
		this.layout = null;
		this.values = null;
		this.pipeline = null;
		this.pipelineTopology = null;
		this.pipelinePolygonMode = null;
	}
}
