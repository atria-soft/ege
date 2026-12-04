package org.atriasoft.ege.render;

import java.lang.foreign.MemorySegment;
import java.util.EnumSet;
import java.util.List;

import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.gale.render.BindingKind;
import org.atriasoft.gale.render.BindingLayout;
import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.CompareFunc;
import org.atriasoft.gale.render.DepthState;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.GpuObject;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.IndexType;
import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.RasterState;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.ResourceBinding;
import org.atriasoft.gale.render.ResourceSet;
import org.atriasoft.gale.render.SamplerDesc;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.UniformData;
import org.atriasoft.gale.render.UniformRef;
import org.atriasoft.gale.render.VertexAttribute;
import org.atriasoft.gale.render.VertexBinding;
import org.atriasoft.gale.render.VertexFormat;
import org.atriasoft.gale.render.VertexLayout;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The device objects the sky of a scene is drawn with through gale's render API (lot R4.3d of gale/doc/RENDER_R4.md): the native
 * program {@code skyboxNative}, the unit cube (8 vertices, 36 indices, seen from inside), a pipeline, the Draw block (projection
 * and view) and the set 1 that binds the cube map. One per skybox engine; made on the device of the first draw, made again on
 * another one; given back by {@link #release()}.
 * <p>
 * The state of the pipeline is the one the facade gives this draw, measured on the facade's applied state in the scene-check
 * scene (not read from its flags: they depend on what the caller left): no culling, depth test {@code LEQUAL} with write (the
 * sky is on the far plane, where the cleared depth is already 1), no blending, filled polygons. The cube map is sampled as the
 * facade does it (linear, clamped to the edge, {@link SamplerDesc#LINEAR_CLAMP}).
 * <p>
 * The projection is converted to a depth in [0, 1] ({@link ClipSpace#zeroToOne}); {@code xyww} in the shader keeps the sky on the
 * far plane in both conventions. A program that does not load (a build without the native shaders), or a pipeline the device
 * refuses, makes {@link #usable} false on that device (reported once): the engine then draws through the facade, when it can.
 * Rendering thread only.
 */
public final class SkyboxDrawer {
	private static final Logger LOGGER = LoggerFactory.getLogger(SkyboxDrawer.class);
	/** The shader stages, in the data folder of ege. */
	private static final Uri VERTEX = new Uri("DATA", "skyboxNative.vert", "ege");
	private static final Uri FRAGMENT = new Uri("DATA", "skyboxNative.frag", "ege");
	/** The name of the cube map in the shader. */
	private static final String CUBE_MAP = "cubeMap";
	/** The depth the facade draws the sky with: {@code glDepthFunc(GL_LEQUAL)}, the test on, the write on. */
	static final DepthState DEPTH = new DepthState(true, true, CompareFunc.LEQUAL);
	/** One stream of positions, 3 floats, at location 0: the stream of a mesh. */
	private static final VertexLayout LAYOUT = new VertexLayout(List.of(new VertexBinding(0, 3 * Float.BYTES, false)),
			List.of(new VertexAttribute(0, 0, VertexFormat.FLOAT3, 0)));

	// Unit cube: 8 vertices, 36 indices (viewed from inside, CCW winding)
	//@formatter:off
	private static final float[] CUBE_VERTICES = {
		-1,  1, -1,  // 0: left  top    back
		 1,  1, -1,  // 1: right top    back
		 1, -1, -1,  // 2: right bottom back
		-1, -1, -1,  // 3: left  bottom back
		-1,  1,  1,  // 4: left  top    front
		 1,  1,  1,  // 5: right top    front
		 1, -1,  1,  // 6: right bottom front
		-1, -1,  1,  // 7: left  bottom front
	};

	private static final int[] CUBE_INDICES = {
		// -Z face (back, viewed from inside → CCW)
		0, 2, 1,
		0, 3, 2,
		// +Z face (front, viewed from inside → CCW)
		4, 5, 6,
		4, 6, 7,
		// -X face (left, viewed from inside → CCW)
		0, 4, 7,
		0, 7, 3,
		// +X face (right, viewed from inside → CCW)
		1, 2, 6,
		1, 6, 5,
		// +Y face (top, viewed from inside → CCW)
		0, 1, 5,
		0, 5, 4,
		// -Y face (bottom, viewed from inside → CCW)
		3, 7, 6,
		3, 6, 2,
	};
	//@formatter:on

	/** The device the objects below belong to, null before the first use. */
	private RenderDevice device;
	/** The program cannot be drawn on {@link #device} (reported once). */
	private boolean unusable;
	private ShaderProgram program;
	private GpuBuffer vertices;
	private GpuBuffer indices;
	private Pipeline pipeline;
	private UniformData values;
	private UniformRef projectionRef;
	private UniformRef viewRef;
	private SetLayout cubeSet;
	private int cubeBinding;
	private final SetCache cache = new SetCache();

	/**
	 * The vertices of the unit cube of the sky, for the facade's draw of the same cube.
	 * @return 8 positions, a copy
	 */
	public static float[] cubeVertices() {
		return SkyboxDrawer.CUBE_VERTICES.clone();
	}

	/**
	 * The indices of the unit cube of the sky, for the facade's draw of the same cube.
	 * @return 36 indices, a copy
	 */
	public static int[] cubeIndices() {
		return SkyboxDrawer.CUBE_INDICES.clone();
	}

	/**
	 * Whether the sky can be drawn through the render API on the device of {@code pass}: the objects are made at the first call,
	 * and again on another device. Nothing is recorded.
	 * @param pass the pass of the view being drawn, null for none
	 * @return false when the engine has to draw through the facade (no pass with pixels, a program that does not load, a pipeline
	 *         the device refuses)
	 */
	public boolean usable(final ViewPass pass) {
		return pass != null && !pass.isEmpty() && ready(pass.device());
	}

	/**
	 * Draw the cube map as the background of the view: one indexed draw of the cube, into the pass of the view. Nothing is
	 * recorded for a cube that is not sent yet (it is asked again at the next frame) or when {@link #usable} is false.
	 * @param pass the pass of the view being drawn
	 * @param cube the cube map ({@link TextureKind#CUBE}) of the device of the pass
	 * @param projection the projection of the view, in [-1, 1] as the facade's
	 * @param view the view matrix, with the rotation of the sky multiplied in
	 * @return true when the draw was recorded
	 */
	public boolean draw(final ViewPass pass, final GpuTexture cube, final Matrix4f projection, final Matrix4f view) {
		if (cube == null || cube.isDestroyed() || projection == null || !usable(pass)) {
			return false;
		}
		final ResourceSet cubeSet = cubeSet(cube);
		this.values.set(this.projectionRef, ClipSpace.zeroToOne(projection));
		this.values.set(this.viewRef, view);
		final RenderPassEncoder encoder = pass.encoder();
		encoder.setPipeline(this.pipeline);
		encoder.setVertexBuffer(0, this.vertices, 0);
		encoder.setIndexBuffer(this.indices, 0, IndexType.UINT32);
		encoder.bindSet(1, cubeSet);
		encoder.setDrawUniforms(this.values);
		encoder.drawIndexed(SkyboxDrawer.CUBE_INDICES.length, 0, 0);
		return true;
	}

	/** The set 1 of a cube: the same set while the cube is, made again when it is another texture or a destroyed one. */
	private ResourceSet cubeSet(final GpuTexture cube) {
		final List<Object> key = List.of(cube);
		return this.cache.get(this.device, this.cubeSet, key,
				() -> List.of(new ResourceBinding.Textures(this.cubeBinding, List.of(cube), this.device.sampler(SamplerDesc.LINEAR_CLAMP))));
	}

	/**
	 * The pipeline of the sky, for the tests.
	 * @return the pipeline, null before the first draw
	 */
	Pipeline pipeline() {
		return this.pipeline;
	}

	/**
	 * The program, for the tests.
	 * @return the program, null before the first use or when it cannot be drawn
	 */
	ShaderProgram program() {
		return this.program;
	}

	/**
	 * The Draw block as the last draw wrote it, for the tests.
	 * @return the values, null before the first use
	 */
	UniformData drawData() {
		return this.values;
	}

	/**
	 * How many times the set 1 was made, for the tests.
	 * @return the count
	 */
	int setBuilds() {
		return this.cache.builds();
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
		try {
			build(current);
			this.device = current;
			this.unusable = false;
			LOGGER.info("{}: the sky is drawn through the render API", this.program.label());
			return true;
		} catch (final RuntimeException e) {
			// a native program that does not load is a build without the native shaders: the sky is the facade's then
			LOGGER.warn("The sky cannot be drawn through the render API (a build without the native shaders?), it is drawn through the facade when it can be: {}",
					e.getMessage());
			release(current);
			this.device = current;
			this.unusable = true;
			return false;
		}
	}

	private void build(final RenderDevice current) {
		this.program = current.loadProgram(SkyboxDrawer.VERTEX, SkyboxDrawer.FRAGMENT);
		final SetLayout drawSet = this.program.reflection().set(2);
		if (drawSet == null || !drawSet.hasRingBlock()) {
			throw new RenderException(this.program.label(), "no Draw block (set 2, binding 0): the program reads the projection and the view there", "");
		}
		this.cubeSet = this.program.reflection().set(1);
		BindingLayout cubeLayout = null;
		if (this.cubeSet != null) {
			for (final BindingLayout binding : this.cubeSet.bindings()) {
				if (binding.kind() == BindingKind.TEXTURE && SkyboxDrawer.CUBE_MAP.equals(binding.name())) {
					cubeLayout = binding;
				}
			}
		}
		if (cubeLayout == null) {
			throw new RenderException(this.program.label(), "no sampler " + SkyboxDrawer.CUBE_MAP + " in set 1", "");
		}
		this.cubeBinding = cubeLayout.binding();
		this.values = UniformData.forBinding(2, drawSet.binding(0));
		this.projectionRef = this.program.uniform("in_matrixProjection");
		this.viewRef = this.program.uniform("in_matrixView");
		this.vertices = current.createBuffer(new BufferDesc("ege.skybox.vertices", (long) SkyboxDrawer.CUBE_VERTICES.length * Float.BYTES,
				EnumSet.of(BufferUsage.VERTEX), BufferUpdate.STATIC), MemorySegment.ofArray(SkyboxDrawer.CUBE_VERTICES));
		this.indices = current.createBuffer(new BufferDesc("ege.skybox.indices", (long) SkyboxDrawer.CUBE_INDICES.length * Integer.BYTES,
				EnumSet.of(BufferUsage.INDEX), BufferUpdate.STATIC), MemorySegment.ofArray(SkyboxDrawer.CUBE_INDICES));
		this.pipeline = current.pipeline(new PipelineState(this.program, SkyboxDrawer.LAYOUT, Topology.TRIANGLES, RasterState.DEFAULT,
				SkyboxDrawer.DEPTH, BlendState.OPAQUE), "ege.skybox");
	}

	/** Give the program, the buffers and the set back to their device (destroyLater), and forget the objects. */
	public void release() {
		release(this.device);
	}

	private void release(final RenderDevice owner) {
		this.cache.release();
		if (owner != null) {
			SkyboxDrawer.giveBack(owner, this.program);
			SkyboxDrawer.giveBack(owner, this.vertices);
			SkyboxDrawer.giveBack(owner, this.indices);
		}
		this.device = null;
		this.program = null;
		this.vertices = null;
		this.indices = null;
		this.pipeline = null;
		this.values = null;
		this.cubeSet = null;
		this.unusable = false;
	}

	private static void giveBack(final RenderDevice owner, final GpuObject object) {
		if (object != null && !object.isDestroyed()) {
			owner.destroyLater(object);
		}
	}
}
