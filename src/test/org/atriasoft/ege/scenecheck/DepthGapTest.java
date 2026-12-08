package org.atriasoft.ege.scenecheck;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Which pairs of surfaces {@link DepthGap#decisiveGap} counts: the ones the depth test decides, not a tie behind the visible surface. */
class DepthGapTest {
	private static final double LEVEL = 1.0 / 16777215.0;

	@Test
	void aTieBehindTheFrontSurfaceDoesNotCount() {
		// a terrain in front, a sphere band drawn twice behind it: the two bands tie at 0, the terrain is 0.1 away
		final double gap = DepthGap.decisiveGap(new double[] { 0.30, 0.50, 0.50 }, new boolean[] { true, false, false },
				new boolean[] { true, true, true });
		assertTrue(gap > 1000.0, "the tie behind the front surface must not explain a pixel, got " + gap);
	}

	@Test
	void aTieWithTheFrontSurfaceCounts() {
		final double gap = DepthGap.decisiveGap(new double[] { 0.50, 0.50 + 3 * DepthGapTest.LEVEL, 0.70 }, new boolean[] { false, false, true },
				new boolean[] { true, true, true });
		assertEquals(3.0, gap, 1e-6);
	}

	@Test
	void theDoubledBandInFrontCounts() {
		final double gap = DepthGap.decisiveGap(new double[] { 0.40, 0.40, 0.90 }, new boolean[] { false, false, true },
				new boolean[] { true, true, true });
		assertEquals(0.0, gap, 1e-9);
	}

	@Test
	void aShapeAgainstTheTerrainCountsWhereverItIs() {
		// a translucent shape that does not write, in front of the terrain, a writing shape in front of both
		final double gap = DepthGap.decisiveGap(new double[] { 0.20, 0.60, 0.60 + 2 * DepthGapTest.LEVEL }, new boolean[] { false, false, true },
				new boolean[] { true, false, true });
		assertEquals(2.0, gap, 1e-6);
	}

	@Test
	void twoShapesBehindTheFrontOneDoNotCountAmongThemselves() {
		final double gap = DepthGap.decisiveGap(new double[] { 0.10, 0.60, 0.60 }, new boolean[] { false, false, false },
				new boolean[] { true, true, true });
		assertTrue(gap > 1000.0, "got " + gap);
	}

	@Test
	void fewerThanTwoSurfacesCountNothing() {
		assertEquals(-1.0, DepthGap.decisiveGap(new double[] { 0.5 }, new boolean[] { true }, new boolean[] { true }), 0.0);
		assertEquals(-1.0, DepthGap.decisiveGap(new double[0], new boolean[0], new boolean[0]), 0.0);
	}
}
