package org.atriasoft.ege.components.part;

import org.atriasoft.ege.engines.EngineLight;
import org.atriasoft.ege.engines.EngineShadow;
import org.atriasoft.ege.render.SceneDraw;
import org.atriasoft.ege.render.SceneView;
import org.atriasoft.ege.render.ViewPass;

/**
 * Transverse context passed to {@link org.atriasoft.ege.components.ComponentRender#render(RenderContext)}
 * by {@link org.atriasoft.ege.engines.EngineRender}.
 * <p>
 * Provides access to engine services (lighting, shadows) without requiring
 * each component to hold a direct reference to the engines, and to the pass
 * of gale's render API of the view being drawn, for the components that draw
 * through it ({@link #getViewPass()}).
 */
public class RenderContext {
	private final EngineLight engineLight;
	private final EngineShadow engineShadow;
	/** Whether the view being drawn sees the shadows ({@link #setShadows}). */
	private boolean shadows = true;
	/** The pass of the view being drawn, null when the view opened none. */
	private ViewPass viewPass = null;
	/** What the components share to draw through the render API, null when the view cannot be drawn that way. */
	private SceneDraw scene = null;
	/** The view being drawn (camera, projection), null outside the draws of a view. */
	private SceneView sceneView = null;

	public RenderContext(final EngineLight engineLight, final EngineShadow engineShadow) {
		this.engineLight = engineLight;
		this.engineShadow = engineShadow;
	}

	public EngineLight getEngineLight() {
		return this.engineLight;
	}

	/**
	 * The shadow engine of the view being drawn.
	 * @return the engine, null when there is none or the view is drawn without shadows ({@code RenderOptions.withoutShadows()})
	 */
	public EngineShadow getEngineShadow() {
		return this.shadows ? this.engineShadow : null;
	}

	/**
	 * Say whether the view being drawn sees the shadows (by {@link org.atriasoft.ege.engines.EngineRender}, from the options of the
	 * view).
	 * @param value false for a view without shadows
	 */
	public void setShadows(final boolean value) {
		this.shadows = value;
	}

	/**
	 * The pass of gale's render API of the view being drawn ({@link org.atriasoft.ege.Environement#render(long, String, ViewPass)}):
	 * a component that draws through the render API draws through it.
	 * @return the pass, null when the view opened none (the component then has nowhere to draw)
	 */
	public ViewPass getViewPass() {
		return this.viewPass;
	}

	/**
	 * Set the pass of the view being drawn (by {@link org.atriasoft.ege.engines.EngineRender} before it renders the components).
	 * @param viewPass the pass, null for none
	 */
	public void setViewPass(final ViewPass viewPass) {
		this.viewPass = viewPass;
	}

	/**
	 * What the components draw through gale's render API with ({@link org.atriasoft.ege.render.MeshDrawer}): the view being drawn.
	 * @return the scene, null when the view cannot be drawn through the render API this frame (no pass, no device, nothing
	 *         prepared: the component then draws through the facade)
	 */
	public SceneDraw getScene() {
		return this.scene != null && this.scene.canDraw() ? this.scene : null;
	}

	/**
	 * Set what the components draw through the render API with (by {@link org.atriasoft.ege.engines.EngineRender}).
	 * @param scene the scene, null for none
	 */
	public void setScene(final SceneDraw scene) {
		this.scene = scene;
	}

	/**
	 * The view being drawn: its camera and its projection (in [-1, 1]), for a component that draws through the render API
	 * without the drawers of {@link #getScene()} ({@code ComponentRenderMeshWireframe}).
	 * @return the view, null outside the draws of a view; its projection is null when there is none to draw with (a legacy
	 *         overload where the facade cannot run)
	 */
	public SceneView getSceneView() {
		return this.sceneView;
	}

	/**
	 * Set the view being drawn (by {@link org.atriasoft.ege.engines.EngineRender}).
	 * @param sceneView the view, null for none
	 */
	public void setSceneView(final SceneView sceneView) {
		this.sceneView = sceneView;
	}
}
