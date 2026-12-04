package org.atriasoft.ege.lab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;

import org.atriasoft.ege.Ege;
import org.atriasoft.ege.Environement;
import org.atriasoft.ege.camera.Camera;
import org.atriasoft.ege.celestial.CelestialBody;
import org.atriasoft.ege.celestial.CelestialBodyType;
import org.atriasoft.ege.engines.EngineShadow;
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
 * is then drawn with the shadow data of those maps, and a released renderer casts nothing any more.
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
			env.renderAhead("default");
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
			env.renderAhead("default");
			assertEquals(0, device.drawCalls() - afterRelease, "a released renderer casts nothing");
			assertNull(renderer.litProgram());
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
