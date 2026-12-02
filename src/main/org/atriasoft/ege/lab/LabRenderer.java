package org.atriasoft.ege.lab;

import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import org.atriasoft.ege.components.part.ShadowRender;
import org.atriasoft.ege.engines.EngineShadow;
import org.atriasoft.ege.engines.ShadowCaster;
import org.atriasoft.ege.shader.ShaderAssembler;
import org.atriasoft.etk.Color;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.backend3d.OpenGL;
import org.atriasoft.gale.backend3d.OpenGL.Flag;
import org.atriasoft.gale.backend3d.OpenGL.RenderMode;
import org.atriasoft.gale.backend3d.OpenGL.Usage;
import org.atriasoft.gale.backend3d.ProgramStatus;
import org.atriasoft.gale.backend3d.VertexArray;
import org.atriasoft.gale.backend3d.VertexArray.Attribute;
import org.atriasoft.gale.resource.ResourceProgram;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Draws a lab: the ground with its grid, the content ({@link LabMesh}), the
 * overlay of the lab and the human figure, lit by the sun of the lab with the
 * cascaded shadows of ege's shadow engine (the opaque triangles of the content
 * and the human cast them, registered as a {@link ShadowCaster}; everything
 * lit receives them; the overlay casts none), then the translucent triangles
 * (blended, the depth tested but not written), the lines, the lines on top
 * (those of the overlay after those of the content each time). One vertex
 * buffer per layer and per part of the content (a content of many parts: a
 * forest in cells), filled when the part comes and deleted when it goes, the
 * overlay filled again when it changes:
 * nothing of OpenGL leaks from one content to the next; {@link #release()}
 * gives everything back. Every OpenGL state it changes is restored (blending
 * off with its default function, depth writes on, depth test as the caller
 * set it is left on, texture unit 0 active). Created and drawn on the rendering
 * thread.
 */
final class LabRenderer {

	private static final Logger LOGGER = LoggerFactory.getLogger(LabRenderer.class);
	/** Unit direction towards the sun: east-south-east, 49 degrees high (shadows fall west, to the left). */
	static final Vector3f TO_SUN = new Vector3f(0.6f, 0.75f, 0.25f).normalize();
	static final Vector3f SUN_COLOR = new Vector3f(0.78f, 0.74f, 0.66f);
	static final Vector3f SKY_AMBIENT = new Vector3f(0.42f, 0.46f, 0.52f);
	static final Vector3f GROUND_AMBIENT = new Vector3f(0.25f, 0.24f, 0.20f);
	static final float SHADOW_STRENGTH = 0.8f;
	/** The ground: a square of this half side, metres, around the origin. */
	static final float GROUND_HALF = 2000.0f;
	static final Color GROUND = new Color(0x9A / 255.0f, 0xAE / 255.0f, 0x72 / 255.0f, 1.0f);

	/** A vertex array and its buffer, filled again for each content. */
	private static final class Layer {
		private final int floatsPerVertex;
		private VertexArray array = null;
		private int vertices;

		Layer(final int floatsPerVertex) {
			this.floatsPerVertex = floatsPerVertex;
		}

		/** Fill the buffer with the first {@code size} floats of {@code data} (made at the first fill). */
		void fill(final float[] data, final int size, final FloatBuffer[] upload) {
			if (this.array == null) {
				final int stride = this.floatsPerVertex * Float.BYTES;
				if (this.floatsPerVertex == LabMesh.LIT_FLOATS) {
					this.array = VertexArray.create(stride, Attribute.floats(0, 3, 0),
							Attribute.floats(2, 3, 3 * Float.BYTES), Attribute.floats(3, 4, 6 * Float.BYTES));
				} else {
					this.array = VertexArray.create(stride, Attribute.floats(0, 3, 0),
							Attribute.floats(3, 4, 3 * Float.BYTES));
				}
			}
			if (upload[0].capacity() < size) {
				upload[0] = OpenGL.createFloatBuffer(Math.max(size, upload[0].capacity() * 2));
			}
			final FloatBuffer floats = upload[0];
			floats.clear();
			floats.put(data, 0, size);
			floats.flip();
			this.array.upload(floats, Usage.staticDraw);
			this.vertices = size / this.floatsPerVertex;
		}

		void draw(final RenderMode mode) {
			if (this.vertices == 0 || this.array == null) {
				return;
			}
			this.array.drawArrays(mode, 0, this.vertices);
		}

		/** The vertex array, to delete on the rendering thread ({@code null}: none); the layer forgets it. */
		VertexArray take() {
			final VertexArray taken = this.array;
			this.array = null;
			this.vertices = 0;
			return taken;
		}
	}

	/** The layers of a part of the content, filled once when it comes and kept while it stays shown. */
	private static final class Part {
		private final Layer opaque = new Layer(LabMesh.LIT_FLOATS);
		private final Layer translucent = new Layer(LabMesh.LIT_FLOATS);
		private final Layer lines = new Layer(LabMesh.LINE_FLOATS);
		private final Layer linesOnTop = new Layer(LabMesh.LINE_FLOATS);

		Part(final LabMesh mesh, final FloatBuffer[] upload) {
			fillIfAny(this.opaque, mesh.opaque(), upload);
			fillIfAny(this.translucent, mesh.translucent(), upload);
			fillIfAny(this.lines, mesh.lines(), upload);
			fillIfAny(this.linesOnTop, mesh.linesOnTop(), upload);
		}

		private static void fillIfAny(final Layer layer, final LabMesh.Floats floats, final FloatBuffer[] upload) {
			if (floats.size() > 0) {
				layer.fill(floats.data(), floats.size(), upload);
			}
		}

		Layer[] layers() {
			return new Layer[] { this.opaque, this.translucent, this.lines, this.linesOnTop };
		}
	}

	private final EngineShadow shadowEngine;
	private final ResourceProgram litCreated;
	private final ResourceProgram lineCreated;
	/** The programs drawn with, {@code null} when one did not compile (nothing is drawn, the panel still is). */
	private final ResourceProgram lit;
	private final ResourceProgram line;
	private final ShadowRender shadows = new ShadowRender();
	private final int litProjection;
	private final int litView;
	private final int litEye;
	private final int litToSun;
	private final int litSunColor;
	private final int litSkyAmbient;
	private final int litGroundAmbient;
	private final int litShadowStrength;
	private final int litGrid;
	private final int litShadowCasters;
	private final int lineProjection;
	private final int lineView;
	private final Layer ground = new Layer(LabMesh.LIT_FLOATS);
	/** Whether the ground is left out while the eye is under it (off: it is drawn from both sides). */
	private boolean groundHiddenBelow;
	/** The parts of the content shown, each with its layers, in their order. */
	private final Map<LabMesh, Part> parts = new IdentityHashMap<>();
	private final List<Part> drawn = new ArrayList<>();
	private final Layer human = new Layer(LabMesh.LIT_FLOATS);
	private final Layer overlayOpaque = new Layer(LabMesh.LIT_FLOATS);
	private final Layer overlayTranslucent = new Layer(LabMesh.LIT_FLOATS);
	private final Layer overlayLines = new Layer(LabMesh.LINE_FLOATS);
	private final Layer overlayLinesOnTop = new Layer(LabMesh.LINE_FLOATS);
	private final FloatBuffer[] upload = { OpenGL.createFloatBuffer(4096) };
	private final ShadowCaster caster = this::castShadows;
	/** What the layers hold. */
	private List<LabMesh> shownContent = List.of();
	private LabMesh shownOverlay;
	private LabMesh shownHuman;
	private boolean released;

	/** Compile the programs and register the caster of the shadows with {@code shadowEngine}. */
	LabRenderer(final EngineShadow shadowEngine) {
		this.shadowEngine = shadowEngine;
		this.litCreated = ShaderAssembler.program(new Uri("DATA", "lab/labLit.vert", "ege"),
				new Uri("DATA", "lab/labLit.frag", "ege"));
		this.lineCreated = ResourceProgram.create(new Uri("DATA", "lab/labLine.vert", "ege"),
				new Uri("DATA", "lab/labLine.frag", "ege"));
		final boolean usable = usable(this.litCreated, "labLit") & usable(this.lineCreated, "labLine");
		this.lit = usable ? this.litCreated : null;
		this.line = usable ? this.lineCreated : null;
		final ResourceProgram l = this.litCreated;
		this.litProjection = l.getUniform("in_matrixProjection");
		this.litView = l.getUniform("in_matrixView");
		this.litEye = l.getUniform("in_eye");
		this.litToSun = l.getUniform("in_toSun");
		this.litSunColor = l.getUniform("in_sunColor");
		this.litSkyAmbient = l.getUniform("in_skyAmbient");
		this.litGroundAmbient = l.getUniform("in_groundAmbient");
		this.litShadowStrength = l.getUniform("in_shadowStrength");
		this.litGrid = l.getUniform("in_grid");
		this.litShadowCasters = l.getUniform("in_shadowCasterCount");
		this.lineProjection = this.lineCreated.getUniform("in_matrixProjection");
		this.lineView = this.lineCreated.getUniform("in_matrixView");
		if (this.lit == null) {
			LOGGER.error("The lab draws no 3D: its shaders are not usable");
			return;
		}
		this.shadows.init(this.lit);
		final LabMesh plane = new LabMesh();
		plane.quad(GROUND, new Vector3f(-GROUND_HALF, 0.0f, -GROUND_HALF), new Vector3f(-GROUND_HALF, 0.0f, GROUND_HALF),
				new Vector3f(GROUND_HALF, 0.0f, GROUND_HALF), new Vector3f(GROUND_HALF, 0.0f, -GROUND_HALF));
		this.ground.fill(plane.opaque().data(), plane.opaque().size(), this.upload);
		if (shadowEngine != null) {
			shadowEngine.addShadowCaster(this.caster);
		}
	}

	/**
	 * Whether {@code program} is linked with both its shaders (gale links a
	 * program whose shader did not compile with the other alone); its log is
	 * told otherwise.
	 */
	private static boolean usable(final ResourceProgram program, final String name) {
		if (program == null) {
			LOGGER.error("Shader program {} could not be created", name);
			return false;
		}
		program.use();
		final ProgramStatus status = OpenGL.programStatus(OpenGL.currentProgram());
		final boolean usable = status.linked() && status.attachedShaders() == 2;
		if (!usable) {
			LOGGER.error("Shader program {} is not usable: {}", name, status.infoLog());
		}
		program.unUse();
		return usable;
	}

	/**
	 * Show the parts of {@code content}, the overlay ({@code null}: none) and the human figure ({@code null}: hidden)
	 * from this frame on. A part already shown (the same mesh) keeps its buffers: only the parts that come are filled,
	 * those that go are deleted (on the rendering thread, where this runs).
	 */
	void show(final List<LabMesh> content, final LabMesh overlay, final LabMesh figure) {
		if (this.lit == null || this.released) {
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
					part = new Part(mesh, this.upload);
				}
				kept.put(mesh, part);
				this.drawn.add(part);
			}
			for (final Part gone : this.parts.values()) {
				for (final Layer layer : gone.layers()) {
					delete(layer.take());
				}
			}
			this.parts.clear();
			this.parts.putAll(kept);
		}
		if (overlay != this.shownOverlay) {
			this.shownOverlay = overlay;
			final LabMesh mesh = overlay != null ? overlay : new LabMesh();
			this.overlayOpaque.fill(mesh.opaque().data(), mesh.opaque().size(), this.upload);
			this.overlayTranslucent.fill(mesh.translucent().data(), mesh.translucent().size(), this.upload);
			this.overlayLines.fill(mesh.lines().data(), mesh.lines().size(), this.upload);
			this.overlayLinesOnTop.fill(mesh.linesOnTop().data(), mesh.linesOnTop().size(), this.upload);
		}
		if (figure != this.shownHuman) {
			this.shownHuman = figure;
			final LabMesh mesh = figure != null ? figure : new LabMesh();
			this.human.fill(mesh.opaque().data(), mesh.opaque().size(), this.upload);
		}
	}

	/** Draw into the depth pass of the shadow engine: the opaque content and the human figure. */
	private void castShadows() {
		if (this.released) {
			return;
		}
		for (final Part part : this.drawn) {
			part.opaque.draw(RenderMode.TRIANGLE);
		}
		this.human.draw(RenderMode.TRIANGLE);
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

	/** Delete a vertex array and its buffer ({@code null}: none), on the rendering thread. */
	private static void delete(final VertexArray array) {
		if (array != null) {
			array.destroy();
		}
	}

	/** Leave the ground out while the eye is under it, to see what lies below (off by default). */
	void setGroundHiddenBelow(final boolean hidden) {
		this.groundHiddenBelow = hidden;
	}

	/**
	 * Draw the scene: the projection and the view given, the depth test on
	 * (left on), the shadow maps of this frame drawn already.
	 */
	void draw(final Matrix4f projection, final Matrix4f view, final Vector3f eye) {
		draw(projection, view, eye, true);
	}

	/**
	 * Draw the scene as {@link #draw(Matrix4f, Matrix4f, Vector3f)}, with the shadows or without them
	 * ({@code shadowed} false: a view the shadow maps were not made for, such as one with no perspective).
	 */
	void draw(final Matrix4f projection, final Matrix4f view, final Vector3f eye, final boolean shadowed) {
		if (this.lit == null || this.released) {
			return;
		}
		OpenGL.disable(Flag.flag_cullFace);
		OpenGL.disable(Flag.flag_blend);
		OpenGL.enable(Flag.flag_depthTest);
		OpenGL.updateAllFlags();
		this.lit.use();
		this.lit.uniformMatrix(this.litProjection, projection);
		this.lit.uniformMatrix(this.litView, view);
		this.lit.uniformVector(this.litEye, eye);
		this.lit.uniformVector(this.litToSun, TO_SUN);
		this.lit.uniformVector(this.litSunColor, SUN_COLOR);
		this.lit.uniformVector(this.litSkyAmbient, SKY_AMBIENT);
		this.lit.uniformVector(this.litGroundAmbient, GROUND_AMBIENT);
		this.lit.uniformFloat(this.litShadowStrength, SHADOW_STRENGTH);
		this.shadows.bindForRendering(this.lit, this.shadowEngine);
		if (!shadowed) {
			// No shadow caster: the shader draws no shadow.
			this.lit.uniformInt(this.litShadowCasters, 0);
		}
		if (!this.groundHiddenBelow || eye.y() >= 0.0f) {
			this.lit.uniformInt(this.litGrid, 1);
			this.ground.draw(RenderMode.TRIANGLE);
		}
		this.lit.uniformInt(this.litGrid, 0);
		for (final Part part : this.drawn) {
			part.opaque.draw(RenderMode.TRIANGLE);
		}
		this.human.draw(RenderMode.TRIANGLE);
		this.overlayOpaque.draw(RenderMode.TRIANGLE);
		OpenGL.enable(Flag.flag_blend);
		OpenGL.updateAllFlags();
		OpenGL.blendFuncAuto();
		OpenGL.depthMask(false);
		for (final Part part : this.drawn) {
			part.translucent.draw(RenderMode.TRIANGLE);
		}
		this.overlayTranslucent.draw(RenderMode.TRIANGLE);
		OpenGL.depthMask(true);
		this.shadows.unBindForRendering();
		this.lit.unUse();
		// ShadowRender leaves the last shadow map unit active: unit 0 again for the texts and widgets drawn after.
		OpenGL.forceActiveTexture(0);
		this.line.use();
		this.line.uniformMatrix(this.lineProjection, projection);
		this.line.uniformMatrix(this.lineView, view);
		for (final Part part : this.drawn) {
			part.lines.draw(RenderMode.LINE);
		}
		this.overlayLines.draw(RenderMode.LINE);
		OpenGL.disable(Flag.flag_depthTest);
		OpenGL.updateAllFlags();
		for (final Part part : this.drawn) {
			part.linesOnTop.draw(RenderMode.LINE);
		}
		this.overlayLinesOnTop.draw(RenderMode.LINE);
		OpenGL.enable(Flag.flag_depthTest);
		OpenGL.updateAllFlags();
		this.line.unUse();
		OpenGL.blendFuncAuto();
		OpenGL.disable(Flag.flag_blend);
		OpenGL.updateAllFlags();
	}

	/**
	 * Give everything back, once, from any thread: the caster leaves the
	 * shadow engine, the buffers are deleted on the rendering thread, the
	 * programs released.
	 */
	void release() {
		if (this.released) {
			return;
		}
		this.released = true;
		if (this.shadowEngine != null) {
			this.shadowEngine.removeShadowCaster(this.caster);
		}
		final List<VertexArray> objects = new ArrayList<>();
		for (final Layer layer : new Layer[] { this.ground, this.human, this.overlayOpaque, this.overlayTranslucent,
				this.overlayLines, this.overlayLinesOnTop }) {
			objects.add(layer.take());
		}
		for (final Part part : this.parts.values()) {
			for (final Layer layer : part.layers()) {
				objects.add(layer.take());
			}
		}
		this.parts.clear();
		this.drawn.clear();
		this.litCreated.release();
		this.lineCreated.release();
		Gale.getContext().getResourcesManager().runOnGlThread(() -> {
			for (final VertexArray object : objects) {
				delete(object);
			}
		});
	}
}
