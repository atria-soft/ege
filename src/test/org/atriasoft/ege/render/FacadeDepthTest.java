package org.atriasoft.ege.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.atriasoft.gale.backend3d.FacadeMode;
import org.atriasoft.gale.backend3d.OpenGL;
import org.atriasoft.gale.backend3d.OpenGL.Flag;
import org.atriasoft.gale.render.RenderApi;
import org.junit.jupiter.api.Test;

/**
 * The depth test of the draws through the facade (the fallbacks of ege's components and of its sky): on for the draw, the state of
 * the facade back after it, as the view of the render API leaves it off and the facade draws with whatever its caller left. Under
 * the null backend, which tracks the state of the facade and calls no OpenGL.
 */
class FacadeDepthTest {
	@Test
	void aFallbackDrawHasTheDepthTestOnAndTheFacadeGetsItsStateBack() {
		final RenderApi before = FacadeMode.set(RenderApi.NONE);
		final boolean was = OpenGL.isEnabled(Flag.flag_depthTest);
		try {
			OpenGL.disable(Flag.flag_depthTest);
			final long draws = FacadeDepth.draws();
			final long turned = FacadeDepth.turnedOn();
			try (FacadeDepth depth = FacadeDepth.on()) {
				assertTrue(OpenGL.isEnabled(Flag.flag_depthTest), "the lamp drawn through the facade is depth tested");
			}
			assertFalse(OpenGL.isEnabled(Flag.flag_depthTest), "the state of the caller is given back");
			assertEquals(draws + 1, FacadeDepth.draws());
			assertEquals(turned + 1, FacadeDepth.turnedOn(), "this draw would have shown through the walls");
			assertEquals(0, FacadeDepth.untested(), "no draw without the depth test");
		} finally {
			OpenGL.disable(Flag.flag_depthTest);
			if (was) {
				OpenGL.enable(Flag.flag_depthTest);
			}
			FacadeMode.set(before);
		}
	}

	/** The editors' widget turns the depth test on for the facade before the passes of its view: the same state, before and after. */
	@Test
	void aCallerThatTurnedTheDepthTestOnFindsItOnAndNothingIsCountedAsTurnedOn() {
		final RenderApi before = FacadeMode.set(RenderApi.NONE);
		final boolean was = OpenGL.isEnabled(Flag.flag_depthTest);
		try {
			OpenGL.enable(Flag.flag_depthTest);
			final long draws = FacadeDepth.draws();
			final long turned = FacadeDepth.turnedOn();
			try (FacadeDepth depth = FacadeDepth.on()) {
				assertTrue(OpenGL.isEnabled(Flag.flag_depthTest));
			}
			assertTrue(OpenGL.isEnabled(Flag.flag_depthTest), "still on afterwards");
			assertEquals(draws + 1, FacadeDepth.draws());
			assertEquals(turned, FacadeDepth.turnedOn());
		} finally {
			OpenGL.disable(Flag.flag_depthTest);
			if (was) {
				OpenGL.enable(Flag.flag_depthTest);
			}
			FacadeMode.set(before);
		}
	}

	@Test
	void whereTheFacadeCannotRunItIsNotCalledAndNothingIsCounted() {
		final RenderApi before = FacadeMode.set(RenderApi.VULKAN);
		try {
			final long draws = FacadeDepth.draws();
			try (FacadeDepth depth = FacadeDepth.on()) {
				assertEquals(draws, FacadeDepth.draws());
			}
		} finally {
			FacadeMode.set(before);
		}
	}
}
