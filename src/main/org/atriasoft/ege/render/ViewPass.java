package org.atriasoft.ege.render;

import java.util.List;

import org.atriasoft.gale.Gale;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.render.ColorAttachment;
import org.atriasoft.gale.render.DepthAttachment;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.LoadOp;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.StoreOp;
import org.atriasoft.gale.render.TextureView;
import org.atriasoft.gale.render.WindowTarget;
import org.atriasoft.gale.render.gl.GlDevice;
import org.atriasoft.gale.render.gl.GlInterop;
import org.atriasoft.gale.render.gl.GlInterop.Target;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The pass of gale's render API for the view of an ege scene ({@link org.atriasoft.ege.widget.Ege3DSceneWidget}): the
 * widget opens it around the drawing of its environment, the drawers of the view that moved to the render API (the
 * wireframe of the map editors, {@link WireframeRenderer}) draw through {@link #encoder()}, the facade draws the rest of
 * the view inside it, and the widget closes it (gale/doc/RENDER_API.md section 4 and "Pilote 4" in section 8). One pass
 * per view, however many drawers of the API draw in it; each run of draws of the API followed by a draw of the facade
 * costs one hand-back of the facade's state (gale's tracker gives it back at the facade's next entry, or when the pass
 * closes).
 * <ul>
 * <li>under OpenGL: into the framebuffer the facade bound for the view (the window ewol draws in), with the viewport the
 * facade set and clipped as its draws are ({@code GlInterop.currentTarget}), read when the pass begins; the facade
 * cleared the view, the pass loads it;</li>
 * <li>without the facade (the null backend today, Vulkan later): into the window of the frame, the rectangle of the view
 * as viewport and, inside the window, as scissor box; the depth is cleared to 1 there when the pass first begins (the
 * facade's clear of the view does nothing there).</li>
 * </ul>
 * The pass begins at the first {@link #encoder()}: a view nothing draws in through the API asks nothing and costs no pass.
 * A drawer of the facade that binds a framebuffer (ege's post-process) ends it first ({@link #suspend()}); the next
 * {@link #encoder()} begins it again, loading what is there. Rendering thread only, inside a frame of the device.
 */
public final class ViewPass implements AutoCloseable {
	private static final Logger LOGGER = LoggerFactory.getLogger(ViewPass.class);
	/** Warned about a view drawn outside a frame of the device: once per run of such views, again after a frame is seen. */
	static volatile boolean warnedNoFrame;

	/** Where the facade draws the view under OpenGL: a seam, so that the decisions of the view run without a context in the tests. */
	interface FacadeSide {
		/**
		 * Where the facade draws the view now.
		 * @return its framebuffer, viewport, clip and views
		 */
		Target currentTarget();
	}

	private final RenderDevice device;
	private final Frame frame;
	/** Under OpenGL, where the facade draws the view; null without the facade. */
	private final FacadeSide facade;
	private TextureView color;
	private TextureView depth;
	private PixelRect viewport;
	private PixelRect scissor;
	/** Whether the target is known (read from the facade at the beginning of each pass, given at once otherwise). */
	private boolean resolved;
	private boolean empty;
	/** Whether the depth of the view is cleared when the pass begins (without the facade, the first time only). */
	private boolean clearDepth;
	private RenderPassEncoder pass;
	private int passCount;
	private boolean closed;

	/** A view on the framebuffer the facade bound, read when the pass begins. */
	private ViewPass(final RenderDevice device, final Frame frame, final FacadeSide facade) {
		this.device = device;
		this.frame = frame;
		this.facade = facade;
	}

	/** A view on a target of the render API (the window of the frame), or an empty view when {@code color} is null. */
	private ViewPass(final RenderDevice device, final Frame frame, final TextureView color, final TextureView depth,
			final PixelRect viewport, final PixelRect scissor) {
		this.device = device;
		this.frame = frame;
		this.facade = null;
		this.color = color;
		this.depth = depth;
		this.viewport = viewport;
		this.scissor = scissor;
		this.resolved = true;
		this.empty = color == null || ViewPass.noPixel(viewport, scissor);
		this.clearDepth = depth != null;
	}

	/**
	 * The pass of the view being drawn, in the frame gale is drawing. The rectangle of the view in the window (pixels,
	 * origin at the bottom left) is used when the render API says where the view is (no facade); under OpenGL the facade's
	 * viewport and scissor say it.
	 * @param rect the view in the window
	 * @return the pass, empty outside a frame of the render device
	 */
	public static ViewPass open(final PixelRect rect) {
		final GaleContext context = Gale.getContext();
		if (context == null) {
			return ViewPass.outsideAFrame(null, null);
		}
		return ViewPass.open(context.getRenderDevice(), context.getFrame(), rect);
	}

	/**
	 * The pass of a view in {@code frame} of {@code device}: the framebuffer of the facade under OpenGL, the window of the
	 * frame otherwise.
	 * @param device the device, null outside a frame
	 * @param frame the frame being drawn, null outside one
	 * @param rect the view in the window (without the facade), null for the whole window
	 * @return the pass, empty outside a frame
	 */
	public static ViewPass open(final RenderDevice device, final Frame frame, final PixelRect rect) {
		if (device == null || frame == null) {
			return ViewPass.outsideAFrame(device, frame);
		}
		// a frame is seen again: the next view drawn outside one is worth a new warning
		ViewPass.warnedNoFrame = false;
		if (device instanceof final GlDevice gl) {
			return new ViewPass(gl, frame, () -> GlInterop.currentTarget(gl));
		}
		final WindowTarget window = frame.window();
		final PixelRect viewport = rect != null ? rect : new PixelRect(0, 0, window.width(), window.height());
		final int x0 = Math.max(0, viewport.x());
		final int y0 = Math.max(0, viewport.y());
		final int x1 = Math.min(window.width(), viewport.x() + viewport.width());
		final int y1 = Math.min(window.height(), viewport.y() + viewport.height());
		final PixelRect scissor = new PixelRect(x0, y0, Math.max(0, x1 - x0), Math.max(0, y1 - y0));
		return new ViewPass(device, frame, window.color(), window.depth(), viewport, scissor);
	}

	/** The pass of a view on the framebuffer a facade says (what {@link #open} makes under OpenGL), for the tests. */
	static ViewPass onFacade(final RenderDevice device, final Frame frame, final FacadeSide facade) {
		return new ViewPass(device, frame, facade);
	}

	/** An empty view, warned about once per run of views drawn outside a frame of the device. */
	private static ViewPass outsideAFrame(final RenderDevice device, final Frame frame) {
		if (!ViewPass.warnedNoFrame) {
			ViewPass.warnedNoFrame = true;
			LOGGER.warn("A view is drawn outside a frame of the render device: its render API draws are skipped");
		}
		return new ViewPass(device, frame, null, null, null, null);
	}

	/** A view with no pixel: a viewport of no size, or a scissor box that leaves none of it. */
	static boolean noPixel(final PixelRect viewport, final PixelRect scissor) {
		if (viewport == null || scissor == null || viewport.width() <= 0 || viewport.height() <= 0) {
			return true;
		}
		final int x0 = Math.max(viewport.x(), scissor.x());
		final int y0 = Math.max(viewport.y(), scissor.y());
		final int x1 = Math.min(viewport.x() + viewport.width(), scissor.x() + scissor.width());
		final int y1 = Math.min(viewport.y() + viewport.height(), scissor.y() + scissor.height());
		return x1 <= x0 || y1 <= y0;
	}

	/** Under OpenGL, read where the facade draws the view now: its framebuffer, viewport and the clip of its scissor. */
	private void resolve() {
		if (this.resolved || this.closed) {
			return;
		}
		this.resolved = true;
		// a framebuffer the facade cannot describe (no attachment, a format the API lacks) throws: the view has no pixel after it
		this.empty = true;
		final Target target = this.facade.currentTarget();
		this.color = target.color();
		this.depth = target.depth();
		this.viewport = target.viewport();
		this.scissor = target.clip();
		this.empty = this.color == null || ViewPass.noPixel(this.viewport, this.scissor);
	}

	/**
	 * The device of the frame the view is drawn in.
	 * @return the device, null outside a frame
	 */
	public RenderDevice device() {
		return this.device;
	}

	/**
	 * The viewport of the view (under OpenGL, read from the facade now when no pass is open).
	 * @return the viewport, null outside a frame
	 */
	public PixelRect viewport() {
		resolve();
		return this.viewport;
	}

	/**
	 * The scissor box the draws of the view clip to, inside the target.
	 * @return the box, null outside a frame
	 */
	public PixelRect scissor() {
		resolve();
		return this.scissor;
	}

	/**
	 * Whether the view has no pixel to draw, is drawn outside a frame or is closed: {@link #encoder()} refuses then.
	 * @return true when a drawer of the API has nothing to do
	 */
	public boolean isEmpty() {
		resolve();
		return this.empty || this.closed;
	}

	/**
	 * Whether a pass of the render API is open for the view now.
	 * @return true between the first {@link #encoder()} and {@link #suspend()} or {@link #close()}
	 */
	public boolean hasBegun() {
		return this.pass != null;
	}

	/**
	 * How many passes the view began (more than one when a drawer of the facade ended it in between).
	 * @return the count
	 */
	public int passCount() {
		return this.passCount;
	}

	/**
	 * The encoder of the pass, which begins at the first call (and again after {@link #suspend()}): viewport and scissor
	 * box of the view set, ready for a pipeline.
	 * @return the encoder
	 * @throws IllegalStateException when the view is empty or closed
	 */
	public RenderPassEncoder encoder() {
		resolve();
		if (this.empty || this.closed) {
			throw new IllegalStateException("ViewPass.encoder: the view is " + (this.closed ? "closed" : "empty"));
		}
		if (this.pass == null) {
			begin();
		}
		return this.pass;
	}

	private void begin() {
		final LoadOp depthLoad = this.clearDepth ? LoadOp.CLEAR : LoadOp.LOAD;
		final DepthAttachment depthAttachment = this.depth == null ? null
				: new DepthAttachment(this.depth, depthLoad, StoreOp.STORE, 1.0f, null, null);
		this.pass = this.frame.encoder().beginPass(new RenderPassDesc("ege view",
				List.of(new ColorAttachment(this.color, LoadOp.LOAD, StoreOp.STORE, null, null)), depthAttachment, this.scissor));
		this.clearDepth = false;
		this.passCount++;
		this.pass.setViewport(this.viewport);
		this.pass.setScissor(this.scissor);
	}

	/**
	 * End the pass of the API now, if it began: a drawer of the facade that binds a framebuffer comes next (ege's
	 * post-process), which the facade refuses while a pass is open. The next {@link #encoder()} begins a pass again, on
	 * where the facade draws the view then, loading what is there. Nothing when no pass is open.
	 */
	public void suspend() {
		if (this.pass == null) {
			return;
		}
		final RenderPassEncoder open = this.pass;
		this.pass = null;
		if (this.facade != null) {
			// read again at the next beginning: the facade draws the view where it will be then
			this.resolved = false;
		}
		open.close();
	}

	/**
	 * End the pass, if it began; under OpenGL the facade gets its state back with it. Closing again does nothing.
	 */
	@Override
	public void close() {
		if (this.closed) {
			return;
		}
		suspend();
		this.closed = true;
	}
}
