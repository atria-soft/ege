package org.atriasoft.ege.scenecheck;

import java.util.ArrayList;
import java.util.List;

import org.atriasoft.ege.Entity;
import org.atriasoft.ege.Environement;
import org.atriasoft.ege.GameStatus;
import org.atriasoft.ege.Light;
import org.atriasoft.ege.Material;
import org.atriasoft.ege.camera.Camera;
import org.atriasoft.ege.celestial.CelestialBody;
import org.atriasoft.ege.celestial.CelestialBodyType;
import org.atriasoft.ege.components.ComponentLight;
import org.atriasoft.ege.components.ComponentLightSun;
import org.atriasoft.ege.components.ComponentMaterial;
import org.atriasoft.ege.components.ComponentMesh;
import org.atriasoft.ege.components.ComponentPosition;
import org.atriasoft.ege.components.ComponentPostProcess;
import org.atriasoft.ege.components.ComponentRenderColoredStaticMesh;
import org.atriasoft.ege.components.ComponentRenderMeshWireframe;
import org.atriasoft.ege.components.ComponentRenderMeshPalette;
import org.atriasoft.ege.components.ComponentRenderTexturedMaterialsStaticMesh;
import org.atriasoft.ege.components.ComponentStaticMesh;
import org.atriasoft.ege.components.ComponentTexture;
import org.atriasoft.ege.components.ComponentTexturePalette;
import org.atriasoft.ege.engines.EngineShadow;
import org.atriasoft.ege.render.ShapeRenderer;
import org.atriasoft.ege.render.ViewPass;
import org.atriasoft.ege.postprocess.OutlineEffect;
import org.atriasoft.ege.postprocess.TintOverlayEffect;
import org.atriasoft.ege.render.WireframeRenderer;
import org.atriasoft.ege.skybox.SkyboxConfig;
import org.atriasoft.ege.tools.MeshGenerator;
import org.atriasoft.etk.Color;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Transform3D;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.loader3d.model.LightData;
import org.atriasoft.loader3d.resources.ResourceMesh;

/**
 * The fixed scenes of the scene check (gale/doc/RENDER_R4.md section 5.1): an {@link Environement} with its camera, built
 * the same way on every run (no random number, no clock: the sun is where its first direction puts it). They use the
 * programs the samples of ege use, kept in the test resources ({@code resources/sceneCheck/data}): the legacy dialect first,
 * the path the callers of ege take today, then their native twins ({@code -Dscenecheck.shaders=native}, the scene-check.sh
 * variable {@code SCENE_SHADERS}), which draw the same pictures.
 * <ul>
 * <li>{@code materials}: a ground and cubes with textured materials ({@link ComponentRenderTexturedMaterialsStaticMesh}), a
 * tree with a palette ({@link ComponentRenderMeshPalette}), a street lamp, a sun with 3 cascades and a 3x3 PCF;</li>
 * <li>{@code skybox}: the same cubes under a cube map;</li>
 * <li>{@code postprocess}: two overlapping towers, one with an outline, the other with a tint;</li>
 * <li>{@code widget} (lot R4.2a of gale/doc/RENDER_R4_EWOL.md): the ground and the cubes, as the view of an {@code Ege3DSceneWidget} in a
 * window of ewol ({@link SceneCheckWidgetRun}: the widget at the bottom left, a panel on its right, a label over it); the camera
 * and the sun are those of {@code materials}, the view is {@code WIDGET_WIDTH} x {@code HEIGHT} of the 640x360 window;</li>
 * <li>{@code debug}: the thumbnails of the shadow maps, the grid ({@code wireColor}), a line of the debug drawer and a tower as
 * lines ({@link ComponentRenderMeshWireframe}: the render API drawing inside the pass of the view, among the facade's draws).</li>
 * </ul>
 * The native run is the only one a Vulkan device draws ({@code tools/scene-check.sh --backend vulkan}): it loads no legacy
 * program.
 */
final class SceneCheckScene {
	/** The scenes, in the order they are recorded. */
	static final List<String> NAMES = List.of("materials", "skybox", "postprocess", "debug", "widget", "widgetoff");
	static final String CAMERA = "default";
	private static final float SUN_DISTANCE = 1000.0f;
	private static final float FOV = 3.14f * 0.5f;
	/** The dialect of the programs: the legacy ones the samples use, or their native twins ({@code -Dscenecheck.shaders=native}). */
	private static final boolean NATIVE = "native".equals(System.getProperty("scenecheck.shaders"));

	private final String name;
	private final Environement env = new Environement();
	private final Matrix4f projection;
	private final Color background;
	private final ShapeRenderer shapes = new ShapeRenderer();
	private CelestialBody sun;

	SceneCheckScene(final String name) {
		this.name = name;
		this.projection = Matrix4f.createMatrixPerspective(SceneCheckScene.FOV,
				(float) SceneCheckScene.widthOf(name) / SceneCheckScene.heightOf(name), 0.1f, 500.0f);
		this.background = "skybox".equals(name) ? new Color(0.2f, 0.3f, 0.5f, 1.0f) : new Color(0.45f, 0.55f, 0.7f, 1.0f);
		build();
	}

	/**
	 * The width of the window a scene is drawn in: the thumbnails of the shadow maps are 600 px, so the debug scene has room
	 * left for the rest.
	 * @param name the scene
	 * @return pixels
	 */
	static int widthOf(final String name) {
		if ("widget".equals(name) || "widgetoff".equals(name)) {
			return SceneCheckWidgetRun.WIDGET_WIDTH;
		}
		return "debug".equals(name) ? 960 : 640;
	}

	/**
	 * The height of the window a scene is drawn in.
	 * @param name the scene
	 * @return pixels
	 */
	static int heightOf(final String name) {
		return "debug".equals(name) ? 540 : 360;
	}

	/**
	 * A program of the scenes: the legacy stages, and the native twins the run draws with when it is a native run (the legacy
	 * stages are then the facade's fallback, made only if the twins cannot be drawn).
	 * @param name the name of the program in the data folder ({@code shadowMaterial}, {@code basicPalette})
	 */
	private record Program(String name) {
		Uri legacyVertex() {
			return new Uri("DATA", this.name + ".vert");
		}

		Uri legacyFragment() {
			return new Uri("DATA", this.name + ".frag");
		}

		Uri nativeVertex() {
			return new Uri("DATA", this.name + "Native.vert");
		}

		Uri nativeFragment() {
			return new Uri("DATA", this.name + "Native.frag");
		}
	}

	private static ComponentRenderTexturedMaterialsStaticMesh materials(final Program program) {
		return SceneCheckScene.NATIVE
				? new ComponentRenderTexturedMaterialsStaticMesh(program.legacyVertex(), program.legacyFragment(), program.nativeVertex(),
						program.nativeFragment())
				: new ComponentRenderTexturedMaterialsStaticMesh(program.legacyVertex(), program.legacyFragment());
	}

	private static ComponentRenderMeshPalette palette(final Program program) {
		return SceneCheckScene.NATIVE
				? new ComponentRenderMeshPalette(program.legacyVertex(), program.legacyFragment(), program.nativeVertex(), program.nativeFragment())
				: new ComponentRenderMeshPalette(program.legacyVertex(), program.legacyFragment());
	}

	Environement environment() {
		return this.env;
	}

	Matrix4f projection() {
		return this.projection;
	}

	Color background() {
		return this.background;
	}

	/** The thumbnails of the shadow maps, over the view, after the scene (what a sample does from its draw). */
	void drawCaller() {
		if (!"debug".equals(this.name)) {
			return;
		}
		final Vector3f direction = this.sun.getDirection();
		// inside the pass of the view, as the physics engine draws its shapes: the view is the camera's, the projection the scene's
		this.shapes.begin(ViewPass.current(), this.projection, this.env.getCamera(SceneCheckScene.CAMERA).getConvertionMatrix());
		try {
			this.shapes.lines(List.of(new Vector3f(0, 0.1f, 0),
					new Vector3f(direction.x() * 8.0f, direction.y() * 8.0f + 0.1f, direction.z() * 8.0f)), new Color(1.0f, 1.0f, 0.0f, 1.0f),
					Matrix4f.IDENTITY, true, false);
		} finally {
			this.shapes.end();
		}
		this.env.getEngineShadow().renderDebugThumbnails();
	}

	private void build() {
		final Camera camera = new Camera();
		this.env.addCamera(SceneCheckScene.CAMERA, camera);
		camera.setPitch((float) Math.PI * 0.3f);
		camera.setPosition(new Vector3f(0, 10, 12));
		sunAndShadows();
		final Program shadow = new Program("shadowMaterial");
		final Program palette = new Program("basicPalette");
		switch (this.name) {
		case "materials" -> {
			ground(shadow);
			cubes(shadow);
			palette(new Vector3f(-5, 0, 0), "tree2.emf", palette);
			lamp(new Vector3f(5, 0, -2), palette);
		}
		case "skybox" -> {
			this.env.setSkybox(new SkyboxConfig(new Uri("DATA", "skybox/right.png"), new Uri("DATA", "skybox/left.png"),
					new Uri("DATA", "skybox/top.png"), new Uri("DATA", "skybox/bottom.png"), new Uri("DATA", "skybox/front.png"),
					new Uri("DATA", "skybox/back.png")));
			camera.setPitch((float) Math.PI * 0.12f);
			camera.setPosition(new Vector3f(0, 3, 9));
			ground(shadow);
			cubes(shadow);
		}
		case "postprocess" -> {
			ground(shadow);
			final Entity outlined = tower(new Vector3f(-1.2f, 0, 0), palette);
			outlined.addComponent(new ComponentPostProcess().addEffect(new OutlineEffect(6.0f, Color.BLACK)));
			final Entity tinted = tower(new Vector3f(0.8f, 0, 0.6f), palette);
			tinted.addComponent(new ComponentPostProcess().addEffect(new TintOverlayEffect(new Color(1.0f, 0.2f, 0.2f, 0.45f))));
		}
		case "widget", "widgetoff" -> {
			ground(shadow);
			cubes(shadow);
		}
		case "debug" -> {
			// the scene sits in the left of the view, the thumbnails take the right
			camera.setPosition(new Vector3f(4.5f, 10, 12));
			ground(shadow);
			cubes(shadow);
			final Entity grid = new Entity(this.env);
			grid.addComponent(new ComponentPosition(new Transform3D(new Vector3f(0, 0.02f, 0))));
			grid.addComponent(new ComponentStaticMesh(MeshGenerator.createGrid(5)));
			if (SceneCheckScene.NATIVE) {
				grid.addComponent(new ComponentRenderColoredStaticMesh(new Uri("DATA", "wireColor.vert", "ege"),
						new Uri("DATA", "wireColor.frag", "ege"), new Uri("DATA", "wireColorNative.vert", "ege"),
						new Uri("DATA", "wireColorNative.frag", "ege")));
			} else {
				grid.addComponent(new ComponentRenderColoredStaticMesh(new Uri("DATA", "wireColor.vert", "ege"),
						new Uri("DATA", "wireColor.frag", "ege")));
			}
			this.env.addEntity(grid);
			// a mesh as lines through the render API, into the pass of the view (the path of the editors' wireframe)
			final Entity wire = new Entity(this.env);
			wire.addComponent(new ComponentPosition(new Transform3D(new Vector3f(-1.5f, 0, 6.0f))));
			wire.addComponent(new ComponentMesh(new Uri("DATA", "tower.emf")));
			final String wireProgram = SceneCheckScene.NATIVE ? "wireCheckNative" : "wireCheck";
			wire.addComponent(new ComponentRenderMeshWireframe(
					new WireframeRenderer(new Uri("DATA", wireProgram + ".vert"), new Uri("DATA", wireProgram + ".frag"), false)));
			this.env.addEntity(wire);
		}
		default -> throw new IllegalArgumentException("unknown scene " + this.name + ", scenes: " + SceneCheckScene.NAMES);
		}
		this.env.setPropertyStatus(GameStatus.gameStart);
	}

	private void sunAndShadows() {
		this.sun = new CelestialBody(CelestialBodyType.SUN, 0.3f, 0.1f, (float) (Math.PI * 0.25), new Color(1.0f, 1.0f, 0.9f, 1.0f), 1.0f, true);
		this.env.getCelestialSystem().addBody(this.sun);
		// the active casters and the ambient colour are computed by an update: one of no duration, the sun stays where it is
		this.env.getCelestialSystem().update(0);
		final EngineShadow shadow = this.env.getEngineShadow();
		shadow.setShadowMapResolution(1024);
		shadow.setShadowDistance(50.0f);
		shadow.getConfig().setCascadeCount(3);
		shadow.setCameraFovY(SceneCheckScene.FOV);
		shadow.setCameraAspectRatio((float) SceneCheckScene.widthOf(this.name) / SceneCheckScene.heightOf(this.name));
		final Vector3f direction = this.sun.getDirection();
		final Entity sunEntity = new Entity(this.env);
		sunEntity.addComponent(new ComponentPosition(new Transform3D(new Vector3f(direction.x() * SceneCheckScene.SUN_DISTANCE,
				direction.y() * SceneCheckScene.SUN_DISTANCE, direction.z() * SceneCheckScene.SUN_DISTANCE))));
		sunEntity.addComponent(new ComponentLightSun(new Light(new Color(1.0f, 1.0f, 0.9f), new Vector3f(0, 0, 0), new Vector3f(1.0f, 0, 0))));
		this.env.addEntity(sunEntity);
	}

	private void ground(final Program program) {
		final Entity ground = new Entity(this.env);
		ground.addComponent(new ComponentPosition(new Transform3D(new Vector3f(0, -0.01f, 0))));
		ground.addComponent(new ComponentStaticMesh(new Uri("DATA", "ground.obj")));
		ground.addComponent(new ComponentTexture(new Uri("DATA", "ground.png")));
		ground.addComponent(new ComponentMaterial(new Material()));
		ground.addComponent(SceneCheckScene.materials(program));
		this.env.addEntity(ground);
	}

	private void cubes(final Program program) {
		cube(new Vector3f(0, 0.5f, 0), program);
		cube(new Vector3f(3, 0.5f, 2), program);
		cube(new Vector3f(-2, 0.5f, 3), program);
		cube(new Vector3f(-3, 1.0f, -2), program);
		cube(new Vector3f(0, 1.5f, 4), program);
	}

	private void cube(final Vector3f position, final Program program) {
		final Entity cube = new Entity(this.env);
		cube.addComponent(new ComponentPosition(new Transform3D(position)));
		cube.addComponent(new ComponentStaticMesh(new Uri("DATA", "cube-one.obj")));
		cube.addComponent(new ComponentTexture(new Uri("DATA", "cube.png")));
		cube.addComponent(new ComponentMaterial(new Material()));
		cube.addComponent(SceneCheckScene.materials(program));
		this.env.addEntity(cube);
	}

	private Entity palette(final Vector3f position, final String file, final Program program) {
		final Entity entity = new Entity(this.env);
		entity.addComponent(new ComponentPosition(new Transform3D(position)));
		entity.addComponent(new ComponentMesh(new Uri("DATA", file)));
		entity.addComponent(new ComponentTexturePalette(new Uri("DATA", file)));
		entity.addComponent(SceneCheckScene.palette(program));
		this.env.addEntity(entity);
		return entity;
	}

	private Entity tower(final Vector3f position, final Program program) {
		final Entity tower = palette(position, "tower.emf", program);
		return tower;
	}

	/** A street lamp with the point lights its file holds (not the sun it may carry). */
	private void lamp(final Vector3f position, final Program program) {
		final Entity lamp = palette(position, "roadLamp.emf", program);
		final ResourceMesh mesh = ResourceMesh.create(new Uri("DATA", "roadLamp.emf"));
		final List<ComponentLight> lights = new ArrayList<>();
		if (mesh != null) {
			for (final LightData data : mesh.getLights()) {
				if (data.getType() == LightData.LightType.SUN) {
					continue;
				}
				final Vector3f color = data.getColor();
				final Light light = data.getType() == LightData.LightType.SPOT
						? new Light(new Color(color.x(), color.y(), color.z()), data.getPosition(), data.getAttenuation(), data.getDirection(),
								data.getAngle(), data.getBlend())
						: new Light(new Color(color.x(), color.y(), color.z()), data.getPosition(), data.getAttenuation());
				light.setRadius(data.getRadius());
				final ComponentLight component = new ComponentLight(light);
				lamp.addComponent(component);
				lights.add(component);
			}
		}
		if (lights.isEmpty()) {
			lamp.addComponent(new ComponentLight(new Light(new Color(1.0f, 0.9f, 0.7f), new Vector3f(0, 3.0f, 0), new Vector3f(1.0f, 0.09f, 0.032f))));
		}
	}
}
