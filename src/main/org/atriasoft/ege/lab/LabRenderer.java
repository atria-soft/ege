package org.atriasoft.ege.lab;

import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import org.atriasoft.ege.camera.Camera;
import org.atriasoft.ege.engines.EngineShadow;
import org.atriasoft.ege.engines.ShadowCaster;
import org.atriasoft.ege.render.SceneView;
import org.atriasoft.ege.render.ViewPass;
import org.atriasoft.ege.render.ViewSet0;
import org.atriasoft.ege.shadow.ShadowDepthDraw;
import org.atriasoft.etk.Color;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.CompareFunc;
import org.atriasoft.gale.render.DepthState;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.GpuObject;
import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.RasterState;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.ShaderProgram;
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
 * Draws a lab through gale's render API (lot R4.3g of gale/doc/RENDER_R4.md): the ground with its grid, the content
 * ({@link LabMesh}), the overlay of the lab and the human figure, lit by the sun of the lab with the cascaded shadows of ege's
 * shadow engine (the opaque triangles of the content and the human cast them, registered as a {@link ShadowCaster} of the render
 * API; everything lit receives them; the overlay casts none), then the translucent triangles (blended, the depth tested but not
 * written), the lines, the lines on top (those of the overlay after those of the content each time).
 * <p>
 * The programs are the native {@code lab/labLitNative} and {@code lab/labLineNative}: the view is the set 0 of gale
 * ({@link ViewSet0}, written once per draw of a view, the shadows of the free view or none along an axis), the sun of the lab is the
 * Draw block of set 2 of the lit program, the {@code in_grid} flag of the ground a push constant. One pipeline per kind of
 * draw (lit, lit translucent, lines, lines on top), made on the device of the first draw; the state is the one the facade gave
 * these draws (measured, not read from the flags the caller left): no culling, depth test {@code LESS} with write, no blending for the lit
 * triangles; {@code ALPHA} and no depth write for the translucent ones; the lines tested with write and blended (the facade
 * left the blending of the translucent step on), those on top with no depth test.
 * <p>
 * One vertex buffer per layer and per part of the content (a content of many parts: a forest in cells), made when the part
 * comes and given back ({@code destroyLater}) when it goes; the layers of the overlay are written into the ring of the frame
 * ({@link ViewPass#transientVertices}) at each draw, the overlay being small and changing as the lab wishes. Nothing is written
 * into a buffer after it is made (the rule of the render API: one upload before the draws). {@link #release()} gives everything
 * back, from any thread. There is <b>no fallback on the facade</b>: a program that does not load (a jar built without the native
 * shaders) draws no 3D, with one error, the panels still work; neither is there one where the facade cannot run. Created and drawn
 * on the rendering thread.
 */
final class LabRenderer {

	private static final Logger LOGGER = LoggerFactory.getLogger(LabRenderer.class);
	/** Unit direction towards the sun: east-south-east, 49 degrees high (shadows fall west, to the left). */
	static final Vector3f TO_SUN = new Vector3f(0.6f, 0.75f, 0.25f).normalize();
	static final Vector3f SUN_COLOR = new Vector3f(0.78f, 0.74f, 0.66f);
	static final Vector3f SKY_AMBIENT = new Vector3f(0.42f, 0.46f, 0.52f);
	static final Vector3f GROUND_AMBIENT = new Vector3f(0.25f, 0.24f, 0.20f);
	static final float SHADOW_STRENGTH = 0.8f;
	/**
	 * The ground: a square of this half side, metres, around the origin, two triangles. Its depth is the one of its plane at each
	 * pixel, worked out by the fragment stage of {@code labLitNative} (the near plane cuts these triangles, and the depth the
	 * rasterizer interpolates from such a cut is off by up to 100 units of the 24 bits); smaller tiles would leave the depth right
	 * too, but they move the grid lines by a level on thousands of pixels (gale/doc/RENDER_R4.md 8.9).
	 */
	static final float GROUND_HALF = 2000.0f;
	static final Color GROUND = new Color(0x9A / 255.0f, 0xAE / 255.0f, 0x72 / 255.0f, 1.0f);

	private static final Uri LIT_VERTEX = new Uri("DATA", "lab/labLitNative.vert", "ege");
	private static final Uri LIT_FRAGMENT = new Uri("DATA", "lab/labLitNative.frag", "ege");
	private static final Uri LINE_VERTEX = new Uri("DATA", "lab/labLineNative.vert", "ege");
	private static final Uri LINE_FRAGMENT = new Uri("DATA", "lab/labLineNative.frag", "ege");
	/** Position (location 0), normal (2) and colour (3) of a lit vertex, in one interleaved stream. */
	private static final VertexLayout LIT_LAYOUT = new VertexLayout(
			List.of(new VertexBinding(0, LabMesh.LIT_FLOATS * Float.BYTES, false)),
			List.of(new VertexAttribute(0, 0, VertexFormat.FLOAT3, 0),
					new VertexAttribute(2, 0, VertexFormat.FLOAT3, 3 * Float.BYTES),
					new VertexAttribute(3, 0, VertexFormat.FLOAT4, 6 * Float.BYTES)));
	/** Position (location 0) and colour (3) of a vertex of a line. */
	private static final VertexLayout LINE_LAYOUT = new VertexLayout(
			List.of(new VertexBinding(0, LabMesh.LINE_FLOATS * Float.BYTES, false)),
			List.of(new VertexAttribute(0, 0, VertexFormat.FLOAT3, 0),
					new VertexAttribute(3, 0, VertexFormat.FLOAT4, 3 * Float.BYTES)));
	/** Translucent triangles: the depth is tested, never written. */
	private static final DepthState DEPTH_READ = new DepthState(true, false, CompareFunc.LESS);

	/**
	 * The vertices of a layer: a buffer of the device made when they come ({@code floats}, the first {@code size} floats of it),
	 * or, for the overlay, the ring of the frame at each draw.
	 */
	private static final class Layer {
		private final int floatsPerVertex;
		private final boolean ring;
		private LabMesh.Floats source;
		private int size;
		private GpuBuffer buffer;
		private RenderDevice device;

		Layer(final int floatsPerVertex, final boolean ring) {
			this.floatsPerVertex = floatsPerVertex;
			this.ring = ring;
		}

		/** Show the first {@code count} floats of {@code floats} (the buffer is made, or made again, by {@link #ensure}). */
		void fill(final LabMesh.Floats floats, final int count) {
			giveBack();
			this.source = count > 0 ? floats : null;
			this.size = count;
		}

		int vertices() {
			return this.size / this.floatsPerVertex;
		}

		/** Make the buffer on {@code current} when there are vertices and it is not made there yet. */
		void ensure(final RenderDevice current) {
			if (this.ring || this.source == null || current == null) {
				return;
			}
			if (this.buffer != null && this.device == current && !this.buffer.isDestroyed()) {
				return;
			}
			giveBack();
			final long bytes = (long) this.size * Float.BYTES;
			this.buffer = current.createBuffer(new BufferDesc("ege.lab.vertices", bytes, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.STATIC),
					MemorySegment.ofArray(this.source.data()).asSlice(0, bytes));
			this.device = current;
		}

		/** The vertex buffer of the layer, null while it has none (nothing to draw, or not made yet). */
		GpuBuffer buffer() {
			return this.buffer != null && !this.buffer.isDestroyed() ? this.buffer : null;
		}

		/** Write the vertices into the ring of the frame and bind them; false when there is nothing to draw. */
		boolean bind(final ViewPass pass, final RenderPassEncoder encoder) {
			if (this.source == null) {
				return false;
			}
			if (this.ring) {
				final long bytes = (long) this.size * Float.BYTES;
				final TransientSlice slice = pass.transientVertices(bytes);
				if (slice == null) {
					// the pass is outside a frame: nothing to write the vertices into
					return false;
				}
				MemorySegment.copy(MemorySegment.ofArray(this.source.data()), 0L, slice.memory(), 0L, bytes);
				encoder.setVertexBuffer(0, slice);
				return true;
			}
			final GpuBuffer made = buffer();
			if (made == null) {
				return false;
			}
			encoder.setVertexBuffer(0, made, 0);
			return true;
		}

		/** Give the buffer back to its device (destroyLater: any thread), keep what is shown. */
		void giveBack() {
			if (this.buffer != null && this.device != null && !this.buffer.isDestroyed()) {
				this.device.destroyLater(this.buffer);
			}
			this.buffer = null;
			this.device = null;
		}

		/** Give everything back: nothing is shown any more. */
		void clear() {
			giveBack();
			this.source = null;
			this.size = 0;
		}
	}

	/** The layers of a part of the content, filled once when it comes and kept while it stays shown. */
	private static final class Part {
		private final Layer opaque = new Layer(LabMesh.LIT_FLOATS, false);
		private final Layer translucent = new Layer(LabMesh.LIT_FLOATS, false);
		private final Layer lines = new Layer(LabMesh.LINE_FLOATS, false);
		private final Layer linesOnTop = new Layer(LabMesh.LINE_FLOATS, false);

		Part(final LabMesh mesh) {
			this.opaque.fill(mesh.opaque(), mesh.opaque().size());
			this.translucent.fill(mesh.translucent(), mesh.translucent().size());
			this.lines.fill(mesh.lines(), mesh.lines().size());
			this.linesOnTop.fill(mesh.linesOnTop(), mesh.linesOnTop().size());
		}

		Layer[] layers() {
			return new Layer[] { this.opaque, this.translucent, this.lines, this.linesOnTop };
		}
	}

	/** What casts into the depth passes of the shadow engine: through the render API. */
	private final class Caster implements ShadowCaster {
		@Override
		public boolean drawsThroughRenderApi() {
			return true;
		}

		@Override
		public void renderShadowDepth() {
			// the contract of the facade: not used
		}

		@Override
		public void renderShadowDepth(final ShadowDepthDraw draw) {
			castShadows(draw);
		}
	}

	private final EngineShadow shadowEngine;
	private final ViewSet0 set0 = new ViewSet0();
	/** The camera the view matrix of each draw is given through (the set 0 writes the matrix of its camera). */
	private final Camera camera = new Camera();
	private final Layer ground = new Layer(LabMesh.LIT_FLOATS, false);
	/** Whether the ground is left out while the eye is under it (off: it is drawn from both sides). */
	private boolean groundHiddenBelow;
	/** The parts of the content shown, each with its layers, in their order. */
	private final Map<LabMesh, Part> parts = new IdentityHashMap<>();
	private final List<Part> drawn = new ArrayList<>();
	private final Layer human = new Layer(LabMesh.LIT_FLOATS, false);
	private final Layer overlayOpaque = new Layer(LabMesh.LIT_FLOATS, true);
	private final Layer overlayTranslucent = new Layer(LabMesh.LIT_FLOATS, true);
	private final Layer overlayLines = new Layer(LabMesh.LINE_FLOATS, true);
	private final Layer overlayLinesOnTop = new Layer(LabMesh.LINE_FLOATS, true);
	private final ShadowCaster caster = new Caster();
	/** What the layers hold. */
	private List<LabMesh> shownContent = List.of();
	private LabMesh shownOverlay;
	private LabMesh shownHuman;
	private boolean released;

	/** The device the programs and pipelines below belong to, null before the first draw. */
	private RenderDevice device;
	/** The programs cannot be drawn on {@link #device} (told once): the lab draws no 3D. */
	private boolean unusable;
	private ShaderProgram litProgram;
	private ShaderProgram lineProgram;
	private Pipeline lit;
	private Pipeline litTranslucent;
	private Pipeline lines;
	private Pipeline linesOnTop;
	private UniformData sun;
	private UniformData push;
	private UniformRef eyeRef;
	private UniformRef toSunRef;
	private UniformRef sunColorRef;
	private UniformRef skyAmbientRef;
	private UniformRef groundAmbientRef;
	private UniformRef shadowStrengthRef;
	private UniformRef gridRef;
	private boolean warnedNoPass;
	private boolean warnedNoSet0;
	private ViewSet0.Shadows lastShadows = ViewSet0.Shadows.none();

	/** Register the caster of the shadows with {@code shadowEngine}; the ground is the first thing shown. */
	LabRenderer(final EngineShadow shadowEngine) {
		this.shadowEngine = shadowEngine;
		final LabMesh plane = new LabMesh();
		plane.quad(GROUND, new Vector3f(-GROUND_HALF, 0.0f, -GROUND_HALF), new Vector3f(-GROUND_HALF, 0.0f, GROUND_HALF),
				new Vector3f(GROUND_HALF, 0.0f, GROUND_HALF), new Vector3f(GROUND_HALF, 0.0f, -GROUND_HALF));
		this.ground.fill(plane.opaque(), plane.opaque().size());
		if (shadowEngine != null) {
			shadowEngine.addShadowCaster(this.caster);
		}
	}

	/**
	 * Make what needs the encoder outside any pass: the dummy shadow map of the set 0. Called by the lab view before its shadow
	 * maps and its passes, with the device and the frame being drawn.
	 * @param current the device of the frame, null outside a frame (nothing is made)
	 * @param frame the frame being drawn, null outside one
	 */
	void prepare(final RenderDevice current, final Frame frame) {
		if (this.released || current == null || frame == null) {
			return;
		}
		try {
			this.set0.prepare(current, frame);
		} catch (final RuntimeException e) {
			if (!this.warnedNoSet0) {
				this.warnedNoSet0 = true;
				LOGGER.warn("The dummy shadow map of the lab cannot be made: the lab draws no 3D ({})", e.getMessage());
			}
		}
	}

	/**
	 * Show the parts of {@code content}, the overlay ({@code null}: none) and the human figure ({@code null}: hidden)
	 * from this frame on. A part already shown (the same mesh) keeps its buffers: only the parts that come are filled,
	 * those that go are given back (on the device of the frame, outside any pass: the buffers are made here, once).
	 */
	void show(final List<LabMesh> content, final LabMesh overlay, final LabMesh figure) {
		if (this.released) {
			return;
		}
		if (!sameMeshes(content, this.shownContent)) {
			this.shownContent = List.copyOf(content);
			final Map<LabMesh, Part> kept = new IdentityHashMap<>();
			this.drawn.clear();
			for (final LabMesh mesh : this.shownContent) {
				if (kept.containsKey(mesh)) {
					continue;
				}
				Part part = this.parts.remove(mesh);
				if (part == null) {
					part = new Part(mesh);
				}
				kept.put(mesh, part);
				this.drawn.add(part);
			}
			for (final Part gone : this.parts.values()) {
				for (final Layer layer : gone.layers()) {
					layer.clear();
				}
			}
			this.parts.clear();
			this.parts.putAll(kept);
		}
		if (overlay != this.shownOverlay) {
			this.shownOverlay = overlay;
			final LabMesh mesh = overlay != null ? overlay : new LabMesh();
			this.overlayOpaque.fill(mesh.opaque(), mesh.opaque().size());
			this.overlayTranslucent.fill(mesh.translucent(), mesh.translucent().size());
			this.overlayLines.fill(mesh.lines(), mesh.lines().size());
			this.overlayLinesOnTop.fill(mesh.linesOnTop(), mesh.linesOnTop().size());
		}
		if (figure != this.shownHuman) {
			this.shownHuman = figure;
			final LabMesh mesh = figure != null ? figure : new LabMesh();
			this.human.fill(mesh.opaque(), mesh.opaque().size());
		}
		final RenderDevice current = Gale.getContext() == null ? null : Gale.getContext().getRenderDevice();
		makeBuffers(current);
	}

	/** Make the buffers of the layers that have vertices and no buffer on {@code current} (the parts that came, a new device). */
	private void makeBuffers(final RenderDevice current) {
		if (current == null) {
			return;
		}
		this.ground.ensure(current);
		this.human.ensure(current);
		for (final Part part : this.drawn) {
			for (final Layer layer : part.layers()) {
				layer.ensure(current);
			}
		}
	}

	/** Draw into the depth pass of a cascade of the shadow engine: the opaque content and the human figure. */
	private void castShadows(final ShadowDepthDraw draw) {
		if (this.released) {
			return;
		}
		for (final Part part : this.drawn) {
			cast(draw, part.opaque);
		}
		cast(draw, this.human);
	}

	private static void cast(final ShadowDepthDraw draw, final Layer layer) {
		final GpuBuffer buffer = layer.buffer();
		if (buffer != null) {
			draw.draw(Matrix4f.IDENTITY, LIT_LAYOUT, List.of(buffer), null, null, layer.vertices(), Topology.TRIANGLES);
		}
	}

	/** Whether {@code a} and {@code b} hold the same meshes (the same objects) in the same order. */
	private static boolean sameMeshes(final List<LabMesh> a, final List<LabMesh> b) {
		if (a.size() != b.size()) {
			return false;
		}
		for (int i = 0; i < a.size(); i++) {
			if (a.get(i) != b.get(i)) {
				return false;
			}
		}
		return true;
	}

	/** Leave the ground out while the eye is under it, to see what lies below (off by default). */
	void setGroundHiddenBelow(final boolean hidden) {
		this.groundHiddenBelow = hidden;
	}

	/**
	 * Draw the scene into the pass of a view, with the shadows of this frame (drawn already, ahead of the view).
	 * @param pass the pass of the view (its rectangle is the one the projection is made for)
	 * @param projection the projection of the view, in [-1, 1] as the facade's (converted for the render API here)
	 * @param view the view matrix
	 * @param eye the place of the eye
	 * @return true when the view was recorded
	 */
	boolean draw(final ViewPass pass, final Matrix4f projection, final Matrix4f view, final Vector3f eye) {
		return draw(pass, projection, view, eye, true);
	}

	/**
	 * Draw the scene as {@link #draw(ViewPass, Matrix4f, Matrix4f, Vector3f)}, with the shadows or without them
	 * ({@code shadowed} false: a view the shadow maps were not made for, such as one with no perspective).
	 * @return true when the view was recorded, false when nothing was (no pass with pixels, programs that do not load, no dummy map)
	 */
	boolean draw(final ViewPass pass, final Matrix4f projection, final Matrix4f view, final Vector3f eye, final boolean shadowed) {
		if (this.released) {
			return false;
		}
		if (pass == null || pass.isEmpty()) {
			if (!this.warnedNoPass) {
				this.warnedNoPass = true;
				LOGGER.warn("A view of the lab is drawn outside the pass of a view with pixels: not drawn");
			}
			return false;
		}
		this.warnedNoPass = false;
		final RenderDevice current = pass.device();
		if (!ready(current) || this.set0.dummyMap() == null) {
			return false;
		}
		makeBuffers(current);
		final ViewSet0.Shadows shadows = shadowed ? ViewSet0.Shadows.of(this.shadowEngine) : ViewSet0.Shadows.none();
		this.lastShadows = shadows;
		this.camera.setViewMatrix(view);
		this.camera.setPosition(eye);
		this.set0.write(new SceneView("lab", this.camera, projection, pass.viewport()), shadows);
		this.sun.set(this.eyeRef, eye);
		this.sun.set(this.toSunRef, TO_SUN);
		this.sun.set(this.sunColorRef, SUN_COLOR);
		this.sun.set(this.skyAmbientRef, SKY_AMBIENT);
		this.sun.set(this.groundAmbientRef, GROUND_AMBIENT);
		this.sun.set(this.shadowStrengthRef, SHADOW_STRENGTH);
		final RenderPassEncoder encoder = pass.encoder();
		beginLit(encoder, current, shadows, this.lit);
		if (!this.groundHiddenBelow || eye.y() >= 0.0f) {
			this.push.set(this.gridRef, 1);
			encoder.pushConstants(this.push);
			drawLayer(pass, encoder, this.ground, LabMesh.LIT_FLOATS);
			this.push.set(this.gridRef, 0);
			encoder.pushConstants(this.push);
		}
		for (final Part part : this.drawn) {
			drawLayer(pass, encoder, part.opaque, LabMesh.LIT_FLOATS);
		}
		drawLayer(pass, encoder, this.human, LabMesh.LIT_FLOATS);
		drawLayer(pass, encoder, this.overlayOpaque, LabMesh.LIT_FLOATS);
		beginLit(encoder, current, shadows, this.litTranslucent);
		for (final Part part : this.drawn) {
			drawLayer(pass, encoder, part.translucent, LabMesh.LIT_FLOATS);
		}
		drawLayer(pass, encoder, this.overlayTranslucent, LabMesh.LIT_FLOATS);
		beginLines(encoder, current, shadows, this.lines);
		for (final Part part : this.drawn) {
			drawLayer(pass, encoder, part.lines, LabMesh.LINE_FLOATS);
		}
		drawLayer(pass, encoder, this.overlayLines, LabMesh.LINE_FLOATS);
		beginLines(encoder, current, shadows, this.linesOnTop);
		for (final Part part : this.drawn) {
			drawLayer(pass, encoder, part.linesOnTop, LabMesh.LINE_FLOATS);
		}
		drawLayer(pass, encoder, this.overlayLinesOnTop, LabMesh.LINE_FLOATS);
		return true;
	}

	/** A pipeline of the lit program: the set 0 of the view, the sun, the flag of the ground off. */
	private void beginLit(final RenderPassEncoder encoder, final RenderDevice current, final ViewSet0.Shadows shadows,
			final Pipeline pipeline) {
		encoder.setPipeline(pipeline);
		this.set0.bind(encoder, current, shadows);
		encoder.setDrawUniforms(this.sun);
		this.push.set(this.gridRef, 0);
		encoder.pushConstants(this.push);
	}

	/** A pipeline of the line program: the set 0 of the view alone. */
	private void beginLines(final RenderPassEncoder encoder, final RenderDevice current, final ViewSet0.Shadows shadows,
			final Pipeline pipeline) {
		encoder.setPipeline(pipeline);
		this.set0.bind(encoder, current, shadows);
	}

	private static void drawLayer(final ViewPass pass, final RenderPassEncoder encoder, final Layer layer, final int floatsPerVertex) {
		final int vertices = layer.size / floatsPerVertex;
		if (vertices > 0 && layer.bind(pass, encoder)) {
			encoder.draw(vertices, 0);
		}
	}

	/** The programs and pipelines on {@code current}, made again when the device changed; false when the lab cannot draw there. */
	private boolean ready(final RenderDevice current) {
		if (current == null) {
			return false;
		}
		if (this.device == current && (this.unusable || this.litProgram != null && !this.litProgram.isDestroyed())) {
			return !this.unusable;
		}
		dropObjects();
		try {
			this.litProgram = current.loadProgram(LIT_VERTEX, LIT_FRAGMENT);
			this.lineProgram = current.loadProgram(LINE_VERTEX, LINE_FRAGMENT);
			final SetLayout drawSet = this.litProgram.reflection().set(2);
			if (drawSet == null || !drawSet.hasRingBlock() || this.litProgram.reflection().pushConstants() == null) {
				throw new RenderException(this.litProgram.label(), "no Draw block (set 2) or no push constants: the program reads the sun and the grid there",
						"");
			}
			this.sun = UniformData.forBinding(2, drawSet.binding(0));
			this.push = UniformData.forPushConstants(this.litProgram.reflection().pushConstants());
			this.eyeRef = this.litProgram.uniform("in_eye");
			this.toSunRef = this.litProgram.uniform("in_toSun");
			this.sunColorRef = this.litProgram.uniform("in_sunColor");
			this.skyAmbientRef = this.litProgram.uniform("in_skyAmbient");
			this.groundAmbientRef = this.litProgram.uniform("in_groundAmbient");
			this.shadowStrengthRef = this.litProgram.uniform("in_shadowStrength");
			this.gridRef = this.litProgram.uniform("in_grid");
			this.lit = current.pipeline(new PipelineState(this.litProgram, LIT_LAYOUT, Topology.TRIANGLES, RasterState.DEFAULT,
					DepthState.LESS_WRITE, BlendState.OPAQUE), "ege.lab.lit");
			this.litTranslucent = current.pipeline(new PipelineState(this.litProgram, LIT_LAYOUT, Topology.TRIANGLES, RasterState.DEFAULT,
					DEPTH_READ, BlendState.ALPHA), "ege.lab.litTranslucent");
			this.lines = current.pipeline(new PipelineState(this.lineProgram, LINE_LAYOUT, Topology.LINES, RasterState.DEFAULT,
					DepthState.LESS_WRITE, BlendState.ALPHA), "ege.lab.lines");
			this.linesOnTop = current.pipeline(new PipelineState(this.lineProgram, LINE_LAYOUT, Topology.LINES, RasterState.DEFAULT,
					DepthState.OFF, BlendState.ALPHA), "ege.lab.linesOnTop");
			this.device = current;
			this.unusable = false;
			LOGGER.info("{}: the lab is drawn through the render API", this.litProgram.label());
			return true;
		} catch (final RuntimeException e) {
			LOGGER.error("The lab draws no 3D: its native shaders are not usable (a build without them?), it has no fallback on the facade: {}",
					e.getMessage());
			dropObjects(current);
			this.device = current;
			this.unusable = true;
			return false;
		}
	}

	/**
	 * The states of the four pipelines (lit, lit translucent, lines, lines on top), for the tests.
	 * @return the states, empty before the first draw or when the programs do not load
	 */
	List<PipelineState> pipelineStates() {
		return this.lit == null ? List.of()
				: List.of(this.lit.state(), this.litTranslucent.state(), this.lines.state(), this.linesOnTop.state());
	}

	/**
	 * The Draw block (the sun) as the last draw wrote it, for the tests.
	 * @return the values, null before the first draw
	 */
	UniformData sunData() {
		return this.sun;
	}

	/**
	 * The lit program, for the tests.
	 * @return the program, null before the first draw or when it does not load
	 */
	ShaderProgram litProgram() {
		return this.litProgram;
	}

	/**
	 * The shadow data the last draw was given, for the tests.
	 * @return the data
	 */
	ViewSet0.Shadows lastShadows() {
		return this.lastShadows;
	}

	/** Give the programs back to their device (destroyLater) and forget the pipelines and the blocks. */
	private void dropObjects() {
		dropObjects(this.device);
	}

	private void dropObjects(final RenderDevice owner) {
		giveBack(owner, this.litProgram);
		giveBack(owner, this.lineProgram);
		this.device = null;
		this.litProgram = null;
		this.lineProgram = null;
		this.lit = null;
		this.litTranslucent = null;
		this.lines = null;
		this.linesOnTop = null;
		this.sun = null;
		this.push = null;
		this.unusable = false;
	}

	private static void giveBack(final RenderDevice owner, final GpuObject object) {
		if (owner != null && object != null && !object.isDestroyed()) {
			owner.destroyLater(object);
		}
	}

	/**
	 * Give everything back, once, from any thread: the caster leaves the shadow engine, the buffers, the programs and the set 0
	 * go to {@code destroyLater} of their device.
	 */
	void release() {
		if (this.released) {
			return;
		}
		this.released = true;
		if (this.shadowEngine != null) {
			this.shadowEngine.removeShadowCaster(this.caster);
		}
		for (final Layer layer : new Layer[] { this.ground, this.human, this.overlayOpaque, this.overlayTranslucent,
				this.overlayLines, this.overlayLinesOnTop }) {
			layer.clear();
		}
		for (final Part part : this.parts.values()) {
			for (final Layer layer : part.layers()) {
				layer.clear();
			}
		}
		this.parts.clear();
		this.drawn.clear();
		dropObjects();
		this.set0.release();
	}
}
