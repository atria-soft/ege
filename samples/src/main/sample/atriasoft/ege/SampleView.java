package sample.atriasoft.ege;

import java.util.List;
import java.util.function.Consumer;

import org.atriasoft.ege.Environement;
import org.atriasoft.ege.camera.Camera;
import org.atriasoft.ege.render.SceneView;
import org.atriasoft.ege.render.ShapeRenderer;
import org.atriasoft.ege.render.ViewPass;
import org.atriasoft.etk.Color;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.render.ColorAttachment;
import org.atriasoft.gale.render.DepthAttachment;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.LoadOp;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.StoreOp;
import org.atriasoft.gale.render.WindowTarget;

/**
 * What the samples of a gale application (no ewol) share to draw their scene: one frame of an ege {@link Environement} in the
 * window, drawn through gale's render API alone, with no call of the facade (gale/doc/RENDER_R4.md, lot R4.3i).
 * <p>
 * The frame goes through the passes of the environment, the way {@code Ege3DSceneWidget} draws a view:
 * <ol>
 * <li>the window is cleared by a pass of the API (colour and depth), the facade's clear is gone with it;</li>
 * <li>{@link Environement#renderAhead(SceneView)}: the passes that draw off the view first (the shadow maps, the silhouettes of
 * the post-process);</li>
 * <li>one {@link ViewPass} for the view, in which {@link Environement#render(long, SceneView, ViewPass)} records the components,
 * then the debug shapes of the sample ({@link ShapeRenderer}, the API's twin of the facade's coloured 3D object);</li>
 * <li>{@link Environement#renderAfter(long, SceneView, ViewPass)}: the passes that read the finished view.</li>
 * </ol>
 * The view carries its own projection (in [-1, 1], as etk makes it) and its rectangle, the environment never reads them from the
 * facade. The programs of the samples are native ({@code #version 450}), the only kind the Vulkan device loads.
 */
public final class SampleView {
	/** The name of the camera of the environment the samples draw. */
	public static final String CAMERA = "default";
	/** The time given to the engines at each draw, in milliseconds. */
	private static final long DELTA_MILLI = 20;

	private final Environement env;
	private final ShapeRenderer shapes = new ShapeRenderer();

	/**
	 * A view of an environment.
	 * @param env the environment of the sample, with a camera named {@link #CAMERA}
	 */
	public SampleView(final Environement env) {
		this.env = env;
	}

	/**
	 * Draw one frame of the scene in the whole window.
	 * @param context the context of gale, in its draw
	 * @param projection the projection of the camera, in [-1, 1]
	 * @param background the colour the window is cleared to
	 */
	public void draw(final GaleContext context, final Matrix4f projection, final Color background) {
		draw(context, projection, background, null);
	}

	/**
	 * Draw one frame of the scene in the whole window, then what the sample draws over it.
	 * @param context the context of gale, in its draw
	 * @param projection the projection of the camera, in [-1, 1]
	 * @param background the colour the window is cleared to
	 * @param overlay what the sample draws in the view once its components are, with the shapes of the view (null for none)
	 */
	public void draw(final GaleContext context, final Matrix4f projection, final Color background, final Consumer<ShapeRenderer> overlay) {
		final Frame frame = context.getFrame();
		final Camera camera = this.env.getCamera(SampleView.CAMERA);
		if (frame == null || camera == null) {
			return;
		}
		final WindowTarget window = frame.window();
		final PixelRect rect = new PixelRect(0, 0, window.width(), window.height());
		final SceneView view = new SceneView(SampleView.CAMERA, camera, projection, rect);
		// the passes ahead of the view first: their depth passes stay out of the pass of the view
		this.env.renderAhead(view);
		clear(frame, window, background);
		try (ViewPass pass = ViewPass.open(rect)) {
			this.env.render(SampleView.DELTA_MILLI, view, pass);
			if (overlay != null) {
				this.shapes.begin(pass, projection, camera.getConvertionMatrix());
				try {
					overlay.accept(this.shapes);
				} finally {
					this.shapes.end();
				}
			}
			this.env.renderAfter(SampleView.DELTA_MILLI, view, pass);
		}
	}

	/** Clear the colour and the depth of the window in a pass of the render API, whatever the backend. */
	private static void clear(final Frame frame, final WindowTarget window, final Color background) {
		final RenderPassDesc clear = new RenderPassDesc("sample.clear",
				List.of(new ColorAttachment(window.color(), LoadOp.CLEAR, StoreOp.STORE, background, null)),
				new DepthAttachment(window.depth(), LoadOp.CLEAR, StoreOp.STORE, 1.0f, null, null), null);
		try (RenderPassEncoder pass = frame.encoder().beginPass(clear)) {
			// nothing to draw: the pass clears when it begins
		}
	}

	/** Give back what the view holds on the device: the targets of the environment and the debug shapes (at the end of the application). */
	public void release() {
		this.shapes.release();
		this.env.release();
	}
}
