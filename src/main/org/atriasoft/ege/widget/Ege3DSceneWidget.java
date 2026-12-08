package org.atriasoft.ege.widget;

import java.time.Duration;

import org.atriasoft.ege.Entity;
import org.atriasoft.ege.Environement;
import org.atriasoft.ege.camera.Camera;
import org.atriasoft.ege.camera.ProjectionInterface;
import org.atriasoft.ege.camera.ProjectionPerspective;
import org.atriasoft.ege.components.ComponentPosition;
import org.atriasoft.ege.components.ComponentRenderColoredStaticMesh;
import org.atriasoft.ege.components.ComponentStaticMesh;
import org.atriasoft.ege.render.SceneView;
import org.atriasoft.ege.render.ShapeRenderer;
import org.atriasoft.ege.render.ViewPass;
import org.atriasoft.ege.render.ViewShapes;
import org.atriasoft.ege.tools.MeshGenerator;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Transform3D;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.ewol.event.EventEntry;
import org.atriasoft.ewol.event.EventInput;
import org.atriasoft.ewol.render.UiFrame;
import org.atriasoft.ewol.widget.DrawsThroughFacade;
import org.atriasoft.ewol.widget.Widget;
import org.atriasoft.gale.backend3d.OpenGL;
import org.atriasoft.gale.backend3d.OpenGL.Flag;
import org.atriasoft.gale.render.PixelRect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Base ewol widget showing an ege {@link Environement} through a perspective camera.
 * It owns the environment, a default camera, redraws itself on every periodic call and
 * forwards keyboard and pointer events to the environment. Subclasses draw their own
 * overlay in {@link #onDrawScene()}. The view goes through the passes of the environment ({@link #onDraw()}): one pass of
 * gale's render API ({@link ViewPass}) at the absolute rectangle of the widget in the target ewol draws into (the window, or the
 * off-screen target under a pop-up's veil), clipped by what the parents of the widget cut, which the components of the render API
 * draw into; where the facade runs (OpenGL) the widget gives it the projection and the viewport of the view and the facade draws the
 * rest of the view, {@link #onDrawScene()} included, inside the pass (the map editors, until lot R4.6: the widget is a
 * {@link DrawsThroughFacade} for that, and for ewol to give it the scope of its drawing). {@link #onDrawScene()} is also the scope of
 * {@link ViewShapes}: the shapes it draws through it go into the pass of the view with the projection and the camera of the view.
 */
@SuppressWarnings("deprecation")
public class Ege3DSceneWidget extends Widget implements DrawsThroughFacade {
	private static final Logger LOGGER = LoggerFactory.getLogger(Ege3DSceneWidget.class);
	/** The name of the camera the widget draws. */
	public static final String CAMERA = "default";
	/** The time given to the engines at each draw, in milliseconds. */
	private static final long DELTA_MILLI = 20;

	// Widget display camera
	public Camera mainView;
	// Widget view mode
	public ProjectionInterface projection;
	// Environment model system.
	protected Environement env;
	/** The renderer of the shapes the overlay of the view draws ({@link ViewShapes}), given back with the widget. */
	private final ShapeRenderer shapes = new ShapeRenderer();

	/**
	 * Constructor
	 */
	public Ege3DSceneWidget() {
		this.setFocusable(true);
		// The old Window gave its content the whole slot whatever expand/fill said; now it must ask for it.
		setStretch(true);
		requestRedraw();
		// can not support multiple click...
		setMaxClickCount(2);
		this.env = new Environement();

		// default camera....
		this.mainView = new Camera();
		this.env.addCamera(Ege3DSceneWidget.CAMERA, this.mainView);
		this.mainView.setPitch((float) Math.PI * 0.25f);
		this.mainView.setPosition(new Vector3f(4, 5, 5));

		this.projection = new ProjectionPerspective();

		// Ensure the 3D scene is refreshed even when no other widget triggers a redraw: a timer of this widget (it runs
		// while the view is in the displayed window and stops with the widget)
		every(Duration.ofMillis(100), this::requestRedraw);
	}

	@Override
	public void dispose() {
		// the targets of the passes of the views, back to the device (destroyLater)
		this.env.release();
		this.shapes.release();
		super.dispose();
	}

	public Environement getEnvironement() {
		return this.env;
	}

	public Entity addGenericGird() {
		// Simple Grid
		final Entity gird = new Entity(this.env);
		gird.addComponent(new ComponentPosition(new Transform3D(new Vector3f(0, 0, 0))));
		gird.addComponent(new ComponentStaticMesh(MeshGenerator.createGrid(5)));
		gird.addComponent(new ComponentRenderColoredStaticMesh(new Uri("DATA", "wireColor.vert", "ege"),
				new Uri("DATA", "wireColor.frag", "ege"), new Uri("DATA", "wireColorNative.vert", "ege"),
				new Uri("DATA", "wireColorNative.frag", "ege")));
		this.env.addEntity(gird);
		return gird;
	}

	@Override
	protected void measure() {
		// call main class
		super.measure();
		this.minSize = Vector2f.VALUE_128;
	}

	protected float getAspectRatio() {
		if (this.size.y() == 0.0f) {
			return 1.0f;
		}
		return this.size.x() / this.size.y();
	}

	@Override
	protected void onLayout() {
		super.onLayout();
		// update the projection matrix on the view size;
		this.projection.updateMatrix(getSize());
	}

	/**
	 * The rectangle of the widget in the target ewol draws into (pixels, origin at the bottom left): the absolute one ewol gives for the
	 * widget being drawn ({@link UiFrame#widgetRect()}), else, outside a frame of ewol, the one its origin and its size say.
	 * @return the rectangle
	 */
	private PixelRect viewRect() {
		final UiFrame ui = UiFrame.current();
		if (ui != null && ui.widgetRect() != null) {
			return ui.widgetRect();
		}
		return new PixelRect((int) getOrigin().x(), (int) getOrigin().y(), (int) getSize().x(), (int) getSize().y());
	}

	/**
	 * The view the widget draws: the camera {@value #CAMERA} of its environment, the projection of the widget (in [-1, 1]) and
	 * its rectangle (the absolute one in the target ewol draws into, pixels, origin at the bottom left: the widget need not be at the
	 * corner of its window).
	 * @return the view, null when the environment has no such camera
	 */
	protected SceneView sceneView() {
		final Camera camera = this.env.getCamera(Ege3DSceneWidget.CAMERA);
		if (camera == null) {
			return null;
		}
		return new SceneView(Ege3DSceneWidget.CAMERA, camera, this.projection.getMatrix(), viewRect());
	}

	/**
	 * Draw the scene through the passes of the environment ({@code ScenePasses}): the passes ahead of the view (shadow maps,
	 * silhouettes), then the view in one pass of gale's render API ({@link ViewPass#openInUi}, at the rectangle of the widget and
	 * inside the clip of its parents, in the target ewol draws into), {@link #onDrawScene()} inside it, then the passes that read the
	 * finished view. The view carries its own projection and rectangle ({@link #sceneView()}): the environment does not read them from
	 * the facade. Where the facade runs (OpenGL) the widget still gives it the projection, the viewport of the view and the depth test
	 * for {@link #onDrawScene()}, which draws through it, and its pass begins at once so that the facade draws inside it, the depth
	 * of the view cleared (until lot R4.6).
	 */
	@Override
	protected void onDraw() {
		final SceneView view = sceneView();
		if (view == null) {
			LOGGER.error("No camera named '{}' in the environment: nothing drawn", Ege3DSceneWidget.CAMERA);
			return;
		}
		final UiFrame ui = UiFrame.current();
		final boolean facade = SceneView.facadeUsable();
		if (facade) {
			// Store openGl context, set the projection matrix and the view port of the widget (the absolute rectangle: onDrawScene
			// of the editors draws through the facade in it)
			OpenGL.push();
			OpenGL.setMatrix(view.projection());
			OpenGL.setViewPort(new Vector2f(view.viewport().x(), view.viewport().y()),
					new Vector2f(view.viewport().width(), view.viewport().height()));
		}
		try {
			// the passes ahead of the view first: their depth passes stay out of the pass of the view
			this.env.renderAhead(view);
			if (facade) {
				OpenGL.enable(Flag.flag_depthTest);
			}
			// One pass of the render API for the view: it clears the depth of the view when it begins, the facade draws the rest inside.
			try (ViewPass pass = ViewPass.openInUi(view.viewport(), ui == null ? null : ui.clipRect())) {
				if (facade) {
					pass.begin();
				}
				this.env.render(Ege3DSceneWidget.DELTA_MILLI, view, pass);
				// the shapes of the overlay (ViewShapes) go into the pass of the view, through its projection and its camera
				try (ViewShapes.Scope scope = ViewShapes.open(this.shapes, pass, view)) {
					onDrawScene();
				}
				this.env.renderAfter(Ege3DSceneWidget.DELTA_MILLI, view, pass);
			}
		} finally {
			if (facade) {
				OpenGL.disable(Flag.flag_depthTest);
				// Restore context of matrix
				OpenGL.pop();
			}
		}
	}

	protected void onDrawScene() {
		// nothing to do...
	}

	@Override
	protected boolean onEventEntry(final EventEntry event) {
		this.env.onKeyboard(event.specialKey(), event.type(), event.getChar(), event.status());
		return true;
	}

	@Override
	protected boolean onEventInput(final EventInput event) {
		requestFocus();
		final Vector2f relPos = relativePosition(event.pos());
		this.env.onPointer(event.specialKey(), event.type(), event.inputId(), relPos, event.status());
		return true;
	}

	@Override
	protected void onRegenerateDisplay() {
		// IMPORTANT: consumeRedraw() resets the internal needRegenerateDisplay flag.
		// Without this call, requestRedraw() short-circuits (the flag is already true)
		// and never notifies the WidgetManager that a redraw is needed, causing the
		// render loop to skip drawing this widget entirely.
		consumeRedraw();
		this.env.periodicCall();
		requestRedraw();
	}
}
