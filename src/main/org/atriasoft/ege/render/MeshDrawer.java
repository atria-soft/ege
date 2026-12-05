package org.atriasoft.ege.render;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.atriasoft.ege.Light;
import org.atriasoft.ege.Material;
import org.atriasoft.loader3d.resources.MeshDraw;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.gale.render.BindingKind;
import org.atriasoft.gale.render.BindingLayout;
import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.BlockLayout;
import org.atriasoft.gale.render.BlockMember;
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
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.ResourceSet;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.ShaderDialect;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.UniformData;
import org.atriasoft.gale.render.UniformRef;
import org.atriasoft.gale.render.VertexBinding;
import org.atriasoft.gale.render.VertexLayout;
import org.atriasoft.gale.render.shader.ShaderSources;
import org.atriasoft.gale.render.shader.ViewScene;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The one drawer of the render components of ege (lot R4.3c of gale/doc/RENDER_R4.md): a program (native, or legacy on the
 * OpenGL device as the facade compiles it, RENDER_API.md section 5.4), its pipelines and what a draw of a mesh needs:
 * <ul>
 * <li>set 0, the view ({@code gale:view_scene.glsl}: projection in [0, 1], camera, shadows), shared by the native programs of the
 * view and written once per view ({@link SceneDraw});</li>
 * <li>set 1, the material ({@link MaterialSets}: at most four textures and the block {@code Material});</li>
 * <li>set 2, the {@code Draw} block: the lights of the entity ({@link LightBlock}); a legacy program has all its loose uniforms
 * there, the view ones included (written here by {@link DrawBinder}, the same code as for a native one);</li>
 * <li>the push constants: {@code in_matrixTransformation}.</li>
 * <li>what the caller writes itself ({@link DrawExtras}, lot R4.4a): values by name in the {@code Draw} block, for the programs
 * that declare uniforms ege does not know.</li>
 * </ul>
 * The state of the pipelines is the one the facade gives these draws: the triangles of the mesh (or its topology), the culling
 * the caller asks for (the facade culls the back faces of a mesh textured by an image without alpha), depth test {@code LESS} with
 * write, and no blending ({@code BlendState.OPAQUE}: the facade applies its flags before each of these draws, with the blend off, measured in the
 * scene-check scenes and in the editors); a pipeline per vertex layout, topology and
 * culling, made at the first draw.
 * <p>
 * <b>When it does not draw</b> ({@link #draw} returns false, the component draws through the facade as before): a program that
 * does not load (a build without the native shaders: one warning), a program whose uniforms or samplers ege does not write (the
 * legacy {@code lampPalette} of dementia, as long as its owner gives no {@link DrawExtras} naming them: its block of lights and
 * ambiance is sent to the facade's program by the game; one info), a mesh without a stream the program reads, a pipeline the device refuses (reported once per layout and topology), a
 * texture not made yet. Nothing is recorded in that case. Rendering thread only.
 */
public final class MeshDrawer {
	private static final Logger LOGGER = LoggerFactory.getLogger(MeshDrawer.class);
	private static final DrawExtras[] NO_EXTRAS = new DrawExtras[0];
	/** The members of the Draw block ege writes. */
	private static final Set<String> DRAW_MEMBERS = Set.of("in_matrixTransformation", "in_matrixProjection", "in_matrixView", "in_lights",
			"in_material", "in_shadowCasterCount", "in_cascadeCount", "in_lightSpaceMatrix", "in_cascadeSplits", "in_pcfHalfKernel");
	/** The samplers of set 1 ege serves. */
	private static final Set<String> SAMPLERS = Set.of("in_textureBase", MaterialSets.SHADOW_MAPS);
	/** The members of the push constants ege writes ({@code in_colors}: left to zero, nothing in ege sets a colour). */
	private static final Set<String> PUSH_MEMBERS = Set.of("in_matrixTransformation", "in_colors");

	/**
	 * Whether ege writes a member of the draw block or of the push constants itself: a caller's extras cannot name it.
	 * @param member the name of the member
	 * @return true for ege's members
	 */
	static boolean writesItself(final String member) {
		return MeshDrawer.DRAW_MEMBERS.contains(member) || MeshDrawer.PUSH_MEMBERS.contains(member);
	}

	/** What a draw is: the mesh, how it is assembled, where it stands, what lights it, what it is made of. */
	public static final class Request {
		private static final DrawExtras[] NO_EXTRAS = new DrawExtras[0];
		private MeshDraw mesh;
		private boolean arrays;
		private Matrix4f transform = Matrix4f.IDENTITY;
		private Light[] lights;
		private MaterialSets material;
		private CullMode cull = CullMode.NONE;
		private DrawExtras[] extras = Request.NO_EXTRAS;

		/**
		 * The mesh to draw.
		 * @param value what {@code ResourceStaticMesh.drawInfo()} gave this frame
		 * @param byVertices true to draw by vertex count in the order of the streams even when the mesh has indices (what
		 *            {@code renderArrays} does)
		 * @return this request
		 */
		public Request mesh(final MeshDraw value, final boolean byVertices) {
			this.mesh = value;
			this.arrays = byVertices;
			return this;
		}

		/**
		 * The place of the mesh in the world.
		 * @param value the transformation
		 * @return this request
		 */
		public Request transform(final Matrix4f value) {
			this.transform = value;
			return this;
		}

		/**
		 * The lights near the entity.
		 * @param value the lights, null entries for none; null when there is no light engine
		 * @return this request
		 */
		public Request lights(final Light[] value) {
			this.lights = value;
			return this;
		}

		/**
		 * The textures and the material (the set 1).
		 * @param value the sets, null for a program without textures
		 * @return this request
		 */
		public Request material(final MaterialSets value) {
			this.material = value;
			return this;
		}

		/**
		 * The faces that are not drawn.
		 * @param value the culling
		 * @return this request
		 */
		public Request cull(final CullMode value) {
			this.cull = value;
			return this;
		}

		/**
		 * What the caller writes into the {@code Draw} block itself: a program whose uniforms other than ege's are all named by
		 * these is drawn through the render API instead of being left to the facade.
		 * @param values the extras, written in this order; null entries are skipped
		 * @return this request
		 */
		public Request extras(final DrawExtras... values) {
			int kept = 0;
			if (values != null) {
				for (final DrawExtras value : values) {
					if (value != null) {
						kept++;
					}
				}
			}
			if (kept == 0) {
				// the common draw (a component without extras): nothing is allocated
				this.extras = Request.NO_EXTRAS;
			} else if (kept == values.length) {
				this.extras = values.clone();
			} else {
				final DrawExtras[] copy = new DrawExtras[kept];
				int next = 0;
				for (final DrawExtras value : values) {
					if (value != null) {
						copy[next++] = value;
					}
				}
				this.extras = copy;
			}
			return this;
		}
	}

	/** What a pipeline is made for. */
	private record Key(VertexLayout layout, Topology topology, CullMode cull) {
	}

	private final Uri vertexShader;
	private final Uri fragmentShader;
	private RenderDevice device;
	private boolean unusable;
	private ShaderProgram program;
	private DrawBinder binder;
	private LightBlock lights;
	private VertexLayout layout;
	private boolean legacy;
	private boolean shadowsInDraw;
	private boolean materialInDraw;
	private String[] lightSpaceNames;
	private String[] splitNames;
	private final Map<Key, Pipeline> pipelines = new HashMap<>();
	private final Set<Key> failedKeys = new HashSet<>();
	private boolean warnedStream;
	private Pipeline lastPipeline;
	/** The uniforms of the Draw block and the push constants the program declares that ege does not write: the caller's. */
	private Set<String> foreign = Set.of();
	private DrawWriter writer;
	/** The extras the Draw block holds (and the version of each), to write them again only when one changed. */
	private DrawExtras[] writtenExtras = new DrawExtras[0];
	private long[] writtenVersions = new long[0];
	private int extrasWrites;
	private boolean warnedForeign;
	private boolean warnedForbidden;
	/** The extras {@link #accepts} decided on last (by identity of each, null when none was): decided again only when they change. */
	private DrawExtras[] decidedExtras;
	private boolean decidedAccepted;

	/**
	 * A drawer of a program.
	 * @param vertexShader the vertex stage
	 * @param fragmentShader the fragment stage
	 */
	public MeshDrawer(final Uri vertexShader, final Uri fragmentShader) {
		this.vertexShader = vertexShader;
		this.fragmentShader = fragmentShader;
	}

	/**
	 * Whether this drawer can draw into the view now (a cheap test, before a component prepares what a draw needs).
	 * @param scene the view being drawn
	 * @return false when the components that use this program draw through the facade
	 */
	public boolean usable(final SceneDraw scene) {
		return usable(scene, MeshDrawer.NO_EXTRAS);
	}

	/**
	 * Whether this drawer can draw into the view now, for a caller that writes uniforms of its own into the program.
	 * @param scene the view being drawn
	 * @param extras what the caller writes (null entries are ignored), see {@link Request#extras}
	 * @return false when the components that use this program draw through the facade
	 */
	public boolean usable(final SceneDraw scene, final DrawExtras... extras) {
		return scene.canDraw() && ready(scene.device(), scene) && accepts(extras);
	}

	/**
	 * Whether the extras may be drawn with: none of them names a uniform ege writes (one warning, then the facade draws), and every
	 * uniform ege does not write is written by one of them (once refused, reported once). The answer holds as long as the same
	 * objects are given: a draw, and each mesh of a component with several, ask again for the same extras without a copy.
	 */
	private boolean accepts(final DrawExtras[] extras) {
		if (extras.length == 0 && this.foreign.isEmpty()) {
			return true;
		}
		final DrawExtras[] decided = this.decidedExtras;
		if (decided != null && decided.length == extras.length) {
			boolean same = true;
			for (int i = 0; same && i < extras.length; i++) {
				same = decided[i] == extras[i];
			}
			if (same) {
				return this.decidedAccepted;
			}
		}
		final boolean accepted = decide(extras);
		this.decidedExtras = extras.clone();
		this.decidedAccepted = accepted;
		return accepted;
	}

	private boolean decide(final DrawExtras[] extras) {
		for (final DrawExtras given : extras) {
			if (given == null) {
				continue;
			}
			for (final String name : given.names()) {
				final String refusal = DrawWriter.refusal(this.binder, name);
				if (refusal != null) {
					if (!this.warnedForbidden) {
						this.warnedForbidden = true;
						LOGGER.warn("{}: the DrawExtras of the caller name {}, which it cannot write ({}): they are refused, the facade draws",
								this.program.label(), name, refusal);
					}
					return false;
				}
			}
		}
		if (this.foreign.isEmpty()) {
			return true;
		}
		final Set<String> missing = new HashSet<>(this.foreign);
		for (final DrawExtras given : extras) {
			if (given != null) {
				missing.removeAll(given.names());
			}
		}
		if (missing.isEmpty()) {
			return true;
		}
		if (!this.warnedForeign) {
			this.warnedForeign = true;
			LOGGER.info("{}: drawn through the facade (its uniforms {} are not ege's, and no DrawExtras of the caller names them)",
					this.program.label(), missing);
		}
		return false;
	}

	/** What a draw needs once everything it depends on is ready: nothing is recorded to get it. */
	private record Plan(MeshDraw mesh, boolean indexed, int count, ResourceSet material, Pipeline pipeline) {
	}

	private Plan plan(final SceneDraw scene, final Request request) {
		if (!scene.canDraw()) {
			return null;
		}
		final RenderDevice current = scene.device();
		if (!ready(current, scene) || !accepts(request.extras)) {
			return null;
		}
		final MeshDraw mesh = request.mesh;
		if (mesh == null) {
			return null;
		}
		// the streams the program reads, and no more vertices than the shortest holds
		final boolean indexed = mesh.indices() != null && !request.arrays;
		int count = mesh.count();
		for (final VertexBinding binding : this.layout.bindings()) {
			final GpuBuffer stream = binding.binding() < mesh.streams().size() ? mesh.streams().get(binding.binding()) : null;
			if (stream == null) {
				if (!this.warnedStream) {
					this.warnedStream = true;
					LOGGER.warn("{}: a mesh without the stream {} the program reads is drawn through the facade", this.program.label(),
							binding.binding());
				}
				return null;
			}
			if (!indexed) {
				count = (int) Math.min(count, stream.desc().size() / binding.stride());
			}
		}
		ResourceSet material = null;
		if (this.program.reflection().set(1) != null) {
			if (request.material == null) {
				return null;
			}
			material = request.material.resolve(current, this.program, scene);
			if (material == null) {
				return null;
			}
		}
		final Pipeline pipeline = pipeline(current, mesh.topology(), request.cull);
		if (pipeline == null) {
			return null;
		}
		return new Plan(mesh, indexed, count, material, pipeline);
	}

	/**
	 * Whether every request can be drawn now (nothing is recorded): a component with several meshes draws them all through the
	 * render API or all through the facade.
	 * @param scene the view being drawn
	 * @param requests the draws
	 * @return true when {@link #draw} will record each of them
	 */
	public boolean canDrawAll(final SceneDraw scene, final List<Request> requests) {
		for (final Request request : requests) {
			if (plan(scene, request) == null) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Draw a mesh into the pass of the view: nothing is recorded when this returns false.
	 * @param scene the view being drawn
	 * @param request the mesh and what goes with it
	 * @return true when the draw is made, false when the component has to draw through the facade
	 */
	public boolean draw(final SceneDraw scene, final Request request) {
		final Plan plan = plan(scene, request);
		if (plan == null) {
			return false;
		}
		if (plan.count() <= 0) {
			return true;
		}
		writeUniforms(scene, request);
		final RenderPassEncoder encoder = scene.view().encoder();
		encoder.setPipeline(plan.pipeline());
		this.lastPipeline = plan.pipeline();
		for (final VertexBinding binding : this.layout.bindings()) {
			encoder.setVertexBuffer(binding.binding(), plan.mesh().streams().get(binding.binding()), 0);
		}
		if (this.binder.view() != null) {
			scene.bindSet0(encoder);
		}
		if (plan.material() != null) {
			encoder.bindSet(1, plan.material());
		}
		this.binder.bind(encoder);
		if (plan.indexed()) {
			encoder.setIndexBuffer(plan.mesh().indices(), 0, plan.mesh().indexType());
			encoder.drawIndexed(plan.count(), 0, 0);
		} else {
			encoder.draw(plan.count(), 0);
		}
		scene.drew();
		return true;
	}

	/** Write the loose uniforms of the draw: the view ones of a legacy program, the transform, the lights, the material. */
	private void writeUniforms(final SceneDraw scene, final Request request) {
		if (this.binder.view() == null) {
			// a program without a set 0 (legacy): the view is in its Draw block, as the facade's uniforms were
			this.binder.set("in_matrixProjection", scene.projectionZeroToOne());
			this.binder.set("in_matrixView", scene.sceneView().camera().getConvertionMatrix());
			if (this.shadowsInDraw) {
				final ViewSet0.Shadows shadows = scene.shadows();
				this.binder.set("in_shadowCasterCount", shadows.casterCount());
				this.binder.set("in_cascadeCount", shadows.cascadeCount());
				this.binder.set("in_pcfHalfKernel", shadows.pcfHalfKernel());
				final int total = Math.min(shadows.lightSpace().size(), this.lightSpaceNames.length);
				for (int i = 0; i < total; i++) {
					this.binder.set(this.lightSpaceNames[i], shadows.lightSpace().get(i));
				}
				for (int i = 0; i < Math.min(shadows.cascadeSplits().length, this.splitNames.length); i++) {
					this.binder.set(this.splitNames[i], shadows.cascadeSplits()[i]);
				}
			}
		}
		this.binder.set("in_matrixTransformation", request.transform);
		this.lights.write(request.lights);
		writeExtras(request.extras);
		if (request.material != null && this.materialInDraw) {
			final Material value = request.material.material();
			this.binder.set("in_material.ambientFactor", value.getAmbientFactor());
			this.binder.set("in_material.diffuseFactor", value.getDiffuseFactor());
			this.binder.set("in_material.specularFactor", value.getSpecularFactor());
			this.binder.set("in_material.shininess", value.getShininess());
		}
	}

	/**
	 * Write the values of the caller. The block keeps what it holds from one draw to the next (it is copied into the ring whole),
	 * so each extras is written again only when it is another object than the one written last, or has another version.
	 */
	private void writeExtras(final DrawExtras[] extras) {
		if (extras.length == 0) {
			return;
		}
		boolean same = extras.length == this.writtenExtras.length;
		for (int i = 0; same && i < extras.length; i++) {
			same = extras[i] == this.writtenExtras[i] && extras[i].version() == this.writtenVersions[i];
		}
		if (same) {
			return;
		}
		if (this.writer == null) {
			this.writer = new DrawWriter(this.binder);
		}
		final long[] versions = new long[extras.length];
		for (int i = 0; i < extras.length; i++) {
			versions[i] = extras[i].version();
			extras[i].write(this.writer.allow(extras[i].names()));
		}
		this.writtenExtras = extras.clone();
		this.writtenVersions = versions;
		this.extrasWrites++;
	}

	/**
	 * How many times the values of the caller were written into the block, for the tests.
	 * @return the count
	 */
	public int extrasWriteCount() {
		return this.extrasWrites;
	}

	private Pipeline pipeline(final RenderDevice current, final Topology topology, final CullMode cull) {
		final Key key = new Key(this.layout, topology, cull);
		Pipeline found = this.pipelines.get(key);
		if (found == null) {
			if (this.failedKeys.contains(key)) {
				return null;
			}
			try {
				found = current.pipeline(new PipelineState(this.program, this.layout, topology,
						new RasterState(cull, FrontFace.CCW, PolygonMode.FILL, DepthBias.NONE, 1f), DepthState.LESS_WRITE, BlendState.OPAQUE),
						this.program.label());
			} catch (final RuntimeException e) {
				LOGGER.error("{}: no pipeline on this device for {} / {} / {}: its meshes are drawn through the facade", this.program.label(),
						this.layout, topology, cull, e);
				this.failedKeys.add(key);
				return null;
			}
			this.pipelines.put(key, found);
		}
		return found;
	}

	/**
	 * Whether the program is the legacy dialect (all its loose uniforms in the Draw block).
	 * @return true for a legacy program; false before the first draw
	 */
	public boolean isLegacy() {
		return this.legacy;
	}

	/**
	 * The pipeline of the last draw, for the tests.
	 * @return the pipeline, null before a draw
	 */
	public Pipeline lastPipeline() {
		return this.lastPipeline;
	}

	/**
	 * The pipelines made so far, for the tests.
	 * @return how many
	 */
	public int pipelineCount() {
		return this.pipelines.size();
	}

	/**
	 * The Draw block as the last draw wrote it, for the tests.
	 * @return the block, null for a program without one or before the first draw
	 */
	public UniformData drawData() {
		return this.binder == null ? null : this.binder.draw();
	}

	/**
	 * The push constants as the last draw wrote them, for the tests.
	 * @return the values, null for a program without any or before the first draw
	 */
	public UniformData pushData() {
		return this.binder == null ? null : this.binder.push();
	}

	/**
	 * The program, for the tests.
	 * @return the program, null before the first draw or when it cannot be drawn
	 */
	public ShaderProgram program() {
		return this.program;
	}

	/**
	 * Make the program and the writers on the device of a view, or make them again on another device.
	 * @param current the device of the view
	 * @param scene the view, whose block the set 0 writer of a native program writes
	 * @return false when the program cannot be drawn through the render API (reported once)
	 */
	boolean ready(final RenderDevice current, final SceneDraw scene) {
		if (current == null) {
			return false;
		}
		if (this.device == current && (this.unusable || this.program != null && !this.program.isDestroyed())) {
			return !this.unusable;
		}
		release();
		ShaderProgram made = null;
		try {
			made = current.loadProgram(this.vertexShader, this.fragmentShader);
			final String refusal = MeshDrawer.refusal(made);
			if (refusal != null) {
				LOGGER.info("{}: drawn through the facade ({})", made.label(), refusal);
				current.destroyLater(made);
				this.device = current;
				this.unusable = true;
				return false;
			}
			final DrawBinder made2 = new DrawBinder(made, scene.viewBlock());
			this.layout = WireframeRenderer.layoutOf(made);
			this.program = made;
			this.binder = made2;
			this.lights = new LightBlock(made2);
			this.legacy = made.reflection().dialect() == ShaderDialect.LEGACY;
			this.foreign = MeshDrawer.foreignUniforms(made);
			this.writer = null;
			final UniformRef inDraw = made2.ref("in_material.ambientFactor");
			this.materialInDraw = !inDraw.isAbsent() && inDraw.set() == 2;
			final UniformRef casters = made2.ref("in_shadowCasterCount");
			this.shadowsInDraw = !casters.isAbsent() && casters.set() == 2;
			this.lightSpaceNames = new String[ViewScene.SHADOW_MAPS];
			for (int i = 0; i < this.lightSpaceNames.length; i++) {
				this.lightSpaceNames[i] = "in_lightSpaceMatrix[" + i + "]";
			}
			this.splitNames = new String[ViewScene.CASCADES];
			for (int i = 0; i < this.splitNames.length; i++) {
				this.splitNames[i] = "in_cascadeSplits[" + i + "]";
			}
			this.device = current;
			this.unusable = false;
			if (this.foreign.isEmpty()) {
				LOGGER.info("{}: drawn through the render API ({} dialect)", made.label(), this.legacy ? "legacy" : "native");
			} else {
				LOGGER.info("{}: drawn through the render API ({} dialect) by the components whose DrawExtras name {}, through the facade by the others",
						made.label(), this.legacy ? "legacy" : "native", new TreeSet<>(this.foreign));
			}
			return true;
		} catch (final RuntimeException e) {
			// a native program that does not load is a build without the native shaders (a warning); a legacy one that gale cannot
			// assemble (an include of ege's data without its library, which only the facade's assembler resolves) is the facade's
			// until its owner moves it (R4.4, R4.5), by design
			if (isNativeSource()) {
				LOGGER.warn("{} + {} cannot be drawn through the render API (a build without the native shaders?), its components draw through the facade: {}",
						this.vertexShader, this.fragmentShader, e.getMessage());
			} else {
				LOGGER.info("{} + {} cannot be drawn through the render API, its components draw through the facade: {}", this.vertexShader,
						this.fragmentShader, e.getMessage());
			}
			final ShaderProgram failed = made;
			release();
			if (failed != null && !failed.isDestroyed()) {
				current.destroyLater(failed);
			}
			this.device = current;
			this.unusable = true;
			return false;
		}
	}

	/** Whether the vertex stage is written in the native dialect ({@code #version 450}). */
	private boolean isNativeSource() {
		try {
			return this.vertexShader.exist() && ShaderSources.isNative(Uri.getAllDataString(this.vertexShader));
		} catch (final RuntimeException e) {
			return false;
		}
	}

	/** What ege cannot serve at all: a binding of set 1 that is not its own (the caller cannot write the material). */
	private static String refusal(final ShaderProgram candidate) {
		final SetLayout material = candidate.reflection().set(1);
		if (material != null) {
			for (final BindingLayout binding : material.bindings()) {
				final boolean served = binding.kind() == BindingKind.TEXTURE ? MeshDrawer.SAMPLERS.contains(binding.name())
						: binding.kind() == BindingKind.BUFFER_BLOCK && MaterialSets.MATERIAL_BLOCK.equals(binding.name());
				if (!served) {
					return "its binding " + binding.name() + " of set 1 is not one of ege's";
				}
			}
		}
		return null;
	}

	/** The uniforms of the Draw block and the push constants that are not ege's: the program is drawn when the caller writes them. */
	private static Set<String> foreignUniforms(final ShaderProgram candidate) {
		final Set<String> found = new HashSet<>();
		final SetLayout draw = candidate.reflection().set(2);
		if (draw != null && draw.binding(0) != null && draw.binding(0).block() != null) {
			for (final BlockMember member : draw.binding(0).block().members()) {
				if (!MeshDrawer.DRAW_MEMBERS.contains(member.name())) {
					found.add(member.name());
				}
			}
		}
		final BlockLayout push = candidate.reflection().pushConstants();
		if (push != null) {
			for (final BlockMember member : push.members()) {
				if (!MeshDrawer.PUSH_MEMBERS.contains(member.name())) {
					found.add(member.name());
				}
			}
		}
		return found.isEmpty() ? Set.of() : Set.copyOf(found);
	}

	/** Give the program (and its pipelines) back to its device, and forget the objects. */
	public void release() {
		if (this.device != null && this.program != null && !this.program.isDestroyed()) {
			this.device.destroyLater(this.program);
		}
		this.device = null;
		this.program = null;
		this.binder = null;
		this.lights = null;
		this.layout = null;
		this.foreign = Set.of();
		this.writer = null;
		this.writtenExtras = new DrawExtras[0];
		this.writtenVersions = new long[0];
		this.warnedForeign = false;
		this.warnedForbidden = false;
		this.decidedExtras = null;
		this.pipelines.clear();
		this.failedKeys.clear();
		this.unusable = false;
	}
}
