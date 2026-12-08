package org.atriasoft.ege.components;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.atriasoft.ege.Component;
import org.atriasoft.ege.Light;
import org.atriasoft.ege.components.part.PositionningInterface;
import org.atriasoft.ege.components.part.RenderContext;
import org.atriasoft.ege.engines.EngineLight;
import org.atriasoft.ege.engines.EngineRender;
import org.atriasoft.ege.render.DrawExtras;
import org.atriasoft.ege.render.FacadeDepth;
import org.atriasoft.ege.render.MaterialSets;
import org.atriasoft.ege.render.MeshDrawer;
import org.atriasoft.ege.render.SceneDraw;
import org.atriasoft.ege.render.SceneView;
import org.atriasoft.etk.Uri;
import org.atriasoft.gale.backend3d.OpenGL;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public abstract class ComponentRender extends Component {
	private static final Logger LOGGER = LoggerFactory.getLogger(ComponentRender.class);
	/** The API the unusable facade was last reported for (one warning for all the components), null while it is usable. */
	private static final AtomicReference<String> WARNED_FACADE = new AtomicReference<>();
	private boolean propertyDebugNormal = false;
	/** The program of the render API (native, or the legacy one drawn by the OpenGL device), null for a component that has none. */
	private Uri apiVertex;
	private Uri apiFragment;
	private boolean warnedNoFallback;
	/** What the engine of the scene draws with, set while the component belongs to it (null before). */
	private SceneDraw attached;
	/** The sets 1 of the component ({@link #materialSets}), given back with it. */
	private final List<MaterialSets> ownedSets = new ArrayList<>();
	/** What the owner of the component writes into the Draw block of its program, null for nothing. */
	private DrawExtras drawExtras;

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
	 * Give the values the owner of the component writes into the {@code Draw} block of its program itself (lot R4.4a): the
	 * "Surface light" block of dementia's lamps. The program may then declare uniforms ege does not know, as long as the extras name
	 * them ({@link DrawExtras#names()}); it is drawn through the render API instead of being left to the facade, whose uniforms its
	 * owner keeps sending as before (the extras are not used by the facade fallback).
	 * @param extras the values, null for none
	 */
	public final void setDrawExtras(final DrawExtras extras) {
		this.drawExtras = extras;
	}

	/**
	 * What the owner writes into the Draw block, for the requests of the component.
	 * @return the extras, null for none
	 */
	protected final DrawExtras drawExtras() {
		return this.drawExtras;
	}

	/**
	 * The component joined the scene ({@link EngineRender#componentAdd}): it asks for its textures now, so that the first
	 * {@code renderAhead} prepares them and the first frame already draws through the render API.
	 * @param scene what the engine of the scene draws with, null when the component leaves it
	 */
	public final void attachScene(final SceneDraw scene) {
		this.attached = scene;
		askTextures();
	}

	/**
	 * A set 1 (textures and material block) the component owns: {@link #releaseApi} gives it back to its device.
	 * @return a new, empty set
	 */
	protected final MaterialSets materialSets() {
		final MaterialSets made = new MaterialSets();
		this.ownedSets.add(made);
		return made;
	}

	/**
	 * Give back what the component made on the device of the render API: its sets 1 and their material blocks
	 * ({@code destroyLater}). Called when the component leaves the scene ({@link EngineRender#componentRemove}) and when the
	 * engine releases its objects; a component drawn again afterwards makes them again.
	 */
	public void releaseApi() {
		for (final MaterialSets sets : this.ownedSets) {
			sets.release();
		}
	}

	/**
	 * Ask the scene for the textures of the render API this component draws with ({@link SceneDraw#mipTexture}); called when the
	 * component joins the scene and when it gets a texture component, and does nothing before it belongs to a scene.
	 * @param scene the scene
	 */
	protected void requestTextures(final SceneDraw scene) {
	}

	/** Ask again for the textures, when the component is in a scene: a texture component was added or changed. */
	protected final void askTextures() {
		if (this.attached != null) {
			requestTextures(this.attached);
		}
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
		return drawer.usable(scene, this.drawExtras) ? drawer : null;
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
	 * Run the draw of a facade fallback with the depth test on, and the facade's state back after it ({@link FacadeDepth}): the
	 * views drawn through the render API do not leave it on, and a component drawn through the facade without it shows through
	 * the walls.
	 * @param draw the draw through the facade
	 * @deprecated the facade goes with lot R4.6
	 */
	@Deprecated
	protected static void drawThroughFacade(final Runnable draw) {
		try (FacadeDepth depth = FacadeDepth.on()) {
			draw.run();
		}
	}

	/**
	 * Whether this component may draw through the facade now: it is the fallback when the render API cannot draw it this frame, and
	 * under an API the facade cannot run on (Vulkan: every entry throws) there is none. The component is then not drawn this
	 * frame, with one warning for all the components (lot R4.3h moves the callers' views to the API).
	 * @param what the component, for the warning
	 * @return false when the component must not touch the facade
	 */
	@SuppressWarnings("deprecation")
	protected static boolean facadeUsable(final String what) {
		if (SceneView.facadeUsable()) {
			WARNED_FACADE.set(null);
			return true;
		}
		if (WARNED_FACADE.getAndSet(what) == null) {
			LOGGER.warn("{}: the render API cannot draw it this frame and the facade cannot run under this render API: not drawn (reported once for"
					+ " all the components)", what);
		}
		return false;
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
