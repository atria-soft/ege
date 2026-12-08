package org.atriasoft.ege.components;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.atriasoft.ege.Component;
import org.atriasoft.ege.Light;
import org.atriasoft.ege.components.part.PositionningInterface;
import org.atriasoft.ege.components.part.RenderContext;
import org.atriasoft.ege.engines.EngineLight;
import org.atriasoft.ege.engines.EngineRender;
import org.atriasoft.ege.render.DrawExtras;
import org.atriasoft.ege.render.MaterialSets;
import org.atriasoft.ege.render.MeshDrawer;
import org.atriasoft.ege.render.SceneDraw;
import org.atriasoft.etk.Uri;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public abstract class ComponentRender extends Component {
	private static final Logger LOGGER = LoggerFactory.getLogger(ComponentRender.class);
	/** The classes of component already reported as not drawn (one warning for all the components of a class). */
	private static final Set<Class<?>> WARNED_NOT_DRAWN = ConcurrentHashMap.newKeySet();
	private boolean propertyDebugNormal = false;
	/** The program of the render API (native, or the legacy one drawn by the OpenGL device), null for a component that has none. */
	private Uri apiVertex;
	private Uri apiFragment;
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
	 * Say which program the render API draws this component with: a native program, or the legacy one on the OpenGL device.
	 * A component that never says it is not drawn (one warning).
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
	 * @return the drawer, null when the component is not drawn this frame: quietly when the view cannot be drawn into yet (no pass
	 *         of the render API, an empty pass, no projection, nothing prepared), with one warning for the class of the component
	 *         when its program cannot be drawn that way
	 */
	protected final MeshDrawer apiDrawer(final RenderContext context) {
		final SceneDraw scene = context.getScene();
		if (scene == null || !scene.canDraw()) {
			return null;
		}
		if (this.apiVertex == null) {
			warnNotDrawn("it has no program");
			return null;
		}
		final MeshDrawer drawer = scene.drawer(this.apiVertex, this.apiFragment);
		if (drawer.usable(scene, this.drawExtras)) {
			return drawer;
		}
		warnNotDrawn("its program cannot be drawn through the render API");
		return null;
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
	 * Report that the component is not drawn: a program the render API cannot draw is not drawn by anything else (once per class of
	 * component, however many instances and frames).
	 * @param why what keeps it from being drawn
	 */
	private void warnNotDrawn(final String why) {
		if (ComponentRender.WARNED_NOT_DRAWN.add(getClass())) {
			ComponentRender.LOGGER.warn("{}: not drawn, {} (reported once for all the components of this class)", getClass().getSimpleName(), why);
		}
	}
}
