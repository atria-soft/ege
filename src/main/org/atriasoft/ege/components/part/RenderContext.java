package org.atriasoft.ege.components.part;

import org.atriasoft.ege.engines.EngineLight;
import org.atriasoft.ege.engines.EngineShadow;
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
	/** The pass of the view being drawn, null when the view opened none. */
	private ViewPass viewPass = null;

	public RenderContext(final EngineLight engineLight, final EngineShadow engineShadow) {
		this.engineLight = engineLight;
		this.engineShadow = engineShadow;
	}

	public EngineLight getEngineLight() {
		return this.engineLight;
	}

	public EngineShadow getEngineShadow() {
		return this.engineShadow;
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
}
