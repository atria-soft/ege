package org.atriasoft.ege.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.atriasoft.ege.Ege;
import org.atriasoft.ege.Entity;
import org.atriasoft.ege.Environement;
import org.atriasoft.ege.camera.Camera;
import org.atriasoft.ege.celestial.CelestialBody;
import org.atriasoft.ege.celestial.CelestialBodyType;
import org.atriasoft.ege.components.ComponentMesh;
import org.atriasoft.ege.components.ComponentPosition;
import org.atriasoft.ege.components.ComponentRenderMeshWireframe;
import org.atriasoft.ege.components.ComponentStaticMesh;
import org.atriasoft.ege.shadow.ShadowMapResources;
import org.atriasoft.etk.Color;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Transform3D;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.backend3d.FacadeMode;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.context.WindowContext;
import org.atriasoft.gale.render.BindingKind;
import org.atriasoft.gale.render.BindingLayout;
import org.atriasoft.gale.render.BlockLayout;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.ShaderDialect;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.UniformType;
import org.atriasoft.gale.render.VertexInput;
import org.atriasoft.gale.render.nil.NullBackendProvider;
import org.atriasoft.gale.render.nil.NullDevice;
import org.atriasoft.gale.window.headless.HeadlessWindow;
import org.atriasoft.loader3d.resources.ResourceMeshHeightMap;
import org.atriasoft.loader3d.resources.ResourceStaticColoredMesh;
import org.atriasoft.loader3d.resources.ResourceStaticMesh;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * The shadows and a wireframe where the facade cannot run (Vulkan, lot R4.3h), over several frames of a whole environment on the
 * null device: a caster of the facade is skipped, not drawn and not thrown at (the facade throws there), and said once, not once
 * per cascade and frame; the meshes of the entities still cast through the render API; a wireframe entity draws into the pass of
 * the view with the view the caller gave. {@link FacadeMode} is set to Vulkan around the draws of the scene.
 */
class EngineShadowVulkanTest {
	private static final Uri VERTEX = new Uri("DATA", "shadowVulkanTest.vert");
	private static final Uri FRAGMENT = new Uri("DATA", "shadowVulkanTest.frag");
	private static final int FRAMES = 5;

	private static ProgramReflection program() {
		final BlockLayout light = BlockLayout.builder("Light").add("color", UniformType.VEC3).add("position", UniformType.VEC3)
				.add("attenuation", UniformType.VEC3).buildStruct();
		final BlockLayout draw = BlockLayout.builder("DrawUniforms").add("in_matrixTransformation", UniformType.MAT4)
				.add("in_matrixProjection", UniformType.MAT4).add("in_matrixView", UniformType.MAT4).addStruct("in_lights", light, 8).build();
		return new ProgramReflection(ShaderDialect.LEGACY, List.of(new VertexInput("in_position", 0, UniformType.VEC3)),
				List.of(new SetLayout(2, List.of(BindingLayout.block(0, BindingKind.RING_BLOCK, draw, 16)))), null);
	}

	private static ResourceStaticMesh triangle() {
		return ResourceStaticColoredMesh.create(new float[] { 0, 0, 0, 1, 0, 0, 0, 1, 0 },
				new float[] { 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1 }, null, new int[] { 0, 1, 2 }, Topology.TRIANGLES);
	}

	@Test
	void aCasterOfTheFacadeIsSkippedWithOneWarningWhileTheMeshesCastAndTheWireframeDraws() throws ReflectiveOperationException {
		final Field flag = ShadowMapResources.class.getDeclaredField("warnedNoFacade");
		flag.setAccessible(true);
		flag.setBoolean(null, false);
		final Logger logger = (Logger) LoggerFactory.getLogger("org.atriasoft.ege");
		final ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		logger.addAppender(appender);
		final Environement[] scene = { null };
		final int[] facadeCalls = { 0 };
		final List<Long> draws = new ArrayList<>();
		final Throwable failure;
		try {
			failure = EngineShadowVulkanTest.runHeadless(context -> {
				final NullDevice device = (NullDevice) context.getRenderDevice();
				if (scene[0] == null) {
					device.registerProgram(VERTEX, FRAGMENT, EngineShadowVulkanTest.program());
					final Environement env = new Environement();
					env.addCamera("default", new Camera());
					env.getCelestialSystem().addBody(new CelestialBody(CelestialBodyType.SUN, 0.0f, 0.3f, 1.0f, Color.WHITE, 1.0f, true));
					env.getCelestialSystem().update(0L);
					final Entity cube = new Entity(env);
					cube.addComponent(new ComponentPosition(new Transform3D(new Vector3f(1.0f, 2.0f, 3.0f))));
					cube.addComponent(new ComponentStaticMesh(EngineShadowVulkanTest.triangle()));
					env.addEntity(cube);
					final ResourceStaticMesh wireMesh = EngineShadowVulkanTest.triangle();
					final Entity wire = new Entity(env);
					wire.addComponent(new ComponentPosition(new Transform3D(new Vector3f(0.0f, 0.0f, 0.0f))));
					wire.addComponent(new ComponentMesh((ResourceMeshHeightMap) null) {
						@Override
						public ResourceStaticMesh getMesh() {
							return wireMesh;
						}
					});
					wire.addComponent(new ComponentRenderMeshWireframe(new WireframeRenderer(VERTEX, FRAGMENT, false)));
					env.addEntity(wire);
					// a caster of the facade (the default contract of a lambda): the facade cannot draw it
					env.getEngineShadow().addShadowCaster(() -> facadeCalls[0]++);
					env.passes();
					scene[0] = env;
					// the buffers of the meshes are sent by the update of the resources between the frames: drawn from the next one
					return;
				}
				final Environement env = scene[0];
				final PixelRect rect = new PixelRect(0, 0, 64, 64);
				final SceneView view = new SceneView("default", env.getCamera("default"), Matrix4f.createMatrixPerspective(1.2f, 1.5f, 0.5f, 400f), rect);
				final long drawsBefore = device.drawCalls();
				final RenderApi before = FacadeMode.set(RenderApi.VULKAN);
				try {
					env.renderAhead(view);
					try (ViewPass pass = ViewPass.open(device, context.getFrame(), rect)) {
						env.render(20, view, pass);
					}
					env.renderAfter(20, view, null);
				} finally {
					FacadeMode.set(before);
				}
				draws.add(device.drawCalls() - drawsBefore);
			});
		} finally {
			logger.detachAppender(appender);
		}
		assertNull(failure, () -> String.valueOf(failure));
		assertEquals(0, facadeCalls[0], "the caster of the facade is never drawn where the facade cannot run");
		final List<ILoggingEvent> warnings = appender.list.stream().filter(event -> event.getLevel().isGreaterOrEqual(Level.WARN)).toList();
		assertEquals(1, warnings.size(), () -> "one warning, for the caster of the facade, not one per cascade and frame: " + warnings);
		assertTrue(warnings.get(0).getFormattedMessage().contains("facade cannot run"), warnings.get(0).getFormattedMessage());
		// the shadow passes draw the two meshes in each cascade through the render API, the view's pass the wireframe: once the
		// buffers of the meshes are sent, the same number of draws every frame
		final int cascades = scene[0].getEngineShadow().getCascadeCount();
		final long last = draws.get(draws.size() - 1);
		assertEquals(last, draws.get(draws.size() - 2), "every frame draws the same: " + draws);
		assertEquals(2L * cascades + 1L, last, "two meshes in each cascade and the wireframe: " + draws);
	}

	/** A headless gale on the null device: {@code check} runs in each frame, {@link #FRAMES} of them. */
	private static Throwable runHeadless(final Consumer<GaleContext> check) {
		final GaleContext before = GaleContext.getContext();
		final String name = Thread.currentThread().getName();
		final Throwable[] failure = { null };
		final GaleApplication application = new GaleApplication() {
			@Override
			public void onDraw(final GaleContext context) {
				try {
					check.accept(context);
				} catch (final RuntimeException | Error ex) {
					failure[0] = ex;
					context.stop(-1);
					return;
				}
				if (context.getFrame().index() >= EngineShadowVulkanTest.FRAMES) {
					context.stop(0);
					return;
				}
				markDrawingIsNeeded();
			}
		};
		application.setSize(new Vector2f(64, 64));
		try {
			Gale.init();
			Ege.init();
			final int code = assertTimeoutPreemptively(Duration.ofSeconds(60),
					() -> new WindowContext(application, new String[0], new NullBackendProvider(), new HeadlessWindow()).run());
			if (failure[0] == null && code != 0) {
				failure[0] = new AssertionError("exit code " + code);
			}
		} finally {
			Thread.currentThread().setName(name);
			GaleContext.setContext(before);
		}
		return failure[0];
	}
}
