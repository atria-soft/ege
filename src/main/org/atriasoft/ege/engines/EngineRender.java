package org.atriasoft.ege.engines;

import java.util.Vector;

import org.atriasoft.ege.Component;
import org.atriasoft.ege.Engine;
import org.atriasoft.ege.Environement;
import org.atriasoft.ege.camera.Camera;
import org.atriasoft.ege.components.ComponentRender;
import org.atriasoft.ege.components.part.RenderContext;
import org.atriasoft.ege.render.SceneDraw;
import org.atriasoft.ege.render.ScenePasses;
import org.atriasoft.ege.render.SceneView;
import org.atriasoft.ege.render.Step;
import org.atriasoft.ege.render.ViewPass;

public class EngineRender extends Engine {
	public static final String ENGINE_NAME = "render";
	private static float TIME_STEP = 5.0f;
	private float accumulator = 0;
	private final Vector<ComponentRender> components = new Vector<ComponentRender>();
	private final Vector<ResultNearestElement> displayElementOrdered = new Vector<ResultNearestElement>();
	private RenderContext renderContext;
	/** What the components share to draw through the render API (drawers, set 0 of the view, textures). */
	private final SceneDraw sceneDraw = new SceneDraw();

	public EngineRender(final Environement env) {
		super(env);
	}

	@Override
	public void componentAdd(final Component ref) {
		if (ref instanceof ComponentRender == false) {
			return;
		}
		final ComponentRender component = (ComponentRender) ref;
		this.components.add(component);
		// its textures are asked for now: the next renderAhead prepares them, and the first frame draws through the render API
		component.attachScene(this.sceneDraw);
	}

	@Override
	public void componentRemove(final Component ref) {
		this.components.remove(ref);
		if (ref instanceof ComponentRender component) {
			component.attachScene(null);
			// its sets 1 and material blocks go back to the device (destroyLater), or they would stay until the device closes
			component.releaseApi();
		}
	}

	/** The components of the scene, the opaque draws of the view. */
	@Override
	public void declare(final ScenePasses.Builder builder) {
		// what the components of the render API need outside any pass: the dummy shadow map of the set 0, the levels of the textures
		builder.ahead("render.prepare", context -> this.sceneDraw.prepare(context.device(), context.frame()));
		declareLegacy(builder, Step.OPAQUE);
	}

	/**
	 * What the components draw through the render API with.
	 * @return the scene (drawers, set 0, textures)
	 */
	public SceneDraw getSceneDraw() {
		return this.sceneDraw;
	}

	/** Give the objects of the render API back to their device ({@code destroyLater}); the next frame makes them again. */
	public void release() {
		for (final ComponentRender component : this.components) {
			component.releaseApi();
		}
		this.sceneDraw.release();
	}

	@Override
	public String getType() {
		return ENGINE_NAME;
	}

	@Override
	public void render(final long deltaMili, final Camera camera) {
		// Lazily build the render context on first call (engines are stable after init)
		if (this.renderContext == null) {
			final EngineLight engineLight = (EngineLight) this.env.getEngine(EngineLight.ENGINE_NAME);
			final EngineShadow engineShadow = (EngineShadow) this.env.getEngine(EngineShadow.ENGINE_NAME);
			this.renderContext = new RenderContext(engineLight, engineShadow);
		}
		// the pass of the view being drawn, for the components that draw through gale's render API
		final ViewPass pass = this.env.getViewPass();
		this.renderContext.setViewPass(pass);
		// the view the environment draws (its projection, in [-1, 1], converted by the drawers), else the facade's (the legacy
		// overloads, an engine called directly: dementia's insets)
		final SceneView view = this.env.viewOf(ENGINE_NAME, camera);
		// a view without shadows (dementia's insets, RenderOptions.withoutShadows()): no shadow engine, so the set 0 holds the dummy maps
		// and zero casters, and the facade fallbacks of the components are not given the engine either
		this.renderContext.setShadows(this.env.getRenderOptions().shadows());
		this.sceneDraw.begin(pass, view, this.renderContext.getEngineShadow());
		this.renderContext.setScene(this.sceneDraw);
		this.renderContext.setSceneView(view);
		try {
			for (final ComponentRender it : this.components) {
				it.render(this.renderContext);
			}
		} finally {
			this.renderContext.setShadows(true);
			this.renderContext.setSceneView(null);
			this.renderContext.setScene(null);
			this.sceneDraw.end();
			this.renderContext.setViewPass(null);
		}
	}

	@Override
	public void renderDebug(final long deltaMili, final Camera camera) {

	}

	@Override
	public void update(final long deltaMili) {
		// Add the time difference in the accumulator
		this.accumulator += deltaMili * 0.0001f;
		// While there is enough accumulated time to take one or several physics steps
		while (this.accumulator >= TIME_STEP) {
			for (final ComponentRender it : this.components) {
				it.update(TIME_STEP);
			}
			// Decrease the accumulated time
			this.accumulator -= TIME_STEP;
		}
	}
}

class ResultNearestElement {
	public ComponentRender element;
	public float dist;
}
