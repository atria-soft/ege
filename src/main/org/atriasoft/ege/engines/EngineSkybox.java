package org.atriasoft.ege.engines;

import java.util.ArrayList;
import java.util.List;

import org.atriasoft.ege.Component;
import org.atriasoft.ege.Engine;
import org.atriasoft.ege.Environement;
import org.atriasoft.ege.camera.Camera;
import org.atriasoft.ege.skybox.SkyboxConfig;
import org.atriasoft.ege.render.FacadeDepth;
import org.atriasoft.ege.render.SceneView;
import org.atriasoft.ege.render.ScenePasses;
import org.atriasoft.ege.render.SkyboxDrawer;
import org.atriasoft.ege.render.Step;
import org.atriasoft.ege.render.ViewPass;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.ewol.resource.OwnedResources;
import org.atriasoft.gale.backend3d.CompareFunc;
import org.atriasoft.gale.backend3d.OpenGL;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.resource.ResourceProgram;
import org.atriasoft.gale.resource.ResourceTextureCubeMap;
import org.atriasoft.gale.resource.ResourceVirtualArrayObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Engine that renders a cubemap skybox behind all scene geometry.
 * <p>
 * Uses a unit cube (-1..+1) centered at the origin. The vertex shader strips
 * translation from the view matrix so the skybox stays at infinity, and writes
 * depth = 1.0 via the xyww trick so all scene geometry renders in front.
 * <p>
 * The sky is drawn through gale's render API (lot R4.3d of gale/doc/RENDER_R4.md: {@link SkyboxDrawer}, the native program
 * {@code skyboxNative}, depth {@code LEQUAL}) into the pass of the view, as the first draw of the view
 * ({@link Step#BACKGROUND}). The facade (the legacy program {@code skybox}) draws it only when the render API cannot: no pass of
 * the view is open, or a build without the native shaders (one warning). Under an API where the facade cannot run
 * ({@code FacadeMode.isUsable()} false, Vulkan) the cube map is made through the render device and the sky drawn with the
 * projection of the view given to {@code Environement.render(delta, SceneView, pass)} (lot R4.3h); there is no fallback: a sky
 * the render API cannot draw is not drawn, one warning.
 * <p>
 * Must be inserted in the engine list AFTER {@link EngineShadow} (so shadow
 * maps are ready) and BEFORE {@link EngineRender} (so the skybox is drawn
 * first and scene geometry overwrites it).
 */
public class EngineSkybox extends Engine {
	public static final String ENGINE_NAME = "skybox";
	private static final Logger LOGGER = LoggerFactory.getLogger(EngineSkybox.class);

	private static final Uri VERTEX_SHADER = new Uri("DATA", "skybox.vert", "ege");
	private static final Uri FRAGMENT_SHADER = new Uri("DATA", "skybox.frag", "ege");
	private static final Vector3f ROTATION_AXIS = new Vector3f(0.0f, 1.0f, 0.0f);
	private static final float FULL_TURN = (float) (2.0 * Math.PI);

	/** The OpenGL resources of the engine, released once (by gale) when the engine is collected. */
	private final OwnedResources resources = new OwnedResources(this);
	private SkyboxConfig config;
	/** Cube map of the current configuration, loaded by {@link #render} on its first use. */
	private ResourceTextureCubeMap cubeMap;
	private boolean cubeMapLoaded = false;
	/**
	 * Cube maps of the replaced configurations, released by {@link #render} after
	 * the load of the new one: a sky set again is kept by gale, with its texture.
	 */
	private final List<ResourceTextureCubeMap> cubeMapsToRelease = new ArrayList<>();
	/** The sky through the render API: the program, the cube, the pipeline and the set of the cube map of the device of the view. */
	private final SkyboxDrawer drawer = new SkyboxDrawer();
	// The facade's cube and its legacy shader, made at the first draw that has to go through the facade (the fallback)
	// and kept across sky changes: a sky drawn through the render API makes none of them.
	private ResourceVirtualArrayObject cubeVao;
	private ResourceProgram program;
	private int uniformProjection;
	private int uniformView;
	private boolean cubeInitialized = false;
	/** Warned about a sky that cannot be drawn on an API where the facade does not run: once, again after it was drawn. */
	private boolean warnedNoFacade = false;
	/** Rotation of the sky around the Y axis, in radians, in [0, 2 PI). */
	private float rotationAngle = 0.0f;

	public EngineSkybox(final Environement env) {
		super(env);
	}

	/**
	 * Configure the skybox with the given configuration.
	 * Can be called at any time and from any thread: the GPU resources are
	 * created lazily by {@link #render}, which also releases the cube map of
	 * the previous configuration (OpenGL objects can only be deleted on the
	 * rendering thread).
	 * @param config Skybox configuration (null to disable)
	 */
	public synchronized void setConfig(final SkyboxConfig config) {
		this.config = config;
		if (this.cubeMap != null) {
			this.cubeMapsToRelease.add(this.cubeMap);
			this.cubeMap = null;
		}
		this.cubeMapLoaded = false;
		this.rotationAngle = 0.0f;
	}

	/**
	 * Get the current skybox configuration.
	 * @return Current config, or null if no skybox is set
	 */
	public synchronized SkyboxConfig getConfig() {
		return this.config;
	}

	/**
	 * Get the current rotation of the sky around the Y axis.
	 * @return Angle in radians, in [0, 2 PI)
	 */
	public synchronized float getRotationAngle() {
		return this.rotationAngle;
	}

	/**
	 * Load the cube map of the current configuration if needed and release
	 * the ones it replaced. Rendering thread only.
	 * @return The cube map to draw, or null when there is no sky to draw
	 */
	private synchronized ResourceTextureCubeMap prepareCubeMap() {
		if (this.config != null && !this.cubeMapLoaded) {
			// made through the render API whatever the backend: where the facade cannot run (Vulkan) gale sends it at the next
			// update of its resources, the frames before draw no sky
			this.cubeMap = loadCubeMap(this.config);
			this.cubeMapLoaded = true;
		}
		// After the load: a sky that is set again keeps its texture.
		releaseReplacedCubeMaps();
		return this.config == null ? null : this.cubeMap;
	}

	private ResourceTextureCubeMap loadCubeMap(final SkyboxConfig skybox) {
		LOGGER.debug("Loading skybox cube map");
		// Face order: +X, -X, +Y, -Y, +Z, -Z. A cube map still living (same faces) is kept by gale.
		return this.resources.own(ResourceTextureCubeMap.create(
				skybox.getRight(),
				skybox.getLeft(),
				skybox.getTop(),
				skybox.getBottom(),
				skybox.getFront(),
				skybox.getBack()));
	}

	/** Release the cube maps replaced: gale deletes the texture of the last user's. */
	private void releaseReplacedCubeMaps() {
		for (final ResourceTextureCubeMap replaced : this.cubeMapsToRelease) {
			this.resources.releaseOwned(replaced);
		}
		this.cubeMapsToRelease.clear();
	}

	/** Create the cube and its shader on the first frame that draws a sky. */
	private void initCube() {
		if (this.cubeInitialized) {
			return;
		}
		this.cubeInitialized = true;
		LOGGER.debug("Initializing skybox resources");
		// Create cube VAO with indexed geometry
		this.cubeVao = this.resources.own(
				ResourceVirtualArrayObject.create(SkyboxDrawer.cubeVertices(), null, null, null, SkyboxDrawer.cubeIndices()));
		this.cubeVao.updateContext();
		// Create shader program
		this.program = this.resources.own(ResourceProgram.create(VERTEX_SHADER, FRAGMENT_SHADER));
		if (this.program != null) {
			this.uniformProjection = this.program.getUniform("in_matrixProjection");
			this.uniformView = this.program.getUniform("in_matrixView");
		}
	}

	@Override
	public void render(final long deltaMili, final Camera camera) {
		final ResourceTextureCubeMap sky = prepareCubeMap();
		if (sky == null) {
			return;
		}
		// a cube not sent yet is not drawn this frame (neither by the API nor by the facade), and asked again at the next one
		final GpuTexture cube = sky.getTexture();
		if (cube == null) {
			LOGGER.debug("The cube map of the sky is not sent yet: no sky this frame");
			return;
		}
		final ViewPass pass = this.env == null ? null : this.env.getViewPass();
		// the projection of the view the environment draws, else the one the caller gave the facade (the legacy overloads, an
		// engine called directly): in [-1, 1], converted by the drawer; none where the facade cannot run and no view gives one
		final Matrix4f projection = (this.env == null ? SceneView.fromFacade(ENGINE_NAME, camera) : this.env.viewOf(ENGINE_NAME, camera)).projection();
		if (projection != null && this.drawer.usable(pass)) {
			this.warnedNoFacade = false;
			this.drawer.draw(pass, cube, projection, turned(camera.getConvertionMatrix()));
			return;
		}
		if (!SceneView.facadeUsable()) {
			if (!this.warnedNoFacade) {
				this.warnedNoFacade = true;
				LOGGER.warn("The sky cannot be drawn through the render API (no pass of the view, no projection or no native shader) and the facade cannot run here: no sky");
			}
			return;
		}
		this.warnedNoFacade = false;
		try (FacadeDepth depth = FacadeDepth.on()) {
			renderThroughFacade(sky, projection, camera.getConvertionMatrix());
		}
	}

	/** The view of the sky: {@code view} turned by the rotation of the sky (the shader only keeps the rotation part of it). */
	private Matrix4f turned(final Matrix4f view) {
		final float angle = getRotationAngle();
		if (angle == 0.0f) {
			return view;
		}
		// Turn the cube itself: the shader only keeps the rotation part of the view.
		return view.multiply(Matrix4f.createMatrixRotate(ROTATION_AXIS, angle));
	}

	/**
	 * The facade's draw, kept as the fallback of the render API (deprecated: it goes with lot R4.6): the legacy program and the
	 * cube of the facade, made at the first use, the projection the caller gave the facade and the view of the camera.
	 */
	private void renderThroughFacade(final ResourceTextureCubeMap sky, final Matrix4f projectionMatrix, final Matrix4f cameraMatrix) {
		initCube();
		if (this.program == null || this.cubeVao == null) {
			return;
		}
		// Use GL_LEQUAL so fragments at depth 1.0 (from xyww trick) pass
		OpenGL.depthFunc(CompareFunc.LEQUAL);

		this.program.use();

		this.program.uniformMatrix(this.uniformProjection, projectionMatrix);
		this.program.uniformMatrix(this.uniformView, turned(cameraMatrix));

		// Bind cubemap texture to unit 0: the sampler uniform is 0 until set otherwise
		sky.bindForRendering(0);

		// Draw cube
		this.cubeVao.bindForRendering();
		OpenGL.updateAllFlags();
		this.cubeVao.render(OpenGL.RenderMode.TRIANGLE);
		this.cubeVao.unBindForRendering();

		sky.unBindForRendering();
		this.program.unUse();

		// Restore default depth function
		OpenGL.depthFunc(CompareFunc.LESS);
	}

	/** The sky is the background of the view: drawn first, as it was. */
	@Override
	public void declare(final ScenePasses.Builder builder) {
		// the cube map is asked for ahead of the view (it is sent to the device there, outside any pass, and a frame that has not
		// got it yet asks again), the sky is drawn as the first draw of the view
		builder.ahead("skybox.prepare", context -> prepareCubeMap());
		declareLegacy(builder, Step.BACKGROUND);
	}

	/**
	 * Give what the sky holds on the device back ({@code destroyLater}: the program, the cube, the set); the next frame that draws
	 * a sky makes them again. The cube map and the objects of the facade stay (they are released with the engine).
	 */
	public void release() {
		this.drawer.release();
	}

	@Override
	public String getType() {
		return ENGINE_NAME;
	}

	@Override
	public void componentAdd(final Component ref) {
		// Skybox is not component-based
	}

	@Override
	public void componentRemove(final Component ref) {
		// Skybox is not component-based
	}

	@Override
	public synchronized void update(final long deltaMili) {
		if (this.config == null) {
			return;
		}
		// Read at each update: the speed can be changed on the configuration at any time.
		final float speed = this.config.getRotationSpeed();
		if (speed == 0.0f) {
			return;
		}
		final float angle = (this.rotationAngle + speed * deltaMili / 1000.0f) % FULL_TURN;
		this.rotationAngle = angle < 0.0f ? angle + FULL_TURN : angle;
	}

	@Override
	public void renderDebug(final long deltaMili, final Camera camera) {
		// No debug rendering
	}
}
