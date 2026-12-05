package org.atriasoft.ege.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;

import org.atriasoft.ege.engines.EngineRender;
import org.atriasoft.ege.engines.EngineShadow;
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

	@Test
	void aNameGivenTwiceCountsOnceAndANullNameIsRefusedWithItsReason() {
		final RenderOptions twice = RenderOptions.engines("skybox", "render", "skybox");
		assertEquals(Set.of("skybox", "render"), twice.engineNames());
		assertEquals(List.of("skybox", "render"), List.copyOf(twice.engineNames()), "the order they were given in");
		assertThrows(UnsupportedOperationException.class, () -> twice.engineNames().add("other"), "immutable");
		final IllegalArgumentException refused = assertThrows(IllegalArgumentException.class, () -> RenderOptions.engines("skybox", null));
		assertTrue(refused.getMessage().contains("null engine name"), refused.getMessage());
		assertThrows(IllegalArgumentException.class, () -> RenderOptions.engines((String[]) null));
	}

	@Test
	void theShadowEngineDoesNotRunInAViewWithoutShadows() {
		assertTrue(RenderOptions.ALL.wants(EngineShadow.ENGINE_NAME));
		assertFalse(RenderOptions.ALL.withoutShadows().wants(EngineShadow.ENGINE_NAME));
		assertFalse(RenderOptions.engines(EngineShadow.ENGINE_NAME, EngineRender.ENGINE_NAME).withoutShadows().wants(EngineShadow.ENGINE_NAME),
				"named or not");
		assertTrue(RenderOptions.ALL.withoutShadows().wants(EngineRender.ENGINE_NAME));
	}
}
