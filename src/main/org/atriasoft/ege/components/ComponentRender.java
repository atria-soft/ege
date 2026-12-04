package org.atriasoft.ege.components;

import org.atriasoft.ege.Component;
import org.atriasoft.ege.Light;
import org.atriasoft.ege.components.part.PositionningInterface;
import org.atriasoft.ege.components.part.RenderContext;
import org.atriasoft.ege.engines.EngineLight;
import org.atriasoft.ege.engines.EngineRender;
import org.atriasoft.ege.render.MeshDrawer;
import org.atriasoft.ege.render.SceneDraw;
import org.atriasoft.etk.Uri;
import org.atriasoft.gale.backend3d.OpenGL;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public abstract class ComponentRender extends Component {
	private static final Logger LOGGER = LoggerFactory.getLogger(ComponentRender.class);
	private boolean propertyDebugNormal = false;
	/** The program of the render API (native, or the legacy one drawn by the OpenGL device), null for a component that has none. */
	private Uri apiVertex;
	private Uri apiFragment;
	private boolean warnedNoFallback;

	@Override
	public String getType() {
		return EngineRender.ENGINE_NAME;
	}
	public void setPropertyDebugNormal(final boolean value) {
		this.propertyDebugNormal = value;
	}
	public boolean getPropertyDebugNormal() {
		return this.propertyDebugNormal;
	}
	public abstract void render(RenderContext context);
	public void update(final float timeStep) {}

	/**
	 * Say which program the render API draws this component with (lot R4.3c: a native program, or the legacy one on the OpenGL
	 * device). A component that never says it draws through the facade, as before.
	 * @param vertex the vertex stage
	 * @param fragment the fragment stage
	 */
	protected final void setApiProgram(final Uri vertex, final Uri fragment) {
		this.apiVertex = vertex;
		this.apiFragment = fragment;
	}

	/**
	 * The drawer of the render API for this frame.
	 * @param context the context of the view being drawn
	 * @return the drawer, null when the component draws through the facade this frame (no pass of the render API, nothing prepared,
	 *         a program that cannot be drawn that way)
	 */
	protected final MeshDrawer apiDrawer(final RenderContext context) {
		final SceneDraw scene = context.getScene();
		if (scene == null || this.apiVertex == null) {
			return null;
		}
		final MeshDrawer drawer = scene.drawer(this.apiVertex, this.apiFragment);
		return drawer.usable(scene) ? drawer : null;
	}

	/**
	 * The lights near an entity.
	 * @param context the context of the view being drawn
	 * @param position where the entity stands
	 * @return the lights, null when there is no light engine
	 */
	protected static Light[] nearestLights(final RenderContext context, final PositionningInterface position) {
		final EngineLight engine = context.getEngineLight();
		return engine == null ? null : engine.getNearest(position.getTransform().getPosition());
	}

	/**
	 * What every draw of the facade does before its mesh: the state flags are updated asynchronously, so they have to be flushed
	 * before drawing. The one place of the components that touches the facade for it (goes with lot R4.6).
	 * @deprecated the facade goes with lot R4.6
	 */
	@Deprecated
	protected static void flushFacadeFlags() {
		OpenGL.updateAllFlags();
	}

	/**
	 * Report that a component has no legacy program to fall back on (once per component).
	 * @param what the component
	 */
	protected final void warnNoFallback(final String what) {
		if (!this.warnedNoFallback) {
			this.warnedNoFallback = true;
			ComponentRender.LOGGER.warn("{}: its native program cannot be drawn through the render API and it has no legacy program: not drawn", what);
		}
	}
}
