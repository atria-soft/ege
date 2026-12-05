package org.atriasoft.ege.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;

import org.atriasoft.ege.engines.EngineRender;
import org.atriasoft.ege.engines.EngineSkybox;
import org.junit.jupiter.api.Test;

/** What a caller asks of a view: the engines that draw and the shadows it sees. */
class RenderOptionsTest {
	@Test
	void byDefaultEveryEngineDrawsWithTheShadowsOfTheView() {
		assertTrue(RenderOptions.ALL.wants("anything"));
		assertTrue(RenderOptions.ALL.shadows());
		assertNull(RenderOptions.ALL.engineNames());
	}

	@Test
	void namedEnginesAreTheOnlyOnesThatDraw() {
		final RenderOptions inset = RenderOptions.engines(EngineSkybox.ENGINE_NAME, EngineRender.ENGINE_NAME);
		assertTrue(inset.wants("skybox"));
		assertTrue(inset.wants("render"));
		assertFalse(inset.wants("postprocess"));
		assertFalse(inset.wants("shadow"));
		assertEquals(Set.of("skybox", "render"), inset.engineNames());
		assertTrue(inset.shadows(), "the shadows are the view's unless it says otherwise");
	}

	@Test
	void withoutShadowsKeepsTheEnginesAndChangesNothingInTheOptionsItCameFrom() {
		final RenderOptions inset = RenderOptions.engines("skybox", "render");
		final RenderOptions dark = inset.withoutShadows();
		assertNotSame(inset, dark);
		assertFalse(dark.shadows());
		assertTrue(inset.shadows(), "immutable");
		assertEquals(inset.engineNames(), dark.engineNames());
		assertTrue(RenderOptions.ALL.withoutShadows().wants("anything"), "every engine, no shadow");
	}

	@Test
	void aViewThatDrawsNoEngineIsRefused() {
		assertThrows(IllegalArgumentException.class, () -> RenderOptions.engines());
	}
}
