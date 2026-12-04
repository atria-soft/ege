package org.atriasoft.ege.engines;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;

import org.atriasoft.ege.Component;
import org.atriasoft.ege.Engine;
import org.atriasoft.ege.Entity;
import org.atriasoft.ege.Environement;
import org.atriasoft.ege.camera.Camera;
import org.atriasoft.ege.celestial.CelestialBody;
import org.atriasoft.ege.celestial.CelestialSystem;
import org.atriasoft.ege.components.ComponentMesh;
import org.atriasoft.ege.components.ComponentStaticMesh;
import org.atriasoft.ege.components.part.PositionningInterface;
import org.atriasoft.ege.shadow.ShadowCascade;
import org.atriasoft.ege.shadow.ShadowConfig;
import org.atriasoft.ege.shadow.ShadowDepthDrawer;
import org.atriasoft.ege.shadow.ShadowMapResources;
import org.atriasoft.ege.render.PassContext;
import org.atriasoft.ege.render.Phase;
import org.atriasoft.ege.render.ScenePass;
import org.atriasoft.ege.render.ScenePasses;
import org.atriasoft.ege.render.SceneView;
import org.atriasoft.ege.render.Step;
import org.atriasoft.ege.render.TargetPool;
import org.atriasoft.ege.render.TargetSize;
import org.atriasoft.ege.render.TargetSpec;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.backend3d.OpenGL;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.RenderTarget;
import org.atriasoft.gale.render.StoreOp;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.resource.ResourceProgram;
import org.atriasoft.gale.resource.ResourceVirtualArrayObject;
import org.atriasoft.loader3d.resources.ResourceStaticMesh;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Engine that renders depth passes for Cascaded Shadow Mapping (CSM).
 * <p>
 * This engine runs during the render phase, <b>before</b> {@link EngineRender},
 * or ahead of the view ({@link #renderAhead}, which
 * {@code Environement.renderShadowMaps} calls) when the view is drawn in a
 * pass of gale's render API that the depth passes cannot open inside.
 * For each active shadow-casting celestial body, it renders N cascade depth passes
 * (one per cascade level), each covering a progressively larger slice of the
 * camera frustum.
 * <p>
 * What casts: the mesh of every entity that has a mesh and a position
 * component, unless the mesh caster filter ({@link #setMeshCasterFilter})
 * leaves it out (a terrain drawn into every cascade costs much and may
 * shadow what the application wants lit by other means), then every
 * {@link ShadowCaster} registered with {@link #addShadowCaster} (geometry
 * that is no entity mesh).
 * <p>
 * Each depth pass is a depth-only pass of gale's render API on the depth
 * texture of its cascade (gale/doc/RENDER_API.md, pilot 1 of R4), recorded
 * into the frame being drawn: outside a frame no shadow is drawn. The
 * textures are the fixed targets {@code shadowMap.<body>.<cascade>} of the
 * target pool of the environment's {@link ScenePasses}. The meshes of the
 * entities and the {@link ShadowCaster}s of the render API draw through it
 * (lot R4.3b of gale/doc/RENDER_R4.md); the casters of the OpenGL facade
 * (dementia, eMapRender, the lab) draw after them, in the same pass, with the
 * facade's depth test, polygon offset and program, set only when one comes.
 * The state the passes change (framebuffers, viewport, scissor box, depth
 * test, polygon offset, program) is given back to the caller after them, even
 * when a pass fails with an exception.
 * <p>
 * The shadow data (per-cascade depth textures, light-space matrices, split distances)
 * is accessed by {@link org.atriasoft.ege.components.part.ShadowRender}
 * during the main render pass.
 */
public class EngineShadow extends Engine {
	private static final Logger LOGGER = LoggerFactory.getLogger(EngineShadow.class);
	public static final String ENGINE_NAME = "shadow";
	
	/** Maximum number of simultaneous shadow casters */
	public static final int MAX_SHADOW_CASTERS = 3;
	/** Maximum number of cascades per shadow caster */
	public static final int MAX_CASCADES = 4;
	
	private final CelestialSystem celestialSystem;
	private final ShadowConfig config;
	private boolean initialized = false;
	/** Whether {@link #release()} ran: nothing is drawn nor made afterwards. */
	private boolean released = false;
	/** Warned about shadow maps asked for outside a frame of the render device: once, again after a frame is seen. */
	private boolean warnedNoFrame = false;
	/** Warned about shadow maps asked for before the passes of the environment exist: once, again after a frame that had them. */
	private boolean warnedNoPasses = false;
	/** The camera {@link #renderAhead} drew the maps for, until the {@link #render} of its view; null when none waits. */
	private Camera drawnAhead = null;
	/** The depth program and the pipelines of the casters of the render API, shared by the passes of the cascades. */
	private final ShadowDepthDrawer drawer = new ShadowDepthDrawer();
	/** The pool the targets of the maps were last made in: where {@link #release()} gives them back. */
	private volatile TargetPool pool = null;
	
	// Cascades: [casterIndex][cascadeIndex]
	private final ShadowCascade[][] cascades = new ShadowCascade[MAX_SHADOW_CASTERS][MAX_CASCADES];
	
	// Active shadow data (read by ShadowRender during main pass)
	private int activeShadowCasterCount = 0;
	// Flattened arrays: index = casterIndex * cascadeCount + cascadeIndex
	private final Matrix4f[] activeLightSpaceMatrices = new Matrix4f[MAX_SHADOW_CASTERS * MAX_CASCADES];
	private final int[] activeShadowTextureIds = new int[MAX_SHADOW_CASTERS * MAX_CASCADES];
	private float[] activeCascadeSplitDistances = new float[0];
	
	/** Geometry registered by the application, drawn by every depth pass after the entity meshes. */
	private final List<ShadowCaster> shadowCasters = new CopyOnWriteArrayList<>();
	/** Entities whose mesh casts, {@code null} for all of them. */
	private Predicate<Entity> meshCasterFilter = null;

	// Camera FOV — set by the application (default PI/2 = 90 degrees)
	private float cameraFovY = (float) (Math.PI * 0.5);
	private float cameraAspectRatio = 1.333f;
	
	// Debug thumbnail rendering
	private boolean debugThumbnailEnabled = false;
	private ResourceProgram debugProgram;
	private int debugDepthTexUniform = -1;
	private ResourceVirtualArrayObject debugQuadVao;
	
	public EngineShadow(final Environement env, final CelestialSystem celestialSystem) {
		this(env, celestialSystem, new ShadowConfig());
	}
	
	public EngineShadow(final Environement env, final CelestialSystem celestialSystem, final ShadowConfig config) {
		super(env);
		this.celestialSystem = celestialSystem;
		this.config = config;
	}
	
	/**
	 * The maps are drawn ahead of the view when the caller asks ({@code Environement.renderAhead}), and in the view otherwise
	 * ({@link #render}: nothing when they were just drawn ahead for the same camera), before the sky, as before.
	 */
	@Override
	public void declare(final ScenePasses.Builder builder) {
		builder.add(new ShadowAheadPass());
		declareLegacy(builder, Step.BACKGROUND);
	}

	/** The name of the target of a map in the pool of the scene passes: the body that casts and the cascade. */
	static String targetName(final int casterIndex, final int cascadeIndex) {
		return "shadowMap." + casterIndex + "." + cascadeIndex;
	}

	/** The target a map is drawn into: fixed, a depth of the size of the shadow maps, stored (the receivers sample it). */
	private TargetSpec targetSpec(final int casterIndex, final int cascadeIndex, final int resolution) {
		return new TargetSpec(EngineShadow.targetName(casterIndex, cascadeIndex), TextureFormat.DEPTH24, TargetSize.fixed(resolution, resolution), 1,
				StoreOp.STORE);
	}

	/** The pass the engine declares: the depth passes of the maps, ahead of the view, writing the targets of the maps. */
	private final class ShadowAheadPass implements ScenePass {
		@Override
		public String name() {
			return "shadow.ahead";
		}

		@Override
		public Phase phase() {
			return Phase.AHEAD;
		}

		@Override
		public Step step() {
			return Step.OPAQUE;
		}

		@Override
		public List<String> reads() {
			return List.of();
		}

		/** The maps the engine draws now: a body that casts, a cascade of the config, the resolution of the config. */
		@Override
		public List<TargetSpec> writes() {
			final int resolution = EngineShadow.this.config.getShadowMapResolution();
			if (EngineShadow.this.released || resolution <= 0) {
				return List.of();
			}
			final int casterCount = Math.min(EngineShadow.this.celestialSystem.getActiveShadowCasters().size(), MAX_SHADOW_CASTERS);
			final List<TargetSpec> specs = new ArrayList<>();
			for (int casterIdx = 0; casterIdx < casterCount; casterIdx++) {
				for (int cascadeIdx = 0; cascadeIdx < EngineShadow.this.config.getCascadeCount(); cascadeIdx++) {
					specs.add(targetSpec(casterIdx, cascadeIdx, resolution));
				}
			}
			return specs;
		}

		@Override
		public boolean wanted(final SceneView view) {
			return true;
		}

		@Override
		public void record(final PassContext context) {
			renderAhead(context.camera());
		}
	}

	@Override
	public String getType() {
		return ENGINE_NAME;
	}
	
	@Override
	public void componentAdd(final Component ref) {
		// Shadow engine does not use component routing — it collects
		// mesh+position pairs from entities at render time.
	}
	
	@Override
	public void componentRemove(final Component ref) {
		// Nothing to do — no component tracking.
	}
	
	@Override
	public void update(final long deltaMili) {
		// Update celestial body orbital positions
		this.celestialSystem.update(deltaMili);
	}
	
	/**
	 * Draw the shadow maps fitted to {@code camera}, unless {@link #renderAhead} just drew them for that camera: then
	 * nothing is drawn, the maps drawn ahead are the ones of this view (and are used once: the next call draws again).
	 */
	@Override
	public void render(final long deltaMili, final Camera camera) {
		if (camera != null && camera == this.drawnAhead) {
			this.drawnAhead = null;
			return;
		}
		this.drawnAhead = null;
		renderNow(camera);
	}

	/**
	 * Draw the shadow maps fitted to {@code camera} now, before the view is drawn, so that the depth passes are not inside
	 * the pass of the view (gale/doc/RENDER_API.md section 8, pilots 1 and 3 of R4: a pass of the render API cannot open
	 * inside another one). The next {@link #render} for the same camera (from {@code Environement.render}) draws nothing
	 * and the receivers use these maps; a render for another camera (an inset view) draws as before.
	 *
	 * @param camera the camera of the view about to be drawn
	 */
	public void renderAhead(final Camera camera) {
		this.drawnAhead = null;
		renderNow(camera);
		this.drawnAhead = camera;
	}

	/** The depth passes, recorded into the frame being drawn. */
	private void renderNow(final Camera camera) {
		final GaleContext context = Gale.getContext();
		renderMaps(camera, context == null ? null : context.getRenderDevice(), context == null ? null : context.getFrame());
	}

	/**
	 * Draw the shadow maps fitted to {@code camera}: one depth-only pass of the render API per celestial body that casts
	 * and per cascade, recorded into {@code frame}.
	 *
	 * @param camera the camera the cascades follow
	 * @param device the device of the frame, null outside a frame (no shadow then)
	 * @param frame  the frame being drawn, null outside a frame (no shadow then)
	 */
	void renderMaps(final Camera camera, final RenderDevice device, final Frame frame) {
		final List<CelestialBody> casters = this.celestialSystem.getActiveShadowCasters();
		if (casters.isEmpty() || this.released) {
			this.activeShadowCasterCount = 0;
			return;
		}
		if (device == null || frame == null) {
			if (!this.warnedNoFrame) {
				this.warnedNoFrame = true;
				LOGGER.warn("Shadow maps asked for outside a frame of the render device: drawn without shadow");
			}
			this.activeShadowCasterCount = 0;
			return;
		}
		this.warnedNoFrame = false;

		// Lazy init
		if (!this.initialized) {
			initAllCascades();
			this.initialized = true;
		}

		final int cascadeCount = this.config.getCascadeCount();
		final int casterCount = Math.min(casters.size(), MAX_SHADOW_CASTERS);

		// Collect mesh+position pairs from all entities
		final List<MeshPositionPair> meshPairs = collectMeshPairs();

		this.activeCascadeSplitDistances = this.config.getCascadeSplitDistances();
		// The targets of the maps are the fixed targets of the pool of the scene passes: made at the first pass, resized by a
		// new resolution (the old texture goes to destroyLater), made again on another device. The renderAhead of the
		// scene passes made them already; a direct call (an inset view, a test) makes them here, in the pool of the passes as they
		// are (never built here: see Environement#currentPasses).
		final ScenePasses current = this.env.currentPasses();
		if (current == null) {
			// never rebuild the graph in the middle of a frame (insets, editors): the passes are built by the first render of a view
			if (!this.warnedNoPasses) {
				this.warnedNoPasses = true;
				LOGGER.warn("Shadow maps asked for before the passes of the environment were built: drawn without shadow");
			}
			this.activeShadowCasterCount = 0;
			return;
		}
		this.warnedNoPasses = false;
		final TargetPool targets = current.pool();
		this.pool = targets;
		final int resolution = this.config.getShadowMapResolution();
		// the casters of the render API first, then those of the facade
		final List<ShadowCaster> apiCasters = new ArrayList<>();
		final List<ShadowCaster> facadeCasters = new ArrayList<>();
		for (final ShadowCaster shadowCaster : this.shadowCasters) {
			(shadowCaster.drawsThroughRenderApi() ? apiCasters : facadeCasters).add(shadowCaster);
		}
		boolean allReady = true;
		// The caller may draw into an off-screen target or a sub-rectangle of the window: each pass gives back its
		// framebuffers, viewport, scissor box and program when it closes; the depth test, the polygon offset and the
		// program the casters of the facade draw with are captured once and given back after the last pass.
		final ShadowMapResources.CallerState target = ShadowMapResources.CallerState.capture();
		// The pass begun and not ended yet: ended in the finally when a draw throws.
		ShadowMapResources openPass = null;
		boolean completed = false;
		try {
			for (int casterIdx = 0; casterIdx < casterCount; casterIdx++) {
				final CelestialBody caster = casters.get(casterIdx);
				final Vector3f lightDir = caster.getDirection();
				final float orbitalAngle = caster.getCurrentAngle();
				final float orbitalInclination = caster.getOrbitalInclination();

				for (int cascadeIdx = 0; cascadeIdx < cascadeCount; cascadeIdx++) {
					final ShadowCascade cascade = ensureCascade(casterIdx, cascadeIdx);

					// Set cascade split range
					final float near = this.config.getCascadeNear(cascadeIdx);
					final float far = this.config.getCascadeFar(cascadeIdx);
					cascade.setSplitRange(near, far);

					// Compute light-space matrix fitted to this frustum slice
					final Matrix4f lightSpaceMatrix = cascade.computeLightSpaceMatrix(lightDir, orbitalAngle,
							orbitalInclination, camera, this.cameraFovY, this.cameraAspectRatio,
							this.config.isStabilized() ? resolution : 0);

					// The target of the map in the pool: none for a size of nothing, or one the device refuses (said once by the pool)
					final String name = EngineShadow.targetName(casterIdx, cascadeIdx);
					if (resolution > 0) {
						targets.ensure(device, frame.index(), targetSpec(casterIdx, cascadeIdx, resolution), null, 0, 0);
					}
					final RenderTarget depth = resolution > 0 ? targets.target(name, null) : null;

					// Render depth pass (ended in the finally when anything throws once it may be open, its set-up included)
					final ShadowMapResources resources = cascade.getResources();
					openPass = resources;
					if (resources.beginDepthPass(frame, device, depth, targets.generation(name, null), lightSpaceMatrix, this.drawer)) {
						for (final MeshPositionPair pair : meshPairs) {
							resources.renderMeshDepth(pair);
						}
						for (final ShadowCaster shadowCaster : apiCasters) {
							resources.renderCasterDepth(shadowCaster);
						}
						if (!facadeCasters.isEmpty()) {
							resources.beginFacadeDraws();
							for (final ShadowCaster shadowCaster : facadeCasters) {
								resources.renderFacadeCasterDepth(shadowCaster);
							}
						}
						resources.endDepthPass();
					} else {
						allReady = false;
					}
					openPass = null;

					// Store results for the main render pass
					final int flatIndex = casterIdx * cascadeCount + cascadeIdx;
					this.activeLightSpaceMatrices[flatIndex] = lightSpaceMatrix;
					this.activeShadowTextureIds[flatIndex] = resources.getDepthTextureId();
				}
			}
			completed = true;
		} finally {
			if (!completed) {
				// Something threw: a map may be made again or given to destroyLater already, so the receivers must not
				// bind the names of the previous frame, whichever cascade was reached.
				this.activeShadowCasterCount = 0;
			}
			if (openPass != null) {
				// A draw (or the set-up of a pass) threw: the pass closes, its program and its polygon offset go too.
				openPass.endDepthPass();
			}
			target.restore();
		}
		// A shadow map that could not be drawn: no shadow at all rather than sampling nothing.
		this.activeShadowCasterCount = allReady ? casterCount : 0;
	}
	
	@Override
	public void renderDebug(final long deltaMili, final Camera camera) {
		if (this.debugThumbnailEnabled) {
			renderDebugThumbnails();
		}
	}
	
	/**
	 * Render shadow map depth textures as small thumbnails in the bottom-right
	 * corner of the screen. Each cascade is shown as a separate thumbnail.
	 * Call from the application's onDraw after the main render pass.
	 */
	public void renderDebugThumbnails() {
		if (this.activeShadowCasterCount == 0 || this.released) {
			return;
		}
		initDebugResources();
		if (this.debugProgram == null || this.debugQuadVao == null) {
			return;
		}
		
		final int cascadeCount = this.config.getCascadeCount();
		final int totalMaps = this.activeShadowCasterCount * cascadeCount;
		final int thumbnailSize = 600;
		final int padding = 10;
		
		final Vector2f viewportSize = OpenGL.getViewportSize();
		final int viewW = (int) viewportSize.x();
		final int viewH = (int) viewportSize.y();
		
		// Disable depth test for overlay
		OpenGL.disable(OpenGL.Flag.flag_depthTest);
		OpenGL.updateAllFlags();
		
		this.debugProgram.use();
		
		for (int i = 0; i < totalMaps && i < MAX_SHADOW_CASTERS * MAX_CASCADES; i++) {
			final int texId = this.activeShadowTextureIds[i];
			if (texId <= 0) {
				continue;
			}

			// Position: bottom-right corner, stacked vertically
			final int x = viewW - thumbnailSize - padding;
			final int y = padding + i * (thumbnailSize + padding);

			OpenGL.setViewPort(new Vector2f(x, y), new Vector2f(thumbnailSize, thumbnailSize));

			// Bind depth texture to unit 0
			this.debugProgram.setTexture(this.debugDepthTexUniform, texId, 0);
			// Temporarily disable shadow compare mode so the debug shader
			// can read raw depth values with sampler2D
			OpenGL.setTexture2DCompareNone();

			this.debugQuadVao.bindForRendering();
			OpenGL.updateAllFlags();
			this.debugQuadVao.render(OpenGL.RenderMode.TRIANGLE);
			this.debugQuadVao.unBindForRendering();

			// Restore shadow compare mode
			OpenGL.setTexture2DShadowCompare();
		}
		
		this.debugProgram.unUse();
		
		// Restore viewport and depth test
		OpenGL.setViewPort(new Vector2f(0, 0), viewportSize);
		OpenGL.enable(OpenGL.Flag.flag_depthTest);
		OpenGL.updateAllFlags();
	}
	
	private void initDebugResources() {
		if (this.debugProgram != null) {
			return;
		}
		this.debugProgram = ResourceProgram.create(new Uri("DATA", "postprocess/fullscreenQuad.vert", "ege"),
				new Uri("DATA", "shadow/debugDepth.frag", "ege"));
		if (this.debugProgram != null) {
			this.debugDepthTexUniform = this.debugProgram.getUniform("in_depthTexture");
		} else {
			LOGGER.error("Failed to create shadow debug shader program");
		}
		
		// Create a fullscreen quad
		final float[] positions = { -1.0f, -1.0f, 0.0f, 1.0f, -1.0f, 0.0f, 1.0f, 1.0f, 0.0f, -1.0f, 1.0f, 0.0f };
		final float[] texCoords = { 0.0f, 0.0f, 1.0f, 0.0f, 1.0f, 1.0f, 0.0f, 1.0f };
		final int[] indices = { 0, 1, 2, 0, 2, 3 };
		this.debugQuadVao = ResourceVirtualArrayObject.create(positions, texCoords, null, indices);
		this.debugQuadVao.updateContext();
	}
	
	private List<MeshPositionPair> collectMeshPairs() {
		final List<Entity> entities = this.env.getEntity();
		final List<MeshPositionPair> meshPairs = new ArrayList<>();
		final Predicate<Entity> filter = this.meshCasterFilter;
		for (final Entity entity : entities) {
			if (filter != null && !filter.test(entity)) {
				continue;
			}
			ComponentStaticMesh staticMesh = null;
			ComponentMesh dynamicMesh = null;
			PositionningInterface position = null;
			for (final Component comp : entity.getComponents()) {
				if (comp instanceof final ComponentStaticMesh typedMesh) {
					staticMesh = typedMesh;
				}
				if (comp instanceof final ComponentMesh typedMesh) {
					dynamicMesh = typedMesh;
				}
				if (comp instanceof final PositionningInterface typedPos) {
					position = typedPos;
				}
			}
			if (staticMesh != null && position != null && staticMesh.getMesh() != null) {
				meshPairs.add(new MeshPositionPair(position, staticMesh.getMesh()));
			} else if (dynamicMesh != null && position != null && dynamicMesh.getMesh() != null) {
				meshPairs.add(new MeshPositionPair(position, dynamicMesh.getMesh()));
			}
		}
		return meshPairs;
	}
	
	private void initAllCascades() {
		for (int c = 0; c < MAX_SHADOW_CASTERS; c++) {
			for (int k = 0; k < MAX_CASCADES; k++) {
				this.cascades[c][k] = new ShadowCascade();
				this.cascades[c][k].init();
			}
		}
	}
	
	private ShadowCascade ensureCascade(final int casterIndex, final int cascadeIndex) {
		if (this.cascades[casterIndex][cascadeIndex] == null) {
			this.cascades[casterIndex][cascadeIndex] = new ShadowCascade();
			this.cascades[casterIndex][cascadeIndex].init();
		}
		return this.cascades[casterIndex][cascadeIndex];
	}
	
	/**
	 * Give back what the shadows hold on the GPU, once, from any thread: the
	 * depth texture of every cascade (given to the render device on the
	 * OpenGL thread, destroyed once the frames in flight are over), the
	 * references to the depth and debug programs and the quad of the
	 * thumbnails. The engine draws no shadow afterwards: release
	 * it when its environment is dropped (a scene closed, a window that
	 * stays open).
	 */
	public void release() {
		if (this.released) {
			return;
		}
		this.released = true;
		this.activeShadowCasterCount = 0;
		final List<ShadowCascade> made = new ArrayList<>();
		for (final ShadowCascade[] byCaster : this.cascades) {
			for (int i = 0; i < byCaster.length; i++) {
				if (byCaster[i] != null) {
					made.add(byCaster[i]);
					byCaster[i] = null;
				}
			}
		}
		final ResourceProgram debug = this.debugProgram;
		final ResourceVirtualArrayObject quad = this.debugQuadVao;
		this.debugProgram = null;
		this.debugQuadVao = null;
		if (debug != null) {
			debug.release();
		}
		if (quad != null) {
			quad.release();
		}
		final TargetPool targets = this.pool;
		this.pool = null;
		if (!made.isEmpty() || targets != null) {
			Gale.getContext().getResourcesManager().runOnGlThread(() -> {
				for (final ShadowCascade cascade : made) {
					cascade.destroy();
				}
				if (targets != null) {
					// the maps of the pool go through destroyLater; the pool may be released already (a rebuilt graph)
					for (int casterIdx = 0; casterIdx < MAX_SHADOW_CASTERS; casterIdx++) {
						for (int cascadeIdx = 0; cascadeIdx < MAX_CASCADES; cascadeIdx++) {
							targets.drop(EngineShadow.targetName(casterIdx, cascadeIdx));
						}
					}
				}
				this.drawer.release();
			});
		}
	}

	/** Whether {@link #release()} ran. */
	public boolean isReleased() {
		return this.released;
	}

	// --- What casts ---

	/**
	 * Draw {@code caster} into the shadow maps from the next frame on, after
	 * the entity meshes (once, however many times it is added).
	 *
	 * @param caster geometry that is no entity mesh
	 */
	public void addShadowCaster(final ShadowCaster caster) {
		if (caster != null && !this.shadowCasters.contains(caster)) {
			this.shadowCasters.add(caster);
		}
	}

	/**
	 * Stop drawing {@code caster} into the shadow maps (before releasing its
	 * vertices).
	 *
	 * @return whether it was registered
	 */
	public boolean removeShadowCaster(final ShadowCaster caster) {
		return this.shadowCasters.remove(caster);
	}

	/** @return the geometry registered with {@link #addShadowCaster}, read-only */
	public List<ShadowCaster> getShadowCasters() {
		return Collections.unmodifiableList(this.shadowCasters);
	}

	/**
	 * Choose the entities whose mesh casts: those {@code filter} accepts, or
	 * every entity with a mesh and a position for {@code null} (the default).
	 * Tested for each entity at every frame, on the rendering thread: keep it
	 * cheap (a set lookup).
	 *
	 * @param filter entities whose mesh casts, {@code null} for all
	 */
	public void setMeshCasterFilter(final Predicate<Entity> filter) {
		this.meshCasterFilter = filter;
	}

	/** @return the filter of the entities whose mesh casts, {@code null} for all */
	public Predicate<Entity> getMeshCasterFilter() {
		return this.meshCasterFilter;
	}

	// --- Accessors for ShadowRender ---
	
	/** @return Number of active shadow casters this frame */
	public int getActiveShadowCasterCount() {
		return this.activeShadowCasterCount;
	}
	
	/** @return Number of cascades per shadow caster */
	public int getCascadeCount() {
		return this.config.getCascadeCount();
	}
	
	/**
	 * @return Light-space matrix for the given caster and cascade.
	 *         Flat index = casterIndex * cascadeCount + cascadeIndex.
	 */
	public Matrix4f getLightSpaceMatrix(final int flatIndex) {
		return this.activeLightSpaceMatrices[flatIndex];
	}
	
	/**
	 * @return OpenGL name of the depth texture for the given caster and cascade,
	 *         for the receivers of the facade: it carries the parameters of the
	 *         comparison sampler ({@code SamplerDesc.SHADOW}); -1 when there is
	 *         none (a device that is not OpenGL).
	 *         Flat index = casterIndex * cascadeCount + cascadeIndex.
	 */
	public int getShadowTextureId(final int flatIndex) {
		return this.activeShadowTextureIds[flatIndex];
	}
	
	/**
	 * @return Cascade split distances in world units (length = cascadeCount - 1).
	 *         Used by shaders to select which cascade to sample.
	 */
	public float[] getCascadeSplitDistances() {
		return this.activeCascadeSplitDistances;
	}
	
	/**
	 * Get a specific cascade for debug visualization.
	 * @param casterIndex Shadow caster index (0-based)
	 * @param cascadeIndex Cascade index (0-based)
	 * @return The ShadowCascade, or null if not initialized
	 */
	public ShadowCascade getCascade(final int casterIndex, final int cascadeIndex) {
		if (casterIndex < 0 || casterIndex >= MAX_SHADOW_CASTERS
				|| cascadeIndex < 0 || cascadeIndex >= MAX_CASCADES) {
			return null;
		}
		return this.cascades[casterIndex][cascadeIndex];
	}

	// --- Legacy API compatibility (Phase 1 single-cascade) ---
	
	/** @return Total number of active shadow maps (casters * cascades) */
	public int getActiveShadowCount() {
		return this.activeShadowCasterCount * this.config.getCascadeCount();
	}
	
	/** @return The celestial system managed by this engine */
	public CelestialSystem getCelestialSystem() {
		return this.celestialSystem;
	}
	
	public ShadowConfig getConfig() {
		return this.config;
	}
	
	/**
	 * @return PCF half-kernel size for the shader (kernel 1 → 0, 3 → 1, 5 → 2).
	 */
	public int getPcfHalfKernel() {
		return this.config.getPcfKernelSize() / 2;
	}

	public int getShadowMapResolution() {
		return this.config.getShadowMapResolution();
	}
	
	public void setShadowMapResolution(final int shadowMapResolution) {
		this.config.setShadowMapResolution(shadowMapResolution);
	}
	
	public float getShadowDistance() {
		return this.config.getShadowDistance();
	}
	
	public void setShadowDistance(final float shadowDistance) {
		this.config.setShadowDistance(shadowDistance);
	}
	
	public float getCameraFovY() {
		return this.cameraFovY;
	}
	
	public void setCameraFovY(final float cameraFovY) {
		this.cameraFovY = cameraFovY;
	}
	
	public float getCameraAspectRatio() {
		return this.cameraAspectRatio;
	}
	
	public void setCameraAspectRatio(final float cameraAspectRatio) {
		this.cameraAspectRatio = cameraAspectRatio;
	}
	
	public boolean isDebugThumbnailEnabled() {
		return this.debugThumbnailEnabled;
	}
	
	public void setDebugThumbnailEnabled(final boolean debugThumbnailEnabled) {
		this.debugThumbnailEnabled = debugThumbnailEnabled;
	}
	
	/**
	 * Pairs a positioned entity with its mesh for the depth pass: the mesh of a {@code ComponentStaticMesh} (OBJ) or of a
	 * {@code ComponentMesh} (EMF), which the pass draws through the render API from its {@code drawInfo()}.
	 */
	public static class MeshPositionPair {
		public final PositionningInterface position;
		public final ResourceStaticMesh mesh;

		MeshPositionPair(final PositionningInterface position, final ResourceStaticMesh mesh) {
			this.position = position;
			this.mesh = mesh;
		}
	}
}
