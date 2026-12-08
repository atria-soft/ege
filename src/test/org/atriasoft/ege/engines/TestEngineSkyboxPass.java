package org.atriasoft.ege.engines;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import javax.imageio.ImageIO;

import org.atriasoft.ege.Ege;
import org.atriasoft.ege.Engine;
import org.atriasoft.ege.Component;
import org.atriasoft.ege.render.FacadeDepth;
import org.atriasoft.ege.render.SceneView;
import org.atriasoft.ege.render.ScenePasses;
import org.atriasoft.ege.Environement;
import org.atriasoft.ege.camera.Camera;
import org.atriasoft.ege.render.ViewPass;
import org.atriasoft.ege.skybox.SkyboxConfig;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.backend3d.FacadeMode;
import org.atriasoft.gale.backend3d.OpenGL;
import org.atriasoft.gale.backend3d.OpenGL.Flag;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.context.WindowContext;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.render.nil.NullBackendProvider;
import org.atriasoft.gale.render.nil.NullDevice;
import org.atriasoft.gale.window.headless.HeadlessWindow;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * The sky on gale's render API (lot R4.3d), in a headless gale on the null device: the cube map is asked for ahead of the view
 * (the {@code skybox.prepare} pass) and the sky is one indexed draw of the cube, the first of the pass of the view; a frame
 * whose cube is not sent yet draws nothing and asks again; where the facade cannot run (Vulkan) the cube is made through the
 * render device and the sky drawn with the projection of the view given (lot R4.3h), a sky the render API cannot draw is not
 * drawn, with one warning, and the facade is never called.
 */
class TestEngineSkyboxPass {
	/** Frames drawn: enough for the cube map to be sent and for the checks to run several times. */
	private static final int FRAMES = 6;

	private static SkyboxConfig sky(final Path folder) throws IOException {
		final Uri[] faces = new Uri[6];
		for (int i = 0; i < faces.length; i++) {
			final Path file = folder.resolve("face" + i + ".png");
			ImageIO.write(new BufferedImage(4, 4, BufferedImage.TYPE_INT_ARGB), "png", file.toFile());
			faces[i] = new Uri("FILE", file.toString());
		}
		return new SkyboxConfig(faces[0], faces[1], faces[2], faces[3], faces[4], faces[5]);
	}

	@Test
	void theSkyIsTheFirstDrawOfThePassOfTheViewAndAFrameWithoutItsCubeAsksAgain(@TempDir final Path folder) throws IOException {
		final SkyboxConfig config = TestEngineSkyboxPass.sky(folder);
		final Environement[] env = { null };
		final List<Long> draws = new ArrayList<>();
		final List<Long> passes = new ArrayList<>();
		final Throwable failure = TestEngineSkyboxPass.runHeadless(context -> {
			final NullDevice device = (NullDevice) context.getRenderDevice();
			if (env[0] == null) {
				env[0] = new Environement();
				env[0].addCamera("default", new Camera());
				env[0].setSkybox(config);
			}
			final long drawsBefore = device.drawCalls();
			final long passesBefore = device.passCount();
			OpenGL.setMatrix(Matrix4f.createMatrixPerspective(1.2f, 1.5f, 0.5f, 400f));
			env[0].renderAhead("default");
			try (ViewPass view = ViewPass.open(context.getRenderDevice(), context.getFrame(), new PixelRect(0, 0, 64, 64))) {
				env[0].render(20, "default", view);
			}
			draws.add(device.drawCalls() - drawsBefore);
			passes.add(device.passCount() - passesBefore);
		});
		assertNull(failure);
		assertTrue(draws.size() >= 3, "frames seen: " + draws);
		// once the cube is sent: one draw of the cube in the pass of the view, every frame; never more
		final int last = draws.size() - 1;
		assertEquals(1L, draws.get(last), "the sky is one draw: " + draws);
		assertEquals(1L, draws.get(last - 1), "and it stays one draw: " + draws);
		assertTrue(draws.stream().allMatch(count -> count <= 1L), "one draw at most per frame: " + draws);
		// the draw is in the pass of the view: nothing else opened a pass (no shadow caster, no component)
		assertEquals(1L, passes.get(last), "one pass, the view's");
	}

	/** The sky the render API cannot draw (no pass of the view is open) goes through the facade, with the depth test on, and gives it back. */
	@Test
	void theFacadeFallbackOfTheSkyIsDepthTested(@TempDir final Path folder) throws IOException {
		final SkyboxConfig config = TestEngineSkyboxPass.sky(folder);
		final Environement[] env = { null };
		final boolean[] checked = { false };
		final Throwable failure = TestEngineSkyboxPass.runHeadless(context -> {
			if (env[0] == null) {
				env[0] = new Environement();
				env[0].addCamera("default", new Camera());
				env[0].setSkybox(config);
			}
			env[0].renderAhead("default");
			final RenderApi before = FacadeMode.set(RenderApi.NONE);
			final boolean was = OpenGL.isEnabled(Flag.flag_depthTest);
			try {
				OpenGL.disable(Flag.flag_depthTest);
				final long draws = FacadeDepth.draws();
				final long turned = FacadeDepth.turnedOn();
				env[0].getEngineSkybox().render(20, env[0].getCamera("default"));
				if (FacadeDepth.draws() == draws) {
					return;
				}
				checked[0] = true;
				assertEquals(draws + 1, FacadeDepth.draws(), "the sky is one depth-tested draw of the facade");
				assertEquals(turned + 1, FacadeDepth.turnedOn(), "the depth test was off: the fallback turned it on");
				assertFalse(OpenGL.isEnabled(Flag.flag_depthTest), "and gave it back");
			} finally {
				OpenGL.disable(Flag.flag_depthTest);
				if (was) {
					OpenGL.enable(Flag.flag_depthTest);
				}
				FacadeMode.set(before);
			}
		});
		assertNull(failure);
		assertTrue(checked[0], "a frame drew the sky through the facade");
	}

	@Test
	void whereTheFacadeCannotRunASkyTheRenderApiCannotDrawIsNotDrawnWithOneWarning(@TempDir final Path folder) throws IOException {
		final SkyboxConfig config = TestEngineSkyboxPass.sky(folder);
		final Logger logger = (Logger) LoggerFactory.getLogger(EngineSkybox.class);
		final ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		logger.addAppender(appender);
		final Environement[] env = { null };
		final Throwable failure;
		try {
			failure = TestEngineSkyboxPass.runHeadless(context -> {
				if (env[0] == null) {
					env[0] = new Environement();
					env[0].addCamera("default", new Camera());
					env[0].setSkybox(config);
				}
				final NullDevice device = (NullDevice) context.getRenderDevice();
				env[0].renderAhead("default");
				final long drawsBefore = device.drawCalls();
				final RenderApi before = FacadeMode.set(RenderApi.VULKAN);
				try {
					// no pass of the view is open: the render API cannot draw it, the facade would throw (it is not called)
					env[0].getEngineSkybox().render(20, env[0].getCamera("default"));
				} finally {
					FacadeMode.set(before);
				}
				assertEquals(0L, device.drawCalls() - drawsBefore, "nothing is drawn");
			});
		} finally {
			logger.detachAppender(appender);
		}
		assertNull(failure);
		final long warnings = appender.list.stream().filter(event -> event.getLevel() == Level.WARN).count();
		assertEquals(1L, warnings, "one warning, not one per frame");
	}

	@Test
	void underVulkanTheCubeIsMadeThroughTheDeviceAndTheSkyDrawnWithTheProjectionOfTheView(@TempDir final Path folder) throws IOException {
		final SkyboxConfig config = TestEngineSkyboxPass.sky(folder);
		final Logger logger = (Logger) LoggerFactory.getLogger("org.atriasoft.ege");
		final ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		logger.addAppender(appender);
		final Environement[] env = { null };
		final int[] otherStep = { 0 };
		final List<Long> draws = new ArrayList<>();
		final Throwable failure;
		try {
			failure = TestEngineSkyboxPass.runHeadless(context -> {
				final NullDevice device = (NullDevice) context.getRenderDevice();
				if (env[0] == null) {
					env[0] = new Environement();
					env[0].addCamera("default", new Camera());
					env[0].setSkybox(config);
					env[0].addEngine(new Engine(env[0]) {
						@Override
						public String getType() {
							return "other-step";
						}

						@Override
						public void componentRemove(final Component ref) {
						}

						@Override
						public void componentAdd(final Component ref) {
						}

						@Override
						public void update(final long deltaMili) {
						}

						@Override
						public void render(final long deltaMili, final Camera camera) {
						}

						@Override
						public void renderDebug(final long deltaMili, final Camera camera) {
						}

						@Override
						public void declare(final ScenePasses.Builder builder) {
							builder.ahead("other.prepare", ctx -> otherStep[0]++);
						}
					});
				}
				final PixelRect rect = new PixelRect(0, 0, 64, 64);
				final SceneView view = new SceneView("default", env[0].getCamera("default"),
						Matrix4f.createMatrixPerspective(1.2f, 1.5f, 0.5f, 400f), rect);
				final long drawsBefore = device.drawCalls();
				// only around the frame of the scene: gale's own loop still uses the facade between the frames (the cube asked
				// for here is sent by the update of its resources, through the device)
				final RenderApi before = FacadeMode.set(RenderApi.VULKAN);
				try {
					env[0].renderAhead(view);
					try (ViewPass pass = ViewPass.open(context.getRenderDevice(), context.getFrame(), rect)) {
						env[0].render(20, view, pass);
					}
				} finally {
					FacadeMode.set(before);
				}
				draws.add(device.drawCalls() - drawsBefore);
			});
		} finally {
			logger.detachAppender(appender);
		}
		assertNull(failure);
		assertTrue(otherStep[0] >= FRAMES - 1, "the other AHEAD step ran in each frame: " + otherStep[0]);
		final int last = draws.size() - 1;
		assertEquals(1L, draws.get(last), "the sky is drawn through the render API: " + draws);
		assertEquals(1L, draws.get(last - 1), "every frame: " + draws);
		assertEquals(0L, appender.list.stream().filter(event -> event.getLevel().isGreaterOrEqual(Level.WARN)).count(),
				() -> "no warning, no step failed: " + appender.list);
	}

	/** A headless gale on the null device: {@code checks} run in each frame, {@link #FRAMES} of them. */
	@SafeVarargs
	private static Throwable runHeadless(final Consumer<GaleContext>... checks) {
		final GaleContext before = GaleContext.getContext();
		final String name = Thread.currentThread().getName();
		final Throwable[] failure = { null };
		final GaleApplication application = new GaleApplication() {
			@Override
			public void onDraw(final GaleContext context) {
				try {
					for (final Consumer<GaleContext> check : checks) {
						check.accept(context);
					}
				} catch (final RuntimeException | Error ex) {
					failure[0] = ex;
					context.stop(-1);
					return;
				}
				final Frame frame = context.getFrame();
				if (frame.index() >= TestEngineSkyboxPass.FRAMES) {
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
