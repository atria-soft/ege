package org.atriasoft.ege.lab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The four quarters of the view, and the quarter under the pointer. */
class LabQuadTest {

	@Test
	void theQuartersCoverTheViewButTheLinesBetweenThem() {
		for (final int[] size : new int[][] { { 946, 760 }, { 947, 761 }, { 3, 3 } }) {
			final int width = size[0];
			final int height = size[1];
			int covered = 0;
			for (int y = 0; y < height; y++) {
				for (int x = 0; x < width; x++) {
					int in = 0;
					for (final LabQuad.Pane pane : LabQuad.Pane.values()) {
						if (LabQuad.rect(pane, width, height).contains(x + 0.5f, y + 0.5f)) {
							in++;
						}
					}
					assertTrue(in <= 1, "pixel " + x + "," + y + " in " + in + " quarters");
					covered += in;
				}
			}
			final int lines = LabQuad.GAP * height + LabQuad.GAP * width - LabQuad.GAP * LabQuad.GAP;
			assertEquals(width * height - lines, covered, "the pixels of " + width + "x" + height);
		}
	}

	@Test
	void eachQuarterIsInItsCorner() {
		final int width = 946;
		final int height = 760;
		assertEquals(new LabQuad.Rect(0, 380, 472, 380), LabQuad.rect(LabQuad.Pane.TOP, width, height));
		assertEquals(new LabQuad.Rect(473, 380, 473, 380), LabQuad.rect(LabQuad.Pane.FREE, width, height));
		assertEquals(new LabQuad.Rect(0, 0, 472, 379), LabQuad.rect(LabQuad.Pane.FRONT, width, height));
		assertEquals(new LabQuad.Rect(473, 0, 473, 379), LabQuad.rect(LabQuad.Pane.LEFT, width, height));
	}

	@Test
	void thePointerIsInTheQuarterUnderIt() {
		final int width = 946;
		final int height = 760;
		// y counts up from the bottom: the view from above is top left.
		assertEquals(LabQuad.Pane.TOP, LabQuad.at(10, 700, width, height));
		assertEquals(LabQuad.Pane.FREE, LabQuad.at(900, 700, width, height));
		assertEquals(LabQuad.Pane.FRONT, LabQuad.at(10, 10, width, height));
		assertEquals(LabQuad.Pane.LEFT, LabQuad.at(900, 10, width, height));
		// Every pixel of a quarter is said to be in it.
		for (final LabQuad.Pane pane : LabQuad.Pane.values()) {
			final LabQuad.Rect rect = LabQuad.rect(pane, width, height);
			for (final float[] p : new float[][] { { rect.x(), rect.y() },
					{ rect.x() + rect.width() - 0.5f, rect.y() + rect.height() - 0.5f } }) {
				assertEquals(pane, LabQuad.at(p[0], p[1], width, height), pane + " at " + p[0] + "," + p[1]);
			}
		}
		// Out of the view: the nearest quarter.
		assertEquals(LabQuad.Pane.FRONT, LabQuad.at(-50, -50, width, height));
		assertEquals(LabQuad.Pane.FREE, LabQuad.at(2000, 2000, width, height));
	}
}
