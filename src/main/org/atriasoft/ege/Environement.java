package org.atriasoft.ege;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.atriasoft.ege.camera.Camera;
import org.atriasoft.ege.engines.EngineAI;
import org.atriasoft.ege.engines.EngineDynamicMeshs;
import org.atriasoft.ege.engines.EngineGravity;
import org.atriasoft.ege.engines.EngineLight;
import org.atriasoft.ege.engines.EngineParticle;
import org.atriasoft.ege.engines.EnginePhysics;
import org.atriasoft.ege.engines.EnginePlayer;
import org.atriasoft.ege.engines.EnginePostProcess;
import org.atriasoft.ege.engines.EngineRender;
import org.atriasoft.ege.engines.EngineShadow;
import org.atriasoft.ege.engines.EngineSkybox;
import org.atriasoft.ege.render.RenderOptions;
import org.atriasoft.ege.render.SceneView;
import org.atriasoft.ege.render.ScenePasses;
import org.atriasoft.ege.render.ViewPass;
import org.atriasoft.ege.skybox.SkyboxConfig;
import org.atriasoft.ege.celestial.CelestialSystem;
//import org.atriasoft.ege.resource.Mesh;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.ewol.event.EventEntry;
import org.atriasoft.ewol.event.EventInput;
import org.atriasoft.ewol.event.EventTime;
import org.atriasoft.gale.backend3d.OpenGL;
import org.atriasoft.gale.key.KeyKeyboard;
import org.atriasoft.gale.key.KeySpecial;
import org.atriasoft.gale.key.KeyStatus;
import org.atriasoft.gale.key.KeyType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class Environement {
	static final Logger LOGGER = LoggerFactory.getLogger(Environement.class);
	private static Map<String, CreatorEntity> creators = new HashMap<>();

	/**
	 * add a creator entity system
	 * @param type Type of the entity.
	 * @param creator Function pointer that reference the entity creating.
	 */
	public static void addCreator(final String type, final CreatorEntity creator) {
		if (creator == null) {
			LOGGER.error("Try to add an empty CREATOR ...");
			return;
		}
		LOGGER.debug("Add creator: {}", type);
		creators.put(type, creator);
		LOGGER.debug("Add creator: {} (done)", type);

	}

	public Signal<Float> signalPlayTimeChange = new Signal<>();
	private GameStatus propertyStatus = GameStatus.gameStop; // !< the display is running (not in pause)
	public float propertyRatio = 1.0f; // !< Speed ratio
	protected List<Engine> engines = new ArrayList<>(); // !< EGE sub engine interface (like physique, rendering,
	// audio, ...).
	private final List<Entity> listEntity = new ArrayList<>(); // !< List of all entity added in the Game

	List<ControlInterface> controls = new ArrayList<>();
	long lastCallTime = 0;
	// ! list of all camera in the world
	protected Map<String, Camera> listCamera = new HashMap<>();

	protected long gameTime = 0; // !< time of the game running

	long startTime = 0;
	Clock startClock = null;

	private final CelestialSystem celestialSystem = new CelestialSystem();
	private EngineShadow engineShadow;
	private EngineSkybox engineSkybox;
	/** The pass of the view being drawn by {@link #render(long, String, ViewPass)}, null outside it. */
	private ViewPass viewPass = null;
	/** The view being drawn by {@link #render(long, SceneView, ViewPass)} (or a legacy overload), null outside it. */
	private SceneView sceneView = null;
	/** The options of the view being drawn ({@link #getRenderOptions}). */
	private RenderOptions renderOptions = RenderOptions.ALL;
	/** The passes of the views, declared by the engines (see {@link #passes()}). */
	private ScenePasses passes = null;
	/** The engines the passes were declared from: a change of the list declares them again. */
	private List<Engine> declaredEngines = List.of();

	//protected List<Mesh> listMeshToDrawFirst = new ArrayList<Mesh>();
	public Environement() {
		addEngine(new EngineGravity(this));
		addEngine(new EnginePlayer(this));
		addEngine(new EngineAI(this));
		addEngine(new EngineDynamicMeshs(this));
		// Shadow engine must run before EngineRender so shadow maps are ready
		this.engineShadow = new EngineShadow(this, this.celestialSystem);
		addEngine(this.engineShadow);
		// Skybox engine renders after shadows but before scene geometry
		this.engineSkybox = new EngineSkybox(this);
		addEngine(this.engineSkybox);
		addEngine(new EngineRender(this));
		addEngine(new EnginePostProcess(this));
		addEngine(new EnginePhysics(this));
		addEngine(new EngineParticle(this));
		addEngine(new EngineLight(this));
		this.startClock = Clock.systemUTC();
	}

	/**
	 * Get the celestial system for adding/removing suns and moons.
	 * @return The celestial system instance
	 */
	public CelestialSystem getCelestialSystem() {
		return this.celestialSystem;
	}

	/**
	 * Get the shadow engine for configuring shadow parameters or
	 * passing to render components.
	 * @return The shadow engine instance
	 */
	public EngineShadow getEngineShadow() {
		return this.engineShadow;
	}

	/**
	 * Get the skybox engine.
	 * @return The skybox engine instance
	 */
	public EngineSkybox getEngineSkybox() {
		return this.engineSkybox;
	}

	/**
	 * Configure a cubemap skybox for this environment.
	 * @param config Skybox configuration (null to disable)
	 */
	public void setSkybox(final SkyboxConfig config) {
		this.engineSkybox.setConfig(config);
	}

	/**
	 * Add a camera in the camera pool.
	 * @param name Name of the camera.
	 * @param camera Pointer on the camera to add.
	 */
	public void addCamera(final String name, final Camera camera) {
		this.listCamera.put(name, camera);
	}

	public void addControlInterface(final ControlInterface ref) {
		this.controls.add(ref);
	}

	public void addEngine(final Engine ref) {
		if (ref == null) {
			LOGGER.error("try to add an empty Engine");
			return;
		}
		// check if not exist
		for (Engine it : this.engines) {
			if (it.getType().contains(ref.getType())) {
				it = ref;
				return;
			}
		}
		// add it at the end ...
		this.engines.add(ref);
	}

	/**
	 * add an entity on the list availlable.
	 * @param newEntity Entity to add.
	 */
	public void addEntity(final Entity newEntity) {
		// prevent memory allocation and un allocation ...
		if (newEntity == null) {
			return;
		}
		this.listEntity.add(newEntity);
		newEntity.dynamicEnable();
	}

	/**
	 * Remove all from the current environement
	 */
	public void clear() {
		this.listEntity.clear();
	}

	public Entity createEntity(final String type, final boolean autoAddEntity) {
		return this.createEntity(type, null, autoAddEntity);
	}

	/**
	 * Create an entity on the curent scene.
	 * @param type Type of the entity that might be created.
	 * @param description String that describe the content of the entity
	 *            properties.
	 * @param autoAddEntity this permit to add the entity if it is created == >
	 *            no more action ...
	 * @return null if an error occured OR the pointer on the entity and it is
	 *         already added on the system.
	 * @note Pointer is return in case of setting properties on it...
	 */
	public Entity createEntity(final String type, final Object value, final boolean autoAddEntity) {
		if (!creators.containsKey(type)) {
			LOGGER.error("Request creating of an type that is not known '{}'", type);
			return null;
		}
		final CreatorEntity creatorPointer = creators.get(type);
		if (creatorPointer == null) {
			LOGGER.error("null pointer creator  == > internal error... '{}'", type);
			return null;
		}
		final Entity tmpEntity = creatorPointer.create(this, value);
		if (tmpEntity == null) {
			LOGGER.error("allocation error ''{}'", type);
			return null;
		}
		if (autoAddEntity) {
			addEntity(tmpEntity);
		}
		return tmpEntity;

	}

	public void engineComponentAdd(final Component ref) {
		for (final Engine it : this.engines) {
			if (it.getType().contentEquals(ref.getType())) {
				it.componentAdd(ref);
				return;
			}
		}
	}

	public void engineComponentRemove(final Component ref) {
		for (final Engine it : this.engines) {
			if (it.getType().contentEquals(ref.getType())) {
				it.componentRemove(ref);
				return;
			}
		}
	}

	/**
	 * generate an event on all the sub entity of the game == > usefull for
	 *        explosion, or lazer fire ...
	 * @param event event that might be apply ...
	 */
	public void generateInteraction(final EntityInteraction event) {
		// inform the entity that an entity has been removed  ==> this permit to keep pointer on entitys ...
		for (final Entity element : this.listEntity) {
			event.applyEvent(element);
			/*
			Vector3f destPosition = mlistEntity[iii].getPosition();
			float dist = (sourcePosition - destPosition).length;
			if (dist == 0 || dist>decreasePower) {
				continue;
			}
			float inpact = (decreasePower-dist)/decreasePower * power;
			glistEntity[iii].setFireOn(groupIdSource, type, -inpact, sourcePosition);
			*/
		}

	}
	//	private void onCallbackPeriodicCall(ewol::event::Time event) {
	//	float curentDelta = event.getDeltaCall();
	//	EGEVERBOSE("periodic call : " + event);
	//	// small hack to change speed ...
	//	curentDelta *= *propertyRatio;
	//	// check if the processing is availlable
	//	if (propertyStatus.get() == gameStop) {
	//		return;
	//	}
	//	// update game time:
	//	int lastGameTime = mgameTime*0.000001f;
	//	mgameTime += curentDelta;
	//	if (lastGameTime != (int)(mgameTime*0.000001f)) {
	//		EGEVERBOSE("    Emit Signal");
	//		signalPlayTimeChange.emit(mgameTime*0.000001f);
	//	}
	//
	//	//EWOLDEBUG("Time: mlastCallTime=" + mlastCallTime + " deltaTime=" + deltaTime);
	//
	//	// update camera positions:
	//	for (auto it : mlistCamera) {
	//		if (it.second != null) {
	//			EGEVERBOSE("    update camera : '" + it.first + "'");
	//			it.second.periodicCall(curentDelta);
	//		}
	//	}
	//	EGEVERBOSE("    step simulation : " + curentDelta);
	//	for (auto it: mengine) {
	//		if(it == null) {
	//			continue;
	//		}
	//		EGEVERBOSE("    update: " + it.getType());
	//		it.update(echrono::Duration(double(curentDelta)));
	//	}
	//
	//	//EGE.debug("stepSimulation (start)");
	//	///step the simulation
	//	// TODO mphysicEngine.update(curentDelta);
	//	// TODO //optional but useful: debug drawing
	//	// TODO mphysicEngine.debugDrawWorld();
	//	// TODO EGEINFO("    Update particule engine");
	//	// TODO mparticuleEngine.update(curentDelta);
	//	// remove all entity that requested it ...
	//	/**
	//	{
	//		int numberEnnemyKilled=0;
	//		int victoryPoint=0;
	//		auto it(mlistEntity.begin());
	//		while (it != mlistEntity.end()) {
	//			if(*it != null) {
	//				if ((*it).needToRemove() == true) {
	//					if ((*it).getGroup() > 1) {
	//						numberEnnemyKilled++;
	//						victoryPoint++;
	//					}
	//					EGEINFO("[" + (*it).getUID() + "] entity Removing ... " + (*it).getType());
	//					rmEntity((*it));
	//					it = mlistEntity.begin();
	//				} else {
	//					++it;
	//				}
	//			} else {
	//				++it;
	//			}
	//		}
	//		if (numberEnnemyKilled != 0) {
	//			//signalKillEnemy.emit(numberEnnemyKilled);
	//		}
	//	}
	//	*/
	//	}

	/**
	 * Get a specific camera.
	 * @param name Name of the camera.
	 * @return A pointer on the camera requested.
	 */
	public Camera getCamera(final String name) {
		return this.listCamera.get(name);
	}

	/**
	 * Get List of all camera.
	 * @return All the camera registerred.
	 */
	public Map<String, Camera> getCameraList() {
		return this.listCamera;
	}

	public Engine getEngine(final String type) {
		for (final Engine it : this.engines) {
			if (it.getType().contains(type)) {
				return it;
			}
		}
		LOGGER.error("try to get an unexisting engine type: ''{}'", type);
		return null;
	}

	/**
	 * @breif get a reference on the curent list of entity games
	 * @return all entity list
	 */
	public List<Entity> getEntity() {
		return this.listEntity;
	}

	public GameStatus getPropertyStatus() {
		return this.propertyStatus;
	}

	public void onKeyboard(
			final KeySpecial special,
			final KeyKeyboard type,
			final Character value,
			final KeyStatus state) {
		final EventEntry event = new EventEntry(special, type, state, value);
		for (final ControlInterface elem : this.controls) {
			elem.onEventEntry(event);
		}
	}

	public void onPointer(
			final KeySpecial special,
			final KeyType type,
			final int pointerID,
			final Vector2f pos,
			final KeyStatus state) {
		final EventInput event = new EventInput(type, state, pointerID, pos, special);
		for (final ControlInterface elem : this.controls) {
			elem.onEventInput(event, pos);
		}
	}

	public void periodicCall() {
		if (this.lastCallTime == 0) {
			this.startTime = System.nanoTime();
			this.lastCallTime = this.startTime;
		}
		long lastUpdate = this.lastCallTime;
		this.lastCallTime = System.nanoTime();
		final Clock currentClock = Clock.systemUTC();
		// in the simulation, we need to limit the delta...
		if (this.lastCallTime - lastUpdate > 1000000000) {
			lastUpdate = this.lastCallTime - 5100000;
		}
		final EventTime event = new EventTime(currentClock, this.startClock, this.lastCallTime, this.startTime,
				Duration.ofNanos(this.lastCallTime - lastUpdate), Duration.ofNanos(this.lastCallTime - lastUpdate));
		for (final ControlInterface elem : this.controls) {
			elem.periodicCall(event);
		}
		for (final Engine engine : this.engines) {
			engine.update((this.lastCallTime - lastUpdate) / 1000000);
		}
	}

	public void removeControlInterface(final ControlInterface ref) {
		this.controls.remove(ref);
	}

	/**
	 * The pass of gale's render API of the view being drawn: the one given to {@link #render(long, String, ViewPass)} while it
	 * draws, else the pass open on this thread ({@link ViewPass#current()}), so that an engine a caller calls directly inside its
	 * own pass (dementia's insets) finds it as the ones {@code render} runs do.
	 * @return the pass, null when none is given nor open
	 */
	public ViewPass getViewPass() {
		return this.viewPass != null ? this.viewPass : ViewPass.current();
	}

	/**
	 * The view {@link #render} or {@link #renderAfter} is drawing now.
	 * @return the view given to them (a legacy overload gives one without projection), null outside them
	 */
	public SceneView getSceneView() {
		return this.sceneView;
	}

	/**
	 * The view an engine draws for {@code camera}: the one {@link #render(long, SceneView, ViewPass)} is drawing, when it is of
	 * that camera and has a projection; otherwise the view of the facade's matrix stack (the legacy overloads, and an engine a
	 * caller calls directly inside its own pass, as dementia's insets do: {@link SceneView#fromFacade}, OpenGL only, without
	 * projection where the facade cannot run).
	 * @param name the name of the view when it is the facade's
	 * @param camera the camera the engine draws for
	 * @return the view, whose projection is null when there is none to draw with
	 */
	@SuppressWarnings("deprecation")
	public SceneView viewOf(final String name, final Camera camera) {
		final SceneView view = this.sceneView;
		if (view != null && view.camera() == camera && view.projection() != null) {
			return view;
		}
		return SceneView.fromFacade(name, camera);
	}

	/**
	 * The passes as they are now, without building them or declaring them again: for what must not change the graph in the middle of
	 * a frame (the shadow maps read the pool).
	 * @return the passes, null when none was built yet
	 */
	public ScenePasses currentPasses() {
		return this.passes;
	}

	/**
	 * The passes of the views of this environment: what each engine declared ({@link Engine#declare}), built at the first use and
	 * again when the list of engines changed.
	 * @return the passes
	 */
	public ScenePasses passes() {
		if (this.passes == null || !this.declaredEngines.equals(this.engines)) {
			if (this.passes != null) {
				this.passes.release();
			}
			final ScenePasses.Builder builder = new ScenePasses.Builder();
			for (final Engine engine : this.engines) {
				engine.declare(builder);
			}
			this.passes = builder.build();
			this.declaredEngines = List.copyOf(this.engines);
		}
		return this.passes;
	}

	/**
	 * Give back what the passes of the views hold on the device (their targets, through {@code destroyLater}). The next
	 * {@link #renderAhead} makes them again.
	 */
	public void release() {
		if (this.passes != null) {
			this.passes.release();
		}
		final Engine render = getEngine(EngineRender.ENGINE_NAME);
		if (render instanceof final EngineRender engineRender) {
			engineRender.release();
		}
		if (this.engineSkybox != null) {
			this.engineSkybox.release();
		}
		if (getEngine(EnginePhysics.ENGINE_NAME) instanceof final EnginePhysics physics) {
			physics.release();
		}
		if (getEngine(EnginePostProcess.ENGINE_NAME) instanceof final EnginePostProcess postProcess) {
			postProcess.release();
		}
	}

	/**
	 * The passes that run ahead of the view for the camera {@code cameraName} (the shadow maps, the silhouettes of the
	 * post-process), before the view is drawn: they stay out of the pass the view may open on gale's render API, and the
	 * next {@link #render} of that camera does not draw them again ({@link EngineShadow#renderAhead}). Optional: {@link #render}
	 * draws the maps otherwise.
	 *
	 * @param cameraName name of the camera of the view about to be drawn
	 */
	public void renderAhead(final String cameraName) {
		final Camera camera = getCamera(cameraName);
		if (camera == null) {
			LOGGER.error("renderAhead: Can not get camera named: '{}'", cameraName);
			return;
		}
		renderAhead(SceneView.legacy(cameraName, camera));
	}

	/**
	 * The passes that run ahead of {@code view} (the shadow maps, the silhouettes of the post-process), before the view is drawn
	 * by {@link #render(long, SceneView, ViewPass)}: as {@link #renderAhead(String)}, the projection and the rectangle being the
	 * view's, not the facade's.
	 *
	 * @param view the view about to be drawn: its name (the key of its targets), camera, projection and rectangle
	 */
	public void renderAhead(final SceneView view) {
		passes().renderAhead(Objects.requireNonNull(view, "view"), 0);
	}

	/**
	 * The old name of {@link #renderAhead}.
	 *
	 * @param cameraName name of the camera of the view about to be drawn
	 */
	public void renderShadowMaps(final String cameraName) {
		renderAhead(cameraName);
	}

	public void render(final long deltaMilli, final String cameraName) {
		render(deltaMilli, cameraName, null);
	}

	/**
	 * Draw the environment through the camera {@code cameraName}, inside the pass of gale's render API of the view: the
	 * components that draw through the render API draw into it ({@link org.atriasoft.ege.components.part.RenderContext#getViewPass()}), the others through the
	 * facade; the effects of the post-process draw into it too, over the silhouettes {@link #renderAhead} drew for the view.
	 *
	 * @param deltaMilli time since the last render
	 * @param cameraName name of the camera of the view
	 * @param view the pass of the view (opened and closed by the code that draws the view), null for the pass open on this
	 *            thread ({@link ViewPass#current()}), if any: the components of the render API draw nothing without one
	 */
	public void render(final long deltaMilli, final String cameraName, final ViewPass view) {
		// get the correct camera:
		final Camera camera = getCamera(cameraName);
		if (camera == null) {
			LOGGER.error("Render: Can not get camera named: '{}'", cameraName);
			return;
		}
		renderView(deltaMilli, SceneView.legacy(cameraName, camera), view, RenderOptions.ALL);
	}

	/**
	 * Draw the environment for {@code view}, inside the pass of gale's render API of the view, as
	 * {@link #render(long, String, ViewPass)} does, with the projection of the view instead of the facade's matrix stack: the
	 * engines take the view given (its camera, its projection in [-1, 1], its rectangle), which runs where the facade cannot
	 * (Vulkan). Under a facade that runs (OpenGL, null) the camera and the projection of the view are also put into its matrix
	 * stack (the top of it: the caller pushes and pops around the view), for the legacy components and the facade's fallbacks
	 * (the GL bridge, until lots R4.4 to R4.6).
	 *
	 * @param deltaMilli time since the last render
	 * @param view the view: its name, camera, projection and rectangle
	 * @param pass the pass of the view (opened and closed by the code that draws the view), null for the pass open on this
	 *            thread ({@link ViewPass#current()}), if any: the components of the render API draw nothing without one
	 */
	public void render(final long deltaMilli, final SceneView view, final ViewPass pass) {
		renderView(deltaMilli, Objects.requireNonNull(view, "view"), pass, RenderOptions.ALL);
	}

	/**
	 * Draw the environment for {@code view} as {@link #render(long, SceneView, ViewPass)} does, for the engines and the shadows the
	 * options say (lot R4.4a): dementia's insets draw the sky and the components, without shadows, with
	 * {@code RenderOptions.engines(EngineSkybox.ENGINE_NAME, EngineRender.ENGINE_NAME).withoutShadows()}, where they called the two
	 * engines one by one with the sun switched off. Such a view has no {@link #renderAhead}: it does not enter the pair of
	 * {@code renderAhead} and {@code render} of the main view (its maps stay the main view's, which it does not read), and it draws
	 * with the dummy shadow map the main view's {@code renderAhead} made earlier in the frame. The passes {@code AFTER} are not
	 * run by this call, as for any view ({@link #renderAfter}).
	 *
	 * @param deltaMilli time since the last render
	 * @param view the view: its name, camera, projection and rectangle
	 * @param pass the pass of the view (opened and closed by the code that draws the view), null for the pass open on this thread
	 * @param options the engines that draw and whether the view sees the shadows
	 */
	public void render(final long deltaMilli, final SceneView view, final ViewPass pass, final RenderOptions options) {
		renderView(deltaMilli, Objects.requireNonNull(view, "view"), pass, Objects.requireNonNull(options, "options"));
	}

	/**
	 * The options of the view being drawn.
	 * @return the options given to {@link #render(long, SceneView, ViewPass, RenderOptions)}, {@link RenderOptions#ALL} for the
	 *         other calls and outside a draw
	 */
	public RenderOptions getRenderOptions() {
		return this.renderOptions;
	}

	private void renderView(final long deltaMilli, final SceneView view, final ViewPass given, final RenderOptions options) {
		Environement.bridgeToFacade(view);
		final ViewPass pass = given != null ? given : ViewPass.current();
		// a view drawn while another one is (an inset drawn from a component): the outer one is the view again afterwards
		final ViewPass outerPass = this.viewPass;
		final SceneView outerView = this.sceneView;
		final RenderOptions outerOptions = this.renderOptions;
		this.viewPass = pass;
		this.sceneView = view;
		this.renderOptions = options;
		try {
			passes().renderView(view, pass, deltaMilli, options);
		} finally {
			this.viewPass = outerPass;
			this.sceneView = outerView;
			this.renderOptions = outerOptions;
		}
	}

	/**
	 * The GL bridge: under a facade that runs (OpenGL, null), the camera of the view and its projection, when it has one, go to
	 * the facade's matrix stack, where the legacy components ({@code TransformRender}) and the facade's fallbacks read them.
	 * Nothing where the facade cannot run (Vulkan). Goes with the facade (lots R4.4 to R4.6).
	 */
	@SuppressWarnings("deprecation")
	private static void bridgeToFacade(final SceneView view) {
		if (!SceneView.facadeUsable()) {
			return;
		}
		if (view.projection() != null) {
			OpenGL.setMatrix(view.projection());
		}
		OpenGL.setCameraMatrix(view.camera().getConvertionMatrix());
	}

	/**
	 * Run the passes that read the finished view ({@code Phase.AFTER}). The owner of the view calls it after its own draws (what
	 * it draws after {@link #render}: {@code onDrawScene}, the combat and obstacles of dementia), as {@link #render} does not run
	 * them. Nothing today: no engine declares an AFTER pass.
	 *
	 * @param deltaMilli time since the last render
	 * @param cameraName name of the camera of the view
	 * @param view the pass of the view (its owner closes it, or an AFTER pass that needs the view resolved does), null for the
	 *            pass open on this thread ({@link ViewPass#current()})
	 */
	public void renderAfter(final long deltaMilli, final String cameraName, final ViewPass view) {
		final Camera camera = getCamera(cameraName);
		if (camera == null) {
			LOGGER.error("renderAfter: Can not get camera named: '{}'", cameraName);
			return;
		}
		renderAfterView(deltaMilli, SceneView.legacy(cameraName, camera), view);
	}

	/**
	 * Run the passes that read the finished {@code view} ({@code Phase.AFTER}), as {@link #renderAfter(long, String, ViewPass)},
	 * for the view given to {@link #render(long, SceneView, ViewPass)}.
	 *
	 * @param deltaMilli time since the last render
	 * @param view the view
	 * @param pass the pass of the view, null for the pass open on this thread ({@link ViewPass#current()})
	 */
	public void renderAfter(final long deltaMilli, final SceneView view, final ViewPass pass) {
		renderAfterView(deltaMilli, Objects.requireNonNull(view, "view"), pass);
	}

	private void renderAfterView(final long deltaMilli, final SceneView view, final ViewPass given) {
		final ViewPass pass = given != null ? given : ViewPass.current();
		// a view drawn while another one is (an inset drawn from a component): the outer one is the view again afterwards
		final ViewPass outerPass = this.viewPass;
		final SceneView outerView = this.sceneView;
		this.viewPass = pass;
		this.sceneView = view;
		try {
			passes().renderAfter(view, pass, deltaMilli);
		} finally {
			this.viewPass = outerPass;
			this.sceneView = outerView;
		}
	}

	public void rmEngine(final Engine ref) {
		this.engines.remove(ref);
	}

	//	public void addStaticMeshToDraw(Mesh mesh) {
	//		listMeshToDrawFirst.add(mesh);
	//	}
	//
	//	public List<Mesh> getStaticMeshToDraw() {
	//		return listMeshToDrawFirst;
	//	}

	public void rmEngine(final String type) {
		for (final Engine it : this.engines) {
			if (it.getType().contains(type)) {
				this.engines.remove(it);
				return;
			}
		}
	}

	/**
	 * remove an entity on the list availlable.
	 * @param removeEntity Entity to remove.
	 */
	public void rmEntity(final Entity removeEntity) {
		if (removeEntity == null) {
			return;
		}
		for (final Entity element : this.listEntity) {
			element.entityIsRemoved(removeEntity);
		}
		if (this.listEntity.remove(removeEntity)) {
			// Unregister all components from their engines
			for (final Component comp : removeEntity.component) {
				engineComponentRemove(comp);
			}
			removeEntity.onDestroy();
			removeEntity.dynamicDisable();
			removeEntity.unInit();
		}
	}

	public void setPropertyStatus(final GameStatus propertyStatus) {
		if (this.propertyStatus == propertyStatus) {
			return;
		}
		this.propertyStatus = propertyStatus;
		//		if (propertyStatus == GameStatus.gameStart) {
		//			mperiodicCallConnection = getObjectManager().periodicCall.connect(this, Environement::onCallbackPeriodicCall);
		//		} else {
		//			mperiodicCallConnection.disconnect();
		//		}
	}
}

/*
 * void Environement::getEntityNearest( Vector3f sourcePosition, float
 * distanceMax, List<Environement::ResultNearestEntity> resultList) {
 * resultList.clear(); Environement::ResultNearestEntity result; result.dist =
 * 99999999999.0f; result.entity = null; for (int iii=0; iii<mlistEntity.size()
 * ; iii++) { // chack null pointer result.entity = mlistEntity[iii]; if
 * (result.entity == null) { continue; } // check distance ... Vector3f
 * destPosition = result.entity.getPosition(); if (sourcePosition ==
 * destPosition) { continue; } result.dist = (sourcePosition -
 * destPosition).length(); //EGE.debug("Distance : " + distance + " >? " +
 * distance + " id=" + iii); if (distanceMax>result.dist) {
 * resultList.pushBack(result); } } }
 *
 * void Environement::getEntityNearestFixed( Vector3f sourcePosition, float
 * distanceMax, List<Environement::ResultNearestEntity> resultList) {
 * resultList.clear(); Environement::ResultNearestEntity result; result.dist =
 * 99999999999.0f; result.entity = null; for (int iii=0; iii<mlistEntity.size()
 * ; iii++) { // chack null pointer result.entity = mlistEntity[iii]; if
 * (result.entity == null) { continue; } if (result.entity.isFixed() == false)
 * { continue; } // check distance ... Vector3f destPosition =
 * result.entity.getPositionTheoric(); result.dist = (sourcePosition -
 * destPosition).length(); //EGE.debug("Distance : " + distance + " >? " +
 * distance + " id=" + iii); if (distanceMax <= result.dist) { continue; } //
 * try to add the entity at the best positions: int jjj; for (jjj=0;
 * jjj<resultList.size(); jjj++) { if (resultList[jjj].dist>result.dist) {
 * resultList.insert(resultList.begin()+jjj, result); break; } } // add entity
 * at the end : if (jjj >= resultList.size()) { resultList.pushBack(result); } }
 * }
 */
