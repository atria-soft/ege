package org.atriasoft.ege.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.atriasoft.etk.Color;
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
import org.atriasoft.gale.render.gl.GlInterop;
import org.atriasoft.gale.render.gl.GlInterop.Target;
import org.atriasoft.gale.render.nil.NullDevice;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The pass of a view on the null device: without the facade, the window of the frame at the rectangle of the view,
 * cleared by the pass when the view gives a colour, begun at the first draw otherwise; off-screen, into textures of the
 * API, resolved when it closes; under OpenGL (through the {@link ViewPass.FacadeSide} seam: a recording facade stands for
 * gale's tracker and the facade's end of pass) where the facade draws, read when the pass begins. Begun at the first
 * draw only, once however many drawers ask, again after {@link ViewPass#suspend()}.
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
	void underTheFacadeTheTargetIsReadWhenThePassBeginsAndAgainAfterASuspend() {
		final NullDevice device = new NullDevice();
		try (Frame frame = device.beginFrame()) {
			final WindowTarget window = frame.window();
			final List<Target> targets = new ArrayList<>();
			targets.add(new Target(0, window.width(), window.height(), 1, new PixelRect(10, 20, 300, 200), true, new PixelRect(0, 0, 100, 100),
					window.color(), window.depth()));
			targets.add(new Target(0, window.width(), window.height(), 1, new PixelRect(0, 0, 64, 64), false, null, window.color(),
					window.depth()));
			final int[] reads = { 0 };
			try (ViewPass view = ViewPass.onFacade(device, frame, () -> targets.get(reads[0]++))) {
				assertEquals(0, reads[0], "nothing asked before a drawer of the API comes");
				view.encoder();
				assertEquals(1, reads[0]);
				assertEquals(new PixelRect(10, 20, 300, 200), view.viewport(), "the facade's viewport");
				assertEquals(new PixelRect(0, 0, 100, 100), view.scissor(), "clipped as the facade's draws: its scissor test is on");
				view.encoder();
				assertEquals(1, reads[0], "read once per pass");
				view.suspend();
				view.encoder();
				assertEquals(2, reads[0], "read again: the facade may draw the view elsewhere after a framebuffer of its own");
				assertEquals(new PixelRect(0, 0, 64, 64), view.viewport());
				assertEquals(new PixelRect(0, 0, window.width(), window.height()), view.scissor(), "no scissor test: the whole target");
			}
		}
		assertEquals(2, device.passCount());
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

	/** A facade that says where the view is (the window of the frame), counts the readings and records what ends a pass. */
	private static final class RecordingFacade implements ViewPass.FacadeSide {
		final List<String> events = new ArrayList<>();
		final Frame frame;
		final boolean scissorTest;
		final PixelRect scissor;
		final PixelRect viewport;
		int readings;
		RuntimeException failure;

		RecordingFacade(final Frame frame, final PixelRect viewport, final boolean scissorTest, final PixelRect scissor) {
			this.frame = frame;
			this.viewport = viewport;
			this.scissorTest = scissorTest;
			this.scissor = scissor;
		}

		@Override
		public GlInterop.Target currentTarget() {
			this.readings++;
			if (this.failure != null) {
				throw this.failure;
			}
			return new GlInterop.Target(0, this.frame.window().width(), this.frame.window().height(), 1, this.viewport, this.scissorTest,
					this.scissor, this.frame.window().color(), this.frame.window().depth());
		}

		@Override
		public void afterPass() {
			// a new pass can only begin once the one of the view is closed
			String state = "pass closed";
			try {
				final RenderPassEncoder probe = this.frame.encoder().beginPass(new RenderPassDesc("probe",
						List.of(new ColorAttachment(this.frame.window().color(), LoadOp.LOAD, StoreOp.STORE, null, null)), null, null));
				probe.close();
			} catch (final IllegalStateException e) {
				state = "pass still open";
			}
			this.events.add("afterPass (" + state + ")");
		}
	}

	private static RecordingFacade whole(final Frame frame) {
		return new RecordingFacade(frame, new PixelRect(0, 0, frame.window().width(), frame.window().height()), false, null);
	}

	@Test
	void underOpenGLTheFacadeIsAskedAtTheFirstUseAndOnce() {
		final NullDevice device = new NullDevice();
		try (Frame frame = device.beginFrame()) {
			final RecordingFacade facade = new RecordingFacade(frame, new PixelRect(10, 20, 100, 50), true, new PixelRect(30, 25, 40, 200));
			final ViewPass view = ViewPass.onFacade(device, frame, facade);
			assertEquals(0, facade.readings, "a view nothing asks about reads nothing");
			assertEquals(new PixelRect(10, 20, 100, 50), view.viewport());
			assertEquals(new PixelRect(30, 25, 40, 200), view.scissor(), "the clip of the facade's scissor box");
			view.encoder();
			assertFalse(view.isEmpty());
			assertEquals(1, facade.readings, "read once, whatever the number of drawers");
			view.close();
		}
		assertEquals(2, device.passCount(), "the pass of the view, and the probe the facade opened once it was closed");
	}

	@Test
	void underOpenGLAViewNothingDrawsInCostsNoPassAndNoHandBack() {
		final NullDevice device = new NullDevice();
		try (Frame frame = device.beginFrame()) {
			final RecordingFacade facade = whole(frame);
			try (ViewPass view = ViewPass.onFacade(device, frame, facade)) {
				assertFalse(view.hasBegun());
			}
			assertEquals(0, facade.readings, "closed without a look at the facade");
			assertEquals(List.of(), facade.events, "the facade's state is not reset when the pass never began");
			// asked about, not drawn in
			final RecordingFacade asked = whole(frame);
			try (ViewPass view = ViewPass.onFacade(device, frame, asked)) {
				view.viewport();
			}
			assertEquals(List.of(), asked.events);
			// no pixel: the pass is refused, so nothing is reset either
			final RecordingFacade nothing = new RecordingFacade(frame, new PixelRect(0, 0, 100, 100), true, new PixelRect(500, 0, 10, 10));
			try (ViewPass view = ViewPass.onFacade(device, frame, nothing)) {
				assertTrue(view.isEmpty());
				assertThrows(IllegalStateException.class, view::encoder);
			}
			assertEquals(List.of(), nothing.events);
		}
		assertEquals(0, device.passCount());
	}

	@Test
	void underOpenGLTheFacadeIsGivenItsStateOnceAfterThePassIsClosed() {
		final NullDevice device = new NullDevice();
		try (Frame frame = device.beginFrame()) {
			final RecordingFacade facade = whole(frame);
			final ViewPass view = ViewPass.onFacade(device, frame, facade);
			view.encoder();
			view.encoder();
			assertEquals(List.of(), facade.events, "nothing before the end of the view");
			view.close();
			view.close();
			assertEquals(List.of("afterPass (pass closed)"), facade.events, "once, after pass.close()");
		}
		assertEquals(2, device.passCount(), "the pass of the view, and the probe the facade opened once it was closed");
	}

	@Test
	void underOpenGLAFacadeThatCannotDescribeItsFramebufferThrowsOnceThenTheViewHasNoPixel() {
		final NullDevice device = new NullDevice();
		try (Frame frame = device.beginFrame()) {
			final RecordingFacade facade = whole(frame);
			facade.failure = new IllegalStateException("framebuffer 7 has no colour nor depth");
			final ViewPass view = ViewPass.onFacade(device, frame, facade);
			assertThrows(IllegalStateException.class, view::encoder);
			assertTrue(view.isEmpty(), "no half-read view: nothing to draw");
			assertThrows(IllegalStateException.class, view::encoder);
			assertEquals(1, facade.readings, "not read again");
			view.close();
			assertEquals(List.of(), facade.events, "nothing begun, nothing reset");
		}
		assertEquals(0, device.passCount());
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
			try (ViewPass view = ViewPass.offScreen(device, frame, null, TextureView.of(msaa.color(0)), TextureView.of(msaa.depth()),
					TextureView.of(resolved.color(0)), TextureView.of(resolved.depth()), 64, 32, Color.BLUE)) {
				assertTrue(view.hasBegun(), "the clear of the view is the pass's");
				assertEquals(new PixelRect(0, 0, 64, 32), view.viewport());
				assertEquals(new PixelRect(0, 0, 64, 32), view.scissor());
			}
			assertEquals(1, device.passCount());
			// the resolves reach the pass: one the backend refuses (another size) is refused when the view opens
			assertThrows(IllegalArgumentException.class, () -> ViewPass.offScreen(device, frame, null, TextureView.of(msaa.color(0)),
					TextureView.of(msaa.depth()), TextureView.of(smaller.color(0)), TextureView.of(smaller.depth()), 64, 32, Color.BLUE));
		}
		assertEquals(1, device.passCount());
	}

	@Test
	void underOpenGLAViewHandedToTheFacadeGivesItItsStateThenAndNotAgainAtTheClose() {
		final NullDevice device = new NullDevice();
		final RenderTarget single = target(device, 64, 32, 1);
		try (Frame frame = device.beginFrame()) {
			final RecordingFacade facade = whole(frame);
			final ViewPass view = ViewPass.offScreen(device, frame, facade, TextureView.of(single.color(0)), TextureView.of(single.depth()), null,
					null, 64, 32, Color.BLUE);
			view.encoder();
			assertFalse(view.isHandedToFacade());
			view.handToFacade();
			view.handToFacade();
			assertTrue(view.isHandedToFacade());
			assertEquals(List.of("afterPass (pass still open)"), facade.events, "once, inside the pass the facade draws in");
			view.close();
			assertEquals(List.of("afterPass (pass still open)"), facade.events, "not again when the pass closes");
		}
		assertEquals(1, device.passCount());
	}

	@Test
	void underOpenGLAViewHandedToTheFacadeBeforeAnyDrawOfTheApiCostsNoHandBack() {
		final NullDevice device = new NullDevice();
		final RenderTarget single = target(device, 64, 32, 1);
		try (Frame frame = device.beginFrame()) {
			// the clear of the pass is its own write: nothing of the facade's state to give back
			final RecordingFacade facade = whole(frame);
			try (ViewPass view = ViewPass.offScreen(device, frame, facade, TextureView.of(single.color(0)), TextureView.of(single.depth()), null,
					null, 64, 32, Color.BLUE)) {
				view.handToFacade();
			}
			assertEquals(List.of(), facade.events);
			// on the facade's framebuffer, likewise
			final RecordingFacade onWindow = whole(frame);
			try (ViewPass view = ViewPass.onFacade(device, frame, onWindow)) {
				view.handToFacade();
			}
			assertEquals(List.of(), onWindow.events);
			assertEquals(0, onWindow.readings, "a view handed over before any draw is not read");
		}
		assertEquals(1, device.passCount());
	}

	@Test
	void aViewThatResolvesItsTargetCannotBeSuspended() {
		final NullDevice device = new NullDevice();
		final RenderTarget msaa = target(device, 64, 32, 4);
		final RenderTarget resolved = target(device, 64, 32, 1);
		try (Frame frame = device.beginFrame()) {
			try (ViewPass view = ViewPass.offScreen(device, frame, null, TextureView.of(msaa.color(0)), TextureView.of(msaa.depth()),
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
			try (ViewPass view = ViewPass.offScreen(device, frame, null, TextureView.of(single.color(0)), TextureView.of(single.depth()), null,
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
	void underOpenGLTheFacadeIsGivenItsStateOnceEvenWhenThePassWasSuspendedBeforeTheEnd() {
		final NullDevice device = new NullDevice();
		try (Frame frame = device.beginFrame()) {
			final RecordingFacade facade = whole(frame);
			final ViewPass view = ViewPass.onFacade(device, frame, facade);
			view.encoder();
			view.suspend();
			view.close();
			assertEquals(List.of("afterPass (pass closed)"), facade.events);
		}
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
