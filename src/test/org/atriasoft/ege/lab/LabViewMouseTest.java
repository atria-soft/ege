package org.atriasoft.ege.lab;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.atriasoft.ewol.testing.HeadlessUi;
import org.atriasoft.ewol.widget.Column;
import org.atriasoft.ewol.widget.Widget;
import org.atriasoft.ewol.widget.Window;
import org.atriasoft.gale.Gale;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The mouse taken by the lab on foot: ewol grabs the pointer for the view, and gives it back with the focus. */
class LabViewMouseTest {

	@BeforeAll
	static void startEwol() {
		HeadlessUi.start();
	}

	private static LabView onFoot(final Widget beside) {
		final LabView view = new LabView();
		view.camera().walkFrom(0.0f, 0.0f, 0.0f);
		HeadlessUi.showUnchecked(Window.create("lab").content(Column.of(view, beside)));
		view.requestFocus();
		return view;
	}

	@Test
	void takingTheMouseGrabsThePointerThroughEwolAndGivingItBackReleasesIt() {
		final LabView view = onFoot(new Widget());
		view.takeMouse(true);
		assertTrue(view.mouseTaken());
		assertTrue(view.getGrabStatus());
		assertTrue(Gale.getContext().isGrabPointerEvents(), "ewol asked gale itself");
		view.takeMouse(false);
		assertFalse(view.mouseTaken());
		assertFalse(view.getGrabStatus());
		assertFalse(Gale.getContext().isGrabPointerEvents());
	}

	@Test
	void theLookStopsFollowingTheMouseWhenTheViewLosesTheFocus() {
		final Widget beside = new Widget();
		beside.setFocusable(true);
		final LabView view = onFoot(beside);
		view.takeMouse(true);
		beside.requestFocus();
		assertFalse(view.getGrabStatus(), "ewol gave the grab back with the focus");
		assertFalse(view.mouseTaken(), "and the look follows it no more");
		assertFalse(Gale.getContext().isGrabPointerEvents());
	}
}
