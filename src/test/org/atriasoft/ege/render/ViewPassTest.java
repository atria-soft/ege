package org.atriasoft.ege.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.atriasoft.etk.Color;
import org.atriasoft.ewol.render.UiFrame;
import org.atriasoft.gale.render.ColorAttachment;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.LoadOp;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.RenderTarget;
import org.atriasoft.gale.render.RenderTargetDesc;
import org.atriasoft.gale.render.StoreOp;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureView;
import org.atriasoft.gale.render.WindowTarget;
import org.atriasoft.gale.render.nil.NullDevice;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * The pass of a view on the null device: without the facade, the window of the frame at the rectangle of the view,
 * cleared by the pass when the view gives a colour, begun at the first draw otherwise; off-screen, into textures of the
 * API, resolved when it closes; in a frame of ewol ({@link ViewPass#openInUi}), at the absolute rectangle of the widget and inside the
 * clip of its parents, in the target of ewol's drawing at that point (the window, or the off-screen target under a pop-up's veil).
 * Begun at the first draw only, once however many drawers ask, again after {@link ViewPass#suspend()}.
 */
class ViewPassTest {

	/** The passes a test leaves open (a few never close theirs) are not the next test's. */
	@AfterEach
	void closeWhatIsLeftOpen() {
		for (ViewPass open = ViewPass.current(); open != null; open = ViewPass.current()) {
			open.close();
		}
	}

	@Test
	void aViewBeginsItsPassAtTheFirstDrawOnlyAndOnce() {
		final NullDevice device = new NullDevice();
		try (Frame frame = device.beginFrame()) {
			try (ViewPass view = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
				assertFalse(view.isEmpty());
				assertFalse(view.hasBegun());
			}
			assertEquals(0, device.passCount(), "nothing drawn, no pass");
			try (ViewPass view = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
				final RenderPassEncoder first = view.encoder();
				assertSame(first, view.encoder(), "one pass for the view, however many drawers ask");
				assertTrue(view.hasBegun());
				assertEquals(1, view.passCount());
			}
		}
		assertEquals(1, device.passCount());
	}

	@Test
	void theRectangleIsTheViewportAndInsideTheWindowTheScissorBox() {
		final NullDevice device = new NullDevice();
		try (Frame frame = device.beginFrame()) {
			final int width = frame.window().width();
			try (ViewPass view = ViewPass.open(device, frame, new PixelRect(-10, 20, 100, 50))) {
				assertEquals(new PixelRect(-10, 20, 100, 50), view.viewport());
				assertEquals(new PixelRect(0, 20, 90, 50), view.scissor());
			}
			try (ViewPass view = ViewPass.open(device, frame, new PixelRect(width - 30, 0, 100, 50))) {
				assertEquals(new PixelRect(width - 30, 0, 30, 50), view.scissor());
			}
			try (ViewPass view = ViewPass.open(device, frame, null)) {
				assertEquals(new PixelRect(0, 0, width, frame.window().height()), view.viewport(), "no rectangle: the whole window");
			}
			try (ViewPass view = ViewPass.open(device, frame, new PixelRect(width + 5, 0, 100, 50))) {
				assertTrue(view.isEmpty(), "a view out of the window has no pixel");
				assertThrows(IllegalStateException.class, view::encoder);
			}
		}
		assertEquals(0, device.passCount());
	}

	@Test
	void aSuspendedPassBeginsAgainAtTheNextDraw() {
		final NullDevice device = new NullDevice();
		try (Frame frame = device.beginFrame()) {
			try (ViewPass view = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
				view.suspend();
				assertEquals(0, device.passCount(), "nothing to end");
				view.encoder();
				view.suspend();
				assertFalse(view.hasBegun(), "ended for a drawer of the facade that binds a framebuffer");
				view.encoder();
				assertTrue(view.hasBegun());
				assertEquals(2, view.passCount());
			}
			assertEquals(2, device.passCount());
		}
	}

	@Test
	void beginOpensThePassAtOnceAndOnlyOnceWithoutAnyDrawer() {
		final NullDevice device = new NullDevice();
		try (Frame frame = device.beginFrame()) {
			try (ViewPass view = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
				assertFalse(view.hasBegun());
				view.begin();
				assertTrue(view.hasBegun(), "the pass is open for the editors' drawers of the facade");
				view.begin();
				view.encoder();
				assertEquals(1, view.passCount(), "begin() twice, then a drawer: still one pass");
			}
			assertEquals(1, device.passCount());
			// a suspended pass begins again, loading what is there
			try (ViewPass view = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200))) {
				view.begin();
				view.suspend();
				view.begin();
				assertEquals(2, view.passCount());
			}
		}
	}

	@Test
	void beginDoesNothingForAnEmptyOrClosedView() {
		try (ViewPass view = ViewPass.open(null, null, new PixelRect(0, 0, 320, 200))) {
			view.begin();
			assertFalse(view.hasBegun(), "outside a frame the view is empty");
		}
		final NullDevice device = new NullDevice();
		try (Frame frame = device.beginFrame()) {
			final ViewPass closed = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200));
			closed.close();
			closed.begin();
			assertFalse(closed.hasBegun());
			try (ViewPass nothing = ViewPass.open(device, frame, new PixelRect(0, 0, 0, 0))) {
				nothing.begin();
				assertFalse(nothing.hasBegun(), "a view with no pixel is never a pass");
			}
		}
		assertEquals(0, device.passCount());
	}

	@Test
	void outsideAFrameTheViewIsEmpty() {
		try (ViewPass view = ViewPass.open(null, null, new PixelRect(0, 0, 320, 200))) {
			assertTrue(view.isEmpty());
			assertThrows(IllegalStateException.class, view::encoder);
		}
	}

	@Test
	void aClosedViewTakesNoDrawAndClosesOnce() {
		final NullDevice device = new NullDevice();
		try (Frame frame = device.beginFrame()) {
			final ViewPass view = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200));
			view.encoder();
			view.close();
			view.close();
			assertTrue(view.isEmpty());
			assertThrows(IllegalStateException.class, view::encoder);
		}
		assertEquals(1, device.passCount());
	}

	@Test
	void aViewWithAColourIsClearedByItsPassEvenWhenNothingDrawsInIt() {
		final NullDevice device = new NullDevice();
		try (Frame frame = device.beginFrame()) {
			try (ViewPass view = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200), Color.BLUE)) {
				assertTrue(view.hasBegun(), "the clear is the view's");
				assertEquals(1, device.passCount());
			}
		}
		assertEquals(1, device.passCount());
		assertEquals(0, device.drawCalls());
	}

	@Test
	void aViewWithoutColourBeginsItsPassAtTheFirstDrawOnly() {
		final NullDevice device = new NullDevice();
		try (Frame frame = device.beginFrame()) {
			try (ViewPass view = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200), null)) {
				assertFalse(view.hasBegun());
			}
			assertEquals(0, device.passCount(), "nothing drawn, no pass");
			try (ViewPass view = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200), null)) {
				view.encoder();
				view.encoder();
				assertTrue(view.hasBegun());
			}
		}
		assertEquals(1, device.passCount(), "one pass for the view, however many drawers ask");
	}

	@Test
	void aViewWithNoPixelIsNeverAPass() {
		final NullDevice device = new NullDevice();
		try (Frame frame = device.beginFrame()) {
			final PixelRect[] empty = { new PixelRect(0, 0, 0, 10), new PixelRect(frame.window().width(), 0, 10, 10),
					new PixelRect(-20, 0, 10, 10) };
			for (final PixelRect rect : empty) {
				try (ViewPass view = ViewPass.open(device, frame, rect, Color.BLUE)) {
					assertTrue(view.isEmpty(), rect.toString());
					assertThrows(IllegalStateException.class, view::encoder);
				}
			}
		}
		assertEquals(0, device.passCount());
	}

	@Test
	void aScissorBoxThatLeavesNothingOfTheViewportIsAViewWithNoPixel() {
		// under OpenGL the facade's scissor box clips the view (an inset view off its rectangle)
		assertTrue(ViewPass.noPixel(new PixelRect(0, 0, 100, 100), new PixelRect(200, 0, 50, 50)));
		assertTrue(ViewPass.noPixel(new PixelRect(0, 0, 100, 100), new PixelRect(100, 0, 50, 50)), "touching edges share no pixel");
		assertFalse(ViewPass.noPixel(new PixelRect(0, 0, 100, 100), new PixelRect(99, 99, 50, 50)));
	}

	@Test
	void aClosedViewWithAClearColourRefusesToDrawAndClosesOnce() {
		final NullDevice device = new NullDevice();
		try (Frame frame = device.beginFrame()) {
			final ViewPass view = ViewPass.open(device, frame, new PixelRect(0, 0, 64, 64), Color.BLUE);
			view.close();
			view.close();
			assertThrows(IllegalStateException.class, view::encoder);
		}
		assertEquals(1, device.passCount());
	}

	@Test
	void aViewOfAWidgetIsAtItsAbsoluteRectangleInsideTheClipOfItsParents() {
		final NullDevice device = new NullDevice();
		try (Frame frame = device.beginFrame()) {
			final UiFrame ui = UiFrame.begin(frame, device);
			try {
				final PixelRect rect = new PixelRect(200, 100, 300, 150);
				try (ViewPass view = ViewPass.openInUi(device, frame, ui, rect, new PixelRect(250, 0, 100, 120), null)) {
					assertEquals(rect, view.viewport(), "the widget is not at the corner of its window");
					assertEquals(new PixelRect(250, 100, 100, 20), view.scissor(), "what the parents leave of it");
					assertFalse(view.hasBegun());
					view.encoder();
				}
				try (ViewPass view = ViewPass.openInUi(device, frame, ui, rect, new PixelRect(0, 0, 100, 50), null)) {
					assertTrue(view.isEmpty(), "the parents leave nothing of the view");
				}
				try (ViewPass view = ViewPass.openInUi(device, frame, ui, rect, null, Color.BLUE)) {
					assertTrue(view.hasBegun(), "cleared as it opens");
					assertEquals(rect, view.scissor());
				}
			} finally {
				ui.end();
			}
		}
	}

	@Test
	void underAVeilTheViewDrawsIntoTheOffScreenTargetOfEwolNotTheWindow() {
		final NullDevice device = new NullDevice();
		final RenderTarget capture = target(device, 160, 100, 1);
		try (Frame frame = device.beginFrame()) {
			final UiFrame ui = UiFrame.begin(frame, device);
			try {
				ui.into(new UiFrame.Offscreen("ewol.backdrop", TextureView.of(capture.color(0)), TextureView.of(capture.depth()), 160, 100, Color.BLUE),
						() -> {
							try (ViewPass view = ViewPass.openInUi(device, frame, ui, new PixelRect(100, 50, 200, 100), null, null)) {
								assertEquals(new PixelRect(100, 50, 60, 50), view.scissor(), "kept inside the off-screen target, not the window");
								view.encoder();
								view.suspend();
								view.encoder();
							}
						});
			} finally {
				ui.end();
			}
		}
	}

	/** Opens a view on the window, from this line: one call site. */
	private static void openOnTheWindow(final NullDevice device, final Frame frame) {
		ViewPass.open(device, frame, new PixelRect(0, 0, 10, 10), null).close();
	}

	/** Opens a view on the window, from another line: another call site. */
	private static void openOnTheWindowFromAnotherSite(final NullDevice device, final Frame frame) {
		ViewPass.open(device, frame, new PixelRect(0, 0, 10, 10), null).close();
	}

	@Test
	void aViewOpenedOnTheWindowUnderAVeilIsToldOncePerCallSite() {
		final NullDevice device = new NullDevice();
		final RenderTarget capture = target(device, 160, 100, 1);
		ViewPass.WARNED_UNDER_VEIL.clear();
		final Logger logger = (Logger) LoggerFactory.getLogger(ViewPass.class);
		final ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		logger.addAppender(appender);
		try (Frame frame = device.beginFrame()) {
			final UiFrame ui = UiFrame.begin(frame, device);
			try {
				ViewPassTest.openOnTheWindow(device, frame);
				assertEquals(0, warnings(appender), "ewol draws into the window: nothing to tell");
				ui.into(new UiFrame.Offscreen("ewol.backdrop", TextureView.of(capture.color(0)), TextureView.of(capture.depth()), 160, 100, Color.BLUE),
						() -> {
							ViewPassTest.openOnTheWindow(device, frame);
							assertEquals(1, warnings(appender), "a view on the window under a veil is told");
							assertTrue(appender.list.get(0).getFormattedMessage().contains("ViewPassTest.openOnTheWindow:"), "with the call site");
							// the same site, frame after frame: silent
							ViewPassTest.openOnTheWindow(device, frame);
							ViewPassTest.openOnTheWindow(device, frame);
							assertEquals(1, warnings(appender), "a second call from the same site stays silent");
							// another site is another widget: told too
							ViewPassTest.openOnTheWindowFromAnotherSite(device, frame);
							assertEquals(2, warnings(appender), "another call site is told");
							ViewPassTest.openOnTheWindowFromAnotherSite(device, frame);
							assertEquals(2, warnings(appender), "once");
						});
			} finally {
				ui.end();
			}
		} finally {
			logger.detachAppender(appender);
			ViewPass.WARNED_UNDER_VEIL.clear();
		}
	}

	private static long warnings(final ListAppender<ILoggingEvent> appender) {
		return appender.list.stream().filter(event -> event.getLevel() == Level.WARN).count();
	}

	@Test
	void theWarningAboutAViewOutsideAFrameComesBackOnceAFrameIsSeen() {
		final NullDevice device = new NullDevice();
		ViewPass.warnedNoFrame = false;
		ViewPass.open(null, null, null, null).close();
		assertTrue(ViewPass.warnedNoFrame, "warned");
		ViewPass.open(device, null, null, null).close();
		assertTrue(ViewPass.warnedNoFrame, "still the same run of views: not again");
		try (Frame frame = device.beginFrame()) {
			ViewPass.open(device, frame, new PixelRect(0, 0, 10, 10), null).close();
			assertFalse(ViewPass.warnedNoFrame, "a frame was seen");
		}
		ViewPass.open(device, null, null, null).close();
		assertTrue(ViewPass.warnedNoFrame, "warned again");
		assertSame(device, ViewPass.open(device, null, null, null).device());
		ViewPass.warnedNoFrame = false;
	}

	private static RenderTarget target(final NullDevice device, final int width, final int height, final int samples) {
		return RenderTarget.create(device, new RenderTargetDesc("view" + samples, width, height, List.of(TextureFormat.RGBA8), TextureFormat.DEPTH24,
				samples));
	}

	@Test
	void anOffScreenViewIsClearedAtOnceOverTheWholeTargetAndResolvedWhenItCloses() {
		final NullDevice device = new NullDevice();
		final RenderTarget msaa = target(device, 64, 32, 4);
		final RenderTarget resolved = target(device, 64, 32, 1);
		final RenderTarget smaller = target(device, 32, 32, 1);
		try (Frame frame = device.beginFrame()) {
			try (ViewPass view = ViewPass.offScreen(device, frame, TextureView.of(msaa.color(0)), TextureView.of(msaa.depth()),
					TextureView.of(resolved.color(0)), TextureView.of(resolved.depth()), 64, 32, Color.BLUE)) {
				assertTrue(view.hasBegun(), "the clear of the view is the pass's");
				assertEquals(new PixelRect(0, 0, 64, 32), view.viewport());
				assertEquals(new PixelRect(0, 0, 64, 32), view.scissor());
			}
			assertEquals(1, device.passCount());
			// the resolves reach the pass: one the backend refuses (another size) is refused when the view opens
			assertThrows(IllegalArgumentException.class, () -> ViewPass.offScreen(device, frame, TextureView.of(msaa.color(0)),
					TextureView.of(msaa.depth()), TextureView.of(smaller.color(0)), TextureView.of(smaller.depth()), 64, 32, Color.BLUE));
		}
		assertEquals(1, device.passCount());
	}

	@Test
	void aViewThatResolvesItsTargetCannotBeSuspended() {
		final NullDevice device = new NullDevice();
		final RenderTarget msaa = target(device, 64, 32, 4);
		final RenderTarget resolved = target(device, 64, 32, 1);
		try (Frame frame = device.beginFrame()) {
			try (ViewPass view = ViewPass.offScreen(device, frame, TextureView.of(msaa.color(0)), TextureView.of(msaa.depth()),
					TextureView.of(resolved.color(0)), TextureView.of(resolved.depth()), 64, 32, Color.BLUE)) {
				assertThrows(IllegalStateException.class, view::suspend, "the samples are not stored: nothing to load again");
				assertTrue(view.hasBegun());
			}
		}
		assertEquals(1, device.passCount());
	}

	@Test
	void anOffScreenViewWithoutResolveBeginsAgainAfterASuspendWithoutClearingAgain() {
		final NullDevice device = new NullDevice();
		final RenderTarget single = target(device, 64, 32, 1);
		try (Frame frame = device.beginFrame()) {
			try (ViewPass view = ViewPass.offScreen(device, frame, TextureView.of(single.color(0)), TextureView.of(single.depth()), null,
					null, 64, 32, Color.BLUE)) {
				assertEquals(1, view.passCount(), "the clear is the first pass");
				view.suspend();
				assertFalse(view.hasBegun());
				view.encoder();
				assertEquals(new PixelRect(0, 0, 64, 32), view.viewport(), "the target the view was given, not the facade's");
				assertEquals(2, view.passCount());
			}
		}
		assertEquals(2, device.passCount());
	}

	@Test
	void theOpenPassIsTheCurrentOneUntilItCloses() {
		final NullDevice device = new NullDevice();
		assertNull(ViewPass.current(), "no view open");
		try (Frame frame = device.beginFrame()) {
			final ViewPass view = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200));
			assertSame(view, ViewPass.current(), "an engine called without a pass takes the one that is open");
			view.suspend();
			assertSame(view, ViewPass.current(), "suspended is still the view's pass");
			view.close();
			assertNull(ViewPass.current(), "closed: not the current one any more");
			view.close();
			assertNull(ViewPass.current());
		}
	}

	@Test
	void theLastPassOpenedIsTheCurrentOneAndClosingAnOlderOneChangesNothing() {
		final NullDevice device = new NullDevice();
		try (Frame frame = device.beginFrame()) {
			final ViewPass first = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200));
			final ViewPass second = ViewPass.open(device, frame, new PixelRect(0, 0, 100, 100));
			assertSame(second, ViewPass.current(), "passes do not nest: the last one opened");
			first.close();
			assertSame(second, ViewPass.current());
			second.close();
			assertNull(ViewPass.current());
		}
	}

	@Test
	void aPassThatCannotBeginIsNeverTheCurrentOne() {
		final NullDevice device = new NullDevice();
		try (Frame frame = device.beginFrame()) {
			final ViewPass outer = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200));
			// a pass of the frame is open: the clear of the new view cannot begin its own
			final WindowTarget window = frame.window();
			final RenderPassEncoder held = frame.encoder().beginPass(new RenderPassDesc("held",
					List.of(new ColorAttachment(window.color(), LoadOp.LOAD, StoreOp.STORE, null, null)), null, null));
			assertThrows(IllegalStateException.class, () -> ViewPass.open(device, frame, new PixelRect(0, 0, 100, 100), Color.BLUE));
			assertSame(outer, ViewPass.current(), "the dead pass was never registered: the view it was opened inside of is still current");
			held.close();
			outer.close();
			assertNull(ViewPass.current());
		}
	}

	@Test
	void anInnerPassGivesTheOuterOneBackWhenItCloses() {
		final NullDevice device = new NullDevice();
		try (Frame frame = device.beginFrame()) {
			final ViewPass outer = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200));
			final ViewPass inner = ViewPass.open(device, frame, new PixelRect(0, 0, 100, 100));
			assertSame(inner, ViewPass.current(), "the innermost");
			inner.close();
			assertSame(outer, ViewPass.current(), "the outer pass is the current one again (a stack per thread)");
			outer.close();
			assertNull(ViewPass.current());
			// closed out of order: the one still open is the current one, the closed one never comes back
			final ViewPass first = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200));
			final ViewPass second = ViewPass.open(device, frame, new PixelRect(0, 0, 100, 100));
			first.close();
			assertSame(second, ViewPass.current());
			second.close();
			assertNull(ViewPass.current());
		}
	}

	@Test
	void aPassLeftOpenByAnEarlierFrameNeverComesBack() {
		final NullDevice device = new NullDevice();
		final ViewPass leaked;
		try (Frame frame = device.beginFrame()) {
			leaked = ViewPass.open(device, frame, new PixelRect(0, 0, 320, 200));
		}
		try (Frame frame = device.beginFrame()) {
			final ViewPass view = ViewPass.open(device, frame, new PixelRect(0, 0, 100, 100));
			assertSame(view, ViewPass.current());
			view.close();
			assertNull(ViewPass.current(), "the pass of the frame before, never closed, is not given back when this frame's closes");
		}
		leaked.close();
		assertNull(ViewPass.current());
	}

	@Test
	void outsideAFrameAnEmptyPassIsCurrentToo() {
		final ViewPass view = ViewPass.open(null, null, new PixelRect(0, 0, 320, 200));
		assertSame(view, ViewPass.current());
		view.close();
		assertNull(ViewPass.current());
	}
}
