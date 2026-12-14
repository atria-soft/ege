package org.atriasoft.ege.render;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.CompareFunc;
import org.atriasoft.gale.render.DepthState;
import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.RasterState;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.TransientSlice;
import org.atriasoft.gale.render.UniformData;
import org.atriasoft.gale.render.UniformRef;
import org.atriasoft.gale.render.VertexAttribute;
import org.atriasoft.gale.render.VertexBinding;
import org.atriasoft.gale.render.VertexFormat;
import org.atriasoft.gale.render.VertexLayout;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Debug shapes through gale's render API (lot R4.3f of gale/doc/RENDER_R4.md): triangles and lines in one colour, which the
 * debug drawing of ege's engines ({@link org.atriasoft.ege.engines.EnginePhysics} and the components that draw their own
 * debug view) used to draw with the facade's coloured 3D object of gale. The program is the native twin of that object's
 * ({@code shapeNative}: the projection and the view in the Draw block, the transformation and the colour as push constants),
 * the vertices of each draw are written into the ring of the frame ({@code Frame.transientVertices}, valid in this frame
 * only), a pipeline is made for each topology and each depth test / depth write / blending combination, at the first draw that
 * needs it (a handful for the whole engine).
 * <p>
 * The state is the one that object gave a draw: {@code depthTest} true tests {@code LESS} and writes the
 * depth only when {@code depthWrite} is true; {@code depthTest} false does not test (the facade left the test as the caller had
 * it: every view of ege has it on, this one says what it means); a colour whose alpha is under 1 is blended
 * ({@code SRC_ALPHA, ONE_MINUS_SRC_ALPHA}), an opaque one is not; no culling; filled polygons; lines of one pixel.
 * <p>
 * Lot R4.4a adds the fade of dementia's combat glows and overlays, {@link #fadedLines} and {@link #fadedTriangles}: the blend of
 * {@code glBlendFunc(CONSTANT_ALPHA, ONE_MINUS_CONSTANT_ALPHA)} ({@link BlendState#CONSTANT_ALPHA}, the same factors on the colour and
 * on the alpha channel: the images compare the four channels), with the constant {@code (0, 0, 0, alpha)} set for each draw (a
 * group of shapes of one alpha is one call or several, whichever the caller makes: the constant is set before each).
 * {@code depthTest} true with {@code depthWrite} false is the test without writing (the glows are tested, never written);
 * {@code depthTest} false neither tests nor writes (the first-person flashes).
 * <p>
 * {@link #begin} gives the pass of the view, the projection (in [-1, 1], as the facade's: converted once by
 * {@link ClipSpace#zeroToOne}, there, not for each shape) and the view matrix of the draws that follow, until {@link #end}; the
 * first shape after it writes them into the Draw block, the others find it written. Nothing is drawn, with one
 * warning, when there is no pass of the view with pixels, or the device cannot draw the program (a build without the native
 * shaders): there is no facade fallback, the facade's drawer is gone from ege with this class. Rendering thread only.
 */
public final class ShapeRenderer {
	private static final Logger LOGGER = LoggerFactory.getLogger(ShapeRenderer.class);
	/** The shader stages, in the data folder of ege. */
	private static final Uri VERTEX = new Uri("DATA", "shapeNative.vert", "ege");
	private static final Uri FRAGMENT = new Uri("DATA", "shapeNative.frag", "ege");
	/** One stream of positions, 3 floats, at location 0. */
	private static final VertexLayout LAYOUT = new VertexLayout(List.of(new VertexBinding(0, 3 * Float.BYTES, false)),
			List.of(new VertexAttribute(0, 0, VertexFormat.FLOAT3, 0)));
	private static final ValueLayout.OfFloat FLOAT = ValueLayout.JAVA_FLOAT_UNALIGNED;

	/** How a shape is blended. */
	enum Blend {
		/** Written as it is. */
		OPAQUE(BlendState.OPAQUE),
		/** {@code SRC_ALPHA, ONE_MINUS_SRC_ALPHA}: a colour whose alpha is under 1. */
		ALPHA(BlendState.ALPHA),
		/** {@code CONSTANT_ALPHA, ONE_MINUS_CONSTANT_ALPHA}, the constant set for each draw. */
		CONSTANT_ALPHA(BlendState.CONSTANT_ALPHA);

		private final BlendState state;

		Blend(final BlendState state) {
			this.state = state;
		}
	}

	/** What a pipeline is made for. */
	private record Key(Topology topology, boolean depthTest, boolean depthWrite, Blend blend) {
	}

	/** The device the objects below belong to, null before the first draw. */
	private RenderDevice device;
	/** The program cannot be drawn on {@link #device} (reported once). */
	private boolean unusable;
	private ShaderProgram program;
	private UniformData draw;
	private UniformData push;
	private UniformRef projectionRef;
	private UniformRef viewRef;
	private UniformRef transformRef;
	private UniformRef colorRef;
	private final Map<Key, Pipeline> pipelines = new HashMap<>();
	private final Set<Key> failedKeys = new HashSet<>();
	private ViewPass pass;
	/** The projection of the view in [0, 1], converted once by {@link #begin}; null without a projection. */
	private Matrix4f clipProjection;
	private Matrix4f view;
	/** Whether the Draw block holds the projection and the view of this {@link #begin}: written by the first shape after it. */
	private boolean blockWritten;
	private boolean warnedNoPass;
	private int drawn;
	/** The floats of the vertices of a list, kept from one shape to the next. */
	private float[] floats = new float[0];

	/**
	 * Start the draws of a view: until {@link #end} the shapes go into its pass.
	 * @param viewPass the pass of the view being drawn, null for none (nothing is drawn, one warning)
	 * @param projectionMatrix the projection of the view, in [-1, 1] as the facade's
	 * @param viewMatrix the view matrix (the camera's)
	 */
	public void begin(final ViewPass viewPass, final Matrix4f projectionMatrix, final Matrix4f viewMatrix) {
		this.pass = viewPass;
		// converted once for all the groups of the view, and written once into the Draw block by the first of them
		this.clipProjection = projectionMatrix == null ? null : ClipSpace.zeroToOne(projectionMatrix);
		this.view = viewMatrix;
		this.blockWritten = false;
	}

	/** The draws of the view are done. */
	public void end() {
		this.pass = null;
		this.clipProjection = null;
		this.view = null;
		this.blockWritten = false;
	}

	/**
	 * Draw triangles (three vertices each).
	 * @param vertices the corners, in the local space of {@code transform}
	 * @param color the colour; an alpha under 1 blends
	 * @param transform the place of the shape in the world
	 * @param depthTest whether the depth test ({@code LESS}) applies
	 * @param depthWrite whether the shape writes its depth (with the test only)
	 * @return true when the shape was recorded
	 */
	public boolean triangles(final List<Vector3f> vertices, final Color color, final Matrix4f transform, final boolean depthTest,
			final boolean depthWrite) {
		return shape(Topology.TRIANGLES, vertices, color, transform, depthTest, depthWrite, Float.NaN);
	}

	/**
	 * Draw triangles blended by a constant alpha ({@code CONSTANT_ALPHA, ONE_MINUS_CONSTANT_ALPHA}, whatever the alpha of the colour).
	 * @param vertices the corners, in the local space of {@code transform}
	 * @param color the colour
	 * @param transform the place of the shape in the world
	 * @param depthTest whether the depth test ({@code LESS}) applies
	 * @param depthWrite whether the shape writes its depth (with the test only)
	 * @param alpha the blend constant, in [0, 1]
	 * @return true when the shape was recorded
	 */
	public boolean fadedTriangles(final List<Vector3f> vertices, final Color color, final Matrix4f transform, final boolean depthTest,
			final boolean depthWrite, final float alpha) {
		return shape(Topology.TRIANGLES, vertices, color, transform, depthTest, depthWrite, ShapeRenderer.checkAlpha(alpha));
	}

	/**
	 * Draw triangles blended by a constant alpha, from plain floats: the same as {@link #fadedTriangles(List, Color, Matrix4f,
	 * boolean, boolean, float)} (the vertices reach the ring of the frame as the same floats), and no vector is made per vertex.
	 * @param xyz the corners, three floats each (x, y, z), in the local space of {@code transform}; read only, not kept
	 * @param vertexCount how many corners of {@code xyz} are drawn (a multiple of three for triangles), from its start
	 * @param color the colour
	 * @param transform the place of the shape in the world
	 * @param depthTest whether the depth test ({@code LESS}) applies
	 * @param depthWrite whether the shape writes its depth (with the test only)
	 * @param alpha the blend constant, in [0, 1]
	 * @return true when the shape was recorded
	 */
	public boolean fadedTriangles(final float[] xyz, final int vertexCount, final Color color, final Matrix4f transform,
			final boolean depthTest, final boolean depthWrite, final float alpha) {
		if (xyz == null || vertexCount < 0 || (long) vertexCount * 3 > xyz.length) {
			throw new IllegalArgumentException("vertexCount " + vertexCount + " does not fit the floats given: "
					+ (xyz == null ? "none" : xyz.length));
		}
		return shape(Topology.TRIANGLES, xyz, vertexCount, color, transform, depthTest, depthWrite, ShapeRenderer.checkAlpha(alpha));
	}

	/**
	 * Draw lines (two vertices each).
	 * @param vertices the ends, in the local space of {@code transform}
	 * @param color the colour; an alpha under 1 blends
	 * @param transform the place of the shape in the world
	 * @param depthTest whether the depth test ({@code LESS}) applies
	 * @param depthWrite whether the shape writes its depth (with the test only)
	 * @return true when the shape was recorded
	 */
	public boolean lines(final List<Vector3f> vertices, final Color color, final Matrix4f transform, final boolean depthTest,
			final boolean depthWrite) {
		return shape(Topology.LINES, vertices, color, transform, depthTest, depthWrite, Float.NaN);
	}

	/**
	 * Draw lines blended by a constant alpha ({@code CONSTANT_ALPHA, ONE_MINUS_CONSTANT_ALPHA}, whatever the alpha of the colour).
	 * @param vertices the ends, in the local space of {@code transform}
	 * @param color the colour
	 * @param transform the place of the shape in the world
	 * @param depthTest whether the depth test ({@code LESS}) applies
	 * @param depthWrite whether the shape writes its depth (with the test only)
	 * @param alpha the blend constant, in [0, 1]
	 * @return true when the shape was recorded
	 */
	public boolean fadedLines(final List<Vector3f> vertices, final Color color, final Matrix4f transform, final boolean depthTest,
			final boolean depthWrite, final float alpha) {
		return shape(Topology.LINES, vertices, color, transform, depthTest, depthWrite, ShapeRenderer.checkAlpha(alpha));
	}

	private static float checkAlpha(final float alpha) {
		if (!(alpha >= 0f && alpha <= 1f)) {
			throw new IllegalArgumentException("the blend constant is an alpha in [0, 1]: " + alpha);
		}
		return alpha;
	}

	/* a list goes through the floats of the renderer, so that both ways write the same ring */
	private boolean shape(final Topology topology, final List<Vector3f> vertices, final Color color, final Matrix4f transform,
			final boolean depthTest, final boolean depthWrite, final float fade) {
		final int count = vertices.size();
		if (count == 0) {
			return false;
		}
		if (this.floats.length < count * 3) {
			this.floats = new float[count * 3];
		}
		int at = 0;
		for (final Vector3f vertex : vertices) {
			this.floats[at] = vertex.x();
			this.floats[at + 1] = vertex.y();
			this.floats[at + 2] = vertex.z();
			at += 3;
		}
		return shape(topology, this.floats, count, color, transform, depthTest, depthWrite, fade);
	}

	/* fade: the constant alpha of a faded shape, NaN for a shape that is not */
	private boolean shape(final Topology topology, final float[] xyz, final int vertexCount, final Color color, final Matrix4f transform,
			final boolean depthTest, final boolean depthWrite, final float fade) {
		if (vertexCount == 0) {
			return false;
		}
		final ViewPass current = this.pass;
		if (current == null || current.isEmpty() || this.clipProjection == null) {
			if (!this.warnedNoPass) {
				this.warnedNoPass = true;
				LOGGER.warn("A debug shape is drawn outside the pass of a view with pixels (or without a projection): not drawn");
			}
			return false;
		}
		this.warnedNoPass = false;
		if (!ready(current.device())) {
			return false;
		}
		final Blend blend = !Float.isNaN(fade) ? Blend.CONSTANT_ALPHA : color.a() < 1.0f ? Blend.ALPHA : Blend.OPAQUE;
		final Pipeline pipeline = pipeline(new Key(topology, depthTest, depthTest && depthWrite, blend));
		if (pipeline == null) {
			return false;
		}
		final Matrix4f world = transform == null ? Matrix4f.IDENTITY : transform;
		if (!this.blockWritten) {
			// the block of the view, the same for every shape until end(): the draws below copy it at setDrawUniforms
			this.draw.set(this.projectionRef, this.clipProjection);
			this.draw.set(this.viewRef, this.view);
			this.blockWritten = true;
		}
		this.push.set(this.transformRef, world);
		this.push.set(this.colorRef, color);
		// the vertices go into the ring of the frame: written now, valid in this frame only
		final TransientSlice slice = current.transientVertices((long) vertexCount * 3 * Float.BYTES);
		// one by one: MemorySegment.copy from an array makes a view of it at each call (about 4 KB a frame in the game)
		final MemorySegment memory = slice.memory();
		final int floats = vertexCount * 3;
		for (int i = 0; i < floats; i++) {
			memory.set(ShapeRenderer.FLOAT, (long) i * Float.BYTES, xyz[i]);
		}
		final RenderPassEncoder encoder = current.encoder();
		encoder.setPipeline(pipeline);
		if (blend == Blend.CONSTANT_ALPHA) {
			// the constant is dynamic state: set for this draw, whatever the draw before it left
			encoder.setBlendConstant(0f, 0f, 0f, fade);
		}
		encoder.setVertexBuffer(0, slice);
		encoder.setDrawUniforms(this.draw);
		encoder.pushConstants(this.push);
		encoder.draw(vertexCount, 0);
		this.drawn++;
		return true;
	}

	private Pipeline pipeline(final Key key) {
		Pipeline found = this.pipelines.get(key);
		if (found == null) {
			if (this.failedKeys.contains(key)) {
				return null;
			}
			try {
				found = this.device.pipeline(new PipelineState(this.program, ShapeRenderer.LAYOUT, key.topology(), RasterState.DEFAULT,
						new DepthState(key.depthTest(), key.depthWrite(), CompareFunc.LESS),
						key.blend().state), "ege.shapes");
			} catch (final RuntimeException e) {
				LOGGER.error("No pipeline for the debug shapes on this device for {}: they are not drawn", key, e);
				this.failedKeys.add(key);
				return null;
			}
			this.pipelines.put(key, found);
		}
		return found;
	}

	/**
	 * How many shapes were recorded, for the tests and the probes.
	 * @return the count
	 */
	public int drawCount() {
		return this.drawn;
	}

	/**
	 * How many pipelines were made, for the tests.
	 * @return the count
	 */
	int pipelineCount() {
		return this.pipelines.size();
	}

	/**
	 * The state of the pipeline made for a kind of draw, for the tests.
	 * @param topology the topology
	 * @param depthTest whether the depth test applies
	 * @param depthWrite whether the depth is written (only with the test)
	 * @param blend how the colour is blended
	 * @return the state, null when no such pipeline was made
	 */
	PipelineState pipelineStateOf(final Topology topology, final boolean depthTest, final boolean depthWrite, final Blend blend) {
		final Pipeline found = this.pipelines.get(new Key(topology, depthTest, depthTest && depthWrite, blend));
		return found == null ? null : found.state();
	}

	/**
	 * The push constants as the last draw wrote them, for the tests.
	 * @return the values, null before the first draw
	 */
	UniformData pushData() {
		return this.push;
	}

	/**
	 * The Draw block as the last shape left it, for the tests.
	 * @return the block, null before the first draw
	 */
	UniformData drawData() {
		return this.draw;
	}

	/**
	 * The program, for the tests.
	 * @return the program, null before the first draw or when it cannot be drawn
	 */
	ShaderProgram program() {
		return this.program;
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
			this.program = current.loadProgram(ShapeRenderer.VERTEX, ShapeRenderer.FRAGMENT);
			final SetLayout drawSet = this.program.reflection().set(2);
			if (drawSet == null || !drawSet.hasRingBlock() || this.program.reflection().pushConstants() == null) {
				throw new RenderException(this.program.label(), "no Draw block (set 2) or no push constants: the program reads the view and the colour there", "");
			}
			this.draw = UniformData.forBinding(2, drawSet.binding(0));
			this.push = UniformData.forPushConstants(this.program.reflection().pushConstants());
			this.projectionRef = this.program.uniform("in_matrixProjection");
			this.viewRef = this.program.uniform("in_matrixView");
			this.transformRef = this.program.uniform("in_matrixTransformation");
			this.colorRef = this.program.uniform("in_colors");
			this.device = current;
			this.unusable = false;
			this.blockWritten = false;
			LOGGER.info("{}: the debug shapes are drawn through the render API", this.program.label());
			return true;
		} catch (final RuntimeException e) {
			LOGGER.warn("The debug shapes cannot be drawn through the render API (a build without the native shaders?), they are not drawn: {}",
					e.getMessage());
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

	/** Give the program (and its pipelines) back to its device, and forget the objects. */
	public void release() {
		if (this.device != null && this.program != null && !this.program.isDestroyed()) {
			this.device.destroyLater(this.program);
		}
		this.device = null;
		this.program = null;
		this.draw = null;
		this.push = null;
		this.projectionRef = null;
		this.viewRef = null;
		this.transformRef = null;
		this.colorRef = null;
		this.pipelines.clear();
		this.failedKeys.clear();
		this.unusable = false;
		this.blockWritten = false;
	}
}
