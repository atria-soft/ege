package org.atriasoft.ege.engines;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.atriasoft.ege.Environement;
import org.atriasoft.ege.camera.Camera;
import org.atriasoft.ege.components.ComponentPostProcess;
import org.atriasoft.ege.postprocess.OutlineEffect;
import org.atriasoft.ege.render.SceneView;
import org.atriasoft.ege.render.ScenePasses;
import org.atriasoft.ege.render.ViewPass;
import org.atriasoft.etk.Color;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.backend3d.OpenGL;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.RenderTarget;
import org.atriasoft.gale.render.nil.NullDevice;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * The post-process over several frames and several views, on a null device driven by hand (lot R4.3e, review): the targets are named
 * by slot, so they follow the number of entities shown and are never churned; an effect samples a silhouette only when it was drawn
 * in the frame of the view; one warning per view, not one per engine.
 */
class TestEnginePostProcessFrames {
	private static final PixelRect SMALL = new PixelRect(0, 0, 64, 48);
	private static final PixelRect INSET = new PixelRect(0, 0, 32, 24);

	/** The warnings of the engine while a test runs. */
	private static final class Warnings implements AutoCloseable {
		private final Logger logger = (Logger) LoggerFactory.getLogger(EnginePostProcess.class);
		private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

		Warnings() {
			this.appender.start();
			this.logger.addAppender(this.appender);
		}

		List<String> messages() {
			final List<String> list = new ArrayList<>();
			for (final ILoggingEvent event : this.appender.list) {
				if (event.getLevel() == Level.WARN) {
					list.add(event.getFormattedMessage());
				}
			}
			return list;
		}

		@Override
		public void close() {
			this.logger.detachAppender(this.appender);
		}
	}

	private static SceneView view(final String name, final PixelRect rect) {
		return TestEnginePostProcessPass.view(name, rect);
	}

	private static ComponentPostProcess shown(final Environement env) {
		final ComponentPostProcess effects = new ComponentPostProcess();
		TestEnginePostProcessPass.entity(env, effects);
		return effects;
	}

	/** The draws of the effects into a view of the frame: the number of draw calls of one {@code renderView}. */
	private static long effectDraws(final NullDevice device, final Frame frame, final ScenePasses passes, final SceneView view, final PixelRect rect) {
		final long before = device.drawCalls();
		try (ViewPass pass = ViewPass.open(device, frame, rect)) {
			passes.renderView(device, frame, view, pass, 0);
		}
		return device.drawCalls() - before;
	}

	/** An environment with entities that can show effects, and what a step needs. */
	private static final class Scene {
		final Environement env = new Environement();
		final List<ComponentPostProcess> entities = new ArrayList<>();
		final ScenePasses passes;

		Scene(final int count) {
			for (int i = 0; i < count; i++) {
				this.entities.add(TestEnginePostProcessFrames.shown(this.env));
			}
			this.passes = this.env.passes();
		}

		ComponentPostProcess first() {
			return this.entities.get(0);
		}
	}

	private interface Step {
		void run(Scene scene, NullDevice device, Frame frame, int n);
	}

	/**
	 * Play {@code frames} frames of a headless gale on the null device (the meshes need its context), the scene made in the first
	 * one; {@code step} is called in each of the next ones, numbered from 1, and the scene is released after the last.
	 */
	private static void play(final int entities, final int frames, final Consumer<NullDevice> device, final Step step) {
		final Scene[] scene = new Scene[1];
		final int[] ran = { 0 };
		final Throwable failure = TestEnginePostProcessPass.runHeadless(frames + 3, (final GaleContext context) -> {
			final NullDevice nullDevice = (NullDevice) context.getRenderDevice();
			if (scene[0] == null) {
				device.accept(nullDevice);
				scene[0] = new Scene(entities);
				return;
			}
			if (ran[0] >= frames) {
				return;
			}
			ran[0]++;
			step.run(scene[0], nullDevice, context.getFrame(), ran[0]);
			if (ran[0] == frames) {
				scene[0].env.release();
			}
		});
		assertNull(failure, () -> "the checks failed: " + failure);
		assertEquals(frames, ran[0], "every frame was played");
	}

	private static void play(final int entities, final int frames, final Step step) {
		TestEnginePostProcessFrames.play(entities, frames, device -> {
		}, step);
	}

	@Test
	void hoveringFiftyEntitiesOverFiftyFramesKeepsOneTargetAndMakesNoOther() {
		final SceneView main = TestEnginePostProcessFrames.view("main", TestEnginePostProcessFrames.SMALL);
		final long[] memo = { 0, -1 };
		TestEnginePostProcessFrames.play(50, 50, (scene, device, frame, n) -> {
			final int i = n - 1;
			// the hovered entity changes at each frame: the previous one loses its effect, the next one gets one
			if (i > 0) {
				scene.entities.get(i - 1).clearEffects();
			}
			scene.entities.get(i).addEffect(new OutlineEffect(4.0f, Color.BLACK));
			scene.passes.renderAhead(device, frame, main, 0);
			assertEquals(1, scene.passes.pool().size(), "one entity shown: one target, whichever entity it is (frame " + n + ")");
			assertNotNull(scene.passes.target(EnginePostProcess.silhouetteName(0), main));
			assertNull(scene.passes.target(EnginePostProcess.silhouetteName(1), main));
			assertEquals(1, TestEnginePostProcessFrames.effectDraws(device, frame, scene.passes, main, TestEnginePostProcessFrames.SMALL), "its outline");
			if (n == 1) {
				memo[0] = scene.passes.generation(EnginePostProcess.silhouetteName(0), main);
			} else {
				assertEquals(memo[0], scene.passes.generation(EnginePostProcess.silhouetteName(0), main), "the same target: not made again");
			}
			if (n == 6) {
				memo[1] = device.destroyedObjectCount() + device.pendingDestroyCount();
			} else if (n > 6) {
				assertEquals(memo[1], device.destroyedObjectCount() + device.pendingDestroyCount(), "nothing given back to destroyLater, frame " + n);
			}
		});
	}

	@Test
	void theTargetsFollowTheNumberOfEntitiesShownAtOnce() {
		final SceneView main = TestEnginePostProcessFrames.view("main", TestEnginePostProcessFrames.SMALL);
		final int[] shown = { 3, 3, 1, 2, 2, 0, 1 };
		TestEnginePostProcessFrames.play(3, shown.length, (scene, device, frame, n) -> {
			final int count = shown[n - 1];
			for (int i = 0; i < 3; i++) {
				scene.entities.get(i).clearEffects();
				if (i < count) {
					scene.entities.get(i).addEffect(new OutlineEffect(4.0f, Color.BLACK));
				}
			}
			scene.passes.renderAhead(device, frame, main, 0);
			assertEquals(count, scene.passes.pool().size(), "one target per entity shown, frame " + n);
			assertEquals(count, TestEnginePostProcessFrames.effectDraws(device, frame, scene.passes, main, TestEnginePostProcessFrames.SMALL));
			for (int slot = 0; slot < 3; slot++) {
				assertEquals(slot < count, scene.passes.target(EnginePostProcess.silhouetteName(slot), main) != null, "slot " + slot);
			}
		});
	}

	@Test
	void aSilhouetteThatWasNotDrawnInThisFrameIsNotSampled() {
		final SceneView main = TestEnginePostProcessFrames.view("main", TestEnginePostProcessFrames.SMALL);
		try (Warnings warnings = new Warnings()) {
			TestEnginePostProcessFrames.play(1, 4, (scene, device, frame, n) -> {
				if (n == 1) {
					scene.first().addEffect(new OutlineEffect(4.0f, Color.BLACK));
					scene.passes.renderAhead(device, frame, main, 0);
					assertEquals(1, TestEnginePostProcessFrames.effectDraws(device, frame, scene.passes, main, TestEnginePostProcessFrames.SMALL), "drawn: sampled");
				} else if (n == 2) {
					// the owner of the view forgot renderAhead in this frame: the target of the last frame is still in the pool
					assertNotNull(scene.passes.target(EnginePostProcess.silhouetteName(0), main));
					assertEquals(0, TestEnginePostProcessFrames.effectDraws(device, frame, scene.passes, main, TestEnginePostProcessFrames.SMALL),
							"last frame's silhouette is not sampled");
					assertEquals(1, warnings.messages().size(), "the call that is missing");
				} else if (n == 3) {
					// renderAhead runs but has nothing to draw into (a view of no pixel): the target is kept, not redrawn
					scene.passes.renderAhead(device, frame, TestEnginePostProcessFrames.view("main", new PixelRect(0, 0, 0, 0)), 0);
					assertNotNull(scene.passes.target(EnginePostProcess.silhouetteName(0), main));
					assertEquals(0, TestEnginePostProcessFrames.effectDraws(device, frame, scene.passes, main, TestEnginePostProcessFrames.SMALL),
							"a silhouette that was not drawn in this frame is not sampled");
				} else {
					scene.passes.renderAhead(device, frame, main, 0);
					assertEquals(1, TestEnginePostProcessFrames.effectDraws(device, frame, scene.passes, main, TestEnginePostProcessFrames.SMALL), "drawn again");
				}
			});
			assertEquals(1, warnings.messages().size(), "the view of no pixel said nothing of the call, and the warning is not repeated: " + warnings.messages());
		}
	}

	@Test
	void aTargetWhosePassWasNotRecordedIsNotSampledEither() {
		final SceneView main = TestEnginePostProcessFrames.view("main", TestEnginePostProcessFrames.SMALL);
		try (Warnings warnings = new Warnings()) {
			// the silhouette program does not load: the target is made by the pool and never cleared (undefined content under Vulkan)
			TestEnginePostProcessFrames.play(1, 3, device -> device.registerProgram(new Uri("DATA", "postprocess/silhouetteNative.vert", "ege"),
					new Uri("DATA", "postprocess/silhouetteNative.frag", "ege"), ProgramReflection.EMPTY), (scene, device, frame, n) -> {
						if (n == 1) {
							scene.first().addEffect(new OutlineEffect(4.0f, Color.BLACK));
						}
						scene.passes.renderAhead(device, frame, main, 0);
						final RenderTarget target = scene.passes.target(EnginePostProcess.silhouetteName(0), main);
						assertNotNull(target, "made by the pool");
						assertEquals(0, TestEnginePostProcessFrames.effectDraws(device, frame, scene.passes, main, TestEnginePostProcessFrames.SMALL),
								"never drawn into: not sampled");
					});
			assertEquals(0, warnings.messages().size(), "the program said it (PostProcessResources), the engine has nothing to add: " + warnings.messages());
		}
	}

	@Test
	void theSilhouetteIsDrawnAgainInEachFrameAndTheTargetsOfAnInsetAreItsOwn() {
		final SceneView main = TestEnginePostProcessFrames.view("main", TestEnginePostProcessFrames.SMALL);
		final SceneView inset = TestEnginePostProcessFrames.view("inset", TestEnginePostProcessFrames.INSET);
		TestEnginePostProcessFrames.play(1, 4, (scene, device, frame, n) -> {
			if (n == 1) {
				scene.first().addEffect(new OutlineEffect(4.0f, Color.BLACK));
			}
			final long passes0 = device.passCount();
			scene.passes.renderAhead(device, frame, inset, 0);
			// the first renderAhead also makes what the other engines need once (the dummy shadow map)
			assertEquals(n == 1 ? 2 : 1, device.passCount() - passes0, "one silhouette pass per frame");
			assertEquals(1, TestEnginePostProcessFrames.effectDraws(device, frame, scene.passes, inset, TestEnginePostProcessFrames.INSET));
			scene.passes.renderAhead(device, frame, main, 0);
			assertEquals(1, TestEnginePostProcessFrames.effectDraws(device, frame, scene.passes, main, TestEnginePostProcessFrames.SMALL));
			assertEquals(32, scene.passes.target(EnginePostProcess.silhouetteName(0), inset).width());
			assertEquals(64, scene.passes.target(EnginePostProcess.silhouetteName(0), main).width());
		});
	}

	@Test
	void theWarningIsPerViewNotPerEngine() {
		final SceneView main = TestEnginePostProcessFrames.view("main", TestEnginePostProcessFrames.SMALL);
		final SceneView inset = TestEnginePostProcessFrames.view("inset", TestEnginePostProcessFrames.INSET);
		try (Warnings warnings = new Warnings()) {
			TestEnginePostProcessFrames.play(1, 6, (scene, device, frame, n) -> {
				if (n == 1) {
					scene.first().addEffect(new OutlineEffect(4.0f, Color.BLACK));
				}
				// the main view has its renderAhead, the inset has none: with a flag for the engine, it flipped at each frame
				scene.passes.renderAhead(device, frame, main, 0);
				assertEquals(1, TestEnginePostProcessFrames.effectDraws(device, frame, scene.passes, main, TestEnginePostProcessFrames.SMALL), "main draws");
				assertEquals(0, TestEnginePostProcessFrames.effectDraws(device, frame, scene.passes, inset, TestEnginePostProcessFrames.INSET),
						"the inset has no silhouette");
			});
			final List<String> messages = warnings.messages();
			assertEquals(1, messages.size(), "once, for the view that lacks its renderAhead: " + messages);
			assertTrue(messages.get(0).contains("inset"), messages.get(0));
			assertFalse(messages.get(0).contains("main"), messages.get(0));
		}
	}

	@Test
	void aViewDrawnWithoutAnOpenPassSaysSoOncePerView() {
		final SceneView main = TestEnginePostProcessFrames.view("main", TestEnginePostProcessFrames.SMALL);
		final SceneView inset = TestEnginePostProcessFrames.view("inset", TestEnginePostProcessFrames.INSET);
		try (Warnings warnings = new Warnings()) {
			TestEnginePostProcessFrames.play(1, 3, (scene, device, frame, n) -> {
				if (n == 1) {
					scene.first().addEffect(new OutlineEffect(4.0f, Color.BLACK));
				}
				scene.passes.renderAhead(device, frame, main, 0);
				final long draws = device.drawCalls();
				scene.passes.renderView(device, frame, main, null, 0);
				scene.passes.renderView(device, frame, inset, null, 0);
				assertEquals(0, device.drawCalls() - draws, "no pass, no effect");
			});
			final List<String> messages = warnings.messages();
			assertEquals(2, messages.size(), "one per view: " + messages);
			assertTrue(messages.get(0).contains("main") && messages.get(0).contains("open pass"), messages.get(0));
			assertTrue(messages.get(1).contains("inset"), messages.get(1));
		}
		// no entity with effects, no warning
		try (Warnings warnings = new Warnings()) {
			TestEnginePostProcessFrames.play(1, 2, (scene, device, frame, n) -> scene.passes.renderView(device, frame, main, null, 0));
			assertEquals(0, warnings.messages().size());
		}
	}

	@Test
	void aLegacyViewTakesTheProjectionAndTheViewportOfTheFacade() {
		final Matrix4f previousMatrix = OpenGL.getMatrix();
		final Vector2f[] previousViewport = { null };
		TestEnginePostProcessFrames.play(1, 3, (scene, device, frame, n) -> {
			final SceneView legacy = SceneView.legacy("main", new Camera());
			if (n == 1) {
				assertNull(legacy.viewport());
				assertNull(legacy.projection());
				scene.first().addEffect(new OutlineEffect(4.0f, Color.BLACK));
				previousViewport[0] = OpenGL.getViewportSize();
				// what the callers of renderAhead do: the projection on the stack of the facade, the viewport set
				OpenGL.setMatrix(Matrix4f.createMatrixPerspective(1.2f, 1.5f, 0.5f, 400f));
			}
			try {
				final int[] sizes = { 80, 60, 40, 30, 0, 0 };
				OpenGL.setViewPort(new Vector2f(0, 0), new Vector2f(sizes[2 * n - 2], sizes[2 * n - 1]));
				final long passes0 = device.passCount();
				scene.passes.renderAhead(device, frame, legacy, 0);
				if (n < 3) {
					assertEquals(n == 1 ? 2 : 1, device.passCount() - passes0, "the silhouette is drawn (and the dummy shadow map once), frame " + n);
					final RenderTarget target = scene.passes.target(EnginePostProcess.silhouetteName(0), legacy);
					assertNotNull(target);
					assertEquals(sizes[2 * n - 2], target.width(), "the viewport of the facade");
					assertEquals(sizes[2 * n - 1], target.height());
					assertEquals(1, TestEnginePostProcessFrames.effectDraws(device, frame, scene.passes, legacy,
							new PixelRect(0, 0, sizes[2 * n - 2], sizes[2 * n - 1])));
				} else {
					// no viewport at all: no silhouette, no effect, and nothing thrown
					assertEquals(0, device.passCount() - passes0);
					assertEquals(0, TestEnginePostProcessFrames.effectDraws(device, frame, scene.passes, legacy, new PixelRect(0, 0, 40, 30)));
				}
			} finally {
				if (n == 3) {
					OpenGL.setViewPort(new Vector2f(0, 0), previousViewport[0]);
				}
			}
		});
		OpenGL.setMatrix(previousMatrix);
	}
}
