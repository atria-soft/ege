package org.atriasoft.ege.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.WindowTarget;
import org.atriasoft.gale.render.gl.GlInterop.Target;
import org.atriasoft.gale.render.nil.NullDevice;
import org.junit.jupiter.api.Test;

/**
 * The pass of the view of an ege scene on the null device: without the facade, the window of the frame at the rectangle
 * of the view; under OpenGL (through the {@link ViewPass.FacadeSide} seam) where the facade draws, read when the pass
 * begins. Begun at the first draw only, once however many drawers ask, again after {@link ViewPass#suspend()}.
 */
class ViewPassTest {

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
}
