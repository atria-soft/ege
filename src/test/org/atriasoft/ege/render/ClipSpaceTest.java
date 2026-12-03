package org.atriasoft.ege.render;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector4f;
import org.junit.jupiter.api.Test;

/** A projection of the facade ([-1, 1]) given to a draw of the render API ([0, 1]) keeps the window depth, x, y and w. */
class ClipSpaceTest {
	private static final float EPSILON = 1e-6f;

	private static void checkSameWindowDepth(final Matrix4f projection, final Vector4f point) {
		final Vector4f facade = projection.multiply(point);
		final Vector4f api = ClipSpace.zeroToOne(projection).multiply(point);
		assertEquals(facade.x(), api.x(), ClipSpaceTest.EPSILON, "x");
		assertEquals(facade.y(), api.y(), ClipSpaceTest.EPSILON, "y");
		assertEquals(facade.w(), api.w(), ClipSpaceTest.EPSILON, "w");
		// window depth: (z_ndc + 1) / 2 for the facade, z_ndc for the API
		final float facadeDepth = (facade.z() / facade.w() + 1f) * 0.5f;
		assertEquals(facadeDepth, api.z() / api.w(), ClipSpaceTest.EPSILON, "window depth of " + point);
	}

	@Test
	void aPerspectiveKeepsTheWindowDepthOfEveryPoint() {
		final Matrix4f perspective = Matrix4f.createMatrixPerspective((float) Math.toRadians(60), 1.5f, 0.5f, 800f);
		for (final float z : new float[] { -0.5f, -1f, -10f, -123.25f, -800f }) {
			checkSameWindowDepth(perspective, new Vector4f(3f, -2f, z, 1f));
		}
		// the near plane goes to 0 and the far plane to 1
		final Matrix4f api = ClipSpace.zeroToOne(perspective);
		final Vector4f near = api.multiply(new Vector4f(0f, 0f, -0.5f, 1f));
		final Vector4f far = api.multiply(new Vector4f(0f, 0f, -800f, 1f));
		assertEquals(0f, near.z() / near.w(), ClipSpaceTest.EPSILON, "near plane");
		assertEquals(1f, far.z() / far.w(), ClipSpaceTest.EPSILON, "far plane");
	}

	@Test
	void anOrthographicProjectionKeepsTheWindowDepthToo() {
		final Matrix4f ortho = Matrix4f.createMatrixOrtho(-10f, 10f, -5f, 5f, 1f, 100f);
		for (final float z : new float[] { -1f, -50f, -100f }) {
			checkSameWindowDepth(ortho, new Vector4f(1f, 2f, z, 1f));
		}
	}
}
