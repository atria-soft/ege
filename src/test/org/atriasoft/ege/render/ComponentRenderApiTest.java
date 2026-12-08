package org.atriasoft.ege.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;

import javax.imageio.ImageIO;

import org.atriasoft.ege.Component;
import org.atriasoft.ege.camera.Camera;
import org.atriasoft.ege.components.ComponentRender;
import org.atriasoft.ege.components.ComponentRenderTexturedMaterialsStaticMeshs;
import org.atriasoft.ege.components.ComponentRenderTexturedStaticMesh;
import org.atriasoft.ege.components.ComponentTexture;
import org.atriasoft.ege.components.ComponentTextures;
import org.atriasoft.ege.components.part.RenderContext;
import org.atriasoft.ege.engines.EngineRender;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.gale.render.CullMode;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.SamplerDesc;
import org.atriasoft.gale.render.nil.NullDevice;
import org.atriasoft.loader3d.resources.MeshDraw;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * What the engine and the base class of the render components do with the render API on the null device (lot R4.3c): a texture
 * asked for when the component is added is prepared by the first {@code renderAhead}, so that the first frame draws through the
 * API; a facade that cannot run (Vulkan) is never the fallback; what a component removed owned is given back.
 */
class ComponentRenderApiTest {
	/** A component that draws a mesh with a texture through the API and counts what falls back to the facade. */
	static final class Probe extends ComponentRender {
		private final Uri file;
		private final MaterialSets sets = materialSets();
		private final MeshDraw mesh;
		int skipped;
		int apiDraws;

		Probe(final Uri file, final MeshDraw mesh) {
			this.file = file;
			this.mesh = mesh;
			setApiProgram(MeshDrawerTest.VERTEX, MeshDrawerTest.FRAGMENT);
		}

		@Override
		protected void requestTextures(final SceneDraw scene) {
			scene.mipTexture(this.file);
		}

		@Override
		public void render(final RenderContext context) {
			if (throughApi(context)) {
				this.apiDraws++;
			} else {
				this.skipped++;
			}
		}

		private boolean throughApi(final RenderContext context) {
			final MeshDrawer drawer = apiDrawer(context);
			if (drawer == null) {
				return false;
			}
			final SceneDraw scene = context.getScene();
			final MipTexture image = scene.mipTexture(this.file);
			if (image.texture() == null) {
				return false;
			}
			this.sets.texture("in_textureBase", image.texture(), SamplerDesc.LINEAR_MIPMAP_REPEAT);
			return drawer.draw(scene, new MeshDrawer.Request().extras(drawExtras()).mesh(this.mesh, false).material(this.sets).cull(image.cull()));
		}

		@Override
		public void addFriendComponent(final Component component) {
		}

		@Override
		public void removeFriendComponent(final Component component) {
		}
	}

	static Uri png(final Path folder, final String name) throws IOException {
		return ComponentRenderApiTest.png(folder, name, true);
	}

	static Uri png(final Path folder, final String name, final boolean alpha) throws IOException {
		final Path file = folder.resolve(name);
		ImageIO.write(new BufferedImage(8, 4, alpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB), "png", file.toFile());
		return new Uri("FILE", file.toString());
	}

	/** One frame as the engine draws it: renderAhead (the passes of the AHEAD phase), then the view with the components. */
	private static void frame(final NullDevice device, final EngineRender engine, final boolean ahead, final Probe... probes) {
		try (Frame frame = device.beginFrame()) {
			if (ahead) {
				engine.getSceneDraw().prepare(device, frame);
			}
			try (ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 64, 64))) {
				final SceneDraw scene = engine.getSceneDraw();
				scene.begin(pass, new SceneView("main", new Camera(),
						Matrix4f.createMatrixPerspective(1.2f, 1.5f, 0.5f, 400f), null), null);
				final RenderContext context = new RenderContext(null, null);
				context.setViewPass(pass);
				context.setScene(scene);
				try {
					for (final Probe probe : probes) {
						probe.render(context);
					}
				} finally {
					scene.end();
				}
			}
		}
	}

	@Test
	void theFirstFrameDrawsThroughTheApiWhenTheTexturesWereAskedWhenTheComponentWasAdded(@TempDir final Path folder) throws IOException {
		final NullDevice device = MeshDrawerTest.device(MeshDrawerTest.litProgram("in_textureBase"));
		final EngineRender engine = new EngineRender(null);
		final Probe added = new Probe(ComponentRenderApiTest.png(folder, "added.png"), MeshDrawerTest.mesh(device, false));
		engine.componentAdd(added);
		ComponentRenderApiTest.frame(device, engine, true, added);
		assertEquals(1, added.apiDraws, "frame 1 draws through the render API");
		assertEquals(0, added.skipped);
		assertEquals(1, device.drawCalls());
	}

	@Test
	void aTextureNobodyAskedForIsNotDrawnForOneFrame(@TempDir final Path folder) throws IOException {
		final NullDevice device = MeshDrawerTest.device(MeshDrawerTest.litProgram("in_textureBase"));
		final EngineRender engine = new EngineRender(null);
		// not added to the engine: nothing asked for its texture before the first frame
		final Probe late = new Probe(ComponentRenderApiTest.png(folder, "late.png"), MeshDrawerTest.mesh(device, false));
		ComponentRenderApiTest.frame(device, engine, true, late);
		assertEquals(0, late.apiDraws);
		assertEquals(1, late.skipped, "not drawn this frame, the render asked for the texture");
		ComponentRenderApiTest.frame(device, engine, true, late);
		assertEquals(1, late.apiDraws, "the next frame draws through the API");
		assertEquals(1, late.skipped);
	}

	@Test
	void aTextureComponentJoiningAComponentOfTheSceneIsAskedForAtOnce(@TempDir final Path folder) throws IOException {
		final NullDevice device = new NullDevice();
		final EngineRender engine = new EngineRender(null);
		final Uri single = ComponentRenderApiTest.png(folder, "single.png");
		final Uri first = ComponentRenderApiTest.png(folder, "first.png");
		final Uri second = ComponentRenderApiTest.png(folder, "second.png");
		final ComponentRenderTexturedStaticMesh oneMesh = new ComponentRenderTexturedStaticMesh(MeshDrawerTest.VERTEX, MeshDrawerTest.FRAGMENT);
		final ComponentRenderTexturedMaterialsStaticMeshs manyMeshes = new ComponentRenderTexturedMaterialsStaticMeshs(MeshDrawerTest.VERTEX,
				MeshDrawerTest.FRAGMENT);
		engine.componentAdd(oneMesh);
		engine.componentAdd(manyMeshes);
		oneMesh.addFriendComponent(new ComponentTexture(single));
		final ComponentTextures textures = new ComponentTextures();
		textures.setTexture("a", first);
		textures.setTexture("b", second);
		manyMeshes.addFriendComponent(textures);
		// the first prepare makes them: nothing else asked for them
		try (Frame frame = device.beginFrame()) {
			engine.getSceneDraw().prepare(device, frame);
		}
		for (final Uri file : new Uri[] { single, first, second }) {
			final MipTexture texture = engine.getSceneDraw().mipTexture(file);
			assertNotNull(texture.texture(), file + " was prepared by the first prepare");
			assertFalse(texture.hasFailed());
		}
	}

	@Test
	void aTextureNotMadeYetIsNotDrawnAndWarnsNothing(@TempDir final Path folder) throws IOException {
		final NullDevice device = MeshDrawerTest.device(MeshDrawerTest.litProgram("in_textureBase"));
		final EngineRender engine = new EngineRender(null);
		final Probe probe = new Probe(ComponentRenderApiTest.png(folder, "v.png"), MeshDrawerTest.mesh(device, false));
		final Logger logger = (Logger) LoggerFactory.getLogger(ComponentRender.class);
		final ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		logger.addAppender(appender);
		try {
			// no renderAhead: the texture is not made, the API cannot draw
			for (int i = 0; i < 4; i++) {
				ComponentRenderApiTest.frame(device, engine, false, probe);
			}
			assertEquals(0, probe.apiDraws);
			assertEquals(4, probe.skipped);
			assertEquals(0, appender.list.stream().filter(event -> event.getLevel() == Level.WARN).count(), "a texture on its way is no warning");
		} finally {
			logger.detachAppender(appender);
		}
		assertNotNull(engine.getSceneDraw());
		assertNull(engine.getSceneDraw().view());
	}

	@Test
	void aRemovedComponentGivesItsSetsAndMaterialBlocksBack(@TempDir final Path folder) throws IOException {
		final NullDevice device = MeshDrawerTest.device(MeshDrawerTest.litProgram("in_textureBase"));
		final EngineRender engine = new EngineRender(null);
		final Uri file = ComponentRenderApiTest.png(folder, "leak.png");
		final MeshDraw mesh = MeshDrawerTest.mesh(device, false);
		// one cycle first: the drawer, its pipeline, the dummy shadow map and the shared texture stay
		int baseline = -1;
		for (int cycle = 0; cycle < 101; cycle++) {
			final Probe probe = new Probe(file, mesh);
			engine.componentAdd(probe);
			ComponentRenderApiTest.frame(device, engine, true, probe);
			assertEquals(1, probe.apiDraws);
			engine.componentRemove(probe);
			// the frames in flight retire what was given back
			for (int i = 0; i < 4; i++) {
				ComponentRenderApiTest.frame(device, engine, true);
			}
			if (cycle == 0) {
				baseline = device.liveObjectCount();
			}
		}
		assertEquals(baseline, device.liveObjectCount(), "100 components added and removed leave no object on the device");
		assertEquals(0, device.pendingDestroyCount());
	}

	@Test
	void theFacesAreCulledWhenTheImageHasNoAlpha(@TempDir final Path folder) throws IOException {
		final NullDevice device = MeshDrawerTest.device(MeshDrawerTest.litProgram("in_textureBase"));
		final MeshDraw mesh = MeshDrawerTest.mesh(device, false);
		for (final boolean alpha : new boolean[] { true, false }) {
			final EngineRender engine = new EngineRender(null);
			final Probe probe = new Probe(ComponentRenderApiTest.png(folder, alpha ? "with.png" : "without.png", alpha), mesh);
			engine.componentAdd(probe);
			ComponentRenderApiTest.frame(device, engine, true, probe);
			assertEquals(1, probe.apiDraws);
			final CullMode cull = engine.getSceneDraw().drawer(MeshDrawerTest.VERTEX, MeshDrawerTest.FRAGMENT).lastPipeline().state().raster().cull();
			assertEquals(alpha ? CullMode.NONE : CullMode.BACK, cull, alpha ? "an image with alpha: both faces" : "no alpha: the back faces are culled, as the facade does");
		}
	}
}
