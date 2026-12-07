package org.atriasoft.ege.lab;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import org.atriasoft.ege.Environement;
import org.atriasoft.ege.camera.Camera;
import org.atriasoft.ege.camera.ProjectionPerspective;
import org.atriasoft.ege.celestial.CelestialBody;
import org.atriasoft.ege.celestial.CelestialBodyType;
import org.atriasoft.ege.engines.EngineShadow;
import org.atriasoft.ege.render.ViewPass;
import org.atriasoft.ege.shadow.ShadowConfig;
import org.atriasoft.etk.Color;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.etk.math.Vector2i;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.ewol.Ewol;
import org.atriasoft.ewol.event.EventInput;
import org.atriasoft.ewol.widget.Widget;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.backend3d.OpenGL;
import org.atriasoft.gale.backend3d.OpenGL.Flag;
import org.atriasoft.gale.key.KeyKeyboard;
import org.atriasoft.gale.key.KeyStatus;
import org.atriasoft.gale.render.PixelRect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The 3D view of a lab, and what a {@link Lab} drives: the content it shows
 * ({@link #setContent}), the lines of its info panel ({@link #setInfo}), its
 * controls ({@link #controls()}), the files it watches ({@link #watch}),
 * the problems it reports ({@link #report}).
 * <p>
 * It draws a flat ground ruled every 1, 5 and 25 m (the axes X east in red,
 * Z south in blue) under a sky colour, lit by a sun casting cascaded shadows
 * (ege's {@link EngineShadow}), the content, an overlay of the lab over it
 * ({@link #setOverlay}: a grid, a cursor; never framed, casting no shadow), a
 * human figure of 1.80 m beside it (a toggle), then the info panel and the
 * help of the keys over the picture. The mouse goes to the lab first when it
 * asks ({@link #setPointer}: the ground point under the pointer, a press it
 * takes and its drag), else drives a {@link LabCamera}: left drag turns (around
 * the target, or the look in a flight), right or middle drag (or Shift and
 * left) pans, the wheel zooms; the arrows and Page up/down drive it too (held
 * keys: {@link #holdKey}); on foot ({@link LabCamera.Mode#WALK}: a lab offers
 * it with a control of its own, which leaves the footer of the panel as it is)
 * the arrows walk, Shift held runs, a click on the view takes the mouse (the
 * look follows it with no button, {@link #takeMouse}; Escape gives it back). A
 * press on the view takes the focus (a text field of the panel gives the keys
 * back). The content is one mesh ({@link #setContent}) or many parts
 * ({@link #setContentParts}: only those that change are sent to the graphics
 * card); {@link #framesPerSecond} tells the frames drawn. The view may be cut
 * in four ({@link #setFourViews}, Home): from above, the free camera, from the
 * front, from the left; the info box may leave the lines of the lab out
 * ({@link #showInfo}, End) to see what it hides.
 * <p>
 * Every throwable of the lab (an update, a control, a watcher) is caught and
 * shown in red at the top of the info panel until the same thing succeeds
 * again, never past the view. On the GUI thread.
 */
public final class LabView extends Widget implements LabReporter {

	private static final Logger LOGGER = LoggerFactory.getLogger(LabView.class);
	/** Horizontal field of view, radians. */
	static final float FOV_X = (float) Math.toRadians(70.0);
	private static final Color SKY = new Color(0.64f, 0.77f, 0.90f, 1.0f);
	private static final Vector2f MIN_SIZE = new Vector2f(LabPanelSize.VIEW_MIN, 240);
	/** Seconds between two looks at the watched files. */
	static final double POLL_SECONDS = 1.0;
	/** The human figure stands this far west of the content, metres. */
	static final float HUMAN_GAP = 1.0f;
	/** The group of the kit's own controls, after those of the lab. */
	public static final String VIEW_GROUP = "View";
	/** The labels of the kit's own controls that take a key. */
	static final String FRAME = "Frame the model";
	static final String HUMAN = "Human figure 1.80 m";
	static final String FLIGHT = "Free flight";
	static final String HELP = "Key help";
	static final String FOUR_VIEWS = "Four views";
	static final String INFO = "Info box";
	/** The kit's toggles laid beside the one before them in the footer: it keeps its height, Quit its place. */
	static final Set<String> BESIDE = Set.of(FOUR_VIEWS, INFO);
	/** The near and far planes of the free camera, metres (as ege's {@link ProjectionPerspective}). */
	private static final float NEAR = 0.1f;
	private static final float FAR = 100000.0f;
	/** Seconds over which the frames drawn are counted ({@link #framesPerSecond}). */
	static final double FPS_SECONDS = 1.0;
	/** What the problems are reported under. */
	static final String UPDATE = "update";
	static final String PANEL = "panel";
	static final String READING = "reading the data";
	static final String RENDERING = "3D view";
	static final String POINTER = "pointer";
	/** Pixels a press may move and still be a click (on foot, a click takes the mouse). */
	static final float CLICK_SLOP = 4.0f;

	/** Files watched and what their change runs. */
	private record Watch(LabWatcher watcher, Runnable onChange) {}

	private final Environement env = new Environement();
	/** The ege camera the environment and its shadows take; {@link #labCamera} drives it. */
	private final Camera egeCamera = new Camera();
	private final ProjectionPerspective projection = new ProjectionPerspective();
	private final LabCamera labCamera = new LabCamera();
	private final LabControls controls = new LabControls();
	private final Map<String, String> errors = new LinkedHashMap<>();
	private final List<Watch> watches = new ArrayList<>();
	private Lab lab;
	private List<LabText.Line> info = List.of();
	private LabMesh content;
	/** The parts of the content drawn: the content alone, or the parts given ({@link #setContentParts}). */
	private List<LabMesh> parts = List.of();
	private LabMesh overlay;
	private LabMesh human;
	/** Where the human figure stands, {@code null}: beside the content. */
	private Vector3f humanSpot;
	private boolean humanShown = true;
	private boolean helpShown;
	/** Whether the lines of the lab are shown in the info box (the problems always are). */
	private boolean infoShown = true;
	/** Whether the view is cut in four ({@link #setFourViews}), and its three views along the axes. */
	private boolean fourViews;
	private final LabOrtho topView = LabOrtho.top();
	private final LabOrtho frontView = LabOrtho.front();
	private final LabOrtho leftView = LabOrtho.left();
	/** Whether the three views along the axes were framed once (else the first four views frame them). */
	private boolean orthoFramed;
	/** In the four views, the view a press began in: its drag and release stay its own; {@code null}: none. */
	private LabQuad.Pane pressPane;
	private boolean frameNext = true;
	/** Held keys of the camera: ahead (Up, Down), side (Right, Left), rise (Page up, Page down). */
	private boolean up;
	private boolean down;
	private boolean left;
	private boolean right;
	private boolean pageUp;
	private boolean pageDown;
	/** What the lab does with the mouse first, {@code null}: nothing (the camera alone). */
	private LabPointer pointer;
	/** The button of the press the lab took (its drag and release are the lab's), 0: none. */
	private int pointerButton;
	/** A drag: the button held and where the pointer was. */
	private int dragButton;
	private boolean dragPans;
	private Vector2f dragFrom;
	/** Where a press of the left button began on foot (a click there takes the mouse), {@code null}: none. */
	private Vector2f clickFrom;
	/** Whether the mouse is taken ({@link #takeMouse}): the look follows it, the pointer hidden. */
	private boolean mouseTaken;
	/** The mouse just taken: its first motion, from where it was clicked to the middle of the window, is no hand's. */
	private boolean mouseJumps;
	private long lastNanos;
	private double sincePoll;
	private Runnable afterUpdate;
	private LabRenderer renderer;
	/** Whether the camera may go under the ground (the ground is then left out from below). */
	private boolean undergroundSeen;
	/** Whether the renderer could not be made (told once, never tried again). */
	private boolean rendererFailed;
	/** The frames drawn since {@link #fpsFrom} (nanoseconds), and their rate over the last count. */
	private int fpsFrames;
	private long fpsFrom;
	private float fps;
	private LabInfoPanel panel;
	private boolean detached;

	public LabView() {
		this.setFocusable(true);
		// The old Window gave its content the whole slot whatever expand/fill said; now it must ask for it.
		setStretch(true);
		setMaxClickCount(2);
		this.env.addCamera("default", this.egeCamera);
		this.projection.setAngleViewRad(FOV_X);
		final ShadowConfig config = this.env.getEngineShadow().getConfig();
		config.setCascadeCount(3);
		config.setShadowMapResolution(2048);
		config.setShadowDistance(160.0f);
		config.setPcfKernelSize(3);
		final Vector3f toSun = LabRenderer.TO_SUN;
		// CelestialBody: x = cos(angle), y = sin(angle) cos(inclination), z = sin(angle) sin(inclination).
		final CelestialBody sun = new CelestialBody(CelestialBodyType.SUN, 0.0f, (float) Math.atan2(toSun.z(), toSun.y()),
				(float) Math.acos(toSun.x()), Color.WHITE, 1.0f, true);
		this.env.getCelestialSystem().addBody(sun);
		this.env.getCelestialSystem().update(0L);
		this.controls.setReporter(this);
		reserveKitKeys(this.controls);
		this.human = humanBeside(null);
		requestRedraw();
	}

	/** The keys of the kit's own controls, kept before a lab declares its controls. */
	static void reserveKitKeys(final LabControls controls) {
		controls.reserve(LabKey.of('f'), FRAME);
		controls.reserve(LabKey.of(KeyKeyboard.F1), HELP);
		controls.reserve(LabKey.of(KeyKeyboard.F2), HUMAN);
		controls.reserve(LabKey.of(KeyKeyboard.F3), FLIGHT);
		// Home and End: no lab uses them (F4 is eFlora's).
		controls.reserve(LabKey.of(KeyKeyboard.START), FOUR_VIEWS);
		controls.reserve(LabKey.of(KeyKeyboard.END), INFO);
	}

	// ---- What a lab drives -----------------------------------------------------------------------------

	/** The controls of the lab: declare them in {@link Lab#start}; the panel, the keys and the help follow. */
	public LabControls controls() {
		return this.controls;
	}

	/** Show {@code mesh} from the next frame on (the one before is given back); framed when asked so. */
	public void setContent(final LabMesh mesh) {
		this.content = mesh;
		this.parts = mesh != null ? List.of(mesh) : List.of();
		this.human = humanBeside(mesh != null ? mesh.bounds() : null);
		if (this.frameNext && mesh != null && !mesh.isEmpty()) {
			this.frameNext = false;
			frame();
		}
	}

	/**
	 * Show a content made of {@code meshes} from the next frame on, in place of a single one: a large scene in parts
	 * (a forest in cells, each at its level of detail). A part given again (the same object) keeps what the renderer
	 * sent of it to the graphics card: only the parts that change are sent. Framed when asked so, as
	 * {@link #setContent}; {@link #content()} is then {@code null}.
	 */
	public void setContentParts(final List<LabMesh> meshes) {
		this.content = null;
		this.parts = List.copyOf(meshes);
		// The box of the parts only when it is needed: a scene of millions of triangles.
		this.human = humanBeside(this.humanSpot != null ? null : partsBounds());
		if (this.frameNext && !this.parts.isEmpty()) {
			this.frameNext = false;
			frame();
		}
	}

	/** The parts of the content shown (the content alone, or the parts given). */
	public List<LabMesh> contentParts() {
		return this.parts;
	}

	/** The box of every part of the content, {@code null} when they hold nothing. */
	private float[] partsBounds() {
		float[] box = null;
		for (final LabMesh part : this.parts) {
			final float[] its = part.bounds();
			if (its == null) {
				continue;
			}
			if (box == null) {
				box = its.clone();
				continue;
			}
			for (int axis = 0; axis < 3; axis++) {
				box[axis] = Math.min(box[axis], its[axis]);
				box[axis + 3] = Math.max(box[axis + 3], its[axis + 3]);
			}
		}
		return box;
	}

	/**
	 * Show {@code mesh} over the content from the next frame on, {@code null}: none. The overlay is the lab's tools
	 * drawn in the scene (a grid, a cursor, a selection): it is never framed and casts no shadow; its lines on top are
	 * seen through everything.
	 */
	public void setOverlay(final LabMesh mesh) {
		this.overlay = mesh;
	}

	/** The overlay shown, {@code null} for none. */
	public LabMesh overlay() {
		return this.overlay;
	}

	/**
	 * Give the mouse over the view to {@code next} first ({@code null}: to the camera alone): the pointer moving, a
	 * press it may take with the drag and the release after it.
	 */
	public void setPointer(final LabPointer next) {
		this.pointer = next;
		this.pointerButton = 0;
		this.pressPane = null;
	}

	/** The content shown, {@code null} before the first one. */
	public LabMesh content() {
		return this.content;
	}

	/** Frame the next content given (a new subject, another size of picture). */
	public void frameNextContent() {
		this.frameNext = true;
	}

	/**
	 * Put the camera where it sees the whole content, from where it looks
	 * now, in the part of the picture right of the info panel.
	 */
	public void frame() {
		frame(partsBounds());
	}

	/**
	 * Frame the model asked (F): a walker first stops walking, to see it from where an orbit frames it (from as high
	 * as an orbit starts, not from the ground where he looked level).
	 */
	private void frameAsked() {
		if (this.labCamera.mode() == LabCamera.Mode.WALK) {
			this.labCamera.setMode(LabCamera.Mode.ORBIT);
			this.labCamera.setDirection(this.labCamera.azimuth(), LabCamera.START_ELEVATION);
		}
		frame();
	}

	/**
	 * Put the camera where it sees {@code box} ({@code {minX, minY, minZ, maxX, maxY, maxZ}}, metres; {@code null}:
	 * a small box at the origin), from where it looks now, in the part of the picture right of the info panel: a
	 * part of the content, or what the lab draws in its overlay (the grid of an editor). The three views along the
	 * axes ({@link #setFourViews}) frame it too, each in its quarter.
	 */
	public void frame(final float[] given) {
		final float[] box = boxOrDefault(given);
		frameOrtho(box);
		frameFree(box);
	}

	/** Frame {@code box} with the free camera, in the four views in its quarter, else right of the info box. */
	private void frameFree(final float[] box) {
		final Vector2f size = getSize();
		if (!(size.x() > 0.0f) || !(size.y() > 0.0f)) {
			this.labCamera.frame(box, FOV_X, 1.0f, 0.0f);
			return;
		}
		if (this.fourViews) {
			// The free view is a quarter, out of the info box (over the view from above).
			this.labCamera.frame(box, FOV_X, quarter(LabQuad.Pane.FREE).aspect(), 0.0f);
			return;
		}
		// The problems and the mouse taken stay in the box when the lines of the lab are hidden.
		final float covered = infoLines().isEmpty() ? 0.0f : LabInfoPanel.width(size) + 2.0f * LabInfoPanel.MARGIN;
		this.labCamera.frame(box, FOV_X, aspect(), Math.min(0.6f, covered / size.x()));
	}

	/** Frame {@code box} in the three views along the axes, each in its quarter. */
	private void frameOrtho(final float[] box) {
		final Vector2f size = getSize();
		for (final LabQuad.Pane pane : LabQuad.Pane.values()) {
			final LabOrtho ortho = ortho(pane);
			if (ortho == null) {
				continue;
			}
			final LabQuad.Rect rect = quarter(pane);
			// Before the first layout: as a quarter of the smallest view.
			ortho.frame(box, rect.width() > 0 ? rect.width() : MIN_SIZE.x() * 0.5f,
					rect.height() > 0 ? rect.height() : MIN_SIZE.y() * 0.5f);
		}
		this.orthoFramed = size.x() > 0.0f && size.y() > 0.0f;
	}

	/**
	 * Cut the view in four ({@code true}) or show the free camera alone: top left the view from above (X to the
	 * right, the front, +Z, down the picture), top right the free camera, bottom left the view from the front (from
	 * +Z), bottom right the view from the left (from +X). The three views along the axes have no perspective and
	 * no shadows; in each of them the wheel zooms around the point under the pointer and a drag of any button pans.
	 * The kit's toggle Four views (Home) shows the same state.
	 */
	public void setFourViews(final boolean shown) {
		if (shown == this.fourViews) {
			return;
		}
		this.fourViews = shown;
		// A drag of one layout does not go on in the other: neither the camera's nor the lab's (a press the lab took
		// ends here; its drag and release, in other pixels, go to the camera).
		this.dragFrom = null;
		this.dragButton = 0;
		this.clickFrom = null;
		this.pressPane = null;
		this.pointerButton = 0;
		final float[] box = boxOrDefault(partsBounds());
		if (shown && !this.orthoFramed) {
			frameOrtho(box);
		}
		// The free camera, from where it looks, to the shape of its picture now (a quarter, or the view right of
		// the info box); a walker stays where he walks.
		if (this.labCamera.mode() != LabCamera.Mode.WALK) {
			frameFree(box);
		}
	}

	/** Whether the view is cut in four ({@link #setFourViews}). */
	public boolean fourViews() {
		return this.fourViews;
	}

	/**
	 * Show the lines of the lab in the info box, or hide them (the kit's toggle Info box, End): what the views hide
	 * comes in sight. The problems and the warning of the mouse taken are always shown.
	 */
	public void showInfo(final boolean shown) {
		this.infoShown = shown;
	}

	/** Whether the lines of the lab are shown in the info box. */
	public boolean infoShown() {
		return this.infoShown;
	}

	private static float[] boxOrDefault(final float[] box) {
		return box != null ? box : new float[] { -2.0f, 0.0f, -2.0f, 2.0f, 2.0f, 2.0f };
	}

	/** Where {@code pane} lies in the view now (pixels from its bottom left corner). */
	private LabQuad.Rect quarter(final LabQuad.Pane pane) {
		final Vector2f size = getSize();
		return LabQuad.rect(pane, (int) size.x(), (int) size.y());
	}

	/** The camera along an axis of {@code pane}, {@code null} for the free one. */
	private LabOrtho ortho(final LabQuad.Pane pane) {
		return switch (pane) {
			case TOP -> this.topView;
			case FRONT -> this.frontView;
			case LEFT -> this.leftView;
			case FREE -> null;
		};
	}

	/**
	 * Where the human figure stands, {@code null}: west of the content, half
	 * way along it (the default).
	 */
	public void placeHuman(final Vector3f spot) {
		this.humanSpot = spot;
		this.human = humanBeside(spot != null ? null : partsBounds());
	}

	/** Show the human figure or hide it (the kit's toggle, F2, shows the same state). */
	public void showHuman(final boolean shown) {
		this.humanShown = shown;
	}

	/**
	 * See under the ground (off by default, so the other labs are unchanged): the orbit may go below the ground
	 * plane, and the ground is left out while the eye is under it, so the roots and the underside show.
	 */
	public void setUnderground(final boolean allowed) {
		this.labCamera.setUnderground(allowed);
		this.undergroundSeen = allowed;
	}

	/** Whether the lab may look from under the ground. */
	public boolean underground() {
		return this.undergroundSeen;
	}

	/** Whether the human figure is shown. */
	public boolean humanShown() {
		return this.humanShown;
	}

	/** The lines of the info panel (the problems reported come first). */
	public void setInfo(final List<LabText.Line> lines) {
		this.info = lines != null ? List.copyOf(lines) : List.of();
	}

	/** Where the eye is (a level of detail by distance). */
	public Vector3f eye() {
		return this.labCamera.eye();
	}

	/** The camera: to frame a part of the content, to change its mode. */
	public LabCamera camera() {
		return this.labCamera;
	}

	/**
	 * Watch {@code files} (asked at every poll): once one of them changed and
	 * stayed the same for a poll of a second, {@code onChange} runs (read
	 * them again). A throwable of {@code onChange} is reported until a reading
	 * succeeds.
	 *
	 * @return the watcher: {@link LabWatcher#markRead()} after reading them on demand (F5)
	 */
	public LabWatcher watch(final Supplier<List<Path>> files, final Runnable onChange) {
		final LabWatcher watcher = new LabWatcher(files);
		this.watches.add(new Watch(watcher, onChange));
		return watcher;
	}

	/**
	 * Show {@code error} in red in the info panel, as what went wrong in
	 * {@code what}, until {@link #clear}; logged once while it stays the same.
	 */
	@Override
	public void report(final String what, final Throwable error) {
		final String message = what + ": " + describe(error);
		if (!message.equals(this.errors.put(what, message))) {
			LOGGER.error("Lab: {} failed: {}", what, error.toString(), error);
		}
	}

	/** Show {@code message} in red in the info panel under {@code what}, until {@link #clear}. */
	@Override
	public void report(final String what, final String message) {
		final String line = what + ": " + message;
		if (!line.equals(this.errors.put(what, line))) {
			LOGGER.warn("Lab: {}", line);
		}
	}

	/** Forget the problem reported under {@code what}. */
	@Override
	public void clear(final String what) {
		this.errors.remove(what);
	}

	/** The problems shown now, each {@code what: message}. */
	public List<String> problems() {
		return List.copyOf(this.errors.values());
	}

	/** {@code IllegalStateException: no species} or the class and message of the cause that says most. */
	static String describe(final Throwable error) {
		Throwable shown = error;
		while (shown.getMessage() == null && shown.getCause() != null && shown.getCause() != shown) {
			shown = shown.getCause();
		}
		final String name = shown.getClass().getSimpleName();
		return shown.getMessage() != null ? name + ": " + shown.getMessage() : name;
	}

	// ---- Wiring with the window ------------------------------------------------------------------------

	/** Drive {@code next} from now on (started by the window). */
	void attach(final Lab next) {
		this.lab = next;
	}

	/** Run after each update of the lab (the panel takes the state of the controls). */
	void setAfterUpdate(final Runnable run) {
		this.afterUpdate = run;
	}

	/** Declare the controls of the view itself, after those of the lab: they close the panel. */
	void addViewControls() {
		this.controls.declareAsKit(() -> {
			this.controls.group(VIEW_GROUP);
			this.controls.action(FRAME, LabKey.of('f'), this::frameAsked);
			this.controls.toggle(HUMAN, LabKey.of(KeyKeyboard.F2), this::humanShown, this::showHuman);
			this.controls.toggle(FLIGHT, LabKey.of(KeyKeyboard.F3), () -> this.labCamera.mode() == LabCamera.Mode.FLY,
					value -> this.labCamera.setMode(value ? LabCamera.Mode.FLY : LabCamera.Mode.ORBIT));
			// Beside the toggle before each (BESIDE): the footer keeps its rows.
			this.controls.toggle(FOUR_VIEWS, LabKey.of(KeyKeyboard.START), this::fourViews, this::setFourViews);
			this.controls.toggle(HELP, LabKey.of(KeyKeyboard.F1), () -> this.helpShown,
					value -> this.helpShown = value);
			this.controls.toggle(INFO, LabKey.of(KeyKeyboard.END), this::infoShown, this::showInfo);
			this.controls.action("Quit", null, () -> Ewol.getContext().exit(0));
		});
	}

	/** Whether {@code type} is a key of the camera: the arrows and Page up/down. */
	static boolean isCameraKey(final KeyKeyboard type) {
		return switch (type) {
			case UP, DOWN, LEFT, RIGHT, PAGE_UP, PAGE_DOWN -> true;
			default -> false;
		};
	}

	/**
	 * A camera key going down or up: the arrows and Page up/down, held.
	 *
	 * @return whether it is one of them
	 */
	boolean holdKey(final KeyKeyboard type, final boolean isDown) {
		switch (type) {
			case UP -> this.up = isDown;
			case DOWN -> this.down = isDown;
			case LEFT -> this.left = isDown;
			case RIGHT -> this.right = isDown;
			case PAGE_UP -> this.pageUp = isDown;
			case PAGE_DOWN -> this.pageDown = isDown;
			default -> {
				return false;
			}
		}
		return true;
	}

	/** Whether Shift is held: a walker runs. */
	void setRunning(final boolean run) {
		this.labCamera.setRunning(run);
	}

	/** Whether the mouse is taken: the look follows it with no button held, the pointer hidden. */
	public boolean mouseTaken() {
		return this.mouseTaken;
	}

	/**
	 * Take the mouse (on foot only: a click on the view) or give it back (Escape, the end of the walk, the
	 * view closed). Taken, every motion turns the look ({@link LabCamera#mouseLook}) and every button goes to
	 * the view, so the panel waits until it is given back; never taken by itself (the smoke tests click).
	 */
	void takeMouse(final boolean take) {
		if (take == this.mouseTaken || take && this.labCamera.mode() != LabCamera.Mode.WALK) {
			return;
		}
		this.mouseTaken = take;
		this.mouseJumps = take;
		this.dragFrom = null;
		this.dragButton = 0;
		this.clickFrom = null;
		this.pressPane = null;
		// ewol sends every event of the pointer to the view and asks gale to hide the pointer and hand its motions.
		if (take) {
			grabCursor();
		} else {
			unGrabCursor();
		}
	}

	/** ewol gives the pointer back when the view loses the focus: the look no longer follows the mouse. */
	@Override
	protected void onLostFocus() {
		takeMouse(false);
	}

	/** The frames the view drew per second, counted over about a second (0 before the first count). */
	public float framesPerSecond() {
		return this.fps;
	}

	/** One more frame drawn at {@code nanos}: the rate counted again once {@link #FPS_SECONDS} passed. */
	private void countFrame(final long nanos) {
		if (this.fpsFrom == 0L) {
			this.fpsFrom = nanos;
			return;
		}
		this.fpsFrames++;
		final double seconds = (nanos - this.fpsFrom) * 1.0e-9;
		if (seconds >= FPS_SECONDS) {
			this.fps = (float) (this.fpsFrames / seconds);
			this.fpsFrames = 0;
			this.fpsFrom = nanos;
		}
	}

	/** The human figure where it was placed, else west of {@code box}, half way along it (or beside the origin). */
	private LabMesh humanBeside(final float[] box) {
		final LabMesh figure = new LabMesh();
		if (this.humanSpot != null) {
			LabShapes.human(figure, this.humanSpot.x(), this.humanSpot.y(), this.humanSpot.z());
		} else if (box == null) {
			LabShapes.human(figure, -1.5f, 0.0f, 0.0f);
		} else {
			LabShapes.human(figure, box[0] - HUMAN_GAP, 0.0f, (box[2] + box[5]) * 0.5f);
		}
		return figure;
	}

	private float aspect() {
		final Vector2f size = getSize();
		return size.y() > 0.0f ? size.x() / size.y() : 1.0f;
	}

	private float fovY() {
		return fovY(aspect());
	}

	/** The vertical field of view of a picture of {@code aspect} (width over height), radians. */
	private static float fovY(final float aspect) {
		return (float) (2.0 * Math.atan(Math.tan(FOV_X * 0.5) / aspect));
	}

	/** The lines over the picture: the problems first (never cut off by a long panel), then those of the lab. */
	private List<LabText.Line> infoLines() {
		final List<LabText.Line> lab = this.infoShown ? this.info : List.of();
		if (this.errors.isEmpty() && !this.mouseTaken) {
			return lab;
		}
		final List<LabText.Line> lines = new ArrayList<>();
		if (!this.errors.isEmpty()) {
			lines.add(LabText.Line.bad("Problems"));
			for (final String error : this.errors.values()) {
				lines.add(LabText.Line.bad(error));
			}
			lines.add(LabText.Line.gap());
		}
		if (this.mouseTaken) {
			lines.add(LabText.Line.warn("Mouse taken: Escape gives it back"));
			lines.add(LabText.Line.gap());
		}
		lines.addAll(lab);
		return lines;
	}

	private List<LabText.Line> helpLines() {
		if (!this.helpShown) {
			return List.of();
		}
		final List<LabText.Line> lines = new ArrayList<>();
		lines.add(LabText.Line.title("Keys and mouse"));
		for (final String line : this.controls.help()) {
			lines.add(line.startsWith(" ") ? LabText.Line.normal(line) : LabText.Line.warn(line));
		}
		lines.add(LabText.Line.warn("Camera"));
		lines.add(LabText.Line.normal("  Left drag: turn around (the look in a flight)"));
		lines.add(LabText.Line.normal("  Right or middle drag, Shift + left drag: pan"));
		lines.add(LabText.Line.normal("  Wheel: closer, farther (ahead in a flight)"));
		lines.add(LabText.Line.normal("  Arrows: turn and tilt (fly in a flight)"));
		lines.add(LabText.Line.normal("  Page up / down: zoom (rise and sink in a flight)"));
		lines.add(LabText.Line.normal("  Walking: arrows walk and step aside, Shift runs"));
		lines.add(LabText.Line.normal("  Walking, a click: the look follows the mouse"));
		lines.add(LabText.Line.normal("    (Escape gives the mouse back)"));
		if (this.fourViews) {
			lines.add(LabText.Line.warn("Four views"));
			lines.add(LabText.Line.normal("  Top, Front, Left: the wheel zooms at the pointer,"));
			lines.add(LabText.Line.normal("    a drag of any button pans"));
			lines.add(LabText.Line.normal("  Free: the camera, as above"));
		}
		return lines;
	}

	// ---- Widget ------------------------------------------------------------------------------------------

	@Override
	protected void measure() {
		super.measure();
		this.minSize = MIN_SIZE;
	}

	@Override
	protected void onLayout() {
		super.onLayout();
		this.projection.updateMatrix(getSize());
	}

	/** Each frame: the camera keys, the update of the lab, the watched files, the panels; asks the next frame. */
	@Override
	protected void onRegenerateDisplay() {
		consumeRedraw();
		if (!this.detached) {
			final long now = System.nanoTime();
			final float seconds = this.lastNanos == 0L ? 0.0f : (float) Math.min(0.25, (now - this.lastNanos) * 1.0e-9);
			this.lastNanos = now;
			this.env.periodicCall();
			if (this.mouseTaken && this.labCamera.mode() != LabCamera.Mode.WALK) {
				// The walk ended (F11, F, a flight, the lab): the mouse is given back.
				takeMouse(false);
			}
			this.labCamera.drive((this.up ? 1 : 0) - (this.down ? 1 : 0), (this.right ? 1 : 0) - (this.left ? 1 : 0),
					(this.pageUp ? 1 : 0) - (this.pageDown ? 1 : 0), seconds);
			final Lab driven = this.lab;
			if (driven != null) {
				try {
					driven.update(this, seconds);
					clear(UPDATE);
				} catch (final Throwable e) {
					report(UPDATE, e);
				}
			}
			poll(seconds);
			if (this.afterUpdate != null) {
				try {
					this.afterUpdate.run();
					clear(PANEL);
				} catch (final Throwable e) {
					report(PANEL, e);
				}
			}
			if (this.panel == null) {
				this.panel = new LabInfoPanel();
			}
			this.panel.build(getSize(), infoLines(), helpLines(), this.fourViews);
		}
		// The next frame (the picture moves: a growing model, a held key, a build that comes).
		requestRedraw();
	}

	/** Once a second, the watched files. */
	private void poll(final float seconds) {
		this.sincePoll += seconds;
		if (this.sincePoll < POLL_SECONDS) {
			return;
		}
		this.sincePoll = 0.0;
		for (final Watch watch : this.watches) {
			try {
				if (watch.watcher().poll()) {
					watch.onChange().run();
					clear(READING);
				}
			} catch (final Throwable e) {
				report(READING, e);
			}
		}
	}

	@Override
	protected void onDraw() {
		if (this.detached) {
			return;
		}
		final Matrix4f widgetCamera = OpenGL.getCameraMatrix();
		if (this.renderer == null && !this.rendererFailed) {
			try {
				this.renderer = new LabRenderer(this.env.getEngineShadow());
			} catch (final Throwable e) {
				// Never tried again: the panels still work.
				this.rendererFailed = true;
				report(RENDERING, e);
			}
		}
		if (this.renderer != null) {
			this.renderer.setGroundHiddenBelow(this.undergroundSeen);
			this.renderer.show(this.parts, this.overlay, this.humanShown ? this.human : null);
		}
		countFrame(System.nanoTime());
		final Vector2f origin = getOrigin();
		final Vector2f size = getSize();
		final Matrix4f viewMatrix = this.labCamera.view();
		final Vector3f eyePosition = this.labCamera.eye();
		this.egeCamera.setViewMatrix(viewMatrix);
		this.egeCamera.setPosition(eyePosition);
		final EngineShadow shadow = this.env.getEngineShadow();
		// The shadow maps follow the free camera: its quarter in the four views.
		final float freeAspect = this.fourViews ? quarter(LabQuad.Pane.FREE).aspect() : aspect();
		shadow.setCameraAspectRatio(freeAspect);
		shadow.setCameraFovY(fovY(freeAspect));
		OpenGL.push();
		OpenGL.setMatrix(this.projection.getMatrix());
		OpenGL.setViewPort(origin, size);
		try {
			if (this.renderer != null) {
				// What needs the encoder outside any pass, then the depth passes of the shadows (the content casts through
				// LabRenderer): both before the first pass of a view opens, as the scene's.
				this.renderer.prepare(Gale.getContext().getRenderDevice(), Gale.getContext().getFrame());
				this.env.renderShadowMaps("default");
			}
		} catch (final Throwable e) {
			report(RENDERING, e);
		}
		final PixelRect whole = new PixelRect((int) origin.x(), (int) origin.y(), (int) size.x(), (int) size.y());
		// The sky over this view alone (glClear ignores the viewport): the facade clears, the passes of the views load it.
		aim(whole, true);
		ViewPass.clearFacadeView(SKY);
		try {
			if (this.renderer != null) {
				if (this.fourViews) {
					drawFourViews(whole, viewMatrix, eyePosition, freeAspect);
				} else {
					aim(whole, false);
					try (ViewPass pass = ViewPass.open(whole, SKY)) {
						// The ege entities (none) and the engines that run in the pass of the view.
						this.env.render(20, "default", pass);
						this.renderer.draw(pass, this.projection.getMatrix(), viewMatrix, eyePosition);
					}
				}
			}
			clear(RENDERING);
		} catch (final Throwable e) {
			report(RENDERING, e);
		}
		if (this.fourViews) {
			// The panel (the info, the names of the views) is drawn over the whole view.
			OpenGL.disable(Flag.flag_scissorTest);
			OpenGL.setViewPort(new Vector2i(whole.x(), whole.y()), new Vector2i(whole.width(), whole.height()));
		}
		OpenGL.disable(Flag.flag_depthTest);
		OpenGL.updateAllFlags();
		OpenGL.clear(OpenGL.ClearFlag.clearFlag_depthBuffer);
		OpenGL.pop();
		OpenGL.setCameraMatrix(widgetCamera);
		if (this.panel != null) {
			this.panel.draw();
		}
		OpenGL.enable(Flag.flag_blend);
		OpenGL.updateAllFlags();
		OpenGL.blendFuncAuto();
	}

	/**
	 * Where the facade says the next pass of a view is (under OpenGL it reads the viewport and the scissor from it): the
	 * rectangle {@code rect} of the window, clipped to it by the scissor box or not.
	 */
	private static void aim(final PixelRect rect, final boolean scissor) {
		OpenGL.setViewPort(new Vector2i(rect.x(), rect.y()), new Vector2i(rect.width(), rect.height()));
		if (scissor) {
			OpenGL.enable(Flag.flag_scissorTest);
			OpenGL.updateAllFlags();
			OpenGL.setScissor(rect.x(), rect.y(), rect.width(), rect.height());
		} else {
			OpenGL.disable(Flag.flag_scissorTest);
			OpenGL.updateAllFlags();
		}
	}

	/**
	 * Draw the four views, each in its quarter, one pass of the render API each (its viewport, the scissor on it): the free camera
	 * with the shadows of this frame, the three views along the axes without them. The scissor and the viewport of the last quarter
	 * are left on.
	 */
	private void drawFourViews(final PixelRect whole, final Matrix4f freeView, final Vector3f freeEye, final float freeAspect) {
		for (final LabQuad.Pane pane : LabQuad.Pane.values()) {
			final LabQuad.Rect rect = LabQuad.rect(pane, whole.width(), whole.height());
			if (rect.width() <= 0 || rect.height() <= 0) {
				continue;
			}
			final PixelRect area = new PixelRect(whole.x() + rect.x(), whole.y() + rect.y(), rect.width(), rect.height());
			aim(area, true);
			try (ViewPass pass = ViewPass.open(area, SKY)) {
				final LabOrtho ortho = ortho(pane);
				if (ortho == null) {
					// The free camera, the one the shadow maps were drawn for: the engines run in its pass.
					this.env.render(20, "default", pass);
					this.renderer.draw(pass, Matrix4f.createMatrixPerspective(FOV_X, freeAspect, NEAR, FAR), freeView, freeEye, true);
				} else {
					this.renderer.draw(pass, ortho.projection(rect.width(), rect.height()), ortho.view(), ortho.eye(), false);
				}
			}
		}
	}

	/** The event of the pointer at {@code position} (pixels in the view), with its ray. */
	private LabPointer.Event pointerEvent(final LabPointer.Action action, final int button, final Vector2f position,
			final EventInput event) {
		final Vector2f size = getSize();
		final boolean shift = event.specialKey() != null && event.specialKey().getShift();
		final boolean ctrl = event.specialKey() != null && event.specialKey().getCtrl();
		if (!this.fourViews) {
			return new LabPointer.Event(action, button, position.x(), position.y(), this.labCamera.eye(),
					this.labCamera.ray(position.x(), position.y(), size.x(), size.y(), FOV_X), shift, ctrl);
		}
		// In the four views: the pixels in the quarter, the ray of its camera (along its axis when it has one).
		final LabQuad.Pane pane = paneOf(position);
		final LabQuad.Rect rect = quarter(pane);
		final float x = position.x() - rect.x();
		final float y = position.y() - rect.y();
		final LabOrtho ortho = ortho(pane);
		if (ortho == null) {
			return new LabPointer.Event(action, button, x, y, this.labCamera.eye(),
					this.labCamera.ray(x, y, rect.width(), rect.height(), FOV_X), shift, ctrl);
		}
		final Vector3f look = ortho.look();
		final Vector3f from = ortho.pointAt(x, y, rect.width(), rect.height())
				.less(look.multiply(LabOrtho.EYE_DISTANCE));
		return new LabPointer.Event(action, button, x, y, from, look, shift, ctrl);
	}

	/** In the four views, the quarter of a press held (its drag stays its own), else the one under {@code position}. */
	private LabQuad.Pane paneOf(final Vector2f position) {
		if (this.pressPane != null) {
			return this.pressPane;
		}
		final Vector2f size = getSize();
		return LabQuad.at(position.x(), position.y(), (int) size.x(), (int) size.y());
	}

	/** Tell the lab what the pointer did; whether it takes it (a throwable is reported: not taken). */
	private boolean tell(final LabPointer.Action action, final int button, final Vector2f position,
			final EventInput event) {
		final LabPointer told = this.pointer;
		if (told == null) {
			return false;
		}
		try {
			final boolean taken = told.pointer(pointerEvent(action, button, position, event));
			clear(POINTER);
			return taken;
		} catch (final Throwable e) {
			report(POINTER, e);
			return false;
		}
	}

	@Override
	protected boolean onEventInput(final EventInput event) {
		final Vector2f position = relativePosition(event.pos());
		final int button = event.inputId();
		if ((button == 4 || button == 5) && event.status() == KeyStatus.down) {
			// gale numbers the wheel turned away from the user (up: X button 4, xdotool click 4) 5: closer; turned
			// towards the user (down: X button 5, xdotool click 5) 4: farther.
			final float steps = button == 5 ? 1.0f : -1.0f;
			// The quarter under the pointer, even while a press holds another one.
			final Vector2f size = getSize();
			final LabQuad.Pane under = LabQuad.at(position.x(), position.y(), (int) size.x(), (int) size.y());
			final LabOrtho ortho = this.fourViews && !this.mouseTaken ? ortho(under) : null;
			if (ortho != null) {
				// Around the point under the pointer, in the quarter under it.
				final LabQuad.Rect rect = quarter(under);
				ortho.zoom(steps, position.x() - rect.x(), position.y() - rect.y(), rect.width(), rect.height());
			} else {
				this.labCamera.zoom(steps);
			}
			return true;
		}
		if (this.mouseTaken) {
			// Taken: every motion (gale hands the motion since the last one, not a place) turns the look; the
			// buttons, enter and leave do nothing.
			if (event.status() == KeyStatus.move) {
				if (this.mouseJumps) {
					this.mouseJumps = false;
				} else {
					this.labCamera.mouseLook(event.pos().x(), event.pos().y());
				}
			}
			return true;
		}
		if (button == 0) {
			// The pointer moving with no button held, or leaving the view.
			if (this.pointerButton == 0) {
				if (event.status() == KeyStatus.leave) {
					tell(LabPointer.Action.LEAVE, 0, position, event);
				} else if (event.status() == KeyStatus.move || event.status() == KeyStatus.enter) {
					tell(LabPointer.Action.HOVER, 0, position, event);
				}
			}
			return false;
		}
		if (button < 1 || button > 3) {
			return false;
		}
		if (this.pointerButton != 0 && button == this.pointerButton) {
			// A press the lab took: its drag and its release are the lab's.
			switch (event.status()) {
				case move -> tell(LabPointer.Action.DRAG, button, position, event);
				case up, abort -> {
					this.pointerButton = 0;
					tell(LabPointer.Action.RELEASE, button, position, event);
					if (this.dragFrom == null) {
						this.pressPane = null;
					}
				}
				default -> {
					// Clicks, enter, leave: nothing.
				}
			}
			return true;
		}
		switch (event.status()) {
			case down -> {
				// A text field of the panel typed into gives the keys back.
				requestFocus();
				final boolean first = this.pointerButton == 0 && this.dragFrom == null;
				if (first) {
					// No press held: the quarter under the pointer.
					this.pressPane = null;
				}
				if (first && tell(LabPointer.Action.PRESS, button, position, event)) {
					this.pointerButton = button;
					this.pressPane = this.fourViews ? paneOf(position) : null;
					return true;
				}
				if (first && this.fourViews) {
					// The quarter of the press keeps its drag and its release.
					this.pressPane = paneOf(position);
				}
				// In a view along an axis a drag of any button pans.
				final boolean alongAxis = this.fourViews && ortho(paneOf(position)) != null;
				this.dragButton = button;
				this.dragFrom = position;
				this.dragPans = alongAxis || button != 1 || event.specialKey() != null && event.specialKey().getShift();
				this.clickFrom = button == 1 && !alongAxis && this.labCamera.mode() == LabCamera.Mode.WALK ? position
						: null;
			}
			case move -> {
				if (this.clickFrom != null && (Math.abs(position.x() - this.clickFrom.x()) > CLICK_SLOP
						|| Math.abs(position.y() - this.clickFrom.y()) > CLICK_SLOP)) {
					// A drag, not a click: the look turns while the button is held, the mouse is not taken.
					this.clickFrom = null;
				}
				if (this.dragFrom != null && button == this.dragButton) {
					final float dx = position.x() - this.dragFrom.x();
					final float dy = position.y() - this.dragFrom.y();
					this.dragFrom = position;
					final LabOrtho ortho = this.fourViews ? ortho(paneOf(position)) : null;
					if (ortho != null) {
						ortho.pan(dx, dy);
					} else if (this.dragPans && this.fourViews) {
						final LabQuad.Rect rect = quarter(LabQuad.Pane.FREE);
						this.labCamera.pan(dx, dy, rect.height(), fovY(rect.aspect()));
					} else if (this.dragPans) {
						this.labCamera.pan(dx, dy, getSize().y(), fovY());
					} else {
						this.labCamera.turn(dx, dy);
					}
				}
			}
			case up, abort -> {
				if (button == this.dragButton) {
					this.dragFrom = null;
					this.dragButton = 0;
				}
				if (this.dragFrom == null && this.pointerButton == 0) {
					this.pressPane = null;
				}
				// On foot, a click (a press that did not drag) takes the mouse: the look follows it.
				final Vector2f click = this.clickFrom;
				this.clickFrom = null;
				if (button == 1 && event.status() == KeyStatus.up && click != null) {
					takeMouse(true);
				}
			}
			default -> {
				// Clicks, enter, leave: nothing.
			}
		}
		return true;
	}

	/**
	 * Stop drawing and give everything back: the renderer, the panels, the
	 * shadow maps (the OpenGL objects on the rendering thread). Idempotent.
	 */
	void release() {
		if (this.detached) {
			return;
		}
		this.detached = true;
		takeMouse(false);
		this.lab = null;
		if (this.renderer != null) {
			this.renderer.release();
			this.renderer = null;
		}
		if (this.panel != null) {
			this.panel.release();
			this.panel = null;
		}
		this.env.getEngineShadow().release();
		this.env.release();
	}
}
