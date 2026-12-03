package org.atriasoft.ege.render;

import org.atriasoft.etk.math.Matrix4f;

/**
 * The depth of clip space: the facade draws in [-1, 1] (OpenGL's convention, the projections of etk), the render API in
 * [0, 1] (gale/doc/RENDER_API.md section 7). A drawer of the API given a projection made for the facade converts it here.
 */
public final class ClipSpace {
	private ClipSpace() {
	}

	/**
	 * The projection {@code projection} gives in [-1, 1], for a draw of the render API in [0, 1]: its depth row becomes the
	 * mean of its depth and w rows ({@code z' = (z + w) / 2}), so {@code z_ndc' = (z_ndc + 1) / 2}: the same window depth
	 * as the facade's draw, to the last bits of a float (a depth buffer and a polygon offset are shared between them).
	 * x, y and w do not change.
	 * @param projection a projection in [-1, 1] (etk's {@code createMatrixPerspective}, {@code createMatrixOrtho}...)
	 * @return the same projection in [0, 1]
	 */
	public static Matrix4f zeroToOne(final Matrix4f projection) {
		return new Matrix4f(projection.a1(), projection.b1(), projection.c1(), projection.d1(), //
				projection.a2(), projection.b2(), projection.c2(), projection.d2(), //
				0.5f * (projection.a3() + projection.a4()), 0.5f * (projection.b3() + projection.b4()), //
				0.5f * (projection.c3() + projection.c4()), 0.5f * (projection.d3() + projection.d4()), //
				projection.a4(), projection.b4(), projection.c4(), projection.d4());
	}
}
