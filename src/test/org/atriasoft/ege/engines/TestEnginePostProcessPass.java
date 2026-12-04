package org.atriasoft.ege.engines;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;

import org.atriasoft.ege.Ege;
import org.atriasoft.ege.Entity;
import org.atriasoft.ege.Environement;
import org.atriasoft.ege.camera.Camera;
import org.atriasoft.ege.components.ComponentMesh;
import org.atriasoft.ege.components.ComponentPosition;
import org.atriasoft.ege.components.ComponentPostProcess;
import org.atriasoft.ege.postprocess.OutlineEffect;
import org.atriasoft.ege.postprocess.TintOverlayEffect;
import org.atriasoft.ege.render.Phase;
import org.atriasoft.ege.render.SceneView;
import org.atriasoft.ege.render.ScenePass;
import org.atriasoft.ege.render.ScenePasses;
import org.atriasoft.ege.render.ViewPass;
import org.atriasoft.etk.Color;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Transform3D;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.context.WindowContext;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.RenderTarget;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.Topology;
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
 * The post-process on gale's render API (lot R4.3e), in a headless gale on the null device: the silhouettes are drawn ahead of the
 * view, one R8 target per entity and per view the size of the view, the effects are drawn into the pass of the view (which is
 * never interrupted), the targets follow the size of the view, and go back to the pool with the effects or the entity.
 */
class TestEnginePostProcessPass {
	/** Frames drawn: the mesh is sent to the device by the update of the frame after its creation. */
	private static final int FRAMES = 4;
	private static final PixelRect SMALL = new PixelRect(0, 0, 64, 48);
	private static final PixelRect LARGE = new PixelRect(0, 0, 96, 72);

	/** A component of mesh around a mesh that is given: the real ones load a file. */
	static final class GivenMesh extends ComponentMesh {
		private final ResourceStaticMesh given;

		GivenMesh(final ResourceStaticMesh given) {
			super((ResourceMeshHeightMap) null);
			this.given = given;
		}

		@Override
		public ResourceStaticMesh getMesh() {
			return this.given;
		}
	}

	static SceneView view(final String name, final PixelRect rect) {
		return new SceneView(name, new Camera(), Matrix4f.createMatrixPerspective(1.2f, 1.5f, 0.5f, 400f), rect);
	}

	static Entity entity(final Environement env, final ComponentPostProcess effects) {
		final Entity entity = new Entity(env);
		entity.addComponent(new ComponentPosition(new Transform3D(new Vector3f(1.0f, 2.0f, 3.0f))));
		entity.addComponent(new GivenMesh(ResourceStaticColoredMesh.create(new float[] { 0, 0, 0, 1, 0, 0, 0, 1, 0 },
				new float[] { 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1 }, null, new int[] { 0, 1, 2 }, Topology.TRIANGLES)));
		entity.addComponent(effects);
		env.addEntity(entity);
		return entity;
	}

	@Test
	void theSilhouettesAreDrawnAheadOfTheViewAndTheEffectsInItsPass() {
		final Object[] scene = new Object[3];
		final boolean[] checked = { false };
		final Throwable failure = runHeadless(context -> {
			if (scene[0] == null) {
				final Environement env = new Environement();
				final ComponentPostProcess effects = new ComponentPostProcess().addEffect(new OutlineEffect(4.0f, Color.BLACK))
						.addEffect(new TintOverlayEffect(new Color(1, 0, 0, 0.5f)));
				scene[0] = env;
				scene[1] = effects;
				scene[2] = TestEnginePostProcessPass.entity(env, effects);
				return;
			}
			if (context.getFrame().index() < 2 || checked[0]) {
				return;
			}
			checked[0] = true;
			final NullDevice device = (NullDevice) context.getRenderDevice();
			final Frame frame = context.getFrame();
			final Environement env = (Environement) scene[0];
			final ComponentPostProcess effects = (ComponentPostProcess) scene[1];
			final ScenePasses passes = env.passes();
			// declared: one pass ahead of the view, one step of the view
			assertEquals(1, passes.passes().stream().filter(pass -> pass.phase() == Phase.AHEAD && pass.name().equals("postprocess.silhouettes")).count());
			assertEquals(1, passes.passes().stream().filter(pass -> pass.phase() == Phase.VIEW && pass.name().equals("postprocess")).count());
			final SceneView main = TestEnginePostProcessPass.view("main", TestEnginePostProcessPass.SMALL);

			// what the other engines draw ahead of the view (no effect, no silhouette), then the same with the effects
			final List<org.atriasoft.ege.postprocess.PostProcessEffect> kept = List.copyOf(effects.getEffects());
			effects.clearEffects();
			// the first call makes what the other engines need once (a dummy map): the second one is the steady state
			passes.renderAhead(device, frame, main, 0);
			final long baseline0 = device.passCount();
			final long baselineDraws0 = device.drawCalls();
			passes.renderAhead(device, frame, main, 0);
			final long otherPasses = device.passCount() - baseline0;
			final long otherDraws = device.drawCalls() - baselineDraws0;
			assertEquals(0, passes.pool().size(), "no effect, no target");
			kept.forEach(effects::addEffect);

			// ahead of the view: one pass, one draw of the mesh, into one R8 target the size of the view
			final long passes0 = device.passCount();
			final long draws0 = device.drawCalls();
			passes.renderAhead(device, frame, main, 0);
			assertEquals(1, device.passCount() - passes0 - otherPasses, "one pass of its own per entity");
			assertEquals(1, device.drawCalls() - draws0 - otherDraws, "the mesh");
			final RenderTarget target = passes.target(EnginePostProcess.silhouetteName(0), main);
			assertNotNull(target);
			assertEquals(TextureFormat.R8, target.color(0).desc().format());
			assertEquals(64, target.width());
			assertEquals(48, target.height());
			assertNotNull(target.depth(), "its own depth: a mesh hides itself");
			final long generation = passes.generation(EnginePostProcess.silhouetteName(0), main);

			// in the view: the two effects, two draws of the quad, into the one pass of the view
			final long passes1 = device.passCount();
			final long draws1 = device.drawCalls();
			try (ViewPass pass = ViewPass.open(device, frame, TestEnginePostProcessPass.SMALL)) {
				passes.renderView(device, frame, main, pass, 0);
				assertEquals(1, pass.passCount(), "the pass of the view is never interrupted");
			}
			assertEquals(1, device.passCount() - passes1, "the effects draw into the pass of the view, nothing else");
			assertEquals(2, device.drawCalls() - draws1, "one quad per effect");

			// the view is resized: the target is made again at its size, the effects draw on the new one
			final SceneView large = TestEnginePostProcessPass.view("main", TestEnginePostProcessPass.LARGE);
			passes.renderAhead(device, frame, large, 0);
			final RenderTarget resized = passes.target(EnginePostProcess.silhouetteName(0), large);
			assertEquals(96, resized.width());
			assertEquals(72, resized.height());
			assertNotEquals(generation, passes.generation(EnginePostProcess.silhouetteName(0), large), "made again: the sets that sample it are made again");
			final long draws2 = device.drawCalls();
			try (ViewPass pass = ViewPass.open(device, frame, TestEnginePostProcessPass.LARGE)) {
				passes.renderView(device, frame, large, pass, 0);
			}
			assertEquals(2, device.drawCalls() - draws2);
			assertEquals(1, passes.pool().size(), "one target for the entity");

			// the effects are turned off: the target goes back to the pool at the next renderAhead, and nothing is drawn
			effects.clearEffects();
			final long passes3 = device.passCount();
			passes.renderAhead(device, frame, large, 0);
			assertEquals(0, device.passCount() - passes3, "no effect, no silhouette");
			assertNull(passes.target(EnginePostProcess.silhouetteName(0), large));
			assertEquals(0, passes.pool().size());
			final long draws3 = device.drawCalls();
			try (ViewPass pass = ViewPass.open(device, frame, TestEnginePostProcessPass.LARGE)) {
				passes.renderView(device, frame, large, pass, 0);
			}
			assertEquals(0, device.drawCalls() - draws3);

			// turned on again, then the entity is removed: the target goes back as well
			kept.forEach(effects::addEffect);
			passes.renderAhead(device, frame, large, 0);
			assertNotNull(passes.target(EnginePostProcess.silhouetteName(0), large));
			env.rmEntity((Entity) scene[2]);
			passes.renderAhead(device, frame, large, 0);
			assertNull(passes.target(EnginePostProcess.silhouetteName(0), large));
			assertEquals(0, passes.pool().size());
			env.release();
		});
		assertNull(failure, () -> "the checks failed: " + failure);
		assertTrue(checked[0], "the checks ran");
	}

	@Test
	void aViewWithoutItsSilhouettesDrawsNoEffectAndSaysSoOnce() {
		final Object[] scene = new Object[2];
		final boolean[] checked = { false };
		final Logger logger = (Logger) LoggerFactory.getLogger(EnginePostProcess.class);
		final ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		logger.addAppender(appender);
		final Throwable failure;
		try {
			failure = runHeadless(context -> {
				if (scene[0] == null) {
					final Environement env = new Environement();
					scene[0] = env;
					scene[1] = TestEnginePostProcessPass.entity(env, new ComponentPostProcess().addEffect(new OutlineEffect(4.0f, Color.BLACK)));
					return;
				}
				if (context.getFrame().index() < 2 || checked[0]) {
					return;
				}
				checked[0] = true;
				final NullDevice device = (NullDevice) context.getRenderDevice();
				final Frame frame = context.getFrame();
				final ScenePasses passes = ((Environement) scene[0]).passes();
				final SceneView main = TestEnginePostProcessPass.view("main", TestEnginePostProcessPass.SMALL);
				final long draws = device.drawCalls();
				for (int i = 0; i < 3; i++) {
					try (ViewPass pass = ViewPass.open(device, frame, TestEnginePostProcessPass.SMALL)) {
						// the owner of the view did not call renderAhead: the silhouettes cannot be drawn inside the pass of the view
						passes.renderView(device, frame, main, pass, 0);
					}
				}
				assertEquals(0, device.drawCalls() - draws, "no silhouette, no effect");
				// a view without pixels draws no silhouette either, and without a projection none is drawn
				passes.renderAhead(device, frame, TestEnginePostProcessPass.view("empty", new PixelRect(0, 0, 0, 0)), 0);
				assertEquals(0, passes.pool().size());
			});
		} finally {
			logger.detachAppender(appender);
		}
		assertNull(failure, () -> "the checks failed: " + failure);
		assertTrue(checked[0], "the checks ran");
		final long warnings = appender.list.stream().filter(event -> event.getLevel() == Level.WARN).count();
		assertEquals(1, warnings, "one warning, not one per frame");
	}

	@Test
	void releaseGivesBackWhatTheEffectsHold() {
		final Object[] scene = new Object[2];
		final boolean[] checked = { false };
		final Throwable failure = runHeadless(context -> {
			if (scene[0] == null) {
				final Environement env = new Environement();
				scene[0] = env;
				scene[1] = TestEnginePostProcessPass.entity(env, new ComponentPostProcess().addEffect(new OutlineEffect(4.0f, Color.BLACK)));
				return;
			}
			if (context.getFrame().index() < 2 || checked[0]) {
				return;
			}
			checked[0] = true;
			final NullDevice device = (NullDevice) context.getRenderDevice();
			final Frame frame = context.getFrame();
			final Environement env = (Environement) scene[0];
			final ScenePasses passes = env.passes();
			final SceneView main = TestEnginePostProcessPass.view("main", TestEnginePostProcessPass.SMALL);
			passes.renderAhead(device, frame, main, 0);
			try (ViewPass pass = ViewPass.open(device, frame, TestEnginePostProcessPass.SMALL)) {
				passes.renderView(device, frame, main, pass, 0);
			}
			final int pending = device.pendingDestroyCount();
			env.release();
			assertTrue(device.pendingDestroyCount() > pending, "the programs, the quad, the set and the targets go to destroyLater");
			assertEquals(0, passes.pool().size());
			// the next view that draws makes them again
			final ScenePasses again = env.passes();
			again.renderAhead(device, frame, main, 0);
			assertEquals(1, again.pool().size());
			try (ViewPass pass = ViewPass.open(device, frame, TestEnginePostProcessPass.SMALL)) {
				final long draws = device.drawCalls();
				again.renderView(device, frame, main, pass, 0);
				assertEquals(1, device.drawCalls() - draws);
			}
		});
		assertNull(failure, () -> "the checks failed: " + failure);
		assertTrue(checked[0], "the checks ran");
	}

	@SafeVarargs
	private static Throwable runHeadless(final Consumer<GaleContext>... checks) {
		return TestEnginePostProcessPass.runHeadless(TestEnginePostProcessPass.FRAMES, checks);
	}

	/**
	 * Run a headless gale on the null device, each check called in each frame, until the frame {@code frames} is reached.
	 *
	 * @return what failed, null when nothing did
	 */
	@SafeVarargs
	static Throwable runHeadless(final int frames, final Consumer<GaleContext>... checks) {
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
				if (context.getFrame().index() >= frames) {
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
