package org.atriasoft.ege;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import org.atriasoft.ege.camera.Camera;
import org.atriasoft.ege.components.ComponentRender;
import org.atriasoft.ege.components.part.RenderContext;
import org.atriasoft.ege.engines.EnginePhysics;
import org.atriasoft.ege.engines.EnginePostProcess;
import org.atriasoft.ege.engines.EngineRender;
import org.atriasoft.ege.engines.EngineSkybox;
import org.atriasoft.ege.celestial.CelestialBody;
import org.atriasoft.ege.celestial.CelestialBodyType;
import org.atriasoft.ege.engines.EngineShadow;
import org.atriasoft.ege.render.Phase;
import org.atriasoft.ege.render.RenderOptions;
import org.atriasoft.ege.render.ViewSet0;
import org.atriasoft.etk.Color;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.ege.render.ScenePass;
import org.atriasoft.ege.render.SceneView;
import org.atriasoft.ege.render.ScenePasses;
import org.atriasoft.ege.render.ViewPass;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.backend3d.FacadeMode;
import org.atriasoft.gale.backend3d.OpenGL;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.context.WindowContext;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.render.nil.NullBackendProvider;
import org.atriasoft.gale.window.headless.HeadlessWindow;
import org.junit.jupiter.api.Test;

/**
 * The engines of an {@link Environement} wrapped as legacy steps of its {@code ScenePasses} (lot R4.3a): the order they draw in
 * is the one they had, the engine added later is declared too, and the pass of the view is the one given, else the one open.
 * The view given to {@link Environement#render(long, SceneView, ViewPass)} (lot R4.3h) reaches the engines and the components,
 * and goes to the facade only where it runs.
 */
class EnvironementPassesTest {
	private static final int FRAMES = 2;

	/** An engine of a caller of ege: it declares nothing (the default: its render, last) and notes what it was given. */
	private static final class Spy extends Engine {
		final List<String> calls;
		final List<ViewPass> views = new ArrayList<>();
		final List<Camera> cameras = new ArrayList<>();
		final List<Long> deltas = new ArrayList<>();

		Spy(final Environement env, final List<String> calls) {
			super(env);
			this.calls = calls;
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
			this.calls.add("spy");
			this.views.add(this.env.getViewPass());
			this.cameras.add(camera);
			this.deltas.add(deltaMili);
		}

		@Override
		public void renderDebug(final long deltaMili, final Camera camera) {
		}

		@Override
		public String getType() {
			return "spy";
		}
	}

	@Test
	void theEnginesKeepTheOrderTheyDrewIn() {
		final Throwable failure = EnvironementPassesTest.runHeadless(context -> {
			final Environement env = new Environement();
			final List<ScenePass> view = new ArrayList<>(env.passes().passes().stream().filter(pass -> pass.phase() == Phase.VIEW).toList());
			// the order the steps run in: by step, then by declaration
			view.sort(Comparator.comparing(ScenePass::step));
			final List<String> names = view.stream().map(ScenePass::name).toList();
			assertTrue(names.indexOf("shadow") < names.indexOf("skybox"), "shadows, then the sky " + names);
			assertTrue(names.indexOf("skybox") < names.indexOf("render"), "the sky, then the components " + names);
			assertTrue(names.indexOf("render") < names.indexOf("postprocess"), "the components, then the effects " + names);
			assertTrue(names.indexOf("postprocess") < names.indexOf("physics"), "the effects, then the debug drawing " + names);
			assertTrue(names.indexOf("physics") < names.indexOf("particle"), names.toString());
			// the maps can be drawn ahead of the view, the cube map of the sky asked for, what the components of the render API need, and the silhouettes of the effects
			assertEquals(List.of("shadow.ahead", "skybox.prepare", "render.prepare", "postprocess.silhouettes"),
					env.passes().passes().stream().filter(pass -> pass.phase() == Phase.AHEAD).map(ScenePass::name).toList());
		});
		assertNull(failure, () -> String.valueOf(failure));
	}

	/** The engines of ege that draw, each noting the call of its own {@code render} before it does what it does. */
	private static final class NotingSkybox extends EngineSkybox {
		private final List<String> calls;

		NotingSkybox(final Environement env, final List<String> calls) {
			super(env);
			this.calls = calls;
		}

		@Override
		public void render(final long deltaMili, final Camera camera) {
			this.calls.add("skybox");
			super.render(deltaMili, camera);
		}
	}

	private static final class NotingRender extends EngineRender {
		private final List<String> calls;

		NotingRender(final Environement env, final List<String> calls) {
			super(env);
			this.calls = calls;
		}

		@Override
		public void render(final long deltaMili, final Camera camera) {
			this.calls.add("render");
			super.render(deltaMili, camera);
		}
	}

	private static final class NotingPostProcess extends EnginePostProcess {
		private final List<String> calls;

		NotingPostProcess(final Environement env, final List<String> calls) {
			super(env);
			this.calls = calls;
		}

		@Override
		public void render(final long deltaMili, final Camera camera) {
			this.calls.add("postprocess");
			super.render(deltaMili, camera);
		}
	}

	private static final class NotingPhysics extends EnginePhysics {
		private final List<String> calls;

		NotingPhysics(final Environement env, final List<String> calls) {
			super(env);
			this.calls = calls;
		}

		@Override
		public void render(final long deltaMili, final Camera camera) {
			this.calls.add("physics");
			super.render(deltaMili, camera);
		}
	}

	/** Puts the engines of ege that draw back, in the order they were declared in, each noting the call of its render. */
	private static void noteTheEnginesOfEge(final Environement env, final List<String> calls) {
		for (final String type : List.of(EngineSkybox.ENGINE_NAME, EngineRender.ENGINE_NAME, EnginePostProcess.ENGINE_NAME, EnginePhysics.ENGINE_NAME)) {
			env.rmEngine(type);
		}
		env.addEngine(new NotingSkybox(env, calls));
		env.addEngine(new NotingRender(env, calls));
		env.addEngine(new NotingPostProcess(env, calls));
		env.addEngine(new NotingPhysics(env, calls));
	}

	@Test
	void anEngineAddedLaterIsDeclaredAndDrawsAfterThePassesOfEge() {
		final Throwable failure = EnvironementPassesTest.runHeadless(context -> {
			final Environement env = new Environement();
			final Camera camera = new Camera();
			env.addCamera("default", camera);
			final List<String> calls = new ArrayList<>();
			EnvironementPassesTest.noteTheEnginesOfEge(env, calls);
			final ScenePasses before = env.passes();
			assertSame(before, env.passes(), "built once while the engines stay the same");
			final Spy spy = new Spy(env, calls);
			env.addEngine(spy);
			assertNotSame(before, env.passes(), "the engines changed: declared again");
			env.render(33, "default", null);
			assertEquals(List.of("skybox", "render", "postprocess", "physics", "spy"), calls,
					"the real order of the render calls: the sky, the components, the effects, the debug drawing, then the engine added later");
			assertSame(camera, spy.cameras.get(0), "the engine gets the camera it always got");
			assertEquals(33, spy.deltas.get(0));
			env.render(20, "unknown", null);
			assertEquals(5, calls.size(), "an unknown camera draws nothing");
		});
		assertNull(failure, () -> String.valueOf(failure));
	}

	@Test
	void theStepsDecideTheOrderOfTheCallsAndTheDeclarationOrderIsKeptInsideAStep() {
		final Throwable failure = EnvironementPassesTest.runHeadless(context -> {
			final Environement env = new Environement();
			env.addCamera("default", new Camera());
			final List<String> calls = new ArrayList<>();
			// the engine of a caller first in the list, the engines of ege after it: its step (OVERLAY, by default) still comes after
			// the sky and the components, and before the effects that were declared after it
			env.addEngine(new Spy(env, calls));
			EnvironementPassesTest.noteTheEnginesOfEge(env, calls);
			env.render(1, "default", null);
			assertEquals(List.of("skybox", "render", "spy", "postprocess", "physics"), calls, "by step, then by declaration among the OVERLAY ones");
		});
		assertNull(failure, () -> String.valueOf(failure));
	}

	@Test
	void theViewPassIsTheOneGivenElseTheInnermostOneThatIsOpen() {
		final Throwable failure = EnvironementPassesTest.runHeadless(context -> {
			final Environement env = new Environement();
			env.addCamera("default", new Camera());
			final Spy spy = new Spy(env, new ArrayList<>());
			env.addEngine(spy);
			env.render(1, "default", null);
			assertNull(spy.views.get(0), "no pass open, none given: the components of the render API draw nothing");
			try (ViewPass given = ViewPass.open(context.getRenderDevice(), context.getFrame(), new PixelRect(0, 0, 64, 64))) {
				env.render(1, "default", given);
				assertSame(given, spy.views.get(1));
				env.render(1, "default");
				assertSame(given, spy.views.get(2), "dementia opens its pass and calls render without it: the open one");
				try (ViewPass other = ViewPass.open(context.getRenderDevice(), context.getFrame(), new PixelRect(0, 0, 8, 8))) {
					env.render(1, "default");
					assertSame(other, spy.views.get(3), "passes nest: the innermost one is the one open");
					env.render(1, "default", given);
					assertSame(given, spy.views.get(4), "the one given wins over the one open");
				}
				env.render(1, "default");
				assertSame(given, spy.views.get(5), "the inner pass closed: the outer one is the open one again, not none");
				assertSame(given, ViewPass.current());
			}
			env.render(1, "default");
			assertNull(spy.views.get(6), "closed: not found any more");
			assertNull(env.getViewPass(), "no pass given nor open");
		});
		assertNull(failure, () -> String.valueOf(failure));
	}

	/** A component of the render API that notes the pass its engine gives it. */
	private static final class NotingComponent extends ComponentRender {
		final List<ViewPass> views = new ArrayList<>();

		@Override
		public void render(final RenderContext context) {
			this.views.add(context.getViewPass());
		}
	}

	@Test
	void anEngineCalledDirectlyInsideAnOpenPassTakesIt() {
		final Throwable failure = EnvironementPassesTest.runHeadless(context -> {
			final Environement env = new Environement();
			final Camera camera = new Camera();
			env.addCamera("default", camera);
			final NotingComponent component = new NotingComponent();
			final Entity entity = new Entity(env);
			entity.addComponent(component);
			env.addEntity(entity);
			final EngineRender engine = (EngineRender) env.getEngine(EngineRender.ENGINE_NAME);
			engine.render(1, camera);
			assertNull(component.views.get(0), "no pass open: none");
			try (ViewPass pass = ViewPass.open(context.getRenderDevice(), context.getFrame(), new PixelRect(0, 0, 64, 64))) {
				// the way dementia's InsetRenderer calls the engines: no env.render, no pass given
				engine.render(1, camera);
				assertSame(pass, component.views.get(1), "the engine reads the pass that is open, as env.render gives it");
				assertSame(pass, env.getViewPass());
			}
			engine.render(1, camera);
			assertNull(component.views.get(2), "closed: none");
		});
		assertNull(failure, () -> String.valueOf(failure));
	}

	@Test
	void aPassLeftOpenByAnEarlierFrameIsNeverTheOpenPassOfTheNextOne() {
		final ViewPass[] leaked = { null };
		final Throwable failure = EnvironementPassesTest.runHeadlessFrames(3, (context, frame) -> {
			final Environement env = new Environement();
			env.addCamera("default", new Camera());
			final Spy spy = new Spy(env, new ArrayList<>());
			env.addEngine(spy);
			if (frame == 1) {
				leaked[0] = ViewPass.open(context.getRenderDevice(), context.getFrame(), new PixelRect(0, 0, 64, 64));
				env.render(1, "default");
				assertSame(leaked[0], spy.views.get(0), "open in its own frame");
			} else if (frame == 2) {
				assertNull(ViewPass.current(), "the pass nobody closed belongs to the frame before");
				env.render(1, "default");
				assertNull(spy.views.get(0), "no pass is open in this frame");
				assertNull(env.getViewPass());
				try (ViewPass pass = ViewPass.open(context.getRenderDevice(), context.getFrame(), new PixelRect(0, 0, 8, 8))) {
					assertSame(pass, ViewPass.current());
				}
				assertNull(ViewPass.current(), "and it does not come back when this frame's pass closes");
			}
		});
		if (leaked[0] != null) {
			leaked[0].close();
		}
		assertNull(failure, () -> String.valueOf(failure));
	}

	/** An engine that notes the view the environment draws, and the one it gives for its camera and for another one. */
	private static final class ViewSpy extends Engine {
		final Camera other = new Camera();
		final List<SceneView> drawn = new ArrayList<>();
		final List<SceneView> ofCamera = new ArrayList<>();
		final List<SceneView> ofOther = new ArrayList<>();

		ViewSpy(final Environement env) {
			super(env);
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
			this.drawn.add(this.env.getSceneView());
			this.ofCamera.add(this.env.viewOf("spy", camera));
			this.ofOther.add(this.env.viewOf("spy", this.other));
		}

		@Override
		public void renderDebug(final long deltaMili, final Camera camera) {
		}

		@Override
		public String getType() {
			return "view-spy";
		}
	}

	/** An engine that draws an inset view from inside the draw of the main one, and notes the view and the pass around it. */
	private static final class InsetEngine extends Engine {
		final SceneView inset;
		final ViewPass insetPass;
		final List<SceneView> views = new ArrayList<>();
		final List<ViewPass> passes = new ArrayList<>();
		private boolean drawing;

		InsetEngine(final Environement env, final SceneView inset, final ViewPass insetPass) {
			super(env);
			this.inset = inset;
			this.insetPass = insetPass;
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
			this.views.add(this.env.getSceneView());
			this.passes.add(this.env.getViewPass());
			if (!this.drawing) {
				this.drawing = true;
				try {
					this.env.render(deltaMili, this.inset, this.insetPass);
				} finally {
					this.drawing = false;
				}
				this.views.add(this.env.getSceneView());
				this.passes.add(this.env.getViewPass());
			}
		}

		@Override
		public void renderDebug(final long deltaMili, final Camera camera) {
		}

		@Override
		public String getType() {
			return "inset";
		}
	}

	@Test
	void aViewDrawnInsideAnotherOneGivesTheOuterViewBackWhenItEnds() {
		final Throwable failure = EnvironementPassesTest.runHeadless(context -> {
			final Environement env = new Environement();
			final Camera camera = new Camera();
			env.addCamera("default", camera);
			final PixelRect rect = new PixelRect(0, 0, 64, 64);
			final PixelRect small = new PixelRect(0, 0, 16, 16);
			final SceneView outer = new SceneView("main", camera, Matrix4f.createMatrixPerspective(1.2f, 1.0f, 0.5f, 400f), rect);
			final SceneView inner = new SceneView("inset", camera, Matrix4f.createMatrixPerspective(0.8f, 1.0f, 1.0f, 90f), small);
			try (ViewPass pass = ViewPass.open(context.getRenderDevice(), context.getFrame(), rect)) {
				final InsetEngine engine = new InsetEngine(env, inner, pass);
				env.addEngine(engine);
				env.render(1, outer, pass);
				// seen from the engine: the outer view, the inset inside its own draw, and the outer view again once the inset is drawn
				assertSame(outer, engine.views.get(0), "the outer view");
				assertSame(inner, engine.views.get(1), "the inset, inside its draw");
				assertSame(outer, engine.views.get(2), "the outer view again after the inset (it was null)");
				assertSame(pass, engine.passes.get(2), "and its pass");
				assertNull(env.getSceneView(), "none outside the outer call");
			}
		});
		assertNull(failure, () -> String.valueOf(failure));
	}

	/** A component that notes the view its engine gives it. */
	private static final class ViewNotingComponent extends ComponentRender {
		final List<SceneView> views = new ArrayList<>();

		@Override
		public void render(final RenderContext context) {
			this.views.add(context.getSceneView());
		}
	}

	@Test
	void theViewGivenReachesTheEnginesAndTheComponentsAndTheFacadeOnlyWhereItRuns() {
		final Throwable failure = EnvironementPassesTest.runHeadless(context -> {
			final Environement env = new Environement();
			final Camera camera = new Camera();
			env.addCamera("default", camera);
			final ViewSpy spy = new ViewSpy(env);
			env.addEngine(spy);
			final ViewNotingComponent component = new ViewNotingComponent();
			final Entity entity = new Entity(env);
			entity.addComponent(component);
			env.addEntity(entity);
			final PixelRect rect = new PixelRect(0, 0, 64, 64);
			final Matrix4f projection = Matrix4f.createMatrixPerspective(1.2f, 1.0f, 0.5f, 400f);
			final SceneView view = new SceneView("main", camera, projection, rect);
			try (ViewPass pass = ViewPass.open(context.getRenderDevice(), context.getFrame(), rect)) {
				// where the facade runs: the view goes to the engines, its projection and its camera to the facade too
				env.render(1, view, pass);
				assertSame(view, spy.drawn.get(0), "the view being drawn");
				assertSame(view, spy.ofCamera.get(0), "the view of the camera drawn is the one given");
				assertEquals(projection, spy.ofOther.get(0).projection(), "another camera: the facade's projection, the view's");
				assertSame(view, component.views.get(0), "the components get it through their context");
				assertEquals(projection, OpenGL.getMatrix(), "the legacy draws of the view see its projection");
				assertEquals(camera.getConvertionMatrix(), OpenGL.getCameraMatrix(), "and its camera");
				assertNull(env.getSceneView(), "none outside the call");
				// where the facade cannot run (Vulkan): the same view, the facade never called (it would throw)
				final Matrix4f other = Matrix4f.createMatrixPerspective(0.8f, 1.0f, 1.0f, 100f);
				final SceneView vulkan = new SceneView("main", camera, other, rect);
				final RenderApi before = FacadeMode.set(RenderApi.VULKAN);
				try {
					env.renderAhead(vulkan);
					env.render(1, vulkan, pass);
					env.renderAfter(1, vulkan, pass);
				} finally {
					FacadeMode.set(before);
				}
				assertSame(vulkan, spy.drawn.get(1));
				assertSame(vulkan, spy.ofCamera.get(1));
				assertNull(spy.ofOther.get(1).projection(), "another camera: no projection, the facade cannot give one");
				assertSame(vulkan, component.views.get(1));
				assertEquals(projection, OpenGL.getMatrix(), "the facade was not given the view's projection");
				// a legacy overload: the view has no projection, the engines and the components read the facade's, as before
				env.render(1, "default", pass);
				final SceneView legacy = spy.drawn.get(2);
				assertNotNull(legacy);
				assertSame(camera, legacy.camera());
				assertNull(legacy.projection());
				assertEquals(projection, spy.ofCamera.get(2).projection(), "the facade's projection");
				assertEquals(projection, component.views.get(2).projection(), "the facade's projection");
			}
		});
		assertNull(failure, () -> String.valueOf(failure));
	}

	@Test
	void aViewDrawnWithNamedEnginesRunsTheirStepsAndNoOthers() {
		final Throwable failure = EnvironementPassesTest.runHeadless(context -> {
			final Environement env = new Environement();
			final Camera camera = new Camera();
			env.addCamera("default", camera);
			final List<String> calls = new ArrayList<>();
			EnvironementPassesTest.noteTheEnginesOfEge(env, calls);
			env.addEngine(new Spy(env, calls));
			final PixelRect rect = new PixelRect(0, 0, 64, 64);
			final SceneView view = new SceneView("inset", camera, Matrix4f.createMatrixPerspective(1.2f, 1.0f, 0.5f, 400f), rect);
			try (ViewPass pass = ViewPass.open(context.getRenderDevice(), context.getFrame(), rect)) {
				env.render(1, view, pass, RenderOptions.engines(EngineSkybox.ENGINE_NAME, EngineRender.ENGINE_NAME).withoutShadows());
				assertEquals(List.of("skybox", "render"), calls, "the engines named, in the order of the steps (the sky, then the components)");
				calls.clear();
				// the order of the names does not matter: the order of the view is kept
				env.render(1, view, pass, RenderOptions.engines(EngineRender.ENGINE_NAME, EngineSkybox.ENGINE_NAME));
				assertEquals(List.of("skybox", "render"), calls);
				calls.clear();
				env.render(1, view, pass, RenderOptions.engines("spy"));
				assertEquals(List.of("spy"), calls, "an engine of a caller is named like those of ege");
				calls.clear();
				env.render(1, view, pass, RenderOptions.engines("no-such-engine"));
				assertEquals(List.of(), calls, "a name no step carries draws nothing (and is warned once)");
				calls.clear();
				// the options of the other calls: every engine
				env.render(1, view, pass);
				assertEquals(List.of("skybox", "render", "postprocess", "physics", "spy"), calls);
				assertSame(RenderOptions.ALL, env.getRenderOptions(), "the options of a view are those of its draw only");
			}
		});
		assertNull(failure, () -> String.valueOf(failure));
	}

	@Test
	void aViewWithoutRenderAheadDoesNotTakePartInThePairOfTheMainView() {
		final Throwable failure = EnvironementPassesTest.runHeadless(context -> {
			final Environement env = new Environement();
			final Camera camera = new Camera();
			env.addCamera("default", camera);
			final PixelRect rect = new PixelRect(0, 0, 64, 64);
			final Matrix4f projection = Matrix4f.createMatrixPerspective(1.2f, 1.0f, 0.5f, 400f);
			final SceneView main = new SceneView("main", camera, projection, rect);
			final SceneView inset = new SceneView("inset", camera, projection, rect);
			final SceneView other = new SceneView("other", camera, projection, rect);
			final RenderOptions options = RenderOptions.engines(EngineSkybox.ENGINE_NAME, EngineRender.ENGINE_NAME).withoutShadows();
			try (ViewPass pass = ViewPass.open(context.getRenderDevice(), context.getFrame(), rect)) {
				env.renderAhead(main);
				// the inset is drawn between the maps of the main view and its draw: it does not take the maps, nor give them back
				env.render(1, inset, pass, options);
				assertThrows(IllegalStateException.class, () -> env.renderAhead(other), "the maps are still the main view's, waiting for its draw");
				env.render(1, main, pass);
				env.renderAhead(other);
				env.render(1, other, pass);
			}
		});
		assertNull(failure, () -> String.valueOf(failure));
	}

	/** A component that notes the shadows the view it is drawn in gives it. */
	private static final class ShadowNotingComponent extends ComponentRender {
		final List<ViewSet0.Shadows> shadows = new ArrayList<>();
		final List<EngineShadow> engines = new ArrayList<>();
		final List<List<GpuTexture>> maps = new ArrayList<>();

		@Override
		public void render(final RenderContext context) {
			this.engines.add(context.getEngineShadow());
			this.shadows.add(context.getScene() == null ? null : context.getScene().shadows());
			this.maps.add(context.getScene() == null ? null : context.getScene().shadowMaps());
		}
	}

	@Test
	void aViewWithoutShadowsSeesTheDummyMapsAndNoCaster() {
		final Throwable failure = EnvironementPassesTest.runHeadless(context -> {
			final Environement env = new Environement();
			final Camera camera = new Camera();
			env.addCamera("default", camera);
			env.getCelestialSystem().addBody(new CelestialBody(CelestialBodyType.SUN, 0.0f, 0.3f, 1.0f, Color.WHITE, 1.0f, true));
			env.getCelestialSystem().update(0L);
			final ShadowNotingComponent component = new ShadowNotingComponent();
			final Entity entity = new Entity(env);
			entity.addComponent(component);
			env.addEntity(entity);
			final PixelRect rect = new PixelRect(0, 0, 64, 64);
			final Matrix4f projection = Matrix4f.createMatrixPerspective(1.2f, 1.0f, 0.5f, 400f);
			final SceneView main = new SceneView("main", camera, projection, rect);
			final SceneView inset = new SceneView("inset", camera, projection, rect);
			try (ViewPass pass = ViewPass.open(context.getRenderDevice(), context.getFrame(), rect)) {
				env.renderAhead(main);
				env.render(1, main, pass);
				final EngineShadow engine = env.getEngineShadow();
				assertEquals(1, component.shadows.get(0).casterCount(), "the main view sees the sun's shadows");
				assertSame(engine, component.engines.get(0));
				final List<GpuTexture> shadowed = component.maps.get(0);
				assertEquals(12, shadowed.size());
				assertTrue(shadowed.stream().distinct().count() > 1, "real maps among the dummies");
				env.render(1, inset, pass, RenderOptions.engines(EngineRender.ENGINE_NAME).withoutShadows());
				assertEquals(0, component.shadows.get(1).casterCount(), "zero casters: every receiver sees everything lit");
				assertEquals(ViewSet0.Shadows.none().cascadeCount(), component.shadows.get(1).cascadeCount());
				assertEquals(0, component.shadows.get(1).lightSpace().size());
				assertNull(component.engines.get(1), "the components get no shadow engine in such a view");
				final List<GpuTexture> dark = component.maps.get(1);
				assertEquals(12, dark.size(), "Vulkan wants a valid descriptor in each element: the 12 maps are there");
				assertEquals(1, dark.stream().distinct().count(), "all of them the one dummy map of the main view's renderAhead");
				assertSame(dark.get(0), shadowed.get(shadowed.size() - 1), "the dummy the main view uses for the maps it does not have");
				// the view after it sees its shadows again: the options were the inset's draw only
				env.render(1, main, pass);
				assertEquals(1, component.shadows.get(2).casterCount());
				assertSame(engine, component.engines.get(2));
			}
		});
		assertNull(failure, () -> String.valueOf(failure));
	}

	/** A component that keeps the context its engine gives it, and throws when asked to. */
	private static final class ThrowingComponent extends ComponentRender {
		RenderContext context;
		boolean fail;

		@Override
		public void render(final RenderContext context) {
			this.context = context;
			if (this.fail) {
				throw new IllegalStateException("a draw that fails in the middle of a view");
			}
		}
	}

	@Test
	void aViewThatFailsWithoutShadowsGivesTheShadowsBackToTheNextOne() {
		final Throwable failure = EnvironementPassesTest.runHeadless(context -> {
			final Environement env = new Environement();
			final Camera camera = new Camera();
			env.addCamera("default", camera);
			env.getCelestialSystem().addBody(new CelestialBody(CelestialBodyType.SUN, 0.0f, 0.3f, 1.0f, Color.WHITE, 1.0f, true));
			env.getCelestialSystem().update(0L);
			final ThrowingComponent component = new ThrowingComponent();
			final Entity entity = new Entity(env);
			entity.addComponent(component);
			env.addEntity(entity);
			final PixelRect rect = new PixelRect(0, 0, 64, 64);
			final SceneView inset = new SceneView("inset", camera, Matrix4f.createMatrixPerspective(1.2f, 1.0f, 0.5f, 400f), rect);
			try (ViewPass pass = ViewPass.open(context.getRenderDevice(), context.getFrame(), rect)) {
				component.fail = true;
				assertThrows(IllegalStateException.class, () -> env.render(1, inset, pass, RenderOptions.engines(EngineRender.ENGINE_NAME).withoutShadows()));
				assertSame(env.getEngineShadow(), component.context.getEngineShadow(),
						"the context of the engine is not left without shadows for whoever uses it next");
				assertNull(component.context.getScene(), "nor with the scene of the view that failed");
				assertSame(RenderOptions.ALL, env.getRenderOptions(), "the options of the failed draw are forgotten too");
			}
		});
		assertNull(failure, () -> String.valueOf(failure));
	}

	@Test
	void aViewWithoutShadowsLeavesTheMapsAndTheDrawnAheadOfTheMainViewAlone() {
		final Throwable failure = EnvironementPassesTest.runHeadless(context -> {
			final Environement env = new Environement();
			final Camera camera = new Camera();
			final Camera insetCamera = new Camera();
			insetCamera.setPosition(new Vector3f(60.0f, 25.0f, -40.0f));
			insetCamera.setYaw(1.2f);
			env.addCamera("default", camera);
			env.getCelestialSystem().addBody(new CelestialBody(CelestialBodyType.SUN, 0.0f, 0.3f, 1.0f, Color.WHITE, 1.0f, true));
			env.getCelestialSystem().update(0L);
			final PixelRect rect = new PixelRect(0, 0, 64, 64);
			final Matrix4f projection = Matrix4f.createMatrixPerspective(1.2f, 1.0f, 0.5f, 400f);
			final SceneView main = new SceneView("main", camera, projection, rect);
			final SceneView inset = new SceneView("inset", insetCamera, projection, rect);
			try (ViewPass pass = ViewPass.open(context.getRenderDevice(), context.getFrame(), rect)) {
				env.renderAhead(main);
				final EngineShadow engine = env.getEngineShadow();
				final Matrix4f drawnForMain = engine.getLightSpaceMatrix(0);
				assertNotNull(drawnForMain, "the maps of the main view");
				// ALL, without shadows: the engines are all named, the shadow engine too, and it must not run for the inset's camera
				assertFalse(RenderOptions.ALL.withoutShadows().wants(EngineShadow.ENGINE_NAME));
				env.render(1, inset, pass, RenderOptions.ALL.withoutShadows());
				assertSame(drawnForMain, engine.getLightSpaceMatrix(0), "the maps were not refitted for the camera of the inset");
				env.render(1, main, pass);
				assertSame(drawnForMain, engine.getLightSpaceMatrix(0), "the maps drawn ahead for the main view are still the ones it uses (not drawn again)");
				// the same with the shadows: such a view draws its own maps, as before
				env.renderAhead(main);
				final Matrix4f again = engine.getLightSpaceMatrix(0);
				env.render(1, inset, pass, RenderOptions.ALL);
				assertNotSame(again, engine.getLightSpaceMatrix(0), "a view with shadows fits the maps to its camera");
			}
		});
		assertNull(failure, () -> String.valueOf(failure));
	}

	@SafeVarargs
	private static Throwable runHeadless(final Consumer<GaleContext>... checks) {
		return EnvironementPassesTest.runHeadlessFrames(EnvironementPassesTest.FRAMES, (context, frame) -> {
			if (frame == 1) {
				for (final Consumer<GaleContext> check : checks) {
					check.accept(context);
				}
			}
		});
	}

	/** Runs {@code check} in each of the {@code frames} frames of a headless application on the null device, with the index of the frame. */
	private static Throwable runHeadlessFrames(final int frames, final BiConsumer<GaleContext, Long> check) {
		final GaleContext before = GaleContext.getContext();
		final String name = Thread.currentThread().getName();
		final Throwable[] failure = { null };
		final GaleApplication application = new GaleApplication() {
			@Override
			public void onDraw(final GaleContext context) {
				try {
					check.accept(context, context.getFrame().index());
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
