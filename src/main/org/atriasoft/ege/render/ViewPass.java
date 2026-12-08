package org.atriasoft.ege.render;

import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.atriasoft.etk.Color;
import org.atriasoft.ewol.render.UiFrame;
import org.atriasoft.gale.Gale;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The pass of gale's render API for one view of a scene: the view of an ege scene
 * ({@link org.atriasoft.ege.widget.Ege3DSceneWidget}), the main view, an inset view, the lab, an off-screen scene target
 * or the fog of dementia. The code that draws the view opens it, the drawers of the view that moved to the render API
 * (the wireframe of the map editors, {@link WireframeRenderer}; dementia's sky and fog) draw through {@link #encoder()}, and
 * it closes it (gale/doc/RENDER_API.md section 4 and "Pilote 3", "Pilote 4" in section 8). One pass per view, however many drawers
 * of the API draw in it; under OpenGL the facade's draws land in it too (gale's tracker gives the facade its state back at its next
 * entry, once per run of API draws).
 * <ul>
 * <li>{@link #openInUi}: the view of a widget of ewol, in the target ewol draws into at that point ({@link UiFrame#target()}: the
 * window of the frame, or the off-screen target under a pop-up's veil), the absolute rectangle of the widget
 * ({@link UiFrame#widgetRect()}) as viewport and, inside the area its parents leave ({@link UiFrame#clipRect()}) and the target, as
 * scissor box; the depth is cleared to 1 there when the pass first begins, the colour kept. The pass of ewol's window ends by itself when
 * it begins, and reopens with load behind it (lot R4.2b); the same under the veil (lot R4.2g). The same under OpenGL and Vulkan: nothing
 * of the facade says where the view is (lot R4.2g);</li>
 * <li>{@link #open}: into the window of the frame, the rectangle of the view as viewport and, inside the window, as scissor box.
 * With a colour the view is cleared there (colour and depth 1) as the pass opens, whether something draws or not;
 * {@link #open(PixelRect)} without a colour clears the depth to 1 when the pass first begins, the colour is kept;
 * {@link #open(PixelRect, Color)} with a null colour keeps both;</li>
 * <li>{@link #offScreen}: into textures of the render API (the scene target of the fog), the whole target as viewport and
 * scissor box, cleared when the pass opens, its multisample colour and depth resolved into sampled textures when it
 * closes; under OpenGL the facade draws inside it as above, whatever the backend the API draws.</li>
 * </ul>
 * The pass begins at the first {@link #encoder()} (or at the opening for a view with a clear colour, or {@link #begin()}): a view
 * nothing draws in through the API asks nothing and costs no pass. A drawer of the facade that binds a framebuffer ends it first
 * ({@link #suspend()}); the next {@link #encoder()} begins it again, loading what is there. Rendering thread only, inside a frame of
 * the device.
 */
public final class ViewPass implements AutoCloseable {
	private static final Logger LOGGER = LoggerFactory.getLogger(ViewPass.class);
	/** Warned about a view drawn outside a frame of the device: once per run of such views, again after a frame is seen. */
	static volatile boolean warnedNoFrame;
	/** The call sites (class, method and line of the caller) told about a view opened on the window while ewol draws into an off-screen target (a veil). */
	static final Set<String> WARNED_UNDER_VEIL = ConcurrentHashMap.newKeySet();
	/**
	 * The passes open on the rendering thread, the last one opened on top: passes nest (the scene target of the fog, then the
	 * view), the innermost is the current one and closing it gives the outer one back.
	 */
	private static final ThreadLocal<ArrayDeque<ViewPass>> OPEN = ThreadLocal.withInitial(ArrayDeque::new);

	private final RenderDevice device;
	private final Frame frame;
	/** The view clears its rectangle to this colour (and the depth to 1) when its pass first begins; null to load it. */
	private final Color clear;
	private TextureView color;
	private TextureView depth;
	/** Where the multisample colour and depth are resolved when the pass closes, null for none. */
	private TextureView colorResolve;
	private TextureView depthResolve;
	private PixelRect viewport;
	private PixelRect scissor;
	private boolean empty;
	/** Whether the depth of the view is cleared to 1 when the pass first begins, the colour kept (the view of an ege scene without the facade). */
	private boolean clearDepth;
	private RenderPassEncoder pass;
	private int passCount;
	private boolean closed;

	/**
	 * A view on a target of the render API, cleared at once when {@code clear} is given, resolved when it closes into
	 * {@code colorResolve} and {@code depthResolve} when given. An empty view when {@code color} is null.
	 */
	private ViewPass(final RenderDevice device, final Frame frame, final TextureView color, final TextureView depth,
			final TextureView colorResolve, final TextureView depthResolve, final PixelRect viewport, final PixelRect scissor, final Color clear,
			final boolean clearDepth) {
		this.device = device;
		this.frame = frame;
		this.clear = clear;
		this.color = color;
		this.depth = depth;
		this.colorResolve = colorResolve;
		this.depthResolve = depthResolve;
		this.viewport = viewport;
		this.scissor = scissor;
		this.empty = color == null || ViewPass.noPixel(viewport, scissor);
		this.clearDepth = clearDepth && depth != null;
		if (!this.empty && clear != null) {
			// the clear is the view's: it happens whether something draws or not. A pass that cannot begin throws before it is
			// registered: a dead pass is never the current one.
			beginPass();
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
	 * The pass of the view of an ege scene, in the frame gale is drawing, into the window: the rectangle of the view in the window
	 * (pixels, origin at the bottom left) is the viewport and, kept inside the window, the scissor; the depth is cleared to 1 there when
	 * the pass first begins, the colour kept.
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
	 * The pass of a view in {@code frame} of {@code device}, as {@link #open(PixelRect)}: the window of the frame, its depth cleared
	 * when the pass first begins.
	 * @param device the device, null outside a frame
	 * @param frame the frame being drawn, null outside one
	 * @param rect the view in the window, null for the whole window
	 * @return the pass, empty outside a frame
	 */
	public static ViewPass open(final RenderDevice device, final Frame frame, final PixelRect rect) {
		return ViewPass.open(device, frame, rect, null, true);
	}

	/**
	 * The pass of the view of a widget of ewol, in the frame gale is drawing: the target ewol draws into at this point (the window, or
	 * the off-screen target under the veil of a pop-up, {@link UiFrame#target()}), {@code rect} as viewport (the absolute rectangle of
	 * the widget, {@link UiFrame#widgetRect()}) and, as scissor box, the part of it that {@code clip} leaves inside the target
	 * ({@link UiFrame#clipRect()}: what the parents of the widget cut). The depth of the target is cleared to 1 there when the pass
	 * first begins, the colour kept. Without a frame of ewol (the window is drawn some other way) the window of the frame is the target.
	 * @param rect the viewport of the view, in pixels of the target (origin at the bottom left)
	 * @param clip the part of the target the view draws in, null for all of {@code rect}
	 * @return the pass, empty outside a frame of the render device, or when nothing of the view is visible
	 */
	public static ViewPass openInUi(final PixelRect rect, final PixelRect clip) {
		return ViewPass.openInUi(rect, clip, null);
	}

	/**
	 * As {@link #openInUi(PixelRect, PixelRect)}, the view cleared to {@code clear} (colour and depth 1, inside the scissor box) as the pass
	 * opens, whether something draws or not: the sky of a lab. Null keeps the colour and clears the depth when the pass first begins.
	 * @param rect the viewport of the view, in pixels of the target (origin at the bottom left)
	 * @param clip the part of the target the view draws in, null for all of {@code rect}
	 * @param clear the colour of the view, null to keep what is there
	 * @return the pass, empty outside a frame of the render device, or when nothing of the view is visible
	 */
	public static ViewPass openInUi(final PixelRect rect, final PixelRect clip, final Color clear) {
		final GaleContext context = Gale.getContext();
		if (context == null) {
			return ViewPass.outsideAFrame(null, null);
		}
		final RenderDevice device = context.getRenderDevice();
		final Frame frame = context.getFrame();
		return ViewPass.openInUi(device, frame, UiFrame.current(), rect, clip, clear);
	}

	/**
	 * {@link #openInUi(PixelRect, PixelRect, Color)} in a frame of a device and a frame of ewol: null for the window of the frame. For the
	 * callers that hold the device and the frame themselves (the tests of the views of a game).
	 */
	public static ViewPass openInUi(final RenderDevice device, final Frame frame, final UiFrame ui, final PixelRect rect, final PixelRect clip,
			final Color clear) {
		if (device == null || frame == null) {
			return ViewPass.outsideAFrame(device, frame);
		}
		ViewPass.warnedNoFrame = false;
		final UiFrame.Target target = ui == null ? null : ui.target();
		if (target == null) {
			final WindowTarget window = frame.window();
			return ViewPass.onTarget(device, frame, window.color(), window.depth(), window.width(), window.height(), rect, clip, clear, true);
		}
		return ViewPass.onTarget(device, frame, target.color(), target.depth(), target.width(), target.height(), rect, clip, clear, true);
	}

	/**
	 * The pass of the view being drawn, in the frame gale is drawing, into the window: the rectangle of the view in the window (pixels,
	 * origin at the bottom left).
	 * @param x left of the view
	 * @param y bottom of the view
	 * @param width width of the view
	 * @param height height of the view
	 * @param clear the colour the view is cleared to (and the depth to 1, at once), null to keep what is there
	 * @return the pass, empty outside a frame of the render device
	 */
	public static ViewPass open(final int x, final int y, final int width, final int height, final Color clear) {
		return ViewPass.open(new PixelRect(x, y, width, height), clear);
	}

	/**
	 * As {@link #open(int, int, int, int, Color)}, for a rectangle.
	 * @param rect the view in the window, null for the whole window
	 * @param clear the colour the view is cleared to, null to keep what is there, the depth too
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
	 * The pass of a view in {@code frame} of {@code device}: the window of the frame, cleared to {@code clear} when given (null keeps the
	 * colour and the depth).
	 * @param device the device, null outside a frame
	 * @param frame the frame being drawn, null outside one
	 * @param rect the view in the window, null for the whole window
	 * @param clear the colour of the view, null to load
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
		final WindowTarget window = frame.window();
		ViewPass.warnIfUnderAVeil(window);
		return ViewPass.onTarget(device, frame, window.color(), window.depth(), window.width(), window.height(), rect, null, clear, clearDepth);
	}

	/**
	 * A view opened on the window while the widgets of ewol draw into the off-screen target of a veil (a blurred pop-up) interrupts the
	 * segment of that target: the view lands in the window and is missing from the blurred image. Told once per call site (the caller of
	 * {@code open}: a second widget that does the same is told too, a frame does not repeat itself): a view of a widget opens with
	 * {@link #openInUi(PixelRect, PixelRect, Color)}.
	 */
	private static void warnIfUnderAVeil(final WindowTarget window) {
		final UiFrame ui = UiFrame.current();
		final UiFrame.Target target = ui == null ? null : ui.target();
		if (target == null || target.color().equals(window.color())) {
			return;
		}
		final String site = StackWalker.getInstance().walk(frames -> frames.filter(frame -> !frame.getClassName().equals(ViewPass.class.getName()))
				.findFirst().map(frame -> frame.getClassName() + "." + frame.getMethodName() + ":" + frame.getLineNumber()).orElse("?"));
		if (ViewPass.WARNED_UNDER_VEIL.add(site)) {
			LOGGER.warn("A view is opened on the window by {} while ewol draws into an off-screen target (a veil): it will be missing from the"
					+ " blurred image; open it with ViewPass.openInUi", site);
		}
	}

	/**
	 * The pass of a view on a target without the facade: the rectangle is the viewport and, kept inside the target and inside
	 * {@code clip}, the scissor box.
	 */
	private static ViewPass onTarget(final RenderDevice device, final Frame frame, final TextureView color, final TextureView depth, final int width,
			final int height, final PixelRect rect, final PixelRect clip, final Color clear, final boolean clearDepth) {
		final PixelRect viewport = rect != null ? rect : new PixelRect(0, 0, width, height);
		int x0 = Math.max(0, viewport.x());
		int y0 = Math.max(0, viewport.y());
		int x1 = Math.min(width, viewport.x() + viewport.width());
		int y1 = Math.min(height, viewport.y() + viewport.height());
		if (clip != null) {
			x0 = Math.max(x0, clip.x());
			y0 = Math.max(y0, clip.y());
			x1 = Math.min(x1, clip.x() + clip.width());
			y1 = Math.min(y1, clip.y() + clip.height());
		}
		final PixelRect scissor = new PixelRect(x0, y0, Math.max(0, x1 - x0), Math.max(0, y1 - y0));
		return new ViewPass(device, frame, color, depth, null, null, viewport, scissor, clear, clearDepth);
	}

	/**
	 * The pass of a view drawn off-screen into textures of the render API (the scene target of the fog), in {@code frame}
	 * of {@code device}: the whole target is the viewport and the scissor box, cleared to {@code clear} and the depth to 1
	 * at once, the colour and the depth resolved when it closes into {@code colorResolve} and {@code depthResolve} (the
	 * depth in {@link DepthResolve#ANY}, what OpenGL's blit gives), when given. Under OpenGL the facade draws the rest of
	 * the view inside it. It cannot be suspended when it resolves.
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
		if (device == null || frame == null) {
			return ViewPass.outsideAFrame(device, frame);
		}
		ViewPass.warnedNoFrame = false;
		final PixelRect whole = new PixelRect(0, 0, width, height);
		return new ViewPass(device, frame, color, depth, colorResolve, depthResolve, whole, whole, clear, false);
	}

	/** An empty view, warned about once per run of views drawn outside a frame of the device. */
	private static ViewPass outsideAFrame(final RenderDevice device, final Frame frame) {
		if (!ViewPass.warnedNoFrame) {
			ViewPass.warnedNoFrame = true;
			LOGGER.warn("A view is drawn outside a frame of the render device: its render API draws are skipped");
		}
		return new ViewPass(device, frame, null, null, null, null, null, null, null, false);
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
	 * The viewport of the view.
	 * @return the viewport, null outside a frame
	 */
	public PixelRect viewport() {
		return this.viewport;
	}

	/**
	 * The scissor box the draws of the view clip to, inside the target.
	 * @return the box, null outside a frame
	 */
	public PixelRect scissor() {
		return this.scissor;
	}

	/**
	 * Whether the view has no pixel to draw, is drawn outside a frame or is closed: {@link #encoder()} refuses then.
	 * @return true when a drawer of the API has nothing to do
	 */
	public boolean isEmpty() {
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
		if (this.empty || this.closed) {
			throw new IllegalStateException("ViewPass.encoder: the view is " + (this.closed ? "closed" : "empty"));
		}
		if (this.pass == null) {
			begin();
		}
		return this.pass;
	}

	/**
	 * Begin the pass now, if it has not begun and the view has pixels: a view whose overlay draws shapes ({@code onDrawScene} of the map
	 * editors, through {@code ViewShapes}) wants its pass open with the depth of the view cleared, whether a drawer of the API draws first
	 * or not. Nothing for an empty or closed view, nor when the pass is open.
	 */
	public void begin() {
		if (this.pass == null && !this.empty && !this.closed) {
			beginPass();
		}
	}

	private void beginPass() {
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
	 * End the pass of the API now, if it began: a drawer of the facade that binds a framebuffer comes next, which the facade
	 * refuses while a pass is open. The next {@link #encoder()} begins a pass again, loading what is there. Nothing when no pass is open.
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
		open.close();
	}

	/**
	 * End the pass, if it began (an off-screen pass resolves its target then). Closing again does nothing.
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
	}
}
