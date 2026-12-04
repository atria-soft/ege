package org.atriasoft.ege.render;

import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.List;

import org.atriasoft.etk.Color;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.backend3d.OpenGL;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.render.ColorAttachment;
import org.atriasoft.gale.render.DepthAttachment;
import org.atriasoft.gale.render.DepthResolve;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.TransientSlice;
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
 * The pass of gale's render API for one view of a scene: the view of an ege scene
 * ({@link org.atriasoft.ege.widget.Ege3DSceneWidget}), the main view, an inset view, the lab, an off-screen scene target
 * or the fog of dementia. The code that draws the view opens it, the drawers of the view that moved to the render API
 * (the wireframe of the map editors, {@link WireframeRenderer}; dementia's sky and fog) draw through {@link #encoder()},
 * then the view may hand it to the facade ({@link #handToFacade()}), whose draws go into the pass too, and closes it
 * (gale/doc/RENDER_API.md section 4 and "Pilote 3", "Pilote 4" in section 8). One pass per view, however many drawers of
 * the API draw in it; each run of draws of the API followed by a draw of the facade costs one hand-back of the facade's
 * state (gale's tracker gives it back at the facade's next entry, or when the pass closes).
 * <ul>
 * <li>{@link #open} under OpenGL: into the framebuffer the facade bound for the view (the window ewol draws in), with
 * the viewport the facade set and clipped as its draws are ({@code GlInterop.currentTarget}), read when the pass begins;
 * the facade cleared the view, the pass loads it. Once something drew through the API, the facade gets the blend
 * function of its default and its flags applied when it is handed the view, or when the pass closes if it never is (as
 * the facade's own sky draw ended);</li>
 * <li>{@link #open} without the facade (the null backend today, Vulkan later): into the window of the frame, the
 * rectangle of the view as viewport and, inside the window, as scissor box. With a colour the view is cleared there
 * (colour and depth 1) as the pass opens, whether something draws or not; {@link #open(PixelRect)} without a colour
 * clears the depth to 1 when the pass first begins (the facade's clear of the view does nothing there), the colour is
 * kept; {@link #open(PixelRect, Color)} with a null colour keeps both;</li>
 * <li>{@link #offScreen}: into textures of the render API (the scene target of the fog), the whole target as viewport and
 * scissor box, cleared when the pass opens, its multisample colour and depth resolved into sampled textures when it
 * closes; under OpenGL the facade draws inside it as above, whatever the backend the API draws.</li>
 * </ul>
 * The pass begins at the first {@link #encoder()} (or at the opening for a view with a clear colour): a view nothing draws
 * in through the API asks nothing and costs no pass. A drawer of the facade that binds a framebuffer (ege's post-process)
 * ends it first ({@link #suspend()}); the next {@link #encoder()} begins it again, loading what is there. Rendering
 * thread only, inside a frame of the device.
 */
public final class ViewPass implements AutoCloseable {
	private static final Logger LOGGER = LoggerFactory.getLogger(ViewPass.class);
	/** Warned about a view drawn outside a frame of the device: once per run of such views, again after a frame is seen. */
	static volatile boolean warnedNoFrame;
	/**
	 * The passes open on the rendering thread, the last one opened on top: passes nest (the scene target of the fog, then the
	 * view), the innermost is the current one and closing it gives the outer one back.
	 */
	private static final ThreadLocal<ArrayDeque<ViewPass>> OPEN = ThreadLocal.withInitial(ArrayDeque::new);

	/**
	 * What the facade side of a view does under OpenGL: where the facade draws the view, and what it is given once the API
	 * drew in the pass. A seam, so that the decisions of the view run without a context in the tests.
	 */
	interface FacadeSide {
		/**
		 * Where the facade draws the view now.
		 * @return its framebuffer, viewport, clip and views
		 */
		Target currentTarget();

		/**
		 * What the facade gets once the API drew, when it is handed the view or after the pass: its blend function of the
		 * default, its flags applied. Nothing by default.
		 */
		default void afterPass() {
			// nothing
		}
	}

	/** The facade of a device that calls OpenGL: its tracker says where the view is, the facade's state ends the pass. */
	private static FacadeSide facadeOf(final GlDevice device) {
		return new FacadeSide() {
			@Override
			public Target currentTarget() {
				return GlInterop.currentTarget(device);
			}

			@Override
			public void afterPass() {
				// What the facade's own sky draw ended with (R2.9): a blend function leaked earlier is reset every frame a view
				// draws through the API, and the flags are applied. Nothing under another backend (the facade does nothing there).
				OpenGL.blendFuncAuto();
				OpenGL.updateAllFlags();
			}
		};
	}

	private final RenderDevice device;
	private final Frame frame;
	/** Under OpenGL, the facade: it draws in the view too, and gets its state back once something drew through the API. Null otherwise. */
	private final FacadeSide facade;
	/** Whether the facade says where the view is (read when each pass begins), as opposed to a target the view was given. */
	private final boolean onFacade;
	/** The view clears its rectangle to this colour (and the depth to 1) when its pass first begins; null to load it. */
	private final Color clear;
	private TextureView color;
	private TextureView depth;
	/** Where the multisample colour and depth are resolved when the pass closes, null for none. */
	private TextureView colorResolve;
	private TextureView depthResolve;
	private PixelRect viewport;
	private PixelRect scissor;
	/** Whether the target is known (read from the facade at the beginning of each pass, given at once otherwise). */
	private boolean resolved;
	private boolean empty;
	/** Whether the depth of the view is cleared to 1 when the pass first begins, the colour kept (the view of an ege scene without the facade). */
	private boolean clearDepth;
	private RenderPassEncoder pass;
	private int passCount;
	/** Whether a drawer of the API asked for the encoder: the facade gets its blend function and flags back then. */
	private boolean apiDrew;
	/** Whether the view was handed to the facade ({@link #handToFacade()}). */
	private boolean handed;
	private boolean closed;

	/** A view on the framebuffer the facade bound, read when the pass begins. */
	private ViewPass(final RenderDevice device, final Frame frame, final FacadeSide facade) {
		this.device = device;
		this.frame = frame;
		this.facade = facade;
		this.onFacade = true;
		this.clear = null;
		register();
	}

	/**
	 * A view on a target of the render API, cleared at once when {@code clear} is given, resolved when it closes into
	 * {@code colorResolve} and {@code depthResolve} when given; {@code facade} draws in it under OpenGL, null otherwise.
	 * An empty view when {@code color} is null.
	 */
	private ViewPass(final RenderDevice device, final Frame frame, final FacadeSide facade, final TextureView color, final TextureView depth,
			final TextureView colorResolve, final TextureView depthResolve, final PixelRect viewport, final PixelRect scissor, final Color clear,
			final boolean clearDepth) {
		this.device = device;
		this.frame = frame;
		this.facade = facade;
		this.onFacade = false;
		this.clear = clear;
		this.color = color;
		this.depth = depth;
		this.colorResolve = colorResolve;
		this.depthResolve = depthResolve;
		this.viewport = viewport;
		this.scissor = scissor;
		this.resolved = true;
		this.empty = color == null || ViewPass.noPixel(viewport, scissor);
		this.clearDepth = clearDepth && depth != null;
		if (!this.empty && clear != null) {
			// the clear is the view's: it happens whether something draws or not. A pass that cannot begin throws before it is
			// registered: a dead pass is never the current one.
			begin();
		}
		register();
	}

	/**
	 * The pass open on this thread, the innermost one: pushed when a view opens (once it began, when it begins at the opening),
	 * removed when it closes, the pass it was opened inside of is the current one again. {@code Environement.render} and an
	 * engine called directly take it when they are not given one (dementia and its insets open their pass and call them
	 * without it). A pass is never returned when it is closed, or when it belongs to another frame than the one being drawn
	 * (a pass nobody closed, left over from an earlier frame: it is forgotten, it never comes back).
	 * @return the open pass, null when no view is open
	 */
	public static ViewPass current() {
		final ArrayDeque<ViewPass> stack = ViewPass.OPEN.get();
		while (!stack.isEmpty()) {
			final ViewPass top = stack.peek();
			if (!top.closed && top.isInFrameBeingDrawn()) {
				return top;
			}
			stack.pop();
		}
		return null;
	}

	/**
	 * Whether the pass is of the frame the window context is drawing. A pass outside a frame (empty) always is; so is one of a
	 * device the context does not draw (the tests': nothing says which frame is the current one there, {@link #register} forgets
	 * the passes of an earlier frame when another opens).
	 */
	private boolean isInFrameBeingDrawn() {
		if (this.frame == null) {
			return true;
		}
		final GaleContext context = Gale.getContext();
		return context == null || context.getRenderDevice() != this.device || context.getFrame() == this.frame;
	}

	private void register() {
		final ArrayDeque<ViewPass> stack = ViewPass.OPEN.get();
		if (this.frame != null) {
			// a pass left open by an earlier frame is gone with it
			final Iterator<ViewPass> it = stack.iterator();
			while (it.hasNext()) {
				final ViewPass older = it.next();
				if (older.frame != null && older.frame != this.frame) {
					it.remove();
				}
			}
		}
		stack.push(this);
	}

	private void unregister() {
		ViewPass.OPEN.get().remove(this);
	}

	/**
	 * The pass of the view of an ege scene, in the frame gale is drawing: under OpenGL the facade's viewport and scissor say
	 * where it is, without the facade the rectangle of the view in the window (pixels, origin at the bottom left); the
	 * depth is cleared to 1 there when the pass first begins, the colour kept.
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
	 * The pass of a view in {@code frame} of {@code device}, as {@link #open(PixelRect)}: the framebuffer of the facade
	 * under OpenGL, the window of the frame otherwise, its depth cleared when the pass first begins.
	 * @param device the device, null outside a frame
	 * @param frame the frame being drawn, null outside one
	 * @param rect the view in the window (without the facade), null for the whole window
	 * @return the pass, empty outside a frame
	 */
	public static ViewPass open(final RenderDevice device, final Frame frame, final PixelRect rect) {
		return ViewPass.open(device, frame, rect, null, true);
	}

	/**
	 * The pass of the view being drawn, in the frame gale is drawing. The rectangle of the view in the target it draws into
	 * (pixels, origin at the bottom left) is used when the render API says where (no facade); under OpenGL the facade's
	 * viewport and scissor say it.
	 * @param x left of the view
	 * @param y bottom of the view
	 * @param width width of the view
	 * @param height height of the view
	 * @param clear the colour the view is cleared to (and the depth to 1, at once) when the facade does not clear it (no
	 *            facade), null to keep what is there
	 * @return the pass, empty outside a frame of the render device
	 */
	public static ViewPass open(final int x, final int y, final int width, final int height, final Color clear) {
		return ViewPass.open(new PixelRect(x, y, width, height), clear);
	}

	/**
	 * As {@link #open(int, int, int, int, Color)}, for a rectangle.
	 * @param rect the view in the window (without the facade), null for the whole window
	 * @param clear the colour the view is cleared to (without the facade), null to keep what is there, the depth too
	 * @return the pass, empty outside a frame of the render device
	 */
	public static ViewPass open(final PixelRect rect, final Color clear) {
		final GaleContext context = Gale.getContext();
		if (context == null) {
			return ViewPass.outsideAFrame(null, null);
		}
		return ViewPass.open(context.getRenderDevice(), context.getFrame(), rect, clear);
	}

	/**
	 * The pass of a view in {@code frame} of {@code device}: the framebuffer of the facade under OpenGL, the window of the
	 * frame otherwise, cleared to {@code clear} when given (null keeps the colour and the depth).
	 * @param device the device, null outside a frame
	 * @param frame the frame being drawn, null outside one
	 * @param rect the view in the window (without the facade), null for the whole window
	 * @param clear the colour of the view (without the facade), null to load
	 * @return the pass, empty outside a frame
	 */
	public static ViewPass open(final RenderDevice device, final Frame frame, final PixelRect rect, final Color clear) {
		return ViewPass.open(device, frame, rect, clear, false);
	}

	private static ViewPass open(final RenderDevice device, final Frame frame, final PixelRect rect, final Color clear, final boolean clearDepth) {
		if (device == null || frame == null) {
			return ViewPass.outsideAFrame(device, frame);
		}
		// a frame is seen again: the next view drawn outside one is worth a new warning
		ViewPass.warnedNoFrame = false;
		if (device instanceof final GlDevice gl) {
			return new ViewPass(gl, frame, ViewPass.facadeOf(gl));
		}
		final WindowTarget window = frame.window();
		return ViewPass.onTarget(device, frame, window.color(), window.depth(), window.width(), window.height(), rect, clear, clearDepth);
	}

	/** The pass of a view on the framebuffer a facade says (what {@link #open} makes under OpenGL), for the tests. */
	static ViewPass onFacade(final RenderDevice device, final Frame frame, final FacadeSide facade) {
		return new ViewPass(device, frame, facade);
	}

	/**
	 * The pass of a view on the window of the frame without the facade: the rectangle is both the viewport and, kept inside
	 * the window, the scissor box.
	 */
	private static ViewPass onTarget(final RenderDevice device, final Frame frame, final TextureView color, final TextureView depth, final int width,
			final int height, final PixelRect rect, final Color clear, final boolean clearDepth) {
		final PixelRect viewport = rect != null ? rect : new PixelRect(0, 0, width, height);
		final int x0 = Math.max(0, viewport.x());
		final int y0 = Math.max(0, viewport.y());
		final int x1 = Math.min(width, viewport.x() + viewport.width());
		final int y1 = Math.min(height, viewport.y() + viewport.height());
		final PixelRect scissor = new PixelRect(x0, y0, Math.max(0, x1 - x0), Math.max(0, y1 - y0));
		return new ViewPass(device, frame, null, color, depth, null, null, viewport, scissor, clear, clearDepth);
	}

	/**
	 * The pass of a view drawn off-screen into textures of the render API (the scene target of the fog), in {@code frame}
	 * of {@code device}: the whole target is the viewport and the scissor box, cleared to {@code clear} and the depth to 1
	 * at once, the colour and the depth resolved when it closes into {@code colorResolve} and {@code depthResolve} (the
	 * depth in {@link DepthResolve#ANY}, what OpenGL's blit gives), when given. Under OpenGL the facade draws the rest of
	 * the view inside it ({@link #handToFacade()}). It cannot be suspended when it resolves.
	 * @param device the device, null outside a frame
	 * @param frame the frame being drawn, null outside one
	 * @param color the colour attachment (multisample when resolved)
	 * @param depth the depth attachment
	 * @param colorResolve the single-sample colour the pass resolves into, null for none
	 * @param depthResolve the single-sample depth the pass resolves into, null for none
	 * @param width width of the target
	 * @param height height of the target
	 * @param clear the colour of the view
	 * @return the pass, begun (empty outside a frame of the device)
	 */
	public static ViewPass offScreen(final RenderDevice device, final Frame frame, final TextureView color, final TextureView depth,
			final TextureView colorResolve, final TextureView depthResolve, final int width, final int height, final Color clear) {
		final FacadeSide facade = device instanceof final GlDevice gl ? ViewPass.facadeOf(gl) : null;
		return ViewPass.offScreen(device, frame, facade, color, depth, colorResolve, depthResolve, width, height, clear);
	}

	/** {@link #offScreen} with the facade that draws in it, for the tests: null for none. */
	static ViewPass offScreen(final RenderDevice device, final Frame frame, final FacadeSide facade, final TextureView color,
			final TextureView depth, final TextureView colorResolve, final TextureView depthResolve, final int width, final int height,
			final Color clear) {
		if (device == null || frame == null) {
			return ViewPass.outsideAFrame(device, frame);
		}
		ViewPass.warnedNoFrame = false;
		final PixelRect whole = new PixelRect(0, 0, width, height);
		return new ViewPass(device, frame, facade, color, depth, colorResolve, depthResolve, whole, whole, clear, false);
	}

	/**
	 * The clear of a view through the facade (colour and depth), under the scissor the view asked for: the facade's flags are
	 * applied first, so that the clear is clipped as the draws and the pass of the view are, not by the scissor flag applied
	 * at the last draw (the view clear and its pass must agree on the pixels they touch). Nothing under another backend.
	 * @param color the colour the view is cleared to
	 */
	public static void clearFacadeView(final Color color) {
		OpenGL.updateAllFlags();
		OpenGL.clearColor(color);
		OpenGL.clear(OpenGL.ClearFlag.clearFlag_colorBuffer);
		OpenGL.clear(OpenGL.ClearFlag.clearFlag_depthBuffer);
	}

	/** An empty view, warned about once per run of views drawn outside a frame of the device. */
	private static ViewPass outsideAFrame(final RenderDevice device, final Frame frame) {
		if (!ViewPass.warnedNoFrame) {
			ViewPass.warnedNoFrame = true;
			LOGGER.warn("A view is drawn outside a frame of the render device: its render API draws are skipped");
		}
		return new ViewPass(device, frame, null, null, null, null, null, null, null, null, false);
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
		// a framebuffer the facade cannot describe (no attachment, a format the API lacks) throws once: the view has no pixel after it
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
	 * Room in the ring of the frame the view is drawn in, for the vertices of one draw ({@code Frame.transientVertices}): written
	 * now, valid in this frame only.
	 * @param bytes the size of the vertices
	 * @return the slice, null outside a frame
	 */
	public TransientSlice transientVertices(final long bytes) {
		return this.frame == null ? null : this.frame.transientVertices(bytes);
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
	 * @return true between the first {@link #encoder()} (or the clear of the view) and {@link #suspend()} or {@link #close()}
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
		this.apiDrew = true;
		return this.pass;
	}

	private void begin() {
		// the clears are the first pass's: a pass begun again after a suspend loads what is there
		final boolean first = this.passCount == 0;
		final LoadOp colorLoad = first && this.clear != null ? LoadOp.CLEAR : LoadOp.LOAD;
		final LoadOp depthLoad = first && (this.clear != null || this.clearDepth) ? LoadOp.CLEAR : LoadOp.LOAD;
		// A multisample attachment that is resolved is read by nobody afterwards: its samples are not stored (OpenGL invalidates them)
		final StoreOp depthStore = this.depthResolve != null ? StoreOp.DONT_CARE : StoreOp.STORE;
		final StoreOp colorStore = this.colorResolve != null ? StoreOp.DONT_CARE : StoreOp.STORE;
		final DepthAttachment depthAttachment = this.depth == null ? null
				: new DepthAttachment(this.depth, depthLoad, depthStore, 1.0f, this.depthResolve, this.depthResolve != null ? DepthResolve.ANY : null);
		this.pass = this.frame.encoder().beginPass(new RenderPassDesc("view",
				List.of(new ColorAttachment(this.color, colorLoad, colorStore, this.clear, this.colorResolve)), depthAttachment, this.scissor));
		this.passCount++;
		this.pass.setViewport(this.viewport);
		this.pass.setScissor(this.scissor);
	}

	/**
	 * The drawers of the view on the render API are done: the facade draws the rest of the view inside the pass (into its
	 * target, with its viewport; nothing it does may bind a framebuffer). Under OpenGL, once something drew through the API,
	 * the facade gets the blend function of its default and its flags applied here, its state given back at that first
	 * entry, instead of after the pass; nothing otherwise, nor without the facade. Once; the view still takes draws of the
	 * API afterwards.
	 */
	public void handToFacade() {
		if (this.handed || this.closed) {
			return;
		}
		this.handed = true;
		if (this.facade != null && this.apiDrew) {
			this.facade.afterPass();
		}
	}

	/**
	 * Whether the view was handed to the facade ({@link #handToFacade()}).
	 * @return true once it was
	 */
	public boolean isHandedToFacade() {
		return this.handed;
	}

	/**
	 * End the pass of the API now, if it began: a drawer of the facade that binds a framebuffer comes next, which the facade
	 * refuses while a pass is open. The next {@link #encoder()} begins a pass again, on where the facade draws the view then,
	 * loading what is there. Nothing when no pass is open.
	 * @throws IllegalStateException for a view that resolves its target (the multisample samples are not stored)
	 * @deprecated ege no longer needs it (lot R4.3e: the silhouettes of the post-process are drawn ahead of the view, into
	 *             targets of the render API); kept for a drawer of the facade that binds a framebuffer, it goes with the facade
	 */
	@Deprecated
	public void suspend() {
		if (this.pass == null) {
			return;
		}
		if (this.colorResolve != null || this.depthResolve != null) {
			throw new IllegalStateException("ViewPass.suspend: a view that resolves its target cannot be suspended");
		}
		final RenderPassEncoder open = this.pass;
		this.pass = null;
		if (this.onFacade) {
			// read again at the next beginning: the facade draws the view where it will be then
			this.resolved = false;
		}
		open.close();
	}

	/**
	 * End the pass, if it began (an off-screen pass resolves its target then). Under OpenGL the facade gets its state back
	 * with it, then, when something drew through the API and the view was not handed to the facade, the blend function of
	 * its default and its flags applied. Closing again does nothing.
	 */
	@Override
	public void close() {
		if (this.closed) {
			return;
		}
		if (this.pass != null) {
			final RenderPassEncoder open = this.pass;
			this.pass = null;
			open.close();
		}
		this.closed = true;
		unregister();
		if (this.facade != null && this.apiDrew && !this.handed) {
			this.facade.afterPass();
		}
	}
}
