package org.atriasoft.ege.lab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.atriasoft.ege.Ege;
import org.atriasoft.ege.Environement;
import org.atriasoft.ege.camera.Camera;
import org.atriasoft.ege.celestial.CelestialBody;
import org.atriasoft.ege.celestial.CelestialBodyType;
import org.atriasoft.ege.engines.EngineShadow;
import org.atriasoft.ege.render.SceneView;
import org.atriasoft.ege.render.ViewPass;
import org.atriasoft.etk.Color;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.context.WindowContext;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.nil.NullBackendProvider;
import org.atriasoft.gale.render.nil.NullDevice;
import org.atriasoft.gale.window.headless.HeadlessWindow;
import org.junit.jupiter.api.Test;

/**
 * The lab renderer with the shadow engine of a headless gale on the null device (lot R4.3g): the content and the human cast into
 * the depth pass of each cascade through the render API (the caster of the lab answers {@code drawsThroughRenderApi}), the view
 * is then drawn with the shadow data of those maps, the four views of the lab are four passes with the shadows of the free one
 * alone, and a released renderer casts nothing any more.
 */
class LabRendererShadowTest {
	private static final Vector3f A = new Vector3f(0.0f, 0.0f, -5.0f);
	private static final Vector3f B = new Vector3f(1.0f, 0.0f, -5.0f);
	private static final Vector3f C = new Vector3f(0.0f, 1.0f, -5.0f);

	private static LabMesh content() {
		final LabMesh mesh = new LabMesh();
		mesh.triangle(new Color(1f, 0f, 0f, 1f), LabRendererShadowTest.A, LabRendererShadowTest.B, LabRendererShadowTest.C);
		mesh.triangle(new Color(0f, 1f, 0f, 0.5f), LabRendererShadowTest.A, LabRendererShadowTest.B, LabRendererShadowTest.C);
		mesh.line(new Color(0f, 0f, 1f, 1f), LabRendererShadowTest.A, LabRendererShadowTest.B);
		return mesh;
	}

	@Test
	void theContentAndTheHumanCastIntoEachCascadeThroughTheRenderApi() {
		final boolean[] checked = { false };
		final Throwable failure = runHeadless(context -> {
			if (checked[0]) {
				return;
			}
			final NullDevice device = (NullDevice) context.getRenderDevice();
			final Environement env = new Environement();
			final Camera camera = new Camera();
			env.addCamera("default", camera);
			env.getCelestialSystem().addBody(new CelestialBody(CelestialBodyType.SUN, 0.0f, 0.3f, 1.0f, Color.WHITE, 1.0f, true));
			env.getCelestialSystem().update(0L);
			final EngineShadow shadow = env.getEngineShadow();
			shadow.getConfig().setCascadeCount(3);
			final LabRenderer renderer = new LabRenderer(shadow);
			final LabMesh figure = new LabMesh();
			figure.triangle(new Color(0f, 0f, 1f, 1f), LabRendererShadowTest.A, LabRendererShadowTest.C, LabRendererShadowTest.B);
			// a context: the buffers are made by show(), before any pass, on the device of the frame
			renderer.show(List.of(LabRendererShadowTest.content()), null, figure);
			renderer.prepare(device, context.getFrame());
			final long drawsBefore = device.drawCalls();
			env.renderAhead(new SceneView("default", camera, null, null));
			assertEquals(1, shadow.getActiveShadowCasterCount(), "the sun casts");
			assertEquals(3 * 2, device.drawCalls() - drawsBefore, "per cascade: the opaque triangles of the content and the human");

			// the view: the shadow data of those maps, set 0 written for it
			try (ViewPass pass = ViewPass.open(device, context.getFrame(), new PixelRect(0, 0, 64, 64))) {
				assertTrue(renderer.draw(pass, Matrix4f.createMatrixPerspective(1.0f, 1.0f, 0.1f, 100.0f), Matrix4f.IDENTITY, Vector3f.ZERO));
				assertEquals(1, renderer.lastShadows().casterCount());
				assertEquals(3, renderer.lastShadows().cascadeCount());
				for (int i = 0; i < 3; i++) {
					assertNotNull(renderer.lastShadows().maps().get(i), "the map of the cascade " + i);
					assertFalse(renderer.lastShadows().maps().get(i).isDestroyed());
				}
				assertTrue(renderer.draw(pass, Matrix4f.createMatrixOrtho(-1f, 1f, -1f, 1f, 0.1f, 100.0f), Matrix4f.IDENTITY, Vector3f.ZERO,
						false));
				assertEquals(0, renderer.lastShadows().casterCount(), "a view along an axis is drawn without shadows");
			}

			// released: the caster is gone, the shadow maps have nothing of the lab to draw
			renderer.release();
			final long afterRelease = device.drawCalls();
			env.renderAhead(new SceneView("default", camera, null, null));
			assertEquals(0, device.drawCalls() - afterRelease, "a released renderer casts nothing");
			assertNull(renderer.litProgram());
			env.release();
			shadow.release();
			checked[0] = true;
		});
		assertNull(failure, () -> "the checks failed: " + failure);
		assertTrue(checked[0], "the first frame ran its checks");
	}

	/**
	 * The four views of the lab view: the free camera with the shadow maps of the frame, the three views along the axes without
	 * them: four passes, one per rectangle, each closed before the next, the same draws in each, the shadow data of the first alone.
	 */
	@Test
	void theFourViewsAreFourPassesAndTheShadowsAreTheFreeViewsAlone() {
		final boolean[] checked = { false };
		final Throwable failure = runHeadless(context -> {
			if (checked[0]) {
				return;
			}
			final NullDevice device = (NullDevice) context.getRenderDevice();
			final Environement env = new Environement();
			final Camera camera = new Camera();
			env.addCamera("default", camera);
			env.getCelestialSystem().addBody(new CelestialBody(CelestialBodyType.SUN, 0.0f, 0.3f, 1.0f, Color.WHITE, 1.0f, true));
			env.getCelestialSystem().update(0L);
			final EngineShadow shadow = env.getEngineShadow();
			shadow.getConfig().setCascadeCount(3);
			final LabRenderer renderer = new LabRenderer(shadow);
			renderer.show(List.of(LabRendererShadowTest.content()), null, null);
			renderer.prepare(device, context.getFrame());
			env.renderAhead(new SceneView("default", camera, null, null));
			final long passesBefore = device.passCount();
			final Matrix4f perspective = Matrix4f.createMatrixPerspective(1.0f, 1.0f, 0.1f, 100.0f);
			final Matrix4f ortho = Matrix4f.createMatrixOrtho(-1f, 1f, -1f, 1f, 0.1f, 100.0f);
			final List<Integer> casters = new ArrayList<>();
			final List<List<String>> logs = new ArrayList<>();
			final RecordingFrame frame = new RecordingFrame(context.getFrame());
			// the pipelines are made by a first draw, so that the log names them
			try (ViewPass pass = ViewPass.open(device, frame, new PixelRect(0, 0, 64, 64))) {
				assertTrue(renderer.draw(pass, perspective, Matrix4f.IDENTITY, Vector3f.ZERO));
			}
			frame.name(renderer.pipelineStates(), renderer.litProgram().uniform("in_grid").offset());
			frame.drain();
			// the free camera in its quarter, then the three axes, as LabView.drawFourViews
			final PixelRect[] quarters = { new PixelRect(0, 32, 32, 32), new PixelRect(32, 32, 32, 32), new PixelRect(0, 0, 32, 32),
					new PixelRect(32, 0, 32, 32) };
			for (int i = 0; i < quarters.length; i++) {
				try (ViewPass pass = ViewPass.open(device, frame, quarters[i])) {
					assertTrue(renderer.draw(pass, i == 0 ? perspective : ortho, Matrix4f.IDENTITY, Vector3f.ZERO, i == 0));
				}
				casters.add(renderer.lastShadows().casterCount());
				logs.add(frame.drain());
			}
			assertEquals(List.of(1, 0, 0, 0), casters, "the shadow maps are the free view's: the views along an axis have none");
			assertEquals(1 + 4, device.passCount() - passesBefore, "the first draw and four views: one pass each");
			for (final List<String> log : logs) {
				assertEquals("pass", log.get(0), "each view opens its pass");
				assertEquals("end", log.get(log.size() - 1), "and closes it before the next opens");
				assertEquals(1, log.stream().filter("pass"::equals).count());
				assertEquals(logs.get(0), log, "the same draws in the four views");
			}
			renderer.release();
			env.release();
			shadow.release();
			checked[0] = true;
		});
		assertNull(failure, () -> "the checks failed: " + failure);
		assertTrue(checked[0], "the first frame ran its checks");
	}

	@SafeVarargs
	private static Throwable runHeadless(final java.util.function.Consumer<GaleContext>... checks) {
		final GaleContext before = GaleContext.getContext();
		final String name = Thread.currentThread().getName();
		final Throwable[] failure = { null };
		final GaleApplication application = new GaleApplication() {
			@Override
			public void onDraw(final GaleContext context) {
				try {
					for (final java.util.function.Consumer<GaleContext> check : checks) {
						check.accept(context);
					}
				} catch (final RuntimeException | Error ex) {
					failure[0] = ex;
					context.stop(-1);
					return;
				}
				if (context.getFrame().index() >= 3) {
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
